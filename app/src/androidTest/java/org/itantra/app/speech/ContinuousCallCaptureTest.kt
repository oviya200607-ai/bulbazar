package org.itantra.app.speech

import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.rules.ActivityScenarioRule
import org.itantra.app.MainActivity
import org.itantra.app.handsfree.HeyITantraService
import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class ContinuousCallCaptureTest {
    @get:Rule val activity = ActivityScenarioRule(MainActivity::class.java)
    @Test fun microphoneKeepsDeliveringFramesAndCanBeReleased() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        HeyITantraService.pause(context)
        val frames = CountDownLatch(20)
        val error = AtomicReference<String?>(null)
        val capture = ContinuousCallCapture(decode = { AsrEvent.Final("", 0) }, result = {},
            level = { frames.countDown() }, failure = { error.set(it) })
        try {
            capture.start()
            assertTrue("Live microphone did not deliver frames: ${error.get()}", frames.await(6, TimeUnit.SECONDS))
            assertNull(error.get())
        } finally { capture.close(); HeyITantraService.resume(context, delayMs = 1000) }
    }
}
