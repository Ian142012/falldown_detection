package com.example.barofall.domain.processor

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BarometerMathTest {

    @Test
    fun `relativeAltitudeMeters returns zero when pressure equals base`() {
        val deltaH = BarometerMath.relativeAltitudeMeters(1013.25f, 1013.25f)
        assertEquals(0f, deltaH, 1e-4f)
    }

    @Test
    fun `relativeAltitudeMeters increases by roughly 1m for 0_12 hPa drop`() {
        val deltaH = BarometerMath.relativeAltitudeMeters(1013.13f, 1013.25f)
        assertTrue(deltaH in 0.90f..1.10f, "Expected ~1.0m, got $deltaH")
    }

    @Test
    fun `relativeAltitudeMeters returns zero on non-positive inputs`() {
        assertEquals(0f, BarometerMath.relativeAltitudeMeters(0f, 1013.25f))
        assertEquals(0f, BarometerMath.relativeAltitudeMeters(1013.25f, -5f))
    }

    @Test
    fun `computeGroundReference rejects outliers via trimmed mean`() {
        val samples = listOf(
            990.0f, // low outlier
            1013.20f, 1013.22f, 1013.24f, 1013.25f,
            1013.26f, 1013.25f, 1013.23f, 1013.21f,
            1040.0f // high outlier
        )
        val result = BarometerMath.computeGroundReference(samples, trimRatio = 0.1f)
        assertEquals(1013.2325f, result!!, 0.01f)
    }

    @Test
    fun `computeGroundReference returns null for empty or invalid samples`() {
        assertNull(BarometerMath.computeGroundReference(emptyList()))
        assertNull(BarometerMath.computeGroundReference(listOf(Float.NaN, -1f)))
    }
}
