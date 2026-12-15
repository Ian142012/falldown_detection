package com.example.barofall.data.network

import com.example.barofall.domain.alert.LanProtocol
import com.example.barofall.domain.model.LanMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

data class ReceiverStatus(
    val isListening: Boolean = false,
    val port: Int = LanMessage.DEFAULT_PORT,
    val error: String? = null
)

data class IncomingFallAlert(
    val alert: LanMessage.FallAlert,
    val senderIp: String,
    val receivedAtMs: Long
)

/**
 * Caregiver-side TCP JSON-line server that listens for [LanMessage.Ping] and [LanMessage.FallAlert],
 * immediately replying with [LanMessage.Ack].
 */
class LanAlertReceiver(
    private val scope: CoroutineScope
) {
    private val _status = MutableStateFlow(ReceiverStatus())
    val status: StateFlow<ReceiverStatus> = _status.asStateFlow()

    private val _incomingAlerts = MutableSharedFlow<IncomingFallAlert>(extraBufferCapacity = 8)
    val incomingAlerts: SharedFlow<IncomingFallAlert> = _incomingAlerts.asSharedFlow()

    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null

    fun start(port: Int, receiverNameProvider: () -> String) {
        if (!LanProtocol.isValidPort(port)) {
            _status.update { it.copy(isListening = false, error = "Port 必須介於 1024–65535") }
            return
        }
        if (_status.value.isListening && _status.value.port == port) return

        stop()
        acceptJob = scope.launch(Dispatchers.IO) {
            try {
                val server = ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(port))
                }
                serverSocket = server
                _status.value = ReceiverStatus(isListening = true, port = port, error = null)

                while (isActive && !server.isClosed) {
                    val client = runCatching { server.accept() }.getOrNull() ?: break
                    launch(Dispatchers.IO) {
                        handleClient(client, receiverNameProvider)
                    }
                }
            } catch (ex: Exception) {
                if (isActive) {
                    _status.value = ReceiverStatus(
                        isListening = false,
                        port = port,
                        error = ex.message ?: "TCP 監聽啟動失敗"
                    )
                }
            }
        }
    }

    fun stop() {
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        _status.update { it.copy(isListening = false) }
    }

    private fun handleClient(client: Socket, receiverNameProvider: () -> String) {
        runCatching {
            client.use { socket ->
                socket.soTimeout = CLIENT_TIMEOUT_MS
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))

                val line = reader.readLine() ?: return
                val message = LanProtocol.decodeLine(line) ?: return
                val receiverName = receiverNameProvider().ifBlank { "CaregiverPhone" }

                when (message) {
                    is LanMessage.Ping -> {
                        val ack = LanMessage.Ack(
                            refType = "PING",
                            receiverName = receiverName,
                            timestampMs = System.currentTimeMillis()
                        )
                        writer.write(LanProtocol.encodeLine(ack))
                        writer.write("\n")
                        writer.flush()
                    }
                    is LanMessage.FallAlert -> {
                        val ack = LanMessage.Ack(
                            refType = "FALL_ALERT",
                            receiverName = receiverName,
                            timestampMs = System.currentTimeMillis()
                        )
                        writer.write(LanProtocol.encodeLine(ack))
                        writer.write("\n")
                        writer.flush()

                        val senderIp = socket.inetAddress?.hostAddress ?: "unknown"
                        _incomingAlerts.tryEmit(
                            IncomingFallAlert(
                                alert = message,
                                senderIp = senderIp,
                                receivedAtMs = System.currentTimeMillis()
                            )
                        )
                    }
                    is LanMessage.Ack -> Unit
                }
            }
        }
    }

    companion object {
        private const val CLIENT_TIMEOUT_MS = 3000
    }
}
