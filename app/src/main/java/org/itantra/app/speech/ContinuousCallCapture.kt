package org.itantra.app.speech

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import android.util.Log
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max

internal data class CallPhrase(val pcm: ByteArray, val capturedAtMs: Long) {
    val durationMs: Int get() = pcm.size * 1000 / (16_000 * 2)
}

/** Keeps one AudioRecord running across VAD endpoints and concurrent inference/playback. */
internal class ContinuousCallCapture(
    decode: (CallPhrase) -> AsrEvent.Final,
    result: (AsrEvent.Final) -> Unit,
    private val level: (Float) -> Unit,
    private val failure: (String) -> Unit,
) : AutoCloseable {
    private val running = AtomicBoolean(false)
    private var recorder: AudioRecord? = null
    private var capture: Thread? = null
    private val processor = CallPhraseProcessor(decode = decode, result = result,
        failure = { error -> abort("Recognition failed: ${error.message ?: error.javaClass.simpleName}") })

    @SuppressLint("MissingPermission")
    fun start() {
        check(running.compareAndSet(false, true))
        try {
            val minimum = AudioRecord.getMinBufferSize(16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            check(minimum > 0) { "Microphone buffer unavailable" }
            val audio = AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
                .setAudioFormat(AudioFormat.Builder().setSampleRate(16_000).setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(max(minimum * 4, 16_000)).build()
            recorder = audio
            check(audio.state == AudioRecord.STATE_INITIALIZED) { "Microphone initialization failed" }
            val effects = AudioEnhancementSession.attach(audio, enableEchoCancellation = true, enableNoiseSuppression = true)
            try {
                audio.startRecording()
                check(audio.recordingState == AudioRecord.RECORDSTATE_RECORDING)
                Log.i("iTantraCall", "continuous_capture_start aec=${effects.echoCancellationEnabled}")
                capture = Thread({
                    try { read(audio) }
                    catch (error: Throwable) { if (running.get()) abort("Microphone failed: ${error.message}") }
                    finally {
                        runCatching { audio.stop() }; effects.close(); audio.release()
                        Log.i("iTantraCall", "continuous_capture_stop")
                    }
                }, "iTantra-call-capture").apply { start() }
            } catch (error: Throwable) { effects.close(); throw error }
        } catch (error: Throwable) {
            running.set(false); processor.close()
            runCatching { recorder?.release() }; recorder = null
            throw error
        }
    }

    private fun read(audio: AudioRecord) {
        val samples = ShortArray(320)
        val encoded = ByteArray(640)
        val filter = SpeechHighPassFilter()
        val vad = AdaptiveVoiceDetector()
        var tracker = newTracker()
        var pcm = ByteArrayOutputStream()
        var frames = 0
        while (running.get()) {
            val count = audio.read(samples, 0, samples.size, AudioRecord.READ_BLOCKING)
            if (!running.get()) break
            check(count >= 0) { "AudioRecord read failed ($count)" }
            if (count == 0) continue
            filter.process(samples, count)
            val voice = vad.analyze(samples, count)
            val stop = tracker.accept(voice, count)
            repeat(count) { i -> encoded[i * 2] = samples[i].toByte(); encoded[i * 2 + 1] = (samples[i].toInt() shr 8).toByte() }
            pcm.write(encoded, 0, count * 2)
            if (++frames % 4 == 0) level(max(voice.rms / 2200f, voice.peak / 9000f).coerceIn(0f, 1f))
            if (stop != SpeechStopReason.CONTINUE) {
                if (tracker.heardSpeech) {
                    val phrase = CallPhrase(pcm.toByteArray(), SystemClock.elapsedRealtime())
                    if (!processor.offer(phrase)) {
                        if (running.get()) abort("Speech processing cannot keep up. Please reconnect and speak in shorter phrases.")
                        break
                    }
                    Log.i("iTantraCall", "phrase_queued audioMs=${phrase.durationMs} captureContinues=true")
                }
                pcm = ByteArrayOutputStream()
                tracker = newTracker()
            }
        }
    }

    private fun newTracker() = SpeechEndpointTracker(true, endSilenceMs = 380, maxCaptureMs = 3_800)
    private fun abort(message: String) {
        if (running.compareAndSet(true, false)) {
            runCatching { recorder?.stop() }
            processor.close()
            failure(message)
        }
    }

    override fun close() {
        running.set(false)
        processor.close()
        runCatching { recorder?.stop() }
        if (Thread.currentThread() !== capture) capture?.join(1500)
        // Capture thread owns release; queued/in-flight results are suppressed by processor.close().
    }
}
