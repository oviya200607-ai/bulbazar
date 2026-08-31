package org.itantra.app.transport

import org.itantra.app.model.MessagePriority
import org.itantra.app.model.RadioMessage
import org.itantra.app.model.SemanticIntent
import org.itantra.app.model.SemanticPayload
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.Inflater

object MessageCodec {
    fun encode(
        message: RadioMessage,
        originId: String = "local",
        originName: String = "iTantra phone",
        hopCount: Int = 0,
        maxHops: Int = 4,
    ): String = encodeFields(
        id = message.id,
        text = message.text,
        sourceLanguage = message.sourceLanguage,
        targetLanguage = message.targetLanguage,
        priority = message.priority,
        sentAtMs = message.sentAtMs,
        originId = originId,
        originName = originName,
        hopCount = hopCount,
        maxHops = maxHops,
        semantic = message.semantic,
        recipientId = message.recipientId,
        recipientName = message.recipientName,
    )

    fun encode(packet: IncomingPacket, hopCount: Int = packet.hopCount): String = encodeFields(
        id = packet.id,
        text = packet.text,
        sourceLanguage = packet.sourceLanguage,
        targetLanguage = packet.targetLanguage,
        priority = packet.priority,
        sentAtMs = packet.sentAtMs,
        originId = packet.originId,
        originName = packet.originName,
        hopCount = hopCount,
        maxHops = packet.maxHops,
        semantic = packet.semantic,
        recipientId = packet.recipientId,
        recipientName = packet.recipientName,
    )

    fun encodeSealed(
        message: RadioMessage,
        originId: String,
        originName: String,
        recipientPublicKey: String,
        crypto: NodeCrypto,
        maxHops: Int = 4,
    ): String {
        val recipientId = requireNotNull(message.recipientId) { "Sealed packets require one recipient" }
        val context = sealedContext(message.id, originId, recipientId)
        val plaintext = encode(message, originId, originName, hopCount = 0, maxHops = maxHops)
        val sealed = crypto.seal(plaintext, recipientPublicKey, context)
        return JSONObject().apply {
            put("v", 4)
            put("type", "sealed-message")
            put("id", message.id)
            put("sentAt", message.sentAtMs)
            put("origin", originId)
            put("to", recipientId)
            put("hop", 0)
            put("maxHops", maxHops.coerceIn(1, 8))
            put("senderKey", crypto.publicKey)
            put("iv", sealed.iv)
            put("ciphertext", sealed.ciphertext)
        }.toString()
    }

    fun encode(frame: WireFrame.SealedMessage, hopCount: Int): String = JSONObject().apply {
        put("v", 4)
        put("type", "sealed-message")
        put("id", frame.id)
        put("sentAt", frame.sentAtMs)
        put("origin", frame.originId)
        put("to", frame.recipientId)
        put("hop", hopCount.coerceAtLeast(0))
        put("maxHops", frame.maxHops.coerceIn(1, 8))
        put("senderKey", frame.senderPublicKey)
        put("iv", frame.payload.iv)
        put("ciphertext", frame.payload.ciphertext)
    }.toString()

    fun open(frame: WireFrame.SealedMessage, crypto: NodeCrypto): WireFrame.Message {
        val plaintext = crypto.open(
            frame.payload,
            frame.senderPublicKey,
            sealedContext(frame.id, frame.originId, frame.recipientId),
        )
        return decodeFrame(plaintext) as? WireFrame.Message
            ?: error("Sealed payload was not a message")
    }

    private fun encodeFields(
        id: String,
        text: String,
        sourceLanguage: String,
        targetLanguage: String,
        priority: MessagePriority,
        sentAtMs: Long,
        originId: String,
        originName: String,
        hopCount: Int,
        maxHops: Int,
        semantic: SemanticPayload?,
        recipientId: String?,
        recipientName: String,
    ): String = PacketCompression.encode(JSONObject().apply {
        put("v", 3)
        put("type", "message")
        put("id", id)
        put("text", text)
        put("src", sourceLanguage)
        put("dst", targetLanguage)
        put("priority", priority.name)
        put("sentAt", sentAtMs)
        put("origin", originId)
        put("originName", originName)
        put("hop", hopCount.coerceAtLeast(0))
        put("maxHops", maxHops.coerceIn(1, 8))
        put("to", recipientId ?: "*")
        put("toName", recipientName)
        semantic?.let { payload ->
            put("semantic", JSONObject().apply {
                put("schema", payload.schemaVersion)
                put("intent", payload.intent.wireCode)
                put("confidence", payload.confidence.toDouble())
                put("entities", JSONObject(payload.entities))
                put("flags", JSONArray(payload.safetyFlags.toList()))
                put("compactBytes", payload.compactBytes)
            })
        }
    }.toString())

    fun encodeAcknowledgement(messageId: String): String = JSONObject().apply {
        put("v", 3)
        put("type", "ack")
        put("id", messageId)
        put("receivedAt", System.currentTimeMillis())
    }.toString()

    fun encodeReadReceipt(messageId: String, readAtMs: Long = System.currentTimeMillis()): String = JSONObject().apply {
        put("v", 4)
        put("type", "read")
        put("id", messageId)
        put("readAt", readAtMs)
    }.toString()

    fun encodeHello(nodeId: String, name: String, languageCode: String, publicKey: String? = null): String = JSONObject().apply {
        put("v", if (publicKey == null) 3 else 4)
        put("type", "hello")
        put("node", nodeId)
        put("name", name)
        put("language", languageCode)
        publicKey?.let { put("publicKey", it) }
    }.toString()

    fun encodeDirectory(contacts: List<DirectContact>): String = JSONObject().apply {
        put("v", 3)
        put("type", "directory")
        put("contacts", JSONArray().apply {
            contacts.forEach { contact ->
                put(JSONObject().apply {
                    put("id", contact.id)
                    put("name", contact.name)
                    put("language", contact.languageCode)
                    contact.publicKey?.let { put("publicKey", it) }
                })
            }
        })
    }.toString()

    fun encodeProbe(id: String, sentAtMs: Long): String = JSONObject().apply {
        put("v", 3)
        put("type", "probe")
        put("id", id)
        put("sentAt", sentAtMs)
    }.toString()

    fun encodeProbeReply(id: String, sentAtMs: Long): String = JSONObject().apply {
        put("v", 3)
        put("type", "probe-reply")
        put("id", id)
        put("sentAt", sentAtMs)
    }.toString()

    fun decodeFrame(raw: String): WireFrame {
        val decodedRaw = PacketCompression.decode(raw)
        val json = JSONObject(decodedRaw)
        val version = json.optInt("v", 1)
        require(version in 1..4) { "Unsupported packet version" }
        when (json.optString("type", "message")) {
            "ack" -> return WireFrame.Acknowledgement(json.getString("id"), json.getLong("receivedAt"))
            "read" -> return WireFrame.ReadReceipt(json.getString("id"), json.getLong("readAt"))
            "hello" -> return WireFrame.Hello(
                json.getString("node"), json.optString("name", "iTantra phone"), json.optString("language", "hi"),
                json.optString("publicKey").takeIf { it.isNotBlank() }, json.optString("role", "phone"),
            )
            "sealed-message" -> return WireFrame.SealedMessage(
                id = json.getString("id"),
                sentAtMs = json.getLong("sentAt"),
                originId = json.getString("origin"),
                recipientId = json.getString("to"),
                hopCount = json.optInt("hop", 0).coerceAtLeast(0),
                maxHops = json.optInt("maxHops", 1).coerceIn(1, 8),
                senderPublicKey = json.getString("senderKey"),
                payload = SealedPayload(json.getString("iv"), json.getString("ciphertext")),
            )
            "directory" -> {
                val values = json.optJSONArray("contacts") ?: JSONArray()
                return WireFrame.Directory(buildList {
                    repeat(values.length()) { index ->
                        val item = values.optJSONObject(index) ?: return@repeat
                        add(DirectContact(
                            item.getString("id"),
                            item.optString("name", "iTantra phone"),
                            item.optString("language", "hi"),
                            publicKey = item.optString("publicKey").takeIf { it.isNotBlank() },
                        ))
                    }
                })
            }
            "probe" -> return WireFrame.Probe(json.getString("id"), json.getLong("sentAt"))
            "probe-reply" -> return WireFrame.ProbeReply(json.getString("id"), json.getLong("sentAt"))
        }
        val semanticJson = json.optJSONObject("semantic")
        val semantic = semanticJson?.let { value ->
            val entityJson = value.optJSONObject("entities") ?: JSONObject()
            val entities = buildMap {
                val keys = entityJson.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    put(key, entityJson.optString(key))
                }
            }
            val flagJson = value.optJSONArray("flags") ?: JSONArray()
            val flags = buildSet {
                repeat(flagJson.length()) { index -> add(flagJson.optString(index)) }
            }
            SemanticPayload(
                schemaVersion = value.optInt("schema", 1),
                intent = SemanticIntent.fromWireCode(value.optInt("intent", 0)),
                confidence = value.optDouble("confidence", 0.0).toFloat().coerceIn(0f, 1f),
                entities = entities,
                safetyFlags = flags,
                compactBytes = value.optInt("compactBytes", 0).coerceAtLeast(0),
            )
        }
        return WireFrame.Message(IncomingPacket(
            id = json.getString("id"),
            text = json.getString("text"),
            sourceLanguage = json.getString("src"),
            targetLanguage = json.getString("dst"),
            priority = MessagePriority.valueOf(json.optString("priority", "NORMAL")),
            sentAtMs = json.getLong("sentAt"),
            packetBytes = raw.toByteArray(Charsets.UTF_8).size,
            originId = json.optString("origin", "legacy"),
            originName = json.optString("originName", "iTantra phone"),
            hopCount = json.optInt("hop", 0).coerceAtLeast(0),
            maxHops = json.optInt("maxHops", 1).coerceIn(1, 8),
            semantic = semantic,
            recipientId = json.optString("to", "*").takeUnless { it == "*" },
            recipientName = json.optString("toName", "Everyone"),
        ))
    }

    private fun sealedContext(id: String, originId: String, recipientId: String) = "$id|$originId|$recipientId"
}

/** Deflate only when it produces a smaller radio frame; decoding is bounded against zip bombs. */
object PacketCompression {
    private const val PREFIX = "~z1:"
    private const val MINIMUM_INPUT_BYTES = 320
    private const val MAXIMUM_DECOMPRESSED_BYTES = 64 * 1024

    fun encode(raw: String): String {
        val input = raw.toByteArray(Charsets.UTF_8)
        if (input.size < MINIMUM_INPUT_BYTES) return raw
        val deflater = Deflater(Deflater.BEST_SPEED, true)
        return try {
            deflater.setInput(input)
            deflater.finish()
            val output = ByteArrayOutputStream(input.size / 2)
            val buffer = ByteArray(1024)
            while (!deflater.finished()) {
                val count = deflater.deflate(buffer)
                if (count <= 0) break
                output.write(buffer, 0, count)
            }
            val candidate = PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(output.toByteArray())
            if (candidate.toByteArray(Charsets.UTF_8).size + 8 < input.size) candidate else raw
        } finally {
            deflater.end()
        }
    }

    fun decode(wire: String): String {
        if (!wire.startsWith(PREFIX)) return wire
        val compressed = Base64.getUrlDecoder().decode(wire.substring(PREFIX.length))
        val inflater = Inflater(true)
        return try {
            inflater.setInput(compressed)
            val output = ByteArrayOutputStream(compressed.size * 2)
            val buffer = ByteArray(1024)
            while (!inflater.finished()) {
                val count = inflater.inflate(buffer)
                if (count == 0) {
                    require(inflater.needsInput()) { "Invalid compressed packet" }
                    break
                }
                require(output.size() + count <= MAXIMUM_DECOMPRESSED_BYTES) { "Packet exceeds decompression limit" }
                output.write(buffer, 0, count)
            }
            output.toString(Charsets.UTF_8.name())
        } finally {
            inflater.end()
        }
    }
}

sealed interface WireFrame {
    data class Message(val packet: IncomingPacket) : WireFrame
    data class Acknowledgement(val messageId: String, val receivedAtMs: Long) : WireFrame
    data class ReadReceipt(val messageId: String, val readAtMs: Long) : WireFrame
    data class Hello(
        val nodeId: String,
        val name: String,
        val languageCode: String,
        val publicKey: String? = null,
        val role: String = "phone",
    ) : WireFrame
    data class Directory(val contacts: List<DirectContact>) : WireFrame
    data class SealedMessage(
        val id: String,
        val sentAtMs: Long,
        val originId: String,
        val recipientId: String,
        val hopCount: Int,
        val maxHops: Int,
        val senderPublicKey: String,
        val payload: SealedPayload,
    ) : WireFrame
    data class Probe(val id: String, val sentAtMs: Long) : WireFrame
    data class ProbeReply(val id: String, val sentAtMs: Long) : WireFrame
}

data class IncomingPacket(
    val id: String,
    val text: String,
    val sourceLanguage: String,
    val targetLanguage: String,
    val priority: MessagePriority,
    val sentAtMs: Long,
    val packetBytes: Int,
    val originId: String,
    val originName: String,
    val hopCount: Int,
    val maxHops: Int,
    val semantic: SemanticPayload? = null,
    val recipientId: String? = null,
    val recipientName: String = "Everyone",
)
