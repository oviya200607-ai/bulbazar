package org.itantra.app.translation

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class IndicTransInt8InstrumentedTest {
    @Test
    fun translatesTypedEnglishToTamilOffline() {
        val engine = IndicTransInt8Engine(ApplicationProvider.getApplicationContext())
        assumeTrue("External INT8 model pack is not installed", engine.installed)
        engine.use {
            val result = requireNotNull(it.translate("I need clean water and medical help now.", "en", "ta"))
            assertTrue(result.text.isNotBlank())
            assertNotEquals("I need clean water and medical help now.", result.text)
            assertTrue("Expected Tamil script: ${result.text}", result.text.any { character -> character.code in 0x0B80..0x0BFF })
        }
    }

    @Test
    fun preservesEmergencyNumber() {
        val engine = IndicTransInt8Engine(ApplicationProvider.getApplicationContext())
        assumeTrue("External INT8 model pack is not installed", engine.installed)
        engine.use {
            val result = requireNotNull(it.translate("Send two doctors to building 17.", "en", "hi"))
            assertTrue("Number changed: ${result.text}", result.text.contains("17"))
            assertEquals(false, result.text.contains("building", ignoreCase = true))
        }
    }

    @Test
    fun translatesEnglishIntoEveryBundledVoiceLanguageWithNativeScript() {
        val scripts = linkedMapOf(
            "hi" to 0x0900..0x097F,
            "kn" to 0x0C80..0x0CFF,
            "ml" to 0x0D00..0x0D7F,
            "ta" to 0x0B80..0x0BFF,
            "te" to 0x0C00..0x0C7F,
        )
        val engine = IndicTransInt8Engine(ApplicationProvider.getApplicationContext())
        assumeTrue("External INT8 model pack is not installed", engine.installed)
        engine.use {
            scripts.forEach { (language, range) ->
                val result = requireNotNull(it.translate("We need clean water at building 17.", "en", language))
                assertTrue("$language did not use its native script: ${result.text}", result.text.any { ch -> ch.code in range })
                assertTrue("$language changed the emergency location number: ${result.text}", result.text.contains("17"))
            }
        }
    }

    @Test
    fun translatesTamilToEnglishWhenTheBidirectionalPackIsInstalled() {
        val engine = IndicTransInt8Engine(ApplicationProvider.getApplicationContext())
        assumeTrue("Both external INT8 model packs are not installed", engine.sixLanguageInstalled)
        engine.use {
            val result = requireNotNull(it.translate("எனக்கு மருத்துவ உதவி தேவை.", "ta", "en"))
            assertTrue(result.text.isNotBlank())
            assertTrue(result.text.any(Char::isLetter))
        }
    }
}
