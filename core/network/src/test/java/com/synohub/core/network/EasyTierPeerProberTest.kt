package com.synohub.core.network

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket

class EasyTierPeerProberTest {

    @Test
    fun `parses valid schemes and default ports accurately`() {
        assertEquals(
            EasyTierPeerProber.ParsedPeerEndpoint("tcp", "easytier.weiai.org.cn", 11010),
            EasyTierPeerProber.parseEndpoint("tcp://easytier.weiai.org.cn")
        )
        assertEquals(
            EasyTierPeerProber.ParsedPeerEndpoint("wss", "et.chinokou.cn", 443),
            EasyTierPeerProber.parseEndpoint("wss://et.chinokou.cn")
        )
        assertEquals(
            EasyTierPeerProber.ParsedPeerEndpoint("wss", "et.chinokou.cn", 8443),
            EasyTierPeerProber.parseEndpoint("wss://et.chinokou.cn:8443")
        )
        assertNull(EasyTierPeerProber.parseEndpoint("http://example.com"))
        assertNull(EasyTierPeerProber.parseEndpoint("not-a-uri"))
    }

    @Test
    fun `measures loopback tcp server and reports closed port failure`() = runBlocking {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { listener ->
            val openUri = "tcp://127.0.0.1:${listener.localPort}"
            val ok = EasyTierPeerProber.probePeer(openUri, timeoutMs = 1500)
            assertTrue("Expected reachable loopback peer: $ok", ok.reachable)
            assertNotNull(ok.latencyMs)
        }
        val bad = EasyTierPeerProber.probePeer("http://127.0.0.1:11010", timeoutMs = 1000)
        assertFalse(bad.reachable)
        assertNotNull(bad.error)
    }
}
