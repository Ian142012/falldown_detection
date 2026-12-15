package com.example.barofall.domain.processor

import kotlin.math.abs
import kotlin.math.sqrt

data class WindowFeatures(
    val accMean: Float,
    val accStd: Float,
    val accMax: Float,
    val accMin: Float,
    val accSma: Float,
    val accZeroCrossingRate: Float,
    val gyroMean: Float,
    val gyroMax: Float,
    val integratedAngularDispRad: Float,
    val deltaHStart: Float,
    val deltaHEnd: Float,
    val deltaHWindow: Float,
    val deltaHMax: Float,
    val deltaHMin: Float,
    val minVerticalVelocityMs: Float,
    val maxVerticalVelocityMs: Float,
    val postPeakAccStd: Float,
    val durationSec: Float
) {
    fun toFeatureVector(): FloatArray = floatArrayOf(
        accMean,
        accStd,
        accMax,
        accMin,
        accSma,
        accZeroCrossingRate,
        gyroMean,
        gyroMax,
        integratedAngularDispRad,
        deltaHWindow,
        deltaHEnd,
        minVerticalVelocityMs,
        maxVerticalVelocityMs
    )
}

object FeatureExtractor {

    fun extract(window: List<ProcessedFrame>): WindowFeatures {
        require(window.isNotEmpty()) { "Window must not be empty" }

        val n = window.size
        var accSum = 0.0
        var accMax = Float.NEGATIVE_INFINITY
        var accMin = Float.POSITIVE_INFINITY
        var accSmaSum = 0.0
        var gyroSum = 0.0
        var gyroMax = 0f
        var angularDisp = 0.0
        var zeroCrossings = 0

        var peakIndex = 0
        for (i in 0 until n) {
            val f = window[i]
            accSum += f.accMag
            if (f.accMag > accMax) {
                accMax = f.accMag
                peakIndex = i
            }
            if (f.accMag < accMin) accMin = f.accMag
            accSmaSum += f.linearAccMag

            gyroSum += f.gyroMag
            if (f.gyroMag > gyroMax) gyroMax = f.gyroMag

            if (i > 0) {
                val prev = window[i - 1]
                val dt = ((f.frame.timestampMs - prev.frame.timestampMs).coerceAtLeast(1L)) / 1000.0
                angularDisp += 0.5 * (f.gyroMag + prev.gyroMag) * dt

                val prevCentered = prev.accMag - SignalPreprocessor.GRAVITY_MS2
                val currCentered = f.accMag - SignalPreprocessor.GRAVITY_MS2
                if ((prevCentered >= 0f && currCentered < 0f) || (prevCentered < 0f && currCentered >= 0f)) {
                    zeroCrossings++
                }
            }
        }

        val accMean = (accSum / n).toFloat()
        var accVarSum = 0.0
        for (f in window) {
            val diff = f.accMag - accMean
            accVarSum += diff * diff
        }
        val accStd = sqrt(accVarSum / n).toFloat()

        val durationSec = ((window.last().frame.timestampMs - window.first().frame.timestampMs)
            .coerceAtLeast(1L)) / 1000f

        // Barometer altitude features (use first/last 15% averages to reduce single-sample jitter)
        val edgeCount = (n / 6).coerceIn(1, 10)
        val deltaHStart = window.take(edgeCount).map { it.smoothedDeltaHM }.average().toFloat()
        val deltaHEnd = window.takeLast(edgeCount).map { it.smoothedDeltaHM }.average().toFloat()
        val deltaHWindow = deltaHEnd - deltaHStart

        var deltaHMax = Float.NEGATIVE_INFINITY
        var deltaHMin = Float.POSITIVE_INFINITY
        var minVz = Float.POSITIVE_INFINITY
        var maxVz = Float.NEGATIVE_INFINITY
        for (f in window) {
            if (f.smoothedDeltaHM > deltaHMax) deltaHMax = f.smoothedDeltaHM
            if (f.smoothedDeltaHM < deltaHMin) deltaHMin = f.smoothedDeltaHM
            if (f.verticalVelocityMs < minVz) minVz = f.verticalVelocityMs
            if (f.verticalVelocityMs > maxVz) maxVz = f.verticalVelocityMs
        }

        // Post-impact stillness: std of accMag after the impact peak (if enough tail frames exist)
        val tailStart = (peakIndex + 10).coerceAtMost(n - 1)
        val tail = window.subList(tailStart, n)
        val postPeakAccStd = if (tail.size >= 10) {
            val tailMean = tail.map { it.accMag.toDouble() }.average()
            val tailVar = tail.map { val d = it.accMag - tailMean; d * d }.average()
            sqrt(tailVar).toFloat()
        } else {
            accStd
        }

        return WindowFeatures(
            accMean = accMean,
            accStd = accStd,
            accMax = accMax,
            accMin = accMin,
            accSma = (accSmaSum / n).toFloat(),
            accZeroCrossingRate = zeroCrossings / durationSec,
            gyroMean = (gyroSum / n).toFloat(),
            gyroMax = gyroMax,
            integratedAngularDispRad = angularDisp.toFloat(),
            deltaHStart = deltaHStart,
            deltaHEnd = deltaHEnd,
            deltaHWindow = deltaHWindow,
            deltaHMax = deltaHMax,
            deltaHMin = deltaHMin,
            minVerticalVelocityMs = if (minVz.isFinite()) minVz else 0f,
            maxVerticalVelocityMs = if (maxVz.isFinite()) maxVz else 0f,
            postPeakAccStd = postPeakAccStd,
            durationSec = durationSec
        )
    }
}
