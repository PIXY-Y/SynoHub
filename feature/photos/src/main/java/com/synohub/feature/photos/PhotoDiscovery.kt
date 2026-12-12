package com.synohub.feature.photos

import com.synohub.core.player.videoCoverPlaceholder

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.ImageLoader
import coil.compose.AsyncImage
import com.synohub.core.dsm.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

internal enum class DiscoveryCategory(private val zh: String, private val en: String, val browse: String, val filter: String? = null) {
    PEOPLE("人物", "People", "Person", "person_id"),
    CONCEPTS("主题", "Subjects", "Concept", "concept_id"),
    PLACES("地点", "Places", "Geocoding", "geocoding_id"),
    TAGS("标签", "Tags", "GeneralTag", "general_tag_id"),
    VIDEOS("视频", "Videos", "Item"),
    RECENT("最近添加", "Recently added", "RecentlyAdded"), SIMILAR("相似照片", "Similar photos", "SimilarItem"), MAP("地点地图", "Places map", "Item");

    val title: String get() = bi(zh, en)
}

private val DiscoveryCategory.icon: ImageVector get() = when (this) {
    DiscoveryCategory.PEOPLE -> Icons.Outlined.People
    DiscoveryCategory.CONCEPTS -> Icons.Outlined.AutoAwesome
    DiscoveryCategory.PLACES -> Icons.Outlined.Place
    DiscoveryCategory.TAGS -> Icons.Outlined.Label
    DiscoveryCategory.VIDEOS -> Icons.Outlined.Videocam
    DiscoveryCategory.RECENT -> Icons.Outlined.Schedule
    DiscoveryCategory.SIMILAR -> Icons.Outlined.Collections
    DiscoveryCategory.MAP -> Icons.Outlined.Map
}

internal data class DiscoveryGroup(val id: Long, val rawTitle: String, val count: Int?, val coverId: Long?, val coverType: String, val cacheKey: String,
    val name: String, val visible: Boolean, val placeContext: String = "", val category: DiscoveryCategory = DiscoveryCategory.PEOPLE) {
    val title get() = rawTitle.ifBlank { category.fallbackTitle(id) }
}

private fun DiscoveryCategory.fallbackTitle(id: Long): String =
    if (this == DiscoveryCategory.PEOPLE) bi("未命名人物 #$id", "Unnamed person #$id") else "$title #$id"

internal fun parseDiscoveryGroups(data: JsonObject, kind: DiscoveryCategory): List<DiscoveryGroup> {
    val rows = data.arr("list") ?: error(bi("Photos 未返回分类列表", "Photos did not return the category list"))
    return rows.map { element ->
        val row = element as? JsonObject ?: error(bi("Photos 返回了无效的分类", "Photos returned an invalid category"))
        val id = row.longVal("id").takeIf { it > 0 } ?: error(bi("Photos 未返回分类编号", "Photos did not return a category ID"))
        val place = if (kind == DiscoveryCategory.PLACES) photoPlaceLabel(row) else null
        val name = place?.title ?: row.str("name")
        val thumb = row.obj("additional")?.obj("thumbnail")
        val unitId = thumb?.longVal("unit_id")?.takeIf { it > 0 }
        DiscoveryGroup(id, name, row.intVal("item_count", -1).takeIf { it >= 0 },
            unitId ?: id.takeIf { !thumb.isNullOrEmpty() },
            if (unitId != null) "unit" else kind.filter!!.removeSuffix("_id"), thumb?.str("cache_key").orEmpty(),
            row.str("name"), row.boolVal(if (kind == DiscoveryCategory.PEOPLE) "show" else "visibility", true),
            place?.context.orEmpty(), kind)
    }
}

internal data class DiscoveryRequest(val api: String, val version: Int, val params: Map<String, String>)

internal fun discoveryRequest(space: PhotoSpace, kind: DiscoveryCategory, groupId: Long?, offset: Int, limit: Int,
    showHidden: Boolean = false): DiscoveryRequest {
    require(offset >= 0 && limit > 0)
    require(groupId == null || (groupId > 0 && kind.filter != null))
    val groups = kind.filter != null && groupId == null
    val endpoint = if (groupId != null) "Item" else kind.browse
    val version = when (endpoint) {
        "Item" -> 7
        "RecentlyAdded" -> 6
        "Person" -> 2
        else -> 1
    }
    return DiscoveryRequest("${space.apiPrefix}.Browse.$endpoint", version, buildMap {
        put("offset", offset.toString())
        put("limit", limit.toString())
        put("additional", if (groups) """["thumbnail"]""" else """["thumbnail","video_meta","folder"]""")
        if (groupId != null) put(kind.filter!!, groupId.toString())
        if (groups && kind == DiscoveryCategory.PEOPLE) put("show_more", "true")
        if (groups && (kind == DiscoveryCategory.PEOPLE || kind == DiscoveryCategory.CONCEPTS)) put("show_hidden", showHidden.toString())
        if (kind == DiscoveryCategory.VIDEOS) put("type", "video")
    })
}

private val DiscoveryCategory.serverId: String get() = filter?.removeSuffix("_id") ?: when (this) {
    DiscoveryCategory.VIDEOS -> "video"; DiscoveryCategory.SIMILAR -> "similar"; DiscoveryCategory.MAP -> "map"; else -> "recently_added"
}

internal fun discoveryCategoryIds(data: JsonObject): List<String> =
    (data.arr("list") ?: error(bi("Photos 未返回自动相册类别", "Photos did not return the automatic album categories"))).mapNotNull { (it as? JsonObject)?.str("id")?.takeIf(String::isNotEmpty) }.distinct()

internal sealed interface DiscoveryEdit {
    data class Rename(val group: DiscoveryGroup, val name: String) : DiscoveryEdit
    data class Merge(val source: DiscoveryGroup, val target: DiscoveryGroup) : DiscoveryEdit
    data class Visibility(val group: DiscoveryGroup) : DiscoveryEdit
}

internal data class DiscoveryWrite(val api: String, val method: String, val version: Int, val params: Map<String, String>)
internal fun discoveryWrite(space: PhotoSpace, category: DiscoveryCategory, edit: DiscoveryEdit): DiscoveryWrite {
    val api = "${space.apiPrefix}.Browse.${category.browse}"
    return when (edit) {
        is DiscoveryEdit.Rename -> {
            require(category == DiscoveryCategory.PEOPLE && edit.name.isNotBlank())
            DiscoveryWrite(api, "set", 1, mapOf("id" to edit.group.id.toString(), "name" to edit.name.trim()))
        }
        is DiscoveryEdit.Merge -> {
            require(category == DiscoveryCategory.PEOPLE && edit.source.id != edit.target.id)
            DiscoveryWrite(api, "merge", 2, mapOf("target_id" to edit.target.id.toString(), "merged_id" to "[${edit.source.id}]", "name" to edit.target.name))
        }
        is DiscoveryEdit.Visibility -> when (category) {
            DiscoveryCategory.PEOPLE -> DiscoveryWrite(api, "show", 1, mapOf("id" to "[${edit.group.id}]", "show" to (!edit.group.visible).toString()))
            DiscoveryCategory.CONCEPTS -> DiscoveryWrite(api, "set_visibility", 2, mapOf("id" to "[${edit.group.id}]", "visibility" to (!edit.group.visible).toString()))
            else -> error(bi("此分类没有显隐设置", "This category has no visibility settings"))
        }
    }
}

private suspend fun PhotosRepository.discoveryPage(req: DiscoveryRequest) =
    client.get(api = req.api, preferredVersion = req.version, method = "list", params = req.params)

internal fun discoveryError(failure: Exception, space: PhotoSpace, kind: DiscoveryCategory): String =
    when ((failure as? DsmException)?.code) {
        105, 126, 160, 800, 801, 803, 804, 805 -> bi("当前账号没有访问${space.label}「${kind.title}」的权限。", "This account does not have access to ${kind.title} in ${space.label}.")
        102, 103, 104 -> bi("此 Photos 版本未提供「${kind.title}」接口。", "This version of Photos does not provide the ${kind.title} API.")
        901, 902 -> bi("Photos 正在处理人脸，请稍后刷新。", "Photos is processing faces. Refresh later.")
        else -> failure.message ?: bi("加载${kind.title}失败", "Could not load ${kind.title}")
    }

@Composable
fun PhotoDiscovery(
    viewModel: PhotosViewModel,
    space: PhotoSpace,
    baseUrl: String,
    imageLoader: ImageLoader,
    onOpenItem: (List<PhotoItem>, Int) -> Unit,
    onSubpageChange: (Boolean) -> Unit = {},
    onSelectionChange: (Boolean) -> Unit = {}
) {
    key(space, baseUrl) {
        val visualStyle by AppVisualState.style.collectAsStateWithLifecycle()
        val listBottomPadding = if (visualStyle.usesFloatingDock) 108.dp else 16.dp
        var kind by rememberSaveable { mutableStateOf<DiscoveryCategory?>(null) }
        var groupId by rememberSaveable { mutableStateOf<Long?>(null) }
        var groupTitle by rememberSaveable { mutableStateOf("") }
        var mapFromPlaces by rememberSaveable { mutableStateOf(false) }
        LaunchedEffect(kind) { onSubpageChange(kind != null) }
        val up = { if (mapFromPlaces) { kind = DiscoveryCategory.PLACES; mapFromPlaces = false }
            else if (groupId != null) { groupId = null; groupTitle = "" } else kind = null }
        BackHandler(enabled = kind != null) { up() }
        val category = kind
        val selection = key(category, groupId) { rememberPhotoResultSelection(onSelectionChange) }
        if (category == null) {
            var featured by remember { mutableStateOf<List<String>?>(null) }
            var categoryError by remember { mutableStateOf(false) }
            LaunchedEffect(viewModel) {
                val client = viewModel.repository.client
                if (client.isApiAvailable("SYNO.Foto.Browse.Category")) {
                    try { featured = discoveryCategoryIds(client.get("SYNO.Foto.Browse.Category", 1, "get")) }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { categoryError = true }
                }
            }
            val choices = DiscoveryCategory.entries.sortedBy {
                featured?.indexOf(it.serverId)?.takeIf { i -> i >= 0 } ?: Int.MAX_VALUE
            }
            val discoveryStyle by AppVisualState.style.collectAsStateWithLifecycle()
            val isGlassDiscovery = discoveryStyle == VisualStyle.GLASS
            LazyVerticalGrid(
                GridCells.Fixed(2),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = listBottomPadding),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (categoryError) item(span = { GridItemSpan(maxLineSpan) }) { Text(bi("NAS 自动相册首页设置未载入，以下按空间接口显示。", "The NAS automatic album settings were not loaded. Showing categories available in this space."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(choices) { choice ->
                    val available = viewModel.repository.client.isApiAvailable("${space.apiPrefix}.Browse.${choice.browse}")
                    Card(
                        onClick = { kind = choice },
                        enabled = available,
                        shape = RoundedCornerShape(if (isGlassDiscovery) 20.dp else 16.dp),
                        border = if (isGlassDiscovery) {
                            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f))
                        } else null,
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.size(42.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(choice.icon, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                                }
                            }
                            Text(choice.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            val subtitle = if (!available) bi("此空间未提供", "Unavailable in this space") else if (choice == DiscoveryCategory.MAP) bi("在地图上查看拍摄位置", "View photo locations on the map")
                                else if (featured?.contains(choice.serverId) == false) bi("未列入 NAS 首页", "Not on the NAS home page") else bi("点击浏览", "Tap to browse")
                            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        } else if (category == DiscoveryCategory.MAP) {
            PhotoPlacesMap(viewModel, space, baseUrl, imageLoader, onOpenItem, onBack = up, selection = selection)
        } else {
            Column(Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { if (selection.active) selection.clear() else up() }) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, bi("返回上一级", "Go up one level"))
                    }
                    Text(
                        if (groupId == null) category.title else groupTitle.ifBlank { category.fallbackTitle(requireNotNull(groupId)) },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (category == DiscoveryCategory.PLACES && groupId == null) {
                        Spacer(Modifier.weight(1f))
                        IconButton(onClick = { mapFromPlaces = true; kind = DiscoveryCategory.MAP }) {
                            Icon(Icons.Outlined.Map, bi("在地图上查看", "View on map"))
                        }
                    }
                }
                key(category, groupId) {
                    val repo = viewModel.repository
                    val selectedGroup = groupId
                    if (category == DiscoveryCategory.SIMILAR) PhotoSimilarStacks(viewModel, space, baseUrl, imageLoader, onOpenItem, selection)
                    else if (category.filter != null && selectedGroup == null) {
                        val empty = when (category) {
                            DiscoveryCategory.PEOPLE -> bi("此空间尚无人脸识别结果", "No people recognized in this space yet")
                            DiscoveryCategory.CONCEPTS -> bi("此空间尚无主题识别结果", "No subjects recognized in this space yet")
                            else -> bi("此空间暂无${category.title}", "No entries in ${category.title} in this space")
                        }
                        DiscoveryGroupsManager(repo, space, category) { showHidden, revision, mergeSource, selectTarget, menu ->
                            key(showHidden, revision) {
                                DiscoveryGrid(2, space, category, empty, { g: DiscoveryGroup -> g.id }, { offset, limit ->
                                    parseDiscoveryGroups(repo.discoveryPage(discoveryRequest(space, category, null, offset, limit, showHidden)), category)
                                }) { _, _, group ->
                                    Card(
                                        onClick = {
                                            if (mergeSource != null) selectTarget(group) else { groupId = group.id; groupTitle = group.rawTitle }
                                        },
                                        shape = RoundedCornerShape(16.dp),
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                                    ) {
                                        Column {
                                            Box(
                                                Modifier
                                                    .fillMaxWidth()
                                                    .aspectRatio(1.3f)
                                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(category.icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(30.dp))
                                                val cover = group.coverId
                                                if (cover != null && repo.client.isApiAvailable("${space.apiPrefix}.Thumbnail")) {
                                                    val url = repo.client.buildDirectUrl("${space.apiPrefix}.Thumbnail", 2, "get",
                                                        buildMap {
                                                            put("id", cover.toString()); put("type", group.coverType); put("size", "sm")
                                                            if (group.cacheKey.isNotBlank()) put("cache_key", group.cacheKey)
                                                        }, baseUrl)
                                                    AsyncImage(url, null, imageLoader = imageLoader, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                                }
                                                if (!group.visible) {
                                                    Surface(
                                                        color = Color.Black.copy(alpha = 0.6f),
                                                        shape = RoundedCornerShape(999.dp),
                                                        modifier = Modifier.align(Alignment.TopStart).padding(8.dp)
                                                    ) {
                                                        Text(bi("已隐藏", "Hidden"), color = Color.White, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
                                                    }
                                                }
                                            }
                                            Row(Modifier.padding(start = 10.dp, end = 2.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                                Column(Modifier.weight(1f)) {
                                                    Text(group.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    if (group.placeContext.isNotEmpty()) Text(group.placeContext,
                                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                                                    group.count?.let {
                                                        Text(bi("$it 项", "$it items"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                    }
                                                }
                                                menu(group)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        DiscoveryGrid(3, space, category, bi("此分类暂无媒体", "No media in this category"), { photo: PhotoItem -> photo.id }, { offset, limit ->
                            val page = repo.discoveryPage(discoveryRequest(space, category, selectedGroup, offset, limit))
                            check(page.arr("list") != null) { bi("Photos 未返回媒体列表", "Photos did not return the media list") }
                            parsePhotoItems(page, space)
                        }, photoSelection = selection, viewModel = viewModel, baseUrl = baseUrl) { rows, index, photo ->
                            val source = LocalPhotoGridPageSource.current
                            val openPaged = LocalPagedPhotoViewer.current
                            val highlightedPhotoId = rememberPhotoReturnHighlight()
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(4.dp))
                                    .photoReturnHighlightRing(photo.viewerIdentity() == highlightedPhotoId, cornerRadius = 4.dp)
                                    .photoResultClick(selection, photo) {
                                        if (source != null && openPaged != null) openPaged(source, photo) else onOpenItem(rows, index)
                                    }
                            ) {
                                AsyncImage(viewModel.thumbnailModel(photo, false, baseUrl), photo.filename, error=videoCoverPlaceholder(photo.isVideo), fallback=videoCoverPlaceholder(photo.isVideo), imageLoader = imageLoader,
                                    contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                if (photo.isVideo) Surface(
                                    color = Color.Black.copy(alpha = 0.65f),
                                    shape = RoundedCornerShape(999.dp),
                                    modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp)
                                ) {
                                    Icon(Icons.Outlined.PlayCircle, bi("视频", "Videos"), tint = Color.White, modifier = Modifier.padding(3.dp).size(14.dp))
                                }
                                PhotoResultSelectionBadge(selection.contains(photo), Modifier.align(Alignment.TopEnd))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiscoveryGroupsManager(
    repo: PhotosRepository, space: PhotoSpace, kind: DiscoveryCategory,
    content: @Composable (showHidden: Boolean, revision: Int, mergeSource: DiscoveryGroup?,
        selectTarget: (DiscoveryGroup) -> Unit, menu: @Composable (DiscoveryGroup) -> Unit) -> Unit
) {
    val managed = kind == DiscoveryCategory.PEOPLE || kind == DiscoveryCategory.CONCEPTS
    var showHidden by rememberSaveable { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    var source by remember { mutableStateOf<DiscoveryGroup?>(null) }
    var edit by remember { mutableStateOf<DiscoveryEdit?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    if (managed) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Text(if (source != null) bi("选择要保留的目标人物", "Choose the person to keep") else bi("包含已隐藏的${kind.title}", "Include hidden entries: ${kind.title}"))
            if (source != null) TextButton(onClick = { source = null }) { Text(bi("取消合并", "Cancel merge")) }
            else Switch(checked = showHidden, onCheckedChange = { showHidden = it })
        }
    }
    content(showHidden, revision, source, { target ->
        val from = source
        if (from != null && target.id != from.id) {
            edit = DiscoveryEdit.Merge(from, target)
            failure = null
        }
    }) { group ->
        if (managed && source == null) {
            var menuOpen by remember(group.id) { mutableStateOf(false) }
            Box {
                IconButton(onClick = { menuOpen = true }) { Icon(Icons.Outlined.MoreVert, bi("管理${group.title}", "Manage ${group.title}")) }
                DropdownMenu(menuOpen, onDismissRequest = { menuOpen = false }) {
                    if (kind == DiscoveryCategory.PEOPLE) {
                        DropdownMenuItem(text = { Text(bi("人物命名", "Name this person")) }, onClick = {
                            edit = DiscoveryEdit.Rename(group, group.name); failure = null; menuOpen = false
                        })
                        DropdownMenuItem(text = { Text(bi("合并到其他人物", "Merge with another person")) }, onClick = { source = group; menuOpen = false })
                    }
                    DropdownMenuItem(text = { Text(if (group.visible) bi("隐藏", "Hide") else bi("恢复显示", "Unhide")) }, onClick = {
                        edit = DiscoveryEdit.Visibility(group); failure = null; menuOpen = false
                    })
                }
            }
        }
    }
    val change = edit ?: return
    val action = when (change) {
        is DiscoveryEdit.Rename -> bi("人物命名", "Name this person")
        is DiscoveryEdit.Merge -> bi("合并人物", "Merge people")
        is DiscoveryEdit.Visibility -> if (change.group.visible) bi("隐藏${kind.title}", "Hide ${kind.title}") else bi("恢复显示", "Unhide")
    }
    AlertDialog(onDismissRequest = { if (!busy) edit = null }, title = { Text(action) }, text = {
        Column {
            when (change) {
                is DiscoveryEdit.Rename -> OutlinedTextField(value = change.name, onValueChange = { edit = change.copy(name = it) },
                    singleLine = true, label = { Text(bi("姓名", "Name")) }, enabled = !busy)
                is DiscoveryEdit.Merge -> Text(bi("将「${change.source.title}」合并到「${change.target.title}」？两组照片将归入目标人物。", "Merge “${change.source.title}” into “${change.target.title}”? Both sets of photos will be filed under the target person."))
                is DiscoveryEdit.Visibility -> Text(if (change.group.visible)
                    bi("隐藏「${change.group.title}」？照片仍会保留，可以在“包含已隐藏的${kind.title}”中恢复。", "Hide “${change.group.title}”? The photos will be kept. To restore it, include hidden entries in ${kind.title}.")
                    else bi("重新显示「${change.group.title}」？", "Show “${change.group.title}” again?"))
            }
            failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }, confirmButton = {
        TextButton(enabled = !busy && (change !is DiscoveryEdit.Rename || change.name.isNotBlank()), onClick = {
            busy = true; failure = null
            scope.launch {
                try {
                    val write = discoveryWrite(space, kind, change)
                    repo.client.post(write.api, write.version, write.method, write.params)
                    edit = null; source = null; revision++
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failure = discoveryError(e, space, kind)
                } finally { busy = false }
            }
        }) { Text(if (busy) bi("正在保存…", "Saving…") else bi("确认", "Confirm")) }
    }, dismissButton = { TextButton(enabled = !busy, onClick = { edit = null }) { Text(bi("取消", "Cancel")) } })
}

@Composable
internal fun <T> DiscoveryGrid(columns: Int, space: PhotoSpace, category: DiscoveryCategory, empty: String, id: (T) -> Long,
    load: suspend (offset: Int, limit: Int) -> List<T>,
    photoSelection: PhotoResultSelection? = null, viewModel: PhotosViewModel? = null, baseUrl: String = "",
    onMutated: (List<PhotoItem>, PhotoBatchAction) -> Unit = { _, _ -> },
    cell: @Composable (List<T>, Int, T) -> Unit) {
    val pageSize = 48
    val pages = remember { LibraryListing<T>(id, pageSize) }
    LaunchedEffect(pages.request) {
        pages.load({ discoveryError(it, space, category) }) { load(it, pageSize) }
    }
    val visualStyle by AppVisualState.style.collectAsStateWithLifecycle()
    val listBottomPadding = if (visualStyle.usesFloatingDock) 108.dp else 16.dp
    val hidden = LocalRemovedPhotoPaths.current
    val visibleRows = pages.rows.filterNot { it is PhotoItem && hidden.hides(it) }
    val visiblePhotos = visibleRows.filterIsInstance<PhotoItem>()
    val grid = photoReturnGrid { target -> photoReturnIndex(visibleRows, target) { it as? PhotoItem } }
    val source = rememberPhotoPageSource(
        PhotoPageView(visiblePhotos, pages.more, pages.loading, pages.error),
        pages::requestMore
    )
    PrefetchPhotoPage(visibleRows.size, pages.more, pages.loading, pages.error, lastVisible = {
        grid.layoutInfo.visibleItemsInfo.lastOrNull { it.index < visibleRows.size }?.index ?: -1
    }) { pages.requestMore() }
    Box(Modifier.fillMaxSize()) {
        val gestures = if (photoSelection == null) Modifier else Modifier.favoriteDragSelection(
            grid, true, { visiblePhotos.map(PhotoItem::viewerIdentity) }, photoSelection.ids, select = { photoSelection.ids = it }
        )
        LazyVerticalGrid(
            GridCells.Fixed(columns),
            modifier = Modifier.fillMaxSize().then(gestures),
            state = grid,
            contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 8.dp,
                bottom = maxOf(listBottomPadding, if (photoSelection?.active == true) 88.dp else 0.dp)),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            itemsIndexed(visibleRows, key = { _, entry -> id(entry) }) { index, entry ->
                CompositionLocalProvider(LocalPhotoGridPageSource provides source) { cell(visibleRows, index, entry) }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.fillMaxWidth().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    when {
                        pages.loading -> CircularProgressIndicator(Modifier.size(24.dp))
                        pages.error != null -> {
                            Text(pages.error.orEmpty(), color = MaterialTheme.colorScheme.error)
                            TextButton(onClick = { pages.requestMore(retry = true) }) { Text(bi("重试", "Retry")) }
                        }
                        pages.rows.isEmpty() -> Text(empty, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        if (photoSelection != null && viewModel != null) {
            PhotoResultSelectionBar(photoSelection, visiblePhotos, viewModel, baseUrl, Modifier.align(Alignment.BottomCenter)) { changed, action ->
                if (action == PhotoBatchAction.DELETE) pages.removeAcknowledged(changed.map { it.id }.toSet())
                if (action == PhotoBatchAction.MOVE) pages.restart()
                onMutated(changed, action)
            }
        }
    }
}
