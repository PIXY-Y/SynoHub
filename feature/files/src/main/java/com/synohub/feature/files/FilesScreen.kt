package com.synohub.feature.files

import com.synohub.core.player.GlassToastPill
import com.synohub.core.player.videoCoverPlaceholder

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.VideoFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.ImageLoader
import coil.compose.AsyncImage
import com.synohub.core.dsm.AppLocale
import com.synohub.core.dsm.AppVisualState
import com.synohub.core.dsm.DsmFormatters
import com.synohub.core.dsm.VisualStyle
import com.synohub.core.dsm.bi
import com.synohub.core.player.CinemaMediaItem
import com.synohub.core.player.CinemaVideoPlayerDialog

@Composable
fun FilesScreen(
    viewModel: FilesViewModel,
    baseUrl: String,
    imageLoader: ImageLoader,
    modifier: Modifier = Modifier,
    onOpenArchiveTasks: (() -> Unit)? = null,
    onUploadToCloud: ((List<String>) -> Unit)? = null,
    onRecycle: ((List<String>) -> Unit)? = null
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val isEnglish by AppLocale.isEnglishFlow.collectAsStateWithLifecycle()
    val visualStyle by AppVisualState.style.collectAsStateWithLifecycle()
    val glassBottomClearance = if (visualStyle == VisualStyle.GLASS) 96.dp else 8.dp
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    var showSearchBar by androidx.compose.runtime.saveable.rememberSaveable(state.currentPath) { mutableStateOf(false) }
    var searchInput by androidx.compose.runtime.saveable.rememberSaveable(state.currentPath) { mutableStateOf(state.searchQuery) }
    fun closeSearch() { showSearchBar=false; searchInput=""; if(state.isSearching) viewModel.loadPath(state.currentPath) }
    val keyboard=androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    fun submitSearch() { if(searchInput.isNotBlank()){keyboard?.hide();viewModel.search(searchInput)} }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var permanentPaths by remember(viewModel) { mutableStateOf(emptyList<String>()) }
    var showArchive by remember(state.currentPath) { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<NasFileItem?>(null) }
    var shareToRemove by remember(viewModel) { mutableStateOf<NasFileItem?>(null) }
    var previewImageItem by remember { mutableStateOf<NasFileItem?>(null) }
    var playingVideoItem by remember { mutableStateOf<NasFileItem?>(null) }
    var actionSheetItem by remember { mutableStateOf<NasFileItem?>(null) }

    val uploadLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.uploadUri(context, uri)
        }
    }

    BackHandler(enabled = state.isSelectionMode || showSearchBar || state.isSearching || state.currentPath.isNotBlank()) {
        if (!state.isSelectionMode && (showSearchBar || state.isSearching)) closeSearch() else viewModel.navigateUp()
    }

    LaunchedEffect(state.message, state.error) {
        val text = state.message ?: state.error
        if (text != null) {
            snackbarHostState.showSnackbar(text)
            viewModel.consumeMessage()
        }
    }

    fun deleteFiles(paths: List<String>) {
        if (state.deleteBusy || paths.isEmpty()) return
        if (onRecycle != null) onRecycle(paths) else permanentPaths = paths
    }
    fun deleteItem(item: NasFileItem) {
        if (item.isShareRoot) shareToRemove = item else deleteFiles(listOf(item.path))
    }

    fun handleItemTap(item: NasFileItem) {
        val canSelect = item.path.count { it == '/' } > 1
        if (state.isSelectionMode) {
            if (canSelect) viewModel.toggleSelection(item.path)
            return
        }
        when (item.category) {
            FileCategory.FOLDER -> viewModel.loadPath(item.path)
            FileCategory.IMAGE -> previewImageItem = item
            FileCategory.VIDEO -> playingVideoItem = item
            FileCategory.TEXT -> viewModel.openTextPreview(item)
            FileCategory.AUDIO, FileCategory.OTHER -> {
                actionSheetItem = item
            }
        }
    }

    val hasUploadFab = state.currentPath.isNotBlank() && !state.isSelectionMode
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
                FloatingActionButton(
                    onClick = { uploadLauncher.launch(arrayOf("*/*")) },
                    modifier = Modifier.padding(bottom = if (visualStyle == VisualStyle.GLASS) 86.dp else 0.dp)
                ) {
                    Icon(Icons.Outlined.UploadFile, contentDescription = bi("上传文件", "Upload file"))
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (state.isSelectionMode) {
                SelectionToolbar(
                    selectedCount = state.selectedPaths.size,
                    onUploadToCloud = onUploadToCloud?.let { upload -> { upload(state.selectedPaths.toList()) } },
                    onClose = viewModel::clearSelection,
                    onSelectAll = viewModel::selectAll
                )
            } else {
                FileToolbar(
                    currentPath = state.currentPath,
                    canModify = state.currentPath.isNotBlank(),
                    isGridView = state.isGridView,
                    hasSelectableItems = state.items.any { it.path.count { ch -> ch == '/' } > 1 },
                    onBack = { viewModel.navigateUp() },
                    onRefresh = viewModel::refresh,
                    onToggleSearch = { if(showSearchBar||state.isSearching) closeSearch() else showSearchBar=true },
                    onToggleViewMode = viewModel::toggleViewMode,
                    onNewFolder = { showNewFolderDialog = true },
                    onEnterMultiSelect = viewModel::enterSelectionMode
                )
            }

            if ((showSearchBar || state.isSearching) && !state.isSelectionMode) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = searchInput,
                        onValueChange = { searchInput = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction=androidx.compose.ui.text.input.ImeAction.Search),
                        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch={submitSearch()}),
                        placeholder = { Text(if(state.currentPath.isBlank()) bi("搜索全部可见共享文件夹","Search all visible shares") else bi("搜索当前目录及子目录","Search this folder and subfolders")) }
                    )
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = ::submitSearch, enabled=searchInput.isNotBlank()) {
                        Text(bi("搜索", "Search"))
                    }
                }
            }

            if(state.isSearching && state.error==null) Text(
                (if(state.isLoading) bi("搜索中（已查 ${state.searchedFolders} 个目录）· ","Searching (${state.searchedFolders} folders checked) · ") else "") +
                    bi("找到 ${state.items.size} 项","Found ${state.items.size} items") +
                    (if(state.skippedFolders>0) bi(" · 跳过 ${state.skippedFolders} 个不可访问的目录"," · ${state.skippedFolders} inaccessible folders skipped") else ""),
                modifier=Modifier.padding(horizontal=16.dp),style=MaterialTheme.typography.labelMedium)
            BreadcrumbBar(
                path = state.currentPath,
                onJumpTo = viewModel::loadPath
            )
            HorizontalDivider()

            if (state.deleteBusy) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
            if (state.archiveBusy) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(bi("正在群晖上创建压缩包…", "Creating archive on the NAS…"), modifier = Modifier.weight(1f).padding(12.dp))
                    if (onOpenArchiveTasks != null) TextButton(onClick = onOpenArchiveTasks) { Text(bi("查看进度", "View progress")) }
                }
                androidx.compose.material3.LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    state.isLoading && (!state.isSearching || state.items.isEmpty()) -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                    state.isSearching && state.error!=null && state.items.isEmpty() -> Unit
                    state.items.isEmpty() -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(if(state.isSearching) bi("没有匹配的文件或文件夹","No matching files or folders") else bi("目录为空", "Folder is empty"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    state.isGridView && !state.isSearching -> {
                        val gridCols = LocalConfiguration.current.screenWidthDp.let { if (it >= 840) 6 else if (it >= 600) 5 else 3 }
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(gridCols),
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 8.dp, top = 8.dp, end = 8.dp, bottom = glassBottomClearance),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(state.items, key = { it.path }) { item ->
                                val canSelect = item.path.count { it == '/' } > 1
                                FileGridTile(
                                    item = item,
                                    thumbnailModel = viewModel.thumbnailModel(item, "medium", baseUrl),
                                    imageLoader = imageLoader,
                                    isSelected = item.path in state.selectedPaths,
                                    onClick = { handleItemTap(item) },
                                    onLongClick = { if (canSelect) viewModel.toggleSelection(item.path) else if(item.isShareRoot)shareToRemove=item }
                                )
                            }
                        }
                    }
                    else -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = glassBottomClearance)
                        ) {
                            items(state.items, key = { it.path }) { item ->
                                val canSelect = item.path.count { it == '/' } > 1
                                FileRow(
                                    item = item, showPath=state.isSearching,
                                    thumbnailModel = viewModel.thumbnailModel(item, "small", baseUrl),
                                    imageLoader = imageLoader,
                                    isSelectionMode = state.isSelectionMode,
                                    isSelected = item.path in state.selectedPaths,
                                    canModify = canSelect,
                                    onClick = { handleItemTap(item) },
                                    onLongClick = {
                                        if (canSelect) viewModel.toggleSelection(item.path) else if(item.isShareRoot)shareToRemove=item
                                    },
                                    onPlayInternal = if (item.category == FileCategory.VIDEO || item.category == FileCategory.AUDIO) {
                                        { playingVideoItem = item }
                                    } else null,
                                    onOpenExternal = if (item.category == FileCategory.VIDEO || item.category == FileCategory.AUDIO) {
                                        {
                                            val intent = Intent(Intent.ACTION_VIEW).apply {
                                                setDataAndType(Uri.parse(viewModel.streamUrl(item, baseUrl)), item.mimeType())
                                            }
                                            context.startActivity(Intent.createChooser(intent, bi("选择打开方式", "Open With")))
                                        }
                                    } else null,
                                    onDownload = { viewModel.downloadItem(item, baseUrl) },
                                    onUploadToCloud = onUploadToCloud?.let { upload -> { upload(listOf(item.path)) } },
                                    onMove = { viewModel.selectSingleAndOpenPicker(item.path, PickerMode.MOVE) },
                                    onCopy = { viewModel.selectSingleAndOpenPicker(item.path, PickerMode.COPY) },
                                    onRename = { renameTarget = item },
                                    onDelete = { deleteItem(item) }
                                )
                                HorizontalDivider(thickness = 0.5.dp)
                            }
                        }
                    }
                }
            }

            if (state.isSelectionMode) {
                Box(Modifier.padding(bottom = if (visualStyle == VisualStyle.GLASS) 86.dp else 0.dp)) {
                    BatchActionBar(
                        onDownload = { viewModel.downloadSelected(baseUrl) },
                        onArchive = { showArchive = true },
                        archiveEnabled = !state.archiveBusy,
                        onMove = { viewModel.openFolderPicker(PickerMode.MOVE) },
                        onCopy = { viewModel.openFolderPicker(PickerMode.COPY) },
                        onDelete = { deleteFiles(state.selectedPaths.toList()) }
                    )
                }
            }
        }
    }

    if (showNewFolderDialog) {
        TextInputDialog(
            title = bi("新建文件夹", "New folder"),
            initialValue = "",
            onDismiss = { showNewFolderDialog = false },
            onConfirm = { name ->
                showNewFolderDialog = false
                viewModel.createFolder(name)
            }
        )
    }

    if (showArchive && state.isSelectionMode) {
        CreateArchiveDialog(state.selectedPaths, state.currentPath, onDismiss = { showArchive = false }) { name, format, password ->
            showArchive = false
            viewModel.archiveSelected(name, format, password)
        }
    }

    renameTarget?.let { target ->
        TextInputDialog(
            title = bi("重命名", "Rename"),
            initialValue = target.name,
            onDismiss = { renameTarget = null },
            onConfirm = { newName ->
                renameTarget = null
                viewModel.renameItem(target, newName)
            }
        )
    }

    shareToRemove?.let { target ->
        ShareRemovalDialog(viewModel.dsmClient,target,{shareToRemove=null},{shareToRemove=null;viewModel.refresh()})
    }
    if (permanentPaths.isNotEmpty()) {
        val target = permanentPaths.singleOrNull()?.substringAfterLast('/')?.let { "「$it」" }
            ?: bi("所选 ${permanentPaths.size} 项", "${permanentPaths.size} selected items")
        AlertDialog(
            onDismissRequest = { permanentPaths = emptyList() },
            title = { Text(bi("永久删除$target？","Permanently delete $target?")) },
            text = { Text(bi("此操作跳过 SynoHub 回收站。如果共享文件夹开启了 DSM 自带回收站，仍按 DSM 设置处理。",
                "This skips the SynoHub recycle bin. The shared folder’s DSM recycle bin setting still applies.")) },
            confirmButton = {
                TextButton(onClick = {
                    val paths = permanentPaths
                    permanentPaths = emptyList()
                    viewModel.deleteFiles(paths)
                }) { Text(bi("永久删除","Delete permanently"), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { permanentPaths = emptyList() }) { Text(bi("取消","Cancel")) }
            }
        )
    }

    state.pendingCopyMoveConflict?.let { conflict ->
        val sample = conflict.conflictingNames.take(3).joinToString("、")
        val more = if (conflict.conflictingNames.size > 3) bi(" 等 ${conflict.conflictingNames.size} 项", " (${conflict.conflictingNames.size} items total)") else ""
        AlertDialog(
            onDismissRequest = viewModel::dismissCopyMoveConflict,
            title = { Text(bi("目标目录存在同名文件", "Files already exist")) },
            text = { Text(bi("目标文件夹已包含「$sample$more」，是否覆盖？", "The destination already contains $sample$more. Overwrite these items?")) },
            confirmButton = {
                TextButton(onClick = { viewModel.resolveCopyMoveConflict(overwrite = false) }) {
                    Text(bi("跳过同名项", "Skip existing"))
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = viewModel::dismissCopyMoveConflict) {
                        Text(bi("取消", "Cancel"))
                    }
                    TextButton(onClick = { viewModel.resolveCopyMoveConflict(overwrite = true) }) {
                        Text(bi("覆盖同名项", "Overwrite existing"), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        )
    }

    previewImageItem?.let { item ->
        ImagePreviewDialog(
            url = viewModel.streamUrl(item, baseUrl),
            title = item.name,
            imageLoader = imageLoader,
            onDismiss = { previewImageItem = null },
            onDownload = { viewModel.downloadItem(item, baseUrl) }
        )
    }

    state.previewTextItem?.let { item ->
        TextPreviewDialog(
            title = item.name,
            content = state.previewTextContent,
            isLoading = state.isLoadingPreview,
            onDismiss = viewModel::closeTextPreview,
            onDownload = { viewModel.downloadItem(item, baseUrl) }
        )
    }

    playingVideoItem?.let { activeVideo ->
        val folderVideos = remember(state.items, activeVideo) {
            val videos = state.items.filter { it.category == FileCategory.VIDEO }
            if (videos.any { it.path == activeVideo.path }) videos else listOf(activeVideo)
        }
        val playlist = remember(folderVideos, baseUrl) {
            folderVideos.map { video ->
                CinemaMediaItem(
                    id = video.path,
                    title = video.name,
                    streamUrl = viewModel.streamUrl(video, baseUrl),
                    nasFolderPath = video.path.substringBeforeLast('/', "").takeIf { it.isNotBlank() },
                    downloadAction = { viewModel.downloadItem(video, baseUrl) },
                    externalOpenAction = {
                        val intent = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(Uri.parse(viewModel.streamUrl(video, baseUrl)), video.mimeType())
                        }
                        context.startActivity(Intent.createChooser(intent, bi("选择打开方式", "Open With")))
                    }
                )
            }
        }
        val initialIdx = folderVideos.indexOfFirst { it.path == activeVideo.path }.coerceAtLeast(0)
        CinemaVideoPlayerDialog(
            playlist = playlist,
            initialIndex = initialIdx,
            dsmClient = viewModel.dsmClient,
            baseUrl = baseUrl,
            onDismiss = { playingVideoItem = null }
        )
    }

    actionSheetItem?.let { item ->
        FileActionSheet(
            item = item,
            canModify = item.path.count { it == '/' } > 1,
            onDismiss = { actionSheetItem = null },
            onPlayInternal = if (item.category == FileCategory.VIDEO || item.category == FileCategory.AUDIO) {
                {
                    actionSheetItem = null
                    playingVideoItem = item
                }
            } else null,
            onOpenExternal = {
                actionSheetItem = null
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(Uri.parse(viewModel.streamUrl(item, baseUrl)), item.mimeType())
                }
                context.startActivity(Intent.createChooser(intent, bi("选择打开方式", "Open With")))
            },
            onDownload = {
                actionSheetItem = null
                viewModel.downloadItem(item, baseUrl)
            },
            onUploadToCloud = onUploadToCloud?.let { upload ->
                { actionSheetItem = null; upload(listOf(item.path)) }
            },
            onMove = {
                actionSheetItem = null
                viewModel.selectSingleAndOpenPicker(item.path, PickerMode.MOVE)
            },
            onCopy = {
                actionSheetItem = null
                viewModel.selectSingleAndOpenPicker(item.path, PickerMode.COPY)
            },
            onRename = {
                actionSheetItem = null
                renameTarget = item
            },
            onDelete = {
                actionSheetItem = null
                deleteItem(item)
            }
        )
    }

    state.pickerMode?.let { mode ->
        FolderPickerDialog(
            mode = mode,
            selectedCount = state.selectedPaths.size,
            currentPath = state.pickerPath,
            folders = state.pickerFolders,
            isLoading = state.isPickerLoading,
            onNavigateUp = viewModel::navigatePickerUp,
            onEnterFolder = viewModel::loadPickerPath,
            onCreateFolder = viewModel::createFolderInPicker,
            onConfirm = viewModel::confirmCopyOrMove,
            onDismiss = viewModel::closeFolderPicker
        )
    }
}

@Composable
private fun FileToolbar(
    currentPath: String,
    canModify: Boolean,
    isGridView: Boolean,
    hasSelectableItems: Boolean,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onToggleSearch: () -> Unit,
    onToggleViewMode: () -> Unit,
    onNewFolder: () -> Unit,
    onEnterMultiSelect: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (currentPath.isNotBlank()) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = bi("返回上一级", "Go up one folder"))
            }
        }
        Text(
            text = if (currentPath.isBlank()) bi("共享文件夹", "Shared Folders") else currentPath.substringAfterLast('/'),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = if (currentPath.isBlank()) 8.dp else 0.dp)
        )
        IconButton(onClick = onToggleSearch) {
            Icon(Icons.Outlined.Search, contentDescription = bi("搜索文件","Search files"))
        }
        if (canModify) {
            IconButton(onClick = onToggleViewMode) {
                Icon(
                    if (isGridView) Icons.AutoMirrored.Outlined.ViewList else Icons.Outlined.GridView,
                    contentDescription = bi("切换列表/缩略图视图", "Switch between list and thumbnail view")
                )
            }
            if (hasSelectableItems) {
                IconButton(onClick = onEnterMultiSelect) {
                    Icon(Icons.Outlined.Checklist, contentDescription = bi("多选", "Select multiple"))
                }
            }

            IconButton(onClick = onNewFolder) {
                Icon(Icons.Outlined.CreateNewFolder, contentDescription = bi("新建文件夹", "New folder"))
            }
        }
        IconButton(onClick = onRefresh) {
            Icon(Icons.Outlined.Refresh, contentDescription = bi("刷新", "Refresh"))
        }
    }
}

@Composable
private fun SelectionToolbar(
    selectedCount: Int,
    onUploadToCloud: (() -> Unit)?,
    onClose: () -> Unit,
    onSelectAll: () -> Unit
) {
    Surface(tonalElevation = 2.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onClose) {
                Icon(Icons.Outlined.Close, contentDescription = bi("取消多选", "Clear selection"))
            }
            Text(
                bi("已选 $selectedCount 项", "$selectedCount selected"),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            if (onUploadToCloud != null) {
                TextButton(onClick = onUploadToCloud) { Text(bi("上传到网盘", "Upload to drive")) }
            }
            TextButton(onClick = onSelectAll) {
                Icon(Icons.Outlined.SelectAll, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text(bi("全选", "Select all"))
            }
        }
    }
}

@Composable
private fun BatchActionBar(
    onDownload: () -> Unit,
    onArchive: () -> Unit,
    archiveEnabled: Boolean,
    onMove: () -> Unit,
    onCopy: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(tonalElevation = 4.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Button(onClick = onMove, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 6.dp)) {
                Text(bi("移动", "Move"))
            }
            OutlinedButton(onClick = onCopy, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 6.dp)) {
                Text(bi("复制", "Copy"))
            }
            OutlinedButton(onClick = onDownload, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 6.dp)) {
                Text(bi("下载", "Download"))
            }
            OutlinedButton(onClick = onArchive, enabled = archiveEnabled, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 2.dp)) {
                Text(bi("压缩", "Pack"))
            }
            OutlinedButton(onClick = onDelete, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 6.dp)) {
                Text(bi("删除", "Delete"), color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun BreadcrumbBar(path: String, onJumpTo: (String) -> Unit) {
    val segments = path.split('/').filter { it.isNotEmpty() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            bi("全部", "All files"),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.clickable { onJumpTo("") }.padding(horizontal = 4.dp, vertical = 2.dp)
        )
        var acc = ""
        segments.forEach { seg ->
            acc += "/$seg"
            val target = acc
            Text(" / ", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                seg,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clickable { onJumpTo(target) }.padding(horizontal = 4.dp, vertical = 2.dp)
            )
        }
    }
}

internal fun synologyFolderAnnotation(name: String, path: String, isDir: Boolean): String? {
    if (!isDir) return null
    val depth = path.count { it == '/' }
    if (depth == 2 && path.equals("/home/Photos", ignoreCase = true)) {
        return bi("Synology Photos 个人空间照片库", "Synology Photos personal library")
    }
    // Match the managed path, not just a name that could also be a personal folder.
    when (path) {
        "/photo/SynoHub", "/home/Photos/SynoHub" -> return bi("旧版相册手动上传的默认位置", "Default photo upload location in earlier versions")
        "/SynoHub/网盘" -> return bi("网盘与 NAS 互传的默认保存位置", "Default location for cloud transfers")
        "/SynoHub/回收站" -> return bi("从 SynoHub 删除的文件，可在工作台还原", "Files deleted in SynoHub; restore them from Workspace")
        "/SynoHub/BT" -> return bi("BT 套件的任务队列和运行状态", "BT package task queue and status")
        "/SynoHub/BT/downloads" -> return bi("旧版 BT 下载或手动保存到这里的文件", "Files downloaded here by older versions or saved here by choice")
        "/SynoHub/BT/inbox", "/SynoHub/BT/metadata", "/SynoHub/BT/status" ->
            return bi("BT 套件工作目录，请勿手动移动或删除", "BT service files; do not move or delete manually")
        "/SynoHub/历史数据" -> return bi("旧套件迁移后保留的资料", "Archived data from earlier SynoHub packages")
        "/SynoHub/历史数据/SynoHubCloud", "/SynoHub/旧网盘数据" -> return bi("从旧网盘套件保留的数据", "Files retained from the previous cloud package")
    }
    if (depth != 1) return null
    val lower = name.trim().lowercase()
    return when {
        lower == "home" -> bi("个人专属主目录（仅当前账号可见）", "Personal home folder")
        lower == "homes" -> bi("所有用户的个人目录汇总（管理员可见）", "All users' home folders (Admin)")
        lower == "photo" -> bi("Synology Photos 共享空间照片库", "Synology Photos shared space")
        lower == "music" -> bi("群晖音乐套件与音频媒体库", "Audio Station & music library")
        lower == "video" -> bi("群晖视频套件与影音媒体库", "Video Station & video library")
        lower == "docker" -> bi("Container Manager / Docker 容器数据", "Container Manager / Docker data")
        lower == "web" || lower == "web_packages" -> bi("Web Station 网站与网页套件目录", "Web Station & web packages")
        lower == "surveillance" -> bi("Surveillance Station 监控录像目录", "Surveillance Station recordings")
        lower == "netbackup" -> bi("网络备份（Hyper Backup / rsync）目录", "Hyper Backup / rsync destination")
        lower == "activebackupforbusiness" -> bi("Active Backup 整机与服务器备份目录", "Active Backup repository")
        lower == "synohub" -> bi("SynoHub 套件数据：网盘、BT 和回收站", "SynoHub package data: cloud drives, BT and recycle bin")
        lower == "synohubcloud" -> bi("旧网盘套件的数据与任务目录", "Legacy cloud package data and tasks")
        lower == "synohub-provision" -> bi("旧版远程连接配网目录，含私密配置", "Legacy remote connection setup; contains private configuration")
        lower == "synohubdrive" -> bi("SynoHub 网盘后台互传目录", "SynoHub cloud transfer folder")
        lower == "synohubbt" -> bi("SynoHub BT 后台下载目录", "SynoHub BT download folder")
        lower == "downloads" -> bi("下载任务保存目录", "Downloads folder")
        lower.startsWith("usbshare") -> bi("外接 USB 存储设备", "External USB storage")
        lower.startsWith("satashare") -> bi("外接 eSATA 存储设备", "External eSATA storage")
        else -> null
    }
}

private fun categoryIcon(category: FileCategory): ImageVector = when (category) {
    FileCategory.FOLDER -> Icons.Outlined.Folder
    FileCategory.IMAGE -> Icons.Outlined.Image
    FileCategory.VIDEO -> Icons.Outlined.VideoFile
    FileCategory.AUDIO -> Icons.Outlined.AudioFile
    FileCategory.TEXT -> Icons.Outlined.Description
    FileCategory.OTHER -> Icons.AutoMirrored.Outlined.InsertDriveFile
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileGridTile(
    item: NasFileItem,
    thumbnailModel: Any?,
    imageLoader: ImageLoader,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                if (item.category == FileCategory.IMAGE || item.category == FileCategory.VIDEO) {
                    AsyncImage(
                        model = thumbnailModel, error = videoCoverPlaceholder(item.category==FileCategory.VIDEO), fallback = videoCoverPlaceholder(item.category==FileCategory.VIDEO),
                        imageLoader = imageLoader,
                        contentDescription = item.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    if (item.category == FileCategory.VIDEO) {
                        Icon(
                            Icons.Outlined.PlayCircle,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                } else {
                    Icon(
                        categoryIcon(item.category),
                        contentDescription = null,
                        tint = if (item.isDir) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(36.dp)
                    )
                }
                if (isSelected) {
                    Icon(
                        Icons.Outlined.CheckCircle,
                        contentDescription = bi("已选", "Selected"),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .size(22.dp)
                            .background(Color.White, RoundedCornerShape(12.dp))
                    )
                }
            }
            Text(
                item.name,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
            )
            synologyFolderAnnotation(item.name,item.path,item.isDir)?.let { note ->
                Text(note,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines=2,overflow=TextOverflow.Ellipsis,modifier=Modifier.padding(start=8.dp,end=8.dp,bottom=6.dp))
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileRow(
    item: NasFileItem,
    showPath: Boolean,
    thumbnailModel: Any?,
    imageLoader: ImageLoader,
    isSelectionMode: Boolean,
    isSelected: Boolean,
    canModify: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onPlayInternal: (() -> Unit)? = null,
    onOpenExternal: (() -> Unit)? = null,
    onDownload: () -> Unit,
    onUploadToCloud: (() -> Unit)?,
    onMove: () -> Unit,
    onCopy: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    ListItem(
        modifier = Modifier.combinedClickable(
            onClick = onClick,
            onLongClick = onLongClick
        ),
        leadingContent = {
            if (isSelectionMode && canModify) {
                Checkbox(checked = isSelected, onCheckedChange = { onClick() })
            } else if (item.category == FileCategory.IMAGE || item.category == FileCategory.VIDEO) {
                AsyncImage(
                    model = thumbnailModel, error = videoCoverPlaceholder(item.category==FileCategory.VIDEO), fallback = videoCoverPlaceholder(item.category==FileCategory.VIDEO),
                    imageLoader = imageLoader,
                    contentDescription = item.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(8.dp))
                )
            } else {
                Icon(
                    categoryIcon(item.category),
                    contentDescription = null,
                    tint = if (item.isDir) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        headlineContent = {
            Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        supportingContent = if (showPath) {
            { Text(item.path, maxLines=2, overflow=TextOverflow.Ellipsis) }
        } else if (item.isDir) {
            synologyFolderAnnotation(item.name, item.path, item.isDir)?.let { note ->
                { Text(note, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        } else {
            { Text(DsmFormatters.formatBytes(item.sizeBytes)) }
        },
        trailingContent = {
            if (!isSelectionMode && (canModify || item.isShareRoot)) {
                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(Icons.Outlined.MoreVert, contentDescription = bi("更多操作", "More actions"))
                    }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        if(item.isShareRoot){
                            DropdownMenuItem(text={Text(bi("删除共享文件夹","Delete shared folder"))},leadingIcon={Icon(Icons.Outlined.Delete,null)},onClick={menuExpanded=false;onDelete()})
                        } else {
                        if (onPlayInternal != null) {
                            DropdownMenuItem(
                                text = { Text(bi("内置播放器播放", "Play in SynoHub Player")) },
                                leadingIcon = { Icon(Icons.Outlined.PlayCircle, null) },
                                onClick = { menuExpanded = false; onPlayInternal() }
                            )
                        }
                        if (onOpenExternal != null) {
                            DropdownMenuItem(
                                text = { Text(bi("外部播放器打开", "Open in External Player")) },
                                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, null) },
                                onClick = { menuExpanded = false; onOpenExternal() }
                            )
                        }
                        if (!item.isDir) {
                            DropdownMenuItem(
                                text = { Text(bi("下载到手机", "Download")) },
                                leadingIcon = { Icon(Icons.Outlined.Download, null) },
                                onClick = { menuExpanded = false; onDownload() }
                            )
                        }
                        if (onUploadToCloud != null) {
                            DropdownMenuItem(
                                text = { Text(bi("上传到网盘", "Upload to drive")) },
                                leadingIcon = { Icon(Icons.Outlined.CloudUpload, null) },
                                onClick = { menuExpanded = false; onUploadToCloud() }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(bi("移动到...", "Move to…")) },
                            leadingIcon = { Icon(Icons.AutoMirrored.Outlined.DriveFileMove, null) },
                            onClick = { menuExpanded = false; onMove() }
                        )
                        DropdownMenuItem(
                            text = { Text(bi("复制到...", "Copy to…")) },
                            leadingIcon = { Icon(Icons.Outlined.ContentCopy, null) },
                            onClick = { menuExpanded = false; onCopy() }
                        )
                        DropdownMenuItem(
                            text = { Text(bi("重命名", "Rename")) },
                            leadingIcon = { Icon(Icons.Outlined.DriveFileRenameOutline, null) },
                            onClick = { menuExpanded = false; onRename() }
                        )
                        DropdownMenuItem(
                            text = { Text(bi("删除", "Delete")) },
                            leadingIcon = { Icon(Icons.Outlined.Delete, null) },
                            onClick = { menuExpanded = false; onDelete() }
                        )
                        }
                    }
                }
            }
        }
    )
}

@Composable
private fun FolderPickerDialog(
    mode: PickerMode,
    selectedCount: Int,
    currentPath: String,
    folders: List<NasFileItem>,
    isLoading: Boolean,
    onNavigateUp: () -> Unit,
    onEnterFolder: (String) -> Unit,
    onCreateFolder: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    var showCreateSubfolder by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .padding(16.dp),
            shape = MaterialTheme.shapes.large,
            tonalElevation = 4.dp
        ) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (currentPath.isNotBlank()) {
                        IconButton(onClick = onNavigateUp) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = bi("返回上级", "Up one level"))
                        }
                    } else {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Outlined.Close, contentDescription = bi("关闭", "Close"))
                        }
                    }
                    Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                        Text(
                            bi("选择目标目录（${mode.label} $selectedCount 项）", "Choose a destination ($selectedCount selected)"),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            if (currentPath.isBlank()) bi("共享文件夹根目录", "Shared folders") else currentPath,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (currentPath.isNotBlank()) {
                        IconButton(onClick = { showCreateSubfolder = true }) {
                            Icon(Icons.Outlined.CreateNewFolder, contentDescription = bi("在此新建文件夹", "New folder here"))
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Outlined.Close, contentDescription = bi("关闭", "Close"))
                    }
                }
                HorizontalDivider()

                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when {
                        isLoading -> {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator()
                            }
                        }
                        folders.isEmpty() -> {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text(bi("此目录下没有子文件夹", "No subfolders here"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        else -> {
                            LazyColumn(Modifier.fillMaxSize()) {
                                items(folders, key = { it.path }) { folder ->
                                    ListItem(
                                        modifier = Modifier.clickable { onEnterFolder(folder.path) },
                                        leadingContent = {
                                            Icon(Icons.Outlined.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                        },
                                        headlineContent = {
                                            Text(folder.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    )
                                    HorizontalDivider(thickness = 0.5.dp)
                                }
                            }
                        }
                    }
                }

                HorizontalDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
                        Text(bi("取消", "Cancel"))
                    }
                    Button(
                        onClick = onConfirm,
                        enabled = currentPath.isNotBlank() && !isLoading,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(bi("${mode.label}到此目录", "${mode.label} here"))
                    }
                }
            }
        }
    }

    if (showCreateSubfolder) {
        TextInputDialog(
            title = bi("在当前目录新建文件夹", "Create folder here"),
            initialValue = "",
            onDismiss = { showCreateSubfolder = false },
            onConfirm = { name ->
                showCreateSubfolder = false
                onCreateFolder(name)
            }
        )
    }
}

@Composable
private fun TextInputDialog(
    title: String,
    initialValue: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var text by remember { mutableStateOf(initialValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(text) }) { Text(bi("确定", "OK")) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(bi("取消", "Cancel")) }
        }
    )
}

@Composable
private fun ImagePreviewDialog(
    url: String,
    title: String,
    imageLoader: ImageLoader,
    onDismiss: () -> Unit,
    onDownload: () -> Unit
) {
    var scale by remember { mutableFloatStateOf(1f) }
    val transformState = rememberTransformableState { zoomChange, _, _ ->
        scale = (scale * zoomChange).coerceIn(1f, 5f)
    }
    var justDownloaded by remember(url) { mutableStateOf(false) }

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
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = Color.Black
        ) {
            Box(Modifier.fillMaxSize()) {
                AsyncImage(
                    model = url,
                    imageLoader = imageLoader,
                    contentDescription = title,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .transformable(transformState)
                        .graphicsLayer(scaleX = scale, scaleY = scale)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Outlined.Close, contentDescription = bi("关闭", "Close"), tint = Color.White)
                    }
                    Text(
                        title,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                    )
                    IconButton(onClick = {
                        if (!justDownloaded) {
                            onDownload()
                            justDownloaded = true
                        }
                    }) {
                        Icon(
                            if (justDownloaded) Icons.Outlined.CheckCircle else Icons.Outlined.Download,
                            contentDescription = bi("下载", "Download"),
                            tint = if (justDownloaded) Color(0xFF4ADE80) else Color.White
                        )
                    }
                }

                if (justDownloaded) {
                    Surface(
                        color = Color(0xCC166534),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 36.dp)
                    ) {
                        Text(
                            bi("已加入「传输」队列，可到传输页查看进度", "Queued. Open Transfers to see progress."),
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TextPreviewDialog(
    title: String,
    content: String?,
    isLoading: Boolean,
    onDismiss: () -> Unit,
    onDownload: () -> Unit
) {
    var justDownloaded by remember(title) { mutableStateOf(false) }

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
        Surface(modifier = Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize().systemBarsPadding()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Outlined.Close, contentDescription = bi("关闭", "Close"))
                        }
                        Text(
                            title,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                        )
                        IconButton(onClick = {
                            if (!justDownloaded) {
                                onDownload()
                                justDownloaded = true
                            }
                        }) {
                            Icon(
                                if (justDownloaded) Icons.Outlined.CheckCircle else Icons.Outlined.Download,
                                contentDescription = bi("下载", "Download"),
                                tint = if (justDownloaded) Color(0xFF16A34A) else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                    HorizontalDivider()
                    if (isLoading) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    } else {
                        Text(
                            text = content.orEmpty(),
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(16.dp)
                        )
                    }
                }
                if (justDownloaded) {
                    Surface(
                        color = Color(0xEE166534),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 28.dp)
                    ) {
                        Text(
                            bi("已加入「传输」队列，可到传输页查看进度", "Queued. Open Transfers to see progress."),
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FileActionSheet(
    item: NasFileItem,
    canModify: Boolean,
    onDismiss: () -> Unit,
    onPlayInternal: (() -> Unit)? = null,
    onOpenExternal: () -> Unit,
    onDownload: () -> Unit,
    onUploadToCloud: (() -> Unit)?,
    onMove: () -> Unit,
    onCopy: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                item.name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                bi("大小: ", "Size: ") + DsmFormatters.formatBytes(item.sizeBytes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(4.dp))
            if (onPlayInternal != null) {
                Button(onClick = onPlayInternal, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Outlined.PlayCircle, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(bi("内置播放器播放", "Play in SynoHub Player"))
                }
                OutlinedButton(onClick = onOpenExternal, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(bi("使用外部播放器打开", "Open in External Player"))
                }
            } else {
                Button(onClick = onOpenExternal, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(bi("在线打开 / 外部应用", "Open Externally"))
                }
            }
            OutlinedButton(onClick = onDownload, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.Download, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(bi("下载到手机 (Downloads/SynoHub)", "Download to phone (Downloads/SynoHub)"))
            }
            if (canModify) {
                if (onUploadToCloud != null) {
                    OutlinedButton(onClick = onUploadToCloud, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Outlined.CloudUpload, null)
                        Spacer(Modifier.width(8.dp))
                        Text(bi("上传到网盘", "Upload to drive"))
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(onClick = onMove, modifier = Modifier.weight(1f)) {
                        Text(bi("移动到...", "Move to…"))
                    }
                    OutlinedButton(onClick = onCopy, modifier = Modifier.weight(1f)) {
                        Text(bi("复制到...", "Copy to…"))
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(onClick = onRename, modifier = Modifier.weight(1f)) {
                        Text(bi("重命名", "Rename"))
                    }
                    OutlinedButton(onClick = onDelete, modifier = Modifier.weight(1f)) {
                        Text(bi("删除", "Delete"), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}
