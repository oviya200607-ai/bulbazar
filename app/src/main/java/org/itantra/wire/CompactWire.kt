package org.itantra.wire

import org.json.JSONArray
import org.json.JSONObject
import java.io.*
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.Inflater
import java.util.concurrent.atomic.AtomicLong

/** Independent lossless Android wire codec. No STCTS source or model weights are used.
 * Negotiated after a legacy hello; preserves all text, numbers, encryption and routing fields.
 */
object CompactWire {
    const val CAPABILITY = "itantra-binary-1"
    private const val LIMIT = 65534
    private val words = listOf("v", "type", "id", "text", "src", "dst", "priority", "sentAt", "origin", "originName",
        "hop", "maxHops", "to", "toName", "semantic", "schema", "intent", "confidence", "entities", "flags", "compactBytes",
        "node", "name", "language", "publicKey", "role", "receivedAt", "readAt", "senderKey", "iv", "ciphertext", "contacts",
        "location", "latitude", "longitude", "accuracy", "timestamp", "locationAt", "wire", "message", "hello", "ack", "probe",
        "probe-reply", "sealed-message", "directory", "read", "NORMAL", "EMERGENCY", "en", "hi", "ta", "te", "ml", "kn",
        "bn", "mr", "gu", "pa", "or", "*", "Everyone", "rescue", "phone", CAPABILITY)
    private val codes = words.withIndex().associate { it.value to it.index }
    val sentBytes = AtomicLong()
    val receivedBytes = AtomicLong()
    val legacyEquivalentBytes = AtomicLong()
    val binaryFrames = AtomicLong()

    fun encode(json: String, binaryStrings: Boolean = false): ByteArray {
        require(json.toByteArray(Charsets.UTF_8).size <= LIMIT)
        val bytes = ByteArrayOutputStream().also { writeValue(DataOutputStream(it), JSONObject(json), 0, binaryStrings) }.toByteArray()
        require(bytes.size <= LIMIT)
        val deflater = Deflater(6, true)
        val compressed = try {
            deflater.setInput(bytes); deflater.finish()
            val out = ByteArrayOutputStream(); val buffer = ByteArray(1024)
            while (!deflater.finished()) { val count = deflater.deflate(buffer); require(count > 0); out.write(buffer, 0, count) }
            out.toByteArray()
        } finally { deflater.end() }
        return if (compressed.size < bytes.size) byteArrayOf(1) + compressed else byteArrayOf(0) + bytes
    }

    fun decode(packet: ByteArray): String {
        require(packet.isNotEmpty() && packet.size <= LIMIT)
        val bytes = when (packet[0].toInt()) {
            0 -> packet.copyOfRange(1, packet.size)
            1 -> {
                val inflater = Inflater(true)
                try {
                    inflater.setInput(packet, 1, packet.size - 1)
                    val out = ByteArrayOutputStream(); val buffer = ByteArray(1024)
                    while (!inflater.finished()) {
                        val count = inflater.inflate(buffer)
                        require(count > 0) { "Truncated compressed packet" }
                        require(out.size() + count <= LIMIT) { "Expanded packet too large" }
                        out.write(buffer, 0, count)
                    }
                    require(inflater.remaining == 0)
                    out.toByteArray()
                } finally { inflater.end() }
            }
            else -> error("Unsupported wire format")
        }
        val input = DataInputStream(ByteArrayInputStream(bytes))
        val value = readValue(input, 0) as? JSONObject ?: error("Expected object")
        require(input.available() == 0) { "Trailing packet data" }
        return value.toString()
    }

    fun write(output: DataOutputStream, legacy: String, compact: Boolean, plainJson: () -> String): Int {
        val old = ByteArrayOutputStream().also { DataOutputStream(it).writeUTF(legacy) }.toByteArray()
        val encoded = if (compact) encode(plainJson()) else null
        val actual = if (encoded != null && encoded.size + 4 < old.size && encoded.size <= LIMIT) {
            output.writeShort(0); output.writeShort(encoded.size); output.write(encoded)
            binaryFrames.incrementAndGet(); encoded.size + 4
        } else { output.write(old); old.size }
        sentBytes.addAndGet(actual.toLong()); legacyEquivalentBytes.addAndGet(old.size.toLong())
        return actual
    }

    fun read(input: DataInputStream): String {
        val length = input.readUnsignedShort()
        return if (length == 0) {
            val size = input.readUnsignedShort(); require(size in 1..LIMIT)
            val bytes = ByteArray(size); input.readFully(bytes)
            receivedBytes.addAndGet((size + 4).toLong()); decode(bytes)
        } else {
            val bytes = ByteArray(length + 2); bytes[0] = (length ushr 8).toByte(); bytes[1] = length.toByte()
            input.readFully(bytes, 2, length); receivedBytes.addAndGet(bytes.size.toLong())
            DataInputStream(ByteArrayInputStream(bytes)).readUTF()
        }
    }

    private fun writeValue(out: DataOutputStream, value: Any?, depth: Int, binaryStrings: Boolean = false) {
        require(depth <= 16)
        when (value) {
            null, JSONObject.NULL -> out.writeByte(0)
            false -> out.writeByte(1)
            true -> out.writeByte(2)
            is Byte, is Short, is Int, is Long -> { out.writeByte(3); val n = (value as Number).toLong(); writeVar(out, (n shl 1) xor (n shr 63)) }
            is Number -> { out.writeByte(4); out.writeDouble(value.toDouble()) }
            is String -> {
                val code = codes[value]
                val binary = if (binaryStrings && value.length >= 16) runCatching {
                    java.util.Base64.getDecoder().decode(value).takeIf { java.util.Base64.getEncoder().encodeToString(it) == value }
                }.getOrNull() else null
                val uuid = if (value.length == 36) runCatching { UUID.fromString(value) }.getOrNull()?.takeIf { it.toString() == value } else null
                when {
                    code != null -> { out.writeByte(8); writeVar(out, code.toLong()) }
                    uuid != null -> { out.writeByte(9); out.writeLong(uuid.mostSignificantBits); out.writeLong(uuid.leastSignificantBits) }
                    binary != null -> { out.writeByte(10); writeVar(out, binary.size.toLong()); out.write(binary) }
                    else -> { out.writeByte(5); val data = value.toByteArray(Charsets.UTF_8); writeVar(out, data.size.toLong()); out.write(data) }
                }
            }
            is JSONObject -> {
                out.writeByte(6); writeVar(out, value.length().toLong())
                value.keys().forEach { key -> writeValue(out, key, depth + 1); writeValue(out, value.get(key), depth + 1, binaryStrings) }
            }
            is JSONArray -> { out.writeByte(7); writeVar(out, value.length().toLong()); for (i in 0 until value.length()) writeValue(out, value.get(i), depth + 1, binaryStrings) }
            else -> error("Unsupported JSON value")
        }
    }
    private fun readValue(input: DataInputStream, depth: Int): Any {
        require(depth <= 16)
        return when (input.readUnsignedByte()) {
            0 -> JSONObject.NULL
            1 -> false
            2 -> true
            3 -> readVar(input).let { (it ushr 1) xor -(it and 1) }
            4 -> input.readDouble().also { require(it.isFinite()) }
            5 -> { val n = readVar(input); require(n in 0..LIMIT.toLong() && n <= input.available()); val bytes = ByteArray(n.toInt()); input.readFully(bytes); bytes.toString(Charsets.UTF_8) }
            6 -> { val n = readVar(input); require(n in 0..4096); JSONObject().apply { repeat(n.toInt()) {
                val key = readValue(input, depth + 1) as? String ?: error("Invalid object key")
                require(!has(key)); put(key, readValue(input, depth + 1))
            } } }
            7 -> { val n = readVar(input); require(n in 0..4096); JSONArray().apply { repeat(n.toInt()) { put(readValue(input, depth + 1)) } } }
            8 -> { val code = readVar(input); require(code >= 0 && code < words.size); words[code.toInt()] }
            9 -> UUID(input.readLong(), input.readLong()).toString()
            10 -> { val n = readVar(input); require(n in 0..LIMIT.toLong() && n <= input.available()); val bytes = ByteArray(n.toInt()); input.readFully(bytes); java.util.Base64.getEncoder().encodeToString(bytes) }
            else -> error("Invalid value tag")
        }
    }
    private fun writeVar(out: DataOutputStream, value: Long) {
        var n = value
        while (n and -128L != 0L) { out.writeByte((n.toInt() and 127) or 128); n = n ushr 7 }
        out.writeByte(n.toInt())
    }
    private fun readVar(input: DataInputStream): Long {
        var n = 0L
        for (shift in 0..63 step 7) {
            val b = input.readUnsignedByte()
            if (shift == 63) require(b <= 1)
            n = n or ((b and 127).toLong() shl shift)
            if (b and 128 == 0) return n
        }
        error("Invalid integer")
    }
}
