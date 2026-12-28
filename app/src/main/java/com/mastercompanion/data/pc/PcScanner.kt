package com.mastercompanion.data.pc

import java.net.ConnectException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class FoundPc(val name: String, val ip: String, val mac: String)

/** Finds Windows PCs (name, IP and MAC) with NetBIOS queries, and tells whether one is up. */
@Singleton
class PcScanner @Inject constructor() {

    /** Asks the whole /24 at once from one socket: takes about 3 seconds instead of 254 timeouts. */
    fun scan(): Flow<FoundPc> = channelFlow {
        val net = localNetworks().firstOrNull() ?: return@channelFlow
        val own = net.address.address
        val seen = mutableSetOf<String>()
        DatagramSocket(0, net.address).use { socket ->
            socket.soTimeout = 300
            val sender = launch {
                repeat(2) {
                    for (last in 1..254) {
                        val target = InetAddress.getByAddress(byteArrayOf(own[0], own[1], own[2], last.toByte()))
                        runCatching { socket.send(DatagramPacket(QUERY, QUERY.size, target, 137)) }
                        if (last % 16 == 0) delay(20)
                    }
                    delay(400)
                }
            }
            val buffer = ByteArray(1024)
            var quiet = 0
            while (quiet < 5) {
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                    val ip = packet.address.hostAddress ?: continue
                    parseReply(buffer.copyOf(packet.length))?.let { (name, mac) ->
                        if (seen.add(mac)) send(FoundPc(name.ifBlank { ip }, ip, mac))
                    }
                } catch (_: SocketTimeoutException) {
                    if (sender.isCompleted) quiet++
                }
            }
        }
    }.flowOn(Dispatchers.IO)

    /** A refused connection also proves the machine is running; only silence means it is off. */
    suspend fun isUp(ip: String): Boolean = withContext(Dispatchers.IO) {
        ip.isNotBlank() && intArrayOf(445, 135, 3389, 22).any { port ->
            try {
                Socket().use { it.connect(InetSocketAddress(ip, port), 600) }
                true
            } catch (e: ConnectException) {
                "refused" in e.message.orEmpty().lowercase()
            } catch (_: Exception) {
                false
            }
        }
    }

    companion object {
        /** RFC 1002 node status request for the wildcard name "*". */
        val QUERY: ByteArray = byteArrayOf(0x13, 0x37, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0x20) +
            ("CK" + "A".repeat(30)).toByteArray() + byteArrayOf(0, 0, 0x21, 0, 1)

        /** Returns computer name and MAC. */
        fun parseReply(data: ByteArray): Pair<String, String>? {
            val count = data.getOrNull(56)?.toInt()?.and(0xFF) ?: return null
            val macAt = 57 + count * 18
            if (count == 0 || macAt + 6 > data.size) return null
            val name = (0 until count).firstNotNullOfOrNull { i ->
                val at = 57 + i * 18
                val group = data[at + 16].toInt() and 0x80 != 0
                if (data[at + 15].toInt() == 0 && !group) String(data, at, 15, Charsets.US_ASCII).trim() else null
            }.orEmpty()
            val mac = data.copyOfRange(macAt, macAt + 6).joinToString(":") { "%02X".format(it) }
            return WolSender.normalizeMac(mac)?.let { name to it }
        }
    }
}
