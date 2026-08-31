package org.itantra.app.speech

import android.media.AudioRecord
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/** Owns Android's hardware/DSP speech effects for one AudioRecord session. */
class AudioEnhancementSession private constructor(
    private val echoCanceler: AcousticEchoCanceler?,
    private val noiseSuppressor: NoiseSuppressor?,
    private val gainControl: AutomaticGainControl?,
) : AutoCloseable {
    val echoCancellationEnabled = echoCanceler?.enabled == true
    val noiseSuppressionEnabled = noiseSuppressor?.enabled == true
    val automaticGainEnabled = gainControl?.enabled == true

    override fun close() {
        runCatching { echoCanceler?.release() }
        runCatching { noiseSuppressor?.release() }
        runCatching { gainControl?.release() }
    }

    companion object {
        fun attach(recorder: AudioRecord): AudioEnhancementSession {
            val session = recorder.audioSessionId
            val aec = if (AcousticEchoCanceler.isAvailable()) runCatching {
                AcousticEchoCanceler.create(session)?.apply { enabled = true }
            }.getOrNull() else null
            val ns = if (NoiseSuppressor.isAvailable()) runCatching {
                NoiseSuppressor.create(session)?.apply { enabled = true }
            }.getOrNull() else null
            val agc = if (AutomaticGainControl.isAvailable()) runCatching {
                AutomaticGainControl.create(session)?.apply { enabled = true }
            }.getOrNull() else null
            return AudioEnhancementSession(aec, ns, agc)
        }
    }
}

/** Cheap 90 Hz high-pass filter that removes handling rumble and microphone DC offset. */
class SpeechHighPassFilter(sampleRate: Int = 16_000, cutoffHz: Float = 90f) {
    private val coefficient = (sampleRate.toFloat() / (sampleRate + 2f * Math.PI.toFloat() * cutoffHz))
    private var previousInput = 0f
    private var previousOutput = 0f

    fun process(samples: ShortArray, count: Int) {
        repeat(count) { index ->
            val input = samples[index].toFloat()
            val output = coefficient * (previousOutput + input - previousInput)
            previousInput = input
            previousOutput = output
            samples[index] = output.coerceIn(Short.MIN_VALUE.toFloat(), Short.MAX_VALUE.toFloat()).toInt().toShort()
        }
    }
}

data class VoiceFrame(val speech: Boolean, val rms: Int, val peak: Int)

/** Adaptive energy VAD used for endpointing; it learns the ambient floor before speech. */
class AdaptiveVoiceDetector {
    private var noiseFloor = 180f
    private var speechHangover = 0

    fun analyze(samples: ShortArray, count: Int): VoiceFrame {
        if (count <= 0) return VoiceFrame(false, 0, 0)
        var squares = 0.0
        var peak = 0
        repeat(count) { index ->
            val value = samples[index].toInt()
            squares += value.toDouble() * value
            peak = max(peak, abs(value))
        }
        val rms = sqrt(squares / count).toInt()
        val threshold = max(420f, noiseFloor * 2.6f)
        val rawSpeech = rms >= threshold || peak >= threshold * 3.2f
        if (rawSpeech) speechHangover = 5 else speechHangover = (speechHangover - 1).coerceAtLeast(0)
        if (!rawSpeech && speechHangover == 0) noiseFloor = noiseFloor * .94f + rms.coerceAtMost(2_500) * .06f
        return VoiceFrame(rawSpeech || speechHangover > 0, rms, peak)
    }
}

