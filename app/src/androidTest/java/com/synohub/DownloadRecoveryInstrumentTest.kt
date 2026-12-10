package com.synohub

import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import com.synohub.core.dsm.*
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class DownloadRecoveryInstrumentTest {
    @Test fun interruptedDownloadSurvivesManagerRestartUsesRangeAndDeletesStaging() = runBlocking {
        assumeTrue(Build.HARDWARE in setOf("goldfish", "ranchu"))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bytes = ByteArray(450_017) { ((it * 19 + it / 513) and 255).toByte() }
        val requestOffsets = java.util.concurrent.CopyOnWriteArrayList<Long>()
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val api = request.requestUrl?.queryParameter("api")
                    if (api != "SYNO.FileStation.Download") {
                        return MockResponse().setBody("""{"success":true,"data":{"sid":"fixture","did":"fixture"}}""")
                    }
                    val offset = request.getHeader("Range")?.removePrefix("bytes=")?.removeSuffix("-")?.toLongOrNull()
                    val response = MockResponse().setHeader("ETag", "\"frozen-data\"")
                        .setHeader("Content-Type", "application/octet-stream")
                    if (offset == null) return response.setBody(Buffer().write(bytes))
                        .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
                    check(request.getHeader("If-Range") == "\"frozen-data\"")
                    requestOffsets += offset
                    return response.setResponseCode(206).setHeader("Content-Range", "bytes $offset-${bytes.lastIndex}/${bytes.size}")
                        .setBody(Buffer().write(bytes.copyOfRange(offset.toInt(), bytes.size)))
                }
            }
            server.start()
            val base = server.url("/").toString().removeSuffix("/")
            val registry = DsmApiRegistry().apply { loadFromJson("""{"success":true,"data":{
                "SYNO.API.Auth":{"path":"entry.cgi","minVersion":1,"maxVersion":3},
                "SYNO.FileStation.Download":{"path":"entry.cgi","minVersion":1,"maxVersion":2}
            }}""") }
            val profile = ServerProfile(username = "resume-demo-${UUID.randomUUID()}", password = "fixture-only", lanHost = "demo.invalid")
            val profiles = object : ProfileRepository {
                override val profileFlow = MutableStateFlow<ServerProfile?>(profile)
                override fun save(profile: ServerProfile) { profileFlow.value = profile }
                override fun load() = profileFlow.value
                override fun clear() { profileFlow.value = null }
            }
            val http = OkHttpClient.Builder().retryOnConnectionFailure(false).build()
            val session = DsmSessionManager(profiles, registry, { base }, { http })
            session.refreshSession()
            val client = DsmClient(registry, session, { base }, { http })
            val url = client.buildDirectUrl("SYNO.FileStation.Download", 2, "download", mapOf("path" to "/fixture/file.bin"))
            val initial = TransferManager(context, client, OperationTaskCenter())
            val id = initial.enqueueDownload("resume-instrument-${UUID.randomUUID()}.bin", url, bytes.size.toLong())
            fun part(id: String) = File(context.filesDir, "transfer_parts/$id.part")
            suspend fun TransferManager.await(id: String, state: TransferStatus) = withTimeout(15_000) {
                tasks.first { list -> list.any { it.id == id && it.status == state } }.first { it.id == id }
            }
            val interrupted = initial.await(id, TransferStatus.PAUSED)
            assertTrue(interrupted.transferredBytes in 1 until bytes.size.toLong())
            assertEquals(interrupted.transferredBytes, part(id).length())
            initial.clearAll()
            val restored = TransferManager(context, client, OperationTaskCenter())
            restored.restorePendingTransfers()
            assertEquals(interrupted.transferredBytes, restored.await(id, TransferStatus.PAUSED).transferredBytes)
            restored.resumeDownload(id)
            val complete = restored.await(id, TransferStatus.COMPLETED)
            assertEquals(listOf(interrupted.transferredBytes), requestOffsets)
            val uri = android.net.Uri.parse(checkNotNull(complete.phoneOutput).locator)
            assertArrayEquals(bytes, context.contentResolver.openInputStream(uri)!!.use { it.readBytes() })
            assertFalse(part(id).exists())
            restored.removeWithDownloadedCopy(complete)

            val discardId = restored.enqueueDownload("discard-instrument-${UUID.randomUUID()}.bin", url, bytes.size.toLong())
            restored.await(discardId, TransferStatus.PAUSED)
            assertTrue(part(discardId).isFile)
            restored.discardDownload(discardId)
            assertFalse(part(discardId).exists())
            assertFalse(File(context.filesDir, "transfer_parts/$discardId.json").exists())
            assertFalse(restored.tasks.value.any { it.id == discardId })
        }
        Unit
    }
}

