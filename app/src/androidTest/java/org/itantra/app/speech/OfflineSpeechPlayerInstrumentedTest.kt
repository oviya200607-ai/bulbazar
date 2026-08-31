package org.itantra.app.speech

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OfflineSpeechPlayerInstrumentedTest {
    @Test
    fun bundledEngineSynthesizesAllTenLanguages() {
        val ready = CountDownLatch(1)
        val completed = CountDownLatch(SAMPLES.size)
        val successful = AtomicInteger()
        val player = OfflineSpeechPlayer(ApplicationProvider.getApplicationContext()) { state ->
            if (state.ready && state.detail.contains("10 offline languages ready")) ready.countDown()
            if (state.ready && state.detail.contains("playback complete")) {
                if (state.audioMs > 0 && state.synthesisMs > 0 && state.realTimeFactor > 0) successful.incrementAndGet()
                completed.countDown()
            }
        }
        try {
            assertTrue("TTS engine did not initialize", ready.await(30, TimeUnit.SECONDS))
            SAMPLES.forEach { (language, text) -> player.speak(text, language, false) }
            assertTrue("Not every language produced audio", completed.await(90, TimeUnit.SECONDS))
            assertEquals(SAMPLES.size, successful.get())
        } finally {
            player.shutdown()
        }
    }

    private companion object {
        val SAMPLES = linkedMapOf(
            "en" to "Help is coming.",
            "hi" to "मदद आ रही है।",
            "gu" to "મદદ આવી રહી છે.",
            "mr" to "मदत येत आहे.",
            "kn" to "ಸಹಾಯ ಬರುತ್ತಿದೆ.",
            "ml" to "സഹായം വരുന്നു.",
            "ta" to "உதவி வருகிறது.",
            "te" to "సహాయం వస్తోంది.",
            "or" to "ସାହାଯ୍ୟ ଆସୁଛି।",
            "bn" to "সাহায্য আসছে।",
        )
    }
}
