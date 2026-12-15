package com.example.barofall.domain.processor

import com.example.barofall.domain.model.DetectorConfig
import com.example.barofall.domain.model.SensorFrame
import kotlin.math.abs
import kotlin.math.sqrt

data class ProcessedFrame(
    val frame: SensorFrame,
    val accMag: Float,
    val linearAccMag: Float,
    val gyroMag: Float,
    val rawDeltaHM: Float,
    val smoothedDeltaHM: Float,
    val verticalVelocityMs: Float
)

/**
 * Pure-Kotlin per-frame signal preprocessor:
 * - Acceleration magnitude & gravity-removed linear acceleration estimate
 * - Angular velocity magnitude
 * - EMA-smoothed barometric relative altitude (Δh) & vertical velocity (dΔh/dt)
 */
class SignalPreprocessor(private val config: DetectorConfig = DetectorConfig()) {

    private var smoothedDeltaH: Float? = null
    private var prevSmoothedDeltaH: Float? = null
    private var prevTimestampMs: Long? = null

    fun reset() {
        smoothedDeltaH = null
        prevSmoothedDeltaH = null
        prevTimestampMs = null
    }

    fun process(frame: SensorFrame, basePressureHpa: Float): ProcessedFrame {
        val accMag = sqrt(frame.ax * frame.ax + frame.ay * frame.ay + frame.az * frame.az)
        val linearAccMag = abs(accMag - GRAVITY_MS2)
        val gyroMag = sqrt(frame.gx * frame.gx + frame.gy * frame.gy + frame.gz * frame.gz)
        val rawDeltaH = BarometerMath.relativeAltitudeMeters(frame.pressureHpa, basePressureHpa)

        val alpha = config.pressureEmaAlpha.coerceIn(0.01f, 1.0f)
        val prevSmooth = smoothedDeltaH
        val currentSmooth = if (prevSmooth == null) {
            rawDeltaH
        } else {
            alpha * rawDeltaH + (1f - alpha) * prevSmooth
        }

        val dtSec = prevTimestampMs?.let { (frame.timestampMs - it) / 1000f } ?: 0f
        val verticalVelocity = if (prevSmooth != null && dtSec > 0.001f) {
            (currentSmooth - prevSmooth) / dtSec
        } else {
            0f
        }

        prevSmoothedDeltaH = prevSmooth
        smoothedDeltaH = currentSmooth
        prevTimestampMs = frame.timestampMs

        return ProcessedFrame(
            frame = frame,
            accMag = accMag,
            linearAccMag = linearAccMag,
            gyroMag = gyroMag,
            rawDeltaHM = rawDeltaH,
            smoothedDeltaHM = currentSmooth,
            verticalVelocityMs = verticalVelocity
        )
    }

    companion object {
        const val GRAVITY_MS2 = 9.81f
    }
}
