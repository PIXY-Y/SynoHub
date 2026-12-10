package com.synohub.core.dsm

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Response
import kotlin.coroutines.coroutineContext

@Serializable
internal data class DownloadSource(
    val api: String,
    val version: Int,
    val method: String,
    val params: Map<String, String>
) {
    companion object {
        private val routes = mapOf(
            "SYNO.FileStation.Download" to ("download" to setOf("path", "mode")),
            "SYNO.Foto.Download" to ("download" to setOf("item_id", "unit_id", "album_id")),
            "SYNO.FotoTeam.Download" to ("download" to setOf("item_id", "unit_id", "album_id")),
            "SYNO.Chat.Post.File" to ("get" to setOf("post_id"))
        )

        /** Persist API arguments, never the connected host, URL or session token. */
        fun fromUrl(url: String, baseUrl: String): DownloadSource? {
            val parsed = url.toHttpUrlOrNull() ?: return null
            val origin = baseUrl.toHttpUrlOrNull() ?: return null
            if (parsed.scheme != origin.scheme || parsed.host != origin.host || parsed.port != origin.port ||
                parsed.encodedUsername.isNotEmpty() || parsed.encodedPassword.isNotEmpty() ||
                !parsed.encodedPath.startsWith("/webapi/")) return null
            val api = parsed.queryParameter("api") ?: return null
            val (method, permitted) = routes[api] ?: return null
            if (method != parsed.queryParameter("method")) return null
            val v = parsed.queryParameter("version")?.toIntOrNull()?.takeIf { it > 0 } ?: return null
            return DownloadSource(api, v, method, permitted.mapNotNull { k ->
                parsed.queryParameter(k)?.let { k to it }
            }.toMap())
        }
    }
}

@Serializable
internal data class DownloadCheckpoint(val validator: String? = null, val total: Long? = null)

private val contentRange = Regex("""bytes (\d+)-(\d+)/(\d+)""")
internal fun Response.downloadValidator(): String? =
    header("ETag")?.takeIf { it.length > 2 && it.startsWith('"') && it.endsWith('"') }
        ?: header("Last-Modified")?.takeIf(String::isNotBlank)

/** Accept an append only if the server confirms both the byte range and the original object. */
internal fun checkpointForResponse(response: Response, requested: Long, previous: DownloadCheckpoint): DownloadCheckpoint {
    val bodySize = response.body?.contentLength()?.takeIf { it >= 0 }
    val validator = response.downloadValidator()
    val encoding = response.header("Content-Encoding")
    if (response.code in setOf(200, 206) && encoding != null && !encoding.equals("identity", ignoreCase = true))
        throw IOException(bi("服务器返回了不支持的下载编码", "The server returned an unsupported download encoding"))
    return when (response.code) {
        200 -> DownloadCheckpoint(validator, bodySize)
        206 -> {
            val range = contentRange.matchEntire(response.header("Content-Range").orEmpty())
                ?.groupValues?.drop(1)?.map { it.toLongOrNull() }
            val start = range?.get(0)
            val end = range?.get(1)
            val total = range?.get(2)
            if (requested <= 0 || start != requested || end == null || total == null || total <= end ||
                end < requested || (bodySize != null && bodySize != end - requested + 1) ||
                previous.validator == null || previous.validator != validator ||
                (previous.total != null && previous.total != total)) {
                throw IOException(bi("下载续传响应与原文件不符", "The resume response does not match the original file"))
            }
            DownloadCheckpoint(validator, total)
        }
        else -> throw DsmDownloadHttpException(response.code)
    }
}

internal suspend fun receiveDownload(
    response: Response,
    requested: Long,
    previous: DownloadCheckpoint,
    part: File,
    saveCheckpoint: (DownloadCheckpoint) -> Unit,
    copy: suspend (InputStream, OutputStream, Long, Long?) -> Long
): Long {
    val next = checkpointForResponse(response, requested, previous)
    val append = response.code == 206
    val offset = if (append) requested else 0L
    check(!append || part.length() == offset)
    return java.io.FileOutputStream(part, append).use { out ->
        // Opening for a complete 200 truncates the old file before associating it with a new validator.
        saveCheckpoint(next)
        val input = response.body?.byteStream() ?: throw IOException(bi("下载响应体为空", "The download response was empty"))
        val result = copy(input, out, offset, next.total)
        out.flush()
        if (next.total != null && result != next.total) {
            throw IOException(bi("已接收字节数与文件长度不同", "The download stopped before receiving the full file"))
        }
        result
    }
}

internal suspend fun copyTransferBytes(input: InputStream, out: OutputStream, start: Long, total: Long?, progress: (Long) -> Unit): Long {
    val buffer = ByteArray(64 * 1024)
    var copied = start
    while (true) {
        coroutineContext.ensureActive()
        if (total != null && copied >= total) break
        val toRead = if (total != null) minOf(buffer.size.toLong(), total - copied).toInt() else buffer.size
        val n = input.read(buffer, 0, toRead)
        if (n < 0) break
        if (total != null && n > total - copied) throw IOException(bi("下载响应大于预期长度", "Received more bytes than expected"))
        out.write(buffer, 0, n)
        copied += n
        progress(copied)
        if (total != null && copied >= total) break
    }
    out.flush()
    return copied
}

internal fun resumableOffset(checkpoint: DownloadCheckpoint, stored: Long): Long =
    stored.takeIf { it > 0 && checkpoint.validator != null && (checkpoint.total == null || it < checkpoint.total) } ?: 0L

