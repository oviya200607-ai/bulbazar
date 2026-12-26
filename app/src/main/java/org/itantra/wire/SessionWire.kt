package org.itantra.wire

import org.json.JSONObject
import java.io.*
import java.util.concurrent.atomic.AtomicLong

/**
 * One ordered TCP connection, independent directional state. Never shared between
 * peers or reconnects. A sequence gap rejects the stream: reconnect resets state.
 * AES-GCM envelopes remain intact; only redundant outer fields are referenced.
 */
class SessionWire {
    companion object {
        const val CAPABILITY = "itantra-session-2"
        private val fields = listOf("origin", "originName", "to", "toName", "senderKey",
            "publicKey", "node", "name", "language", "src", "dst", "role")
    }
    private val sent = mutableMapOf<String, Any>()
    private val received = mutableMapOf<String, Any>()
    private var sendSequence = 0
    private var receiveSequence = 0
    val tx = AtomicLong()
    val rx = AtomicLong()
    val controlTx = AtomicLong()
    val controlRx = AtomicLong()
    val headerTx = AtomicLong()
    val encodeNanos = AtomicLong()
    val decodeNanos = AtomicLong()
    val writeNanos = AtomicLong()
    val retransmittedTx = AtomicLong()
    private val messageIds = LinkedHashSet<String>()
    private val outgoingIds = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val incomingIds = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private var outgoingIndex = 0
    private var incomingIndex = 0

    @Synchronized fun write(out: DataOutputStream, legacy: String, compact: Boolean,
        enabled: Boolean, json: String): Int {
        val started = System.nanoTime()
        if (SnetraPacketCodec.isSnetraPacket(legacy)) {
            val bytes = SnetraPacketCodec.toBinary(legacy)
            val id = SnetraPacketCodec.extractId(bytes)
            if (id != null && !outgoingIds.containsKey(id)) {
                check(outgoingIndex < Int.MAX_VALUE)
                outgoingIds[id] = outgoingIndex++
                if (outgoingIds.size > 4096) outgoingIds.entries.minByOrNull { it.value }?.let { outgoingIds.remove(it.key) }
            }
            val writeStarted = System.nanoTime()
            out.writeShort(0)
            out.writeShort(bytes.size)
            out.write(bytes)
            val actual = bytes.size + 4
            encodeNanos.addAndGet(System.nanoTime() - started)
            writeNanos.addAndGet(System.nanoTime() - writeStarted)
            CompactWire.sentBytes.addAndGet(actual.toLong())
            CompactWire.binaryFrames.incrementAndGet()
            tx.addAndGet(actual.toLong())
            headerTx.addAndGet(4)
            if (id != null) {
                if (!messageIds.add(id)) retransmittedTx.addAndGet(actual.toLong())
                if (messageIds.size > 4096) messageIds.remove(messageIds.first())
            } else {
                controlTx.addAndGet(actual.toLong())
            }
            return actual
        }
        val value = JSONObject(json)
        val isMessage = value.optString("type") in setOf("message", "sealed-message")
        if (isMessage && !outgoingIds.containsKey(value.getString("id"))) {
            check(outgoingIndex < Int.MAX_VALUE)
            outgoingIds[value.getString("id")] = outgoingIndex++
            if (outgoingIds.size > 4096) outgoingIds.entries.minByOrNull { it.value }?.let { outgoingIds.remove(it.key) }
        }
        val old = ByteArrayOutputStream().also { DataOutputStream(it).writeUTF(legacy) }.toByteArray()
        val v1 = if (compact) CompactWire.encode(json) else null
        val delta = JSONObject(json)
        var mask = 0
        fields.forEachIndexed { i, key ->
            if (delta.has(key) && sent[key] == delta.get(key)) {
                mask = mask or (1 shl i); delta.remove(key)
            }
        }
        val v2 = if (enabled) ByteArrayOutputStream().also { buffer ->
            DataOutputStream(buffer).apply {
                writeByte(2); writeInt(sendSequence); writeShort(mask)
                write(CompactWire.encode(delta.toString(), binaryStrings = true))
            }
        }.toByteArray() else null
        val ackReference = incomingIds[value.optString("id")]
        val ack = if (enabled && value.optString("type") == "ack" && ackReference != null &&
            value.keys().asSequence().toSet() == setOf("v", "type", "id", "receivedAt") && value.optInt("v") == 3)
            ByteArrayOutputStream().also { buffer -> DataOutputStream(buffer).apply {
                writeByte(3); writeInt(ackReference); writeLong(value.getLong("receivedAt"))
            } }.toByteArray() else null
        val best = listOfNotNull(v1, v2, ack).minByOrNull { it.size }
        val binary = best != null && best.size + 4 < old.size && best.size <= 65534
        encodeNanos.addAndGet(System.nanoTime() - started)
        val writeStarted = System.nanoTime()
        val actual = if (binary) {
            out.writeShort(0); out.writeShort(best!!.size); out.write(best)
            if (best === v2) {
                check(sendSequence < Int.MAX_VALUE)
                sendSequence++
            }
            CompactWire.binaryFrames.incrementAndGet()
            best.size + 4
        } else { out.write(old); old.size }
        writeNanos.addAndGet(System.nanoTime() - writeStarted)
        CompactWire.sentBytes.addAndGet(actual.toLong())
        remember(sent, value)
        CompactWire.legacyEquivalentBytes.addAndGet(old.size.toLong())
        tx.addAndGet(actual.toLong())
        headerTx.addAndGet(if (binary) if (best === v2) 11 else 4 else 2)
        val type = value.optString("type")
        if (type != "message" && type != "sealed-message") controlTx.addAndGet(actual.toLong())
        else {
            val id = value.optString("id")
            if (!messageIds.add(id)) retransmittedTx.addAndGet(actual.toLong())
            if (messageIds.size > 4096) messageIds.remove(messageIds.first())
        }
        return actual
    }

    fun read(input: DataInputStream, enabled: Boolean): String {
        val length = input.readUnsignedShort()
        var started = System.nanoTime()
        val actual: Int
        val result: String
        if (length != 0) {
            val bytes = ByteArray(length + 2)
            bytes[0] = (length ushr 8).toByte(); bytes[1] = length.toByte()
            input.readFully(bytes, 2, length)
            started = System.nanoTime()
            result = DataInputStream(ByteArrayInputStream(bytes)).readUTF()
            actual = bytes.size
            runCatching { JSONObject(result) }.getOrNull()?.let { remember(received, it) }
        } else {
            val size = input.readUnsignedShort()
            require(size in 1..65534)
            val bytes = ByteArray(size); input.readFully(bytes)
            started = System.nanoTime()
            actual = size + 4
            result = if (SnetraPacketCodec.isSnetraBinary(bytes)) {
                SnetraPacketCodec.toPrefixString(bytes)
            } else if (bytes[0].toInt() == 3) {
                require(size == 13)
                val data = DataInputStream(ByteArrayInputStream(bytes))
                data.readByte()
                val reference = data.readInt()
                val id = outgoingIds.entries.firstOrNull { it.value == reference }?.key
                    ?: error("Unknown ACK reference")
                JSONObject().put("v", 3).put("type", "ack").put("id", id)
                    .put("receivedAt", data.readLong()).toString()
            } else if (bytes[0].toInt() == 2) {
                require(size >= 8) { "Malformed session frame" }
                val data = DataInputStream(ByteArrayInputStream(bytes))
                data.readByte()
                val seq = data.readInt()
                require(seq == receiveSequence)
                val mask = data.readUnsignedShort()
                require(mask ushr fields.size == 0)
                val value = JSONObject(CompactWire.decode(data.readBytes()))
                fields.forEachIndexed { i, key ->
                    if (mask and (1 shl i) != 0) {
                        require(!value.has(key) && received.containsKey(key))
                        value.put(key, received.getValue(key))
                    }
                }
                check(receiveSequence < Int.MAX_VALUE)
                receiveSequence++
                value.toString()
            } else CompactWire.decode(bytes).also {
                runCatching { JSONObject(it) }.getOrNull()?.let { obj -> remember(received, obj) }
            }
        }
        rx.addAndGet(actual.toLong()); CompactWire.receivedBytes.addAndGet(actual.toLong())
        if (SnetraPacketCodec.isSnetraPacket(result)) {
            val id = SnetraPacketCodec.extractId(result)
            val isMessage = id != null
            if (isMessage && !incomingIds.containsKey(id)) {
                check(incomingIndex < Int.MAX_VALUE)
                incomingIds[id!!] = incomingIndex++
                if (incomingIds.size > 4096) incomingIds.entries.minByOrNull { it.value }?.let { incomingIds.remove(it.key) }
            }
            if (!isMessage) controlRx.addAndGet(actual.toLong())
            decodeNanos.addAndGet(System.nanoTime() - started)
            return result
        }
        val decoded = runCatching { JSONObject(SemanticTextCodec.decode(result)) }.getOrNull()
        if (decoded != null) {
            remember(received, decoded)
            val type = decoded.optString("type")
            if ((type == "message" || type == "sealed-message") && !incomingIds.containsKey(decoded.optString("id"))) {
                check(incomingIndex < Int.MAX_VALUE)
                incomingIds[decoded.getString("id")] = incomingIndex++
                if (incomingIds.size > 4096) incomingIds.entries.minByOrNull { it.value }?.let { incomingIds.remove(it.key) }
            }
            if (type != "message" && type != "sealed-message") controlRx.addAndGet(actual.toLong())
        }
        decodeNanos.addAndGet(System.nanoTime() - started)
        return result
    }

    private fun remember(cache: MutableMap<String, Any>, value: JSONObject) {
        fields.forEach { if (value.has(it)) cache[it] = value.get(it) }
        if (value.optString("type") == "hello") {
            if (value.has("publicKey")) cache["senderKey"] = value.get("publicKey")
            if (value.has("node")) cache["origin"] = value.get("node")
            if (value.has("name")) cache["originName"] = value.get("name")
        }
    }

    @Synchronized
    fun reset() {
        sent.clear()
        received.clear()
        sendSequence = 0
        receiveSequence = 0
    }

    fun snapshot(): String = "tx=${tx.get()} rx=${rx.get()} controlTx=${controlTx.get()} controlRx=${controlRx.get()} framingTx=${headerTx.get()} retryTx=${retransmittedTx.get()} encodeNs=${encodeNanos.get()} decodeNs=${decodeNanos.get()} socketWriteNs=${writeNanos.get()}"
}
