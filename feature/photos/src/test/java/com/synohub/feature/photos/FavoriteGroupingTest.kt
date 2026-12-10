package com.synohub.feature.photos

import org.junit.Assert.assertEquals
import org.junit.Test

class FavoriteGroupingTest {
    @Test fun foldersWithMatchingNamesStaySeparateAndMissingPathsHaveTheirOwnGroup() {
        val rows = groupedFavoriteRows(
            listOf(photo(1, "/A/Trip", 500), photo(2, "/B/Trip", 900), photo(3, null, 100),
                photo(4, "/", 50), photo(5, "/A/Trip/", 700)),
            FavoriteGrouping.FOLDER
        )
        val headings = rows.filterIsInstance<FavoriteGridRow.Heading>()
        assertEquals(listOf("/A", "/B"), headings.filter { it.label == "Trip" }.map { it.parent })
        assertEquals(4, headings.map { it.key }.distinct().size)
        val tiles = rows.filterIsInstance<FavoriteGridRow.Tile>()
        assertEquals(listOf(4L, 5L, 1L, 2L, 3L), tiles.map { it.photo.id })
        assertEquals(tiles.indices.toList(), tiles.map { it.index })
    }

    @Test fun datesAreGroupedByDayWithNewestFirstAndUnknownLast() {
        val rows = groupedFavoriteRows(
            listOf(photo(1, "/A", 0), photo(2, "/B", 86_401), photo(3, "/C", 86_410), photo(4, "/A", 42)),
            FavoriteGrouping.DATE
        )
        assertEquals(3, rows.filterIsInstance<FavoriteGridRow.Heading>().size)
        assertEquals(listOf(3L, 2L, 4L, 1L), rows.filterIsInstance<FavoriteGridRow.Tile>().map { it.photo.id })
    }

    private fun photo(id: Long, folder: String?, time: Long) = PhotoItem(
        id, "$id.jpg", 0, time, "photo", "", 0, PhotoSpace.PERSONAL, folder = folder
    )
}
