package org.itantra.app.speech

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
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
    private var previousAlarmVolume: Int? = null
    private var focusRequest: AudioFocusRequest? = null

    init {
        onState(OfflineTtsState(false, "Preparing bundled open-source voices"))
        worker.execute {
            try {
                val dataRoot = installVoiceData()
                val loaded = SpeechSynthesis(dataRoot.absolutePath, this)
                val available = loaded.getAvailableVoices().toList().chunked(4).mapNotNull { it.firstOrNull() }.toSet()
                val missing = REQUIRED_LANGUAGES.filterNot { requested -> available.any { it == requested || it.startsWith("$requested-") } }
                if (missing.isNotEmpty()) error("Voice data missing: ${missing.joinToString()}")
                engine = loaded
                onState(OfflineTtsState(true, "Six offline voices ready · neural packs preferred"))
            } catch (error: Throwable) {
                onState(OfflineTtsState(false, "Offline TTS failed: ${error.message ?: error.javaClass.simpleName}"))
            }
        }
    }

    fun speak(text: String, languageCode: String, emergency: Boolean) {
        val clean = text.trim()
        if (clean.isBlank() || shuttingDown) return
        val requestId = requestSequence.incrementAndGet()
        if (emergency) interruptCurrentSpeech()
        worker.execute {
            val normalizedLanguage = normalizeLanguage(languageCode)
            if (neuralVoice.isInstalled(normalizedLanguage)) {
                speakWithNeuralVoice(clean, normalizedLanguage, emergency)
                return@execute
            }
            val synthesizer = engine
            if (synthesizer == null) {
                onState(OfflineTtsState(false, "Open-source voice engine is still loading", languageCode))
                return@execute
            }
            activeRequest = requestId
            activeLanguage = normalizeLanguage(languageCode)
            activeEmergency = emergency
            generatedBytes = 0
            synthesisStartedAt = System.currentTimeMillis()
            try {
                if (!synthesizer.setFemaleLanguage(activeLanguage) && !synthesizer.setLanguage(activeLanguage)) error("No bundled $activeLanguage voice")
                synthesizer.setRate(if (emergency) 150 else 158)
                synthesizer.setVolume(100)
                synthesizer.setPitch(if (emergency) 52 else 56)
                prepareAudio(synthesizer.sampleRate, emergency)
                onState(OfflineTtsState(true, "Speaking locally with bundled ${languageName(activeLanguage)} voice", activeLanguage))
                if (!synthesizer.synthesize(clean)) error("Synthesis rejected")
            } catch (error: Throwable) {
                releaseAudio()
                onState(OfflineTtsState(true, "TTS error: ${error.message ?: error.javaClass.simpleName}", activeLanguage))
            }
        }
    }

    private fun speakWithNeuralVoice(text: String, languageCode: String, emergency: Boolean) {
        activeLanguage = languageCode
        activeEmergency = emergency
        synthesisStartedAt = System.currentTimeMillis()
        try {
            onState(OfflineTtsState(true, "Generating clear neural ${languageName(languageCode)} voice", languageCode))
            val result = neuralVoice.generate(text, languageCode, if (emergency) 1.08f else 1f)
                ?: error("Neural voice pack disappeared")
            val synthesisMs = (System.currentTimeMillis() - synthesisStartedAt).coerceAtLeast(1)
            val pcm = floatsToPcm16(result.samples)
            generatedBytes = pcm.size.toLong()
            prepareAudio(result.sampleRate, emergency)
            activeTrack?.write(pcm, 0, pcm.size, AudioTrack.WRITE_BLOCKING)
            val audioMs = ((result.samples.size * 1000L) / result.sampleRate).coerceAtLeast(1)
            drainQueuedAudio(result.sampleRate)
            releaseAudio()
            onState(OfflineTtsState(true, "${result.voiceName} playback complete", languageCode, synthesisMs, audioMs, synthesisMs.toFloat() / audioMs))
        } catch (error: Throwable) {
            releaseAudio()
            onState(OfflineTtsState(true, "Neural voice unavailable; using compact fallback", languageCode))
            speakWithEspeak(text, languageCode, emergency)
        }
    }

    private fun speakWithEspeak(text: String, languageCode: String, emergency: Boolean) {
        val synthesizer = engine ?: return
        activeLanguage = languageCode
        activeEmergency = emergency
        generatedBytes = 0
        synthesisStartedAt = System.currentTimeMillis()
        if (!synthesizer.setFemaleLanguage(activeLanguage) && !synthesizer.setLanguage(activeLanguage)) return
        synthesizer.setRate(if (emergency) 150 else 158)
        synthesizer.setVolume(100)
        synthesizer.setPitch(if (emergency) 52 else 56)
        prepareAudio(synthesizer.sampleRate, emergency)
        synthesizer.synthesize(text)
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
        val language = activeLanguage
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
            )
        )
    }

    private fun prepareAudio(sampleRate: Int, emergency: Boolean) {
        releaseAudio()
        val usage = if (emergency) AudioAttributes.USAGE_ALARM else AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY
        val attributes = AudioAttributes.Builder()
            .setUsage(usage)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val minimum = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val track = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(minimum.coerceAtLeast(sampleRate))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        requestFocus(attributes, emergency)
        if (emergency) maximizeAlarmVolume()
        activeTrack = track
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

    private companion object {
        val REQUIRED_LANGUAGES = setOf("en", "hi", "kn", "ml", "ta", "te")
        val LANGUAGE_NAMES = mapOf(
            "en" to "English", "hi" to "Hindi", "kn" to "Kannada",
            "ml" to "Malayalam", "ta" to "Tamil", "te" to "Telugu",
        )
    }
}
