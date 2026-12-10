package com.synohub.core.dsm

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

enum class OperationSource(val zh: String, val en: String) {
    FILES("文件", "Files"), PHOTOS("相册", "Photos"), CHAT("聊天", "Chat"), ARCHIVE("压缩", "Archive"), BT("BT 下载", "BT download"),
    CLOUD_GATEWAY("网盘互通", "Cloud drives"), CLOUD_UPLOAD("群晖 → 网盘", "NAS → cloud"), CLOUD_DOWNLOAD("网盘 → 群晖", "Cloud → NAS"), PHOTO_BACKUP("照片备份", "Photo backup")
}

/** One session-wide task ledger. Only the worker owning an operation can confirm its outcome. */
class OperationTaskCenter(
    private val loadDismissed: () -> Set<String> = { emptySet() },
    private val saveDismissed: (Set<String>) -> Unit = {}
) {
    // Keys include the NAS, DSM account and queue. No names or credentials are saved.
    private val dismissed by lazy { loadDismissed().toMutableSet() }

    companion object {
        fun onDevice(context: android.content.Context): OperationTaskCenter {
            val prefs by lazy { context.getSharedPreferences("transfer_history", android.content.Context.MODE_PRIVATE) }
            return OperationTaskCenter(
                { prefs.getStringSet("dismissed_remote_ids", emptySet()).orEmpty() },
                { ids -> prefs.edit().putStringSet("dismissed_remote_ids", ids).apply() }
            )
        }
    }
    internal val mutableTasks = MutableStateFlow<List<TransferTask>>(emptyList())
    val tasks = mutableTasks.asStateFlow()

    private val controls=java.util.concurrent.ConcurrentHashMap<String,suspend (String,String)->Unit>()
    fun bindRemoteControl(scope:String,callback:suspend (String,String)->Unit){controls[scope]=callback}
    fun removeRemoteControl(scope:String){controls.remove(scope)}
    suspend fun controlRemote(id:String,action:String){
        val callback=controls[id.substringBeforeLast(':')]?:error(bi("请先连接对应的 NAS", "Connect to the corresponding NAS first"))
        callback(id.substringAfterLast(':'),action)
    }

    fun begin(source: OperationSource, name: String, stage: String): String {
        val id = UUID.randomUUID().toString()
        val task = TransferTask(id, name, TransferDirection.OPERATION, 0, 0, null, TransferStatus.RUNNING, "",
            source = source, stage = stage)
        mutableTasks.update { listOf(task) + it }
        return id
    }

    fun report(id: String, stage: String, progress: Float? = null, doneBytes: Long? = null, totalBytes: Long? = null) =
        changeActive(id) { it.copy(stage = stage, reportedProgress = progress?.takeIf { p -> p in 0f..1f },
            transferredBytes = doneBytes?.coerceAtLeast(0L) ?: 0L, totalBytes = totalBytes?.coerceAtLeast(0L) ?: 0L, bytesKnown = doneBytes != null) }
    /** [remoteId] is stable and account-scoped. Reopening the app can restore the same server job. */
    @Synchronized
    fun upsertRemote(remoteId: String, source: OperationSource, name: String, stage: String, progress: Float?,
                     doneBytes: Long?, totalBytes: Long?, state: TransferStatus,
                     direction: TransferDirection = TransferDirection.OPERATION, rateBytesPerSec: Long? = null,
                     downloadBytesPerSec: Long? = null, uploadBytesPerSec: Long? = null, canDeleteNasOutput: Boolean = false,
                     nasOutputPaths: List<String> = emptyList(),
                     canResumeRemote: Boolean = false, canDiscardRemote: Boolean = false) {
        if (remoteId in dismissed) {
            if (state.isFinishedHistory || state == TransferStatus.UNCONFIRMED) return
            // An actual retry may reuse the server ID. Track this active run normally.
            dismissed.remove(remoteId)
            saveDismissed(dismissed.toSet())
        }
        val task = TransferTask(remoteId, name, direction, totalBytes?.coerceAtLeast(0L) ?: 0L,
            doneBytes?.coerceAtLeast(0L) ?: 0L, rateBytesPerSec, state, "", source = source, stage = stage,
            reportedProgress = progress?.takeIf { it in 0f..1f }, bytesKnown = doneBytes != null, isRemote = true,
            downloadBytesPerSec = downloadBytesPerSec, uploadBytesPerSec = uploadBytesPerSec, canDeleteNasOutput = canDeleteNasOutput,
            nasOutputPaths = nasOutputPaths,
            canResumeRemote = canResumeRemote, canDiscardRemote = canDiscardRemote)
        mutableTasks.update { list ->
            if (list.none { it.id == remoteId }) listOf(task) + list
            else list.map { if (it.id == remoteId) task else it }
        }
    }
    @Synchronized
    internal fun dismissFinished(matches: (TransferTask) -> Boolean) {
        val remoteIds = mutableTasks.value.filter { it.isRemote && it.status.isFinishedHistory && matches(it) }.map { it.id }
        if (remoteIds.isNotEmpty() && dismissed.addAll(remoteIds)) saveDismissed(dismissed.toSet())
        mutableTasks.update { rows -> rows.filterNot { it.status.isFinishedHistory && matches(it) } }
    }

    /** Called only after the worker returned its complete, authoritative account queue. */
    fun pruneRemoteQueue(scope: String, ids: Set<String>) {
        mutableTasks.update { tasks -> tasks.filterNot { it.id.substringBeforeLast(':', "") == scope && it.id.substringAfterLast(':') !in ids } }
    }

    fun removeRemoteTask(id: String) {
        mutableTasks.update { list -> list.filterNot { it.isRemote && it.id == id } }
    }
    fun complete(id: String, stage: String) = end(id, TransferStatus.COMPLETED, stage)
    fun fail(id: String, reason: String) = changeActive(id) { it.copy(status = TransferStatus.FAILED, errorMessage = reason) }
    fun handoff(id: String, stage: String) = end(id, TransferStatus.HANDED_OFF, stage)
    fun unconfirmed(id: String, stage: String) = end(id, TransferStatus.UNCONFIRMED, stage)
    fun cancelled(id: String, stage: String) = end(id, TransferStatus.CANCELLED, stage)

    private fun end(id: String, status: TransferStatus, stage: String) =
        changeActive(id) { it.copy(status = status, stage = stage) }
    private fun changeActive(id: String, apply: (TransferTask) -> TransferTask) =
        mutableTasks.update { list -> list.map { if (it.id == id && it.isActive) apply(it) else it } }
}
