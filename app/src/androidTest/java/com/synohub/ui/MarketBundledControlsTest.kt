package com.synohub.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.synohub.core.dsm.*
import com.synohub.feature.files.DsmPackageCenterScreen
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.net.URLDecoder
import kotlinx.serialization.json.*

/** All package reads and controls terminate in this interceptor. No NAS session or engine involved. */
class MarketBundledControlsTest {
    @get:Rule val ui=createAndroidComposeRule<ComponentActivity>()

    @Test fun bundledSourceFilterPersistsAndStopStartRequireExplicitConfirmation() {
        val base="https://market-qa.invalid"
        val store=object:ProfileRepository {
            override val profileFlow=MutableStateFlow<ServerProfile?>(ServerProfile(username="fixture",password="fixture"))
            override fun load()=profileFlow.value
            override fun save(profile:ServerProfile){profileFlow.value=profile}
            override fun clear(){profileFlow.value=null}
        }
        val apis=listOf("API.Auth","Core.Package","Core.Package.Server","Core.Package.Control","Core.Package.Uninstallation","Entry.Request","FileStation.Info")
        val reg=DsmApiRegistry().apply { loadFromJson("""{"success":true,"data":{"""+apis.joinToString(","){""""SYNO.$it":{"path":"entry.cgi","minVersion":1,"maxVersion":7}"""}+"}}") }
        val controls=CopyOnWriteArrayList<String>()
        val running=AtomicBoolean(true)
        val http=OkHttpClient.Builder().addInterceptor { chain ->
            val r=chain.request();check(r.url.host=="market-qa.invalid")
            val raw=okio.Buffer().also { b->r.body?.writeTo(b) }.readUtf8()
            val form=raw.split('&').filter { '=' in it }.associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='),"UTF-8") }
            fun param(k:String)=r.url.queryParameter(k) ?: form[k]
            val api=param("api");val method=param("method")
            val data=when(api to method){
                "SYNO.API.Auth" to "login" -> """{"sid":"fixture"}"""
                "SYNO.FileStation.Info" to "get" -> """{"is_manager":true}"""
                "SYNO.Core.Package" to "list" -> """{"packages":[{"id":"Base","name":"Base Fixture","version":"1.0-1","additional":{"status":"running","startable":true}},{"id":"SynoHubRecycle","name":"Recycle Fixture","version":"0.1.0-1","additional":{"status":"${if(running.get()) "running" else "stopped"}","startable":true,"ctl_uninstall":true}}]}"""
                "SYNO.Core.Package.Server" to "list" -> """{"packages":[{"id":"Chat","dname":"Synology Chat Server","version":"2.4.9-22206","link":"https://global.synologydownload.com/qa.spk","size":100,"md5":"dddddddddddddddddddddddddddddddd","source":"syno"}]}"""
                "SYNO.Core.Package" to "get_queue" -> {
                    val operation=Json.parseToJsonElement(param("operations")!!).jsonArray.single().jsonObject
                    check(operation["pkg"]!!.jsonPrimitive.content=="SynoHubRecycle")
                    """{"steps":[$operation]}"""
                }
                "SYNO.Core.Package" to "feasibility_check" -> "{}"
                "SYNO.Entry.Request" to "request" -> {
                    val cmd=Json.parseToJsonElement(param("compound")!!).jsonArray.single().jsonObject
                    val op=cmd["method"]!!.jsonPrimitive.content
                    check(r.method=="POST" && r.body!!.isOneShot() && cmd["api"]!!.jsonPrimitive.content=="SYNO.Core.Package.Control" &&
                        cmd["id"]!!.jsonPrimitive.content=="SynoHubRecycle" && op in setOf("stop","start"))
                    check(running.compareAndSet(op=="stop",op=="start"))
                    controls+=op; """{"has_fail":false,"result":[{"api":"SYNO.Core.Package.Control","method":"$op","success":true}]}"""
                }
                else->error("Unexpected fixture call: $api/$method")
            }
            Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"success":true,"data":$data}""".toResponseBody()).build()
        }.build()
        val client=DsmClient(reg,DsmSessionManager(store,reg,{base},{http}),{base},{http})
        ui.setContent{DsmPackageCenterScreen(client,base,false,{},{},{})}
        fun visible(tag:String) { ui.waitUntil(10_000){ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()} }
        val stop="market-stop-SynoHubRecycle";val start="market-start-SynoHubRecycle";val confirm="market-control-confirm"
        visible("market-row-Base")
        ui.onNodeWithTag("market-synohub-only").performClick()
        visible("market-row-SynoHubRecycle")
        ui.onNodeWithTag("market-row-Base").assertDoesNotExist()
        ui.onNodeWithTag("market-row-SynoHubRecycle").performClick()
        visible("market-details")
        ui.onNodeWithText(bi("已安装版本：","Installed version: ")+"0.1.0-1").assertExists()
        ui.onNodeWithText(bi("功能说明","What it does")).assertExists()
        visible("market-icon-SynoHubRecycle")
        ui.onNodeWithTag("market-uninstall-SynoHubRecycle").performClick()
        visible("market-uninstall-confirm")
        ui.onNodeWithText(bi("取消","Cancel")).performClick()
        assertTrue(controls.isEmpty())
        ui.onNodeWithText(bi("未安装","Available")).performClick()
        visible("market-install-SynoHubBT")
        ui.onNodeWithTag("market-row-Chat").assertDoesNotExist()
        ui.onNodeWithTag("market-stop-SynoHubBT").assertDoesNotExist()
        ui.onNodeWithText(bi("已安装","Installed")).performClick()
        visible(stop);ui.onNodeWithTag(stop).performClick()
        visible(confirm);assertTrue(controls.isEmpty())
        ui.onNodeWithText(bi("取消","Cancel")).performClick()
        ui.onNodeWithTag(confirm).assertDoesNotExist();assertTrue(controls.isEmpty())
        ui.onNodeWithTag(stop).performClick();ui.onNodeWithTag(confirm).performClick()
        visible(start);assertEquals(listOf("stop"),controls.toList())
        ui.onNodeWithTag(start).performClick();visible(confirm);assertEquals(listOf("stop"),controls.toList())
        ui.onNodeWithTag(confirm).performClick()
        visible(stop);assertEquals(listOf("stop","start"),controls.toList());assertTrue(running.get())
    }
}
