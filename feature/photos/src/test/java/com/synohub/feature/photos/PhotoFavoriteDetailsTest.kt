package com.synohub.feature.photos

import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class PhotoFavoriteDetailsTest {
    @Test fun sameItemIdStaysInItsSpaceForFavoritesDetailsAndUpdates() = runBlocking {
        MockWebServer().use { server ->
            fun queue(data: String) = server.enqueue(MockResponse().setBody("""{"success":true,"data":$data}"""))
            queue("""{"sid":"test"}""")
            server.start()
            val store = object : ProfileRepository {
                override val profileFlow = MutableStateFlow<ServerProfile?>(ServerProfile())
                override fun load() = profileFlow.value
                override fun save(profile: ServerProfile) { profileFlow.value = profile }
                override fun clear() { profileFlow.value = null }
            }
            val registry = DsmApiRegistry().apply { loadFromJson("""{"success":true,"data":{
                "SYNO.Foto.Browse.Item":{"path":"entry.cgi","minVersion":1,"maxVersion":7},
                "SYNO.FotoTeam.Browse.Item":{"path":"entry.cgi","minVersion":1,"maxVersion":7},
                "SYNO.Foto.Browse.GeneralTag":{"path":"entry.cgi","minVersion":1,"maxVersion":2},
                "SYNO.FotoTeam.Browse.GeneralTag":{"path":"entry.cgi","minVersion":1,"maxVersion":2}
            }}""") }
            val endpoint = { server.url("/").toString().trimEnd('/') }
            val http = OkHttpClient()
            val session = DsmSessionManager(store, registry, endpoint, { http })
            val repo = PhotosRepository(DsmClient(registry, session, endpoint, { http }))
            session.refreshSession()
            server.takeRequest()
            for (space in PhotoSpace.entries) {
                val api = "${space.apiPrefix}.Browse.Item"
                queue("""{"list":[{"id":18,"filename":"fixture.jpg","filesize":99}]}""")
                val item = repo.nativeFavoritePage(space, offset = 60, limit = 60).single()
                val list = server.takeRequest().requestUrl!!
                assertEquals(api, list.queryParameter("api"))
                assertEquals("list", list.queryParameter("method"))
                assertEquals("true", list.queryParameter("favorite_only"))
                assertEquals("60", list.queryParameter("offset"))
                assertEquals(space, item.space)
                val team = space == PhotoSpace.SHARED
                val extra = if (team) ""","favorite":true""" else ""
                queue("""{"list":[{"id":18,"additional":{"rating":4,"description":"sample","tag":[{"id":9,"name":"样本"}],"exif":{"camera":"fixture","iso":"100"},
                    "resolution":{"width":4000,"height":3000}$extra}}]}""")
                val details = repo.photoDetails(item)
                assertFalse(details.favorite) // The original DSM team favorite is not a common marker.
                assertEquals(4, details.rating)
                assertEquals("sample", details.description)
                assertEquals(listOf(PhotoTag(9, "样本")), details.tags)
                assertTrue(details.rows.contains("相机" to "fixture"))
                assertTrue(details.rows.contains("分辨率" to "4000 × 3000"))
                val get = server.takeRequest().requestUrl!!
                assertEquals(api, get.queryParameter("api"))
                assertEquals("7", get.queryParameter("version"))
                assertEquals("get", get.queryParameter("method"))
                assertEquals("[18]", get.queryParameter("id"))
                assertTrue(get.queryParameter("additional")!!.contains("\"exif\""))
                if (!team) {
                    queue("{}")
                    repo.setFavorite(item, true)
                    val post = server.takeRequest()
                    val form = ("http://localhost/?" + post.body.readUtf8()).toHttpUrl()
                    assertEquals("POST", post.method)
                    assertEquals(api, form.queryParameter("api"))
                    assertEquals("set_favorite", form.queryParameter("method"))
                    assertEquals("[18]", form.queryParameter("id"))
                    assertEquals("true", form.queryParameter("favorite"))
                }
                fun nextEdit() = ("http://localhost/?" + server.takeRequest().body.readUtf8()).toHttpUrl()
                queue("""{"error_list":[]}""")
                repo.setPhotoRating(item, 0)
                val rating = nextEdit()
                assertEquals(api, rating.queryParameter("api"))
                assertEquals("0", rating.queryParameter("rating"))
                assertEquals("[18]", rating.queryParameter("id"))
                queue("""{"error_list":[]}""")
                repo.setPhotoDescription(item, """第一张 "原图" """.trimEnd())
                assertEquals(""""第一张 \"原图\""""", nextEdit().queryParameter("description"))
                queue("""{"tag":{"id":7,"name":"旅行"}}""")
                queue("""{"error_list":[]}""")
                val tag = repo.addPhotoTag(item, "旅行")
                assertEquals("${space.apiPrefix}.Browse.GeneralTag", nextEdit().queryParameter("api"))
                val add = nextEdit()
                assertEquals("add_tag", add.queryParameter("method"))
                assertEquals("[7]", add.queryParameter("tag"))
                queue("""{"error_list":[18]}""")
                try {
                    repo.removePhotoTag(item, tag)
                    fail("A per-item error is not a successful removal")
                } catch (_: java.io.IOException) { }
                assertEquals("remove_tag", nextEdit().queryParameter("method"))
            }
        }
    }
}
