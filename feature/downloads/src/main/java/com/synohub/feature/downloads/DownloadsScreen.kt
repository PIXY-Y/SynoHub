package com.synohub.feature.downloads

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.synohub.core.dsm.AppVisualState
import com.synohub.core.dsm.DsmFormatters
import com.synohub.core.dsm.FirstVisitGuide
import com.synohub.core.dsm.VisualStyle
import com.synohub.core.dsm.bi
import com.synohub.core.dsm.btTransferSpeedLabel

@Composable
internal fun BtDefaultFolderRow(path: String?, onChoose: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("bt-default-folder"),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Outlined.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    bi("默认下载目录", "Default download folder"),
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Text(
                    path ?: bi("未设置", "Not set"),
                    modifier = Modifier.testTag("bt-default-folder-path"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis
                )
            }
            TextButton(onClick = onChoose, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                Text(if (path == null) bi("选择", "Choose") else bi("更改", "Change"), maxLines = 1, softWrap = false)
            }
        }
    }
}

@Composable
fun DownloadsScreen(
    viewModel: DownloadsViewModel,
    accountScope: String,
    modifier: Modifier = Modifier,
    incomingSeed: IncomingTorrent? = null,
    onClearIncomingSeed: () -> Unit = {},
    installer: @Composable () -> Unit,
    pickFolder: @Composable (String, Boolean, (String) -> Unit, () -> Unit) -> Unit
) {
    val context = LocalContext.current
    val visualStyle by AppVisualState.style.collectAsStateWithLifecycle()
    val bottomClearance = if (visualStyle.usesFloatingDock) 96.dp else 16.dp
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var adding by rememberSaveable { mutableStateOf(false) }
    var removingId by rememberSaveable { mutableStateOf<String?>(null) }
    var showGuide by remember { mutableStateOf(FirstVisitGuide.isPending(context, FirstVisitGuide.KEY_BT_DOWNLOADS)) }
    val preferences = remember(context) { BtFolderPreferences(context) }
    var defaultFolder by remember(accountScope) { mutableStateOf(preferences.get(accountScope)) }
    fun setDefaultFolder(path: String?) {
        preferences.set(accountScope, path)
        defaultFolder = path
    }
    var editingDefault by remember(accountScope) { mutableStateOf(false) }
    val worker = state.worker
    val ready = worker != null && state.error == null
    val upgrade = worker != null && (!worker.removeTask || !worker.shareDestinations)

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = bottomClearance),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (incomingSeed != null && (!ready || worker?.shareDestinations != true)) {
            item {
                TextButton(onClick = onClearIncomingSeed) { Text(bi("取消导入种子", "Cancel torrent import")) }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    bi("BT 下载", "BT Downloads"),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = viewModel::refresh) {
                    Icon(Icons.Outlined.Refresh, contentDescription = bi("刷新", "Refresh"))
                }
                Button(
                    onClick = { adding = true },
                    enabled = ready && worker?.shareDestinations == true,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(bi("添加任务", "Add task"), maxLines = 1, softWrap = false)
                }
            }
        }

        if (ready && worker?.shareDestinations == true) item {
            BtDefaultFolderRow(defaultFolder, onChoose = { editingDefault = true })
        }

        if (showGuide) {
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            bi("提交磁力链接或种子文件后由群晖后台下载，退出手机也会继续。", "Tasks run on your NAS after adding a magnet link or .torrent file."),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = {
                                FirstVisitGuide.dismiss(context, FirstVisitGuide.KEY_BT_DOWNLOADS)
                                showGuide = false
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                        ) { Text(bi("知道了", "Got it"), maxLines = 1, softWrap = false) }
                    }
                }
            }
        }

        if (ready && worker?.shareDestinations == true && worker?.cgiControl != true) {
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        bi(
                            "当前 NAS 上的 SynoHubBT 仍为旧版文件队列，需由 DSM 管理员更新到 0.2.0-1 后才完整支持非管理员按账号隔离下载。",
                            "SynoHubBT on this NAS is still on the legacy shared-queue version. Ask a DSM administrator to update it to 0.2.0-1 for full non-admin isolated queues."
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        }

        if (state.error != null || upgrade || (!state.checking && !ready)) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.error?.let {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                it,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                    if (upgrade || (!state.checking && !ready)) {
                        installer()
                    }
                }
            }
        } else if (state.checking) {
            item { LinearProgressIndicator(Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp))) }
        }

        state.notice?.let { notice ->
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(notice, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp))
                }
            }
        }

        if (ready && state.tasks.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 36.dp, horizontal = 16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Outlined.Downloading, null, modifier = Modifier.size(36.dp), tint = MaterialTheme.colorScheme.primary)
                            Text(bi("暂无下载任务", "No download tasks"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                bi("点击右上角「添加任务」贴入磁力链接或选择种子文件", "Tap Add Task above to paste a magnet link or select a .torrent file"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        items(state.tasks, key = { it.id }) { task ->
            ElevatedCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            task.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer
                        ) {
                            Text(
                                btStage(task.state),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }

                    val progress = task.progress
                    if (progress != null) {
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(999.dp))
                        )
                    } else if (task.state in setOf("checking", "metadata", "downloading")) {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(999.dp))
                        )
                    }

                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        val sizeStr = (task.bytes?.let { DsmFormatters.formatBytes(it) } ?: "—") + " / " +
                            (task.total?.takeIf { it > 0 }?.let { DsmFormatters.formatBytes(it) } ?: "—")
                        val pct = progress?.let { " · ${(100 * it).toInt()}%" }.orEmpty()
                        Text(sizeStr + pct, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (ready && task.state in setOf("metadata", "checking", "downloading", "publishing")) {
                            Text(btTransferSpeedLabel(task.downRate, task.upRate), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                    }

                    if (task.path.isNotBlank()) {
                        Text(task.path, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (task.error.isNotBlank()) {
                        Text(task.error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }

                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        when (task.state) {
                            "paused" -> TextButton(onClick = { viewModel.control(task, "resume") }, enabled = ready && !state.busy) {
                                Text(bi("继续", "Resume"))
                            }
                            "queued", "checking", "metadata", "downloading" -> TextButton(onClick = { viewModel.control(task, "pause") }, enabled = ready && !state.busy) {
                                Text(bi("暂停", "Pause"))
                            }
                        }
                        if (worker?.removeTask == true) {
                            TextButton(onClick = { removingId = task.id }, enabled = ready && !state.busy) {
                                Text(bi("移除", "Remove"), color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }

    if (editingDefault) {
        pickFolder("", true, { setDefaultFolder(it); editingDefault=false }, { editingDefault=false })
    } else if ((adding || incomingSeed != null) && ready && worker?.shareDestinations == true) key(accountScope, incomingSeed) {
        BtTaskDialog(
            viewModel.repository,
            allShares = worker?.shareDestinations == true,
            defaultDownloads = defaultFolder,
            onDefaultChosen = { setDefaultFolder(it) },
            onDefaultUnavailable = { if (it == defaultFolder) setDefaultFolder(null) },
            initial = incomingSeed,
            onClose = {
                adding = false
                if (incomingSeed != null) onClearIncomingSeed()
            },
            onSubmitted = {
                adding = false
                if (incomingSeed != null) onClearIncomingSeed()
                viewModel.submitted(it)
            },
            pickFolder = pickFolder
        )
    }
    val removing = state.tasks.find { it.id == removingId }
    if (removing != null && ready && worker?.removeTask == true) key(removing.id) {
        BtRemoveDialog(removing, { removingId = null }) { files ->
            removingId = null
            viewModel.remove(removing, files)
        }
    }
}

@Composable
internal fun BtRemoveDialog(task: BtTask, onClose: () -> Unit, onRemove: (Boolean) -> Unit) {
    var files by rememberSaveable(task.id) { mutableStateOf(false) }
    val unfinished = task.state != "completed"
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(bi("移除 BT 任务？", "Remove BT task?")) },
        text = {
            Column {
                Text(task.name)
                if (unfinished) Text(bi("同时清除此任务留下的未完成文件。", "This also removes the task’s incomplete files."))
                else Column(Modifier.selectableGroup()) {
                    for (delete in listOf(false, true)) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .selectable(selected = files == delete, role = Role.RadioButton, onClick = { files = delete })
                                .testTag(if (delete) "bt-delete-files" else "bt-keep-files")
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = files == delete, onClick = null)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (delete) bi("同时删除本任务的下载文件", "Also delete this task’s downloaded files")
                                else bi("仅移除任务，保留文件", "Remove task only; keep files")
                            )
                        }
                    }
                }
                if (files) Text(
                    bi("此操作不可撤销。", "File deletion cannot be undone.") +
                        task.path.takeIf { it.isNotBlank() }?.let { "\n$it" }.orEmpty(),
                    color = MaterialTheme.colorScheme.error
                )
            }
        },
        dismissButton = { TextButton(onClose) { Text(bi("取消", "Cancel")) } },
        confirmButton = {
            Button({ onRemove(files || unfinished) }, modifier = Modifier.testTag("bt-confirm-remove")) {
                Text(if (unfinished) bi("移除任务", "Remove task") else if (files) bi("移除并删除文件", "Remove and delete files") else bi("仅移除任务", "Remove task only"))
            }
        }
    )
}
