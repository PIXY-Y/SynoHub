package com.synohub.feature.files

import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class FileArchiveTest {
    private val paths = listOf("/home/原稿,一.txt", "/home/folder")

    @Test fun compressesSelectedPathsWithRealFormatAndPasswordThenWaitsForDsmCompletion() = runBlocking {
        for (format in listOf(ArchiveFormat.ZIP, ArchiveFormat.SEVEN_Z)) MockWebServer().use { server ->
            fun ok(json: String) = server.enqueue(MockResponse().setBody("""{"success":true,"data":$json}"""))
            ok("""{"sid":"test"}""")
            ok("{}")
            ok("""{"taskid":"archive-task"}""")
            ok(if (format == ArchiveFormat.ZIP) """{"finished":false}""" else """{"finished":false,"progress":0.42}""")
            ok("""{"finished":true}""")
            val repo = repo(server)
            val password = if (format == ArchiveFormat.SEVEN_Z) """  你 "p" \ &+ """ else ""
            val task = repo.startArchive(paths, "/home", "原图", format, password)
            val progress = mutableListOf<Float?>()
            repo.awaitArchive(task) { progress += it }
            assertEquals(listOf(if (format == ArchiveFormat.ZIP) null else .42f), progress)
            server.takeRequest() // sign in
            val preflight = ("http://localhost/?" + server.takeRequest().body.readUtf8()).toHttpUrl()
            assertEquals("SYNO.FileStation.CheckPermission", preflight.queryParameter("api"))
            assertEquals("true", preflight.queryParameter("create_only"))
            assertNull(preflight.queryParameter("overwrite"))
            assertEquals("\"原图.${format.extension}\"", preflight.queryParameter("filename"))
            val start = server.takeRequest()
            assertEquals("POST", start.method)
            assertNull(start.requestUrl!!.queryParameter("password"))
            val request = ("http://localhost/?" + start.body.readUtf8()).toHttpUrl()
            assertEquals("SYNO.FileStation.Compress", request.queryParameter("api"))
            assertEquals("3", request.queryParameter("version"))
            assertEquals("start", request.queryParameter("method"))
            assertEquals(format.extension, request.queryParameter("format"))
            assertEquals(paths, Json.parseToJsonElement(request.queryParameter("path")!!).jsonArray.map { it.jsonPrimitive.content })
            assertEquals("/home/原图.${format.extension}", Json.parseToJsonElement(request.queryParameter("dest_file_path")!!).jsonPrimitive.content)
            if (password.isEmpty()) assertNull(request.queryParameter("password"))
            else assertEquals(password, Json.parseToJsonElement(request.queryParameter("password")!!).jsonPrimitive.content)
            repeat(2) {
                val status = server.takeRequest().requestUrl!!
                assertEquals("status", status.queryParameter("method"))
                assertEquals("\"archive-task\"", status.queryParameter("taskid"))
                assertNull(status.queryParameter("password"))
            }
        }
    }

    @Test fun existingDestinationOrMissingJobNeverReportsSuccess() = runBlocking {
        MockWebServer().use { server ->
            val repo = repo(server)
            server.enqueue(MockResponse().setBody("""{"success":true,"data":{"sid":"test"}}"""))
            server.enqueue(MockResponse().setBody("""{"success":false,"error":{"code":414}}"""))
            try { repo.startArchive(paths, "/home", "existing", ArchiveFormat.ZIP, ""); fail("existing archive") }
            catch (expected: DsmException) { assertEquals(414, expected.code) }
            assertEquals(2, server.requestCount)
            repeat(2) { server.enqueue(MockResponse().setBody("""{"success":true,"data":{}}""")) }
            try { repo.startArchive(paths, "/home", "new", ArchiveFormat.ZIP, ""); fail("missing task id") }
            catch (_: IOException) { }
            server.enqueue(MockResponse().setBody("""{"success":false,"error":{"code":1300}}"""))
            try { repo.awaitArchive("bad"); fail("failed job") } catch (e: DsmException) { assertEquals(1300, e.code) }
            assertNull(archiveName("../outside", ArchiveFormat.ZIP))
        }
    }

    private fun repo(server: MockWebServer): FileStationRepository {
        val profiles = object : ProfileRepository {
            override val profileFlow = MutableStateFlow<ServerProfile?>(ServerProfile())
            override fun load() = profileFlow.value
            override fun save(profile: ServerProfile) { profileFlow.value = profile }
            override fun clear() { profileFlow.value = null }
        }
        val registry = DsmApiRegistry().apply { loadFromJson("""{"success":true,"data":{
            "SYNO.FileStation.Compress":{"path":"entry.cgi","minVersion":1,"maxVersion":3},
            "SYNO.FileStation.CheckPermission":{"path":"entry.cgi","minVersion":1,"maxVersion":3}
        }}""") }
        val endpoint = { server.url("/").toString().trimEnd('/') }
        val http = OkHttpClient()
        return FileStationRepository(DsmClient(registry, DsmSessionManager(profiles, registry, endpoint, { http }), endpoint, { http }))
    }
}
