package com.synohub.feature.photos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class PhotoIndexScrubberTest {

    @Test fun mergeTimelineIndexAddsNewLoadedDateAndRecomputesOffsets() {
        val dec09 = LocalDate.of(2026, 12, 9)
        val dec08 = LocalDate.of(2026, 12, 8)
        val dec10 = LocalDate.of(2026, 12, 10)
        val serverDays = listOf(
            TimelineDay(dec09, count = 4, offset = 0),
            TimelineDay(dec08, count = 3, offset = 4)
        )
        val loaded = listOf(
            photo(1, dec10, folder = "/DCIM"),
            photo(2, dec10, folder = "/DCIM"),
            photo(3, dec09, folder = "/DCIM")
        )

        val merged = mergeTimelineIndex(serverDays, loaded)
        assertEquals(listOf(dec10, dec09, dec08), merged.map { it.date })
        assertEquals(listOf(2, 4, 3), merged.map { it.count })
        assertEquals(listOf(0, 2, 6), merged.map { it.offset })
    }

    @Test fun mergeTimelineIndexBumpsExistingDayWhenLoadedCountExceedsServerCache() {
        val dec09 = LocalDate.of(2026, 12, 9)
        val dec08 = LocalDate.of(2026, 12, 8)
        val serverDays = listOf(
            TimelineDay(dec09, count = 1, offset = 0),
            TimelineDay(dec08, count = 5, offset = 1)
        )
        val loaded = listOf(
            photo(1, dec09),
            photo(2, dec09),
            photo(3, dec09)
        )

        val merged = mergeTimelineIndex(serverDays, loaded)
        assertEquals(listOf(3, 5), merged.map { it.count })
        assertEquals(listOf(0, 3), merged.map { it.offset })
    }

    @Test fun buildTimelineIndexEntriesMapsLoadedAndUnloadedDaysRespectingHeaderOffset() {
        val dec10 = LocalDate.of(2026, 12, 10)
        val dec05 = LocalDate.of(2026, 12, 5)
        val mergedDays = listOf(
            TimelineDay(dec10, count = 1, offset = 0),
            TimelineDay(dec05, count = 2, offset = 1)
        )
        val p1 = photo(1, dec10)
        val grouped = listOf<Any>(p1.dateGroupLabel(), 0 to p1)

        val entries = buildTimelineIndexEntries(mergedDays, grouped, headerOffset = 1, isAlbum = false)
        assertEquals(2, entries.size)
        assertEquals(1, entries[0].gridIndex)
        assertNull(entries[0].timelineDay)
        assertNull(entries[1].gridIndex)
        assertEquals(dec05, entries[1].timelineDay?.date)
    }

    @Test fun buildFavoriteIndexEntriesPreservesFolderOrderIndicesAndParents() {
        val dec10 = LocalDate.of(2026, 12, 10)
        val rows = groupedFavoriteRows(
            listOf(
                photo(1, dec10, folder = "/Alpha/Trip"),
                photo(2, dec10, folder = "/Beta/Trip"),
                photo(3, dec10, folder = "/Gamma")
            ),
            FavoriteGrouping.FOLDER
        )
        val entries = buildFavoriteIndexEntries(rows)
        assertEquals(listOf("Trip", "Trip", "Gamma"), entries.map { it.label })
        assertEquals(listOf("/Alpha", "/Beta", null), entries.map { it.subtitle })
        assertEquals(listOf(0, 2, 4), entries.map { it.gridIndex })
    }

    private fun photo(id: Long, date: LocalDate, folder: String? = null) = PhotoItem(
        id = id,
        filename = "$id.jpg",
        filesize = 100L,
        timeEpochSec = date.atStartOfDay(ZoneOffset.UTC).toEpochSecond() + 3600L,
        type = "photo",
        cacheKey = "",
        durationSec = 0,
        space = PhotoSpace.PERSONAL,
        folder = folder
    )
}
