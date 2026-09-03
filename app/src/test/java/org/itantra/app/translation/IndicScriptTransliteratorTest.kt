package org.itantra.app.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IndicScriptTransliteratorTest {
    @Test
    fun selectedIndicScriptsRoundTripThroughUnifiedDevanagari() {
        val samples = linkedMapOf(
            "hi" to "मदद",
            "ta" to "உதவி",
            "te" to "సహాయం",
            "kn" to "ಸಹಾಯ",
            "ml" to "സഹായം",
        )

        samples.forEach { (language, sample) ->
            val unified = IndicScriptTransliterator.toDevanagari(sample, language)
            assertTrue("$language was not unified: $unified", unified.any { it.code in 0x0900..0x097F })
            assertEquals(sample, IndicScriptTransliterator.fromDevanagari(unified, language))
        }
    }

    @Test
    fun nativeDigitsBecomeStableAsciiBeforeTranslation() {
        assertEquals("17", IndicScriptTransliterator.toDevanagari("௧௭", "ta"))
        assertEquals("17", IndicScriptTransliterator.toDevanagari("೧೭", "kn"))
    }
}
