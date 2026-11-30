package com.synohub.feature.files

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.arr
import com.synohub.core.dsm.boolVal
import com.synohub.core.dsm.longVal
import com.synohub.core.dsm.obj
import com.synohub.core.dsm.str
import com.synohub.core.player.VideoPosterModel
import kotlinx.coroutines.delay
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.io.InputStream

enum class FileCategory {
    FOLDER,
    IMAGE,
    VIDEO,
    AUDIO,
    TEXT,
    OTHER
}

data class NasFileItem(
    val name: String,
    val path: String,
    val isDir: Boolean,
    val sizeBytes: Long,
    val modifiedEpochSec: Long
) {
    val extension: String
        get() = name.substringAfterLast('.', "").lowercase()

    val category: FileCategory
        get() = when {
            isDir -> FileCategory.FOLDER
            extension in IMAGE_EXTS -> FileCategory.IMAGE
            extension in VIDEO_EXTS -> FileCategory.VIDEO
            extension in AUDIO_EXTS -> FileCategory.AUDIO
            extension in TEXT_EXTS -> FileCategory.TEXT
            else -> FileCategory.OTHER
        }

    fun mimeType(): String = when {
        category == FileCategory.IMAGE -> "image/*"
        category == FileCategory.VIDEO -> "video/*"
        category == FileCategory.AUDIO -> "audio/*"
        category == FileCategory.TEXT -> "text/plain"
        extension == "pdf" -> "application/pdf"
        else -> "*/*"
    }

    companion object {
        private val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic")
        private val VIDEO_EXTS = setOf("mp4", "mkv", "avi", "mov", "wmv", "flv", "webm", "ts", "m4v")
        private val AUDIO_EXTS = setOf("mp3", "flac", "aac", "wav", "ogg", "m4a", "opus")
        private val TEXT_EXTS = setOf(
            "txt", "md", "json", "toml", "yml", "yaml", "xml", "log",
            "conf", "ini", "sh", "py", "kt", "java", "js", "ts", "csv",
            "env", "cfg", "properties"
        )
    }
}

class FileStationRepository(
    internal val client: DsmClient
) {
    suspend fun listShares(): List<NasFileItem> {
        val data = client.get(
            api = "SYNO.FileStation.List",
            preferredVersion = 2,
            method = "list_share",
            params = mapOf("additional" to """["size","time"]""")
        )
        return parseFiles(data, key = "shares")
    }

    suspend fun listFolder(folderPath: String): List<NasFileItem> {
        val data = client.get(
            api = "SYNO.FileStation.List",
            preferredVersion = 2,
            method = "list",
            params = mapOf(
                "folder_path" to folderPath,
                "sort_by" to "name",
                "sort_direction" to "asc",
                "additional" to """["size","time"]"""
            )
        )
        return parseFiles(data, key = "files")
            .sortedWith(compareByDescending<NasFileItem> { it.isDir }.thenBy { it.name.lowercase() })
    }

    suspend fun search(folderPath: String, pattern: String): List<NasFileItem> {
        val startData = client.get(
            api = "SYNO.FileStation.Search",
            preferredVersion = 2,
            method = "start",
            params = mapOf(
                "folder_path" to folderPath,
                "pattern" to "*$pattern*"
            )
        )
        val taskId = startData.str("taskid")
        try {
            repeat(15) {
                val res = client.get(
                    api = "SYNO.FileStation.Search",
                    preferredVersion = 2,
                    method = "list",
                    params = mapOf(
                        "taskid" to taskId,
                        "limit" to "100",
                        "additional" to """["size","time"]"""
                    )
                )
                if (res.boolVal("finished", false)) {
                    return parseFiles(res, key = "files")
                }
                delay(400L)
            }
            val finalRes = client.get(
                api = "SYNO.FileStation.Search",
                preferredVersion = 2,
                method = "list",
                params = mapOf(
                    "taskid" to taskId,
                    "limit" to "100",
                    "additional" to """["size","time"]"""
                )
            )
            return parseFiles(finalRes, key = "files")
        } finally {
            runCatching {
                client.get(
                    api = "SYNO.FileStation.Search",
                    preferredVersion = 2,
                    method = "stop",
                    params = mapOf("taskid" to taskId)
                )
            }
        }
    }

    suspend fun createFolder(parentPath: String, name: String) {
        client.post(
            api = "SYNO.FileStation.CreateFolder",
            preferredVersion = 2,
            method = "create",
            params = mapOf(
                "folder_path" to parentPath,
                "name" to name
            )
        )
    }

    suspend fun rename(path: String, newName: String) {
        client.post(
            api = "SYNO.FileStation.Rename",
            preferredVersion = 2,
            method = "rename",
            params = mapOf(
                "path" to path,
                "name" to newName
            )
        )
    }

    suspend fun delete(path: String) {
        deleteMultiple(listOf(path))
    }

    suspend fun deleteMultiple(paths: List<String>) {
        if (paths.isEmpty()) return
        client.post(
            api = "SYNO.FileStation.Delete",
            preferredVersion = 2,
            method = "delete",
            params = mapOf("path" to client.json.encodeToString(paths))
        )
    }

    suspend fun copyOrMove(
        paths: List<String>,
        destFolderPath: String,
        removeSrc: Boolean,
        overwrite: Boolean = false
    ) {
        if (paths.isEmpty()) return
        val startData = client.post(
            api = "SYNO.FileStation.CopyMove",
            preferredVersion = 3,
            method = "start",
            params = mapOf(
                "path" to client.json.encodeToString(paths),
                "dest_folder_path" to destFolderPath,
                "overwrite" to overwrite.toString(),
                "remove_src" to removeSrc.toString()
            )
        )
        val taskId = startData.str("taskid")
        if (taskId.isBlank()) return
        repeat(120) {
            val status = client.get(
                api = "SYNO.FileStation.CopyMove",
                preferredVersion = 3,
                method = "status",
                params = mapOf("taskid" to taskId)
            )
            if (status.boolVal("finished", false)) {
                return
            }
            delay(350L)
        }
        error("文件操作超时，请在群晖后台查看进度")
    }

    suspend fun upload(
        destFolderPath: String,
        fileName: String,
        mimeType: String,
        contentLength: Long,
        overwrite: Boolean = false,
        openStream: () -> InputStream
    ) {
        client.uploadFile(destFolderPath, fileName, mimeType, contentLength, overwrite, openStream)
    }

    fun buildStreamUrl(filePath: String, baseUrl: String? = null): String = client.buildDirectUrl(
        baseUrl = baseUrl,
        api = "SYNO.FileStation.Download",
        preferredVersion = 2,
        method = "download",
        params = mapOf(
            "path" to filePath,
            "mode" to "open"
        )
    )

    fun buildDownloadUrl(filePath: String, baseUrl: String): String = client.buildDirectUrl(
        baseUrl = baseUrl,
        api = "SYNO.FileStation.Download",
        preferredVersion = 2,
        method = "download",
        params = mapOf(
            "path" to filePath,
            "mode" to "download"
        )
    )

    internal fun thumbnailModel(item: NasFileItem, size: String, baseUrl: String): Any? {
        if (item.category != FileCategory.IMAGE && item.category != FileCategory.VIDEO) return null
        val thumb = if (client.isApiAvailable("SYNO.FileStation.Thumb")) {
            client.buildDirectUrl(
                baseUrl = baseUrl,
                api = "SYNO.FileStation.Thumb",
                preferredVersion = 2,
                method = "get",
                params = mapOf(
                    "path" to item.path,
                    "size" to size
                )
            )
        } else null
        return if (item.category == FileCategory.VIDEO)
            VideoPosterModel(buildStreamUrl(item.path, baseUrl), item.sizeBytes, item.modifiedEpochSec.toString(), thumb)
        else thumb ?: buildStreamUrl(item.path, baseUrl)
    }

    suspend fun readTextPreview(item: NasFileItem, maxBytes: Int = 512 * 1024): String {
        val url = buildStreamUrl(item.path)
        val out = java.io.ByteArrayOutputStream()
        var truncated = false
        client.downloadToStream(url) { input, _ ->
            val buf = ByteArray(8 * 1024)
            var total = 0
            while (total < maxBytes) {
                val toRead = minOf(buf.size, maxBytes - total)
                val read = input.read(buf, 0, toRead)
                if (read <= 0) break
                out.write(buf, 0, read)
                total += read
            }
            if (total >= maxBytes && input.read() != -1) {
                truncated = true
            }
        }
        val text = out.toString(Charsets.UTF_8.name())
        return if (truncated) "$text\n\n... (文件过大，仅预览前 512 KB)" else text
    }

    suspend fun downloadToPublicDownloads(
        context: Context,
        item: NasFileItem,
        onProgress: (Float) -> Unit
    ): String {
        val url = client.buildDirectUrl(
            api = "SYNO.FileStation.Download",
            preferredVersion = 2,
            method = "download",
            params = mapOf(
                "path" to item.path,
                "mode" to "download"
            )
        )

        val expectedTotal = item.sizeBytes.coerceAtLeast(1L)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, item.name)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/SynoHub")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("无法创建下载目标文件")
            try {
                client.downloadToStream(url) { input, contentLen ->
                    val total = if (contentLen > 0) contentLen else expectedTotal
                    resolver.openOutputStream(uri)?.use { out ->
                        copyWithProgress(input, out, total, onProgress)
                    } ?: error("无法写入下载文件")
                }
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                return "Downloads/SynoHub/${item.name}"
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "SynoHub"
            ).apply { mkdirs() }
            val outFile = File(dir, item.name)
            client.downloadToStream(url) { input, contentLen ->
                val total = if (contentLen > 0) contentLen else expectedTotal
                outFile.outputStream().use { out ->
                    copyWithProgress(input, out, total, onProgress)
                }
            }
            return outFile.absolutePath
        }
    }

    private fun copyWithProgress(
        input: InputStream,
        out: java.io.OutputStream,
        totalBytes: Long,
        onProgress: (Float) -> Unit
    ) {
        val buf = ByteArray(16 * 1024)
        var copied = 0L
        while (true) {
            val read = input.read(buf)
            if (read <= 0) break
            out.write(buf, 0, read)
            copied += read
            onProgress((copied.toDouble() / totalBytes).toFloat().coerceIn(0f, 1f))
        }
        onProgress(1f)
    }

    private fun parseFiles(data: JsonObject, key: String): List<NasFileItem> {
        return data.arr(key)?.map { element ->
            val obj = element.jsonObject
            val additional = obj.obj("additional")
            val size = additional?.longVal("size", 0L) ?: 0L
            val mtime = additional?.obj("time")?.longVal("mtime", 0L) ?: 0L
            NasFileItem(
                name = obj.str("name"),
                path = obj.str("path"),
                isDir = obj.boolVal("isdir", false),
                sizeBytes = size,
                modifiedEpochSec = mtime
            )
        }.orEmpty()
    }
}
