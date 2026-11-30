package com.synohub.feature.photos

import com.synohub.core.dsm.DsmException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class PhotoDiscoveryTest {
    @Test fun categoryCatalogAndManagementUseServerIdsAndChosenSpace() {
        val ids = discoveryCategoryIds(Json.parseToJsonElement("""{"list":[{"id":"recently_added"},{"id":"person"},{"id":"video"}]}""").jsonObject)
        assertEquals(listOf("recently_added", "person", "video"), ids)
        val source = DiscoveryGroup(3, "甲", 2, null, "person", "", "甲", true)
        val target = source.copy(id = 9, title = "乙", name = "乙")
        for (space in PhotoSpace.entries) {
            val rename = discoveryWrite(space, DiscoveryCategory.PEOPLE, DiscoveryEdit.Rename(source, " 新名 "))
            assertEquals("${space.apiPrefix}.Browse.Person", rename.api)
            assertEquals("set", rename.method)
            assertEquals(mapOf("id" to "3", "name" to "新名"), rename.params)
            val merge = discoveryWrite(space, DiscoveryCategory.PEOPLE, DiscoveryEdit.Merge(source, target))
            assertEquals("merge", merge.method)
            assertEquals(mapOf("target_id" to "9", "merged_id" to "[3]", "name" to "乙"), merge.params)
            val hide = discoveryWrite(space, DiscoveryCategory.PEOPLE, DiscoveryEdit.Visibility(source))
            assertEquals("show", hide.method)
            assertEquals(mapOf("id" to "[3]", "show" to "false"), hide.params)
            val restore = discoveryWrite(space, DiscoveryCategory.CONCEPTS, DiscoveryEdit.Visibility(source.copy(visible = false)))
            assertEquals("${space.apiPrefix}.Browse.Concept", restore.api)
            assertEquals("set_visibility", restore.method)
            assertEquals(mapOf("id" to "[3]", "visibility" to "true"), restore.params)
        }
        assertThrows(IllegalArgumentException::class.java) {
            discoveryWrite(PhotoSpace.PERSONAL, DiscoveryCategory.PEOPLE, DiscoveryEdit.Merge(source, source))
        }
    }
    @Test fun categoriesAndMediaUseTheSelectedLibraryAndSupportPaging() {
        for (space in PhotoSpace.entries) {
            for ((category, filter) in mapOf(
                DiscoveryCategory.PEOPLE to "person_id", DiscoveryCategory.CONCEPTS to "concept_id",
                DiscoveryCategory.TAGS to "general_tag_id", DiscoveryCategory.PLACES to "geocoding_id"
            )) {
                val list = discoveryRequest(space, category, null, 48, 48)
                assertEquals("${space.apiPrefix}.Browse.${category.browse}", list.api)
                assertEquals("48", list.params["offset"])
                assertEquals("48", list.params["limit"])
                assertFalse(list.params.containsKey(filter))
                val drill = discoveryRequest(space, category, 17, 96, 48)
                assertEquals("${space.apiPrefix}.Browse.Item", drill.api)
                assertEquals("17", drill.params[filter])
                assertEquals("96", drill.params["offset"])
            }
            val video = discoveryRequest(space, DiscoveryCategory.VIDEOS, null, 0, 48)
            assertEquals("video", video.params["type"])
            assertEquals("${space.apiPrefix}.Browse.Item", video.api)
            val recent = discoveryRequest(space, DiscoveryCategory.RECENT, null, 0, 48)
            assertEquals("${space.apiPrefix}.Browse.RecentlyAdded", recent.api)
            assertFalse(recent.params.containsKey("type"))
        }
    }

    @Test fun groupCoversRespectFaceAndUnitThumbnailIds() {
        fun group(body: String, type: DiscoveryCategory) = parseDiscoveryGroups(
            Json.parseToJsonElement("""{"list":[$body]}""").jsonObject, type).single()
        val unnamed = group("""{"id":12,"name":"","item_count":5,"additional":{"thumbnail":{"cache_key":"face-12"}}}""", DiscoveryCategory.PEOPLE)
        assertEquals("未命名人物 #12", unnamed.title)
        assertEquals(12L, unnamed.coverId)
        assertEquals("person", unnamed.coverType)
        assertEquals(5, unnamed.count)
        val tag = group("""{"id":13,"name":"海岸","additional":{"thumbnail":{"unit_id":99,"cache_key":"cover-99"}}}""", DiscoveryCategory.TAGS)
        assertEquals("海岸", tag.title)
        assertEquals(99L, tag.coverId)
        assertEquals("unit", tag.coverType)
        assertEquals("cover-99", tag.cacheKey)
        val place = group("""{"id":14,"country":"中国","first_level":"浙江","name":""}""", DiscoveryCategory.PLACES)
        assertEquals("中国 · 浙江", place.title)
        assertNull(place.coverId)
    }

    @Test fun noResultsMalformedResponsesAndPermissionDeniedAreDistinct() {
        val kind = DiscoveryCategory.CONCEPTS
        assertTrue(parseDiscoveryGroups(Json.parseToJsonElement("""{"list":[]}""").jsonObject, kind).isEmpty())
        assertThrows(IllegalStateException::class.java) { parseDiscoveryGroups(Json.parseToJsonElement("{}").jsonObject, kind) }
        val message = discoveryError(DsmException.fromCode(801), PhotoSpace.SHARED, kind)
        assertTrue(message.contains("权限") && message.contains("共享空间") && message.contains("主题"))
        assertFalse(discoveryError(DsmException.fromCode(902), PhotoSpace.PERSONAL, DiscoveryCategory.PEOPLE).contains("权限"))
    }
}
