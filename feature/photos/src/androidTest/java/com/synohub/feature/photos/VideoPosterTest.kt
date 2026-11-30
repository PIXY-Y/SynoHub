package com.synohub.feature.photos

import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.synohub.core.player.loadVideoPoster
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.buffer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class VideoPosterTest {
    private val url = "https://nas.invalid/webapi/entry.cgi?_sid=fixture"

    @Test fun authenticatedRangesDecodeTheBlueH264FixtureWithoutFetchingTheWholeMovie() = runBlocking {
        val clip = InstrumentationRegistry.getInstrumentation().context.assets
            .open("native-playback-fixture.mp4").use { it.readBytes() }
        // One harmless top-level MP4 'free' atom stands in for a much larger video.
        val size = 4 * 1024 * 1024
        val bytes = ByteArray(size)
        clip.copyInto(bytes)
        java.nio.ByteBuffer.wrap(bytes, clip.size, 8).putInt(size - clip.size).put("free".toByteArray())
        val fetched = AtomicInteger()
        val ranges = mutableSetOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val r = chain.request()
            assertEquals("fixture", r.url.queryParameter("_sid"))
            val range = requireNotNull(r.header("Range"))
            val bounds = range.removePrefix("bytes=").split('-').map(String::toInt)
            val (first, last) = bounds
            assertTrue(last - first + 1 in 1..65536)
            assertTrue("duplicate Range", ranges.add(range))
            val slice = bytes.copyOfRange(first, last + 1)
            fetched.addAndGet(slice.size)
            Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(206).message("Partial Content")
                .header("Content-Range", "bytes $first-$last/$size")
                .body(slice.toResponseBody("video/mp4".toMediaType())).build()
        }.build()
        val poster = requireNotNull(loadVideoPoster(client, url, size.toLong()))
        try {
            assertEquals(384, poster.width)
            assertEquals(216, poster.height)
            val pixel = poster.getPixel(poster.width / 2, poster.height / 2)
            assertTrue("should be blue", Color.blue(pixel) > Color.red(pixel) + 64)
            assertTrue("bounded range reads", fetched.get() in 1..(2 * 1024 * 1024))
        } finally { poster.recycle() }
    }

    @Test fun ignoredOrMismatchedRangeNeverReadsOriginalBody() = runBlocking {
        for (code in listOf(200, 206)) {
            val reads = AtomicInteger()
            val requests = AtomicInteger()
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                requests.incrementAndGet()
                val untouched = object : ResponseBody() {
                    override fun contentType() = "video/mp4".toMediaType()
                    override fun contentLength() = 4L * 1024 * 1024
                    override fun source() = object : okio.ForwardingSource(Buffer()) {
                        override fun read(sink: Buffer, byteCount: Long): Long {
                            reads.incrementAndGet(); return super.read(sink, byteCount)
                        }
                    }.let { it.buffer() }
                }
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(code).message("fixture").header("Content-Range", "bytes 2-31/100").body(untouched).build()
            }.build()
            assertNull(loadVideoPoster(client, url, 4L * 1024 * 1024))
            assertEquals(1, requests.get())
            assertEquals(0, reads.get())
        }
    }
}
