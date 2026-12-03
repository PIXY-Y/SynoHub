package com.synohub.feature.photos

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class FavoriteGridGestureTest {
    @get:Rule val rule = createComposeRule()
    private val ids = (1L..60L).toList()
    private var picked by mutableStateOf(emptySet<Long>())
    private var opened = emptyList<Long>()
    private lateinit var grid: LazyGridState

    private fun display() = rule.setContent {
        grid = rememberLazyGridState()
        LazyVerticalGrid(GridCells.Fixed(3), state = grid,
            modifier = Modifier.size(240.dp).testTag("grid")
                .favoriteDragSelection(grid, true, { ids }, picked) { picked = it }
        ) {
            items(ids, key = { it }) { id ->
                Box(Modifier.height(80.dp).clickable {
                    if (picked.isEmpty()) opened = opened + id
                    else picked = if (id in picked) picked - id else picked + id
                })
            }
        }
    }

    @Test fun tapOpensButHoldAndDragSelectWithoutOpeningTheReleasedTile() {
        display()
        val node = rule.onNodeWithTag("grid")
        node.performTouchInput { click(Offset(width / 6f, height / 6f)) }
        rule.runOnIdle { assertEquals(listOf(1L), opened) }
        node.performTouchInput { down(Offset(width / 2f, height / 6f)) }
        rule.mainClock.advanceTimeBy(750)
        rule.runOnIdle { assertEquals(setOf(2L), picked) }
        node.performTouchInput {
            moveTo(Offset(width / 2f, height / 2f))
            up()
        }
        rule.runOnIdle {
            assertEquals(setOf(2L, 3L, 4L, 5L), picked)
            assertEquals(listOf(1L), opened)
        }
        node.performTouchInput { click(Offset(width / 6f, height / 2f)) }
        rule.runOnIdle { assertEquals(setOf(2L, 3L, 5L), picked) }
    }

    @Test fun fastSwipeScrollsInsteadOfSelectingAndStationaryHoldDoesNotOpen() {
        display()
        val node = rule.onNodeWithTag("grid")
        node.performTouchInput { swipe(Offset(width / 2f, height * .85f), Offset(width / 2f, height * .15f), 120) }
        rule.runOnIdle {
            assertTrue(grid.firstVisibleItemIndex > 0)
            assertTrue(picked.isEmpty())
            assertTrue(opened.isEmpty())
        }
        node.performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(750)
        node.performTouchInput { up() }
        rule.runOnIdle {
            assertEquals(1, picked.size)
            assertTrue(opened.isEmpty())
        }
    }
}
