package com.synohub.feature.photos

import com.synohub.core.dsm.DsmApiRegistry
import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.DsmException
import com.synohub.core.dsm.DsmSessionManager
import com.synohub.core.dsm.ProfileRepository
import com.synohub.core.dsm.ServerProfile
import java.net.URLDecoder
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoDeletionTest {
    @Test fun nativeDeleteSendsBothIdArraysAndWaitsForCompletionInBothSpaces() = runTest {
        MockWebServer().use { server ->
            server.start()
            val repo = photoRepository(server)
            server.accept("""{"sid":"fixture"}""")
            PhotoSpace.entries.forEachIndexed { index, space ->
                server.accept("""{"task_info":{"id":17,"status":"waiting"}}""")
                server.accept("""{"list":[{"id":17,"status":"processing","error":0,"skip":0}]}""")
                server.accept("""{"list":[{"id":17,"status":"done","error":0,"skip":0}]}""")

                repo.deleteItems(space, listOf(item(space, 20), item(space, 21)))

                if (index == 0) assertEquals("login", server.recorded().form()["method"])
                val deletion = server.recorded()
                assertEquals("POST", deletion.method)
                assertEquals("${space.apiPrefix}.BackgroundTask.File", deletion.formValue("api"))
                assertEquals("1", deletion.formValue("version"))
                assertEquals("delete", deletion.formValue("method"))
                assertEquals("[20,21]", deletion.formValue("item_id"))
                assertEquals("[]", deletion.formValue("folder_id"))
                repeat(2) {
                    val status = server.recorded()
                    assertEquals("GET", status.method)
                    assertEquals("SYNO.Foto.BackgroundTask.Info", status.requestUrl?.queryParameter("api"))
                    assertEquals("get_status", status.requestUrl?.queryParameter("method"))
                    assertEquals("[17]", status.requestUrl?.queryParameter("id"))
                }
            }
        }
    }

    @Test fun aCompletedTaskWithFailuresIsNotReportedAsDeleted() = runTest {
        MockWebServer().use { server ->
            server.start()
            val repo = photoRepository(server)
            server.accept("""{"sid":"fixture"}""")
            server.accept("""{"task_info":{"id":17,"status":"waiting"}}""")
            server.accept("""{"list":[{"id":17,"status":"done","total":1,"completion":1,"error":1,"skip":0}]}""")
            val failed = runCatching { repo.deleteItems(PhotoSpace.PERSONAL, listOf(item(PhotoSpace.PERSONAL, 20))) }
            assertTrue(failed.exceptionOrNull() is IllegalStateException)
            assertEquals(3, server.requestCount)
        }
    }

    @Test fun aSharedPermissionErrorNeverRetriesThroughAnotherDeleteApi() = runTest {
        MockWebServer().use { server ->
            server.start()
            val repo = photoRepository(server)
            server.accept("""{"sid":"fixture"}""")
            server.enqueue(MockResponse().setBody("""{"success":false,"error":{"code":803}}"""))
            val failed = runCatching { repo.deleteItems(PhotoSpace.SHARED, listOf(item(PhotoSpace.SHARED, 20))) }
            assertEquals(803, (failed.exceptionOrNull() as? DsmException)?.code)
            assertEquals("login", server.recorded().form()["method"])
            assertEquals("SYNO.FotoTeam.BackgroundTask.File", server.recorded().form()["api"])
            assertNull(server.takeRequest(50, TimeUnit.MILLISECONDS))
        }
    }

    @Test fun olderApiUsesOnlyTheIdsOfTheSelectedOriginals() = runTest {
        MockWebServer().use { server ->
            server.start()
            val repo = photoRepository(server, background = false)
            server.accept("""{"sid":"fixture"}""")
            server.accept("""{"error_list":[]}""")
            repo.deleteItems(PhotoSpace.SHARED, listOf(item(PhotoSpace.SHARED, 20)))
            assertEquals("login", server.recorded().form()["method"])
            val deletion = server.recorded().form()
            assertEquals("SYNO.FotoTeam.Browse.Item", deletion["api"])
            assertEquals("delete", deletion["method"])
            assertEquals("[20]", deletion["id"])
            assertEquals(2, server.requestCount)
        }
    }

    private fun item(space: PhotoSpace, id: Long) = PhotoItem(id, "fixture-$id.jpg", 3, 0, "photo", "", 0, space)

    private fun MockWebServer.accept(data: String) =
        enqueue(MockResponse().setBody("""{"success":true,"data":$data}"""))

    private fun MockWebServer.recorded(): RecordedRequest = checkNotNull(takeRequest(2, TimeUnit.SECONDS))

    private fun RecordedRequest.form(): Map<String, String> = body.clone().readUtf8().split('&').associate {
        URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8")
    }

    private fun RecordedRequest.formValue(key: String): String? = form()[key]

    private fun photoRepository(server: MockWebServer, background: Boolean = true): PhotosRepository {
        val apis = buildList {
            add("SYNO.API.Auth")
            for (space in PhotoSpace.entries) {
                add("${space.apiPrefix}.Browse.Item")
                if (background) add("${space.apiPrefix}.BackgroundTask.File")
            }
            if (background) add("SYNO.Foto.BackgroundTask.Info")
        }.joinToString(",") { """"$it":{"path":"entry.cgi","minVersion":1,"maxVersion":3}""" }
        val registry = DsmApiRegistry().apply { loadFromJson("""{"success":true,"data":{$apis}}""") }
        val profiles = object : ProfileRepository {
            override val profileFlow = MutableStateFlow<ServerProfile?>(ServerProfile())
            override fun load() = profileFlow.value
            override fun save(profile: ServerProfile) { profileFlow.value = profile }
            override fun clear() { profileFlow.value = null }
        }
        val base = server.url("/").newBuilder().host("127.0.0.1").build().toString().removeSuffix("/")
        val http = OkHttpClient()
        val session = DsmSessionManager(profiles, registry, { base }, { http })
        return PhotosRepository(DsmClient(registry, session, { base }, { http }))
    }
}
