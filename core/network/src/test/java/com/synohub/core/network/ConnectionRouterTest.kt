package com.synohub.core.network

import android.net.NetworkCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import okhttp3.Dns
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

private class FakeTunnelEngine : TunnelEngine {
    override val isRunning = MutableStateFlow(false)
    override val logs = MutableStateFlow<List<String>>(emptyList())
    override val linkStatus = MutableStateFlow<EasyTierLinkStatus>(EasyTierLinkStatus.Idle)
    var startCount = 0
    var stopCount = 0
    var spawnedCount = 0
    val uplinkHandles = mutableListOf<Long?>()
    var denyDirectUplink = false

    override suspend fun start(config: EasyTierConfig) {
        startCount++
        if (!isRunning.value) spawnedCount++
        isRunning.value = true
    }

    override suspend fun start(config: EasyTierConfig, directNetworkHandle: Long?) {
        uplinkHandles += directNetworkHandle
        if (directNetworkHandle != null && denyDirectUplink) throw DirectUplinkDeniedException(13)
        start(config)
    }

    override suspend fun stop() {
        stopCount++
        isRunning.value = false
    }
}

class ConnectionRouterTest {

    private fun online() = MockResponse().setBody("""{"success":true,"data":{"SYNO.API.Auth":{}}}""")

    @Test
    fun `direct option only binds EasyTier and follows a changed uplink under the same VPN`() = runTest {
        MockWebServer().use { tunnel ->
            tunnel.start()
            val engine = FakeTunnelEngine()
            val router = ConnectionRouter(engine)
            val mobile = PhysicalUplink(21, EasyTierUplinkTransport.CELLULAR)
            val wifi = PhysicalUplink(34, EasyTierUplinkTransport.WIFI)
            val config = NetworkConfig(routePreference = RoutePreference.EASYTIER_ONLY,
                easyTier = EasyTierConfig(enabled = true, networkName = "fixture", nasVirtualIp = "10.0.0.2",
                    localForwardPort = tunnel.port))
            router.configure(config)
            router.onDefaultPath(99, 0, viaVpn = true, uplink = mobile)
            tunnel.enqueue(online())
            assertNull((router.refreshRoute() as ConnectionState.Connected).easyTierUplink)
            assertNull(router.onDefaultPath(99, 0, viaVpn = true, uplink = wifi)) // No restart while off.
            router.configure(config.copy(easyTier = config.easyTier.copy(directUplink = true)))
            tunnel.enqueue(online())
            assertEquals(EasyTierUplinkTransport.WIFI, (router.refreshRoute() as ConnectionState.Connected).easyTierUplink)
            tunnel.enqueue(online())
            router.onDefaultPath(99, 0, viaVpn = true, uplink = mobile)!!.join()
            assertEquals(EasyTierUplinkTransport.CELLULAR, (router.state.value as ConnectionState.Connected).easyTierUplink)
            assertEquals(listOf(null, 34L, 21L), engine.uplinkHandles)
            router.disconnect()
        }
    }

    @Test
    fun `when VPN denies the opt-in no further traffic is attempted and hint is provider neutral`() = runTest {
        MockWebServer().use { tunnel ->
            tunnel.start()
            val engine = FakeTunnelEngine().apply { denyDirectUplink = true }
            val router = ConnectionRouter(engine)
            router.configure(NetworkConfig(routePreference = RoutePreference.EASYTIER_ONLY,
                easyTier = EasyTierConfig(enabled = true, networkName = "fixture", nasVirtualIp = "10.0.0.2",
                    localForwardPort = tunnel.port, directUplink = true)))
            router.onDefaultPath(99, 0, viaVpn = true, uplink = PhysicalUplink(21, EasyTierUplinkTransport.CELLULAR))
            val error = router.refreshRoute() as ConnectionState.Error
            assertTrue(error.message.contains("VPN"))
            assertTrue(error.message.contains("com.synohub"))
            assertFalse(error.message.contains("FlClash"))
            assertEquals(listOf(21L), engine.uplinkHandles)
            assertEquals(0, tunnel.requestCount)
            router.disconnect()
        }
    }

    @Test
    fun `physical uplink choice uses an observed physical default or reported VPN transport`() {
        val wifi = PhysicalUplink(111, EasyTierUplinkTransport.WIFI)
        val mobile = PhysicalUplink(222, EasyTierUplinkTransport.CELLULAR)
        val all = listOf(mobile, wifi)
        assertEquals(wifi, selectPhysicalUplink(111, 0, all))
        assertEquals(mobile, selectPhysicalUplink(333, 1 shl NetworkCapabilities.TRANSPORT_CELLULAR, all))
        assertEquals(wifi, selectPhysicalUplink(333, 0, all))
        assertNull(selectPhysicalUplink(333, 0, emptyList()))
    }

    @Test
    fun `EasyTier loopback stays local while other hosts still use the system HTTP proxy`() = runTest {
        val loopback = InetAddress.getByName("127.0.0.1")
        MockWebServer().use { proxy ->
            MockWebServer().use { tunnel ->
                proxy.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse =
                        if (request.getHeader("Host") == "nas.fixture.invalid") MockResponse().setBody("proxy response")
                        else MockResponse().setResponseCode(502)
                }
                proxy.start(loopback, 0)
                tunnel.start(loopback, 0)
                val previous = ProxySelector.getDefault()
                val httpProxy = Proxy(Proxy.Type.HTTP, InetSocketAddress(loopback, proxy.port))
                ProxySelector.setDefault(object : ProxySelector() {
                    override fun select(uri: URI): List<Proxy> = listOf(httpProxy)
                    override fun connectFailed(uri: URI, sa: SocketAddress, ioe: IOException) = Unit
                })
                try {
                    val router = ConnectionRouter(FakeTunnelEngine(), easyTierPollTimeoutMs = 1_000L)
                    router.configure(NetworkConfig(
                        routePreference = RoutePreference.EASYTIER_ONLY,
                        easyTier = EasyTierConfig(enabled = true, networkName = "fixture", nasVirtualIp = "10.0.0.2",
                            localForwardPort = tunnel.port)
                    ))
                    tunnel.enqueue(online())
                    router.onDefaultPath(1L, 2, viaVpn = true)
                    assertEquals(RouteMode.EASYTIER, (router.refreshRoute() as ConnectionState.Connected).mode)
                    assertEquals(1, tunnel.requestCount)
                    assertEquals(0, proxy.requestCount)

                    val client = HttpClientFactory.create(trustSelfSigned = false).newBuilder()
                        .dns(object : Dns {
                            override fun lookup(hostname: String): List<InetAddress> =
                                throw UnknownHostException("The fixture has no direct external origin")
                        }).build()
                    client.newCall(Request.Builder().url("http://nas.fixture.invalid/probe").build()).execute().use {
                        assertEquals("proxy response", it.body?.string())
                    }
                    assertEquals(1, proxy.requestCount)
                    router.disconnect()
                } finally {
                    ProxySelector.setDefault(previous)
                }
            }
        }
    }

    @Test
    fun `EasyTier timeout while VPN is active ends probing with VPN-specific guidance`() = runTest {
        MockWebServer().use { tunnel ->
            tunnel.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    MockResponse().setResponseCode(503).setHeadersDelay(300, TimeUnit.MILLISECONDS)
            }
            tunnel.start(InetAddress.getByName("127.0.0.1"), 0)
            val router = ConnectionRouter(FakeTunnelEngine(), easyTierPollTimeoutMs = 150L)
            router.configure(NetworkConfig(
                routePreference = RoutePreference.EASYTIER_ONLY,
                easyTier = EasyTierConfig(enabled = true, networkName = "fixture", nasVirtualIp = "10.0.0.2",
                    localForwardPort = tunnel.port)
            ))
            router.onDefaultPath(1L, 2, viaVpn = true)
            val error = router.refreshRoute() as ConnectionState.Error
            assertEquals(error, router.state.value)
            assertTrue(error.message.contains("VPN", ignoreCase = true))
            assertFalse(error.message.contains("secret", ignoreCase = true))
            assertFalse(error.message.contains("network key", ignoreCase = true))
            assertFalse(error.message.contains("密钥"))
            router.disconnect()
        }
    }

    @Test
    fun `slow relay response is not subject to the LAN probe timeout`() = runTest {
        MockWebServer().use { lan ->
            MockWebServer().use { tunnel ->
                lan.start()
                tunnel.start()
                lan.enqueue(online().setHeadersDelay(350, java.util.concurrent.TimeUnit.MILLISECONDS))
                tunnel.enqueue(online().setHeadersDelay(350, java.util.concurrent.TimeUnit.MILLISECONDS))
                val router = ConnectionRouter(FakeTunnelEngine(), probeTimeoutMs = 100, easyTierPollTimeoutMs = 2000)
                router.configure(NetworkConfig(lanHost = "127.0.0.1", lanPort = lan.port,
                    easyTier = EasyTierConfig(enabled = true, networkName = "test", nasVirtualIp = "10.0.0.2",
                        localForwardPort = tunnel.port)))
                assertEquals(RouteMode.EASYTIER, (router.refreshRoute() as ConnectionState.Connected).mode)
                assertEquals(1, lan.requestCount)
                assertEquals(1, tunnel.requestCount)
            }
        }
    }

    @Test
    fun `wifi to mobile to wifi uses the new uplink and ignores late loss`() = runTest {
        MockWebServer().use { lan ->
            MockWebServer().use { tunnel ->
                lan.start()
                tunnel.start()
                val engine = FakeTunnelEngine()
                val router = ConnectionRouter(engine)
                router.configure(NetworkConfig(
                    lanHost = "127.0.0.1", lanPort = lan.port,
                    easyTier = EasyTierConfig(enabled = true, networkName = "test", nasVirtualIp = "10.0.0.2",
                        localForwardPort = tunnel.port)
                ))
                router.onDefaultPath(1L, 2) // Android's initial Wi-Fi notification, before login
                lan.enqueue(online())
                assertEquals(RouteMode.LAN, (router.refreshRoute() as ConnectionState.Connected).mode)

                lan.enqueue(MockResponse().setResponseCode(503))
                tunnel.enqueue(online())
                router.onDefaultPath(2L, 1)!!.join()
                assertEquals(RouteMode.EASYTIER, (router.state.value as ConnectionState.Connected).mode)
                assertNull(router.onDefaultLost(1L)) // obsolete Wi-Fi loss delivered after mobile became default
                assertNull(router.onDefaultPath(2L, 1))
                assertEquals(1, engine.spawnedCount)

                // A VPN may keep the same logical Network while switching physical uplinks.
                lan.enqueue(MockResponse().setResponseCode(503))
                tunnel.enqueue(online())
                router.onDefaultPath(2L, 2)!!.join()
                assertEquals(2, engine.spawnedCount)

                lan.enqueue(online())
                router.onDefaultPath(3L, 2)!!.join()
                assertEquals(RouteMode.LAN, (router.state.value as ConnectionState.Connected).mode)
                assertFalse(engine.isRunning.value)
                router.onDefaultLost(3L)!!.join()
                assertEquals(ConnectionState.Disconnected, router.state.value)
                router.disconnect()
                assertNull(router.onDefaultPath(4L, 1))
            }
        }
    }

    @Test
    fun `new default recovers when its first probe arrives before uplink is usable`() = runTest {
        MockWebServer().use { lan ->
            lan.start()
            val router = ConnectionRouter(FakeTunnelEngine())
            router.configure(NetworkConfig(lanHost = "127.0.0.1", lanPort = lan.port, routePreference = RoutePreference.LAN_ONLY))
            router.onDefaultPath(1L, 1)
            lan.enqueue(online())
            router.refreshRoute()
            lan.enqueue(MockResponse().setResponseCode(503))
            lan.enqueue(online())
            router.onDefaultPath(2L, 2)!!.join()
            assertEquals(RouteMode.LAN, (router.state.value as ConnectionState.Connected).mode)
            assertEquals(3, lan.requestCount)
        }
    }

    @Test
    fun `auto mode prefers lan when reachable and stops tunnel`() = runTest {
        val lanServer = MockWebServer().apply {
            enqueue(MockResponse().setBody("""{"success":true,"data":{"SYNO.API.Auth":{"path":"entry.cgi"}}}"""))
            start()
        }
        val engine = FakeTunnelEngine()
        val router = ConnectionRouter(engine, probeTimeoutMs = 500L, easyTierPollTimeoutMs = 1500L, easyTierPollIntervalMs = 50L)
        router.configure(
            NetworkConfig(
                lanHost = lanServer.hostName,
                lanPort = lanServer.port,
                routePreference = RoutePreference.AUTO,
                easyTier = EasyTierConfig(
                    enabled = true,
                    networkName = "n",
                    nasVirtualIp = "10.0.0.2",
                    localForwardPort = 15999
                )
            )
        )

        val state = router.refreshRoute()

        assertTrue(state is ConnectionState.Connected)
        assertEquals(RouteMode.LAN, (state as ConnectionState.Connected).mode)
        assertEquals(0, engine.startCount)
        assertTrue(engine.stopCount >= 1)
        assertFalse(engine.isRunning.value)
        lanServer.shutdown()
    }

    @Test
    fun `auto mode falls back to easytier when lan is unreachable`() = runTest {
        val deadPortServer = MockWebServer().apply { start() }
        val deadPort = deadPortServer.port
        deadPortServer.shutdown()

        val etForwardServer = MockWebServer().apply {
            enqueue(MockResponse().setBody("""{"success":true,"data":{"SYNO.API.Auth":{"path":"entry.cgi"}}}"""))
            start()
        }

        val engine = FakeTunnelEngine()
        val router = ConnectionRouter(engine, probeTimeoutMs = 300L, easyTierPollTimeoutMs = 1500L, easyTierPollIntervalMs = 50L)
        router.configure(
            NetworkConfig(
                lanHost = "127.0.0.1",
                lanPort = deadPort,
                routePreference = RoutePreference.AUTO,
                easyTier = EasyTierConfig(
                    enabled = true,
                    networkName = "n",
                    nasVirtualIp = "10.0.0.2",
                    localForwardPort = etForwardServer.port
                )
            )
        )

        val state = router.refreshRoute()

        assertTrue(state is ConnectionState.Connected)
        assertEquals(RouteMode.EASYTIER, (state as ConnectionState.Connected).mode)
        assertEquals("http://127.0.0.1:${etForwardServer.port}", state.baseUrl)
        assertEquals(1, engine.startCount)
        assertTrue(engine.isRunning.value)
        etForwardServer.shutdown()
    }

    @Test
    fun `lan only mode fails without starting easytier`() = runTest {
        val deadPortServer = MockWebServer().apply { start() }
        val deadPort = deadPortServer.port
        deadPortServer.shutdown()

        val engine = FakeTunnelEngine()
        val router = ConnectionRouter(engine, probeTimeoutMs = 300L)
        router.configure(
            NetworkConfig(
                lanHost = "127.0.0.1",
                lanPort = deadPort,
                routePreference = RoutePreference.LAN_ONLY,
                easyTier = EasyTierConfig(enabled = true, networkName = "n", nasVirtualIp = "10.0.0.2")
            )
        )

        val state = router.refreshRoute()

        assertTrue(state is ConnectionState.Error)
        assertEquals(0, engine.startCount)
    }

    @Test
    fun `silent refresh keeps connected state while probing`() = runTest {
        val lanServer = MockWebServer().apply {
            enqueue(MockResponse().setBody("""{"success":true,"data":{"SYNO.API.Auth":{"path":"entry.cgi"}}}"""))
            enqueue(MockResponse().setBody("""{"success":true,"data":{"SYNO.API.Auth":{"path":"entry.cgi"}}}"""))
            start()
        }
        val engine = FakeTunnelEngine()
        val router = ConnectionRouter(engine, probeTimeoutMs = 500L)
        router.configure(
            NetworkConfig(lanHost = lanServer.hostName, lanPort = lanServer.port, routePreference = RoutePreference.LAN_ONLY)
        )

        val first = router.refreshRoute(silentIfConnected = false)
        assertTrue(first is ConnectionState.Connected)

        val second = router.refreshRoute(silentIfConnected = true)
        assertTrue(second is ConnectionState.Connected)
        assertEquals((first as ConnectionState.Connected).baseUrl, router.currentBaseUrl())
        lanServer.shutdown()
    }

    @Test
    fun `silent refresh leaves stale LAN mode when LAN probe fails before EasyTier connects`() = runTest {
        val lanServer = MockWebServer().apply {
            enqueue(online())
            start()
        }
        val observedStates = mutableListOf<ConnectionState>()
        val tunnelServer = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = online()
            }
            start()
        }
        val engine = FakeTunnelEngine()
        lateinit var router2: ConnectionRouter
        val tunnelEngineCapturingState = object : TunnelEngine by engine {
            override suspend fun start(config: EasyTierConfig, directNetworkHandle: Long?) {
                observedStates += router2.state.value
                engine.start(config, directNetworkHandle)
            }
        }
        router2 = ConnectionRouter(tunnelEngineCapturingState, probeTimeoutMs = 200L, easyTierPollTimeoutMs = 1_500L, easyTierPollIntervalMs = 50L)
        router2.configure(
            NetworkConfig(
                lanHost = lanServer.hostName,
                lanPort = lanServer.port,
                routePreference = RoutePreference.AUTO,
                easyTier = EasyTierConfig(
                    enabled = true,
                    networkName = "n",
                    nasVirtualIp = "10.0.0.2",
                    localForwardPort = tunnelServer.port
                )
            )
        )
        assertEquals(RouteMode.LAN, (router2.refreshRoute() as ConnectionState.Connected).mode)
        lanServer.shutdown()

        val result = router2.refreshRoute(silentIfConnected = true)
        assertEquals(RouteMode.EASYTIER, (result as ConnectionState.Connected).mode)
        assertTrue(observedStates.single() is ConnectionState.Probing)
        tunnelServer.shutdown()
    }

    @Test
    fun `cellular-only non-VPN path skips private IPv4 LAN probe and interrupted handover re-resolves cleanly`() = runTest {
        assertTrue(isPrivateLanIpv4("192.168.1.10"))
        assertTrue(isPrivateLanIpv4("10.0.0.5"))
        assertTrue(isPrivateLanIpv4("172.16.0.1"))
        assertFalse(isPrivateLanIpv4("127.0.0.1"))
        assertFalse(isPrivateLanIpv4("nas.example.com"))

        val lanServer = MockWebServer().apply {
            enqueue(online())
            start()
        }
        val tunnelServer = MockWebServer().apply {
            enqueue(online())
            enqueue(online())
            start()
        }
        val engine = FakeTunnelEngine()
        val router = ConnectionRouter(engine, probeTimeoutMs = 200L, easyTierPollTimeoutMs = 1_500L, easyTierPollIntervalMs = 50L)
        router.configure(
            NetworkConfig(
                lanHost = lanServer.hostName,
                lanPort = lanServer.port,
                routePreference = RoutePreference.AUTO,
                easyTier = EasyTierConfig(
                    enabled = true,
                    networkName = "n",
                    nasVirtualIp = "10.0.0.2",
                    localForwardPort = tunnelServer.port
                )
            )
        )
        router.onDefaultPath(1L, 1 shl NetworkCapabilities.TRANSPORT_WIFI)
        assertEquals(RouteMode.LAN, (router.refreshRoute() as ConnectionState.Connected).mode)

        // Simulate switching to cellular with a private IPv4 LAN host: must go to EasyTier.
        router.configure(
            NetworkConfig(
                lanHost = "192.168.1.88",
                lanPort = 5001,
                routePreference = RoutePreference.AUTO,
                easyTier = EasyTierConfig(
                    enabled = true,
                    networkName = "n",
                    nasVirtualIp = "10.0.0.2",
                    localForwardPort = tunnelServer.port
                )
            )
        )
        // First handover sets lastPath to cellular, then stopObserving cancels before resolve finishes.
        val handover = router.onDefaultPath(2L, 1 shl NetworkCapabilities.TRANSPORT_CELLULAR)!!
        handover.cancel()
        // Same cellular handle returned with recheck=true must detect resolvedPath != lastPath and switch to EasyTier.
        router.onDefaultPath(2L, 1 shl NetworkCapabilities.TRANSPORT_CELLULAR, recheck = true)!!.join()
        assertEquals(RouteMode.EASYTIER, (router.state.value as ConnectionState.Connected).mode)
        lanServer.shutdown()
        tunnelServer.shutdown()
    }
}
