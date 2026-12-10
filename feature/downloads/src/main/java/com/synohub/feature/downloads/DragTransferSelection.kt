package com.synohub.feature.downloads

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private data class VisibleTransferTile(val id: String, val bounds: Rect)

internal fun Modifier.dragTransferSelection(
    state: LazyListState,
    scope: Any,
    onSelect: (Set<String>) -> Unit
): Modifier = dragTransferSelection(state, scope, state::scrollBy, onSelect) { width ->
    val layout = state.layoutInfo
    layout.visibleItemsInfo.mapNotNull { row ->
        val id = row.key as? String ?: return@mapNotNull null
        val top = (row.offset - layout.viewportStartOffset).toFloat()
        VisibleTransferTile(id, Rect(0f, top, width, top + row.size))
    }
}

internal fun Modifier.dragTransferSelection(
    state: LazyGridState,
    scope: Any,
    onSelect: (Set<String>) -> Unit
): Modifier = dragTransferSelection(state, scope, state::scrollBy, onSelect) { _ ->
    val layout = state.layoutInfo
    layout.visibleItemsInfo.mapNotNull { tile ->
        val id = tile.key as? String ?: return@mapNotNull null
        val x = tile.offset.x.toFloat()
        val y = (tile.offset.y - layout.viewportStartOffset).toFloat()
        VisibleTransferTile(id, Rect(x, y, x + tile.size.width, y + tile.size.height))
    }
}

private fun Modifier.dragTransferSelection(
    list: Any,
    scope: Any,
    scrollBy: suspend (Float) -> Float,
    onSelect: (Set<String>) -> Unit,
    visibleItems: (Float) -> List<VisibleTransferTile>
): Modifier = pointerInput(list, scope) {
    coroutineScope {
        var position: Offset? = null
        var scroller: Job? = null
        val edge = 44.dp.toPx()
        val step = 11.dp.toPx()
        fun visit(from: Offset, to: Offset) {
            val ids = visibleItems(size.width.toFloat()).mapNotNullTo(mutableSetOf()) { tile ->
                tile.id.takeIf { dragTransferSegmentTouches(tile.bounds, from, to) }
            }
            if (ids.isNotEmpty()) onSelect(ids)
        }
        fun end() {
            scroller?.cancel()
            scroller = null
            position = null
        }
        fun edgeDelta(pointer: Offset): Float = when {
            pointer.x !in 0f..size.width.toFloat() -> 0f
            pointer.y < edge -> -step
            pointer.y >= size.height - edge -> step
            else -> 0f
        }
        fun updateScroll(pointer: Offset) {
            if (edgeDelta(pointer) == 0f) {
                scroller?.cancel()
                scroller = null
            } else if (scroller?.isActive != true) scroller = launch {
                while (true) {
                    val at = withFrameNanos { position } ?: break
                    val delta = edgeDelta(at)
                    if (delta == 0f || scrollBy(delta) == 0f) break
                    val inside = Offset(at.x, at.y.coerceIn(0f, (size.height - 1).coerceAtLeast(0).toFloat()))
                    visit(inside, inside)
                }
            }
        }
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val held = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
            if (visibleItems(size.width.toFloat()).none { it.bounds.contains(held.position) }) return@awaitEachGesture
            position = held.position
            visit(held.position, held.position)
            try {
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == held.id } ?: break
                    if (event.changes.any { it.id != held.id && it.pressed }) break
                    visit(position ?: change.position, change.position)
                    position = change.position
                    if (change.pressed) updateScroll(change.position)
                    change.consume()
                } while (change.pressed)
            } finally {
                end()
            }
        }
    }
}

internal fun dragTransferSegmentTouches(box: Rect, start: Offset, end: Offset): Boolean {
    var enter = 0f
    var exit = 1f
    fun clip(origin: Float, delta: Float, min: Float, max: Float): Boolean {
        if (delta == 0f) return origin >= min && origin < max
        val a = (min - origin) / delta
        val b = (max - origin) / delta
        enter = maxOf(enter, minOf(a, b))
        exit = minOf(exit, maxOf(a, b))
        return enter <= exit
    }
    return clip(start.x, end.x - start.x, box.left, box.right) &&
        clip(start.y, end.y - start.y, box.top, box.bottom)
}
