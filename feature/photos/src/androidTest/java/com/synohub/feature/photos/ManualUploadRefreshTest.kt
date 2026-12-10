package com.synohub.feature.photos

import android.content.ContentValues
import android.provider.MediaStore
import android.util.Base64
import androidx.test.platform.app.InstrumentationRegistry
import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

/** Run with no arguments for an isolated fixture; the optional loopback relay
 * forwards only two synthetic PNG uploads and looks up their exact random names.
 * This test never enumerates the emulator's MediaStore or another user's photos. */
class ManualUploadRefreshTest {
    @Test fun pickerResultUploadsToPhotoLibraryInBothSpacesAndRefreshesWithoutGestures() {
        val inst=InstrumentationRegistry.getInstrumentation()
        val args=InstrumentationRegistry.getArguments()
        val port=args.getString("photoFixturePort")?.toIntOrNull()
        val run=args.getString("photoFixtureRun") ?: UUID.randomUUID().toString().replace("-","")
        require(run.matches(Regex("[0-9a-f]{32}")))
        val png=Base64.decode("iVBORw0KGgoAAAANSUhEUgAAAAwAAAAGCAIAAAB4jOjWAAAAEUlEQVR4nGN40qtEEDEMVUUAX3VxWUAgCXIAAAAASUVORK5CYII=",Base64.DEFAULT)
        val names=PhotoSpace.entries.associateWith { "SynoHubQA"+run+(if (it==PhotoSpace.PERSONAL) "P" else "S")+".png" }
        val received=ConcurrentHashMap.newKeySet<String>()
        val error=AtomicReference<String?>()
        fun exchange(q:JSONObject):JSONObject {
            requireNotNull(port)
            return Socket("127.0.0.1",port).use { sock->
                sock.soTimeout=35_000
                val line=q.put("run",run).toString()+"\n"
                sock.getOutputStream().write(line.toByteArray());sock.getOutputStream().flush()
                JSONObject(sock.getInputStream().bufferedReader().readLine()).also { check(it.optBoolean("ok")){it.optString("error","fixture relay rejected request")} }
            }
        }
        val base="https://qa.invalid"
        val http=OkHttpClient.Builder().addInterceptor { chain ->
            val r=chain.request();check(r.url.host=="qa.invalid")
            if (r.url.encodedPath.endsWith("/cloud.cgi")) {
                // The relay and stand-alone part of this fixture both exercise legacy File Station.
                return@addInterceptor Response.Builder().request(r).protocol(Protocol.HTTP_1_1)
                    .code(404).message("Not found").body("".toResponseBody()).build()
            }
            val api=r.url.queryParameter("api").orEmpty()
            val result=try {
                when {
                    api=="SYNO.FileStation.Upload" -> {
                        val b=Buffer().also { r.body!!.writeTo(it) }.readByteArray()
                        val text=b.toString(Charsets.ISO_8859_1)
                        val sp=names.entries.single { text.contains("filename=\""+it.value+"\"") }.key
                        val dest=manualUploadDestination(sp, null, null, java.time.YearMonth.now())
                        check(text.substringAfter("name=\"path\"").substringAfter("\r\n\r\n").substringBefore("\r\n")==dest) { "manual upload destination differs from default PhotoLibrary year/month" }
                        if(port!=null) exchange(JSONObject().put("op","upload").put("space",sp.name)
                            .put("mime",r.body!!.contentType().toString()).put("body",Base64.encodeToString(b,Base64.NO_WRAP)))
                        received.add(names.getValue(sp));JSONObject()
                    }
                    api.endsWith(".Browse.Item") || api.endsWith(".Search.Search") -> {
                        val sp=PhotoSpace.entries.single { api.startsWith(it.apiPrefix+".") };val name=names.getValue(sp)
                        if (api.endsWith(".Search.Search")) check(r.url.queryParameter("keyword")?.trim('"')==name)
                        val visible=received.contains(name) && (port==null || exchange(JSONObject().put("op","visible").put("space",sp.name)).optBoolean("visible"))
                        val list=JSONArray()
                        if(visible) list.put(JSONObject().put("id",if(sp==PhotoSpace.PERSONAL)11 else 22).put("filename",name).put("filesize",png.size).put("type","photo").put("time",1760001000))
                        JSONObject().put("list",list)
                    }
                    else -> JSONObject().put("sid","fixture").put("list",JSONArray())
                }
            } catch(e:Exception) { error.set(e.message ?: "fixture failed");throw java.io.IOException("fixture validation failed",e) }
            Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(JSONObject().put("success",true).put("data",result).toString().toResponseBody("application/json".toMediaType())).build()
        }.build()
        val registry=DsmApiRegistry().apply { loadFromJson("""{"success":true,"data":{"""+listOf("API.Auth","Foto.Browse.Item","FotoTeam.Browse.Item","Foto.Search.Search","FotoTeam.Search.Search","FileStation.Upload").joinToString(","){""""SYNO.$it":{"path":"entry.cgi","minVersion":1,"maxVersion":7}"""}+"}}") }
        val profiles=object:ProfileRepository {
            override val profileFlow=MutableStateFlow<ServerProfile?>(ServerProfile(username="fixture",lanHost="qa.invalid"))
            override fun load()=profileFlow.value
            override fun save(profile:ServerProfile){profileFlow.value=profile}
            override fun clear(){profileFlow.value=null}
        }
        val client=DsmClient(registry,DsmSessionManager(profiles,registry,{base},{http}),{base},{http})
        val ctx=inst.targetContext
        val manager=TransferManager(ctx,client,OperationTaskCenter())
        lateinit var vm:PhotosViewModel
        inst.runOnMainSync { vm=PhotosViewModel(PhotosRepository(client),manager) }
        val resolver=ctx.contentResolver
        for(sp in PhotoSpace.entries) {
            val name=names.getValue(sp)
            val uri=checkNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,ContentValues().apply{
                put(MediaStore.Images.Media.DISPLAY_NAME,name);put(MediaStore.Images.Media.MIME_TYPE,"image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/");put(MediaStore.Images.Media.IS_PENDING,1)
            }))
            try {
                resolver.openOutputStream(uri)!!.use { it.write(png) }
                resolver.update(uri,ContentValues().apply{put(MediaStore.Images.Media.IS_PENDING,0)},null,null)
                inst.runOnMainSync { vm.selectSpace(sp) }
                fun waitFor(timeout:Long,detail:String,check:()->Boolean){
                    val end=android.os.SystemClock.elapsedRealtime()+timeout
                    while(!check() && android.os.SystemClock.elapsedRealtime()<end){
                        error.get()?.let{fail(it)};Thread.sleep(100)
                    }
                    assertTrue(detail+"; task="+manager.tasks.value.firstOrNull{it.name==name}?.status+"; error="+vm.uiState.value.error,check())
                }
                waitFor(10_000,"initial timeline"){ !vm.uiState.value.isLoading && vm.uiState.value.space==sp }
                inst.runOnMainSync { vm.uploadMedia(resolver,sp,listOf(uri)) }
                waitFor(if(port==null)12_000 else 50_000,"upload should appear without changing tab or refreshing"){
                    vm.uiState.value.items.any{it.space==sp && it.filename==name} && manager.tasks.value.any{it.name==name && it.status==TransferStatus.COMPLETED}
                }
            } finally { resolver.delete(uri,null,null) }
        }
    }
}
