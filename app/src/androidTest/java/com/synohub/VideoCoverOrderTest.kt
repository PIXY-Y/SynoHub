package com.synohub

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil.ImageLoader
import coil.fetch.Fetcher
import coil.key.Keyer
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.synohub.core.player.VideoPosterModel
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.Proxy
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VideoCoverOrderTest {
    @Test fun nasCoverWinsWithoutOriginalAndMissingCoverUsesBoundedMovieRanges() = runBlocking {
        val instrument=InstrumentationRegistry.getInstrumentation()
        val context=instrument.targetContext
        // Synthetic red server photo and an original synthetic blue H.264 frame: distinguish the result by pixel, not flags.
        val source=Bitmap.createBitmap(32,24,Bitmap.Config.ARGB_8888)
        source.eraseColor(Color.RED)
        val red=ByteArrayOutputStream().also { assertTrue(source.compress(Bitmap.CompressFormat.JPEG,95,it)) }.toByteArray()
        source.recycle()
        fun rgba(pixel:Int)="rgba(${Color.red(pixel)},${Color.green(pixel)},${Color.blue(pixel)},${Color.alpha(pixel)})"
        val jpegCheck=BitmapFactory.decodeByteArray(red,0,red.size)
        val jpegColor=jpegCheck.getPixel(jpegCheck.width/2,jpegCheck.height/2);jpegCheck.recycle()
        assertTrue("invalid synthetic red JPEG: ${rgba(jpegColor)}", Color.red(jpegColor)>Color.blue(jpegColor)+80)
        val clip=instrument.context.assets.open("blue-h264-test.mp4").use{it.readBytes()}
        val size=4*1024*1024
        val movie=ByteArray(size)
        clip.copyInto(movie)
        ByteBuffer.wrap(movie,clip.size,8).putInt(size-clip.size).put("free".toByteArray(Charsets.US_ASCII))
        val requests=CopyOnWriteArrayList<Pair<String,String?>>()
        val totalBytes=AtomicInteger()
        MockWebServer().use { server ->
            server.dispatcher=object:Dispatcher(){
                override fun dispatch(request:RecordedRequest):MockResponse{
                    val path=request.requestUrl!!.encodedPath
                    val range=request.getHeader("Range")
                    requests+=path to range
                    return when(path){
                        "/nas-cover"->MockResponse().setHeader("Content-Type","image/jpeg").setBody(Buffer().write(red))
                        "/missing"->MockResponse().setResponseCode(404)
                        "/blue.mp4"->{
                            val m=range?.let{Regex("""bytes=(\d+)-(\d+)""").matchEntire(it)}
                                ?:return MockResponse().setResponseCode(416)
                            val low=m.groupValues[1].toInt();val high=m.groupValues[2].toInt()
                            val count=high-low+1
                            if(low !in movie.indices|| high !in movie.indices || count !in 1..65536)return MockResponse().setResponseCode(416)
                            totalBytes.addAndGet(count)
                            MockResponse().setResponseCode(206).setHeader("Content-Type","video/mp4")
                                .setHeader("Content-Range","bytes $low-$high/$size").setBody(Buffer().write(movie,low,count))
                        }
                        else->MockResponse().setResponseCode(404)
                    }
                }
            }
            server.start(InetAddress.getByName("127.0.0.1"),0)
            val client=OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build()
            val posters=LocalVideoPosters(client)
            val loader=ImageLoader.Builder(context).okHttpClient(client)
                .memoryCache(null).diskCache(null)
                .components { add(posters as Fetcher.Factory<VideoPosterModel>);add(posters as Keyer<VideoPosterModel>) }.build()
            var sample=""
            suspend fun center(cover:String):Int{
                val model=VideoPosterModel(server.url("/blue.mp4").toString(),size.toLong(),cover,server.url(cover).toString())
                val req=ImageRequest.Builder(context).data(model).size(96,54).allowHardware(false)
                    .memoryCachePolicy(CachePolicy.DISABLED).diskCachePolicy(CachePolicy.DISABLED).build()
                val result=loader.execute(req)
                assertTrue("No thumbnail: $result",result is SuccessResult)
                val success=result as SuccessResult;val drawable=success.drawable
                val bitmap=(drawable as? BitmapDrawable)?.bitmap
                val bitmapPixel=bitmap?.takeIf { it.config!=Bitmap.Config.HARDWARE && !it.isRecycled }?.let { rgba(it.getPixel(it.width/2,it.height/2)) }
                sample="source=${success.dataSource}, drawable=${drawable.javaClass.simpleName}, intrinsic=${drawable.intrinsicWidth}x${drawable.intrinsicHeight}, bitmap=${bitmap?.config}:$bitmapPixel"
                val target=Bitmap.createBitmap(24,24,Bitmap.Config.ARGB_8888)
                try{drawable.setBounds(0,0,24,24);drawable.draw(Canvas(target));return target.getPixel(12,12)}
                finally{target.recycle()}
            }
            try{
                val r=center("/nas-cover")
                assertTrue("expected red NAS thumbnail; JPEG=${rgba(jpegColor)}, rendered=${rgba(r)}, $sample, HTTP=$requests; movieBytes=${totalBytes.get()}",Color.red(r)>Color.blue(r)+80)
                assertEquals(listOf("/nas-cover"),requests.map{it.first});assertEquals(0,totalBytes.get())
                requests.clear()
                val b=center("/missing")
                assertTrue("expected decoded blue video frame; rendered=${rgba(b)}, $sample, HTTP=$requests; movieBytes=${totalBytes.get()}",Color.blue(b)>Color.red(b)+64)
                assertEquals("/missing",requests.first().first);assertTrue(requests.size>1)
                assertTrue(requests.drop(1).all{it.first=="/blue.mp4" && it.second!=null})
                assertTrue("bounded cumulative Range bytes: $totalBytes",totalBytes.get() in 1..(2*1024*1024))
            }finally{loader.shutdown()}
        }
    }
}
