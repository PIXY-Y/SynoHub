package com.synohub.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.synohub.core.dsm.*
import com.synohub.feature.files.DsmPackageCenterScreen
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class MarketNavigationTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    @Test fun listsThreeChannelsAndCancellingChatMakesNoInstallOrUploadRequest() {
        val host="https://packages.invalid"
        val store=object:ProfileRepository {
            override val profileFlow=MutableStateFlow<ServerProfile?>(ServerProfile(username="test",password="fixture"))
            override fun load()=profileFlow.value
            override fun save(profile:ServerProfile){profileFlow.value=profile}
            override fun clear(){profileFlow.value=null}
        }
        val apis=listOf("API.Auth","Core.Package","Core.Package.Server","FileStation.Info")
        val registry=DsmApiRegistry().apply{loadFromJson("""{"success":true,"data":{"""+apis.joinToString(","){""""SYNO.$it":{"minVersion":1,"maxVersion":7,"path":"entry.cgi"}"""}+"}}")}
        val called=java.util.concurrent.CopyOnWriteArrayList<String>()
        val http=OkHttpClient.Builder().addInterceptor{chain->
            val req=chain.request()
            val buf=okio.Buffer();req.body?.writeTo(buf)
            val form=buf.readUtf8().split("&").mapNotNull { x->val v=x.split("=",limit=2);if(v.size==2)v[0] to v[1] else null }.toMap()
            val api=req.url.queryParameter("api")?:form["api"]
            val method=req.url.queryParameter("method")?:form["method"]
            called+="$api/$method"
            val body=when(api){
                "SYNO.API.Auth"->"""{"sid":"fixture"}"""
                "SYNO.FileStation.Info"->"""{"is_manager":true}"""
                "SYNO.Core.Package"->"""{"packages":[{"id":"Base","name":"Fixture Installed","version":"1.0-1"}]}"""
                "SYNO.Core.Package.Server"->"""{"packages":[{"id":"Chat","dname":"Synology Chat Server","version":"2.4.9-22206","link":"https://global.synologydownload.com/Chat.spk","size":100,"md5":"dddddddddddddddddddddddddddddddd","source":"syno"}],"beta_packages":[{"id":"BetaOnly","dname":"Fixture Beta","version":"2.0-1","source":"syno"}]}"""
                else->error("Unexpected DSM request")
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK").body("""{"success":true,"data":$body}""".toResponseBody()).build()
        }.build()
        val client=DsmClient(registry,DsmSessionManager(store,registry,{host},{http}),{host},{http})
        ui.setContent{DsmPackageCenterScreen(client,host,false,{},{},{})}
        ui.waitUntil(10000){ui.onAllNodesWithText("Fixture Installed").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithText(bi("测试版","Beta")).performClick()
        ui.onNodeWithText("Fixture Beta").assertExists()
        ui.onNodeWithText(bi("未安装","Available")).performClick()
        ui.onNodeWithText(bi("搜索套件","Search packages")).performTextInput("Chat")
        ui.onNodeWithText("Synology Chat Server").assertExists()
        ui.onNodeWithText(bi("安装","Install")).performClick()
        ui.onNodeWithText(bi("安装到 NAS","Install on NAS")).assertExists()
        ui.onNodeWithText(bi("取消","Cancel")).performClick()
        assertTrue(called.none{it.endsWith("/upload")||it.endsWith("/install")||it.endsWith("/upgrade")})
    }
}
