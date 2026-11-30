package com.synohub.feature.photos

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.ImageLoader
import coil.compose.AsyncImage
import com.synohub.core.dsm.DsmFormatters
import com.synohub.core.dsm.arr
import com.synohub.core.dsm.longVal
import com.synohub.core.dsm.obj
import com.synohub.core.dsm.str
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.jsonObject

internal data class LibraryFolder(val id: Long, val name: String)
private const val PAGE_SIZE = 60

internal suspend fun PhotosRepository.libraryRoot(space: PhotoSpace): Long {
    val data = client.get("${space.apiPrefix}.Browse.Folder", 2, "get", mapOf("id" to "0"))
    return data.obj("folder")?.longVal("id", -1)?.takeIf { it >= 0 } ?: error("群晖未返回根目录")
}

internal suspend fun PhotosRepository.libraryFolders(space: PhotoSpace, parent: Long, offset: Int): List<LibraryFolder> {
    val data = client.get("${space.apiPrefix}.Browse.Folder", 2, "list", mapOf(
        "id" to parent.toString(), "offset" to offset.toString(), "limit" to PAGE_SIZE.toString(),
        "sort_by" to "filename", "sort_direction" to "asc"
    ))
    return data.arr("list")?.map { element ->
        val folder = element.jsonObject
        LibraryFolder(folder.longVal("id"), folder.str("name"))
    } ?: error("群晖未返回文件夹列表")
}

internal suspend fun PhotosRepository.libraryMedia(space: PhotoSpace, folder: Long?, keyword: String, offset: Int): List<PhotoItem> {
    val paging = mapOf("offset" to offset.toString(), "limit" to PAGE_SIZE.toString(), "additional" to """["thumbnail","video_meta"]""")
    val data = if (keyword.isNotBlank()) {
        client.get("${space.apiPrefix}.Search.Search", 7, "list_item", paging + ("keyword" to keyword))
    } else {
        client.get("${space.apiPrefix}.Browse.Item", 7, "list", paging + mapOf(
            "folder_id" to requireNotNull(folder).toString(), "sort_by" to "filename", "sort_direction" to "asc"
        ))
    }
    return parsePhotoItems(data, space)
}

// Folder and media listings page independently; a shared folder may allow browsing but not reading its photos.
internal class LibraryListing<T> {
    var rows by mutableStateOf(emptyList<T>())
    var request by mutableIntStateOf(0)
    var loading by mutableStateOf(true)
    var more by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)

    suspend fun load(fetch: suspend (Int) -> List<T>) {
        loading = true
        error = null
        try {
            val page = fetch(rows.size)
            rows = rows + page
            more = page.size == PAGE_SIZE
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "读取失败"
        } finally {
            loading = false
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PhotoLibraryBrowser(viewModel: PhotosViewModel, space: PhotoSpace, baseUrl: String, imageLoader: ImageLoader, onOpenItem: (List<PhotoItem>, Int) -> Unit, uploadHere: (String)->Unit) {
    key(space, baseUrl) {
        var path by remember { mutableStateOf(emptyList<LibraryFolder>()) }
        var text by remember { mutableStateOf("") }
        var keyword by remember { mutableStateOf("") }
        var isGridView by rememberSaveable { mutableStateOf(true) }
        var operation by remember { mutableStateOf<Pair<LibraryAction, LibraryEntry>?>(null) }
        var revision by remember { mutableIntStateOf(0) }
        var taskId by remember { mutableStateOf<Long?>(null) }
        var notice by remember { mutableStateOf("") }
        val choose: (LibraryAction, LibraryEntry) -> Unit = { action, entry -> operation = action to entry }
        LaunchedEffect(taskId) {
            val task = taskId ?: return@LaunchedEffect
            try { notice = viewModel.repository.libraryTaskResult(task) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { notice = e.message ?: "读取群晖任务结果失败" }
            taskId = null
            revision++
        }
        operation?.let { (action, entry) ->
            LibraryActionDialog(viewModel.repository, action, entry, dismiss = { operation = null }) { task ->
                operation = null
                if (task == null) { notice = "已${action.label}"; revision++ }
                else { notice = "群晖正在${action.label}…"; taskId = task }
            }
        }
        val keyboard = LocalSoftwareKeyboardController.current
        val search = { keyword = text.trim(); keyboard?.hide(); Unit }
        val up = { if (keyword.isNotEmpty()) { keyword = ""; text = "" } else path = path.dropLast(1) }
        BackHandler(enabled = keyword.isNotEmpty() || path.isNotEmpty(), onBack = up)
        Column(Modifier.fillMaxSize()) {
            OutlinedTextField(
                value = text, onValueChange = { text = it; if (it.isBlank()) keyword = "" },
                placeholder = { Text("搜索${space.label}的照片和视频") }, singleLine = true,
                shape = RoundedCornerShape(24.dp),
                leadingIcon = { Icon(Icons.Outlined.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                trailingIcon = {
                    Row {
                        if (text.isNotEmpty()) IconButton(onClick = { text = ""; keyword = "" }) {
                            Icon(Icons.Outlined.Clear, "清除搜索")
                        }
                        if (text.isNotBlank()) IconButton(onClick = search) { Icon(Icons.Outlined.Search, "搜索") }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { search() })
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, bottom = 2.dp)
            ) {
                if (keyword.isNotEmpty() || path.isNotEmpty()) {
                    IconButton(onClick = up, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, if (keyword.isNotEmpty()) "返回文件夹" else "上一级", modifier = Modifier.size(20.dp))
                    }
                }
                Text(
                    if (keyword.isNotEmpty()) "搜索 · $keyword" else path.lastOrNull()?.name?.substringAfterLast('/') ?: "${space.label} 根目录",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 4.dp)
                )
                if (keyword.isEmpty()) {
                    FilledTonalButton(
                        onClick = { uploadHere(folderUploadPath(space, path)) },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Icon(Icons.Outlined.Upload, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("上传到此", style = MaterialTheme.typography.labelMedium)
                    }
                }
                IconButton(
                    onClick = { isGridView = !isGridView },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        if (isGridView) Icons.AutoMirrored.Outlined.ViewList else Icons.Outlined.GridView,
                        contentDescription = if (isGridView) "切换为列表视图" else "切换为缩略图视图",
                        modifier = Modifier.size(20.dp)
                    )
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
            key(path.lastOrNull()?.id, keyword, revision) {
                val repo = viewModel.repository
                var folderId by remember { mutableStateOf(path.lastOrNull()?.id) }
                var rootError by remember { mutableStateOf<String?>(null) }
                var rootAttempt by remember { mutableIntStateOf(0) }
                LaunchedEffect(rootAttempt) {
                    if (folderId == null && keyword.isEmpty()) {
                        rootError = null
                        try { folderId = repo.libraryRoot(space) }
                        catch (e: CancellationException) { throw e }
                        catch (e: Exception) { rootError = e.message ?: "读取根目录失败" }
                    }
                }
                if (folderId == null && keyword.isEmpty()) {
                    if (rootError == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                    else ListStatus(rootError, false, false) { rootAttempt++ }
                } else {
                    val folders = remember { LibraryListing<LibraryFolder>() }
                    val media = remember { LibraryListing<PhotoItem>() }
                    val searching = keyword.isNotEmpty()
                    if (!searching) LaunchedEffect(folders.request) {
                        folders.load { repo.libraryFolders(space, requireNotNull(folderId), it) }
                    }
                    LaunchedEffect(media.request) {
                        media.load { repo.libraryMedia(space, folderId, keyword, it) }
                    }
                    if (isGridView) {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(6),
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 4.dp, bottom = 24.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (!searching) {
                                item(span = { GridItemSpan(6) }) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        OutlinedButton(
                                            enabled = taskId == null,
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                            modifier = Modifier.height(34.dp),
                                            onClick = {
                                                choose(
                                                    LibraryAction.CREATE,
                                                    LibraryEntry(space, requireNotNull(folderId), path.lastOrNull()?.name ?: "/", true)
                                                )
                                            }
                                        ) {
                                            Icon(Icons.Outlined.CreateNewFolder, null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(5.dp))
                                            Text("新建文件夹", style = MaterialTheme.typography.labelMedium)
                                        }
                                        if (space == PhotoSpace.SHARED && path.isNotEmpty()) {
                                            TeamFolderPermissionAction(repo, path.last())
                                        }
                                    }
                                }
                                items(folders.rows, key = { "folder-${it.id}" }, span = { GridItemSpan(3) }) { folder ->
                                    val folderName = folder.name.substringAfterLast('/')
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable { path = path + folder }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(start = 10.dp, end = 2.dp, top = 8.dp, bottom = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = MaterialTheme.colorScheme.primaryContainer,
                                                modifier = Modifier.size(34.dp)
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Icon(
                                                        Icons.Outlined.Folder,
                                                        null,
                                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            }
                                            Spacer(Modifier.width(8.dp))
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
                                if (folders.loading || folders.error != null || folders.more) {
                                    item(span = { GridItemSpan(6) }) {
                                        ListStatus(folders.error, folders.loading, folders.more, "更多文件夹") { folders.request++ }
                                    }
                                }
                            }
                            if (!searching && folders.rows.isNotEmpty() && media.rows.isNotEmpty()) {
                                item(span = { GridItemSpan(6) }) {
                                    Text(
                                        "照片与视频",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
                                    )
                                }
                            }
                            itemsIndexed(media.rows, key = { _, item -> "media-${item.id}" }, span = { _, _ -> GridItemSpan(2) }) { index, item ->
                                var itemMenu by remember(item.id) { mutableStateOf(false) }
                                val entry = LibraryEntry(item.space, item.id, item.filename, false)
                                Box(
                                    modifier = Modifier
                                        .aspectRatio(1f)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                        .combinedClickable(
                                            onClick = { onOpenItem(media.rows, index) },
                                            onLongClick = { if (taskId == null) itemMenu = true }
                                        )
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
                                    Box(Modifier.align(Alignment.TopEnd)) {
                                        IconButton(
                                            onClick = { itemMenu = true },
                                            enabled = taskId == null,
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Surface(color = Color.Black.copy(alpha = 0.4f), shape = RoundedCornerShape(999.dp)) {
                                                Icon(Icons.Outlined.MoreVert, "操作 ${item.filename}", tint = Color.White, modifier = Modifier.padding(2.dp).size(15.dp))
                                            }
                                        }
                                        DropdownMenu(expanded = itemMenu, onDismissRequest = { itemMenu = false }) {
                                            listOf(LibraryAction.RENAME, LibraryAction.MOVE, LibraryAction.COPY).forEach { action ->
                                                DropdownMenuItem(text = { Text(action.label) }, onClick = { itemMenu = false; choose(action, entry) })
                                            }
                                        }
                                    }
                                }
                            }
                            item(span = { GridItemSpan(6) }) {
                                ListStatus(media.error, media.loading, media.more, "更多照片和视频") { media.request++ }
                            }
                            if (media.rows.isEmpty() && !media.loading && media.error == null &&
                                (searching || (folders.rows.isEmpty() && !folders.loading && folders.error == null))) {
                                item(span = { GridItemSpan(6) }) {
                                    Box(Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
                                        Text(
                                            if (searching) "没有找到匹配的照片或视频" else "此文件夹为空",
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                            if (!searching) {
                                item {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        OutlinedButton(
                                            enabled = taskId == null,
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                            modifier = Modifier.height(34.dp),
                                            onClick = {
                                                choose(
                                                    LibraryAction.CREATE,
                                                    LibraryEntry(space, requireNotNull(folderId), path.lastOrNull()?.name ?: "/", true)
                                                )
                                            }
                                        ) {
                                            Icon(Icons.Outlined.CreateNewFolder, null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(5.dp))
                                            Text("新建文件夹", style = MaterialTheme.typography.labelMedium)
                                        }
                                        if (space == PhotoSpace.SHARED && path.isNotEmpty()) {
                                            TeamFolderPermissionAction(repo, path.last())
                                        }
                                    }
                                }
                                items(folders.rows, key = { "folder-${it.id}" }) { folder ->
                                    val folderName = folder.name.substringAfterLast('/')
                                    ListItem(
                                        headlineContent = { Text(folderName, fontWeight = FontWeight.Medium) },
                                        leadingContent = {
                                            Surface(
                                                shape = RoundedCornerShape(10.dp),
                                                color = MaterialTheme.colorScheme.primaryContainer,
                                                modifier = Modifier.size(40.dp)
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Icon(Icons.Outlined.Folder, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                                                }
                                            }
                                        },
                                        trailingContent = { LibraryActionMenu(LibraryEntry(space, folder.id, folderName, true), taskId == null, choose) },
                                        modifier = Modifier.clickable { path = path + folder }
                                    )
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                                }
                                item { ListStatus(folders.error, folders.loading, folders.more, "更多文件夹") { folders.request++ } }
                            }
                            itemsIndexed(media.rows, key = { _, item -> "media-${item.id}" }) { index, item ->
                                ListItem(
                                    headlineContent = { Text(item.filename, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                                    supportingContent = { Text("${item.dateGroupLabel()} · ${if (item.isVideo) "视频" else "照片"}") },
                                    leadingContent = {
                                        AsyncImage(
                                            model = viewModel.thumbnailModel(item, false, baseUrl),
                                            imageLoader = imageLoader,
                                            contentDescription = null,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.size(54.dp).clip(RoundedCornerShape(8.dp))
                                        )
                                    },
                                    trailingContent = { LibraryActionMenu(LibraryEntry(item.space, item.id, item.filename, false), taskId == null, choose) },
                                    modifier = Modifier.clickable { onOpenItem(media.rows, index) }
                                )
                            }
                            item { ListStatus(media.error, media.loading, media.more, "更多照片和视频") { media.request++ } }
                            if (media.rows.isEmpty() && !media.loading && media.error == null &&
                                (searching || (folders.rows.isEmpty() && !folders.loading && folders.error == null))) item {
                                Box(Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
                                    Text(
                                        if (searching) "没有找到匹配的照片或视频" else "此文件夹为空",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun folderUploadPath(space: PhotoSpace, path: List<LibraryFolder>): String {
    val root = if (space == PhotoSpace.SHARED) "/photo" else "/home/Photos"
    return root + path.joinToString("") { "/" + it.name.substringAfterLast('/') }
}

@Composable
internal fun ListStatus(error: String?, loading: Boolean, more: Boolean, label: String = "", load: () -> Unit) {
    when {
        loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
        error != null -> Column {
            Text(error, color = MaterialTheme.colorScheme.error)
            TextButton(onClick = load) { Text("重新加载") }
        }
        more -> TextButton(onClick = load) { Text(label) }
    }
}
