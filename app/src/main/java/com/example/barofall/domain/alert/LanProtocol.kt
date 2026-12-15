package com.example.barofall.domain.alert

import com.example.barofall.domain.model.LanMessage
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Shared protocol helpers for LAN JSON-line TCP communication and safety validation.
 */
object LanProtocol {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        classDiscriminator = "type"
    }

    private val ipv4Regex = Regex(
        "^((25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)$"
    )

    private val blockedEmergencyNumbers = setOf("119", "112", "110", "911", "999", "000")

    fun encodeLine(message: LanMessage): String {
        return json.encodeToString(LanMessage.serializer(), message)
    }

    fun decodeLine(line: String): LanMessage? {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return null
        return runCatching {
            json.decodeFromString(LanMessage.serializer(), trimmed)
        }.getOrNull()
    }

    fun isValidIpv4(ip: String): Boolean {
        return ipv4Regex.matches(ip.trim())
    }

    fun isValidPort(port: Int): Boolean {
        return port in 1024..65535
    }

    /**
     * Guardrail: never allow dialing public medical/emergency dispatch numbers (e.g., 119 / 112).
     */
    fun isBlockedEmergencyNumber(rawPhone: String): Boolean {
        val digits = rawPhone.filter { it.isDigit() }
        return digits in blockedEmergencyNumbers
    }
}
