package com.synohub.feature.photos

import androidx.test.platform.app.InstrumentationRegistry
import com.synohub.core.dsm.*
import com.synohub.feature.files.FileStationRepository
import com.synohub.feature.files.FilesViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class FileRemovalTimelineTest {
    @Test fun confirmedFileDeletionHidesOnlyExactPathEvenWhilePhotosServesStaleIndex() {
        val inst=InstrumentationRegistry.getInstrumentation()
        val base="https://fixture.invalid"
        val profile=ServerProfile(username="me",lanHost="fixture.invalid")
        val profiles=object:ProfileRepository {
            override val profileFlow=MutableStateFlow<ServerProfile?>(profile)
            override fun load()=profile
            override fun clear()=Unit
            override fun save(profile:ServerProfile)=Unit
        }
        val registry=DsmApiRegistry().apply { loadFromJson("""{"success":true,"data":{"""+
            listOf("API.Auth","FileStation.Delete","FileStation.List","Foto.Browse.Item").joinToString(","){ """"SYNO.$it":{"path":"entry.cgi","minVersion":1,"maxVersion":7}""" }+"}}") }
        val requests=AtomicInteger()
        val reallyPresent=java.util.concurrent.atomic.AtomicBoolean(false)
        val http=OkHttpClient.Builder().addInterceptor { chain ->
            val req=chain.request()
            val f=req.body as? FormBody
            fun p(k:String)=req.url.queryParameter(k)?:f?.let { form->(0 until form.size).find { form.name(it)==k }?.let(form::value) }
            val data=when(p("api")) {
                "SYNO.API.Auth" -> """{"sid":"fixture"}"""
                "SYNO.FileStation.List" -> if (p("method") != "getinfo") """{"shares":[]}"""
                    else if (reallyPresent.get()) """{"files":[{"path":"/home/Photos/A/same.webp","name":"same.webp","isdir":false}]}"""
                    else """{"files":[{"path":"/home/Photos/A/same.webp","code":408}]}"""
                "SYNO.FileStation.Delete" -> { requests.incrementAndGet();"{}" }
                "SYNO.Foto.Browse.Item" -> """{"list":[{"id":1,"filename":"same.webp","additional":{"folder":"/A"}},{"id":2,"filename":"same.webp","additional":{"folder":"/B"}}]}"""
                else -> error("Unexpected fixture API: ${p("api")}")
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"success":true,"data":$data}""".toResponseBody("application/json".toMediaType())).build()
        }.build()
        val client=DsmClient(registry,DsmSessionManager(profiles,registry,{base},{http}),{base},{http})
        val transfers=TransferManager(inst.targetContext,client,OperationTaskCenter())
        lateinit var photos:PhotosViewModel;lateinit var files:FilesViewModel
        inst.runOnMainSync { photos=PhotosViewModel(PhotosRepository(client),transfers);files=FilesViewModel(FileStationRepository(client),transfers) }
        fun await(ids:List<Long>) {
            val end=android.os.SystemClock.elapsedRealtime()+8000
            while(photos.uiState.value.withFileChanges().items.map { it.id }!=ids && android.os.SystemClock.elapsedRealtime()<end) Thread.sleep(40)
            assertEquals(ids,photos.uiState.value.withFileChanges().items.map { it.id })
        }
        await(listOf(1,2));val path="/homes/me/Photos/A/same.webp"
        inst.runOnMainSync { files.deleteFiles(listOf(path)) }
        await(listOf(2));assertEquals(1,requests.get())
        runBlocking { client.notifyLibraryFilesChanged("another-account",setOf(path),restored=true) }
        await(listOf(2))
        // The server deliberately serves the same stale photo index past its former 60 s timeout.
        Thread.sleep(61_500)
        await(listOf(2))
        reallyPresent.set(true) // External restore: only a positive File Station row is proof.
        inst.runOnMainSync { photos.reload() }
        await(listOf(1,2))
    }
}
