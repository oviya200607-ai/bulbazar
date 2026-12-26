package org.itantra.app.locate

import kotlin.math.abs

/**
 * Robust noise filter for Bluetooth / Wi-Fi Direct connection proximity.
 * Uses a 5-sample sliding median filter to reject packet latency jitter / transient spikes,
 * followed by Exponential Moving Average (EMA) and hysteresis thresholding.
 */
class RssiSmoother(
    private val alpha: Float = LocateConfig.EMA_ALPHA,
    private val hysteresisDb: Float = LocateConfig.HYSTERESIS_DBM,
    private val medianWindowSize: Int = 3,
) {
    private val sampleHistory = ArrayList<Float>(medianWindowSize)
    private var smoothedValue: Float? = null
    private var committedValue: Float? = null

    @Synchronized
    fun filter(rawRssi: Float): Float {
        sampleHistory.add(rawRssi)
        if (sampleHistory.size > medianWindowSize) {
            sampleHistory.removeAt(0)
        }

        // 1. Sliding window median filter to eliminate any single packet jitter spike
        val sorted = sampleHistory.sorted()
        val mid = sorted.size / 2
        val medianSample = if (sorted.size % 2 == 1) {
            sorted[mid]
        } else {
            (sorted[mid - 1] + sorted[mid]) / 2.0f
        }

        // 2. Exponential moving average
        val currentSmoothed = smoothedValue
        val nextSmoothed = if (currentSmoothed == null) {
            medianSample
        } else {
            alpha * medianSample + (1.0f - alpha) * currentSmoothed
        }
        smoothedValue = nextSmoothed

        // 3. Hysteresis threshold to prevent audio tone flip-flopping
        val lastCommitted = committedValue
        if (lastCommitted == null || abs(nextSmoothed - lastCommitted) >= hysteresisDb) {
            committedValue = nextSmoothed
        }
        return committedValue ?: nextSmoothed
    }

    @Synchronized
    fun getLatest(): Float? = committedValue ?: smoothedValue

    @Synchronized
    fun reset() {
        sampleHistory.clear()
        smoothedValue = null
        committedValue = null
    }
}
