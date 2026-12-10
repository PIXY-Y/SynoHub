package com.synohub.feature.photos

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoPagingTest {
    private fun photo(id: Long, space: PhotoSpace = PhotoSpace.PERSONAL, filename: String = "$id.jpg") =
        PhotoItem(id, filename, 100, 0, "photo", "", 0, space)

    @Test fun viewerAppendsNewIdentitiesWithoutReorderingViewedPhotos() {
        val first = photo(1)
        val current = photo(2)
        val renamed = first.copy(filename = "renamed.jpg")
        val next = photo(3)
        val differentSpace = photo(1, PhotoSpace.SHARED)
        val updated = extendViewerPhotos(
            listOf(first, current),
            listOf(next, renamed, next, differentSpace)
        )
        assertEquals(listOf(renamed, current, next, differentSpace), updated)
        assertEquals(4, updated.map(PhotoItem::viewerIdentity).toSet().size)
    }

    @Test fun watcherStartsBeforeLastItemAndNeverFromHeaderOrFooterIndices() {
        assertFalse(nearPhotoPageEnd(54, 60, PHOTO_VIEWER_PREFETCH))
        assertTrue(nearPhotoPageEnd(55, 60, PHOTO_VIEWER_PREFETCH))
        assertTrue(nearPhotoPageEnd(59, 60, PHOTO_VIEWER_PREFETCH))
        assertFalse(nearPhotoPageEnd(-1, 60, PHOTO_VIEWER_PREFETCH))
        assertFalse(nearPhotoPageEnd(60, 60, PHOTO_VIEWER_PREFETCH))
        assertTrue(nearPhotoPageEnd(-1, 0, PHOTO_VIEWER_PREFETCH))
    }

    @Test fun nextOffsetUsesRawCountAndRepeatedPageStopsAutomaticRequests() = runTest {
        val pages = LibraryListing<Int>(pageSize = 3)
        pages.load { offset -> assertEquals(0, offset); listOf(1, 2, 2) }
        assertEquals(listOf(1, 2), pages.rows)
        assertTrue(pages.more)
        pages.requestMore()
        pages.requestMore()
        assertEquals(1, pages.request)
        pages.load { offset -> assertEquals(3, offset); listOf(1, 2, 2) }
        assertFalse(pages.more)
        pages.requestMore()
        assertEquals(1, pages.request)
    }

    @Test fun errorsRequireManualRetryAndEmptyResponseFinishesPaging() = runTest {
        val pages = LibraryListing<Int>(pageSize = 2)
        pages.load { listOf(10, 20) }
        pages.requestMore()
        pages.load { offset -> assertEquals(2, offset); error("temporary failure") }
        assertEquals("temporary failure", pages.error)
        pages.requestMore()
        assertEquals(1, pages.request)
        pages.requestMore(retry = true)
        pages.requestMore(retry = true)
        assertEquals(2, pages.request)
        pages.load { offset -> assertEquals(2, offset); emptyList() }
        assertEquals(listOf(10, 20), pages.rows)
        assertFalse(pages.more)
        assertNull(pages.error)
    }
}
