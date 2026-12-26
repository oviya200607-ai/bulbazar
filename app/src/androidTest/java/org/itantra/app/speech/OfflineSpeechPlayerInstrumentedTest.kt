package org.itantra.app.speech

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OfflineSpeechPlayerInstrumentedTest {
    @Test
    fun offlineEngineSynthesizesAllSixLanguages() {
        val ready = CountDownLatch(1)
        val completed = CountDownLatch(SAMPLES.size)
        val successful = AtomicInteger()
        val neuralLanguages = ConcurrentHashMap.newKeySet<String>()
        val player = OfflineSpeechPlayer(ApplicationProvider.getApplicationContext()) { state ->
            if (state.ready && state.detail.contains("offline voices ready", ignoreCase = true)) ready.countDown()
            if (state.ready && state.detail.contains("playback complete")) {
                if (state.audioMs > 0 && state.synthesisMs > 0 && state.realTimeFactor > 0) successful.incrementAndGet()
                state.languageCode?.let { language ->
                    if (state.detail.contains(NEURAL_NAME_MARKERS.getValue(language))) neuralLanguages += language
                }
                completed.countDown()
            }
        }
        try {
            assertTrue("TTS engine did not initialize", ready.await(30, TimeUnit.SECONDS))
            SAMPLES.forEach { (language, text) -> player.speak(text, language, false) }
            assertTrue("Not every language produced audio", completed.await(240, TimeUnit.SECONDS))
            assertEquals(SAMPLES.size, successful.get())
            assertEquals("A compact fallback was used instead of a neural pack", SAMPLES.keys, neuralLanguages)
        } finally {
            player.shutdown()
        }
    }

    private companion object {
        val SAMPLES = linkedMapOf(
            "en" to "Help is coming.",
            "hi" to "मदद आ रही है।",
            "kn" to "ಸಹಾಯ ಬರುತ್ತಿದೆ.",
            "ml" to "സഹായം വരുന്നു.",
            "ta" to "உதவி வருகிறது.",
            "te" to "సహాయం వస్తోంది.",
        )
        val NEURAL_NAME_MARKERS = mapOf(
            "en" to "Piper Lessac",
            "hi" to "Piper Priyamvada",
            "kn" to "AI4Bharat Rasa",
            "ml" to "AI4Bharat Rasa",
            "ta" to "AI4Bharat Rasa",
            "te" to "AI4Bharat Rasa",
        )
    }
}
