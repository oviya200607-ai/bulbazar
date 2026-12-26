package org.itantra.app.translation

import java.util.concurrent.ConcurrentHashMap
import org.itantra.app.model.SupportedLanguages
import org.itantra.app.model.detectScriptLanguage
import org.itantra.app.model.scriptMatchesLanguage

/**
 * Pure routing helpers that enforce receiver-first language resolution, translation caching,
 * and script-aligned TTS routing so the receiver's listening preference always governs text
 * presentation and spoken output.
 */
object TranslationRouting {
    private val supportedCodes: Set<String> = SupportedLanguages.map { it.code }.toSet()

    /**
     * Receiver's listening language always takes priority over any sender-selected target
     * language so the sender never overrides how the receiver reads or hears incoming messages.
     */
    fun resolveEffectiveTargetLanguage(
        packetSourceLanguage: String,
        packetTargetLanguage: String,
        listeningLanguage: String,
        hasOriginalSourceText: Boolean = false,
        listeningLanguageExplicit: Boolean = true,
    ): String {
        val normalizedListening = listeningLanguage.trim().lowercase()
        if (normalizedListening in supportedCodes) return normalizedListening
        val normalizedPacketTarget = packetTargetLanguage.trim().lowercase()
        if (normalizedPacketTarget in supportedCodes) return normalizedPacketTarget
        val normalizedSource = packetSourceLanguage.trim().lowercase()
        return if (normalizedSource in supportedCodes) normalizedSource else "en"
    }

    /**
     * Resolves the voice language matching the text script and receiver's target language.
     * Avoids mismatching Indic vs Latin phonemizers when neural translation abstained.
     */
    fun resolveSpokenLanguage(
        textToSpeak: String,
        preferredTargetLanguage: String,
        sourceLanguage: String,
        translationMethod: TranslationMethod,
    ): String {
        val detectedScript = detectScriptLanguage(textToSpeak)
        return when {
            scriptMatchesLanguage(detectedScript, preferredTargetLanguage) -> preferredTargetLanguage
            detectedScript != null && detectedScript in supportedCodes -> detectedScript
            translationMethod != TranslationMethod.NONE -> preferredTargetLanguage
            sourceLanguage != preferredTargetLanguage -> preferredTargetLanguage
            else -> sourceLanguage
        }
    }
}

/**
 * Thread-safe bounded cache keyed by (messageId, targetLanguage) so switching listening languages
 * and replaying messages avoid redundant neural/offline translations while keeping originals intact.
 */
class TranslationCache(private val maxEntries: Int = 512) {
    private data class CacheKey(val messageId: String, val targetLanguage: String)

    private val entries = ConcurrentHashMap<CacheKey, TranslationResult>()
    private val insertionOrder = ArrayDeque<CacheKey>()

    @Synchronized
    fun get(messageId: String, targetLanguage: String): TranslationResult? =
        entries[CacheKey(messageId, targetLanguage)]

    @Synchronized
    fun put(messageId: String, targetLanguage: String, result: TranslationResult) {
        val key = CacheKey(messageId, targetLanguage)
        if (!entries.containsKey(key)) {
            insertionOrder.addLast(key)
            while (insertionOrder.size > maxEntries) {
                val evicted = insertionOrder.removeFirstOrNull() ?: break
                entries.remove(evicted)
            }
        }
        entries[key] = result
    }

    @Synchronized
    fun clear() {
        entries.clear()
        insertionOrder.clear()
    }
}
