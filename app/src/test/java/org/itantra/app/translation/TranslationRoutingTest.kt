package org.itantra.app.translation

import org.itantra.app.model.SemanticIntent
import org.itantra.app.model.SemanticPayload
import org.itantra.app.speech.OfflineSpeechPlayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationRoutingTest {

    @Test
    fun sameSourceAndTargetTranslatesToReceiverListeningLanguageEvenForDirectChat() {
        val target = TranslationRouting.resolveEffectiveTargetLanguage(
            packetSourceLanguage = "en",
            packetTargetLanguage = "en",
            listeningLanguage = "ta",
            hasOriginalSourceText = false,
        )
        assertEquals("ta", target)
    }

    @Test
    fun preTranslatedMessageWithSrcTextRespectsExplicitDifferentListeningLanguage() {
        val target = TranslationRouting.resolveEffectiveTargetLanguage(
            packetSourceLanguage = "en",
            packetTargetLanguage = "hi",
            listeningLanguage = "ta",
            hasOriginalSourceText = true,
        )
        assertEquals("ta", target)
    }

    @Test
    fun receiverListeningPreferenceAlwaysOverridesSenderPreTranslationEvenWhenMatchingSource() {
        val target = TranslationRouting.resolveEffectiveTargetLanguage(
            packetSourceLanguage = "en",
            packetTargetLanguage = "ta",
            listeningLanguage = "en",
            hasOriginalSourceText = true,
            listeningLanguageExplicit = false,
        )
        assertEquals("en", target)

        val hindiReceiverOverridesTamilSender = TranslationRouting.resolveEffectiveTargetLanguage(
            packetSourceLanguage = "ta",
            packetTargetLanguage = "en",
            listeningLanguage = "hi",
            hasOriginalSourceText = true,
            listeningLanguageExplicit = false,
        )
        assertEquals("hi", hindiReceiverOverridesTamilSender)
    }

    @Test
    fun resolveSpokenLanguageMatchesTamilAndDevanagariScripts() {
        assertEquals(
            "ta",
            TranslationRouting.resolveSpokenLanguage(
                textToSpeak = "உதவி வேண்டும்",
                preferredTargetLanguage = "ta",
                sourceLanguage = "en",
                translationMethod = TranslationMethod.NEURAL_INT8,
            ),
        )
        assertEquals(
            "mr",
            TranslationRouting.resolveSpokenLanguage(
                textToSpeak = "मदत हवी आहे.",
                preferredTargetLanguage = "mr",
                sourceLanguage = "en",
                translationMethod = TranslationMethod.NEURAL_INT8,
            ),
        )
    }

    @Test
    fun resolveSpokenLanguageFallsBackToLatinWhenEnglishWordIsUntranslated() {
        assertEquals(
            "en",
            TranslationRouting.resolveSpokenLanguage(
                textToSpeak = "Emergency helicopter arriving soon",
                preferredTargetLanguage = "ta",
                sourceLanguage = "en",
                translationMethod = TranslationMethod.NONE,
            ),
        )
    }

    @Test
    fun sanitizeForSpeechStripsBomAndControlCharsWhilePreservingMalayalamZwj() {
        val input = "\uFEFF  \u200Bஅவசர\u0007   உதவி  \n\t "
        assertEquals("அவசர உதவி", OfflineSpeechPlayer.sanitizeForSpeech(input, "ml"))

        val malayalamChillu = "അവർ\u200D സുരക്ഷിതരാണ്"
        assertEquals(malayalamChillu, OfflineSpeechPlayer.sanitizeForSpeech(malayalamChillu, "ml"))
    }

    @Test
    fun explicitListeningLanguageAlwaysOverridesSenderTargetEvenWhenMatchingPacketSource() {
        val englishTarget = TranslationRouting.resolveEffectiveTargetLanguage(
            packetSourceLanguage = "en",
            packetTargetLanguage = "hi",
            listeningLanguage = "en",
            hasOriginalSourceText = true,
            listeningLanguageExplicit = true,
        )
        assertEquals("en", englishTarget)

        val tamilTarget = TranslationRouting.resolveEffectiveTargetLanguage(
            packetSourceLanguage = "en",
            packetTargetLanguage = "hi",
            listeningLanguage = "ta",
            hasOriginalSourceText = true,
            listeningLanguageExplicit = true,
        )
        assertEquals("ta", tamilTarget)
    }

    @Test
    fun locationMessageFormatterAdaptsDisplayAndSpeechToAnyChosenLanguage() {
        val payload = SemanticPayload(
            intent = SemanticIntent.LOCATION_UPDATE,
            confidence = 0.96f,
            entities = mapOf(
                "isLocation" to "true",
                "latitude" to "12.971600",
                "longitude" to "77.594600",
                "accuracy" to "15",
                "battery" to "82",
            ),
        )

        val tamilDisplay = LocationMessageFormatter.formatDisplay("", payload, "ta")
        val tamilSpeech = LocationMessageFormatter.formatSpeech("", payload, "ta")
        val englishDisplay = LocationMessageFormatter.formatDisplay(tamilDisplay, payload, "en")
        val hindiDisplay = LocationMessageFormatter.formatDisplay("", payload, "hi")
        val teluguSpeech = LocationMessageFormatter.formatSpeech("", payload, "te")

        assertTrue(LocationMessageFormatter.isLocationMessage(tamilDisplay, payload))
        assertTrue(tamilDisplay.contains("இருப்பிடம்") && tamilDisplay.contains("12.97160, 77.59460") && tamilDisplay.contains("82%"))
        assertTrue(tamilSpeech.contains("இருப்பிடம்") && tamilSpeech.contains("துல்லியம் 15 மீட்டர்") && tamilSpeech.contains("பேட்டரி 82%"))
        assertTrue(englishDisplay.contains("Location") && englishDisplay.contains("12.97160, 77.59460") && englishDisplay.contains("Battery: 82%"))
        assertTrue(hindiDisplay.contains("स्थान") && hindiDisplay.contains("12.97160, 77.59460"))
        assertTrue(teluguSpeech.contains("స్థానం") && teluguSpeech.contains("ఖచ్చితత్వం 15 మీటర్లు"))
    }

    @Test
    fun translationCacheStoresAndReusesResultsPerMessageAndLanguage() {
        val cache = TranslationCache(maxEntries = 4)
        val taRes = TranslationResult("எனக்கு தண்ணீர் தேவை.", "I need water", TranslationMethod.PHRASEBOOK, 0.95f)
        val hiRes = TranslationResult("मुझे पानी चाहिए।", "I need water", TranslationMethod.PHRASEBOOK, 0.95f)

        cache.put("MSG-1", "ta", taRes)
        cache.put("MSG-1", "hi", hiRes)

        assertEquals(taRes, cache.get("MSG-1", "ta"))
        assertEquals(hiRes, cache.get("MSG-1", "hi"))
        assertEquals(null, cache.get("MSG-1", "te"))
    }

    @Test
    fun notificationAndEmergencyLabelsAdaptToAllRequiredLanguages() {
        assertEquals("புதிய iTantra செய்தி", org.itantra.app.ui.UiStrings.incomingNotificationTitle("ta"))
        assertEquals("नया iTantra संदेश", org.itantra.app.ui.UiStrings.incomingNotificationTitle("hi"))
        assertEquals("New iTantra message", org.itantra.app.ui.UiStrings.incomingNotificationTitle("en"))
        assertEquals("அவசரநிலை", org.itantra.app.ui.UiStrings.emergencyLabel("ta"))
        assertEquals("आपातकाल", org.itantra.app.ui.UiStrings.emergencyLabel("hi"))
    }
}
