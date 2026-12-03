package com.synohub.feature.files

import com.synohub.core.dsm.AppLanguage
import com.synohub.core.dsm.AppLocale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SynologyFolderAnnotationTest {

    @Before
    fun setZh() {
        AppLocale.update(AppLanguage.ZH)
    }

    @After
    fun resetLocale() {
        AppLocale.update(AppLanguage.ZH)
    }

    @Test
    fun officialTopLevelSharesHaveConciseAnnotations() {
        val shares = listOf(
            "home", "homes", "photo", "music", "video",
            "docker", "web", "web_packages", "surveillance",
            "NetBackup", "ActiveBackupforBusiness",
            "SynoHubDrive", "SynoHubBT", "Downloads",
            "usbshare1", "satashare2"
        )
        shares.forEach { name ->
            val note = synologyFolderAnnotation(name = name, path = "/$name", isDir = true)
            assertTrue("Expected annotation for /$name", !note.isNullOrBlank())
        }
        assertEquals(
            "Synology Photos 个人空间照片库",
            synologyFolderAnnotation("Photos", "/home/Photos", isDir = true)
        )
    }

    @Test
    fun filesAndNestedRegularFoldersDoNotShowShareAnnotations() {
        assertNull(synologyFolderAnnotation("photo", "/photo", isDir = false))
        assertNull(synologyFolderAnnotation("photo", "/myshare/photo", isDir = true))
        assertNull(synologyFolderAnnotation("RandomShare", "/RandomShare", isDir = true))
    }
    @Test fun managedSubdirectoriesHaveNotesOnlyAtTheirActualPaths() {
        for (p in listOf("/SynoHub","/SynoHub/网盘","/SynoHub/BT","/SynoHub/回收站","/SynoHub/BT/status",
            "/SynoHubCloud","/synohub-provision")) {
            assertTrue(p,!synologyFolderAnnotation(p.substringAfterLast('/'),p,true).isNullOrBlank())
        }
        assertNull(synologyFolderAnnotation("BT","/home/BT",true))
        assertNull(synologyFolderAnnotation("网盘","/SynoHub/网盘",false))
    }
}