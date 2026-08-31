package org.itantra.app.translation

import org.itantra.app.model.MessagePriority
import org.itantra.app.semantic.SemanticEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineTranslatorTest {
    @Test
    fun criticalEnglishSpeechUsesHindiSafetyReconstruction() {
        val original = "Three injured people need a doctor near sector seven"
        val result = OfflineTranslator.translate(original, "en", "hi", SemanticEngine.analyze(original, MessagePriority.EMERGENCY))

        assertEquals(TranslationMethod.SEMANTIC_SAFETY, result.method)
        assertTrue(result.text.contains("चिकित्सा"))
        assertEquals(original, result.originalText)
    }

    @Test
    fun ordinaryConversationUsesExactOfflinePhrase() {
        val result = OfflineTranslator.translate("How are you?", "en", "hi", SemanticEngine.analyze("How are you?"))

        assertEquals("आप कैसे हैं?", result.text)
        assertEquals(TranslationMethod.PHRASEBOOK, result.method)
    }

    @Test
    fun coveredEnglishSentenceGetsReadableHindiFallback() {
        val original = "Please call doctor now"
        val result = OfflineTranslator.translate(original, "en", "hi", SemanticEngine.analyze(original))

        assertEquals(TranslationMethod.SEMANTIC_SAFETY, result.method)
        assertNotEquals(original, result.text)
    }

    @Test
    fun unknownSentenceAbstainsInsteadOfInventingMeaning() {
        val original = "Quantum telemetry oscillates unpredictably"
        val result = OfflineTranslator.translate(original, "en", "hi", SemanticEngine.analyze(original))

        assertEquals(TranslationMethod.NONE, result.method)
        assertEquals(original, result.text)
    }

    @Test
    fun typedEnglishMessageTranslatesToTamilWithoutSemanticIntent() {
        val original = "Please wait here"
        val result = OfflineTranslator.translate(original, "en", "ta", null)

        assertEquals(TranslationMethod.PHRASEBOOK, result.method)
        assertEquals("தயவுசெய்து காத்திருங்கள் இங்கே", result.text)
        assertEquals(original, result.originalText)
    }

    @Test
    fun typedEnglishMessageTranslatesToEveryIndicTarget() {
        val targets = listOf("hi", "gu", "mr", "kn", "ml", "ta", "te", "or", "bn")
        targets.forEach { target ->
            val result = OfflineTranslator.translate("I need water now", "en", target, null)
            assertEquals("target=$target", TranslationMethod.PHRASEBOOK, result.method)
            assertNotEquals("target=$target", "I need water now", result.text)
        }
    }
}
