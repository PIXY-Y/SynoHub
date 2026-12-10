package com.synohub.feature.photos

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import kotlin.math.roundToInt

private const val MIN_COLUMNS = 2
private const val MAX_COLUMNS = 10

internal fun photoPreviewColumnCount(default: Int, scale: Float): Int =
    (default / scale).roundToInt().coerceIn(MIN_COLUMNS, MAX_COLUMNS)

/** Listen in Initial so a two-finger pinch wins over scroll; never consume a single-finger drag. */
@Composable
internal fun rememberPhotoGridDensity(): Pair<Int, Modifier> {
    val default = LocalConfiguration.current.screenWidthDp.let { if (it >= 840) 6 else if (it >= 600) 5 else 3 }
    var scale by rememberSaveable { mutableFloatStateOf(1f) }
    val onZoom by rememberUpdatedState<(Float) -> Unit>({ zoom ->
        scale = (scale * zoom).coerceIn(default.toFloat() / MAX_COLUMNS, default.toFloat() / MIN_COLUMNS)
    })
    val modifier = Modifier.pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var pinching = false
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.count { it.pressed } >= 2) {
                    pinching = true
                    val zoom = event.calculateZoom()
                    if (zoom.isFinite() && zoom > 0f && zoom != 1f) onZoom(zoom)
                }
                // Don't leave the tail of a pinch to open a photo after lifting one finger.
                if (pinching) event.changes.forEach { it.consume() }
            } while (event.changes.any { it.pressed })
        }
    }
    return photoPreviewColumnCount(default, scale) to modifier
}
