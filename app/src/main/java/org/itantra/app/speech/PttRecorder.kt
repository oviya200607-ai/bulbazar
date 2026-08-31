package org.itantra.app.speech

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

data class CaptureSummary(
    val file: File,
    val durationMs: Long,
    val pcmBytes: Long,
    val rms: Int,
)

/** Captures model-ready 16 kHz mono PCM; the ASR adapter consumes this file next. */
class PttRecorder(context: Context) {
    private val outputDir = File(context.cacheDir, "utterances").apply { mkdirs() }
    private val recording = AtomicBoolean(false)
    private var worker: Thread? = null
    private var recorder: AudioRecord? = null
    private var enhancements: AudioEnhancementSession? = null
    private var currentFile: File? = null
    private var startedAtMs: Long = 0
    private var sampleCount = 0L
    private var squareSum = 0.0

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (!recording.compareAndSet(false, true)) return false
        val minimum = AudioRecord.getMinBufferSize(
            16_000,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minimum <= 0) {
            recording.set(false)
            return false
        }
        val audioRecord = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            16_000,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minimum * 2,
        )
        if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
            audioRecord.release()
            recording.set(false)
            return false
        }
        enhancements = AudioEnhancementSession.attach(audioRecord)
        val file = File(outputDir, "latest-utterance.pcm")
        currentFile = file
        recorder = audioRecord
        sampleCount = 0
        squareSum = 0.0
        startedAtMs = System.currentTimeMillis()
        audioRecord.startRecording()
        worker = Thread({ captureLoop(audioRecord, file, minimum) }, "iTantra-audio-capture").apply { start() }
        return true
    }

    fun stop(): CaptureSummary? {
        if (!recording.compareAndSet(true, false)) return null
        runCatching { recorder?.stop() }
        worker?.join(1200)
        enhancements?.close()
        enhancements = null
        recorder?.release()
        recorder = null
        worker = null
        val file = currentFile ?: return null
        val rms = if (sampleCount == 0L) 0 else sqrt(squareSum / sampleCount).toInt()
        return CaptureSummary(file, System.currentTimeMillis() - startedAtMs, file.length(), rms)
    }

    private fun captureLoop(audioRecord: AudioRecord, file: File, bufferSize: Int) {
        val buffer = ShortArray(bufferSize / 2)
        val highPass = SpeechHighPassFilter(16_000)
        FileOutputStream(file, false).use { output ->
            while (recording.get()) {
                val count = audioRecord.read(buffer, 0, buffer.size)
                if (count <= 0) continue
                highPass.process(buffer, count)
                val bytes = ByteArray(count * 2)
                repeat(count) { index ->
                    val sample = buffer[index].toInt()
                    bytes[index * 2] = (sample and 0xff).toByte()
                    bytes[index * 2 + 1] = ((sample ushr 8) and 0xff).toByte()
                    squareSum += sample.toDouble() * sample
                }
                sampleCount += count
                output.write(bytes)
            }
        }
    }
}
