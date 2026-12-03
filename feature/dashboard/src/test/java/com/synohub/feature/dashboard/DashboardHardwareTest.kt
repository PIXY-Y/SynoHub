package com.synohub.feature.dashboard

import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class DashboardHardwareTest {
    private fun fan(mode:String="quietfan", bits:Int=11, kind:String="yes", restricted:Boolean=false) =
        """{"dual_fan_speed":"$mode","cool_fan":"$kind","fan_type":$bits,"fan_support_adjust_by_ext_nic":"${if(restricted) "yes" else "no"}","all_disk_temp_fail":"no"}"""
    private fun MockWebServer.answer(data:String) = enqueue(MockResponse().setBody("""{"success":true,"data":$data}"""))
    private fun ok(api:String) = """{"has_fail":false,"result":[{"api":"$api","method":"set","success":true}]}"""
    private fun MockWebServer.service():DashboardHardware {
        val store=object:ProfileRepository{
            override val profileFlow=MutableStateFlow<ServerProfile?>(ServerProfile())
            override fun load()=profileFlow.value
            override fun save(profile:ServerProfile){profileFlow.value=profile}
            override fun clear(){profileFlow.value=null}
        }
        val registry=DsmApiRegistry().apply {
            val fields=listOf(FAN_API,LED_API,"SYNO.Entry.Request").joinToString(",") { api -> """"$api":{"path":"entry.cgi","minVersion":1,"maxVersion":1}""" }
            loadFromJson("""{"success":true,"data":{$fields}}""")
        }
        val base={url("/").toString().removeSuffix("/")}; val http=OkHttpClient()
        answer("""{"sid":"test"}""")
        return DashboardHardware(DsmClient(registry,DsmSessionManager(store,registry,base,{http}),base,{http}))
    }
    private fun MockWebServer.command():JsonObject {
        val req=takeRequest(); assertEquals("POST",req.method)
        val form=("https://local.test/?"+req.body.readUtf8()).toHttpUrl()
        assertEquals("SYNO.Entry.Request",form.queryParameter("api"))
        return Json.parseToJsonElement(form.queryParameter("compound")!!).jsonArray.single().jsonObject
    }
    @Test fun modelCapabilityControlsModesAndHardwareRestrictionPreventsWrites()=runBlocking{
        assertEquals(listOf("fullfan","coolfan","quietfan"),Json.parseToJsonElement(fan()).jsonObject.fanSetting().modes)
        assertEquals(listOf("fullfan","quietfan"),Json.parseToJsonElement(fan(bits=15,kind="single")).jsonObject.fanSetting().modes)
        MockWebServer().use { srv ->
            val api=srv.service();srv.answer(fan(restricted=true))
            assertTrue(runCatching { api.saveFan("quietfan") }.isFailure)
            assertEquals(2,srv.requestCount) // login and a read, no mutation
        }
    }
    @Test fun fanUsesSelectedModeAndChecksReadback()=runBlocking{
        MockWebServer().use { srv ->
            val api=srv.service()
            srv.answer(fan());srv.answer(ok(FAN_API));srv.answer(fan(mode="coolfan"))
            assertEquals("coolfan",api.saveFan("coolfan").current)
            srv.takeRequest();srv.takeRequest()
            val command=srv.command()
            assertEquals(FAN_API,command["api"]!!.jsonPrimitive.content)
            assertEquals("coolfan",command["dual_fan_speed"]!!.jsonPrimitive.content)
            assertEquals("get",srv.takeRequest().requestUrl!!.queryParameter("method"))
            srv.answer(fan());srv.answer(ok(FAN_API));srv.answer(fan())
            assertTrue(runCatching { api.saveFan("fullfan") }.isFailure)
        }
    }
    @Test fun brightnessKeepsLatestScheduleAndVerifiesNativeScale()=runBlocking{
        MockWebServer().use { srv ->
            val api=srv.service()
            val oldSchedule="0".repeat(168);val freshSchedule="012".repeat(56)
            val bounds="""{"min":0,"max":3,"default":3}"""
            fun read(level:Int,schedule:String) { srv.answer(bounds);srv.answer("""{"led_brightness":$level,"schedule":"$schedule"}""") }
            read(1,oldSchedule)
            assertEquals(1,api.led().current)
            read(1,freshSchedule);srv.answer(ok(LED_API));read(2,freshSchedule)
            val saved=api.saveLed(2);assertEquals(2,saved.current);assertEquals(0..3,saved.levels)
            repeat(5){srv.takeRequest()}
            val cmd=srv.command()
            assertEquals(LED_API,cmd["api"]!!.jsonPrimitive.content)
            assertEquals(JsonPrimitive(2),cmd["led_brightness"]);assertEquals(JsonPrimitive(freshSchedule),cmd["schedule"])
            assertEquals(8,srv.requestCount)
        }
    }
}
