package org.itantra.app.model

/** Application message TX only, not a full-link or payload-only bitrate. */
object SpeechBitrate {
    fun bitsPerSecond(bytes: Long, recordedDurationMs: Int): Double? =
        if (bytes < 0 || recordedDurationMs <= 0) null
        else bytes.toDouble() * 8000.0 / recordedDurationMs
}
