package com.synohub.feature.photos

import org.junit.Assert.assertEquals
import org.junit.Test

class PhotoViewerReturnTest {
    private fun photo(id: Long, space: PhotoSpace = PhotoSpace.PERSONAL) =
        PhotoItem(id, "$id.jpg", 1, 1, "photo", "", 0, space)

    @Test fun finalPhotoUsesCurrentSortAndCountsDateHeaders() {
        val target = photo(2)
        val grid = listOf("day A", photo(4), "day B", photo(3), target.copy(filename = "renamed.jpg"), photo(1))
        assertEquals(4, photoReturnIndex(grid, target) { it as? PhotoItem })
        assertEquals(1, photoReturnIndex(grid.reversed(), target) { it as? PhotoItem })
    }

    @Test fun foldersAndStatusRowsAreCountedOnlyForExistingMedia() {
        val rows = listOf(photo(2), photo(1))
        assertEquals(7, photoReturnIndex(rows, photo(1), leading = 6) { it })
        assertEquals(-1, photoReturnIndex(rows, photo(1, PhotoSpace.SHARED), leading = 6) { it })
        assertEquals(-1, photoReturnIndex(rows, photo(7), leading = 6) { it })
    }
}
