package org.snetra.wire

import org.junit.Assert.*
import org.junit.Test
import org.snetra.crypto.NodeCrypto
import org.snetra.model.*
import org.snetra.semantic.SemanticCompactCodec
import org.snetra.semantic.SemanticEngine
import java.util.UUID

class SnetraPacketCodecTest {

    @Test
    fun testTamilDistressMessageLosslessRoundTrip() {
        val tamilDistressText = "எனக்கு நெஞ்சு வலி அதிகமாக உள்ளது, உடனடியாக மருத்துவ உதவி தேவை"
        val messageId = UUID.randomUUID().toString()
        val sentAt = System.currentTimeMillis()

        val semantic = SemanticPayload(
            schemaVersion = 1,
            intent = SemanticIntent.MEDICAL_ASSISTANCE,
            confidence = 0.98f,
            entities = mapOf("condition" to "heartattack", "urgency" to "immediate"),
            safetyFlags = setOf("life_safety"),
            compactBytes = 8
        )

        val radioMessage = RadioMessage(
            id = messageId,
            text = tamilDistressText,
            sourceLanguage = "ta",
            targetLanguage = "ta",
            priority = MessagePriority.EMERGENCY,
            direction = MessageDirection.SENT,
            sentAtMs = sentAt,
            semantic = semantic,
            recipientId = "rescue-base-01",
            recipientName = "Station Commander"
        )

        val encodedBytes = SnetraPacketCodec.encodeMessage(
            message = radioMessage,
            originId = "phone-sender-tamil",
            originName = "Kavitha",
            hopCount = 0,
            maxHops = 4
        )

        assertTrue("Encoded S-NeTRA packet must have magic bytes", SnetraPacketCodec.isSnetraBinary(encodedBytes))
        val frame = SnetraPacketCodec.decodeFrame(encodedBytes) as WireFrame.Message

        assertEquals("Message ID must match exactly", messageId, frame.packet.id)
        assertEquals("Tamil text must be 100% losslessly preserved", tamilDistressText, frame.packet.text)
        assertEquals("Source language must be Tamil", "ta", frame.packet.sourceLanguage)
        assertEquals("Target language must be Tamil", "ta", frame.packet.targetLanguage)
        assertEquals("Priority must be EMERGENCY", MessagePriority.EMERGENCY, frame.packet.priority)
        assertEquals("Origin ID must match", "phone-sender-tamil", frame.packet.originId)
        assertEquals("Origin Name must match", "Kavitha", frame.packet.originName)
        assertEquals("Recipient ID must match", "rescue-base-01", frame.packet.recipientId)
        assertEquals("Recipient Name must match", "Station Commander", frame.packet.recipientName)
        assertNotNull("Semantic payload must be preserved", frame.packet.semantic)
        assertEquals("Semantic intent must match", SemanticIntent.MEDICAL_ASSISTANCE, frame.packet.semantic?.intent)
    }

    @Test
    fun testMultilingualDistressLosslessRoundTrip() {
        val testPhrases = listOf(
            Triple("en", "I am having a heart attack, I need help immediately", "en"),
            Triple("ta", "எனக்கு மாரடைப்பு ஏற்பட்டுள்ளது எனக்கு உடனடியாக உதவி வேண்டும்", "ta"),
            Triple("hi", "मुझे दिल का दौरा पड़ रहा है मुझे तुरंत मदद चाहिए", "hi"),
            Triple("te", "నాకు గుండెపోటు వచ్చింది నాకు వెంటనే సహాయం కావాలి", "te"),
            Triple("kn", "ನನಗೆ ಹೃದಯಾಘಾತವಾಗಿದೆ ನನಗೆ ತುರ್ತು ಸಹಾಯ ಬೇಕು", "kn"),
            Triple("ml", "എനിക്ക് ഹൃദയാഘാതം ഉണ്ടായി ഉടൻ സഹായം വേണം", "ml"),
            Triple("bn", "আমার হার্ট অ্যাটাক হয়েছে, আমার অবিলম্বে সাহায্য দরকার", "bn")
        )

        for ((srcLang, text, dstLang) in testPhrases) {
            val msgId = UUID.randomUUID().toString()
            val encoded = SnetraPacketCodec.encodeMessage(
                id = msgId,
                text = text,
                sourceLanguage = srcLang,
                targetLanguage = dstLang,
                priority = MessagePriority.EMERGENCY,
                sentAtMs = System.currentTimeMillis(),
                originId = "node-alpha",
                originName = "Responder",
                hopCount = 0,
                maxHops = 3,
                semantic = null,
                recipientId = null,
                recipientName = "Everyone"
            )

            val frame = SnetraPacketCodec.decodeFrame(encoded) as WireFrame.Message
            assertEquals("Lossless text match for $srcLang", text, frame.packet.text)
            assertEquals("Language code preserved for $srcLang", srcLang, frame.packet.sourceLanguage)
        }
    }

    @Test
    fun testSemanticTriageExtractionAndCrcPreservation() {
        val distressHindi = "दो लोग मलबे में फंसे हैं तुरंत सहायता भेजें स्थान जल मीनार"
        val payload = SemanticEngine.analyze(distressHindi, MessagePriority.EMERGENCY)

        assertEquals("Intent must be RESCUE_TRAPPED", SemanticIntent.RESCUE_TRAPPED, payload.intent)
        assertEquals("Casualty count must be 2", "2", payload.entities["people"])
        assertTrue("Confidence must be high", payload.confidence >= 0.85f)

        // Test SemanticCompactCodec binary roundtrip with CRC-16
        val compactBytes = SemanticCompactCodec.encode(payload)
        val decodedPayload = SemanticCompactCodec.decode(compactBytes)

        assertEquals("Decoded intent matches", payload.intent, decodedPayload.intent)
        assertEquals("Decoded entities match", payload.entities, decodedPayload.entities)
        assertEquals("Decoded confidence matches", payload.confidence, decodedPayload.confidence, 0.02f)

        // Verify Tamper Detection
        val corruptedBytes = compactBytes.clone()
        corruptedBytes[1] = (corruptedBytes[1].toInt() xor 0xFF).toByte() // corrupt byte
        var caughtMismatch = false
        try {
            SemanticCompactCodec.decode(corruptedBytes)
        } catch (e: IllegalArgumentException) {
            caughtMismatch = true
        }
        assertTrue("Corrupted packet must be rejected by CRC-16 check", caughtMismatch)
    }

    @Test
    fun testProtocolV4CryptographicSealing() {
        val aliceCrypto = NodeCrypto()
        val bobCrypto = NodeCrypto()

        val plaintext = "Evacuate sector 4 immediately. Water level rising."
        val context = "msg-101:node-alice:node-bob"

        // Alice seals message with Bob's public key
        val sealed = aliceCrypto.seal(plaintext, bobCrypto.publicKey, context)

        // Bob opens message with Alice's public key
        val unsealed = bobCrypto.open(sealed, aliceCrypto.publicKey, context)
        assertEquals("Unsealed plaintext must match original exactly", plaintext, unsealed)

        // Tamper verification: tamper with ciphertext
        val tamperedCipher = sealed.copy(ciphertext = sealed.ciphertext.dropLast(4) + "AAAA")
        var tamperCaught = false
        try {
            bobCrypto.open(tamperedCipher, aliceCrypto.publicKey, context)
        } catch (e: Exception) {
            tamperCaught = true
        }
        assertTrue("Tampered ciphertext must be rejected by AES-GCM authentication", tamperCaught)
    }

    @Test
    fun testStringFramingRoundTrip() {
        val text = "Test transmission ~sn1"
        val id = UUID.randomUUID().toString()
        val encodedBytes = SnetraPacketCodec.encodeMessage(
            id = id,
            text = text,
            sourceLanguage = "en",
            targetLanguage = "hi",
            priority = MessagePriority.NORMAL,
            sentAtMs = 1787670000000L,
            originId = "alice",
            originName = "Alice",
            recipientId = "bob",
            recipientName = "Bob"
        )
        val prefixStr = SnetraPacketCodec.toPrefixString(encodedBytes)
        assertTrue("Must start with prefix ~sn1:", prefixStr.startsWith("~sn1:"))

        val decoded = SnetraPacketCodec.decodeFrame(prefixStr) as WireFrame.Message
        assertEquals("Decoded ID matches", id, decoded.packet.id)
        assertEquals("Decoded text matches", text, decoded.packet.text)
    }
}
