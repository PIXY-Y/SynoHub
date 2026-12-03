package com.synohub.feature.downloads

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.synohub.core.dsm.AppLocale
import com.synohub.core.dsm.AppVisualState
import com.synohub.core.dsm.DsmFormatters
import com.synohub.core.dsm.OperationSource
import com.synohub.core.dsm.TransferDirection
import com.synohub.core.dsm.TransferManager
import com.synohub.core.dsm.TransferStatus
import com.synohub.core.dsm.TransferTask
import com.synohub.core.dsm.VisualStyle
import com.synohub.core.dsm.bi
import com.synohub.core.dsm.liveSpeedLabel
import kotlinx.coroutines.launch

private val cloudSources = setOf(OperationSource.CLOUD_GATEWAY, OperationSource.CLOUD_UPLOAD, OperationSource.CLOUD_DOWNLOAD)
private val btSources = setOf(OperationSource.BT)

enum class TransferSection(val sources: Set<OperationSource>) {
    NAS(OperationSource.entries.toSet() - cloudSources - btSources),
    CLOUD(cloudSources),
    BT(btSources);

    companion object {
        fun forSource(source: OperationSource) = when (source) {
            in CLOUD.sources -> CLOUD
            in BT.sources -> BT
            else -> NAS
        }
    }
}

@Composable
fun TransfersScreen(
    transferManager: TransferManager,
    section: TransferSection,
    onSectionChange: (TransferSection) -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    var controlError by remember { mutableStateOf("") }
    var removal by remember { mutableStateOf<List<TransferTask>>(emptyList()) }
    var deleteCopies by remember(removal) { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    val all by transferManager.tasks.collectAsStateWithLifecycle()
    val tasks = all.filter { it.source in section.sources }
    val nasScroll = rememberLazyListState()
    val cloudScroll = rememberLazyListState()
    val btScroll = rememberLazyListState()
    val nasGridScroll = rememberLazyGridState()
    val cloudGridScroll = rememberLazyGridState()
    val btGridScroll = rememberLazyGridState()
    val isEnglish by AppLocale.isEnglishFlow.collectAsStateWithLifecycle()
    val visualStyle by AppVisualState.style.collectAsStateWithLifecycle()
    val listBottomPadding = if (visualStyle == VisualStyle.GLASS) 104.dp else 16.dp
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val isWideHeader = screenWidthDp >= 600
    val useTwoColumns = screenWidthDp >= 680

    if (controlError.isNotEmpty()) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { controlError = "" },
            text = { Text(controlError) },
            confirmButton = { TextButton({ controlError = "" }) { Text(bi("关闭", "Close")) } }
        )
    }
    val activeCount = tasks.count { it.isActive }
    val doneCount = tasks.count { it.status == TransferStatus.COMPLETED }
    fun requestRemove(rows: List<TransferTask>) {
        if (rows.any { it.phoneOutput != null || it.canDeleteNasOutput }) removal = rows
        else rows.forEach { transferManager.remove(it.id) }
    }
    if (removal.isNotEmpty()) {
        val copies = removal.filter { it.phoneOutput != null || it.canDeleteNasOutput }
        val phone = copies.any { it.phoneOutput != null }
        val nas = copies.any { it.canDeleteNasOutput }
        val where = if (phone && nas) bi("手机及 NAS", "phone and NAS") else if (phone) bi("手机", "phone") else "NAS"
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { if (!removing) removal = emptyList() },
            title = { Text(bi("移除下载记录", "Remove download history")) },
            text = {
                Column {
                    Text(if (removal.size == 1) removal.first().name else bi("已选 ${removal.size} 条记录", "Selected ${removal.size} records"))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.Checkbox(checked = deleteCopies, onCheckedChange = { deleteCopies = it }, enabled = !removing)
                        Text(bi("同时删除 $where 上的下载副本", "Also delete downloaded copies on $where"))
                    }
                    Text(bi("不勾选只清记录。不会删除上传源文件。", "Leave unchecked to clear history only. Upload sources are never deleted."))
                }
            },
            dismissButton = { TextButton(onClick = { removal = emptyList() }, enabled = !removing) { Text(bi("取消", "Cancel")) } },
            confirmButton = {
                TextButton(
                    onClick = {
                        val selected = removal
                        removing = true
                        scope.launch {
                            try {
                                for (row in selected) {
                                    if (deleteCopies && (row.phoneOutput != null || row.canDeleteNasOutput)) transferManager.removeWithDownloadedCopy(row)
                                    else transferManager.remove(row.id)
                                }
                            } catch (e: kotlinx.coroutines.CancellationException) {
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
                ) { Text(if (deleteCopies) bi("移除并删除副本", "Remove and delete copies") else bi("仅清除记录", "Clear history only")) }
            }
        )
    }

    val hasFinished = tasks.any { it.status.isFinishedHistory }
    val countText = bi("进行中 $activeCount · 已完成 $doneCount", "Active $activeCount · Completed $doneCount")

    Column(modifier = modifier.fillMaxSize()) {
        if (isWideHeader) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                TransferSectionPillBar(
                    section = section,
                    onSectionChange = onSectionChange,
                    fillWidth = false
                )
                Spacer(Modifier.weight(1f))
                Text(
                    countText,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
                if (hasFinished) {
                    TextButton(
                        onClick = { requestRemove(tasks.filter { it.status.isFinishedHistory }) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(bi("清理记录", "Clear history"))
                    }
                }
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
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    countText,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (hasFinished) {
                    TextButton(
                        onClick = { requestRemove(tasks.filter { it.status.isFinishedHistory }) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(bi("清理记录", "Clear history"), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            TransferSectionPillBar(
                section = section,
                onSectionChange = onSectionChange,
                fillWidth = true,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 6.dp)
            )
        }

        if (tasks.isEmpty()) {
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
                        bi("暂无任务", "No tasks yet"),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        when (section) {
                            TransferSection.NAS -> bi("文件上传、下载、压缩等 NAS 任务会显示在这里。", "NAS uploads, downloads, archives and other NAS tasks appear here.")
                            TransferSection.CLOUD -> bi("网盘与 NAS 之间的传输会显示在这里。", "Transfers between your cloud drives and NAS appear here.")
                            TransferSection.BT -> bi("BT 磁力与种子下载任务会显示在这里。", "BT magnet and torrent downloads appear here.")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else if (useTwoColumns) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.fillMaxSize(),
                state = when (section) {
                    TransferSection.NAS -> nasGridScroll
                    TransferSection.CLOUD -> cloudGridScroll
                    TransferSection.BT -> btGridScroll
                },
                contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = listBottomPadding),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(tasks, key = { it.id }) { task ->
                    TransferTaskCard(
                        task = task,
                        onCancel = { transferManager.cancel(task.id) },
                        onRemote = { action ->
                            scope.launch {
                                try {
                                    transferManager.operations.controlRemote(task.id, action)
                                } catch (e: kotlinx.coroutines.CancellationException) {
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
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = when (section) {
                    TransferSection.NAS -> nasScroll
                    TransferSection.CLOUD -> cloudScroll
                    TransferSection.BT -> btScroll
                },
                contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = listBottomPadding),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(tasks, key = { it.id }) { task ->
                    TransferTaskCard(
                        task = task,
                        onCancel = { transferManager.cancel(task.id) },
                        onRemote = { action ->
                            scope.launch {
                                try {
                                    transferManager.operations.controlRemote(task.id, action)
                                } catch (e: kotlinx.coroutines.CancellationException) {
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

@Composable
private fun TransferSectionPillBar(
    section: TransferSection,
    onSectionChange: (TransferSection) -> Unit,
    fillWidth: Boolean,
    modifier: Modifier = Modifier
) {
    val isDark = MaterialTheme.colorScheme.background.red < 0.2f
    val activeChipColor = if (isDark) Color(0xFF27272C) else Color.White
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = trackColor,
        modifier = modifier.then(if (fillWidth) Modifier.fillMaxWidth() else Modifier)
    ) {
        Row(
            modifier = Modifier
                .selectableGroup()
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TransferSection.entries.forEach { tab ->
                val selected = section == tab
                val tabLabel = when (tab) {
                    TransferSection.NAS -> bi("NAS 上传/下载", "NAS transfers")
                    TransferSection.CLOUD -> bi("网盘传输", "Cloud transfers")
                    TransferSection.BT -> bi("BT 下载", "BT downloads")
                }
                Box(
                    modifier = Modifier
                        .then(if (fillWidth) Modifier.weight(1f) else Modifier)
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (selected) activeChipColor else Color.Transparent)
                        .selectable(selected = selected, role = Role.Tab, onClick = { onSectionChange(tab) })
                        .padding(horizontal = if (fillWidth) 6.dp else 14.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        tabLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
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
internal fun TransferTaskCard(
    task: TransferTask,
    onCancel: () -> Unit,
    onRemote: (String) -> Unit,
    onRemove: () -> Unit
) {
    val visualStyle by AppVisualState.style.collectAsStateWithLifecycle()
    val isGlass = visualStyle == VisualStyle.GLASS
    val isDark = MaterialTheme.colorScheme.background.red < 0.2f
    val cardBorder = BorderStroke(
        width = 1.dp,
        color = if (isGlass && !isDark) Color(0xFFE8EAEE) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
    )
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        border = cardBorder,
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(
                    when (task.direction) {
                        TransferDirection.DOWNLOAD -> Icons.Outlined.Download
                        TransferDirection.UPLOAD -> Icons.Outlined.Upload
                        TransferDirection.OPERATION -> Icons.Outlined.SwapVert
                    },
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    task.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                val (badgeBg, badgeFg) = when (task.status) {
                    TransferStatus.COMPLETED -> Color(0xFFDCFCE7) to Color(0xFF166534)
                    TransferStatus.FAILED -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
                    TransferStatus.RUNNING -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
                    TransferStatus.QUEUED, TransferStatus.CANCELLED, TransferStatus.PAUSED, TransferStatus.HANDED_OFF, TransferStatus.UNCONFIRMED -> MaterialTheme.colorScheme.surfaceContainerHigh to MaterialTheme.colorScheme.onSurfaceVariant
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = badgeBg
                ) {
                    Text(
                        bi(task.status.label, task.status.name.lowercase().replace('_', ' ')),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = badgeFg,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
                if (task.source == OperationSource.CLOUD_GATEWAY) {
                    if (task.isActive) {
                        TextButton(onClick = { onRemote("cancel") }, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) {
                            Text(bi("取消", "Cancel"), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    if (task.status in setOf(TransferStatus.FAILED, TransferStatus.CANCELLED)) {
                        TextButton(onClick = { onRemote("retry") }, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) {
                            Text(bi("重试", "Retry"), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                } else if (task.isActive && !task.isRemote && task.direction != TransferDirection.OPERATION) {
                    IconButton(onClick = onCancel, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Outlined.Close, contentDescription = bi("取消", "Cancel"), modifier = Modifier.size(17.dp))
                    }
                }
                if (task.status.isFinishedHistory) {
                    IconButton(onClick = onRemove, modifier = Modifier.size(28.dp)) {
                        Icon(
                            Icons.Outlined.DeleteOutline,
                            contentDescription = bi("移除记录", "Remove record"),
                            modifier = Modifier.size(17.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            val progress = task.progress
            val displayProgress = progress != null && task.status != TransferStatus.UNCONFIRMED && task.status != TransferStatus.HANDED_OFF
            if (task.status != TransferStatus.COMPLETED) {
                if (task.isActive && progress == null) {
                    LinearProgressIndicator(
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        gapSize = 0.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(999.dp))
                    )
                } else if (progress != null && displayProgress) {
                    LinearProgressIndicator(
                        progress = { progress },
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        gapSize = 0.dp,
                        drawStopIndicator = {},
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(999.dp))
                    )
                }
            }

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

            task.liveSpeedLabel()?.let {
                Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
            val detail = task.errorMessage ?: task.savedLocation
            if (detail.isNotBlank()) {
                Text(
                    detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (task.errorMessage != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
