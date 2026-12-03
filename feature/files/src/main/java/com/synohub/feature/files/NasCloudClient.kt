package com.synohub.feature.files

import android.content.Context
import com.synohub.core.dsm.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.net.URI
import java.util.UUID

internal const val CONTROL = "/SynoHubCloud"
internal const val PAYLOAD = "$CONTROL/payload"
internal val remoteAlias = Regex("[a-z][a-z0-9_-]{0,31}")
internal data class WorkerInfo(val providers: List<String>, val remotes: List<String>, val shares: List<String>, val stamp: Long, val configErrors:List<String>,
    val quarkSetup:Boolean=false,val quarkInstalled:Boolean=false,val quarkNode:Boolean=false,
    val quarkNativeAuth:Boolean=false,val quarkComponentState:String="",val quarkComponentError:String="")
internal data class NasLocation(val share: String?, val relative: String)
internal data class QueuedCloud(val id: String, val direction: String, val name: String, val remote: String)
internal data class RemoteEntry(val name: String, val dir: Boolean, val bytes: Long)
internal fun cleanPath(path:String, empty:Boolean=false):String {
    require((empty && path.isEmpty()) || path.isNotEmpty() && path.toByteArray().size<=4095 && path.split('/').all {
        it.isNotBlank() && it.trim()==it && it.toByteArray().size<=255 && it.lowercase() !in setOf(".","..","@eadir","#recycle","#snapshot",".snapshot") &&
            it.none { c -> c == '\\' || c == ':' || c.isISOControl() }
    }) { bi("请输入相对路径，不要使用 / 开头或 ..", "Use a relative path, without leading slash or ..") }
    return path
}
internal fun nasLocation(path:String, shares:List<String>):NasLocation {
    if(path.startsWith("$PAYLOAD/")) return NasLocation(null,cleanPath(path.removePrefix("$PAYLOAD/")))
    val share=path.removePrefix("/").substringBefore('/')
    require(path.startsWith("/$share/") && share in shares) { bi("这个目录还没授权给套件。请选择已绑定的共享目录或 /SynoHubCloud/payload。", "Choose a bound NAS share or /SynoHubCloud/payload.") }
    return NasLocation(share,cleanPath(path.removePrefix("/$share/")))
}
internal fun jobBody(id:String, direction:String, alias:String, remote:String, local:NasLocation?):JsonObject {
    require(UUID.fromString(id).toString()==id && remoteAlias.matches(alias))
    require(direction in listOf("list","upload","download") && ((direction=="list")==(local==null)))
    return buildJsonObject {
        put("version",1); put("id",id); put("direction",direction); put("remote",alias)
        put("remotePath",cleanPath(remote, direction=="list"))
        local?.let { put("localPath",cleanPath(it.relative)); if(it.share!=null) put("nasShare",it.share) }
    }
}
internal suspend fun FileStationRepository.controlWrite(dir:String,name:String, value:JsonObject) {
    val bytes=value.toString().toByteArray()
    val tmp="."+UUID.randomUUID()+".tmp"
    client.postMultipart("SYNO.FileStation.Upload",2,"upload",mapOf("path" to "$CONTROL/$dir","overwrite" to "false","create_parents" to "false"),"file",tmp,
        "application/json",bytes.size.toLong(),openStream={bytes.inputStream()})
    try { client.post("SYNO.FileStation.Rename",2,"rename",mapOf(
        "path" to buildJsonArray { add("$CONTROL/$dir/$tmp") }.toString(),
        "name" to buildJsonArray { add(name) }.toString())) }
    catch(e:Exception) { withContext(NonCancellable) { runCatching { delete("$CONTROL/$dir/$tmp") } }; throw e }
}
internal suspend fun FileStationRepository.controlRead(name:String):JsonObject = withContext(Dispatchers.IO) {
    require(name=="worker" || UUID.fromString(name).toString()==name)
    client.sessionManager.ensureApiRegistry()
    if (client.sessionManager.sid.value == null) client.sessionManager.refreshSession()
    val url=client.buildDirectUrl(api="SYNO.FileStation.Download",preferredVersion=2,method="download",
        params=mapOf("path" to "$CONTROL/status/$name.json","mode" to "download"))
    var value:JsonObject?=null
    client.downloadToStream(url){ input,len ->
        require(len<=512*1024L)
        val buffer=java.io.ByteArrayOutputStream()
        val block=ByteArray(8192)
        while(true){val n=input.read(block); if(n<0) break; check(buffer.size()+n<=512*1024);buffer.write(block,0,n)}
        value=client.json.parseToJsonElement(buffer.toString("UTF-8")).jsonObject
    }
    val result=checkNotNull(value)
    if (result["success"]?.jsonPrimitive?.booleanOrNull==false) error(bi("读不到套件状态：请确认套件运行并有控制目录权限","Cannot read package status; check service and control-folder permissions"))
    if(name!="worker") check(result.str("id")==name && result.longVal("version",0)==1L) { "Unexpected task receipt" }
    result
}
internal fun JsonObject.strings(key:String):List<String> = (get(key) as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
internal suspend fun FileStationRepository.worker():WorkerInfo {
    val obj=controlRead("worker")
    val at=obj.longVal("updatedAt",0)
    check(obj.str("state")=="ready" && obj.longVal("version",0)==1L && kotlin.math.abs(System.currentTimeMillis()/1000-at)<180) {
        bi("NAS 套件未就绪，或两端时钟不一致。请检查套件状态。","NAS worker is not ready, or device clocks differ.")
    }
    check(obj.strings("providers").all { it == "baidu" || it == "quark" }) { bi("请在套件卡更新网盘套件，再连接账号。","Update Cloud Transfer in the package card before connecting an account.") }
    return WorkerInfo(obj.strings("providers"),obj.strings("remotes"),obj.strings("nasShares"),at,(obj["configErrors"] as? JsonObject)?.keys.orEmpty().toList(),
        obj.boolVal("quarkSetup",false),obj.boolVal("quarkInstalled",false),obj.boolVal("quarkNode",false),
        quarkNativeAuth=obj.boolVal("quarkNativeAuth",false),quarkComponentState=obj.str("quarkComponentState"),quarkComponentError=obj.str("quarkComponentError"))
}
internal suspend fun FileStationRepository.submitCloud(command: JsonObject) {
    controlWrite("inbox",command.str("id")+".json",command)
}
internal suspend fun FileStationRepository.cloudList(alias:String, path:String):Pair<List<RemoteEntry>,Boolean> {
    val id=UUID.randomUUID().toString()
    submitCloud(jobBody(id,"list",alias,path,null))
    repeat(120) {
        delay(1300)
        val s=try {controlRead(id)} catch(e: CancellationException){throw e} catch(_:Exception){return@repeat}
        when(s.str("state")){
            "succeeded"->return (s["entries"] as? JsonArray).orEmpty().map { it.jsonObject }.map {
                RemoteEntry(it.str("name"),it.boolVal("isDir",false),it.longVal("size",-1))
            } to s.boolVal("truncated",false)
            "failed"->error(s.str("errorCode").ifEmpty { bi("网盘未能列出目录","Remote listing failed") })
        }
    }
    error(bi("等待网盘目录超时，请检查套件和授权。","Remote listing timed out; check the worker and authorization."))
}
internal fun authTransport(base:String):Boolean = runCatching {
    val u=URI(base); u.scheme=="https" || (u.scheme=="http" && u.host in setOf("127.0.0.1","localhost","[::1]"))
}.getOrDefault(false)
internal suspend fun FileStationRepository.registerCloud(alias:String,provider:String,secret:String) {
    val state=worker()
    require(provider=="quark" || authTransport(client.activeBaseUrl())) { bi("请先通过 DSM HTTPS 或本机加密隧道连接，再提交网盘授权。","Connect over DSM HTTPS or the local encrypted tunnel before sending credentials.") }
    require(remoteAlias.matches(alias) && alias != "folders" && alias !in state.remotes) { bi("请用新的小写连接名，不要用保留名 folders。","Use a new lowercase connection name other than folders.") }
    require(provider in setOf("baidu","quark") && provider in state.providers)
    val obj=buildJsonObject {
        put("provider",provider)
        if(provider=="baidu") baiduGrant(secret).forEach { (key,value) -> put(key,value) }
    }
    controlWrite("config","$alias.json",obj)
}
internal class CloudTicketStore(context:Context, account:String) {
    private val pref=context.getSharedPreferences("nas-cloud-jobs-$account",Context.MODE_PRIVATE)
    fun add(j:QueuedCloud) {pref.edit().putString(j.id,buildJsonArray { add(j.direction);add(j.name);add(j.remote) }.toString()).apply()}
    fun forget(id:String) { pref.edit().remove(id).remove("status:$id").apply() }
    fun list():List<QueuedCloud> = pref.all.filterKeys{!it.startsWith("status:")}.mapNotNull{ (id,v) ->
        runCatching {val a=Json.parseToJsonElement(v as String).jsonArray; QueuedCloud(id,a[0].jsonPrimitive.content,a[1].jsonPrimitive.content,a[2].jsonPrimitive.content)}.getOrNull()
    }
    fun last(id:String):JsonObject? = pref.getString("status:$id",null)?.let {runCatching {Json.parseToJsonElement(it).jsonObject}.getOrNull()}
    fun remember(id:String,status:JsonObject){pref.edit().putString("status:$id",status.toString()).apply()}
}
