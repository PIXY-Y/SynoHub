package com.synohub.core.dsm

import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink

data class DsmUploadSpec(
    val id: String,
    val folder: String,
    val name: String,
    val mimeType: String,
    val totalBytes: Long,
    val sha256: String,
    val overwrite: Boolean? = null
)

enum class DsmUploadState { RECEIVING, COMMITTING, COMPLETED, FAILED }

data class DsmUploadStatus(
    val offset: Long,
    val total: Long,
    val state: DsmUploadState,
    val error: String? = null,
    val dsmCode: Int? = null
) {
    internal fun failure(): Exception = dsmCode?.takeIf { it > 0 }?.let { DsmException.fromCode(it, "SYNO.FileStation.Upload") }
        ?: IOException(error?.takeIf { it.isNotBlank() } ?: bi("NAS 未完成上传", "The NAS did not complete the upload"))
}

private const val UPLOAD_CGI = "/webman/3rdparty/SynoHubOpenList/cloud.cgi"
private const val CHUNK_BYTES = 4 * 1024 * 1024
internal const val MIN_ADAPTIVE_CHUNK_BYTES = 512 * 1024
private val jsonType = "application/json".toMediaType()
private val binaryType = "application/octet-stream".toMediaType()
private val shaPattern = Regex("[0-9a-f]{64}")
private val loopbackHosts = setOf("127.0.0.1", "::1")

data class DsmUploadCapabilities(val chunkBytes: Int, val flexibleChunk: Boolean)

internal fun nextAdaptiveChunkSize(chunkBytesSent: Int, elapsedMs: Long): Int {
    if (elapsedMs <= 0L) return CHUNK_BYTES
    val bps = chunkBytesSent.toDouble() * 1000.0 / elapsedMs.toDouble()
    val targetBytes = (bps * 0.6).toLong()
    return when {
        targetBytes >= 3L * 1024L * 1024L -> CHUNK_BYTES
        targetBytes >= 1536L * 1024L -> 2 * 1024 * 1024
        targetBytes >= 768L * 1024L -> 1024 * 1024
        else -> MIN_ADAPTIVE_CHUNK_BYTES
    }
}

/** Same authenticated DSM route as File Station; upload sessions never leave the NAS. */
class DsmResumableUploads(private val client: DsmClient, private val account: String) {
    suspend fun capabilities(): DsmUploadCapabilities? {
        val reply = try {
            exchange("upload_capabilities")
        } catch (e: UploadHttpException) {
            if (e.code == 404 || e.code == 501) return null
            throw e
        }
        if (reply.code == 404 || reply.code == 501 ||
            reply.code == 400 && reply.message == "不支持此操作" ||
            reply.code == 403 && reply.message == "请使用 DSM 管理员账号") return null
        val caps = reply.requireSuccess()
        if (caps.int("version") != 1 || caps.int("chunk_bytes") != CHUNK_BYTES) return null
        val flexible = (caps["flexible_chunk"] as? JsonPrimitive)?.booleanOrNull == true
        return DsmUploadCapabilities(CHUNK_BYTES, flexible)
    }

    suspend fun available(): Boolean = capabilities() != null

    suspend fun start(spec: DsmUploadSpec): DsmUploadStatus {
        require(validTaskId(spec.id) && spec.totalBytes >= 0 && shaPattern.matches(spec.sha256))
        require(validUploadName(spec.name) && spec.folder.startsWith('/'))
        return exchange("upload_begin", buildJsonObject {
            put("task", spec.id)
            put("dir", spec.folder)
            put("name", spec.name)
            put("mime", spec.mimeType)
            put("size", spec.totalBytes)
            put("sha256", spec.sha256)
            spec.overwrite?.let { put("overwrite", it) }
        }).requireSuccess().toUploadStatus()
    }

    suspend fun status(id: String): DsmUploadStatus? {
        val reply = exchange("upload_status", taskFields(id))
        return if (reply.code == 404) null else reply.requireSuccess().toUploadStatus()
    }

    suspend fun write(
        id: String,
        offset: Long,
        chunk: ByteArray,
        count: Int = chunk.size,
        onSending: (Long) -> Unit = {},
        flexibleChunk: Boolean = false
    ): DsmUploadStatus {
        require(offset >= 0 && count in 1..minOf(CHUNK_BYTES, chunk.size))
        val hash = MessageDigest.getInstance("SHA-256").apply { update(chunk, 0, count) }.digest()
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        val fields = buildMap<String, JsonElement> {
            putAll(taskFields(id))
            put("offset", JsonPrimitive(offset))
            put("chunk_sha256", JsonPrimitive(hash))
            if (flexibleChunk) put("flexible", JsonPrimitive(true))
        }
        return exchange("upload_chunk", JsonObject(fields), chunk, count) { sent -> onSending(offset + sent) }
            .requireSuccess().toUploadStatus()
    }

    suspend fun finish(spec: DsmUploadSpec): DsmUploadStatus {
        val fields = JsonObject(taskFields(spec.id) + buildJsonObject {
            put("name", spec.name)
            spec.overwrite?.let { put("overwrite", it) }
        })
        repeat(30) { attempt ->
            val reply = exchange("upload_commit", fields)
            if (reply.code == 503 && attempt < 29) {
                delay(1_000)
                return@repeat
            }
            return reply.requireSuccess().toUploadStatus()
        }
        error(bi("NAS 保存上传超时", "Timed out waiting for NAS to commit upload"))
    }

    suspend fun discard(id: String) {
        val reply = exchange("upload_discard", taskFields(id))
        if (reply.code != 404) reply.requireSuccess()
    }

    /**
     * Open a fresh stream of the same immutable source for each attempt. Only NAS-acknowledged
     * bytes are progress; a dropped request is not replayed. Invoke again with the same ID to
     * recover the authoritative offset, including when the last acknowledgement was lost.
     */
    suspend fun transfer(
        spec: DsmUploadSpec,
        openStream: () -> InputStream,
        onAcknowledged: (Long) -> Unit = {},
        onSending: (Long) -> Unit = {},
        flexibleChunk: Boolean = false,
        shouldPauseAfterChunk: () -> Boolean = { false }
    ) {
        var received = start(spec).checked(spec)
        onAcknowledged(received.offset)
        if (received.state == DsmUploadState.RECEIVING && received.offset < spec.totalBytes) {
            withContext(Dispatchers.IO) {
                openStream().use { input ->
                    val buffer = ByteArray(CHUNK_BYTES)
                    input.advanceUploadOffset(received.offset, buffer)
                    var chunkSize = if (flexibleChunk) MIN_ADAPTIVE_CHUNK_BYTES else CHUNK_BYTES
                    while (received.offset < spec.totalBytes) {
                        currentCoroutineContext().ensureActive()
                        if (shouldPauseAfterChunk()) throw CancellationException("Paused before chunk")
                        val count = minOf(chunkSize.toLong(), spec.totalBytes - received.offset).toInt()
                        input.readUploadBytes(buffer, count)
                        val expected = received.offset + count
                        val t0Ns = System.nanoTime()
                        val next = write(spec.id, received.offset, buffer, count, onSending, flexibleChunk).checked(spec)
                        val elapsedMs = (System.nanoTime() - t0Ns) / 1_000_000L
                        if (next.state == DsmUploadState.FAILED) throw next.failure()
                        if (next.state != DsmUploadState.RECEIVING || next.offset != expected) {
                            throw badUploadResponse()
                        }
                        received = next
                        onAcknowledged(received.offset)
                        if (flexibleChunk) {
                            chunkSize = nextAdaptiveChunkSize(count, elapsedMs)
                        }
                        if (received.offset < spec.totalBytes && shouldPauseAfterChunk()) {
                            throw CancellationException("Paused after chunk")
                        }
                    }
                    if (input.read() >= 0) {
                        throw UploadSourceChangedException()
                    }
                }
            }
        }
        // A failed local publication may be retried or may need a user's overwrite/rename
        // decision. The service validates that the same verified spool is reused either way.
        if (received.state == DsmUploadState.RECEIVING || received.state == DsmUploadState.FAILED) {
            if (received.offset != spec.totalBytes) throw received.failure()
            received = finish(spec).checked(spec)
        }
        while (received.state == DsmUploadState.COMMITTING) {
            delay(1_000)
            received = (status(spec.id) ?: throw badUploadResponse()).checked(spec)
        }
        if (received.state == DsmUploadState.FAILED) throw received.failure()
        if (received.state != DsmUploadState.COMPLETED) throw badUploadResponse()
    }

    private suspend fun exchange(
        action: String,
        fields: JsonObject = JsonObject(emptyMap()),
        chunk: ByteArray? = null,
        size: Int = 0,
        onSending: (Int) -> Unit = {}
    ): UploadReply {
        val active = client.activeBaseUrl()
        fun checkRoute() {
            check(client.sessionManager.gatewayAccountScope() == account && client.activeBaseUrl() == active) {
                bi("NAS 登录或连接已切换，请继续此上传任务", "The NAS account or route changed. Resume this upload.")
            }
        }
        checkRoute()
        val origin = active.toHttpUrl()
        val secured = if (origin.isHttps || origin.host in loopbackHosts) origin else {
            val port = client.get("SYNO.Core.Web.DSM", 1, "get").int("https_port")?.takeIf { it in 1..65535 }
                ?: throw IOException(bi("群晖未返回 HTTPS 端口", "DSM did not return its HTTPS port"))
            origin.newBuilder().scheme("https").port(port).build()
        }
        val wire = DsmUploadWire(secured, client.packageControlCalls())
        suspend fun request(sid: String): UploadReply {
            checkRoute()
            return wire.request(sid, action, fields, chunk, size, onSending).also { checkRoute() }
        }
        var reply = request(client.sessionManager.sid.value ?: client.sessionManager.refreshSession())
        // This code is returned by the CGI before it dispatches any upload action.
        if (reply.code == 401) {
            checkRoute()
            reply = request(client.sessionManager.refreshSession())
        }
        return reply
    }
}

internal data class UploadReply(val code: Int, val data: JsonObject?, val message: String?) {
    fun requireSuccess(): JsonObject {
        if (code == 200) return data ?: JsonObject(emptyMap())
        data?.int("dsm_code")?.takeIf { it > 0 }?.let { throw DsmException.fromCode(it, "SYNO.FileStation.Upload") }
        throw IOException(message?.takeIf { it.isNotBlank() }
            ?: bi("NAS 上传服务错误 $code", "NAS upload service error $code"))
    }
}

private class UploadHttpException(val code: Int) : IOException(bi("NAS 上传服务 HTTP $code", "NAS upload service HTTP $code"))

private class UploadSourceChangedException : IOException(bi("上传源文件长度已变化", "The upload source length changed"))

internal fun isRetryableUploadIoError(error: IOException): Boolean = when {
    error is UploadHttpException && error.code in 400..499 -> false
    error is UploadSourceChangedException -> false
    error is java.io.FileNotFoundException -> false
    else -> true
}

/** JSON for commands, a newline-delimited JSON header plus raw bytes for a chunk. */
internal class DsmUploadWire(private val origin: HttpUrl, private val calls: Call.Factory) {
    suspend fun request(
        sid: String,
        action: String,
        fields: JsonObject,
        chunk: ByteArray?,
        size: Int,
        onSending: (Int) -> Unit = {}
    ): UploadReply =
        withContext(Dispatchers.IO) {
            require(origin.isHttps || origin.host in loopbackHosts)
            require(origin.username.isEmpty() && origin.password.isEmpty())
            val url = origin.newBuilder().encodedPath(UPLOAD_CGI).query(null).fragment(null).build()
            val meta = JsonObject(fields + mapOf("sid" to JsonPrimitive(sid), "action" to JsonPrimitive(action)))
            val header = (meta.toString() + if (chunk == null) "" else "\n").toByteArray(Charsets.UTF_8)
            val body = object : RequestBody() {
                override fun contentType(): MediaType = if (chunk == null) jsonType else binaryType
                override fun contentLength(): Long = header.size.toLong() + size
                override fun isOneShot(): Boolean = true
                override fun writeTo(sink: BufferedSink) {
                    sink.write(header)
                    if (chunk != null) {
                        var written = 0
                        val slice = 16 * 1024
                        while (written < size) {
                            val n = minOf(slice, size - written)
                            sink.write(chunk, written, n)
                            sink.flush()
                            written += n
                            onSending(written)
                        }
                    }
                }
            }
            val request = Request.Builder().url(url)
                .header("X-SynoHub-Cloud", "1")
                .header("Accept", "application/json")
                .post(body).build()
            coroutineScope {
                val call = calls.newCall(request)
                val cancellation = launch(start = CoroutineStart.UNDISPATCHED) {
                    try { awaitCancellation() } finally { call.cancel() }
                }
                try {
                    call.execute().use { response ->
                        if (response.request.url != request.url) throw badUploadResponse()
                        if (!response.isSuccessful) throw UploadHttpException(response.code)
                        if (response.body?.contentType()?.subtype != "json") throw badUploadResponse()
                        val raw = response.peekBody(32 * 1024).string()
                        val json = try {
                            Json.parseToJsonElement(raw).jsonObject
                        } catch (_: IllegalArgumentException) {
                            throw badUploadResponse()
                        }
                        UploadReply(json.int("code") ?: throw badUploadResponse(), json["data"] as? JsonObject,
                            (json["message"] as? JsonPrimitive)?.contentOrNull)
                    }
                } finally {
                    cancellation.cancel()
                }
            }
        }
}

private fun validTaskId(id: String): Boolean = runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false)

private fun taskFields(id: String): JsonObject {
    require(validTaskId(id))
    return buildJsonObject { put("task", id) }
}

private fun JsonObject.int(key: String) = (this[key] as? JsonPrimitive)?.intOrNull

private fun JsonObject.toUploadStatus(): DsmUploadStatus {
    val offset = (this["offset"] as? JsonPrimitive)?.longOrNull ?: throw badUploadResponse()
    val total = (this["total"] as? JsonPrimitive)?.longOrNull ?: throw badUploadResponse()
    val state = when ((this["state"] as? JsonPrimitive)?.contentOrNull) {
        "receiving" -> DsmUploadState.RECEIVING
        "committing" -> DsmUploadState.COMMITTING
        "completed" -> DsmUploadState.COMPLETED
        "failed" -> DsmUploadState.FAILED
        else -> throw badUploadResponse()
    }
    if (offset !in 0..total) throw badUploadResponse()
    return DsmUploadStatus(offset, total, state, (this["error"] as? JsonPrimitive)?.contentOrNull,
        int("dsm_code")?.takeIf { it > 0 })
}

private fun DsmUploadStatus.checked(spec: DsmUploadSpec): DsmUploadStatus {
    if (total != spec.totalBytes ||
        (state == DsmUploadState.COMMITTING || state == DsmUploadState.COMPLETED) && offset != total) {
        throw badUploadResponse()
    }
    return this
}

private fun badUploadResponse() = IOException(bi("NAS 返回了无效的上传续传回执", "Invalid resume receipt from the NAS"))

private suspend fun InputStream.advanceUploadOffset(offset: Long, buffer: ByteArray) {
    var left = offset
    while (left > 0) {
        currentCoroutineContext().ensureActive()
        val skipped = skip(left)
        if (skipped > 0) left -= skipped
        else {
            val count = minOf(left, buffer.size.toLong()).toInt()
            readUploadBytes(buffer, count)
            left -= count
        }
    }
}

private suspend fun InputStream.readUploadBytes(buffer: ByteArray, count: Int) {
    var read = 0
    while (read < count) {
        currentCoroutineContext().ensureActive()
        val n = read(buffer, read, count - read)
        if (n <= 0) throw IOException(bi("上传源文件已缩短或不可读取", "The upload source is truncated or unreadable"))
        read += n
    }
}
