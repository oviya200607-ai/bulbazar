package org.itantra.app.locate

/**
 * Centralized calibration and configuration for the iTantra Proximity Locator feature.
 *
 * Calibrated distance tiers:
 * - 0 - 2 meters: VERY_NEAR (Near Ping at fast 280ms cadence)
 * - 2 - 5 meters: NEAR (Near Ping at medium 600ms cadence)
 * - 5 - 10 meters: FAR (Warning Horn at slow 1200ms cadence)
 * - > 10 meters: VERY_FAR (Warning Horn at very slow 1800ms cadence)
 *
 * Exactly two distinctive sounds:
 * 1. Sound A (Near): Crisp dual-tone sonar ping (1046.5 Hz + 1568.0 Hz) for VERY_NEAR and NEAR.
 * 2. Sound B (Far): Loud resonant beacon horn (349.23 Hz + 440.0 Hz + 523.25 Hz) for FAR and VERY_FAR.
 */
object LocateConfig {

    // --- Calibrated RSSI Thresholds (dBm) ---
    // > -68 dBm -> VERY_NEAR (Near Ping, fast 280ms cadence)
    // -78 .. -68 dBm -> NEAR (Near Ping, steady 600ms cadence)
    // -88 .. -78 dBm -> FAR (Warning Horn, 1200ms cadence)
    // <= -88 dBm -> VERY_FAR (Warning Horn, 1800ms cadence)
    const val THRESHOLD_VERY_FAR = -88f
    const val THRESHOLD_FAR = -78f
    const val THRESHOLD_NEAR = -68f

    // --- AudioTrack Volume Levels ---
    const val VOLUME_VERY_FAR = 1.00f
    const val VOLUME_FAR = 0.95f
    const val VOLUME_NEAR = 0.85f
    const val VOLUME_VERY_NEAR = 0.95f

    // --- Beep Repetition Intervals (ms) ---
    const val INTERVAL_VERY_FAR_MS = 1800L
    const val INTERVAL_FAR_MS = 1200L
    const val INTERVAL_NEAR_MS = 600L
    const val INTERVAL_VERY_NEAR_MS = 280L

    // --- Sound Synthesis Specifications ---
    const val SAMPLE_RATE = 44100
    const val ATTACK_RELEASE_SAMPLES = 120

    // Sound 1 (NEAR): Crisp dual sonar ping (C6 1046.5 Hz + G6 1568.0 Hz)
    const val SOUND_PING_F1_HZ = 1046.5
    const val SOUND_PING_F2_HZ = 1568.0
    const val SOUND_PING_DURATION_MS = 110

    // Sound 2 (FAR): Deep loud rescue warning horn (F4 349.23 Hz + A4 440.0 Hz + C5 523.25 Hz)
    const val SOUND_HORN_F1_HZ = 349.23
    const val SOUND_HORN_F2_HZ = 440.0
    const val SOUND_HORN_F3_HZ = 523.25
    const val SOUND_HORN_DURATION_MS = 450

    // --- Sampling & Filtering ---
    const val SAMPLING_INTERVAL_MS = 250L
    const val EMA_ALPHA = 0.50f
    const val HYSTERESIS_DBM = 1.5f
}
