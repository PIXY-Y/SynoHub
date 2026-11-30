package com.synohub.feature.photos

import com.synohub.core.dsm.str
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class PlacesAndStacksTest {
    private fun data(s:String) = Json.parseToJsonElement(s).jsonObject

    @Test fun mapUsesOnlyActualValidCoordinatesAndNeverSubstitutesAddressOnlyRecords() {
        val points = parseGeoPhotos(data("""{"list":[
            {"id":1,"additional":{"address":{"country":"测试"}}},
            {"id":2,"additional":{"gps":{"latitude":92,"longitude":11}}},
            {"id":3,"additional":{"gps":{"latitude":0}}},
            {"id":4,"additional":{"gps":{"latitude":0,"longitude":0}}},
            {"id":5,"additional":{"gps":{"latitude":29.123,"longitude":119.48},"address":{"country":"测试","second_level":"示例"}}},
            {"id":6,"additional":{"gps":{"latitude":29.124,"longitude":119.481},"address":{"country":"测试","second_level":"示例"}}}
        ]}"""), PhotoSpace.SHARED)
        assertEquals(listOf(4L,5L,6L), points.map { it.item.id })
        assertEquals(.5f,points[0].point.x,0f)
        assertEquals(.5f,points[0].point.y,0f)
        assertEquals(listOf(5L,6L),geoBuckets(points).first().map { it.item.id })
        assertEquals("测试 · 示例",points[1].label)
        assertEquals(PhotoSpace.SHARED, points[2].item.space)
    }

    @Test fun stackGroupIdsAndMediaIdsAreDistinctAndUnstackDoesNotDeleteOriginals() {
        for (space in PhotoSpace.entries) {
            val stack = parseStacks(data("""{"list":[{"id":5,"filename":"cover.jpg","similar":{"id":14,"top_pick":5,"item_id":[5,9]}}]}"""),space).single()
            assertEquals(space,stack.cover.space)
            assertEquals(listOf(5L,9L),stack.members)
            assertEquals(AlbumCall("${space.apiPrefix}.Browse.Similar","set_top_pick",mapOf("id" to "14","item_id" to "9")),stackMutation(space, stack,9))
            assertEquals(AlbumCall("${space.apiPrefix}.Browse.Similar","ungroup",mapOf("id" to "[14]")),stackMutation(space, stack,null))
            assertThrows(IllegalArgumentException::class.java) { stackMutation(space,stack,19) }
        }
    }

    @Test fun missingOrMismatchedGroupIsNotMistakenForAnEmptyLibrary() {
        assertTrue(parseStacks(data("""{"list":[]}"""),PhotoSpace.PERSONAL).isEmpty())
        assertThrows(IllegalStateException::class.java) { parseStacks(data("{}"), PhotoSpace.PERSONAL) }
        assertThrows(IllegalStateException::class.java) {
            parseStacks(data("""{"list":[{"id":5,"similar":{"id":14,"top_pick":99,"item_id":[5,9]}}]}"""),PhotoSpace.SHARED)
        }
    }
}
