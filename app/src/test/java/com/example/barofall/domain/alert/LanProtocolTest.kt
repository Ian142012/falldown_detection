package com.example.barofall.domain.alert

import com.example.barofall.domain.model.LanMessage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LanProtocolTest {

    @Test
    fun `json encode and decode round trip preserves type discriminator`() {
        val ping = LanMessage.Ping(senderName = "UserPhone", timestampMs = 1734000000000L)
        val pingJson = LanProtocol.encodeLine(ping)
        assertTrue(pingJson.contains("\"type\":\"PING\""))
        assertEquals(ping, LanProtocol.decodeLine(pingJson))

        val alert = LanMessage.FallAlert(
            senderName = "UserPhone",
            posture = "FALL_DETECTED",
            relativeAltitudeM = 0.12f,
            confidence = 0.91f,
            timestampMs = 1734000005000L
        )
        val alertJson = LanProtocol.encodeLine(alert)
        assertTrue(alertJson.contains("\"type\":\"FALL_ALERT\""))
        assertEquals(alert, LanProtocol.decodeLine(alertJson))

        val ack = LanMessage.Ack(
            refType = "FALL_ALERT",
            receiverName = "CaregiverPhone",
            timestampMs = 1734000005120L
        )
        val ackJson = LanProtocol.encodeLine(ack)
        assertTrue(ackJson.contains("\"type\":\"ACK\""))
        assertEquals(ack, LanProtocol.decodeLine(ackJson))
    }

    @Test
    fun `ipv4 and port validation handles valid and invalid inputs`() {
        assertTrue(LanProtocol.isValidIpv4("192.168.1.105"))
        assertTrue(LanProtocol.isValidIpv4("10.0.0.1"))
        assertFalse(LanProtocol.isValidIpv4("999.168.1.1"))
        assertFalse(LanProtocol.isValidIpv4("192.168.1"))
        assertFalse(LanProtocol.isValidIpv4(""))

        assertTrue(LanProtocol.isValidPort(8899))
        assertTrue(LanProtocol.isValidPort(1024))
        assertTrue(LanProtocol.isValidPort(65535))
        assertFalse(LanProtocol.isValidPort(80))
        assertFalse(LanProtocol.isValidPort(70000))
    }

    @Test
    fun `blocked emergency numbers are rejected while caregiver numbers pass`() {
        assertTrue(LanProtocol.isBlockedEmergencyNumber("119"))
        assertTrue(LanProtocol.isBlockedEmergencyNumber("112"))
        assertTrue(LanProtocol.isBlockedEmergencyNumber("911"))
        assertTrue(LanProtocol.isBlockedEmergencyNumber("110"))
        assertFalse(LanProtocol.isBlockedEmergencyNumber("0912345678"))
        assertFalse(LanProtocol.isBlockedEmergencyNumber("+886-912-345-678"))
    }
}
