package com.synohub.core.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URLEncoder

@Serializable data class GatewayEntry(val name:String, @SerialName("is_dir") val directory:Boolean, val size:Long=0,
    @SerialName("raw_url") val rawUrl:String="")
@Serializable data class GatewayPage(val content:List<GatewayEntry>?=null,val total:Int=0)
@Serializable data class GatewayTask(val id:String,val name:String,val state:Int,val status:String="",val progress:Double=0.0,
    @SerialName("total_bytes") val totalBytes:Long=0,val error:String="",val creator:String="")
class GatewayAdminError(val code:Int,val savedId:Int?):IOException(networkText("网盘操作错误 $code", "Cloud drive error $code"))
enum class GatewayQueue(val api:String){ COPY("copy"), MOVE("move"), UPLOAD("upload") }

/** Bound to one OpenList origin. This client never uses DSM credentials or follows links with a token. */
class OpenListClient(val base:HttpUrl, private val token:String="") {
    private val json=Json { ignoreUnknownKeys=true }
    companion object { private val http=OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build() }
    private fun endpoint(path:String)=base.newBuilder().encodedQuery(null).fragment(null).addPathSegments("api/"+path).build()
    internal suspend fun request(path:String, body:JsonObject?=null, query:Map<String,String> = emptyMap(), custom:((Request.Builder)->Unit)?=null):JsonElement=withContext(Dispatchers.IO){
        val url=endpoint(path).newBuilder().apply { query.forEach { (k,v)->addQueryParameter(k,v) } }.build()
        val b=Request.Builder().url(url)
        if(token.isNotBlank()) b.header("Authorization",token)
        if(body!=null) b.post(body.toString().toRequestBody("application/json".toMediaType()))
        custom?.invoke(b)
        http.newCall(b.build()).execute().use { r ->
            if(!r.isSuccessful) throw IOException("OpenList HTTP "+r.code)
            val result=json.parseToJsonElement(r.body!!.string()).jsonObject
            val code=result["code"]?.jsonPrimitive?.intOrNull
            if(code!=200) {
                if(path.startsWith("admin/")) throw GatewayAdminError(code ?: -1,(result["data"] as? JsonObject)?.get("id")?.jsonPrimitive?.intOrNull)
                throw IOException("OpenList "+code+": "+result["message"]?.jsonPrimitive?.contentOrNull.orEmpty())
            }
            result["data"] ?: JsonNull
        }
    }
    suspend fun login(name:String,password:String,otp:String=""):OpenListClient {
        val data=OpenListClient(base).request("auth/login",buildJsonObject { put("username",name);put("password",password);if(otp.isNotBlank()) put("otp_code",otp) })
        return OpenListClient(base,data.jsonObject.getValue("token").jsonPrimitive.content)
    }
    suspend fun list(path:String,page:Int=1,size:Int=100):GatewayPage = json.decodeFromJsonElement(request("fs/list",buildJsonObject {
        put("path",path);put("page",page);put("per_page",size);put("refresh",true)
    }))
    suspend fun get(path:String):GatewayEntry=json.decodeFromJsonElement(request("fs/get",buildJsonObject{put("path",path)}))
    /** Empty list = upstream completed the operation synchronously; a returned ID is not completion. */
    suspend fun transfer(src:String,dst:String,names:List<String>,move:Boolean=false):List<GatewayTask> {
        val res=request(if(move)"fs/move" else "fs/copy",buildJsonObject {
            put("src_dir",src);put("dst_dir",dst);put("names",JsonArray(names.map(::JsonPrimitive)));put("overwrite",false)
        })
        return res.jsonObject["tasks"]?.let { json.decodeFromJsonElement<List<GatewayTask>>(it) }.orEmpty()
    }
    suspend fun put(path:String,stream:RequestBody):GatewayTask? {
        val res=request("fs/put",custom={ b-> b.header("File-Path",URLEncoder.encode(path,"UTF-8").replace("+","%20"))
            .header("Overwrite","false").header("As-Task","true").put(stream) })
        return (res as? JsonObject)?.get("task")?.let {json.decodeFromJsonElement(it)}
    }
    suspend fun tasks(queue:GatewayQueue, done:Boolean):List<GatewayTask> {
        val data=request("task/"+queue.api+"/"+if(done)"done" else "undone")
        return if(data==JsonNull) emptyList() else json.decodeFromJsonElement(data)
    }
}
