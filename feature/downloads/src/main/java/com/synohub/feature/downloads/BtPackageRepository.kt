package com.synohub.feature.downloads

import com.synohub.core.dsm.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

internal const val BT_CONTROL = "/SynoHub/BT"
internal const val LEGACY_BT_CONTROL = "/SynoHubBT"
internal class BtDestinationUnavailable(message:String): IOException(message)

const val BT_DOWNLOADS = "$BT_CONTROL/downloads"
fun btPickerRoot(path:String):String {
    val legacy = "$LEGACY_BT_CONTROL/downloads"
    return if (path == legacy || path.startsWith("$legacy/")) legacy else BT_DOWNLOADS
}
internal const val MAX_TORRENT_BYTES = 4 * 1024 * 1024
internal data class BtWorker(val engine: String, val removeTask: Boolean, val shareDestinations: Boolean, val controlRoot: String = BT_CONTROL, val cgiControl: Boolean = false)

internal data class BtTask(
    val id: String, val name: String, val state: String, val bytes: Long?, val total: Long?,
    val downRate: Long?, val upRate: Long?, val path: String, val error: String
) {
    val progress: Float? get() = if (bytes != null && total != null && total > 0)
        (bytes.toDouble()/total).toFloat().coerceIn(0f,1f) else null
}

internal fun validMagnet(link: String): Boolean {
    if (link.length > 8192 || !link.startsWith("magnet:?",true) || link.any(Char::isISOControl)) return false
    return runCatching {
        link.substringAfter('?').split('&').any {
            it.substringBefore('=').equals("xt",true) &&
                Regex("urn:(btih:([a-f0-9]{40}|[a-z2-7]{32})|btmh:1220[a-f0-9]{64})",RegexOption.IGNORE_CASE)
                    .matches(java.net.URLDecoder.decode(it.substringAfter('=',""),"UTF-8"))
        }
    }.getOrDefault(false)
}

// The legacy worker only accepts paths relative to its own downloads folder.
internal fun btDirectory(path: String, root: String = BT_CONTROL): String {
    val base = "$root/downloads"
    if (path == base || path.isEmpty()) return ""
    require(path.startsWith("$base/")) { bi("请选择 BT 专用下载目录", "Select a folder in the BT download share") }
    val sub = path.removePrefix("$base/")
    require(sub.split('/').all{it.isNotBlank() && it !in setOf(".","..") && it.none{c->c=='\\'||c.isISOControl()}}) {
        bi("无效的 BT 子目录", "Invalid BT subfolder")
    }
    return sub
}

internal fun btUuid(id: String) = runCatching { UUID.fromString(id).toString()==id }.getOrDefault(false)

private fun InputStream.readLimit(limit: Int): ByteArray {
    val dst=ByteArrayOutputStream();val b=ByteArray(8192)
    while(true){ val n=read(b);if(n<0) break; if(dst.size()+n>limit)throw IOException(bi("文件超过大小限制","File exceeds size limit"));dst.write(b,0,n) }
    return dst.toByteArray()
}

class BtPackageRepository(private val client: DsmClient) {
    @Volatile private var selectedRoot = BT_CONTROL
    @Volatile private var useCgi = false
    @Volatile private var cachedCgiOrigin: String? = null
    @Volatile private var cachedCgiBase: String? = null
    @Volatile private var pendingCgiTasks: List<BtTask>? = null
    private val cgiReceipts = ConcurrentHashMap<String, JsonObject>()

    private suspend fun cgiOrigin(): String? {
        val base = client.activeBaseUrl()
        val u = base.toHttpUrlOrNull() ?: return null
        if (u.isHttps || u.host == "127.0.0.1" || u.host == "::1") return base.trimEnd('/')
        if (!client.isApiAvailable("SYNO.Core.Web.DSM")) return null
        cachedCgiOrigin?.takeIf { cachedCgiBase == base }?.let { return it }
        val settings = client.get("SYNO.Core.Web.DSM", 1, "get")
        val port = settings["https_port"]?.jsonPrimitive?.intOrNull?.takeIf { it in 1..65535 } ?: return null
        return u.newBuilder().scheme("https").port(port).build().toString().trimEnd('/').also {
            cachedCgiBase = base
            cachedCgiOrigin = it
        }
    }

    private suspend fun postCgi(action: String, fields: JsonObject = JsonObject(emptyMap())): JsonObject? {
        val origin = cgiOrigin() ?: return null
        val u = URI(origin)
        check(u.scheme == "https" || u.host == "127.0.0.1" || u.host == "::1") {
            bi("请通过 DSM HTTPS 或 EasyTier 加密隧道连接后使用 BT 套件", "Connect over DSM HTTPS or an encrypted EasyTier tunnel to use SynoHub BT")
        }
        client.sessionManager.ensureApiRegistry()
        suspend fun once(sid: String): JsonObject? = withContext(Dispatchers.IO) {
            val payload = JsonObject(fields + mapOf("action" to JsonPrimitive(action), "sid" to JsonPrimitive(sid)))
            val body = payload.toString().toRequestBody("application/json".toMediaType())
            val reqBody = object : RequestBody() {
                override fun contentType() = body.contentType()
                override fun contentLength() = body.contentLength()
                override fun isOneShot() = true
                override fun writeTo(sink: okio.BufferedSink) = body.writeTo(sink)
            }
            val req = Request.Builder()
                .url(origin.trimEnd('/') + "/webman/3rdparty/SynoHubBT/bt.cgi")
                .header("X-SynoHub-BT", "1")
                .post(reqBody)
                .build()
            client.packageControlCalls().newCall(req).execute().use { r ->
                val contentType = r.header("Content-Type").orEmpty()
                if (r.code == 404 || (r.isSuccessful && !contentType.contains("json", ignoreCase = true))) {
                    return@use null
                }
                if (!r.isSuccessful) {
                    if (r.code in setOf(403, 502, 503)) return@use null
                    throw IOException("HTTP ${r.code}")
                }
                if (!contentType.contains("json", ignoreCase = true)) return@use null
                Json.parseToJsonElement(r.body!!.string()).jsonObject
            }
        }
        var sid = client.sessionManager.sid.value ?: client.sessionManager.refreshSession()
        var res = once(sid) ?: return null
        if (res["code"]?.jsonPrimitive?.intOrNull == 401) {
            sid = client.sessionManager.refreshSession()
            res = once(sid) ?: return null
        }
        return res
    }

    private fun parseTasks(rows: JsonArray): List<BtTask> = rows.filterIsInstance<JsonObject>().map { row ->
        val id = row.str("id"); require(btUuid(id))
        BtTask(id, row.str("name").ifBlank { id }, row.str("state"), row.longVal("bytes", -1).takeIf { it >= 0 },
            row.longVal("total", -1).takeIf { it >= 0 }, row.longVal("downloadRate", -1).takeIf { it >= 0 },
            row.longVal("uploadRate", -1).takeIf { it >= 0 }, row.str("path"), row.str("error"))
    }

    private suspend fun callCgiRequired(action: String, fields: JsonObject = JsonObject(emptyMap())): JsonElement {
        val res = postCgi(action, fields)
            ?: throw IOException(bi("BT CGI 接口暂不可用，请刷新重试", "BT CGI endpoint unavailable; refresh and try again"))
        check(res["code"]?.jsonPrimitive?.intOrNull == 200) {
            res["message"]?.jsonPrimitive?.contentOrNull ?: bi("BT 套件服务错误", "BT service error")
        }
        return res["data"] ?: JsonNull
    }
    private suspend fun readStatus(key:String, root:String=selectedRoot):JsonObject = withContext(Dispatchers.IO){
        require(key=="worker" || key=="tasks" || btUuid(key))
        client.sessionManager.ensureApiRegistry()
        if (client.sessionManager.sid.value == null) client.sessionManager.refreshSession()
        val url=client.buildDirectUrl(api="SYNO.FileStation.Download",preferredVersion=2,method="download",
            params=mapOf("path" to "$root/status/$key.json","mode" to "download"))
        var result:JsonObject?=null
        client.downloadToStream(url){src,_-> result=client.json.parseToJsonElement(src.readLimit(2*1024*1024).toString(Charsets.UTF_8)).jsonObject}
        val out=checkNotNull(result)
        if(out["success"]?.jsonPrimitive?.booleanOrNull==false) {
            val code=(out["error"] as? JsonObject)?.get("code")?.jsonPrimitive?.intOrNull
            throw DsmException.fromCode(code ?: 100, "SYNO.FileStation.Download")
        }
        require(out.longVal("version",0)==1L){bi("BT 套件协议版本不匹配","Unsupported BT package protocol")}
        out
    }

    private fun Exception.isMissingStatus() = (this is DsmDownloadHttpException && status == 404) ||
        (this is DsmException && code == 408)

    internal suspend fun worker():BtWorker {
        val cgi = try { postCgi("status") } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        if (cgi != null && cgi["code"]?.jsonPrimitive?.intOrNull == 200) {
            val data = cgi["data"]?.jsonObject ?: throw IOException(bi("NAS 未返回 BT 状态", "NAS did not return BT status"))
            require(data.longVal("version", 0) == 1L) { bi("BT 套件协议版本不匹配", "Unsupported BT package protocol") }
            val rows = data.arr("tasks") ?: JsonArray(emptyList())
            pendingCgiTasks = parseTasks(rows)
            useCgi = true
            return BtWorker(
                data.str("engine").ifBlank { "SynoHub BT" },
                data.boolVal("removeTask"),
                data.boolVal("shareDestinations"),
                data.str("controlRoot").ifBlank { BT_CONTROL },
                cgiControl = data.boolVal("cgiControl")
            )
        }
        useCgi = false
        pendingCgiTasks = null
        var stale = false
        for (root in listOf(BT_CONTROL, LEGACY_BT_CONTROL)) {
            val h = try { readStatus("worker", root) } catch (e: Exception) {
                if (e.isMissingStatus()) continue
                throw e
            }
            if (h.str("state") != "ready" || kotlin.math.abs(System.currentTimeMillis()/1000 - h.longVal("updatedAt",0)) > 180) {
                stale = true
                continue
            }
            // Older workers did not publish a layout field. The successful path selects the queue.
            require(h.str("controlRoot").let { it.isEmpty() || it == root }) { bi("BT 状态与控制目录不符","BT heartbeat and control path disagree") }
            selectedRoot = root
            return BtWorker(h.str("engine").ifBlank{"SynoHub BT"}, h.boolVal("removeTask"), h.boolVal("shareDestinations"), root)
        }
        throw IOException(if (stale) bi("BT 服务心跳已过期，请检查 NAS 套件和时钟。","BT heartbeat expired. Check the NAS package and clock.")
            else bi("尚未读到 BT 服务状态，请检查套件和目录访问权限。","BT status unavailable. Check the package and access permissions."))

    }

    internal suspend fun tasks():List<BtTask> {
        if (useCgi) {
            pendingCgiTasks?.let { cached ->
                pendingCgiTasks = null
                return cached
            }
            val data = callCgiRequired("status").jsonObject
            return parseTasks(data.arr("tasks") ?: JsonArray(emptyList()))
        }
        val queue=try { readStatus("tasks") } catch (e: Exception) {
            if (!e.isMissingStatus()) throw e
            throw IOException(bi("BT 服务在线，但尚未读到任务列表。请刷新并检查 SynoHubBT 的读取权限。", "BT is online, but its queue file is unavailable. Refresh and check access to SynoHubBT."), e)
        }
        val rows=queue.arr("tasks") ?: throw IOException(bi("NAS 未返回 BT 队列","NAS did not return a BT queue"))
        return parseTasks(rows)
    }

    private suspend fun put(folder:String,name:String,mime:String,bytes:ByteArray) {
        val tmp=".$name.part"
        client.postMultipart("SYNO.FileStation.Upload",2,"upload",mapOf("path" to "$selectedRoot/$folder"),"file",tmp,
            mime,bytes.size.toLong(), openStream = {bytes.inputStream()})
        client.post("SYNO.FileStation.Rename",2,"rename",mapOf("path" to "$selectedRoot/$folder/$tmp","name" to name))
    }
    private suspend fun command(id:String,action:String,fields:JsonObjectBuilder.()->Unit):String {
        val body=buildJsonObject{put("version",1);put("id",id);put("action",action);fields()}
        put("inbox","$id.json","application/json",body.toString().toByteArray())
        return id // Posted atomically. Only the NAS receipt can say accepted/rejected.
    }
    private suspend fun destination(folder: String, allShares: Boolean): JsonObject {
        if (!allShares) return buildJsonObject { put("directory", btDirectory(folder,selectedRoot)) }
        require(folder.startsWith('/') && folder.drop(1).split('/').all { it.isNotBlank() && it != "." && it != ".." && '\\' !in it && it.none(Char::isISOControl) }) {
            bi("请选择 NAS 共享目录。", "Choose a NAS shared folder.")
        }
        val data = try { client.get("SYNO.FileStation.List", 2, "getinfo", mapOf(
            "path" to buildJsonArray { add(folder) }.toString(), "additional" to """["real_path","perm"]""")) } catch(e:DsmException) {
            if (e.code !in setOf(407,408)) throw e
            throw BtDestinationUnavailable(bi("该目录已失效或无权访问，请重新选择下载目录。", "This folder is missing or inaccessible. Choose a new download folder."))
        }
        val file = data.arr("files")?.filterIsInstance<JsonObject>()?.singleOrNull { it.str("path") == folder && it.boolVal("isdir") }
            ?: throw BtDestinationUnavailable(bi("该目录已失效或无权访问，请重新选择下载目录。", "This folder is missing or inaccessible. Choose a new download folder."))
        if (file.fileStationFolderWritable() == false) throw BtDestinationUnavailable(bi("当前账号对所选目录没有写入权限。请选择可写目录。", "This folder is read-only for your account. Choose a writable destination."))
        val real = (file.obj("additional")?.get("real_path") as? JsonPrimitive)?.contentOrNull.orEmpty()
        check(real.startsWith('/')) { bi("DSM 没有返回所选目录的存储路径。", "DSM did not return the storage path of this folder.") }
        return buildJsonObject { put("destination", folder); put("destinationReal", real) }
    }
    internal suspend fun addMagnet(raw:String,folder:String,allShares:Boolean=false):String {
        val link=raw.trim()
        require(validMagnet(link)){bi("请输入包含 BT 信息哈希的磁力链接","Enter a magnet with a BitTorrent info hash")}
        val target=destination(folder,allShares)
        val id=UUID.randomUUID().toString()
        if (useCgi) {
            val receipt=callCgiRequired("add", buildJsonObject { put("id",id); put("magnet",link); put("destination",folder) }).jsonObject
            cgiReceipts[id]=receipt
            return id
        }
        val body=buildJsonObject{put("version",1);put("id",id);put("action","add");put("magnet",link);target.forEach { (k,v)->put(k,v) }}
        put("inbox","$id.json","application/json",body.toString().toByteArray())
        return id
    }
    internal suspend fun addTorrent(name:String,size:Long,folder:String,allShares:Boolean=false,open:()->InputStream):String {
        require(name.endsWith(".torrent",true) && size<=MAX_TORRENT_BYTES) {bi("请选择不超过 4 MiB 的 .torrent 种子元数据","Choose a .torrent metadata file up to 4 MiB")}
        val data=withContext(Dispatchers.IO){open().use{it.readLimit(MAX_TORRENT_BYTES)}}
        require(data.firstOrNull()=='d'.code.toByte() && data.lastOrNull()=='e'.code.toByte()) { bi("不是有效的种子元数据文件","Not a torrent metadata file") }
        val target=destination(folder,allShares)
        val id=UUID.randomUUID().toString()
        if (useCgi) {
            val encoded=Base64.getEncoder().encodeToString(data)
            val receipt=callCgiRequired("add", buildJsonObject { put("id",id); put("torrentBase64",encoded); put("destination",folder) }).jsonObject
            cgiReceipts[id]=receipt
            return id
        }
        put("metadata","$id.torrent","application/x-bittorrent",data)
        val body=buildJsonObject{put("version",1);put("id",id);put("action","add");put("torrentFile","$id.torrent");target.forEach { (k,v)->put(k,v) }}
        put("inbox","$id.json","application/json",body.toString().toByteArray())
        return id
    }
    internal suspend fun control(taskId:String,action:String):String {
        require(btUuid(taskId) && action in setOf("pause","resume"))
        if (useCgi) {
            val reqId=UUID.randomUUID().toString()
            val receipt=callCgiRequired(action, buildJsonObject { put("taskId",taskId) }).jsonObject
            cgiReceipts[reqId]=receipt
            return reqId
        }
        return command(UUID.randomUUID().toString(),action){put("taskId",taskId)}
    }
    internal suspend fun remove(taskId:String,deleteFiles:Boolean):String {
        require(btUuid(taskId))
        if (useCgi) {
            val reqId=UUID.randomUUID().toString()
            val receipt=callCgiRequired("remove", buildJsonObject { put("taskId",taskId); put("deleteFiles",deleteFiles) }).jsonObject
            cgiReceipts[reqId]=receipt
            return reqId
        }
        return command(UUID.randomUUID().toString(),"remove"){put("taskId",taskId);put("deleteFiles",deleteFiles)}
    }
    internal suspend fun awaitReceipt(id:String, addedTask:Boolean=false, requireAck:Boolean=false):String {
        cgiReceipts.remove(id)?.let { obj ->
            val retained=obj.str("retainedPath")
            return if(retained.isNotBlank()) bi("任务已移除，保留文件位置：", "Task removed; retained files: ")+retained
                else bi("NAS 已接受指令；以任务列表的实际进度为准。","NAS accepted the command. Follow actual progress in the queue.")
        }
        repeat(15){
            delay(1000)
            val obj=try{readStatus(id)}catch(e:Exception){
                if (!e.isMissingStatus()) throw e
                if (addedTask) {
                    // An add command and its resulting task share a UUID. Pause/remove do not.
                    val queue=try { readStatus("tasks") } catch (q:Exception) { if (!q.isMissingStatus()) throw q else null }
                    if (queue?.arr("tasks")?.filterIsInstance<JsonObject>()?.any { it.str("id")==id } == true)
                        return bi("已在 NAS 任务列表中确认添加。","Confirmed in the NAS task list.")
                }
                return@repeat
            }
            require(obj.str("id")==id)
            when(obj.str("state")){
                "accepted"->if(obj.str("retainedPath").isNotBlank()) return bi("任务已移除，保留文件位置：", "Task removed; retained files: ")+obj.str("retainedPath") else return bi("NAS 已接受指令；以任务列表的实际进度为准。","NAS accepted the command. Follow actual progress in the queue.")
                "failed"->throw IOException(obj.str("error").ifBlank{bi("NAS 拒绝该指令","NAS rejected the command")})
            }
        }
        val pending=bi("已投递，NAS 尚未确认；请刷新任务列表。","Submitted, not yet confirmed by the NAS; refresh the task list.")
        if(requireAck) throw IOException(pending)
        return pending
    }
}
