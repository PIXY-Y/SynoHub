package com.synohub.feature.photos

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.flow.SharedFlow

// A return is delivered only to the lists on screen, never replayed on entering another album.
internal val LocalPhotoViewerReturn = staticCompositionLocalOf<SharedFlow<PhotoItem>?> { null }

internal fun <T> photoReturnIndex(rows: List<T>, target: PhotoItem, leading: Int = 0, photo: (T) -> PhotoItem?): Int {
    val i = rows.indexOfFirst { row -> photo(row)?.let { it.id == target.id && it.space == target.space } == true }
    return if (i < 0) -1 else leading + i
}

@Composable
internal fun photoReturnGrid(indexOf: (PhotoItem) -> Int): LazyGridState {
    val state = rememberLazyGridState()
    val returns = LocalPhotoViewerReturn.current
    val lookup by rememberUpdatedState(indexOf)
    LaunchedEffect(returns, state) {
        returns?.collect { photo ->
            val i = lookup(photo)
            val info = state.layoutInfo
            if (i >= 0 && info.visibleItemsInfo.none { it.index == i && it.offset.y >= info.viewportStartOffset &&
                    it.offset.y + it.size.height <= info.viewportEndOffset }) state.scrollToItem(i)
        }
    }
    return state
}

@Composable
internal fun photoReturnList(indexOf: (PhotoItem) -> Int): LazyListState {
    val state = rememberLazyListState()
    val returns = LocalPhotoViewerReturn.current
    val lookup by rememberUpdatedState(indexOf)
    LaunchedEffect(returns, state) {
        returns?.collect { photo ->
            val i = lookup(photo)
            val info = state.layoutInfo
            if (i >= 0 && info.visibleItemsInfo.none { it.index == i && it.offset >= info.viewportStartOffset &&
                    it.offset + it.size <= info.viewportEndOffset }) state.scrollToItem(i)
        }
    }
    return state
}
