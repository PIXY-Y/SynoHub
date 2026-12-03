package com.synohub.feature.files

import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class DsmPackageUninstallTest {
    private class Fixture(val id:String="SynoHubBT") {
        val ver="test-1"
        val base={"https://uninstall-test.invalid"}
        val row=DsmMarketPackage(id,"BT",ver,installedVersion=ver,uninstallable=true)
        var member=false;var ctl=true;var extraWizard=false;var knownWizard=false;var hasDependent=false;var selfNeedsLib=false;var cascade=false;var denial=false
        var removed=false;var commandCalls=0;var queueCalls=0;var checks=0;var listReads=0
        var converges=true;var removeOther=false;var ambiguous=false
        val store=object:ProfileRepository {
            override val profileFlow=MutableStateFlow<ServerProfile?>(ServerProfile(username="unit-admin"))
            override fun load()=profileFlow.value
            override fun save(profile:ServerProfile){profileFlow.value=profile}
            override fun clear(){profileFlow.value=null}
        }
        val reg=DsmApiRegistry().apply{
            val apis=listOf("SYNO.API.Auth","SYNO.FileStation.Info","SYNO.Core.Package","SYNO.Core.Package.Uninstallation")
            loadFromJson("""{"success":true,"data":{"""+apis.joinToString(","){""""$it":{"path":"entry.cgi","minVersion":1,"maxVersion":2}"""}+"}}")
        }
        val client:DsmClient
        init{
            val http=OkHttpClient.Builder().addInterceptor{chain->
                val req=chain.request();assertEquals("uninstall-test.invalid",req.url.host)
                val raw=okio.Buffer().also { b->req.body?.writeTo(b) }.readUtf8()
                val params=raw.split('&').filter{'=' in it}.associate{
                    it.substringBefore('=') to java.net.URLDecoder.decode(it.substringAfter('='),"UTF-8")}
                fun f(s:String)=params[s]?:req.url.queryParameter(s)
                val data=when(f("api") to f("method")){
                    "SYNO.API.Auth" to "login"->"""{"sid":"unit-session"}"""
                    "SYNO.FileStation.Info" to "get"->"""{"is_manager":${!member}}"""
                    "SYNO.Core.Package" to "list"->{listReads++;val rows=buildJsonArray{
                        if(!(removed&&removeOther))add(buildJsonObject{put("id","Other");put("version","1");put("additional",buildJsonObject { put("dependent_packages",if(hasDependent)buildJsonObject { put(id,"") }else JsonNull) })})
                        if(!removed)add(buildJsonObject{put("id",id);put("version",ver)})};"""{"packages":$rows}"""}
                    "SYNO.Core.Package" to "get"->{
                        assertEquals(JsonPrimitive(id).toString(),f("id"))
                        val deps=if(selfNeedsLib)"""{"Other":""}""" else "null"
                        val key=if(id=="Chat")"pkgwizard_remove_data" else "pkgwizard_remove_config"
                        val wizard="""[{"step_title":"Uninstall","items":[{"desc":"explanation"},{"type":"multiselect","subitems":[{"key":"$key","desc":"pkgmgr:uninstall_wizard_confirm_description"}]}]}]"""
                        val pages=if(knownWizard)JsonPrimitive(java.net.URLEncoder.encode(wizard,"UTF-8")).toString() else if(extraWizard)"""[{"ask_to_remove_files":true}]""" else "null"
                        """{"id":"$id","version":"$ver","additional":{"ctl_uninstall":$ctl,"is_uninstall_pages":${extraWizard||knownWizard},"uninstall_pages":$pages,"dsm_apps":"","dependent_packages":$deps}}"""}
                    "SYNO.Core.Package" to "get_queue"->{queueCalls++
                        val steps=Json.parseToJsonElement(f("operations")!!).jsonArray;assertEquals(id,steps.single().jsonObject["pkg"]!!.jsonPrimitive.content)
                        val checked=if(cascade)JsonArray(steps+buildJsonObject{put("pkg","Other");put("operation","uninstall")}) else steps
                        """{"steps":$checked}"""}
                    "SYNO.Core.Package" to "feasibility_check"->{checks++;assertEquals("uninstall_check",f("type"));assertEquals("""["$id"]""",f("packages"))
                        if(denial)return@addInterceptor Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                            .body("""{"success":false,"error":{"code":4556}}""".toResponseBody()).build()
                        "{}"}
                    "SYNO.Core.Package.Uninstallation" to "uninstall"->{commandCalls++;assertTrue(req.body!!.isOneShot())
                        val allowed=setOf("api","_sid","version","method","id","dsm_apps")
                        assertEquals(if(knownWizard)allowed+"extra_values" else allowed,params.keys)
                        if(knownWizard){
                            val inner=Json.parseToJsonElement(f("extra_values")!!).jsonPrimitive.content
                            val key=if(id=="Chat")"pkgwizard_remove_data" else "pkgwizard_remove_config"
                            assertEquals(buildJsonObject{put(key,false)},Json.parseToJsonElement(inner))
                        }
                        assertEquals(JsonPrimitive(id).toString(),f("id"));assertEquals("[]",f("dsm_apps"))
                        if(ambiguous)throw java.io.IOException("network disconnected")
                        if(converges)removed=true;"""{"id":"$id"}"""}
                    else->error("Unexpected request ${f("api")}/${f("method")}")
                }
                Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body("""{"success":true,"data":$data}""".toResponseBody()).build()
            }.build()
            client=DsmClient(reg,DsmSessionManager(store,reg,base,{http}),base,{http})
        }
        suspend fun act(selected:DsmMarketPackage=row,owner:String?=client.sessionManager.gatewayAccountScope()) =
            client.uninstallSelectedPackage(base(),selected,owner){}
    }
    @Test fun cleanUninstallOnlySelectedWithExplicitKeepDataPolicyAndSuccessfulInventory():Unit=runBlocking {
        Fixture().apply{act();assertEquals(1,commandCalls);assertEquals(1,queueCalls);assertEquals(1,checks);assertEquals(2,listReads)}
    }
    @Test fun noSilentCascadePurgeWizardOrUnsupportedPermissions():Unit=runBlocking {
        for (opt in 0..6) Fixture().apply{
            when(opt){0->member=true;1->ctl=false;2->hasDependent=true;3->extraWizard=true;4->cascade=true;5->denial=true;else->{}}
            val ok=runCatching{act(if(opt==6)row.copy(installedVersion="stale")else row)}
            assertTrue("case $opt",ok.isFailure);assertEquals("case $opt",0,commandCalls)
        }
        Fixture().apply{assertTrue(runCatching{act(owner="different")}.isFailure);assertEquals(0,listReads)}
    }
    @Test fun knownOptionalCloudSyncAndChatWizardsSelectKeepAndForwardDependenciesAreRetained():Unit=runBlocking {
        for (pkg in listOf("Chat","CloudSync")) Fixture(pkg).apply {
            knownWizard=true;selfNeedsLib=true;act()
            assertEquals(1,commandCalls);assertTrue(removed)
        }
    }
    @Test fun noReplayAndNoSuccessUntilSelectedGoneAndOthersRemain():Unit=runBlocking{
        Fixture().apply{ambiguous=true;assertTrue(runCatching{act()}.isFailure);assertEquals(1,commandCalls)}
        Fixture().apply{converges=false;assertTrue(runCatching{act()}.isFailure);assertEquals(1,commandCalls);assertEquals(61,listReads)}
        Fixture().apply{removeOther=true;assertTrue(runCatching{act()}.isFailure);assertEquals(1,commandCalls)}
    }
}
