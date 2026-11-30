package com.synohub.core.network

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import org.junit.Assert.*
import org.junit.Test

class WakeOnLanTest {
    private fun ipv4(s: String) = InetAddress.getByAddress(s.split('.').map { it.toInt().toByte() }.toByteArray()) as Inet4Address

    @Test fun directedBroadcastOnlyForTheNasSubnet() {
        val local = ipv4("192.0.2.34")
        assertEquals("192.0.2.63", WakeOnLan.broadcastFor(local, 27, ipv4("192.0.2.39"))?.hostAddress)
        assertNull(WakeOnLan.broadcastFor(local, 27, ipv4("192.0.2.77")))
        assertNull(WakeOnLan.broadcastFor(local, 27, ipv4("192.0.2.32")))
        assertNull(WakeOnLan.broadcastFor(local, 27, ipv4("192.0.2.63")))
        assertNull(WakeOnLan.broadcastFor(local, 31, ipv4("192.0.2.35")))
    }

    @Test fun onlyAPhysicalUnicastMacIsAccepted() {
        assertEquals("02:10:A0:BB:CC:DD", WakeOnLan.canonicalMac("02-10-a0-bb-cc-dd"))
        assertEquals("02:10:A0:BB:CC:DD", WakeOnLan.canonicalMac("0210a0bbccdd"))
        listOf("00:00:00:00:00:00", "ff:ff:ff:ff:ff:ff", "01:00:5e:00:00:01", "bad:mac", "0::2:ff:00:00")
            .forEach { assertNull(WakeOnLan.canonicalMac(it)) }
    }

    @Test fun sendsExactlyOneStandardMagicPacketToLoopbackFixture() {
        val loopback = ipv4("127.0.0.1")
        DatagramSocket(0, loopback).use { reader ->
            reader.soTimeout = 1500
            DatagramSocket(0, loopback).use { writer ->
                WakeOnLan.sendPacket(writer, "02:10:20:30:40:50", loopback, reader.localPort)
            }
            val packet = DatagramPacket(ByteArray(128), 128)
            reader.receive(packet)
            val mac = byteArrayOf(2, 16, 32, 48, 64, 80)
            assertEquals(102, packet.length)
            assertArrayEquals(ByteArray(6) { -1 }, packet.data.copyOfRange(0, 6))
            repeat(16) { n -> assertArrayEquals(mac, packet.data.copyOfRange(6 + n * 6, 12 + n * 6)) }
        }
    }
}
