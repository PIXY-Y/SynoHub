package com.synohub.feature.dashboard

import com.synohub.core.dsm.DsmApiRegistry
import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.DsmSessionManager
import com.synohub.core.dsm.ProfileRepository
import com.synohub.core.dsm.ServerProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

class DashboardPowerTest {
    private fun repository(server: MockWebServer): DashboardRepository {
        val store = object : ProfileRepository {
            override val profileFlow = MutableStateFlow<ServerProfile?>(ServerProfile())
            override fun load() = profileFlow.value
            override fun save(profile: ServerProfile) { profileFlow.value = profile }
            override fun clear() { profileFlow.value = null }
        }
        val registry = DsmApiRegistry().apply {
            loadFromJson(
                """{"success":true,"data":{
                "SYNO.Core.System":{"path":"entry.cgi","minVersion":1,"maxVersion":3}
            }}"""
            )
        }
        val baseUrl = { server.url("/").toString().removeSuffix("/") }
        val http = OkHttpClient()
        val session = DsmSessionManager(store, registry, baseUrl, { http })
        return DashboardRepository(DsmClient(registry, session, baseUrl, { http }))
    }

    private fun parseForm(body: String): Map<String, String> =
        body.split("&").associate { pair ->
            val (k, v) = pair.split("=", limit = 2)
            URLDecoder.decode(k, StandardCharsets.UTF_8.name()) to
                URLDecoder.decode(v, StandardCharsets.UTF_8.name())
        }

    @Test
    fun rebootAndShutdownPostToSynoCoreSystem() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"success":true,"data":{"sid":"fixture"}}"""))
            server.enqueue(MockResponse().setBody("""{"success":true,"data":{}}"""))
            server.enqueue(MockResponse().setBody("""{"success":true,"data":{}}"""))
            server.start()

            val repo = repository(server)
            repo.rebootNas()
            repo.shutdownNas()

            server.takeRequest() // login
            val rebootParams = parseForm(server.takeRequest().body.readUtf8())
            assertEquals("SYNO.Core.System", rebootParams["api"])
            assertEquals("2", rebootParams["version"])
            assertEquals("reboot", rebootParams["method"])
            assertEquals("true", rebootParams["local"])
            assertEquals("false", rebootParams["force"])

            val shutdownParams = parseForm(server.takeRequest().body.readUtf8())
            assertEquals("SYNO.Core.System", shutdownParams["api"])
            assertEquals("2", shutdownParams["version"])
            assertEquals("shutdown", shutdownParams["method"])
            assertEquals("true", shutdownParams["local"])
            assertEquals("false", shutdownParams["force"])
        }
    }
}
