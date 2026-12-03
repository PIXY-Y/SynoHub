package com.synohub.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.synohub.core.dsm.*
import com.synohub.feature.files.BtPackageInstall
import com.synohub.feature.files.CloudPackageInstall
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.HashingSink
import okio.blackholeSink
import okio.buffer
import okio.sink
import okio.source
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.io.File

/** Real Compose buttons + real APK SPK streams; substitute only the NAS HTTP endpoint. */
class NativeDsmInstallSmokeTest {
    @get:Rule val ui=createAndroidComposeRule<ComponentActivity>()
    @Test fun bothAppButtonsSubmitTheirExactBundledBytesToTheCurrentDsmAndConfirmRunning() = exercise(false)
    @Test fun bothUpdatesUseTheirActualNewSpkAndKeepTheExistingVolumeAndDataWithoutUninstall() = exercise(true)
    private fun exercise(upgrading:Boolean) {
        val assets=InstrumentationRegistry.getInstrumentation().targetContext.assets
        fun version(id:String)=if(id=="SynoHubOpenList") "4.2.10-1" else "0.1.3-1"
        val ids=listOf("SynoHubOpenList","SynoHubBT")
        val recorded=CopyOnWriteArrayList<String>()
        val running=if(upgrading) mutableMapOf("SynoHubOpenList" to "0.1.1-1","SynoHubBT" to "0.1.0-1") else mutableMapOf()
        val shown=mutableStateOf("SynoHubOpenList")
        var uploaded=""
        val registry=DsmApiRegistry().apply {
            val names="API.Auth Core.Package Core.Package.Installation Core.Package.Setting Core.Package.Setting.Volume FileStation.Info Entry.Request".split(' ')
            loadFromJson("""{"success":true,"data":{"""+names.joinToString(","){""""SYNO.$it":{"minVersion":1,"maxVersion":2,"path":"entry.cgi"}"""}+"}}")
        }
        val store=object:ProfileRepository {
            override val profileFlow=MutableStateFlow<ServerProfile?>(ServerProfile(username="fixture-admin"))
            override fun load()=profileFlow.value
            override fun save(profile:ServerProfile){profileFlow.value=profile}
            override fun clear(){profileFlow.value=null}
        }
        val http=OkHttpClient.Builder().addInterceptor { chain->
            val req=chain.request();val body=req.body
            val params=if(body?.contentType()?.subtype=="x-www-form-urlencoded"){
                val buf=okio.Buffer();body.writeTo(buf)
                buf.readUtf8().split('&').associate { val parts=it.split('=',limit=2)
                    java.net.URLDecoder.decode(parts[0],"UTF-8") to java.net.URLDecoder.decode(parts[1],"UTF-8") }
            } else req.url.queryParameterNames.associateWith{req.url.queryParameter(it).orEmpty()}
            val method=params["method"]
            val data=when(method) {
                "login"->"""{"sid":"fixture"}"""
                "list"->"""{"packages":["""+running.entries.joinToString(","){"""{"id":"${it.key}","version":"${it.value}","status":"run"}"""}+"]}"
                "get"->when(params["api"]){
                    "SYNO.FileStation.Info"->"""{"is_manager":true}"""
                    "SYNO.Core.Package.Setting"->"""{"volume_list":[{"mount_point":"/volume7"}]}"""
                    else->"""{"default_vol":"/volume7"}"""
                }
                "upload"->{
                    val wire=File.createTempFile("native-spk-qa-",".bin",InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)
                    val body=checkNotNull(req.body);val boundary="--"+checkNotNull(body.contentType()?.parameter("boundary"))
                    try {
                        wire.sink().buffer().use{body.writeTo(it)}
                        check(wire.length()==body.contentLength())
                        wire.source().buffer().use{src->
                            check(src.readUtf8LineStrict()==boundary)
                            var done=false
                            while(!done){
                                var filename:String?=null
                                while(true){
                                    val header=src.readUtf8LineStrict(8192)
                                    if(header.isEmpty())break
                                    check(!header.startsWith("Content-Length:",ignoreCase=true))
                                    Regex("filename=\"([^\"]+)\"").find(header)?.let { filename=it.groupValues[1] }
                                }
                                val file=filename
                                if(file!=null) {
                                    uploaded=when(file){"SynoHubCloud-x86_64.spk"->"SynoHubOpenList";"SynoHubBT-x86_64.spk"->"SynoHubBT";else->error("unknown asset")}
                                    val meta=assets.open(file.removeSuffix(".spk")+".meta").bufferedReader().use{it.readLines()}
                                    check(meta[2]==version(uploaded))
                                    val sink=HashingSink.sha256(blackholeSink())
                                    sink.buffer().use{it.write(src,meta.first().toLong())}
                                    check(sink.hash.hex()==meta[1]);check(src.readUtf8LineStrict()=="");check(src.readUtf8LineStrict()==boundary+"--")
                                    done=true
                                } else {src.readUtf8LineStrict(8192);check(src.readUtf8LineStrict()==boundary)}
                            }
                        }
                    } finally {wire.delete()}
                    recorded+="upload:"+uploaded
                    val task=if(uploaded==ids[0]) JsonPrimitive(4137) else JsonPrimitive("fixture-$uploaded")
                    """{"id":"$uploaded","version":"${version(uploaded)}","task_id":$task,"additional":{"status":"${if(upgrading)"running" else "non_installed"}"},"codesign_error":4532}"""
                }
                "check"->"""{"is_occupied":false,"volume_count":1,"volume_list":[{"mount_point":"/volume7"}],"volume_path":"/volume3"}"""
                "feasibility_check"->"{}"
                "request"->{
                    check(params["api"]=="SYNO.Entry.Request" && params["stop_when_error"]=="true" && params["mode"]=="\"sequential\"")
                    check(req.body?.isOneShot()==true)
                    val steps=Json.parseToJsonElement(params.getValue("compound")).jsonArray
                    val action=if(upgrading)"upgrade" else "install"
                    check(steps.map{it.jsonObject.getValue("method").jsonPrimitive.content}==listOf("check",action,"get"))
                    val apply=steps[1].jsonObject
                    check(apply["volume_path"]==JsonPrimitive(if(upgrading)"/volume3" else "/volume7"))
                    check(apply["force"]==JsonPrimitive(false) && apply["installrunpackage"]==JsonPrimitive(true))
                    check(apply["task_id"]==(if(uploaded==ids[0]) JsonPrimitive(4137) else JsonPrimitive("fixture-$uploaded")))
                    check(apply["check_codesign"]==JsonPrimitive(false))
                    val expectedExtra=if(!upgrading && uploaded=="SynoHubOpenList") """{"wizard_openlist_password":"fixture-long-password"}""" else "{}"
                    check(apply["extra_values"]==JsonPrimitive(expectedExtra))
                    running[uploaded]=version(uploaded); recorded+="$action:"+uploaded
                    buildJsonObject {
                        put("has_fail",false)
                        put("result",buildJsonArray{for(s in steps)add(buildJsonObject{
                            for(k in listOf("api","method","version")) put(k,s.jsonObject.getValue(k))
                            put("success",true);put("data",buildJsonObject{})
                        })})
                    }.toString()
                }
                else->error("unexpected method: $method")
            }
            Response.Builder().request(req).code(200).message("OK").protocol(Protocol.HTTP_1_1)
                .body("""{"success":true,"data":$data}""".toResponseBody()).build()
        }.build()
        val base="https://fixture.invalid"
        val client=DsmClient(registry,DsmSessionManager(store,registry,{base},{http}),{base},{http})
        ui.setContent { if(shown.value=="SynoHubBT") BtPackageInstall(client,base) else CloudPackageInstall(client,base) }
        val button=if(upgrading)bi("同意并更新到 NAS","Agree and update on NAS") else bi("同意并安装到 NAS","Agree and install on NAS")
        for(id in ids) {
            ui.runOnIdle {shown.value=id}
            ui.waitUntil(15000){ui.onAllNodesWithText(button).fetchSemanticsNodes().isNotEmpty()}
            ui.onNodeWithText("4532",substring=true).assertExists()
            assertFalse("upload:"+id in recorded)
            if(!upgrading && id=="SynoHubOpenList") ui.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextReplacement("fixture-long-password")
            ui.onNodeWithText(button).performClick()
            ui.waitUntil(40000) {ui.onAllNodesWithText(bi("已安装，运行中","Installed and running")+" · "+version(id)).fetchSemanticsNodes().isNotEmpty()}
        }
        val action=if(upgrading)"upgrade" else "install"
        assertEquals(ids.flatMap{listOf("upload:"+it,"$action:"+it)},recorded)
    }
}
