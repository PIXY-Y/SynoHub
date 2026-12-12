package com.synohub.feature.photos

import com.synohub.core.player.GlassHudPill
import com.synohub.core.player.GlassSelectionHeader
import com.synohub.core.player.videoCoverPlaceholder

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.ImageLoader
import coil.compose.AsyncImage
import com.synohub.core.dsm.*
import dev.chrisbanes.haze.HazeDefaults
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.haze
import dev.chrisbanes.haze.hazeChild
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
    private val displayRows: () -> List<Pair<String, String>>,
    val jpegPreviewReady: Boolean
) {
    val rows: List<Pair<String, String>> get() = displayRows()
}

internal data class PhotoTag(val id: Long, val name: String)

internal suspend fun PhotosRepository.nativeFavoritePage(space: PhotoSpace, offset: Int, limit: Int): List<PhotoItem> {
    val data = client.get("${space.apiPrefix}.Browse.Item", 7, "list", mapOf(
        "favorite_only" to "true", "offset" to offset.toString(), "limit" to limit.toString(),
        "sort_by" to "takentime", "sort_direction" to "desc",
        "additional" to """["thumbnail","video_meta","folder"]"""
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
        ?: throw IOException(bi("这张照片已移走或不可见", "This photo has been moved or is no longer visible"))
    val extra = entry.obj("additional") ?: JsonObject(emptyMap())
    val resolution = extra.obj("resolution")
    val exif = extra.obj("exif")
    val video = extra.obj("video_meta")
    fun displayRows(): List<Pair<String, String>> = buildList {
        val cameraTime = entry.longVal("time", item.timeEpochSec)
        if (cameraTime > 0) add(bi("拍摄时间", "Date taken") to Instant.ofEpochSecond(cameraTime)
            .atZone(ZoneOffset.UTC).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")))
        add(bi("文件大小", "File size") to DsmFormatters.formatBytes(item.filesize))
        if (resolution != null && resolution.intVal("width") > 0 && resolution.intVal("height") > 0)
            add(bi("分辨率", "Resolution") to "${resolution.intVal("width")} × ${resolution.intVal("height")}")
        for ((field, label) in listOf("camera" to bi("相机", "Camera"), "lens" to bi("镜头", "Lens"), "aperture" to bi("光圈", "Aperture"),
            "exposure_time" to bi("快门", "Shutter speed"), "focal_length" to bi("焦距", "Focal length"), "iso" to "ISO")) {
            exif?.str(field)?.takeIf { it.isNotBlank() }?.let { add(label to it) }
        }
        if (item.isVideo) {
            video?.longVal("duration")?.takeIf { it > 0 }?.let { add(bi("时长", "Duration") to bi("${it / 1000} 秒", "${it / 1000} seconds")) }
            video?.str("video_codec")?.takeIf { it.isNotBlank() }?.let { add(bi("视频编码", "Video codec") to it) }
        }
        val previewState = extra.obj("thumbnail")?.str("xl")
        val preview = when (previewState) {
            "regenerating" -> bi("正在重新生成", "Regenerating")
            "converting" -> bi("正在生成", "Generating")
            "broken" -> bi("生成失败", "Generation failed")
            "ame_defect" -> bi("缺少可用的媒体转换组件", "Media conversion component unavailable")
            "space_disable" -> bi("当前空间已停用", "Disabled in this space")
            "none" -> bi("暂无预览", "No preview")
            else -> null
        }
        if (preview != null) add(bi("大图预览", "Large preview") to preview)
        if (!item.receivedAlbum && previewState in setOf("broken", "none", "ame_defect") &&
            item.filename.substringAfterLast('.').lowercase() !in setOf("gif", "webp")) {
            add(bi("重新生成", "Regenerate") to bi("请在电脑上启用 Synology Image Assistant 及其浏览器扩展，再在 Synology Photos 中选择「生成预览」。", "Enable Synology Image Assistant and its browser extension on your computer, then select Generate Preview in Synology Photos."))
        }
    }
    val tags = extra.arr("tag").orEmpty().map { PhotoTag(it.jsonObject.longVal("id"), it.jsonObject.str("name")) }
    val shared = item.space == PhotoSpace.SHARED
    val favorite = !item.receivedAlbum && if (shared) tags.any { it.name == SHARED_FAVORITE_TAG } else extra.boolVal("favorite")
    return PhotoDetails(favorite, extra.intVal("rating"), extra.str("description"),
        if (shared) tags.filterNot { it.name == SHARED_FAVORITE_TAG } else tags, ::displayRows,
        extra.obj("thumbnail")?.str("xl") == "ready" && entry.str("live_type") != "video")
}

internal suspend fun PhotosRepository.setFavorite(item: PhotoItem, value: Boolean) {
    if (item.receivedAlbum) throw IOException(bi("分享给我的相册不支持更改原照片的收藏", "You cannot change the original photo’s favorite status in an album shared with you."))
    if (item.space == PhotoSpace.SHARED) setSharedFavorite(item, value)
    else updateItem(item, "set_favorite", mapOf("favorite" to value.toString()))
}

private suspend fun PhotosRepository.updateItem(item: PhotoItem, method: String, params: Map<String, String>) {
    val data = client.post("${item.space.apiPrefix}.Browse.Item", 7, method, params + ("id" to "[${item.id}]"))
    if (!data.arr("error_list").isNullOrEmpty()) throw IOException(bi("群晖未保存这张照片的更改", "The NAS did not save changes to this photo"))
}

internal suspend fun PhotosRepository.setPhotoRating(item: PhotoItem, rating: Int) =
    updateItem(item, "set", mapOf("rating" to rating.toString()))

internal suspend fun PhotosRepository.setPhotoDescription(item: PhotoItem, description: String) =
    updateItem(item, "set", mapOf("description" to JsonPrimitive(description).toString()))

internal suspend fun PhotosRepository.addPhotoTag(item: PhotoItem, name: String): PhotoTag {
    if (item.space == PhotoSpace.SHARED && name.trim() == SHARED_FAVORITE_TAG) throw IOException(bi("请用爱心更改共同收藏", "Use the heart button to change shared favorites"))
    val created = client.post("${item.space.apiPrefix}.Browse.GeneralTag", 2, "create",
        mapOf("name" to JsonPrimitive(name).toString())).obj("tag") ?: error(bi("群晖未返回标签", "The NAS did not return a tag"))
    val tag = PhotoTag(created.longVal("id"), created.str("name"))
    updateItem(item, "add_tag", mapOf("tag" to "[${tag.id}]"))
    return tag
}

internal suspend fun PhotosRepository.removePhotoTag(item: PhotoItem, tag: PhotoTag) {
    if (item.space == PhotoSpace.SHARED && tag.name == SHARED_FAVORITE_TAG) throw IOException(bi("请用爱心更改共同收藏", "Use the heart button to change shared favorites"))
    updateItem(item, "remove_tag", mapOf("tag" to "[${tag.id}]"))
}

internal suspend inline fun photoRequest(onError: (String) -> Unit, action: () -> Unit) {
    try { action() }
    catch (e: IOException) { onError(e.localizedMessage ?: bi("网络请求失败", "Network request failed")) }
    catch (e: DsmException) { onError(e.message) }
    catch (e: IllegalStateException) {
        if (e is CancellationException) throw e
        onError(e.localizedMessage ?: bi("照片请求失败", "Photo request failed"))
    }
}

@Composable
internal fun PhotoFavoriteBrowser(
    viewModel: PhotosViewModel, space: PhotoSpace, baseUrl: String,
    imageLoader: ImageLoader, onSelectionChange: (Boolean) -> Unit = {},
    onOpenItem: (List<PhotoItem>, Int) -> Unit
) {
    val revision by viewModel.favoriteRevision.collectAsStateWithLifecycle()
    var grouping by rememberSaveable { mutableStateOf(FavoriteGrouping.DATE) }
    key(space, baseUrl) {
        val pages = remember { LibraryListing(PhotoItem::id) }
        var loadedRevision by remember { mutableIntStateOf(revision) }
        val items = pages.rows
        val removedPaths = LocalRemovedPhotoPaths.current
        val visibleItems = remember(items, removedPaths) { items.filterNot(removedPaths::hides) }
        val rows = remember(visibleItems, grouping, AppLocale.isEnglish) { groupedFavoriteRows(visibleItems, grouping) }
        val orderedItems = remember(rows) { rows.filterIsInstance<FavoriteGridRow.Tile>().map { it.photo } }
        val orderedIds = remember(orderedItems) { orderedItems.map { it.id } }
        var selection by remember { mutableStateOf(emptySet<Long>()) }
        LaunchedEffect(selection.isNotEmpty()) { onSelectionChange(selection.isNotEmpty()) }
        DisposableEffect(Unit) { onDispose { onSelectionChange(false) } }
        var saving by remember { mutableStateOf(false) }
        var removalError by remember { mutableStateOf<String?>(null) }
        var batchAction by remember { mutableStateOf<PhotoBatchActionRequest?>(null) }
        val grid = photoReturnGrid { target -> photoReturnIndex(rows, target) { (it as? FavoriteGridRow.Tile)?.photo } }
        val scope = rememberCoroutineScope()
        fun toggle(id: Long) {
            selection = if (id in selection) selection - id else selection + id
            removalError = null
        }
        fun endSelection() {
            selection = emptySet()
            removalError = null
        }
        BackHandler(enabled = selection.isNotEmpty()) { if (!saving) endSelection() }
        LaunchedEffect(revision) {
            if (loadedRevision != revision) {
                loadedRevision = revision
                endSelection()
                pages.restart()
            }
        }
        LaunchedEffect(pages.request) {
            pages.load { offset -> viewModel.repository.favoritePage(space, offset, 60) }
        }
        val loading = pages.loading
        val error = pages.error
        val openPaged = LocalPagedPhotoViewer.current
        val pageSource = rememberPhotoPageSource(
            PhotoPageView(orderedItems, pages.more, loading || saving, error), pages::requestMore
        )
        PrefetchPhotoPage(orderedItems.size, pages.more, loading || saving, error, lastVisible = {
            grid.layoutInfo.visibleItemsInfo.mapNotNull { (rows.getOrNull(it.index) as? FavoriteGridRow.Tile)?.index }.maxOrNull() ?: -1
        }) { pages.requestMore() }
        when {
            loading && visibleItems.isEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                }
            }
            error != null && visibleItems.isEmpty() -> {
                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    ListStatus(error, false, false) { pages.requestMore(retry = true) }
                }
            }
            visibleItems.isEmpty() -> {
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
                            bi("${space.label}还没有收藏的照片", "No favorite photos in ${space.label} yet"),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            else -> Column(Modifier.fillMaxSize()) {
                AnimatedVisibility(visible = selection.isNotEmpty()) {
                    GlassSelectionHeader(
                        selectedCount = selection.size,
                        closeDescription = bi("退出多选", "Exit selection"),
                        onClose = { if (!saving) endSelection() }
                    ) {
                        if (visibleItems.isNotEmpty() && !saving) {
                            val allSelected = visibleItems.all { it.id in selection }
                            TextButton(onClick = {
                                selection = if (allSelected) emptySet() else visibleItems.map { it.id }.toSet()
                                removalError = null
                            }) {
                                Icon(Icons.Outlined.SelectAll, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(if (allSelected) bi("取消全选", "Clear all") else bi("全选", "Select all"), maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FavoriteGrouping.entries.forEach { mode ->
                        FilterChip(
                            selected = grouping == mode,
                            onClick = {
                                if (grouping != mode) {
                                    grouping = mode
                                    grid.requestScrollToItem(0)
                                }
                            },
                            label = { Text(mode.label, maxLines = 1, softWrap = false) },
                            enabled = !saving
                        )
                    }
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    val favVisualStyle by AppVisualState.style.collectAsStateWithLifecycle()
                    val favBaseBottom = if (favVisualStyle.usesFloatingDock) 108.dp else 2.dp
                    val (columns, zoom) = rememberPhotoGridDensity()
                    var lastCols by remember { mutableIntStateOf(columns) }
                    var showDensityHud by remember { mutableStateOf(false) }
                    LaunchedEffect(columns) {
                        if (columns != lastCols) {
                            lastCols = columns
                            showDensityHud = true
                            kotlinx.coroutines.delay(1100)
                            showDensityHud = false
                        }
                    }
                    val favHaze = remember { HazeState() }
                    val highlightedPhotoId = rememberPhotoReturnHighlight()
                    val indexEntries = remember(rows) { buildFavoriteIndexEntries(rows) }
                    val activeEntryIndex = remember(indexEntries, grid.firstVisibleItemIndex) {
                        if (indexEntries.isEmpty()) 0
                        else indexEntries.indexOfLast { (it.gridIndex ?: Int.MAX_VALUE) <= grid.firstVisibleItemIndex }
                            .coerceAtLeast(0)
                    }
                    LazyVerticalGrid(
                        GridCells.Fixed(columns),
                        state = grid,
                        modifier = Modifier.fillMaxSize().haze(state = favHaze).then(zoom).favoriteDragSelection(grid, !saving,
                            { orderedIds }, selection, itemIndex = { (rows.getOrNull(it) as? FavoriteGridRow.Tile)?.index }) {
                            selection = it
                            removalError = null
                        },
                        contentPadding = PaddingValues(start = 2.dp, end = 2.dp, top = 2.dp,
                            bottom = if (selection.isEmpty()) favBaseBottom else 96.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        items(
                            items = rows,
                            key = { row -> when (row) {
                                is FavoriteGridRow.Heading -> row.key
                                is FavoriteGridRow.Tile -> row.photo.id
                            } },
                            span = { row -> GridItemSpan(if (row is FavoriteGridRow.Heading) maxLineSpan else 1) }
                        ) { row ->
                            if (row is FavoriteGridRow.Heading) {
                                Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 6.dp)) {
                                    Text(row.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                    row.parent?.let {
                                        Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                return@items
                            }
                            val (item, index) = row as FavoriteGridRow.Tile
                            val isSelected = item.id in selection
                            val tileBg by animateColorAsState(
                                targetValue = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                                animationSpec = tween(160),
                                label = "favTileBg"
                            )
                            val tileInset by animateDpAsState(
                                targetValue = if (isSelected) 5.dp else 0.dp,
                                animationSpec = tween(160),
                                label = "favTileInset"
                            )
                            val tileCorner by animateDpAsState(
                                targetValue = if (isSelected) 8.dp else 3.dp,
                                animationSpec = tween(160),
                                label = "favTileCorner"
                            )
                            Box(
                                Modifier
                                    .animateItem(
                                        fadeInSpec = tween(160),
                                        placementSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
                                        fadeOutSpec = tween(140)
                                    )
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(tileBg)
                                    .photoReturnHighlightRing(item.viewerIdentity() == highlightedPhotoId, cornerRadius = 3.dp)
                                    .semantics {
                                        selected = isSelected
                                        if (!saving) onLongClick(bi("多选", "Select")) { toggle(item.id); true }
                                    }
                                    .clickable(enabled = !saving) {
                                        if (selection.isEmpty()) {
                                            if (openPaged != null) openPaged(pageSource, item) else onOpenItem(orderedItems, index)
                                        }
                                        else toggle(item.id)
                                    }
                            ) {
                                AsyncImage(
                                    model = viewModel.thumbnailModel(item, false, baseUrl), error = videoCoverPlaceholder(item.isVideo), fallback = videoCoverPlaceholder(item.isVideo),
                                    imageLoader = imageLoader,
                                    contentDescription = item.filename,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(tileInset.coerceAtLeast(0.dp))
                                        .clip(RoundedCornerShape(tileCorner.coerceAtLeast(0.dp)))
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
                                FavoriteSelectionCheck(isSelected, Modifier.align(Alignment.TopEnd).padding(8.dp))
                            }
                        }
                        if (error != null || loading) item(key = "favorites-footer", span = { GridItemSpan(maxLineSpan) }) {
                            Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                                when {
                                    error != null -> ListStatus(error, false, false) { pages.requestMore(retry = true) }
                                    loading -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                                }
                            }
                        }
                    }
                    PhotoIndexScrubber(
                        entries = indexEntries,
                        activeEntryIndex = activeEntryIndex,
                        visible = selection.isEmpty() && indexEntries.isNotEmpty() && (indexEntries.size >= 2 || visibleItems.size >= 12),
                        bottomClearance = favBaseBottom + 6.dp,
                        onScrubTo = { entry ->
                            entry.gridIndex?.let { idx ->
                                scope.launch { grid.scrollToItem(idx) }
                            }
                        },
                        onReleaseOn = { entry ->
                            if (pages.more && !loading && error == null && entry == indexEntries.lastOrNull()) {
                                pages.requestMore()
                            }
                        }
                    )
                    GlassHudPill(
                        visible = showDensityHud,
                        text = bi("每行 $columns 张", "$columns per row"),
                        modifier = Modifier.align(Alignment.TopCenter).padding(top = 10.dp)
                    )
                    val chosenFavorites = remember(visibleItems, selection) { visibleItems.filter { it.id in selection } }
                    val removeFavoriteAction = PhotoBarAction(
                        icon = Icons.Outlined.FavoriteBorder,
                        label = if (saving) bi("移除中…", "Removing…") else bi("取消收藏", "Unfavorite"),
                        enabled = !saving && !loading,
                        onClick = {
                            saving = true
                            removalError = null
                            val batch = chosenFavorites
                            scope.launch {
                                try {
                                    val removed = viewModel.repository.removeFavorites(batch)
                                    pages.removeAcknowledged(removed)
                                    selection = selection - removed
                                    if (selection.isNotEmpty()) removalError = bi(
                                        "${selection.size} 项未取消，仍保留选中",
                                        "${selection.size} items could not be removed from favorites and remain selected"
                                    )
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    removalError = bi("未能取消收藏：", "Could not remove favorites: ") +
                                        (e.localizedMessage ?: bi("群晖未确认更改", "DSM did not confirm the change"))
                                } finally { saving = false }
                            }
                        }
                    )
                    val favActions = buildList {
                        add(removeFavoriteAction)
                        if (!saving) {
                            addAll(photoOriginalActions(chosenFavorites) { batchAction = it })
                        }
                    }
                    Column(
                        modifier = Modifier.align(Alignment.BottomCenter),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        removalError?.let { reason ->
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.errorContainer,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    reason,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                        }
                        AdaptivePhotoSelectionBar(
                            visible = selection.isNotEmpty(),
                            hazeState = favHaze,
                            actions = favActions,
                            maxWidth = 420.dp
                        )
                    }
                }
            }
        }
        PhotoBatchActionDialogs(viewModel, batchAction, { batchAction = null }) { items, action ->
            if (action == PhotoBatchAction.DELETE) pages.removeAcknowledged(items.map(PhotoItem::id).toSet())
            endSelection()
        }
    }
}

@Composable
private fun FavoriteSelectionCheck(visible: Boolean, modifier: Modifier) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(tween(140)) + scaleIn(
            initialScale = 0.6f,
            animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium)
        ),
        exit = fadeOut(tween(110)) + scaleOut(targetScale = 0.6f)
    ) {
        Icon(Icons.Filled.CheckCircle, null, tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(22.dp).background(MaterialTheme.colorScheme.surface, CircleShape))
    }
}

// Axis-locked vertical gestures: consumes vertical drags so HorizontalPager never wiggles sideways.
internal fun Modifier.photoVerticalGestures(
    item: PhotoItem,
    enabled: Boolean = true,
    onDragOffsetChange: (Float) -> Unit,
    onVerticalDragStateChange: (Boolean) -> Unit,
    onSwipeDownDetails: () -> Unit,
    onSwipeUpRating: () -> Unit
): Modifier = pointerInput(item, enabled) {
    if (!enabled) return@pointerInput
    val threshold = 44.dp.toPx()
    val minFlickDist = 20.dp.toPx()
    val maxFollowPx = 132.dp.toPx()
    val slop = viewConfiguration.touchSlop
    awaitEachGesture {
        val first = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        var verticalLocked = false
        var horizontalLocked = false
        var multiple = false
        var lastY = first.position.y
        var lastTime = first.uptimeMillis
        var velocityY = 0f
        var lastDy = 0f
        try {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.size > 1) {
                    multiple = true
                    if (verticalLocked) {
                        verticalLocked = false
                        onVerticalDragStateChange(false)
                        onDragOffsetChange(0f)
                    }
                }
                val change = event.changes.firstOrNull { it.id == first.id } ?: break
                if (!change.pressed) break
                val delta = change.position - first.position
                lastDy = delta.y
                val dt = (change.uptimeMillis - lastTime).coerceAtLeast(1L)
                velocityY = (change.position.y - lastY) * 1000f / dt
                lastY = change.position.y
                lastTime = change.uptimeMillis

                if (!multiple && !verticalLocked && !horizontalLocked) {
                    val absX = abs(delta.x)
                    val absY = abs(delta.y)
                    if (absY > slop && absY > absX * 1.15f) {
                        verticalLocked = true
                        onVerticalDragStateChange(true)
                    } else if (absX > slop) {
                        horizontalLocked = true
                    }
                }
                if (verticalLocked && !multiple) {
                    change.consume()
                    onDragOffsetChange((delta.y * 0.42f).coerceIn(-maxFollowPx, maxFollowPx))
                }
            }
        } finally {
            val wasLocked = verticalLocked && !multiple
            if (wasLocked) {
                onVerticalDragStateChange(false)
            }
            onDragOffsetChange(0f)
            if (wasLocked) {
                when {
                    lastDy >= threshold || (lastDy >= minFlickDist && velocityY >= 420f) -> onSwipeDownDetails()
                    -lastDy >= threshold || (-lastDy >= minFlickDist && velocityY <= -420f) -> onSwipeUpRating()
                }
            }
        }
    }
}

@Composable
internal fun PhotoRatingOverlay(
    item: PhotoItem,
    viewModel: PhotosViewModel,
    hazeState: HazeState,
    cachedDetails: PhotoDetails?,
    onDetailsUpdated: (PhotoDetails) -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var details by remember(item.space, item.id, cachedDetails) { mutableStateOf(cachedDetails) }
    var loading by remember(item.space, item.id) { mutableStateOf(cachedDetails == null) }
    var saving by remember(item.space, item.id) { mutableStateOf(false) }
    var error by remember(item.space, item.id) { mutableStateOf<String?>(null) }
    var displayRating by remember(item.space, item.id) { mutableIntStateOf(cachedDetails?.rating ?: 0) }

    LaunchedEffect(cachedDetails) {
        if (cachedDetails != null && !saving) {
            details = cachedDetails
            displayRating = cachedDetails.rating
            loading = false
        }
    }
    LaunchedEffect(item.space, item.id) {
        if (details == null) {
            loading = true
            photoRequest({ error = it }) {
                val loaded = viewModel.repository.photoDetails(item)
                details = loaded
                displayRating = loaded.rating
                onDetailsUpdated(loaded)
                error = null
            }
            loading = false
        }
    }

    BackHandler(onBack = onDismiss)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            ),
        contentAlignment = Alignment.BottomCenter
    ) {
        val glassOpacity by AppVisualState.glassOpacity.collectAsStateWithLifecycle()
        val tintAlpha = (glassOpacity * 0.88f).coerceIn(0.24f, 0.88f)
        val glassColor = Color(0xFF14171E).copy(alpha = tintAlpha)
        val blurDp = (14f + (1f - glassOpacity) * 16f).dp
        Surface(
            color = Color.Transparent,
            shape = RoundedCornerShape(28.dp),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
            modifier = Modifier
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 36.dp)
                .widthIn(max = 440.dp)
                .fillMaxWidth()
                .shadow(18.dp, RoundedCornerShape(28.dp), clip = false)
                .clip(RoundedCornerShape(28.dp))
                .hazeChild(
                    state = hazeState,
                    style = HazeDefaults.style(
                        backgroundColor = Color.Transparent,
                        tint = HazeTint(glassColor),
                        blurRadius = blurDp
                    )
                )
                .pointerInput(item.id) {
                    val closeDist = 36.dp.toPx()
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var dismissed = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            val dy = change.position.y - down.position.y
                            if (!dismissed && dy >= closeDist && dy > abs(change.position.x - down.position.x)) {
                                dismissed = true
                                change.consume()
                                onDismiss()
                            }
                            if (!change.pressed) break
                        }
                    }
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {}
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .width(36.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.35f))
                )
                Text(
                    text = item.filename,
                    color = Color.White,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val statusText = when {
                    loading -> bi("正在读取群晖评级…", "Loading Synology rating…")
                    item.receivedAlbum -> bi("分享给我的相册仅支持查看，无法修改原图评级", "Shared album items cannot modify original rating")
                    saving -> bi("正在同步评级到群晖…", "Syncing rating to NAS…")
                    displayRating > 0 -> bi("$displayRating / 5 星 · 已同步至群晖", "$displayRating / 5 stars · Synced")
                    else -> bi("未评级 · 点击星星同步至群晖", "Unrated · Tap a star to sync")
                }
                Text(
                    text = statusText,
                    color = Color.White.copy(alpha = 0.78f),
                    style = MaterialTheme.typography.bodySmall
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    for (value in 1..5) {
                        val filled = value <= displayRating
                        val scale by animateFloatAsState(
                            targetValue = if (filled) 1.08f else 1f,
                            animationSpec = spring(dampingRatio = 0.55f, stiffness = 420f),
                            label = "ratingStarScale$value"
                        )
                        IconButton(
                            enabled = !loading && !saving && !item.receivedAlbum && details != null,
                            modifier = Modifier.size(46.dp),
                            onClick = {
                                val info = details ?: return@IconButton
                                val previous = displayRating
                                val nextRating = if (value == previous) 0 else value
                                displayRating = nextRating
                                saving = true
                                error = null
                                scope.launch {
                                    var succeeded = false
                                    photoRequest({ err -> error = err }) {
                                        viewModel.repository.setPhotoRating(item, nextRating)
                                        val updated = info.copy(rating = nextRating)
                                        details = updated
                                        onDetailsUpdated(updated)
                                        succeeded = true
                                    }
                                    if (!succeeded) {
                                        displayRating = previous
                                    }
                                    saving = false
                                }
                            }
                        ) {
                            Icon(
                                imageVector = if (filled) Icons.Filled.Star else Icons.Outlined.StarBorder,
                                contentDescription = if (value == displayRating) bi("清除评级", "Clear rating") else bi("评为 $value 星", "Rate $value stars"),
                                tint = if (filled) Color(0xFFFBBF24) else Color.White.copy(alpha = 0.48f),
                                modifier = Modifier
                                    .size(34.dp)
                                    .graphicsLayer { scaleX = scale; scaleY = scale }
                            )
                        }
                    }
                }
                error?.let { errText ->
                    Text(
                        text = errText,
                        color = Color(0xFFFCA5A5),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun PhotoDetailsSheet(
    item: PhotoItem,
    viewModel: PhotosViewModel,
    baseUrl: String,
    imageLoader: ImageLoader,
    onUpdated: (PhotoItem) -> Unit,
    initialDetails: PhotoDetails? = null,
    onDetailsUpdated: (PhotoDetails) -> Unit = {},
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var details by remember(item) { mutableStateOf(initialDetails) }
    var error by remember(item) { mutableStateOf<String?>(null) }
    var saving by remember(item) { mutableStateOf(false) }
    LaunchedEffect(item) {
        if (details == null) {
            photoRequest({ error = it }) {
                val loaded = viewModel.repository.photoDetails(item)
                details = loaded
                onDetailsUpdated(loaded)
            }
        }
    }
    BackHandler(onBack = onDismiss)
    val maxDrawerHeight = (LocalConfiguration.current.screenHeightDp * 0.85f).dp
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            ),
        contentAlignment = Alignment.TopCenter
    ) {
        Surface(
            shape = RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp),
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 18.dp,
            border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 640.dp)
                .heightIn(max = maxDrawerHeight)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {}
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
            ) {
                Column(
                    Modifier
                        .weight(1f, fill = false)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .imePadding()
                        .padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 4.dp),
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
                                            details = info.copy(favorite = !currentFavorite).also(onDetailsUpdated)
                                            error = null
                                        }
                                        saving = false
                                    }
                                }
                            ) {
                                Icon(
                                    if (currentFavorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                                    contentDescription = if (currentFavorite) bi("取消收藏", "Remove from favorites") else bi("加入收藏夹", "Add to favorites"),
                                    tint = if (currentFavorite) Color(0xFFEF4444) else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        IconButton(onClick = onDismiss) {
                            Icon(
                                Icons.Outlined.Close,
                                contentDescription = bi("收起详情", "Close details"),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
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
                        photoRequest({ error = it }) {
                            val updated = change()
                            details = updated
                            onDetailsUpdated(updated)
                            error = null
                        }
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
                            Text(bi("照片评级", "Photo rating"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
                            Text(
                                if (info.rating == 0) bi("未评级", "Unrated") else bi("${info.rating} / 5 星", "${info.rating} / 5 stars"),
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
                                            contentDescription = if (value == info.rating) bi("清除评级", "Clear rating") else bi("评为 ${value} 星", "Rate $value stars"),
                                            tint = if (filled) Color(0xFFF59E0B) else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                val detailRows = info.rows
                if (detailRows.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                            detailRows.forEachIndexed { idx, (label, value) ->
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
                                if (idx < detailRows.lastIndex) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                                }
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text(bi("照片描述", "Photo description")) },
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
                    ) { Text(bi("保存描述", "Save description")) }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(bi("标签", "Tags"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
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
                                                contentDescription = bi("移除标签 ${tag.name}", "Remove tag ${tag.name}"),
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
                                label = { Text(bi("添加标签", "Add tag")) },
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
                                    Icon(Icons.Outlined.Add, contentDescription = bi("添加标签", "Add tag"))
                                }
                            }
                        }
                    }
                }

                PhotoOrganize(item, viewModel, baseUrl, imageLoader, onUpdated)
                PhotoJpegExport(item, info.jpegPreviewReady, viewModel.repository, baseUrl)
            }
            Spacer(Modifier.height(4.dp))
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .pointerInput(item.id) {
                    val closeDist = 32.dp.toPx()
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var dismissed = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            val dy = change.position.y - down.position.y
                            if (!dismissed && dy <= -closeDist && abs(dy) > abs(change.position.x - down.position.x)) {
                                dismissed = true
                                change.consume()
                                onDismiss()
                            }
                            if (!change.pressed) break
                        }
                    }
                }
                .padding(top = 8.dp, bottom = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .width(38.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f))
            )
        }
        }
        }
    }
}
