package org.itantra.app.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class AudioFrontEndTest {
    @Test
    fun quietSpeechIsRaisedWithoutClipping() {
        val source = FloatArray(16_000) { index -> (.012 * sin(2.0 * PI * 220.0 * index / 16_000.0)).toFloat() }

        val prepared = SpeechSampleProcessor.prepareForWhisper(source)

        assertTrue("Expected strong quiet-speech gain: ${prepared.gain}", prepared.gain >= 5f)
        assertTrue(prepared.samples.maxOf { kotlin.math.abs(it) } <= .92f)
        assertEquals(16_000 + 1_920 + 6_080, prepared.samples.size)
    }

    @Test
    fun loudSpeechUsesPeakSafeGain() {
        val source = FloatArray(3_200) { index -> if (index % 2 == 0) 1f else -1f }

        val prepared = SpeechSampleProcessor.prepareForWhisper(source)

        assertTrue(prepared.gain <= 1f)
        assertTrue(prepared.samples.all { kotlin.math.abs(it) <= .92f })
    }

    @Test
    fun adaptiveVadDetectsQuietSpeechAfterRoomCalibration() {
        val detector = AdaptiveVoiceDetector()
        val roomNoise = ShortArray(320) { index -> if (index % 2 == 0) 70 else -70 }
        repeat(10) { assertFalse(detector.analyze(roomNoise, roomNoise.size).speech) }
        val quietVoice = ShortArray(320) { index -> if (index % 2 == 0) 280 else -280 }

        assertFalse(detector.analyze(quietVoice, quietVoice.size).speech)
        assertTrue(detector.analyze(quietVoice, quietVoice.size).speech)
    }

    @Test
    fun automaticEndpointWaitsForSpeechAndARealPause() {
        val tracker = SpeechEndpointTracker(automaticEndpoint = true)
        val voice = VoiceFrame(speech = true, rms = 500, peak = 1_400, noiseFloor = 90)
        val silence = VoiceFrame(speech = false, rms = 60, peak = 100, noiseFloor = 60)

        repeat(15) { assertEquals(SpeechStopReason.CONTINUE, tracker.accept(voice, 320)) }
        repeat(44) { assertEquals(SpeechStopReason.CONTINUE, tracker.accept(silence, 320)) }
        assertEquals(SpeechStopReason.END_OF_SPEECH, tracker.accept(silence, 320))
    }

    @Test
    fun automaticEndpointTimesOutWhenNobodySpeaks() {
        val tracker = SpeechEndpointTracker(automaticEndpoint = true)
        val silence = VoiceFrame(speech = false, rms = 40, peak = 80, noiseFloor = 40)

        repeat(399) { assertEquals(SpeechStopReason.CONTINUE, tracker.accept(silence, 320)) }
        assertEquals(SpeechStopReason.NO_SPEECH, tracker.accept(silence, 320))
    }
}
