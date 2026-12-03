package com.synohub.core.network

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.*
import org.junit.Test

class OpenListClientTest {
    @Test fun gatewayContract() = runBlocking {
        MockWebServer().use { s ->
            fun reply(data:String) { s.enqueue(MockResponse().setBody("""{"code":200,"data":$data}""")) }
            reply("""{"token":"fixture-session"}""")
            val c=OpenListClient(s.url("/")).login("member","local-fixture")
            assertNull(s.takeRequest().getHeader("Authorization"))
            reply("""{"content":[{"name":"电影","is_dir":true}],"total":1}""")
            assertEquals("电影",c.list("/").content!!.single().name)
            assertEquals("fixture-session",s.takeRequest().getHeader("Authorization"))
            reply("""{"name":"x","is_dir":false,"size":17,"raw_url":"https://example.invalid/file"}""")
            assertEquals(17,c.get("/x").size);assertEquals("/api/fs/get",s.takeRequest().path)
            val row="""{"id":"1","name":"a","state":0}"""
            reply("""{"tasks":[$row]}""");assertEquals("1",c.transfer("/NAS","/云",listOf("a")).single().id)
            val copy=s.takeRequest();assertEquals("/api/fs/copy",copy.path);assertTrue(copy.body.readUtf8().contains(""""overwrite":false"""))
            reply("""{"message":"immediate"}""");assertTrue(c.transfer("/A","/B",listOf("a"),true).isEmpty()); assertEquals("/api/fs/move",s.takeRequest().path)
            reply("""{"task":$row}""");assertEquals("1",c.put("/网盘/a b","payload".toRequestBody())!!.id)
            val put=s.takeRequest(); assertEquals("PUT",put.method);assertEquals("true",put.getHeader("As-Task"))
            assertEquals("/网盘/a b",java.net.URLDecoder.decode(put.getHeader("File-Path"),"UTF-8"))
            assertEquals("payload",put.body.readUtf8())
            reply("[$row]");assertEquals(0,c.tasks(GatewayQueue.COPY,false).single().state)
            val q=s.takeRequest();assertEquals("GET",q.method);assertEquals("/api/task/copy/undone",q.path)
            s.enqueue(MockResponse().setBody("""{"code":403,"message":"denied"}"""))
            assertTrue(runCatching{c.tasks(GatewayQueue.UPLOAD,true)}.exceptionOrNull()?.message.orEmpty().contains("403"))
        }
        Unit
    }
}
