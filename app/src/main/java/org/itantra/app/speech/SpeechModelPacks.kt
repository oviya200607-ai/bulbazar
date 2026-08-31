package org.itantra.app.speech

import android.content.Context
import java.io.File

enum class SpeechPackKind { STT, TTS, TRANSLATION }

data class SpeechLanguagePack(
    val languageCode: String,
    val displayName: String,
    val sttEngine: String,
    val preferredTtsEngine: String,
)

/** The competition catalogue is deliberately limited to the ten required languages. */
object SpeechModelCatalog {
    val languages = listOf(
        SpeechLanguagePack("en", "English", "Whisper INT8", "Piper/VITS"),
        SpeechLanguagePack("hi", "Hindi", "Whisper INT8", "Audited VITS"),
        SpeechLanguagePack("gu", "Gujarati", "Whisper INT8", "VITS Indic"),
        SpeechLanguagePack("mr", "Marathi", "Whisper INT8", "VITS Indic"),
        SpeechLanguagePack("kn", "Kannada", "Whisper INT8", "VITS Indic"),
        SpeechLanguagePack("ml", "Malayalam", "Whisper INT8", "Audited VITS"),
        SpeechLanguagePack("ta", "Tamil", "Whisper INT8", "VITS Indic"),
        SpeechLanguagePack("te", "Telugu", "Whisper INT8", "VITS Indic"),
        SpeechLanguagePack("or", "Odia", "IndicConformer compact", "VITS Indic"),
        SpeechLanguagePack("bn", "Bengali", "Whisper INT8", "VITS Indic"),
    )

    private val byCode = languages.associateBy { it.languageCode }
    fun requireLanguage(code: String): SpeechLanguagePack = requireNotNull(byCode[code]) { "Unsupported language pack: $code" }
}

/**
 * Stable per-language directories for external model packs. Models remain on disk and
 * engines activate only one directory of each kind, keeping peak RAM independent of
 * the number of installed languages.
 */
class SpeechModelPackStore(context: Context) {
    private val root = File(context.noBackupFilesDir, "speech-model-packs").apply { mkdirs() }
    private val active = mutableMapOf<SpeechPackKind, String>()

    @Synchronized
    fun directory(languageCode: String, kind: SpeechPackKind): File {
        SpeechModelCatalog.requireLanguage(languageCode)
        return File(File(root, languageCode), kind.name.lowercase()).apply { mkdirs() }
    }

    @Synchronized
    fun activate(languageCode: String, kind: SpeechPackKind): File? {
        val directory = directory(languageCode, kind)
        if (!File(directory, MANIFEST).isFile) return null
        active[kind] = languageCode
        return directory
    }

    @Synchronized
    fun markInstalled(languageCode: String, kind: SpeechPackKind, manifest: String) {
        require(manifest.length <= 64 * 1024) { "Model manifest is too large" }
        File(directory(languageCode, kind), MANIFEST).writeText(manifest)
    }

    @Synchronized
    fun activeLanguage(kind: SpeechPackKind): String? = active[kind]

    fun isInstalled(languageCode: String, kind: SpeechPackKind): Boolean =
        File(directory(languageCode, kind), MANIFEST).isFile

    private companion object { const val MANIFEST = "pack.json" }
}
