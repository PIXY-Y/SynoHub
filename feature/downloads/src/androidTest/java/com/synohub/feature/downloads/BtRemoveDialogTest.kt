package com.synohub.feature.downloads

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class BtRemoveDialogTest {
    @get:Rule val ui = createComposeRule()

    @Test fun opensWithKeepFilesAndOnlyDeletesAfterExplicitSelection() {
        val task=BtTask("123","Example","completed",100,100,0,0,"/films/123","")
        val choices=mutableListOf<Boolean>()
        ui.setContent { BtRemoveDialog(task, {}, choices::add) }
        ui.onNodeWithTag("bt-keep-files").assertIsSelected()
        ui.onNodeWithTag("bt-delete-files").assertIsNotSelected()
        ui.onNodeWithTag("bt-confirm-remove").performClick()
        ui.onNodeWithTag("bt-delete-files").performClick().assertIsSelected()
        ui.onNodeWithTag("bt-confirm-remove").performClick()
        ui.runOnIdle { assertEquals(listOf(false,true),choices) }
    }

    @Test fun removingPausedTaskDiscardsItsIncompleteFiles() {
        val task=BtTask("124","Example","paused",20,100,0,0,"/films/124","")
        val choices=mutableListOf<Boolean>()
        ui.setContent { BtRemoveDialog(task, {}, choices::add) }
        ui.onNodeWithTag("bt-keep-files").assertDoesNotExist()
        ui.onNodeWithTag("bt-confirm-remove").performClick()
        ui.runOnIdle { assertEquals(listOf(true),choices) }
    }
}
