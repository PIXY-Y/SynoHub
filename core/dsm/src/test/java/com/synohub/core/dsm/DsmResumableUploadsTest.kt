package com.synohub.core.dsm

import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

private const val testChunkBytes = 4 * 1024 * 1024
private const val testTask = "86a2bef2-4818-482e-9877-c892abd9afb5"
private fun ByteArray.testSha() = MessageDigest.getInstance("SHA-256").digest(this)
    .joinToString("") { "%02x".format(it.toInt() and 255) }

class DsmResumableUploadsTest {
    @Test fun resumesFromNasOffsetAfterLosingACommittedChunkReply() = runBlocking {
        MockWebServer().use { server ->
            val original = ByteArray(testChunkBytes + 153) { ((it * 17 + it / 191) and 255).toByte() }
            val all = Buffer()
            val chunks = java.util.concurrent.CopyOnWriteArrayList<Long>()
            val expectedSHA = original.testSha()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.path?.startsWith("/webapi/") == true) return auth()
                    assertTrue(request.path?.endsWith("SynoHubOpenList/cloud.cgi") == true)
                    assertEquals("1", request.getHeader("X-SynoHub-Cloud"))
                    val binary = request.getHeader("Content-Type") == "application/octet-stream"
                    val payload = request.body
                    val arg = Json.parseToJsonElement(if (binary) payload.readUtf8LineStrict() else payload.readUtf8()).jsonObject
                    assertEquals("fixture-session", arg.str("sid"))
                    return when (arg.str("action")) {
                        "upload_capabilities" -> reply(200, """{"version":1,"chunk_bytes":$testChunkBytes}""")
                        "upload_begin" -> {
                            assertEquals(testTask, arg.str("task"))
                            assertEquals("/home/Photos/2026/12", arg.str("dir"))
                            assertEquals(expectedSHA, arg.str("sha256"))
                            assertNull(arg["overwrite"])
                            reply(200, receipt(all.size, original.size, "receiving"))
                        }
                        "upload_chunk" -> {
                            val offset = arg.str("offset").toLong()
                            assertEquals(all.size, offset)
                            assertFalse(arg.containsKey("name"))
                            val bytes = payload.readByteArray()
                            assertEquals(bytes.testSha(), arg.str("chunk_sha256"))
                            all.write(bytes)
                            chunks.add(offset)
                            if (offset == 0L) MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
                            else reply(200, receipt(all.size, original.size, "receiving"))
                        }
                        "upload_commit" -> {
                            assertEquals("旅行.jpg", arg.str("name"))
                            assertEquals(expectedSHA, all.snapshot().toByteArray().testSha())
                            reply(200, receipt(all.size, original.size, "committing"))
                        }
                        "upload_status" -> reply(200, receipt(all.size, original.size, "completed"))
                        else -> error("Unexpected command")
                    }
                }
            }
            val api = server.adapter()
            val spec = DsmUploadSpec(testTask, "/home/Photos/2026/12", "旅行.jpg", "image/jpeg", original.size.toLong(), expectedSHA)
            assertTrue(api.available())
            val firstProgress = mutableListOf<Long>()
            val first = runCatching { api.transfer(spec, { original.inputStream() }, firstProgress::add) }
            assertTrue(first.exceptionOrNull() is IOException)
            assertEquals(listOf(0L), firstProgress)
            val restoredProgress = mutableListOf<Long>()
            server.adapter().transfer(spec, { original.inputStream() }, restoredProgress::add)
            assertEquals(listOf(0L, testChunkBytes.toLong()), chunks)
            assertEquals(listOf(testChunkBytes.toLong(), original.size.toLong()), restoredProgress)
            assertArrayEquals(original, all.readByteArray())
        }
        Unit
    }

    @Test fun existingSpoolDoesNotOpenTheSourceAndDsmNameConflictIsPreserved() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(auth())
            server.enqueue(reply(200, receipt(3, 3, "receiving")))
            server.enqueue(reply(200, """{"offset":3,"total":3,"state":"failed","dsm_code":1805}"""))
            server.enqueue(reply(404, "null", "missing"))
            val api = server.adapter()
            val data = "NAS".toByteArray()
            val spec = DsmUploadSpec(testTask, "/home", "sample.bin", "application/octet-stream", data.size.toLong(), data.testSha())
            val failure = runCatching { api.transfer(spec, { fail("Fully stored spool should not reopen input"); data.inputStream() }) }
                .exceptionOrNull()
            assertTrue(failure is DsmException && failure.isUploadNameConflict)
            api.discard(spec.id)
            assertEquals(listOf("upload_begin", "upload_commit", "upload_discard"), server.actions(3))
        }
        Unit
    }

    @Test fun onlyUnsupportedCapabilityTakesFallback() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(auth())
            server.enqueue(reply(400, "null", "不支持此操作"))
            server.enqueue(reply(503, "null", "temporarily unavailable"))
            val api = server.adapter()
            assertFalse(api.available())
            assertTrue(runCatching { api.available() }.exceptionOrNull() is IOException)
            assertEquals(listOf("upload_capabilities", "upload_capabilities"), server.actions(2))
        }
        Unit
    }

    @Test fun zeroDsmCodePreservesTheRealProtocolErrorMessage() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(auth())
            server.enqueue(reply(200, """{"offset":3,"total":3,"state":"receiving","dsm_code":0}"""))
            server.enqueue(reply(200, """{"offset":3,"total":3,"state":"failed","dsm_code":0,"error":"spool hash mismatch"}"""))
            server.enqueue(reply(400, """{"dsm_code":0}""", "destination changed"))
            val api = server.adapter()
            val data = "NAS".toByteArray()
            val spec = DsmUploadSpec(testTask, "/home", "sample.bin", "application/octet-stream", data.size.toLong(), data.testSha())
            val failedStatus = runCatching { api.transfer(spec, { data.inputStream() }) }.exceptionOrNull()
            assertTrue(failedStatus is IOException && failedStatus.message == "spool hash mismatch")
            val failedCommand = runCatching { api.start(spec) }.exceptionOrNull()
            assertTrue(failedCommand is IOException && failedCommand.message == "destination changed")
        }
        Unit
    }

    @Test fun explicitExpiredPackageSessionRefreshesAndRetriesExactlyOnce() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(auth())
            server.enqueue(reply(401, "null", "expired"))
            server.enqueue(auth("renewed"))
            server.enqueue(reply(200, """{"offset":0,"total":1,"state":"receiving"}"""))
            val result = server.adapter().status(testTask)
            assertEquals(0L, result?.offset)
            val commands = (0 until 4).mapNotNull {
                val request = server.takeRequest(2, TimeUnit.SECONDS)!!
                if (request.path?.startsWith("/webapi/") == true) null
                else Json.parseToJsonElement(request.body.readUtf8()).jsonObject
            }
            assertEquals(listOf("fixture-session", "renewed"), commands.map { it.str("sid") })
            assertEquals(listOf("upload_status", "upload_status"), commands.map { it.str("action") })
        }
        Unit
    }

    private fun MockWebServer.actions(count: Int): List<String> {
        takeRequest(2, TimeUnit.SECONDS) // Login before the first gateway request.
        return (1..count).map {
            val request = takeRequest(2, TimeUnit.SECONDS)!!
            Json.parseToJsonElement(request.body.readUtf8()).jsonObject.str("action")
        }
    }

    private fun MockWebServer.adapter(): DsmResumableUploads {
        val base = url("/").newBuilder().host("127.0.0.1").build().toString().trimEnd('/')
        val profile = ServerProfile(name = "Fixture NAS", username = "fixture", password = "fixture-password")
        val profiles = object : ProfileRepository {
            override val profileFlow = MutableStateFlow<ServerProfile?>(profile)
            override fun load() = profileFlow.value
            override fun save(profile: ServerProfile) { profileFlow.value = profile }
            override fun clear() { profileFlow.value = null }
        }
        val registry = DsmApiRegistry().apply {
            loadFromJson("""{"success":true,"data":{"SYNO.API.Auth":{"path":"entry.cgi","minVersion":1,"maxVersion":7}}}""")
        }
        val http = OkHttpClient()
        val session = DsmSessionManager(profiles, registry, { base }, { http })
        val client = DsmClient(registry, session, { base }, { http })
        return DsmResumableUploads(client, profile.storageNamespace())
    }
}

private fun auth(sid: String = "fixture-session") = MockResponse().setHeader("Content-Type", "application/json")
    .setBody("""{"success":true,"data":{"sid":"$sid"}}""")

private fun receipt(offset: Long, total: Int, state: String) = """{"offset":$offset,"total":$total,"state":"$state"}"""

private fun reply(code: Int, data: String, message: String = "") = MockResponse().setHeader("Content-Type", "application/json")
    .setBody("""{"code":$code,"data":$data,"message":"$message"}""")
