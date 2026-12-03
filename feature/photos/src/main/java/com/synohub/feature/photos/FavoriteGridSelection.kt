package com.synohub.feature.photos

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Recompute from the selection before the hold: reversing a drag undoes only its own edits.
internal fun favoriteRange(before: Set<Long>, ids: List<Long>, anchor: Int, end: Int): Set<Long> {
    val range = ids.subList(minOf(anchor, end), maxOf(anchor, end) + 1)
    return if (ids[anchor] in before) before - range.toSet() else before + range
}

@Composable
internal fun Modifier.favoriteDragSelection(
    grid: LazyGridState, enabled: Boolean, itemIds: () -> List<Long>,
    selection: Set<Long>, select: (Set<Long>) -> Unit
): Modifier {
    val getIds by rememberUpdatedState(itemIds)
    val current by rememberUpdatedState(selection)
    val onSelect by rememberUpdatedState(select)
    return pointerInput(grid, enabled) {
        if (!enabled) return@pointerInput
        fun indexAt(p: Offset, count: Int) = grid.layoutInfo.visibleItemsInfo.firstOrNull {
            it.index < count && p.x >= it.offset.x && p.x < it.offset.x + it.size.width &&
                p.y >= it.offset.y && p.y < it.offset.y + it.size.height
        }?.index
        val edge = 44.dp.toPx()
        val step = 9.dp.toPx()
        coroutineScope {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val held = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                val ids = getIds()
                var finger = held.position
                val anchor = indexAt(finger, ids.size) ?: return@awaitEachGesture
                val before = current
                var last = anchor
                onSelect(favoriteRange(before, ids, anchor, anchor))
                fun extend() {
                    val next = indexAt(finger, ids.size) ?: return
                    if (next != last) {
                        last = next
                        onSelect(favoriteRange(before, ids, anchor, next))
                    }
                }
                val edgeScroll = launch {
                    while (true) {
                        val height = grid.layoutInfo.viewportSize.height.toFloat()
                        val speed = when {
                            finger.y < edge -> -step * (1f - finger.y / edge).coerceIn(0f, 1f)
                            finger.y > height - edge -> step * (1f - (height - finger.y) / edge).coerceIn(0f, 1f)
                            else -> 0f
                        }
                        if (speed != 0f && grid.scrollBy(speed) != 0f) extend()
                        delay(16)
                    }
                }
                try {
                    do {
                        // Initial pass lets us consume the UP before a tile's ordinary clickable sees it.
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == held.id } ?: break
                        finger = change.position.copy(
                            x = change.position.x.coerceIn(0f, size.width - 1f),
                            y = change.position.y.coerceIn(0f, size.height - 1f)
                        )
                        extend()
                        change.consume()
                    } while (change.pressed)
                } finally { edgeScroll.cancel() }
            }
        }
    }
}

