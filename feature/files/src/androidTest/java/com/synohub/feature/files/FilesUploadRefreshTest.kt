package com.synohub.feature.files

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class FilesUploadRefreshTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun confirmedUploadsRefreshOpenFolderButNeverNavigateBack() {
        val profile = ServerProfile(username="fixture", lanHost="fixture.invalid")
        val profiles = object : ProfileRepository {
            override val profileFlow=MutableStateFlow<ServerProfile?>(profile)
            override fun load()=profile
            override fun save(profile:ServerProfile)=Unit
            override fun clear()=Unit
        }
        val registry=DsmApiRegistry().apply { loadFromJson("""{"success":true,"data":{"SYNO.API.Auth":{"path":"auth.cgi","minVersion":1,"maxVersion":7},"SYNO.FileStation.List":{"path":"entry.cgi","minVersion":1,"maxVersion":2},"SYNO.FileStation.Upload":{"path":"entry.cgi","minVersion":2,"maxVersion":3}}}""") }
        val uploaded=AtomicInteger()
        val secondStarted=CountDownLatch(1)
        val secondReply=CountDownLatch(1)
        val http=OkHttpClient.Builder().addInterceptor { chain ->
            val req=chain.request()
            val form=req.body as? FormBody
            val method=req.url.queryParameter("method") ?: form?.let { body ->
                (0 until body.size).firstOrNull { body.name(it)=="method" }?.let(body::value)
            }
            val data=when(method) {
                "login" -> """{"sid":"test"}"""
                "list_share" -> """{"shares":[]}"""
                "list" -> {
                    val folder=req.url.queryParameter("folder_path")
                    val names=if (folder=="/A") listOf("old")+(1..uploaded.get()).map { "new$it" } else listOf("other")
                    val files=names.joinToString { """{"name":"$it","path":"$folder/$it","isdir":false}""" }
                    """{"files":[$files]}"""
                }
                "upload" -> {
                    if (uploaded.get()==1) { secondStarted.countDown(); check(secondReply.await(8,TimeUnit.SECONDS)) }
                    uploaded.incrementAndGet()
                    "{}"
                }
                else -> error("Unexpected request: $method")
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"success":true,"data":$data}""".toResponseBody("application/json".toMediaType())).build()
        }.build()
        val base={ "https://fixture.invalid" }
        val client=DsmClient(registry,DsmSessionManager(profiles,registry,base,{http}),base,{http})
        val transfers=TransferManager(ui.activity,client,OperationTaskCenter())
        val model=ui.runOnIdle { FilesViewModel(FileStationRepository(client),transfers) }
        ui.runOnIdle { model.loadPath("/A") }
        ui.waitUntil(8000) { model.uiState.value.items.any { it.name=="old" } }
        ui.runOnIdle { model.toggleSelection("/A/old") }
        // No UI callback on the first upload, as in ACTION_SEND.
        fun upload(name:String, after:()->Unit={})=transfers.enqueueUpload("/A",name,"text/plain",1,
            openStream={byteArrayOf(7).inputStream()},onCompleted={after()})
        upload("new1")
        ui.waitUntil(8000) { model.uiState.value.items.any { it.name=="new1" } }
        assertEquals(setOf("/A/old"),model.uiState.value.selectedPaths)
        val delivered=CountDownLatch(1)
        upload("new2"){delivered.countDown()}
        try {
            assertTrue(secondStarted.await(8,TimeUnit.SECONDS))
            ui.runOnIdle { model.loadPath("/B") }
            ui.waitUntil(8000) { model.uiState.value.items.any { it.name=="other" } }
        } finally { secondReply.countDown() }
        assertTrue(delivered.await(8,TimeUnit.SECONDS))
        ui.runOnIdle { assertEquals("/B",model.uiState.value.currentPath); assertEquals("other",model.uiState.value.items.single().name) }
        ui.runOnIdle { model.loadPath("/A") }
        ui.waitUntil(8000) { model.uiState.value.items.any { it.name=="new2" } }
    }
}
