package com.synohub.feature.photos

import org.junit.Assert.*
import org.junit.Test

class FavoriteGridSelectionTest {
    private val ids = (1L..9L).toList()

    @Test fun fastDragIncludesSkippedCellsAndBacktrackingReversesOnlyTheDrag() {
        val before = setOf(1L, 9L)
        assertEquals(setOf(1L, 3L, 4L, 5L, 6L, 7L, 9L), favoriteRange(before, ids, 2, 6))
        assertEquals(setOf(1L, 3L, 4L, 9L), favoriteRange(before, ids, 2, 3))
        assertEquals(setOf(1L, 2L, 3L, 9L), favoriteRange(before, ids, 2, 0))
    }

    @Test fun dragStartingOnSelectedItemDeselectsOnlyThatRange() {
        assertEquals(setOf(8L), favoriteRange(setOf(1L, 2L, 4L, 8L), ids, 3, 0))
    }

}
