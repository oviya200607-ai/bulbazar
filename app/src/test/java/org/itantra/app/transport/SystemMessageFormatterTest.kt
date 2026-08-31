package org.itantra.app.transport

import org.itantra.app.model.MessageDirection
import org.itantra.app.model.MessagePriority
import org.itantra.app.model.RadioMessage
import org.itantra.app.semantic.SemanticEngine
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemMessageFormatterTest {
    @Test
    fun emergencyFallbackContainsMeaningEntitiesAndTraceId() {
        val text = "Three injured people need medical help near Bridge 4"
        val message = RadioMessage(
            id = "12345678-rest-of-id",
            text = text,
            sourceLanguage = "en",
            targetLanguage = "hi",
            priority = MessagePriority.EMERGENCY,
            direction = MessageDirection.SENT,
            semantic = SemanticEngine.analyze(text, MessagePriority.EMERGENCY),
        )

        val result = SystemMessageFormatter.format(message)

        assertTrue(result.startsWith("ITANTRA EMERGENCY"))
        assertTrue(result.contains("Medical emergency"))
        assertTrue(result.contains("People: 3 (verify)"))
        assertTrue(result.contains("Location: bridge 4", ignoreCase = true))
        assertTrue(result.contains("en→hi"))
        assertTrue(result.contains("12345678"))
    }
}
