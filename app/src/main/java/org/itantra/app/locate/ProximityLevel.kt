package org.itantra.app.locate

/**
 * Quantized relative proximity levels derived from smoothed RSSI.
 *
 * Tiers:
 * - 0 - 2m: VERY NEAR (Sound A, fast 280ms cadence)
 * - 2 - 5m: NEAR (Sound A, medium 600ms cadence)
 * - 5 - 10m: FAR (Sound B, slow 1200ms cadence)
 * - > 10m: VERY FAR (Sound B, very slow 1800ms cadence)
 */
enum class ProximityLevel(
    val label: String,
    val volume: Float,
    val intervalMs: Long,
) {
    UNKNOWN(
        label = "Locating...",
        volume = LocateConfig.VOLUME_NEAR,
        intervalMs = LocateConfig.INTERVAL_NEAR_MS,
    ),
    VERY_FAR(
        label = "VERY FAR",
        volume = LocateConfig.VOLUME_VERY_FAR,
        intervalMs = LocateConfig.INTERVAL_VERY_FAR_MS,
    ),
    FAR(
        label = "FAR",
        volume = LocateConfig.VOLUME_FAR,
        intervalMs = LocateConfig.INTERVAL_FAR_MS,
    ),
    NEAR(
        label = "NEAR",
        volume = LocateConfig.VOLUME_NEAR,
        intervalMs = LocateConfig.INTERVAL_NEAR_MS,
    ),
    VERY_NEAR(
        label = "VERY NEAR",
        volume = LocateConfig.VOLUME_VERY_NEAR,
        intervalMs = LocateConfig.INTERVAL_VERY_NEAR_MS,
    );

    val isFarHorn: Boolean
        get() = this == FAR || this == VERY_FAR

    companion object {
        fun fromRssi(rssi: Float?): ProximityLevel {
            if (rssi == null) return UNKNOWN
            return when {
                rssi <= LocateConfig.THRESHOLD_VERY_FAR -> VERY_FAR
                rssi <= LocateConfig.THRESHOLD_FAR -> FAR
                rssi <= LocateConfig.THRESHOLD_NEAR -> NEAR
                else -> VERY_NEAR
            }
        }
    }
}
