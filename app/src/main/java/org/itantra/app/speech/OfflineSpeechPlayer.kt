package org.itantra.app.speech

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.PlaybackParams
import android.os.Build
import com.reecedunn.espeak.SpeechSynthesis
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipInputStream
import org.itantra.app.R

data class OfflineTtsState(
    val ready: Boolean,
    val detail: String,
    val languageCode: String? = null,
    val synthesisMs: Long = 0,
    val audioMs: Long = 0,
    val realTimeFactor: Float = 0f,
    val playbackComplete: Boolean = false,
    val messageId: String? = null,
    val modelMissing: Boolean = false,
    val missingModelName: String? = null,
)

internal const val ESPEAK_DATA_VERSION = "1.52.0"

internal fun bundledEspeakDataDirectory(context: Context): File =
    File(context.noBackupFilesDir, "itantra-espeak/$ESPEAK_DATA_VERSION/espeak-ng-data")

/** Six-language, fully offline TTS with neural voice packs and a bundled eSpeak NG fallback. */
class OfflineSpeechPlayer(
    context: Context,
    private val onState: (OfflineTtsState) -> Unit,
) : SpeechSynthesis.Callback {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val neuralVoice = NeuralVoiceEngine(appContext)
    private val worker = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "iTantra-offline-tts") }
    private val requestSequence = AtomicLong()
    @Volatile private var engine: SpeechSynthesis? = null
    @Volatile private var activeTrack: AudioTrack? = null
    @Volatile private var shuttingDown = false
    private var activeRequest = 0L
    private var activeLanguage = "en"
    private var synthesisStartedAt = 0L
    private var generatedBytes = 0L
    private var activeEmergency = false
    private var activePlaybackSpeed = 1.0f
    private var activeMessageId: String? = null
    private var previousAlarmVolume: Int? = null
    private var focusRequest: AudioFocusRequest? = null

    init {
        onState(OfflineTtsState(false, "Checking installed neural voices"))
        worker.execute {
            try {
                // Extract bundled phoneme tables required by Sherpa-ONNX Piper neural packs (useBundledEspeak=true).
                installVoiceData()
                val installedNeural = REQUIRED_LANGUAGES.filter { neuralVoice.isInstalled(it) }.sorted()
                val detail = if (installedNeural.isNotEmpty()) {
                    "Neural voices ready (${installedNeural.joinToString(", ")})"
                } else {
                    "Neural TTS voice packs missing — install speech packs for spoken output"
                }
                onState(
                    OfflineTtsState(
                        ready = installedNeural.isNotEmpty(),
                        detail = detail,
                        modelMissing = installedNeural.isEmpty(),
                        missingModelName = if (installedNeural.isEmpty()) "speech-model-packs/<lang>/tts" else null,
                    ),
                )
            } catch (error: Throwable) {
                onState(OfflineTtsState(false, "Offline TTS init failed: ${error.message ?: error.javaClass.simpleName}"))
            }
        }
    }

    fun isNeuralVoiceInstalled(languageCode: String): Boolean =
        neuralVoice.isInstalled(normalizeLanguage(languageCode))

    fun installedNeuralLanguages(): Set<String> =
        REQUIRED_LANGUAGES.filter { neuralVoice.isInstalled(it) }.toSet()

    fun expectedVoiceModelName(languageCode: String): String =
        runCatching { SpeechModelCatalog.requireLanguage(normalizeLanguage(languageCode)).preferredTtsEngine }
            .getOrDefault("Neural VITS ($languageCode)")

    fun prewarm(languageCode: String) {
        if (!shuttingDown) worker.execute { runCatching { neuralVoice.prewarm(normalizeLanguage(languageCode)) } }
    }

    fun refreshInstalledVoices() {
        if (shuttingDown) return
        worker.execute {
            val installedNeural = REQUIRED_LANGUAGES.filter { neuralVoice.isInstalled(it) }.sorted()
            val detail = if (installedNeural.isNotEmpty()) {
                "Neural voices ready (${installedNeural.joinToString(", ")})"
            } else {
                "Neural TTS voice packs missing — install speech packs for spoken output"
            }
            onState(
                OfflineTtsState(
                    ready = installedNeural.isNotEmpty(),
                    detail = detail,
                    modelMissing = installedNeural.isEmpty(),
                    missingModelName = if (installedNeural.isEmpty()) "speech-model-packs/<lang>/tts" else null,
                ),
            )
        }
    }

    fun speak(text: String, languageCode: String, emergency: Boolean, stctsProsody: String? = null, messageId: String? = null, playbackSpeed: Float = 1.0f) {
        val clean = sanitizeForSpeech(text, normalizeLanguage(languageCode))
        if (clean.isBlank() || shuttingDown) return
        val requestId = requestSequence.incrementAndGet()
        if (emergency) interruptCurrentSpeech()
        val speed = if (playbackSpeed in 0.5f..2.5f) playbackSpeed else 1.0f
        activePlaybackSpeed = speed
        worker.execute {
            activeMessageId = messageId
            val requested = languageCode.trim().lowercase()
            if (requested !in REQUIRED_LANGUAGES) {
                val expectedName = expectedVoiceModelName("en")
                android.util.Log.w("iTantraTTS", "unsupported_tts_language lang=$languageCode")
                onState(
                    OfflineTtsState(
                        ready = false,
                        detail = "Voice output unsupported for language '$languageCode'",
                        languageCode = languageCode,
                        messageId = messageId,
                        modelMissing = true,
                        missingModelName = expectedName,
                    ),
                )
                return@execute
            }
            val normalizedLanguage = normalizeLanguage(requested)
            android.util.Log.i(
                "iTantraTTS",
                "speak_request id=$requestId lang=$normalizedLanguage emergency=$emergency speed=$speed len=${clean.length} text=$clean",
            )
            // Strict neural voice selection: never silently fall back to an unrelated language or robotic eSpeak.
            if (neuralVoice.isInstalled(normalizedLanguage)) {
                speakWithNeuralVoice(clean, normalizedLanguage, emergency, speed, requestId)
                return@execute
            }
            val expectedPack = expectedVoiceModelName(normalizedLanguage)
            android.util.Log.w(
                "iTantraTTS",
                "neural_pack_missing lang=$normalizedLanguage pack=$expectedPack skipping_robotic_fallback=true",
            )
            onState(
                OfflineTtsState(
                    ready = false,
                    detail = "Neural ${languageName(normalizedLanguage)} voice model ($expectedPack) is missing — install the ${languageName(normalizedLanguage)} TTS pack to hear speech",
                    languageCode = normalizedLanguage,
                    messageId = messageId,
                    modelMissing = true,
                    missingModelName = expectedPack,
                ),
            )
        }
    }

    private fun speakWithNeuralVoice(
        text: String,
        languageCode: String,
        emergency: Boolean,
        playbackSpeed: Float = 1.0f,
        requestId: Long = activeRequest,
    ) {
        activeRequest = requestId
        activeLanguage = languageCode
        activeEmergency = emergency
        synthesisStartedAt = System.currentTimeMillis()
        try {
            onState(OfflineTtsState(true, "Generating clear neural ${languageName(languageCode)} voice", languageCode))
            val baseSpeed = if (emergency) 1.08f else 1.0f
            val neuralSpeed = (baseSpeed * (if (playbackSpeed in 0.75f..1.35f) playbackSpeed else 1.0f)).coerceIn(0.75f, 1.35f)
            val chunks = splitSpeechChunks(text)
            var totalSamples = 0L
            var totalSynthesisMs = 0L
            var sampleRate = 22_050
            var voiceName = "$languageCode neural"
            var trackPrepared = false

            for (chunk in chunks) {
                val chunkStart = System.currentTimeMillis()
                val result = neuralVoice.generate(chunk, languageCode, neuralSpeed)
                    ?: error("Neural voice pack unavailable")
                totalSynthesisMs += (System.currentTimeMillis() - chunkStart).coerceAtLeast(1)
                sampleRate = result.sampleRate
                voiceName = result.voiceName
                val pcm = floatsToPcm16(result.samples)
                generatedBytes += pcm.size.toLong()
                totalSamples += result.samples.size.toLong()
                if (!trackPrepared) {
                    generatedBytes = pcm.size.toLong()
                    // Speed is already baked into the synthesized neural waveform via GenerationConfig.speed.
                    prepareAudio(sampleRate, emergency, 1.0f)
                    trackPrepared = true
                    android.util.Log.i(
                        "iTantraTTS",
                        "tts_neural_first_chunk id=$requestId lang=$languageCode voice=$voiceName sampleRate=$sampleRate synthMs=$totalSynthesisMs pcmBytes=${pcm.size} chunks=${chunks.size}",
                    )
                }
                activeTrack?.write(pcm, 0, pcm.size, AudioTrack.WRITE_BLOCKING)
            }
            val audioMs = ((totalSamples * 1000L) / sampleRate).coerceAtLeast(1)
            drainQueuedAudio(sampleRate)
            releaseAudio()
            onState(
                OfflineTtsState(
                    true,
                    "$voiceName playback complete",
                    languageCode,
                    totalSynthesisMs.coerceAtLeast(1),
                    audioMs,
                    totalSynthesisMs.coerceAtLeast(1).toFloat() / audioMs,
                    playbackComplete = true,
                    messageId = activeMessageId,
                    modelMissing = false,
                )
            )
        } catch (error: Throwable) {
            val expectedPack = expectedVoiceModelName(languageCode)
            android.util.Log.w("iTantraTTS", "tts_neural_failed id=$requestId lang=$languageCode pack=$expectedPack", error)
            releaseAudio()
            onState(
                OfflineTtsState(
                    ready = false,
                    detail = "Neural ${languageName(languageCode)} voice ($expectedPack) could not run: ${error.message ?: error.javaClass.simpleName}",
                    languageCode = languageCode,
                    messageId = activeMessageId,
                    modelMissing = true,
                    missingModelName = expectedPack,
                ),
            )
        }
    }

    private fun splitSpeechChunks(text: String, maxChunkChars: Int = 72): List<String> {
        val trimmed = text.trim()
        if (trimmed.length <= maxChunkChars) return listOf(trimmed)
        val rawParts = trimmed.split(Regex("(?<=[.!?\\u0964\\u0965,\\n])\\s+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (rawParts.size <= 1) return listOf(trimmed)
        val merged = mutableListOf<String>()
        val current = StringBuilder()
        for (part in rawParts) {
            if (current.isNotEmpty() && current.length + part.length + 1 > maxChunkChars) {
                merged += current.toString().trim()
                current.setLength(0)
            }
            if (current.isNotEmpty()) current.append(' ')
            current.append(part)
            // Always flush first substantial clause early so audio starts speaking immediately.
            if (merged.isEmpty() && current.length >= 16) {
                merged += current.toString().trim()
                current.setLength(0)
            }
        }
        if (current.isNotEmpty()) merged += current.toString().trim()
        return merged.ifEmpty { listOf(trimmed) }
    }

    private fun speakWithEspeak(
        text: String,
        languageCode: String,
        emergency: Boolean,
        playbackSpeed: Float = 1.0f,
        requestId: Long = activeRequest,
    ) {
        val synthesizer = engine ?: return
        activeRequest = requestId
        activeLanguage = languageCode
        activeEmergency = emergency
        generatedBytes = 0
        synthesisStartedAt = System.currentTimeMillis()
        try {
            val selected = synthesizer.setFemaleLanguage(activeLanguage) || synthesizer.setLanguage(activeLanguage)
            if (!selected) {
                android.util.Log.e("iTantraTTS", "espeak_no_voice id=$requestId lang=$activeLanguage")
                onState(OfflineTtsState(true, "No bundled $activeLanguage voice", activeLanguage))
                return
            }
            val baseRate = if (emergency) 150 else 158
            synthesizer.setRate((baseRate * playbackSpeed.coerceIn(0.6f, 2.0f)).toInt().coerceIn(80, 450))
            synthesizer.setVolume(100)
            synthesizer.setPitch(if (emergency) 52 else 56)
            // eSpeak setRate already controls speech tempo; keep AudioTrack at 1.0x to avoid double-speed/TSM artifacts.
            prepareAudio(synthesizer.sampleRate, emergency, 1.0f)
            android.util.Log.i(
                "iTantraTTS",
                "tts_espeak_start id=$requestId lang=$activeLanguage sampleRate=${synthesizer.sampleRate} len=${text.length}",
            )
            onState(OfflineTtsState(true, "Speaking locally with bundled ${languageName(activeLanguage)} voice", activeLanguage))
            if (!synthesizer.synthesize(text)) error("Synthesis rejected")
        } catch (error: Throwable) {
            android.util.Log.e("iTantraTTS", "tts_espeak_failed id=$requestId lang=$activeLanguage", error)
            releaseAudio()
            onState(OfflineTtsState(true, "TTS error: ${error.message ?: error.javaClass.simpleName}", activeLanguage))
        }
    }

    private fun floatsToPcm16(samples: FloatArray): ByteArray {
        val output = ByteArray(samples.size * 2)
        samples.forEachIndexed { index, sample ->
            val value = (sample.coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt()
            output[index * 2] = value.toByte()
            output[index * 2 + 1] = (value shr 8).toByte()
        }
        return output
    }

    override fun onAudio(pcm16: ByteArray) {
        if (pcm16.isEmpty() || shuttingDown) return
        generatedBytes += pcm16.size
        activeTrack?.write(pcm16, 0, pcm16.size, AudioTrack.WRITE_BLOCKING)
    }

    override fun onComplete() {
        val synthesisMs = (System.currentTimeMillis() - synthesisStartedAt).coerceAtLeast(1)
        val sampleRate = engine?.sampleRate ?: 22_050
        val audioMs = ((generatedBytes * 1000L) / (sampleRate * 2L)).coerceAtLeast(1)
        val rtf = synthesisMs.toFloat() / audioMs
        BenchmarkTrace.record("tts-including-streamed-playback", audioMs, synthesisMs)
        val language = activeLanguage
        android.util.Log.i(
            "iTantraTTS",
            "tts_espeak_complete id=$activeRequest lang=$language sampleRate=$sampleRate pcmBytes=$generatedBytes audioMs=$audioMs",
        )
        drainQueuedAudio(sampleRate)
        releaseAudio()
        onState(
            OfflineTtsState(
                ready = true,
                detail = "Bundled ${languageName(language)} playback complete",
                languageCode = language,
                synthesisMs = synthesisMs,
                audioMs = audioMs,
                realTimeFactor = rtf,
                playbackComplete = true,
                messageId = activeMessageId,
            )
        )
    }

    private fun prepareAudio(sampleRate: Int, emergency: Boolean, speed: Float = 1.0f) {
        releaseAudio()
        val usage = if (emergency) AudioAttributes.USAGE_ALARM
            else if (audioManager.mode == AudioManager.MODE_IN_COMMUNICATION) AudioAttributes.USAGE_VOICE_COMMUNICATION
            else AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY
        val attributes = AudioAttributes.Builder()
            .setUsage(usage)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val minimum = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            .takeIf { it > 0 } ?: (sampleRate * 2)
        // 16-bit mono PCM requires 2-byte frame alignment; sampleRate / 2 for 22050 Hz is 11025 (odd) and fails build().
        val unalignedBytes = minimum.coerceAtLeast(sampleRate)
        val bufferSizeInBytes = unalignedBytes + (unalignedBytes and 1)
        val track = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(bufferSizeInBytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        requestFocus(attributes, emergency)
        if (emergency) maximizeAlarmVolume()
        activeTrack = track
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && kotlin.math.abs(speed - 1.0f) > 0.01f) {
            runCatching {
                track.playbackParams = PlaybackParams().setSpeed(speed.coerceIn(0.5f, 2.5f))
            }
        }
        track.play()
    }

    private fun requestFocus(attributes: AudioAttributes, emergency: Boolean) {
        val request = AudioFocusRequest.Builder(
            if (emergency) AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE else AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
        ).setAudioAttributes(attributes).setOnAudioFocusChangeListener { }.build()
        focusRequest = request
        runCatching { audioManager.requestAudioFocus(request) }
    }

    private fun maximizeAlarmVolume() {
        runCatching {
            previousAlarmVolume = audioManager.getStreamVolume(AudioManager.STREAM_ALARM)
            audioManager.setStreamVolume(
                AudioManager.STREAM_ALARM,
                audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM),
                0,
            )
        }
    }

    private fun interruptCurrentSpeech() {
        runCatching { engine?.stop() }
        runCatching { activeTrack?.pause() }
        runCatching { activeTrack?.flush() }
    }

    private fun drainQueuedAudio(sampleRate: Int) {
        val track = activeTrack ?: return
        val totalFrames = generatedBytes / 2L
        val playedFrames = track.playbackHeadPosition.toLong() and 0xffffffffL
        val remainingFrames = (totalFrames - playedFrames).coerceAtLeast(0)
        val remainingMs = ((remainingFrames * 1000L) / sampleRate).coerceAtMost(30_000L)
        if (remainingMs > 0 && !shuttingDown) runCatching { Thread.sleep(remainingMs + 40L) }
    }

    private fun releaseAudio() {
        val track = activeTrack
        activeTrack = null
        runCatching { track?.stop() }
        runCatching { track?.release() }
        focusRequest?.let { request -> runCatching { audioManager.abandonAudioFocusRequest(request) } }
        focusRequest = null
        if (activeEmergency) {
            previousAlarmVolume?.let { volume ->
                runCatching { audioManager.setStreamVolume(AudioManager.STREAM_ALARM, volume, 0) }
            }
            previousAlarmVolume = null
            activeEmergency = false
        }
    }

    private fun installVoiceData(): File {
        val target = File(appContext.noBackupFilesDir, "itantra-espeak/$ESPEAK_DATA_VERSION")
        val marker = File(target, ".complete")
        if (marker.isFile && File(target, "espeak-ng-data/phondata").isFile) return target
        target.deleteRecursively()
        target.mkdirs()
        val canonicalRoot = target.canonicalFile
        ZipInputStream(appContext.resources.openRawResource(R.raw.espeakdata).buffered()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                val output = File(target, entry.name).canonicalFile
                require(output.path.startsWith(canonicalRoot.path + File.separator)) { "Unsafe voice-data path" }
                if (entry.isDirectory) output.mkdirs() else {
                    output.parentFile?.mkdirs()
                    output.outputStream().buffered().use { zip.copyTo(it) }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        require(File(target, "espeak-ng-data/phondata").isFile) { "Incomplete eSpeak voice data" }
        marker.writeText(ESPEAK_DATA_VERSION)
        return target
    }

    fun shutdown() {
        shuttingDown = true
        interruptCurrentSpeech()
        releaseAudio()
        neuralVoice.close()
        worker.shutdownNow()
    }

    private fun normalizeLanguage(code: String) = if (code in REQUIRED_LANGUAGES) code else "en"
    private fun languageName(code: String) = LANGUAGE_NAMES[code] ?: code.uppercase()

    internal companion object {
        val REQUIRED_LANGUAGES = setOf("en", "hi", "kn", "ml", "ta", "te", "bn", "mr", "gu", "pa", "or")
        val LANGUAGE_NAMES = mapOf(
            "en" to "English", "hi" to "Hindi", "kn" to "Kannada",
            "ml" to "Malayalam", "ta" to "Tamil", "te" to "Telugu",
            "bn" to "Bengali", "mr" to "Marathi", "gu" to "Gujarati",
            "pa" to "Punjabi", "or" to "Odia",
        )
        private val ZERO_WIDTH_OR_CONTROL = Regex("[\\u200B\\uFEFF\\u0000-\\u001F]")
        private val MULTI_SPACE = Regex("\\s+")

        /**
         * Removes invisible BOM/zero-width-space/control characters and normalizes whitespace
         * before passing text to neural or eSpeak synthesizers while preserving valid Indic ZWNJ/ZWJ.
         */
        internal fun sanitizeForSpeech(text: String, languageCode: String): String {
            return text
                .replace(ZERO_WIDTH_OR_CONTROL, " ")
                .replace(MULTI_SPACE, " ")
                .trim()
        }
    }
}
