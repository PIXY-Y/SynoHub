package com.synohub.feature.files

import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.*
import org.junit.Assert.*
import org.junit.Test
import java.net.URLDecoder

class DsmPackageControlTest {
    private class Fixture(var state:String="running"):AutoCloseable {
        val server=MockWebServer();val base=server.url("/").toString().trimEnd('/')
        val row=DsmMarketPackage("Chat","Chat","2.0-2",installedVersion="1.0-1",status=state)
        var admin=true;var version="1.0-1";var can=true;var cascade=false;var failCheck=false;var missing=false;var acknowledge=true;var converge=true;var badReply=false
        var sent=0;var scans=0;var checks=0;var plan=0;var submitted:JsonObject?=null
        val store=object:ProfileRepository{
            override val profileFlow=MutableStateFlow<ServerProfile?>(ServerProfile(username="test-admin"))
            override fun load()=profileFlow.value
            override fun save(profile:ServerProfile){profileFlow.value=profile}
            override fun clear(){profileFlow.value=null}
        }
        val client:DsmClient
        init {
            val reg=DsmApiRegistry().apply{
                val names=listOf("SYNO.API.Auth","SYNO.Core.Package","SYNO.Core.Package.Control","SYNO.FileStation.Info","SYNO.Entry.Request")
                loadFromJson("""{"success":true,"data":{"""+names.joinToString(","){""""$it":{"path":"entry.cgi","minVersion":1,"maxVersion":2}"""}+"}}")
            }
            val http=OkHttpClient();client=DsmClient(reg,DsmSessionManager(store,reg,{base},{http}),{base},{http})
            server.dispatcher=object:Dispatcher(){
                override fun dispatch(request:RecordedRequest):MockResponse {
                    val u=request.requestUrl!!
                    val params=if(request.method=="POST")request.body.readUtf8().split('&').associate{
                        val p=it.split('=',limit=2);URLDecoder.decode(p.first(),"UTF-8") to URLDecoder.decode(p.getOrElse(1){""},"UTF-8")
                    }else u.queryParameterNames.associateWith{u.queryParameter(it).orEmpty()}
                    val key=params["method"];val info=when(key){
                        "login"->"""{"sid":"testsid"}"""
                        "get"->{assertEquals("SYNO.FileStation.Info",params["api"]);"""{"is_manager":$admin}"""}
                        "list"->{scans++;if(missing)"""{"packages":[]}""" else """{"packages":[{"id":"Chat","version":"$version","additional":{"status":"$state","beta":false,"startable":$can,"dsm_apps":"app.one app.two"}}]}"""}
                        "get_queue"->{plan++;val op=Json.parseToJsonElement(params.getValue("operations")).jsonArray.single().jsonObject
                            assertEquals("Chat",op["pkg"]!!.jsonPrimitive.content);assertEquals(version,op["version"]!!.jsonPrimitive.content)
                            val other=if(cascade)""",{"pkg":"Unrelated","operation":"stop"}""" else ""
                            """{"steps":[${op}$other]}"""}
                        "feasibility_check"->{checks++;assertEquals("""["Chat"]""",params["packages"]);if(failCheck)return MockResponse().setBody("""{"success":false,"error":{"code":4556}}""");"{}"}
                        "request"->{sent++;val cmd=Json.parseToJsonElement(params.getValue("compound")).jsonArray.single().jsonObject;submitted=cmd
                            assertEquals("Chat",cmd["id"]!!.jsonPrimitive.content);val op=cmd["method"]!!.jsonPrimitive.content;assertTrue(op in listOf("start","stop"))
                            assertEquals("SYNO.Core.Package.Control",cmd["api"]!!.jsonPrimitive.content)
                            if(acknowledge&&converge)state=if(op=="start")"running" else "stop"
                            val respOp=if(badReply)"unrelated" else op
                            """{"has_fail":${!acknowledge},"result":[{"api":"SYNO.Core.Package.Control","method":"$respOp","success":$acknowledge}]}"""}
                        else->error("Unexpected API")
                    };return MockResponse().setBody("""{"success":true,"data":$info}""")
                }
            }
        }
        suspend fun change(run:Boolean,scope:String?=client.sessionManager.gatewayAccountScope()):String =client.controlSelectedPackage(base,row,run,scope){}
        override fun close(){server.close()}
    }
    @Test fun stopOnlyExactTargetAndReadItBack()= runBlocking{
        Fixture().use{f->assertEquals("stopped",f.change(false));assertEquals(1,f.checks);assertEquals(1,f.sent);assertEquals(2,f.scans)
            assertEquals(setOf("api","method","version","id"),f.submitted!!.keys)}
    }
    @Test fun startOnlyExactTargetWithItsApplications()= runBlocking{
        Fixture("stop").use{f->assertEquals("running",f.change(true));assertEquals(listOf("app.one","app.two"),f.submitted!!["dsm_apps"]!!.jsonArray.map{it.jsonPrimitive.content})}
    }
    @Test fun noStoppingDependentsOrBypassingFeasibility()=runBlocking{
        Fixture().use{f->f.cascade=true;assertTrue(runCatching{f.change(false)}.isFailure);assertEquals(0,f.checks);assertEquals(0,f.sent)}
        Fixture().use{f->f.failCheck=true;assertTrue(runCatching{f.change(false)}.isFailure);assertEquals(1,f.checks);assertEquals(0,f.sent)}
    }
    @Test fun refusesMemberWrongScopeMissingPackageOrStaleVersion()=runBlocking{
        Fixture().use{f->f.admin=false;assertTrue(runCatching{f.change(false)}.isFailure);assertEquals(0,f.scans);assertEquals(0,f.sent)}
        Fixture().use{f->assertTrue(runCatching{f.change(false,"OtherAccount")}.isFailure);assertEquals(0,f.plan)}
        Fixture().use{f->f.version="3.0-1";assertTrue(runCatching{f.change(false)}.isFailure);assertEquals(0,f.plan)}
        Fixture().use{f->f.missing=true;assertTrue(runCatching{f.change(false)}.isFailure);assertEquals(0,f.sent)}
        Fixture().use{f->f.can=false;assertTrue(runCatching{f.change(false)}.isFailure);assertEquals(0,f.plan)}
    }
    @Test fun noRetriesOrFalseSuccessOnAmbiguousResult()=runBlocking{
        Fixture("running").use{f->f.badReply=true;assertTrue(runCatching{f.change(false)}.isFailure);assertEquals(1,f.sent)}
        Fixture("running").use{f->f.acknowledge=false;assertTrue(runCatching{f.change(false)}.isFailure);assertEquals(1,f.sent)}
    }
    @Test fun startRetriesFromStartFailedWhileStopRefusesStartFailed()=runBlocking{
        Fixture("start_failed").use{f->assertEquals("running",f.change(true));assertEquals(1,f.sent)}
        Fixture("start_failed").use{f->assertTrue(runCatching{f.change(false)}.isFailure);assertEquals(0,f.sent)}
    }
    @Test fun previousDesiredStateNeedsNoWrite()=runBlocking{
        Fixture("running").use{f->f.state="stop";assertEquals("stopped",f.change(false));assertEquals(0,f.plan);assertEquals(0,f.sent)}
    }
}
