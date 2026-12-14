package com.example.barofall.domain.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * JSON-line messages exchanged over TCP on the local subnet (default port 8899).
 */
@Serializable
sealed interface LanMessage {
    val timestampMs: Long

    @Serializable
    @SerialName("PING")
    data class Ping(
        val senderName: String,
        override val timestampMs: Long
    ) : LanMessage

    @Serializable
    @SerialName("FALL_ALERT")
    data class FallAlert(
        val senderName: String,
        val posture: String = PostureState.FALL_DETECTED.name,
        val relativeAltitudeM: Float,
        val confidence: Float,
        override val timestampMs: Long
    ) : LanMessage

    @Serializable
    @SerialName("ACK")
    data class Ack(
        val refType: String,
        val receiverName: String,
        override val timestampMs: Long
    ) : LanMessage

    companion object {
        const val DEFAULT_PORT = 8899
    }
}
