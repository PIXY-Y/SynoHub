package com.synohub.feature.photos

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class PhotoTimelineJumpTest {
    @Test fun selectedFolderPreservesSpaceAndEachParent() {
        val chain = listOf(LibraryFolder(8,"/Family"),LibraryFolder(12,"/Family/2026"))
        assertEquals("/photo/Family/2026",folderUploadPath(PhotoSpace.SHARED,chain))
        assertEquals("/home/Photos",folderUploadPath(PhotoSpace.PERSONAL, emptyList()))
    }

    @Test fun conditionalAlbumsPreserveSpaceAndUseSelectedIdsAndUtcDateLimit() {
        val original = Json.parseToJsonElement("""{"user_id":0,"person":[1],"keyword":["留着"],"camera":[4]}""").jsonObject
        val time = albumTimeRange("2026-01-01","2026-01-01")!!
        val advanced = PhotoFilters(mapOf("person" to listOf(JsonPrimitive(2),JsonPrimitive(3)), "time" to listOf(time)))
        val condition = withAlbumFilters(original,advanced,setOf("person"))
        assertEquals("and",condition.getValue("person_policy").toString().trim('"'))
        assertEquals("[2,3]",condition["person"].toString())
        assertEquals("0",condition["user_id"].toString())
        assertEquals(original["keyword"],condition["keyword"])
        assertEquals(null,condition["camera"])
        assertEquals(86399L, time.getValue("end_time").toString().toLong()-time.getValue("start_time").toString().toLong())
    }
    @Test fun captureDateMatchesNasIndexEvenAcrossLocalMidnight() {
        val item = PhotoItem(1,"image.jpg",100,java.time.Instant.parse("2026-11-28T22:40:00Z").epochSecond,"photo","",0,PhotoSpace.SHARED)
        assertEquals("2026年11月28日", item.dateGroupLabel())
    }

    @Test fun quickFilterKeepsServerIdentifiersAndCaptureDateBounds() {
        val opts = quickChoices(Json.parseToJsonElement("""{"rating":[0,5],"camera":[{"id":4,"name":"Example Camera"}],"time":[{"year":2025,"month":8,"start_time":1,"end_time":10}]}""").jsonObject)
        assertEquals("未评级", opts.getValue("rating").first().title)
        assertEquals(JsonPrimitive(4), opts.getValue("camera").single().value)
        val query = PhotoFilters(mapOf("camera" to listOf(opts.getValue("camera").first().value),
            "time" to listOf(opts.getValue("time").first().value))).query(TimelineMedia.VIDEO)
        assertEquals("[1,5]",query["item_type"])
        assertEquals("[4]",query["camera"])
        assertEquals("""[{"start_time":1,"end_time":10}]""",query["time"])
    }
    @Test fun splitDaysCountOnceAcrossSectionsAndYearBoundary() {
        val fixture = """{"section":[{"offset":0,"limit":132,"list":[{"year":2026,"month":1,"day":1,"item_count":263}]},
            {"offset":132,"limit":131,"list":[{"year":2026,"month":1,"day":1,"item_count":263}]},
            {"offset":0,"limit":9,"list":[{"year":2025,"month":12,"day":31,"item_count":7},{"year":2025,"month":9,"day":2,"item_count":2}]}]}"""
        val days = timelineDays(Json.parseToJsonElement(fixture).jsonObject)
        assertEquals(listOf(0, 263, 270), days.map { it.offset })
        assertEquals(LocalDate.of(2025, 9, 2), days.last().date)
        assertEquals(emptyList<TimelineDay>(), timelineDays(Json.parseToJsonElement("""{"section":[]}""").jsonObject))
    }
}
