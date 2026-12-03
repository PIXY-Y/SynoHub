package com.synohub.feature.photos

import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit

class SharedFavoritesTest {
    private val team = PhotoItem(18, "fixture.jpg", 90, 0, "photo", "", 0, PhotoSpace.SHARED, unitId = 302)
    private val personal = team.copy(space = PhotoSpace.PERSONAL)

    @Test fun commonMarkerIsSharedButPersonalAndOriginalFavoritesAreNotPublished() = runBlocking {
        Fixture(89).use { nas -> Fixture(76).use { otherNas ->
            val alice = nas.client("alice"); val bob = nas.client("bob"); val guest = nas.client("guest")
            val elsewhere = otherNas.client("alice")
            assertEquals(listOf(18L), alice.nativeFavoritePage(PhotoSpace.SHARED, 0, 30).map { it.id })
            assertTrue(alice.favoritePage(PhotoSpace.SHARED, 0, 30).isEmpty())
            assertFalse(alice.photoDetails(team).favorite)
            assertEquals(0, nas.writes)
            alice.setFavorite(personal, true)
            assertTrue(alice.photoDetails(personal).favorite)
            assertTrue(bob.favoritePage(PhotoSpace.PERSONAL, 0, 30).isEmpty())

            alice.setFavorite(team.copy(albumId = 704), true)
            assertEquals(listOf(18L), bob.favoritePage(PhotoSpace.SHARED, 0, 30).map { it.id })
            assertTrue(bob.favoritePage(PhotoSpace.SHARED, 30, 30).isEmpty())
            assertTrue(bob.photoDetails(team).favorite)
            assertEquals(listOf(PhotoTag(7, "ordinary")), bob.photoDetails(team).tags)
            assertTrue(guest.favoritePage(PhotoSpace.SHARED, 0, 30).isEmpty())
            assertTrue(elsewhere.favoritePage(PhotoSpace.SHARED, 0, 30).isEmpty())
            // Tag IDs are local to each NAS; this fixture requires a different tag ID.
            elsewhere.setFavorite(team, true)
            bob.setFavorite(team, false)
            assertFalse(alice.photoDetails(team).favorite)
            assertTrue(elsewhere.photoDetails(team).favorite)
            assertTrue(alice.photoDetails(personal).favorite)
            assertEquals(listOf(18L), alice.nativeFavoritePage(PhotoSpace.SHARED, 0, 30).map { it.id })
        } }
    }

    @Test fun rejectsReceivedAlbumsPartialErrorsAndOrdinaryEditsToReservedMarker() = runBlocking {
        Fixture(89).use { nas ->
            val owner = nas.client("alice"); val viewer = nas.client("viewer")
            owner.setFavorite(team, true)
            assertTrue(viewer.photoDetails(team).favorite)
            expectFailure { viewer.setFavorite(team, false) }
            assertTrue(owner.photoDetails(team).favorite)
            expectFailure { viewer.setFavorite(personal, true) }
            val requests = nas.server.requestCount
            expectFailure { viewer.setFavorite(team.copy(albumId = 704, receivedAlbum = true), false) }
            expectFailure { viewer.setFavorite(personal.copy(albumId = 705, receivedAlbum = true), true) }
            expectFailure { viewer.addPhotoTag(team, SHARED_FAVORITE_TAG) }
            expectFailure { viewer.removePhotoTag(team, PhotoTag(89, SHARED_FAVORITE_TAG)) }
            assertEquals(requests, nas.server.requestCount)
        }
    }

    @Test fun simultaneousFirstFavoritesUseOneTagNameAndBothObserveTheMarker() = runBlocking {
        Fixture(89).use { nas ->
            nas.bothFirstReaders = CyclicBarrier(2)
            val alice = nas.client("alice"); val bob = nas.client("bob")
            val a = async { alice.setFavorite(team, true) }
            val b = async { bob.setFavorite(team, true) }
            a.await(); b.await()
            assertEquals(2, nas.creates.size)
            assertTrue(nas.creates.all { it == "\"$SHARED_FAVORITE_TAG\"" })
            assertTrue(alice.photoDetails(team).favorite)
            assertTrue(bob.photoDetails(team).favorite)
        }
    }

    @Test fun batchRemovalReportsOnlyConfirmedIdsAndRetainsEarlierChunksOnFailure() = runBlocking {
        Fixture(89).use { nas ->
            val repo = nas.client("alice")
            repo.setFavorite(team, true)
            val selected = (1L..53L).map { team.copy(id = it) }
            nas.bulkReplies.add("""{"error_list":[2,18]}""")
            nas.bulkReplies.add("error")
            assertEquals((1L..50L).toSet() - setOf(2L, 18L), repo.removeFavorites(selected))
            assertEquals(listOf((1L..50L).toList(), (51L..53L).toList()), nas.batches.toList())
            nas.bulkReplies.add("""{"error_list":[99]}""")
            expectFailure { repo.removeFavorites(selected.take(3)) }
            nas.bulkReplies.add("{}")
            assertEquals(setOf(1L, 2L), repo.removeFavorites(selected.take(2).map { it.copy(space = PhotoSpace.PERSONAL) }))
            val requests = nas.server.requestCount
            expectFailure { repo.removeFavorites(listOf(team, personal)) }
            expectFailure { repo.removeFavorites(listOf(team.copy(receivedAlbum = true))) }
            assertEquals(requests, nas.server.requestCount)
        }
    }

    private suspend fun expectFailure(block: suspend () -> Unit) {
        try { block(); fail("Expected the failed item to be reported") } catch (_: IOException) { }
    }

    // All data and accounts belong to this in-process DSM HTTP fixture.
    private class Fixture(val markerId: Int) : AutoCloseable {
        val server = MockWebServer()
        var writes = 0
        @Volatile private var markerExists = false
        @Volatile private var marked = false
        var bothFirstReaders: CyclicBarrier? = null
        val creates = ConcurrentLinkedQueue<String>()
        val bulkReplies = ConcurrentLinkedQueue<String>()
        val batches = ConcurrentLinkedQueue<List<Long>>()
        private val nativePersonal = mutableSetOf<String>()
        private val marker get() = """{"id":$markerId,"name":"$SHARED_FAVORITE_TAG"}"""
        private val fillers = (0..99).joinToString(",") { """{"id":${1000+it},"name":"tag-$it"}""" }
        private val item = """{"id":18,"filename":"fixture.jpg","additional":{"thumbnail":{"unit_id":302}}}"""

        init {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val wire = if (request.method == "POST") ("http://localhost/?" + request.body.readUtf8()).toHttpUrl()
                        else request.requestUrl!!
                    fun p(key: String) = wire.queryParameter(key)
                    val sid = p("_sid")
                    val method = p("method")
                    val api = p("api")
                    val team = api == "SYNO.FotoTeam.Browse.Item"
                    val tags = api == "SYNO.FotoTeam.Browse.GeneralTag"
                    val row = if (sid != "guest") item else ""
                    if (request.method == "POST" && method != "login") writes++
                    val data = when {
                        method == "login" -> """{"sid":"${p("account")}"}"""
                        tags && method == "list" && p("limit") == "100" -> when (p("offset")) {
                            "0" -> """{"list":[$fillers]}"""
                            "100" -> {
                                val current = if(markerExists) marker else ""
                                bothFirstReaders?.await(5, TimeUnit.SECONDS)
                                """{"list":[$current]}"""
                            }
                            else -> return MockResponse().setResponseCode(400)
                        }
                        tags && method == "create" && p("name") == "\"$SHARED_FAVORITE_TAG\"" -> {
                            creates.add(p("name")!!)
                            markerExists = true
                            """{"tag":$marker}"""
                        }
                        method == "list" && p("favorite_only") == "true" ->
                            """{"list":[${if (if(team) sid == "alice" else sid in nativePersonal) row else ""}]}"""
                        team && method == "list" && p("general_tag_id") == markerId.toString() ->
                            """{"list":[${if (marked && p("offset") == "0") row else ""}]}"""
                        method == "get" && p("id") == "[18]" ->
                            """{"list":[{"id":18,"additional":{"favorite":${if(team) sid == "alice" else sid in nativePersonal},
                            "tag":[{"id":7,"name":"ordinary"}${if(team && marked) ",$marker" else ""}]}}]}"""
                        team && method == "get_tag" && p("id") == "[18]" ->
                            """{"intersection":[${if(marked) marker else ""}]}"""
                        bulkReplies.isNotEmpty() &&
                            (team && method == "remove_tag" && p("tag") == "[$markerId]" ||
                                !team && method == "set_favorite" && p("favorite") == "false") -> {
                            batches.add(p("id")!!.removeSurrounding("[", "]").split(",").map(String::toLong))
                            bulkReplies.remove().also { if (it == "error")
                                return MockResponse().setBody("""{"success":false,"error":{"code":105}}""") }
                        }
                        !team && method == "set_favorite" && p("id") == "[18]" -> {
                            if (sid == "viewer") """{"error_list":[18]}""" else {
                                if (p("favorite") == "true") nativePersonal.add(sid!!) else nativePersonal.remove(sid)
                                "{}"
                            }
                        }
                        team && method in setOf("add_tag", "remove_tag") && p("id") == "[18]" && p("tag") == "[$markerId]" -> {
                            if (sid == "viewer") """{"error_list":[18]}""" else {
                                marked = method == "add_tag"
                                """{"error_list":[]}"""
                            }
                        }
                        else -> return MockResponse().setResponseCode(400)
                    }
                    return MockResponse().setBody("""{"success":true,"data":$data}""")
                }
            }
            server.start()
        }

        fun client(actor: String): PhotosRepository {
            val profiles = object : ProfileRepository {
                override val profileFlow = MutableStateFlow<ServerProfile?>(ServerProfile(username = actor))
                override fun load() = profileFlow.value
                override fun save(profile: ServerProfile) { profileFlow.value = profile }
                override fun clear() { profileFlow.value = null }
            }
            val registry = DsmApiRegistry().apply { loadFromJson("""{"success":true,"data":{
                "SYNO.Foto.Browse.Item":{"path":"entry.cgi","minVersion":1,"maxVersion":7},
                "SYNO.FotoTeam.Browse.Item":{"path":"entry.cgi","minVersion":1,"maxVersion":7},
                "SYNO.FotoTeam.Browse.GeneralTag":{"path":"entry.cgi","minVersion":1,"maxVersion":2}
            }}""") }
            val endpoint = { server.url("/").toString().trimEnd('/') }
            val http = OkHttpClient()
            return PhotosRepository(DsmClient(registry, DsmSessionManager(profiles, registry, endpoint, { http }), endpoint, { http }))
        }

        override fun close() = server.close()
    }
}
