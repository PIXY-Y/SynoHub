package com.synohub.feature.photos

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Recompute from the selection before the hold: reversing a drag undoes only its own edits.
internal fun <K> favoriteRange(before: Set<K>, ids: List<K>, anchor: Int, end: Int): Set<K> {
    val range = ids.subList(minOf(anchor, end), maxOf(anchor, end) + 1)
    return if (ids[anchor] in before) before - range.toSet() else before + range
}

@Composable
internal fun <K> Modifier.favoriteDragSelection(
    grid: LazyGridState, enabled: Boolean, itemIds: () -> List<K>,
    selection: Set<K>, itemIndex: (Int) -> Int? = { it }, onDragActive: (Boolean) -> Unit = {}, select: (Set<K>) -> Unit
): Modifier = photoDragSelection(grid, enabled, itemIds, selection, select, onDragActive) { p ->
    val info = grid.layoutInfo
    val y = p.y + info.viewportStartOffset
    info.visibleItemsInfo.firstOrNull {
        p.x >= it.offset.x && p.x < it.offset.x + it.size.width &&
            y >= it.offset.y && y < it.offset.y + it.size.height
    }?.let { itemIndex(it.index) }
}

@Composable
internal fun <K> Modifier.photoListDragSelection(
    list: LazyListState, itemIds: () -> List<K>, selection: Set<K>,
    itemIndex: (Int) -> Int?, horizontal: Boolean = false, select: (Set<K>) -> Unit
): Modifier = photoDragSelection(list, true, itemIds, selection, select, horizontal = horizontal) { p ->
    val info = list.layoutInfo
    val coordinate = (if (horizontal) p.x else p.y) + info.viewportStartOffset
    info.visibleItemsInfo.firstOrNull { coordinate >= it.offset && coordinate < it.offset + it.size }?.let { itemIndex(it.index) }
}

@Composable
private fun <K> Modifier.photoDragSelection(
    scroll: ScrollableState, enabled: Boolean, itemIds: () -> List<K>, selection: Set<K>,
    select: (Set<K>) -> Unit, onDragActive: (Boolean) -> Unit = {}, horizontal: Boolean = false, itemIndexAt: (Offset) -> Int?
): Modifier {
    val getIds by rememberUpdatedState(itemIds)
    val indexAt by rememberUpdatedState(itemIndexAt)
    val current by rememberUpdatedState(selection)
    val onSelect by rememberUpdatedState(select)
    val onActive by rememberUpdatedState(onDragActive)
    val view = LocalView.current
    return pointerInput(scroll, enabled) {
        if (!enabled) return@pointerInput
        val edge = 44.dp.toPx()
        val step = 9.dp.toPx()
        coroutineScope {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val held = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                val ids = getIds()
                var finger = held.position
                val anchor = indexAt(finger)?.takeIf { it in ids.indices } ?: return@awaitEachGesture
                val before = current
                var last = anchor
                onActive(true)
                var lastSelection = favoriteRange(before, ids, anchor, anchor)
                onSelect(lastSelection)
                fun extend() {
                    val next = indexAt(finger)?.takeIf { it in ids.indices } ?: return
                    if (next != last) {
                        last = next
                        val updated = favoriteRange(before, ids, anchor, next)
                        if (updated != lastSelection) {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            lastSelection = updated
                        }
                        onSelect(updated)
                    }
                }
                val edgeScroll = launch {
                    while (true) {
                        val extent = (if (horizontal) size.width else size.height).toFloat()
                        val axis = if (horizontal) finger.x else finger.y
                        val speed = when {
                            axis < edge -> -step * (1f - axis / edge).coerceIn(0f, 1f)
                            axis > extent - edge -> step * (1f - (extent - axis) / edge).coerceIn(0f, 1f)
                            else -> 0f
                        }
                        if (speed != 0f && scroll.scrollBy(speed) != 0f) extend()
                        delay(16)
                    }
                }
                try {
                    do {
                        // Initial pass lets us consume the UP before a tile's ordinary clickable sees it.
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.changes.count { it.pressed } > 1) break
                        val change = event.changes.firstOrNull { it.id == held.id } ?: break
                        finger = change.position.copy(
                            x = change.position.x.coerceIn(0f, size.width - 1f),
                            y = change.position.y.coerceIn(0f, size.height - 1f)
                        )
                        extend()
                        change.consume()
                    } while (change.pressed)
                } finally {
                    edgeScroll.cancel()
                    onActive(false)
                }
            }
        }
    }
}

