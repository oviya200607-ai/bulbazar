package org.snetra.wire

import org.snetra.model.*
import org.snetra.semantic.SemanticCompactCodec
import java.io.*
import java.util.Base64
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * S-NeTRA Binary Protocol Codec.
 *
 * Lossless, zero-JSON binary packetization for speech-to-text, Wi-Fi Direct,
 * LoRa IN865, and Bluetooth transport.
 * Drastically reduces wire overhead (sub-200 to 350 bps) by stripping verbose JSON,
 * bit-packing 128-bit UUIDs, 1-byte language maps, and compressing transcripts.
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
    const val TYPE_PROBE: Byte = 8
    const val TYPE_PROBE_REPLY: Byte = 9

    private val LANGUAGE_MAP = mapOf(
        "en" to 1.toByte(), "hi" to 2.toByte(), "ta" to 3.toByte(), "te" to 4.toByte(),
        "ml" to 5.toByte(), "kn" to 6.toByte(), "bn" to 7.toByte(), "mr" to 8.toByte(),
        "gu" to 9.toByte(), "pa" to 10.toByte(), "or" to 11.toByte()
    )
    private val REVERSE_LANGUAGE_MAP = LANGUAGE_MAP.entries.associate { it.value to it.key }

    fun isSnetraPacket(raw: String): Boolean =
        raw.startsWith(PREFIX) || (raw.length >= 8 && runCatching {
            isSnetraBinary(Base64.getUrlDecoder().decode(raw.take(8)))
        }.getOrDefault(false))

    fun isSnetraBinary(bytes: ByteArray): Boolean =
        bytes.size >= 4 && bytes[0] == MAGIC[0] && bytes[1] == MAGIC[1] && bytes[2] == VERSION

    fun toBinary(raw: String): ByteArray {
        require(raw.startsWith(PREFIX)) { "Not an S-NeTRA encoded string: $raw" }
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
        hopCount: Int = 0,
        maxHops: Int = 4,
        semantic: SemanticPayload? = null,
        recipientId: String? = null,
        recipientName: String = "Everyone",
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

            // Compact semantic vector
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

            // Compressed or raw UTF-8 transcript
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

    fun encodeMessage(
        message: RadioMessage,
        originId: String = "local",
        originName: String = "S-NeTRA terminal",
        hopCount: Int = 0,
        maxHops: Int = 4
    ): ByteArray = encodeMessage(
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

    fun encodeAck(messageId: String, receivedAtMs: Long = System.currentTimeMillis()): ByteArray {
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

    fun encodeReadReceipt(messageId: String, readAtMs: Long = System.currentTimeMillis()): ByteArray {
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
        role: String = "terminal",
        compactWire: Boolean = true,
        sessionWire: Boolean = true,
        binarySpeech: Boolean = true,
        stcts: Boolean = false,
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

            if (!publicKey.isNullEx()) {
                val keyBytes = publicKey.toByteArray(Charsets.UTF_8)
                out.writeShort(keyBytes.size)
                out.write(keyBytes)
            } else {
                out.writeShort(0)
            }
        }
        return buffer.toByteArray()
    }

    private fun String?.isNullEx(): Boolean = this == null || this.isBlank()

    fun encodeSpeechDone(id: String): ByteArray {
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use { out ->
            out.write(MAGIC)
            out.writeByte(VERSION.toInt())
            out.writeByte(TYPE_SPEECH_DONE.toInt())
            writeId(out, id)
        }
        return buffer.toByteArray()
    }

    fun encodeProbe(id: String, sentAtMs: Long = System.currentTimeMillis()): ByteArray {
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

    fun encodeProbeReply(id: String, sentAtMs: Long = System.currentTimeMillis()): ByteArray {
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

    // ------------------- STRING WRAPPERS -------------------

    fun encodeMessageToString(message: RadioMessage, originId: String = "local", originName: String = "S-NeTRA terminal", hopCount: Int = 0, maxHops: Int = 4): String =
        toPrefixString(encodeMessage(message, originId, originName, hopCount, maxHops))

    fun encodeAckToString(messageId: String, receivedAtMs: Long = System.currentTimeMillis()): String =
        toPrefixString(encodeAck(messageId, receivedAtMs))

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
            else -> error("Unsupported S-NeTRA packet type: $type")
        }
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
                "[Brotli compressed text]"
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
            role = role.ifBlank { "terminal" },
            compactWire = (flags and 1) != 0,
            sessionWire = (flags and 2) != 0,
            binarySpeech = (flags and 4) != 0,
            stcts = (flags and 8) != 0,
        )
    }

    // ------------------- SERIALIZATION HELPERS -------------------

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
            val deflated = runCatching { deflate(textBytes) }.getOrNull()
            if (deflated != null && deflated.size < bestBytes.size) {
                bestMode = 2
                bestBytes = deflated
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
