package com.synohub.ui

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import coil.ImageLoader
import com.synohub.core.dsm.*
import com.synohub.feature.files.*
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import java.net.URLDecoder
import java.util.concurrent.atomic.AtomicInteger
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class RootShareActionTest {
    @get:Rule val ui=createAndroidComposeRule<ComponentActivity>()
    @Test fun rootShareNeedsAllThreeConfirmationsAndCanCancelAtEveryStep(){
        val base="https://root-share-test.invalid"
        val profiles=object:ProfileRepository{
            override val profileFlow=MutableStateFlow<ServerProfile?>(ServerProfile(username="test",password="fixture-profile-password"))
            override fun load()=profileFlow.value
            override fun save(profile:ServerProfile)=Unit
            override fun clear()=Unit
        }
        val reg=DsmApiRegistry().apply{loadFromJson("""{"success":true,"data":{"""+
            listOf("SYNO.API.Auth","SYNO.Core.Share","SYNO.Core.User.PasswordConfirm","SYNO.FileStation.List","SYNO.FileStation.Info").joinToString(","){""""$it":{"path":"entry.cgi","minVersion":1,"maxVersion":7}"""}+"}}")}
        var recycle=0
        val proofs=AtomicInteger()
        val deletes=AtomicInteger()
        val http=OkHttpClient.Builder().addInterceptor{chain->
            val r=chain.request();check(r.url.host=="root-share-test.invalid")
            val f=r.body?.let{body->Buffer().let{ b->body.writeTo(b);b.readUtf8() }}.orEmpty().split('&')
                .filter{'=' in it}.associate{it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='),"UTF-8")}
            fun field(k:String)=r.url.queryParameter(k)?:f[k]
            fun success(data:String)="""{"success":true,"data":$data}"""
            val payload=when(field("api") to field("method")){
                "SYNO.API.Auth" to "login" -> success("""{"sid":"fixture"}""")
                "SYNO.FileStation.Info" to "get" -> success("""{"is_manager":true}""")
                "SYNO.FileStation.List" to "list_share" -> success(if(deletes.get()==0)
                    """{"shares":[{"name":"QA-Share","path":"/QA-Share","isdir":true}]}""" else """{"shares":[]}""")
                "SYNO.Core.Share" to "get" -> if(deletes.get()==0)
                    success("""{"name":"QA-Share","uuid":"fixture-uuid","vol_path":"/volume1","is_usb_share":false}""")
                    else """{"success":false,"error":{"code":402}}"""
                "SYNO.Core.Share" to "validate_delete" -> success("{}")
                "SYNO.Core.User.PasswordConfirm" to "auth" -> {
                    assertEquals("\"fixture-profile-password\"",field("password"))
                    proofs.incrementAndGet()
                    success("""{"SynoConfirmPWToken":"fixture-proof"}""")
                }
                "SYNO.Core.Share" to "delete" -> {
                    assertEquals("""["QA-Share"]""",field("name"))
                    assertEquals(1,proofs.get())
                    deletes.incrementAndGet()
                    success("{}")
                }
                else -> error("Unexpected request outside shared-folder flow")
            }
            Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(payload.toResponseBody()).build()
        }.build()
        val dsm=DsmClient(reg,DsmSessionManager(profiles,reg,{base},{http}),{base},{http})
        val vm=FilesViewModel(FileStationRepository(dsm),TransferManager(ui.activity,dsm))
        val images=ImageLoader(ui.activity)
        ui.setContent{MaterialTheme{FilesScreen(vm,base,images,onRecycle={recycle++})}}
        fun shown(text:String){ui.waitUntil(15_000){ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()}}
        fun button(zh:String,en:String){val label=bi(zh,en);shown(label);ui.onNodeWithText(label).performClick()}
        fun noMutation(){assertEquals(0,proofs.get());assertEquals(0,deletes.get())}
        fun openFromGrid(){ui.onNodeWithText("QA-Share").performTouchInput{longClick()}}
        fun acceptFirst(){shown(bi("是否删除共享文件夹？","Delete this shared folder?"));button("删除","Delete")}
        fun acceptSecond(){shown(bi("是否真的要删除？","Are you sure you want to delete it?"));button("确认删除","Confirm deletion")}
        shown("QA-Share");ui.onNodeWithContentDescription(bi("更多操作","More actions")).performClick()
        ui.onNodeWithText(bi("删除共享文件夹","Delete shared folder")).performClick()
        shown(bi("是否删除共享文件夹？","Delete this shared folder?"))
        button("取消","Cancel");noMutation()
        ui.runOnIdle{vm.toggleViewMode()}
        openFromGrid();acceptFirst()
        shown(bi("是否真的要删除？","Are you sure you want to delete it?"))
        button("取消","Cancel");noMutation()
        openFromGrid();acceptFirst();acceptSecond()
        shown(bi("执行删除后无法找回","This deletion cannot be undone"))
        button("取消","Cancel");noMutation()
        openFromGrid();acceptFirst();acceptSecond();noMutation()
        button("永久删除","Delete permanently")
        ui.waitUntil(15_000){deletes.get()==1 && ui.onAllNodesWithText("QA-Share").fetchSemanticsNodes().isEmpty()}
        assertEquals(1,proofs.get())
        assertEquals(1,deletes.get())
        assertEquals(0,recycle)
    }
}
