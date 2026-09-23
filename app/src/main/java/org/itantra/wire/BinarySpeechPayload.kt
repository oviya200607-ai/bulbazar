package org.itantra.wire

/** Binary content is packed before encryption, only for advertised v2 recipients. */
object BinarySpeechPayload {
    const val CAPABILITY = "itantra-speech-2"
    private val magic = byteArrayOf(0, 73, 84, 2)
    fun encode(plain: String, enabled: Boolean): ByteArray {
        val legacy = plain.toByteArray(Charsets.UTF_8)
        if (!enabled) return legacy
        if (SnetraPacketCodec.isSnetraPacket(plain)) {
            return SnetraPacketCodec.toBinary(plain)
        }
        val packed = runCatching {
            magic + CompactWire.encode(SemanticTextCodec.decode(plain))
        }.getOrNull()
        return if (packed != null && packed.size < legacy.size) packed else legacy
    }
    fun decode(bytes: ByteArray): String {
        if (SnetraPacketCodec.isSnetraBinary(bytes)) {
            return SnetraPacketCodec.toPrefixString(bytes)
        }
        if (bytes.size >= 4 && bytes.copyOfRange(0, 4).contentEquals(magic)) {
            val decoded = runCatching {
                CompactWire.decode(bytes.copyOfRange(4, bytes.size))
            }.getOrNull()
            if (decoded != null) return decoded
        }
        return bytes.toString(Charsets.UTF_8)
    }
}
