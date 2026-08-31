package org.itantra.app.speech

import android.content.Context
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.Closeable
import java.io.File
import org.json.JSONObject

data class NeuralVoiceAudio(val samples: FloatArray, val sampleRate: Int, val voiceName: String)

/** Loads one external, competition-audited VITS voice at a time. */
class NeuralVoiceEngine(context: Context) : Closeable {
    private val appContext = context.applicationContext
    private val packStore = SpeechModelPackStore(appContext)
    private var loadedLanguage: String? = null
    private var loadedVoiceName = ""
    private var engine: OfflineTts? = null

    @Synchronized
    fun isInstalled(languageCode: String): Boolean = packStore.isInstalled(languageCode, SpeechPackKind.TTS)

    @Synchronized
    fun generate(text: String, languageCode: String, speed: Float): NeuralVoiceAudio? {
        val pack = packStore.activate(languageCode, SpeechPackKind.TTS) ?: return null
        if (loadedLanguage != languageCode) load(languageCode, pack)
        val active = engine ?: return null
        val audio = active.generate(text, 0, speed)
        return NeuralVoiceAudio(audio.samples, audio.sampleRate, loadedVoiceName)
    }

    private fun load(languageCode: String, directory: File) {
        releaseEngine()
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
            require(file.path.startsWith(directory.canonicalPath + File.separator)) { "Unsafe voice-pack path" }
            require(file.isFile) { "Voice-pack file is missing: $relative" }
            return file.absolutePath
        }

        val vits = OfflineTtsVitsModelConfig(
            model = packFile("model"),
            lexicon = packFile("lexicon", false),
            tokens = packFile("tokens"),
            dataDir = packFile("dataDir", false),
            dictDir = packFile("dictDir", false),
            noiseScale = manifest.optDouble("noiseScale", 0.667).toFloat(),
            noiseScaleW = manifest.optDouble("noiseScaleW", 0.8).toFloat(),
            lengthScale = manifest.optDouble("lengthScale", 1.0).toFloat(),
        )
        val model = OfflineTtsModelConfig().apply {
            this.vits = vits
            numThreads = manifest.optInt("threads", 2).coerceIn(1, 4)
            debug = false
            provider = "cpu"
        }
        engine = OfflineTts(
            appContext.assets,
            OfflineTtsConfig().apply {
                this.model = model
                maxNumSentences = 1
            },
        )
        loadedLanguage = languageCode
        loadedVoiceName = manifest.optString("name", "$languageCode neural")
    }

    @Synchronized
    override fun close() = releaseEngine()

    private fun releaseEngine() {
        runCatching { engine?.release() }
        engine = null
        loadedLanguage = null
        loadedVoiceName = ""
    }
}
