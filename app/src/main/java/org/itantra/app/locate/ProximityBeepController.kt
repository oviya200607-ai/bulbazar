package org.itantra.app.locate

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.util.Log
import kotlinx.coroutines.*
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * High-efficiency, zero-file local proximity tone generator using Android's native AudioTrack.
 *
 * Characteristics:
 * - Exactly two distinctive sounds:
 *   1. Sound A (trackNear): High alert acoustic sonar ping (1046.5 Hz + 1568 Hz) for VERY_NEAR & NEAR.
 *   2. Sound B (trackFar): Deep warning beacon horn (440 Hz + 659.25 Hz) for FAR & VERY_FAR.
 * - Anti-collision: Clean single-track playback guarantees sounds never collide or overlap.
 * - Smooth Hann-window cosine envelopes prevent any speaker pop or audio click.
 * - Pauses automatically during phone calls, TTS playback, or SOS broadcasts.
 */
class ProximityBeepController {
    companion object {
        private const val TAG = "ITantraProximityBeep"
    }

    private var trackNear: AudioTrack? = null
    private var trackFar: AudioTrack? = null

    private var beepJob: Job? = null

    private val pcmBufferNear: ShortArray
    private val pcmBufferFar: ShortArray

    @Volatile
    var isSuppressed: Boolean = false

    @Volatile
    var currentLevel: ProximityLevel = ProximityLevel.NEAR

    @Volatile
    var currentVolume: Float = LocateConfig.VOLUME_NEAR

    @Volatile
    var currentIntervalMs: Long = LocateConfig.INTERVAL_NEAR_MS

    init {
        val sampleRate = LocateConfig.SAMPLE_RATE

        // Sound 1 (NEAR / VERY_NEAR): Crisp dual-tone sonar ping
        pcmBufferNear = synthesizeSonarPing(
            sampleRate = sampleRate,
            durationMs = LocateConfig.SOUND_PING_DURATION_MS,
            f1 = LocateConfig.SOUND_PING_F1_HZ,
            f2 = LocateConfig.SOUND_PING_F2_HZ,
        )

        // Sound 2 (FAR / VERY_FAR): Loud resonant multi-harmonic rescue horn
        pcmBufferFar = synthesizeHorn(
            sampleRate = sampleRate,
            durationMs = LocateConfig.SOUND_HORN_DURATION_MS,
            f1 = LocateConfig.SOUND_HORN_F1_HZ,
            f2 = LocateConfig.SOUND_HORN_F2_HZ,
            f3 = LocateConfig.SOUND_HORN_F3_HZ,
            attackMs = 18,
            releaseMs = 45,
        )
    }

    internal fun nearBufferForTest(): ShortArray = pcmBufferNear
    internal fun farBufferForTest(): ShortArray = pcmBufferFar

    private fun synthesizeSonarPing(sampleRate: Int, durationMs: Int, f1: Double, f2: Double): ShortArray {
        val pulse1Samples = (sampleRate * 0.035).toInt()
        val gapSamples = (sampleRate * 0.008).toInt()
        val pulse2Samples = (sampleRate * 0.050).toInt()
        val activeSamples = pulse1Samples + gapSamples + pulse2Samples

        val minBytes = runCatching {
            AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
        }.getOrDefault(0)
        val totalSamples = if (minBytes > 0 && (minBytes / 2) > activeSamples) (minBytes / 2) else activeSamples
        val buffer = ShortArray(totalSamples)

        val angularFreq1 = 2.0 * PI * f1 / sampleRate
        val angularFreq2 = 2.0 * PI * f2 / sampleRate
        val taper1 = LocateConfig.ATTACK_RELEASE_SAMPLES.coerceAtMost(pulse1Samples / 4)
        val taper2 = LocateConfig.ATTACK_RELEASE_SAMPLES.coerceAtMost(pulse2Samples / 4)

        for (i in 0 until pulse1Samples) {
            val rawSine = sin(i * angularFreq1)
            val envelope = when {
                i < taper1 -> 0.5 * (1.0 - cos(PI * i / taper1))
                i >= pulse1Samples - taper1 -> 0.5 * (1.0 - cos(PI * (pulse1Samples - 1 - i) / taper1))
                else -> 1.0
            }
            val sample = (rawSine * envelope * Short.MAX_VALUE * 0.95).toInt()
            buffer[i] = sample.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }

        val pulse2Offset = pulse1Samples + gapSamples
        for (i in 0 until pulse2Samples) {
            val rawSine = sin(i * angularFreq2)
            val envelope = when {
                i < taper2 -> 0.5 * (1.0 - cos(PI * i / taper2))
                i >= pulse2Samples - taper2 -> 0.5 * (1.0 - cos(PI * (pulse2Samples - 1 - i) / taper2))
                else -> 1.0
            }
            val sample = (rawSine * envelope * Short.MAX_VALUE * 0.95).toInt()
            buffer[pulse2Offset + i] = sample.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }

        return buffer
    }

    private fun synthesizeHorn(
        sampleRate: Int,
        durationMs: Int,
        f1: Double,
        f2: Double,
        f3: Double,
        attackMs: Int,
        releaseMs: Int,
    ): ShortArray {
        val totalSamples = (sampleRate * (durationMs / 1000.0)).toInt()
        val minBytes = runCatching {
            AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
        }.getOrDefault(0)
        val bufferSize = if (minBytes > 0 && (minBytes / 2) > totalSamples) (minBytes / 2) else totalSamples
        val buffer = ShortArray(bufferSize)

        val attackSamples = (sampleRate * (attackMs / 1000.0)).toInt().coerceAtLeast(1)
        val releaseSamples = (sampleRate * (releaseMs / 1000.0)).toInt().coerceAtLeast(1)

        val w1 = 2.0 * PI * f1 / sampleRate
        val w2 = 2.0 * PI * f2 / sampleRate
        val w3 = 2.0 * PI * f3 / sampleRate

        for (i in 0 until totalSamples) {
            // Brassy multi-harmonic rescue horn (fundamentals + rich odd/even overtones)
            val rawSignal = (
                0.42 * sin(i * w1) +
                0.28 * sin(i * w2) +
                0.18 * sin(i * w3) +
                0.12 * sin(i * w1 * 2.0)
            )

            val envelope = when {
                i < attackSamples -> 0.5 * (1.0 - cos(PI * i / attackSamples))
                i >= totalSamples - releaseSamples -> 0.5 * (1.0 - cos(PI * (totalSamples - 1 - i) / releaseSamples))
                else -> 1.0
            }

            val sample = (rawSignal * envelope * Short.MAX_VALUE * 0.96).toInt()
            buffer[i] = sample.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }

        return buffer
    }

    fun updateRssi(smoothedRssi: Float?) {
        if (smoothedRssi == null) {
            currentLevel = ProximityLevel.UNKNOWN
            currentVolume = LocateConfig.VOLUME_NEAR
            currentIntervalMs = LocateConfig.INTERVAL_NEAR_MS
            return
        }
        val level = ProximityLevel.fromRssi(smoothedRssi)
        currentLevel = level
        currentVolume = level.volume
        currentIntervalMs = level.intervalMs
    }

    private fun createStaticTrack(buffer: ShortArray): AudioTrack? {
        return runCatching {
            val bufferSizeBytes = buffer.size * 2
            val track = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(LocateConfig.SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(bufferSizeBytes)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
            } else {
                @Suppress("DEPRECATION")
                AudioTrack(
                    AudioManager.STREAM_ALARM,
                    LocateConfig.SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSizeBytes,
                    AudioTrack.MODE_STATIC
                )
            }

            val written = track.write(buffer, 0, buffer.size)
            logInfo("Static AudioTrack initialized: written=$written/${buffer.size}, state=${track.state}")
            track
        }.onFailure {
            logError("Failed to create static AudioTrack: ${it.message}", it)
        }.getOrNull()
    }

    @Synchronized
    private fun initTracks() {
        if (trackNear == null) trackNear = createStaticTrack(pcmBufferNear)
        if (trackFar == null) trackFar = createStaticTrack(pcmBufferFar)
    }

    @Synchronized
    fun start(scope: CoroutineScope) {
        stop()
        initTracks()
        logInfo("Starting proximity tone loop (suppressed=$isSuppressed, level=$currentLevel)")

        beepJob = scope.launch(Dispatchers.Default) {
            while (isActive) {
                val interval = currentIntervalMs
                val volume = currentVolume
                val level = currentLevel

                if (!isSuppressed) {
                    val useFarHorn = level.isFarHorn
                    val activeTrack = if (useFarHorn) trackFar else trackNear
                    val inactiveTrack = if (useFarHorn) trackNear else trackFar

                    // Stop inactive track cleanly to guarantee sounds never collide or overlap
                    runCatching {
                        inactiveTrack?.stop()
                        inactiveTrack?.reloadStaticData()
                    }

                    if (activeTrack != null && activeTrack.state == AudioTrack.STATE_INITIALIZED) {
                        try {
                            activeTrack.stop()
                            activeTrack.reloadStaticData()
                            activeTrack.setPlaybackHeadPosition(0)
                            activeTrack.setVolume(volume)
                            activeTrack.play()
                            logInfo("Locate audio played: mode=${if (useFarHorn) "FAR_HORN" else "NEAR_PING"} level=$level vol=$volume interval=${interval}ms")
                        } catch (e: Exception) {
                            logWarn("Locate audio playback error: ${e.message}")
                        }
                    } else {
                        logWarn("Selected AudioTrack not initialized for level=$level")
                    }
                } else {
                    logDebug("Locate audio skipped: isSuppressed=$isSuppressed")
                }

                delay(interval)
            }
        }
    }

    private fun logInfo(message: String) {
        runCatching { Log.i(TAG, message) }
    }

    private fun logDebug(message: String) {
        runCatching { Log.d(TAG, message) }
    }

    private fun logWarn(message: String) {
        runCatching { Log.w(TAG, message) }
    }

    private fun logError(message: String, error: Throwable? = null) {
        runCatching { Log.e(TAG, message, error) }
    }

    @Synchronized
    fun stop() {
        beepJob?.cancel()
        beepJob = null
        listOfNotNull(trackNear, trackFar).forEach { track ->
            runCatching { track.stop() }
        }
    }

    @Synchronized
    fun release() {
        stop()
        listOfNotNull(trackNear, trackFar).forEach { track ->
            runCatching { track.release() }
        }
        trackNear = null
        trackFar = null
    }
}
