package com.example.barofall.domain.model

/**
 * Centralized tunable parameters for signal preprocessing, sliding windowing,
 * and posture/fall classification.
 */
data class DetectorConfig(
    val sampleRateHz: Int = 50,
    val windowDurationMs: Long = 2500L,
    val windowStepMs: Long = 500L,
    val pressureEmaAlpha: Float = 0.18f,
    val impactAccThresholdMs2: Float = 24.0f,
    val freeFallAccThresholdMs2: Float = 5.5f,
    val gyroFlipThresholdRadS: Float = 3.5f,
    val fallHeightDropThresholdM: Float = 0.45f,
    val groundProximityMaxM: Float = 0.45f,
    val stairsSlopeThresholdMs: Float = 0.12f,
    val alertCountdownSeconds: Int = 10
) {
    val frameIntervalMs: Long get() = 1000L / sampleRateHz
    val windowFrameCount: Int get() = ((windowDurationMs * sampleRateHz) / 1000L).toInt()
    val stepFrameCount: Int get() = ((windowStepMs * sampleRateHz) / 1000L).toInt()
}
