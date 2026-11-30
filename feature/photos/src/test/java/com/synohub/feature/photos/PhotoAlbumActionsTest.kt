package com.synohub.feature.photos

import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class PhotoAlbumActionsTest {
    @Test fun removingAnAlbumOrMembersNeverUsesAnOriginalFileApi() {
        assertEquals(AlbumCall("SYNO.Foto.Browse.Album", "delete", mapOf("id" to "[4]")), albumCall(AlbumAction.Delete(4)))
        assertEquals(AlbumCall("SYNO.Foto.Browse.NormalAlbum", "delete_item", mapOf("id" to "4", "item" to "[5,8]")),
            albumCall(AlbumAction.RemoveMembers(4, listOf(5,8,5))))
        assertEquals(mapOf("id" to "4", "id_item" to "9"), albumCall(AlbumAction.Cover(4,9)).params)
        assertEquals(AlbumCall("SYNO.Foto.Browse.Album", "set_name", mapOf("id" to "4", "name" to "\"true\"")),
            albumCall(AlbumAction.Rename(4,"true")))
    }

    @Test fun normalizedEditPreservesOtherConditionsAndTheirPolicies() {
        val raw = Json.parseToJsonElement("""{"user_id":0,"item_type":[0,2,3,4],"folder_filter":[{"id":3,"path":"/holiday"}],
            "time":[{"start_time":12}],"person":[{"id":81,"name":"test"}],"person_policy":"and",
            "keyword":["sea"],"keyword_policy":"and","rating":[2,5],"favorite":[true]}""").jsonObject
        val base = normalizedAlbumCondition(raw)
        val original = readAlbumRules(base)
        assertEquals(RuleMedia.PHOTO, original.media)
        assertEquals(setOf(2,5), original.ratings)
        assertTrue(original.matchAllWords && original.favorite)
        val saved = writeAlbumRules(base,0, original.copy(media = RuleMedia.VIDEO, keywords = "山\n海", favorite = false))
        assertEquals("[-2]", saved["item_type"].toString())
        assertEquals("[3]", saved["folder_filter"].toString())
        assertEquals("[81]", saved["person"].toString())
        assertEquals("and", saved.str("person_policy"))
        assertEquals(raw["time"], saved["time"])
        assertFalse(saved.containsKey("favorite"))
        assertEquals("""["山","海"]""", saved["keyword"].toString())
        assertThrows(IllegalStateException::class.java) { normalizedAlbumCondition(Json.parseToJsonElement("""{"unknown_field":[3]}""").jsonObject) }
    }

    @Test fun aGlobalAlbumCanContainDifferentLibrariesAndDifferentUnitAndItemIds() = runBlocking {
        val requests = CopyOnWriteArrayList<Map<String,String?>>()
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = if (request.method == "GET") request.requestUrl!! else ("http://fixture/?"+request.body.readUtf8()).toHttpUrl()
                val params = url.queryParameterNames.associateWith { url.queryParameter(it) }
                if (params["api"] != "SYNO.API.Auth") requests += params
                if (params["method"] == "create") {
                    val title = runCatching { Json.parseToJsonElement(params.getValue("name")!!) }.getOrNull()
                    if (title !is JsonPrimitive || !title.isString) {
                        return MockResponse().setBody("""{"success":false,"error":{"code":120,"errors":{"param":"name"}}}""")
                    }
                }
                val data = when(params["api"] to params["method"]) {
                    "SYNO.API.Auth" to "login" -> """{"sid":"fixture"}"""
                    "SYNO.Foto.Browse.Album" to "list" -> """{"list":[{"id":4,"type":"condition","name":"自动"}]}"""
                    "SYNO.Foto.Browse.Item" to "list" -> """{"list":[{"id":10,"owner_user_id":7,"additional":{"thumbnail":{"unit_id":30}}},
                        {"id":11,"owner_user_id":0,"additional":{"thumbnail":{"unit_id":31}}}]}"""
                    "SYNO.Foto.Browse.NormalAlbum" to "create" -> """{"album":{"id":2}}"""
                    "SYNO.Foto.Browse.ConditionAlbum" to "create" -> """{"album":{"id":3}}"""
                    else -> "{}"
                }
                return MockResponse().setBody("""{"success":true,"data":$data}""")
            }
        }
        server.start()
        try {
            val store = object : ProfileRepository {
                override val profileFlow = MutableStateFlow<ServerProfile?>(ServerProfile())
                override fun load() = profileFlow.value
                override fun save(profile: ServerProfile) {profileFlow.value = profile}
                override fun clear() {profileFlow.value = null}
            }
            val registry = DsmApiRegistry().apply {
                loadFromJson("""{"success":true,"data":{
                    "SYNO.Foto.Browse.Album":{"path":"entry.cgi","maxVersion":5},
                    "SYNO.Foto.Browse.Item":{"path":"entry.cgi","maxVersion":7},
                    "SYNO.Foto.Browse.NormalAlbum":{"path":"entry.cgi","maxVersion":2},
                    "SYNO.Foto.Browse.ConditionAlbum":{"path":"entry.cgi","maxVersion":4},
                    "SYNO.Foto.Download":{"path":"entry.cgi","maxVersion":2}}}""")
            }
            val base = { server.url("/").toString().removeSuffix("/") }
            val http = OkHttpClient()
            val client = DsmClient(registry,DsmSessionManager(store,registry,base,{http}),base,{http})
            val repo = PhotosRepository(client)
            assertEquals("condition", repo.listAlbums().single().type)
            val rows = repo.listItems(PhotoSpace.SHARED, 0, 20, 4)
            assertEquals(listOf(PhotoSpace.PERSONAL,PhotoSpace.SHARED), rows.map { it.space })
            assertEquals(listOf(30L,31L), rows.map { it.unitId })
            assertEquals("4", requests[1]["album_id"])
            val url = repo.downloadUrl(rows[1], base()).toHttpUrl()
            assertEquals("SYNO.Foto.Download", url.queryParameter("api"))
            assertEquals("4", url.queryParameter("album_id"))
            assertEquals("[11]", url.queryParameter("item_id"))
            assertEquals(2L, repo.createAlbum(" 2026 "))
            assertEquals("\"2026\"", requests.last()["name"])
            assertEquals("1", requests.last()["version"])
            assertFalse(requests.last().containsKey("item"))
            val escaped = "旅途 \"A\" & B\\C"
            assertEquals(2L, repo.createAlbum(escaped,rows))
            assertEquals(escaped, Json.parseToJsonElement(requests.last().getValue("name")!!).jsonPrimitive.content)
            repo.addItemsToAlbum(2,rows)
            assertEquals(listOf("[10,11]","[10,11]"),requests.takeLast(2).map {it["item"]})
            val condition = buildJsonObject { put("user_id", 0); put("item_type", buildJsonArray { add(-2) }) }
            assertEquals(3, repo.createConditionAlbum("null", condition).obj("album")!!.intVal("id"))
            assertEquals("\"null\"", requests.last()["name"])
            assertEquals("4", requests.last()["version"])
            assertEquals(condition, Json.parseToJsonElement(requests.last().getValue("condition")!!))
            assertTrue(runCatching { repo.deleteItems(PhotoSpace.SHARED, listOf(rows[1])) }.isFailure)
            assertEquals(6, requests.size)
        } finally { server.shutdown() }
    }
}
