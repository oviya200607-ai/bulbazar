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
        val result = OfflineTranslator.translate(original, "en", "hi", SemanticEngine.analyze(original, MessagePriority.EMERGENCY), allowSemanticSafety = true)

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
        val result = OfflineTranslator.translate(original, "en", "hi", SemanticEngine.analyze(original), allowSemanticSafety = true)

        assertEquals(TranslationMethod.SEMANTIC_SAFETY, result.method)
        assertNotEquals(original, result.text)
    }

    @Test
    fun spokenRescuePhraseDoesNotOverwriteSpeechWithCannedSosTemplateByDefault() {
        val original = "I am facing heartattack I need help"
        val result = OfflineTranslator.translate(original, "en", "ta", SemanticEngine.analyze(original))
        assertNotEquals(TranslationMethod.SEMANTIC_SAFETY, result.method)
        assertNotEquals("உதவி தேவை.", result.text)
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
        val targets = listOf("hi", "gu", "mr", "kn", "ml", "ta", "te", "or", "bn", "pa")
        targets.forEach { target ->
            val result = OfflineTranslator.translate("I need water now", "en", target, null)
            assertEquals("target=$target", TranslationMethod.PHRASEBOOK, result.method)
            assertNotEquals("target=$target", "I need water now", result.text)
        }
    }

    @Test
    fun englishToTeluguAndHindiTranslationWorks() {
        val waterTe = OfflineTranslator.translate("water", "en", "te", null)
        assertEquals(TranslationMethod.PHRASEBOOK, waterTe.method)
        assertEquals("నీరు", waterTe.text)

        val waterHi = OfflineTranslator.translate("water", "en", "hi", null)
        assertEquals(TranslationMethod.PHRASEBOOK, waterHi.method)
        assertEquals("पानी", waterHi.text)

        val needWaterTe = OfflineTranslator.translate("I need water", "en", "te", null)
        assertEquals(TranslationMethod.PHRASEBOOK, needWaterTe.method)
        assertEquals("నాకు నీరు కావాలి.", needWaterTe.text)

        val needWaterHi = OfflineTranslator.translate("I need water", "en", "hi", null)
        assertEquals(TranslationMethod.PHRASEBOOK, needWaterHi.method)
        assertEquals("मुझे पानी चाहिए।", needWaterHi.text)
    }

    @Test
    fun indicPhrasesTranslateToEnglishBidirectionally() {
        val hindiHello = OfflineTranslator.translate("नमस्ते", "hi", "en", null)
        assertEquals(TranslationMethod.PHRASEBOOK, hindiHello.method)
        assertEquals("Hello", hindiHello.text)

        val hindiHowAreYou = OfflineTranslator.translate("आप कैसे हैं?", "hi", "en", null)
        assertEquals(TranslationMethod.PHRASEBOOK, hindiHowAreYou.method)
        assertEquals("How are you?", hindiHowAreYou.text)

        val tamilHello = OfflineTranslator.translate("வணக்கம்", "ta", "en", null)
        assertEquals(TranslationMethod.PHRASEBOOK, tamilHello.method)
        assertEquals("Hello", tamilHello.text)

        val tamilHelp = OfflineTranslator.translate("உதவி வேண்டும்", "ta", "en", null)
        assertEquals(TranslationMethod.PHRASEBOOK, tamilHelp.method)
        assertEquals("Assistance required.", tamilHelp.text)

        val hindiSafe = OfflineTranslator.translate("सुरक्षित हैं", "hi", "en", null)
        assertEquals(TranslationMethod.PHRASEBOOK, hindiSafe.method)
        assertEquals("We are safe.", hindiSafe.text)

        val teluguWater = OfflineTranslator.translate("నీరు", "te", "en", null)
        assertEquals(TranslationMethod.PHRASEBOOK, teluguWater.method)
        assertEquals("Water", teluguWater.text)

        val teluguNeedWater = OfflineTranslator.translate("నాకు నీరు కావాలి.", "te", "en", null)
        assertEquals(TranslationMethod.PHRASEBOOK, teluguNeedWater.method)
        assertEquals("I need water.", teluguNeedWater.text)
    }

    @Test
    fun allRequiredLanguagePairsAndSameLanguageWorkDeterministically() {
        // 1. Tamil -> Hindi
        val taToHi = OfflineTranslator.translate("எனக்கு தண்ணீர் தேவை.", "ta", "hi", null)
        assertEquals("मुझे पानी चाहिए।", taToHi.text)

        // 2. Hindi -> English
        val hiToEn = OfflineTranslator.translate("मुझे मदद चाहिए।", "hi", "en", null)
        assertEquals("I need help.", hiToEn.text)

        // 3. English -> Tamil
        val enToTa = OfflineTranslator.translate("I need help.", "en", "ta", null)
        assertEquals("எனக்கு உதவி தேவை.", enToTa.text)

        // 4. Tamil -> Tamil (no unnecessary translation)
        val taOriginal = "எனக்கு உதவி தேவை."
        val taToTa = OfflineTranslator.translate(taOriginal, "ta", "ta", null)
        assertEquals(TranslationMethod.NONE, taToTa.method)
        assertEquals(taOriginal, taToTa.text)

        // 5. English -> Hindi
        val enToHi = OfflineTranslator.translate("I need help.", "en", "hi", null)
        assertEquals("मुझे मदद चाहिए।", enToHi.text)

        // 6. Hindi -> Tamil
        val hiToTa = OfflineTranslator.translate("मुझे पानी चाहिए।", "hi", "ta", null)
        assertEquals("எனக்கு தண்ணீர் தேவை.", hiToTa.text)

        // 7. SOS semantic message adapts to Tamil, Hindi, and English
        val sos = SemanticEngine.analyze("People trapped under collapsed roof", MessagePriority.EMERGENCY)
        val sosTa = OfflineTranslator.translate("People trapped", "en", "ta", sos, allowSemanticSafety = true)
        val sosHi = OfflineTranslator.translate("People trapped", "en", "hi", sos, allowSemanticSafety = true)
        assertTrue(sosTa.text.contains("சிக்கியுள்ளனர்"))
        assertTrue(sosHi.text.contains("फँसे"))
    }
}
