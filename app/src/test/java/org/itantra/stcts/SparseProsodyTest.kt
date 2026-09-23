package org.itantra.stcts

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class SparseProsodyTest {
    @Test fun fallingPitchAndEnergySurviveSignedPacking() {
        val original = Prosody(4000, floatArrayOf(1f, 0.4f, -0.6f, -1.2f), floatArrayOf(1f, 0.7f, 0.4f, 0.1f))
        val bytes = SparseProsody.encode(original)
        val decoded = SparseProsody.decode(bytes)
        assertEquals(13, bytes.size)
        original.pitch.indices.forEach {
            assertEquals(original.pitch[it], decoded.pitch[it], 0.1f)
            assertEquals(original.energy[it], decoded.energy[it], 0.2f)
        }
        assertTrue(decoded.pitch.last() < 0)
        assertTrue(decoded.energy.last() < decoded.energy.first())
    }
    @Test fun rejectsTruncationAndDoesNotInterpretTextAsMarkup() {
        val value = Prosody(1000, floatArrayOf(0f), floatArrayOf(0.5f))
        assertTrue(runCatching { SparseProsody.decode(SparseProsody.encode(value).dropLast(1).toByteArray()) }.isFailure)
        val markup = SparseProsody.ssml("Asha <audio src='x'> & 12", value)
        assertFalse(markup.contains("<audio"))
        assertTrue(markup.contains("&lt;audio"))
        assertTrue(markup.contains("&amp;"))
    }
    @Test fun recordedSampleCountDeterminesDuration() {
        val samples = FloatArray(32000) { i -> (0.2 * sin(2*PI*180*i/16000)).toFloat() }
        val value = SparseProsody.extract(samples,16000)
        assertEquals(2000,value.durationMs)
        assertEquals(2,value.pitch.size)
        assertTrue(value.energy.all { it > 0.8f })
    }
}
