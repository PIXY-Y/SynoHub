package com.synohub.feature.photos

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.*
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*
import java.util.Locale
import kotlin.math.*

internal data class GeoPhoto(val item: PhotoItem, val latitude: Double, val longitude: Double, val label: String) {
    val point: Offset get() = Offset(((longitude+180)/360).toFloat(), ((90-latitude)/180).toFloat())
}

internal fun parseGeoPhotos(data: JsonObject, space: PhotoSpace): List<GeoPhoto> {
    val records = data.arr("list") ?: error("Photos 未返回媒体列表")
    return parsePhotoItems(data, space).zip(records).mapNotNull { (item, row) ->
        val extra = row.jsonObject.obj("additional") ?: return@mapNotNull null
        val gps = extra.obj("gps") ?: return@mapNotNull null
        val lat = (gps["latitude"] as? JsonPrimitive)?.doubleOrNull?.takeIf { it in -90.0..90.0 } ?: return@mapNotNull null
        val lon = (gps["longitude"] as? JsonPrimitive)?.doubleOrNull?.takeIf { it in -180.0..180.0 } ?: return@mapNotNull null
        val address = extra.obj("address")
        val label = listOf("country","first_level","second_level","third_level").mapNotNull {
            address?.str(it)?.takeIf { name -> name.isNotBlank() }
        }.distinct().joinToString(" · ").ifBlank { String.format(Locale.ROOT, "%.3f°, %.3f°", lat, lon) }
        GeoPhoto(item, lat, lon, label)
    }
}

internal fun geoBuckets(rows: List<GeoPhoto>): List<List<GeoPhoto>> = rows.groupBy {
    Triple(it.label, (it.latitude*10).roundToInt(), (it.longitude*10).roundToInt())
}.values.sortedByDescending { it.size }

@Composable
internal fun PhotoPlacesMap(vm: PhotosViewModel, space: PhotoSpace, open: (List<PhotoItem>,Int) -> Unit) {
    var rows by remember { mutableStateOf(emptyList<GeoPhoto>()) }
    var offset by remember { mutableIntStateOf(0) }
    var scanned by remember { mutableIntStateOf(0) }
    var more by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(true) }
    var failure by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(space, offset, retry) {
        busy = true; failure = null
        try {
            val page = vm.repository.client.get("${space.apiPrefix}.Browse.Item", 7, "list", mapOf(
                "offset" to offset.toString(), "limit" to "150", "additional" to """["gps","address","thumbnail","video_meta"]""",
                "sort_by" to "takentime", "sort_direction" to "desc"))
            val points = parseGeoPhotos(page, space)
            val count = page.arr("list")!!.size
            rows = (rows + points).distinctBy { it.item.id }
            scanned = offset + count; more = count == 150
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            failure = discoveryError(e, space, DiscoveryCategory.MAP)
        } finally { busy = false }
    }
    val buckets = remember(rows) { geoBuckets(rows) }
    val select = { group: List<GeoPhoto> -> open(group.map { it.item }, 0) }
    Column(Modifier.fillMaxSize().padding(horizontal = 10.dp)) {
        GeographicCanvas(buckets, select)
        Text("底图：Natural Earth · 完全离线   |   ${rows.size} 项含 GPS / 已检查 $scanned 项", style = MaterialTheme.typography.labelSmall)
        LazyColumn {
            if (buckets.isEmpty() && !busy && failure == null) item { Text(if (more) "已检查的媒体没有 GPS，可继续加载。" else "此空间的媒体没有可用的 GPS 坐标。", Modifier.padding(vertical = 12.dp)) }
            items(buckets) { group ->
                ListItem(headlineContent = { Text(group.first().label) }, supportingContent = { Text("${group.size} 项 · 点按查看") },
                    modifier = Modifier.clickable { select(group) })
            }
            item {
                Column(Modifier.fillMaxWidth().padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    when {
                        busy -> CircularProgressIndicator(Modifier.size(22.dp))
                        failure != null -> { Text(failure!!); TextButton(onClick = { retry++ }) { Text("重试") } }
                        more -> OutlinedButton(onClick = { offset = scanned }) { Text("继续加载位置") }
                    }
                }
            }
        }
    }
}

@Composable
private fun GeographicCanvas(buckets: List<List<GeoPhoto>>, select: (List<GeoPhoto>) -> Unit) {
    var zoom by remember { mutableFloatStateOf(1f) }
    var center by remember { mutableStateOf(Offset(.5f,.5f)) }
    val world = painterResource(R.drawable.natural_earth_land)
    val pin = MaterialTheme.colorScheme.primary
    fun adjust(next: Float, at: Offset) {
        zoom = next.coerceIn(1f, 60f)
        val half = .5f / zoom
        center = Offset(at.x.coerceIn(half,1f-half), at.y.coerceIn(half,1f-half))
    }
    fun position(p: Offset, w: Float, h: Float) = Offset(((p.x-center.x)*zoom+.5f)*w, ((p.y-center.y)*zoom+.5f)*h)
    Box {
        Canvas(Modifier.fillMaxWidth().aspectRatio(2f).background(Color(0xFFD2E7F1))
            .pointerInput(Unit) {
                detectTransformGestures { focal, pan, scale, _ ->
                    val targetZoom = (zoom*scale).coerceIn(1f,60f)
                    val focus = Offset(focal.x/size.width-.5f, focal.y/size.height-.5f)
                    adjust(targetZoom, center + focus * (1f/zoom - 1f/targetZoom) - Offset(pan.x/size.width,pan.y/size.height)/targetZoom)
                }
            }.pointerInput(buckets) {
                detectTapGestures { tap ->
                    val nearest = buckets.minByOrNull { (position(it.first().point,size.width.toFloat(),size.height.toFloat())-tap).getDistanceSquared() }
                    if (nearest != null && (position(nearest.first().point,size.width.toFloat(),size.height.toFloat())-tap).getDistance() <= 18.dp.toPx()) select(nearest)
                }
            }) {
            val origin = position(Offset.Zero, size.width, size.height)
            val mapSize = size
            clipRect {
                translate(origin.x, origin.y) { scale(zoom, zoom, Offset.Zero) { with(world) { draw(mapSize) } } }
                for (group in buckets) {
                    val pt = position(group.first().point,size.width,size.height)
                    if(pt.x in 0f..size.width && pt.y in 0f..size.height) {
                        drawCircle(Color.White, 6.dp.toPx(), pt); drawCircle(pin, 4.dp.toPx(), pt)
                    }
                }
            }
        }
        Row(Modifier.align(Alignment.TopEnd).background(Color.White.copy(alpha=.85f))) {
            TextButton(onClick = { adjust(zoom*2,center) }, contentPadding = PaddingValues(2.dp), modifier = Modifier.size(38.dp)) { Text("+") }
            TextButton(onClick = { adjust(zoom/2,center) }, contentPadding = PaddingValues(2.dp), modifier = Modifier.size(38.dp)) { Text("−") }
        }
    }
}
