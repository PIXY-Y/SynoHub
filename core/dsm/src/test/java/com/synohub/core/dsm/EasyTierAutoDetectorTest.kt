package com.synohub.core.dsm

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class DetectorTestProfileRepo(initial: ServerProfile) : ProfileRepository {
    private val flow = MutableStateFlow<ServerProfile?>(initial)
    override val profileFlow: StateFlow<ServerProfile?> = flow
    override fun load(): ServerProfile? = flow.value
    override fun save(profile: ServerProfile) { flow.value = profile }
    override fun clear() { flow.value = null }
}

class EasyTierAutoDetectorTest {

    private fun setupClient(server: MockWebServer, apiInfoJson: String): DsmClient {
        val profile = ServerProfile(lanHost = server.hostName, lanPort = server.port, username = "u", password = "p")
        val registry = DsmApiRegistry().apply { loadFromJson(apiInfoJson) }
        val okClient = OkHttpClient()
        val sessionManager = DsmSessionManager(
            profileRepository = DetectorTestProfileRepo(profile),
            apiRegistry = registry,
            baseUrlProvider = { "http://${server.hostName}:${server.port}" },
            httpClientProvider = { okClient }
        )
        return DsmClient(
            apiRegistry = registry,
            sessionManager = sessionManager,
            baseUrlProvider = { "http://${server.hostName}:${server.port}" },
            httpClientProvider = { okClient }
        )
    }

    @Test
    fun `detects EasyTier from Docker get details Config Cmd array`() = runTest {
        val apiInfo = """
            {
              "success": true,
              "data": {
                "SYNO.API.Auth": {"path": "entry.cgi", "minVersion": 1, "maxVersion": 7},
                "SYNO.Docker.Container": {"path": "entry.cgi", "minVersion": 1, "maxVersion": 1}
              }
            }
        """.trimIndent()
        val server = MockWebServer().apply {
            enqueue(MockResponse().setBody("""{"success":true,"data":{"sid":"S1"}}"""))
            enqueue(
                MockResponse().setBody(
                    """{"success":true,"data":{"containers":[{"name":"easytier","image":"easytier/easytier:latest"}]}}"""
                )
            )
            enqueue(
                MockResponse().setBody(
                    """
                    {
                      "success": true,
                      "data": {
                        "details": {
                          "Config": {
                            "Cmd": [
                              "--network-name", "home-mesh",
                              "--network-secret", "sec123",
                              "-i", "10.126.126.2/24",
                              "-p", "tcp://public.easytier.top:11010"
                            ]
                          }
                        }
                      }
                    }
                    """.trimIndent()
                )
            )
            start()
        }

        val detector = EasyTierAutoDetector(setupClient(server, apiInfo))
        val detected = detector.detect(currentNasPort = 5000)

        assertNotNull(detected)
        assertTrue(detected!!.config.enabled)
        assertEquals("home-mesh", detected.config.networkName)
        assertEquals("sec123", detected.config.networkSecret)
        assertEquals("10.126.126.2", detected.config.nasVirtualIp)
        assertEquals("", detected.config.ipv4)
        server.shutdown()
    }

    @Test
    fun `detects EasyTier from SYNO Docker Project JsonArray compose content`() = runTest {
        val apiInfo = """
            {
              "success": true,
              "data": {
                "SYNO.API.Auth": {"path": "entry.cgi", "minVersion": 1, "maxVersion": 7},
                "SYNO.Docker.Project": {"path": "entry.cgi", "minVersion": 1, "maxVersion": 1}
              }
            }
        """.trimIndent()
        val server = MockWebServer().apply {
            enqueue(MockResponse().setBody("""{"success":true,"data":{"sid":"S1"}}"""))
            enqueue(
                MockResponse().setBody(
                    """
                    {
                      "success": true,
                      "data": [
                        {
                          "name": "easytier-stack",
                          "path": "/volume1/docker/et",
                          "content": "services:\n  easytier:\n    image: easytier/easytier\n    environment:\n      - ET_NETWORK_NAME=compose-net\n      - ET_NETWORK_SECRET=compose-sec\n      - ET_IPV4=10.144.144.8\n"
                        }
                      ]
                    }
                    """.trimIndent()
                )
            )
            start()
        }

        val detector = EasyTierAutoDetector(setupClient(server, apiInfo))
        val detected = detector.detect(currentNasPort = 5001)

        assertNotNull(detected)
        assertTrue(detected!!.config.enabled)
        assertEquals("compose-net", detected.config.networkName)
        assertEquals("compose-sec", detected.config.networkSecret)
        assertEquals("10.144.144.8", detected.config.nasVirtualIp)
        server.shutdown()
    }

    @Test
    fun `fetches TaskScheduler detail via get when list omits script and handles DHCP`() = runTest {
        val apiInfo = """
            {
              "success": true,
              "data": {
                "SYNO.API.Auth": {"path": "entry.cgi", "minVersion": 1, "maxVersion": 7},
                "SYNO.Core.TaskScheduler": {"path": "entry.cgi", "minVersion": 1, "maxVersion": 3}
              }
            }
        """.trimIndent()
        val server = MockWebServer().apply {
            enqueue(MockResponse().setBody("""{"success":true,"data":{"sid":"S1"}}"""))
            enqueue(
                MockResponse().setBody(
                    """{"success":true,"data":{"tasks":[{"id":7,"name":"easytier-boot","type":"script"}]}}"""
                )
            )
            enqueue(
                MockResponse().setBody(
                    """
                    {
                      "success": true,
                      "data": {
                        "id": 7,
                        "extra": {
                          "script": "/usr/local/bin/easytier-core --dhcp --network-name dhcp-net --network-secret dhcp-sec -p tcp://public.easytier.top:11010"
                        }
                      }
                    }
                    """.trimIndent()
                )
            )
            start()
        }

        val detector = EasyTierAutoDetector(setupClient(server, apiInfo))
        val detected = detector.detect(currentNasPort = 5000)

        assertNotNull(detected)
        assertEquals("dhcp-net", detected!!.config.networkName)
        assertEquals("dhcp-sec", detected.config.networkSecret)
        assertEquals("", detected.config.nasVirtualIp)
        assertFalse(detected.config.enabled)
        server.shutdown()
    }

    @Test
    fun `returns null with trace when no EasyTier config exists`() = runTest {
        val apiInfo = """
            {
              "success": true,
              "data": {
                "SYNO.API.Auth": {"path": "entry.cgi", "minVersion": 1, "maxVersion": 7}
              }
            }
        """.trimIndent()
        val server = MockWebServer().apply { start() }
        val detector = EasyTierAutoDetector(setupClient(server, apiInfo))

        val report = detector.detectWithReport(5000)
        assertNull(report.result)
        assertTrue(report.trace.contains("Docker"))
        server.shutdown()
    }

    @Test
    fun `discovers synohub-provision client toml first via FileStation Download`() = runTest {
        val apiInfo = """
            {
              "success": true,
              "data": {
                "SYNO.API.Auth": {"path": "entry.cgi", "minVersion": 1, "maxVersion": 7},
                "SYNO.FileStation.Download": {"path": "entry.cgi", "minVersion": 1, "maxVersion": 2}
              }
            }
        """.trimIndent()
        val clientToml = """
            dhcp = true
            routes = ["10.42.0.11/32"]

            [[peer]]
            uri = "wss://relay.example.invalid/"

            [network_identity]
            network_name = "fixture-home-a1b2"
            network_secret = "sec-xyz"
        """.trimIndent()
        val server = MockWebServer().apply {
            enqueue(MockResponse().setBody("""{"success":true,"data":{"sid":"S1"}}"""))
            enqueue(MockResponse().setBody(clientToml))
            start()
        }

        val detector = EasyTierAutoDetector(setupClient(server, apiInfo))
        val report = detector.detectWithReport(currentNasPort = 5000)

        assertNotNull(report.result)
        assertTrue(report.result!!.config.enabled)
        assertEquals("fixture-home-a1b2", report.result!!.config.networkName)
        assertEquals("sec-xyz", report.result!!.config.networkSecret)
        assertEquals("10.42.0.11", report.result!!.config.nasVirtualIp)
        assertEquals("", report.result!!.config.ipv4)
        assertTrue(report.trace.contains("/synohub-provision/client.toml"))
        server.shutdown()
    }
}
