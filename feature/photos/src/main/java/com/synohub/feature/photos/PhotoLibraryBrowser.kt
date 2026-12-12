package com.synohub.feature.photos

import com.synohub.core.dsm.bi
import com.synohub.core.player.GlassHudPill
import com.synohub.core.player.GlassSelectionHeader
import com.synohub.core.player.videoCoverPlaceholder

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.ImageLoader
import coil.compose.AsyncImage
import com.synohub.core.dsm.AppVisualState
import com.synohub.core.dsm.DsmException
import com.synohub.core.dsm.DsmFormatters
import com.synohub.core.dsm.VisualStyle
import com.synohub.core.dsm.arr
import com.synohub.core.dsm.longVal
import com.synohub.core.dsm.obj
import com.synohub.core.dsm.str
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.jsonObject

internal data class LibraryFolder(val id: Long, val name: String)
private const val PAGE_SIZE = 60

internal suspend fun PhotosRepository.libraryRoot(space: PhotoSpace): Long {
    val data = client.get("${space.apiPrefix}.Browse.Folder", 2, "get", mapOf("id" to "0"))
    return data.obj("folder")?.longVal("id", -1)?.takeIf { it >= 0 } ?: error(bi("群晖未返回根目录", "The NAS did not return the root folder"))
}

internal suspend fun PhotosRepository.libraryFolders(space: PhotoSpace, parent: Long, offset: Int): List<LibraryFolder> {
    val data = client.get("${space.apiPrefix}.Browse.Folder", 2, "list", mapOf(
        "id" to parent.toString(), "offset" to offset.toString(), "limit" to PAGE_SIZE.toString(),
        "sort_by" to "filename", "sort_direction" to "asc"
    ))
    return data.arr("list")?.map { element ->
        val folder = element.jsonObject
        LibraryFolder(folder.longVal("id"), folder.str("name"))
    } ?: error(bi("群晖未返回文件夹列表", "The NAS did not return the folder list"))
}

internal suspend fun PhotosRepository.libraryMedia(space: PhotoSpace, folder: Long?, keyword: String, offset: Int, limit: Int = PAGE_SIZE): List<PhotoItem> {
    val paging = mapOf("offset" to offset.toString(), "limit" to limit.toString(), "additional" to """["thumbnail","video_meta","folder"]""")
    val data = if (keyword.isNotBlank()) {
        client.get("${space.apiPrefix}.Search.Search", 7, "list_item", paging + ("keyword" to keyword))
    } else {
        client.get("${space.apiPrefix}.Browse.Item", 7, "list", paging + mapOf(
            "folder_id" to requireNotNull(folder).toString(), "sort_by" to "filename", "sort_direction" to "asc"
        ))
    }
    return parsePhotoItems(data, space)
}

private suspend fun PhotosRepository.libraryCoverMedia(space: PhotoSpace, root: Long, requests: Semaphore): List<PhotoItem> {
    suspend fun <T> read(fetch: suspend () -> List<T>): List<T> = try {
        requests.withPermit { fetch() }
    } catch (e: DsmException) {
        if (e.code != DsmException.CODE_NO_PERMISSION) throw e
        emptyList()
    }

    // Prefer the folder's own photos, then the nearest descendant with photos.
    val remaining = ArrayDeque<Long>()
    remaining.add(root)
    while (remaining.isNotEmpty()) {
        val folder = remaining.removeFirst()
        val media = read { libraryMedia(space, folder, "", 0, limit = 4) }
        if (media.isNotEmpty()) return media.take(4)
        var offset = 0
        do {
            val children = read { libraryFolders(space, folder, offset) }
            children.forEach { remaining.addLast(it.id) }
            offset += children.size
        } while (children.size == PAGE_SIZE)
    }
    return emptyList()
}

// Folder and media listings page independently; a shared folder may allow browsing but not reading its photos.
internal class LibraryListing<T>(
    private val identity: (T) -> Any? = { it },
    private val pageSize: Int = PAGE_SIZE
) {
    var rows by mutableStateOf(emptyList<T>())
    var request by mutableIntStateOf(0)
    var loading by mutableStateOf(true)
    var more by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    private var nextOffset = 0

    fun requestMore(retry: Boolean = false) {
        if (loading || if (retry) error == null else error != null || !more) return
        loading = true
        request++
    }

    fun restart() {
        rows = emptyList()
        nextOffset = 0
        more = false
        error = null
        loading = true
        request++
    }

    fun removeAcknowledged(removed: Set<Any?>) {
        val remaining = rows.filterNot { identity(it) in removed }
        nextOffset = (nextOffset - (rows.size - remaining.size)).coerceAtLeast(0)
        rows = remaining
    }

    suspend fun load(failure: (Exception) -> String = { it.message ?: bi("读取失败", "Could not load") },
        fetch: suspend (Int) -> List<T>) {
        val requested = request
        loading = true
        error = null
        try {
            val page = fetch(nextOffset)
            if (requested != request) return
            val merged = (rows + page).distinctBy(identity)
            nextOffset += page.size
            more = page.size >= pageSize && merged.size > rows.size
            rows = merged
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (requested == request) error = failure(e)
        } finally {
            if (requested == request) loading = false
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PhotoLibraryBrowser(
    viewModel: PhotosViewModel,
    space: PhotoSpace,
    uploadRevision: Long,
    baseUrl: String,
    imageLoader: ImageLoader,
    onOpenItem: (List<PhotoItem>, Int) -> Unit,
    onSubpageChange: (Boolean) -> Unit = {},
    onSelectionChange: (Boolean) -> Unit = {},
    uploadHere: (String) -> Unit
) {
    key(space, baseUrl) {
        val visualStyle by AppVisualState.style.collectAsStateWithLifecycle()
        val listBottomPadding = if (visualStyle.usesFloatingDock) 108.dp else 24.dp
        var path by remember { mutableStateOf(emptyList<LibraryFolder>()) }
        var text by remember { mutableStateOf("") }
        var keyword by remember { mutableStateOf("") }
        var searchExpanded by rememberSaveable { mutableStateOf(false) }
        var moreMenuOpen by remember { mutableStateOf(false) }
        var isGridView by rememberSaveable { mutableStateOf(true) }
        var operation by remember { mutableStateOf<Pair<LibraryAction, LibraryEntry>?>(null) }
        var revision by remember { mutableIntStateOf(0) }
        var taskId by remember { mutableStateOf<Long?>(null) }
        var notice by remember { mutableStateOf("") }
        LaunchedEffect(path.isNotEmpty(), keyword.isNotEmpty()) {
            onSubpageChange(path.isNotEmpty() || keyword.isNotEmpty())
        }
        val choose: (LibraryAction, LibraryEntry) -> Unit = { action, entry -> operation = action to entry }
        LaunchedEffect(taskId) {
            val task = taskId ?: return@LaunchedEffect
            try { notice = viewModel.repository.libraryTaskResult(task) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { notice = e.message ?: bi("读取群晖任务结果失败", "Could not retrieve the NAS task result") }
            taskId = null
            revision++
        }
        operation?.let { (action, entry) ->
            LibraryActionDialog(viewModel.repository, action, entry, dismiss = { operation = null }) { task ->
                operation = null
                if (task == null) { notice = bi("已${action.label}", "${action.label}: done"); revision++ }
                else { notice = bi("群晖正在${action.label}…", "NAS operation in progress: ${action.label}…"); taskId = task }
            }
        }
        val keyboard = LocalSoftwareKeyboardController.current
        val search = { keyword = text.trim(); keyboard?.hide(); Unit }
        val up = {
            if (keyword.isNotEmpty() || searchExpanded) {
                keyword = ""
                text = ""
                searchExpanded = false
            } else {
                path = path.dropLast(1)
            }
        }
        var selection by remember(path, keyword) { mutableStateOf(emptySet<Long>()) }
        LaunchedEffect(selection.isNotEmpty()) { onSelectionChange(selection.isNotEmpty()) }
        DisposableEffect(Unit) { onDispose { onSelectionChange(false) } }
        BackHandler(enabled = selection.isNotEmpty() || searchExpanded || keyword.isNotEmpty() || path.isNotEmpty()) {
            if (selection.isNotEmpty()) selection = emptySet() else up()
        }
        val permState = if (space == PhotoSpace.SHARED && path.isNotEmpty()) {
            rememberTeamFolderPermission(viewModel.repository, path.last())
        } else null
        var currentFolderId by remember(path.lastOrNull()?.id, keyword) { mutableStateOf(path.lastOrNull()?.id) }
        var loadedMediaIds by remember(path.lastOrNull()?.id, keyword) { mutableStateOf(emptySet<Long>()) }

        Column(Modifier.fillMaxSize()) {
            if (searchExpanded || keyword.isNotEmpty() || text.isNotEmpty()) {
                OutlinedTextField(
                    value = text, onValueChange = { text = it; if (it.isBlank()) keyword = "" },
                    placeholder = { Text(bi("搜索${space.label}的照片和视频", "Search photos and videos in ${space.label}")) }, singleLine = true,
                    shape = RoundedCornerShape(24.dp),
                    leadingIcon = { Icon(Icons.Outlined.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    trailingIcon = {
                        Row {
                            IconButton(onClick = { text = ""; keyword = ""; searchExpanded = false }) {
                                Icon(Icons.Outlined.Clear, bi("清除搜索", "Clear search"))
                            }
                            if (text.isNotBlank()) IconButton(onClick = search) { Icon(Icons.Outlined.Search, bi("搜索", "Search")) }
                        }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { search() })
                )
            }
            if (selection.isNotEmpty()) {
                GlassSelectionHeader(
                    selectedCount = selection.size,
                    closeDescription = bi("退出多选", "Exit selection"),
                    onClose = { selection = emptySet() }
                ) {
                    if (loadedMediaIds.isNotEmpty()) {
                        val allSelected = loadedMediaIds.all { it in selection }
                        TextButton(onClick = {
                            selection = if (allSelected) emptySet() else loadedMediaIds
                        }) {
                            Icon(Icons.Outlined.SelectAll, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (allSelected) bi("取消全选", "Clear all") else bi("全选", "Select all"), maxLines = 1, softWrap = false)
                        }
                    }
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 2.dp)
                ) {
                    if (keyword.isNotEmpty() || path.isNotEmpty()) {
                        IconButton(onClick = up, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, if (keyword.isNotEmpty()) bi("返回文件夹", "Back to folder") else bi("上一级", "Parent folder"), modifier = Modifier.size(20.dp))
                        }
                    }
                    Text(
                        if (keyword.isNotEmpty()) bi("搜索 · $keyword", "Search · $keyword") else path.lastOrNull()?.name?.substringAfterLast('/') ?: bi("${space.label} 根目录", "${space.label} root"),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(horizontal = 4.dp)
                    )
                    IconButton(
                        onClick = { searchExpanded = !searchExpanded },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(Icons.Outlined.Search, contentDescription = bi("搜索照片", "Search photos"), modifier = Modifier.size(20.dp))
                    }
                    if (keyword.isEmpty()) {
                        IconButton(
                            onClick = { uploadHere(folderUploadPath(space, path)) },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(Icons.Outlined.Upload, contentDescription = bi("上传到此", "Upload here"), modifier = Modifier.size(20.dp))
                        }
                    }
                    IconButton(
                        onClick = { isGridView = !isGridView },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            if (isGridView) Icons.AutoMirrored.Outlined.ViewList else Icons.Outlined.GridView,
                            contentDescription = if (isGridView) bi("切换为列表视图", "Switch to list view") else bi("切换为缩略图视图", "Switch to thumbnail view"),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    if (keyword.isEmpty()) {
                        Box {
                            IconButton(onClick = { moreMenuOpen = true }, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Outlined.MoreVert, contentDescription = bi("更多操作", "More options"), modifier = Modifier.size(20.dp))
                            }
                            DropdownMenu(expanded = moreMenuOpen, onDismissRequest = { moreMenuOpen = false }) {
                                DropdownMenuItem(
                                    text = { Text(bi("新建文件夹", "New folder")) },
                                    leadingIcon = { Icon(Icons.Outlined.CreateNewFolder, null) },
                                    enabled = taskId == null && currentFolderId != null,
                                    onClick = {
                                        moreMenuOpen = false
                                        currentFolderId?.let { fid ->
                                            choose(
                                                LibraryAction.CREATE,
                                                LibraryEntry(space, fid, path.lastOrNull()?.name ?: "/", true)
                                            )
                                        }
                                    }
                                )
                                if (permState?.canManage == true) {
                                    DropdownMenuItem(
                                        text = { Text(bi("文件夹权限", "Folder permissions")) },
                                        leadingIcon = { Icon(Icons.Outlined.Lock, null) },
                                        onClick = {
                                            moreMenuOpen = false
                                            permState.open()
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (notice.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Text(notice, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall)
                }
            }
            key(path.lastOrNull()?.id, keyword, revision, uploadRevision) {
                val repo = viewModel.repository
                var folderId by remember { mutableStateOf(path.lastOrNull()?.id) }
                LaunchedEffect(folderId) { currentFolderId = folderId }
                var rootError by remember { mutableStateOf<String?>(null) }
                var rootAttempt by remember { mutableIntStateOf(0) }
                LaunchedEffect(rootAttempt) {
                    if (folderId == null && keyword.isEmpty()) {
                        rootError = null
                        try { folderId = repo.libraryRoot(space) }
                        catch (e: CancellationException) { throw e }
                        catch (e: Exception) { rootError = e.message ?: bi("读取根目录失败", "Could not load the root folder") }
                    }
                }
                if (folderId == null && keyword.isEmpty()) {
                    if (rootError == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                    else ListStatus(rootError, false, false) { rootAttempt++ }
                } else {
                    val folders = remember { LibraryListing(LibraryFolder::id) }
                    val media = remember { LibraryListing(PhotoItem::viewerIdentity) }
                    val searching = keyword.isNotEmpty()
                    if (!searching) LaunchedEffect(folders.request) {
                        folders.load { repo.libraryFolders(space, requireNotNull(folderId), it) }
                    }
                    LaunchedEffect(media.request) {
                        media.load { repo.libraryMedia(space, folderId, keyword, it).also { page -> viewModel.reconcileIndexedFiles(page) } }
                    }
                    val removed = LocalRemovedPhotoPaths.current
                    val visibleMedia = media.rows.filterNot(removed::hides)
                    LaunchedEffect(visibleMedia) { loadedMediaIds = visibleMedia.map { it.id }.toSet() }
                    val pageSource = rememberPhotoPageSource(
                        PhotoPageView(visibleMedia, media.more, media.loading, media.error), media::requestMore
                    )
                    val openPaged = LocalPagedPhotoViewer.current
                    fun open(item: PhotoItem, index: Int) {
                        if (openPaged != null) openPaged(pageSource, item) else onOpenItem(visibleMedia, index)
                    }
                    val ids = visibleMedia.map { it.id }
                    fun toggle(id: Long) { selection = if (id in selection) selection - id else selection + id }
                    var batchRequest by remember { mutableStateOf<PhotoBatchActionRequest?>(null) }
                    val selectedMedia = visibleMedia.filter { it.id in selection }
                    fun request(action: PhotoBatchAction, items: List<PhotoItem>) {
                        batchRequest = PhotoBatchActionRequest(action, items)
                    }
                    fun choosePhoto(action: LibraryAction, entry: LibraryEntry, item: PhotoItem) {
                        when (action) {
                            LibraryAction.MOVE -> request(PhotoBatchAction.MOVE, listOf(item))
                            LibraryAction.COPY -> request(PhotoBatchAction.COPY, listOf(item))
                            else -> choose(action, entry)
                        }
                    }
                    PhotoBatchActionDialogs(viewModel, batchRequest, dismiss = { batchRequest = null }) { completed, action ->
                        selection = selection - completed.map { it.id }.toSet()
                        if (action == PhotoBatchAction.DELETE) media.removeAcknowledged(completed.map(PhotoItem::viewerIdentity).toSet())
                        else media.restart()
                    }
                    val covers = remember { HashMap<Long, List<PhotoItem>>() }
                    val coverRequests = remember { Semaphore(3) }
                    val bottomPadding = listBottomPadding + if (selection.isEmpty()) 0.dp else 48.dp
                    val libraryHaze = remember { HazeState() }
                    val isDark = MaterialTheme.colorScheme.background.red < 0.2f
                    val isLightGlass = visualStyle == VisualStyle.GLASS && !isDark
                    val cardHairline = if (isLightGlass) Color(0xFFE8EAEE) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                    val cardSurface = if (isLightGlass) Color.White else MaterialTheme.colorScheme.surfaceContainerLow
                    Box(Modifier.fillMaxSize()) {
                    if (isGridView) {
                        val folderStatus = !searching && (folders.loading || folders.error != null)
                        val mediaHeading = !searching && folders.rows.isNotEmpty() && visibleMedia.isNotEmpty()
                        val leading = (if (searching) 0 else folders.rows.size) +
                            (if (folderStatus) 1 else 0) + (if (mediaHeading) 1 else 0)
                        val folderCols = LocalConfiguration.current.screenWidthDp.let {
                            when {
                                it >= 840 -> 5
                                it >= 600 -> 4
                                it >= 340 -> 3
                                else -> 2
                            }
                        }
                        val (photoCols, zoom) = rememberPhotoGridDensity()
                        var lastCols by remember { mutableIntStateOf(photoCols) }
                        var showDensityHud by remember { mutableStateOf(false) }
                        LaunchedEffect(photoCols) {
                            if (photoCols != lastCols) {
                                lastCols = photoCols
                                showDensityHud = true
                                kotlinx.coroutines.delay(1100)
                                showDensityHud = false
                            }
                        }
                        val highlightedPhotoId = rememberPhotoReturnHighlight()
                        val grid = photoReturnGrid { target -> photoReturnIndex(visibleMedia, target, leading) { it } }
                        if (!searching) PrefetchPhotoPage(folders.rows.size, folders.more, folders.loading, folders.error,
                            lastVisible = { grid.layoutInfo.visibleItemsInfo.lastOrNull { it.index < folders.rows.size }?.index ?: -1 },
                            load = { folders.requestMore() })
                        PrefetchPhotoPage(visibleMedia.size, media.more, media.loading, media.error,
                            lastVisible = { grid.layoutInfo.visibleItemsInfo.lastOrNull { it.index in leading until leading + visibleMedia.size }?.index?.minus(leading) ?: -1 },
                            load = { media.requestMore() })
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(folderCols * photoCols),
                            state = grid,
                            modifier = Modifier.fillMaxSize().haze(state = libraryHaze).then(zoom).favoriteDragSelection(grid, true, { ids }, selection,
                                itemIndex = { it - leading }, select = { selection = it }),
                            contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 4.dp, bottom = bottomPadding),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (!searching) {
                                items(folders.rows, key = { "folder-${it.id}" }, span = { GridItemSpan(photoCols) }) { folder ->
                                    val folderName = folder.name.substringAfterLast('/')
                                    Surface(
                                        shape = RoundedCornerShape(16.dp),
                                        color = cardSurface,
                                        border = BorderStroke(1.dp, cardHairline),
                                        modifier = Modifier
                                            .animateItem(
                                                fadeInSpec = tween(160),
                                                placementSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
                                                fadeOutSpec = tween(140)
                                            )
                                            .fillMaxWidth()
                                            .then(
                                                if (isLightGlass) Modifier.shadow(
                                                    elevation = 4.dp,
                                                    shape = RoundedCornerShape(16.dp),
                                                    ambientColor = Color.Black.copy(alpha = 0.05f),
                                                    spotColor = Color.Black.copy(alpha = 0.05f),
                                                    clip = false
                                                ) else Modifier
                                            )
                                            .clip(RoundedCornerShape(16.dp))
                                            .clickable { path = path + folder; selection = emptySet() }
                                    ) {
                                        Column {
                                            LibraryFolderCover(
                                                folder = folder,
                                                cache = covers,
                                                requests = coverRequests,
                                                viewModel = viewModel,
                                                space = space,
                                                baseUrl = baseUrl,
                                                imageLoader = imageLoader,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(start = 5.dp, end = 5.dp, top = 5.dp)
                                                    .aspectRatio(1f)
                                                    .clip(RoundedCornerShape(12.dp))
                                            )
                                            Row(
                                                modifier = Modifier.padding(start = 10.dp, end = 2.dp, top = 4.dp, bottom = 6.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    folderName,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.Medium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                LibraryActionMenu(LibraryEntry(space, folder.id, folderName, true), taskId == null, choose)
                                            }
                                        }
                                    }
                                }
                                if (folderStatus) {
                                    item(span = { GridItemSpan(maxLineSpan) }) {
                                        ListStatus(folders.error, folders.loading, false) { folders.requestMore(retry = true) }
                                    }
                                }
                            }
                            if (mediaHeading) {
                                item(span = { GridItemSpan(maxLineSpan) }) {
                                    Text(
                                        bi("照片与视频", "Photos and videos"),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
                                    )
                                }
                            }
                            itemsIndexed(visibleMedia, key = { _, item -> "media-${item.id}" }, span = { _, _ -> GridItemSpan(folderCols) }) { index, item ->
                                var itemMenu by remember(item.id) { mutableStateOf(false) }
                                val entry = LibraryEntry(item.space, item.id, item.filename, false)
                                val isSelected = item.id in selection
                                val tileBg by animateColorAsState(
                                    targetValue = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                                    animationSpec = tween(160),
                                    label = "libTileBg"
                                )
                                val tileInset by animateDpAsState(
                                    targetValue = if (isSelected) 5.dp else 0.dp,
                                    animationSpec = tween(160),
                                    label = "libTileInset"
                                )
                                val tileCorner by animateDpAsState(
                                    targetValue = if (isSelected) 8.dp else 6.dp,
                                    animationSpec = tween(160),
                                    label = "libTileCorner"
                                )
                                Box(
                                    modifier = Modifier
                                        .animateItem(
                                            fadeInSpec = tween(160),
                                            placementSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
                                            fadeOutSpec = tween(140)
                                        )
                                        .aspectRatio(1f)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(tileBg)
                                        .photoReturnHighlightRing(item.viewerIdentity() == highlightedPhotoId, cornerRadius = 6.dp)
                                        .semantics { selected = isSelected; onLongClick(bi("多选", "Select")) { toggle(item.id); true } }
                                        .clickable { if (selection.isEmpty()) open(item, index) else toggle(item.id) }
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
                                    androidx.compose.animation.AnimatedVisibility(
                                        visible = isSelected,
                                        modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
                                        enter = fadeIn(tween(140)) + scaleIn(
                                            initialScale = 0.6f,
                                            animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium)
                                        ),
                                        exit = fadeOut(tween(110)) + scaleOut(targetScale = 0.6f)
                                    ) {
                                        Icon(Icons.Filled.CheckCircle, bi("已选", "Selected"), tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(22.dp).background(MaterialTheme.colorScheme.surface, CircleShape))
                                    }
                                    if (!isSelected && selection.isEmpty()) Box(Modifier.align(Alignment.TopEnd)) {
                                        IconButton(
                                            onClick = { itemMenu = true },
                                            enabled = taskId == null,
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Surface(color = Color.Black.copy(alpha = 0.4f), shape = RoundedCornerShape(999.dp)) {
                                                Icon(Icons.Outlined.MoreVert, bi("操作 ${item.filename}", "Options for ${item.filename}"), tint = Color.White, modifier = Modifier.padding(2.dp).size(15.dp))
                                            }
                                        }
                                        DropdownMenu(expanded = itemMenu, onDismissRequest = { itemMenu = false }) {
                                            listOf(LibraryAction.RENAME, LibraryAction.MOVE, LibraryAction.COPY).forEach { action ->
                                                DropdownMenuItem(text = { Text(action.label) }, onClick = { itemMenu = false; choosePhoto(action, entry, item) })
                                            }
                                            DropdownMenuItem(text = { Text(bi("删除原始文件", "Delete original")) }, onClick = {
                                                itemMenu = false
                                                request(PhotoBatchAction.DELETE, listOf(item))
                                            })
                                        }
                                    }
                                }
                            }
                            if (media.loading || media.error != null) item(span = { GridItemSpan(maxLineSpan) }) {
                                ListStatus(media.error, media.loading, false) { media.requestMore(retry = true) }
                            }
                            if (visibleMedia.isEmpty() && !media.more && !media.loading && media.error == null &&
                                (searching || (folders.rows.isEmpty() && !folders.loading && folders.error == null))) {
                                item(span = { GridItemSpan(maxLineSpan) }) {
                                    Box(Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
                                        Text(
                                            if (searching) bi("没有找到匹配的照片或视频", "No matching photos or videos") else bi("此文件夹为空", "This folder is empty"),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                        GlassHudPill(
                            visible = showDensityHud,
                            text = bi("每行 $photoCols 张", "$photoCols per row"),
                            modifier = Modifier.align(Alignment.TopCenter).padding(top = 10.dp)
                        )
                    } else {
                        val folderStatus = !searching && (folders.loading || folders.error != null)
                        val leading = if (searching) 0 else folders.rows.size + if (folderStatus) 1 else 0
                        val list = photoReturnList { target -> photoReturnIndex(visibleMedia, target, leading) { it } }
                        val highlightedPhotoId = rememberPhotoReturnHighlight()
                        if (!searching) PrefetchPhotoPage(folders.rows.size, folders.more, folders.loading, folders.error,
                            lastVisible = { list.layoutInfo.visibleItemsInfo.lastOrNull { it.index < folders.rows.size }?.index ?: -1 },
                            load = { folders.requestMore() })
                        PrefetchPhotoPage(visibleMedia.size, media.more, media.loading, media.error,
                            lastVisible = { list.layoutInfo.visibleItemsInfo.lastOrNull { it.index in leading until leading + visibleMedia.size }?.index?.minus(leading) ?: -1 },
                            load = { media.requestMore() })
                        LazyColumn(
                            state = list,
                            modifier = Modifier.fillMaxSize().haze(state = libraryHaze).photoListDragSelection(list, { ids }, selection,
                                itemIndex = { it - leading }, select = { selection = it }),
                            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = bottomPadding)
                        ) {
                            if (!searching) {
                                items(folders.rows, key = { "folder-${it.id}" }) { folder ->
                                    val folderName = folder.name.substringAfterLast('/')
                                    ListItem(
                                        headlineContent = { Text(folderName, fontWeight = FontWeight.Medium) },
                                        leadingContent = {
                                            LibraryFolderCover(folder, covers, coverRequests, viewModel, space, baseUrl, imageLoader,
                                                Modifier.size(52.dp).clip(RoundedCornerShape(12.dp)))
                                        },
                                        trailingContent = { LibraryActionMenu(LibraryEntry(space, folder.id, folderName, true), taskId == null, choose) },
                                        modifier = Modifier
                                            .animateItem(
                                                fadeInSpec = tween(160),
                                                placementSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
                                                fadeOutSpec = tween(140)
                                            )
                                            .clickable { path = path + folder; selection = emptySet() }
                                    )
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                                }
                                if (folderStatus) item { ListStatus(folders.error, folders.loading, false) { folders.requestMore(retry = true) } }
                            }
                            itemsIndexed(visibleMedia, key = { _, item -> "media-${item.id}" }) { index, item ->
                                val isSelected = item.id in selection
                                val rowBg by animateColorAsState(
                                    targetValue = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.32f) else Color.Transparent,
                                    animationSpec = tween(150),
                                    label = "libRowBg"
                                )
                                ListItem(
                                    colors = ListItemDefaults.colors(containerColor = rowBg),
                                    headlineContent = { Text(item.filename, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                                    supportingContent = { Text(bi("${item.dateGroupLabel()} · ${if (item.isVideo) "视频" else "照片"}", "${item.dateGroupLabel()} · ${if (item.isVideo) "Video" else "Photo"}")) },
                                    leadingContent = {
                                        AsyncImage(
                                            model = viewModel.thumbnailModel(item, false, baseUrl), error = videoCoverPlaceholder(item.isVideo), fallback = videoCoverPlaceholder(item.isVideo),
                                            imageLoader = imageLoader,
                                            contentDescription = null,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier
                                                .size(54.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .photoReturnHighlightRing(item.viewerIdentity() == highlightedPhotoId, cornerRadius = 10.dp)
                                        )
                                    },
                                    trailingContent = {
                                        if (isSelected) Icon(Icons.Filled.CheckCircle, bi("已选", "Selected"), tint = MaterialTheme.colorScheme.primary)
                                        else if (selection.isEmpty()) LibraryActionMenu(
                                            LibraryEntry(item.space, item.id, item.filename, false), taskId == null,
                                            choose = { action, entry -> choosePhoto(action, entry, item) },
                                            delete = { request(PhotoBatchAction.DELETE, listOf(item)) }
                                        )
                                    },
                                    modifier = Modifier
                                        .animateItem(
                                            fadeInSpec = tween(160),
                                            placementSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
                                            fadeOutSpec = tween(140)
                                        )
                                        .clip(RoundedCornerShape(10.dp))
                                        .semantics { selected = isSelected; onLongClick(bi("多选", "Select")) { toggle(item.id); true } }
                                        .clickable { if (selection.isEmpty()) open(item, index) else toggle(item.id) }
                                )
                            }
                            if (media.loading || media.error != null) item {
                                ListStatus(media.error, media.loading, false) { media.requestMore(retry = true) }
                            }
                            if (visibleMedia.isEmpty() && !media.loading && media.error == null &&
                                (searching || (folders.rows.isEmpty() && !folders.loading && folders.error == null))) item {
                                Box(Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
                                    Text(
                                        if (searching) bi("没有找到匹配的照片或视频", "No matching photos or videos") else bi("此文件夹为空", "This folder is empty"),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                    val libActions = buildList {
                        add(
                            PhotoBarAction(
                                icon = Icons.Outlined.Download,
                                label = bi("下载", "Download"),
                                enabled = selectedMedia.isNotEmpty(),
                                onClick = {
                                    selectedMedia.forEach { viewModel.downloadItem(it, baseUrl) }
                                    selection = emptySet()
                                }
                            )
                        )
                        addAll(photoOriginalActions(selectedMedia) { batchRequest = it })
                    }
                    AdaptivePhotoSelectionBar(
                        visible = selection.isNotEmpty(),
                        hazeState = libraryHaze,
                        actions = libActions,
                        maxWidth = 420.dp,
                        modifier = Modifier.align(Alignment.BottomCenter)
                    )
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryFolderCover(
    folder: LibraryFolder,
    cache: MutableMap<Long, List<PhotoItem>>,
    requests: Semaphore,
    viewModel: PhotosViewModel,
    space: PhotoSpace,
    baseUrl: String,
    imageLoader: ImageLoader,
    modifier: Modifier
) {
    val items by produceState(cache[folder.id].orEmpty(), folder.id, cache) {
        val loaded = cache[folder.id] ?: try {
            viewModel.repository.libraryCoverMedia(space, folder.id, requests)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Private or empty folders remain navigable even when their cover isn't available.
            emptyList()
        }
        cache[folder.id] = loaded
        value = loaded
    }
    val visible = items.filterNot(LocalRemovedPhotoPaths.current::hides).take(4)
    val background = MaterialTheme.colorScheme.surfaceContainerHighest
    Box(modifier.background(background), contentAlignment = Alignment.Center) {
        @Composable fun Tile(item: PhotoItem, tile: Modifier) {
            AsyncImage(model = viewModel.thumbnailModel(item, false, baseUrl),
                imageLoader = imageLoader, contentDescription = null, contentScale = ContentScale.Crop,
                error = videoCoverPlaceholder(item.isVideo), fallback = videoCoverPlaceholder(item.isVideo),
                modifier = tile)
        }
        Crossfade(
            targetState = visible,
            animationSpec = tween(260),
            label = "folderCover"
        ) { coverItems ->
            when (coverItems.size) {
                0 -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                        modifier = Modifier.fillMaxSize(0.46f).aspectRatio(1f)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Outlined.Folder,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.fillMaxSize(0.55f)
                            )
                        }
                    }
                }
                1 -> Tile(coverItems[0], Modifier.fillMaxSize())
                2 -> Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    Tile(coverItems[0], Modifier.weight(1f).fillMaxHeight())
                    Tile(coverItems[1], Modifier.weight(1f).fillMaxHeight())
                }
                3 -> Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    Tile(coverItems[0], Modifier.weight(1f).fillMaxHeight())
                    Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Tile(coverItems[1], Modifier.weight(1f).fillMaxWidth())
                        Tile(coverItems[2], Modifier.weight(1f).fillMaxWidth())
                    }
                }
                else -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    repeat(2) { row ->
                        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            Tile(coverItems[row * 2], Modifier.weight(1f).fillMaxHeight())
                            Tile(coverItems[row * 2 + 1], Modifier.weight(1f).fillMaxHeight())
                        }
                    }
                }
            }
        }
    }
}

internal fun folderUploadPath(space: PhotoSpace, path: List<LibraryFolder>): String {
    val root = space.uploadFolder
    return root + path.joinToString("") { "/" + it.name.substringAfterLast('/') }
}

@Composable
internal fun ListStatus(error: String?, loading: Boolean, more: Boolean, label: String = "", load: () -> Unit) {
    when {
        loading -> Box(Modifier.fillMaxWidth().padding(14.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        }
        error != null -> Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = load) { Text(bi("重试", "Retry")) }
        }
        more && label.isNotBlank() -> TextButton(onClick = load) { Text(label) }
    }
}
