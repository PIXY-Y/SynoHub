package com.synohub.feature.photos

import com.synohub.core.dsm.AppLocale
import com.synohub.core.dsm.bi
import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.arr
import com.synohub.core.dsm.intVal
import com.synohub.core.dsm.longVal
import com.synohub.core.dsm.obj
import com.synohub.core.dsm.str
import com.synohub.core.network.NetworkConfig
import com.synohub.core.network.photoShareLink
import com.synohub.core.player.VideoPosterModel
import com.synohub.core.player.PhotoThumbnailModel
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

enum class PhotoSpace(val apiPrefix: String, private val zh: String, private val en: String, val uploadFolder: String) {
    PERSONAL("SYNO.Foto", "个人空间", "Personal Space", "/home/Photos"),
    SHARED("SYNO.FotoTeam", "共享空间", "Shared Space", "/photo");

    val label: String get() = bi(zh, en)
    val defaultManualUploadFolder: String get() = "$uploadFolder/PhotoLibrary"
}

internal fun parsePhotoItems(data: JsonObject, space: PhotoSpace, albumId: Long? = null): List<PhotoItem> =
    data.arr("list")?.map { el ->
        val obj = el.jsonObject
        val extra = obj.obj("additional")
        PhotoItem(
            id = obj.longVal("id"), filename = obj.str("filename"), filesize = obj.longVal("filesize"),
            timeEpochSec = obj.longVal("time"), type = obj.str("type").ifBlank { "photo" },
            cacheKey = extra?.obj("thumbnail")?.str("cache_key").orEmpty(),
            durationSec = extra?.obj("video_meta")?.intVal("duration", 0)?.div(1000) ?: 0,
            space = if (albumId == null) space else when (obj.longVal("owner_user_id", -1)) {
                0L -> PhotoSpace.SHARED
                -1L -> error(bi("Photos 未返回相册项目所属空间", "Photos did not return the item’s source space"))
                else -> PhotoSpace.PERSONAL
            },
            unitId = extra?.obj("thumbnail")?.longVal("unit_id")?.takeIf { it > 0 },
            folder = extra?.str("folder")?.takeIf { it.startsWith('/') },
            albumId = albumId
        )
    }.orEmpty()

// Keep the received-album capability out of PhotoItem.toString() / diagnostics.
class ReceivedPhotoAccess internal constructor(internal val passphrase: String)

data class PhotoItem(
    val id: Long,
    val filename: String,
    val filesize: Long,
    val timeEpochSec: Long,
    val type: String,
    val cacheKey: String,
    val durationSec: Int,
    val space: PhotoSpace,
    val unitId: Long? = null,
    val albumId: Long? = null,
    val receivedAlbum: Boolean = false,
    val allowDownload: Boolean = true,
    internal val receivedAccess: ReceivedPhotoAccess? = null,
    val folder: String? = null
) {
    val isVideo: Boolean get() = type == "video"

    fun dateGroupLabel(): String {
        if (timeEpochSec <= 0L) return bi("未知日期", "Unknown date")
        val date = Instant.ofEpochSecond(timeEpochSec)
            .atZone(ZoneOffset.UTC)
            .toLocalDate()
        return (if (AppLocale.isEnglish) EN_DATE else DATE_FORMATTER).format(date)
    }

    companion object {
        private val EN_DATE = DateTimeFormatter.ofPattern("MMM d, yyyy", java.util.Locale.ENGLISH)
        private val DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy年MM月dd日")
    }
}

data class PhotoAlbum(
    val id: Long,
    val name: String,
    val itemCount: Int,
    val coverUnitId: Long?,
    val coverCacheKey: String?,
    val space: PhotoSpace,
    val type: String = "normal"
)

// Synology Photos advertises requestFormat=JSON. A title such as 2026 or true
// must arrive as a JSON string, not a number or boolean in the DSM form.
internal fun albumNameParam(name: String): String = JsonPrimitive(name.trim()).toString()

class PhotosRepository(
    internal val client: DsmClient,
    private val networkConfig: () -> NetworkConfig = { NetworkConfig() }
) {
    internal fun shareLink(activeBase: String, serverLink: String): String? =
        networkConfig().photoShareLink(activeBase, serverLink)

    fun isPhotosAvailable(space: PhotoSpace): Boolean =
        client.isApiAvailable("${space.apiPrefix}.Browse.Item")

    suspend fun listItems(
        space: PhotoSpace,
        offset: Int,
        limit: Int = 60,
        albumId: Long? = null,
        mediaFilter: TimelineMedia = TimelineMedia.ALL,
        filters: PhotoFilters = PhotoFilters()
    ): List<PhotoItem> {
        val params = buildMap {
            put("offset", offset.toString())
            put("limit", limit.toString())
            put("additional", if (albumId == null) """["thumbnail","video_meta","folder"]""" else """["thumbnail","video_meta","provider_user_id","folder"]""")
            if (albumId != null) put("album_id", albumId.toString())
            if (albumId == null) {
                put("sort_by", "takentime")
                put("sort_direction", "desc")
                if (filters.values.isNotEmpty()) putAll(filters.query(mediaFilter))
                else mediaFilter.type?.let { put("type", it) }
            }
        }
        val data = client.get(
            api = if (albumId == null) "${space.apiPrefix}.Browse.Item" else "SYNO.Foto.Browse.Item",
            preferredVersion = 7,
            method = if (albumId == null && filters.values.isNotEmpty()) "list_with_filter" else "list",
            params = params
        )
        return parsePhotoItems(data, space, albumId)
    }

    suspend fun listAlbums(): List<PhotoAlbum> {
        val albums = mutableListOf<PhotoAlbum>()
        do {
            val data = client.get(
                api = "SYNO.Foto.Browse.Album",
                preferredVersion = 5,
                method = "list",
                params = mapOf(
                    "offset" to albums.size.toString(),
                    "limit" to "100",
                    "additional" to """["thumbnail"]"""
                )
            )
            val rows = data.arr("list") ?: error(bi("Photos 未返回相册列表", "Photos did not return the album list"))
            albums += rows.map { el ->
                val obj = el.jsonObject
                val thumb = obj.obj("additional")?.obj("thumbnail")
                PhotoAlbum(
                    id = obj.longVal("id"),
                    name = obj.str("name"),
                    itemCount = obj.intVal("item_count"),
                    coverUnitId = thumb?.longVal("unit_id")?.takeIf { it > 0L },
                    coverCacheKey = thumb?.str("cache_key")?.takeIf { it.isNotBlank() },
                    space = PhotoSpace.PERSONAL, // Global album endpoint; contents can span both libraries.
                    type = obj.str("type").ifBlank { "normal" }
                )
            }
        } while (rows.size == 100)
        return albums
    }

    suspend fun createAlbum(
        name: String,
        items: List<PhotoItem> = emptyList()
    ): Long? {
        val params = buildMap {
            put("name", albumNameParam(name))
            if (items.isNotEmpty()) {
                put("item", encodeAlbumItems(items))
            }
        }
        val data = client.post(
            api = "SYNO.Foto.Browse.NormalAlbum",
            preferredVersion = 1,
            method = "create",
            params = params
        )
        return data.obj("album")?.longVal("id")?.takeIf { it > 0L }
            ?: data.longVal("id").takeIf { it > 0L }
    }

    suspend fun addItemsToAlbum(
        albumId: Long,
        items: List<PhotoItem>
    ) {
        if (items.isEmpty()) return
        val result = client.post(
            api = "SYNO.Foto.Browse.NormalAlbum",
            preferredVersion = 1,
            method = "add_item",
            params = mapOf(
                "id" to albumId.toString(),
                "item" to encodeAlbumItems(items)
            )
        )
        check(result.arr("error_list").isNullOrEmpty()) { bi("部分项目未加入相册，请刷新核对", "Some items were not added. Refresh the album to check.") }
    }

    suspend fun deleteItems(space: PhotoSpace, items: List<PhotoItem>) {
        if (items.isEmpty()) return
        require(items.all { it.space == space && it.albumId == null }) { bi("请从原始空间管理照片；相册仅支持移出项目", "Manage original photos in their source space. Inside an album, you can only remove them from the album.") }
        val idsJson = items.joinToString(",", prefix = "[", postfix = "]") { it.id.toString() }
        val bgApi = "${space.apiPrefix}.BackgroundTask.File"
        val background = client.isApiAvailable(bgApi)
        val result = if (background) {
            client.post(
                api = bgApi,
                preferredVersion = 1,
                method = "delete",
                params = mapOf("item_id" to idsJson, "folder_id" to "[]")
            )
        } else {
            client.post(
                api = "${space.apiPrefix}.Browse.Item",
                preferredVersion = 1,
                method = "delete",
                params = mapOf("id" to idsJson)
            )
        }
        check(result.arr("error_list").isNullOrEmpty()) { bi("群晖未接受所有删除项，请刷新核对", "The NAS did not accept all items for deletion. Refresh to check.") }
        if (background) {
            val task = checkNotNull(result.obj("task_info")) { bi("群晖未返回照片删除任务", "The NAS did not return a photo deletion task") }
            val finished = if (task.str("status") == "done") task else {
                val id = task.longVal("id")
                check(id > 0) { bi("群晖未返回任务编号", "The NAS did not return a task ID") }
                libraryFinishedTask(id)
            }
            check(finished.intVal("error") == 0 && finished.intVal("skip") == 0) {
                bi("部分照片未删除，请刷新后核对剩余项目", "Some photos were not deleted. Refresh to check the remaining items.")
            }
        }
    }

    fun thumbnailUrl(space: PhotoSpace, unitId: Long, cacheKey: String, size: String, baseUrl: String,
        albumId: Long? = null, type: String = "unit"): String {
        val params = buildMap {
            put("id", unitId.toString())
            put("type", type)
            if (albumId != null) put("album_id", albumId.toString())
            put("size", size)
            if (cacheKey.isNotBlank()) put("cache_key", cacheKey)
        }
        return client.buildDirectUrl(
            api = "${space.apiPrefix}.Thumbnail",
            preferredVersion = 2,
            method = "get",
            params = params,
            baseUrl = baseUrl
        )
    }

    internal fun itemThumbnailUrl(item: PhotoItem, large: Boolean, baseUrl: String): String =
        thumbnailUrl(item.space, item.unitId ?: item.id, item.cacheKey, if (large) "xl" else "sm", baseUrl,
            albumId = item.albumId, type = if (item.albumId != null && item.unitId == null) "item" else "unit")

    internal fun thumbnailModel(item: PhotoItem, large: Boolean, baseUrl: String): Any? {
        val thumb = if (client.isApiAvailable("${item.space.apiPrefix}.Thumbnail"))
            itemThumbnailUrl(item, large, baseUrl) else null
        // A shared preview must never promote thumbnail access into original-video access.
        if(!item.allowDownload || (item.receivedAlbum && (item.albumId==null || item.receivedAccess==null)) || !client.isApiAvailable("${if(item.albumId!=null) PhotoSpace.PERSONAL.apiPrefix else item.space.apiPrefix}.Download"))return thumb
        return if (item.isVideo) VideoPosterModel(downloadUrl(item,baseUrl),item.filesize,item.cacheKey,thumb)
        else if (item.receivedAlbum) thumb
        else PhotoThumbnailModel(thumb, downloadUrl(item,baseUrl), "${item.cacheKey}:${item.filesize}:${item.timeEpochSec}", if (large) 1440 else 384)
    }

    fun downloadUrl(item: PhotoItem, baseUrl: String): String = client.buildDirectUrl(
        baseUrl = baseUrl,
        api = "${if (item.albumId != null) PhotoSpace.PERSONAL.apiPrefix else item.space.apiPrefix}.Download",
        preferredVersion = 2,
        method = "download",
        params = buildMap {
            if (item.albumId != null) {
                put("item_id", "[${item.id}]")
                put("album_id", item.albumId.toString())
            } else put("unit_id", "[${item.unitId ?: item.id}]")
        }
    )

    private fun encodeAlbumItems(items: List<PhotoItem>): String = JsonArray(items.map { JsonPrimitive(it.id) }).toString()
}
