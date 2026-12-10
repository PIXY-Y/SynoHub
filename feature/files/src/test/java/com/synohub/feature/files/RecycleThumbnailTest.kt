package com.synohub.feature.files

import com.synohub.core.dsm.DsmApiRegistry
import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.DsmSessionManager
import com.synohub.core.dsm.ProfileRepository
import com.synohub.core.dsm.ServerProfile
import com.synohub.core.player.PhotoThumbnailModel
import com.synohub.core.player.VideoPosterModel
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecycleThumbnailTest {
    private val validId = "0123456789abcdef0123456789abcdef"
    private val base = "https://nas.example:5001"

    private fun fakeRepo(): FileStationRepository {
        val registry = DsmApiRegistry().apply {
            loadFromJson(
                """{"success":true,"data":{""" +
                    """"SYNO.FileStation.Thumb":{"path":"entry.cgi","maxVersion":2},""" +
                    """"SYNO.FileStation.Download":{"path":"entry.cgi","maxVersion":2}""" +
                    """}}"""
            )
        }
        val store = object : ProfileRepository {
            override val profileFlow = MutableStateFlow<ServerProfile?>(null)
            override fun load() = profileFlow.value
            override fun save(profile: ServerProfile) { profileFlow.value = profile }
            override fun clear() { profileFlow.value = null }
        }
        val session = DsmSessionManager(store, registry, { base }, { error("Unexpected HTTP") })
        return FileStationRepository(DsmClient(registry, session, { base }, { error("Unexpected HTTP") }))
    }

    @Test
    fun recycleStoredPathValidatesCentralStorageAndEntryIdentity() {
        assertEquals(
            "/SynoHub/回收站/$validId/vacation.jpg",
            recycleStoredPath(validId, "vacation.jpg", centralStorage = true)
        )
        assertNull(recycleStoredPath(validId, "vacation.jpg", centralStorage = false))
        assertNull(recycleStoredPath("row-1", "vacation.jpg", centralStorage = true))
        assertNull(recycleStoredPath(validId.uppercase(), "vacation.jpg", centralStorage = true))
        assertNull(recycleStoredPath(validId, "nested/vacation.jpg", centralStorage = true))
        assertNull(recycleStoredPath(validId, "..", centralStorage = true))
        assertNull(recycleStoredPath(validId, ".", centralStorage = true))
        assertNull(recycleStoredPath(validId, "", centralStorage = true))
    }

    @Test
    fun recycleThumbnailModelBuildsMediaModelsAndSkipsNonMediaOrUnready() {
        val repo = fakeRepo()
        val expectedPath = "/SynoHub/回收站/$validId/photo.webp"

        val imageModel = recycleThumbnailModel(
            repo = repo,
            item = Recycled(validId, "photo.webp", "/home/Photos/photo.webp", 1700000000L, ready = true, isDir = false, sizeBytes = 4096L),
            centralStorage = true,
            size = "medium",
            baseUrl = base
        ) as PhotoThumbnailModel
        assertEquals("SYNO.FileStation.Thumb", imageModel.serverThumbnail?.toHttpUrl()?.queryParameter("api"))
        assertEquals(expectedPath, imageModel.serverThumbnail?.toHttpUrl()?.queryParameter("path"))
        assertEquals(expectedPath, imageModel.originalUrl.toHttpUrl().queryParameter("path"))

        val videoModel = recycleThumbnailModel(
            repo = repo,
            item = Recycled(validId, "clip.mp4", "/video/clip.mp4", 1700000001L, ready = true, isDir = false, sizeBytes = 99999L),
            centralStorage = true,
            size = "medium",
            baseUrl = base
        ) as VideoPosterModel
        assertEquals("/SynoHub/回收站/$validId/clip.mp4", videoModel.serverThumbnail?.toHttpUrl()?.queryParameter("path"))
        assertEquals("/SynoHub/回收站/$validId/clip.mp4", videoModel.streamUrl.toHttpUrl().queryParameter("path"))

        assertNull(
            recycleThumbnailModel(
                repo,
                Recycled(validId, "album", "/home/Photos/album", 1700000002L, ready = true, isDir = true, sizeBytes = 0L),
                centralStorage = true,
                size = "medium",
                baseUrl = base
            )
        )
        assertNull(
            recycleThumbnailModel(
                repo,
                Recycled(validId, "report.pdf", "/docs/report.pdf", 1700000003L, ready = true, isDir = false, sizeBytes = 512L),
                centralStorage = true,
                size = "medium",
                baseUrl = base
            )
        )
        assertNull(
            recycleThumbnailModel(
                repo,
                Recycled(validId, "photo.webp", "/home/Photos/photo.webp", 1700000004L, ready = false, isDir = false, sizeBytes = 4096L),
                centralStorage = true,
                size = "medium",
                baseUrl = base
            )
        )
        assertNull(
            recycleThumbnailModel(
                repo,
                Recycled(validId, "photo.webp", "/home/Photos/photo.webp", 1700000005L, ready = true, isDir = false, sizeBytes = 4096L),
                centralStorage = false,
                size = "medium",
                baseUrl = base
            )
        )
    }

    @Test
    fun recycleGridColumnsScalesAcrossFoldableWidths() {
        assertEquals(2, recycleGridColumns(380))
        assertEquals(3, recycleGridColumns(640))
        assertEquals(4, recycleGridColumns(900))
    }

    @Test
    fun recycleFileExtensionLabelExtractsShortUppercaseExtensionsOnly() {
        assertEquals("PDF", recycleFileExtensionLabel("report.pdf", isDir = false))
        assertEquals("GZ", recycleFileExtensionLabel("archive.tar.gz", isDir = false))
        assertNull(recycleFileExtensionLabel("report.pdf", isDir = true))
        assertNull(recycleFileExtensionLabel("README", isDir = false))
        assertNull(recycleFileExtensionLabel(".hidden", isDir = false))
        assertNull(recycleFileExtensionLabel("backup.torrent", isDir = false))
    }
}
