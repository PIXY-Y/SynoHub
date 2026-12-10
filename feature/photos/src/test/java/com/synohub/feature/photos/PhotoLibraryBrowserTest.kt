package com.synohub.feature.photos

import com.synohub.core.dsm.DsmApiRegistry
import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.DsmSessionManager
import com.synohub.core.dsm.ProfileRepository
import com.synohub.core.dsm.ServerProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.net.URLDecoder
import org.junit.Test

class PhotoLibraryBrowserTest {
    @Test fun namesAndSingleItemTransfersUseTheSelectedSpaceAndSkipConflicts() = runTest {
        MockWebServer().use { server ->
            server.start()
            fun respond(data: String) = server.enqueue(MockResponse().setBody("""{"success":true,"data":$data}"""))
            fun form(): Map<String,String> {
                val r = server.takeRequest()
                assertEquals("POST", r.method)
                return r.body.readUtf8().split('&').associate {
                    it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8")
                }
            }
            val repo = repository(server)
            respond("""{"sid":"test"}""")
            for (space in PhotoSpace.entries) {
                val folder = LibraryEntry(space, 21, "A", true)
                val media = LibraryEntry(space, 43, "IMG.jpg", false)
                val dest = LibraryDestination(space, listOf(LibraryFolder(1, "/"), LibraryFolder(76, "/目标")))
                for (op in listOf(LibraryAction.CREATE, LibraryAction.RENAME)) {
                    respond("""{"folder":{"id":21}}""")
                    repo.nameLibraryEntry(op,folder,"新 & 名")
                    if (space == PhotoSpace.PERSONAL && op == LibraryAction.CREATE) server.takeRequest()
                    val p = form()
                    assertEquals("${space.apiPrefix}.Browse.Folder", p["api"])
                    assertEquals(if (op == LibraryAction.CREATE) "create" else "rename", p["method"])
                    assertEquals("21", p[if (op == LibraryAction.CREATE) "target_id" else "id"])
                    assertEquals("\"新 & 名\"", p["name"])
                }
                for (entry in listOf(folder, media)) for (op in listOf(LibraryAction.MOVE, LibraryAction.COPY)) {
                    respond("""{"task_info":{"id":17}}""")
                    assertEquals(17L, repo.transferLibraryEntry(op, entry, dest))
                    val p = form()
                    assertEquals("${space.apiPrefix}.BackgroundTask.File", p["api"])
                    assertEquals(if (op == LibraryAction.MOVE) "move" else "copy", p["method"])
                    assertEquals("76", p["target_folder_id"])
                    assertEquals(if (entry.folder) "[21]" else "[]", p["folder_id"])
                    assertEquals(if (entry.folder) "[]" else "[43]", p["item_id"])
                    assertEquals("\"skip\"", p["action"])
                }
                respond("""{"task_info":{"id":18}}""")
                assertEquals(18L, repo.transferLibraryEntries(LibraryAction.MOVE,
                    listOf(media, media.copy(id = 44, name = "second.jpg"), media), dest))
                val batch = form()
                assertEquals("${space.apiPrefix}.BackgroundTask.File", batch["api"])
                assertEquals("move", batch["method"])
                assertEquals("76", batch["target_folder_id"])
                assertEquals("[43,44]", batch["item_id"])
                assertEquals("[]", batch["folder_id"])
                assertEquals("\"skip\"", batch["action"])
                respond("""{"list":[{"id":43,"filename":"IMG.jpg","additional":{"folder":"/旅行"}}]}""")
                respond("""{}""")
                repo.nameLibraryEntry(LibraryAction.RENAME, media, "新.jpg")
                assertEquals("${space.apiPrefix}.Browse.Item", server.takeRequest().requestUrl!!.queryParameter("api"))
                val rename = form()
                assertEquals("SYNO.FileStation.Rename", rename["api"])
                assertEquals((if(space == PhotoSpace.PERSONAL) "/home/Photos" else "/photo") + "/旅行/IMG.jpg", rename["path"])
                assertEquals("新.jpg", rename["name"])
                val before = server.requestCount
                assertTrue(runCatching { repo.nameLibraryEntry(LibraryAction.CREATE, folder, "../escape") }.isFailure)
                assertTrue(runCatching { repo.transferLibraryEntry(LibraryAction.MOVE, folder, dest.copy(space = PhotoSpace.entries.first { it != space })) }.isFailure)
                assertTrue(runCatching { repo.transferLibraryEntry(LibraryAction.COPY, folder, dest.copy(trail = listOf(LibraryFolder(21,"/A"), LibraryFolder(8,"/A/B")))) }.isFailure)
                assertEquals(before, server.requestCount)
            }
            respond("""{"list":[{"id":17,"status":"done","completion":1,"error":0,"skip":1}]}""")
            assertEquals("目标已有同名项，已跳过", repo.libraryTaskResult(17))
            assertEquals("[17]", server.takeRequest().requestUrl!!.queryParameter("id"))
        }
    }
    private fun repository(server: MockWebServer): PhotosRepository {
        val entries = PhotoSpace.entries.flatMap { space ->
            listOf("Browse.Folder" to 2, "Browse.Item" to 7, "Search.Search" to 7, "BackgroundTask.File" to 1).map { (api, max) ->
                """"${space.apiPrefix}.$api":{"path":"entry.cgi","minVersion":1,"maxVersion":$max}"""
            }
        }.plus(""""SYNO.FileStation.Rename":{"path":"entry.cgi","minVersion":1,"maxVersion":2},"SYNO.Foto.BackgroundTask.Info":{"path":"entry.cgi","minVersion":1,"maxVersion":1}""").joinToString(",")
        val registry = DsmApiRegistry().apply { loadFromJson("""{"success":true,"data":{$entries}}""") }
        val profile = object : ProfileRepository {
            override val profileFlow = MutableStateFlow<ServerProfile?>(ServerProfile())
            override fun load() = profileFlow.value
            override fun save(profile: ServerProfile) { profileFlow.value = profile }
            override fun clear() { profileFlow.value = null }
        }
        val endpoint = { server.url("/").toString().removeSuffix("/") }
        val http = OkHttpClient()
        val session = DsmSessionManager(profile, registry, endpoint, { http })
        return PhotosRepository(DsmClient(registry, session, endpoint, { http }))
    }

    @Test fun personalAndSharedFoldersAndSearchUseTheirOwnNamespaceAndRoot() = runTest {
        MockWebServer().use { server ->
            fun respond(data: String) = server.enqueue(MockResponse().setBody("""{"success":true,"data":$data}"""))
            respond("""{"sid":"test"}""")
            server.start()
            val repo = repository(server)
            val keyword = "毕业 & 海边"
            PhotoSpace.entries.forEachIndexed { index, space ->
                val root = (index + 1L) * 10
                respond("""{"folder":{"id":$root,"name":"/"}}""")
                assertEquals(root, repo.libraryRoot(space))
                if (index == 0) server.takeRequest() // DSM session setup
                fun request(api: String, method: String, version: Int, vararg args: Pair<String, String>): okhttp3.HttpUrl {
                    val recorded = server.takeRequest()
                    assertEquals("GET", recorded.method)
                    return recorded.requestUrl!!.also { url ->
                        for ((field, value) in listOf("api" to "${space.apiPrefix}.$api", "method" to method, "version" to "$version") + args) {
                            assertEquals(field, value, url.queryParameter(field))
                        }
                    }
                }
                request("Browse.Folder", "get", 2, "id" to "0")
                respond("""{"list":[{"id":32,"name":"/旅行"}]}""")
                assertEquals(listOf(LibraryFolder(32, "/旅行")), repo.libraryFolders(space, root, 60))
                request("Browse.Folder", "list", 2, "id" to "$root", "offset" to "60")
                val media = """{"list":[{"id":7,"filename":"A.jpg","type":"photo","additional":{"thumbnail":{"cache_key":"v1"}}}]}"""
                respond(media)
                assertEquals(space, repo.libraryMedia(space, 32, "", 0).single().space)
                request("Browse.Item", "list", 7, "folder_id" to "32")
                respond(media)
                assertEquals("v1", repo.libraryMedia(space, 32, "", 0, limit = 4).single().cacheKey)
                request("Browse.Item", "list", 7, "folder_id" to "32", "limit" to "4", "offset" to "0")
                respond(media)
                assertEquals("A.jpg", repo.libraryMedia(space, null, keyword, 120).single().filename)
                val search = request("Search.Search", "list_item", 7, "keyword" to keyword, "offset" to "120", "limit" to "60")
                assertNull(search.queryParameter("folder_id"))
            }
        }
    }
}
