package com.synohub.feature.files

import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.net.URLDecoder

class ShareRemovalTest {
    private class Fixture{
        val item=NasFileItem("Family","/Family",true,0,0)
        var uuid="uuid-test";var admin=true;var protected=false;var deleted=false;var unauth=false;var ambiguous=false
        var validations=0;var confirms=0;var removes=0;var origin="https://share-test.invalid"
        val client:DsmClient
        init{
            val profile=object:ProfileRepository{
                override val profileFlow=MutableStateFlow<ServerProfile?>(ServerProfile(username="test",password="test"))
                override fun load()=profileFlow.value
                override fun save(profile:ServerProfile){profileFlow.value=profile}
                override fun clear(){profileFlow.value=null}
            }
            val reg=DsmApiRegistry().apply{
                loadFromJson("""{"success":true,"data":{"""+listOf("SYNO.Core.Share","SYNO.Core.User.PasswordConfirm","SYNO.API.Auth","SYNO.FileStation.Info")
                    .joinToString(","){""""$it":{"path":"entry.cgi","minVersion":1,"maxVersion":7}"""}+"}}")
            }
            val http=OkHttpClient.Builder().addInterceptor{chain->
                val req=chain.request()
                val form=okio.Buffer().let{b->req.body?.writeTo(b);b.readUtf8()}.split('&').filter{it.contains('=')}
                    .associate{it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='),"UTF-8")}
                fun p(k:String)=req.url.queryParameter(k)?:form[k]
                fun success(data:String) = """{"success":true,"data":$data}"""
                val result=when(p("api") to p("method")){
                    "SYNO.API.Auth" to "login" -> success("""{"sid":"fixture"}""")
                    "SYNO.FileStation.Info" to "get" -> success("""{"is_manager":$admin}""")
                    "SYNO.Core.Share" to "get" -> if(deleted)"""{"success":false,"error":{"code":402}}""" else success("""{"name":"Family","uuid":"$uuid","vol_path":"/volume2","is_usb_share":false}""")
                    "SYNO.Core.Share" to "validate_delete"->{assertEquals("""["Family"]""",p("name"));validations++
                        success(if(protected)"""{"hard":{"Family":["occupied"]}}""" else "{}")}
                    "SYNO.Core.User.PasswordConfirm" to "auth" -> {
                        assertEquals(true,req.body?.isOneShot());assertEquals("POST",req.method)
                        assertEquals("\"entered-password\"",p("password"));confirms++
                        if(unauth)"""{"success":false,"error":{"code":105}}""" else success("""{"SynoConfirmPWToken":"fixture-confirmation"}""")}
                    "SYNO.Core.Share" to "delete"->{assertEquals("""["Family"]""",p("name"));assertEquals(true,req.body?.isOneShot())
                        removes++;if(ambiguous)throw java.io.IOException("lost acknowledgement");deleted=true;success("{}")}
                    else->error("Unexpected endpoint")
                }
                Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(result.toResponseBody()).build()
            }.build()
            client=DsmClient(reg,DsmSessionManager(profile,reg,{origin},{http}),{origin},{http})
        }
        suspend fun submit(plan:ShareRemoval,typed:String="Family")=client.deleteConfirmedShare(item,plan,typed,"entered-password"){}
    }
    @Test fun ordinaryShareRequiresTypedNameRealDsmReauthAndSingleExactDelete():Unit=runBlocking{
        val f=Fixture();val p=f.client.prepareShareRemoval(f.item)
        assertTrue(runCatching{f.submit(p,"family")}.isFailure);assertEquals(0,f.confirms);assertEquals(0,f.removes)
        f.submit(p);assertTrue(f.deleted);assertEquals(1,f.confirms);assertEquals(1,f.removes);assertEquals(2,f.validations)
    }
    @Test fun nestedAliasesNonAdminsAndPackageProtectedSharesNeverReachDelete():Unit=runBlocking{
        val f=Fixture()
        for(i in listOf(f.item.copy(name="home",path="/home"),f.item.copy(path="/Other/Family"),f.item.copy(isDir=false))){
            assertTrue(runCatching { f.client.prepareShareRemoval(i) }.isFailure)
        }
        f.admin=false;assertTrue(runCatching{f.client.prepareShareRemoval(f.item)}.isFailure)
        f.admin=true;f.protected=true;assertTrue(runCatching{f.client.prepareShareRemoval(f.item)}.isFailure)
        assertEquals(0,f.confirms);assertEquals(0,f.removes)
    }
    @Test fun changedShareOrWrongPasswordStopsAndLostAckDoesNotReplay():Unit=runBlocking{
        val f=Fixture();val p=f.client.prepareShareRemoval(f.item)
        f.uuid="replacement";assertTrue(runCatching{f.submit(p)}.isFailure);assertEquals(0,f.confirms);assertEquals(0,f.removes)
        f.uuid=p.uuid;f.unauth=true;assertTrue(runCatching{f.submit(p)}.isFailure);assertEquals(0,f.removes)
        f.unauth=false;f.ambiguous=true;assertTrue(runCatching{f.submit(p)}.isFailure);assertEquals(1,f.removes)
    }
}
