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
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicBoolean

class NasCloudReceiptTest {
    @get:Rule val ui=createAndroidComposeRule<ComponentActivity>()
    @Test fun reopenedPhoneReadsOnlyStatusAndUsesActualNasCounters() {
        val id=UUID.randomUUID().toString()
        val account=UUID.randomUUID().toString()
        val center=OperationTaskCenter()
        val tickets=CloudTicketStore(ui.activity,account)
        tickets.add(QueuedCloud(id,"download","test.bin","fixture"))
        val samples=AtomicInteger()
        val providerCompleted=AtomicBoolean()
        val registry=DsmApiRegistry().apply{loadFromJson("""{"success":true,"data":{"SYNO.FileStation.Download":{"path":"entry.cgi","minVersion":1,"maxVersion":2}}}""")}
        val profile=object:ProfileRepository{
            override val profileFlow=MutableStateFlow<ServerProfile?>(ServerProfile())
            override fun load()=profileFlow.value
            override fun save(profile:ServerProfile){profileFlow.value=profile}
            override fun clear(){profileFlow.value=null}
        }
        val http=OkHttpClient.Builder().addInterceptor { chain ->
            val req=chain.request()
            val body=if(req.body is FormBody) {
                val f=req.body as FormBody
                check((0 until f.size).any { f.name(it)=="method" && f.value(it)=="login" })
                """{"success":true,"data":{"sid":"fixture-session"}}"""
            } else {
                check(req.url.queryParameter("path")=="/SynoHubCloud/status/$id.json")
                check(req.url.queryParameter("_sid")=="fixture-session")
                samples.incrementAndGet()
                val first=!providerCompleted.get()
                """{"version":1,"id":"$id","state":"${if(first)"running" else "succeeded"}","bytes":${if(first)25 else 100},"total":100}"""
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("ok").body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()
        val base={"https://unit.invalid"};val session=DsmSessionManager(profile,registry,base,{http})
        val repo=FileStationRepository(DsmClient(registry,session,base,{http}))
        ui.setContent { ObserveNasCloudTasks(repo,center,account) }
        ui.waitUntil(15000){center.tasks.value.singleOrNull()?.status==TransferStatus.RUNNING}
        assertEquals(25L,center.tasks.value.single().transferredBytes)
        providerCompleted.set(true)
        ui.waitUntil(15000){center.tasks.value.singleOrNull()?.status==TransferStatus.COMPLETED}
        assertEquals(100L,center.tasks.value.single().transferredBytes)
        assertEquals("succeeded",tickets.last(id)?.str("state"))
        assertTrue(samples.get()>=2)
        tickets.forget(id)
    }
}
