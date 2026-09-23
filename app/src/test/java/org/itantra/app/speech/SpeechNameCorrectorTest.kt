package org.itantra.app.speech

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechNameCorrectorTest {
    @Test
    fun `restores a close English contact name`() {
        val result = SpeechNameCorrector.correct("Tell Ambarish I need help", listOf("Amparish"))

        assertEquals("Tell Amparish I need help", result.text)
        assertEquals(1, result.corrections)
    }

    @Test
    fun `restores a multiword contact name`() {
        val result = SpeechNameCorrector.correct("Call Ragu Kumar now", listOf("Raghu Kumar"))

        assertEquals("Call Raghu Kumar now", result.text)
        assertEquals(1, result.corrections)
    }

    @Test
    fun `does not rewrite an unrelated ordinary word`() {
        val result = SpeechNameCorrector.correct("The rescue station is ready", listOf("Ramesh"))

        assertEquals("The rescue station is ready", result.text)
        assertEquals(0, result.corrections)
    }

    @Test
    fun `restores a close Tamil script name`() {
        val result = SpeechNameCorrector.correct("அருன் உதவி வேண்டும்", listOf("அருண்"))

        assertEquals("அருண் உதவி வேண்டும்", result.text)
        assertEquals(1, result.corrections)
    }

    @Test
    fun `corrects tactical and technical domain phrases`() {
        val result = SpeechNameCorrector.correct(
            "Connecting piah bluetooth to s netra for isro sih project at base camp",
            emptyList()
        )

        assertEquals("Connecting via bluetooth to S-NeTRA for ISRO SIH project at Base Camp", result.text)
        assertEquals(5, result.corrections)
    }

    @Test
    fun `corrects rescue sector and weights phrases`() {
        val result = SpeechNameCorrector.correct(
            "Send medevac to sector two, weights wear downloader",
            emptyList()
        )

        assertEquals("Send Medevac to Sector 2, weights were downloaded", result.text)
        assertEquals(3, result.corrections)
    }
}
