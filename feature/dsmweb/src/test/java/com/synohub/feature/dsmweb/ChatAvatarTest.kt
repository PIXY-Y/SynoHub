package com.synohub.feature.dsmweb

import com.synohub.core.dsm.DsmApiRegistry
import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.DsmException
import com.synohub.core.dsm.DsmSessionManager
import com.synohub.core.dsm.ProfileRepository
import com.synohub.core.dsm.ServerProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MultipartReader
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

class ChatAvatarTest {
    private fun repository(server: MockWebServer): ChatRepository {
        val store = object : ProfileRepository {
            override val profileFlow = MutableStateFlow<ServerProfile?>(ServerProfile())
            override fun load() = profileFlow.value
            override fun save(profile: ServerProfile) { profileFlow.value = profile }
            override fun clear() { profileFlow.value = null }
        }
        val registry = DsmApiRegistry().apply {
            loadFromJson(
                """{"success":true,"data":{
                "SYNO.Chat.User":{"path":"entry.cgi","minVersion":1,"maxVersion":3},
                "SYNO.Chat.User.Avatar":{"path":"entry.cgi","minVersion":1,"maxVersion":1}
            }}"""
            )
        }
        val baseUrl = { server.url("/").toString().removeSuffix("/") }
        val http = OkHttpClient()
        val session = DsmSessionManager(store, registry, baseUrl, { http })
        return ChatRepository(DsmClient(registry, session, baseUrl, { http }))
    }

    @Test
    fun uploadAvatarPostsMultipartAvatarFieldToChatUserSet() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"success":true,"data":{"sid":"fixture"}}"""))
            server.enqueue(MockResponse().setBody("""{"success":true,"data":{}}"""))
            server.start()

            val repo = repository(server)
            val jpegBytes = byteArrayOf(-1, -40, -1, -32, 0, 16, 74, 70, 73, 70)
            repo.uploadAvatar("avatar.jpg", "image/jpeg", jpegBytes.size.toLong()) {
                jpegBytes.inputStream()
            }

            server.takeRequest() // DSM login
            val request = server.takeRequest()
            val url = request.requestUrl!!
            assertEquals("POST", request.method)
            assertEquals("/webapi/entry.cgi", url.encodedPath)
            assertEquals("SYNO.Chat.User", url.queryParameter("api"))
            assertEquals("3", url.queryParameter("version"))
            assertEquals("set", url.queryParameter("method"))
            assertEquals("fixture", url.queryParameter("_sid"))

            var fileParts = 0
            var otherFields = 0
            val boundary = request.getHeader("Content-Type")!!.substringAfter("boundary=")
            MultipartReader(request.body, boundary).use { reader ->
                while (true) {
                    val part = reader.nextPart() ?: break
                    val disposition = part.headers["Content-Disposition"]!!
                    if ("filename=" in disposition) {
                        assertEquals("""form-data; name="avatar"; filename="avatar.jpg"""", disposition)
                        assertEquals("image/jpeg", part.headers["Content-Type"])
                        assertArrayEquals(jpegBytes, part.body.readByteArray())
                        fileParts++
                    } else {
                        otherFields++
                    }
                }
            }
            assertEquals(1, fileParts)
            assertEquals(0, otherFields)
            assertEquals(2, server.requestCount)
        }
    }

    @Test
    fun removeAvatarPostsRemoveAvatarFlagToChatUserSet() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"success":true,"data":{"sid":"fixture"}}"""))
            server.enqueue(MockResponse().setBody("""{"success":true,"data":{}}"""))
            server.start()

            val repo = repository(server)
            repo.removeAvatar()

            server.takeRequest() // DSM login
            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/webapi/entry.cgi", request.requestUrl!!.encodedPath)
            val params = request.body.readUtf8().split("&").associate { pair ->
                val (k, v) = pair.split("=", limit = 2)
                URLDecoder.decode(k, StandardCharsets.UTF_8.name()) to
                    URLDecoder.decode(v, StandardCharsets.UTF_8.name())
            }
            assertEquals("SYNO.Chat.User", params["api"])
            assertEquals("3", params["version"])
            assertEquals("set", params["method"])
            assertEquals("fixture", params["_sid"])
            assertEquals("true", params["remove_avatar"])
            assertEquals(2, server.requestCount)
        }
    }

    @Test
    fun avatarUrlSupportsSizesAndZeroVersion() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val repo = repository(server)
            val baseUrl = server.url("/").toString().removeSuffix("/")

            val noAvatar = ChatUser(1L, "alice", "Alice", "human", "active", "#262626", 0L)
            assertNull(repo.avatarUrl(noAvatar, baseUrl))

            val withAvatar = noAvatar.copy(avatarVersion = 42L)
            val small = repo.avatarUrl(withAvatar, baseUrl)!!.toHttpUrl()
            assertEquals("S", small.queryParameter("type"))
            assertEquals("42", small.queryParameter("v"))
            assertEquals("1", small.queryParameter("user_id"))

            val large = repo.avatarUrl(withAvatar, baseUrl, size = "L")!!.toHttpUrl()
            assertEquals("L", large.queryParameter("type"))
            assertEquals("42", large.queryParameter("v"))
        }
    }

    @Test
    fun chatAvatarReadErrorDoesNotTriggerTwoFactorPrompt() {
        val ex = DsmException.fromCode(406, "SYNO.Chat.User")
        assertFalse(ex.requiresTwoFactor)
        assertEquals(406, ex.code)
        assertEquals("头像图片读取失败，请换一张 JPG/PNG 图片（SYNO.Chat.User，错误码 406）", ex.message)
    }
}
