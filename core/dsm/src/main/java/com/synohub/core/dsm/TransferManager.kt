package com.synohub.core.dsm

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

enum class TransferDirection {
    DOWNLOAD,
    UPLOAD,
    OPERATION
}

enum class TransferStatus(private val zh: String, private val en: String) {
    QUEUED("排队中","Queued"),
    RUNNING("进行中","In progress"),
    COMPLETED("已完成","Completed"),
    FAILED("失败","Failed"),
    CANCELLED("已取消","Cancelled"),
    HANDED_OFF("已交接","Handed off"),
    UNCONFIRMED("待确认","Pending confirmation"),
    PAUSED("已暂停","Paused");

    val label: String get() = bi(zh,en)

    val isFinishedHistory: Boolean
        get() = this == COMPLETED || this == FAILED || this == CANCELLED || this == HANDED_OFF
}

data class TransferTask(
    val id: String,
    val name: String,
    val direction: TransferDirection,
    val totalBytes: Long,
    val transferredBytes: Long,
    val rateBytesPerSec: Long?,
    val status: TransferStatus,
    val savedLocation: String,
    val errorMessage: String? = null,
    val source: OperationSource = OperationSource.FILES,
    val stage: String = "",
    val reportedProgress: Float? = null,
    val bytesKnown: Boolean = true,
    val isRemote: Boolean = false,
    val downloadBytesPerSec: Long? = null,
    val uploadBytesPerSec: Long? = null,
    val phoneOutput: PhoneDownloadOutput? = null,
    val canDeleteNasOutput: Boolean = false
) {
    val progress: Float?
        get() = when {
            status == TransferStatus.COMPLETED -> 1f
            reportedProgress != null -> reportedProgress
            bytesKnown && totalBytes > 0L -> (transferredBytes.toDouble() / totalBytes).toFloat().coerceIn(0f, 1f)
            else -> null
        }

    val isActive: Boolean
        get() = status == TransferStatus.QUEUED || status == TransferStatus.RUNNING
}

/** Exact MediaStore row (Android 10+) or the non-overwriting file created on older devices. */
data class PhoneDownloadOutput(val locator: String, val displayPath: String, val length: Long = -1, val modified: Long = -1)

data class ConfirmedNasUpload(val account: String, val directory: String)

class TransferManager(
    context: Context,
    private val client: DsmClient,
    val operations: OperationTaskCenter = OperationTaskCenter.onDevice(context)
) {
    private val appContext: Context = context.applicationContext ?: context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()

    private val _tasks = operations.mutableTasks
    val tasks: StateFlow<List<TransferTask>> = operations.tasks
    private val _confirmedUploads = MutableSharedFlow<ConfirmedNasUpload>()
    val confirmedUploads = _confirmedUploads.asSharedFlow()
    val uploadNamePrompts = UploadNamePrompts()
    private val uploadPaths = UploadPathLocks()

    fun enqueueDownload(
        fileName: String,
        url: String,
        expectedSize: Long,
        subfolder: String = "SynoHub",
        source: OperationSource = OperationSource.FILES
    ): String {
        val id = UUID.randomUUID().toString()
        val initial = TransferTask(
            id = id,
            name = fileName,
            direction = TransferDirection.DOWNLOAD,
            source = source,
            totalBytes = expectedSize.coerceAtLeast(0L),
            transferredBytes = 0L,
            rateBytesPerSec = null,
            status = TransferStatus.QUEUED,
            savedLocation = "Downloads/$subfolder/$fileName"
        )
        _tasks.update { listOf(initial) + it }

        val job = scope.launch {
            updateTask(id) { it.copy(status = TransferStatus.RUNNING) }
            try {
                val savedAt = performDownload(id, fileName, url, expectedSize, subfolder)
                updateTask(id) { task ->
                    val finalBytes = task.transferredBytes
                    task.copy(
                        status = TransferStatus.COMPLETED,
                        transferredBytes = finalBytes,
                        totalBytes = finalBytes,
                        rateBytesPerSec = null,
                        savedLocation = savedAt.displayPath,
                        phoneOutput = savedAt
                    )
                }
            } catch (_: CancellationException) {
                updateTask(id) { it.copy(status = TransferStatus.CANCELLED, rateBytesPerSec = null) }
            } catch (e: Exception) {
                updateTask(id) {
                    it.copy(
                        status = TransferStatus.FAILED,
                        rateBytesPerSec = null,
                        errorMessage = e.message ?: bi("下载失败", "Download failed")
                    )
                }
            } finally {
                jobs.remove(id)
            }
        }
        jobs[id] = job
        return id
    }

    fun enqueueUpload(
        destFolderPath: String,
        fileName: String,
        mimeType: String,
        contentLength: Long,
        source: OperationSource = OperationSource.FILES,
        openStream: () -> InputStream,
        onCompleted: (String) -> Unit = {}
    ): String {
        val account = client.sessionManager.gatewayAccountScope()
        val id = UUID.randomUUID().toString()
        val initial = TransferTask(
            id = id,
            name = fileName,
            direction = TransferDirection.UPLOAD,
            source = source,
            totalBytes = contentLength.coerceAtLeast(0L),
            transferredBytes = 0L,
            rateBytesPerSec = null,
            status = TransferStatus.QUEUED,
            savedLocation = "$destFolderPath/$fileName"
        )
        _tasks.update { listOf(initial) + it }

        val job = scope.launch {
            updateTask(id) { it.copy(status = TransferStatus.RUNNING) }
            var stagedTemp: File? = null
            try {
                val uploadLength: Long
                val uploadStreamProvider: () -> InputStream
                if (contentLength >= 0L) {
                    uploadLength = contentLength
                    uploadStreamProvider = openStream
                } else {
                    val uploadDir = File(appContext.cacheDir, "synohub_uploads").apply { mkdirs() }
                    val tempFile = File.createTempFile("upload_", ".tmp", uploadDir)
                    stagedTemp = tempFile
                    openStream().use { input ->
                        tempFile.outputStream().use { out -> input.copyTo(out) }
                    }
                    uploadLength = tempFile.length()
                    updateTask(id) { it.copy(totalBytes = uploadLength) }
                    uploadStreamProvider = { tempFile.inputStream() }
                }
                val storedName = resolveUploadName(fileName, ask = { existing ->
                    updateTask(id) { it.copy(rateBytesPerSec = null, stage = bi("等待处理同名文件", "Waiting for a filename decision")) }
                    uploadNamePrompts.ask(checkNotNull(account), destFolderPath, existing)
                }) { candidate, overwrite -> uploadPaths.withPath(account, "$destFolderPath/$candidate") {
                    check(account == client.sessionManager.gatewayAccountScope()) { bi("NAS 账号已切换，请重新上传。", "NAS account changed. Start the upload again.") }
                    updateTask(id) { it.copy(name = candidate, savedLocation = "$destFolderPath/$candidate",
                        stage = "", transferredBytes = 0, rateBytesPerSec = null) }
                    // Check metadata before sending large files. The exclusive upload below also handles a race after the check.
                    if (overwrite == null && client.isApiAvailable("SYNO.FileStation.CheckPermission")) {
                        try {
                            client.get("SYNO.FileStation.CheckPermission", 3, "write", mapOf(
                                "path" to destFolderPath, "filename" to candidate, "create_only" to "true"))
                        } catch (e: DsmException) {
                            if (e.code != 408) throw e // Upload with create_parents can create a missing photo folder.
                        }
                    }
                    client.uploadFile(destFolderPath, candidate, mimeType, uploadLength, overwrite) {
                        progressInputStream(uploadStreamProvider()) { done, speed ->
                            updateTask(id) { it.copy(transferredBytes = done, rateBytesPerSec = speed.takeUnless { done == uploadLength },
                                stage = if (done == uploadLength) bi("等待群晖确认", "Waiting for NAS confirmation") else "") }
                        }
                    }
                } }
                if (storedName == null) {
                    updateTask(id) { it.copy(status = TransferStatus.CANCELLED, stage = bi("已跳过", "Skipped"), rateBytesPerSec = null) }
                    return@launch
                }
                // The file is already stored. Dispatch visibility events before publishing
                // COMPLETED, and never report a successful upload as failed due to a UI callback.
                if (account != null) _confirmedUploads.emit(ConfirmedNasUpload(account, destFolderPath))
                client.notifyLibraryFilesChanged(account, setOf(destFolderPath.trimEnd('/') + "/" + storedName), restored = true)
                try { onCompleted(storedName) } catch (_: Exception) { /* NAS result is authoritative */ }
                updateTask(id) { task ->
                    task.copy(
                        status = TransferStatus.COMPLETED,
                        transferredBytes = task.totalBytes,
                        rateBytesPerSec = null,
                        stage = ""
                    )
                }
            } catch (_: CancellationException) {
                updateTask(id) { it.copy(status = TransferStatus.CANCELLED, rateBytesPerSec = null, stage = "") }
            } catch (e: Exception) {
                updateTask(id) {
                    it.copy(
                        status = TransferStatus.FAILED,
                        rateBytesPerSec = null,
                        stage = "",
                        errorMessage = e.message ?: bi("上传失败", "Upload failed")
                    )
                }
            } finally {
                stagedTemp?.let { runCatching { it.delete() } }
                jobs.remove(id)
            }
        }
        jobs[id] = job
        return id
    }

    fun cancel(id: String) {
        val job = jobs[id] ?: return
        job.cancel()
        updateTask(id) {
            if (it.isActive) it.copy(status = TransferStatus.CANCELLED, rateBytesPerSec = null, stage = "") else it
        }
    }

    fun remove(id: String) {
        operations.dismissFinished { it.id == id }
    }

    suspend fun removeWithDownloadedCopy(task: TransferTask) {
        val output = task.phoneOutput
        when {
            output != null -> kotlinx.coroutines.withContext(Dispatchers.IO) {
                val uri = android.net.Uri.parse(output.locator)
                if (uri.scheme == "content") {
                    check(uri.authority == "media" && appContext.contentResolver.delete(uri, null, null) == 1) {
                        bi("文件已移动或删除，请选择仅清除记录。", "File moved or already deleted. Remove the record only.")
                    }
                } else {
                    val f = File(output.locator)
                    check(f.isFile && f.length() == output.length && f.lastModified() == output.modified && f.delete()) {
                        bi("下载的文件已更改或移走，已保留记录。", "The downloaded file changed or moved; the record was kept.")
                    }
                }
            }
            task.canDeleteNasOutput -> operations.controlRemote(task.id, "delete_output")
            else -> error(bi("这条记录没有可核对的下载副本。", "No verified download for this record."))
        }
        remove(task.id)
    }

    fun clearFinished(source: OperationSource? = null) {
        operations.dismissFinished { source == null || it.source == source }
    }

    fun clearFinished(sources: Set<OperationSource>) = operations.dismissFinished { it.source in sources }

    fun clearAll() {
        jobs.values.forEach { it.cancel() }
        jobs.clear()
        _tasks.value = emptyList()
    }

    private suspend fun performDownload(
        taskId: String,
        fileName: String,
        url: String,
        expectedSize: Long,
        subfolder: String
    ): PhoneDownloadOutput {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = appContext.contentResolver
            val relativePath = "${Environment.DIRECTORY_DOWNLOADS}/$subfolder"
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.RELATIVE_PATH, relativePath)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error(bi("无法创建下载目标文件", "Could not create the download file"))
            try {
                client.downloadToStream(url) { input, contentLen ->
                    val total = if (contentLen > 0L) contentLen else expectedSize
                    updateTask(taskId) { it.copy(totalBytes = total.coerceAtLeast(0L)) }
                    resolver.openOutputStream(uri)?.use { out ->
                        copyTracked(taskId, input, out, total)
                    } ?: error(bi("无法写入下载文件", "Could not write the downloaded file"))
                }
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                val actual = resolver.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                } ?: fileName
                return PhoneDownloadOutput(uri.toString(), "$relativePath/$actual")
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                subfolder
            ).apply { mkdirs() }
            require(File(fileName).name == fileName && fileName !in setOf("", ".", ".."))
            val baseName = File(fileName).nameWithoutExtension
            val ext = File(fileName).extension.let { if(it.isEmpty()) "" else ".$it" }
            var outFile = File(dir, fileName)
            var i = 1
            while (!outFile.createNewFile()) { outFile = File(dir, "$baseName (${i++})$ext") }
            try {
                client.downloadToStream(url) { input, contentLen ->
                    val total = if (contentLen > 0L) contentLen else expectedSize
                    updateTask(taskId) { it.copy(totalBytes = total.coerceAtLeast(0L)) }
                    outFile.outputStream().use { out ->
                        copyTracked(taskId, input, out, total)
                    }
                }
                return PhoneDownloadOutput(outFile.absolutePath, outFile.absolutePath, outFile.length(), outFile.lastModified())
            } catch (e: Exception) {
                outFile.delete()
                throw e
            }
        }
    }

    private suspend fun copyTracked(
        taskId: String,
        input: InputStream,
        out: OutputStream,
        total: Long
    ) {
        val buf = ByteArray(16 * 1024)
        var copied = 0L
        var lastTickMs = android.os.SystemClock.elapsedRealtime()
        var lastTickBytes = 0L

        while (true) {
            coroutineContext.ensureActive()
            val read = input.read(buf)
            if (read <= 0) break
            out.write(buf, 0, read)
            copied += read

            val now = android.os.SystemClock.elapsedRealtime()
            val dt = now - lastTickMs
            if (dt >= 250L) {
                val speed = ((copied - lastTickBytes) * 1000L) / dt
                lastTickMs = now
                lastTickBytes = copied
                updateTask(taskId) {
                    it.copy(
                        transferredBytes = copied,
                        rateBytesPerSec = speed.coerceAtLeast(0L)
                    )
                }
            }
        }
        updateTask(taskId) { it.copy(transferredBytes = copied) }
        if (total > 0L && copied != total) throw java.io.IOException(bi("下载长度与预期不一致", "Downloaded length differs from expected size"))
    }

    private fun updateTask(id: String, transform: (TransferTask) -> TransferTask) {
        _tasks.update { list ->
            list.map { if (it.id == id && it.isActive) transform(it) else it }
        }
    }
}
