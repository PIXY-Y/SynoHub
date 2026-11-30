package com.synohub.feature.photos

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.ImageLoader
import coil.compose.AsyncImage
import com.synohub.core.dsm.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.io.IOException
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.abs

internal data class PhotoDetails(
    val favorite: Boolean,
    val rating: Int,
    val description: String,
    val tags: List<PhotoTag>,
    val rows: List<Pair<String, String>>,
    val jpegPreviewReady: Boolean
)

internal data class PhotoTag(val id: Long, val name: String)

internal suspend fun PhotosRepository.favoritePage(space: PhotoSpace, offset: Int, limit: Int): List<PhotoItem> {
    val data = client.get("${space.apiPrefix}.Browse.Item", 7, "list", mapOf(
        "favorite_only" to "true", "offset" to offset.toString(), "limit" to limit.toString(),
        "additional" to """["thumbnail","video_meta"]"""
    ))
    return parsePhotoItems(data, space)
}

internal suspend fun PhotosRepository.photoDetails(item: PhotoItem): PhotoDetails {
    val library = if (item.albumId != null) PhotoSpace.PERSONAL else item.space
    val data = client.get("${library.apiPrefix}.Browse.Item", 7, "get", mapOf(
        "id" to "[${item.id}]",
        "additional" to """["rating","favorite","description","tag","exif","resolution","video_meta","thumbnail"]"""
    ) + (item.albumId?.let { mapOf("album_id" to it.toString()) } ?: emptyMap()))
    val entry = data.arr("list")?.singleOrNull()?.jsonObject
        ?: throw IOException("这张照片已移走或不可见")
    val extra = entry.obj("additional") ?: JsonObject(emptyMap())
    val resolution = extra.obj("resolution")
    val exif = extra.obj("exif")
    val video = extra.obj("video_meta")
    val rows = buildList {
        val cameraTime = entry.longVal("time", item.timeEpochSec)
        if (cameraTime > 0) add("拍摄时间" to Instant.ofEpochSecond(cameraTime)
            .atZone(ZoneOffset.UTC).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")))
        add("文件大小" to DsmFormatters.formatBytes(item.filesize))
        if (resolution != null && resolution.intVal("width") > 0 && resolution.intVal("height") > 0)
            add("分辨率" to "${resolution.intVal("width")} × ${resolution.intVal("height")}")
        for ((field, label) in listOf("camera" to "相机", "lens" to "镜头", "aperture" to "光圈",
            "exposure_time" to "快门", "focal_length" to "焦距", "iso" to "ISO")) {
            exif?.str(field)?.takeIf { it.isNotBlank() }?.let { add(label to it) }
        }
        if (item.isVideo) {
            video?.longVal("duration")?.takeIf { it > 0 }?.let { add("时长" to "${it / 1000} 秒") }
            video?.str("video_codec")?.takeIf { it.isNotBlank() }?.let { add("视频编码" to it) }
        }
        val previewState = extra.obj("thumbnail")?.str("xl")
        val preview = when (previewState) {
            "regenerating" -> "正在重新生成"
            "converting" -> "正在生成"
            "broken" -> "生成失败"
            "ame_defect" -> "缺少可用的媒体转换组件"
            "space_disable" -> "当前空间已停用"
            "none" -> "暂无预览"
            else -> null
        }
        if (preview != null) add("大图预览" to preview)
        if (!item.receivedAlbum && previewState in setOf("broken", "none", "ame_defect") &&
            item.filename.substringAfterLast('.').lowercase() !in setOf("gif", "webp")) {
            add("重新生成" to "请在电脑上启用 Synology Image Assistant 及其浏览器扩展，再在 Synology Photos 中选择「生成预览」。")
        }
    }
    val tags = extra.arr("tag").orEmpty().map { PhotoTag(it.jsonObject.longVal("id"), it.jsonObject.str("name")) }
    return PhotoDetails(extra.boolVal("favorite"), extra.intVal("rating"), extra.str("description"), tags, rows,
        extra.obj("thumbnail")?.str("xl") == "ready" && entry.str("live_type") != "video")
}

internal suspend fun PhotosRepository.setFavorite(item: PhotoItem, value: Boolean) {
    client.post("${item.space.apiPrefix}.Browse.Item", 7, "set_favorite", mapOf(
        "id" to "[${item.id}]", "favorite" to value.toString()
    ))
}

private suspend fun PhotosRepository.updateItem(item: PhotoItem, method: String, params: Map<String, String>) {
    val data = client.post("${item.space.apiPrefix}.Browse.Item", 7, method, params + ("id" to "[${item.id}]"))
    if (!data.arr("error_list").isNullOrEmpty()) throw IOException("群晖未保存这张照片的更改")
}

internal suspend fun PhotosRepository.setPhotoRating(item: PhotoItem, rating: Int) =
    updateItem(item, "set", mapOf("rating" to rating.toString()))

internal suspend fun PhotosRepository.setPhotoDescription(item: PhotoItem, description: String) =
    updateItem(item, "set", mapOf("description" to JsonPrimitive(description).toString()))

internal suspend fun PhotosRepository.addPhotoTag(item: PhotoItem, name: String): PhotoTag {
    val created = client.post("${item.space.apiPrefix}.Browse.GeneralTag", 2, "create",
        mapOf("name" to JsonPrimitive(name).toString())).obj("tag") ?: error("群晖未返回标签")
    val tag = PhotoTag(created.longVal("id"), created.str("name"))
    updateItem(item, "add_tag", mapOf("tag" to "[${tag.id}]"))
    return tag
}

internal suspend fun PhotosRepository.removePhotoTag(item: PhotoItem, tag: PhotoTag) =
    updateItem(item, "remove_tag", mapOf("tag" to "[${tag.id}]"))

internal suspend inline fun photoRequest(onError: (String) -> Unit, action: () -> Unit) {
    try { action() }
    catch (e: IOException) { onError(e.localizedMessage ?: "网络请求失败") }
    catch (e: DsmException) { onError(e.message) }
    catch (e: IllegalStateException) {
        if (e is CancellationException) throw e
        onError(e.localizedMessage ?: "照片请求失败")
    }
}

@Composable
internal fun PhotoFavoriteBrowser(
    viewModel: PhotosViewModel, space: PhotoSpace, baseUrl: String,
    imageLoader: ImageLoader, onOpenItem: (List<PhotoItem>, Int) -> Unit
) {
    val revision by viewModel.favoriteRevision.collectAsStateWithLifecycle()
    key(space, baseUrl, revision) {
        val items = remember { mutableStateListOf<PhotoItem>() }
        var offset by remember { mutableIntStateOf(0) }
        var loading by remember { mutableStateOf(true) }
        var more by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(offset) {
            loading = true
            photoRequest({ error = it }) {
                val page = viewModel.repository.favoritePage(space, offset, 60)
                items.addAll(page)
                more = page.size == 60
            }
            loading = false
        }
        when {
            error != null && items.isEmpty() && !loading -> {
                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(error!!, color = MaterialTheme.colorScheme.error)
                }
            }
            !loading && items.isEmpty() -> {
                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Outlined.FavoriteBorder,
                            contentDescription = null,
                            modifier = Modifier.size(44.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                        )
                        Text(
                            "${space.label}还没有收藏的照片",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            else -> LazyVerticalGrid(
            GridCells.Fixed(3),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            itemsIndexed(items, key = { _, item -> item.id }) { index, item ->
                Box(
                    Modifier
                        .aspectRatio(1f)
                        .clip(RoundedCornerShape(3.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .clickable { onOpenItem(items.toList(), index) }
                ) {
                    AsyncImage(
                        model = viewModel.thumbnailModel(item, false, baseUrl),
                        imageLoader = imageLoader,
                        contentDescription = item.filename,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    if (item.isVideo) {
                        Surface(
                            color = Color.Black.copy(alpha = 0.65f),
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Outlined.PlayCircle, null, tint = Color.White, modifier = Modifier.size(12.dp))
                                if (item.durationSec > 0) {
                                    Spacer(Modifier.width(3.dp))
                                    Text(DsmFormatters.formatDurationSeconds(item.durationSec), color = Color.White, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                    when {
                        error != null -> Text(error!!, color = MaterialTheme.colorScheme.error)
                        loading -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                        more -> OutlinedButton(onClick = { offset = items.size }) { Text("加载更多") }
                    }
                }
            }
        }
        }
    }
}

// Observe one-finger swipe at the Initial pass so HorizontalPager / transformable do not swallow it.
internal fun Modifier.photoInfoSwipe(
    item: PhotoItem,
    enabled: Boolean = true,
    onShow: () -> Unit
): Modifier = pointerInput(item, enabled) {
    if (!enabled) return@pointerInput
    val distance = 36.dp.toPx()
    awaitEachGesture {
        val first = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        var multiple = false
        var fired = false
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.changes.size > 1) multiple = true
            val change = event.changes.firstOrNull { it.id == first.id } ?: break
            val delta = change.position - first.position
            if (!fired && !multiple && -delta.y >= distance && -delta.y > abs(delta.x) * 1.15f) {
                fired = true
                onShow()
            }
            if (!change.pressed) break
        } while (true)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun PhotoDetailsSheet(item: PhotoItem, viewModel: PhotosViewModel, baseUrl:String, imageLoader:ImageLoader,
    onUpdated:(PhotoItem)->Unit, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var details by remember(item) { mutableStateOf<PhotoDetails?>(null) }
    var error by remember(item) { mutableStateOf<String?>(null) }
    var saving by remember(item) { mutableStateOf(false) }
    LaunchedEffect(item) {
        photoRequest({ error = it }) { details = viewModel.repository.photoDetails(item) }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        item.filename,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(4.dp))
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Text(
                            item.space.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }
                val currentFavorite = details?.favorite == true
                if (!item.receivedAlbum && details != null) {
                    val info = details!!
                    IconButton(
                        enabled = !saving,
                        onClick = {
                            saving = true
                            scope.launch {
                                photoRequest({ error = it }) {
                                    viewModel.repository.setFavorite(item, !currentFavorite)
                                    viewModel.favoriteRevision.update { it + 1 }
                                    details = info.copy(favorite = !currentFavorite)
                                    error = null
                                }
                                saving = false
                            }
                        }
                    ) {
                        Icon(
                            if (currentFavorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                            contentDescription = if (currentFavorite) "取消收藏" else "加入收藏夹",
                            tint = if (currentFavorite) Color(0xFFEF4444) else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            error?.let {
                Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.errorContainer) {
                    Text(
                        it,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.fillMaxWidth().padding(12.dp)
                    )
                }
            }
            val info = details
            if (info == null && error == null) {
                Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(28.dp))
                }
            }
            if (info != null) {
                var description by remember(item, info.description) { mutableStateOf(info.description) }
                var tagName by remember(item) { mutableStateOf("") }
                fun save(change: suspend () -> PhotoDetails) {
                    saving = true
                    scope.launch {
                        photoRequest({ error = it }) { details = change(); error = null }
                        saving = false
                    }
                }

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("照片评级", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
                            Text(
                                if (info.rating == 0) "未评级" else "${info.rating} / 5 星",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (!item.receivedAlbum) {
                            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                for (value in 1..5) {
                                    val filled = value <= info.rating
                                    IconButton(
                                        enabled = !saving,
                                        modifier = Modifier.size(38.dp),
                                        onClick = {
                                            val rating = if (value == info.rating) 0 else value
                                            save {
                                                viewModel.repository.setPhotoRating(item, rating)
                                                info.copy(rating = rating)
                                            }
                                        }
                                    ) {
                                        Icon(
                                            if (filled) Icons.Filled.Star else Icons.Outlined.StarBorder,
                                            contentDescription = if (value == info.rating) "清除评级" else "评为 ${value} 星",
                                            tint = if (filled) Color(0xFFF59E0B) else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (info.rows.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                            info.rows.forEachIndexed { idx, (label, value) ->
                                Row(
                                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Text(
                                        label,
                                        Modifier.width(74.dp),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        value,
                                        Modifier.weight(1f),
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                                if (idx < info.rows.lastIndex) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                                }
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("照片描述") },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !saving,
                    readOnly = item.receivedAlbum
                )
                if (description != info.description) {
                    FilledTonalButton(
                        enabled = !saving,
                        onClick = {
                            val value = description
                            save { viewModel.repository.setPhotoDescription(item, value); info.copy(description = value) }
                        }
                    ) { Text("保存描述") }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("标签", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    if (info.tags.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            info.tags.forEach { tag ->
                                InputChip(
                                    selected = true,
                                    onClick = {},
                                    label = { Text(tag.name) },
                                    trailingIcon = if (!item.receivedAlbum) {
                                        {
                                            Icon(
                                                Icons.Outlined.Close,
                                                contentDescription = "移除标签 ${tag.name}",
                                                modifier = Modifier
                                                    .size(16.dp)
                                                    .clickable(enabled = !saving) {
                                                        save {
                                                            viewModel.repository.removePhotoTag(item, tag)
                                                            info.copy(tags = info.tags - tag)
                                                        }
                                                    }
                                            )
                                        }
                                    } else null
                                )
                            }
                        }
                    }
                    if (!item.receivedAlbum && viewModel.repository.client.isApiAvailable("${item.space.apiPrefix}.Browse.GeneralTag")) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = tagName,
                                onValueChange = { tagName = it },
                                label = { Text("添加标签") },
                                shape = RoundedCornerShape(12.dp),
                                enabled = !saving,
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            val canAddTag = !saving && tagName.isNotBlank() && info.tags.none { it.name == tagName.trim() }
                            Surface(
                                shape = CircleShape,
                                color = if (canAddTag) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh
                            ) {
                                IconButton(
                                    enabled = canAddTag,
                                    onClick = {
                                        save {
                                            val tag = viewModel.repository.addPhotoTag(item, tagName.trim())
                                            tagName = ""
                                            info.copy(tags = (info.tags + tag).distinctBy { it.id })
                                        }
                                    }
                                ) {
                                    Icon(Icons.Outlined.Add, contentDescription = "添加标签")
                                }
                            }
                        }
                    }
                }

                PhotoOrganize(item, viewModel, baseUrl, imageLoader, onUpdated)
                PhotoJpegExport(item, info.jpegPreviewReady, viewModel.repository, baseUrl)
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}
