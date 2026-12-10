package com.synohub.core.dsm

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadPathSanitizerTest {
    @Test
    fun sanitizeRelativeSubfolderStripsDotSegmentsAndSeparators() {
        assertEquals(
            listOf("Photos", "2026", "Trip"),
            sanitizeRelativeSubfolder("/Photos\\2026/.././Trip/")
        )
        assertEquals(emptyList<String>(), sanitizeRelativeSubfolder("///../."))
    }

    @Test
    fun sanitizeDownloadFileNameKeepsBaseNameAndFallsBackOnEmpty() {
        assertEquals("report.pdf", sanitizeDownloadFileName("/folder/sub\\report.pdf"))
        assertEquals("download", sanitizeDownloadFileName(".."))
        assertEquals("download", sanitizeDownloadFileName("   "))
    }

    @Test
    fun formatDownloadDisplayPathUsesCustomRootOrDefaultsToDownloads() {
        assertEquals(
            "NASBackup/Holiday/Beach/sunset.jpg",
            formatDownloadDisplayPath("NASBackup", "Holiday/Beach", "sunset.jpg")
        )
        assertEquals(
            "NASBackup/sunset.jpg",
            formatDownloadDisplayPath("NASBackup", "", "sunset.jpg")
        )
        assertEquals(
            "Downloads/SynoHub/sunset.jpg",
            formatDownloadDisplayPath(null, "", "sunset.jpg")
        )
    }

    @Test
    fun clampMaxConcurrentDownloadsEnforcesBounds() {
        assertEquals(1, clampMaxConcurrentDownloads(0))
        assertEquals(1, clampMaxConcurrentDownloads(-5))
        assertEquals(3, clampMaxConcurrentDownloads(3))
        assertEquals(8, clampMaxConcurrentDownloads(8))
        assertEquals(8, clampMaxConcurrentDownloads(25))
    }

    @Test
    fun pendingDownloadBackwardCompatibleJsonDecodesLegacyAndSafFields() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val legacyJson = """
            {
              "id":"abc-123",
              "account":"acct",
              "name":"movie.mkv",
              "subfolder":"SynoHub",
              "operation":"FILES",
              "source":{"api":"SYNO.FileStation.Download","version":2,"method":"download","params":{"path":"/v/movie.mkv","mode":"download"}},
              "expected":1024
            }
        """.trimIndent()
        val legacy = json.decodeFromString(PendingDownload.serializer(), legacyJson)
        assertNull(legacy.targetTreeUri)
        assertNull(legacy.targetDisplayRoot)

        val safRecord = legacy.copy(
            targetTreeUri = "content://com.android.externalstorage.documents/tree/primary%3ADownload%2FNAS",
            targetDisplayRoot = "Download/NAS"
        )
        val roundTripped = json.decodeFromString(
            PendingDownload.serializer(),
            json.encodeToString(PendingDownload.serializer(), safRecord)
        )
        assertEquals(safRecord.targetTreeUri, roundTripped.targetTreeUri)
        assertEquals("Download/NAS", roundTripped.targetDisplayRoot)
    }
}
