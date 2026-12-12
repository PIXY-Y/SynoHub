package com.synohub.core.dsm

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder

class DsmSessionManagerTrustDeviceTest {

    private fun parseForm(body: Buffer): Map<String, String> =
        body.readUtf8().split('&').mapNotNull { pair ->
            val idx = pair.indexOf('=')
            if (idx <= 0) null
            else URLDecoder.decode(pair.substring(0, idx), "UTF-8") to
                URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
        }.toMap()

    @Test
    fun `trusted device token includes device_name on login and refresh and parses device_id key`() = runBlocking {
        MockWebServer().use { server ->
            val profile = ServerProfile(
                username = "tester",
                password = "secret",
                lanHost = server.url("/").host,
                lanPort = server.port
            )
            val store = object : ProfileRepository {
                override val profileFlow = MutableStateFlow<ServerProfile?>(profile)
                override fun load() = profileFlow.value
                override fun save(profile: ServerProfile) { profileFlow.value = profile }
                override fun clear() { profileFlow.value = null }
            }
            val registry = DsmApiRegistry()
            val baseUrl = server.url("/").toString().trimEnd('/')
            val auth = DsmSessionManager(store, registry, { baseUrl }, { OkHttpClient() })

            val infoJson = """{"success":true,"data":{"SYNO.API.Auth":{"path":"entry.cgi","minVersion":1,"maxVersion":7}}}"""
            // 1) Initial OTP login with rememberDevice=true returns `device_id` (DSM 7 style) instead of `did`.
            server.enqueue(MockResponse().setBody(infoJson))
            server.enqueue(MockResponse().setBody("""{"success":true,"data":{"sid":"sid-1","device_id":"tok-dsm7"}}"""))
            auth.login(profile, otpCode = "123456", rememberDevice = true)

            server.takeRequest() // SYNO.API.Info query
            val otpBody = parseForm(server.takeRequest().body)
            assertEquals("123456", otpBody["otp_code"])
            assertEquals("yes", otpBody["enable_device_token"])
            assertEquals(DsmSessionManager.SESSION_NAME, otpBody["device_name"])
            assertEquals("tok-dsm7", store.load()!!.deviceId)

            // 2) Subsequent login (without OTP) sends both device_id and device_name.
            server.enqueue(MockResponse().setBody(infoJson))
            server.enqueue(MockResponse().setBody("""{"success":true,"data":{"sid":"sid-2","did":"tok-dsm6"}}"""))
            auth.login(store.load()!!, otpCode = null, rememberDevice = true)

            server.takeRequest()
            val reloginBody = parseForm(server.takeRequest().body)
            assertEquals("tok-dsm7", reloginBody["device_id"])
            assertEquals(DsmSessionManager.SESSION_NAME, reloginBody["device_name"])
            assertTrue("otp_code should be absent when reusing trusted device", !reloginBody.containsKey("otp_code"))
            assertEquals("tok-dsm6", store.load()!!.deviceId)

            // 3) Network-switch refreshSession also sends both device_id and device_name.
            server.enqueue(MockResponse().setBody("""{"success":true,"data":{"sid":"sid-3"}}"""))
            val refreshed = auth.refreshSession()
            assertEquals("sid-3", refreshed)
            val refreshBody = parseForm(server.takeRequest().body)
            assertEquals("tok-dsm6", refreshBody["device_id"])
            assertEquals(DsmSessionManager.SESSION_NAME, refreshBody["device_name"])
        }
    }
}
