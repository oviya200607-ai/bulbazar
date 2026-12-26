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

/** The voice catalogue is deliberately limited to the six reliable offline languages. */
object SpeechModelCatalog {
    val languages = listOf(
        SpeechLanguagePack("en", "English", "Whisper Small INT8 mobile", "Piper Lessac"),
        SpeechLanguagePack("hi", "Hindi", "AI4Bharat IndicConformer 600M INT8", "Piper Priyamvada"),
        SpeechLanguagePack("kn", "Kannada", "AI4Bharat IndicConformer 600M INT8", "AI4Bharat Rasa VITS"),
        SpeechLanguagePack("ml", "Malayalam", "AI4Bharat IndicConformer 600M INT8", "AI4Bharat Rasa VITS"),
        SpeechLanguagePack("ta", "Tamil", "AI4Bharat IndicConformer 600M INT8", "AI4Bharat Rasa VITS"),
        SpeechLanguagePack("te", "Telugu", "AI4Bharat IndicConformer 600M INT8", "AI4Bharat Rasa VITS"),
        SpeechLanguagePack("bn", "Bengali", "AI4Bharat IndicConformer 600M INT8", "AI4Bharat Rasa VITS"),
        SpeechLanguagePack("mr", "Marathi", "AI4Bharat IndicConformer 600M INT8", "AI4Bharat Rasa VITS"),
        SpeechLanguagePack("gu", "Gujarati", "AI4Bharat IndicConformer 600M INT8", "AI4Bharat Rasa VITS"),
        SpeechLanguagePack("pa", "Punjabi", "AI4Bharat IndicConformer 600M INT8", "AI4Bharat Rasa VITS"),
        SpeechLanguagePack("or", "Odia", "AI4Bharat IndicConformer 600M INT8", "AI4Bharat Rasa VITS"),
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
    private val externalRoot = context.getExternalFilesDir(null)?.let { File(it, "speech-model-packs") }
    private val internalRoot = File(context.filesDir, "speech-model-packs")
    private val root: File
        get() = when {
            externalRoot != null && hasAnyPackManifest(externalRoot) -> externalRoot
            hasAnyPackManifest(internalRoot) -> internalRoot
            else -> externalRoot ?: internalRoot
        }.apply { mkdirs() }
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

    /** Shared models may be referenced by several language manifests, but never outside this root. */
    internal fun rootDirectory(): File = root.canonicalFile

    private fun hasAnyPackManifest(dir: File): Boolean {
        if (!dir.isDirectory) return false
        val langs = dir.listFiles() ?: return false
        return langs.any { langDir ->
            langDir.isDirectory && SpeechPackKind.entries.any { kind ->
                File(File(langDir, kind.name.lowercase()), MANIFEST).isFile
            }
        }
    }

    private companion object { const val MANIFEST = "pack.json" }
}
