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

    @Test fun transferEmitsIncrementalOnSendingProgressBeforeAck() = runBlocking {
        MockWebServer().use { server ->
            val payload = ByteArray(100 * 1024) { ((it * 13 + 7) and 255).toByte() }
            val expectedSHA = payload.testSha()
            val stored = Buffer()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.path?.startsWith("/webapi/") == true) return auth()
                    val binary = request.getHeader("Content-Type") == "application/octet-stream"
                    val body = request.body
                    val arg = Json.parseToJsonElement(if (binary) body.readUtf8LineStrict() else body.readUtf8()).jsonObject
                    return when (arg.str("action")) {
                        "upload_begin" -> reply(200, receipt(stored.size, payload.size, "receiving"))
                        "upload_chunk" -> {
                            stored.write(body.readByteArray())
                            reply(200, receipt(stored.size, payload.size, "receiving"))
                        }
                        "upload_commit" -> reply(200, receipt(stored.size, payload.size, "completed"))
                        else -> error("Unexpected action: ${arg.str("action")}")
                    }
                }
            }
            val api = server.adapter()
            val spec = DsmUploadSpec(testTask, "/home/Videos", "sample.mp4", "video/mp4", payload.size.toLong(), expectedSHA)
            val sending = mutableListOf<Long>()
            val acked = mutableListOf<Long>()
            api.transfer(spec, { payload.inputStream() }, onAcknowledged = acked::add, onSending = sending::add)
            assertTrue("Expected at least 6 sliced callbacks, got ${sending.size}", sending.size >= 6)
            assertEquals(sending.sorted(), sending)
            assertEquals(16 * 1024L, sending.first())
            assertEquals(payload.size.toLong(), sending.last())
            assertEquals(listOf(0L, payload.size.toLong()), acked)
        }
        Unit
    }

    @Test fun flexibleAdaptiveUploadStartsAt512KiBAndGracefulPauseStopsAtCommittedChunk() = runBlocking {
        MockWebServer().use { server ->
            val payload = ByteArray(1200 * 1024) { ((it * 29 + 3) and 255).toByte() }
            val expectedSHA = payload.testSha()
            val stored = Buffer()
            val chunkSizes = mutableListOf<Int>()
            var pauseRequested = false
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.path?.startsWith("/webapi/") == true) return auth()
                    val binary = request.getHeader("Content-Type") == "application/octet-stream"
                    val body = request.body
                    val arg = Json.parseToJsonElement(if (binary) body.readUtf8LineStrict() else body.readUtf8()).jsonObject
                    return when (arg.str("action")) {
                        "upload_capabilities" -> reply(200, """{"version":1,"chunk_bytes":$testChunkBytes,"flexible_chunk":true}""")
                        "upload_begin" -> reply(200, receipt(stored.size, payload.size, "receiving"))
                        "upload_chunk" -> {
                            assertEquals("true", arg.str("flexible"))
                            val bytes = body.readByteArray()
                            chunkSizes.add(bytes.size)
                            stored.write(bytes)
                            if (chunkSizes.size == 1) pauseRequested = true
                            reply(200, receipt(stored.size, payload.size, "receiving"))
                        }
                        "upload_commit" -> reply(200, receipt(stored.size, payload.size, "completed"))
                        else -> error("Unexpected action: ${arg.str("action")}")
                    }
                }
            }
            val api = server.adapter()
            assertEquals(DsmUploadCapabilities(testChunkBytes, true), api.capabilities())
            val spec = DsmUploadSpec(testTask, "/home/Videos", "flex.mp4", "video/mp4", payload.size.toLong(), expectedSHA)
            val acked = mutableListOf<Long>()
            val paused = runCatching {
                api.transfer(
                    spec,
                    { payload.inputStream() },
                    onAcknowledged = acked::add,
                    flexibleChunk = true,
                    shouldPauseAfterChunk = { pauseRequested }
                )
            }.exceptionOrNull()
            assertTrue("Expected CancellationException on graceful pause", paused is kotlinx.coroutines.CancellationException)
            assertEquals(listOf(512 * 1024), chunkSizes)
            assertEquals(listOf(0L, 512 * 1024L), acked)

            pauseRequested = false
            val resumedAcked = mutableListOf<Long>()
            server.adapter().transfer(
                spec,
                { payload.inputStream() },
                onAcknowledged = resumedAcked::add,
                flexibleChunk = true
            )
            assertEquals(payload.size.toLong(), resumedAcked.last())
            assertArrayEquals(payload, stored.readByteArray())
        }
        Unit
    }

    @Test fun commitRetriesTransient503BackpressureUntilAccepted() = runBlocking {
        MockWebServer().use { server ->
            val payload = "retry-commit".toByteArray()
            var commitCalls = 0
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.path?.startsWith("/webapi/") == true) return auth()
                    val binary = request.getHeader("Content-Type") == "application/octet-stream"
                    val arg = Json.parseToJsonElement(if (binary) request.body.readUtf8LineStrict() else request.body.readUtf8()).jsonObject
                    return when (arg.str("action")) {
                        "upload_begin" -> reply(200, receipt(0, payload.size, "receiving"))
                        "upload_chunk" -> reply(200, receipt(payload.size.toLong(), payload.size, "receiving"))
                        "upload_commit" -> {
                            commitCalls++
                            if (commitCalls <= 2) reply(503, "null", "NAS 正在保存其他上传，请稍后继续")
                            else reply(200, receipt(payload.size.toLong(), payload.size, "completed"))
                        }
                        else -> error("Unexpected action: ${arg.str("action")}")
                    }
                }
            }
            val api = server.adapter()
            val spec = DsmUploadSpec(testTask, "/home/Photos", "queued.jpg", "image/jpeg", payload.size.toLong(), payload.testSha())
            api.transfer(spec, { payload.inputStream() })
            assertEquals(3, commitCalls)
        }
        Unit
    }

    @Test fun retryableUploadIoErrorClassifiesTransientVsFatalErrors() {
        assertTrue(isRetryableUploadIoError(IOException("stream was reset: CANCEL")))
        assertFalse(isRetryableUploadIoError(java.io.FileNotFoundException("missing")))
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
