package org.itantra.app.speech

import org.junit.Assert.*
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class CallPhraseProcessorTest {
    @Test fun captureCanEnqueueWhileInferenceIsBlockedAndResultsStayOrdered() {
        val decoding = CountDownLatch(1); val release = CountDownLatch(1); val finished = CountDownLatch(3)
        val results = Collections.synchronizedList(mutableListOf<Int>())
        val processor = CallPhraseProcessor<Int, Int>(2, { value ->
            if (value == 1) { decoding.countDown(); check(release.await(5, TimeUnit.SECONDS)) }; value
        }, { results += it; finished.countDown() }, { throw AssertionError(it) })
        try {
            assertTrue(processor.offer(1)); assertTrue(decoding.await(2, TimeUnit.SECONDS))
            assertTrue(processor.offer(2)); assertTrue(processor.offer(3))
            assertFalse("Backlog must be bounded, not silently discarded", processor.offer(4))
            assertTrue(results.isEmpty())
            release.countDown(); assertTrue(finished.await(3, TimeUnit.SECONDS))
            assertEquals(listOf(1, 2, 3), results.toList())
        } finally { release.countDown(); processor.close() }
    }

    @Test fun hangupSuppressesInFlightAndQueuedResults() {
        val entered = CountDownLatch(1); val release = CountDownLatch(1); val decoded = CountDownLatch(1)
        val delivered = CountDownLatch(1)
        val processor = CallPhraseProcessor<Int, Int>(2, { value ->
            entered.countDown()
            // Simulate native inference that cannot be interrupted immediately.
            while (release.count > 0) { try { release.await() } catch (_: InterruptedException) { } }
            decoded.countDown(); value
        }, { delivered.countDown() }, { delivered.countDown() })
        try {
            processor.offer(1); assertTrue(entered.await(2, TimeUnit.SECONDS)); processor.offer(2)
            processor.close(); assertFalse(processor.offer(3)); release.countDown()
            assertTrue(decoded.await(2, TimeUnit.SECONDS))
            assertFalse(delivered.await(150, TimeUnit.MILLISECONDS))
        } finally { release.countDown(); processor.close() }
    }

    @Test fun inferenceFailureIsReportedAndStopsAcceptingSpeech() {
        val failed = CountDownLatch(1)
        val processor = CallPhraseProcessor<Int, Int>(1, { error("test failure") }, { fail("Unexpected result") }, { failed.countDown() })
        try { processor.offer(1); assertTrue(failed.await(2, TimeUnit.SECONDS)) }
        finally { processor.close() }
        assertFalse(processor.offer(2))
    }

    @Test fun callEndpointsAreShorterWithoutChangingPttDefaults() {
        val call = SpeechEndpointTracker(true, endSilenceMs = 600, maxCaptureMs = 8_000)
        val legacy = SpeechEndpointTracker(true)
        val voice = VoiceFrame(true, 1000, 4000, 100)
        val silence = VoiceFrame(false, 0, 0, 100)
        repeat(20) { call.accept(voice, 320); legacy.accept(voice, 320) }
        repeat(29) { assertEquals(SpeechStopReason.CONTINUE, call.accept(silence, 320)); legacy.accept(silence, 320) }
        assertEquals(SpeechStopReason.END_OF_SPEECH, call.accept(silence, 320))
        assertEquals(SpeechStopReason.CONTINUE, legacy.accept(silence, 320))
    }
}
