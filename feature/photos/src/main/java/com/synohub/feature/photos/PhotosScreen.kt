package com.synohub.feature.photos

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PhotoAlbum
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Slideshow
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.ImageLoader
import coil.compose.AsyncImage
import com.synohub.core.dsm.AppLocale
import com.synohub.core.dsm.DsmFormatters
import com.synohub.core.dsm.bi

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PhotosScreen(
    baseUrl: String,
    viewModel: PhotosViewModel,
    imageLoader: ImageLoader,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val isEnglish by AppLocale.isEnglishFlow.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resolver = LocalContext.current.applicationContext.contentResolver
    var uploadSpace by rememberSaveable { mutableStateOf<PhotoSpace?>(null) }
    var uploadFolder by rememberSaveable { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        val destination = uploadSpace
        val folder = uploadFolder
        uploadSpace = null
        uploadFolder = null
        if (destination != null && uris.isNotEmpty()) viewModel.uploadMedia(resolver, destination, uris, folder ?: destination.uploadFolder)
    }

    var preview by remember(state.space, state.tab, state.mediaFilter) { mutableStateOf<Pair<List<PhotoItem>,Int>?>(null) }
    val openViewer: (List<PhotoItem>,Int) -> Unit = { photos, i -> preview = photos.toList() to i }
    var jump by remember(state.space, state.tab, state.mediaFilter) { mutableStateOf(false) }
    var filterOpen by remember(state.space, state.tab) { mutableStateOf(false) }
    var prefsOpen by remember(state.space, state.tab) { mutableStateOf(false) }
    var beforeFavorites by rememberSaveable { mutableStateOf(PhotosTab.TIMELINE) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var showCreateAlbumDialog by remember { mutableStateOf(false) }
    var createAlbumAndAddSelected by remember { mutableStateOf(false) }
    var showAlbumPicker by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember(state.space, state.selectedAlbum?.id, state.selectedIds) { mutableStateOf(false) }
    var shareAlbumId by remember(state.selectedAlbum?.id) { mutableStateOf<Long?>(null) }
    var shareSelectedItems by remember { mutableStateOf<List<PhotoItem>>(emptyList()) }

    BackHandler(enabled = state.isSelectionMode || state.selectedAlbum != null || state.tab == PhotosTab.FAVORITES) {
        if (state.isSelectionMode) {
            viewModel.clearSelection()
        } else if (state.selectedAlbum != null) {
            viewModel.closeAlbum()
        } else viewModel.selectTab(beforeFavorites)
    }

    LaunchedEffect(state.message, state.error) {
        val text = state.message ?: state.error
        if (text != null) {
            snackbarHostState.showSnackbar(text)
            viewModel.consumeMessage()
        }
    }

    Scaffold(
        modifier = modifier,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            if (state.isAvailable && state.tab == PhotosTab.TIMELINE && state.selectedAlbum == null && !state.isSelectionMode) {
                ExtendedFloatingActionButton(
                    shape = RoundedCornerShape(16.dp),
                    onClick = {
                        uploadSpace = state.space
                        uploadFolder = state.space.uploadFolder
                        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                    },
                    icon = { Icon(Icons.Outlined.Upload, contentDescription = null) },
                    text = { Text(bi("上传照片", "Upload")) }
                )
            } else if (state.isAvailable && state.tab == PhotosTab.ALBUMS && state.selectedAlbum == null && !state.isSelectionMode) {
                ExtendedFloatingActionButton(
                    shape = RoundedCornerShape(16.dp),
                    onClick = {
                        createAlbumAndAddSelected = false
                        showCreateAlbumDialog = true
                    },
                    icon = { Icon(Icons.Outlined.Add, contentDescription = null) },
                    text = { Text(bi("新建相册", "New Album")) }
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (state.isSelectionMode) {
                Surface(tonalElevation = 2.dp) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = viewModel::clearSelection) {
                            Icon(Icons.Outlined.Close, contentDescription = "取消多选")
                        }
                        Text(
                            "已选 ${state.selectedIds.size} 项",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = viewModel::selectAll) {
                            Icon(Icons.Outlined.SelectAll, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("全选")
                        }
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val openAlbum = state.selectedAlbum
                        if (openAlbum != null) {
                            IconButton(
                                onClick = viewModel::closeAlbum,
                                modifier = Modifier.size(38.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回相册")
                            }
                            Text(
                                openAlbum.name,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(horizontal = 4.dp)
                            )
                            if (openAlbum.space == PhotoSpace.PERSONAL) {
                                IconButton(
                                    onClick = { shareAlbumId = openAlbum.id },
                                    modifier = Modifier.size(38.dp)
                                ) {
                                    Icon(Icons.Outlined.Share, contentDescription = "共享此相册", modifier = Modifier.size(20.dp))
                                }
                            }
                        } else {
                            CompactSpaceSwitcher(
                                selected = state.space,
                                onSelect = viewModel::selectSpace
                            )
                            Spacer(Modifier.weight(1f))
                        }

                        if ((state.tab == PhotosTab.TIMELINE || state.selectedAlbum != null) && state.items.isNotEmpty()) {
                            IconButton(
                                onClick = viewModel::enterSelectionMode,
                                modifier = Modifier.size(38.dp)
                            ) {
                                Icon(Icons.Outlined.Checklist, contentDescription = "多选", modifier = Modifier.size(20.dp))
                            }
                        }
                        if (state.selectedAlbum == null && state.tab == PhotosTab.DISCOVERY) {
                            IconButton(
                                onClick = { prefsOpen = true },
                                modifier = Modifier.size(38.dp)
                            ) {
                                Icon(Icons.Outlined.Settings, contentDescription = "当前空间识别设置", modifier = Modifier.size(20.dp))
                            }
                        }
                        if (state.selectedAlbum == null) {
                            IconButton(
                                onClick = {
                                    if (state.tab == PhotosTab.FAVORITES) viewModel.selectTab(beforeFavorites)
                                    else { beforeFavorites = state.tab; viewModel.selectTab(PhotosTab.FAVORITES) }
                                },
                                modifier = Modifier.size(38.dp)
                            ) {
                                Icon(
                                    if (state.tab == PhotosTab.FAVORITES) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                                    contentDescription = "收藏夹",
                                    tint = if (state.tab == PhotosTab.FAVORITES) Color(0xFFEF4444)
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        IconButton(
                            onClick = { refreshKey++; viewModel.reload() },
                            modifier = Modifier.size(38.dp)
                        ) {
                            Icon(Icons.Outlined.Refresh, contentDescription = "刷新", modifier = Modifier.size(20.dp))
                        }
                    }

                    if (state.selectedAlbum == null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            PhotosTab.entries.filter { it != PhotosTab.FAVORITES }.forEach { tab ->
                                val selected = state.tab == tab
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = if (selected) MaterialTheme.colorScheme.primaryContainer
                                    else Color.Transparent,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .clickable { viewModel.selectTab(tab) }
                                ) {
                                    Text(
                                        tab.displayLabel(),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                                        else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }

                        if (state.tab == PhotosTab.TIMELINE) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 12.dp, end = 6.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CompactMediaSwitcher(
                                    selected = state.mediaFilter,
                                    onSelect = viewModel::selectMedia
                                )
                                Spacer(Modifier.weight(1f))
                                val filterActiveCount = state.filters.values.values.sumOf { it.size }
                                IconButton(
                                    onClick = { filterOpen = true },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Box {
                                        Icon(
                                            Icons.Outlined.FilterList,
                                            contentDescription = "筛选照片",
                                            tint = if (filterActiveCount > 0) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        if (filterActiveCount > 0) {
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.TopEnd)
                                                    .size(7.dp)
                                                    .clip(CircleShape)
                                                    .background(MaterialTheme.colorScheme.primary)
                                            )
                                        }
                                    }
                                }
                                IconButton(
                                    onClick = { jump = true },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        Icons.Outlined.DateRange,
                                        contentDescription = "跳到拍摄日期",
                                        tint = if (state.anchor != null) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            state.anchor?.let { anchor ->
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                                    modifier = Modifier
                                        .padding(start = 12.dp, bottom = 6.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                        .clickable { viewModel.jumpTo(null) }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            "从 ${anchor.date} 起浏览",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                        Icon(
                                            Icons.Outlined.Close,
                                            contentDescription = "回到最新",
                                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }
                            }
                        } else if (state.tab == PhotosTab.FAVORITES) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    Icons.Filled.Favorite,
                                    contentDescription = null,
                                    tint = Color(0xFFEF4444),
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    "收藏夹 · ${state.space.label}",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                }
            }

            Box(Modifier.weight(1f).fillMaxWidth().then(
                if (state.tab == PhotosTab.TIMELINE && state.selectedAlbum == null && !state.isSelectionMode)
                    Modifier.swipeMedia(state.mediaFilter, viewModel::selectMedia) else Modifier)) {
                when {
                    !state.isAvailable -> {
                        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Text(
                                "未检测到 Synology Photos (${state.space.label})，请确认群晖已安装并启用 Synology Photos 套件。",
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    state.tab == PhotosTab.FOLDERS -> key(state.space, refreshKey) {
                        PhotoLibraryBrowser(viewModel, state.space, baseUrl, imageLoader, openViewer) { folder ->
                            uploadSpace = state.space
                            uploadFolder = folder
                            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                        }
                    }
                    state.tab == PhotosTab.DISCOVERY -> key(state.space, refreshKey) {
                        PhotoDiscovery(viewModel, state.space, baseUrl, imageLoader, openViewer)
                    }
                    state.tab == PhotosTab.FAVORITES -> key(state.space, refreshKey) {
                        PhotoFavoriteBrowser(viewModel, state.space, baseUrl, imageLoader, openViewer)
                    }
                    state.tab == PhotosTab.SHARING -> key(state.space, refreshKey) {
                        PhotoSharingTools(viewModel, state.space, baseUrl, imageLoader, openViewer)
                    }
                    state.isLoading -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                    state.error != null && state.items.isEmpty() && state.albums.isEmpty() -> {
                        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(state.error.orEmpty(), color = MaterialTheme.colorScheme.error)
                                Spacer(Modifier.height(12.dp))
                                Button(onClick = viewModel::reload) { Text("重试") }
                            }
                        }
                    }
                    state.tab == PhotosTab.ALBUMS && state.selectedAlbum == null -> {
                        AlbumsGrid(
                            baseUrl = baseUrl,
                            albums = state.albums,
                            space = state.space,
                            viewModel = viewModel,
                            imageLoader = imageLoader,
                            onOpenAlbum = viewModel::openAlbum
                        )
                    }
                    else -> {
                        key(state.space, state.mediaFilter, state.anchor, state.selectedAlbum?.id) { TimelineGrid(
                            baseUrl = baseUrl,
                            items = state.items,
                            selectedIds = state.selectedIds,
                            isSelectionMode = state.isSelectionMode,
                            hasMore = state.hasMore,
                            isLoadingMore = state.isLoadingMore,
                            viewModel = viewModel,
                            imageLoader = imageLoader,
                            onLoadMore = viewModel::loadMore,
                            onOpenViewer = { idx -> openViewer(state.items, idx) },
                            onToggleSelect = { photo -> viewModel.toggleSelect(photo.id) }
                        ) }
                    }
                }
            }

            if (state.isSelectionMode) {
                Surface(tonalElevation = 3.dp) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        SelectionActionButton(
                            icon = Icons.Outlined.PhotoAlbum,
                            label = "加入相册",
                            onClick = {
                                viewModel.ensureAlbumsLoaded()
                                showAlbumPicker = true
                            },
                            modifier = Modifier.weight(1f)
                        )
                        SelectionActionButton(
                            icon = Icons.Outlined.Share,
                            label = "分享",
                            onClick = {
                                shareSelectedItems = state.items.filter { it.id in state.selectedIds }
                            },
                            modifier = Modifier.weight(1f)
                        )
                        SelectionActionButton(
                            icon = Icons.Outlined.Download,
                            label = "下载",
                            onClick = { viewModel.downloadSelected(baseUrl) },
                            modifier = Modifier.weight(1f)
                        )
                        val selectedAlbum = state.selectedAlbum
                        if (selectedAlbum != null && state.selectedIds.size == 1) {
                            SelectionActionButton(
                                icon = Icons.Outlined.CheckCircle,
                                label = "设封面",
                                onClick = { viewModel.manageAlbum(AlbumAction.Cover(selectedAlbum.id, state.selectedIds.single())) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (selectedAlbum == null || selectedAlbum.type == "normal") {
                            SelectionActionButton(
                                icon = Icons.Outlined.Delete,
                                label = if (selectedAlbum == null) "删除" else "移出",
                                tint = MaterialTheme.colorScheme.error,
                                onClick = { showDeleteConfirm = true },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showCreateAlbumDialog) {
        var albumName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreateAlbumDialog = false },
            title = { Text(if (createAlbumAndAddSelected) "新建相册并加入照片" else "新建相册") },
            text = {
                OutlinedTextField(
                    value = albumName,
                    onValueChange = { albumName = it },
                    label = { Text("相册名称") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showCreateAlbumDialog = false
                    viewModel.createAlbum(albumName, addSelected = createAlbumAndAddSelected)
                }) { Text("创建") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateAlbumDialog = false }) { Text("取消") }
            }
        )
    }

    if (showAlbumPicker) {
        AlertDialog(
            onDismissRequest = { showAlbumPicker = false },
            title = { Text("加入相册（已选 ${state.selectedIds.size} 项）") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            showAlbumPicker = false
                            createAlbumAndAddSelected = true
                            showCreateAlbumDialog = true
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.CreateNewFolder, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("新建相册并加入")
                    }
                    HorizontalDivider()
                    if (state.albums.isEmpty()) {
                        Text(
                            "暂无现有相册，可直接点上方新建相册",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        LazyColumn(modifier = Modifier.height(220.dp)) {
                            items(state.albums.filter { it.type == "normal" }, key = { it.id }) { album ->
                                ListItem(
                                    headlineContent = { Text(album.name) },
                                    supportingContent = { Text("${album.itemCount} 项") },
                                    leadingContent = { Icon(Icons.Outlined.PhotoAlbum, contentDescription = null) },
                                    modifier = Modifier.combinedClickable(
                                        onClick = {
                                            showAlbumPicker = false
                                            viewModel.addSelectedToAlbum(album)
                                        }
                                    )
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showAlbumPicker = false }) { Text("取消") }
            }
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text(if (state.selectedAlbum == null) "删除原始文件" else "从相册移出") },
            text = { Text(if (state.selectedAlbum == null) "确定删除选中的 ${state.selectedIds.size} 个原始文件？"
                else "从此相册移出选中的 ${state.selectedIds.size} 项？原始照片和视频保留。") },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteConfirm = false
                    val album = state.selectedAlbum
                    if (album == null) viewModel.deleteSelected()
                    else if (album.type == "normal") viewModel.manageAlbum(AlbumAction.RemoveMembers(album.id, state.selectedIds.toList()))
                }) { Text(if (state.selectedAlbum == null) "删除" else "移出", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("取消") }
            }
        )
    }

    if (prefsOpen) PhotoPreferences(viewModel, state.space) { prefsOpen = false }
    if (filterOpen) PhotoFilterDialog(viewModel.repository, state.space, state.filters,
        apply = { filterOpen = false; viewModel.selectFilters(it) }, close = { filterOpen = false })
    if (jump) TimelineJumpDialog(viewModel, state.space, state.mediaFilter, state.filters,
        pick = { day -> jump = false; viewModel.jumpTo(day) }, dismiss = { jump = false })
    shareAlbumId?.let { id ->
        AlbumInviteDialog(viewModel.repository, id, baseUrl, { shareAlbumId = null }) {
            shareAlbumId = null
            viewModel.reload()
        }
    }
    if (shareSelectedItems.isNotEmpty()) {
        QuickSharePhotosDialog(
            repo = viewModel.repository,
            items = shareSelectedItems,
            baseUrl = baseUrl,
            onDismiss = {
                shareSelectedItems = emptyList()
                viewModel.clearSelection()
            },
            onCreated = { viewModel.reload() }
        )
    }
    preview?.let { (photos, startIdx) ->
        if (photos.isNotEmpty()) {
            PhotoViewerDialog(
                baseUrl = baseUrl,
                items = photos,
                initialIndex = startIdx.coerceIn(0, photos.lastIndex),
                viewModel = viewModel,
                imageLoader = imageLoader,
                onDownload = { item -> viewModel.downloadItem(item, baseUrl) },
                onDismiss = { preview = null }
            )
        }
    }
}

@Composable
private fun SelectionActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(20.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun CompactSpaceSwitcher(
    selected: PhotoSpace,
    onSelect: (PhotoSpace) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Row(
            modifier = Modifier.padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            listOf(
                PhotoSpace.PERSONAL to bi("个人", "Personal"),
                PhotoSpace.SHARED to bi("共享", "Shared")
            ).forEach { (space, shortLabel) ->
                val active = selected == space
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (active) MaterialTheme.colorScheme.surface else Color.Transparent,
                    tonalElevation = if (active) 1.dp else 0.dp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable { onSelect(space) }
                ) {
                    Text(
                        shortLabel,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactMediaSwitcher(
    selected: TimelineMedia,
    onSelect: (TimelineMedia) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Row(
            modifier = Modifier.padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            TimelineMedia.entries.forEach { media ->
                val active = selected == media
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (active) MaterialTheme.colorScheme.surface else Color.Transparent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable { onSelect(media) }
                ) {
                    Text(
                        media.displayLabel(),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TimelineGrid(
    baseUrl: String,
    items: List<PhotoItem>,
    selectedIds: Set<Long>,
    isSelectionMode: Boolean,
    hasMore: Boolean,
    isLoadingMore: Boolean,
    viewModel: PhotosViewModel,
    imageLoader: ImageLoader,
    onLoadMore: () -> Unit,
    onOpenViewer: (Int) -> Unit,
    onToggleSelect: (PhotoItem) -> Unit
) {
    if (items.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    Icons.Outlined.PhotoLibrary,
                    contentDescription = null,
                    modifier = Modifier.size(44.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                )
                Text(bi("暂无照片", "No photos yet"), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        return
    }

    val grouped = remember(items) {
        val result = mutableListOf<Any>()
        var lastLabel: String? = null
        items.forEachIndexed { index, photo ->
            val label = photo.dateGroupLabel()
            if (label != lastLabel) {
                result += label
                lastLabel = label
            }
            result += index to photo
        }
        result
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 2.dp, end = 2.dp, top = 2.dp, bottom = 92.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        itemsIndexed(
            items = grouped,
            span = { _, entry ->
                if (entry is String) GridItemSpan(3) else GridItemSpan(1)
            }
        ) { _, entry ->
            when (entry) {
                is String -> {
                    Text(
                        text = entry,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp)
                    )
                }
                is Pair<*, *> -> {
                    val index = entry.first as Int
                    val photo = entry.second as PhotoItem
                    val selected = photo.id in selectedIds
                    if (index >= items.size - 12 && hasMore && !isLoadingMore) {
                        LaunchedEffect(items.size) { onLoadMore() }
                    }
                    Box(
                        modifier = Modifier
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(3.dp))
                            .background(
                                if (selected) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceContainerLow
                            )
                            .combinedClickable(
                                onClick = {
                                    if (isSelectionMode) onToggleSelect(photo) else onOpenViewer(index)
                                },
                                onLongClick = { onToggleSelect(photo) }
                            )
                    ) {
                        AsyncImage(
                            model = viewModel.thumbnailModel(photo, large = false, baseUrl = baseUrl),
                            imageLoader = imageLoader,
                            contentDescription = photo.filename,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .then(
                                    if (selected) Modifier
                                        .padding(6.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                    else Modifier
                                )
                        )
                        if (photo.isVideo) {
                            Surface(
                                color = Color.Black.copy(alpha = 0.65f),
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Outlined.PlayCircle,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(12.dp)
                                    )
                                    if (photo.durationSec > 0) {
                                        Spacer(Modifier.width(3.dp))
                                        Text(
                                            DsmFormatters.formatDurationSeconds(photo.durationSec),
                                            color = Color.White,
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                }
                            }
                        }
                        if (selected) {
                            Icon(
                                Icons.Filled.CheckCircle,
                                contentDescription = "已选",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(8.dp)
                                    .size(22.dp)
                                    .background(Color.White, CircleShape)
                            )
                        }
                    }
                }
            }
        }
        if (isLoadingMore) {
            item(span = { GridItemSpan(3) }) {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                }
            }
        }
    }
}

@Composable
private fun AlbumsGrid(
    baseUrl: String,
    albums: List<PhotoAlbum>,
    space: PhotoSpace,
    viewModel: PhotosViewModel,
    imageLoader: ImageLoader,
    onOpenAlbum: (PhotoAlbum) -> Unit
) {
    var createRules by remember { mutableStateOf(false) }
    if (createRules) SmartAlbumDialog(viewModel.repository, space, null, { createRules = false }) {
        createRules = false
        viewModel.reload()
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 92.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    "全部相册 (${albums.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FilledTonalButton(
                    onClick = { createRules = true },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("条件相册", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        if (albums.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            Box(Modifier.fillMaxWidth().padding(vertical = 36.dp), contentAlignment = Alignment.Center) {
                Text(
                    "暂无相册，点右下角「新建相册」或上方「条件相册」创建",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        itemsIndexed(albums, key = { _, a -> a.id }) { _, album ->
            Card(
                onClick = { onOpenAlbum(album) },
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Column {
                    val coverUrl = viewModel.albumCoverUrl(album, baseUrl)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1.15f)
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                        contentAlignment = Alignment.Center
                    ) {
                        if (coverUrl != null) {
                            AsyncImage(
                                model = coverUrl,
                                imageLoader = imageLoader,
                                contentDescription = album.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(
                                Icons.Outlined.PhotoAlbum,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(32.dp)
                            )
                        }
                        if (album.type == "condition") {
                            Surface(
                                color = Color.Black.copy(alpha = 0.58f),
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(8.dp)
                            ) {
                                Text(
                                    "条件",
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.padding(start = 10.dp, end = 2.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                album.name,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "${album.itemCount} 项",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        AlbumActionsMenu(album, viewModel, baseUrl)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PhotoViewerDialog(
    baseUrl: String,
    items: List<PhotoItem>,
    initialIndex: Int,
    viewModel: PhotosViewModel,
    imageLoader: ImageLoader,
    onDownload: (PhotoItem) -> Unit,
    onDismiss: () -> Unit
) {
    val pagerState = rememberPagerState(initialPage = initialIndex, pageCount = { items.size })
    val updatedItems = remember(items) { mutableStateMapOf<Int, PhotoItem>() }
    val currentItem = updatedItems[pagerState.currentPage] ?: items[pagerState.currentPage]
    var showDetails by remember(currentItem.space, currentItem.id) { mutableStateOf(false) }
    var shareCurrent by remember(currentItem.space, currentItem.id) { mutableStateOf(false) }
    var currentPageZoomed by remember(pagerState.currentPage) { mutableStateOf(false) }
    var slideSeconds by remember { mutableIntStateOf(0) }
    var slideMenu by remember { mutableStateOf(false) }
    LaunchedEffect(slideSeconds, pagerState.settledPage, showDetails, pagerState.isScrollInProgress) {
        if (slideSeconds > 0 && !showDetails && !pagerState.isScrollInProgress) {
            kotlinx.coroutines.delay(slideSeconds * 1000L)
            val next = pagerState.currentPage + 1
            if (next < items.size) pagerState.scrollToPage(next) else slideSeconds = 0
        }
    }
    var justDownloaded by remember(currentItem.id) { mutableStateOf(false) }

    LaunchedEffect(justDownloaded) {
        if (justDownloaded) {
            kotlinx.coroutines.delay(2200L)
            justDownloaded = false
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = Color.Black) {
            Box(
                Modifier
                    .fillMaxSize()
                    .photoInfoSwipe(currentItem, enabled = !currentPageZoomed && !showDetails) { showDetails = true }
            ) {
                HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
                    val item = updatedItems[page] ?: items[page]
                    var scale by remember(item.id) { mutableFloatStateOf(1f) }
                    var pan by remember(item.id) { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
                    LaunchedEffect(scale, pagerState.currentPage) {
                        if (page == pagerState.currentPage) currentPageZoomed = scale > 1.05f
                    }
                    val transformState = rememberTransformableState { zoomChange, shift, _ ->
                        scale = (scale * zoomChange).coerceIn(1f, 5f)
                        pan = if (scale > 1f) pan + shift else androidx.compose.ui.geometry.Offset.Zero
                    }
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        AsyncImage(
                            model = viewModel.thumbnailModel(item, large = true, baseUrl = baseUrl),
                            imageLoader = imageLoader,
                            contentDescription = item.filename,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(0.dp))
                                .transformable(state = transformState, canPan = { scale > 1f })
                                .graphicsLayer {
                                    scaleX = scale; scaleY = scale
                                    translationX = pan.x.coerceIn(-size.width * (scale - 1) / 2, size.width * (scale - 1) / 2)
                                    translationY = pan.y.coerceIn(-size.height * (scale - 1) / 2, size.height * (scale - 1) / 2)
                                }
                        )
                        if (item.isVideo && page == pagerState.currentPage) {
                            if (item.allowDownload) NativePhotoVideoPlayer(item, baseUrl, viewModel)
                            else Text(
                                "此相册仅允许预览，未授权原片播放",
                                color = Color.White,
                                modifier = Modifier.background(Color.Black.copy(alpha = 0.65f)).padding(8.dp)
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Black.copy(alpha = 0.72f), Color.Transparent)
                            )
                        )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Outlined.Close, contentDescription = "关闭", tint = Color.White)
                        }
                        Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                            Text(
                                currentItem.filename,
                                color = Color.White,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "${currentItem.dateGroupLabel()} · ${DsmFormatters.formatBytes(currentItem.filesize)}",
                                color = Color.LightGray,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                        if (items.size > 1) Box {
                            IconButton(onClick = { if (slideSeconds > 0) slideSeconds = 0 else slideMenu = true }) {
                                Icon(
                                    if (slideSeconds > 0) Icons.Outlined.Pause else Icons.Outlined.Slideshow,
                                    if (slideSeconds > 0) "暂停幻灯片" else "幻灯片放映",
                                    tint = Color.White
                                )
                            }
                            DropdownMenu(slideMenu, { slideMenu = false }) {
                                listOf(3, 5, 10).forEach { seconds ->
                                    DropdownMenuItem(
                                        text = { Text("每 $seconds 秒切换") },
                                        onClick = { slideMenu = false; slideSeconds = seconds }
                                    )
                                }
                            }
                        }
                        if (!currentItem.receivedAlbum) {
                            IconButton(onClick = { shareCurrent = true }) {
                                Icon(Icons.Outlined.Share, contentDescription = "分享照片", tint = Color.White)
                            }
                        }
                        IconButton(onClick = { showDetails = true }) {
                            Icon(Icons.Outlined.Info, contentDescription = "详细信息（也可上划）", tint = Color.White)
                        }
                        if (currentItem.allowDownload) IconButton(onClick = {
                            if (!justDownloaded) {
                                onDownload(currentItem)
                                justDownloaded = true
                            }
                        }) {
                            Icon(
                                if (justDownloaded) Icons.Outlined.CheckCircle else Icons.Outlined.Download,
                                contentDescription = "下载原图",
                                tint = if (justDownloaded) Color(0xFF4ADE80) else Color.White
                            )
                        }
                    }
                }

                if (showDetails) PhotoDetailsSheet(currentItem, viewModel, baseUrl, imageLoader, { item ->
                    val index = items.indexOfFirst { it.id == item.id && it.space == item.space }
                    if (index >= 0) updatedItems[index] = item
                }) { showDetails = false }

                if (shareCurrent) {
                    QuickSharePhotosDialog(
                        repo = viewModel.repository,
                        items = listOf(currentItem),
                        baseUrl = baseUrl,
                        onDismiss = { shareCurrent = false },
                        onCreated = { viewModel.reload() }
                    )
                }

                if (justDownloaded) {
                    Surface(
                        color = Color(0xCC166534),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(bottom = 24.dp)
                    ) {
                        Text(
                            "已加入「传输」队列，可到传输页查看进度",
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                } else if (!showDetails && !currentItem.isVideo) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.48f),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(bottom = 16.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .clickable { showDetails = true }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                Icons.Outlined.KeyboardArrowUp,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.85f),
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                "上划或轻触查看详情",
                                color = Color.White.copy(alpha = 0.85f),
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
            }
        }
    }
}
