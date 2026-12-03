package com.synohub

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import androidx.test.platform.app.InstrumentationRegistry
import coil.ImageLoader
import coil.disk.DiskCache
import coil.fetch.Fetcher
import coil.key.Keyer
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.synohub.core.player.PhotoThumbnailModel
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.MockResponse
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.UUID

class PhotoThumbnailFallbackTest {
    @Test fun generatedWebpThumbnailIsSampledAndCachedButCannotOverrideNasOrAccessDenial() = runBlocking {
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val dir=ctx.cacheDir.resolve("test-thumb-${UUID.randomUUID()}")
        MockWebServer().use { server ->
            val http=OkHttpClient()
            val thumbs=LocalPhotoThumbnails(http)
            val loader=ImageLoader.Builder(ctx).okHttpClient(http).memoryCache(null)
                .diskCache(DiskCache.Builder().directory(dir).build())
                .components { add(thumbs as Fetcher.Factory<PhotoThumbnailModel>);add(thumbs as Keyer<PhotoThumbnailModel>) }.build()
            val m=PhotoThumbnailModel(server.url("/thumb").toString(),server.url("/original").toString(),"rev",64)
            fun image(color:Int):MockResponse {
                val bmp=Bitmap.createBitmap(512,256,Bitmap.Config.ARGB_8888)
                bmp.eraseColor(color)
                val bytes=ByteArrayOutputStream().also { assertTrue(bmp.compress(Bitmap.CompressFormat.WEBP,95,it)) }.toByteArray()
                bmp.recycle()
                return MockResponse().setHeader("Content-Type","image/webp").setBody(Buffer().write(bytes))
            }
            suspend fun load() = (loader.execute(ImageRequest.Builder(ctx).data(m).size(64).allowHardware(false)
                .memoryCachePolicy(CachePolicy.DISABLED).build()) as? SuccessResult)?.drawable as? BitmapDrawable
            try {
                server.enqueue(MockResponse().setResponseCode(404));server.enqueue(image(Color.BLUE))
                val first=checkNotNull(load()).bitmap
                assertTrue(first.width<=64 && first.height<=64)
                assertTrue(Color.blue(first.getPixel(0,0))>220)
                assertEquals("/thumb",server.takeRequest().path);assertEquals("/original",server.takeRequest().path)
                server.enqueue(MockResponse().setResponseCode(404))
                assertNotNull(load());assertEquals(3,server.requestCount)
                server.enqueue(image(Color.RED))
                assertTrue(Color.red(checkNotNull(load()).bitmap.getPixel(0,0))>220)
                server.enqueue(MockResponse().setResponseCode(403))
                assertNull(load());assertEquals(5,server.requestCount)
            } finally { loader.shutdown(); dir.deleteRecursively() }
        }
    }
}
