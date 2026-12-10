package com.synohub.feature.files

import com.synohub.core.dsm.DsmApiRegistry
import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.DsmSessionManager
import com.synohub.core.dsm.ProfileRepository
import com.synohub.core.dsm.ServerProfile
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Test

class FileRecycleClientTest {
    @Test fun onlyConfirmedTrashAndRestoreRowsNotifyTheLibrary() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val base = server.url("/").newBuilder().host("127.0.0.1").build().toString().trimEnd('/')
            val registry = DsmApiRegistry().apply {
                loadFromJson("""{"success":true,"data":{"SYNO.API.Auth":{"path":"entry.cgi","minVersion":1,"maxVersion":7}}}""")
            }
            val profiles = object : ProfileRepository {
                override val profileFlow = MutableStateFlow<ServerProfile?>(ServerProfile(username = "tester"))
                override fun load() = profileFlow.value
                override fun save(profile: ServerProfile) { profileFlow.value = profile }
                override fun clear() { profileFlow.value = null }
            }
            val http = OkHttpClient()
            val session = DsmSessionManager(profiles, registry, { base }, { http })
            val client = DsmClient(registry, session, { base }, { http })
            val owner = checkNotNull(session.gatewayAccountScope())
            val recycle = FileRecycleClient(client, owner, base)
            val a = "/home/Photos/first.jpg"
            val b = "/home/Photos/second.jpg"
            val c = "/home/Photos/third.jpg"
            server.enqueue(response("""{"success":true,"data":{"sid":"fixture"}}"""))
            server.enqueue(response("""{"code":200,"data":{"central_storage":true}}"""))
            recycle.verifyReady()
            server.enqueue(response("""{"code":200,"data":{"items":[{"id":"a","path":"$a","ok":true},{"id":"b","path":"$b","ok":true},{"path":"$c","ok":false,"error":"fixture denied"}]}}"""))
            val trashed = async(start = CoroutineStart.UNDISPATCHED) { client.libraryFileChanges.first() }
            val acknowledged = mutableListOf<Set<String>>()
            val result = recycle.trash(listOf(a, b, c)) { acknowledged.add(it) }
            assertEquals(FileRecycleResult(setOf(a, b), listOf(c), "fixture denied"), result)
            assertEquals(listOf(setOf(a, b)), acknowledged)
            assertEquals(DsmClient.LibraryFileChange(owner, setOf(a, b), restored = false), withTimeout(5_000) { trashed.await() })

            server.enqueue(response("""{"code":200,"data":{"items":[{"id":"a","path":"$a","ok":true},{"id":"b","path":"$b","ok":false,"error":"name occupied"}]}}"""))
            val restored = async(start = CoroutineStart.UNDISPATCHED) { client.libraryFileChanges.first() }
            recycle.restore(listOf("a", "b"))
            assertEquals(DsmClient.LibraryFileChange(owner, setOf(a), restored = true), withTimeout(5_000) { restored.await() })

            checkNotNull(server.takeRequest(2, TimeUnit.SECONDS)) // DSM auth
            val requests = List(3) { checkNotNull(server.takeRequest(2, TimeUnit.SECONDS)) }
            requests.forEach { assertEquals("/webman/3rdparty/SynoHubRecycle/recycle.cgi", it.path) }
            val data = requests.map { Json.parseToJsonElement(it.body.readUtf8()).jsonObject }
            assertEquals(recycleBody("paths", listOf(a, b, c))["paths"], data[1]["paths"])
            assertEquals(recycleBody("ids", listOf("a", "b"))["ids"], data[2]["ids"])
        }
    }

    private fun response(json: String) = MockResponse().addHeader("Content-Type", "application/json").setBody(json)
}
