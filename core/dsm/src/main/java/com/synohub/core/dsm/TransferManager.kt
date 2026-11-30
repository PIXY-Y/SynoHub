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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

enum class TransferDirection {
    DOWNLOAD,
    UPLOAD
}

enum class TransferStatus(val label: String) {
    QUEUED("排队中"),
    RUNNING("进行中"),
    COMPLETED("已完成"),
    FAILED("失败"),
    CANCELLED("已取消")
}

data class TransferTask(
    val id: String,
    val name: String,
    val direction: TransferDirection,
    val totalBytes: Long,
    val transferredBytes: Long,
    val speedBytesPerSec: Long,
    val status: TransferStatus,
    val savedLocation: String,
    val errorMessage: String? = null
) {
    val progress: Float
        get() = when {
            status == TransferStatus.COMPLETED -> 1f
            totalBytes > 0L -> (transferredBytes.toDouble() / totalBytes).toFloat().coerceIn(0f, 1f)
            else -> 0f
        }

    val isActive: Boolean
        get() = status == TransferStatus.QUEUED || status == TransferStatus.RUNNING
}

class TransferManager(
    context: Context,
    private val client: DsmClient
) {
    private val appContext: Context = context.applicationContext ?: context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()

    private val _tasks = MutableStateFlow<List<TransferTask>>(emptyList())
    val tasks: StateFlow<List<TransferTask>> = _tasks.asStateFlow()

    fun enqueueDownload(
        fileName: String,
        url: String,
        expectedSize: Long,
        subfolder: String = "SynoHub"
    ): String {
        val id = UUID.randomUUID().toString()
        val initial = TransferTask(
            id = id,
            name = fileName,
            direction = TransferDirection.DOWNLOAD,
            totalBytes = expectedSize.coerceAtLeast(0L),
            transferredBytes = 0L,
            speedBytesPerSec = 0L,
            status = TransferStatus.QUEUED,
            savedLocation = "Downloads/$subfolder/$fileName"
        )
        _tasks.update { listOf(initial) + it }

        val job = scope.launch {
            updateTask(id) { it.copy(status = TransferStatus.RUNNING) }
            try {
                val savedAt = performDownload(id, fileName, url, expectedSize, subfolder)
                updateTask(id) { task ->
                    val finalBytes = if (task.totalBytes > 0L) task.totalBytes else task.transferredBytes
                    task.copy(
                        status = TransferStatus.COMPLETED,
                        transferredBytes = finalBytes,
                        totalBytes = finalBytes,
                        speedBytesPerSec = 0L,
                        savedLocation = savedAt
                    )
                }
            } catch (_: CancellationException) {
                updateTask(id) { it.copy(status = TransferStatus.CANCELLED, speedBytesPerSec = 0L) }
            } catch (e: Exception) {
                updateTask(id) {
                    it.copy(
                        status = TransferStatus.FAILED,
                        speedBytesPerSec = 0L,
                        errorMessage = e.message ?: "下载失败"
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
        overwrite: Boolean = false,
        openStream: () -> InputStream,
        onCompleted: () -> Unit = {}
    ): String {
        val id = UUID.randomUUID().toString()
        val initial = TransferTask(
            id = id,
            name = fileName,
            direction = TransferDirection.UPLOAD,
            totalBytes = contentLength.coerceAtLeast(0L),
            transferredBytes = 0L,
            speedBytesPerSec = 0L,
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
                client.uploadFile(destFolderPath, fileName, mimeType, uploadLength, overwrite, uploadStreamProvider)
                updateTask(id) { task ->
                    task.copy(
                        status = TransferStatus.COMPLETED,
                        transferredBytes = task.totalBytes,
                        speedBytesPerSec = 0L
                    )
                }
                onCompleted()
            } catch (_: CancellationException) {
                updateTask(id) { it.copy(status = TransferStatus.CANCELLED, speedBytesPerSec = 0L) }
            } catch (e: Exception) {
                updateTask(id) {
                    it.copy(
                        status = TransferStatus.FAILED,
                        speedBytesPerSec = 0L,
                        errorMessage = e.message ?: "上传失败"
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
        jobs[id]?.cancel()
        updateTask(id) {
            if (it.isActive) it.copy(status = TransferStatus.CANCELLED, speedBytesPerSec = 0L) else it
        }
    }

    fun remove(id: String) {
        jobs[id]?.cancel()
        _tasks.update { list -> list.filterNot { it.id == id } }
    }

    fun clearFinished() {
        _tasks.update { list -> list.filter { it.isActive } }
    }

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
    ): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = appContext.contentResolver
            val relativePath = "${Environment.DIRECTORY_DOWNLOADS}/$subfolder"
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.RELATIVE_PATH, relativePath)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("无法创建下载目标文件")
            try {
                client.downloadToStream(url) { input, contentLen ->
                    val total = if (contentLen > 0L) contentLen else expectedSize
                    updateTask(taskId) { it.copy(totalBytes = total.coerceAtLeast(0L)) }
                    resolver.openOutputStream(uri)?.use { out ->
                        copyTracked(taskId, input, out)
                    } ?: error("无法写入下载文件")
                }
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                return "$relativePath/$fileName"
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
            val outFile = File(dir, fileName)
            try {
                client.downloadToStream(url) { input, contentLen ->
                    val total = if (contentLen > 0L) contentLen else expectedSize
                    updateTask(taskId) { it.copy(totalBytes = total.coerceAtLeast(0L)) }
                    outFile.outputStream().use { out ->
                        copyTracked(taskId, input, out)
                    }
                }
                return outFile.absolutePath
            } catch (e: Exception) {
                outFile.delete()
                throw e
            }
        }
    }

    private suspend fun copyTracked(
        taskId: String,
        input: InputStream,
        out: OutputStream
    ) {
        val buf = ByteArray(16 * 1024)
        var copied = 0L
        var lastTickMs = System.currentTimeMillis()
        var lastTickBytes = 0L

        while (coroutineContext.isActive) {
            val read = input.read(buf)
            if (read <= 0) break
            out.write(buf, 0, read)
            copied += read

            val now = System.currentTimeMillis()
            val dt = now - lastTickMs
            if (dt >= 250L) {
                val speed = ((copied - lastTickBytes) * 1000L) / dt
                lastTickMs = now
                lastTickBytes = copied
                updateTask(taskId) {
                    it.copy(
                        transferredBytes = copied,
                        speedBytesPerSec = speed.coerceAtLeast(0L)
                    )
                }
            }
        }
        updateTask(taskId) { it.copy(transferredBytes = copied) }
    }

    private fun updateTask(id: String, transform: (TransferTask) -> TransferTask) {
        _tasks.update { list ->
            list.map { if (it.id == id) transform(it) else it }
        }
    }
}
