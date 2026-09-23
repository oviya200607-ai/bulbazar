package org.itantra.app

import android.app.ActivityManager
import android.app.Application
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class BackgroundRuntimeTest {
    @Test fun listenerAndRuntimeSurviveActivityFinish() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val runtime = RescueRuntime.model(context.applicationContext as Application)
        val activity = ActivityScenario.launch(MainActivity::class.java)
        try {
            val deadline = android.os.SystemClock.elapsedRealtime() + 15000
            while (!listening(context) && android.os.SystemClock.elapsedRealtime() < deadline)
                android.os.SystemClock.sleep(100)
            assertTrue("Foreground listener started", listening(context))
        } finally { activity.close() }
        assertTrue("Listener survives Activity finish", listening(context))
        assertSame(runtime, RescueRuntime.model(context.applicationContext as Application))
    }
    @Suppress("DEPRECATION")
    private fun listening(context: android.content.Context) = context.getSystemService(ActivityManager::class.java)
        .getRunningServices(100).any { it.service.className == RescueListeningService::class.java.name && it.foreground }
}
