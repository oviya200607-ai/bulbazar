package org.itantra.app.locate

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocateProximityTest {

    @Test
    fun proximityLevelsMapNearToPingAndFarToHorn() {
        assertEquals(ProximityLevel.VERY_NEAR, ProximityLevel.fromRssi(-58f))
        assertEquals(ProximityLevel.NEAR, ProximityLevel.fromRssi(-73f))
        assertEquals(ProximityLevel.FAR, ProximityLevel.fromRssi(-82f))
        assertEquals(ProximityLevel.VERY_FAR, ProximityLevel.fromRssi(-92f))

        assertFalse(ProximityLevel.UNKNOWN.isFarHorn)
        assertFalse(ProximityLevel.VERY_NEAR.isFarHorn)
        assertFalse(ProximityLevel.NEAR.isFarHorn)
        assertTrue(ProximityLevel.FAR.isFarHorn)
        assertTrue(ProximityLevel.VERY_FAR.isFarHorn)
    }

    @Test
    fun nearPingAndFarHornBuffersAreDistinctAndNonSilent() {
        val controller = ProximityBeepController()
        val near = controller.nearBufferForTest()
        val far = controller.farBufferForTest()

        assertTrue("Near ping PCM should have non-zero audio energy", near.any { it != 0.toShort() })
        assertTrue("Far horn PCM should have non-zero audio energy", far.any { it != 0.toShort() })
        assertTrue("Sustained far horn (380ms) must be longer than near ping (110ms)", far.size > near.size)
        controller.release()
    }

    @Test
    fun locateSessionSharesRssiOverPingPongSoBothPhonesDetectFarHorn(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val sentFrames = mutableListOf<Triple<String, String, Int?>>()
        var simulatedRssi: Float? = null

        val manager = LocateSessionManager(
            scope = scope,
            beepController = ProximityBeepController(),
            sendControlFrame = { action, sessionId, rssi, _ ->
                sentFrames += Triple(action, sessionId, rssi)
                true
            },
            sampleLocalRssi = { report ->
                simulatedRssi?.let(report)
            },
        )
        try {
            manager.startLocateSession("node-a")
            assertTrue(manager.locateActive.value)
            assertFalse(manager.proximityLevel.value.isFarHorn)

            // Simulate remote phone moving far away (-86 dBm) and reporting RSSI locally & via PONG.
            simulatedRssi = -86f
            delay(1_100L)

            assertTrue(sentFrames.any { it.first == "START" })
            assertTrue("PING frames must carry fresh measured RSSI", sentFrames.any { it.first == "PING" && it.third == -86 })

            val sessionId = manager.currentSessionId.value!!
            // Remote phone echoes PONG with -86 dBm; smoothed RSSI must stay in FAR / horn tier.
            manager.handleRemoteControl("PONG", sessionId, "node-b", -86, System.currentTimeMillis() - 10L)
            assertTrue(manager.proximityLevel.value.isFarHorn)

            // Remote STOP terminates cleanly without echoing STOP back.
            val beforeStopCount = sentFrames.count { it.first == "STOP" }
            manager.handleRemoteControl("STOP", sessionId, "node-b", null)
            assertFalse(manager.locateActive.value)
            assertEquals(beforeStopCount, sentFrames.count { it.first == "STOP" })
        } finally {
            manager.release()
            scope.cancel()
        }
    }

    @Test
    fun pongWithoutSenderRssiDoesNotOverrideFreshLocalWeakRssiToNear(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val manager = LocateSessionManager(
            scope = scope,
            beepController = ProximityBeepController(),
            sendControlFrame = { _, _, _, _ -> true },
            sampleLocalRssi = null,
        )
        try {
            manager.startLocateSession("node-a")
            val sessionId = manager.currentSessionId.value!!

            // Real weak hardware radio RSSI (e.g. BLE / P2P scan at ~8m) enters FAR warning horn
            repeat(4) { manager.onRssiMeasured(-86f) }
            assertTrue(manager.proximityLevel.value.isFarHorn)

            // Fast local TCP PONG with null senderRssi (e.g. Group Owner can't scan self) must NOT clobber FAR horn
            repeat(5) {
                manager.handleRemoteControl("PONG", sessionId, "node-b", null, System.currentTimeMillis() - 5L)
            }
            assertTrue(
                "Fast TCP RTT PONG must not override fresh local weak RSSI back to NEAR",
                manager.proximityLevel.value.isFarHorn,
            )

            // Moving near again recovers back to near ping
            repeat(4) { manager.onRssiMeasured(-56f) }
            assertFalse(manager.proximityLevel.value.isFarHorn)
        } finally {
            manager.release()
            scope.cancel()
        }
    }

    @Test
    fun peerSilenceEscalatesToFarHornWithoutRadioRssi(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val manager = LocateSessionManager(
            scope = scope,
            beepController = ProximityBeepController(),
            sendControlFrame = { _, _, _, _ -> true },
            sampleLocalRssi = null,
        )
        try {
            manager.startLocateSession("node-a")
            assertFalse(manager.proximityLevel.value.isFarHorn)

            // No PING/PONG reply arrives within PEER_STALL_FAR_MS (1800ms) across several sampling ticks
            delay(2_400L)
            assertTrue(
                "Silence from peer beyond 1.8s must escalate proximity to FAR warning horn",
                manager.proximityLevel.value.isFarHorn,
            )
        } finally {
            manager.release()
            scope.cancel()
        }
    }
}
