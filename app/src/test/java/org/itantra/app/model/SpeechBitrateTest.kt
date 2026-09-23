package org.itantra.app.model

import org.junit.Assert.*
import org.junit.Test

class SpeechBitrateTest {
    @Test fun usesActualDurationAndIncludesAdditionalWrites() {
        assertEquals(800.0, SpeechBitrate.bitsPerSecond(1100, 11000)!!, 0.001)
        assertEquals(1600.0, SpeechBitrate.bitsPerSecond(2200, 11000)!!, 0.001)
        assertEquals(1600.0, SpeechBitrate.bitsPerSecond(1100, 5500)!!, 0.001)
    }
    @Test fun rejectsMissingDurationAndNegativeBytes() {
        assertNull(SpeechBitrate.bitsPerSecond(100, 0))
        assertNull(SpeechBitrate.bitsPerSecond(-1, 11000))
    }
}
