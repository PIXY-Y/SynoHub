package com.synohub.feature.photos

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import coil.ImageLoader
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.concurrent.CopyOnWriteArrayList

class OnlinePhotoMapTest {
    @get:Rule val ui=createAndroidComposeRule<ComponentActivity>()

    @Test fun failedPrimaryStyleSwitchesToStreetTilesAndPinsOpenOnlyTheLocalImages() {
        val requests=CopyOnWriteArrayList<Request>()
        val bitmap=Bitmap.createBitmap(256,256,Bitmap.Config.ARGB_8888).apply { eraseColor(0xff669988.toInt()) }
        val png=ByteArrayOutputStream().also {bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}.toByteArray()
        bitmap.recycle()
        // The native map makes real renderer requests, but all HTTP responses are in-process fixtures.
        val tiles=OkHttpClient.Builder().addInterceptor { chain->
            requests+=chain.request()
            val isStyle=chain.request().url.host=="tiles.openfreemap.org"
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(if(isStyle) 403 else 200).message("Fixture")
                .header("Cache-Control","no-store")
                .body(if(isStyle) "style unavailable".toResponseBody("text/plain".toMediaType())
                    else png.toResponseBody("image/png".toMediaType())).build()
        }.build()
        val loader=ImageLoader.Builder(ui.activity).build()
        val items=listOf(11L,12L).map {
            GeoPhoto(PhotoItem(it,"fixture-$it.jpg",0,0,"photo","",0,PhotoSpace.SHARED),23.45,56.78,"合成地点")
        }
        var viewed=-1L
        ui.setContent { MaterialTheme { PhotoMapContent(items,loader,{null},{photos,index->viewed=photos[index].id},tiles) } }
        val pin=hasContentDescription("地图照片：合成地点，2 项")
        ui.waitUntil(25000){ui.onAllNodes(pin).fetchSemanticsNodes().isNotEmpty() && requests.any {it.url.host=="tile.openstreetmap.org"}}
        ui.onNode(pin).assertIsDisplayed().performClick()
        ui.onNodeWithText("此地图标记 · 2 项").assertIsDisplayed()
        ui.onNodeWithContentDescription("fixture-12.jpg").performClick()
        ui.runOnIdle {assertEquals(12L,viewed)}
        assertEquals("tiles.openfreemap.org",requests.first().url.host)
        assertTrue(requests.all { (it.url.host=="tile.openstreetmap.org" && it.url.encodedPath.matches(Regex("/\\d+/\\d+/\\d+\\.png"))
              || it.url.host=="tiles.openfreemap.org" && it.url.encodedPath=="/styles/liberty") &&
            it.url.query==null && it.header("Cookie")==null && it.header("Authorization")==null })
        ui.onNodeWithContentDescription("关闭地点照片").performClick()
        ui.onNodeWithContentDescription("切换地图图层").performClick()
        ui.onNodeWithText("矢量街道 · OpenFreeMap").assertIsDisplayed()
    }
}
