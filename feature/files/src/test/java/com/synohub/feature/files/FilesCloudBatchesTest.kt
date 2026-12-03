package com.synohub.feature.files

import org.junit.Assert.*
import org.junit.Test

class FilesCloudBatchesTest {
    private val nas = listOf(DriveRoot("SynoHubDrive","/NAS"), DriveRoot("video","/NAS/video"))
    @Test fun authoritativeSharesAndSearchParents() {
        assertEquals(listOf(DriveBatch("/NAS/video/a",listOf("sample","two")), DriveBatch("/NAS/incoming",listOf("report"))),
            filesCloudBatches(listOf("/video/a/sample","/SynoHubDrive/incoming/report","/video/a/two","/video/a/sample"), nas))
    }
    @Test fun neverReinterpretHomeHiddenSharesOrShadowedPaths() {
        listOf("/home/me.txt", "/homes/A/me.txt","/video2/me.txt","/SynoHubDrive/video/other","/video/../cross","/video","relative/x")
            .forEach { p -> assertTrue(p,runCatching { filesCloudBatches(listOf("/video/a/valid",p),nas) }.isFailure) }
    }
    @Test fun rejectAmbiguousNamesBeforeAnyCopy() {
        assertTrue(runCatching { filesCloudBatches(listOf("/video/a/x","/video/b/x"),nas) }.isFailure)
    }
    @Test fun directFileStationCapabilityKeepsExactDsmPathsWithoutLocalMounts() {
        assertEquals(listOf(DriveBatch("/home/Photos",listOf("a.jpg")), DriveBatch("/team/docs",listOf("b"))),
            filesCloudBatches(listOf("/home/Photos/a.jpg","/team/docs/b"),emptyList(),fileStationSource=true))
    }
}
