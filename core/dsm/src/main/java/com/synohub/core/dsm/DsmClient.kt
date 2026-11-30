package com.synohub.core.dsm

import kotlinx.coroutines.Dispatchers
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

    fun isApiAvailable(api: String): Boolean = apiRegistry.resolve(api, 1) != null

    /** Keep authenticated in-app media on the DSM client's TLS policy and network route. */
    fun mediaCallFactory(): okhttp3.Call.Factory = okhttp3.Call.Factory { request ->
        httpClientProvider().newCall(request)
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
    ): JsonObject = (executeWithRetry(api) { sid ->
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
    } as? JsonObject) ?: JsonObject(emptyMap())

    suspend fun uploadFile(
        destFolderPath: String,
        fileName: String,
        mimeType: String,
        contentLength: Long,
        overwrite: Boolean = false,
        openStream: () -> InputStream
    ): JsonObject = postMultipart(
        api = "SYNO.FileStation.Upload",
        preferredVersion = 2,
        method = "upload",
        formFields = mapOf(
            "path" to destFolderPath,
            "create_parents" to "true",
            "overwrite" to overwrite.toString()
        ),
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
                .post(if (api == "SYNO.FileStation.Upload") form.forFileStationUpload() else form)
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
            check(resp.isSuccessful) { "下载失败: HTTP ${resp.code}" }
            val body = resp.body ?: error("下载响应体为空")
            body.byteStream().use { stream ->
                onBytes(stream, body.contentLength())
            }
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
                if (resp.code == 401) "$api：HTTP 401，请求未通过身份认证"
                else "$api：HTTP ${resp.code}"
            }
            val raw = resp.body?.string() ?: error("DSM 响应为空")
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
