package com.synohub.feature.files

import com.synohub.core.dsm.bi
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.arr
import com.synohub.core.dsm.boolVal
import com.synohub.core.player.VideoPosterModel
import com.synohub.core.dsm.fileStationFolderWritable
import com.synohub.core.dsm.longVal
import com.synohub.core.dsm.obj
import com.synohub.core.dsm.str
import com.synohub.core.dsm.DsmException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.io.InputStream

data class PlannedFolderFile(
    val item: NasFileItem,
    val relativeSubfolder: String
)

data class FolderDownloadPlan(
    val files: List<PlannedFolderFile>,
    val emptyFolders: List<String> = emptyList(),
    val skippedFolders: Int = 0
)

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
    val modifiedEpochSec: Long,
    val canWrite: Boolean? = null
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
    suspend fun listShares(folderPermissions: Boolean = false): List<NasFileItem> {
        val data = client.get(
            api = "SYNO.FileStation.List",
            preferredVersion = 2,
            method = "list_share",
            params = mapOf("additional" to if (folderPermissions) """["real_path","perm","volume_status"]""" else """["size","time"]""")
        )
        return parseFiles(data, key = "shares")
    }

    suspend fun listFolder(folderPath: String, folderPermissions: Boolean = false): List<NasFileItem> {
        val data = client.get(
            api = "SYNO.FileStation.List",
            preferredVersion = 2,
            method = "list",
            params = mapOf(
                "folder_path" to folderPath,
                "sort_by" to "name",
                "sort_direction" to "asc",
                "additional" to if (folderPermissions) """["real_path","perm"]""" else """["size","time"]"""
            )
        )
        return parseFiles(data, key = "files")
            .filterNot { isRecycleHoldingPath(it.path) }
            .sortedWith(compareByDescending<NasFileItem> { it.isDir }.thenBy { it.name.lowercase() })
    }

    suspend fun collectFilesForDownload(
        selectedItems: List<NasFileItem>,
        maxDepth: Int = 32,
        maxFiles: Int = 5000
    ): FolderDownloadPlan {
        val files = mutableListOf<PlannedFolderFile>()
        val emptyFolders = mutableListOf<String>()
        var skippedFolders = 0
        val visited = HashSet<String>()
        val queue = ArrayDeque<Triple<String, String, Int>>()

        for (item in selectedItems) {
            if (item.isDir) {
                if (visited.add(item.path)) {
                    queue.addLast(Triple(item.path, item.name, 0))
                }
            } else if (files.size < maxFiles) {
                files.add(PlannedFolderFile(item, ""))
            }
        }

        while (queue.isNotEmpty() && files.size < maxFiles) {
            currentCoroutineContext().ensureActive()
            val (nasDir, relSubfolder, depth) = queue.removeFirst()
            val children = try {
                listFolder(nasDir)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                skippedFolders++
                continue
            }
            if (children.isEmpty()) {
                emptyFolders.add(relSubfolder)
                continue
            }
            for (child in children) {
                if (child.isDir) {
                    if (depth + 1 <= maxDepth && visited.add(child.path)) {
                        val childRel = if (relSubfolder.isEmpty()) child.name else "$relSubfolder/${child.name}"
                        queue.addLast(Triple(child.path, childRel, depth + 1))
                    } else if (depth + 1 > maxDepth) {
                        skippedFolders++
                    }
                } else if (files.size < maxFiles) {
                    files.add(PlannedFolderFile(child, relSubfolder))
                }
            }
        }

        return FolderDownloadPlan(files = files, emptyFolders = emptyFolders, skippedFolders = skippedFolders)
    }

    // DSM Search.list can finish with an empty result for a file that List.list
    // already returns. For filename search, walk the same directories as Files.
    suspend fun search(folderPath: String, pattern: String,
                       onProgress: (List<NasFileItem>, Int, Int) -> Unit = { _, _, _ -> }): List<NasFileItem> {
        val term = pattern.trim()
        if (term.isEmpty()) return emptyList()
        val scope = client.sessionManager.gatewayAccountScope()
        suspend fun stillCurrent() {
            currentCoroutineContext().ensureActive()
            check(scope == client.sessionManager.gatewayAccountScope()) { bi("DSM 账号已切换", "The DSM account changed") }
        }
        val wildcard = if (term.any { it == '*' || it == '?' })
            Regex(term.split('*').joinToString(".*") { part -> part.split('?').joinToString(".") { Regex.escape(it) } }, RegexOption.IGNORE_CASE)
        else null
        fun matches(name:String) = wildcard?.matches(name) ?: name.contains(term, ignoreCase=true)
        val queue = ArrayDeque<String>()
        val scheduled = mutableSetOf<String>()
        val found = linkedMapOf<String,NasFileItem>()
        fun enter(row: NasFileItem) {
            if (isRecycleHoldingPath(row.path) || row.name in setOf("@eaDir", "#recycle", "#snapshot", ".snapshot") ||
                row.path == "/SynoHub/回收站") return
            if (matches(row.name)) found[row.path] = row
            if (row.isDir && scheduled.add(row.path)) queue.addLast(row.path)
        }
        if (folderPath.isBlank()) listShares().filter { it.path.startsWith("/") && it.path != "/" }.forEach(::enter)
        else { queue.addLast(folderPath); scheduled.add(folderPath) }
        // Only request metadata, never file bodies; use bounded parallelism for remote DSM.
        var checked = 0
        var skipped = 0
        var lastDenied: DsmException? = null
        var snapshot = found.values.toList()
        onProgress(snapshot, checked, skipped)
        while (queue.isNotEmpty()) {
            stillCurrent()
            val dirs = List(minOf(4,queue.size)) { queue.removeFirst() }
            val pages = coroutineScope { dirs.map { dir -> async {
                val children = ArrayList<NasFileItem>()
                try {
                    var offset=0
                    do {
                        stillCurrent()
                        val page=client.get("SYNO.FileStation.List",2,"list",mapOf("folder_path" to dir,
                            "offset" to offset.toString(),"limit" to "200","sort_by" to "name","sort_direction" to "asc",
                            "additional" to """["size","time"]"""))
                        check(page.arr("files")!=null) { bi("DSM 未返回目录内容", "DSM returned no folder listing") }
                        val rows=parseFiles(page,"files")
                        children.addAll(rows.filter { it.path.substringBeforeLast('/',"")==dir && it.name.isNotEmpty() })
                        offset+=rows.size
                    } while(rows.isNotEmpty() && (page.longVal("total",-1).let { if(it>=0) offset<it else rows.size==200 }))
                    children to null
                } catch(e:DsmException) {
                    if (e.code !in setOf(105,407,408) || dir==folderPath) throw e
                    children to e
                }
            }}.awaitAll() }
            stillCurrent()
            for ((children,error) in pages) {
                if(error==null) checked++ else { skipped++; lastDenied=error }
                children.forEach(::enter)
            }
            if (snapshot.size != found.size) snapshot = found.values.toList()
            onProgress(snapshot,checked,skipped)
        }
        if (checked==0 && lastDenied!=null) throw lastDenied
        return snapshot
    }
    suspend fun createFolder(parentPath: String, name: String, forceParent: Boolean = false) {
        val params = mutableMapOf(
            "folder_path" to JsonArray(listOf(JsonPrimitive(parentPath))).toString(),
            "name" to JsonArray(listOf(JsonPrimitive(name))).toString()
        )
        if (forceParent) {
            params["force_parent"] = "true"
        }
        client.post(
            api = "SYNO.FileStation.CreateFolder",
            preferredVersion = 2,
            method = "create",
            params = params
        )
    }

    suspend fun folderExists(folderPath: String): Boolean {
        val data = runCatching {
            client.get(
                api = "SYNO.FileStation.List",
                preferredVersion = 2,
                method = "getinfo",
                params = mapOf("path" to JsonArray(listOf(JsonPrimitive(folderPath))).toString())
            )
        }.getOrNull() ?: return false
        val info = data.arr("files")?.firstOrNull()?.jsonObject ?: return false
        return info.boolVal("isdir", false)
    }

    suspend fun ensureFolderPath(
        basePath: String,
        segments: List<String>,
        createdCache: MutableSet<String> = mutableSetOf()
    ): String {
        var current = "/" + basePath.trim('/')
        for (segment in segments) {
            val clean = segment.trim()
            if (clean.isEmpty() || clean == "." || clean == "..") continue
            val next = "$current/$clean"
            if (next !in createdCache) {
                try {
                    createFolder(current, clean, forceParent = false)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: DsmException) {
                    if (!folderExists(next)) throw e
                }
                createdCache += next
            }
            current = next
        }
        return current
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
        error(bi("文件操作超时，请在群晖后台查看进度", "The operation timed out. Check its progress in File Station."))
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
        if (item.category == FileCategory.VIDEO) return if (client.isApiAvailable("SYNO.FileStation.Download"))
            VideoPosterModel(buildStreamUrl(item.path, baseUrl),item.sizeBytes,item.modifiedEpochSec.toString(),thumb) else thumb
        return if (client.isApiAvailable("SYNO.FileStation.Download"))
            com.synohub.core.player.PhotoThumbnailModel(thumb, buildStreamUrl(item.path, baseUrl),
                "${item.modifiedEpochSec}:${item.sizeBytes}", if (size == "large") 1440 else 384) else thumb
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
        return if (truncated) bi("$text\n\n... (文件过大，仅预览前 512 KB)", "$text\n\n… (Showing the first 512 KB.)") else text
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
                ?: error(bi("无法创建下载目标文件", "Could not create the download file"))
            try {
                client.downloadToStream(url) { input, contentLen ->
                    val total = if (contentLen > 0) contentLen else expectedTotal
                    resolver.openOutputStream(uri)?.use { out ->
                        copyWithProgress(input, out, total, onProgress)
                    } ?: error(bi("无法写入下载文件", "Could not write the downloaded file"))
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
                modifiedEpochSec = mtime,
                canWrite = obj.fileStationFolderWritable()
            )
        }.orEmpty()
    }
}
