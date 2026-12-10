package com.synohub

import android.net.Uri
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import com.synohub.core.dsm.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Tests the Android queue, disk-backed sources, route wire and session restoration against an isolated NAS fixture. */
class UploadRecoveryInstrumentTest {
    @Test fun resumeUploadAfterRecreatingManagerThenDiscardAnotherPendingUpload() = runBlocking {
        assumeTrue(Build.HARDWARE in setOf("goldfish", "ranchu"))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val chunkSize = 4 * 1024 * 1024
        val input = ByteArray(chunkSize + 77) { ((it * 23 + it / 129) and 255).toByte() }
        val fakeNas = LocalReceiver()
        MockWebServer().use { server ->
            server.dispatcher = fakeNas
            server.start()
            val base = server.url("/").newBuilder().host("127.0.0.1").build().toString().removeSuffix("/")
            val registry = DsmApiRegistry().apply { loadFromJson("""{"success":true,"data":{
                "SYNO.API.Auth":{"path":"entry.cgi","minVersion":1,"maxVersion":3}
            }}""") }
            val original = ServerProfile(username = "upload-fixture-${UUID.randomUUID()}", password = "fixture-only", lanHost = "demo.invalid")
            val profiles = object : ProfileRepository {
                override val profileFlow = MutableStateFlow<ServerProfile?>(original)
                override fun save(profile: ServerProfile) { profileFlow.value = profile }
                override fun load() = profileFlow.value
                override fun clear() { profileFlow.value = null }
            }
            val http = OkHttpClient.Builder().retryOnConnectionFailure(false).build()
            val session = DsmSessionManager(profiles, registry, { base }, { http })
            session.refreshSession()
            val client = DsmClient(registry, session, { base }, { http })
            fun taskSource(id: String) = File(context.filesDir, "upload_parts/$id.source")
            suspend fun TransferManager.await(id: String, state: TransferStatus) = withTimeout(25_000) {
                tasks.first { list -> list.any { it.id == id && it.status == state } }.first { it.id == id }
            }
            fun TransferManager.submit() = enqueueUpload("/Fixture", "demo.bin", "application/octet-stream",
                input.size.toLong(), sourceUri = Uri.parse("content://fixture.only/temporary"), openStream = { input.inputStream() })
            val first = TransferManager(context, client, OperationTaskCenter())
            val id = first.submit()
            assertEquals(chunkSize.toLong(), first.await(id, TransferStatus.PAUSED).transferredBytes)
            assertTrue(taskSource(id).isFile)
            first.clearAll()
            val restarted = TransferManager(context, client, OperationTaskCenter())
            restarted.restorePendingTransfers()
            assertEquals(chunkSize.toLong(), restarted.await(id, TransferStatus.PAUSED).transferredBytes)
            restarted.resumeUpload(id)
            assertEquals(input.size.toLong(), restarted.await(id, TransferStatus.COMPLETED).transferredBytes)
            assertEquals(listOf(0L, chunkSize.toLong(), chunkSize.toLong()), fakeNas.offsets[id])
            assertArrayEquals(input, fakeNas.done[id])
            assertFalse(taskSource(id).exists())

            val delete = restarted.submit()
            restarted.await(delete, TransferStatus.PAUSED)
            assertTrue(taskSource(delete).isFile)
            restarted.discardCheckpoint(delete)
            assertFalse(restarted.tasks.value.any { it.id == delete })
            assertFalse(taskSource(delete).exists())
            assertFalse(File(context.filesDir, "upload_parts/$delete.json").exists())
            assertTrue(delete in fakeNas.discarded)
            assertArrayEquals(input, fakeNas.done[id])
        }
        Unit
    }

    private class LocalReceiver : Dispatcher() {
        data class Part(val total: Long, val sha: String, val bytes: ByteArrayOutputStream = ByteArrayOutputStream(),
                        var interrupted: Boolean = false)
        private val open = mutableMapOf<String, Part>()
        val offsets = java.util.concurrent.ConcurrentHashMap<String, List<Long>>()
        val done = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()
        val discarded = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        private fun reply(content: String) = MockResponse().setHeader("Content-Type", "application/json")
            .setBody("""{"code":200,"data":$content}""")

        @Synchronized override fun dispatch(request: RecordedRequest): MockResponse {
            if (request.path?.startsWith("/webapi/") == true)
                return MockResponse().setBody("""{"success":true,"data":{"sid":"upload-test","did":"fixture"}}""")
            check(request.path == "/webman/3rdparty/SynoHubOpenList/cloud.cgi")
            check(request.getHeader("X-SynoHub-Cloud") == "1")
            val body = request.body.clone()
            val isChunk = request.getHeader("Content-Type") == "application/octet-stream"
            val data = Json.parseToJsonElement(if (isChunk) body.readUtf8LineStrict() else body.readUtf8()).jsonObject
            check(data.str("sid") == "upload-test")
            val id = data.str("task")
            fun status(p: Part) = reply("""{"state":"receiving","offset":${p.bytes.size()},"total":${p.total}}""")
            return when (data.str("action")) {
                "upload_capabilities" -> reply("""{"version":1,"chunk_bytes":4194304}""")
                "upload_begin" -> {
                    check(data.str("name") == "demo.bin" && data.str("dir") == "/Fixture")
                    status(open.getOrPut(id) { Part(data.longVal("size"), data.str("sha256")) })
                }
                "upload_status" -> open[id]?.let(::status) ?: MockResponse().setHeader("Content-Type","application/json")
                    .setBody("""{"code":404,"message":"missing"}""")
                "upload_chunk" -> {
                    val p = checkNotNull(open[id])
                    val at = data.longVal("offset")
                    check(at == p.bytes.size().toLong())
                    offsets[id] = offsets[id].orEmpty() + at
                    if (at > 0L && !p.interrupted) {
                        p.interrupted = true
                        MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
                    } else {
                        val bytes = body.readByteArray()
                        check(sha(bytes) == data.str("chunk_sha256"))
                        p.bytes.write(bytes)
                        status(p)
                    }
                }
                "upload_commit" -> {
                    val p = checkNotNull(open.remove(id))
                    val bytes = p.bytes.toByteArray()
                    check(bytes.size.toLong() == p.total && sha(bytes) == p.sha)
                    done[id] = bytes
                    reply("""{"state":"completed","offset":${p.total},"total":${p.total}}""")
                }
                "upload_discard" -> {
                    open.remove(id)
                    discarded.add(id)
                    reply("{}")
                }
                else -> error("Unexpected test request")
            }
        }
        private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}

