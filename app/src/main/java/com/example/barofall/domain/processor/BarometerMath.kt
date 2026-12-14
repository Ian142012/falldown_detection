package com.example.barofall.domain.processor

import kotlin.math.pow

/**
 * Pure-Kotlin barometric altitude conversion and ground reference estimation.
 */
object BarometerMath {
    private const val HYPSOMETRIC_SCALE_M = 44330.0
    private const val BAROMETRIC_EXPONENT = 1.0 / 5.255

    /**
     * Converts current pressure [pressureHpa] relative to ground reference [basePressureHpa]
     * into relative altitude change in meters.
     */
    fun relativeAltitudeMeters(pressureHpa: Float, basePressureHpa: Float): Float {
        if (pressureHpa <= 0f || basePressureHpa <= 0f) return 0f
        val ratio = pressureHpa.toDouble() / basePressureHpa.toDouble()
        val deltaH = HYPSOMETRIC_SCALE_M * (1.0 - ratio.pow(BAROMETRIC_EXPONENT))
        return deltaH.toFloat()
    }

    /**
     * Computes a trimmed mean of barometric samples to reject transient outliers during calibration.
     */
    fun computeGroundReference(samples: List<Float>, trimRatio: Float = 0.1f): Float? {
        val valid = samples.filter { it.isFinite() && it > 0f }.sorted()
        if (valid.isEmpty()) return null
        val trimCount = (valid.size * trimRatio).toInt().coerceIn(0, (valid.size - 1) / 2)
        val trimmed = valid.subList(trimCount, valid.size - trimCount)
        return (trimmed.sum() / trimmed.size).toFloat()
    }
}
