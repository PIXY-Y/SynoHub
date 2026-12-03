package com.synohub.feature.photos

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import coil.ImageLoader
import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class SharedPlacesSmokeTest {
    @get:Rule val ui=createAndroidComposeRule<ComponentActivity>()

    @Test fun sharedExploreShowsSeparateCityCardsAndOpensTheSecondGeocodingId() {
        val base="https://photos-fixture.invalid"
        val listed=CopyOnWriteArrayList<String>()
        val opened=CopyOnWriteArrayList<Pair<String,String>>()
        val places="""{"list":[
            {"id":11,"country":"测试国","first_level":"东岸省","second_level":"江岸城"},
            {"id":22,"country":"测试国","first_level":"西湾省","second_level":"海湾城"},
            {"id":33,"country":"测试国","first_level":"北原州"},
            {"id":44,"country":"回退国"}]}"""
        // Every request is answered in-process; no DNS, NAS, accounts or real images.
        val http=OkHttpClient.Builder().addInterceptor { chain->
            val req=chain.request()
            check(req.url.host=="photos-fixture.invalid")
            val f=req.body as? FormBody
            fun param(k:String)=req.url.queryParameter(k)?:f?.let {
                (0 until it.size).firstOrNull{n->it.name(n)==k}?.let(it::value)
            }
            val api=param("api").orEmpty()
            val data=when {
                param("method")=="login" -> """{"sid":"ui-fixture"}"""
                api.endsWith(".Browse.Geocoding") -> {listed.add(api); places}
                api.endsWith(".Browse.Item") -> {
                    val filter=param("geocoding_id")
                    if(filter==null) """{"list":[]}""" else {
                        opened.add(api to filter)
                        val file=if(filter=="22") "second-city-fixture.jpg" else "wrong-city-fixture.jpg"
                        """{"list":[{"id":71,"filename":"$file","type":"photo"}]}"""
                    }
                }
                else -> """{"list":[]}"""
            }
            Response.Builder().protocol(Protocol.HTTP_1_1).request(req).code(200).message("OK")
                .body("""{"success":true,"data":$data}""".toResponseBody("application/json".toMediaType())).build()
        }.build()
        val reg=DsmApiRegistry().apply{loadFromJson("""{"success":true,"data":{
          "SYNO.Foto.Browse.Item":{"path":"entry.cgi","minVersion":1,"maxVersion":7},
          "SYNO.FotoTeam.Browse.Item":{"path":"entry.cgi","minVersion":1,"maxVersion":7},
          "SYNO.FotoTeam.Browse.Geocoding":{"path":"entry.cgi","minVersion":1,"maxVersion":1}
        }}""")}
        val store=object:ProfileRepository{
            override val profileFlow=MutableStateFlow<ServerProfile?>(ServerProfile())
            override fun load()=profileFlow.value
            override fun save(profile:ServerProfile){profileFlow.value=profile}
            override fun clear(){profileFlow.value=null}
        }
        val session=DsmSessionManager(store,reg,{base},{http})
        runBlocking{session.refreshSession()}
        val client=DsmClient(reg,session,{base},{http})
        val model=PhotosViewModel(PhotosRepository(client),TransferManager(ui.activity,client))
        val images=ImageLoader.Builder(ui.activity).okHttpClient { http }.build()
        ui.setContent{MaterialTheme{PhotosScreen(base,model,images)}}
        fun await(match: SemanticsMatcher) {
            ui.waitUntil(8_000){ui.onAllNodes(match).fetchSemanticsNodes().isNotEmpty()}
        }
        ui.onNodeWithText(bi("共享","Shared")).performClick()
        ui.onNodeWithText(PhotosTab.DISCOVERY.displayLabel()).performClick()
        ui.onNodeWithText("地点").performClick()
        await(hasText("江岸城"))
        fun card(title:String, context:String)=ui.onNode(hasText(title) and hasText(context))
        card("江岸城","东岸省 · 测试国").assertIsDisplayed()
        card("海湾城","西湾省 · 测试国").assertIsDisplayed()
        card("北原州","测试国").assertExists()
        ui.onNodeWithText("回退国").assertExists()
        card("海湾城","西湾省 · 测试国").performClick()
        await(hasContentDescription("second-city-fixture.jpg"))
        ui.onNodeWithText("海湾城").assertIsDisplayed()
        ui.onNodeWithContentDescription("second-city-fixture.jpg").assertIsDisplayed()
        ui.onNodeWithContentDescription("wrong-city-fixture.jpg").assertDoesNotExist()
        assertEquals(setOf("SYNO.FotoTeam.Browse.Geocoding"),listed.toSet())
        assertEquals(setOf("SYNO.FotoTeam.Browse.Item" to "22"),opened.toSet())
    }
}
