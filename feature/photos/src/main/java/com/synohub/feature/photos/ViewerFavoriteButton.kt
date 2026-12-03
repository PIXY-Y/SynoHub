package com.synohub.feature.photos

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.synohub.core.dsm.bi
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Composable
internal fun ViewerFavoriteButton(item: PhotoItem, viewModel: PhotosViewModel, notice: SnackbarHostState) {
    val revision by viewModel.favoriteRevision.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var favorite by remember { mutableStateOf<Boolean?>(null) }
    var saving by remember { mutableStateOf(false) }
    var readFailed by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(revision, retry) {
        readFailed = false
        photoRequest({ reason ->
            favorite = null
            readFailed = true
            scope.launch { notice.showSnackbar(bi("读取收藏状态失败", "Could not load favorite status") + ": " + reason) }
        }) { favorite = viewModel.repository.photoDetails(item).favorite }
    }
    if (readFailed) {
        IconButton(onClick = { retry++ }) {
            Icon(Icons.Outlined.Refresh, bi("重试读取收藏状态", "Retry loading favorite status"), tint = Color.White)
        }
        return
    }
    val checked = favorite == true
    IconToggleButton(
        checked = checked,
        enabled = favorite != null && !saving,
        onCheckedChange = { value ->
            saving = true
            // The confirmed change must also reach the favorites list if the viewer closes mid-request.
            viewModel.viewModelScope.launch {
                photoRequest({ reason ->
                    scope.launch { notice.showSnackbar(bi("未能更改收藏", "Could not update favorite") + ": " + reason) }
                }) {
                    viewModel.repository.setFavorite(item, value)
                    favorite = value
                    viewModel.favoriteRevision.update { it + 1 }
                }
                saving = false
            }
        }
    ) {
        Icon(
            if (checked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
            when {
                favorite == null -> bi("正在读取收藏状态", "Loading favorite status")
                checked -> bi("取消收藏", "Remove from favorites")
                else -> bi("加入收藏夹", "Add to favorites")
            },
            tint = if (checked) Color(0xFFFF6478) else Color.White.copy(alpha = if (favorite == null) 0.55f else 1f)
        )
    }
}
