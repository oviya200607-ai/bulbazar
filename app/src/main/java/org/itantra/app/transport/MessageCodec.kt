package org.itantra.app.transport

import org.itantra.app.model.MessagePriority
import org.itantra.app.model.RadioMessage
import org.itantra.app.model.SemanticIntent
import org.itantra.app.model.SemanticPayload
import org.itantra.wire.SnetraPacketCodec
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
        binarySpeech: Boolean = false,
        stcts: Boolean = false,
    ): String {
        val recipientId = requireNotNull(message.recipientId) { "Sealed packets require one recipient" }
        val context = sealedContext(message.id, originId, recipientId)
        val plaintext = encode(message, originId, originName, hopCount = 0, maxHops = maxHops)
        val sealed = crypto.seal(plaintext, recipientPublicKey, context, binarySpeech, stcts)
        return SnetraPacketCodec.encodeSealedToString(
            id = message.id,
            sentAtMs = message.sentAtMs,
            originId = originId,
            recipientId = recipientId,
            hopCount = 0,
            maxHops = maxHops.coerceIn(1, 8),
            senderPublicKey = crypto.publicKey,
            payload = sealed,
        )
    }

    fun encode(frame: WireFrame.SealedMessage, hopCount: Int): String = SnetraPacketCodec.encodeSealedToString(
        id = frame.id,
        sentAtMs = frame.sentAtMs,
        originId = frame.originId,
        recipientId = frame.recipientId,
        hopCount = hopCount.coerceAtLeast(0),
        maxHops = frame.maxHops.coerceIn(1, 8),
        senderPublicKey = frame.senderPublicKey,
        payload = frame.payload,
    )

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
    ): String = SnetraPacketCodec.encodeMessageToString(
        id = id,
        text = text,
        sourceLanguage = sourceLanguage,
        targetLanguage = targetLanguage,
        priority = priority,
        sentAtMs = sentAtMs,
        originId = originId,
        originName = originName,
        hopCount = hopCount,
        maxHops = maxHops,
        semantic = semantic,
        recipientId = recipientId,
        recipientName = recipientName,
    )

    fun encodeAcknowledgement(messageId: String): String =
        SnetraPacketCodec.encodeAckToString(messageId)

    fun encodeReadReceipt(messageId: String, readAtMs: Long = System.currentTimeMillis()): String =
        SnetraPacketCodec.encodeReadReceiptToString(messageId, readAtMs)

    fun encodeHello(nodeId: String, name: String, languageCode: String, publicKey: String? = null, role: String = "phone"): String = JSONObject().apply {
        put("v", if (publicKey == null) 3 else 4)
        put("type", "hello")
        put("node", nodeId)
        put("name", name)
        put("language", languageCode)
        if (role != "phone" && role.isNotBlank()) put("role", role)
        publicKey?.let { put("publicKey", it) }
        put("wire", org.itantra.wire.CompactWire.CAPABILITY)
        put("session", org.itantra.wire.SessionWire.CAPABILITY)
        put("speech", org.itantra.wire.BinarySpeechPayload.CAPABILITY)
        if (org.itantra.stcts.BrotliNative.available) put("stcts", org.itantra.stcts.StctsSpeechCodec.CAPABILITY)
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
                    if (contact.binarySpeech) put("speech", org.itantra.wire.BinarySpeechPayload.CAPABILITY)
                    if (contact.stcts) put("stcts", org.itantra.stcts.StctsSpeechCodec.CAPABILITY)
                })
            }
        })
    }.toString()

    fun encodeProbe(id: String, sentAtMs: Long): String =
        SnetraPacketCodec.encodeProbeToString(id, sentAtMs)

    fun encodeProbeReply(id: String, sentAtMs: Long): String =
        SnetraPacketCodec.encodeProbeReplyToString(id, sentAtMs)

    fun encodeLocateControl(
        action: String,
        sessionId: String,
        originId: String,
        rssi: Int? = null,
        timestampMs: Long = System.currentTimeMillis(),
    ): String = JSONObject().apply {
        put("v", 3)
        put("type", "locate")
        put("action", action)
        put("sessionId", sessionId)
        put("originId", originId)
        put("ts", timestampMs)
        rssi?.let { put("rssi", it) }
    }.toString()

    fun encodeDisconnect(nodeId: String, reason: String = "user"): String = JSONObject().apply {
        put("v", 3)
        put("type", "disconnect")
        put("node", nodeId)
        put("reason", reason)
    }.toString()

    fun decodeFrame(raw: String): WireFrame {
        if (SnetraPacketCodec.isSnetraPacket(raw)) {
            val frame = SnetraPacketCodec.decodeFrame(raw)
            if (frame != null) return frame
        }
        val decodedRaw = PacketCompression.decode(raw)
        val json = JSONObject(decodedRaw)
        val version = json.optInt("v", 1)
        require(version in 1..4) { "Unsupported packet version" }
        when (json.optString("type", "message")) {
            "disconnect" -> return WireFrame.Disconnect(json.optString("node", "unknown"), json.optString("reason", "user"))
            "speech-done" -> return WireFrame.SpeechCompletion(json.getString("id"))
            "ack" -> return WireFrame.Acknowledgement(json.getString("id"), json.getLong("receivedAt"))
            "read" -> return WireFrame.ReadReceipt(json.getString("id"), json.getLong("readAt"))
            "hello" -> return WireFrame.Hello(
                json.getString("node"), json.optString("name", "iTantra phone"), json.optString("language", "en"),
                json.optString("publicKey").takeIf { it.isNotBlank() }, json.optString("role", "phone"),
                json.optString("wire") == org.itantra.wire.CompactWire.CAPABILITY,
                json.optString("session") == org.itantra.wire.SessionWire.CAPABILITY,
                json.optString("speech") == org.itantra.wire.BinarySpeechPayload.CAPABILITY,
                json.optString("stcts") == org.itantra.stcts.StctsSpeechCodec.CAPABILITY,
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
                            item.optString("language", "en"),
                            publicKey = item.optString("publicKey").takeIf { it.isNotBlank() },
                            binarySpeech = item.optString("speech") == org.itantra.wire.BinarySpeechPayload.CAPABILITY,
                            stcts = item.optString("stcts") == org.itantra.stcts.StctsSpeechCodec.CAPABILITY,
                        ))
                    }
                })
            }
            "probe" -> return WireFrame.Probe(json.getString("id"), json.getLong("sentAt"))
            "probe-reply" -> return WireFrame.ProbeReply(json.getString("id"), json.getLong("sentAt"))
            "image-chunk" -> return WireFrame.ImageChunk(RescueImageCodec.decodeChunkFromWire(json))
            "image-ack" -> return WireFrame.ImageAck(RescueImageCodec.decodeAckFromWire(json))
            "locate" -> return WireFrame.LocateControl(
                action = json.getString("action"),
                sessionId = json.getString("sessionId"),
                originId = json.getString("originId"),
                timestampMs = json.optLong("ts", System.currentTimeMillis()),
                rssi = if (json.has("rssi") && !json.isNull("rssi")) json.getInt("rssi") else null,
            )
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
    fun encode(raw: String): String = org.itantra.wire.SemanticTextCodec.encode(raw)
    fun decode(wire: String): String = org.itantra.wire.SemanticTextCodec.decode(wire)
}

sealed interface WireFrame {
    data class Disconnect(val nodeId: String, val reason: String = "user") : WireFrame
    data class SpeechCompletion(val id: String) : WireFrame
    data class Message(val packet: IncomingPacket) : WireFrame
    data class Acknowledgement(val messageId: String, val receivedAtMs: Long) : WireFrame
    data class ReadReceipt(val messageId: String, val readAtMs: Long) : WireFrame
    data class Hello(
        val nodeId: String,
        val name: String,
        val languageCode: String,
        val publicKey: String? = null,
        val role: String = "phone",
        val compactWire: Boolean = false,
        val sessionWire: Boolean = false,
        val binarySpeech: Boolean = false,
        val stcts: Boolean = false,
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
    data class ImageChunk(val packet: ImageChunkPacket) : WireFrame
    data class ImageAck(val packet: ImageAckPacket) : WireFrame
    data class LocateControl(
        val action: String,
        val sessionId: String,
        val originId: String,
        val timestampMs: Long = System.currentTimeMillis(),
        val rssi: Int? = null,
    ) : WireFrame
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
    val conversationId: String? = null,
    val replyToMessageId: String? = null,
    val attachmentId: String? = null,
    val mediaUrl: String? = null,
    val mediaMimeType: String? = null,
    val messageType: String? = null,
    val senderRole: String? = null,
)
