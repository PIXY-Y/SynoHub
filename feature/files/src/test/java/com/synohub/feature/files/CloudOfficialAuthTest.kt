package com.synohub.feature.files

import com.synohub.core.dsm.*
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class CloudOfficialAuthTest {
    @Test fun personalSetupUsesThisNasAndNeverCarriesDsmCredentials() {
        val url=baiduDsmWizard("https://user:pass@nas.example.test:5001/path?_sid=secret#frag")
        assertEquals("https://nas.example.test:5001/?forceDesktop=1&launchApp=SYNO.SDS.DSCloudSync.Instance",url)
        val reply=kotlinx.serialization.json.Json.parseToJsonElement("""{"conn":[{"type":"bd","id":1},{"type":"unrelated","id":2}]}""") as kotlinx.serialization.json.JsonObject
        assertEquals(1,baiduConnections(reply).size)
    }
    @Test fun onlyBaiduAccessTokenIsImported() {
        assertEquals("""{"token":{"access_token":"a"}}""",baiduGrant("""{"access_token":"a","extra":"ignored"}""").toString())
        assertTrue(runCatching { baiduGrant("{}") }.isFailure)
        assertTrue(runCatching {readGrantFile(ByteArray(32769).inputStream())}.isFailure)
    }
    @Test fun baiduChallengeAndConsentProduceOnlyRequiredAccessToken()=runBlocking {
        MockWebServer().use { s ->
            s.enqueue(MockResponse().setBody("""{"device_code":"device","user_code":"1234","verification_url":"http://openapi.baidu.com/device","expires_in":30,"interval":1}"""))
            s.enqueue(MockResponse().setBody("""{"error":"authorization_pending"}"""))
            s.enqueue(MockResponse().setBody("""{"access_token":"token","refresh_token":"not-for-nas"}"""))
            val service=BaiduDeviceAuth(s.url("/oauth/2.0/"))
            var dispatched=0
            val returned=service.authorize("id","secret"){ c->
                assertEquals("https://openapi.baidu.com/device",c.url);assertEquals("1234",c.user)
                assertEquals(1,s.requestCount)
                dispatched++
            }
            assertEquals("""{"token":{"access_token":"token"}}""",returned.toString());assertEquals(1,dispatched)
            val start=s.takeRequest().requestUrl!!;assertEquals("basic,netdisk",start.queryParameter("scope"));assertNull(start.queryParameter("client_secret"))
            val poll=s.takeRequest().requestUrl!!;assertEquals("device_token",poll.queryParameter("grant_type"));assertEquals("device",poll.queryParameter("code"))
        }
    }
    @Test fun challengedLinkMustPointToBaiduAndDenialIsNotSuccess()=runBlocking {
        MockWebServer().use { s ->
            val service=BaiduDeviceAuth(s.url("/"))
            s.enqueue(MockResponse().setBody("""{"device_code":"d","user_code":"u","verification_url":"https://baidu.com.other.test/","expires_in":5}"""))
            assertTrue(runCatching {service.begin("id")}.isFailure)
            s.enqueue(MockResponse().setBody("""{"error":"access_denied"}"""))
            val challenge=BaiduDeviceAuth.Challenge("d","u","https://openapi.baidu.com/device",5,1)
            assertTrue(runCatching {service.poll("id","secret",challenge)}.isFailure)
        }
    }
}
