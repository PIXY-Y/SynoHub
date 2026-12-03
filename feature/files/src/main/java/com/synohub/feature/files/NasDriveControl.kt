package com.synohub.feature.files

import com.synohub.core.dsm.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody

/** The same DSM route and TLS policy as File Station, LAN or EasyTier. JSON metadata only. */
internal enum class PackageControlEndpoint(val route:String,val header:String) {
    CONNECT("/webman/3rdparty/SynoHubConnect/app-pair.cgi","X-SynoHub-Pair"),
    DRIVE("/webman/3rdparty/SynoHubOpenList/cloud.cgi","X-SynoHub-Cloud"),
    RECYCLE("/webman/3rdparty/SynoHubRecycle/recycle.cgi","X-SynoHub-Recycle")
}
internal class NasDriveControl(val dsm:DsmClient,val owner:String,val origin:String,
                              private val endpoint:PackageControlEndpoint=PackageControlEndpoint.DRIVE) {
    private var securedOrigin:String?=null
    private suspend fun driveOrigin():String {
        securedOrigin?.let{return it}
        val base=origin.toHttpUrl()
        if(base.isHttps || base.host in setOf("127.0.0.1","::1")) return origin
        // Ask the already signed-in DSM for its actual HTTPS port; same host, same saved TLS policy.
        val settings=dsm.get("SYNO.Core.Web.DSM",1,"get")
        val port=settings["https_port"]?.jsonPrimitive?.intOrNull?.takeIf{it in 1..65535}
            ?:error(bi("群晖未返回 HTTPS 端口", "DSM did not return its HTTPS port"))
        return base.newBuilder().scheme("https").port(port).build().toString().trimEnd('/').also{securedOrigin=it}
    }
    suspend fun call(action:String,fields:JsonObject=JsonObject(emptyMap())):JsonElement {
        fun current()=check(dsm.sessionManager.gatewayAccountScope()==owner && dsm.activeBaseUrl()==origin){bi("NAS 登录已切换", "The active NAS account changed")}
        current()
        val wire=NasDriveWire(driveOrigin(),dsm.packageControlCalls(),endpoint)
        suspend fun request(sid:String):JsonObject {current();return wire.request(sid,action,fields)}
        var result=request(dsm.sessionManager.sid.value?:dsm.sessionManager.refreshSession())
        // A 401 is returned before dispatch. Do not replay a dropped copy request.
        if(result["code"]?.jsonPrimitive?.intOrNull==401)result=request(dsm.sessionManager.refreshSession())
        current();return result.driveData()
    }
}
internal fun JsonObject.driveData():JsonElement {
    check(this["code"]?.jsonPrimitive?.intOrNull==200){this["message"]?.jsonPrimitive?.contentOrNull?:bi("NAS 套件服务错误", "NAS package service error")}
    return this["data"]?:JsonNull
}
internal class NasDriveWire(private val origin:String,private val calls:Call.Factory,private val endpoint:PackageControlEndpoint=PackageControlEndpoint.DRIVE){
    suspend fun request(sid:String,action:String,fields:JsonObject):JsonObject=withContext(Dispatchers.IO){
        val u=java.net.URI(origin)
        check(u.scheme=="https" || u.host=="127.0.0.1" || u.host=="::1"){bi("请通过 DSM HTTPS 或 EasyTier 加密隧道连接后使用此套件", "Connect over DSM HTTPS or an encrypted EasyTier tunnel to use this package")}
        val json=JsonObject(fields+mapOf("action" to JsonPrimitive(action),"sid" to JsonPrimitive(sid)))
        val body=json.toString().toRequestBody("application/json".toMediaType())
        val once=object:RequestBody(){
            override fun contentType()=body.contentType();override fun contentLength()=body.contentLength()
            override fun isOneShot()=true
            override fun writeTo(sink:okio.BufferedSink)=body.writeTo(sink)
        }
        val req=Request.Builder().url(origin.trimEnd('/')+endpoint.route)
            .header(endpoint.header,"1").post(once).build()
        calls.newCall(req).execute().use{r->
            check(r.isSuccessful && r.request.url==req.url && r.header("Content-Type").orEmpty().contains("json")){bi("NAS 套件服务尚未就绪，请检查套件版本", "The NAS service is not ready. Check the package version.")}
            Json.parseToJsonElement(r.body!!.string()).jsonObject
        }
    }
}

