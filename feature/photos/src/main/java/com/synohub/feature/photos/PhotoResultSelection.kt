package com.synohub.feature.photos

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.bi

internal class PhotoResultSelection {
    var ids by mutableStateOf(emptySet<String>())
    var request by mutableStateOf<PhotoBatchActionRequest?>(null)
    val active get() = ids.isNotEmpty()

    fun contains(item: PhotoItem) = item.viewerIdentity() in ids

    fun toggle(item: PhotoItem) {
        val id = item.viewerIdentity()
        ids = if (id in ids) ids - id else ids + id
    }

    fun clear() { ids = emptySet() }
}

@Composable
internal fun rememberPhotoResultSelection(onSelectionChange: (Boolean) -> Unit): PhotoResultSelection {
    val selection = remember { PhotoResultSelection() }
    val report by rememberUpdatedState(onSelectionChange)
    LaunchedEffect(selection.active) { report(selection.active) }
    DisposableEffect(Unit) { onDispose { report(false) } }
    BackHandler(enabled = selection.active, onBack = selection::clear)
    return selection
}

@Composable
internal fun Modifier.photoResultClick(selection: PhotoResultSelection?, photo: PhotoItem, open: () -> Unit): Modifier {
    if (selection == null) return clickable(onClick = open)
    val haptic = LocalHapticFeedback.current
    return semantics {
        selected = selection.contains(photo)
        onLongClick(bi("多选", "Select")) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            selection.toggle(photo)
            true
        }
    }.clickable { if (selection.active) selection.toggle(photo) else open() }
}

@Composable
internal fun PhotoResultSelectionBadge(selected: Boolean, modifier: Modifier = Modifier) {
    if (selected) {
        Surface(
            modifier = modifier.padding(5.dp).size(23.dp),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primary
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Check, null, Modifier.size(15.dp), tint = MaterialTheme.colorScheme.onPrimary)
            }
        }
    }
}

@Composable
internal fun PhotoResultSelectionBar(
    selection: PhotoResultSelection,
    photos: List<PhotoItem>,
    viewModel: PhotosViewModel,
    baseUrl: String,
    modifier: Modifier = Modifier,
    onCompleted: (List<PhotoItem>, PhotoBatchAction) -> Unit
) {
    val chosen = photos.filter(selection::contains)
    val actions = buildList {
        if (chosen.isNotEmpty() && chosen.all { it.allowDownload }) {
            add(
                PhotoBarAction(
                    icon = Icons.Outlined.Download,
                    label = bi("下载", "Download"),
                    onClick = {
                        chosen.forEach { viewModel.downloadItem(it, baseUrl) }
                        selection.clear()
                    }
                )
            )
        }
        addAll(photoOriginalActions(chosen) { selection.request = it })
    }
    AdaptivePhotoSelectionBar(
        visible = chosen.isNotEmpty(),
        hazeState = null,
        actions = actions,
        modifier = modifier,
        leadingContent = {
            IconButton(onClick = selection::clear, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Outlined.Close, bi("退出多选", "Exit selection"), modifier = Modifier.size(18.dp))
            }
            Text(
                bi("已选${chosen.size}", "${chosen.size} sel."),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = 4.dp)
            )
        },
        statusLabel = if (chosen.any { it.receivedAlbum }) bi("只读共享内容", "Read-only share") else null
    )
    PhotoBatchActionDialogs(viewModel, selection.request, dismiss = { selection.request = null }) { changed, action ->
        selection.request = null
        selection.clear()
        onCompleted(changed, action)
    }
}
