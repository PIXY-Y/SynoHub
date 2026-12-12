package com.synohub.feature.photos

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.collectLatest

// A return is delivered only to the lists on screen, never replayed on entering another album.
internal val LocalPhotoViewerReturn = staticCompositionLocalOf<SharedFlow<PhotoItem>?> { null }

internal fun <T> photoReturnIndex(rows: List<T>, target: PhotoItem, leading: Int = 0, photo: (T) -> PhotoItem?): Int {
    val i = rows.indexOfFirst { row -> photo(row)?.let { it.id == target.id && it.space == target.space } == true }
    return if (i < 0) -1 else leading + i
}

@Composable
internal fun rememberPhotoReturnHighlight(): String? {
    val returns = LocalPhotoViewerReturn.current
    var highlightedId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(returns) {
        returns?.collectLatest { photo ->
            highlightedId = photo.viewerIdentity()
            delay(1500L)
            highlightedId = null
        }
    }
    return highlightedId
}

@Composable
internal fun Modifier.photoReturnHighlightRing(highlighted: Boolean, cornerRadius: Dp = 4.dp): Modifier {
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(highlighted) {
        if (highlighted) {
            alpha.snapTo(1f)
            delay(950L)
            alpha.animateTo(0f, tween(450, easing = FastOutSlowInEasing))
        } else if (alpha.value > 0f) {
            alpha.snapTo(0f)
        }
    }
    val strength = alpha.value
    if (strength <= 0f) return this
    val ringBlue = Color(0xFF2563EB)
    return drawWithContent {
        drawContent()
        val cr = cornerRadius.toPx()
        val stroke = 3.5.dp.toPx()
        val half = stroke / 2f
        if (size.width > stroke && size.height > stroke) {
            drawRoundRect(
                color = ringBlue.copy(alpha = 0.96f * strength),
                topLeft = Offset(half, half),
                size = Size(size.width - stroke, size.height - stroke),
                cornerRadius = CornerRadius(cr, cr),
                style = Stroke(width = stroke)
            )
            val innerStroke = 1.dp.toPx()
            val innerInset = stroke + innerStroke / 2f
            if (size.width > innerInset * 2f && size.height > innerInset * 2f) {
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.85f * strength),
                    topLeft = Offset(innerInset, innerInset),
                    size = Size(size.width - innerInset * 2f, size.height - innerInset * 2f),
                    cornerRadius = CornerRadius((cr - half).coerceAtLeast(0f), (cr - half).coerceAtLeast(0f)),
                    style = Stroke(width = innerStroke)
                )
            }
        }
    }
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
