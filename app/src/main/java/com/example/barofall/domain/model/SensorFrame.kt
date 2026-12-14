package com.example.barofall.domain.model

/**
 * Time-aligned multi-sensor frame produced by hardware or CSV replay sources.
 *
 * @property timestampMs Relative or monotonic timestamp in milliseconds.
 * @property ax Accelerometer X in m/s^2 (including gravity).
 * @property ay Accelerometer Y in m/s^2 (including gravity).
 * @property az Accelerometer Z in m/s^2 (including gravity).
 * @property gx Gyroscope X in rad/s.
 * @property gy Gyroscope Y in rad/s.
 * @property gz Gyroscope Z in rad/s.
 * @property pressureHpa Barometric pressure in hPa.
 */
data class SensorFrame(
    val timestampMs: Long,
    val ax: Float,
    val ay: Float,
    val az: Float,
    val gx: Float,
    val gy: Float,
    val gz: Float,
    val pressureHpa: Float
)
