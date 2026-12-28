package com.mastercompanion.data.pc

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import timber.log.Timber

/** Private IPv4 networks this phone is directly attached to. Mobile data and VPN interfaces are skipped. */
data class LocalNet(val address: Inet4Address, val broadcast: InetAddress, val prefix: Int)

fun localNetworks(): List<LocalNet> = runCatching {
    NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback && !it.isPointToPoint && !it.name.startsWith("rmnet") }
        .flatMap { it.interfaceAddresses }
        .mapNotNull { a ->
            val ip = a.address as? Inet4Address ?: return@mapNotNull null
            val broadcast = a.broadcast ?: return@mapNotNull null
            if (ip.isSiteLocalAddress) LocalNet(ip, broadcast, a.networkPrefixLength.toInt()) else null
        }
}.getOrDefault(emptyList())

@Singleton
class WolSender @Inject constructor() {
    /** Broadcasts the magic packet on every attached LAN. False if there is no LAN or nothing could be sent. */
    suspend fun send(mac: String): Boolean = withContext(Dispatchers.IO) {
        val payload = magicPacket(mac) ?: return@withContext false
        val networks = localNetworks()
        if (networks.isEmpty()) return@withContext false
        val anywhere = InetAddress.getByAddress(byteArrayOf(-1, -1, -1, -1))
        var sent = 0
        for (net in networks) {
            // Bind to the LAN address so the packet leaves through Wi-Fi/Ethernet, never mobile data.
            runCatching {
                DatagramSocket(0, net.address).use { socket ->
                    socket.broadcast = true
                    repeat(3) {
                        for (target in listOf(net.broadcast, anywhere)) for (port in intArrayOf(9, 7)) {
                            runCatching { socket.send(DatagramPacket(payload, payload.size, target, port)) }
                                .onSuccess { sent++ }
                        }
                        delay(80)
                    }
                }
            }.onFailure { Timber.w(it, "Wake packet failed on ${net.address}") }
        }
        sent > 0
    }

    companion object {
        /** Accepts AA:BB:..., AA-BB-... and AABB...; returns it as AA:BB:CC:DD:EE:FF or null. */
        fun normalizeMac(input: String): String? {
            val hex = input.filterNot { it in ":-. " }.uppercase()
            if (hex.length != 12 || hex.any { it !in '0'..'9' && it !in 'A'..'F' }) return null
            if (hex.all { it == '0' } || hex.all { it == 'F' }) return null
            return hex.chunked(2).joinToString(":")
        }

        fun magicPacket(mac: String): ByteArray? {
            val bytes = normalizeMac(mac)?.split(":")?.map { it.toInt(16).toByte() }?.toByteArray() ?: return null
            return ByteArray(6) { -1 } + ByteArray(96) { bytes[it % 6] }
        }
    }
}
