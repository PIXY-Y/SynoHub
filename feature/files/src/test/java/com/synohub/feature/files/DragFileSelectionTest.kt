package com.synohub.feature.files

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.*
import org.junit.Test

class DragFileSelectionTest {
    @Test fun fastSwipeSelectsMiddleItemButNotAnotherColumn() {
        val middle = Rect(0f, 10f, 30f, 20f)
        assertTrue(dragSegmentTouches(middle, Offset(15f, 0f), Offset(15f, 40f)))
        assertFalse(dragSegmentTouches(middle, Offset(45f, 0f), Offset(45f, 40f)))
        assertTrue(dragSegmentTouches(middle, Offset(0f, 0f), Offset(50f, 50f)))
        assertFalse(dragSegmentTouches(middle, Offset(31f, 11f), Offset(45f, 15f)))
    }

    @Test fun stationaryLongPressSelectsOnlyItsTileAndNeverGroupsRootShares() {
        val tile = Rect(0f, 10f, 30f, 20f)
        assertTrue(dragSegmentTouches(tile, Offset(1f, 15f), Offset(1f, 15f)))
        assertFalse(dragSegmentTouches(tile, Offset(30f, 15f), Offset(30f, 15f)))
        assertTrue(isFileSelectionPath("/share/file"))
        assertFalse(isFileSelectionPath("/share"))
    }
}
