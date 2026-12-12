package com.synohub.feature.downloads

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.synohub.core.dsm.AppLocale
import com.synohub.core.dsm.AppVisualState
import com.synohub.core.dsm.DsmFormatters
import com.synohub.core.dsm.NeonTokens
import com.synohub.core.dsm.OperationSource
import com.synohub.core.dsm.TransferDirection
import com.synohub.core.dsm.TransferManager
import com.synohub.core.dsm.TransferStatus
import com.synohub.core.dsm.TransferTask
import com.synohub.core.dsm.VisualStyle
import com.synohub.core.dsm.bi
import com.synohub.core.dsm.liveSpeedLabel
import com.synohub.core.player.GlassBarActionItem
import com.synohub.core.player.GlassFloatingActionBar
import com.synohub.core.player.GlassSelectionHeader
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal enum class TransferStatusTab {
    IN_PROGRESS,
    COMPLETED
}

internal fun filterAndSortTransferTasks(
    tasks: List<TransferTask>,
    tab: TransferStatusTab
): List<TransferTask> = when (tab) {
    TransferStatusTab.IN_PROGRESS -> tasks.filter { !it.status.isFinishedHistory }
    TransferStatusTab.COMPLETED -> tasks.filter { it.status.isFinishedHistory }
}

private val cloudSources = setOf(OperationSource.CLOUD_GATEWAY, OperationSource.CLOUD_UPLOAD, OperationSource.CLOUD_DOWNLOAD)
private val btSources = setOf(OperationSource.BT)
private val operationSources = setOf(OperationSource.ARCHIVE)

enum class TransferSection(val sources: Set<OperationSource>) {
    NAS(OperationSource.entries.toSet() - cloudSources - btSources - operationSources),
    CLOUD(cloudSources),
    BT(btSources),
    OPERATIONS(operationSources);

    companion object {
        fun forSource(source: OperationSource) = when (source) {
            in CLOUD.sources -> CLOUD
            in BT.sources -> BT
            in OPERATIONS.sources -> OPERATIONS
            else -> NAS
        }
    }
}

/**
 * Handles deleting NAS-side output files associated with a transfer task while honoring
 * SynoHub's Recycle Bin preference.
 */
data class NasOutputDeleteHandler(
    val recycleEnabled: Boolean,
    val deletePaths: suspend (paths: List<String>, useRecycle: Boolean) -> Unit,
    val onPermanentPathsRemoved: suspend (List<String>) -> Unit = {}
)

internal fun hasDeletableTransferOutput(row: TransferTask): Boolean =
    row.phoneOutput != null ||
        row.canDeleteNasOutput ||
        (!row.hasLocalCheckpoint && row.nasOutputPaths.isNotEmpty())

internal fun discardTransferCheckpoint(row: TransferTask): Boolean =
    row.hasLocalCheckpoint || (row.canDiscardRemote && row.status != TransferStatus.COMPLETED)

internal data class TransferRemovalDialogSpec(
    val hasInProgress: Boolean,
    val hasInProgressDownloads: Boolean,
    val hasInProgressUploads: Boolean,
    val hasDownloadPartials: Boolean,
    val isUploadOnlyInProgress: Boolean,
    val showDeleteCopiesCheckbox: Boolean,
    val title: String,
    val checkboxLabel: String?,
    val description: String,
    val confirmLabel: (deleteCopies: Boolean) -> String,
    val isPermanentNasDelete: (deleteCopies: Boolean) -> Boolean
)

internal fun buildTransferRemovalDialogSpec(
    removal: List<TransferTask>,
    recycleOn: Boolean
): TransferRemovalDialogSpec {
    val copies = removal.filter(::hasDeletableTransferOutput)
    val hasInProgress = removal.any { !it.status.isFinishedHistory }
    val hasInProgressDownloads = removal.any { !it.status.isFinishedHistory && it.direction == TransferDirection.DOWNLOAD }
    val hasInProgressUploads = removal.any { !it.status.isFinishedHistory && it.direction == TransferDirection.UPLOAD }
    val hasDownloadPartials = removal.any {
        !it.status.isFinishedHistory && (it.hasDownloadCheckpoint || it.direction == TransferDirection.DOWNLOAD)
    }
    val phone = copies.any { it.phoneOutput != null }
    val nas = copies.any { it.canDeleteNasOutput || (!it.hasLocalCheckpoint && it.nasOutputPaths.isNotEmpty()) }
    val hasCheckpoints = removal.any(::discardTransferCheckpoint)
    val isUploadOnlyInProgress = hasInProgressUploads && !hasInProgressDownloads && copies.isEmpty()
    val showDeleteCopiesCheckbox = !isUploadOnlyInProgress && (copies.isNotEmpty() || hasDownloadPartials)
    val where = if (phone && nas) bi("手机及 NAS", "phone and NAS") else if (phone) bi("手机", "phone") else "NAS"

    val title = when {
        isUploadOnlyInProgress -> bi("删除进行中上传任务", "Delete active uploads")
        hasInProgress -> bi("删除进行中任务", "Delete active tasks")
        hasCheckpoints && copies.isEmpty() -> bi("删除续传任务", "Remove resumable task")
        else -> bi("移除传输记录", "Remove transfer history")
    }
    val checkboxLabel = if (!showDeleteCopiesCheckbox) null else when {
        copies.isNotEmpty() && hasDownloadPartials && hasInProgressUploads -> bi(
            "同时删除已下载的本地文件及下载缓存（仅限下载任务，不删手机原文件）",
            "Also delete downloaded local files & partial data (downloads only)"
        )
        copies.isNotEmpty() && hasDownloadPartials -> bi(
            "同时删除已下载的本地文件及断点缓存",
            "Also delete downloaded local files and partial data"
        )
        hasDownloadPartials && hasInProgressUploads -> bi(
            "同时删除已下载的本地文件／下载缓存（不删手机原文件）",
            "Also delete downloaded local / partial files (uploads untouched)"
        )
        hasDownloadPartials -> bi(
            "同时删除已下载的本地文件／断点缓存",
            "Also delete already-downloaded local / partial files"
        )
        nas && !phone && recycleOn -> bi(
            "同时删除 NAS 上的已传输文件（移入回收站）",
            "Also move transferred NAS files to Recycle Bin"
        )
        nas && !phone && !recycleOn -> bi(
            "同时永久删除 NAS 上的已传输文件",
            "Also permanently delete transferred NAS files"
        )
        else -> bi("同时删除 $where 上的对应文件", "Also delete transferred files on $where")
    }
    val description = when {
        isUploadOnlyInProgress -> bi(
            "将停止选中的上传任务并清理 NAS 未完成的上传残片，不会删除手机原文件。",
            "Stops selected uploads and cleans up incomplete NAS fragments. Original files on your phone are untouched."
        )
        hasInProgress -> bi(
            "将停止选中的进行中任务并从列表中移除；若勾选，则一并清理已下载或暂存的本地文件。",
            "Stops selected tasks and removes them; check above to also delete downloaded/partial files."
        )
        hasCheckpoints && copies.isNotEmpty() -> bi(
            "未完成的断点续传残片会随任务清理（不进回收站）。不勾选则保留已写入完整文件。",
            "Incomplete resume fragments are cleaned up with the task (not sent to Recycle Bin). Leave unchecked to keep finished files."
        )
        hasCheckpoints -> bi(
            "将清理本地或 NAS 断点续传残片（不进回收站），不会删除手机或网盘原文件。",
            "Cleans up incomplete resume fragments (not sent to Recycle Bin). Original source files are untouched."
        )
        else -> bi(
            "不勾选仅清除列表记录，保留手机和 NAS 上的文件。",
            "Leave unchecked to clear history only and keep all files on phone and NAS."
        )
    }
    val confirmLabel: (Boolean) -> String = { deleteCopies ->
        when {
            isUploadOnlyInProgress -> bi("确认删除", "Delete")
            hasInProgress && deleteCopies -> bi("删除任务及本地文件", "Delete tasks & files")
            hasInProgress -> bi("仅删除任务", "Delete tasks only")
            !deleteCopies && hasCheckpoints && copies.isEmpty() -> bi("删除任务及残片", "Delete task & partials")
            !deleteCopies -> bi("仅清除记录", "Clear history only")
            nas && !phone && recycleOn -> bi("清除并移入回收站", "Remove & recycle")
            nas && !phone -> bi("清除并永久删除", "Remove & delete permanently")
            else -> bi("移除并删除文件", "Remove & delete files")
        }
    }
    return TransferRemovalDialogSpec(
        hasInProgress = hasInProgress,
        hasInProgressDownloads = hasInProgressDownloads,
        hasInProgressUploads = hasInProgressUploads,
        hasDownloadPartials = hasDownloadPartials,
        isUploadOnlyInProgress = isUploadOnlyInProgress,
        showDeleteCopiesCheckbox = showDeleteCopiesCheckbox,
        title = title,
        checkboxLabel = checkboxLabel,
        description = description,
        confirmLabel = confirmLabel,
        isPermanentNasDelete = { deleteCopies -> deleteCopies && nas && !recycleOn }
    )
}

internal interface TransferRemovalOps {
    suspend fun discardCheckpoint(id: String)
    suspend fun controlRemote(id: String, action: String)
    fun removeRemoteTask(id: String)
    suspend fun removeWithDownloadedCopy(task: TransferTask)
    fun remove(id: String)
}

internal suspend fun deleteNasOutputForRow(
    row: TransferTask,
    ops: TransferRemovalOps,
    nasOutputDeleter: NasOutputDeleteHandler?
) {
    val recycle = nasOutputDeleter?.recycleEnabled == true
    if (recycle) {
        check(row.nasOutputPaths.isNotEmpty()) {
            bi(
                "当前已开启回收站，但该历史任务未记录 NAS 路径，暂不支持安全移入回收站。请到文件页手动删除。",
                "Recycle Bin is enabled, but this older task has no recorded NAS path. Delete the file manually in Files."
            )
        }
        nasOutputDeleter!!.deletePaths(row.nasOutputPaths, true)
    } else if (row.isRemote && row.canDeleteNasOutput) {
        ops.controlRemote(row.id, "delete_output")
        if (row.nasOutputPaths.isNotEmpty()) {
            nasOutputDeleter?.onPermanentPathsRemoved?.invoke(row.nasOutputPaths)
        }
    } else if (row.nasOutputPaths.isNotEmpty()) {
        checkNotNull(nasOutputDeleter) {
            bi("请先连接对应的 NAS 再删除文件。", "Connect to the corresponding NAS before deleting files.")
        }
        nasOutputDeleter.deletePaths(row.nasOutputPaths, false)
    } else if (row.canDeleteNasOutput) {
        ops.removeWithDownloadedCopy(row)
    }
}

internal suspend fun executeTransferRowRemoval(
    row: TransferTask,
    deleteOutput: Boolean,
    ops: TransferRemovalOps,
    nasOutputDeleter: NasOutputDeleteHandler?
) {
    if (row.hasLocalCheckpoint) {
        ops.discardCheckpoint(row.id)
        return
    }
    if (row.canDiscardRemote && row.status != TransferStatus.COMPLETED) {
        if (deleteOutput && (row.canDeleteNasOutput || row.nasOutputPaths.isNotEmpty())) {
            deleteNasOutputForRow(row, ops, nasOutputDeleter)
        }
        ops.controlRemote(row.id, "discard")
        ops.removeRemoteTask(row.id)
        return
    }
    if (deleteOutput) {
        when {
            row.phoneOutput != null -> ops.removeWithDownloadedCopy(row)
            (row.source in cloudSources && row.direction == TransferDirection.DOWNLOAD && (row.canDeleteNasOutput || row.nasOutputPaths.isNotEmpty())) -> {
                deleteNasOutputForRow(row, ops, nasOutputDeleter)
                if (row.canDiscardRemote) {
                    runCatching { ops.controlRemote(row.id, "discard") }
                }
                ops.remove(row.id)
            }
            !row.isRemote && row.direction == TransferDirection.UPLOAD && row.nasOutputPaths.isNotEmpty() -> {
                deleteNasOutputForRow(row, ops, nasOutputDeleter)
                ops.remove(row.id)
            }
            row.canDeleteNasOutput -> ops.removeWithDownloadedCopy(row)
            else -> ops.remove(row.id)
        }
    } else {
        ops.remove(row.id)
    }
}

internal suspend fun executeTransferRowRemoval(
    row: TransferTask,
    deleteOutput: Boolean,
    transferManager: TransferManager,
    nasOutputDeleter: NasOutputDeleteHandler?
) {
    val ops = object : TransferRemovalOps {
        override suspend fun discardCheckpoint(id: String) = transferManager.discardCheckpoint(id)
        override suspend fun controlRemote(id: String, action: String) = transferManager.operations.controlRemote(id, action)
        override fun removeRemoteTask(id: String) = transferManager.operations.removeRemoteTask(id)
        override suspend fun removeWithDownloadedCopy(task: TransferTask) = transferManager.removeWithDownloadedCopy(task)
        override fun remove(id: String) = transferManager.remove(id)
    }
    executeTransferRowRemoval(row, deleteOutput, ops, nasOutputDeleter)
}

@Composable
fun TransfersScreen(
    transferManager: TransferManager,
    section: TransferSection,
    onSectionChange: (TransferSection) -> Unit,
    modifier: Modifier = Modifier,
    nasOutputDeleter: NasOutputDeleteHandler? = null
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var controlError by remember { mutableStateOf("") }
    var removal by remember { mutableStateOf<List<TransferTask>>(emptyList()) }
    var deleteCopies by remember(removal) { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var statusTab by rememberSaveable { mutableStateOf(TransferStatusTab.IN_PROGRESS) }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(emptySet<String>()) }
    var showConcurrencyDialog by remember { mutableStateOf(false) }
    var confirmCancelTargets by remember { mutableStateOf<List<TransferTask>>(emptyList()) }
    var cancelling by remember { mutableStateOf(false) }

    val all by transferManager.tasks.collectAsStateWithLifecycle()
    val maxConcurrent by transferManager.maxConcurrentDownloads.collectAsStateWithLifecycle()
    val defaultDownloadLoc by transferManager.defaultDownloadLocation.collectAsStateWithLifecycle()
    val sectionTasks = remember(all, section) { all.filter { it.source in section.sources } }
    val inProgressTasks = remember(sectionTasks) {
        filterAndSortTransferTasks(sectionTasks, TransferStatusTab.IN_PROGRESS)
    }
    val completedTasks = remember(sectionTasks) {
        filterAndSortTransferTasks(sectionTasks, TransferStatusTab.COMPLETED)
    }
    val visibleTasks = if (statusTab == TransferStatusTab.IN_PROGRESS) inProgressTasks else completedTasks
    val inSelection = selectionMode || selectedIds.isNotEmpty()

    val defaultDirLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            transferManager.setDefaultDownloadTree(treeUri)
        }
    }

    LaunchedEffect(section, statusTab) {
        selectionMode = false
        selectedIds = emptySet()
    }
    LaunchedEffect(visibleTasks) {
        if (selectedIds.isNotEmpty()) {
            val validIds = visibleTasks.mapTo(mutableSetOf()) { it.id }
            val pruned = selectedIds.intersect(validIds)
            if (pruned != selectedIds) selectedIds = pruned
        }
    }
    BackHandler(enabled = inSelection) {
        selectionMode = false
        selectedIds = emptySet()
    }

    val nasScroll = rememberLazyListState()
    val cloudScroll = rememberLazyListState()
    val btScroll = rememberLazyListState()
    val opsScroll = rememberLazyListState()
    val nasGridScroll = rememberLazyGridState()
    val cloudGridScroll = rememberLazyGridState()
    val btGridScroll = rememberLazyGridState()
    val opsGridScroll = rememberLazyGridState()
    val isEnglish by AppLocale.isEnglishFlow.collectAsStateWithLifecycle()
    val visualStyle by AppVisualState.style.collectAsStateWithLifecycle()
    val isDark = MaterialTheme.colorScheme.background.red < 0.2f
    val isNeon = visualStyle.isNeon
    val isLightGlass = visualStyle == VisualStyle.GLASS && !isDark
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val listBottomPadding = (if (inSelection || visualStyle.usesFloatingDock) 104.dp else 16.dp) + navBottom
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val isWideHeader = screenWidthDp >= 600
    val useTwoColumns = screenWidthDp >= 680
    val haptic = LocalHapticFeedback.current
    val transferHaze = remember { HazeState() }
    val activeCounts = remember(all) {
        TransferSection.entries.associateWith { sec -> all.count { it.source in sec.sources && !it.status.isFinishedHistory } }
    }

    if (controlError.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { controlError = "" },
            shape = RoundedCornerShape(24.dp),
            containerColor = if (isLightGlass) Color.White else MaterialTheme.colorScheme.surface,
            text = { Text(controlError) },
            confirmButton = { TextButton({ controlError = "" }) { Text(bi("关闭", "Close")) } }
        )
    }
    fun discardCheckpoint(row: TransferTask) = discardTransferCheckpoint(row)
    fun hasDeletableOutput(row: TransferTask): Boolean = hasDeletableTransferOutput(row)
    fun requestRemove(rows: List<TransferTask>) {
        if (rows.any { !it.status.isFinishedHistory || hasDeletableOutput(it) || discardCheckpoint(it) }) {
            removal = rows
        } else {
            rows.forEach { transferManager.remove(it.id) }
        }
    }
    fun toggleSelection(id: String) {
        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
    }
    fun selectByDrag(touchedIds: Set<String>) {
        selectionMode = true
        val added = touchedIds - selectedIds
        if (added.isNotEmpty()) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            selectedIds = selectedIds + added
        }
    }

    if (showConcurrencyDialog) {
        val options = listOf(1, 2, 3, 4, 5, 6, 8)
        AlertDialog(
            onDismissRequest = { showConcurrencyDialog = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = if (isLightGlass) Color.White else MaterialTheme.colorScheme.surface,
            title = { Text(bi("传输与队列设置", "Transfer & Queue Settings"), fontWeight = FontWeight.SemiBold) },
            text = {
                @OptIn(ExperimentalLayoutApi::class)
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            bi("最大同时传输任务数", "Max concurrent transfers"),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            bi("上传与下载各自最多同时运行选定数量的任务，超出部分会自动排队等待，完成后顺位补上。", "Both uploads and downloads run up to this many concurrent tasks; extra tasks queue cleanly and start as slots free up."),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            options.forEach { n ->
                                FilterChip(
                                    selected = maxConcurrent == n,
                                    onClick = { transferManager.setMaxConcurrentDownloads(n) },
                                    label = { Text("$n", fontWeight = FontWeight.SemiBold) }
                                )
                            }
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            bi("默认下载位置", "Default download folder"),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Outlined.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                Text(
                                    text = defaultDownloadLoc.displayName ?: "Downloads/SynoHub",
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { defaultDirLauncher.launch(null) },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(bi("选择目录", "Choose folder"), maxLines = 1)
                            }
                            if (defaultDownloadLoc.treeUri != null) {
                                TextButton(
                                    onClick = { transferManager.setDefaultDownloadTree(null) },
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text(bi("恢复默认", "Reset"), maxLines = 1)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showConcurrencyDialog = false }) { Text(bi("完成", "Done")) }
            }
        )
    }

    if (confirmCancelTargets.isNotEmpty()) {
        val cancelRows = confirmCancelTargets
        AlertDialog(
            onDismissRequest = { if (!cancelling) confirmCancelTargets = emptyList() },
            shape = RoundedCornerShape(24.dp),
            containerColor = if (isLightGlass) Color.White else MaterialTheme.colorScheme.surface,
            title = {
                Text(
                    if (cancelRows.size == 1) bi("取消此任务？", "Cancel this task?")
                    else bi("取消所选 ${cancelRows.size} 项任务？", "Cancel ${cancelRows.size} tasks?"),
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Text(
                    bi(
                        "将停止正在进行或等待中的传输，清理未完成的续传残片，并把记录移至「已完成」。",
                        "Stops active or queued transfers, cleans incomplete fragments, and moves records to Completed."
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            dismissButton = {
                TextButton(onClick = { confirmCancelTargets = emptyList() }, enabled = !cancelling) {
                    Text(bi("返回", "Back"))
                }
            },
            confirmButton = {
                Button(
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    enabled = !cancelling,
                    onClick = {
                        cancelling = true
                        scope.launch {
                            try {
                                transferManager.cancelTasks(cancelRows.map { it.id })
                                selectionMode = false
                                selectedIds = emptySet()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                controlError = e.localizedMessage ?: bi("取消任务失败", "Failed to cancel tasks")
                            } finally {
                                cancelling = false
                                confirmCancelTargets = emptyList()
                            }
                        }
                    }
                ) {
                    Text(bi("确认取消", "Confirm cancel"))
                }
            }
        )
    }
    if (removal.isNotEmpty()) {
        val copies = removal.filter(::hasDeletableOutput)
        val phone = copies.any { it.phoneOutput != null }
        val nas = copies.any { it.canDeleteNasOutput || (!it.hasLocalCheckpoint && it.nasOutputPaths.isNotEmpty()) }
        val recycleOn = nasOutputDeleter?.recycleEnabled == true
        val spec = buildTransferRemovalDialogSpec(removal, recycleOn)
        val dialogHairline = if (isLightGlass) Color(0xFFE5E7EB) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
        val isPermanentNasDelete = spec.isPermanentNasDelete(deleteCopies)
        AlertDialog(
            onDismissRequest = { if (!removing) removal = emptyList() },
            shape = RoundedCornerShape(24.dp),
            containerColor = if (isLightGlass) Color.White else MaterialTheme.colorScheme.surface,
            title = {
                Text(spec.title, fontWeight = FontWeight.SemiBold)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        if (removal.size == 1) removal.first().name else bi("已选 ${removal.size} 条记录", "Selected ${removal.size} records"),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    if (spec.showDeleteCopiesCheckbox) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, dialogHairline),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(enabled = !removing) { deleteCopies = !deleteCopies }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = deleteCopies,
                                    onCheckedChange = { deleteCopies = it },
                                    enabled = !removing
                                )
                                Text(
                                    spec.checkboxLabel.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                        if (nas && deleteCopies && !phone) {
                            Text(
                                if (recycleOn) {
                                    bi("已开启回收站：将移入 SynoHub 回收站，可随时恢复。", "Recycle Bin is on: files will be moved to Recycle Bin and can be restored.")
                                } else {
                                    bi("注意：当前未开启回收站，所选 NAS 文件将永久删除且无法恢复。", "Warning: Recycle Bin is off. Selected NAS files will be permanently deleted.")
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = if (recycleOn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                            )
                        } else if (nas && deleteCopies && phone) {
                            Text(
                                if (recycleOn) {
                                    bi("已开启回收站：NAS 文件将移入 SynoHub 回收站，可随时恢复。", "Recycle Bin is on: NAS files will be moved to Recycle Bin.")
                                } else {
                                    bi("注意：当前未开启回收站，所选 NAS 文件将永久删除且无法恢复。", "Warning: Recycle Bin is off. Selected NAS files will be permanently deleted.")
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = if (recycleOn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    Text(
                        spec.description,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            dismissButton = { TextButton(onClick = { removal = emptyList() }, enabled = !removing) { Text(bi("取消", "Cancel")) } },
            confirmButton = {
                Button(
                    shape = RoundedCornerShape(999.dp),
                    colors = if (isPermanentNasDelete) {
                        ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        )
                    } else {
                        ButtonDefaults.buttonColors()
                    },
                    onClick = {
                        val selected = removal
                        val shouldDelete = deleteCopies
                        removing = true
                        scope.launch {
                            try {
                                for (row in selected) {
                                    if (!row.status.isFinishedHistory) {
                                        val deleteArtifacts = if (row.direction == TransferDirection.UPLOAD) true else shouldDelete
                                        transferManager.deleteInProgressTask(row.id, deleteArtifacts)
                                    } else {
                                        executeTransferRowRemoval(row, shouldDelete, transferManager, nasOutputDeleter)
                                    }
                                }
                                selectionMode = false
                                selectedIds = emptySet()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                controlError = e.localizedMessage ?: bi("文件未删除", "File not deleted")
                            } finally {
                                removing = false
                                removal = emptyList()
                            }
                        }
                    },
                    enabled = !removing
                ) {
                    Text(spec.confirmLabel(deleteCopies))
                }
            }
        )
    }

    val hasFinished = completedTasks.isNotEmpty()
    val hasPausable = inProgressTasks.any { it.isActive && !it.isRemote }
    val hasResumable = inProgressTasks.any { it.status == TransferStatus.PAUSED && it.hasLocalCheckpoint }
    val hasCancellable = inProgressTasks.isNotEmpty()
    val selectedRows = remember(visibleTasks, selectedIds) { visibleTasks.filter { it.id in selectedIds } }

    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (inSelection) {
                Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                    GlassSelectionHeader(
                        selectedCount = selectedIds.size,
                        closeDescription = bi("退出多选", "Exit selection"),
                        onClose = {
                            selectionMode = false
                            selectedIds = emptySet()
                        }
                    ) {
                        val allSelected = visibleTasks.isNotEmpty() && selectedIds.size == visibleTasks.size
                        TextButton(
                            onClick = {
                                selectedIds = if (allSelected) emptySet() else visibleTasks.map { it.id }.toSet()
                            }
                        ) {
                            Icon(Icons.Outlined.SelectAll, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (allSelected) bi("取消全选", "Clear all") else bi("全选", "Select all"), maxLines = 1, softWrap = false)
                        }
                    }
                }
            } else {
                if (isWideHeader) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            TransferSectionPillBar(
                                section = section,
                                activeCounts = activeCounts,
                                onSectionChange = onSectionChange,
                                fillWidth = false
                            )
                            Spacer(Modifier.weight(1f))
                            Surface(
                                onClick = { showConcurrencyDialog = true },
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = if (isNeon) BorderStroke(0.75.dp, Color(if (isDark) NeonTokens.FILAMENT_ORANGE else NeonTokens.LIGHT_FILAMENT_ORANGE).copy(alpha = 0.25f)) else null
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(Icons.Outlined.Tune, contentDescription = null, modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.primary)
                                    Text(bi("并发 $maxConcurrent", "Max $maxConcurrent"), style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                                }
                            }
                        }
                        TransferStatusTabBar(
                            selectedTab = statusTab,
                            inProgressCount = inProgressTasks.size,
                            completedCount = completedTasks.size,
                            onTabChange = { statusTab = it }
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            bi("传输中心", "Transfer center"),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        Surface(
                            onClick = { showConcurrencyDialog = true },
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = if (isNeon) BorderStroke(0.75.dp, Color(if (isDark) NeonTokens.FILAMENT_ORANGE else NeonTokens.LIGHT_FILAMENT_ORANGE).copy(alpha = 0.25f)) else null
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(Icons.Outlined.Tune, contentDescription = null, modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.primary)
                                Text(bi("并发 $maxConcurrent", "Max $maxConcurrent"), style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                            }
                        }
                    }
                    TransferSectionPillBar(
                        section = section,
                        activeCounts = activeCounts,
                        onSectionChange = onSectionChange,
                        fillWidth = true,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 6.dp)
                    )
                    TransferStatusTabBar(
                        selectedTab = statusTab,
                        inProgressCount = inProgressTasks.size,
                        completedCount = completedTasks.size,
                        onTabChange = { statusTab = it },
                        fillWidth = true,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp)
                    )
                }

                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    if (statusTab == TransferStatusTab.IN_PROGRESS) {
                        if (hasPausable) {
                            TextButton(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    transferManager.pauseAllActive(section.sources)
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                            ) {
                                Icon(Icons.Outlined.Pause, null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(bi("全部暂停", "Pause all"), style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                            }
                        }
                        if (hasResumable) {
                            TextButton(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    transferManager.resumeAllPaused(section.sources)
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                            ) {
                                Icon(Icons.Outlined.PlayArrow, null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(bi("全部继续", "Resume all"), style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                            }
                        }
                        if (hasCancellable) {
                            TextButton(
                                onClick = { requestRemove(inProgressTasks) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                            ) {
                                Icon(Icons.Outlined.DeleteOutline, null, modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.error)
                                Spacer(Modifier.width(4.dp))
                                Text(bi("全部删除", "Delete all"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error, maxLines = 1, softWrap = false)
                            }
                        }
                    } else if (hasFinished) {
                        TextButton(
                            onClick = { requestRemove(completedTasks) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                        ) {
                            Text(bi("清理记录", "Clear history"), style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                        }
                    }
                    if (visibleTasks.isNotEmpty()) {
                        TextButton(
                            onClick = { selectionMode = true },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                        ) {
                            Icon(Icons.Outlined.SelectAll, null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(bi("多选", "Select"), style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }

            if (visibleTasks.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            Icons.Outlined.SwapVert,
                            contentDescription = null,
                            modifier = Modifier.size(44.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                        )
                        Text(
                            if (statusTab == TransferStatusTab.IN_PROGRESS) bi("暂无进行中任务", "No active tasks")
                            else bi("暂无已完成记录", "No completed history"),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            when {
                                statusTab == TransferStatusTab.COMPLETED -> bi(
                                    "已完成、失败或已取消的任务会自动归档到这里。",
                                    "Completed, failed, or cancelled transfers move here automatically."
                                )
                                section == TransferSection.NAS -> bi(
                                    "文件上传、下载、整文件夹下载等 NAS 任务会显示在这里。",
                                    "NAS uploads, downloads, and folder transfers appear here."
                                )
                                section == TransferSection.CLOUD -> bi("网盘与 NAS 之间的传输会显示在这里。", "Transfers between cloud drives and NAS appear here.")
                                section == TransferSection.OPERATIONS -> bi("在群晖后台执行的压缩任务会显示在这里，不会混入上传/下载列表。", "NAS background archive tasks appear here, separate from uploads and downloads.")
                                else -> bi("BT 磁力与种子下载任务会显示在这里。", "BT magnet and torrent downloads appear here.")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else if (useTwoColumns) {
                val gridState = when (section) {
                    TransferSection.NAS -> nasGridScroll
                    TransferSection.CLOUD -> cloudGridScroll
                    TransferSection.BT -> btGridScroll
                    TransferSection.OPERATIONS -> opsGridScroll
                }
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    modifier = Modifier
                        .fillMaxSize()
                        .haze(state = transferHaze)
                        .dragTransferSelection(gridState, section to statusTab, ::selectByDrag),
                    state = gridState,
                    contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = listBottomPadding),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(visibleTasks, key = { it.id }) { task ->
                        val isSelected = task.id in selectedIds
                        Box(
                            Modifier.animateItem(
                                fadeInSpec = tween(180),
                                placementSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
                                fadeOutSpec = tween(150)
                            )
                        ) {
                            TransferTaskCard(
                                task = task,
                                inSelectionMode = inSelection,
                                isSelected = isSelected,
                                onToggleSelect = { toggleSelection(task.id) },
                                onEnterSelection = { selectByDrag(setOf(task.id)) },
                                onCancel = {
                                    if (task.hasLocalCheckpoint || task.status == TransferStatus.QUEUED) {
                                        transferManager.cancel(task.id)
                                    } else {
                                        confirmCancelTargets = listOf(task)
                                    }
                                },
                                onResume = { if (task.hasUploadCheckpoint) transferManager.resumeUpload(task.id) else transferManager.resumeDownload(task.id) },
                                onRemote = { action ->
                                    scope.launch {
                                        try {
                                            transferManager.operations.controlRemote(task.id, action)
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (e: Exception) {
                                            controlError = e.message.orEmpty()
                                        }
                                    }
                                },
                                onRemove = { requestRemove(listOf(task)) }
                            )
                        }
                    }
                }
            } else {
                val listState = when (section) {
                    TransferSection.NAS -> nasScroll
                    TransferSection.CLOUD -> cloudScroll
                    TransferSection.BT -> btScroll
                    TransferSection.OPERATIONS -> opsScroll
                }
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .haze(state = transferHaze)
                        .dragTransferSelection(listState, section to statusTab, ::selectByDrag),
                    state = listState,
                    contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = listBottomPadding),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(visibleTasks, key = { it.id }) { task ->
                        val isSelected = task.id in selectedIds
                        Box(
                            Modifier.animateItem(
                                fadeInSpec = tween(180),
                                placementSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
                                fadeOutSpec = tween(150)
                            )
                        ) {
                            TransferTaskCard(
                                task = task,
                                inSelectionMode = inSelection,
                                isSelected = isSelected,
                                onToggleSelect = { toggleSelection(task.id) },
                                onEnterSelection = { selectByDrag(setOf(task.id)) },
                                onCancel = {
                                    if (task.hasLocalCheckpoint || task.status == TransferStatus.QUEUED) {
                                        transferManager.cancel(task.id)
                                    } else {
                                        confirmCancelTargets = listOf(task)
                                    }
                                },
                                onResume = { if (task.hasUploadCheckpoint) transferManager.resumeUpload(task.id) else transferManager.resumeDownload(task.id) },
                                onRemote = { action ->
                                    scope.launch {
                                        try {
                                            transferManager.operations.controlRemote(task.id, action)
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (e: Exception) {
                                            controlError = e.message.orEmpty()
                                        }
                                    }
                                },
                                onRemove = { requestRemove(listOf(task)) }
                            )
                        }
                    }
                }
            }
        }

        GlassFloatingActionBar(
            visible = inSelection,
            hazeState = transferHaze,
            maxWidth = 360.dp,
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            if (statusTab == TransferStatusTab.IN_PROGRESS) {
                GlassBarActionItem(
                    icon = Icons.Outlined.Pause,
                    label = bi("暂停", "Pause"),
                    enabled = selectedRows.any { it.isActive && !it.isRemote },
                    onClick = { transferManager.pauseTasks(selectedIds) },
                    modifier = Modifier.weight(1f)
                )
                GlassBarActionItem(
                    icon = Icons.Outlined.PlayArrow,
                    label = bi("继续", "Resume"),
                    enabled = selectedRows.any { it.status == TransferStatus.PAUSED && it.hasLocalCheckpoint },
                    tint = MaterialTheme.colorScheme.primary,
                    onClick = { transferManager.resumeTasks(selectedIds) },
                    modifier = Modifier.weight(1f)
                )
                GlassBarActionItem(
                    icon = Icons.Outlined.DeleteOutline,
                    label = bi("删除", "Delete"),
                    enabled = selectedRows.isNotEmpty(),
                    tint = MaterialTheme.colorScheme.error,
                    onClick = { requestRemove(selectedRows) },
                    modifier = Modifier.weight(1f)
                )
            } else {
                GlassBarActionItem(
                    icon = Icons.Outlined.DeleteOutline,
                    label = bi("删除", "Delete"),
                    enabled = selectedRows.isNotEmpty(),
                    tint = MaterialTheme.colorScheme.error,
                    onClick = { requestRemove(selectedRows) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun TransferStatusTabBar(
    selectedTab: TransferStatusTab,
    inProgressCount: Int,
    completedCount: Int,
    onTabChange: (TransferStatusTab) -> Unit,
    fillWidth: Boolean = false,
    modifier: Modifier = Modifier
) {
    val visualStyle by AppVisualState.style.collectAsStateWithLifecycle()
    val haptic = LocalHapticFeedback.current
    val isDark = MaterialTheme.colorScheme.background.red < 0.2f
    val isNeon = visualStyle.isNeon
    val isLightGlass = visualStyle == VisualStyle.GLASS && !isDark
    val activeBg = when {
        isNeon && isDark -> Color(NeonTokens.FILAMENT_ORANGE).copy(alpha = 0.16f)
        isNeon -> Color.White
        isDark -> Color(0xFF27272C)
        else -> Color.White
    }
    val activeBorder = when {
        isNeon && isDark -> Color(NeonTokens.FILAMENT_ORANGE).copy(alpha = 0.42f)
        isNeon -> Color(NeonTokens.LIGHT_FILAMENT_ORANGE).copy(alpha = 0.35f)
        isDark -> Color.White.copy(alpha = 0.16f)
        else -> Color.White
    }
    val trackBg = when {
        isNeon && isDark -> Color(NeonTokens.CARD_SMOKED)
        isNeon -> Color(NeonTokens.LIGHT_CARD_ELEVATED)
        isLightGlass -> Color(0xFFEEEFF3)
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val items = listOf(
        TransferStatusTab.IN_PROGRESS to bi("进行中 ($inProgressCount)", "In progress ($inProgressCount)"),
        TransferStatusTab.COMPLETED to bi("已完成 ($completedCount)", "Completed ($completedCount)")
    )

    Surface(
        shape = RoundedCornerShape(999.dp),
        color = trackBg,
        border = if (isNeon) BorderStroke(0.75.dp, if (isDark) Color.White.copy(alpha = 0.12f) else Color(NeonTokens.LIGHT_BORDER_SAND)) else null,
        modifier = modifier.then(if (fillWidth) Modifier.fillMaxWidth() else Modifier)
    ) {
        Row(
            modifier = Modifier
                .then(if (fillWidth) Modifier.fillMaxWidth() else Modifier)
                .selectableGroup()
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEach { (tab, label) ->
                val selected = selectedTab == tab
                val chipFg by animateColorAsState(
                    targetValue = when {
                        selected && isNeon -> Color(if (isDark) NeonTokens.FILAMENT_ORANGE else NeonTokens.LIGHT_FILAMENT_ORANGE)
                        selected -> MaterialTheme.colorScheme.onSurface
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    animationSpec = tween(160),
                    label = "statusTabFg"
                )
                Box(
                    modifier = Modifier
                        .then(if (fillWidth) Modifier.weight(1f) else Modifier)
                        .height(30.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (selected) activeBg else Color.Transparent)
                        .then(if (selected && (isNeon || isLightGlass)) Modifier.border(0.75.dp, activeBorder, RoundedCornerShape(999.dp)) else Modifier)
                        .selectable(selected = selected, role = Role.Tab, onClick = {
                            if (!selected) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onTabChange(tab)
                        })
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = chipFg,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun TransferSectionPillBar(
    section: TransferSection,
    activeCounts: Map<TransferSection, Int>,
    onSectionChange: (TransferSection) -> Unit,
    fillWidth: Boolean,
    modifier: Modifier = Modifier
) {
    val visualStyle by AppVisualState.style.collectAsStateWithLifecycle()
    val haptic = LocalHapticFeedback.current
    val isDark = MaterialTheme.colorScheme.background.red < 0.2f
    val isNeon = visualStyle.isNeon
    val isLightGlass = visualStyle == VisualStyle.GLASS && !isDark
    val activeChipColor = when {
        isNeon && isDark -> Color(NeonTokens.FILAMENT_ORANGE).copy(alpha = 0.16f)
        isNeon -> Color.White
        isDark -> Color(0xFF27272C)
        else -> Color.White
    }
    val activeBorderColor = when {
        isNeon && isDark -> Color(NeonTokens.FILAMENT_ORANGE).copy(alpha = 0.42f)
        isNeon -> Color(NeonTokens.LIGHT_FILAMENT_ORANGE).copy(alpha = 0.35f)
        isDark -> Color.White.copy(alpha = 0.16f)
        else -> Color.White
    }
    val trackColor = when {
        isNeon && isDark -> Color(NeonTokens.CARD_SMOKED)
        isNeon -> Color(NeonTokens.LIGHT_CARD_ELEVATED)
        isLightGlass -> Color(0xFFEEEFF3)
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val tabs = TransferSection.entries
    val selectedIdx = tabs.indexOf(section).coerceAtLeast(0)

    Surface(
        shape = RoundedCornerShape(999.dp),
        color = trackColor,
        border = if (isNeon) BorderStroke(0.75.dp, if (isDark) Color.White.copy(alpha = 0.12f) else Color(NeonTokens.LIGHT_BORDER_SAND)) else null,
        modifier = modifier.then(if (fillWidth) Modifier.fillMaxWidth() else Modifier)
    ) {
        if (fillWidth) {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth().padding(3.dp)) {
                val gap = 2.dp
                val tabWidth = ((maxWidth - gap * (tabs.size - 1)) / tabs.size).coerceAtLeast(48.dp)
                val thumbOffset by animateDpAsState(
                    targetValue = (tabWidth + gap) * selectedIdx,
                    animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
                    label = "transferPillOffset"
                )
                Box(
                    modifier = Modifier
                        .offset(x = thumbOffset)
                        .width(tabWidth)
                        .height(32.dp)
                        .then(
                            if (isLightGlass) Modifier.shadow(2.dp, RoundedCornerShape(999.dp), clip = false)
                            else Modifier
                        )
                        .clip(RoundedCornerShape(999.dp))
                        .background(activeChipColor)
                        .border(0.75.dp, activeBorderColor, RoundedCornerShape(999.dp))
                )
                Row(
                    modifier = Modifier.fillMaxWidth().selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    tabs.forEach { tab ->
                        val selected = section == tab
                        val chipFg by animateColorAsState(
                            targetValue = when {
                                selected && isNeon -> Color(NeonTokens.FILAMENT_ORANGE)
                                selected -> MaterialTheme.colorScheme.onSurface
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            animationSpec = tween(160),
                            label = "sectionChipFg"
                        )
                        val count = activeCounts[tab] ?: 0
                        val baseLabel = when (tab) {
                            TransferSection.NAS -> bi("NAS 互传", "NAS")
                            TransferSection.CLOUD -> bi("网盘", "Cloud")
                            TransferSection.BT -> bi("BT 下载", "BT")
                            TransferSection.OPERATIONS -> bi("压缩", "Archive")
                        }
                        val tabLabel = if (count > 0) "$baseLabel · $count" else baseLabel
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(32.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .selectable(selected = selected, role = Role.Tab, onClick = {
                                    if (!selected) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSectionChange(tab)
                                })
                                .padding(horizontal = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                tabLabel,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = chipFg,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .selectableGroup()
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                tabs.forEach { tab ->
                    val selected = section == tab
                    val chipBg by animateColorAsState(
                        targetValue = if (selected) activeChipColor else Color.Transparent,
                        animationSpec = tween(160),
                        label = "sectionChipBg"
                    )
                    val chipFg by animateColorAsState(
                        targetValue = when {
                            selected && isNeon -> Color(NeonTokens.FILAMENT_ORANGE)
                            selected -> MaterialTheme.colorScheme.onSurface
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        animationSpec = tween(160),
                        label = "sectionChipFg"
                    )
                    val count = activeCounts[tab] ?: 0
                    val baseLabel = when (tab) {
                        TransferSection.NAS -> bi("NAS 上传/下载", "NAS transfers")
                        TransferSection.CLOUD -> bi("网盘传输", "Cloud transfers")
                        TransferSection.BT -> bi("BT 下载", "BT downloads")
                        TransferSection.OPERATIONS -> bi("压缩任务", "Archive tasks")
                    }
                    val tabLabel = if (count > 0) "$baseLabel ($count)" else baseLabel
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(chipBg)
                            .then(if (selected && isNeon) Modifier.border(0.75.dp, activeBorderColor, RoundedCornerShape(999.dp)) else Modifier)
                            .selectable(selected = selected, role = Role.Tab, onClick = {
                                if (!selected) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSectionChange(tab)
                            })
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            tabLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = chipFg,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TransferTaskCard(
    task: TransferTask,
    onCancel: () -> Unit,
    onRemote: (String) -> Unit,
    onRemove: () -> Unit,
    onResume: () -> Unit = {},
    inSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    onToggleSelect: () -> Unit = {},
    onEnterSelection: () -> Unit = {}
) {
    val visualStyle by AppVisualState.style.collectAsStateWithLifecycle()
    val isGlass = visualStyle == VisualStyle.GLASS
    val isNeon = visualStyle.isNeon
    val isDark = MaterialTheme.colorScheme.background.red < 0.2f
    val isLightGlass = isGlass && !isDark
    val cardBorder = BorderStroke(
        width = if (isSelected) 1.5.dp else 1.dp,
        color = when {
            isSelected -> MaterialTheme.colorScheme.primary
            isNeon -> Color(if (isDark) NeonTokens.FILAMENT_ORANGE else NeonTokens.LIGHT_FILAMENT_ORANGE).copy(alpha = 0.22f)
            isLightGlass -> Color(0xFFE8EAEE)
            else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
        }
    )
    val cardContainerColor = when {
        isSelected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
        isLightGlass -> Color.White
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }

    val isCloudUpload = task.source in cloudSources && task.direction == TransferDirection.UPLOAD
    val isCloudUploadWaitingConfirm =
        isCloudUpload && task.status == TransferStatus.RUNNING &&
            task.rateBytesPerSec == null && task.uploadBytesPerSec == null &&
            task.transferredBytes <= 0L && (task.progress ?: 0f) <= 0f
    val showResumableBadge =
        !isCloudUpload && task.status != TransferStatus.COMPLETED && (task.hasLocalCheckpoint || task.canResumeRemote)

    val (targetBadgeBg, targetBadgeFg) = when (task.status) {
        TransferStatus.COMPLETED -> if (isDark) Color(0xFF14532D) to Color(0xFFBBF7D0) else Color(0xFFDCFCE7) to Color(0xFF166534)
        TransferStatus.FAILED -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
        TransferStatus.RUNNING -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        TransferStatus.PAUSED -> if (isDark) Color(0xFF451A03) to Color(0xFFFCD34D) else Color(0xFFFEF3C7) to Color(0xFF92400E)
        TransferStatus.QUEUED, TransferStatus.CANCELLED, TransferStatus.HANDED_OFF, TransferStatus.UNCONFIRMED ->
            MaterialTheme.colorScheme.surfaceContainerHigh to MaterialTheme.colorScheme.onSurfaceVariant
    }
    val badgeBg by animateColorAsState(targetBadgeBg, animationSpec = tween(180), label = "statusBg")
    val badgeFg by animateColorAsState(targetBadgeFg, animationSpec = tween(180), label = "statusFg")
    val directionTint by animateColorAsState(
        targetValue = when (task.status) {
            TransferStatus.FAILED -> MaterialTheme.colorScheme.error
            TransferStatus.COMPLETED -> if (isDark) Color(0xFF4ADE80) else Color(0xFF16A34A)
            else -> MaterialTheme.colorScheme.primary
        },
        animationSpec = tween(180),
        label = "directionTint"
    )

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(enabled = inSelectionMode, onClick = onToggleSelect)
            .semantics { onLongClick { onEnterSelection(); true } },
        shape = RoundedCornerShape(18.dp),
        border = cardBorder,
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        colors = CardDefaults.cardColors(containerColor = cardContainerColor)
    ) {
        Column(
            modifier = Modifier
                .animateContentSize(
                    animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)
                )
                .padding(horizontal = 13.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (inSelectionMode) {
                    Icon(
                        imageVector = if (isSelected) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                        contentDescription = null,
                        tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(24.dp)
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(directionTint.copy(alpha = 0.11f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            when (task.direction) {
                                TransferDirection.DOWNLOAD -> Icons.Outlined.Download
                                TransferDirection.UPLOAD -> Icons.Outlined.Upload
                                TransferDirection.OPERATION -> if (task.source == OperationSource.ARCHIVE) Icons.Outlined.FolderZip else Icons.Outlined.SwapVert
                            },
                            contentDescription = null,
                            tint = directionTint,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                Text(
                    task.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = badgeBg
                ) {
                    Text(
                        bi(task.status.label, task.status.name.lowercase().replace('_', ' ')),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = badgeFg,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            val progress = task.progress
            val displayProgress = progress != null && task.status != TransferStatus.UNCONFIRMED && task.status != TransferStatus.HANDED_OFF
            val animatedProgress by animateFloatAsState(
                targetValue = progress ?: 0f,
                animationSpec = tween(260),
                label = "taskProgress"
            )
            if (task.status != TransferStatus.COMPLETED) {
                if (task.isActive && (progress == null || isCloudUploadWaitingConfirm)) {
                    LinearProgressIndicator(
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        gapSize = 0.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(999.dp))
                    )
                } else if (progress != null && displayProgress) {
                    LinearProgressIndicator(
                        progress = { animatedProgress },
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        gapSize = 0.dp,
                        drawStopIndicator = {},
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(999.dp))
                    )
                }
            }

            if (isCloudUploadWaitingConfirm) {
                val waitingText = bi("NAS 正在上传，等待网盘确认", "NAS is uploading; waiting for provider confirmation")
                val cleanedStage = task.stage
                    .split(" · ")
                    .filter { it.isNotBlank() && it != waitingText }
                    .joinToString(" · ")
                val headerMeta = listOf(bi(task.source.zh, task.source.en), bi("上传", "Upload"), cleanedStage)
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
                val statsText = buildString {
                    if (progress != null && displayProgress) append((progress * 100).toInt()).append("%")
                    if (task.transferredBytes > 0L || task.totalBytes > 0L) {
                        if (isNotEmpty()) append(" · ")
                        append(if (task.bytesKnown) DsmFormatters.formatBytes(task.transferredBytes) else "—")
                    }
                    if (task.totalBytes > 0L) {
                        append(" / ")
                        append(DsmFormatters.formatBytes(task.totalBytes))
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        headerMeta,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (statsText.isNotEmpty()) {
                        Text(
                            statsText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            Icons.Outlined.CloudUpload,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            waitingText,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            } else {
                val direction = when (task.direction) {
                    TransferDirection.DOWNLOAD -> bi("下载", "Download")
                    TransferDirection.UPLOAD -> bi("上传", "Upload")
                    TransferDirection.OPERATION -> ""
                }
                val metaText = listOf(bi(task.source.zh, task.source.en), direction, task.stage)
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
                val statsText = if (task.status == TransferStatus.COMPLETED) {
                    if (task.totalBytes > 0L) DsmFormatters.formatBytes(task.totalBytes)
                    else if (task.bytesKnown && task.transferredBytes > 0L) DsmFormatters.formatBytes(task.transferredBytes)
                    else ""
                } else {
                    buildString {
                        if (progress != null && displayProgress) append((progress * 100).toInt()).append("%")
                        if (task.direction != TransferDirection.OPERATION || task.transferredBytes > 0L || task.totalBytes > 0L) {
                            if (isNotEmpty()) append(" · ")
                            append(if (task.bytesKnown) DsmFormatters.formatBytes(task.transferredBytes) else "—")
                        }
                        if (task.totalBytes > 0L) {
                            append(" / ")
                            append(DsmFormatters.formatBytes(task.totalBytes))
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        metaText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (statsText.isNotEmpty()) {
                        Text(
                            statsText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }

                val speedLabel = task.liveSpeedLabel()
                if (speedLabel != null || showResumableBadge) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (speedLabel != null) {
                            Text(
                                speedLabel,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        if (showResumableBadge) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
                            ) {
                                Text(
                                    bi("支持断点续传", "Resumable"),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
            }

            val detail = task.errorMessage ?: task.savedLocation
            if (detail.isNotBlank()) {
                Text(
                    detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (task.errorMessage != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (task.errorMessage != null) 3 else 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            val cloudTask = task.isRemote && task.source in cloudSources
            val showPauseOrCancelCloud = cloudTask && task.isActive
            val showResumeCloud = cloudTask && task.canResumeRemote && task.status in setOf(TransferStatus.PAUSED, TransferStatus.FAILED, TransferStatus.CANCELLED)
            val showRetryCloud = cloudTask && !showResumeCloud && task.status in setOf(TransferStatus.FAILED, TransferStatus.CANCELLED)
            val showResumeBt = !cloudTask && task.source == OperationSource.BT && task.canResumeRemote && task.status == TransferStatus.PAUSED
            val showPauseLocal = !cloudTask && !showResumeBt && task.hasLocalCheckpoint && task.isActive
            val showResumeLocal = !cloudTask && !showResumeBt && task.hasLocalCheckpoint && task.status == TransferStatus.PAUSED
            val showCancelDirect = !cloudTask && !showResumeBt && !showPauseLocal && !showResumeLocal &&
                task.isActive && !task.isRemote && task.direction != TransferDirection.OPERATION
            val showDelete = task.status.isFinishedHistory ||
                (task.status == TransferStatus.PAUSED && (task.hasLocalCheckpoint || task.canDiscardRemote))

            if (!inSelectionMode && (showPauseOrCancelCloud || showResumeCloud || showRetryCloud || showResumeBt || showPauseLocal || showResumeLocal || showCancelDirect || showDelete)) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (showPauseOrCancelCloud) {
                        TaskActionPill(
                            icon = if (task.canResumeRemote) Icons.Outlined.Pause else Icons.Outlined.Close,
                            label = if (task.canResumeRemote) bi("暂停", "Pause") else bi("取消", "Cancel"),
                            onClick = { onRemote("cancel") }
                        )
                    }
                    if (showResumeCloud) {
                        TaskActionPill(
                            icon = Icons.Outlined.PlayArrow,
                            label = bi("继续", "Resume"),
                            isPrimary = true,
                            onClick = { onRemote("retry") }
                        )
                    }
                    if (showRetryCloud) {
                        TaskActionPill(
                            icon = Icons.Outlined.Refresh,
                            label = bi("重试", "Retry"),
                            isPrimary = true,
                            onClick = { onRemote("retry") }
                        )
                    }
                    if (showResumeBt) {
                        TaskActionPill(
                            icon = Icons.Outlined.PlayArrow,
                            label = bi("继续", "Resume"),
                            isPrimary = true,
                            onClick = { onRemote("resume") }
                        )
                    }
                    if (showPauseLocal) {
                        TaskActionPill(
                            icon = Icons.Outlined.Pause,
                            label = bi("暂停", "Pause"),
                            onClick = onCancel
                        )
                    }
                    if (showResumeLocal) {
                        TaskActionPill(
                            icon = Icons.Outlined.PlayArrow,
                            label = bi("继续", "Resume"),
                            isPrimary = true,
                            onClick = onResume
                        )
                    }
                    if (showCancelDirect) {
                        TaskActionPill(
                            icon = Icons.Outlined.Close,
                            label = bi("取消", "Cancel"),
                            onClick = onCancel
                        )
                    }
                    if (showDelete) {
                        TaskActionPill(
                            icon = Icons.Outlined.DeleteOutline,
                            iconDescription = bi("移除记录", "Remove record"),
                            label = bi("删除", "Delete"),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            onClick = onRemove
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TaskActionPill(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    iconDescription: String? = null,
    isPrimary: Boolean = false,
    tint: Color = if (isPrimary) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
) {
    val bgColor = if (isPrimary) MaterialTheme.colorScheme.primary.copy(alpha = 0.11f)
    else MaterialTheme.colorScheme.surfaceContainerHigh
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = bgColor,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = iconDescription,
                tint = tint,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = tint
            )
        }
    }
}
