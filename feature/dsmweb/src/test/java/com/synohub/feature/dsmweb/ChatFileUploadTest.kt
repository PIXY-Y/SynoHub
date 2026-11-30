package com.synohub.feature.dsmweb

import com.synohub.core.dsm.DsmApiRegistry
import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.DsmSessionManager
import com.synohub.core.dsm.ProfileRepository
import com.synohub.core.dsm.ServerProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MultipartReader
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import java.security.MessageDigest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatFileUploadTest {
    private fun repository(server: MockWebServer): ChatRepository {
        val store = object : ProfileRepository {
            override val profileFlow = MutableStateFlow<ServerProfile?>(ServerProfile())
            override fun load() = profileFlow.value
            override fun save(profile: ServerProfile) { profileFlow.value = profile }
            override fun clear() { profileFlow.value = null }
        }
        val registry = DsmApiRegistry().apply {
            loadFromJson("""{"success":true,"data":{
                "SYNO.Chat.Post":{"path":"entry.cgi","minVersion":1,"maxVersion":8},
                "SYNO.Chat.Post.File":{"path":"entry.cgi","minVersion":1,"maxVersion":2}
            }}""")
        }
        val baseUrl = { server.url("/").toString().removeSuffix("/") }
        val http = OkHttpClient()
        val session = DsmSessionManager(store, registry, baseUrl, { http })
        return ChatRepository(DsmClient(registry, session, baseUrl, { http }))
    }

    @Test fun fileAndPhotoUseChatMultipartInsteadOfTheFileStationForm() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"success":true,"data":{"sid":"fixture"}}"""))
            val fixtures = listOf(
                Triple("报价.pdf", "application/pdf", "%PDF-1.5\n".toByteArray()),
                Triple("相册.png", "image/png", originalPng())
            )
            fixtures.forEach { _ -> server.enqueue(MockResponse().setBody("""{"success":true,"data":{"post_id":12}}""")) }
            server.start()
            val repo = repository(server)
            for ((name, mime, contents) in fixtures) {
                repo.sendFileMessage(42, name, mime, contents.size.toLong()) { contents.inputStream() }
            }

            server.takeRequest() // DSM login
            for ((name, mime, contents) in fixtures) {
                val request = server.takeRequest()
                val url = request.requestUrl!!
                assertEquals("POST", request.method)
                assertEquals("/webapi/entry.cgi", url.encodedPath)
                assertEquals("SYNO.Chat.Post", url.queryParameter("api"))
                assertEquals("5", url.queryParameter("version"))
                assertEquals("create", url.queryParameter("method"))
                assertEquals("42", url.queryParameter("channel_id"))
                assertEquals("fixture", url.queryParameter("_sid"))
                val fields = mutableMapOf<String, String>()
                var files = 0
                val boundary = request.getHeader("Content-Type")!!.substringAfter("boundary=")
                MultipartReader(request.body, boundary).use { reader ->
                    while (true) {
                        val part = reader.nextPart() ?: break
                        val disposition = part.headers["Content-Disposition"]!!
                        if ("filename=" in disposition) {
                            assertEquals("form-data; name=\"file\"; filename=\"$name\"", disposition)
                            assertEquals(mime, part.headers["Content-Type"])
                            assertArrayEquals(contents, part.body.readByteArray())
                            files++
                        } else {
                            fields[disposition.substringAfter("name=\"").substringBefore('"')] = part.body.readUtf8()
                        }
                    }
                }
                assertEquals(1, files)
                assertEquals(mapOf("type" to "file", "message" to ""), fields)
            }
            assertEquals(3, server.requestCount)
        }
    }

    private fun originalPng() = checkNotNull(javaClass.getResourceAsStream("/chat-original-fixture.png")).use { it.readBytes() }

    @Test fun savingTheOriginalUsesGetNotThumbnailAndReturnsTheUploadedPngUnchanged() = runBlocking {
        val original = originalPng()
        val expected = "bc227395884e70cc236ffa83ee865d5c0513572f19dc47c94f48d80431805038"
        fun sha256(data: ByteArray) = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
        assertEquals(expected, sha256(original))
        assertTrue(original.toString(Charsets.ISO_8859_1).contains("preserve pixels, alpha and textual metadata"))
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"success":true,"data":{"sid":"fixture"}}"""))
            server.enqueue(MockResponse().setBody("""{"success":true,"data":{"post_id":12}}"""))
            server.start()
            val repository = repository(server)
            repository.sendFileMessage(42, "原图.png", "image/png", original.size.toLong()) { original.inputStream() }
            server.takeRequest()
            val upload = server.takeRequest()
            val boundary = upload.getHeader("Content-Type")!!.substringAfter("boundary=")
            var uploaded = byteArrayOf()
            MultipartReader(upload.body, boundary).use { reader ->
                while (true) {
                    val part = reader.nextPart() ?: break
                    if ("filename=" in part.headers["Content-Disposition"].orEmpty()) uploaded = part.body.readByteArray()
                }
            }
            assertEquals(expected, sha256(uploaded))
            server.enqueue(MockResponse().setHeader("Content-Type", "image/png").setBody(Buffer().write(uploaded)))
            val base = server.url("/").toString().trimEnd('/')
            val request = Request.Builder().url(repository.buildFileDownloadUrl(12, base)).build()
            assertEquals("thumbnail", repository.buildFileThumbUrl(12, base, true).toHttpUrl().queryParameter("method"))
            OkHttpClient().newCall(request).execute().use { response -> assertEquals(expected, sha256(response.body!!.bytes())) }
            val download = server.takeRequest().requestUrl!!
            assertEquals("SYNO.Chat.Post.File", download.queryParameter("api"))
            assertEquals("get", download.queryParameter("method"))
            assertEquals("12", download.queryParameter("post_id"))
            assertEquals("fixture", download.queryParameter("_sid"))
        }
    }

    @Test fun previewFollowsChatImageFlagNotFilename() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"success":true,"data":{"sid":"fixture"}}"""))
            server.enqueue(MockResponse().setBody("""{"success":true,"data":{"posts":[
                {"post_id":1,"channel_id":42,"type":"file","file_props":{"name":"scan","is_image":true,"image":{"width":400,"height":1600}}},
                {"post_id":2,"channel_id":42,"type":"file","file_props":{"name":"incorrect.png","is_image":false}},
                {"post_id":3,"channel_id":42,"type":"file","file_props":{"name":"landscape","is_image":true,"image":{"width":1600,"height":400}}},
                {"post_id":4,"channel_id":42,"type":"file","file_props":{"name":"old","is_image":true}},
                {"post_id":5,"channel_id":42,"type":"text","message":"hi"}
            ]}}"""))
            server.start()
            val repo = repository(server)
            val posts = repo.listPosts(42)
            assertTrue(posts[0].isImage)
            assertFalse(posts[1].isImage)
            assertEquals(0.25f, posts[0].imageAspectRatio)
            assertEquals(4f, posts[2].imageAspectRatio)
            assertEquals(null, posts[3].imageAspectRatio)
            var previews = 0
            var downloads = 0
            val preview = { previews++; Unit }
            val download = { downloads++; Unit }
            for (i in listOf(0,2,3,4)) posts[i].openAttachment(preview,download)
            assertEquals(3,previews)
            assertEquals(0,downloads)
            posts[1].openAttachment(preview,download)
            assertEquals(1,downloads)
            val thumb = repo.buildFileThumbUrl(posts[0].postId, server.url("/").toString().trimEnd('/')).toHttpUrl()
            assertEquals("\"M\"", thumb.queryParameter("type"))
            assertEquals("1", thumb.queryParameter("post_id"))
            val full = repo.buildFileThumbUrl(posts[0].postId,server.url("/").toString().trimEnd('/'),expanded=true).toHttpUrl()
            assertEquals("thumbnail",full.queryParameter("method"))
            assertEquals("\"XL\"",full.queryParameter("type"))
            assertEquals("1",full.queryParameter("post_id"))
        }
    }
}
