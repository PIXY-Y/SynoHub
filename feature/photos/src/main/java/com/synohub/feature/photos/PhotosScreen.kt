package com.synohub.feature.photos

import com.synohub.core.player.GlassToastPill
import com.synohub.core.player.videoCoverPlaceholder

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.KeyboardArrowDown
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.ImageLoader
import coil.compose.AsyncImage
import com.synohub.core.dsm.AppLocale
import com.synohub.core.dsm.AppVisualState
import com.synohub.core.dsm.DsmFormatters
import com.synohub.core.dsm.FirstVisitGuide
import com.synohub.core.dsm.VisualStyle
import com.synohub.core.dsm.bi
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PhotosScreen(
    baseUrl: String,
    viewModel: PhotosViewModel,
    imageLoader: ImageLoader,
    modifier: Modifier = Modifier
) {
    val rawState by viewModel.uiState.collectAsStateWithLifecycle()
    val state = remember(rawState) { rawState.withFileChanges() }
    val isEnglish by AppLocale.isEnglishFlow.collectAsStateWithLifecycle()
    val visualStyle by AppVisualState.style.collectAsStateWithLifecycle()
    val fabBottomPadding = if (visualStyle == VisualStyle.GLASS) 86.dp else 0.dp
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
    val viewerReturns = remember { kotlinx.coroutines.flow.MutableSharedFlow<PhotoItem>(extraBufferCapacity = 1) }
    val openViewer: (List<PhotoItem>,Int) -> Unit = { photos, i -> preview = photos.toList() to i }
    var jump by remember(state.space, state.tab, state.mediaFilter) { mutableStateOf(false) }
    var filterOpen by remember(state.space, state.tab) { mutableStateOf(false) }
    var prefsOpen by remember(state.space, state.tab) { mutableStateOf(false) }
    var backupOpen by rememberSaveable { mutableStateOf(false) }
    var beforeFavorites by rememberSaveable { mutableStateOf(PhotosTab.TIMELINE) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var showCreateAlbumDialog by remember { mutableStateOf(false) }
    var createAlbumAndAddSelected by remember { mutableStateOf(false) }
    var showAlbumPicker by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember(state.space, state.selectedAlbum?.id, state.selectedIds) { mutableStateOf(false) }
    var shareAlbumId by remember(state.selectedAlbum?.id) { mutableStateOf<Long?>(null) }
    var shareSelectedItems by remember { mutableStateOf<List<PhotoItem>>(emptyList()) }
    var folderImmersive by remember(state.space, state.tab) { mutableStateOf(false) }
    var discoveryImmersive by remember(state.space, state.tab) { mutableStateOf(false) }
    val hideOuterChrome = !state.isSelectionMode && state.selectedAlbum == null &&
        ((state.tab == PhotosTab.FOLDERS && folderImmersive) || (state.tab == PhotosTab.DISCOVERY && discoveryImmersive))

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

    val hasUploadFab = state.isAvailable && state.tab == PhotosTab.TIMELINE && state.selectedAlbum == null && !state.isSelectionMode
    Scaffold(
        modifier = modifier,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.padding(bottom = if (visualStyle == VisualStyle.GLASS && !hasUploadFab) 92.dp else 0.dp)
            ) { data -> GlassToastPill(data) }
        },
        floatingActionButton = {
            if (hasUploadFab) {
                ExtendedFloatingActionButton(
                    modifier = Modifier.padding(bottom = fabBottomPadding),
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
                    modifier = Modifier.padding(bottom = fabBottomPadding),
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
                            Icon(Icons.Outlined.Close, contentDescription = bi("取消多选", "Exit selection"))
                        }
                        Text(
                            bi("已选 ${state.selectedIds.size} 项", "${state.selectedIds.size} selected"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = viewModel::selectAll) {
                            Icon(Icons.Outlined.SelectAll, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text(bi("全选", "Select all"))
                        }
                    }
                }
            } else if (!hideOuterChrome) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        val openAlbum = state.selectedAlbum
                        if (openAlbum != null) {
                            IconButton(
                                onClick = viewModel::closeAlbum,
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = bi("返回相册", "Back to albums"))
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
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(Icons.Outlined.Share, contentDescription = bi("共享此相册", "Share this album"), modifier = Modifier.size(20.dp))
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
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(Icons.Outlined.Checklist, contentDescription = bi("多选", "Select items"), modifier = Modifier.size(20.dp))
                            }
                        }
                        if (state.selectedAlbum == null && state.tab == PhotosTab.DISCOVERY) {
                            IconButton(
                                onClick = { prefsOpen = true },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(Icons.Outlined.Settings, contentDescription = bi("当前空间识别设置", "Recognition settings for this space"), modifier = Modifier.size(20.dp))
                            }
                        }
                        if (state.selectedAlbum == null) {
                            Surface(
                                onClick = { backupOpen = true },
                                modifier = Modifier
                                    .testTag("album-backup-open")
                                    .padding(horizontal = 2.dp),
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        Icons.Outlined.CloudUpload,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                        tint = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        bi("备份", "Backup"),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        softWrap = false,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                            IconButton(
                                onClick = {
                                    if (state.tab == PhotosTab.FAVORITES) viewModel.selectTab(beforeFavorites)
                                    else { beforeFavorites = state.tab; viewModel.selectTab(PhotosTab.FAVORITES) }
                                },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    if (state.tab == PhotosTab.FAVORITES) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                                    contentDescription = bi("收藏夹", "Favorites"),
                                    tint = if (state.tab == PhotosTab.FAVORITES) Color(0xFFEF4444)
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        IconButton(
                            onClick = { refreshKey++; viewModel.reload() },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(Icons.Outlined.Refresh, contentDescription = bi("刷新", "Refresh"), modifier = Modifier.size(20.dp))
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
                                            contentDescription = bi("筛选照片", "Filter photos"),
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
                                        contentDescription = bi("跳到拍摄日期", "Jump to date taken"),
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
                                            bi("从 ${anchor.date} 起浏览", "Browsing from ${anchor.date}"),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                        Icon(
                                            Icons.Outlined.Close,
                                            contentDescription = bi("回到最新", "Back to latest"),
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
                                    if (state.space == PhotoSpace.SHARED) bi("共享空间 · 共同收藏", "Shared Space · Shared favorites")
                                    else bi("个人空间 · 我的收藏", "Personal Space · My favorites"),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f)
                                )
                                if (state.space == PhotoSpace.SHARED) SharedFavoriteImportButton(viewModel)
                            }
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                }
            }

            Box(Modifier.weight(1f).fillMaxWidth().then(
                if (state.tab == PhotosTab.TIMELINE && state.selectedAlbum == null && !state.isSelectionMode)
                    Modifier.swipeMedia(state.mediaFilter, viewModel::selectMedia) else Modifier)) {
                CompositionLocalProvider(LocalPhotoViewerReturn provides viewerReturns, LocalRemovedPhotoPaths provides state.removedFilePaths) { when {
                    !state.isAvailable -> {
                        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Text(
                                bi("未检测到 Synology Photos (${state.space.label})，请确认群晖已安装并启用 Synology Photos 套件。", "Synology Photos was not detected in ${state.space.label}. Install and enable the package on your NAS."),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    state.tab == PhotosTab.FOLDERS -> key(state.space, refreshKey) {
                        PhotoLibraryBrowser(
                            viewModel = viewModel,
                            space = state.space,
                            uploadRevision = state.uploadRevision,
                            baseUrl = baseUrl,
                            imageLoader = imageLoader,
                            onOpenItem = openViewer,
                            onSubpageChange = { folderImmersive = it }
                        ) { folder ->
                            uploadSpace = state.space
                            uploadFolder = folder
                            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                        }
                    }
                    state.tab == PhotosTab.DISCOVERY -> key(state.space, refreshKey) {
                        PhotoDiscovery(
                            viewModel = viewModel,
                            space = state.space,
                            baseUrl = baseUrl,
                            imageLoader = imageLoader,
                            onOpenItem = openViewer,
                            onSubpageChange = { discoveryImmersive = it }
                        )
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
                                Button(onClick = viewModel::reload) { Text(bi("重试", "Retry")) }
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
                } }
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
                            label = bi("加入相册", "Add to album"),
                            onClick = {
                                viewModel.ensureAlbumsLoaded()
                                showAlbumPicker = true
                            },
                            modifier = Modifier.weight(1f)
                        )
                        SelectionActionButton(
                            icon = Icons.Outlined.Share,
                            label = bi("分享", "Share"),
                            onClick = {
                                shareSelectedItems = state.items.filter { it.id in state.selectedIds }
                            },
                            modifier = Modifier.weight(1f)
                        )
                        SelectionActionButton(
                            icon = Icons.Outlined.Download,
                            label = bi("下载", "Download"),
                            onClick = { viewModel.downloadSelected(baseUrl) },
                            modifier = Modifier.weight(1f)
                        )
                        val selectedAlbum = state.selectedAlbum
                        if (selectedAlbum != null && state.selectedIds.size == 1) {
                            SelectionActionButton(
                                icon = Icons.Outlined.CheckCircle,
                                label = bi("设封面", "Set cover"),
                                onClick = { viewModel.manageAlbum(AlbumAction.Cover(selectedAlbum.id, state.selectedIds.single())) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (selectedAlbum == null || selectedAlbum.type == "normal") {
                            SelectionActionButton(
                                icon = Icons.Outlined.Delete,
                                label = if (selectedAlbum == null) bi("删除", "Delete") else bi("移出", "Remove"),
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
            title = { Text(if (createAlbumAndAddSelected) bi("新建相册并加入照片", "Create album and add photos") else bi("新建相册", "New album")) },
            text = {
                OutlinedTextField(
                    value = albumName,
                    onValueChange = { albumName = it },
                    label = { Text(bi("相册名称", "Album name")) },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showCreateAlbumDialog = false
                    viewModel.createAlbum(albumName, addSelected = createAlbumAndAddSelected)
                }) { Text(bi("创建", "Create")) }
            },
            dismissButton = {
                TextButton(onClick = { showCreateAlbumDialog = false }) { Text(bi("取消", "Cancel")) }
            }
        )
    }

    if (showAlbumPicker) {
        AlertDialog(
            onDismissRequest = { showAlbumPicker = false },
            title = { Text(bi("加入相册（已选 ${state.selectedIds.size} 项）", "Add to album (${state.selectedIds.size} selected)")) },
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
                        Text(bi("新建相册并加入", "Create album and add items"))
                    }
                    HorizontalDivider()
                    if (state.albums.isEmpty()) {
                        Text(
                            bi("暂无现有相册，可直接点上方新建相册", "No albums yet. Tap New album above to create one."),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        LazyColumn(modifier = Modifier.height(220.dp)) {
                            items(state.albums.filter { it.type == "normal" }, key = { it.id }) { album ->
                                ListItem(
                                    headlineContent = { Text(album.name) },
                                    supportingContent = { Text(bi("${album.itemCount} 项", "${album.itemCount} items")) },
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
                TextButton(onClick = { showAlbumPicker = false }) { Text(bi("取消", "Cancel")) }
            }
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text(if (state.selectedAlbum == null) bi("删除原始文件", "Delete originals") else bi("从相册移出", "Remove from album")) },
            text = { Text(if (state.selectedAlbum == null) bi("确定删除选中的 ${state.selectedIds.size} 个原始文件？", "Delete the ${state.selectedIds.size} selected original files?")
                else bi("从此相册移出选中的 ${state.selectedIds.size} 项？原始照片和视频保留。", "Remove ${state.selectedIds.size} items from this album? Their original photos and videos will be kept.")) },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteConfirm = false
                    val album = state.selectedAlbum
                    if (album == null) viewModel.deleteSelected()
                    else if (album.type == "normal") viewModel.manageAlbum(AlbumAction.RemoveMembers(album.id, state.selectedIds.toList()))
                }) { Text(if (state.selectedAlbum == null) bi("删除", "Delete") else bi("移出", "Remove"), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text(bi("取消", "Cancel")) }
            }
        )
    }

    if (prefsOpen) PhotoPreferences(viewModel, state.space) { prefsOpen = false }
    if (backupOpen) Dialog(onDismissRequest = { backupOpen = false },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding().coerceAtLeast(24.dp)
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().statusBarsPadding().padding(bottom = navBottom)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { backupOpen = false }) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, bi("返回相册", "Back to photos"))
                    }
                    Text(
                        bi("照片备份", "Photo backup"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                PhotoBackupScreen(Modifier.weight(1f).fillMaxWidth())
            }
        }
    }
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
                onDismiss = { finalPhoto ->
                    viewerReturns.tryEmit(finalPhoto)
                    preview = null
                },
                enableGestureTour = true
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

    val grouped = remember(items, AppLocale.isEnglish) {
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

    val visualStyle by AppVisualState.style.collectAsStateWithLifecycle()
    val cols = LocalConfiguration.current.screenWidthDp.let { if (it >= 840) 6 else if (it >= 600) 5 else 3 }
    LazyVerticalGrid(
        columns = GridCells.Fixed(cols),
        state = photoReturnGrid { target -> photoReturnIndex(grouped, target) { (it as? Pair<*, *>)?.second as? PhotoItem } },
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 2.dp, end = 2.dp, top = 2.dp, bottom = if (visualStyle == VisualStyle.GLASS) 108.dp else 24.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        itemsIndexed(
            items = grouped,
            span = { _, entry ->
                if (entry is String) GridItemSpan(maxLineSpan) else GridItemSpan(1)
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
                            model = viewModel.thumbnailModel(photo, large = false, baseUrl = baseUrl), error = videoCoverPlaceholder(photo.isVideo), fallback = videoCoverPlaceholder(photo.isVideo),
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
                                contentDescription = bi("已选", "Selected"),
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
    val visualStyle by AppVisualState.style.collectAsStateWithLifecycle()
    val albumCols = LocalConfiguration.current.screenWidthDp.let { if (it >= 840) 4 else if (it >= 600) 3 else 2 }
    LazyVerticalGrid(
        columns = GridCells.Fixed(albumCols),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = if (visualStyle == VisualStyle.GLASS) 108.dp else 24.dp),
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
                    bi("全部相册 (${albums.size})", "All albums (${albums.size})"),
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
                    Text(bi("条件相册", "Conditional album"), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        if (albums.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            Box(Modifier.fillMaxWidth().padding(vertical = 36.dp), contentAlignment = Alignment.Center) {
                Text(
                    bi("暂无相册，点右下角「新建相册」或上方「条件相册」创建", "No albums yet. Tap New album or Conditional album to create one."),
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
                                    bi("条件", "Conditional"),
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
                                bi("${album.itemCount} 项", "${album.itemCount} items"),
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
internal fun PhotoViewerDialog(
    baseUrl: String,
    items: List<PhotoItem>,
    initialIndex: Int,
    viewModel: PhotosViewModel,
    imageLoader: ImageLoader,
    onDownload: (PhotoItem) -> Unit,
    onDismiss: (PhotoItem) -> Unit,
    enableGestureTour: Boolean = false
) {
    val pagerState = rememberPagerState(initialPage = initialIndex, pageCount = { items.size })
    val updatedItems = remember(items) { mutableStateMapOf<Int, PhotoItem>() }
    val detailsCache = remember(items) { mutableStateMapOf<String, PhotoDetails>() }
    val currentItem = updatedItems[pagerState.currentPage] ?: items[pagerState.currentPage]
    val cacheKey = "${currentItem.space.name}:${currentItem.id}"
    val context = LocalContext.current
    val previewQuality = currentPhotoQuality(context)
    val favoriteNotice = remember(currentItem.space, currentItem.id, currentItem.albumId) { SnackbarHostState() }
    var showDetails by remember(currentItem.space, currentItem.id) { mutableStateOf(false) }
    var showRating by remember(currentItem.space, currentItem.id) { mutableStateOf(false) }
    var shareCurrent by remember(currentItem.space, currentItem.id) { mutableStateOf(false) }
    var currentPageZoomed by remember(pagerState.currentPage) { mutableStateOf(false) }
    var isVerticalDragging by remember(currentItem.space, currentItem.id) { mutableStateOf(false) }
    var rawDragOffsetY by remember(currentItem.space, currentItem.id) { mutableFloatStateOf(0f) }
    val animatedOffsetY by animateFloatAsState(
        targetValue = rawDragOffsetY,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 280f),
        label = "viewerVerticalOffset"
    )
    var viewerTourStep by remember(enableGestureTour) {
        mutableStateOf(
            if (enableGestureTour && FirstVisitGuide.isPending(context, FirstVisitGuide.KEY_PHOTO_VIEWER_TOUR_V1)) 0
            else null
        )
    }
    var infoButtonBounds by remember { mutableStateOf<Rect?>(null) }
    val hazeState = remember { HazeState() }
    var slideSeconds by remember { mutableIntStateOf(0) }
    var slideMenu by remember { mutableStateOf(false) }
    LaunchedEffect(slideSeconds, pagerState.settledPage, showDetails, showRating, viewerTourStep, pagerState.isScrollInProgress) {
        if (slideSeconds > 0 && !showDetails && !showRating && viewerTourStep == null && !pagerState.isScrollInProgress) {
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
        onDismissRequest = { onDismiss(items[pagerState.currentPage]) },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = Color.Black) {
            Box(
                Modifier
                    .fillMaxSize()
                    .photoVerticalGestures(
                        item = currentItem,
                        enabled = !currentPageZoomed && !showDetails && !showRating && viewerTourStep == null,
                        onDragOffsetChange = { rawDragOffsetY = it },
                        onVerticalDragStateChange = { isVerticalDragging = it },
                        onSwipeDownDetails = { showDetails = true },
                        onSwipeUpRating = { showRating = true }
                    )
            ) {
                HorizontalPager(
                    state = pagerState,
                    userScrollEnabled = !currentPageZoomed && !isVerticalDragging && !showDetails && !showRating && viewerTourStep == null,
                    modifier = Modifier
                        .fillMaxSize()
                        .haze(state = hazeState)
                        .graphicsLayer { translationY = animatedOffsetY }
                ) { page ->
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
                            model = viewModel.repository.viewerModel(item, baseUrl, previewQuality), error = videoCoverPlaceholder(item.isVideo), fallback = videoCoverPlaceholder(item.isVideo),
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
                                bi("此相册仅允许预览，未授权原片播放", "This album allows previews only. Original video playback is not authorized."),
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
                        IconButton(onClick = { onDismiss(items[pagerState.currentPage]) }) {
                            Icon(Icons.Outlined.Close, contentDescription = bi("关闭", "Close"), tint = Color.White)
                        }
                        Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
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
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(
                            onClick = { showDetails = true },
                            modifier = Modifier.onGloballyPositioned { coords ->
                                if (coords.isAttached) infoButtonBounds = coords.boundsInRoot()
                            }
                        ) {
                            Icon(Icons.Outlined.Info, contentDescription = bi("照片详情", "Photo details"), tint = Color.White)
                        }
                    }
                }

                val viewerNavBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding().coerceAtLeast(32.dp)
                AnimatedVisibility(
                    visible = !showRating,
                    enter = fadeIn(tween(200)),
                    exit = fadeOut(tween(150)),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = viewerNavBottom + 16.dp, start = 16.dp, end = 16.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = Color.Black.copy(alpha = 0.56f),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (items.size > 1) Box {
                                IconButton(onClick = { if (slideSeconds > 0) slideSeconds = 0 else slideMenu = true }) {
                                    Icon(
                                        if (slideSeconds > 0) Icons.Outlined.Pause else Icons.Outlined.Slideshow,
                                        if (slideSeconds > 0) bi("暂停幻灯片", "Pause slideshow") else bi("幻灯片放映", "Start slideshow"),
                                        tint = Color.White
                                    )
                                }
                                DropdownMenu(slideMenu, { slideMenu = false }) {
                                    listOf(3, 5, 10).forEach { seconds ->
                                        DropdownMenuItem(
                                            text = { Text(bi("每 $seconds 秒切换", "Change every $seconds seconds")) },
                                            onClick = { slideMenu = false; slideSeconds = seconds }
                                        )
                                    }
                                }
                            }
                            if (!currentItem.receivedAlbum) {
                                IconButton(onClick = { shareCurrent = true }) {
                                    Icon(Icons.Outlined.Share, contentDescription = bi("分享照片", "Share photo"), tint = Color.White)
                                }
                            }
                            if (!currentItem.receivedAlbum) key(currentItem.space, currentItem.id, currentItem.albumId) {
                                ViewerFavoriteButton(currentItem, viewModel, favoriteNotice)
                            }
                            if (currentItem.allowDownload) IconButton(onClick = {
                                if (!justDownloaded) {
                                    onDownload(currentItem)
                                    justDownloaded = true
                                }
                            }) {
                                Icon(
                                    if (justDownloaded) Icons.Outlined.CheckCircle else Icons.Outlined.Download,
                                    contentDescription = bi("下载原图", "Download original"),
                                    tint = if (justDownloaded) Color(0xFF4ADE80) else Color.White
                                )
                            }
                        }
                    }
                }

                AnimatedVisibility(
                    visible = showDetails,
                    enter = fadeIn(tween(220)) + slideInVertically(tween(300, easing = FastOutSlowInEasing)) { -it },
                    exit = fadeOut(tween(180)) + slideOutVertically(tween(240, easing = FastOutSlowInEasing)) { -it },
                    modifier = Modifier.fillMaxSize()
                ) {
                    PhotoDetailsSheet(
                        item = currentItem,
                        viewModel = viewModel,
                        baseUrl = baseUrl,
                        imageLoader = imageLoader,
                        onUpdated = { item ->
                            val index = items.indexOfFirst { it.id == item.id && it.space == item.space }
                            if (index >= 0) updatedItems[index] = item
                        },
                        initialDetails = detailsCache[cacheKey],
                        onDetailsUpdated = { detailsCache[cacheKey] = it },
                        onDismiss = { showDetails = false }
                    )
                }

                AnimatedVisibility(
                    visible = showRating,
                    enter = fadeIn(tween(260)) + slideInVertically(tween(320, easing = FastOutSlowInEasing)) { it / 2 },
                    exit = fadeOut(tween(200)) + slideOutVertically(tween(240)) { it / 2 },
                    modifier = Modifier.fillMaxSize()
                ) {
                    PhotoRatingOverlay(
                        item = currentItem,
                        viewModel = viewModel,
                        hazeState = hazeState,
                        cachedDetails = detailsCache[cacheKey],
                        onDetailsUpdated = { detailsCache[cacheKey] = it },
                        onDismiss = { showRating = false }
                    )
                }

                if (shareCurrent) {
                    QuickSharePhotosDialog(
                        repo = viewModel.repository,
                        items = listOf(currentItem),
                        baseUrl = baseUrl,
                        onDismiss = { shareCurrent = false },
                        onCreated = { viewModel.reload() }
                    )
                }

                if (isVerticalDragging && abs(rawDragOffsetY) > 18f) {
                    val isDown = rawDragOffsetY > 0f
                    Surface(
                        color = Color.Black.copy(alpha = 0.62f),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier
                            .align(if (isDown) Alignment.TopCenter else Alignment.BottomCenter)
                            .then(if (isDown) Modifier.statusBarsPadding().padding(top = 68.dp) else Modifier.navigationBarsPadding().padding(bottom = 32.dp))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                if (isDown) Icons.Outlined.KeyboardArrowDown else Icons.Outlined.KeyboardArrowUp,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                if (isDown) bi("继续下滑查看详情", "Release down for details") else bi("继续上滑快捷评分", "Release up to rate"),
                                color = Color.White,
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                } else if (justDownloaded) {
                    Surface(
                        color = Color(0xCC166534),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(bottom = 24.dp)
                    ) {
                        Text(
                            bi("已加入「传输」队列，可到传输页查看进度", "Added to Transfers. Open Transfers to view progress."),
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                }
                SnackbarHost(
                    hostState = favoriteNotice,
                    modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 78.dp)
                ) { data -> GlassToastPill(data, forceDark = true) }

                viewerTourStep?.let { step ->
                    PhotoViewerGestureSpotlight(
                        step = step,
                        infoButtonBounds = infoButtonBounds,
                        onPrev = { if (step > 0) viewerTourStep = step - 1 },
                        onNext = {
                            if (step == 0) viewerTourStep = 1
                            else {
                                viewerTourStep = null
                                FirstVisitGuide.dismiss(context, FirstVisitGuide.KEY_PHOTO_VIEWER_TOUR_V1)
                            }
                        },
                        onSkip = {
                            viewerTourStep = null
                            FirstVisitGuide.dismiss(context, FirstVisitGuide.KEY_PHOTO_VIEWER_TOUR_V1)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun PhotoViewerGestureSpotlight(
    step: Int,
    infoButtonBounds: Rect?,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSkip: () -> Unit
) {
    val density = LocalDensity.current
    val inflatePx = with(density) { 6.dp.toPx() }
    val cornerPx = with(density) { 16.dp.toPx() }
    val edgePx = with(density) { 16.dp.toPx() }
    val gapPx = with(density) { 14.dp.toPx() }
    BackHandler(onBack = onSkip)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) { detectTapGestures { } }
    ) {
        val rootW = with(density) { maxWidth.toPx() }
        val rootH = with(density) { maxHeight.toPx() }
        val maxCardW = minOf(360.dp, maxWidth - 32.dp)
        var cardW by remember { mutableIntStateOf(with(density) { maxCardW.toPx() }.roundToInt()) }
        var cardH by remember { mutableIntStateOf(with(density) { 180.dp.toPx() }.roundToInt()) }

        val targetRect = if (step == 0) infoButtonBounds else {
            val bw = with(density) { 180.dp.toPx() }
            val bh = with(density) { 112.dp.toPx() }
            val left = (rootW - bw) / 2f
            val top = (rootH * 0.62f).coerceIn(rootH * 0.35f, rootH - bh - edgePx * 2f)
            Rect(left, top, left + bw, top + bh)
        }
        val frameSpec = remember { tween<Float>(durationMillis = 400, easing = FastOutSlowInEasing) }
        val animL by animateFloatAsState(targetRect?.left ?: 0f, frameSpec, label = "pgL")
        val animT by animateFloatAsState(targetRect?.top ?: 0f, frameSpec, label = "pgT")
        val animR by animateFloatAsState(targetRect?.right ?: 0f, frameSpec, label = "pgR")
        val animB by animateFloatAsState(targetRect?.bottom ?: 0f, frameSpec, label = "pgB")
        val pulse = rememberInfiniteTransition(label = "pgPulse")
        val haloAlpha by pulse.animateFloat(
            initialValue = 0.22f,
            targetValue = 0.54f,
            animationSpec = infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "pgHaloAlpha"
        )
        val haloGrowDp by pulse.animateFloat(
            initialValue = 3f,
            targetValue = 8f,
            animationSpec = infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "pgHaloGrow"
        )
        val haloGrowPx = with(density) { haloGrowDp.dp.toPx() }

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        ) {
            drawRect(Color.Black.copy(alpha = 0.66f))
            if (targetRect != null && (animR - animL) > 2f && (animB - animT) > 2f) {
                val cl = (animL - inflatePx).coerceIn(0f, size.width)
                val ct = (animT - inflatePx).coerceIn(0f, size.height)
                val cw = (animR + inflatePx - cl).coerceIn(0f, size.width - cl)
                val ch = (animB + inflatePx - ct).coerceIn(0f, size.height - ct)
                drawRoundRect(
                    color = Color.Transparent,
                    topLeft = Offset(cl, ct),
                    size = Size(cw, ch),
                    cornerRadius = CornerRadius(cornerPx, cornerPx),
                    blendMode = BlendMode.Clear
                )
                drawRoundRect(
                    color = Color.White.copy(alpha = haloAlpha),
                    topLeft = Offset((cl - haloGrowPx).coerceAtLeast(0f), (ct - haloGrowPx).coerceAtLeast(0f)),
                    size = Size(cw + haloGrowPx * 2f, ch + haloGrowPx * 2f),
                    cornerRadius = CornerRadius(cornerPx + haloGrowPx, cornerPx + haloGrowPx),
                    style = Stroke(width = 5.dp.toPx())
                )
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.92f),
                    topLeft = Offset(cl, ct),
                    size = Size(cw, ch),
                    cornerRadius = CornerRadius(cornerPx, cornerPx),
                    style = Stroke(width = 2.5.dp.toPx())
                )
            }
        }

        if (step == 1 && targetRect != null) {
            Row(
                modifier = Modifier
                    .offset {
                        val centerX = (targetRect.left + targetRect.right) / 2f
                        val centerY = (targetRect.top + targetRect.bottom) / 2f
                        IntOffset((centerX - 70.dp.toPx()).roundToInt(), (centerY - 14.dp.toPx()).roundToInt())
                    }
                    .width(140.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Outlined.KeyboardArrowUp, contentDescription = null, tint = Color(0xFF93C5FD), modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(4.dp))
                Text(bi("在此上滑评分", "Swipe up here"), color = Color.White, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            }
        }

        val offX = if (targetRect != null) {
            (((animL + animR) / 2f) - cardW / 2f)
                .coerceIn(edgePx, (rootW - edgePx - cardW).coerceAtLeast(edgePx))
        } else {
            ((rootW - cardW) / 2f).coerceAtLeast(edgePx)
        }
        val offY = if (targetRect == null) {
            ((rootH - cardH) / 2f).coerceAtLeast(edgePx)
        } else if (step == 0) {
            (animB + inflatePx + gapPx).coerceIn(edgePx * 3f, (rootH - cardH - edgePx * 2f).coerceAtLeast(edgePx * 3f))
        } else {
            (animT - inflatePx - gapPx - cardH).coerceIn(edgePx * 3f, (rootH - cardH - edgePx * 2f).coerceAtLeast(edgePx * 3f))
        }
        val cardSpec = remember { tween<Float>(durationMillis = 360, easing = FastOutSlowInEasing) }
        val animCardX by animateFloatAsState(offX, cardSpec, label = "pgCardX")
        val animCardY by animateFloatAsState(offY, cardSpec, label = "pgCardY")

        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f)),
            modifier = Modifier
                .offset { IntOffset(animCardX.roundToInt(), animCardY.roundToInt()) }
                .widthIn(max = maxCardW)
                .fillMaxWidth()
                .onSizeChanged { cardW = it.width; cardH = it.height }
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                AnimatedContent(
                    targetState = step,
                    transitionSpec = {
                        (fadeIn(tween(240, easing = FastOutSlowInEasing)) + slideInVertically(tween(240)) { it / 8 })
                            .togetherWith(fadeOut(tween(150)))
                    },
                    label = "pgStepText"
                ) { curStep ->
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Surface(shape = RoundedCornerShape(999.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                                Text(
                                    bi("手势指引 · ${curStep + 1}/2", "Viewer Guide · ${curStep + 1}/2"),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                            TextButton(onClick = onSkip, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                                Text(bi("跳过", "Skip"))
                            }
                        }
                        Text(
                            if (curStep == 0) bi("查看照片详细信息", "View Photo Details") else bi("上滑拉出磨砂玻璃评分", "Swipe Up to Rate Photo"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            if (curStep == 0) {
                                bi("点击框出的信息按钮，或在照片上「向下滑动」，即可查看拍摄参数、修改标签与收藏。", "Tap the highlighted Info icon or swipe down on the photo to inspect EXIF details, tags, and favorites.")
                            } else {
                                bi("在照片上「向上滑动」，会拉出半透明磨砂玻璃星级评分卡，点按星星即可直接同步回群晖相册。", "Swipe up on the photo to open the frosted-glass star rating card and sync your rating straight to Synology Photos.")
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    if (step > 0) {
                        TextButton(onClick = onPrev) { Text(bi("上一步", "Previous")) }
                        Spacer(Modifier.width(4.dp))
                    }
                    Button(onClick = onNext, shape = RoundedCornerShape(12.dp)) {
                        Text(if (step == 0) bi("下一步", "Next") else bi("知道了", "Got it"))
                    }
                }
            }
        }
    }
}
