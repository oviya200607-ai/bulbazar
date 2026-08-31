package org.itantra.app.semantic

import org.itantra.app.model.MessagePriority
import org.itantra.app.model.SemanticIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SemanticEngineTest {
    @Test
    fun extractsMedicalIntentCountAndLocationOffline() {
        val result = SemanticEngine.analyze(
            "Three injured people need urgent medical help near Bridge 4",
            MessagePriority.EMERGENCY,
        )

        assertEquals(SemanticIntent.MEDICAL_ASSISTANCE, result.intent)
        assertEquals("3", result.entities["people"])
        assertTrue(result.entities["location"]!!.contains("bridge", ignoreCase = true))
        assertTrue("VERIFY_NUMBER" in result.safetyFlags)
        assertTrue(result.compactBytes < 64)
    }

    @Test
    fun understandsIndicLanguageKeywordsAndReconstructsInTamil() {
        val result = SemanticEngine.analyze("यहाँ आग लगी है मदद भेजें", MessagePriority.EMERGENCY)
        val reconstructed = SemanticEngine.reconstruct(result, "ta", "fallback")

        assertEquals(SemanticIntent.FIRE_EMERGENCY, result.intent)
        assertTrue(reconstructed.contains("தீ"))
    }

    @Test
    fun abstainsInsteadOfInventingMeaningForUnknownSpeech() {
        val original = "Meet me after the training session"
        val result = SemanticEngine.analyze(original)

        assertEquals(SemanticIntent.UNKNOWN, result.intent)
        assertTrue("UNCLASSIFIED" in result.safetyFlags)
        assertEquals(original, SemanticEngine.reconstruct(result, "bn", original))
    }

    @Test
    fun compactSemanticCoreRoundTrips() {
        val source = SemanticEngine.analyze("Two injured people need a doctor", MessagePriority.EMERGENCY)
        val encoded = SemanticCompactCodec.encode(source)
        val decoded = SemanticCompactCodec.decode(encoded)

        assertEquals(source.intent, decoded.intent)
        assertEquals(source.entities, decoded.entities)
        assertEquals(source.safetyFlags, decoded.safetyFlags)
        assertTrue(encoded.size < source.toString().toByteArray().size)
    }

    @Test(expected = IllegalArgumentException::class)
    fun compactSemanticCoreRejectsRadioCorruption() {
        val encoded = SemanticCompactCodec.encode(SemanticEngine.analyze("Fire emergency", MessagePriority.EMERGENCY))
        encoded[2] = (encoded[2].toInt() xor 0x01).toByte()
        SemanticCompactCodec.decode(encoded)
    }
}
