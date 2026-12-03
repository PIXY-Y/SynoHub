package com.synohub.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.synohub.core.dsm.*
import com.synohub.feature.dashboard.NasHardwarePanel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class NasHardwarePanelTest {
    @get:Rule val ui=createAndroidComposeRule<ComponentActivity>()
    @Test fun onlyWritesAfterApplyingAndShowsReportedValues() {
        val store=object:ProfileRepository {
            override val profileFlow=MutableStateFlow<ServerProfile?>(ServerProfile(username="test",password="test"))
            override fun load()=profileFlow.value
            override fun save(profile:ServerProfile){profileFlow.value=profile}
            override fun clear(){profileFlow.value=null}
        }
        val base={"https://hardware-test.invalid"}
        val fan="SYNO.Core.Hardware.FanSpeed";val led="SYNO.Core.Hardware.Led.Brightness"
        val apis=listOf(fan,led,"SYNO.API.Auth","SYNO.Entry.Request")
        val reg=DsmApiRegistry().apply { loadFromJson("""{"success":true,"data":{"""+apis.joinToString(","){""""$it":{"path":"entry.cgi","minVersion":1,"maxVersion":6}""" }+"}}") }
        val writes=CopyOnWriteArrayList<String>();var mode="quietfan";var brightness=1
        val schedule="0201".repeat(42)
        val http=OkHttpClient.Builder().addInterceptor { chain ->
            val r=chain.request();check(r.url.host=="hardware-test.invalid")
            val form=r.body as? FormBody
            fun field(key:String)=r.url.queryParameter(key)?:form?.let{(0 until it.size).firstOrNull { i->it.name(i)==key }?.let(it::value)}
            val data=when(field("api") to field("method")) {
                "SYNO.API.Auth" to "login" -> """{"sid":"fixture"}"""
                fan to "get" -> """{"dual_fan_speed":"$mode","cool_fan":"yes","fan_type":11}"""
                led to "get_static_data" -> """{"min":0,"max":3,"default":3}"""
                led to "get" -> """{"led_brightness":$brightness,"schedule":"$schedule"}"""
                "SYNO.Entry.Request" to "request" -> {
                    val cmd=Json.parseToJsonElement(field("compound")!!).jsonArray.single().jsonObject
                    val api=cmd.getValue("api").jsonPrimitive.content
                    check(cmd.getValue("method").jsonPrimitive.content=="set")
                    if (api==fan) mode=cmd.getValue("dual_fan_speed").jsonPrimitive.content
                    else {check(api==led && cmd.getValue("schedule").jsonPrimitive.content==schedule);brightness=cmd.getValue("led_brightness").jsonPrimitive.int}
                    writes+=api;"""{"has_fail":false,"result":[{"api":"$api","method":"set","success":true}]}"""
                }
                else -> error("Unexpected hardware request")
            }
            Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"success":true,"data":$data}""".toResponseBody()).build()
        }.build()
        val client=DsmClient(reg,DsmSessionManager(store,reg,base,{http}),base,{http})
        ui.setContent { NasHardwarePanel(client,{},{}) }
        fun shown(text:String){ui.waitUntil(10_000){ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()}}
        shown(bi("DSM 当前：静音模式","DSM setting: Quiet"))
        ui.onNodeWithText(bi("冷却模式","Cool")).performScrollTo().performClick()
        assertTrue(writes.isEmpty())
        ui.onNodeWithText(bi("应用风扇模式","Apply fan mode")).performScrollTo().performClick()
        shown(bi("DSM 当前：冷却模式","DSM setting: Cool"))
        ui.onNode(hasProgressBarRangeInfo( androidx.compose.ui.semantics.ProgressBarRangeInfo(1f,0f..3f,2)))
            .performScrollTo().performSemanticsAction(SemanticsActions.SetProgress){it(2f)}
        assertEquals(listOf(fan),writes.toList())
        ui.onNodeWithText(bi("应用指示灯亮度","Apply brightness")).performScrollTo().performClick()
        shown(bi("DSM 当前：2 / 3","DSM setting: 2 / 3"))
        assertEquals(listOf(fan,led),writes.toList())
    }
}
