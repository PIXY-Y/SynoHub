package com.synohub.feature.files

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class CloudDriveAuthFlowsTest {

    @Test
    fun mergeQuarkCookiesDeduplicatesOverridesAndSkipsAttributes() {
        val merged = mergeQuarkCookies(
            listOf(
                null,
                "__pus=oldToken; Path=/; ctoken=abc123; Domain=.quark.cn",
                "__pus=freshToken; __puus=secretSession9999999999; b-user-id=u42"
            )
        )
        assertEquals("__pus=freshToken; ctoken=abc123; __puus=secretSession9999999999; b-user-id=u42", merged)
        assertTrue(looksLikeQuarkAuthCookie(merged))
        assertFalse(looksLikeQuarkAuthCookie("visitor=1"))
        assertFalse(looksLikeQuarkAuthCookie(""))
    }

    @Test
    fun aliyunQrAuthFlowPollsUntilRefreshTokenWithSessionCookie() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Set-Cookie", "driver_txt=alicloud_qr; Path=/alicloud")
                    .setBody("""{"text":"https://openapi.alipan.com/oauth/qrcode/qr-123","sid":"qr-123"}""")
            )
            server.enqueue(MockResponse().setResponseCode(401).setBody("""{"text":"Login failed:WaitLogin"}"""))
            server.enqueue(MockResponse().setResponseCode(401).setBody("""{"text":"Login failed:ScanSuccess"}"""))
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"access_token":"acc-1","refresh_token":"ref-999"}"""))
            server.start()

            val client = AliyunQrAuthClient(server.url("/"))
            val session = client.start()
            assertEquals("https://openapi.alipan.com/oauth/qrcode/qr-123", session.qrUrl)
            assertEquals("qr-123", session.sid)

            assertEquals(AliyunQrPollResult.Waiting, client.poll(session))
            assertEquals(AliyunQrPollResult.Scanned, client.poll(session))
            assertEquals(AliyunQrPollResult.Authorized("ref-999"), client.poll(session))

            val req1 = server.takeRequest()
            assertTrue(req1.path!!.startsWith("/alicloud/requests"))
            assertTrue(req1.path!!.contains("driver_txt=alicloud_qr"))

            val req2 = server.takeRequest()
            assertTrue(req2.path!!.startsWith("/alicloud/callback"))
            assertTrue(req2.getHeader("Cookie").orEmpty().contains("driver_txt=alicloud_qr"))
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun aliyunQrRejectsUnofficialHost() {
        runBlocking {
            MockWebServer().use { server ->
                server.enqueue(
                    MockResponse()
                        .setResponseCode(200)
                        .setBody("""{"text":"https://evil.example/qr","sid":"s1"}""")
                )
                server.start()
                AliyunQrAuthClient(server.url("/")).start()
            }
        }
    }

    @Test
    fun hostedOAuthClientStartsBaiduAnd115AndParsesFragments() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Set-Cookie", "driver_txt=baiduyun_go; Path=/baiduyun")
                    .setBody("""{"text":"https://openapi.baidu.com/oauth/2.0/authorize?client_id=test"}""")
            )
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Set-Cookie", "driver_txt=115cloud_go; Path=/115cloud")
                    .setBody("""{"text":"https://passportapi.115.com/open/authorize?client_id=100"}""")
            )
            server.start()

            val client = OpenListHostedOAuthClient(server.url("/"))
            val baidu = client.start("BaiduNetdisk")
            assertEquals("https://openapi.baidu.com/oauth/2.0/authorize?client_id=test", baidu.authUrl)
            assertEquals(1, baidu.brokerCookies.size)

            val c115 = client.start("115 Open")
            assertEquals("https://passportapi.115.com/open/authorize?client_id=100", c115.authUrl)
            assertEquals(1, c115.brokerCookies.size)
        }

        val ok = parseOpenListCallbackFragment(
            "https://api.oplist.org/#driver_txt=baiduyun_go&access_token=a%2B1&refresh_token=r%3D2"
        )
        assertEquals(HostedOAuthCallback.Tokens("a+1", "r=2"), ok)

        val err = parseOpenListCallbackFragment(
            "https://api.oplist.org/#message_err=access_denied"
        )
        assertEquals(HostedOAuthCallback.Error("access_denied"), err)

        assertNull(parseOpenListCallbackFragment("https://example.com/#refresh_token=r"))
        assertNull(parseOpenListCallbackFragment("https://api.oplist.org/"))
    }

    @Test
    fun encodeQrMatrixGeneratesPopulatedSquareMatrix() {
        val bits = encodeQrMatrix("https://openapi.alipan.com/oauth/qrcode/test", 64)
        assertEquals(64 * 64, bits.size)
        val dark = bits.count { it }
        assertTrue(dark in 200..(64 * 64 - 200))
    }

    @Test
    fun desktopQuarkUserAgentStripsAndroidAndMobileTokens() {
        val phoneWebViewUa =
            "Mozilla/5.0 (Linux; Android 15; SM-F9710 Build/AP3A.240905.015.A2; wv) " +
                "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.6778.200 Mobile Safari/537.36"
        val desktopUa = desktopQuarkUserAgent(phoneWebViewUa)

        assertTrue(desktopUa.contains("X11; Linux x86_64"))
        assertFalse(desktopUa.contains("Android", ignoreCase = true))
        assertFalse(desktopUa.contains("; wv"))
        assertFalse(desktopUa.contains(" Mobile "))
        assertTrue(desktopQuarkUserAgent("").contains("X11; Linux x86_64"))
    }

    @Test
    fun isQuarkMobileDownloadRedirectDetectsDownloadLandingAndAppSchemes() {
        assertTrue(
            isQuarkMobileDownloadRedirect(
                "https://h5.sm.cn/blm/mobile-entry-97/index?utm_source=track&ref=a"
            )
        )
        assertTrue(isQuarkMobileDownloadRedirect("quark://pan/home"))
        assertTrue(isQuarkMobileDownloadRedirect("intent://pan.quark.cn/#Intent;end"))
        assertTrue(isQuarkMobileDownloadRedirect("https://pan.quark.cn/download"))

        assertFalse(isQuarkMobileDownloadRedirect("https://pan.quark.cn/"))
        assertFalse(isQuarkMobileDownloadRedirect("https://pan.quark.cn/s/abc123"))
        assertFalse(isQuarkMobileDownloadRedirect("https://drive.quark.cn/"))
    }

    @Test
    fun looksLikeQuarkCookieExpiredDetectsAuthAndExpiryErrors() {
        assertTrue(looksLikeQuarkCookieExpired("cookie expired, please login again"))
        assertTrue(looksLikeQuarkCookieExpired("HTTP 401 Unauthorized"))
        assertTrue(looksLikeQuarkCookieExpired("夸克凭证已失效，请重新登录"))
        assertTrue(looksLikeQuarkCookieExpired("Token过期"))

        assertFalse(looksLikeQuarkCookieExpired("网络连接超时，请重试"))
        assertFalse(looksLikeQuarkCookieExpired(""))
    }
}
