package com.synohub.feature.photos

import android.app.Application
import androidx.lifecycle.viewModelScope
import com.synohub.core.dsm.DsmApiRegistry
import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.DsmSessionManager
import com.synohub.core.dsm.ProfileRepository
import com.synohub.core.dsm.ServerProfile
import com.synohub.core.dsm.TransferManager
import com.synohub.core.player.VideoPosterModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

private class FakePhotosProfileRepo(initial: ServerProfile) : ProfileRepository {
    private val flow = MutableStateFlow<ServerProfile?>(initial)
    override val profileFlow: StateFlow<ServerProfile?> = flow
    override fun load(): ServerProfile? = flow.value
    override fun save(profile: ServerProfile) { flow.value = profile }
    override fun clear() { flow.value = null }
}

@OptIn(ExperimentalCoroutinesApi::class)
class PhotosSafetyTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun buildClient(server: MockWebServer): DsmClient {
        val apiInfo = """
            {
              "success": true,
              "data": {
                "SYNO.API.Auth": {"path": "entry.cgi", "minVersion": 1, "maxVersion": 7},
                "SYNO.FileStation.Upload": {"path": "entry.cgi", "minVersion": 2, "maxVersion": 3},
                "SYNO.Foto.Browse.Item": {"path": "entry.cgi", "minVersion": 1, "maxVersion": 4},
                "SYNO.FotoTeam.Browse.Item": {"path": "entry.cgi", "minVersion": 1, "maxVersion": 4},
                "SYNO.Foto.Browse.Album": {"path": "entry.cgi", "minVersion": 1, "maxVersion": 4}
              }
            }
        """.trimIndent()
        val registry = DsmApiRegistry().apply { loadFromJson(apiInfo) }
        val profile = ServerProfile(lanHost = server.hostName, lanPort = server.port, username = "u", password = "p")
        val okClient = OkHttpClient()
        val sessionManager = DsmSessionManager(
            profileRepository = FakePhotosProfileRepo(profile),
            apiRegistry = registry,
            baseUrlProvider = { "http://${server.hostName}:${server.port}" },
            httpClientProvider = { okClient }
        )
        return DsmClient(
            apiRegistry = registry,
            sessionManager = sessionManager,
            baseUrlProvider = { "http://${server.hostName}:${server.port}" },
            httpClientProvider = { okClient }
        )
    }

    private suspend fun withPhotosVm(server: MockWebServer, block: suspend (PhotosViewModel, TransferManager) -> Unit) {
        val client = buildClient(server)
        val app = object : Application() { override fun getApplicationContext() = this }
        val manager = TransferManager(app, client)
        val vm = PhotosViewModel(PhotosRepository(client), manager)
        try {
            block(vm, manager)
        } finally {
            // Uploads run on real IO, including their completion callbacks. Keep the mock server
            // and the installed Main dispatcher alive until callbacks and the VM's index jobs stop.
            withContext(NonCancellable) {
                try {
                    withContext(Dispatchers.IO) {
                        withTimeout(5_000) { manager.tasks.first { rows -> rows.none { it.isActive } } }
                    }
                } finally {
                    vm.viewModelScope.coroutineContext.job.cancelAndJoin()
                }
            }
        }
    }

    @Test
    fun `only eligible owned videos build a poster from the original stream`() {
        MockWebServer().use { server ->
            val client = buildClient(server)
            val repo = PhotosRepository(client)
            val base = server.url("/").toString().removeSuffix("/")
            val owned = PhotoItem(7,"holiday.mp4",1234,300,"video","thumb-v2",5,PhotoSpace.SHARED,unitId=91)
            // No Download endpoint: any attempt to build an original URL on these paths fails the test.
            client.apiRegistry.loadFromJson("""{"success":true,"data":{"SYNO.FotoTeam.Thumbnail":{"path":"entry.cgi","maxVersion":2}}}""")
            for (item in listOf(owned.copy(receivedAlbum=true,albumId=40),
                owned.copy(receivedAlbum=true,allowDownload=false,albumId=40),owned.copy(allowDownload=false),owned.copy(type="photo"))) {
                val thumb = (repo.thumbnailModel(item,false,base) as String).toHttpUrl()
                assertEquals("SYNO.FotoTeam.Thumbnail",thumb.queryParameter("api"))
                assertEquals(item.albumId?.toString(),thumb.queryParameter("album_id"))
            }
            client.apiRegistry.loadFromJson("""{"success":true,"data":{"SYNO.FotoTeam.Download":{"path":"entry.cgi","maxVersion":2},"SYNO.FotoTeam.Thumbnail":{"path":"entry.cgi","maxVersion":2}}}""")
            val model = repo.thumbnailModel(owned,false,base) as VideoPosterModel
            assertEquals("SYNO.FotoTeam.Download",model.streamUrl.toHttpUrl().queryParameter("api"))
            assertEquals("[91]",model.streamUrl.toHttpUrl().queryParameter("unit_id"))
            assertEquals("SYNO.FotoTeam.Thumbnail",model.serverThumbnail!!.toHttpUrl().queryParameter("api"))
            assertEquals(1234L,model.sizeBytes)
            assertEquals("thumb-v2",model.revision)
        }
    }

    @Test
    fun `picker destination controls upload path and never overwrites existing media`() = runTest {
        val uploads = LinkedBlockingQueue<String>()
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val body = request.body.readUtf8()
                    if ("SYNO.FileStation.Upload" in body) uploads.put(body)
                    val data = if ("method=login" in body) """{"sid":"S1"}""" else """{"list":[]}"""
                    return MockResponse().setBody("""{"success":true,"data":$data}""")
                }
            }
            server.start()
            withPhotosVm(server) { vm, _ ->
                val photo = PickedMedia("fixture.jpg", "image/jpeg", 1, java.time.YearMonth.of(2025, 2)) { byteArrayOf(7).inputStream() }

                // Shared is the captured picker destination, even though the VM currently shows Personal.
                for ((space, folder) in listOf(PhotoSpace.SHARED to "/photo/PhotoLibrary/2025/02", PhotoSpace.PERSONAL to "/home/Photos/PhotoLibrary/2025/02")) {
                    vm.enqueueMedia(space, listOf(photo))
                    val body = checkNotNull(uploads.poll(5, TimeUnit.SECONDS))
                    fun field(name: String) = body.substringAfter("name=\"$name\"")
                        .substringAfter("\r\n\r\n").substringBefore("\r\n")
                    assertEquals(folder, field("path"))
                    // No overwrite parameter: DSM must report a name collision, not silently skip or replace.
                    assertFalse(body.lineSequence().any { it.startsWith("Content-Disposition:", ignoreCase = true) && it.split(';').any { param -> param.trim() == "name=\"overwrite\"" } })
                    assertTrue(body.contains("filename=\"fixture.jpg\""))
                }
            }
        }
    }

    @Test
    fun `confirmed manual uploads invalidate only their space and failed uploads do not refresh`() = runTest {
        val indexed = java.util.concurrent.atomic.AtomicBoolean(false)
        val chosen = LinkedBlockingQueue<String>()
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val body = request.body.readUtf8()
                    if ("SYNO.FileStation.Upload" in body) {
                        chosen.put(body.substringAfter("name=\"path\"").substringAfter("\r\n\r\n").substringBefore("\r\n"))
                        if ("rejected.jpg" in body) return MockResponse().setBody("""{"success":false,"error":{"code":407}}""")
                        indexed.set(true)
                    }
                    val data = when {
                        "method=login" in body -> """{"sid":"S1"}"""
                        request.requestUrl?.queryParameter("api") == "SYNO.FotoTeam.Browse.Item" && indexed.get() ->
                            """{"list":[{"id":75,"filename":"ok.jpg","filesize":1,"time":1,"type":"photo"}]}"""
                        else -> """{"list":[]}"""
                    }
                    return MockResponse().setBody("""{"success":true,"data":$data}""")
                }
            }
            server.start()
            withPhotosVm(server) { vm, manager ->
                fun upload(space: PhotoSpace, name: String, folder: String = space.uploadFolder) {
                    vm.enqueueMedia(space, listOf(PickedMedia(name, "image/jpeg", 1L) { byteArrayOf(42).inputStream() }), folder)
                }
                fun awaitUpload(name: String, status: com.synohub.core.dsm.TransferStatus) = runBlocking {
                    withTimeout(5000) { manager.tasks.first { rows -> rows.any { it.name == name && it.status == status } } }
                }
                // Picker was opened in Shared but the screen now shows Personal.
                upload(PhotoSpace.SHARED, "other.jpg")
                awaitUpload("other.jpg", com.synohub.core.dsm.TransferStatus.COMPLETED)
                assertEquals("/photo", chosen.poll(1, TimeUnit.SECONDS))
                assertEquals(0L, vm.uiState.value.uploadRevision)
                vm.selectSpace(PhotoSpace.SHARED)
                indexed.set(false)
                upload(PhotoSpace.SHARED, "rejected.jpg")
                awaitUpload("rejected.jpg", com.synohub.core.dsm.TransferStatus.FAILED)
                assertEquals("/photo", chosen.poll(1, TimeUnit.SECONDS))
                assertEquals(0L, vm.uiState.value.uploadRevision)
                upload(PhotoSpace.SHARED, "ok.jpg", "/photo/Family/2026")
                awaitUpload("ok.jpg", com.synohub.core.dsm.TransferStatus.COMPLETED)
                assertEquals("/photo/Family/2026", chosen.poll(1, TimeUnit.SECONDS))
                runBlocking {
                    withTimeout(5000) { vm.uiState.first { it.uploadRevision > 0 && it.items.any { row -> row.filename == "ok.jpg" } } }
                }
            }
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun `deleteItems rejects items belonging to another PhotoSpace`() = runTest {
        val server = MockWebServer().apply { start() }
        val repo = PhotosRepository(buildClient(server))
        try {
            val personalItem = PhotoItem(
                id = 42L,
                filename = "personal.jpg",
                filesize = 100L,
                timeEpochSec = 1000L,
                type = "photo",
                cacheKey = "",
                durationSec = 0,
                space = PhotoSpace.PERSONAL
            )
            repo.deleteItems(PhotoSpace.SHARED, listOf(personalItem))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `late Personal response is dropped after switching to Shared Space`() = runTest {
        val server = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.path.orEmpty()
                    val body = request.body.readUtf8()
                    return when {
                        "method=login" in body -> MockResponse().setBody("""{"success":true,"data":{"sid":"S1"}}""")
                        "SYNO.Foto.Browse.Item" in path -> {
                            MockResponse()
                                .setBodyDelay(350, TimeUnit.MILLISECONDS)
                                .setBody("""{"success":true,"data":{"list":[{"id":101,"filename":"personal_old.jpg","filesize":10,"time":100,"type":"photo"}]}}""")
                        }
                        "SYNO.FotoTeam.Browse.Item" in path -> {
                            MockResponse()
                                .setBody("""{"success":true,"data":{"list":[{"id":202,"filename":"shared_new.jpg","filesize":20,"time":200,"type":"photo"}]}}""")
                        }
                        else -> MockResponse().setBody("""{"success":true,"data":{"list":[]}}""")
                    }
                }
            }
            start()
        }

        server.use {
            withPhotosVm(server) { vm, _ ->
                vm.selectSpace(PhotoSpace.SHARED)
                Thread.sleep(500)

                val state = vm.uiState.value
                assertEquals(PhotoSpace.SHARED, state.space)
                assertTrue(state.items.none { it.space == PhotoSpace.PERSONAL })
                assertEquals(listOf(202L), state.items.map { it.id })
            }
        }
    }
}
