package com.synohub.ui

import com.synohub.ui.MainTab.*
import org.junit.Assert.*
import org.junit.Test

class DockLayoutTest {
    @Test fun firstLaunchAndRestoreUseThreeDefaultTabs() {
        assertEquals(listOf(DASHBOARD, FILES, PHOTOS), DockLayout.decode(null).tabs)
        assertEquals(DockLayout.DEFAULT.tabs, DockLayout.decode("MISSING,").tabs)
    }

    @Test fun addRemoveReplaceAndReorderSurvivePersistence() {
        val layout = DockLayout.DEFAULT.remove(PHOTOS).pin(ACCOUNTS).pin(CLOUD_SYNC, FILES)
            .move(ACCOUNTS, -1).pin(CHAT).pin(BT)
        assertEquals(listOf(DASHBOARD, ACCOUNTS, CLOUD_SYNC, CHAT, BT), layout.tabs)
        assertEquals(layout.tabs, DockLayout.decode(layout.encode()).tabs)
    }

    @Test fun transfersAndRecycleCannotEnterDockAndSingleTabCannotBeEmptied() {
        assertEquals(DockLayout.DEFAULT.tabs, DockLayout.DEFAULT.pin(TRANSFERS).tabs)
        assertEquals(DockLayout.DEFAULT.tabs, DockLayout.DEFAULT.pin(RECYCLE).tabs)
        assertEquals(listOf(FILES), DockLayout.decode("RECYCLE,FILES").tabs)
        assertFalse(RECYCLE in PINNABLE_TABS)
        assertEquals(listOf(CHAT, FILES), DockLayout.decode("OLD,CHAT,TRANSFERS,CHAT,FILES").tabs)
        val full = DockLayout.DEFAULT.pin(CHAT).pin(CLOUD_SYNC)
        assertEquals(5, full.tabs.size)
        assertEquals(full.tabs, full.pin(ACCOUNTS).tabs)
        assertEquals(ACCOUNTS, full.pin(ACCOUNTS, DASHBOARD).tabs.first())
        val one = DockLayout.decode("ACCOUNTS")
        assertEquals(listOf(ACCOUNTS), one.remove(ACCOUNTS).tabs)
        assertEquals(listOf(ACCOUNTS), one.move(ACCOUNTS, -1).tabs)
    }

    @Test fun legacyBackupPinMovesUnderPhotosWithoutReorderingOtherPins() {
        assertEquals("CHAT,FILES,PHOTOS", DockLayout.decode("CHAT,PHOTO_BACKUP,FILES,PHOTOS").encode())
        assertEquals("CHAT,PHOTOS,FILES", DockLayout.decode("CHAT,PHOTO_BACKUP,FILES").encode())
        assertEquals("PHOTOS", DockLayout.decode("PHOTO_BACKUP").encode())
        assertFalse(MainTab.entries.any { it.name == "PHOTO_BACKUP" })
        assertFalse(TRANSFERS in PINNABLE_TABS)
    }
}
