package org.itantra.app.speech

import android.content.Context
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.Closeable
import java.io.File
import java.security.MessageDigest
import org.json.JSONObject

data class NeuralVoiceAudio(val samples: FloatArray, val sampleRate: Int, val voiceName: String)

/** Loads one external, competition-audited VITS voice at a time. */
class NeuralVoiceEngine(context: Context) : Closeable {
    private val appContext = context.applicationContext
    private val packStore = SpeechModelPackStore(appContext)
    private val verifiedFiles = mutableMapOf<String, VerifiedFile>()
    private val verifiedPrefs = appContext.getSharedPreferences("itantra-verified-voice-packs", Context.MODE_PRIVATE)
    private var loadedEngineKey: EngineKey? = null
    private var engine: OfflineTts? = null

    @Synchronized
    fun isInstalled(languageCode: String): Boolean = packStore.isInstalled(languageCode, SpeechPackKind.TTS)

    @Synchronized
    fun prewarm(languageCode: String) {
        val directory = packStore.activate(languageCode, SpeechPackKind.TTS) ?: return
        val pack = readPack(languageCode, directory)
        if (loadedEngineKey != pack.engineKey) load(pack)
    }

    @Synchronized
    fun generate(text: String, languageCode: String, speed: Float): NeuralVoiceAudio? {
        val directory = packStore.activate(languageCode, SpeechPackKind.TTS) ?: return null
        val pack = readPack(languageCode, directory)
        if (loadedEngineKey != pack.engineKey) load(pack)
        val active = engine ?: return null
        require(pack.speakerId in 0 until active.numSpeakers()) { "Voice-pack speaker is unavailable" }
        val spokenText = if (pack.stripTrailingPunctuation) {
            text.trim().trimEnd('.', '?', '!', '\u0964', '\u0965').trimEnd()
        } else {
            text.trim()
        }.ifBlank { text.trim() }
        val generation = GenerationConfig().apply {
            this.speed = speed.coerceIn(0.75f, 1.35f)
            sid = pack.speakerId
            extra = mapOf("emotion_id" to pack.emotionId.toString())
        }
        val audio = active.generateWithConfig(spokenText, generation)
        return NeuralVoiceAudio(audio.samples, audio.sampleRate, pack.voiceName)
    }

    private fun readPack(languageCode: String, directory: File): VoicePack {
        val manifestFile = File(directory, "pack.json")
        val manifest = JSONObject(manifestFile.readText())
        require(manifest.optInt("formatVersion", 0) == 1) { "Unsupported neural voice-pack format" }
        require(manifest.getString("language") == languageCode) { "Voice-pack language mismatch" }
        require(manifest.optString("engine") == "sherpa-vits") { "Unsupported voice engine" }

        fun packFile(key: String, required: Boolean = true): String {
            val relative = manifest.optString(key).trim()
            if (relative.isEmpty()) {
                require(!required) { "Voice pack is missing $key" }
                return ""
            }
            val file = File(directory, relative).canonicalFile
            val root = packStore.rootDirectory()
            require(file.path.startsWith(root.path + File.separator)) { "Unsafe voice-pack path" }
            require(file.isFile) { "Voice-pack file is missing: $relative" }
            manifest.optString("${key}Sha256").trim().lowercase().takeIf { it.isNotEmpty() }?.let { expected ->
                require(expected.matches(Regex("[0-9a-f]{64}"))) { "Invalid $key checksum" }
                verifySha256(file, expected)
            }
            return file.absolutePath
        }

        val dataDir = if (manifest.optBoolean("useBundledEspeak", false)) {
            val bundled = bundledEspeakDataDirectory(appContext).canonicalFile
            require(File(bundled, "phondata").isFile) { "Bundled phoneme data is unavailable" }
            bundled.absolutePath
        } else {
            packFile("dataDir", false)
        }

        val engineKey = EngineKey(
            model = packFile("model"),
            lexicon = packFile("lexicon", false),
            tokens = packFile("tokens"),
            dataDir = dataDir,
            dictDir = packFile("dictDir", false),
            noiseScale = manifest.optDouble("noiseScale", 0.667).toFloat(),
            noiseScaleW = manifest.optDouble("noiseScaleW", 0.8).toFloat(),
            lengthScale = manifest.optDouble("lengthScale", 1.0).toFloat(),
            threads = maxOf(
                manifest.optInt("threads", 2).coerceIn(1, 4),
                Runtime.getRuntime().availableProcessors().coerceIn(2, 4),
            ),
        )
        return VoicePack(
            engineKey = engineKey,
            voiceName = manifest.optString("name", "$languageCode neural"),
            speakerId = manifest.optInt("speakerId", 0).coerceAtLeast(0),
            emotionId = manifest.optInt("emotionId", 0).coerceIn(0, 31),
            stripTrailingPunctuation = manifest.optBoolean("stripTrailingPunctuation", false),
        )
    }

    private fun load(pack: VoicePack) {
        releaseEngine()
        val key = pack.engineKey
        val vits = OfflineTtsVitsModelConfig(
            model = key.model,
            lexicon = key.lexicon,
            tokens = key.tokens,
            dataDir = key.dataDir,
            dictDir = key.dictDir,
            noiseScale = key.noiseScale,
            noiseScaleW = key.noiseScaleW,
            lengthScale = key.lengthScale,
        )
        val model = OfflineTtsModelConfig().apply {
            this.vits = vits
            numThreads = key.threads
            debug = false
            provider = "cpu"
        }
        engine = OfflineTts(
            null,
            OfflineTtsConfig().apply {
                this.model = model
                maxNumSentences = 1
            },
        )
        loadedEngineKey = key
    }

    @Synchronized
    override fun close() = releaseEngine()

    private fun releaseEngine() {
        runCatching { engine?.release() }
        engine = null
        loadedEngineKey = null
    }

    private fun verifySha256(file: File, expected: String) {
        val len = file.length()
        val mtime = file.lastModified()
        val cached = verifiedFiles[file.path]
        if (cached?.length == len && cached.modifiedAt == mtime && cached.sha256 == expected) return
        val persisted = verifiedPrefs.getString(file.path, null)
        val expectedRecord = "$len:$mtime:$expected"
        if (persisted == expectedRecord) {
            verifiedFiles[file.path] = VerifiedFile(len, mtime, expected)
            return
        }
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered(64 * 1024).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        val actual = digest.digest().joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
        require(actual == expected) { "Voice-pack checksum mismatch: ${file.name}" }
        verifiedFiles[file.path] = VerifiedFile(len, mtime, expected)
        verifiedPrefs.edit().putString(file.path, expectedRecord).apply()
    }

    private data class VoicePack(
        val engineKey: EngineKey,
        val voiceName: String,
        val speakerId: Int,
        val emotionId: Int,
        val stripTrailingPunctuation: Boolean,
    )

    private data class EngineKey(
        val model: String,
        val lexicon: String,
        val tokens: String,
        val dataDir: String,
        val dictDir: String,
        val noiseScale: Float,
        val noiseScaleW: Float,
        val lengthScale: Float,
        val threads: Int,
    )

    private data class VerifiedFile(val length: Long, val modifiedAt: Long, val sha256: String)
}
