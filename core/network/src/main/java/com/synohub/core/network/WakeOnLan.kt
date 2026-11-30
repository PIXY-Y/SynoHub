package com.synohub.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.UnknownHostException

object WakeOnLan {
    fun canonicalMac(input: String): String? {
        val raw = input.trim()
        val pairs = when { ':' in raw -> raw.split(':'); '-' in raw -> raw.split('-'); else -> raw.chunked(2) }
        if (pairs.size != 6 || pairs.any { it.length != 2 || !it.all { ch -> ch in "0123456789abcdefABCDEF" } }) return null
        if (pairs.all { it == "00" } || (pairs.first().toInt(16) and 1) != 0) return null
        return pairs.joinToString(":").uppercase()
    }

    internal fun magicPacket(mac: String): ByteArray {
        val bytes = requireNotNull(canonicalMac(mac)).split(':').map { it.toInt(16).toByte() }
        return ByteArray(102) { i -> if (i < 6) 0xff.toByte() else bytes[(i - 6) % 6] }
    }

    internal fun broadcastFor(local: Inet4Address, prefix: Int, nas: Inet4Address): Inet4Address? {
        if (prefix !in 1..30 || nas.isLoopbackAddress || nas.isMulticastAddress) return null
        fun Inet4Address.bits() = address.fold(0) { value, octet -> (value shl 8) or (octet.toInt() and 255) }
        val mask = -1 shl (32 - prefix)
        val subnet = local.bits() and mask
        val target = nas.bits()
        val broadcast = subnet or mask.inv()
        if (target and mask != subnet || target == subnet || target == broadcast) return null
        return InetAddress.getByAddress(ByteArray(4) { (broadcast ushr (24 - it * 8)).toByte() }) as Inet4Address
    }

    internal fun sendPacket(socket: DatagramSocket, mac: String, address: InetAddress, port: Int) {
        val payload = magicPacket(mac)
        socket.send(DatagramPacket(payload, payload.size, address, port))
    }

    /** Send only on a physical interface sharing an IPv4 subnet with the configured NAS. */
    @Suppress("DEPRECATION")
    suspend fun send(context: Context, lanHost: String, mac: String): Boolean = withContext(Dispatchers.IO) {
        if (lanHost.isBlank()) return@withContext false
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return@withContext false
        for (network in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(network) ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ||
                !(caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))) continue
            val localAddresses = cm.getLinkProperties(network)?.linkAddresses.orEmpty()
            val targets = try { network.getAllByName(lanHost.trim()).filterIsInstance<Inet4Address>() }
                catch (_: UnknownHostException) { continue }
            for (address in localAddresses) {
                val local = address.address as? Inet4Address ?: continue
                val dest = targets.firstNotNullOfOrNull { broadcastFor(local, address.prefixLength, it) } ?: continue
                DatagramSocket(null).use { socket ->
                    network.bindSocket(socket)
                    socket.bind(InetSocketAddress(local, 0))
                    socket.broadcast = true
                    sendPacket(socket, mac, dest, 9)
                }
                return@withContext true
            }
        }
        false
    }
}
