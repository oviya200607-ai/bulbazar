package org.itantra.app.speech

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import org.vosk.android.StorageService

enum class AsrStatus { UNSUPPORTED, LOADING, READY, LISTENING, PROCESSING, ERROR }

data class OfflineAsrState(
    val status: AsrStatus = AsrStatus.UNSUPPORTED,
    val languageCode: String = "hi",
    val partialText: String = "",
    val transcript: String = "",
    val modelLoadMs: Long = 0,
    val lastRecognitionMs: Long = 0,
    val detail: String = "Offline speech model not prepared",
)

sealed interface AsrEvent {
    data class Segment(val text: String, val transcript: String, val elapsedMs: Long) : AsrEvent
    data class Final(val text: String, val elapsedMs: Long) : AsrEvent
    data class Failure(val message: String) : AsrEvent
}

/**
 * Hybrid fully-offline ASR. Vosk preserves low-latency partials for Hindi/English; a single
 * quantized multilingual Whisper model covers Tamil, Telugu, Kannada and Malayalam.
 */
class OfflineSpeechRecognizer(context: Context) : AutoCloseable {
    private val appContext = context.applicationContext
    private val voskAssets = mapOf("hi" to "model-hi", "en" to "model-en")
    private val whisperLanguages = setOf("ta", "te", "kn", "ml")
    private val supportedLanguages = voskAssets.keys + whisperLanguages
    private val _state = MutableStateFlow(OfflineAsrState())
    val state = _state.asStateFlow()
    private val _events = MutableSharedFlow<AsrEvent>(extraBufferCapacity = 8)
    val events = _events.asSharedFlow()

    @Volatile private var loadGeneration = 0
    @Volatile private var sessionGeneration = 0
    private var voskModel: Model? = null
    private var voskRecognizer: Recognizer? = null
    private var speechService: SpeechService? = null
    private var whisperRecognizer: OfflineRecognizer? = null
    private var audioRecord: AudioRecord? = null
    private var audioEnhancements: AudioEnhancementSession? = null
    private var captureThread: Thread? = null
    private var decodeThread: Thread? = null
    private val whisperEngineLock = Any()
    private val recording = AtomicBoolean(false)
    private var pcm = ByteArrayOutputStream()
    private var startedAtMs = 0L
    @Volatile private var automaticEndpoint = false
    private val completedSegments = mutableListOf<String>()

    fun supports(languageCode: String): Boolean = languageCode in supportedLanguages

    fun prepare(languageCode: String) {
        if (!supports(languageCode)) {
            loadGeneration++
            releaseAll()
            _state.value = OfflineAsrState(
                status = AsrStatus.UNSUPPORTED,
                languageCode = languageCode,
                detail = "Offline speech pack not bundled for this language yet",
            )
            return
        }
        if (_state.value.languageCode == languageCode &&
            (_state.value.status == AsrStatus.LOADING ||
                (_state.value.status in setOf(AsrStatus.READY, AsrStatus.LISTENING) && activeModelReady(languageCode)))
        ) return

        releaseAll()
        val generation = ++loadGeneration
        val loadStartedAt = System.currentTimeMillis()
        _state.value = OfflineAsrState(
            status = AsrStatus.LOADING,
            languageCode = languageCode,
            detail = "Loading offline ${languageName(languageCode)} model",
        )
        if (languageCode in voskAssets) prepareVosk(languageCode, generation, loadStartedAt)
        else prepareWhisper(languageCode, generation, loadStartedAt)
    }

    private fun prepareVosk(languageCode: String, generation: Int, started: Long) {
        StorageService.unpack(
            appContext,
            voskAssets.getValue(languageCode),
            "vosk-$languageCode",
            { loaded ->
                if (generation != loadGeneration) loaded.close() else {
                    voskModel = loaded
                    ready(languageCode, started, "Streaming offline ${languageName(languageCode)} ready")
                }
            },
            { error -> if (generation == loadGeneration) fail("Model load failed: ${error.message ?: "unknown error"}") },
        )
    }

    private fun prepareWhisper(languageCode: String, generation: Int, started: Long) {
        Thread({
            try {
                val base = "sherpa-onnx-whisper-tiny"
                val whisper = OfflineWhisperModelConfig(
                    encoder = "$base/tiny-encoder.int8.onnx",
                    decoder = "$base/tiny-decoder.int8.onnx",
                    language = languageCode,
                    task = "transcribe",
                    tailPaddings = -1,
                )
                val model = OfflineModelConfig(
                    whisper = whisper,
                    tokens = "$base/tiny-tokens.txt",
                    numThreads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4),
                    debug = false,
                    provider = "cpu",
                    modelType = "whisper",
                )
                val config = OfflineRecognizerConfig(
                    featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
                    modelConfig = model,
                    decodingMethod = "greedy_search",
                )
                val loaded = OfflineRecognizer(appContext.assets, config)
                if (generation != loadGeneration) loaded.release() else {
                    synchronized(whisperEngineLock) { whisperRecognizer = loaded }
                    ready(languageCode, started, "Multilingual offline ${languageName(languageCode)} ready")
                }
            } catch (error: Throwable) {
                if (generation == loadGeneration) fail("Multilingual model failed: ${error.message ?: error.javaClass.simpleName}")
            }
        }, "iTantra-whisper-loader").start()
    }

    private fun ready(languageCode: String, started: Long, detail: String) {
        _state.value = OfflineAsrState(
            status = AsrStatus.READY,
            languageCode = languageCode,
            modelLoadMs = System.currentTimeMillis() - started,
            detail = detail,
        )
    }

    fun startListening(autoEndpoint: Boolean = false): Boolean {
        if (_state.value.status != AsrStatus.READY) return false
        automaticEndpoint = autoEndpoint
        return if (_state.value.languageCode in voskAssets) startVosk() else startWhisperCapture()
    }

    private fun startVosk(): Boolean {
        val loaded = voskModel ?: return false
        return try {
            completedSegments.clear()
            startedAtMs = System.currentTimeMillis()
            val activeRecognizer = Recognizer(loaded, SAMPLE_RATE.toFloat())
            // Faster finalization after a natural pause, while retaining enough context
            // for short emergency phrases on slower speakers.
            activeRecognizer.setEndpointerDelays(5f, .7f, 20f)
            val service = SpeechService(activeRecognizer, SAMPLE_RATE.toFloat())
            voskRecognizer = activeRecognizer
            speechService = service
            val started = service.startListening(voskListener)
            if (started) listening("Listening fully offline · live transcription") else releaseVoskSession()
            started
        } catch (error: Exception) {
            releaseVoskSession()
            fail("Microphone/recognizer failed: ${error.message ?: "unknown error"}")
            false
        }
    }

    @SuppressLint("MissingPermission")
    private fun startWhisperCapture(): Boolean {
        if (whisperRecognizer == null || !recording.compareAndSet(false, true)) return false
        return try {
            val minimum = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (minimum <= 0) error("Microphone buffer unavailable")
            val recorder = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minimum * 2,
            )
            if (recorder.state != AudioRecord.STATE_INITIALIZED) error("Microphone initialization failed")
            audioEnhancements = AudioEnhancementSession.attach(recorder)
            pcm = ByteArrayOutputStream()
            audioRecord = recorder
            startedAtMs = System.currentTimeMillis()
            val generation = ++sessionGeneration
            recorder.startRecording()
            captureThread = Thread({ capturePcm(recorder, minimum, generation) }, "iTantra-whisper-capture").apply { start() }
            listening("Listening fully offline · release to transcribe")
            true
        } catch (error: Throwable) {
            recording.set(false)
            releaseAudioRecord()
            fail("Microphone failed: ${error.message ?: error.javaClass.simpleName}")
            false
        }
    }

    private fun capturePcm(recorder: AudioRecord, bufferBytes: Int, generation: Int) {
        val samples = ShortArray(bufferBytes / 2)
        val highPass = SpeechHighPassFilter(SAMPLE_RATE)
        val voiceDetector = AdaptiveVoiceDetector()
        var heardSpeech = false
        var lastSpeechAt = System.currentTimeMillis()
        var automaticStop = false
        while (recording.get() && generation == sessionGeneration) {
            val count = recorder.read(samples, 0, samples.size)
            if (count <= 0) continue
            highPass.process(samples, count)
            val voice = voiceDetector.analyze(samples, count)
            if (voice.speech) {
                heardSpeech = true
                lastSpeechAt = System.currentTimeMillis()
            } else if (automaticEndpoint && heardSpeech && System.currentTimeMillis() - lastSpeechAt >= ENDPOINT_SILENCE_MS) {
                automaticStop = true
                recording.set(false)
            }
            val bytes = ByteArray(count * 2)
            repeat(count) { index ->
                val sample = samples[index].toInt()
                bytes[index * 2] = (sample and 0xff).toByte()
                bytes[index * 2 + 1] = ((sample ushr 8) and 0xff).toByte()
            }
            synchronized(pcm) { pcm.write(bytes) }
        }
        if (automaticStop && generation == sessionGeneration) finishAutomaticWhisperCapture(recorder, generation)
    }

    private fun finishAutomaticWhisperCapture(recorder: AudioRecord, generation: Int) {
        runCatching { recorder.stop() }
        releaseAudioRecord()
        val audio = synchronized(pcm) { pcm.toByteArray() }
        _state.update { it.copy(status = AsrStatus.PROCESSING, detail = "Pause detected · transcribing locally") }
        decodeWhisper(audio, generation)
    }

    private fun listening(detail: String) {
        _state.update { it.copy(status = AsrStatus.LISTENING, partialText = "", transcript = "", detail = detail) }
    }

    fun stop(cancel: Boolean = false): Boolean {
        val service = speechService
        if (service != null) {
            _state.update { it.copy(status = AsrStatus.PROCESSING, detail = "Finalizing offline transcript") }
            return if (cancel) {
                val stopped = service.cancel()
                releaseVoskSession()
                stopped
            } else service.stop()
        }
        if (!recording.compareAndSet(true, false)) return false
        val generation = sessionGeneration
        runCatching { audioRecord?.stop() }
        captureThread?.join(1500)
        releaseAudioRecord()
        if (cancel) {
            _state.update { it.copy(status = AsrStatus.READY, partialText = "", detail = "Offline model ready") }
            return true
        }
        val audio = synchronized(pcm) { pcm.toByteArray() }
        _state.update { it.copy(status = AsrStatus.PROCESSING, detail = "Transcribing locally · no internet") }
        decodeWhisper(audio, generation)
        return true
    }

    private fun decodeWhisper(audio: ByteArray, generation: Int) {
        decodeThread = Thread({
            try {
                val samples = FloatArray(audio.size / 2) { index ->
                    val low = audio[index * 2].toInt() and 0xff
                    val high = audio[index * 2 + 1].toInt()
                    ((high shl 8) or low).toShort() / 32768f
                }
                val text = synchronized(whisperEngineLock) {
                    val active = whisperRecognizer ?: error("Recognizer unloaded")
                    val stream = active.createStream()
                    try {
                        stream.acceptWaveform(samples, SAMPLE_RATE)
                        active.decode(stream)
                        active.getResult(stream).text.trim()
                    } finally { stream.release() }
                }
                if (generation == sessionGeneration) finishFinal(text)
            } catch (error: Throwable) {
                if (generation == sessionGeneration) fail("Recognition failed: ${error.message ?: error.javaClass.simpleName}")
            }
        }, "iTantra-whisper-decode").apply { start() }
    }

    private val voskListener = object : RecognitionListener {
        override fun onPartialResult(hypothesis: String) {
            _state.update { it.copy(partialText = resultText(hypothesis, "partial")) }
        }

        override fun onResult(hypothesis: String) {
            val segment = resultText(hypothesis, "text")
            if (segment.isBlank()) return
            if (completedSegments.lastOrNull() != segment) completedSegments += segment
            val transcript = completedSegments.joinToString(" ")
            val elapsed = elapsedMs()
            _state.update { it.copy(partialText = "", transcript = transcript, lastRecognitionMs = elapsed) }
            _events.tryEmit(AsrEvent.Segment(segment, transcript, elapsed))
        }

        override fun onFinalResult(hypothesis: String) {
            val finalSegment = resultText(hypothesis, "text")
            if (finalSegment.isNotBlank() && completedSegments.lastOrNull() != finalSegment) completedSegments += finalSegment
            releaseVoskSession()
            finishFinal(completedSegments.joinToString(" ").trim())
        }

        override fun onError(exception: Exception) {
            releaseVoskSession()
            fail("Recognition failed: ${exception.message ?: "unknown error"}")
        }

        override fun onTimeout() { stop() }
    }

    private fun finishFinal(text: String) {
        val elapsed = elapsedMs()
        _state.update {
            it.copy(
                status = AsrStatus.READY,
                partialText = "",
                transcript = text,
                lastRecognitionMs = elapsed,
                detail = if (text.isBlank()) "No speech detected — try again" else "Offline transcript complete",
            )
        }
        _events.tryEmit(AsrEvent.Final(text, elapsed))
    }

    private fun activeModelReady(languageCode: String) =
        if (languageCode in voskAssets) voskModel != null else whisperRecognizer != null

    private fun resultText(json: String, key: String): String = runCatching {
        JSONObject(json).optString(key).trim()
    }.getOrDefault("")

    private fun elapsedMs(): Long = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0)

    private fun releaseVoskSession() {
        runCatching { speechService?.shutdown() }
        runCatching { voskRecognizer?.close() }
        speechService = null
        voskRecognizer = null
    }

    private fun releaseAudioRecord() {
        audioEnhancements?.close()
        audioEnhancements = null
        runCatching { audioRecord?.release() }
        audioRecord = null
        captureThread = null
    }

    private fun releaseAll() {
        sessionGeneration++
        stop(cancel = true)
        releaseVoskSession()
        voskModel?.close()
        voskModel = null
        synchronized(whisperEngineLock) {
            whisperRecognizer?.release()
            whisperRecognizer = null
        }
    }

    private fun fail(message: String) {
        _state.update { it.copy(status = AsrStatus.ERROR, detail = message) }
        _events.tryEmit(AsrEvent.Failure(message))
    }

    private fun languageName(code: String) = languageNames[code] ?: code.uppercase()

    override fun close() {
        loadGeneration++
        releaseAll()
    }

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val ENDPOINT_SILENCE_MS = 700L
        val languageNames = mapOf(
            "en" to "Indian English",
            "hi" to "Hindi",
            "ta" to "Tamil",
            "te" to "Telugu",
            "kn" to "Kannada",
            "ml" to "Malayalam",
        )
    }
}
