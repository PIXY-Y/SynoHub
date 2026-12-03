package com.synohub.feature.files

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class QuarkAuthorizationReturnTest {
    @get:Rule val ui=createAndroidComposeRule<ComponentActivity>()
    @Test fun realButtonsOpenTheIssuedUrlAndBindFromTheSameNasReceiptWithoutCode() {
        val link="https://pan.quark.cn/open/v1/oauth/agent?request=fixture"
        val opened=CopyOnWriteArrayList<String>()
        val commands=CopyOnWriteArrayList<JsonObject>()
        val receipts=ConcurrentHashMap<String,String>()
        val approved=AtomicBoolean(false);val imported=AtomicBoolean(false);val bound=AtomicReference("")
        val registry=DsmApiRegistry().apply {
            val names=listOf("API.Auth","FileStation.Download","FileStation.Rename","FileStation.Upload")
            loadFromJson("""{"success":true,"data":{"""+names.joinToString(","){""""SYNO.$it":{"path":"entry.cgi","minVersion":1,"maxVersion":2}"""}+"}}")
        }
        val profile=object:ProfileRepository {
            override val profileFlow=MutableStateFlow<ServerProfile?>(ServerProfile(username="fixture"))
            override fun load()=profileFlow.value
            override fun save(profile:ServerProfile){profileFlow.value=profile}
            override fun clear(){profileFlow.value=null}
        }
        val http=OkHttpClient.Builder().addInterceptor { chain->
            val req=chain.request();check(req.url.host=="quark-fixture.invalid")
            val form=req.body as? FormBody
            fun arg(k:String)=req.url.queryParameter(k)?:form?.let{f->(0 until f.size).firstOrNull{f.name(it)==k}?.let{f.value(it)}}
            val body=when(arg("api")){
                "SYNO.API.Auth"->"""{"success":true,"data":{"sid":"fixture"}}"""
                "SYNO.FileStation.Upload"->{
                    val wire=Buffer().also{req.body!!.writeTo(it)}.readUtf8()
                    val command=Json.parseToJsonElement(wire.lineSequence().single{it.startsWith("{")}).jsonObject
                    if("/SynoHubCloud/inbox" in wire){
                        commands+=command
                        val id=command.str("id")
                        check(command.str("direction")=="quark_official_login" && command.str("remote")=="quark")
                        receipts[id]=buildJsonObject {
                            put("version",1);put("id",id);put("state","running");put("authState","pending")
                            put("authorizationUrl",link);put("expiresAt",System.currentTimeMillis()/1000+60)
                        }.toString()
                    }else error("unexpected config or credentials from phone")
                    """{"success":true,"data":{}}"""
                }
                "SYNO.FileStation.Rename"->{
                    if(arg("name")=="[\"quark.json\"]")imported.set(true)
                    """{"success":true,"data":{}}"""
                }
                "SYNO.FileStation.Download"->{
                    val item=arg("path")!!.substringAfterLast('/').removeSuffix(".json")
                    if(item=="worker") """{"version":1,"state":"ready","updatedAt":${System.currentTimeMillis()/1000},"providers":[${if(approved.get())"\"quark\"" else ""}],"remotes":[${if(imported.get())"\"quark\"" else ""}],"quarkNode":true,"quarkInstalled":true,"quarkSetup":true}"""
                    else if(approved.get()) """{"version":1,"id":"$item","state":"succeeded","authState":"connected"}""" else receipts.getValue(item)
                }
                else->error("Unexpected API")
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("ok").body(body.toResponseBody()).build()
        }.build()
        val base={"https://quark-fixture.invalid"}
        val repo=FileStationRepository(DsmClient(registry,DsmSessionManager(profile,registry,base,{http}),base,{http}))
        val initial=WorkerInfo(emptyList(),emptyList(),emptyList(),0,emptyList(),quarkSetup=true,quarkInstalled=true,quarkNode=true,quarkNativeAuth=true)
        val scopeKey="test-"+java.util.UUID.randomUUID()
        ui.setContent { QuarkSetupCard(repo,initial,{},accountKey=scopeKey,onBound={bound.set(it)},openConsentPage={opened+=it;true}){} }
        assertEquals(1,ui.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size)
        ui.onNodeWithText(bi("前往夸克授权","Continue to Quark authorization")).performClick()
        ui.waitUntil(15_000){opened.isNotEmpty()}
        assertEquals(listOf(link),opened);assertFalse(approved.get());assertFalse(imported.get());assertEquals("",bound.get())
        assertEquals(0,ui.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size)
        ui.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
        approved.set(true)
        assertEquals("",bound.get())
        ui.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        ui.waitUntil(20_000){bound.get()=="quark"}
        assertEquals(listOf("quark_official_login"),commands.map{it.str("direction")})
        assertTrue(commands.none{"authCode" in it})
    }
}
