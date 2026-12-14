package com.example.barofall.domain.model

/**
 * Availability of required physical sensors on the current device.
 */
data class HardwareCapabilities(
    val hasAccelerometer: Boolean,
    val hasGyroscope: Boolean,
    val hasBarometer: Boolean
) {
    val hasAllRequiredSensors: Boolean
        get() = hasAccelerometer && hasGyroscope && hasBarometer
}
