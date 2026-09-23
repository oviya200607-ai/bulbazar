package org.itantra.wire

import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * Android text-only semantic speech profile: preserve the exact ASR transcript,
 * compress BEFORE authenticated encryption, reconstruct with the local TTS voice.
 * Independently implemented; not STCTS prosody transmission or speaker cloning.
 * Uses the existing ~z1 envelope so older receivers remain compatible.
 */
object SemanticTextCodec {
    private const val PREFIX = "~z1:"
    private const val LIMIT = 64 * 1024

    fun encode(raw: String): String {
        val input = raw.toByteArray(Charsets.UTF_8)
        require(input.size <= LIMIT) { "Speech text packet exceeds limit" }
        if (input.size < 32) return raw
        // Test both: higher compression is not guaranteed to win on short messages.
        return listOf(Deflater.BEST_SPEED, Deflater.BEST_COMPRESSION).fold(raw) { best, level ->
            val deflater = Deflater(level, true)
            val compressed = try {
                deflater.setInput(input); deflater.finish()
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(1024)
                while (!deflater.finished()) {
                    val count = deflater.deflate(buffer)
                    check(count > 0)
                    output.write(buffer, 0, count)
                }
                PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(output.toByteArray())
            } finally { deflater.end() }
            if (compressed.toByteArray(Charsets.UTF_8).size < best.toByteArray(Charsets.UTF_8).size) compressed else best
        }
    }

    fun decode(wire: String): String {
        if (!wire.startsWith(PREFIX)) return wire
        require(wire.length <= LIMIT * 2) { "Encoded packet exceeds limit" }
        val inflater = Inflater(true)
        return try {
            inflater.setInput(Base64.getUrlDecoder().decode(wire.substring(PREFIX.length)))
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(1024)
            while (!inflater.finished()) {
                val count = inflater.inflate(buffer)
                require(count > 0) { "Truncated or invalid speech packet" }
                require(output.size() + count <= LIMIT) { "Expanded speech packet exceeds limit" }
                output.write(buffer, 0, count)
            }
            require(inflater.remaining == 0) { "Trailing compressed data" }
            output.toString(Charsets.UTF_8.name())
        } finally { inflater.end() }
    }
}

