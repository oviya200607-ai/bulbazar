package org.itantra.app.speech

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OfflineSpeechRecognizerInstrumentedTest {
    @Test
    fun allSixLanguagesHaveAnOfflineRecognizerAndFallbackLoads() {
        val recognizer = OfflineSpeechRecognizer(ApplicationProvider.getApplicationContext())
        try {
            assertTrue(recognizer.supports("en"))
            assertTrue(recognizer.supports("hi"))
            assertTrue(recognizer.supports("ta"))
            assertTrue(recognizer.supports("te"))
            assertTrue(recognizer.supports("kn"))
            assertTrue(recognizer.supports("ml"))
            recognizer.prepare("ta")
            val deadline = System.currentTimeMillis() + 90_000
            while (recognizer.state.value.status == AsrStatus.LOADING && System.currentTimeMillis() < deadline) {
                Thread.sleep(100)
            }
            assertEquals(recognizer.state.value.detail, AsrStatus.READY, recognizer.state.value.status)
            assertEquals("ta", recognizer.state.value.languageCode)
        } finally {
            recognizer.close()
        }
    }
}
