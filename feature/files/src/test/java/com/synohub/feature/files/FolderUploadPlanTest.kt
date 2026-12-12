package com.synohub.feature.files

import org.junit.Assert.assertEquals
import org.junit.Test

class FolderUploadPlanTest {
    @Test
    fun sanitizeUploadRelativePathDropsDotTraversalAndEmptySegments() {
        assertEquals(
            listOf("Camera", "2026", "Trip"),
            sanitizeUploadRelativePath("/../Camera/./2026\\Trip/")
        )
        assertEquals("", sanitizeUploadSegment(".."))
        assertEquals("", sanitizeUploadSegment("."))
        assertEquals("photo.jpg", sanitizeUploadSegment("a/b/photo.jpg"))
    }

    @Test
    fun joinNasFolderPathBuildsCleanTargetUnderBase() {
        assertEquals(
            "/SynoHub/Uploads/Backup/Sub",
            joinNasFolderPath("/SynoHub/Uploads/", listOf("Backup", "../Sub", "."))
        )
        assertEquals(
            "/SynoHub/Uploads",
            joinNasFolderPath("/SynoHub/Uploads", emptyList())
        )
        assertEquals("", joinNasFolderPath("/", listOf("a")))
    }

    @Test
    fun resolveUploadDestinationPrefersExplicitOverrideOverCurrentFolder() {
        assertEquals("/Media/Movies", resolveUploadDestination(null, "/Media/Movies"))
        assertEquals("/Media/Movies", resolveUploadDestination("  ", "/Media/Movies"))
        assertEquals("/Photos/Inbox", resolveUploadDestination("/Photos/Inbox", "/Media/Movies"))
    }
}
