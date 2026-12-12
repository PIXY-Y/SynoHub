package com.synohub.core.dsm

import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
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
    val canDeleteNasOutput: Boolean = false,
    val nasOutputPaths: List<String> = emptyList(),
    val hasDownloadCheckpoint: Boolean = false,
    val canResumeRemote: Boolean = false,
    val canDiscardRemote: Boolean = false,
    val hasUploadCheckpoint: Boolean = false
) {
    val hasLocalCheckpoint: Boolean get() = hasDownloadCheckpoint || hasUploadCheckpoint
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

data class DefaultDownloadLocation(
    val treeUri: String? = null,
    val displayName: String? = null
)

class TransferManager(
    context: Context,
    private val client: DsmClient,
    val operations: OperationTaskCenter = OperationTaskCenter.onDevice(context)
) {
    private val appContext: Context = context.applicationContext ?: context
    private val prefs: SharedPreferences? by lazy {
        runCatching {
            appContext.getSharedPreferences("synohub_transfer_prefs", Context.MODE_PRIVATE)
        }.getOrNull()
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()
    private val activeDownloadIds = LinkedHashSet<String>()
    private val queuedDownloadIds = ArrayDeque<String>()
    private val pendingDownloadSpecs = ConcurrentHashMap<String, PendingDownload>()
    private val fallbackDownloadRunners = ConcurrentHashMap<String, suspend () -> Unit>()
    private val activeUploadIds = LinkedHashSet<String>()
    private val queuedUploadIds = ArrayDeque<String>()
    private val uploadRunners = ConcurrentHashMap<String, suspend () -> Unit>()
    private val gracefulPauseUploadIds = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    private val _maxConcurrentDownloads = MutableStateFlow(
        clampMaxConcurrentDownloads(prefs?.getInt("max_concurrent_downloads", 3) ?: 3)
    )
    val maxConcurrentDownloads: StateFlow<Int> = _maxConcurrentDownloads.asStateFlow()

    private val _defaultDownloadLocation = MutableStateFlow(
        DefaultDownloadLocation(
            treeUri = prefs?.getString("default_download_tree_uri", null),
            displayName = prefs?.getString("default_download_tree_label", null)
        )
    )
    val defaultDownloadLocation: StateFlow<DefaultDownloadLocation> = _defaultDownloadLocation.asStateFlow()

    private val _tasks = operations.mutableTasks
    val tasks: StateFlow<List<TransferTask>> = operations.tasks
    private val _confirmedUploads = MutableSharedFlow<ConfirmedNasUpload>()
    val confirmedUploads = _confirmedUploads.asSharedFlow()
    val uploadNamePrompts = UploadNamePrompts()
    private val uploadPaths = UploadPathLocks()
    private val downloads by lazy { PendingDownloads(appContext.filesDir) }
    private val uploads by lazy { PendingUploads(appContext.filesDir, appContext.contentResolver) }
    private val uploadCallbacks = ConcurrentHashMap<String, (String) -> Unit>()

    fun setMaxConcurrentDownloads(limit: Int) {
        val clamped = clampMaxConcurrentDownloads(limit)
        prefs?.edit()?.putInt("max_concurrent_downloads", clamped)?.apply()
        _maxConcurrentDownloads.value = clamped
        pumpDownloadQueue()
        pumpUploadQueue()
    }

    fun setDefaultDownloadTree(treeUri: Uri?) {
        if (treeUri == null) {
            prefs?.edit()
                ?.remove("default_download_tree_uri")
                ?.remove("default_download_tree_label")
                ?.apply()
            _defaultDownloadLocation.value = DefaultDownloadLocation()
        } else {
            val label = formatTreeUriDisplayName(treeUri)
            prefs?.edit()
                ?.putString("default_download_tree_uri", treeUri.toString())
                ?.putString("default_download_tree_label", label)
                ?.apply()
            _defaultDownloadLocation.value = DefaultDownloadLocation(treeUri.toString(), label)
        }
    }

    fun enqueueDownload(
        fileName: String,
        url: String,
        expectedSize: Long,
        subfolder: String = "SynoHub",
        source: OperationSource = OperationSource.FILES,
        targetTreeUri: Uri? = null,
        targetDisplayRoot: String? = null
    ): String {
        val id = UUID.randomUUID().toString()
        val account = client.sessionManager.gatewayAccountScope()
        val durableSource = account?.let { DownloadSource.fromUrl(url, client.activeBaseUrl()) }
        val defaultLoc = _defaultDownloadLocation.value
        val effectiveTreeUri = targetTreeUri?.toString() ?: defaultLoc.treeUri
        val effectiveDisplayRoot = when {
            targetTreeUri != null -> targetDisplayRoot ?: formatTreeUriDisplayName(targetTreeUri)
            effectiveTreeUri != null -> defaultLoc.displayName
            else -> targetDisplayRoot
        }
        val effectiveSubfolder = if (targetTreeUri == null && effectiveTreeUri != null) {
            when (subfolder) {
                "SynoHub" -> ""
                "SynoHub/Photos" -> "Photos"
                else -> subfolder
            }
        } else {
            subfolder
        }

        if (account != null && durableSource != null) {
            val pending = PendingDownload(
                id = id,
                account = account,
                name = fileName,
                subfolder = effectiveSubfolder,
                operation = source,
                source = durableSource,
                expected = expectedSize,
                targetTreeUri = effectiveTreeUri,
                targetDisplayRoot = effectiveDisplayRoot
            )
            downloads.save(pending)
            pendingDownloadSpecs[id] = pending
            _tasks.update { listOf(downloadRow(pending, TransferStatus.QUEUED)) + it }
            enqueueDownloadSlot(id)
            return id
        }

        val initial = TransferTask(
            id = id,
            name = fileName,
            direction = TransferDirection.DOWNLOAD,
            source = source,
            totalBytes = expectedSize.coerceAtLeast(0L),
            transferredBytes = 0L,
            rateBytesPerSec = null,
            status = TransferStatus.QUEUED,
            savedLocation = formatDownloadDisplayPath(effectiveDisplayRoot, effectiveSubfolder, fileName)
        )
        _tasks.update { listOf(initial) + it }
        fallbackDownloadRunners[id] = {
            setTaskState(id) { it.copy(status = TransferStatus.RUNNING) }
            try {
                val savedAt = performDownload(
                    taskId = id,
                    fileName = fileName,
                    url = url,
                    expectedSize = expectedSize,
                    subfolder = effectiveSubfolder,
                    targetTreeUri = effectiveTreeUri,
                    targetDisplayRoot = effectiveDisplayRoot
                )
                setTaskState(id) { task ->
                    val finalBytes = if (task.transferredBytes > 0L) task.transferredBytes else task.totalBytes
                    task.copy(
                        status = TransferStatus.COMPLETED,
                        transferredBytes = finalBytes,
                        totalBytes = finalBytes,
                        rateBytesPerSec = null,
                        stage = "",
                        errorMessage = null,
                        savedLocation = savedAt.displayPath,
                        phoneOutput = savedAt
                    )
                }
            } catch (_: CancellationException) {
                setTaskState(id) { it.copy(status = TransferStatus.CANCELLED, rateBytesPerSec = null, stage = "") }
            } catch (e: Exception) {
                setTaskState(id) {
                    it.copy(
                        status = TransferStatus.FAILED,
                        rateBytesPerSec = null,
                        stage = "",
                        errorMessage = e.message ?: bi("下载失败", "Download failed")
                    )
                }
            } finally {
                fallbackDownloadRunners.remove(id)
                jobs.remove(id)
                releaseDownloadSlot(id)
            }
        }
        enqueueDownloadSlot(id)
        return id
    }

    @Synchronized
    private fun enqueueDownloadSlot(id: String) {
        if (id !in activeDownloadIds && id !in queuedDownloadIds) {
            queuedDownloadIds.addLast(id)
        }
        pumpDownloadQueue()
    }

    @Synchronized
    private fun releaseDownloadSlot(id: String) {
        activeDownloadIds.remove(id)
        queuedDownloadIds.remove(id)
        pumpDownloadQueue()
    }

    @Synchronized
    private fun pumpDownloadQueue() {
        val limit = _maxConcurrentDownloads.value
        val starterList = mutableListOf<() -> Unit>()
        while (activeDownloadIds.size < limit && queuedDownloadIds.isNotEmpty()) {
            val nextId = queuedDownloadIds.removeFirst()
            val task = tasks.value.firstOrNull { it.id == nextId }
            if (task == null || task.status != TransferStatus.QUEUED) continue
            val pending = pendingDownloadSpecs[nextId]
            val fallback = fallbackDownloadRunners[nextId]
            if (pending == null && fallback == null) continue
            activeDownloadIds.add(nextId)
            starterList += {
                if (pending != null) {
                    startPendingDownloadJob(pending)
                } else if (fallback != null) {
                    val job = scope.launch(start = CoroutineStart.LAZY) { fallback() }
                    jobs[nextId] = job
                    job.invokeOnCompletion {
                        jobs.remove(nextId, job)
                        releaseDownloadSlot(nextId)
                    }
                    job.start()
                }
            }
        }
        starterList.forEach { it() }
    }

    @Synchronized
    private fun enqueueUploadSlot(id: String) {
        if (id !in activeUploadIds && id !in queuedUploadIds) {
            queuedUploadIds.addLast(id)
        }
        pumpUploadQueue()
    }

    @Synchronized
    private fun releaseUploadSlot(id: String) {
        activeUploadIds.remove(id)
        queuedUploadIds.remove(id)
        pumpUploadQueue()
    }

    @Synchronized
    private fun pumpUploadQueue() {
        val limit = _maxConcurrentDownloads.value
        val starterList = mutableListOf<() -> Unit>()
        while (activeUploadIds.size < limit && queuedUploadIds.isNotEmpty()) {
            val nextId = queuedUploadIds.removeFirst()
            val task = tasks.value.firstOrNull { it.id == nextId }
            if (task == null || task.status != TransferStatus.QUEUED) {
                uploadRunners.remove(nextId)
                continue
            }
            val runner = uploadRunners[nextId] ?: continue
            activeUploadIds.add(nextId)
            starterList += {
                if (jobs.containsKey(nextId)) {
                    releaseUploadSlot(nextId)
                } else {
                    val job = scope.launch(start = CoroutineStart.LAZY) {
                        runner()
                    }
                    jobs[nextId] = job
                    job.invokeOnCompletion {
                        jobs.remove(nextId, job)
                        uploadRunners.remove(nextId)
                        if (job.isCancelled) {
                            updateTask(nextId) {
                                it.copy(
                                    status = if (it.hasUploadCheckpoint) TransferStatus.PAUSED else TransferStatus.CANCELLED,
                                    rateBytesPerSec = null,
                                    stage = ""
                                )
                            }
                        }
                        releaseUploadSlot(nextId)
                    }
                    job.start()
                }
            }
        }
        starterList.forEach { it() }
    }

    fun enqueueUpload(
        destFolderPath: String,
        fileName: String,
        mimeType: String,
        contentLength: Long,
        source: OperationSource = OperationSource.FILES,
        sourceUri: Uri? = null,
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

        uploadRunners[id] = {
            updateTask(id) { it.copy(status = TransferStatus.RUNNING, errorMessage = null) }
            var stagedTemp: File? = null
            var pending: PendingUpload? = null
            try {
                val transport = if (account != null && sourceUri != null) DsmResumableUploads(client, account) else null
                val availability = transport?.let {
                    try { Result.success(it.available()) }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { Result.failure(e) }
                }
                if (transport != null && account != null && sourceUri != null && availability?.getOrNull() != false) {
                    updateTask(id) { it.copy(stage = bi("正在校验源文件", "Checking the source file")) }
                    val prepared = uploads.prepare(id, account, destFolderPath, fileName, mimeType, source, sourceUri, openStream)
                    pending = prepared
                    uploadCallbacks[id] = onCompleted
                    updateTask(id) { it.copy(hasUploadCheckpoint = true, totalBytes = prepared.size, stage = "") }
                    availability?.getOrThrow()
                    sendPendingUpload(prepared, transport)
                } else {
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
                            stage = if (availability?.getOrNull() == false)
                                bi("当前套件不支持续传", "The installed package does not support resume") else "",
                            transferredBytes = 0, rateBytesPerSec = null) }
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
                                    stage = if (done == uploadLength) bi("等待群晖确认", "Waiting for NAS confirmation") else it.stage) }
                            }
                        }
                    } }
                    if (storedName == null) {
                        updateTask(id) { it.copy(status = TransferStatus.CANCELLED, stage = bi("已跳过", "Skipped"), rateBytesPerSec = null) }
                    } else {
                        // The file is already stored. Dispatch visibility events before publishing
                        // COMPLETED, and never report a successful upload as failed due to a UI callback.
                        if (account != null) _confirmedUploads.emit(ConfirmedNasUpload(account, destFolderPath))
                        val uploadedNasPath = destFolderPath.trimEnd('/') + "/" + storedName
                        client.notifyLibraryFilesChanged(account, setOf(uploadedNasPath), restored = true)
                        try { onCompleted(storedName) } catch (_: Exception) { /* NAS result is authoritative */ }
                        updateTask(id) { task ->
                            task.copy(
                                status = TransferStatus.COMPLETED,
                                transferredBytes = task.totalBytes,
                                rateBytesPerSec = null,
                                stage = "",
                                savedLocation = uploadedNasPath,
                                canDeleteNasOutput = true,
                                nasOutputPaths = listOf(uploadedNasPath)
                            )
                        }
                    }
                }
            } catch (_: CancellationException) {
                if (pending != null) pausePendingUpload(id, null)
                else updateTask(id) {
                    it.copy(
                        status = if (it.hasUploadCheckpoint) TransferStatus.PAUSED else TransferStatus.CANCELLED,
                        rateBytesPerSec = null,
                        stage = ""
                    )
                }
            } catch (e: Exception) {
                if (pending != null) pausePendingUpload(id, e)
                else updateTask(id) {
                    it.copy(
                        status = TransferStatus.FAILED,
                        rateBytesPerSec = null,
                        stage = "",
                        errorMessage = e.message ?: bi("上传失败", "Upload failed")
                    )
                }
            } finally {
                stagedTemp?.let { runCatching { it.delete() } }
                uploadRunners.remove(id)
            }
        }
        enqueueUploadSlot(id)
        return id
    }

    private suspend fun sendPendingUpload(initial: PendingUpload, transport: DsmResumableUploads) {
        var pending = initial
        val id = pending.id
        // Keep the same NAS task and fully received chunks when the user approves another name.
        var storedName: String? = null
        var transientRetries = 0
        while (true) {
            try {
                uploadPaths.withPath(pending.account, "${pending.folder}/${pending.name}") {
                    check(pending.account == client.sessionManager.gatewayAccountScope())
                    if (!pending.remoteAttempted && pending.overwrite == null && client.isApiAvailable("SYNO.FileStation.CheckPermission")) {
                        try {
                            client.get("SYNO.FileStation.CheckPermission", 3, "write",
                                mapOf("path" to pending.folder, "filename" to pending.name, "create_only" to "true"))
                        } catch (e: DsmException) { if (e.code != 408) throw e }
                    }
                    if (!pending.remoteAttempted) {
                        pending = pending.copy(remoteAttempted = true)
                        uploads.save(pending)
                    }
                    var chunkStartOffset = pending.confirmed
                    var chunkStartMs = android.os.SystemClock.elapsedRealtime()
                    var confirmedRateBps: Double? = null
                    var lastUiUpdate = 0L
                    val flexible = runCatching { transport.capabilities()?.flexibleChunk == true }.getOrDefault(false)
                    transport.transfer(
                        pending.specification(),
                        { uploads.open(pending) },
                        onAcknowledged = { ack ->
                            if (ack != pending.confirmed) {
                                pending = pending.copy(confirmed = ack)
                                uploads.save(pending)
                            }
                            val now = android.os.SystemClock.elapsedRealtime()
                            if (ack > chunkStartOffset) {
                                val elapsed = (now - chunkStartMs).coerceAtLeast(1L)
                                val chunkRate = (ack - chunkStartOffset) * 1000.0 / elapsed.toDouble()
                                confirmedRateBps = confirmedRateBps?.let { it * 0.35 + chunkRate * 0.65 } ?: chunkRate
                                chunkStartOffset = ack
                                chunkStartMs = now
                            }
                            lastUiUpdate = now
                            val pausingStage = if (id in gracefulPauseUploadIds) {
                                bi("正在保存当前分片后暂停…", "Saving current chunk before pausing…")
                            } else ""
                            updateTask(id) {
                                it.copy(
                                    transferredBytes = ack,
                                    rateBytesPerSec = if (ack == pending.size) null else confirmedRateBps?.toLong()?.coerceAtLeast(1L) ?: it.rateBytesPerSec,
                                    stage = if (ack == pending.size) bi("等待群晖确认", "Waiting for NAS confirmation") else pausingStage
                                )
                            }
                        },
                        onSending = { sent ->
                            val now = android.os.SystemClock.elapsedRealtime()
                            if (lastUiUpdate == 0L || now - lastUiUpdate >= 150L) {
                                lastUiUpdate = now
                                val chunkElapsed = (now - chunkStartMs).coerceAtLeast(1L)
                                val sentInChunk = (sent - chunkStartOffset).coerceAtLeast(0L)
                                val ema = confirmedRateBps
                                val displayRate: Long?
                                val displayBytes: Long
                                if (ema != null) {
                                    val rawCumRate = sentInChunk * 1000.0 / chunkElapsed.toDouble()
                                    val effective = if (chunkElapsed > 1500L && rawCumRate < ema) rawCumRate else ema
                                    displayRate = effective.toLong().coerceAtLeast(1L)
                                    val paced = chunkStartOffset + ((effective * chunkElapsed.toDouble()) / 1000.0).toLong()
                                        .coerceAtMost(sentInChunk)
                                    displayBytes = paced.coerceIn(pending.confirmed, (pending.size - 1L).coerceAtLeast(pending.confirmed))
                                } else {
                                    displayRate = if (chunkElapsed >= 400L && sentInChunk > 0L) {
                                        (sentInChunk * 1000L / chunkElapsed).coerceAtLeast(1L)
                                    } else null
                                    displayBytes = sent.coerceIn(pending.confirmed, (pending.size - 1L).coerceAtLeast(pending.confirmed))
                                }
                                val pausingStage = if (id in gracefulPauseUploadIds) {
                                    bi("正在保存当前分片后暂停…", "Saving current chunk before pausing…")
                                } else ""
                                updateTask(id) { cur ->
                                    cur.copy(
                                        transferredBytes = maxOf(cur.transferredBytes, displayBytes),
                                        rateBytesPerSec = displayRate ?: cur.rateBytesPerSec,
                                        stage = pausingStage
                                    )
                                }
                            }
                        },
                        flexibleChunk = flexible,
                        shouldPauseAfterChunk = { id in gracefulPauseUploadIds }
                    )
                }
                storedName = pending.name
                break
            } catch (e: DsmException) {
                if (pending.overwrite == true || !e.isUploadNameConflict) throw e
                updateTask(id) { it.copy(rateBytesPerSec = null, stage = bi("等待处理同名文件", "Waiting for a filename decision")) }
                when (val choice = uploadNamePrompts.ask(pending.account, pending.folder, pending.name)) {
                    UploadNameChoice.Skip -> {
                        if (pending.remoteAttempted) transport.discard(id)
                        break
                    }
                    UploadNameChoice.Overwrite -> pending = pending.copy(overwrite = true)
                    is UploadNameChoice.Rename -> pending = pending.copy(name = choice.name, overwrite = null)
                }
                uploads.save(pending)
                updateTask(id) { it.copy(name = pending.name, savedLocation = "${pending.folder}/${pending.name}", stage = "") }
            } catch (e: IOException) {
                coroutineContext.ensureActive()
                if (id in gracefulPauseUploadIds) throw CancellationException("Paused during upload retry")
                if (!isRetryableUploadIoError(e) ||
                    pending.account != client.sessionManager.gatewayAccountScope() ||
                    transientRetries >= 3
                ) {
                    throw e
                }
                transientRetries++
                updateTask(id) {
                    it.copy(
                        rateBytesPerSec = null,
                        stage = bi("网络波动，正在自动续传…", "Network hiccup, auto-resuming…")
                    )
                }
                delay(1_000)
            }
        }
        withContext(NonCancellable) {
            gracefulPauseUploadIds.remove(id)
            uploads.remove(id)
            val completed = uploadCallbacks.remove(id)
            if (storedName != null) {
                _confirmedUploads.emit(ConfirmedNasUpload(pending.account, pending.folder))
                val uploadedNasPath = pending.folder.trimEnd('/') + "/" + storedName
                client.notifyLibraryFilesChanged(pending.account, setOf(uploadedNasPath), restored = true)
                try { completed?.invoke(storedName) } catch (_: Exception) { /* File already committed */ }
            }
            val uploadedNasPath = storedName?.let { pending.folder.trimEnd('/') + "/" + it }
            updateTask(id) { it.copy(
                status = if (storedName == null) TransferStatus.CANCELLED else TransferStatus.COMPLETED,
                stage = if (storedName == null) bi("已跳过", "Skipped") else "",
                transferredBytes = if (storedName == null) it.transferredBytes else pending.size,
                rateBytesPerSec = null,
                savedLocation = uploadedNasPath ?: it.savedLocation,
                canDeleteNasOutput = uploadedNasPath != null,
                nasOutputPaths = uploadedNasPath?.let(::listOf) ?: emptyList(),
                hasUploadCheckpoint = false
            ) }
        }
    }

    private fun pausePendingUpload(id: String, error: Exception?) {
        gracefulPauseUploadIds.remove(id)
        val confirmed = uploads.get(id)?.confirmed
        updateTask(id) {
            it.copy(
                status = TransferStatus.PAUSED,
                transferredBytes = confirmed ?: it.transferredBytes,
                rateBytesPerSec = null,
                stage = "",
                errorMessage = error?.message
            )
        }
    }

    @Synchronized
    fun resumeUpload(id: String) {
        val row = tasks.value.firstOrNull { it.id == id && it.status == TransferStatus.PAUSED && it.hasUploadCheckpoint } ?: return
        val pending = uploads.get(id) ?: return
        if (jobs.containsKey(id) || id in activeUploadIds || id in queuedUploadIds || pending.account != client.sessionManager.gatewayAccountScope()) return
        _tasks.update { list -> list.map { if (it.id == row.id) it.copy(status = TransferStatus.QUEUED, errorMessage = null, stage = "") else it } }
        uploadRunners[id] = {
            updateTask(id) { it.copy(status = TransferStatus.RUNNING) }
            try { sendPendingUpload(pending, DsmResumableUploads(client, pending.account)) }
            catch (_: CancellationException) { pausePendingUpload(id, null) }
            catch (e: Exception) { pausePendingUpload(id, e) }
            finally { uploadRunners.remove(id) }
        }
        enqueueUploadSlot(id)
    }

    private fun downloadRow(item: PendingDownload, status: TransferStatus): TransferTask = TransferTask(
        id = item.id,
        name = item.name,
        direction = TransferDirection.DOWNLOAD,
        source = item.operation,
        totalBytes = item.checkpoint.total ?: item.expected.coerceAtLeast(0L),
        transferredBytes = persistedDownloadBytes(downloads.part(item.id), item.checkpoint),
        rateBytesPerSec = null,
        status = status,
        savedLocation = formatDownloadDisplayPath(item.targetDisplayRoot, item.subfolder, item.name),
        hasDownloadCheckpoint = true
    )

    /** A queue is shown only after its NAS/account has authenticated. A fresh process never auto-runs it. */
    suspend fun restorePendingTransfers() = withContext(Dispatchers.IO) {
        val account = client.sessionManager.gatewayAccountScope() ?: return@withContext
        val restored = downloads.forAccount(account).map { pending ->
            pendingDownloadSpecs[pending.id] = pending
            downloadRow(pending, TransferStatus.PAUSED).copy(stage = pendingStage(pending))
        }
        val uploadRows = uploads.forAccount(account).map {
            TransferTask(it.id, it.name, TransferDirection.UPLOAD, it.size, it.confirmed, null, TransferStatus.PAUSED,
                "${it.folder}/${it.name}", source = it.operation, hasUploadCheckpoint = true)
        }
        if (account == client.sessionManager.gatewayAccountScope()) {
            _tasks.update { active -> active + (restored + uploadRows).filter { row -> active.none { it.id == row.id } } }
        }
    }

    private fun pendingStage(pending: PendingDownload): String {
        val part = downloads.part(pending.id)
        if (loadParallelChunkMap(part, pending.checkpoint) != null) return ""
        val stored = part.length()
        return if (!pending.readyToPublish && stored > 0 && resumableOffset(pending.checkpoint, stored) == 0L)
            bi("连接未确认原文件版本，下次从头下载", "Source version not verified; next attempt starts again")
        else ""
    }

    @Synchronized
    private fun startPendingDownloadJob(pending: PendingDownload) {
        val id = pending.id
        if (jobs.containsKey(id) || pending.account != client.sessionManager.gatewayAccountScope()) {
            releaseDownloadSlot(id)
            return
        }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            var entry = pending
            try {
                val part = downloads.part(id)
                val size = part.length()
                setTaskState(id) { it.copy(status = TransferStatus.RUNNING, stage = "", errorMessage = null) }
                val finalBytes = if (entry.readyToPublish && part.isFile && (entry.checkpoint.total == null || entry.checkpoint.total == size)) size else {
                    val offset = resumableOffset(entry.checkpoint, size)
                    val expectedTotal = entry.checkpoint.total ?: entry.expected
                    suspend fun fetchSingle(start: Long): Long {
                        check(entry.account == client.sessionManager.gatewayAccountScope())
                        return client.downloadResponse(entry.source, start, entry.checkpoint.validator) { response ->
                            receiveDownload(response, start, entry.checkpoint, part, { checkpoint ->
                                entry = entry.copy(checkpoint = checkpoint, readyToPublish = false)
                                downloads.save(entry)
                                setTaskState(id) {
                                    it.copy(
                                        totalBytes = checkpoint.total ?: it.totalBytes,
                                        transferredBytes = if (response.code == 206) start else 0L,
                                        stage = if (start > 0L && response.code == 200)
                                            bi("服务器未接受续传，正在从头下载", "The server declined the range; restarting the download")
                                        else ""
                                    )
                                }
                            }) { input, out, initial, expected ->
                                var lastBytes = initial
                                var tick = android.os.SystemClock.elapsedRealtime()
                                copyTransferBytes(input, out, initial, expected) { count ->
                                    val now = android.os.SystemClock.elapsedRealtime()
                                    if (now - tick >= 350) {
                                        val rate = (count - lastBytes) * 1000L / (now - tick)
                                        setTaskState(id) { it.copy(transferredBytes = count, rateBytesPerSec = rate) }
                                        tick = now
                                        lastBytes = count
                                    }
                                }
                            }
                        }
                    }
                    suspend fun fetchParallel(start: Long): Long {
                        var lastBytes = start
                        var tick = android.os.SystemClock.elapsedRealtime()
                        return executeParallelRangeDownload(
                            part = part,
                            startOffset = start,
                            previous = entry.checkpoint,
                            fetchRange = { rStart, rEnd, validator, read ->
                                check(entry.account == client.sessionManager.gatewayAccountScope())
                                client.downloadRangeResponse(entry.source, rStart, rEnd, validator, forceHttp1 = true, read = read)
                            },
                            saveCheckpoint = { checkpoint ->
                                entry = entry.copy(checkpoint = checkpoint, readyToPublish = false)
                                downloads.save(entry)
                                setTaskState(id) {
                                    it.copy(
                                        totalBytes = checkpoint.total ?: it.totalBytes,
                                        transferredBytes = maxOf(it.transferredBytes, start)
                                    )
                                }
                            },
                            copyFullStream = { input, out, initial, expected ->
                                lastBytes = initial
                                tick = android.os.SystemClock.elapsedRealtime()
                                copyTransferBytes(input, out, initial, expected) { count ->
                                    val now = android.os.SystemClock.elapsedRealtime()
                                    if (now - tick >= 350) {
                                        val rate = (count - lastBytes) * 1000L / (now - tick)
                                        setTaskState(id) { it.copy(transferredBytes = count, rateBytesPerSec = rate) }
                                        tick = now
                                        lastBytes = count
                                    }
                                }
                            },
                            onFallback200 = {
                                if (start > 0L) {
                                    setTaskState(id) {
                                        it.copy(
                                            transferredBytes = 0L,
                                            stage = bi("服务器未接受续传，正在从头下载", "The server declined the range; restarting the download")
                                        )
                                    }
                                }
                            },
                            onProgress = { downloaded, total ->
                                val now = android.os.SystemClock.elapsedRealtime()
                                if (now - tick >= 350) {
                                    val rate = ((downloaded - lastBytes).coerceAtLeast(0L)) * 1000L / (now - tick)
                                    setTaskState(id) {
                                        it.copy(
                                            totalBytes = total,
                                            transferredBytes = downloaded.coerceAtMost(total),
                                            rateBytesPerSec = rate
                                        )
                                    }
                                    tick = now
                                    lastBytes = downloaded
                                }
                            }
                        )
                    }
                    val hasMap = loadParallelChunkMap(part, entry.checkpoint) != null
                    val useParallel = hasMap || (isLoopbackTunnelUrl(client.activeBaseUrl()) &&
                        expectedTotal - offset >= PARALLEL_DOWNLOAD_THRESHOLD_BYTES)
                    val done = try {
                        if (useParallel) fetchParallel(offset) else fetchSingle(offset)
                    } catch (e: DsmDownloadHttpException) {
                        if (offset <= 0L || e.status != 416) throw e
                        deleteParallelChunkMap(part)
                        setTaskState(id) { it.copy(stage = bi("原断点已失效，正在从头下载", "The saved offset is stale; restarting the download")) }
                        if (isLoopbackTunnelUrl(client.activeBaseUrl()) && expectedTotal >= PARALLEL_DOWNLOAD_THRESHOLD_BYTES) {
                            fetchParallel(0L)
                        } else {
                            fetchSingle(0L)
                        }
                    }
                    entry = entry.copy(checkpoint = entry.checkpoint.copy(total = done), readyToPublish = true)
                    downloads.save(entry)
                    done
                }
                setTaskState(id) {
                    it.copy(
                        totalBytes = finalBytes,
                        transferredBytes = finalBytes,
                        rateBytesPerSec = null,
                        stage = bi("正在保存到手机", "Saving to phone")
                    )
                }
                var lastSaveTick = 0L
                val saved = saveDownload(
                    fileName = entry.name,
                    subfolder = entry.subfolder,
                    targetTreeUri = entry.targetTreeUri,
                    targetDisplayRoot = entry.targetDisplayRoot
                ) { out ->
                    part.inputStream().use { input ->
                        copyTransferBytes(input, out, 0L, finalBytes) { written ->
                            val now = android.os.SystemClock.elapsedRealtime()
                            if (now - lastSaveTick >= 250L && finalBytes > 0L) {
                                lastSaveTick = now
                                val pct = ((written * 100L) / finalBytes).toInt().coerceIn(0, 100)
                                setTaskState(id) { it.copy(stage = bi("正在保存到手机 ($pct%)", "Saving to phone ($pct%)")) }
                            }
                        }
                    }
                }
                withContext(NonCancellable) {
                    setTaskState(id) {
                        it.copy(
                            status = TransferStatus.COMPLETED,
                            stage = "",
                            errorMessage = null,
                            totalBytes = finalBytes,
                            transferredBytes = finalBytes,
                            rateBytesPerSec = null,
                            phoneOutput = saved,
                            savedLocation = saved.displayPath,
                            hasDownloadCheckpoint = false
                        )
                    }
                    pendingDownloadSpecs.remove(id)
                    runCatching { downloads.remove(id) }
                }
            } catch (e: Exception) {
                val cancelled = e is CancellationException || coroutineContext[Job]?.isCancelled == true
                val message = if (cancelled) null else (e.message ?: bi("保存失败", "Save failed"))
                val stored = persistedDownloadBytes(downloads.part(id), entry.checkpoint)
                val stage = if (cancelled) ""
                else if (entry.readyToPublish) bi("下载完成但写入手机失败，可点继续重试", "Downloaded, failed writing locally; tap Resume")
                else pendingStage(entry)
                setTaskState(id) {
                    it.copy(
                        status = TransferStatus.PAUSED,
                        transferredBytes = stored,
                        rateBytesPerSec = null,
                        stage = stage,
                        errorMessage = message
                    )
                }
            } finally {
                pendingDownloadSpecs.remove(id)
                downloads.get(id)?.let { pendingDownloadSpecs[id] = it }
                jobs.remove(id)
                releaseDownloadSlot(id)
            }
        }
        jobs[id] = job
        job.invokeOnCompletion {
            jobs.remove(id, job)
            if (job.isCancelled) {
                setTaskState(id) {
                    if (it.status == TransferStatus.RUNNING || it.status == TransferStatus.QUEUED) {
                        it.copy(status = TransferStatus.PAUSED, rateBytesPerSec = null, stage = "")
                    } else it
                }
            }
            releaseDownloadSlot(id)
        }
        job.start()
    }

    @Synchronized
    fun resumeDownload(id: String) {
        val row = tasks.value.firstOrNull { it.id == id && it.status == TransferStatus.PAUSED && it.hasDownloadCheckpoint } ?: return
        val pending = downloads.get(id) ?: return
        if (jobs.containsKey(id) || pending.account != client.sessionManager.gatewayAccountScope()) return
        pendingDownloadSpecs[id] = pending
        setTaskState(row.id) { it.copy(status = TransferStatus.QUEUED, errorMessage = null, stage = "") }
        enqueueDownloadSlot(id)
    }

    fun cancel(id: String) {
        val removedFromDownloadQueue: Boolean
        val removedFromUploadQueue: Boolean
        synchronized(this) {
            removedFromDownloadQueue = queuedDownloadIds.remove(id)
            removedFromUploadQueue = queuedUploadIds.remove(id)
            if (removedFromUploadQueue) uploadRunners.remove(id)
        }
        val job = jobs[id]
        if (job == null && (removedFromDownloadQueue || removedFromUploadQueue)) {
            setTaskState(id) {
                if (it.hasLocalCheckpoint) it.copy(status = TransferStatus.PAUSED, rateBytesPerSec = null, stage = "")
                else it.copy(status = TransferStatus.CANCELLED, rateBytesPerSec = null, stage = "")
            }
            if (removedFromDownloadQueue) pumpDownloadQueue()
            if (removedFromUploadQueue) pumpUploadQueue()
            return
        }
        val current = tasks.value.firstOrNull { it.id == id }
        if (job != null && current != null && current.isActive && current.direction == TransferDirection.UPLOAD && current.hasUploadCheckpoint) {
            if (gracefulPauseUploadIds.add(id)) {
                updateTask(id) {
                    if (it.isActive) it.copy(stage = bi("正在保存当前分片后暂停…", "Saving current chunk before pausing…")) else it
                }
                return
            }
            gracefulPauseUploadIds.remove(id)
        }
        job?.cancel()
        updateTask(id) {
            if (it.isActive && !it.hasLocalCheckpoint) it.copy(status = TransferStatus.CANCELLED, rateBytesPerSec = null, stage = "") else it
        }
    }

    fun pauseTasks(ids: Collection<String>) {
        val targetSet = ids.toSet()
        tasks.value.filter { it.id in targetSet && it.isActive && !it.isRemote }.forEach { cancel(it.id) }
    }

    fun resumeTasks(ids: Collection<String>) {
        val targetSet = ids.toSet()
        tasks.value
            .filter { it.id in targetSet && it.status == TransferStatus.PAUSED && it.hasLocalCheckpoint }
            .forEach { task ->
                if (task.hasUploadCheckpoint) resumeUpload(task.id)
                else if (task.hasDownloadCheckpoint) resumeDownload(task.id)
            }
    }

    suspend fun cancelTasks(ids: Collection<String>) {
        val targetSet = ids.toSet()
        val rows = tasks.value.filter { it.id in targetSet }
        for (row in rows) {
            if (row.isRemote) {
                if (row.isActive || row.status == TransferStatus.PAUSED) {
                    operations.controlRemote(row.id, if (row.canDiscardRemote) "discard" else "cancel")
                    if (row.canDiscardRemote) operations.removeRemoteTask(row.id)
                }
                continue
            }
            synchronized(this) {
                queuedDownloadIds.remove(row.id)
                activeDownloadIds.remove(row.id)
                queuedUploadIds.remove(row.id)
                activeUploadIds.remove(row.id)
            }
            pendingDownloadSpecs.remove(row.id)
            fallbackDownloadRunners.remove(row.id)
            uploadRunners.remove(row.id)
            val job = jobs.remove(row.id)
            gracefulPauseUploadIds.remove(row.id)
            job?.cancel()
            job?.join()
            withContext(Dispatchers.IO) {
                val upload = uploads.get(row.id)
                if (upload != null) {
                    if (upload.remoteAttempted) {
                        runCatching { DsmResumableUploads(client, upload.account).discard(row.id) }
                    }
                    runCatching { uploads.remove(row.id) }
                    uploadCallbacks.remove(row.id)
                }
                if (downloads.get(row.id) != null || downloads.part(row.id).exists()) {
                    runCatching { downloads.remove(row.id) }
                }
            }
            setTaskState(row.id) {
                it.copy(
                    status = TransferStatus.CANCELLED,
                    rateBytesPerSec = null,
                    stage = bi("已取消", "Cancelled"),
                    errorMessage = null,
                    hasDownloadCheckpoint = false,
                    hasUploadCheckpoint = false
                )
            }
        }
        pumpDownloadQueue()
        pumpUploadQueue()
    }

    suspend fun cancelAllActive(sources: Set<OperationSource>) {
        val ids = tasks.value
            .filter { it.source in sources && !it.status.isFinishedHistory }
            .map { it.id }
        cancelTasks(ids)
    }

    fun pauseAllActive(sources: Set<OperationSource>) {
        tasks.value
            .filter { it.source in sources && it.isActive && !it.isRemote }
            .forEach { cancel(it.id) }
    }

    fun resumeAllPaused(sources: Set<OperationSource>) {
        tasks.value
            .filter { it.source in sources && it.status == TransferStatus.PAUSED && it.hasLocalCheckpoint }
            .forEach { task ->
                if (task.hasUploadCheckpoint) resumeUpload(task.id)
                else if (task.hasDownloadCheckpoint) resumeDownload(task.id)
            }
    }

    suspend fun discardCheckpoint(id: String) {
        val row = synchronized(this) {
            val current = tasks.value.firstOrNull { it.id == id && it.status == TransferStatus.PAUSED && it.hasLocalCheckpoint }
                ?: return
            _tasks.update { list -> list.map { if (it.id == id) it.copy(status = TransferStatus.UNCONFIRMED,
                stage = bi("正在删除续传文件", "Removing the partial file")) else it } }
            current
        }
        try {
            jobs[id]?.join()
            withContext(Dispatchers.IO) {
                if (row.hasUploadCheckpoint) {
                    val upload = uploads.get(id)
                    if (upload != null) {
                        check(upload.account == client.sessionManager.gatewayAccountScope())
                        if (upload.remoteAttempted) DsmResumableUploads(client, upload.account).discard(id)
                        uploads.remove(id)
                    }
                    uploadCallbacks.remove(id)
                } else {
                    val pending = downloads.get(id)
                    if (pending != null) {
                        check(pending.account == client.sessionManager.gatewayAccountScope())
                        downloads.remove(id)
                    }
                }
                _tasks.update { list -> list.filterNot { it.id == row.id } }
            }
        } catch (e: Exception) {
            _tasks.update { list -> list.map { if (it.id == id) row else it } }
            throw e
        }
    }

    suspend fun discardDownload(id: String) = discardCheckpoint(id)

    suspend fun deleteInProgressTask(id: String, deleteLocalFiles: Boolean) {
        val row = tasks.value.firstOrNull { it.id == id }
        if (row?.isRemote == true) {
            if (row.isActive || row.status == TransferStatus.PAUSED) {
                operations.controlRemote(row.id, if (row.canDiscardRemote) "discard" else "cancel")
            }
            operations.removeRemoteTask(row.id)
            return
        }
        synchronized(this) {
            queuedDownloadIds.remove(id)
            activeDownloadIds.remove(id)
            queuedUploadIds.remove(id)
            activeUploadIds.remove(id)
        }
        gracefulPauseUploadIds.remove(id)
        pendingDownloadSpecs.remove(id)
        fallbackDownloadRunners.remove(id)
        uploadRunners.remove(id)
        val job = jobs.remove(id)
        job?.cancel()
        job?.join()
        withContext(Dispatchers.IO) {
            val upload = uploads.get(id)
            if (upload != null) {
                if (deleteLocalFiles && upload.remoteAttempted) {
                    runCatching { DsmResumableUploads(client, upload.account).discard(id) }
                }
                runCatching { uploads.remove(id) }
                uploadCallbacks.remove(id)
            }
            if (downloads.get(id) != null || downloads.part(id).exists()) {
                if (deleteLocalFiles) {
                    runCatching { downloads.remove(id) }
                } else {
                    runCatching { downloads.removeRecordOnly(id) }
                }
            }
        }
        _tasks.update { list -> list.filterNot { it.id == id } }
        remove(id)
        pumpDownloadQueue()
        pumpUploadQueue()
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
                    val deleted = when {
                        uri.authority == "media" -> appContext.contentResolver.delete(uri, null, null) == 1
                        DocumentsContract.isDocumentUri(appContext, uri) -> runCatching {
                            DocumentsContract.deleteDocument(appContext.contentResolver, uri)
                        }.getOrDefault(false)
                        else -> appContext.contentResolver.delete(uri, null, null) > 0
                    }
                    check(deleted) {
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

    suspend fun clearAll() {
        synchronized(this) {
            queuedDownloadIds.clear()
            activeDownloadIds.clear()
            queuedUploadIds.clear()
            activeUploadIds.clear()
        }
        pendingDownloadSpecs.clear()
        fallbackDownloadRunners.clear()
        uploadRunners.clear()
        val outstanding = jobs.values.toList()
        outstanding.forEach { it.cancel() }
        outstanding.forEach { it.join() }
        uploadCallbacks.clear()
        _tasks.value = emptyList()
    }

    private suspend fun performDownload(
        taskId: String,
        fileName: String,
        url: String,
        expectedSize: Long,
        subfolder: String,
        targetTreeUri: String? = null,
        targetDisplayRoot: String? = null
    ): PhoneDownloadOutput = saveDownload(
        fileName = fileName,
        subfolder = subfolder,
        targetTreeUri = targetTreeUri,
        targetDisplayRoot = targetDisplayRoot
    ) { out ->
        client.downloadToStream(url) { input, contentLen ->
            val total = if (contentLen > 0L) contentLen else expectedSize
            setTaskState(taskId) { it.copy(totalBytes = total.coerceAtLeast(it.totalBytes)) }
            copyTracked(taskId, input, out, total)
        }
    }

    private suspend fun saveDownload(
        fileName: String,
        subfolder: String,
        targetTreeUri: String? = null,
        targetDisplayRoot: String? = null,
        write: suspend (OutputStream) -> Unit
    ): PhoneDownloadOutput {
        if (!targetTreeUri.isNullOrBlank()) {
            return saveDownloadToSafTree(
                context = appContext,
                treeUri = Uri.parse(targetTreeUri),
                displayRoot = targetDisplayRoot,
                subfolder = subfolder,
                fileName = fileName,
                write = write
            )
        }
        val cleanName = sanitizeDownloadFileName(fileName)
        val subSegments = sanitizeRelativeSubfolder(subfolder).ifEmpty { listOf("SynoHub") }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = appContext.contentResolver
            val relativePath = (listOf(Environment.DIRECTORY_DOWNLOADS) + subSegments).joinToString("/")
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, cleanName)
                put(MediaStore.Downloads.MIME_TYPE, mimeTypeForDownloadName(cleanName))
                put(MediaStore.Downloads.RELATIVE_PATH, relativePath)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error(bi("无法创建下载目标文件", "Could not create the download file"))
            try {
                resolver.openOutputStream(uri, "w")?.use { out ->
                    write(out)
                    out.flush()
                } ?: error(bi("无法写入下载文件", "Could not write the downloaded file"))
                coroutineContext.ensureActive()
                withContext(NonCancellable) {
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                }
                val actual = resolver.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                } ?: cleanName
                return PhoneDownloadOutput(uri.toString(), "$relativePath/$actual")
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
        } else {
            @Suppress("DEPRECATION")
            val dir = subSegments.fold(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            ) { acc, segment -> File(acc, segment) }.apply { mkdirs() }
            val baseName = File(cleanName).nameWithoutExtension
            val ext = File(cleanName).extension.let { if (it.isEmpty()) "" else ".$it" }
            var outFile = File(dir, cleanName)
            var i = 1
            while (!outFile.createNewFile()) { outFile = File(dir, "$baseName (${i++})$ext") }
            try {
                outFile.outputStream().use { out ->
                    write(out)
                    out.flush()
                }
                coroutineContext.ensureActive()
                return PhoneDownloadOutput(outFile.absolutePath, outFile.absolutePath, outFile.length(), outFile.lastModified())
            } catch (e: Exception) {
                runCatching { outFile.delete() }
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

    private fun setTaskState(id: String, transform: (TransferTask) -> TransferTask) {
        _tasks.update { list ->
            list.map { if (it.id == id) transform(it) else it }
        }
    }
}
