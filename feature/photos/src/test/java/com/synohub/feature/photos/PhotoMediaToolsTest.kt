package com.synohub.feature.photos

import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.URLDecoder

class PhotoMediaToolsTest {
    private val item = PhotoItem(19, "example.tiff", 100, 0, "photo", "", 0, PhotoSpace.SHARED, unitId = 399)
    private fun repository(server: MockWebServer): PhotosRepository {
        val registry = DsmApiRegistry().apply {
            val entries = PhotoSpace.entries.joinToString(",") {
                """ "${it.apiPrefix}.Download":{"path":"entry.cgi","minVersion":1,"maxVersion":2},
                    "${it.apiPrefix}.Browse.Item":{"path":"entry.cgi","minVersion":1,"maxVersion":7} """
            }
            loadFromJson("""{"success":true,"data":{$entries}}""")
        }
        val profile = object : ProfileRepository {
            override val profileFlow = MutableStateFlow<ServerProfile?>(ServerProfile())
            override fun load() = profileFlow.value
            override fun save(profile: ServerProfile) { profileFlow.value = profile }
            override fun clear() { profileFlow.value = null }
        }
        val endpoint = { server.url("/").toString().removeSuffix("/") }
        val http = OkHttpClient()
        return PhotosRepository(DsmClient(registry, DsmSessionManager(profile, registry, endpoint, { http }), endpoint, { http }))
    }

    @Test fun optimizedJpegUsesItemNotUnitAndTheOriginalAlbumContext() = runTest {
        MockWebServer().use { server ->
            server.start()
            val repo = repository(server)
            val bytes = byteArrayOf(-1,-40,-1,-32,0,16)
            val album = item.copy(albumId = 8)
            val received = album.copy(receivedAlbum = true, receivedAccess = ReceivedPhotoAccess("mock-capability"))
            for (target in listOf(item, item.copy(space = PhotoSpace.PERSONAL), album, received)) {
                server.enqueue(MockResponse().setBody(Buffer().write(bytes)))
                val out = ByteArrayOutputStream()
                repo.exportJpeg(target, true, server.url("/").toString().trimEnd('/')) { out }
                assertArrayEquals(bytes, out.toByteArray())
                val request = server.takeRequest()
                assertEquals("POST", request.method)
                assertNull(request.requestUrl!!.query)
                val form = request.body.readUtf8().split('&').associate {
                    it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8")
                }
                assertEquals(if (target.albumId != null || target.space == PhotoSpace.PERSONAL) "SYNO.Foto.Download" else "SYNO.FotoTeam.Download", form["api"])
                assertEquals("2", form["version"])
                assertEquals("download", form["method"])
                assertEquals("[19]", form["item_id"])
                assertEquals("true", form["force_download"])
                assertEquals("\"optimized_jpeg\"", form["download_type"])
                assertEquals(if (target.albumId != null && !target.receivedAlbum) "8" else null, form["album_id"])
                assertEquals(if (target.receivedAlbum) "\"mock-capability\"" else null, form["passphrase"])
            }
            assertFalse(received.toString().contains("mock-capability"))
        }
    }

    @Test fun readingBrokenOrQueuedPreviewOnlyShowsStatusAndNeverChangesTheNasQueue() = runTest {
        MockWebServer().use { server ->
            server.start()
            val repo = repository(server)
            server.enqueue(MockResponse().setBody("""{"success":true,"data":{"sid":"fixture"}}"""))
            for ((target, xl) in listOf(item to "broken", item to "regenerating", item.copy(receivedAlbum = true, albumId = 8) to "broken")) {
                server.enqueue(MockResponse().setBody("""{"success":true,"data":{"list":[{"id":19,"additional":{"thumbnail":{"xl":"$xl"}}}]}}"""))
                val info = repo.photoDetails(target)
                assertFalse(info.jpegPreviewReady)
                assertEquals(if (xl == "broken") "生成失败" else "正在重新生成", info.rows.toMap()["大图预览"])
                assertEquals(xl == "broken" && !target.receivedAlbum, "重新生成" in info.rows.toMap())
            }
            server.takeRequest() // Login.
            repeat(3) {
                val request = server.takeRequest()
                assertEquals("GET", request.method)
                assertEquals("get", request.requestUrl!!.queryParameter("method"))
            }
            assertEquals(4, server.requestCount)
        }
    }

    @Test fun zeroCallsForIneligibleFilesAndNoWritesForAnOriginalReturnedInsteadOfJpeg() = runTest {
        MockWebServer().use { server ->
            server.start()
            val repo = repository(server)
            val endpoint = server.url("/").toString().trimEnd('/')
            val blocked = listOf(item.copy(filename = "a.GIF"), item.copy(filename = "a.webp"), item.copy(type = "video"),
                item.copy(receivedAlbum = true, albumId = 1), item.copy(allowDownload = false))
            for (row in blocked) assertTrue(runCatching { repo.exportJpeg(row, true, endpoint) { error("not opened") } }.isFailure)
            assertFalse(canExportJpeg(item, false))
            assertEquals(0, server.requestCount)
            for (response in listOf("II-tiff", """{"success":false,"error":{"code":105}}""")) {
                server.enqueue(MockResponse().setBody(response))
                var opened = false
                assertTrue(runCatching { repo.exportJpeg(item, true, endpoint) { opened = true; ByteArrayOutputStream() } }.isFailure)
                assertFalse(opened)
            }
        }
    }
}
