package org.itantra.app.speech

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.StorageService
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class AsrStatus { UNSUPPORTED, LOADING, READY, LISTENING, PROCESSING, ERROR }

data class OfflineAsrState(
    val status: AsrStatus = AsrStatus.UNSUPPORTED,
    val languageCode: String = "en",
    val partialText: String = "",
    val transcript: String = "",
    val inputLevel: Float = 0f,
    val modelLoadMs: Long = 0,
    val lastRecognitionMs: Long = 0,
    val detail: String = "Offline speech model not prepared",
)

sealed interface AsrEvent {
    data class Segment(val text: String, val transcript: String, val elapsedMs: Long) : AsrEvent
    data class Final(val text: String, val elapsedMs: Long, val stctsProsody: String? = null, val recordedDurationMs: Int = 0,
        val callGeneration: Int? = null) : AsrEvent
    data class Failure(val message: String) : AsrEvent
}

/**
 * Fully offline ASR. Interactive English deliberately uses the bundled quantized
 * Whisper Small model: Large-v3-Turbo exceeds the practical RAM/latency envelope of
 * mid-range Android phones. AI4Bharat IndicConformer remains available for the five
 * Indic languages, with Whisper Small as the fail-safe when that pack is unavailable.
 */
class OfflineSpeechRecognizer(context: Context, private val experimentalProsody: Boolean = false) : AutoCloseable {
    private val appContext = context.applicationContext
    private val supportedLanguages = setOf("en", "hi", "ta", "te", "kn", "ml", "bn", "mr", "gu", "pa", "or")
    private val _state = MutableStateFlow(OfflineAsrState())
    val state = _state.asStateFlow()
    private val _events = MutableSharedFlow<AsrEvent>(extraBufferCapacity = 8)
    val events = _events.asSharedFlow()

    @Volatile private var loadGeneration = 0
    @Volatile private var sessionGeneration = 0
    private var whisperRecognizer: OfflineRecognizer? = null
    private var whisperTurbo: WhisperTurboEngine? = null
    private var indicConformer: AI4BharatIndicConformerEngine? = null
    private var zipformerRecognizer: OnlineRecognizer? = null
    private var zipformerStream: OnlineStream? = null
    private var voskModel: Model? = null
    private var voskRecognizer: Recognizer? = null
    @Volatile private var activeEngineLabel = "Whisper Small"
    private var audioRecord: AudioRecord? = null
    private var audioEnhancements: AudioEnhancementSession? = null
    private var captureThread: Thread? = null
    private var decodeThread: Thread? = null
    private val whisperEngineLock = Any()
    private val recording = AtomicBoolean(false)
    private var pcm = ByteArrayOutputStream()
    private var startedAtMs = 0L
    @Volatile private var automaticEndpoint = false
    @Volatile private var activeTracker: SpeechEndpointTracker? = null
    @Volatile private var knownNames: List<String> = emptyList()
    @Volatile private var callCapture: ContinuousCallCapture? = null
    fun isCurrentCallResult(generation: Int): Boolean = generation == sessionGeneration && callCapture != null

    fun supports(languageCode: String): Boolean = languageCode in supportedLanguages

    fun updateKnownNames(names: Collection<String>) {
        knownNames = names.map(String::trim).filter(String::isNotBlank).distinctBy { it.lowercase() }
    }

    private fun isVoskAvailable(): Boolean {
        return try {
            appContext.assets.open("model-en/uuid").close()
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun extractVoskText(json: String, key: String): String = runCatching {
        JSONObject(json).optString(key).trim()
    }.getOrDefault("")

    private fun isZipformerAvailable(): Boolean {
        return try {
            appContext.assets.open("sherpa-onnx-streaming-zipformer-en-20M/tokens.txt").close()
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun formatTranscript(text: String): String {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return ""
        val isAllUpper = trimmed.all { it.isUpperCase() || !it.isLetter() }
        if (!isAllUpper) return trimmed
        val lower = trimmed.lowercase(java.util.Locale.ROOT)
        return Regex("(^|[.!?]\\s+)([a-z])").replace(lower) { matchResult ->
            matchResult.groupValues[1] + matchResult.groupValues[2].uppercase(java.util.Locale.ROOT)
        }
    }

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
                (_state.value.status in setOf(AsrStatus.READY, AsrStatus.LISTENING, AsrStatus.PROCESSING) && activeModelReady()))
        ) return

        releaseAll()
        val generation = ++loadGeneration
        val loadStartedAt = System.currentTimeMillis()
        _state.value = OfflineAsrState(
            status = AsrStatus.LOADING,
            languageCode = languageCode,
            detail = "Loading offline ${languageName(languageCode)} model",
        )
        when {
            languageCode == "en" && isVoskAvailable() ->
                prepareVosk(generation, loadStartedAt)
            languageCode == "en" && isZipformerAvailable() ->
                prepareStreamingZipformer(generation, loadStartedAt)
            languageCode != "en" && AI4BharatIndicConformerEngine.isInstalled(appContext) ->
                prepareIndicConformer(languageCode, generation, loadStartedAt)
            else -> prepareWhisperFallback(languageCode, generation, loadStartedAt)
        }
    }

    private fun prepareVosk(generation: Int, started: Long) {
        StorageService.unpack(
            appContext,
            "model-en",
            "model-en",
            { loaded ->
                if (generation != loadGeneration) loaded.close() else {
                    synchronized(whisperEngineLock) {
                        voskModel = loaded
                        activeEngineLabel = "Vosk Indian English (Streaming)"
                    }
                    ready("en", started, "Vosk streaming offline English ready · real-time ~0ms latency")
                }
            },
            { error ->
                Log.e(TAG, "Vosk unpack failed; falling back to Sherpa Zipformer", error)
                if (generation == loadGeneration) {
                    if (isZipformerAvailable()) prepareStreamingZipformer(generation, started)
                    else prepareWhisperFallback("en", generation, started, "Vosk fallback: ${error.message}")
                }
            },
        )
    }

    private fun prepareStreamingZipformer(generation: Int, started: Long) {
        Thread({
            try {
                val base = "sherpa-onnx-streaming-zipformer-en-20M"
                val featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80)
                val transducer = OnlineTransducerModelConfig(
                    encoder = "$base/encoder-epoch-99-avg-1.int8.onnx",
                    decoder = "$base/decoder-epoch-99-avg-1.onnx",
                    joiner = "$base/joiner-epoch-99-avg-1.int8.onnx",
                )
                val model = OnlineModelConfig(
                    transducer = transducer,
                    tokens = "$base/tokens.txt",
                    numThreads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4),
                    debug = false,
                    provider = "cpu",
                    modelType = "zipformer",
                )
                val config = OnlineRecognizerConfig(
                    featConfig = featConfig,
                    modelConfig = model,
                    decodingMethod = "greedy_search",
                    enableEndpoint = false,
                )
                val loaded = OnlineRecognizer(appContext.assets, config)
                if (generation != loadGeneration) loaded.release() else {
                    synchronized(whisperEngineLock) {
                        zipformerRecognizer = loaded
                        activeEngineLabel = "Sherpa Zipformer Streaming (sub-100ms)"
                    }
                    ready("en", started, "Sherpa Zipformer streaming offline English ready · real-time sub-100ms latency")
                }
            } catch (error: Throwable) {
                Log.e(TAG, "Streaming Zipformer failed; loading bundled fallback", error)
                if (generation == loadGeneration) prepareWhisperFallback("en", generation, started, "Zipformer fallback: ${error.message}")
            }
        }, "iTantra-zipformer-loader").start()
    }

    private fun prepareWhisperTurbo(generation: Int, started: Long) {
        Thread({
            try {
                val loaded = WhisperTurboEngine.load(appContext)
                if (generation != loadGeneration) loaded.close() else {
                    synchronized(whisperEngineLock) {
                        whisperTurbo = loaded
                        activeEngineLabel = "Whisper Large-v3-Turbo Q5"
                    }
                    ready("en", started, "Whisper Large-v3-Turbo offline English ready")
                }
            } catch (error: Throwable) {
                Log.e(TAG, "Premium English model failed; loading bundled fallback", error)
                if (generation == loadGeneration) prepareWhisperFallback("en", generation, started, "Turbo could not load")
            }
        }, "iTantra-whisper-turbo-loader").start()
    }

    private fun prepareIndicConformer(languageCode: String, generation: Int, started: Long) {
        Thread({
            try {
                val loaded = AI4BharatIndicConformerEngine.load(appContext)
                if (generation != loadGeneration) loaded.close() else {
                    synchronized(whisperEngineLock) {
                        indicConformer = loaded
                        activeEngineLabel = "AI4Bharat IndicConformer 600M INT8"
                    }
                    ready(languageCode, started, "AI4Bharat IndicConformer offline ${languageName(languageCode)} ready")
                }
            } catch (error: Throwable) {
                Log.e(TAG, "AI4Bharat model failed; loading bundled fallback", error)
                if (generation == loadGeneration) prepareWhisperFallback(languageCode, generation, started, "AI4Bharat could not load")
            }
        }, "iTantra-indicconformer-loader").start()
    }

    private fun prepareWhisperFallback(
        languageCode: String,
        generation: Int,
        started: Long,
        fallbackReason: String? = null,
    ) {
        Thread({
            try {
                val base = "sherpa-onnx-whisper-small"
                val tailPaddings = 25
                val whisper = OfflineWhisperModelConfig(
                    encoder = "$base/small-encoder.int8.onnx",
                    decoder = "$base/small-decoder.int8.onnx",
                    language = languageCode,
                    task = "transcribe",
                    tailPaddings = tailPaddings,
                )
                val model = OfflineModelConfig(
                    whisper = whisper,
                    tokens = "$base/small-tokens.txt",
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
                    synchronized(whisperEngineLock) {
                        whisperRecognizer = loaded
                        activeEngineLabel = if (languageCode == "en" && fallbackReason == null) {
                            "Whisper Small INT8 mobile"
                        } else {
                            "Whisper Small INT8 fallback"
                        }
                    }
                    val detail = buildString {
                        append("Whisper Small offline ${languageName(languageCode)} ready")
                        if (fallbackReason != null) append(" · $fallbackReason")
                        else if (languageCode == "en") append(" · phone-optimized interactive mode")
                        else append(" · install the AI4Bharat ASR pack for highest accuracy")
                    }
                    ready(languageCode, started, detail)
                }
            } catch (error: Throwable) {
                if (generation == loadGeneration) fail("Multilingual model failed: ${error.message ?: error.javaClass.simpleName}")
            }
        }, "iTantra-whisper-loader").start()
    }

    private fun ready(languageCode: String, started: Long, detail: String) {
        val loadMs = System.currentTimeMillis() - started
        _state.value = OfflineAsrState(
            status = AsrStatus.READY,
            languageCode = languageCode,
            modelLoadMs = loadMs,
            detail = detail,
        )
        Log.i(TAG, "model_ready language=$languageCode loadMs=$loadMs")
    }

    private var communicationCapture = false
    fun startListening(autoEndpoint: Boolean = false, communication: Boolean = false): Boolean {
        if (_state.value.status != AsrStatus.READY) return false
        if (communication) return startContinuousCall()
        automaticEndpoint = autoEndpoint
        communicationCapture = communication
        return startWhisperCapture()
    }

    private fun startContinuousCall(): Boolean {
        if (!activeModelReady() || callCapture != null || recording.get()) return false
        val generation = ++sessionGeneration
        val capture = ContinuousCallCapture(
            decode = { phrase ->
                val began = android.os.SystemClock.elapsedRealtime()
                val raw = FloatArray(phrase.pcm.size / 2) { i ->
                    (((phrase.pcm[i * 2 + 1].toInt() shl 8) or (phrase.pcm[i * 2].toInt() and 255)).toShort()) / 32768f
                }
                val prepared = SpeechSampleProcessor.prepareForWhisper(raw, SAMPLE_RATE)
                val text = if (generation == sessionGeneration) recognizeSamples(prepared.samples) else ""
                val corrected = SpeechNameCorrector.correct(text, knownNames)
                val elapsed = android.os.SystemClock.elapsedRealtime() - began
                Log.i(TAG, "call_decode audioMs=${phrase.durationMs} inferenceMs=$elapsed queueWaitMs=${began - phrase.capturedAtMs} captureContinues=true")
                AsrEvent.Final(corrected.text, elapsed, recordedDurationMs = phrase.durationMs, callGeneration = generation)
            },
            result = { event ->
                if (isCurrentCallResult(generation)) {
                    _state.update { it.copy(lastRecognitionMs = event.elapsedMs, transcript = event.text) }
                    if (!_events.tryEmit(event)) fail("Speech delivery cannot keep up; call stopped to avoid losing words")
                }
            },
            level = { value -> if (isCurrentCallResult(generation)) _state.update { it.copy(inputLevel = value) } },
            failure = { message -> if (isCurrentCallResult(generation)) fail(message) },
        )
        callCapture = capture
        listening("Listening continuously · processing phrases in parallel")
        return try { capture.start(); true } catch (error: Throwable) {
            capture.close(); callCapture = null
            fail("Call microphone failed: ${error.message}"); false
        }
    }

    private fun recognizeSamples(samples: FloatArray): String = synchronized(whisperEngineLock) {
        when {
            voskModel != null && _state.value.languageCode == "en" -> {
                val shortSamples = ShortArray(samples.size) { i -> (samples[i] * 32767f).toInt().coerceIn(-32768, 32767).toShort() }
                val recognizer = Recognizer(voskModel, SAMPLE_RATE.toFloat())
                try {
                    recognizer.acceptWaveForm(shortSamples, shortSamples.size)
                    formatTranscript(extractVoskText(recognizer.finalResult, "text"))
                } finally {
                    runCatching { recognizer.close() }
                }
            }
            zipformerRecognizer != null && _state.value.languageCode == "en" -> {
                val active = requireNotNull(zipformerRecognizer)
                val stream = active.createStream()
                try {
                    stream.acceptWaveform(samples, SAMPLE_RATE)
                    stream.inputFinished()
                    while (active.isReady(stream)) {
                        active.decode(stream)
                    }
                    formatTranscript(active.getResult(stream).text)
                } finally {
                    stream.release()
                }
            }
            whisperTurbo != null -> requireNotNull(whisperTurbo).transcribe(samples, knownNames)
            indicConformer != null -> requireNotNull(indicConformer).transcribe(samples, _state.value.languageCode)
            whisperRecognizer != null -> {
                val active = requireNotNull(whisperRecognizer)
                val stream = active.createStream()
                try { stream.acceptWaveform(samples, SAMPLE_RATE); active.decode(stream); active.getResult(stream).text.trim() }
                finally { stream.release() }
            }
            else -> error("Recognizer unloaded")
        }
    }

    @SuppressLint("MissingPermission")
    private fun startWhisperCapture(): Boolean {
        if (!activeModelReady() || !recording.compareAndSet(false, true)) return false
        return try {
            val minimum = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (minimum <= 0) error("Microphone buffer unavailable")
            val format = AudioFormat.Builder()
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .build()
            var recorder: AudioRecord? = null
            for (attempt in 0..2) {
                val candidate = AudioRecord.Builder()
                    .setAudioSource(if (communicationCapture) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.VOICE_RECOGNITION)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(max(minimum * 4, FRAME_SAMPLES * 2 * 8))
                    .build()
                if (candidate.state == AudioRecord.STATE_INITIALIZED) {
                    recorder = candidate
                    break
                }
                candidate.release()
                if (attempt < 2) Thread.sleep(40L)
            }
            val activeRecorder = recorder ?: error("Microphone initialization failed")
            audioEnhancements = AudioEnhancementSession.attach(
                recorder = activeRecorder,
                enableEchoCancellation = true,
                enableNoiseSuppression = true,
                enableAutomaticGain = false,
            )
            pcm = ByteArrayOutputStream(INITIAL_PCM_BYTES)
            audioRecord = activeRecorder
            startedAtMs = System.currentTimeMillis()
            val generation = ++sessionGeneration
            synchronized(whisperEngineLock) {
                runCatching { voskRecognizer?.close() }
                voskRecognizer = if (_state.value.languageCode == "en" && voskModel != null) {
                    Recognizer(voskModel, SAMPLE_RATE.toFloat())
                } else null

                zipformerStream?.release()
                zipformerStream = if (_state.value.languageCode == "en" && voskRecognizer == null) zipformerRecognizer?.createStream() else null
            }
            activeRecorder.startRecording()
            if (activeRecorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) error("Microphone did not enter recording state")
            captureThread = Thread({ capturePcm(activeRecorder, generation) }, "iTantra-whisper-capture").apply { start() }
            listening("Listening clearly · release to transcribe offline")
            Log.i(
                TAG,
                "capture_start autoEndpoint=$automaticEndpoint bufferBytes=${max(minimum * 4, FRAME_SAMPLES * 2 * 8)} " +
                    "noiseSuppression=${audioEnhancements?.noiseSuppressionEnabled == true}",
            )
            true
        } catch (error: Throwable) {
            recording.set(false)
            releaseAudioRecord()
            fail("Microphone failed: ${error.message ?: error.javaClass.simpleName}")
            false
        }
    }

    private fun capturePcm(recorder: AudioRecord, generation: Int) {
        val samples = ShortArray(FRAME_SAMPLES)
        val highPass = SpeechHighPassFilter(SAMPLE_RATE)
        val voiceDetector = AdaptiveVoiceDetector()
        val tracker = SpeechEndpointTracker(automaticEndpoint, SAMPLE_RATE)
        activeTracker = tracker
        var stopReason = SpeechStopReason.CONTINUE
        var captureFailure: String? = null
        var meterFrame = 0
        var smoothedInputLevel = 0f
        while (recording.get() && generation == sessionGeneration) {
            val count = recorder.read(samples, 0, samples.size, AudioRecord.READ_BLOCKING)
            if (count == AudioRecord.ERROR_DEAD_OBJECT) {
                captureFailure = "Microphone disconnected while listening"
                recording.set(false)
                break
            }
            if (count < 0) {
                captureFailure = "Microphone read failed ($count)"
                recording.set(false)
                break
            }
            if (count == 0) continue
            highPass.process(samples, count)
            val voice = voiceDetector.analyze(samples, count)
            stopReason = tracker.accept(voice, count)
            val measuredLevel = max(voice.rms / 2_200f, voice.peak / 9_000f).coerceIn(0f, 1f)
            smoothedInputLevel = smoothedInputLevel * .62f + measuredLevel * .38f
            if (++meterFrame % 4 == 0) {
                _state.update { current ->
                    if (current.status == AsrStatus.LISTENING) current.copy(inputLevel = smoothedInputLevel) else current
                }
            }
            synchronized(pcm) { writePcm16(pcm, samples, count) }
            val vRec = voskRecognizer
            if (vRec != null) {
                vRec.acceptWaveForm(samples, count)
                if (meterFrame % 4 == 0) {
                    val partial = extractVoskText(vRec.partialResult, "partial")
                    if (partial.isNotBlank()) {
                        val formatted = formatTranscript(partial)
                        _state.update { current ->
                            if (current.status == AsrStatus.LISTENING) current.copy(partialText = formatted) else current
                        }
                    }
                }
            } else {
                val currentStream = zipformerStream
                if (currentStream != null && zipformerRecognizer != null) {
                    val floatSamples = FloatArray(count) { i -> samples[i] / 32768f }
                    synchronized(whisperEngineLock) {
                        val recognizer = zipformerRecognizer
                        if (recognizer != null && zipformerStream === currentStream) {
                            currentStream.acceptWaveform(floatSamples, SAMPLE_RATE)
                            while (recognizer.isReady(currentStream)) {
                                recognizer.decode(currentStream)
                            }
                            if (meterFrame % 4 == 0) {
                                val partial = formatTranscript(recognizer.getResult(currentStream).text)
                                if (partial.isNotBlank()) {
                                    _state.update { current ->
                                        if (current.status == AsrStatus.LISTENING) current.copy(partialText = partial) else current
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (stopReason != SpeechStopReason.CONTINUE) {
                recording.set(false)
            }
        }
        if (generation != sessionGeneration) return
        if (captureFailure != null) {
            runCatching { recorder.stop() }
            releaseAudioRecord()
            fail(captureFailure)
        } else if (stopReason != SpeechStopReason.CONTINUE) {
            finishAutomaticWhisperCapture(recorder, generation, stopReason, tracker)
        }
    }

    private fun finishAutomaticWhisperCapture(
        recorder: AudioRecord,
        generation: Int,
        reason: SpeechStopReason,
        tracker: SpeechEndpointTracker,
    ) {
        runCatching { recorder.stop() }
        releaseAudioRecord()
        if (reason == SpeechStopReason.NO_SPEECH && !tracker.heardSpeech) {
            synchronized(whisperEngineLock) {
                runCatching { voskRecognizer?.close() }
                voskRecognizer = null
                zipformerStream?.release()
                zipformerStream = null
            }
            if (generation == sessionGeneration) finishFinal("")
            return
        }
        val audio = synchronized(pcm) { pcm.toByteArray() }
        val detail = when (reason) {
            SpeechStopReason.END_OF_SPEECH -> "Natural pause detected · understanding speech"
            SpeechStopReason.NO_SPEECH -> "No voice detected · checking audio"
            SpeechStopReason.MAX_DURATION -> "30 second limit reached · understanding speech"
            SpeechStopReason.CONTINUE -> "Understanding speech offline"
        }
        _state.update { it.copy(status = AsrStatus.PROCESSING, inputLevel = 0f, detail = detail) }
        decodeWhisper(audio, generation, tracker)
    }

    private fun listening(detail: String) {
        _state.update { it.copy(status = AsrStatus.LISTENING, partialText = "", transcript = "", inputLevel = 0f, detail = detail) }
    }

    fun stop(cancel: Boolean = false): Boolean {
        callCapture?.let { capture ->
            sessionGeneration++
            callCapture = null
            capture.close()
            _state.update { it.copy(status = AsrStatus.READY, inputLevel = 0f) }
            return true
        }
        if (!recording.compareAndSet(true, false)) return false
        val generation = sessionGeneration
        val threadToJoin = captureThread
        captureThread = null
        val tracker = activeTracker
        releaseAudioRecord()
        if (cancel) {
            synchronized(whisperEngineLock) {
                runCatching { voskRecognizer?.close() }
                voskRecognizer = null
                zipformerStream?.release()
                zipformerStream = null
            }
            _state.update { it.copy(status = AsrStatus.READY, partialText = "", inputLevel = 0f, detail = "Offline model ready") }
            return true
        }
        val audio = synchronized(pcm) { pcm.toByteArray() }
        _state.update { it.copy(status = AsrStatus.PROCESSING, inputLevel = 0f, detail = "Understanding speech locally · no internet") }
        decodeWhisper(audio, generation, tracker, threadToJoin)
        return true
    }

    /** Invalidate in-flight decoding as well as active capture when a call ends. */
    fun cancelSession() {
        sessionGeneration += 1
        stop(cancel = true)
        synchronized(whisperEngineLock) {
            runCatching { voskRecognizer?.close() }
            voskRecognizer = null
            zipformerStream?.release()
            zipformerStream = null
        }
        if (activeModelReady()) _state.update { it.copy(status = AsrStatus.READY, partialText = "", inputLevel = 0f) }
    }

    /** Reproducible on-device benchmark using recorded PCM, without opening a second microphone. */
    fun transcribeRecordedPcm(audio: ByteArray) {
        check(_state.value.status == AsrStatus.READY && !recording.get() && activeModelReady())
        require(audio.size in 2..(SAMPLE_RATE * 2 * 120) && audio.size % 2 == 0)
        startedAtMs = System.currentTimeMillis()
        val generation = ++sessionGeneration
        _state.update { it.copy(status = AsrStatus.PROCESSING) }
        decodeWhisper(audio, generation, null)
    }

    private fun decodeWhisper(audio: ByteArray, generation: Int, tracker: SpeechEndpointTracker?, pendingThread: Thread? = null) {
        decodeThread = Thread({
            pendingThread?.join(500)
            val benchmarkStarted = android.os.SystemClock.elapsedRealtime()
            try {
                val rawSamples = FloatArray(audio.size / 2) { index ->
                    val low = audio[index * 2].toInt() and 0xff
                    val high = audio[index * 2 + 1].toInt()
                    ((high shl 8) or low).toShort() / 32768f
                }
                Log.i(
                    TAG,
                    "decode_start audioMs=${rawSamples.size * 1_000L / SAMPLE_RATE} " +
                        "maxRms=${tracker?.maxRms ?: -1} maxPeak=${tracker?.maxPeak ?: -1}",
                )
                if (rawSamples.size < MINIMUM_AUDIO_SAMPLES ||
                    (tracker != null && tracker.maxPeak < SILENCE_PEAK && tracker.maxRms < SILENCE_RMS)
                ) {
                    synchronized(whisperEngineLock) {
                        runCatching { voskRecognizer?.close() }
                        voskRecognizer = null
                        zipformerStream?.release()
                        zipformerStream = null
                    }
                    if (generation == sessionGeneration) finishFinal("")
                    return@Thread
                }

                val vRec = synchronized(whisperEngineLock) {
                    val r = voskRecognizer
                    voskRecognizer = null
                    r
                }

                val currentStream = synchronized(whisperEngineLock) {
                    val s = zipformerStream
                    zipformerStream = null
                    s
                }

                val (decodedText, appliedGain) = when {
                    vRec != null -> {
                        try {
                            val text = extractVoskText(vRec.finalResult, "text")
                            formatTranscript(text) to 1f
                        } finally {
                            runCatching { vRec.close() }
                        }
                    }
                    currentStream != null -> {
                        try {
                            val text = synchronized(whisperEngineLock) {
                                val recognizer = zipformerRecognizer
                                if (recognizer != null) {
                                    currentStream.inputFinished()
                                    while (recognizer.isReady(currentStream)) {
                                        recognizer.decode(currentStream)
                                    }
                                    formatTranscript(recognizer.getResult(currentStream).text)
                                } else ""
                            }
                            text to 1f
                        } finally {
                            currentStream.release()
                        }
                    }
                    else -> {
                        val prepared = SpeechSampleProcessor.prepareForWhisper(rawSamples, SAMPLE_RATE)
                        val text = recognizeSamples(prepared.samples)
                        text to prepared.gain
                    }
                }

                val corrected = SpeechNameCorrector.correct(decodedText, knownNames)
                BenchmarkTrace.record("stt", rawSamples.size * 1_000L / SAMPLE_RATE,
                    android.os.SystemClock.elapsedRealtime() - benchmarkStarted)
                val prosody = if (experimentalProsody && _state.value.languageCode == "en") runCatching {
                    java.util.Base64.getEncoder().encodeToString(org.itantra.stcts.SparseProsody.encode(
                        org.itantra.stcts.SparseProsody.extract(rawSamples, SAMPLE_RATE)))
                }.getOrNull() else null
                if (generation == sessionGeneration) finishFinal(corrected.text, appliedGain, corrected.corrections, prosody,
                    (rawSamples.size * 1000L / SAMPLE_RATE).toInt())
            } catch (error: Throwable) {
                synchronized(whisperEngineLock) {
                    runCatching { voskRecognizer?.close() }
                    voskRecognizer = null
                    zipformerStream?.release()
                    zipformerStream = null
                }
                if (generation == sessionGeneration) fail("Recognition failed: ${error.message ?: error.javaClass.simpleName}")
            }
        }, "iTantra-whisper-decode").apply { start() }
    }

    private fun finishFinal(text: String, appliedGain: Float = 1f, nameCorrections: Int = 0, prosody: String? = null, recordedDurationMs: Int = 0) {
        val elapsed = elapsedMs()
        _state.update {
            it.copy(
                status = AsrStatus.READY,
                partialText = "",
                transcript = text,
                inputLevel = 0f,
                lastRecognitionMs = elapsed,
                detail = if (text.isBlank()) {
                    "No clear speech detected — hold, then speak toward the microphone"
                } else {
                    val enhancement = if (appliedGain > 1.15f) " · quiet voice enhanced %.1f×".format(appliedGain) else ""
                    val names = if (nameCorrections > 0) " · $nameCorrections known name corrected" else ""
                    "$activeEngineLabel transcript complete$enhancement$names"
                },
            )
        }
        Log.i(
            TAG,
            "decode_complete elapsedMs=$elapsed textChars=${text.length} appliedGain=$appliedGain " +
                "nameCorrections=$nameCorrections",
        )
        _events.tryEmit(AsrEvent.Final(text, elapsed, prosody, recordedDurationMs))
    }

    private fun activeModelReady() = voskModel != null || zipformerRecognizer != null || whisperRecognizer != null || whisperTurbo != null || indicConformer != null

    private fun writePcm16(output: ByteArrayOutputStream, samples: ShortArray, count: Int) {
        val bytes = ByteArray(count * 2)
        repeat(count) { index ->
            val sample = samples[index].toInt()
            bytes[index * 2] = (sample and 0xff).toByte()
            bytes[index * 2 + 1] = ((sample ushr 8) and 0xff).toByte()
        }
        output.write(bytes)
    }

    private fun elapsedMs(): Long = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0)

    private fun releaseAudioRecord() {
        audioEnhancements?.close()
        audioEnhancements = null
        runCatching { audioRecord?.release() }
        audioRecord = null
        captureThread = null
        activeTracker = null
    }

    private fun releaseAll() {
        sessionGeneration++
        stop(cancel = true)
        synchronized(whisperEngineLock) {
            runCatching { voskRecognizer?.close() }
            voskRecognizer = null
            runCatching { voskModel?.close() }
            voskModel = null
            zipformerStream?.release()
            zipformerStream = null
            zipformerRecognizer?.release()
            zipformerRecognizer = null
            whisperRecognizer?.release()
            whisperRecognizer = null
            whisperTurbo?.close()
            whisperTurbo = null
            indicConformer?.close()
            indicConformer = null
        }
    }

    private fun fail(message: String) {
        Log.e(TAG, message)
        _state.update { it.copy(status = AsrStatus.ERROR, inputLevel = 0f, detail = message) }
        _events.tryEmit(AsrEvent.Failure(message))
    }

    private fun languageName(code: String) = languageNames[code] ?: code.uppercase()

    override fun close() {
        loadGeneration++
        releaseAll()
    }

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val FRAME_SAMPLES = SAMPLE_RATE / 50
        const val INITIAL_PCM_BYTES = SAMPLE_RATE * 2 * 10
        const val MINIMUM_AUDIO_SAMPLES = SAMPLE_RATE / 4
        const val SILENCE_RMS = 35
        const val SILENCE_PEAK = 120
        const val TAG = "iTantraASR"
        val languageNames = mapOf(
            "en" to "Indian English",
            "hi" to "Hindi",
            "ta" to "Tamil",
            "te" to "Telugu",
            "kn" to "Kannada",
            "ml" to "Malayalam",
            "bn" to "Bengali",
            "mr" to "Marathi",
            "gu" to "Gujarati",
            "pa" to "Punjabi",
            "or" to "Odia",
        )
    }
}
