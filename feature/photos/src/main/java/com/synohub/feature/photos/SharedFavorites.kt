package com.synohub.feature.photos

import com.synohub.core.dsm.*
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.IOException

// This exact tag in /photo is the common marker. Its ID belongs to the current NAS only.
internal const val SHARED_FAVORITE_TAG = "SynoHub 共同收藏"
private const val TEAM_TAGS = "SYNO.FotoTeam.Browse.GeneralTag"
private const val TEAM_ITEMS = "SYNO.FotoTeam.Browse.Item"

private fun JsonArray.markerId(): Long? = filterIsInstance<JsonObject>()
    .firstOrNull { it.str("name") == SHARED_FAVORITE_TAG }?.let {
        it.longVal("id").takeIf { id -> id > 0 } ?: throw IOException(bi("群晖未返回共同收藏标签编号", "The NAS did not return the shared favorites tag ID"))
    }

private suspend fun PhotosRepository.sharedMarker(): Long? {
    var offset = 0
    do {
        val rows = client.get(TEAM_TAGS, 2, "list", mapOf("offset" to offset.toString(), "limit" to "100"))
            .arr("list") ?: throw IOException(bi("群晖未返回共享标签列表", "The NAS did not return the list of shared tags"))
        rows.markerId()?.let { return it }
        offset += rows.size
    } while (rows.size == 100)
    return null
}

internal suspend fun PhotosRepository.favoritePage(space: PhotoSpace, offset: Int, limit: Int): List<PhotoItem> {
    if (space == PhotoSpace.PERSONAL) return nativeFavoritePage(space, offset, limit)
    val marker = sharedMarker() ?: return emptyList()
    val request = discoveryRequest(space, DiscoveryCategory.TAGS, marker, offset, limit)
    return parsePhotoItems(client.get(request.api, request.version, "list",
        request.params + mapOf("sort_by" to "takentime", "sort_direction" to "desc")), space)
}

/** DSM returns unsuccessful IDs in error_list. Keep acknowledged chunks if a later request fails. */
internal suspend fun PhotosRepository.removeFavorites(items: List<PhotoItem>): Set<Long> {
    val space = items.firstOrNull()?.space ?: return emptySet()
    if (items.any { it.space != space || it.receivedAlbum }) throw IOException(bi("只能移除同一个空间内的收藏", "Select favorites from a single space"))
    val ids = items.mapTo(linkedSetOf()) { it.id }
    val shared = space == PhotoSpace.SHARED
    val marker = if (shared) sharedMarker() ?: return ids else null
    val removed = mutableSetOf<Long>()
    for (chunk in ids.chunked(if (shared) 50 else 100)) {
        val idArray = chunk.joinToString(",", "[", "]")
        try {
            val data = if (shared) client.post(TEAM_ITEMS, 7, "remove_tag", mapOf("id" to idArray, "tag" to "[$marker]"))
                else client.post("${space.apiPrefix}.Browse.Item", 7, "set_favorite", mapOf("id" to idArray, "favorite" to "false"))
            // The native set_favorite can acknowledge the whole request with an empty object.
            val errors = if (!shared && "error_list" !in data) emptyList() else {
                val values = data.arr("error_list") ?: throw IOException(bi("群晖未返回逐项取消结果", "The NAS did not return a result for each item"))
                values.map { (it as? JsonPrimitive)?.longOrNull?.takeIf(chunk::contains)
                    ?: throw IOException(bi("群晖返回了未知的收藏项目", "The NAS returned an unrecognized favorite item")) }
            }
            removed.addAll(chunk - errors.toSet())
        } catch (e: IOException) {
            if (removed.isEmpty()) throw e else break
        } catch (e: DsmException) {
            if (removed.isEmpty()) throw e else break
        }
    }
    return removed
}

internal suspend fun PhotosRepository.setSharedFavorite(item: PhotoItem, value: Boolean) {
    // Item APIs take the library item ID; thumbnail.unit_id is for media requests only.
    val tags = client.get(TEAM_ITEMS, 7, "get_tag", mapOf("id" to "[${item.id}]"))
        .arr("intersection") ?: throw IOException(bi("群晖未返回照片标签", "The NAS did not return the photo tags"))
    val current = tags.markerId()
    if (value == (current != null)) return
    val marker = current ?: sharedMarker() ?: client.post(TEAM_TAGS, 2, "create",
        mapOf("name" to JsonPrimitive(SHARED_FAVORITE_TAG).toString())).obj("tag")?.let {
        it.longVal("id").takeIf { id -> id > 0 && it.str("name") == SHARED_FAVORITE_TAG }
    } ?: throw IOException(bi("群晖未返回共同收藏标签", "The NAS did not return the shared favorites tag"))
    val reply = client.post(TEAM_ITEMS, 7, if (value) "add_tag" else "remove_tag",
        mapOf("id" to "[${item.id}]", "tag" to "[$marker]"))
    val errors = reply.arr("error_list") ?: throw IOException(bi("群晖未返回共同收藏的保存结果", "The NAS did not return the shared favorites save result"))
    if (errors.isNotEmpty()) throw IOException(bi("群晖未保存这张照片的共同收藏，请检查共享空间的编辑权限", "The NAS did not save this shared favorite. Check your editing permissions for Shared Space."))
}
