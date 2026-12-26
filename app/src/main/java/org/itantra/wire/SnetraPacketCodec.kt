package org.itantra.wire

import org.itantra.app.model.MessagePriority
import org.itantra.app.model.RadioMessage
import org.itantra.app.model.SemanticPayload
import org.itantra.app.semantic.SemanticCompactCodec
import org.itantra.app.transport.DirectContact
import org.itantra.app.transport.IncomingPacket
import org.itantra.app.transport.SealedPayload
import org.itantra.app.transport.WireFrame
import org.itantra.stcts.BrotliNative
import java.io.*
import java.util.Base64
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * S-NeTRA Binary Protocol Codec.
 * Lossless, zero-JSON binary packetization for speech-to-text, Wi-Fi Direct transport,
 * and text-to-speech sharing. Drastically reduces wire overhead to achieve ultra-low bitrate.
 */
object SnetraPacketCodec {
    const val PREFIX = "~sn1:"
    val MAGIC = byteArrayOf(0x53.toByte(), 0x4E.toByte()) // 'S', 'N' (S-NeTRA)
    const val VERSION: Byte = 1

    const val TYPE_MESSAGE: Byte = 1
    const val TYPE_SEALED_MESSAGE: Byte = 2
    const val TYPE_ACK: Byte = 3
    const val TYPE_READ_RECEIPT: Byte = 4
    const val TYPE_HELLO: Byte = 5
    const val TYPE_SPEECH_DONE: Byte = 6
    const val TYPE_DIRECTORY: Byte = 7
    const val TYPE_PROBE: Byte = 8
    const val TYPE_PROBE_REPLY: Byte = 9
    const val TYPE_IMAGE_CHUNK: Byte = 10
    const val TYPE_IMAGE_ACK: Byte = 11

    private val LANGUAGE_MAP = mapOf(
        "en" to 1.toByte(), "hi" to 2.toByte(), "ta" to 3.toByte(), "te" to 4.toByte(),
        "ml" to 5.toByte(), "kn" to 6.toByte(), "bn" to 7.toByte(), "mr" to 8.toByte(),
        "gu" to 9.toByte(), "pa" to 10.toByte(), "or" to 11.toByte()
    )
    private val REVERSE_LANGUAGE_MAP = LANGUAGE_MAP.entries.associate { it.value to it.key }

    fun isSnetraPacket(raw: String): Boolean =
        raw.startsWith(PREFIX) || (raw.length >= 8 && runCatching { isSnetraBinary(Base64.getUrlDecoder().decode(raw.take(8))) }.getOrDefault(false))

    fun isSnetraBinary(bytes: ByteArray): Boolean =
        bytes.size >= 4 && bytes[0] == MAGIC[0] && bytes[1] == MAGIC[1] && bytes[2] == VERSION

    fun toBinary(raw: String): ByteArray {
        require(raw.startsWith(PREFIX)) { "Not an S-NeTRA encoded string" }
        return Base64.getUrlDecoder().decode(raw.substring(PREFIX.length))
    }

    fun toPrefixString(bytes: ByteArray): String =
        PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    fun extractId(bytes: ByteArray): String? = runCatching {
        if (!isSnetraBinary(bytes) || bytes.size < 5) return null
        val input = DataInputStream(ByteArrayInputStream(bytes))
        input.skipBytes(4) // Magic (2) + Version (1) + Type (1)
        readId(input)
    }.getOrNull()

    fun extractId(raw: String): String? = runCatching {
        val bytes = if (raw.startsWith(PREFIX)) toBinary(raw) else return null
        extractId(bytes)
    }.getOrNull()

    // ------------------- ENCODING -------------------

    fun encodeMessage(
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
    ): ByteArray {
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use { out ->
            out.write(MAGIC)
            out.writeByte(VERSION.toInt())
            out.writeByte(TYPE_MESSAGE.toInt())

            writeId(out, id)
            out.writeLong(sentAtMs)
            out.writeByte(if (priority == MessagePriority.EMERGENCY) 1 else 0)
            writeLanguage(out, sourceLanguage)
            writeLanguage(out, targetLanguage)
            out.writeByte(hopCount.coerceIn(0, 255))
            out.writeByte(maxHops.coerceIn(1, 15))
            writeCompactString(out, originId)
            writeCompactString(out, originName)
            writeCompactString(out, recipientId ?: "*")
            writeCompactString(out, recipientName)

            // Semantic compact binary
            if (semantic != null) {
                val semBytes = runCatching { SemanticCompactCodec.encode(semantic) }.getOrNull()
                if (semBytes != null && semBytes.isNotEmpty()) {
                    out.writeShort(semBytes.size)
                    out.write(semBytes)
                } else {
                    out.writeShort(0)
                }
            } else {
                out.writeShort(0)
            }

            // Compressed or raw text
            val textBytes = text.toByteArray(Charsets.UTF_8)
            val (mode, uncompressedLen, payloadBytes) = compressText(textBytes)
            out.writeByte(mode.toInt())
            out.writeShort(uncompressedLen)
            if (mode.toInt() != 0) {
                out.writeShort(payloadBytes.size)
            }
            out.write(payloadBytes)
        }
        return buffer.toByteArray()
    }

    fun encodeMessage(message: RadioMessage, originId: String = "local", originName: String = "iTantra phone", hopCount: Int = 0, maxHops: Int = 4): ByteArray =
        encodeMessage(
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

    fun encodeSealed(
        id: String,
        sentAtMs: Long,
        originId: String,
        recipientId: String,
        hopCount: Int,
        maxHops: Int,
        senderPublicKey: String,
        payload: SealedPayload,
    ): ByteArray {
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use { out ->
            out.write(MAGIC)
            out.writeByte(VERSION.toInt())
            out.writeByte(TYPE_SEALED_MESSAGE.toInt())

            writeId(out, id)
            out.writeLong(sentAtMs)
            out.writeByte(hopCount.coerceIn(0, 255))
            out.writeByte(maxHops.coerceIn(1, 15))
            writeCompactString(out, originId)
            writeCompactString(out, recipientId)

            val senderKeyBytes = senderPublicKey.toByteArray(Charsets.UTF_8)
            out.writeShort(senderKeyBytes.size)
            out.write(senderKeyBytes)

            val ivBytes = payload.iv.toByteArray(Charsets.UTF_8)
            out.writeShort(ivBytes.size)
            out.write(ivBytes)

            val cipherBytes = payload.ciphertext.toByteArray(Charsets.UTF_8)
            out.writeInt(cipherBytes.size)
            out.write(cipherBytes)
        }
        return buffer.toByteArray()
    }

    fun encodeAck(messageId: String, receivedAtMs: Long): ByteArray {
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use { out ->
            out.write(MAGIC)
            out.writeByte(VERSION.toInt())
            out.writeByte(TYPE_ACK.toInt())
            writeId(out, messageId)
            out.writeLong(receivedAtMs)
        }
        return buffer.toByteArray()
    }

    fun encodeReadReceipt(messageId: String, readAtMs: Long): ByteArray {
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use { out ->
            out.write(MAGIC)
            out.writeByte(VERSION.toInt())
            out.writeByte(TYPE_READ_RECEIPT.toInt())
            writeId(out, messageId)
            out.writeLong(readAtMs)
        }
        return buffer.toByteArray()
    }

    fun encodeHello(
        nodeId: String,
        name: String,
        languageCode: String,
        publicKey: String? = null,
        role: String = "phone",
        compactWire: Boolean = true,
        sessionWire: Boolean = true,
        binarySpeech: Boolean = true,
        stcts: Boolean = true,
    ): ByteArray {
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use { out ->
            out.write(MAGIC)
            out.writeByte(VERSION.toInt())
            out.writeByte(TYPE_HELLO.toInt())
            writeCompactString(out, nodeId)
            writeCompactString(out, name)
            writeLanguage(out, languageCode)
            writeCompactString(out, role)

            var flags = 0
            if (compactWire) flags = flags or 1
            if (sessionWire) flags = flags or 2
            if (binarySpeech) flags = flags or 4
            if (stcts) flags = flags or 8
            out.writeByte(flags)

            if (publicKey != null && publicKey.isNotBlank()) {
                val keyBytes = publicKey.toByteArray(Charsets.UTF_8)
                out.writeShort(keyBytes.size)
                out.write(keyBytes)
            } else {
                out.writeShort(0)
            }
        }
        return buffer.toByteArray()
    }

    fun encodeSpeechDone(id: String, ttsMs: Long, audioMs: Long): ByteArray {
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use { out ->
            out.write(MAGIC)
            out.writeByte(VERSION.toInt())
            out.writeByte(TYPE_SPEECH_DONE.toInt())
            writeId(out, id)
            out.writeInt(ttsMs.toInt())
            out.writeInt(audioMs.toInt())
        }
        return buffer.toByteArray()
    }

    fun encodeProbe(id: String, sentAtMs: Long): ByteArray {
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use { out ->
            out.write(MAGIC)
            out.writeByte(VERSION.toInt())
            out.writeByte(TYPE_PROBE.toInt())
            writeId(out, id)
            out.writeLong(sentAtMs)
        }
        return buffer.toByteArray()
    }

    fun encodeProbeReply(id: String, sentAtMs: Long): ByteArray {
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use { out ->
            out.write(MAGIC)
            out.writeByte(VERSION.toInt())
            out.writeByte(TYPE_PROBE_REPLY.toInt())
            writeId(out, id)
            out.writeLong(sentAtMs)
        }
        return buffer.toByteArray()
    }

    // ------------------- STRING WRAPPERS (FOR QUEUES) -------------------

    fun encodeMessageToString(message: RadioMessage, originId: String = "local", originName: String = "iTantra phone", hopCount: Int = 0, maxHops: Int = 4): String =
        toPrefixString(encodeMessage(message, originId, originName, hopCount, maxHops))

    fun encodeMessageToString(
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
    ): String = toPrefixString(
        encodeMessage(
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
    )

    fun encodeSealedToString(
        id: String,
        sentAtMs: Long,
        originId: String,
        recipientId: String,
        hopCount: Int,
        maxHops: Int,
        senderPublicKey: String,
        payload: SealedPayload,
    ): String = toPrefixString(encodeSealed(id, sentAtMs, originId, recipientId, hopCount, maxHops, senderPublicKey, payload))

    fun encodeAckToString(messageId: String, receivedAtMs: Long = System.currentTimeMillis()): String =
        toPrefixString(encodeAck(messageId, receivedAtMs))

    fun encodeReadReceiptToString(messageId: String, readAtMs: Long = System.currentTimeMillis()): String =
        toPrefixString(encodeReadReceipt(messageId, readAtMs))

    fun encodeHelloToString(nodeId: String, name: String, languageCode: String, publicKey: String? = null, role: String = "phone"): String =
        toPrefixString(encodeHello(nodeId, name, languageCode, publicKey, role))

    fun encodeSpeechDoneToString(id: String, ttsMs: Long, audioMs: Long): String =
        toPrefixString(encodeSpeechDone(id, ttsMs, audioMs))

    fun encodeProbeToString(id: String, sentAtMs: Long = System.currentTimeMillis()): String =
        toPrefixString(encodeProbe(id, sentAtMs))

    fun encodeProbeReplyToString(id: String, sentAtMs: Long = System.currentTimeMillis()): String =
        toPrefixString(encodeProbeReply(id, sentAtMs))

    fun encodeImageChunk(chunk: org.itantra.app.transport.ImageChunkPacket): ByteArray {
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use { out ->
            out.write(MAGIC)
            out.writeByte(VERSION.toInt())
            out.writeByte(TYPE_IMAGE_CHUNK.toInt())
            writeId(out, chunk.transferId)
            out.writeShort(chunk.chunkIndex)
            out.writeShort(chunk.totalChunks)
            out.writeInt(chunk.imageSize.toInt())
            out.writeLong(chunk.checksum)
            writeCompactString(out, chunk.senderId)
            writeCompactString(out, chunk.recipientId ?: "")
            out.writeShort(chunk.payload.size)
            out.write(chunk.payload)
        }
        return buffer.toByteArray()
    }

    fun encodeImageChunkToString(chunk: org.itantra.app.transport.ImageChunkPacket): String =
        toPrefixString(encodeImageChunk(chunk))

    fun encodeImageAck(transferId: String, chunkIndex: Int, senderId: String, recipientId: String?): ByteArray {
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use { out ->
            out.write(MAGIC)
            out.writeByte(VERSION.toInt())
            out.writeByte(TYPE_IMAGE_ACK.toInt())
            writeId(out, transferId)
            out.writeShort(chunkIndex)
            writeCompactString(out, senderId)
            writeCompactString(out, recipientId ?: "")
        }
        return buffer.toByteArray()
    }

    fun encodeImageAckToString(transferId: String, chunkIndex: Int, senderId: String, recipientId: String?): String =
        toPrefixString(encodeImageAck(transferId, chunkIndex, senderId, recipientId))

    // ------------------- DECODING -------------------

    fun decodeFrame(raw: String): WireFrame? = runCatching {
        val bytes = if (raw.startsWith(PREFIX)) toBinary(raw) else return null
        decodeFrame(bytes)
    }.getOrNull()

    fun decodeFrame(bytes: ByteArray): WireFrame {
        require(isSnetraBinary(bytes)) { "Invalid S-NeTRA packet header" }
        val input = DataInputStream(ByteArrayInputStream(bytes))
        input.skipBytes(3) // Magic (2) + Version (1)
        val type = input.readByte()

        return when (type) {
            TYPE_MESSAGE -> decodeMessage(input, bytes.size)
            TYPE_SEALED_MESSAGE -> decodeSealed(input)
            TYPE_ACK -> WireFrame.Acknowledgement(readId(input), input.readLong())
            TYPE_READ_RECEIPT -> WireFrame.ReadReceipt(readId(input), input.readLong())
            TYPE_HELLO -> decodeHello(input)
            TYPE_SPEECH_DONE -> WireFrame.SpeechCompletion(readId(input))
            TYPE_PROBE -> WireFrame.Probe(readId(input), input.readLong())
            TYPE_PROBE_REPLY -> WireFrame.ProbeReply(readId(input), input.readLong())
            TYPE_IMAGE_CHUNK -> decodeImageChunk(input)
            TYPE_IMAGE_ACK -> decodeImageAck(input)
            else -> error("Unsupported S-NeTRA packet type: $type")
        }
    }

    private fun decodeImageChunk(input: DataInputStream): WireFrame.ImageChunk {
        val transferId = readId(input)
        val chunkIndex = input.readShort().toInt() and 0xFFFF
        val totalChunks = input.readShort().toInt() and 0xFFFF
        val imageSize = input.readInt().toLong()
        val checksum = input.readLong()
        val senderId = readCompactString(input)
        val recipientId = readCompactString(input).takeIf { it.isNotBlank() }
        val payloadLen = input.readShort().toInt() and 0xFFFF
        val payload = ByteArray(payloadLen)
        input.readFully(payload)
        return WireFrame.ImageChunk(
            org.itantra.app.transport.ImageChunkPacket(
                transferId = transferId,
                chunkIndex = chunkIndex,
                totalChunks = totalChunks,
                imageSize = imageSize,
                checksum = checksum,
                senderId = senderId,
                recipientId = recipientId,
                payload = payload,
            )
        )
    }

    private fun decodeImageAck(input: DataInputStream): WireFrame.ImageAck {
        val transferId = readId(input)
        val chunkIndex = input.readShort().toInt() and 0xFFFF
        val senderId = readCompactString(input)
        val recipientId = readCompactString(input).takeIf { it.isNotBlank() }
        return WireFrame.ImageAck(
            org.itantra.app.transport.ImageAckPacket(
                transferId = transferId,
                chunkIndex = chunkIndex,
                senderId = senderId,
                recipientId = recipientId,
            )
        )
    }

    private fun decodeMessage(input: DataInputStream, totalBytes: Int): WireFrame.Message {
        val id = readId(input)
        val sentAtMs = input.readLong()
        val priorityByte = input.readByte()
        val priority = if (priorityByte.toInt() == 1) MessagePriority.EMERGENCY else MessagePriority.NORMAL
        val srcLang = readLanguage(input)
        val dstLang = readLanguage(input)
        val hopCount = input.readByte().toInt() and 0xFF
        val maxHops = input.readByte().toInt() and 0xFF
        val originId = readCompactString(input)
        val originName = readCompactString(input)
        val recipientIdStr = readCompactString(input)
        val recipientName = readCompactString(input)

        val semLength = input.readUnsignedShort()
        val semantic = if (semLength > 0) {
            val semBytes = ByteArray(semLength)
            input.readFully(semBytes)
            runCatching { SemanticCompactCodec.decode(semBytes) }.getOrNull()
        } else null

        val compressionMode = input.readByte().toInt()
        val originalTextLength = input.readUnsignedShort()
        val text = when (compressionMode) {
            1 -> {
                val compressedLength = input.readUnsignedShort()
                val compressed = ByteArray(compressedLength)
                input.readFully(compressed)
                if (BrotliNative.available) {
                    val decompressed = runCatching { BrotliNative.decompress(compressed, originalTextLength) }.getOrNull()
                    if (decompressed != null) {
                        String(decompressed, Charsets.UTF_8)
                    } else {
                        "[Compressed text error]"
                    }
                } else {
                    "[Brotli unavailable]"
                }
            }
            2 -> {
                val compressedLength = input.readUnsignedShort()
                val compressed = ByteArray(compressedLength)
                input.readFully(compressed)
                runCatching { String(inflate(compressed, originalTextLength), Charsets.UTF_8) }.getOrDefault("[Inflate error]")
            }
            else -> {
                val textBytes = ByteArray(originalTextLength)
                input.readFully(textBytes)
                String(textBytes, Charsets.UTF_8)
            }
        }

        return WireFrame.Message(
            IncomingPacket(
                id = id,
                text = text,
                sourceLanguage = srcLang,
                targetLanguage = dstLang,
                priority = priority,
                sentAtMs = sentAtMs,
                packetBytes = totalBytes,
                originId = originId,
                originName = originName,
                hopCount = hopCount,
                maxHops = maxHops,
                semantic = semantic,
                recipientId = recipientIdStr.takeUnless { it == "*" || it.isBlank() },
                recipientName = recipientName.ifBlank { "Everyone" },
            )
        )
    }

    private fun decodeSealed(input: DataInputStream): WireFrame.SealedMessage {
        val id = readId(input)
        val sentAtMs = input.readLong()
        val hopCount = input.readByte().toInt() and 0xFF
        val maxHops = input.readByte().toInt() and 0xFF
        val originId = readCompactString(input)
        val recipientId = readCompactString(input)

        val keyLength = input.readUnsignedShort()
        val keyBytes = ByteArray(keyLength)
        input.readFully(keyBytes)
        val senderKey = String(keyBytes, Charsets.UTF_8)

        val ivLength = input.readUnsignedShort()
        val ivBytes = ByteArray(ivLength)
        input.readFully(ivBytes)
        val iv = String(ivBytes, Charsets.UTF_8)

        val cipherLength = input.readInt()
        val cipherBytes = ByteArray(cipherLength)
        input.readFully(cipherBytes)
        val ciphertext = String(cipherBytes, Charsets.UTF_8)

        return WireFrame.SealedMessage(
            id = id,
            sentAtMs = sentAtMs,
            originId = originId,
            recipientId = recipientId,
            hopCount = hopCount,
            maxHops = maxHops,
            senderPublicKey = senderKey,
            payload = SealedPayload(iv = iv, ciphertext = ciphertext),
        )
    }

    private fun decodeHello(input: DataInputStream): WireFrame.Hello {
        val nodeId = readCompactString(input)
        val name = readCompactString(input)
        val lang = readLanguage(input)
        val role = readCompactString(input)
        val flags = input.readByte().toInt()

        val keyLength = input.readUnsignedShort()
        val publicKey = if (keyLength > 0) {
            val keyBytes = ByteArray(keyLength)
            input.readFully(keyBytes)
            String(keyBytes, Charsets.UTF_8)
        } else null

        return WireFrame.Hello(
            nodeId = nodeId,
            name = name,
            languageCode = lang,
            publicKey = publicKey,
            role = role.ifBlank { "phone" },
            compactWire = (flags and 1) != 0,
            sessionWire = (flags and 2) != 0,
            binarySpeech = (flags and 4) != 0,
            stcts = (flags and 8) != 0,
        )
    }

    // ------------------- HELPER SERIALIZERS -------------------

    private fun writeId(out: DataOutputStream, id: String) {
        val uuid = runCatching { UUID.fromString(id) }.getOrNull()
        if (uuid != null) {
            out.writeByte(0) // Flag 0 indicates 16-byte binary UUID
            out.writeLong(uuid.mostSignificantBits)
            out.writeLong(uuid.leastSignificantBits)
        } else {
            val bytes = id.toByteArray(Charsets.UTF_8)
            out.writeByte(bytes.size.coerceIn(1, 255))
            out.write(bytes)
        }
    }

    private fun readId(input: DataInputStream): String {
        val len = input.readByte().toInt() and 0xFF
        return if (len == 0) {
            UUID(input.readLong(), input.readLong()).toString()
        } else {
            val bytes = ByteArray(len)
            input.readFully(bytes)
            String(bytes, Charsets.UTF_8)
        }
    }

    private fun compressText(textBytes: ByteArray): Triple<Byte, Int, ByteArray> {
        var bestMode: Byte = 0
        var bestBytes = textBytes

        if (textBytes.size > 24) {
            if (BrotliNative.available) {
                val brotli = runCatching { BrotliNative.compress(textBytes) }.getOrNull()
                if (brotli != null && brotli.size < bestBytes.size) {
                    bestMode = 1
                    bestBytes = brotli
                }
            }
            if (bestMode.toInt() == 0) {
                val deflated = runCatching { deflate(textBytes) }.getOrNull()
                if (deflated != null && deflated.size < bestBytes.size) {
                    bestMode = 2
                    bestBytes = deflated
                }
            }
        }
        return Triple(bestMode, textBytes.size, bestBytes)
    }

    private fun deflate(input: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.BEST_COMPRESSION, true)
        return try {
            deflater.setInput(input)
            deflater.finish()
            val bos = ByteArrayOutputStream()
            val buf = ByteArray(256)
            while (!deflater.finished()) {
                val count = deflater.deflate(buf)
                if (count > 0) bos.write(buf, 0, count)
            }
            bos.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun inflate(input: ByteArray, expectedSize: Int): ByteArray {
        val inflater = Inflater(true)
        return try {
            inflater.setInput(input)
            val bos = ByteArrayOutputStream(expectedSize)
            val buf = ByteArray(256)
            while (!inflater.finished()) {
                val count = inflater.inflate(buf)
                if (count > 0) bos.write(buf, 0, count)
                else if (inflater.needsInput()) break
            }
            bos.toByteArray()
        } finally {
            inflater.end()
        }
    }

    private fun writeLanguage(out: DataOutputStream, lang: String) {
        val code = LANGUAGE_MAP[lang.lowercase()]
        if (code != null) {
            out.writeByte(code.toInt())
        } else {
            out.writeByte(0)
            writeCompactString(out, lang)
        }
    }

    private fun readLanguage(input: DataInputStream): String {
        val code = input.readByte()
        return if (code > 0) {
            REVERSE_LANGUAGE_MAP[code] ?: "en"
        } else {
            readCompactString(input)
        }
    }

    private fun writeCompactString(out: DataOutputStream, str: String) {
        val bytes = str.toByteArray(Charsets.UTF_8)
        out.writeByte(bytes.size.coerceIn(0, 255))
        if (bytes.isNotEmpty()) out.write(bytes)
    }

    private fun readCompactString(input: DataInputStream): String {
        val len = input.readByte().toInt() and 0xFF
        if (len == 0) return ""
        val bytes = ByteArray(len)
        input.readFully(bytes)
        return String(bytes, Charsets.UTF_8)
    }
}
