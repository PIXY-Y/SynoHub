package com.synohub.feature.photos

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.DsmException
import com.synohub.core.dsm.bi
import com.synohub.core.player.GlassBarActionItem
import com.synohub.core.player.GlassFloatingActionBar
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal enum class PhotoBatchAction { DELETE, MOVE, COPY }

internal data class PhotoBatchActionRequest(val action: PhotoBatchAction, val items: List<PhotoItem>)

internal data class PhotoBarAction(
    val icon: ImageVector,
    val label: String,
    val isDestructive: Boolean = false,
    val enabled: Boolean = true,
    val onClick: () -> Unit
)

internal fun PhotoItem.canManageOriginal(): Boolean = !receivedAlbum && id > 0

internal fun PhotoBatchAction.label(): String = when (this) {
    PhotoBatchAction.DELETE -> bi("删除原始文件", "Delete originals")
    PhotoBatchAction.MOVE -> LibraryAction.MOVE.label
    PhotoBatchAction.COPY -> LibraryAction.COPY.label
}

internal fun PhotoBatchAction.icon(): ImageVector = when (this) {
    PhotoBatchAction.DELETE -> Icons.Outlined.DeleteForever
    PhotoBatchAction.MOVE -> Icons.Outlined.DriveFileMove
    PhotoBatchAction.COPY -> Icons.Outlined.ContentCopy
}

internal fun photoOriginalActions(
    items: List<PhotoItem>,
    includeDelete: Boolean = true,
    onRequest: (PhotoBatchActionRequest) -> Unit
): List<PhotoBarAction> {
    if (items.isEmpty() || items.any { !it.canManageOriginal() }) return emptyList()
    return PhotoBatchAction.entries
        .filter { includeDelete || it != PhotoBatchAction.DELETE }
        .map { action ->
            PhotoBarAction(
                icon = action.icon(),
                label = action.label(),
                isDestructive = action == PhotoBatchAction.DELETE,
                onClick = { onRequest(PhotoBatchActionRequest(action, items)) }
            )
        }
}

@Composable
internal fun AdaptivePhotoSelectionBar(
    visible: Boolean,
    hazeState: HazeState?,
    actions: List<PhotoBarAction>,
    modifier: Modifier = Modifier,
    maxWidth: Dp = 460.dp,
    leadingContent: (@Composable RowScope.() -> Unit)? = null,
    statusLabel: String? = null
) {
    GlassFloatingActionBar(
        visible = visible,
        hazeState = hazeState,
        maxWidth = maxWidth,
        modifier = modifier
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val isNarrow = maxWidth < 380.dp
            val maxDirectSlots = if (leadingContent != null) {
                if (isNarrow) 2 else 4
            } else {
                if (isNarrow) 3 else 5
            }
            val directCount = if (actions.size <= maxDirectSlots) actions.size else (maxDirectSlots - 1).coerceAtLeast(1)
            val directActions = actions.take(directCount)
            val overflowActions = actions.drop(directCount)
            var overflowOpen by remember(actions) { mutableStateOf(false) }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                leadingContent?.invoke(this)
                if (actions.isEmpty() && !statusLabel.isNullOrBlank()) {
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    directActions.forEach { action ->
                        val tint = if (action.isDestructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                        GlassBarActionItem(
                            icon = action.icon,
                            label = action.label,
                            enabled = action.enabled,
                            tint = tint,
                            onClick = action.onClick,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (overflowActions.isNotEmpty()) {
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            GlassBarActionItem(
                                icon = Icons.Outlined.MoreHoriz,
                                label = bi("更多", "More"),
                                onClick = { overflowOpen = true },
                                modifier = Modifier.fillMaxWidth()
                            )
                            DropdownMenu(expanded = overflowOpen, onDismissRequest = { overflowOpen = false }) {
                                overflowActions.forEach { extra ->
                                    val tint = if (extra.isDestructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                                    DropdownMenuItem(
                                        leadingIcon = { Icon(extra.icon, contentDescription = null, tint = tint) },
                                        text = { Text(extra.label, color = tint) },
                                        enabled = extra.enabled,
                                        onClick = {
                                            overflowOpen = false
                                            extra.onClick()
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun RowScope.PhotoBatchActionButtons(
    items: List<PhotoItem>,
    onRequest: (PhotoBatchActionRequest) -> Unit
) {
    if (items.isEmpty() || items.any { !it.canManageOriginal() }) return
    GlassBarActionItem(Icons.Outlined.DriveFileMove, PhotoBatchAction.MOVE.label(),
        { onRequest(PhotoBatchActionRequest(PhotoBatchAction.MOVE, items)) }, Modifier.weight(1f))
    GlassBarActionItem(Icons.Outlined.ContentCopy, PhotoBatchAction.COPY.label(),
        { onRequest(PhotoBatchActionRequest(PhotoBatchAction.COPY, items)) }, Modifier.weight(1f))
    GlassBarActionItem(Icons.Outlined.DeleteForever, bi("删除原文件", "Delete"),
        { onRequest(PhotoBatchActionRequest(PhotoBatchAction.DELETE, items)) }, Modifier.weight(1f),
        tint = MaterialTheme.colorScheme.error)
}

@Composable
internal fun PhotoBatchActionMenu(
    items: List<PhotoItem>,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    includeDelete: Boolean = true,
    onRequest: (PhotoBatchActionRequest) -> Unit
) {
    if (items.isEmpty() || items.any { !it.canManageOriginal() }) return
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(Icons.Outlined.MoreVert, bi("更多操作", "More actions"), tint = tint)
        }
        DropdownMenu(open, { open = false }) {
            PhotoBatchAction.entries.filter { includeDelete || it != PhotoBatchAction.DELETE }.forEach { action ->
                val itemColor = if (action == PhotoBatchAction.DELETE) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                DropdownMenuItem(
                    leadingIcon = { Icon(action.icon(), contentDescription = null, tint = itemColor) },
                    text = { Text(action.label(), color = itemColor) },
                    onClick = {
                        open = false
                        onRequest(PhotoBatchActionRequest(action, items))
                    }
                )
            }
        }
    }
}

@Composable
internal fun PhotoBatchActionDialogs(
    viewModel: PhotosViewModel,
    request: PhotoBatchActionRequest?,
    dismiss: () -> Unit,
    onCompleted: (List<PhotoItem>, PhotoBatchAction) -> Unit
) {
    val scope = rememberCoroutineScope()
    if (request == null) return
    val (action, photos) = request
    val items = photos.distinctBy(PhotoItem::viewerIdentity)
    if (items.isEmpty() || items.any { !it.canManageOriginal() }) return
    if (action == PhotoBatchAction.DELETE) {
        val recycle = remember(request) { viewModel.usesRecycleBin() }
        var busy by remember(request) { mutableStateOf(recycle) }
        var error by remember(request) { mutableStateOf<String?>(null) }
        suspend fun submit() {
            busy = true
            try {
                viewModel.deleteOriginalPhotos(items)
                onCompleted(items, action)
                dismiss()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                error = if (e is DsmException && e.code == 803 && items.any { it.space == PhotoSpace.SHARED })
                    bi("当前账号没有删除这些共享空间照片的权限（803）", "This account cannot delete these Shared Space photos (803).")
                else e.message ?: bi("删除失败", "Delete failed")
                busy = false
            }
        }
        LaunchedEffect(request) { if (recycle) submit() }
        AlertDialog(
            onDismissRequest = { if (!busy) dismiss() },
            title = { Text(if (recycle) bi("移入回收站", "Move to recycle bin") else bi("永久删除原始文件？", "Permanently delete originals?")) },
            text = {
                if (busy) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            if (recycle) bi("正在移入 SynoHub 回收站…", "Moving to SynoHub recycle bin…")
                            else bi("正在删除原始文件…", "Deleting original files…")
                        )
                    }
                } else {
                    Text(
                        error ?: bi(
                            "确定永久删除选中的 ${items.size} 个原始文件？本次操作不经过 SynoHub 回收站。如果共享文件夹开启了 DSM 自带回收站，仍按 DSM 设置处理。",
                            "Permanently delete ${items.size} selected originals? This skips the SynoHub recycle bin. Any DSM shared-folder recycle bin setting still applies."
                        )
                    )
                }
            },
            confirmButton = {
                if (!recycle) TextButton(enabled = !busy && error == null, onClick = {
                    busy = true
                    scope.launch { submit() }
                }) { Text(bi("永久删除", "Delete permanently"), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { if (!busy) TextButton(onClick = dismiss) {
                Text(if (error == null) bi("取消", "Cancel") else bi("关闭", "Close"))
            } }
        )
    } else if (items.any { it.space != items.first().space }) {
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(action.label()) },
            text = { Text(bi("请一次选择同一空间的照片。", "Select photos from one space at a time.")) },
            confirmButton = { TextButton(onClick = dismiss) { Text(bi("知道了", "OK")) } }
        )
    } else {
        val libraryAction = if (action == PhotoBatchAction.MOVE) LibraryAction.MOVE else LibraryAction.COPY
        LibraryActionDialog(viewModel.repository, libraryAction,
            items.map { LibraryEntry(it.space, it.id, it.filename, folder = false) },
            dismiss
        ) { task ->
            dismiss()
            if (task != null) scope.launch {
                if (viewModel.finishPhotoTransfer(task)) onCompleted(items, action)
            }
        }
    }
}
