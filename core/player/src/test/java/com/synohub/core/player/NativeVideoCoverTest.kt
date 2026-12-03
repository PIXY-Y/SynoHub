package com.synohub.core.player

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class NativeVideoCoverTest {
    private val client=OkHttpClient()
    private val jpeg=byteArrayOf(0xff.toByte(),0xd8.toByte(),0xff.toByte(),0xe0.toByte(),1,0x52,0xff.toByte(),0xd9.toByte())
    @Test fun nativeJpegAndOctetStreamWinWithoutReadingOriginal()=runBlocking {
        MockWebServer().use{s->
            for(mime in listOf("image/jpeg","application/octet-stream")){
                s.enqueue(MockResponse().setHeader("Content-Type",mime).setBody(Buffer().write(jpeg)))
                val v=preferredVideoCover(client,s.url("/thumb").toString(),{assertArrayEquals(jpeg,it);"dsm"},{error("movie requested")})
                assertEquals("dsm",v);assertEquals("/thumb",s.takeRequest().path)
            }
            assertEquals(2,s.requestCount)
        }
    }
    @Test fun onlyConfirmedMissingMayFallBack()=runBlocking {
        MockWebServer().use{s->val url=s.url("/thumb").toString()
            for(res in listOf(MockResponse().setResponseCode(404),MockResponse().setResponseCode(204),
                MockResponse().setHeader("Content-Type","application/json").setBody("""{"success":false,"error":{"code":408}}"""),
                MockResponse().setHeader("Content-Type","application/json").setBody("""{"success":false,"error":{"reason":"thumbnail_not_generated"}}"""))){
                s.enqueue(res);assertEquals("device",preferredVideoCover(client,url,{error("unexpected bytes")},{"device"}))
            }
            assertEquals("device",preferredVideoCover(client,null,{error("no API")},{"device"}));assertEquals(4,s.requestCount)
        }
    }
    @Test fun denialNetworkAndUnexpectedResponseNeverReadOriginal()=runBlocking {
        MockWebServer().use{s->val url=s.url("/thumb").toString()
            val cases=listOf(MockResponse().setResponseCode(401),MockResponse().setResponseCode(403),MockResponse().setResponseCode(503),
                MockResponse().setHeader("Content-Type","text/html").setBody("<html>Login</html>"),
                MockResponse().setHeader("Content-Type","application/json").setBody("""{"success":false,"error":{"code":105}}"""),
                MockResponse().setResponseCode(404).setBody("""{"success":false,"error":{"code":403}}"""),
                MockResponse().setHeader("Content-Type","application/json").setBody("""{"success":false,"error":{"code":901}}"""))
            for(res in cases){s.enqueue(res);assertNull(preferredVideoCover<String>(client,url,{error("decode called")},{error("movie requested")}))}
            val timeout=OkHttpClient.Builder().addInterceptor{throw java.net.SocketTimeoutException()}.build()
            assertNull(preferredVideoCover<String>(timeout,url,{error("decoder called")},{error("movie requested")}))
            s.enqueue(MockResponse().setHeader("Content-Type","image/jpeg").setBody(Buffer().write(jpeg)))
            assertNull(preferredVideoCover<String>(client,url,{null},{error("decode failure is not a missing thumbnail")}))
        }
    }
}
