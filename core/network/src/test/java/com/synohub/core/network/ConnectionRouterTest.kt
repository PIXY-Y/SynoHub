package com.synohub.core.network

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeTunnelEngine : TunnelEngine {
    override val isRunning = MutableStateFlow(false)
    override val logs = MutableStateFlow<List<String>>(emptyList())
    override val linkStatus = MutableStateFlow<EasyTierLinkStatus>(EasyTierLinkStatus.Idle)
    var startCount = 0
    var stopCount = 0
    var spawnedCount = 0

    override suspend fun start(config: EasyTierConfig) {
        startCount++
        if (!isRunning.value) spawnedCount++
        isRunning.value = true
    }

    override suspend fun stop() {
        stopCount++
        isRunning.value = false
    }
}

class ConnectionRouterTest {

    private fun online() = MockResponse().setBody("""{"success":true,"data":{"SYNO.API.Auth":{}}}""")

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
}
