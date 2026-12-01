package com.castv.app.server

import java.net.Inet4Address
import java.net.NetworkInterface

object NetworkUtils {
    /** Best-guess LAN IPv4 address of this phone (Wi-Fi first, then hotspot, then anything private). */
    fun localIpAddress(): String? {
        val candidates = mutableListOf<Pair<String, String>>()
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return null
            for (iface in ifaces) {
                if (!iface.isUp || iface.isLoopback) continue
                for (addr in iface.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        candidates += iface.name to (addr.hostAddress ?: continue)
                    }
                }
            }
        }
        fun pick(prefix: String) = candidates.firstOrNull { it.first.startsWith(prefix) }?.second
        return pick("wlan") ?: pick("ap") ?: pick("swlan") ?: pick("eth")
            ?: candidates.firstOrNull { !it.first.startsWith("rmnet") }?.second
    }
}
