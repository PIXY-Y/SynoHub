package com.synohub.ui

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class UploadNameConflictDialogTest {
    @get:Rule val ui=createAndroidComposeRule<ComponentActivity>()
    @Test fun renameToAnotherConflictThenOverwriteOrSkip() {
        val actual=CopyOnWriteArrayList<String>()
        val successful=CopyOnWriteArrayList<String>()
        val profile=ServerProfile(username="fixture",lanHost="fixture.invalid")
        val profiles=object:ProfileRepository{
            override val profileFlow=MutableStateFlow<ServerProfile?>(profile)
            override fun load()=profile
            override fun save(profile:ServerProfile)=Unit
            override fun clear()=Unit
        }
        val base={"https://fixture.invalid"}
        val reg=DsmApiRegistry().apply { loadFromJson("""{"success":true,"data":{"SYNO.API.Auth":{"path":"entry.cgi","minVersion":1,"maxVersion":7},"SYNO.FileStation.Upload":{"path":"entry.cgi","minVersion":3,"maxVersion":3}}}""") }
        val http=OkHttpClient.Builder().addInterceptor { chain ->
            val req=chain.request()
            val reply=if(req.body is FormBody || req.method=="GET") """{"success":true,"data":{"sid":"test"}}""" else {
                val raw=Buffer().also{req.body!!.writeTo(it)}.readUtf8()
                val name=listOf("a.webp","b.webp").single { raw.contains("filename=\"$it\"") }
                val overwrite=raw.contains("name=\"overwrite\"")
                actual.add("$name:$overwrite")
                if(overwrite) """{"success":true,"data":{}}""" else """{"success":false,"error":{"code":1805}}"""
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(reply.toResponseBody("application/json".toMediaType())).build()
        }.build()
        val client=DsmClient(reg,DsmSessionManager(profiles,reg,base,{http}),base,{http})
        val tm=TransferManager(ui.activity,client,OperationTaskCenter())
        ui.setContent{MaterialTheme{UploadNameConflictDialog(tm.uploadNamePrompts,profile.storageNamespace())}}
        fun start()=tm.enqueueUpload("/home","a.webp","image/webp",1,openStream={ byteArrayOf(1).inputStream() },onCompleted={successful.add(it)})
        fun prompt(name:String) {ui.waitUntil(8000){ui.onAllNodesWithText("/home/$name",substring=true).fetchSemanticsNodes().isNotEmpty()}}
        start();prompt("a.webp");ui.onNodeWithText(bi("重命名","Rename")).performClick()
        ui.onNode(hasSetTextAction()).performTextReplacement("b.webp")
        ui.onNodeWithText(bi("使用新文件名","Use new name")).performClick();prompt("b.webp")
        ui.onNodeWithText(bi("覆盖","Overwrite")).performClick()
        ui.waitUntil(8000){successful.isNotEmpty()}
        val id=start();prompt("a.webp");ui.onNodeWithText(bi("跳过","Skip")).performClick()
        ui.waitUntil(8000){tm.tasks.value.any{it.id==id && it.status==TransferStatus.CANCELLED}}
        assertEquals(listOf("a.webp:false","b.webp:false","b.webp:true","a.webp:false"),actual.toList())
        assertEquals(listOf("b.webp"),successful.toList())
    }
}
