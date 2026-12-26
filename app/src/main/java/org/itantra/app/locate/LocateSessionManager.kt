package org.itantra.app.locate

import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * Manages the shared bidirectional Proximity Locate Session between two connected iTantra phones.
 *
 * Enforces:
 * - Bidirectional initiation: Either Phone A or Phone B can start.
 * - Bidirectional termination: Either Phone A or Phone B can stop.
 * - Strict loop prevention: Control packets are tagged with sessionId & originId; incoming START/STOP commands never echo back.
 * - Both phones beep simultaneously upon activation.
 * - Automatic teardown on connection drop with no unexpected restart upon reconnect.
 */
class LocateSessionManager(
    private val scope: CoroutineScope,
    private val beepController: ProximityBeepController,
    private val sendControlFrame: (action: String, sessionId: String, rssi: Int?, timestampMs: Long) -> Boolean,
    private val sampleLocalRssi: (((rssi: Float) -> Unit) -> Unit)? = null,
) {
    companion object {
        private const val TAG = "ITantraLocateManager"
        private const val RADIO_RSSI_FRESH_WINDOW_MS = 3_000L
        private const val PEER_STALL_FAR_MS = 1_500L
        private const val PEER_STALL_VERY_FAR_MS = 3_000L
    }

    private val smoother = RssiSmoother()
    private var samplingJob: Job? = null
    @Volatile private var latestLocalRssi: Int? = null
    @Volatile private var latestLocalRssiAtMs: Long = 0L
    @Volatile private var latestPeerRadioRssiAtMs: Long = 0L
    @Volatile private var lastPeerPacketAtMs: Long = 0L

    private val _locateActive = MutableStateFlow(false)
    val locateActive = _locateActive.asStateFlow()

    private val _currentSessionId = MutableStateFlow<String?>(null)
    val currentSessionId = _currentSessionId.asStateFlow()

    private val _proximityLevel = MutableStateFlow(ProximityLevel.UNKNOWN)
    val proximityLevel = _proximityLevel.asStateFlow()

    private val _smoothedRssi = MutableStateFlow<Float?>(null)
    val smoothedRssi = _smoothedRssi.asStateFlow()

    fun toggleLocate(myNodeId: String) {
        if (_locateActive.value) {
            stopLocateSession(myNodeId)
        } else {
            startLocateSession(myNodeId)
        }
    }

    @Synchronized
    fun startLocateSession(myNodeId: String) {
        if (_locateActive.value) return
        val newSessionId = UUID.randomUUID().toString().take(8)
        _currentSessionId.value = newSessionId
        _locateActive.value = true
        _proximityLevel.value = ProximityLevel.VERY_NEAR
        smoother.reset()
        latestLocalRssi = null
        latestLocalRssiAtMs = 0L

        // Initialize with crisp NEAR tone while immediate RSSI/RTT samples refine distance
        latestPeerRadioRssiAtMs = 0L
        lastPeerPacketAtMs = System.currentTimeMillis()
        processRssiSample(LocateConfig.THRESHOLD_NEAR + 8f)
        beepController.start(scope)

        // Send LOCATE_START command to peer phone with current timestamp
        val now = System.currentTimeMillis()
        sendControlFrame("START", newSessionId, currentFreshLocalRssi(now), now)
        logInfo("Started local locate session $newSessionId, dispatched LOCATE_START to peer")

        startSamplingLoop(newSessionId)
    }

    private fun clearSessionMetrics() {
        _locateActive.value = false
        _currentSessionId.value = null
        _proximityLevel.value = ProximityLevel.UNKNOWN
        _smoothedRssi.value = null
        latestLocalRssi = null
        latestLocalRssiAtMs = 0L
        latestPeerRadioRssiAtMs = 0L
        lastPeerPacketAtMs = 0L
        smoother.reset()
        samplingJob?.cancel()
        samplingJob = null
        beepController.updateRssi(null)
        beepController.stop()
    }

    @Synchronized
    fun stopLocateSession(myNodeId: String) {
        if (!_locateActive.value) return
        val sessionId = _currentSessionId.value ?: "unknown"
        clearSessionMetrics()

        // Send LOCATE_STOP command to peer phone
        val now = System.currentTimeMillis()
        sendControlFrame("STOP", sessionId, null, now)
        logInfo("Stopped local locate session $sessionId, dispatched LOCATE_STOP to peer")
    }

    @Synchronized
    fun handleRemoteControl(
        action: String,
        sessionId: String,
        originId: String,
        senderRssi: Int?,
        timestampMs: Long = System.currentTimeMillis(),
    ) {
        when (action.uppercase()) {
            "START" -> {
                // Loop prevention: if already active with this sessionId, ignore duplicate
                if (_locateActive.value && _currentSessionId.value == sessionId) {
                    return
                }
                logInfo("Received LOCATE_START from $originId (session $sessionId)")
                _currentSessionId.value = sessionId
                _locateActive.value = true
                _proximityLevel.value = ProximityLevel.VERY_NEAR
                smoother.reset()
                latestLocalRssi = null
                latestLocalRssiAtMs = 0L
                val now = System.currentTimeMillis()
                lastPeerPacketAtMs = now

                if (senderRssi != null && senderRssi in -110..-10) {
                    latestPeerRadioRssiAtMs = now
                    processRssiSample(senderRssi.toFloat())
                } else {
                    latestPeerRadioRssiAtMs = 0L
                    processRssiSample(LocateConfig.THRESHOLD_NEAR + 8f)
                }

                beepController.start(scope)
                startSamplingLoop(sessionId)
                // DO NOT send LOCATE_START back! (Strict loop prevention)
            }
            "STOP" -> {
                if (!_locateActive.value) return
                logInfo("Received LOCATE_STOP from $originId (session $sessionId)")
                clearSessionMetrics()
                // DO NOT send LOCATE_STOP back! (Strict loop prevention)
            }
            "PING" -> {
                if (_locateActive.value) {
                    val now = System.currentTimeMillis()
                    lastPeerPacketAtMs = now
                    if (senderRssi != null && senderRssi in -110..-10) {
                        latestPeerRadioRssiAtMs = now
                        processRssiSample(senderRssi.toFloat())
                    }
                    // Echo back the sender's timestamp + this phone's fresh radio RSSI in PONG so both phones converge.
                    sendControlFrame("PONG", sessionId, currentFreshLocalRssi(now), timestampMs)
                }
            }
            "PONG" -> {
                if (_locateActive.value) {
                    val now = System.currentTimeMillis()
                    lastPeerPacketAtMs = now
                    val rttMs = (now - timestampMs).coerceIn(1L, 3000L)
                    if (senderRssi != null && senderRssi in -110..-10) {
                        // Prioritize real radio RSSI measured by peer
                        latestPeerRadioRssiAtMs = now
                        processRssiSample(senderRssi.toFloat())
                    } else if (
                        currentFreshLocalRssi(now) == null &&
                        (now - latestPeerRadioRssiAtMs >= RADIO_RSSI_FRESH_WINDOW_MS)
                    ) {
                        // Fallback to round-trip latency only when neither side has fresh real radio RSSI
                        processRttSample(rttMs)
                    }
                }
            }
        }
    }

    fun onRssiMeasured(rssi: Float) {
        if (_locateActive.value) {
            val rounded = rssi.toInt()
            if (rounded in -110..-10) {
                latestLocalRssi = rounded
                latestLocalRssiAtMs = System.currentTimeMillis()
            }
            processRssiSample(rssi)
        }
    }

    /** Maps socket ping round-trip latency to relative proximity distance / acoustic sound tiers. */
    fun processRttSample(rttMs: Long) {
        val equivalentRssi = when {
            rttMs <= 25L -> -62f
            rttMs <= 65L -> -74f
            rttMs <= 120L -> -84f
            else -> -94f
        }
        processRssiSample(equivalentRssi)
    }

    private fun currentFreshLocalRssi(nowMs: Long = System.currentTimeMillis()): Int? =
        latestLocalRssi?.takeIf { nowMs - latestLocalRssiAtMs <= RADIO_RSSI_FRESH_WINDOW_MS }

    private fun processRssiSample(rawRssi: Float) {
        val smoothed = smoother.filter(rawRssi)
        _smoothedRssi.value = smoothed
        val newLevel = ProximityLevel.fromRssi(smoothed)
        _proximityLevel.value = newLevel
        beepController.updateRssi(smoothed)
    }

    private fun startSamplingLoop(sessionId: String) {
        samplingJob?.cancel()
        samplingJob = scope.launch(Dispatchers.IO) {
            if (lastPeerPacketAtMs == 0L) lastPeerPacketAtMs = System.currentTimeMillis()
            while (isActive && _locateActive.value) {
                val now = System.currentTimeMillis()
                sampleLocalRssi?.invoke { rssi -> onRssiMeasured(rssi) }
                val hasFreshRadioRssi = currentFreshLocalRssi(now) != null ||
                    (now - latestPeerRadioRssiAtMs < RADIO_RSSI_FRESH_WINDOW_MS)
                val peerSilenceMs = now - lastPeerPacketAtMs
                if (!hasFreshRadioRssi) {
                    when {
                        peerSilenceMs >= PEER_STALL_VERY_FAR_MS -> processRssiSample(-94f)
                        peerSilenceMs >= PEER_STALL_FAR_MS -> processRssiSample(-86f)
                    }
                }
                // Send periodic ping with timestamp + local radio RSSI to sync distance on both phones
                sendControlFrame("PING", sessionId, currentFreshLocalRssi(now), now)
                delay(LocateConfig.SAMPLING_INTERVAL_MS)
            }
        }
    }

    @Synchronized
    fun onDisconnected(reason: String) {
        if (!_locateActive.value) return
        logInfo("Connection lost ($reason): terminating locate session")
        clearSessionMetrics()
    }

    private fun logInfo(message: String) {
        runCatching { Log.i(TAG, message) }
    }

    fun release() {
        onDisconnected("Manager released")
        beepController.release()
    }
}
