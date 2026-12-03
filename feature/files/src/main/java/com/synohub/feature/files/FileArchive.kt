package com.synohub.feature.files

import com.synohub.core.dsm.bi
import com.synohub.core.dsm.str
import kotlinx.coroutines.delay
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.JsonObject
import java.io.IOException

internal enum class ArchiveFormat(val extension: String) { ZIP("zip"), SEVEN_Z("7z") }

internal fun archiveName(stem: String, format: ArchiveFormat): String? {
    val name = stem.trim()
    if (name.isEmpty() || name == "." || name == ".." || name.any { it == '/' || it == '\\' || it.isISOControl() }) return null
    return "$name.${format.extension}"
}

private const val COMPRESS = "SYNO.FileStation.Compress"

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

internal fun archiveReportedProgress(status: JsonObject): Float? =
    (status["progress"] as? JsonPrimitive)?.floatOrNull?.takeIf { it in 0f..1f }

internal suspend fun FileStationRepository.awaitArchive(task: String, onRunning: (Float?) -> Unit = {}) {
    while (true) {
        val status = client.get(COMPRESS, 3, "status", mapOf("taskid" to JsonPrimitive(task).toString()))
        val finished = (status["finished"] as? JsonPrimitive)?.booleanOrNull ?: throw IOException(bi("群晖未返回压缩进度", "DSM returned no archive progress"))
        if (finished) return
        onRunning(archiveReportedProgress(status))
        delay(1000)
    }
}
