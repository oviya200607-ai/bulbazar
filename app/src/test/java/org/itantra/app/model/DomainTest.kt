package org.itantra.app.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DomainTest {
    @Test
    fun requiredLanguageSetIsComplete() {
        assertEquals(11, SupportedLanguages.size)
        assertEquals(
            setOf("hi", "gu", "mr", "kn", "ml", "ta", "te", "or", "bn", "en", "pa"),
            SupportedLanguages.map { it.code }.toSet(),
        )
    }

    @Test
    fun baseApkExposesElevenBundledVoiceLanguages() {
        assertEquals(
            listOf("en", "hi", "ta", "te", "kn", "ml", "bn", "mr", "gu", "pa", "or"),
            OfflineVoiceLanguages.map { it.code },
        )
    }

    @Test
    fun emergencyPresetUsesLocalTemplateWhenPresent() {
        val medical = EmergencyPresets.first()
        assertTrue(medical.textFor("hi").contains("चिकित्सा"))
        assertTrue(medical.textFor("ta").contains("மருத்துவ"))
        assertTrue(medical.textFor("pa").contains("ਡਾਕਟਰੀ"))
        assertTrue(medical.textFor("or").contains("ଚିକିତ୍ସା"))
        assertEquals(medical.text, medical.textFor("xx"))
    }

    @Test
    fun packetEstimateIncludesUtf8Payload() {
        val message = RadioMessage(
            text = "सहायता",
            sourceLanguage = "hi",
            targetLanguage = "hi",
            direction = MessageDirection.SENT,
        )
        assertTrue(message.packetBytes > message.text.length)
    }

    @Test
    fun privateConversationContainsOnlyTheSelectedContact() {
        val messages = listOf(
            RadioMessage(text = "to B", sourceLanguage = "en", targetLanguage = "en", direction = MessageDirection.SENT, recipientId = "b"),
            RadioMessage(text = "from B", sourceLanguage = "en", targetLanguage = "en", direction = MessageDirection.RECEIVED, senderId = "b", recipientId = "this-phone"),
            RadioMessage(text = "B to everyone", sourceLanguage = "en", targetLanguage = "en", direction = MessageDirection.RECEIVED, senderId = "b"),
            RadioMessage(text = "to C", sourceLanguage = "en", targetLanguage = "en", direction = MessageDirection.SENT, recipientId = "c"),
            RadioMessage(text = "from C", sourceLanguage = "en", targetLanguage = "en", direction = MessageDirection.RECEIVED, senderId = "c", recipientId = "this-phone"),
        )

        assertEquals(listOf("to B", "from B"), messages.conversationWith("b").map { it.text })
        assertEquals(listOf("to C", "from C"), messages.conversationWith("c").map { it.text })
    }

    @Test
    fun globalConversationContainsOnlyEveryoneMessages() {
        val messages = listOf(
            RadioMessage(text = "my broadcast", sourceLanguage = "en", targetLanguage = "en", direction = MessageDirection.SENT),
            RadioMessage(text = "their broadcast", sourceLanguage = "en", targetLanguage = "en", direction = MessageDirection.RECEIVED, senderId = "b"),
            RadioMessage(text = "my private", sourceLanguage = "en", targetLanguage = "en", direction = MessageDirection.SENT, recipientId = "b"),
            RadioMessage(text = "their private", sourceLanguage = "en", targetLanguage = "en", direction = MessageDirection.RECEIVED, senderId = "b", recipientId = "this-phone"),
            RadioMessage(text = "system", sourceLanguage = "en", targetLanguage = "en", direction = MessageDirection.SYSTEM),
        )

        assertEquals(
            listOf("my broadcast", "their broadcast"),
            messages.conversationWith(null).map { it.text },
        )
    }
}
