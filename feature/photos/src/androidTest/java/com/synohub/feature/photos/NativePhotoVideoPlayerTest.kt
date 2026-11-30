package com.synohub.feature.photos

import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(UnstableApi::class)
class NativePhotoVideoPlayerTest {
    // Intercept both login and media locally; these tests never contact a NAS.
    private fun transport(onMedia: (Request) -> Unit = {}): OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
        if (request.method == "POST") response.code(200).message("OK")
            .body("""{"success":true,"data":{"sid":"fixture-session"}}""".toResponseBody("application/json".toMediaType())).build()
        else {
            onMedia(request)
            response.code(206).message("Partial Content").header("Content-Range", "bytes 2-4/10")
                .header("Content-Length","3").body(byteArrayOf(2,3,4).toResponseBody("video/mp4".toMediaType())).build()
        }
    }.build()

    @Test fun media3UsesTheActiveDsmSessionEndpointAndRangeForSeeking() = runBlocking {
        val mediaRequests = mutableListOf<Request>()
        val http = transport { mediaRequests += it }
        val profile = object : ProfileRepository {
            override val profileFlow = MutableStateFlow<ServerProfile?>(ServerProfile())
            override fun load() = profileFlow.value
            override fun clear() { profileFlow.value = null }
            override fun save(profile: ServerProfile) { profileFlow.value = profile }
        }
        val registry = DsmApiRegistry().apply { loadFromJson("""{"success":true,"data":{
            "SYNO.Foto.Download":{"path":"entry.cgi","minVersion":1,"maxVersion":2},
            "SYNO.FotoTeam.Download":{"path":"entry.cgi","minVersion":1,"maxVersion":2}}}""") }
        val base = "https://nas.invalid:5001"
        val session = DsmSessionManager(profile, registry, { base }, { http })
        session.refreshSession()
        val client = DsmClient(registry, session, { base }, { http })
        val repo = PhotosRepository(client)
        PhotoSpace.entries.forEach { space ->
            val url = repo.downloadUrl(PhotoItem(12L,"clip.mp4",10L,0L,"video","",0,space), base)
            val source = OkHttpDataSource.Factory(client.mediaCallFactory()).createDataSource()
            try {
                source.open(DataSpec.Builder().setUri(url).setPosition(2).setLength(3).build())
                val bytes = ByteArray(3)
                assertEquals(3, source.read(bytes, 0, bytes.size))
                assertArrayEquals(byteArrayOf(2,3,4), bytes)
            } finally { source.close() }
            val request = mediaRequests.last()
            assertEquals("bytes=2-4", request.header("Range"))
            assertEquals("nas.invalid", request.url.host)
            assertEquals("${space.apiPrefix}.Download", request.url.queryParameter("api"))
            assertEquals("[12]", request.url.queryParameter("unit_id"))
            assertEquals("fixture-session", request.url.queryParameter("_sid"))
        }
    }

    @Test fun fixtureVideoPlaysAndRemovingItsPageReleasesTheDecoder() {
        val present = mutableStateOf(true)
        // Two seconds of synthetic blue 640x360 H.264, generated with FFmpeg's color filter.
        val clip = InstrumentationRegistry.getInstrumentation().context.assets
            .open("native-playback-fixture.mp4").use { it.readBytes() }
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val start = request.header("Range")?.substringAfter("bytes=")?.substringBefore("-")?.toInt() ?: 0
            val bytes = clip.copyOfRange(start, clip.size)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(if (start == 0) 200 else 206).message("OK")
                .header("Content-Range", "bytes $start-${clip.size - 1}/${clip.size}")
                .header("Content-Length", "${bytes.size}")
                .body(bytes.toResponseBody("video/mp4".toMediaType())).build()
        }.build()
        var active: ExoPlayer? = null
        fun findPlayer(v: View): ExoPlayer? {
            if (v is PlayerView) return v.player as? ExoPlayer
            if (v is ViewGroup) for (i in 0 until v.childCount) findPlayer(v.getChildAt(i))?.let { return it }
            return null
        }
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent { if (present.value) NativeVideoSurface("https://nas.invalid/sample.mp4", http) }
            }
            fun awaitState(check: (ComponentActivity) -> Boolean) {
                val until = android.os.SystemClock.elapsedRealtime() + 10_000L
                do {
                    var matched = false
                    scenario.onActivity { matched = check(it) }
                    if (matched) return
                    Thread.sleep(50)
                } while (android.os.SystemClock.elapsedRealtime() < until)
                fail("Video player did not reach the expected state within 10s")
            }
            awaitState { activity ->
                active = findPlayer(activity.window.decorView)
                active?.let { it.videoSize.width == 640 && it.currentPosition > 0L } == true
            }
            scenario.onActivity { assertFalse(active!!.isReleased); present.value = false }
            awaitState { active!!.isReleased }
        }
    }
}
