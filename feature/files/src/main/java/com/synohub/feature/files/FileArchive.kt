package com.synohub.feature.files

import com.synohub.core.dsm.arr
import com.synohub.core.dsm.bi
import com.synohub.core.dsm.longVal
import com.synohub.core.dsm.obj
import com.synohub.core.dsm.str
import kotlinx.coroutines.delay
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.longOrNull
import java.io.IOException

internal enum class ArchiveFormat(val extension: String) { ZIP("zip"), SEVEN_Z("7z") }

internal data class ArchiveProgressUpdate(
    val progress: Float? = null,
    val doneBytes: Long? = null,
    val totalBytes: Long? = null,
    val currentFile: String? = null
)

internal fun archiveName(stem: String, format: ArchiveFormat): String? {
    val name = stem.trim()
    if (name.isEmpty() || name == "." || name == ".." || name.any { it == '/' || it == '\\' || it.isISOControl() }) return null
    return "$name.${format.extension}"
}

private const val COMPRESS = "SYNO.FileStation.Compress"
private const val BACKGROUND_TASK = "SYNO.FileStation.BackgroundTask"

internal suspend fun FileStationRepository.checkNewArchive(parent: String, name: String) {
    client.post("SYNO.FileStation.CheckPermission", 3, "write", mapOf(
        "path" to JsonPrimitive(parent).toString(), "filename" to JsonPrimitive(name).toString(), "create_only" to "true"
    ))
}

internal suspend fun FileStationRepository.startArchive(
    paths: List<String>, parent: String, stem: String, format: ArchiveFormat, password: String
): String {
    val name = archiveName(stem, format) ?: throw IOException(bi("请输入有效的压缩包名称", "Enter a valid archive name"))
    require(parent.isNotBlank() && paths.isNotEmpty())
    // Compress defaults to updating an existing archive. A create-only permission check rejects this case.
    fun quoted(value: String) = JsonPrimitive(value).toString()
    checkNewArchive(parent, name)
    val result = client.post(COMPRESS, 3, "start", buildMap {
        put("path", client.json.encodeToString(paths))
        put("dest_file_path", quoted("${parent.trimEnd('/')}/$name"))
        put("format", format.extension)
        if (password.isNotEmpty()) put("password", quoted(password))
    })
    return result.str("taskid").ifBlank { throw IOException(bi("群晖未返回压缩任务编号", "DSM did not return an archive task ID")) }
}

private fun normalizeRatio(raw: Float?): Float? = when {
    raw == null || raw.isNaN() -> null
    raw in 0f..1f -> raw
    raw > 1f && raw <= 100f -> (raw / 100f).coerceIn(0f, 1f)
    else -> null
}

internal fun parseArchiveProgressFields(status: JsonObject): ArchiveProgressUpdate {
    val doneBytes = ((status["processed_size"] ?: status["written_size"] ?: status["done"]) as? JsonPrimitive)
        ?.longOrNull?.takeIf { it >= 0L }
    val totalBytes = ((status["total"] ?: status["total_size"]) as? JsonPrimitive)
        ?.longOrNull?.takeIf { it > 0L }
    val rawProgress = normalizeRatio((status["progress"] as? JsonPrimitive)?.floatOrNull)
    val computed = if (doneBytes != null && totalBytes != null) {
        (doneBytes.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
    } else null
    val currentFile = (status["processing_path"] as? JsonPrimitive)?.contentOrNull
        ?.substringAfterLast('/')
        ?.takeIf { it.isNotBlank() }
    return ArchiveProgressUpdate(
        progress = rawProgress ?: computed,
        doneBytes = doneBytes,
        totalBytes = totalBytes,
        currentFile = currentFile
    )
}

internal fun archiveReportedProgress(status: JsonObject): Float? =
    parseArchiveProgressFields(status).progress

internal fun parseBackgroundCompressTask(
    response: JsonObject,
    taskId: String,
    destFilePath: String? = null
): ArchiveProgressUpdate? {
    val tasks = (response["tasks"] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()
    if (tasks.isEmpty()) return null
    val match = tasks.firstOrNull { (it["taskid"] as? JsonPrimitive)?.contentOrNull == taskId }
        ?: destFilePath?.let { dst ->
            tasks.firstOrNull { task ->
                val api = (task["api"] as? JsonPrimitive)?.contentOrNull
                val params = task["params"] as? JsonObject
                val path = (params?.get("dest_file_path") as? JsonPrimitive)?.contentOrNull
                api == COMPRESS && path == dst
            }
        }
        ?: return null
    val parsed = parseArchiveProgressFields(match)
    val finished = (match["finished"] as? JsonPrimitive)?.booleanOrNull == true
    return if (finished && parsed.progress == null) parsed.copy(progress = 1f) else parsed
}

internal suspend fun FileStationRepository.stopArchive(task: String) {
    client.post(COMPRESS, 3, "stop", mapOf("taskid" to JsonPrimitive(task).toString()))
}

internal suspend fun FileStationRepository.awaitArchive(task: String, onRunning: (Float?) -> Unit = {}) {
    awaitArchiveProgress(task) { onRunning(it.progress) }
}

internal suspend fun FileStationRepository.awaitArchiveProgress(
    task: String,
    destFilePath: String? = null,
    onRunning: (ArchiveProgressUpdate) -> Unit = {}
) {
    var consecutiveIoErrors = 0
    while (true) {
        val status = try {
            client.get(COMPRESS, 3, "status", mapOf("taskid" to JsonPrimitive(task).toString())).also {
                consecutiveIoErrors = 0
            }
        } catch (e: IOException) {
            consecutiveIoErrors++
            if (consecutiveIoErrors >= 5) throw e
            delay(1500)
            continue
        }
        val finished = (status["finished"] as? JsonPrimitive)?.booleanOrNull
            ?: throw IOException(bi("群晖未返回压缩进度", "DSM returned no archive progress"))
        if (finished) return
        var update = parseArchiveProgressFields(status)
        if ((update.progress == null || update.totalBytes == null) && client.isApiAvailable(BACKGROUND_TASK)) {
            val bg = try {
                client.get(
                    BACKGROUND_TASK,
                    3,
                    "list",
                    mapOf("api_filter" to """["$COMPRESS"]""")
                )
            } catch (_: Exception) {
                runCatching { client.get(BACKGROUND_TASK, 3, "list") }.getOrNull()
            }
            val bgUpdate = bg?.let { parseBackgroundCompressTask(it, task, destFilePath) }
            if (bgUpdate != null) {
                update = ArchiveProgressUpdate(
                    progress = update.progress ?: bgUpdate.progress,
                    doneBytes = update.doneBytes ?: bgUpdate.doneBytes,
                    totalBytes = update.totalBytes ?: bgUpdate.totalBytes,
                    currentFile = update.currentFile ?: bgUpdate.currentFile
                )
            }
        }
        if (update.doneBytes == null && destFilePath != null && client.isApiAvailable("SYNO.FileStation.List")) {
            val info = runCatching {
                client.get(
                    "SYNO.FileStation.List",
                    2,
                    "getinfo",
                    mapOf("path" to JsonArray(listOf(JsonPrimitive(destFilePath))).toString(), "additional" to """["size"]""")
                )
            }.getOrNull()
            val written = info?.arr("files")?.firstOrNull()?.let { it as? JsonObject }
                ?.obj("additional")?.longVal("size", -1L)?.takeIf { it >= 0L }
            if (written != null) {
                update = update.copy(doneBytes = written)
            }
        }
        onRunning(update)
        delay(1000)
    }
}
