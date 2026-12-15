package com.example.barofall.data.network

import com.example.barofall.domain.model.LanMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.ServerSocket

class LanAlertLoopbackTest {

    private fun findFreePort(): Int = ServerSocket(0).use { it.localPort }

    @Test
    fun `ping and fall alert succeed over loopback tcp and return ack`() = runBlocking {
        val port = findFreePort()
        val serverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val receiver = LanAlertReceiver(serverScope)
        val sender = LanAlertSender()

        try {
            receiver.start(port) { "CaregiverPhone" }
            withTimeout(2000L) {
                while (!receiver.status.value.isListening) {
                    delay(20L)
                }
            }

            val pingResult = sender.sendPing("127.0.0.1", port, "UserPhone")
            assertTrue(pingResult is PingResult.Success)
            assertEquals("CaregiverPhone", (pingResult as PingResult.Success).receiverName)

            var receivedAlert: IncomingFallAlert? = null
            val collectJob = launch {
                receivedAlert = receiver.incomingAlerts.first()
            }

            val alert = LanMessage.FallAlert(
                senderName = "UserPhone",
                relativeAltitudeM = 0.09f,
                confidence = 0.94f,
                timestampMs = 1734000005000L
            )
            val sendResult = sender.sendFallAlert("127.0.0.1", port, alert, maxRetries = 2)
            assertTrue(sendResult is AlertSendResult.AckReceived)
            assertEquals("CaregiverPhone", (sendResult as AlertSendResult.AckReceived).receiverName)

            withTimeout(2000L) {
                collectJob.join()
            }
            assertEquals("UserPhone", receivedAlert?.alert?.senderName)
            assertEquals(0.09f, receivedAlert?.alert?.relativeAltitudeM ?: -1f, 1e-4f)
        } finally {
            receiver.stop()
            serverScope.cancel()
        }
    }

    @Test
    fun `sendFallAlert to closed port fails gracefully after retries`() = runBlocking {
        val unusedPort = findFreePort()
        val sender = LanAlertSender()
        val alert = LanMessage.FallAlert(
            senderName = "UserPhone",
            relativeAltitudeM = 0.10f,
            confidence = 0.90f,
            timestampMs = 1734000005000L
        )

        val result = sender.sendFallAlert(
            targetIp = "127.0.0.1",
            port = unusedPort,
            alert = alert,
            maxRetries = 2,
            timeoutMs = 300,
            retryDelayMs = 50L
        )
        assertTrue(result is AlertSendResult.Failed)
        assertEquals(2, (result as AlertSendResult.Failed).attempts)
    }
}
