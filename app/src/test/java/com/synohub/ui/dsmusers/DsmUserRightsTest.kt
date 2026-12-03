package com.synohub.ui.dsmusers

import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

/** Synthetic Control Panel replies; verifies the exact one-row DSM write, not a live permission change. */
class DsmUserRightsTest {
    private class Fixture {
        var admin=true
        var writeTakesEffect=true
        var isMember=false
        val groupWrites=mutableListOf<Map<String,String>>()
        val shareWrites=mutableListOf<JsonArray>()
        val ruleWrites=mutableListOf<Pair<String,JsonArray>>()
        var shareMode="inherit"
        var ruleMode="custom"
        var allowed=listOf("192.0.2.10")
        var denied=emptyList<String>()
        private fun groups()="""{"groups":[{"name":"users","is_member":true},{"name":"administrators","is_member":false},
            {"name":"group-fixture","is_member":$isMember}]}"""
        private fun shares()="""{"shares":[{"name":"A","inherit":"ro","is_deny":${shareMode=="deny"},"is_readonly":${shareMode=="read"},
            "is_writable":${shareMode=="write"},"is_custom":false},{"name":"B","is_mask":true,"is_writable":true,"inherit":"-"}]}"""
        private fun ruleData()=when(ruleMode){
            "inherit"->"""{"rules":[]}"""
            "custom"->"""{"rules":[{"app_id":"A","allow_ip":${JsonArray(allowed.map(::JsonPrimitive))},"deny_ip":${JsonArray(denied.map(::JsonPrimitive))}}]}"""
            "allow"->"""{"rules":[{"app_id":"A","allow_ip":["0.0.0.0"],"deny_ip":[]}]}"""
            else->"""{"rules":[{"app_id":"A","deny_ip":["0.0.0.0"],"allow_ip":[]}]}"""
        }
        val client:DsmClient
        init {
            val transport=OkHttpClient.Builder().addInterceptor { ch ->
                val req=ch.request()
                val b=req.body as? FormBody
                val fields=if(b!=null)(0 until b.size).associate { b.name(it) to b.value(it) }
                    else req.url.queryParameterNames.associateWith{req.url.queryParameter(it).orEmpty()}
                val api=fields["api"];val method=fields["method"]!!
                val data=when(api to method) {
                    "SYNO.API.Auth" to "login"->"""{"sid":"fixture"}"""
                    "SYNO.FileStation.Info" to "get"->"""{"is_manager":$admin}"""
                    "SYNO.Core.Group" to "list"->groups()
                    "SYNO.Core.User.Group" to "join"->{
                        groupWrites+=fields
                        if(writeTakesEffect)isMember=fields["join_group"]!="[]"
                        """{"task_id":"1"}"""
                    }
                    "SYNO.Core.User.Group" to "join_status"->"""{"finish":true}"""
                    "SYNO.Core.Share.Permission" to "list_by_user"->shares()
                    "SYNO.Core.Share.Permission" to "set_by_user_group"->{
                        val a=Json.parseToJsonElement(fields["permissions"]!!).jsonArray;shareWrites+=listOf(a)
                        val mode=a.single().jsonObject
                        if(writeTakesEffect)shareMode=when{mode["is_writable"].toString()=="true"->"write";mode["is_readonly"].toString()=="true"->"read";mode["is_deny"].toString()=="true"->"deny";else->"inherit"}
                        "{}"
                    }
                    "SYNO.Core.AppPriv.App" to "list"->"""{"applications":[{"name":"App A","app_id":"A","grant_type":["local"],"supportIP":true},
                        {"name":"Domain only","app_id":"B","grant_type":["domain"]}]}"""
                    "SYNO.Core.AppPriv.Rule" to "get"->ruleData()
                    "SYNO.Core.AppPriv.App" to "preview"->"""{"applications":[{"app_id":"A","privilelge":"allow"}]}"""
                    "SYNO.Core.AppPriv.Rule" to "set","SYNO.Core.AppPriv.Rule" to "delete"->{
                        val a=Json.parseToJsonElement(fields["rules"]!!).jsonArray;ruleWrites+=method to a
                        if(writeTakesEffect) {
                            val rule=a.single().jsonObject
                            if("allow_ip" in rule && "deny_ip" in rule){
                                allowed=rule["allow_ip"]!!.jsonArray.map{it.jsonPrimitive.content};denied=rule["deny_ip"]!!.jsonArray.map{it.jsonPrimitive.content};ruleMode="custom"
                            }else ruleMode=if(method=="delete")"inherit" else if("allow_ip" in rule)"allow" else "deny"
                        }
                        "{}"
                    }
                    else->error("unexpected $api/$method")
                }
                Response.Builder().request(req).protocol(Protocol.HTTP_1_1).message("OK").code(200)
                    .body("""{"success":true,"data":$data}""".toResponseBody()).build()
            }.build()
            val registry=DsmApiRegistry().apply {
                val apis="API.Auth FileStation.Info Core.Group Core.User.Group Core.Share.Permission Core.AppPriv.Rule Core.AppPriv.App".split(' ')
                loadFromJson("""{"success":true,"data":{"""+apis.joinToString(","){""""SYNO.$it":{"path":"entry.cgi","minVersion":1,"maxVersion":2}"""}+"}}")
            }
            val store=object:ProfileRepository{
                override val profileFlow=MutableStateFlow<ServerProfile?>(ServerProfile(username="fixture-me"))
                override fun load()=profileFlow.value
                override fun save(profile:ServerProfile){profileFlow.value=profile}
                override fun clear(){profileFlow.value=null}
            }
            val url={"https://nas.invalid"}
            client=DsmClient(registry,DsmSessionManager(store,registry,url,{transport}),url,{transport})
        }
        val repo get()=DsmUserRights(client)
    }
    @Test fun singleGroupDeltaIsConfirmedWithoutEditingDefaultOrSelfAdmin()=runBlocking {
        val f=Fixture(); val section=RightsSection.GROUPS
        val own=f.repo.list("fixture-me",section)
        assertTrue(own.single{it.id=="users"}.options.isEmpty())
        assertTrue(own.single{it.id=="administrators"}.options.isEmpty())
        val updated=f.repo.set("target",section,"group-fixture",RightValue.MEMBER)
        assertEquals(RightValue.MEMBER,updated.last().value)
        val write=f.groupWrites.single()
        assertEquals("""["group-fixture"]""",write["join_group"]);assertEquals("[]",write["leave_group"]);assertEquals("target",write["name"])
    }
    @Test fun shareReportsInheritedAndMaskAndSendsOnlyModifiedShare()=runBlocking {
        val f=Fixture();val section=RightsSection.SHARES
        val rows=f.repo.list("target",section);assertEquals(RightValue.INHERIT,rows[0].value);assertEquals("ro",rows[0].inherited)
        assertTrue(rows[1].options.isEmpty())
        f.repo.set("target",section,"A",RightValue.WRITE)
        val patch=f.shareWrites.single().single().jsonObject
        assertEquals("A",patch["name"]!!.jsonPrimitive.content);assertEquals(true,patch["is_writable"]!!.jsonPrimitive.boolean)
        assertEquals(false,patch["is_custom"]!!.jsonPrimitive.boolean)
    }
    @Test fun appsKeepCustomIpAndInheritedPrivilegeDistinctAndRemoveOnlyOneUserOverride()=runBlocking {
        val f=Fixture();val section=RightsSection.APPS
        val a=f.repo.list("target",section).single();assertEquals("A",a.id);assertEquals(RightValue.CUSTOM,a.value);assertEquals("allow",a.inherited)
        f.repo.set("target",section,"A",RightValue.DENY)
        val sent=f.ruleWrites[0].second.single().jsonObject
        assertEquals("""["0.0.0.0"]""",sent["deny_ip"].toString());assertFalse("allow_ip" in sent)
        assertEquals(RightValue.INHERIT,f.repo.set("target",section,"A",RightValue.INHERIT).single().value)
        val (method,items)=f.ruleWrites.last();assertEquals("delete",method)
        assertEquals("""{"entity_type":"user","entity_name":"target","app_id":"A"}""",items.single().toString())
        assertTrue(f.repo.list("guest",section).isEmpty())
    }
    @Test fun nonAdminAndMaskedRowsNeverWriteAndLostWritesAreReported() {
        val f=Fixture()
        f.admin=false;assertThrows(IllegalStateException::class.java){runBlocking { f.repo.set("target",RightsSection.SHARES,"A",RightValue.DENY) }}
        f.admin=true;assertThrows(IllegalArgumentException::class.java){runBlocking { f.repo.set("target",RightsSection.SHARES,"B",RightValue.DENY) }}
        assertTrue(f.shareWrites.isEmpty())
        f.writeTakesEffect=false;assertThrows(IllegalStateException::class.java){runBlocking { f.repo.set("target",RightsSection.SHARES,"A",RightValue.DENY) }}
    }
    @Test fun customRulesSendBothIpListsOnlyForSelectedAppAndConfirmExactReadback()=runBlocking {
        val f=Fixture()
        val row=f.repo.list("target",RightsSection.APPS).single()
        assertTrue(RightValue.CUSTOM in row.options)
        val updated=f.repo.setAppIps("target",row,listOf("192.0.2.0/255.255.255.0"),listOf("192.0.2.23")).single()
        assertEquals(listOf("192.0.2.23"),updated.denyIp)
        val patch=f.ruleWrites.single().second.single().jsonObject
        assertEquals("""["192.0.2.0/255.255.255.0"]""",patch["allow_ip"].toString())
        assertEquals("""["192.0.2.23"]""",patch["deny_ip"].toString())
        assertThrows(IllegalStateException::class.java){runBlocking {f.repo.setAppIps("target",row,emptyList(),emptyList())}}
        assertEquals(1,f.ruleWrites.size)
        assertEquals(RightValue.INHERIT,f.repo.setAppIps("target",updated,emptyList(),emptyList()).single().value)
        assertEquals("delete",f.ruleWrites.last().first)
    }
}
