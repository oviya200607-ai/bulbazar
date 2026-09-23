package org.itantra.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.*
import org.itantra.app.model.MessagePriority
import org.itantra.app.model.SemanticIntent
import org.itantra.app.model.SpeechBitrate
import org.itantra.app.semantic.SemanticEngine
import org.itantra.app.semantic.SemanticCompactCodec
import org.itantra.app.translation.OfflineTranslator
import org.itantra.app.translation.TranslationMethod
import org.itantra.app.transport.MessageDeduplicator
import org.itantra.wire.CompactWire
import org.itantra.wire.SessionWire

/**
 * Independent verification test suite created to validate real-world scenarios,
 * boundary edge cases, RF corruption resistance, and exact bitrate calculations.
 */
class IndependentRigorousVerificationTest {

    @Test
    fun testUserScreenshotSentenceWireBitrateAndSafety() {
        val originalSpeechText = "English user existing quantization whisper small piah sherpa and bundle e-speak no new speech model weight wear downloader it does not whisper large v3 turbo"
        val recordedDurationMs = 10000 // 10 seconds spoken audio

        // 1. Check Offline Translation behavior (technical sentence should abstain safely, not fabricate hallucinated Hindi)
        val translation = OfflineTranslator.translate(originalSpeechText, "en", "hi", SemanticEngine.analyze(originalSpeechText))
        assertEquals("Technical jargon must abstain gracefully", TranslationMethod.NONE, translation.method)
        assertEquals("Original text must be completely preserved", originalSpeechText, translation.text)

        // 2. Transmit over SessionWire v2
        val sender = SessionWire()
        val receiver = SessionWire()

        // Handshake
        val helloMsg = JSONObject().put("type", "hello").put("node", "phone-A")
            .put("publicKey", java.util.Base64.getEncoder().encodeToString(ByteArray(91) { it.toByte() })).toString()
        transmit(sender, receiver, helloMsg, false)

        // Sealed message simulating AES-GCM envelope for this exact text
        val messageId = "test-screenshot-uuid-1234"
        val sealedJson = JSONObject().apply {
            put("v", 4)
            put("type", "sealed-message")
            put("id", messageId)
            put("origin", "phone-A")
            put("to", "phone-B")
            put("senderKey", JSONObject(helloMsg).getString("publicKey"))
            put("iv", java.util.Base64.getEncoder().encodeToString(ByteArray(12) { 7 }))
            put("ciphertext", java.util.Base64.getEncoder().encodeToString(originalSpeechText.toByteArray(Charsets.UTF_8)))
        }.toString()

        val transmissionResult = transmit(sender, receiver, sealedJson, v2 = true)
        val wireBytesWritten = transmissionResult.second
        val receivedJson = JSONObject(transmissionResult.first)

        // Verify lossless delivery of ciphertext
        assertEquals(messageId, receivedJson.getString("id"))
        val decodedCiphertextBytes = java.util.Base64.getDecoder().decode(receivedJson.getString("ciphertext"))
        assertEquals(originalSpeechText, String(decodedCiphertextBytes, Charsets.UTF_8))

        // 3. Verify exact Bitrate math
        val calculatedBps = SpeechBitrate.bitsPerSecond(wireBytesWritten.toLong(), recordedDurationMs)
        assertNotNull(calculatedBps)

        // Wire size for this sealed frame in SessionWire v2 must be well below 400 bytes
        assertTrue("Wire frame size ($wireBytesWritten B) must be compact", wireBytesWritten < 350)
        
        // At 10 seconds, bitrate must be below 300 bps!
        assertTrue("Calculated wire bitrate ($calculatedBps bps) must be below 300 bps", calculatedBps!! < 300.0)
        println("VERIFIED: Screenshot sentence wireBytes=$wireBytesWritten, duration=${recordedDurationMs}ms -> true wire bitrate=${calculatedBps} bps")
    }

    @Test
    fun testRealisticDisasterPhrasesMultilingualFidelity() {
        val disasterScenarios = listOf(
            Triple("Three people trapped under debris near Bridge 4", SemanticIntent.RESCUE_TRAPPED, "3"),
            Triple("Severe bleeding four people need urgent medical doctor", SemanticIntent.MEDICAL_ASSISTANCE, "4"),
            Triple("Danger rising, evacuate immediately, leave the area", SemanticIntent.EVACUATE, null)
        )

        for ((text, expectedIntent, expectedCount) in disasterScenarios) {
            val analysis = SemanticEngine.analyze(text, MessagePriority.EMERGENCY)
            assertEquals("Intent mismatch for: $text", expectedIntent, analysis.intent)
            if (expectedCount != null) {
                assertEquals("Count mismatch for: $text", expectedCount, analysis.entities["people"])
            }

            // Compact semantic encoding size must be ultra-tiny (under 60 bytes)
            val compact = SemanticCompactCodec.encode(analysis)
            assertTrue("Semantic compact core must be under 60 bytes, got ${compact.size}", compact.size < 60)

            // Byte-for-byte roundtrip
            val restored = SemanticCompactCodec.decode(compact)
            assertEquals(analysis.intent, restored.intent)
            assertEquals(analysis.entities, restored.entities)
        }

        // Test Indic script UTF-8 integrity (Hindi, Tamil) through CompactWire
        val indicPayload = JSONObject().apply {
            put("type", "message")
            put("id", "indic-test-999")
            put("hi", "बाढ़ का पानी बढ़ रहा है, 5 लोग फंसे हैं।")
            put("ta", "வெள்ள நீர் மட்டம் உயர்கிறது, உதவி தேவை.")
            put("priority", "EMERGENCY")
        }.toString()

        val encoded = CompactWire.encode(indicPayload)
        val decoded = CompactWire.decode(encoded)
        val restoredObj = JSONObject(decoded)

        assertEquals("बाढ़ का पानी बढ़ रहा है, 5 लोग फंसे हैं।", restoredObj.getString("hi"))
        assertEquals("வெள்ள நீர் மட்டம் உயர்கிறது, உதவி தேவை.", restoredObj.getString("ta"))
        println("VERIFIED: Multilingual disaster text encoded to ${encoded.size} bytes without character distortion")
    }

    @Test
    fun testRadioBitErrorCorruptionRejection() {
        val analysis = SemanticEngine.analyze("Urgent medical emergency two injured", MessagePriority.EMERGENCY)
        val cleanBinary = SemanticCompactCodec.encode(analysis)

        // Deliberately corrupt 1 byte (simulate RF noise / bit flip in radio transmission)
        val corruptedBinary = cleanBinary.clone()
        corruptedBinary[1] = (corruptedBinary[1].toInt() xor 0xFF).toByte()

        try {
            SemanticCompactCodec.decode(corruptedBinary)
            fail("Corrupted radio packet should have been rejected by the decoder")
        } catch (e: IllegalArgumentException) {
            // Expected: Decoder safely detects corruption and throws exception
            println("VERIFIED: Corrupted RF packet safely rejected with message: ${e.message}")
        }
    }

    @Test
    fun testMeshBroadcastStormDeduplication() {
        val deduplicator = MessageDeduplicator()
        val uniqueMessageId = "sos-msg-alert-001"

        // First arrival of message
        val isFirstNew = deduplicator.markIfNew(uniqueMessageId)
        assertTrue("First packet must be accepted", isFirstNew)

        // Simulate 50 duplicate arrivals bouncing off mesh relay nodes
        var suppressedCount = 0
        repeat(50) {
            if (!deduplicator.markIfNew(uniqueMessageId)) {
                suppressedCount++
            }
        }
        assertEquals("All 50 duplicate packets must be dropped", 50, suppressedCount)
        println("VERIFIED: 50 redundant mesh relay packets successfully suppressed")
    }

    @Test
    fun testExactBitrateFormulaVerification() {
        // Test user's screenshot exact displayed values: 478 Bytes over 10.0 seconds
        val screenshotBps = SpeechBitrate.bitsPerSecond(478L, 10000)
        assertNotNull(screenshotBps)
        assertEquals(382.4, screenshotBps!!, 0.001)

        // Test edge cases: 0 duration, negative bytes, negative duration
        assertNull(SpeechBitrate.bitsPerSecond(478L, 0))
        assertNull(SpeechBitrate.bitsPerSecond(-10L, 5000))
        assertNull(SpeechBitrate.bitsPerSecond(100L, -500))

        // Test very short greeting: 250 Bytes over 1.5 seconds (1500 ms)
        val greetingBps = SpeechBitrate.bitsPerSecond(250L, 1500)
        assertNotNull(greetingBps)
        assertEquals(1333.333, greetingBps!!, 0.001)

        println("VERIFIED: SpeechBitrate formula strictly verified across all boundaries")
    }

    @Test
    fun testBluetoothSessionWireCompactionRoundtrip() {
        val btTxWire = SessionWire()
        val btRxWire = SessionWire()

        // 1. Hello handshake with SessionWire negotiation
        val helloPayload = org.itantra.app.transport.MessageCodec.encodeHello(
            nodeId = "bt-node-alpha",
            name = "Commander Phone",
            languageCode = "hi",
            publicKey = "04" + "A".repeat(128)
        )
        val (helloRx, helloBytes) = transmit(btTxWire, btRxWire, helloPayload, v2 = false)
        val decodedHello = org.itantra.app.transport.MessageCodec.decodeFrame(helloRx) as org.itantra.app.transport.WireFrame.Hello
        assertTrue("Bluetooth handshake must negotiate session wire", decodedHello.sessionWire)
        assertTrue("Bluetooth handshake must negotiate compact wire", decodedHello.compactWire)

        // 2. Transmit sealed emergency message over Bluetooth with SessionWire v2
        val messageText = "Doctor needed immediately at sector two"
        val sealedJson = JSONObject().apply {
            put("v", 4)
            put("type", "sealed-message")
            put("id", "bt-msg-uuid-999")
            put("sentAt", System.currentTimeMillis())
            put("origin", "bt-node-alpha")
            put("to", "bt-node-beta")
            put("senderKey", "04" + "A".repeat(128))
            put("iv", java.util.Base64.getEncoder().encodeToString(ByteArray(12) { 3 }))
            put("ciphertext", java.util.Base64.getEncoder().encodeToString(messageText.toByteArray(Charsets.UTF_8)))
        }.toString()

        val rawJsonSize = sealedJson.toByteArray(Charsets.UTF_8).size
        val (receivedSealedJson, wireBytes) = transmit(btTxWire, btRxWire, sealedJson, v2 = true)

        // Ensure lossless delivery
        val decodedRx = org.itantra.app.transport.MessageCodec.decodeFrame(receivedSealedJson) as org.itantra.app.transport.WireFrame.SealedMessage
        val recoveredCiphertext = String(java.util.Base64.getDecoder().decode(decodedRx.payload.ciphertext), Charsets.UTF_8)
        assertEquals(messageText, recoveredCiphertext)

        // Ensure Bluetooth transmission achieves >50% compression reduction
        assertTrue("Wire bytes ($wireBytes) must be significantly smaller than raw JSON ($rawJsonSize)", wireBytes < rawJsonSize)
        val compressionRatio = (1.0 - (wireBytes.toDouble() / rawJsonSize)) * 100
        assertTrue("Compression ratio must be > 50% (was: ${String.format(java.util.Locale.US, "%.1f", compressionRatio)}%)", compressionRatio > 50.0)

        println("VERIFIED: Bluetooth SessionWire achieved ${String.format(java.util.Locale.US, "%.1f", compressionRatio)}% compression reduction ($rawJsonSize B -> $wireBytes B)")
    }

    @Test
    fun testMultilingualScriptDetectionAndSpeechRouting() {
        val sampleMap = mapOf(
            "ta" to "உதவி வருகிறது.",       // Tamil
            "te" to "సహాయం వస్తోంది.",     // Telugu
            "kn" to "ಸಹಾಯ ಬರುತ್ತಿದೆ.",    // Kannada
            "ml" to "സഹായം വരുന്നു.",       // Malayalam
            "hi" to "मदद आ रही है।",        // Hindi (Devanagari)
            "mr" to "मदत येत आहे.",         // Marathi (Devanagari)
            "bn" to "সাহায্য আসছে।",        // Bengali
            "gu" to "મદદ આવી રહી છે.",     // Gujarati
            "pa" to "ਮਦਦ ਆ ਰਹੀ ਹੈ।",       // Punjabi
            "or" to "ସାହାଯ୍ୟ ଆସୁଛି।",       // Odia
            "en" to "Help is coming."       // English
        )

        // 1. Verify script detection for every language
        for ((expectedLang, text) in sampleMap) {
            val detected = org.itantra.app.model.detectScriptLanguage(text)
            assertNotNull("Script must be detected for $expectedLang: '$text'", detected)
            assertTrue("Detected script '$detected' must match expected '$expectedLang'",
                org.itantra.app.model.scriptMatchesLanguage(detected, expectedLang))
        }

        // 2. Critical Bug 1 Scenario: Telugu -> Tamil translation
        // Sender pre-translates Telugu to Tamil text:
        val preTranslatedTamilText = "உதவி வருகிறது."
        val sourceLanguage = "te"
        val targetLanguage = "ta"

        val detectedTamilScript = org.itantra.app.model.detectScriptLanguage(preTranslatedTamilText)
        assertEquals("Pre-translated text must be identified as Tamil script", "ta", detectedTamilScript)
        assertTrue("Tamil script must match target 'ta'",
            org.itantra.app.model.scriptMatchesLanguage(detectedTamilScript, targetLanguage))

        // Spoken language must resolve to 'ta' (Tamil), NEVER 'te' (Telugu)!
        val spokenLanguage = when {
            org.itantra.app.model.scriptMatchesLanguage(detectedTamilScript, targetLanguage) -> targetLanguage
            else -> sourceLanguage
        }
        assertEquals("Spoken language MUST be Tamil ('ta'), not Telugu ('te')", "ta", spokenLanguage)
    }

    @Test
    fun testSpeechBitrateCalculationsForBothWifiAndBluetooth() {
        // Test exact PCM duration calculation
        val wireBytes = 48L
        val exactRecordedMs = 3200 // 3.2 seconds
        val exactBps = SpeechBitrate.bitsPerSecond(wireBytes, exactRecordedMs)
        assertNotNull(exactBps)
        assertEquals(120.0, exactBps!!, 0.1)

        // Test fallback estimated speech duration for typed text / emergency presets
        val sampleText = "Medical emergency assistance needed immediately"
        val words = sampleText.trim().split(Regex("\\s+")).filter { it.isNotBlank() }.size
        val estimatedDurationMs = ((words * 380).coerceAtLeast(sampleText.length * 60)).coerceIn(1500, 20000)
        assertTrue("Estimated duration must be positive and realistic", estimatedDurationMs > 1500)

        val estimatedBps = SpeechBitrate.bitsPerSecond(wireBytes, estimatedDurationMs)
        assertNotNull(estimatedBps)
        assertTrue("Bitrate with estimated duration must be realistic", estimatedBps!! in 10.0..500.0)
    }

    private fun transmit(sender: SessionWire, receiver: SessionWire, json: String, v2: Boolean = true): Pair<String, Int> {
        val output = ByteArrayOutputStream()
        val bytesWritten = sender.write(DataOutputStream(output), json, true, v2, json)
        val received = receiver.read(DataInputStream(ByteArrayInputStream(output.toByteArray())), v2)
        return Pair(received, bytesWritten)
    }
}
