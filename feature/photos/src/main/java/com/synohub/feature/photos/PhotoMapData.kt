package com.synohub.feature.photos

import com.synohub.core.dsm.bi
import com.synohub.core.dsm.arr
import com.synohub.core.dsm.obj
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import java.util.Locale

internal data class GeoPhoto(val item: PhotoItem, val latitude: Double, val longitude: Double, val label: String)

internal fun parseGeoPhotos(data: JsonObject, space: PhotoSpace): List<GeoPhoto> {
    val rows = data.arr("list") ?: error(bi("Photos 未返回媒体列表", "Photos did not return the media list"))
    return parsePhotoItems(data, space).zip(rows).mapNotNull { (item, row) ->
        val extra = row.jsonObject.obj("additional") ?: return@mapNotNull null
        val gps = extra.obj("gps") ?: return@mapNotNull null
        val lat = (gps["latitude"] as? JsonPrimitive)?.doubleOrNull?.takeIf { it in -90.0..90.0 } ?: return@mapNotNull null
        val lon = (gps["longitude"] as? JsonPrimitive)?.doubleOrNull?.takeIf { it in -180.0..180.0 } ?: return@mapNotNull null
        val label = extra.obj("address")?.let(::photoPlaceLabel)?.full.orEmpty()
            .ifBlank { String.format(Locale.ROOT, "%.3f°, %.3f°", lat, lon) }
        GeoPhoto(item, lat, lon, label)
    }
}

// Both shared and personal maps read only metadata from the selected DSM library; thumbnails stay on the NAS.
internal suspend fun PhotosRepository.loadMapPhotos(space: PhotoSpace, onPage: (List<GeoPhoto>, Int) -> Unit) {
    loadPhotoMapPages(space, { offset, limit ->
        client.get("${space.apiPrefix}.Browse.Item", 7, "list", mapOf(
            "offset" to offset.toString(), "limit" to limit.toString(), "sort_by" to "takentime", "sort_direction" to "desc",
            "additional" to """["gps","address","thumbnail","video_meta","folder"]"""))
    }, onPage)
}

internal suspend fun loadPhotoMapPages(space: PhotoSpace, page: suspend (Int, Int) -> JsonObject,
                                      onPage: (List<GeoPhoto>, Int) -> Unit) {
    var offset = 0
    val seen = HashSet<Long>()
    while (true) {
        currentCoroutineContext().ensureActive()
        val data = page(offset, 500)
        val rows = data.arr("list") ?: error(bi("Photos 未返回媒体列表", "Photos did not return the media list"))
        if (rows.isEmpty()) return
        val points = parseGeoPhotos(data, space).filter { seen.add(it.item.id) }
        // A DSM server may cap its page size. Advance by all media seen, not only geotagged media.
        offset += rows.size
        onPage(points, offset)
    }
}
