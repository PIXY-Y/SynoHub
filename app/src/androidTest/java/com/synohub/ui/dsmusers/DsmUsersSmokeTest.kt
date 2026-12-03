package com.synohub.ui.dsmusers

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/** In-process API fixture, no NAS or real user records. */
class DsmUsersSmokeTest {
    @get:Rule val ui=createAndroidComposeRule<ComponentActivity>()
    private class Fixture(val admin:Boolean){
        val actor=if(admin)"fixture-admin" else "fixture-reader"
        val offsets=CopyOnWriteArrayList<Int>()
        val writes=CopyOnWriteArrayList<Map<String,String>>()
        val readAfterWrite=CopyOnWriteArrayList<String>()
        var desc="initial fixture";var joined=false
        fun client():DsmClient{
            val origin={"https://dsm-accounts-fixture.invalid"}
            val http=OkHttpClient.Builder().addInterceptor{chain->
                val request=chain.request();check(request.url.host=="dsm-accounts-fixture.invalid")
                val form=request.body as? FormBody
                val p=buildMap{
                    for(k in request.url.queryParameterNames)put(k,request.url.queryParameter(k).orEmpty())
                    if(form!=null)for(n in 0 until form.size)put(form.name(n),form.value(n))
                }
                val api=p["api"].orEmpty();val method=p["method"].orEmpty()
                val data=when{
                    method=="login"->"""{"sid":"only-test"}"""
                    api=="SYNO.FileStation.Info"->"""{"is_manager":$admin}"""
                    api=="SYNO.Core.User"&&method=="list"->{
                        check(admin);val off=p.getValue("offset").toInt();offsets+=off
                        val names=when(off){0->(1..100).map{"first-page-$it"};100->listOf("second-page-test");else->error("wrong page")}
                        JsonObject(mapOf("total" to JsonPrimitive(101),"users" to buildJsonArray{
                            for(n in names)add(buildJsonObject{put("name",n);put("expired","normal")})
                        })).toString()
                    }
                    api=="SYNO.Core.User"&&method=="get"->{
                        check(admin&&p["name"]=="second-page-test");if(writes.any{it["api"]==api})readAfterWrite+=api
                        """{"users":[{"name":"second-page-test","description":"$desc","email":"fixture@example.invalid","expired":"normal","cannot_chg_passwd":false}]}"""
                    }
                    api=="SYNO.Core.User"&&method=="set"->{
                        check(admin);writes+=p;desc=p.getValue("description");"{}"
                    }
                    api=="SYNO.Core.Group"->{
                        check(admin&&p["user"]=="second-page-test")
                        if(writes.any{it["api"]=="SYNO.Core.User.Group"})readAfterWrite+=api
                        """{"groups":[{"name":"users","is_member":true},{"name":"fixture-crew","is_member":$joined}]}"""
                    }
                    api=="SYNO.Core.User.Group"&&method=="join"->{
                        check(admin&&p["join_group"]=="""["fixture-crew"]""");writes+=p;joined=true;"{}"
                    }
                    else->error("unexpected fixture request: $api.$method")
                }
                Response.Builder().protocol(Protocol.HTTP_1_1).code(200).message("OK").request(request)
                    .body("""{"success":true,"data":$data}""".toResponseBody("application/json".toMediaType())).build()
            }.build()
            val reg=DsmApiRegistry().apply{loadFromJson("""{"success":true,"data":{
                "SYNO.FileStation.Info":{"path":"entry.cgi","minVersion":1,"maxVersion":2},
                "SYNO.Core.User":{"path":"entry.cgi","minVersion":1,"maxVersion":1},
                "SYNO.Core.Group":{"path":"entry.cgi","minVersion":1,"maxVersion":1},
                "SYNO.Core.User.Group":{"path":"entry.cgi","minVersion":1,"maxVersion":1}
            }}""")}
            val store=object:ProfileRepository{
                override val profileFlow=MutableStateFlow<ServerProfile?>(ServerProfile(username=actor))
                override fun load()=profileFlow.value
                override fun save(profile:ServerProfile){profileFlow.value=profile}
                override fun clear(){profileFlow.value=null}
            }
            val session=DsmSessionManager(store,reg,origin,{http})
            runBlocking{session.refreshSession()}
            return DsmClient(reg,session,origin,{http})
        }
    }
    private fun fixture(admin:Boolean):Fixture{
        val f=Fixture(admin);val c=f.client()
        ui.setContent{MaterialTheme{DsmAccountsScreen(c,f.actor){Text("switch-account-fixture")}}}
        return f
    }
    private fun await(match:SemanticsMatcher){
        ui.waitUntil(12_000){ui.onAllNodes(match).fetchSemanticsNodes().isNotEmpty()}
    }
    @Test fun normalAccountGetsSwitchActionAndNeverListsOrModifiesUsers(){
        val f=fixture(false);val label=bi("切换管理员账号","Switch to an administrator")
        await(hasText(label));ui.onNodeWithText(label).performClick();ui.onNodeWithText("switch-account-fixture").assertExists()
        assertTrue(f.offsets.isEmpty());assertTrue(f.writes.isEmpty())
    }
    @Test fun pagesReadIndependentlyAndOnlySelectedFieldsAndMembershipAreWrittenAndConfirmed(){
        val f=fixture(true);val search=bi("搜索 NAS 用户","Find a NAS user");await(hasText(search))
        assertEquals(listOf(0,100),f.offsets.toList())
        ui.onNodeWithText(search).performTextInput("second-page-test")
        ui.onNode(hasText("second-page-test") and hasClickAction() and !hasSetTextAction()).performClick()
        val desc=bi("描述","Description");await(hasText(desc));ui.onNodeWithText(desc).performTextReplacement("updated fixture")
        ui.onNodeWithText(bi("保存用户信息","Save user info")).performScrollTo().performClick()
        await(hasText(bi("DSM 已确认修改","DSM confirmed the change")))
        assertEquals(setOf("api","version","method","_sid","description","name"),f.writes.single().keys)
        assertEquals("second-page-test",f.writes.single()["name"]);assertEquals("updated fixture",f.desc)
        ui.onNodeWithText(bi("用户群组","Groups")).performClick()
        await(hasText("fixture-crew"));ui.onNodeWithText("fixture-crew").performClick()
        ui.onNode(hasText(bi("已加入","Member")) and hasAnyAncestor(isDialog())).performClick()
        ui.onNodeWithText(bi("保存到 DSM","Save to DSM")).performClick()
        await(hasText("fixture-crew") and hasText(bi("已加入","Member")))
        assertTrue(f.joined);assertEquals("[]",f.writes.last()["leave_group"])
        assertEquals(setOf("SYNO.Core.User","SYNO.Core.Group"),f.readAfterWrite.toSet())
    }
}
