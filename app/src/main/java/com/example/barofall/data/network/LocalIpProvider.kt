package com.example.barofall.data.network

import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Discovers the device's local subnet IPv4 address, prioritizing Wi-Fi (wlan0) or hotspot (ap*) interfaces.
 */
object LocalIpProvider {

    fun getLocalIpv4Address(): String? {
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { it.isUp && !it.isLoopback }

            val candidates = interfaces.flatMap { nif ->
                nif.inetAddresses.toList()
                    .filterIsInstance<Inet4Address>()
                    .filter { !it.isLoopbackAddress && !it.isLinkLocalAddress }
                    .map { addr -> nif.name.lowercase() to addr.hostAddress }
            }.filter { !it.second.isNullOrBlank() }

            val preferred = candidates.firstOrNull { (name, _) ->
                name.startsWith("wlan") || name.startsWith("ap")
            } ?: candidates.firstOrNull()

            preferred?.second
        }.getOrNull()
    }
}
