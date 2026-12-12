package com.synohub.feature.files

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

internal fun isFileSelectionPath(path: String): Boolean = path.count { it == '/' } > 1

private data class VisibleFile(val path: String, val bounds: Rect)

@Composable
internal fun Modifier.dragFileSelection(
    state: LazyListState,
    scope: Any,
    onSelect: (Set<String>) -> Unit
): Modifier {
    val view = LocalView.current
    return dragFileSelection(
        state,
        scope,
        state::scrollBy,
        onSelect,
        { view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
    ) { width ->
        val layout = state.layoutInfo
        layout.visibleItemsInfo.mapNotNull { row ->
            val path = row.key as? String ?: return@mapNotNull null
            val top = (row.offset - layout.viewportStartOffset).toFloat()
            VisibleFile(path, Rect(0f, top, width, top + row.size))
        }
    }
}

@Composable
internal fun Modifier.dragFileSelection(
    state: LazyGridState,
    scope: Any,
    onSelect: (Set<String>) -> Unit
): Modifier {
    val view = LocalView.current
    return dragFileSelection(
        state,
        scope,
        state::scrollBy,
        onSelect,
        { view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
    ) { _ ->
        val layout = state.layoutInfo
        layout.visibleItemsInfo.mapNotNull { tile ->
            val path = tile.key as? String ?: return@mapNotNull null
            val x = tile.offset.x.toFloat()
            val y = (tile.offset.y - layout.viewportStartOffset).toFloat()
            VisibleFile(path, Rect(x, y, x + tile.size.width, y + tile.size.height))
        }
    }
}

private fun Modifier.dragFileSelection(
    list: Any,
    scope: Any,
    scrollBy: suspend (Float) -> Float,
    onSelect: (Set<String>) -> Unit,
    onTick: () -> Unit,
    visibleFiles: (Float) -> List<VisibleFile>
): Modifier = pointerInput(list, scope) {
    coroutineScope {
        var position: Offset? = null
        var scroller: Job? = null
        var swept = emptySet<String>()
        val edge = 44.dp.toPx()
        val step = 11.dp.toPx()
        fun visit(from: Offset, to: Offset) {
            val paths = visibleFiles(size.width.toFloat()).mapNotNullTo(mutableSetOf()) { file ->
                file.path.takeIf { isFileSelectionPath(it) && dragSegmentTouches(file.bounds, from, to) }
            }
            if (paths.isNotEmpty()) {
                val newlyHit = paths - swept
                if (newlyHit.isNotEmpty()) {
                    swept = swept + newlyHit
                    onTick()
                }
                onSelect(paths)
            }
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
            if (visibleFiles(size.width.toFloat()).none {
                isFileSelectionPath(it.path) && it.bounds.contains(held.position)
            }) return@awaitEachGesture
            position = held.position
            swept = emptySet()
            visit(held.position, held.position)
            try {
                do {
                    // After the hold, consume before LazyColumn's scroll detector can steal the drag.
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

/** Segment vs rectangle, so fast diagonal swipes still select every tile they pass through. */
internal fun dragSegmentTouches(box: Rect, start: Offset, end: Offset): Boolean {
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
