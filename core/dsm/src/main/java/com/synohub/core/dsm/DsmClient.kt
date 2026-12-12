package com.synohub.core.dsm

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import okio.source
import java.io.InputStream

/**
 * Unified Synology DSM Web API client with transparent error-119 session recovery.
 */
class DsmClient(
    val apiRegistry: DsmApiRegistry,
    val sessionManager: DsmSessionManager,
    private val baseUrlProvider: () -> String,
    private val httpClientProvider: () -> OkHttpClient
) {
    val json = Json { ignoreUnknownKeys = true }

    data class LibraryFileChange(val account: String, val paths: Set<String>, val restored: Boolean)
    private val _libraryFileChanges = kotlinx.coroutines.flow.MutableSharedFlow<LibraryFileChange>()
    val libraryFileChanges: kotlinx.coroutines.flow.SharedFlow<LibraryFileChange> get() = _libraryFileChanges
    suspend fun notifyLibraryFilesChanged(account: String?, paths: Set<String>, restored: Boolean = false) {
        if (account != null && paths.isNotEmpty()) _libraryFileChanges.emit(LibraryFileChange(account, paths, restored))
    }

    fun isApiAvailable(api: String): Boolean = apiRegistry.resolve(api, 1) != null

    fun activeBaseUrl(): String = baseUrlProvider()

    /** Keep authenticated in-app media on the DSM client's TLS policy and network route. */
    fun mediaCallFactory(): okhttp3.Call.Factory = okhttp3.Call.Factory { request ->
        httpClientProvider().newCall(request)
    }

    fun packageControlCalls():okhttp3.Call.Factory = httpClientProvider().newBuilder().followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).readTimeout(55,java.util.concurrent.TimeUnit.SECONDS).build()

    /** The DSM proof for deleting a share travels only to its existing signed-in origin. */
    suspend fun confirmShareRemoval(base: String, account: String, expectedSid: String) = withContext(Dispatchers.IO) {
        val origin = base.toHttpUrl()
        check(origin.isHttps || origin.host in setOf("127.0.0.1", "::1", "localhost")) {
            bi("删除共享文件夹需要 DSM HTTPS 或 EasyTier 隧道。", "Use DSM HTTPS or the EasyTier tunnel to delete a shared folder.")
        }
        val endpoint = apiRegistry.require("SYNO.Core.User.PasswordConfirm", 2)
        val password = sessionManager.shareRemovalPassword(origin, account, expectedSid)
        val form = FormBody.Builder().add("api", endpoint.api).add("version", endpoint.version.toString())
            .add("method", "auth").add("_sid", expectedSid).add("password", JsonPrimitive(password).toString()).build()
        val once = object : RequestBody() {
            override fun contentType() = form.contentType()
            override fun contentLength() = form.contentLength()
            override fun isOneShot() = true
            override fun writeTo(sink: BufferedSink) = form.writeTo(sink)
        }
        val request = Request.Builder().url(base.trimEnd('/') + "/webapi/" + endpoint.path).post(once).build()
        packageControlCalls().newCall(request).execute().use { response ->
            check(response.isSuccessful) { bi("DSM 管理员验证失败（HTTP ${response.code}）。", "DSM administrator verification failed (HTTP ${response.code}).") }
            val proof = parseDsmData(response.body?.string().orEmpty(), endpoint.api) as? JsonObject
            check(proof?.str("SynoConfirmPWToken")?.isNotBlank() == true) {
                bi("DSM 未确认管理员身份，请重新登录后再试。", "DSM did not confirm the administrator. Sign in again and retry.")
            }
        }
    }

    suspend fun get(
        api: String,
        preferredVersion: Int,
        method: String,
        params: Map<String, String> = emptyMap()
    ): JsonObject = (getRaw(api, preferredVersion, method, params) as? JsonObject) ?: JsonObject(emptyMap())

    suspend fun getRaw(
        api: String,
        preferredVersion: Int,
        method: String,
        params: Map<String, String> = emptyMap()
    ): JsonElement = executeWithRetry(api) { sid ->
        val endpoint = apiRegistry.require(api, preferredVersion)
        val urlBuilder = "${baseUrlProvider()}/webapi/${endpoint.path}".toHttpUrl().newBuilder()
            .addQueryParameter("api", endpoint.api)
            .addQueryParameter("version", endpoint.version.toString())
            .addQueryParameter("method", method)
            .addQueryParameter("_sid", sid)
        params.forEach { (k, v) -> urlBuilder.addQueryParameter(k, v) }
        Request.Builder().url(urlBuilder.build()).get().build()
    }

    suspend fun post(
        api: String,
        preferredVersion: Int,
        method: String,
        params: Map<String, String> = emptyMap()
    ): JsonObject = postRaw(api, preferredVersion, method, params) as? JsonObject ?: JsonObject(emptyMap())

    suspend fun postRaw(api: String, preferredVersion: Int, method: String,
                        params: Map<String, String> = emptyMap()): JsonElement = executeWithRetry(api) { sid ->
        val endpoint = apiRegistry.require(api, preferredVersion)
        val form = FormBody.Builder()
            .add("api", endpoint.api)
            .add("version", endpoint.version.toString())
            .add("method", method)
            .add("_sid", sid)
        params.forEach { (k, v) -> form.add(k, v) }
        Request.Builder()
            .url("${baseUrlProvider()}/webapi/${endpoint.path}")
            .post(form.build())
            .build()
    }

    /** One Package Center wizard submission; never replay an install or upgrade on auth/transport errors. */
    suspend fun submitPackageWizard(compound: JsonArray): JsonObject {
        sessionManager.ensureApiRegistry()
        val endpoint = apiRegistry.require("SYNO.Entry.Request", 1)
        val sid = sessionManager.sid.value ?: sessionManager.refreshSession()
        val form = FormBody.Builder()
            .add("api", endpoint.api).add("version", endpoint.version.toString()).add("method", "request")
            .add("_sid", sid).add("stop_when_error", "true").add("mode", "\"sequential\"")
            .add("compound", compound.toString()).build()
        val once = object : RequestBody() {
            override fun contentType() = form.contentType()
            override fun contentLength() = form.contentLength()
            override fun isOneShot() = true
            override fun writeTo(sink: BufferedSink) = form.writeTo(sink)
        }
        val req = Request.Builder().url("${baseUrlProvider()}/webapi/${endpoint.path}").post(once).build()
        return withContext(Dispatchers.IO) {
            httpClientProvider().newBuilder().retryOnConnectionFailure(false).followRedirects(false)
                .readTimeout(1, java.util.concurrent.TimeUnit.HOURS).build().newCall(req).execute().use { resp ->
                    check(resp.isSuccessful) { "DSM Package Center: HTTP ${resp.code}" }
                    parseDsmData(resp.body?.string() ?: error(bi("DSM 响应为空", "DSM returned an empty response")), endpoint.api).jsonObject
                }
        }
    }

    suspend fun uploadFile(
        destFolderPath: String,
        fileName: String,
        mimeType: String,
        contentLength: Long,
        overwrite: Boolean? = false,
        openStream: () -> InputStream
    ): JsonObject = postMultipart(
        api = "SYNO.FileStation.Upload",
        preferredVersion = 2,
        method = "upload",
        formFields = mapOf(
            "path" to destFolderPath,
            "create_parents" to "true"
        ) + (overwrite?.let { mapOf("overwrite" to it.toString()) } ?: emptyMap()),
        filePartName = "file",
        fileName = fileName,
        mimeType = mimeType,
        contentLength = contentLength,
        openStream = openStream
    )

    suspend fun postMultipart(
        api: String,
        preferredVersion: Int,
        method: String,
        formFields: Map<String, String>,
        filePartName: String,
        fileName: String,
        mimeType: String,
        contentLength: Long,
        apiQueryParams: Map<String, String>? = null,
        openStream: () -> InputStream
    ): JsonObject {
        sessionManager.ensureApiRegistry()
        val endpoint = apiRegistry.require(api, preferredMaxVersion = preferredVersion)

        fun buildRequest(sid: String): Request {
            val streamBody = object : RequestBody() {
                override fun contentType() = mimeType.toMediaTypeOrNull() ?: "application/octet-stream".toMediaType()
                override fun contentLength(): Long = contentLength
                override fun writeTo(sink: BufferedSink) {
                    openStream().use { input ->
                        sink.writeAll(input.source())
                    }
                }
            }

            val multipartBuilder = MultipartBody.Builder().setType(MultipartBody.FORM)
            val url = "${baseUrlProvider()}/webapi/${endpoint.path}".toHttpUrl().newBuilder()
            val routing = mapOf("api" to endpoint.api, "version" to endpoint.version.toString(), "method" to method, "_sid" to sid)
            if (apiQueryParams == null) {
                // File Station upload accepts routing params in URL query (required on some DSM 7 builds) and multipart fields.
                routing.forEach { (key, value) ->
                    url.addQueryParameter(key, value)
                    multipartBuilder.addFormDataPart(key, value)
                }
            } else {
                // Chat routes by URL, separately from its file and caption.
                (routing + apiQueryParams).forEach { (key, value) -> url.addQueryParameter(key, value) }
            }
            formFields.forEach { (key, value) ->
                // File Station changed only this parameter from a boolean in v2 to an enum in v3.
                val wireValue = if (endpoint.api == "SYNO.FileStation.Upload" && endpoint.version == 3 && key == "overwrite") {
                    when (value) {
                        "true" -> "overwrite"
                        "false" -> "skip"
                        else -> value
                    }
                } else value
                multipartBuilder.addFormDataPart(key, wireValue)
            }
            multipartBuilder.addFormDataPart(filePartName, fileName, streamBody)

            val form = multipartBuilder.build()
            return Request.Builder()
                .url(url.build())
                .post(if (api == "SYNO.FileStation.Upload" || api == "SYNO.Core.Package.Installation" && method == "upload")
                    form.forDsmUpload() else form)
                .build()
        }

        val initialSid = sessionManager.sid.value ?: sessionManager.refreshSession()
        return try {
            (executeRaw(buildRequest(initialSid), api) as? JsonObject) ?: JsonObject(emptyMap())
        } catch (ex: DsmException) {
            if (!ex.isSessionInvalid) throw ex
            val newSid = sessionManager.refreshSession()
            (executeRaw(buildRequest(newSid), api) as? JsonObject) ?: JsonObject(emptyMap())
        }
    }

    fun buildDirectUrl(
        api: String,
        preferredVersion: Int,
        method: String,
        params: Map<String, String> = emptyMap(),
        baseUrl: String? = null
    ): String {
        val endpoint = apiRegistry.require(api, preferredVersion)
        val sid = sessionManager.sid.value.orEmpty()
        val urlBuilder = "${baseUrl ?: baseUrlProvider()}/webapi/${endpoint.path}".toHttpUrl().newBuilder()
            .addQueryParameter("api", endpoint.api)
            .addQueryParameter("version", endpoint.version.toString())
            .addQueryParameter("method", method)
            .addQueryParameter("_sid", sid)
        params.forEach { (k, v) -> urlBuilder.addQueryParameter(k, v) }
        return urlBuilder.build().toString()
    }

    suspend fun downloadToStream(
        url: String,
        onBytes: suspend (InputStream, Long) -> Unit
    ) = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).get().build()
        httpClientProvider().newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) throw DsmDownloadHttpException(resp.code)
            val body = resp.body ?: error(bi("下载响应体为空", "The download response was empty"))
            body.byteStream().use { stream ->
                onBytes(stream, body.contentLength())
            }
        }
    }

    internal suspend fun <T> downloadResponse(
        source: DownloadSource,
        offset: Long,
        validator: String?,
        read: suspend (okhttp3.Response) -> T
    ): T = executeDownloadRequest(
        source = source,
        rangeHeader = if (offset > 0) "bytes=$offset-" else null,
        ifRangeHeader = if (offset > 0) requireNotNull(validator) else null,
        forceHttp1 = false,
        read = read
    )

    /** Fetch a bounded HTTP byte range, optionally pinning HTTP/1.1 for parallel tunnel sockets. */
    internal suspend fun <T> downloadRangeResponse(
        source: DownloadSource,
        start: Long,
        endInclusive: Long,
        validator: String?,
        forceHttp1: Boolean = true,
        read: suspend (okhttp3.Response) -> T
    ): T = executeDownloadRequest(
        source = source,
        rangeHeader = "bytes=$start-$endInclusive",
        ifRangeHeader = validator,
        forceHttp1 = forceHttp1,
        read = read
    )

    private val http1Lock = Any()
    @Volatile
    private var cachedHttp1Clients: Pair<OkHttpClient, OkHttpClient>? = null

    private fun parallelHttp1Client(): OkHttpClient {
        val base = httpClientProvider()
        val cached = cachedHttp1Clients
        if (cached != null && cached.first === base) return cached.second
        return synchronized(http1Lock) {
            val again = cachedHttp1Clients
            if (again != null && again.first === base) {
                again.second
            } else {
                val derived = base.newBuilder()
                    .protocols(listOf(okhttp3.Protocol.HTTP_1_1))
                    .connectionPool(okhttp3.ConnectionPool(8, 5, java.util.concurrent.TimeUnit.MINUTES))
                    .dispatcher(okhttp3.Dispatcher().apply {
                        maxRequests = 32
                        maxRequestsPerHost = 16
                    })
                    .build()
                cachedHttp1Clients = base to derived
                derived
            }
        }
    }

    private suspend fun <T> executeDownloadRequest(
        source: DownloadSource,
        rangeHeader: String?,
        ifRangeHeader: String?,
        forceHttp1: Boolean,
        read: suspend (okhttp3.Response) -> T
    ): T {
        sessionManager.ensureApiRegistry()
        suspend fun request(): T {
            val sid = sessionManager.sid.value ?: sessionManager.refreshSession()
            check(sid.isNotBlank())
            val builder = Request.Builder()
                .url(buildDirectUrl(source.api, source.version, source.method, source.params))
                .header("Accept-Encoding", "identity")
            if (rangeHeader != null) {
                builder.header("Range", rangeHeader)
            }
            if (ifRangeHeader != null) {
                builder.header("If-Range", ifRangeHeader)
            }
            val callClient = if (forceHttp1) parallelHttp1Client() else httpClientProvider()
            return withContext(Dispatchers.IO) {
                coroutineScope {
                    val call = callClient.newCall(builder.build())
                    val cancellation = launch(start = CoroutineStart.UNDISPATCHED) {
                        try { awaitCancellation() } finally { call.cancel() }
                    }
                    try {
                        call.execute().use { response ->
                            if (response.code == 200 && response.header("Content-Disposition") == null &&
                                response.body?.contentType()?.subtype == "json") {
                                val peek = response.peekBody(8192).string()
                                val jsonResponse = runCatching { json.parseToJsonElement(peek) as? JsonObject }.getOrNull()
                                if (jsonResponse?.get("success") == JsonPrimitive(false) && jsonResponse["error"] is JsonObject)
                                    parseDsmData(peek, source.api)
                            }
                            read(response)
                        }
                    } finally {
                        cancellation.cancel()
                    }
                }
            }
        }
        return try {
            request()
        } catch (ex: Exception) {
            if (!(ex is DsmException && ex.isSessionInvalid || ex is DsmDownloadHttpException && ex.status == 401)) throw ex
            sessionManager.refreshSession()
            request()
        }
    }

    private suspend fun executeWithRetry(api: String, buildRequest: (sid: String) -> Request): JsonElement {
        sessionManager.ensureApiRegistry()
        val initialSid = sessionManager.sid.value ?: sessionManager.refreshSession()

        return try {
            executeRaw(buildRequest(initialSid), api)
        } catch (ex: DsmException) {
            if (!ex.isSessionInvalid) throw ex
            val newSid = sessionManager.refreshSession()
            executeRaw(buildRequest(newSid), api)
        }
    }

    private suspend fun executeRaw(request: Request, api: String): JsonElement = withContext(Dispatchers.IO) {
        httpClientProvider().newCall(request).execute().use { resp ->
            check(resp.isSuccessful) {
                if (resp.code == 401) bi("$api：HTTP 401，请求未通过身份认证", "$api: HTTP 401, authentication failed")
                else "$api：HTTP ${resp.code}"
            }
            val raw = resp.body?.string() ?: error(bi("DSM 响应为空", "DSM returned an empty response"))
            parseDsmData(raw, api)
        }
    }

    private fun parseDsmData(raw: String, api: String): JsonElement {
        val root = json.parseToJsonElement(raw).jsonObject
        val success = root["success"]?.jsonPrimitive?.booleanOrNull == true
        if (!success) {
            val error = root["error"] as? JsonObject
            val code = (error?.get("code") as? JsonPrimitive)?.intOrNull ?: 100
            // File Station may include one code per file. Keep codes, not private paths.
            val subCodes = (error?.get("errors") as? JsonArray).orEmpty().mapNotNull {
                ((it as? JsonObject)?.get("code") as? JsonPrimitive)?.intOrNull
            }.distinct()
            throw DsmException.fromCode(code, api, subCodes)
        }
        return root["data"] ?: JsonObject(emptyMap())
    }
}
