package com.synohub.ui

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import coil.ImageLoader
import com.synohub.core.dsm.*
import com.synohub.feature.files.*
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class FilesHomeSearchTest {
    @get:Rule val ui=createAndroidComposeRule<ComponentActivity>()
    @Test fun clickHomeSearchSearchesOnlyVisibleSharesAndReturnsNestedMatches() {
        val base="https://search-fixture.invalid"
        val profiles=object:ProfileRepository {
            override val profileFlow=MutableStateFlow<ServerProfile?>(ServerProfile(username="fixture"))
            override fun load()=profileFlow.value
            override fun save(profile:ServerProfile)=Unit
            override fun clear()=Unit
        }
        val registry=DsmApiRegistry().apply { loadFromJson("""{"success":true,"data":{"SYNO.API.Auth":{"path":"entry.cgi","minVersion":1,"maxVersion":7},"SYNO.FileStation.List":{"path":"entry.cgi","minVersion":1,"maxVersion":2}}}""") }
        val enumerated=CopyOnWriteArrayList<String>()
        val http=OkHttpClient.Builder().addInterceptor { chain->
            val req=chain.request();check(req.url.host=="search-fixture.invalid")
            val f=req.body as? FormBody
            fun param(k:String)=req.url.queryParameter(k) ?: f?.let{ b->(0 until b.size).firstOrNull{b.name(it)==k}?.let{b.value(it)} }
            val api=param("api");val m=param("method")
            val data=when(api to m){
                "SYNO.API.Auth" to "login" -> """{"sid":"search-fixture"}"""
                "SYNO.FileStation.List" to "list_share" -> """{"shares":[{"name":"Family","path":"/Family","isdir":true},{"name":"Music","path":"/Music","isdir":true}]}"""
                "SYNO.FileStation.List" to "list" -> {
                    check(param("limit")=="200" && param("offset")=="0")
                    val dir=checkNotNull(param("folder_path"))
                    enumerated+=dir
                    when(dir) {
                        "/Family" -> """{"total":1,"files":[{"name":"Nested","path":"/Family/Nested","isdir":true}]}"""
                        "/Music" -> """{"total":0,"files":[]}"""
                        "/Family/Nested" -> """{"total":1,"files":[{"name":"demo.txt","path":"/Family/Nested/demo.txt","isdir":false}]}"""
                        else -> error("Search left the visible shares: $dir")
                    }
                }
                else->error("Unexpected fixture call $api/$m")
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"success":true,"data":$data}""".toResponseBody()).build()
        }.build()
        val dsm=DsmClient(registry,DsmSessionManager(profiles,registry,{base},{http}),{base},{http})
        val model=FilesViewModel(FileStationRepository(dsm),TransferManager(ui.activity,dsm))
        val images=ImageLoader(ui.activity)
        ui.setContent{MaterialTheme{FilesScreen(model,base,images)}}
        ui.waitUntil(10_000){ui.onAllNodesWithText("Family").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithContentDescription(bi("搜索文件","Search files")).performClick()
        ui.onNodeWithText(bi("搜索全部可见共享文件夹","Search all visible shares")).assertExists()
        ui.onNode(hasSetTextAction()).performTextInput("demo")
        assertEquals(emptyList<String>(),enumerated.toList())
        ui.onNodeWithText(bi("搜索","Search")).performClick()
        ui.waitUntil(10_000){ui.onAllNodesWithText("demo.txt").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithText("Family").assertDoesNotExist()
        assertEquals(listOf("/Family","/Family/Nested","/Music"),enumerated.sorted())
    }
}
