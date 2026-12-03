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
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class RootShareActionTest {
    @get:Rule val ui=createAndroidComposeRule<ComponentActivity>()
    @Test fun rootMenuAndGridLongPressLeadToShareConfirmationNotFileRecycle(){
        val base="https://root-share-test.invalid"
        val profiles=object:ProfileRepository{
            override val profileFlow=MutableStateFlow<ServerProfile?>(ServerProfile(username="test"))
            override fun load()=profileFlow.value
            override fun save(profile:ServerProfile)=Unit
            override fun clear()=Unit
        }
        val reg=DsmApiRegistry().apply{loadFromJson("""{"success":true,"data":{"""+
            listOf("SYNO.API.Auth","SYNO.Core.Share","SYNO.FileStation.List","SYNO.FileStation.Info").joinToString(","){""""$it":{"path":"entry.cgi","minVersion":1,"maxVersion":7}"""}+"}}")}
        var recycle=0
        val http=OkHttpClient.Builder().addInterceptor{chain->
            val r=chain.request();check(r.url.host=="root-share-test.invalid")
            val f=r.body as? FormBody
            fun field(k:String)=r.url.queryParameter(k)?:f?.let{(0 until it.size).firstOrNull{i->it.name(i)==k}?.let(it::value)}
            val data=when(field("api") to field("method")){
                "SYNO.API.Auth" to "login" -> """{"sid":"fixture"}"""
                "SYNO.FileStation.Info" to "get" -> """{"is_manager":true}"""
                "SYNO.FileStation.List" to "list_share" -> """{"shares":[{"name":"QA-Share","path":"/QA-Share","isdir":true}]}"""
                "SYNO.Core.Share" to "get" -> """{"name":"QA-Share","uuid":"fixture-uuid","vol_path":"/volume1","is_usb_share":false}"""
                "SYNO.Core.Share" to "validate_delete" -> "{}"
                else -> error("Unexpected request; no delete is allowed in this fixture")
            }
            Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(200).message("OK").body("""{"success":true,"data":$data}""".toResponseBody()).build()
        }.build()
        val dsm=DsmClient(reg,DsmSessionManager(profiles,reg,{base},{http}),{base},{http})
        val vm=FilesViewModel(FileStationRepository(dsm),TransferManager(ui.activity,dsm))
        val images=ImageLoader(ui.activity)
        ui.setContent{MaterialTheme{FilesScreen(vm,base,images,onRecycle={recycle++})}}
        fun shown(text:String){ui.waitUntil(15_000){ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()}}
        shown("QA-Share");ui.onNodeWithContentDescription("更多操作").performClick()
        ui.onNodeWithText(bi("删除共享文件夹","Delete shared folder")).performClick()
        val label=bi("输入完整共享名","Type the exact share name");shown(label)
        ui.onNodeWithText(bi("永久删除","Delete permanently")).assertIsNotEnabled()
        ui.onNodeWithText(bi("关闭","Close")).performClick()
        ui.runOnIdle{vm.toggleViewMode()}
        ui.onNodeWithText("QA-Share").performTouchInput{longClick()}
        shown(label);ui.onNodeWithText(bi("关闭","Close")).performClick()
        assertEquals(0,recycle)
    }
}
