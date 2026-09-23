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
        fun attach(
            recorder: AudioRecord,
            enableEchoCancellation: Boolean = false,
            enableNoiseSuppression: Boolean = true,
            enableAutomaticGain: Boolean = false,
        ): AudioEnhancementSession {
            val session = recorder.audioSessionId
            // VOICE_RECOGNITION is already processed by many OEMs. Stacking AEC and
            // hardware AGC on top can erase quiet speech, so only conservative noise
            // suppression is enabled by default. Stable gain is applied in software.
            val aec = if (enableEchoCancellation && AcousticEchoCanceler.isAvailable()) runCatching {
                AcousticEchoCanceler.create(session)?.apply { enabled = true }
            }.getOrNull() else null
            val ns = if (enableNoiseSuppression && NoiseSuppressor.isAvailable()) runCatching {
                NoiseSuppressor.create(session)?.apply { enabled = true }
            }.getOrNull() else null
            val agc = if (enableAutomaticGain && AutomaticGainControl.isAvailable()) runCatching {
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

data class VoiceFrame(
    val speech: Boolean,
    val rms: Int,
    val peak: Int,
    val noiseFloor: Int,
)

/** Adaptive 20 ms energy VAD used for endpointing; it learns the ambient floor safely. */
class AdaptiveVoiceDetector {
    private var noiseFloor = 120f
    private var speechHangover = 0
    private var candidateRun = 0
    private var framesSeen = 0

    fun analyze(samples: ShortArray, count: Int): VoiceFrame {
        if (count <= 0) return VoiceFrame(false, 0, 0, noiseFloor.toInt())
        var squares = 0.0
        var peak = 0
        repeat(count) { index ->
            val value = samples[index].toInt()
            squares += value.toDouble() * value
            peak = max(peak, abs(value))
        }
        val rms = sqrt(squares / count).toInt()
        framesSeen++

        // Quickly learn ordinary room noise, but never learn a loud first word as noise.
        if (framesSeen <= 8 && rms < 1_200) {
            noiseFloor = noiseFloor * .72f + rms.coerceAtLeast(40) * .28f
        }
        val rmsThreshold = max(180f, noiseFloor * 2.05f)
        val peakThreshold = max(760f, noiseFloor * 5.2f)
        val candidate = rms >= rmsThreshold || (peak >= peakThreshold && rms >= noiseFloor * 1.35f)

        if (candidate) {
            candidateRun++
            if (candidateRun >= 2) speechHangover = 12
        } else {
            candidateRun = 0
            speechHangover = (speechHangover - 1).coerceAtLeast(0)
        }
        val speech = candidateRun >= 2 || speechHangover > 0
        if (!speech && rms < rmsThreshold * 1.15f) {
            noiseFloor = (noiseFloor * .97f + rms.coerceIn(40, 3_000) * .03f).coerceIn(40f, 3_000f)
        }
        return VoiceFrame(speech, rms, peak, noiseFloor.toInt())
    }
}

enum class SpeechStopReason { CONTINUE, END_OF_SPEECH, NO_SPEECH, MAX_DURATION }

/** Converts frame decisions into stable endpoints without clipping short emergency phrases. */
class SpeechEndpointTracker(
    private val automaticEndpoint: Boolean,
    private val sampleRate: Int = 16_000,
    private val endSilenceMs: Long = END_SILENCE_MS,
    private val maxCaptureMs: Long = MAX_CAPTURE_MS,
) {
    var heardSpeech: Boolean = false
        private set
    var maxRms: Int = 0
        private set
    var maxPeak: Int = 0
        private set
    private var capturedSamples = 0L
    private var voicedMs = 0L
    private var lastSpeechMs = 0L

    fun accept(frame: VoiceFrame, sampleCount: Int): SpeechStopReason {
        capturedSamples += sampleCount
        val elapsedMs = capturedSamples * 1_000L / sampleRate
        val frameMs = sampleCount * 1_000L / sampleRate
        maxRms = max(maxRms, frame.rms)
        maxPeak = max(maxPeak, frame.peak)
        if (frame.speech) {
            heardSpeech = true
            voicedMs += frameMs
            lastSpeechMs = elapsedMs
        }
        if (elapsedMs >= maxCaptureMs) return SpeechStopReason.MAX_DURATION
        if (!automaticEndpoint) return SpeechStopReason.CONTINUE
        if (!heardSpeech && elapsedMs >= NO_SPEECH_TIMEOUT_MS) return SpeechStopReason.NO_SPEECH
        if (heardSpeech && voicedMs >= MINIMUM_VOICED_MS && elapsedMs - lastSpeechMs >= endSilenceMs) {
            return SpeechStopReason.END_OF_SPEECH
        }
        return SpeechStopReason.CONTINUE
    }

    private companion object {
        const val MINIMUM_VOICED_MS = 240L
        const val END_SILENCE_MS = 900L
        const val NO_SPEECH_TIMEOUT_MS = 8_000L
        const val MAX_CAPTURE_MS = 30_000L
    }
}

data class PreparedSpeechAudio(
    val samples: FloatArray,
    val gain: Float,
    val sourceRms: Float,
    val sourcePeak: Float,
)

/** Peak-safe, deterministic normalization for quiet phone microphones. */
object SpeechSampleProcessor {
    fun prepareForWhisper(
        source: FloatArray,
        sampleRate: Int = 16_000,
    ): PreparedSpeechAudio {
        if (source.isEmpty()) return PreparedSpeechAudio(FloatArray(0), 1f, 0f, 0f)

        val frameSize = (sampleRate / 50).coerceAtLeast(1)
        val frameRms = ArrayList<Float>((source.size + frameSize - 1) / frameSize)
        var sourcePeak = 0f
        var index = 0
        while (index < source.size) {
            val end = (index + frameSize).coerceAtMost(source.size)
            var squares = 0.0
            for (sampleIndex in index until end) {
                val absolute = abs(source[sampleIndex])
                sourcePeak = max(sourcePeak, absolute)
                squares += source[sampleIndex].toDouble() * source[sampleIndex]
            }
            frameRms += sqrt(squares / (end - index)).toFloat()
            index = end
        }
        frameRms.sort()
        val referenceRms = frameRms[((frameRms.size - 1) * 3 / 4).coerceAtLeast(0)]
        val desiredGain = if (referenceRms <= 0.0001f) 1f else TARGET_RMS / referenceRms
        val peakSafeGain = if (sourcePeak <= 0.0001f) MAX_GAIN else MAX_PEAK / sourcePeak
        val gain = desiredGain.coerceIn(MIN_GAIN, MAX_GAIN).coerceAtMost(peakSafeGain).coerceAtLeast(MIN_GAIN)

        val leading = sampleRate * LEADING_PADDING_MS / 1_000
        val trailing = sampleRate * TRAILING_PADDING_MS / 1_000
        val prepared = FloatArray(leading + source.size + trailing)
        source.indices.forEach { sampleIndex ->
            prepared[leading + sampleIndex] = (source[sampleIndex] * gain).coerceIn(-MAX_PEAK, MAX_PEAK)
        }
        return PreparedSpeechAudio(prepared, gain, referenceRms, sourcePeak)
    }

    private const val TARGET_RMS = .10f
    private const val MIN_GAIN = .65f
    private const val MAX_GAIN = 6f
    private const val MAX_PEAK = .92f
    private const val LEADING_PADDING_MS = 120
    private const val TRAILING_PADDING_MS = 380
}
