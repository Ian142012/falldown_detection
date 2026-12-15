package com.example.barofall.data.network

import com.example.barofall.domain.alert.LanProtocol
import com.example.barofall.domain.model.LanMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket

sealed interface PingResult {
    data class Success(val receiverName: String, val rttMs: Long) : PingResult
    data class Failure(val reason: String) : PingResult
}

sealed interface AlertSendResult {
    data class AckReceived(val receiverName: String, val rttMs: Long, val attempts: Int) : AlertSendResult
    data class Failed(val reason: String, val attempts: Int) : AlertSendResult
}

/**
 * Sends JSON-line TCP messages ([LanMessage.Ping], [LanMessage.FallAlert]) to a bound caregiver IP/port.
 */
class LanAlertSender {

    suspend fun sendPing(
        targetIp: String,
        port: Int,
        senderName: String,
        timeoutMs: Int = DEFAULT_TIMEOUT_MS
    ): PingResult = withContext(Dispatchers.IO) {
        val cleanIp = targetIp.trim()
        if (!LanProtocol.isValidIpv4(cleanIp)) {
            return@withContext PingResult.Failure("IPv4 格式無效")
        }
        if (!LanProtocol.isValidPort(port)) {
            return@withContext PingResult.Failure("Port 必須介於 1024–65535")
        }

        val startMs = System.currentTimeMillis()
        val ping = LanMessage.Ping(
            senderName = senderName.ifBlank { "UserPhone" },
            timestampMs = startMs
        )
        when (val result = sendSingleMessage(cleanIp, port, ping, timeoutMs)) {
            is SingleSendOutcome.Ack -> PingResult.Success(
                receiverName = result.ack.receiverName,
                rttMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            )
            is SingleSendOutcome.Error -> PingResult.Failure(result.message)
        }
    }

    suspend fun sendFallAlert(
        targetIp: String,
        port: Int,
        alert: LanMessage.FallAlert,
        maxRetries: Int = DEFAULT_MAX_RETRIES,
        timeoutMs: Int = DEFAULT_TIMEOUT_MS,
        retryDelayMs: Long = 350L
    ): AlertSendResult = withContext(Dispatchers.IO) {
        val cleanIp = targetIp.trim()
        if (!LanProtocol.isValidIpv4(cleanIp)) {
            return@withContext AlertSendResult.Failed("未設定有效的目標 IPv4", 0)
        }
        if (!LanProtocol.isValidPort(port)) {
            return@withContext AlertSendResult.Failed("通訊埠 Port 格式無效", 0)
        }

        var lastError = "未知錯誤"
        val attempts = maxRetries.coerceAtLeast(1)
        for (attempt in 1..attempts) {
            val startMs = System.currentTimeMillis()
            when (val outcome = sendSingleMessage(cleanIp, port, alert, timeoutMs)) {
                is SingleSendOutcome.Ack -> {
                    val rtt = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                    return@withContext AlertSendResult.AckReceived(
                        receiverName = outcome.ack.receiverName,
                        rttMs = rtt,
                        attempts = attempt
                    )
                }
                is SingleSendOutcome.Error -> {
                    lastError = outcome.message
                    if (attempt < attempts) {
                        delay(retryDelayMs)
                    }
                }
            }
        }
        AlertSendResult.Failed(lastError, attempts)
    }

    private sealed interface SingleSendOutcome {
        data class Ack(val ack: LanMessage.Ack) : SingleSendOutcome
        data class Error(val message: String) : SingleSendOutcome
    }

    private fun sendSingleMessage(
        ip: String,
        port: Int,
        message: LanMessage,
        timeoutMs: Int
    ): SingleSendOutcome {
        return runCatching {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(ip, port), timeoutMs)
                socket.soTimeout = timeoutMs

                val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))

                writer.write(LanProtocol.encodeLine(message))
                writer.write("\n")
                writer.flush()

                val responseLine = reader.readLine()
                    ?: return@use SingleSendOutcome.Error("對方未回傳確認 (EOF)")

                val decoded = LanProtocol.decodeLine(responseLine)
                if (decoded is LanMessage.Ack) {
                    SingleSendOutcome.Ack(decoded)
                } else {
                    SingleSendOutcome.Error("收到非預期的回應格式")
                }
            }
        }.getOrElse { ex ->
            SingleSendOutcome.Error(ex.message ?: ex.javaClass.simpleName)
        }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 3000
        const val DEFAULT_MAX_RETRIES = 3
    }
}
