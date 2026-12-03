package com.synohub.feature.files

import androidx.test.platform.app.InstrumentationRegistry
import com.synohub.core.network.HttpClientFactory
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Opt-in real device smoke. A short-lived DSM session and disposable WebDAV test folder only.
 * The operator supplies the fixture in test-app private storage; it is never packaged in an APK.
 * Each instrumentation invocation exits immediately after the NAS accepts the command. */
class NasDrivePhysicalTest{
    @Test fun submitAndExit()=runBlocking {
        val f=File(InstrumentationRegistry.getInstrumentation().context.filesDir,"drive-live-fixture.json")
        assumeTrue(f.isFile)
        val p=Json.parseToJsonElement(f.readText()).jsonObject;check(f.delete())
        fun str(k:String)=p.getValue(k).jsonPrimitive.content
        val url=str("url");val pin=str("pin");check(pin.matches(Regex("[a-fA-F0-9]{64}"))&&url.startsWith("https://"))
        val wire=NasDriveWire(url,HttpClientFactory.create(true,pin,setOf(java.net.URI(url).host)).newBuilder()
            .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build())
        suspend fun api(a:String,body:JsonObject=buildJsonObject{}):JsonElement=wire.request(str("sid"),a,body).driveData()
        fun mine(h:JsonElement)=h.jsonObject.getValue("drives").jsonArray.map{it.jsonObject}.singleOrNull{it.getValue("name").jsonPrimitive.content==str("alias")}
        check(str("alias").startsWith("qa-"));check(str("folder").startsWith("/NAS/qa-"));check(str("filename").startsWith("qa-"))
        val batch=p["batch"]?.jsonPrimitive?.booleanOrNull==true
        fun batchNames()=buildJsonArray{add(str("filename"));add("nested")}
        when(str("phase")){
            "down"->{
                check(mine(api("home"))==null);check("WebDav" in api("drivers").jsonArray.map{it.jsonPrimitive.content})
                api("add",buildJsonObject{put("driver","WebDav");put("name",str("alias"));put("values",p.getValue("values"))})
                val d=mine(api("home"))!!;check(d.getValue("ready").jsonPrimitive.boolean)
                val path=d.getValue("path").jsonPrimitive.content;val list=api("list",buildJsonObject{put("dir",path);put("page",1)})
                check(list.jsonObject.getValue("content").jsonArray.any{it.jsonObject.getValue("name").jsonPrimitive.content==str("filename")})
                if(batch){
                    val h=api("home").jsonObject;check(h.getValue("nas_roots").jsonArray.any{it.jsonObject["path"]?.jsonPrimitive?.content=="/NAS"})
                    api("mkdir",buildJsonObject{put("dir",str("folder"));put("name","received")})
                }
                check(api("copy",buildJsonObject{put("dir",path);put("destination",str("folder")+if(batch)"/received" else "");if(batch)put("names",batchNames())else put("name",str("filename"))}).jsonPrimitive.int>0)
            }
            "up"->{val d=mine(api("home"))!!;val path=d.getValue("path").jsonPrimitive.content
                if(batch)api("mkdir",buildJsonObject{put("dir",path+"/back");put("name","chosen")})
                check(api("copy",buildJsonObject{put("dir",str("folder")+if(batch)"/received" else "");put("destination",path+if(batch)"/back/chosen" else "/back");if(batch)put("names",batchNames())else put("name",str("filename"))}).jsonPrimitive.int>0)}
            "remove"->{val d=mine(api("home"))!!;api("delete",buildJsonObject{put("id",d.getValue("id"))});check(mine(api("home"))==null)}
            else->error("unrecognized test phase")
        }
        Unit
    }
}

