package com.synohub.feature.photos

import android.app.Application
import com.synohub.core.dsm.DsmApiRegistry
import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.DsmSessionManager
import com.synohub.core.dsm.ProfileRepository
import com.synohub.core.dsm.ServerProfile
import com.synohub.core.dsm.TransferManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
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
            val client = buildClient(server)
            val app = object : Application() { override fun getApplicationContext() = this }
            val vm = PhotosViewModel(PhotosRepository(client), TransferManager(app, client))
            val photo = PickedMedia("fixture.jpg", "image/jpeg", 1) { byteArrayOf(7).inputStream() }

            // Shared is the captured picker destination, even though the VM currently shows Personal.
            for ((space, folder) in listOf(PhotoSpace.SHARED to "/photo/SynoHub", PhotoSpace.PERSONAL to "/home/Photos/SynoHub")) {
                vm.enqueueMedia(space, listOf(photo))
                val body = checkNotNull(uploads.poll(5, TimeUnit.SECONDS))
                fun field(name: String) = body.substringAfter("name=\"$name\"")
                    .substringAfter("\r\n\r\n").substringBefore("\r\n")
                assertEquals(folder, field("path"))
                assertEquals("false", field("overwrite"))
                assertTrue(body.contains("filename=\"fixture.jpg\""))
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

        val client = buildClient(server)
        val repo = PhotosRepository(client)
        val fakeApp = object : Application() {
            override fun getApplicationContext() = this
        }
        val tm = TransferManager(fakeApp, client)
        val vm = PhotosViewModel(repo, tm)

        vm.selectSpace(PhotoSpace.SHARED)
        Thread.sleep(500)

        val state = vm.uiState.value
        assertEquals(PhotoSpace.SHARED, state.space)
        assertTrue(state.items.none { it.space == PhotoSpace.PERSONAL })
        assertEquals(listOf(202L), state.items.map { it.id })
        server.shutdown()
    }
}
