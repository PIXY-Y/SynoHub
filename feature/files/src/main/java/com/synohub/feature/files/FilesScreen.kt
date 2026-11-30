package com.synohub.feature.files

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
import com.synohub.core.dsm.DsmFormatters
import com.synohub.core.dsm.bi
import com.synohub.core.player.CinemaMediaItem
import com.synohub.core.player.CinemaVideoPlayerDialog

@Composable
fun FilesScreen(
    viewModel: FilesViewModel,
    baseUrl: String,
    imageLoader: ImageLoader,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val isEnglish by AppLocale.isEnglishFlow.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    var showSearchBar by remember { mutableStateOf(false) }
    var searchInput by remember { mutableStateOf("") }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var showBatchDeleteConfirm by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<NasFileItem?>(null) }
    var deleteTarget by remember { mutableStateOf<NasFileItem?>(null) }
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

    BackHandler(enabled = state.isSelectionMode || state.currentPath.isNotBlank()) {
        viewModel.navigateUp()
    }

    LaunchedEffect(state.message, state.error) {
        val text = state.message ?: state.error
        if (text != null) {
            snackbarHostState.showSnackbar(text)
            viewModel.consumeMessage()
        }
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

    Scaffold(
        modifier = modifier,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            if (state.currentPath.isNotBlank() && !state.isSelectionMode) {
                FloatingActionButton(onClick = { uploadLauncher.launch(arrayOf("*/*")) }) {
                    Icon(Icons.Outlined.UploadFile, contentDescription = "上传文件")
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
                    onToggleSearch = { showSearchBar = !showSearchBar },
                    onToggleViewMode = viewModel::toggleViewMode,
                    onNewFolder = { showNewFolderDialog = true },
                    onEnterMultiSelect = viewModel::enterSelectionMode
                )
            }

            if (showSearchBar && state.currentPath.isNotBlank() && !state.isSelectionMode) {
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
                        placeholder = { Text(bi("在当前目录搜索...", "Search in current folder...")) }
                    )
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = { viewModel.search(searchInput) }) {
                        Text(bi("搜索", "Search"))
                    }
                }
            }

            BreadcrumbBar(
                path = state.currentPath,
                onJumpTo = viewModel::loadPath
            )
            HorizontalDivider()

            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    state.isLoading -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                    state.items.isEmpty() -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(bi("目录为空", "Folder is empty"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    state.isGridView -> {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(3),
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(8.dp),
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
                                    onLongClick = { if (canSelect) viewModel.toggleSelection(item.path) }
                                )
                            }
                        }
                    }
                    else -> {
                        LazyColumn(Modifier.fillMaxSize()) {
                            items(state.items, key = { it.path }) { item ->
                                val canSelect = item.path.count { it == '/' } > 1
                                FileRow(
                                    item = item,
                                    thumbnailModel = viewModel.thumbnailModel(item, "small", baseUrl),
                                    imageLoader = imageLoader,
                                    isSelectionMode = state.isSelectionMode,
                                    isSelected = item.path in state.selectedPaths,
                                    canModify = canSelect,
                                    onClick = { handleItemTap(item) },
                                    onLongClick = {
                                        if (canSelect) viewModel.toggleSelection(item.path)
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
                                    onMove = { viewModel.selectSingleAndOpenPicker(item.path, PickerMode.MOVE) },
                                    onCopy = { viewModel.selectSingleAndOpenPicker(item.path, PickerMode.COPY) },
                                    onRename = { renameTarget = item },
                                    onDelete = { deleteTarget = item }
                                )
                                HorizontalDivider(thickness = 0.5.dp)
                            }
                        }
                    }
                }
            }

            if (state.isSelectionMode) {
                BatchActionBar(
                    onDownload = { viewModel.downloadSelected(baseUrl) },
                    onMove = { viewModel.openFolderPicker(PickerMode.MOVE) },
                    onCopy = { viewModel.openFolderPicker(PickerMode.COPY) },
                    onDelete = { showBatchDeleteConfirm = true }
                )
            }
        }
    }

    if (showNewFolderDialog) {
        TextInputDialog(
            title = "新建文件夹",
            initialValue = "",
            onDismiss = { showNewFolderDialog = false },
            onConfirm = { name ->
                showNewFolderDialog = false
                viewModel.createFolder(name)
            }
        )
    }

    renameTarget?.let { target ->
        TextInputDialog(
            title = "重命名",
            initialValue = target.name,
            onDismiss = { renameTarget = null },
            onConfirm = { newName ->
                renameTarget = null
                viewModel.renameItem(target, newName)
            }
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("确认删除") },
            text = { Text("确定要删除「${target.name}」吗？此操作不可撤销。") },
            confirmButton = {
                TextButton(onClick = {
                    deleteTarget = null
                    viewModel.deleteItem(target)
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("取消") }
            }
        )
    }

    if (showBatchDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showBatchDeleteConfirm = false },
            title = { Text("批量删除") },
            text = { Text("确定要删除已选中的 ${state.selectedPaths.size} 项吗？此操作不可撤销。") },
            confirmButton = {
                TextButton(onClick = {
                    showBatchDeleteConfirm = false
                    viewModel.deleteSelected()
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showBatchDeleteConfirm = false }) { Text("取消") }
            }
        )
    }

    state.pendingUploadConflict?.let { conflict ->
        AlertDialog(
            onDismissRequest = viewModel::dismissUploadConflict,
            title = { Text("存在同名文件") },
            text = { Text("目标目录已有「${conflict.fileName}」，请选择处理方式：") },
            confirmButton = {
                TextButton(onClick = { viewModel.resolveUploadConflict(context, overwrite = false) }) {
                    Text("自动改名保留")
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = viewModel::dismissUploadConflict) {
                        Text("取消")
                    }
                    TextButton(onClick = { viewModel.resolveUploadConflict(context, overwrite = true) }) {
                        Text("覆盖原文件", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        )
    }

    state.pendingCopyMoveConflict?.let { conflict ->
        val sample = conflict.conflictingNames.take(3).joinToString("、")
        val more = if (conflict.conflictingNames.size > 3) " 等 ${conflict.conflictingNames.size} 项" else ""
        AlertDialog(
            onDismissRequest = viewModel::dismissCopyMoveConflict,
            title = { Text("目标目录存在同名文件") },
            text = { Text("目标文件夹已包含「$sample$more」，是否覆盖？") },
            confirmButton = {
                TextButton(onClick = { viewModel.resolveCopyMoveConflict(overwrite = false) }) {
                    Text("跳过同名项")
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = viewModel::dismissCopyMoveConflict) {
                        Text("取消")
                    }
                    TextButton(onClick = { viewModel.resolveCopyMoveConflict(overwrite = true) }) {
                        Text("覆盖同名项", color = MaterialTheme.colorScheme.error)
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
                deleteTarget = item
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
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回上一级")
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
        if (canModify) {
            IconButton(onClick = onToggleViewMode) {
                Icon(
                    if (isGridView) Icons.AutoMirrored.Outlined.ViewList else Icons.Outlined.GridView,
                    contentDescription = "切换列表/缩略图视图"
                )
            }
            if (hasSelectableItems) {
                IconButton(onClick = onEnterMultiSelect) {
                    Icon(Icons.Outlined.Checklist, contentDescription = "多选")
                }
            }
            IconButton(onClick = onToggleSearch) {
                Icon(Icons.Outlined.Search, contentDescription = "搜索")
            }
            IconButton(onClick = onNewFolder) {
                Icon(Icons.Outlined.CreateNewFolder, contentDescription = "新建文件夹")
            }
        }
        IconButton(onClick = onRefresh) {
            Icon(Icons.Outlined.Refresh, contentDescription = "刷新")
        }
    }
}

@Composable
private fun SelectionToolbar(
    selectedCount: Int,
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
                Icon(Icons.Outlined.Close, contentDescription = "取消多选")
            }
            Text(
                "已选 $selectedCount 项",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onSelectAll) {
                Icon(Icons.Outlined.SelectAll, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("全选")
            }
        }
    }
}

@Composable
private fun BatchActionBar(
    onDownload: () -> Unit,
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
                Text("移动")
            }
            OutlinedButton(onClick = onCopy, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 6.dp)) {
                Text("复制")
            }
            OutlinedButton(onClick = onDownload, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 6.dp)) {
                Text("下载")
            }
            OutlinedButton(onClick = onDelete, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 6.dp)) {
                Text("删除", color = MaterialTheme.colorScheme.error)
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
            "全部",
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
                        model = thumbnailModel,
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
                        contentDescription = "已选",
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
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileRow(
    item: NasFileItem,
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
                    model = thumbnailModel,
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
        supportingContent = if (!item.isDir) {
            { Text(DsmFormatters.formatBytes(item.sizeBytes)) }
        } else null,
        trailingContent = {
            if (!isSelectionMode && canModify) {
                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(Icons.Outlined.MoreVert, contentDescription = "更多操作")
                    }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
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
                        DropdownMenuItem(
                            text = { Text("移动到...") },
                            leadingIcon = { Icon(Icons.AutoMirrored.Outlined.DriveFileMove, null) },
                            onClick = { menuExpanded = false; onMove() }
                        )
                        DropdownMenuItem(
                            text = { Text("复制到...") },
                            leadingIcon = { Icon(Icons.Outlined.ContentCopy, null) },
                            onClick = { menuExpanded = false; onCopy() }
                        )
                        DropdownMenuItem(
                            text = { Text("重命名") },
                            leadingIcon = { Icon(Icons.Outlined.DriveFileRenameOutline, null) },
                            onClick = { menuExpanded = false; onRename() }
                        )
                        DropdownMenuItem(
                            text = { Text("删除") },
                            leadingIcon = { Icon(Icons.Outlined.Delete, null) },
                            onClick = { menuExpanded = false; onDelete() }
                        )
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
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回上级")
                        }
                    } else {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Outlined.Close, contentDescription = "关闭")
                        }
                    }
                    Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                        Text(
                            "选择目标目录（${mode.label} $selectedCount 项）",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            if (currentPath.isBlank()) "共享文件夹根目录" else currentPath,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (currentPath.isNotBlank()) {
                        IconButton(onClick = { showCreateSubfolder = true }) {
                            Icon(Icons.Outlined.CreateNewFolder, contentDescription = "在此新建文件夹")
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Outlined.Close, contentDescription = "关闭")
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
                                Text("此目录下没有子文件夹", color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                        Text("取消")
                    }
                    Button(
                        onClick = onConfirm,
                        enabled = currentPath.isNotBlank() && !isLoading,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("${mode.label}到此目录")
                    }
                }
            }
        }
    }

    if (showCreateSubfolder) {
        TextInputDialog(
            title = "在当前目录新建文件夹",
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
            TextButton(onClick = { onConfirm(text) }) { Text("确定") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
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
                        Icon(Icons.Outlined.Close, contentDescription = "关闭", tint = Color.White)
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
                            contentDescription = "下载",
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
                            "已加入「传输」队列，可到传输页查看进度",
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
                            Icon(Icons.Outlined.Close, contentDescription = "关闭")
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
                                contentDescription = "下载",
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
                            "已加入「传输」队列，可到传输页查看进度",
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
    onMove: () -> Unit,
    onCopy: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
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
                Text("下载到手机 (Downloads/SynoHub)")
            }
            if (canModify) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(onClick = onMove, modifier = Modifier.weight(1f)) {
                        Text("移动到...")
                    }
                    OutlinedButton(onClick = onCopy, modifier = Modifier.weight(1f)) {
                        Text("复制到...")
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(onClick = onRename, modifier = Modifier.weight(1f)) {
                        Text("重命名")
                    }
                    OutlinedButton(onClick = onDelete, modifier = Modifier.weight(1f)) {
                        Text("删除", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}
