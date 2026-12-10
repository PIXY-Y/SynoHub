package com.synohub.feature.files

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.ImageLoader
import coil.compose.AsyncImage
import com.synohub.core.dsm.*
import com.synohub.core.player.GlassBarActionItem
import com.synohub.core.player.GlassFloatingActionBar
import com.synohub.core.player.GlassSelectionHeader
import com.synohub.core.player.GlassShimmerBox
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*
import java.text.DateFormat
import java.util.Date

private val RECYCLE_ID_REGEX = Regex("^[0-9a-f]{32}$")

internal data class Recycled(
    val id: String,
    val name: String,
    val original: String,
    val at: Long,
    val ready: Boolean,
    val isDir: Boolean = false,
    val sizeBytes: Long = 0L
)

internal fun recycleStoredPath(id: String, name: String, centralStorage: Boolean): String? {
    if (!centralStorage || !RECYCLE_ID_REGEX.matches(id)) return null
    if (name.isBlank() || '/' in name || name == "." || name == "..") return null
    return "/SynoHub/回收站/$id/$name"
}

internal fun recycleThumbnailModel(
    repo: FileStationRepository,
    item: Recycled,
    centralStorage: Boolean,
    size: String,
    baseUrl: String
): Any? {
    if (!item.ready || item.isDir) return null
    val storedPath = recycleStoredPath(item.id, item.name, centralStorage) ?: return null
    val nasItem = NasFileItem(
        name = item.name,
        path = storedPath,
        isDir = false,
        sizeBytes = item.sizeBytes,
        modifiedEpochSec = item.at
    )
    return repo.thumbnailModel(nasItem, size, baseUrl)
}

internal fun recycleGridColumns(screenWidthDp: Int): Int = when {
    screenWidthDp >= 840 -> 4
    screenWidthDp >= 600 -> 3
    else -> 2
}

internal fun recycleFileExtensionLabel(name: String, isDir: Boolean): String? {
    if (isDir) return null
    val dot = name.lastIndexOf('.')
    if (dot <= 0 || dot == name.lastIndex) return null
    val ext = name.substring(dot + 1).uppercase()
    return ext.takeIf { it.length in 1..5 && it.all(Char::isLetterOrDigit) }
}

private fun recycleIsVideo(item: Recycled): Boolean {
    if (item.isDir) return false
    return NasFileItem(item.name, item.original, false, item.sizeBytes, item.at).category == FileCategory.VIDEO
}

private fun recycleFileIcon(name: String, isDir: Boolean = false): ImageVector {
    if (isDir) return Icons.Outlined.Folder
    return when (name.substringAfterLast('.', "").lowercase()) {
        "jpg", "jpeg", "png", "webp", "heic", "gif", "bmp", "raw", "dng" -> Icons.Outlined.Image
        "mp4", "mkv", "mov", "avi", "wmv", "ts", "webm", "flv", "m4v" -> Icons.Outlined.Movie
        "mp3", "flac", "wav", "aac", "m4a", "ogg", "opus" -> Icons.Outlined.AudioFile
        "zip", "rar", "7z", "tar", "gz", "bz2" -> Icons.Outlined.FolderZip
        "pdf", "doc", "docx", "txt", "md", "xls", "xlsx", "ppt", "pptx" -> Icons.Outlined.Description
        else -> Icons.AutoMirrored.Outlined.InsertDriveFile
    }
}

@Composable
fun RecycleScreen(
    client: DsmClient,
    origin: String,
    owner: String,
    onSwitchAccount: () -> Unit
) = RecycleScreen(
    client = client,
    origin = origin,
    owner = owner,
    imageLoader = null,
    onSwitchAccount = onSwitchAccount
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RecycleScreen(
    client: DsmClient,
    origin: String,
    owner: String,
    imageLoader: ImageLoader?,
    onSwitchAccount: () -> Unit
) = key(owner, origin) {
    val api = remember { NasDriveControl(client, owner, origin, PackageControlEndpoint.RECYCLE) }
    val recycle = remember { FileRecycleClient(client, owner, origin) }
    val repo = remember(client) { FileStationRepository(client) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val resolvedImageLoader = imageLoader ?: remember(context) { ImageLoader(context) }
    var recycleOnDelete by remember { mutableStateOf(RecyclePreference.isEnabled(context, owner)) }
    var tick by remember { mutableIntStateOf(0) }
    var install by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var centralStorage by remember { mutableStateOf(false) }
    var isGridView by rememberSaveable { mutableStateOf(true) }
    var note by remember { mutableStateOf("") }
    var rows by remember { mutableStateOf(emptyList<Recycled>()) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var days by remember { mutableIntStateOf(0) }
    var editDays by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf(false) }

    val visualStyle by AppVisualState.style.collectAsStateWithLifecycle()
    val isGlass = visualStyle == VisualStyle.GLASS
    val isNeon = visualStyle.isNeon
    val isDark = MaterialTheme.colorScheme.background.red < 0.2f
    val cardColor = if (isGlass && !isDark) Color.White else MaterialTheme.colorScheme.surfaceContainerLow
    val hairlineColor = when {
        isNeon -> Color(if (isDark) NeonTokens.FILAMENT_ORANGE else NeonTokens.LIGHT_FILAMENT_ORANGE).copy(alpha = 0.22f)
        isGlass && !isDark -> Color(0xFFE8EAEE)
        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
    }
    val cardElevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val listBottomPadding = (if (selected.isNotEmpty()) 104.dp else 28.dp) + navBottom
    val recycleHaze = remember { HazeState() }
    val gridCols = recycleGridColumns(LocalConfiguration.current.screenWidthDp)

    BackHandler(enabled = selected.isNotEmpty()) {
        if (!busy) selected = emptySet()
    }

    fun act(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                block()
                tick++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                note = e.localizedMessage.orEmpty()
            } finally {
                busy = false
            }
        }
    }

    fun applyResult(isRestore: Boolean, data: JsonElement) {
        val results = recycleRows(data)
        val failed = results.filterNot(::recycleSucceeded)
        val okCount = results.size - failed.size
        val reason = failed.firstOrNull()?.str("error").orEmpty().ifBlank { bi("未知错误", "Unknown error") }
        note = when {
            failed.isEmpty() && isRestore -> bi(
                "已恢复 $okCount 项到原目录（相册项目待群晖索引后显示）",
                "Restored $okCount items to original folders (Photos appear once NAS indexes)"
            )
            failed.isEmpty() -> bi(
                "已永久删除 $okCount 项",
                "Permanently deleted $okCount items"
            )
            okCount == 0 && isRestore -> bi(
                "恢复失败：$reason",
                "Restore failed: $reason"
            )
            okCount == 0 -> bi(
                "永久删除失败：$reason",
                "Delete failed: $reason"
            )
            isRestore -> bi(
                "已恢复 $okCount 项，失败 ${failed.size} 项：$reason",
                "Restored $okCount, failed ${failed.size}: $reason"
            )
            else -> bi(
                "已删除 $okCount 项，失败 ${failed.size} 项：$reason",
                "Deleted $okCount, failed ${failed.size}: $reason"
            )
        }
        selected = failed.mapNotNull { it["id"]?.jsonPrimitive?.contentOrNull }.toSet()
    }

    LaunchedEffect(tick) {
        try {
            val manager = client.packageInstallAdmin() == true
            install = manager && client.cloudPackageStatus(NasInstallPackage.RECYCLE).let {
                it.status != "running" || canUpgradeBundled(it.version, NasInstallPackage.RECYCLE.version)
            }
            if (!install) {
                val result = api.call("list").jsonObject
                centralStorage = result["central_storage"]?.jsonPrimitive?.booleanOrNull == true
                days = result.getValue("retention_days").jsonPrimitive.int
                rows = result.getValue("items").jsonArray.map { v ->
                    val r = v.jsonObject
                    Recycled(
                        id = r.str("id"),
                        name = r.str("name"),
                        original = r.str("path"),
                        at = r.longVal("deleted_at"),
                        ready = r.str("status") == "stored",
                        isDir = r.boolVal("is_dir"),
                        sizeBytes = r.longVal("size")
                    )
                }.sortedByDescending { it.at }
                selected = selected.intersect(rows.map(Recycled::id).toSet())
                loaded = true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            loaded = false
            note = e.localizedMessage.orEmpty()
        }
    }

    Box(Modifier.fillMaxSize()) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .haze(state = recycleHaze)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (selected.isNotEmpty() && loaded) {
            GlassSelectionHeader(
                selectedCount = selected.size,
                closeDescription = bi("退出多选", "Exit selection"),
                onClose = { if (!busy) selected = emptySet() }
            ) {
                val allSelected = rows.isNotEmpty() && selected.size == rows.size
                TextButton(
                    onClick = {
                        selected = if (allSelected) emptySet() else rows.map(Recycled::id).toSet()
                    },
                    enabled = !busy
                ) {
                    Icon(Icons.Outlined.SelectAll, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (allSelected) bi("取消全选", "Clear all") else bi("全选", "Select all"), maxLines = 1, softWrap = false)
                }
            }
        } else {
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    bi("回收站", "Recycle bin"),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (loaded && rows.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Text(
                            bi("${rows.size} 项", "${rows.size} items"),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                    Surface(
                        onClick = { isGridView = !isGridView },
                        enabled = !busy,
                        shape = CircleShape,
                        color = cardColor,
                        border = BorderStroke(1.dp, hairlineColor),
                        modifier = Modifier.size(36.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (isGridView) Icons.AutoMirrored.Outlined.ViewList else Icons.Outlined.GridView,
                                contentDescription = bi("切换缩略图/列表视图", "Switch between thumbnail and list view"),
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
                Surface(
                    onClick = { tick++ },
                    enabled = !busy,
                    shape = CircleShape,
                    color = cardColor,
                    border = BorderStroke(1.dp, hairlineColor),
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (busy) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(
                                Icons.Outlined.Refresh,
                                contentDescription = bi("刷新", "Refresh"),
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }

        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = cardColor),
            border = BorderStroke(1.dp, hairlineColor),
            elevation = cardElevation,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(
                            value = recycleOnDelete,
                            role = Role.Switch,
                            onValueChange = {
                                RecyclePreference.setEnabled(context, owner, it)
                                recycleOnDelete = it
                            }
                        )
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.size(38.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Outlined.DeleteSweep,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f).padding(end = 10.dp)) {
                        Text(
                            bi("文件和相册使用 SynoHub 回收站", "Use the SynoHub recycle bin in Files and Photos"),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            if (recycleOnDelete) {
                                bi("在文件和相册删除时先移入此处，可随时恢复原目录", "Deleted files, photos, and videos move here to restore to their original folders")
                            } else {
                                bi("关闭后删除将直接询问永久删除，不经过 SynoHub 回收站", "Off: deleting asks for permanent removal without using the SynoHub recycle bin")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = recycleOnDelete, onCheckedChange = null)
                }

                if (loaded) {
                    HorizontalDivider(
                        color = hairlineColor.copy(alpha = 0.7f),
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                    Surface(
                        onClick = { editDays = days.toString() },
                        enabled = !busy,
                        color = Color.Transparent
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Outlined.Schedule,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(19.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                bi("自动清理期限", "Automatic cleanup"),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                if (days == 0) bi("关闭（永久保留）", "Off") else bi("保留 $days 天", "Keep $days days"),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.width(4.dp))
                            Icon(
                                Icons.Outlined.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }

        if (note.isNotBlank()) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(0.8.dp, hairlineColor),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Outlined.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { note = "" }, modifier = Modifier.size(28.dp)) {
                        Icon(
                            Icons.Outlined.Close,
                            contentDescription = bi("关闭提示", "Dismiss"),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }

        if (install) {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = cardColor),
                border = BorderStroke(1.dp, hairlineColor),
                elevation = cardElevation,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    NasPackageInstall(client, origin, NasInstallPackage.RECYCLE, onSwitchAccount) { tick++ }
                    Text(
                        bi(
                            "安装后可将文件移入回收站，原文件不会在安装前被删除。",
                            "Install to move files to the recycle bin. Nothing is deleted before installation."
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else if (!loaded && note.isNotBlank()) {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = cardColor),
                border = BorderStroke(1.dp, hairlineColor),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        bi("未能加载回收站列表", "Unable to load recycle bin"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    FilledTonalButton(onClick = { install = true }) {
                        Text(bi("查看回收站套件", "Check package"), maxLines = 1, softWrap = false)
                    }
                }
            }
        } else if (!loaded) {
            if (isGridView) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(gridCols),
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(gridCols * 2) {
                        GlassShimmerBox(
                            modifier = Modifier.fillMaxWidth().aspectRatio(0.86f),
                            shape = RoundedCornerShape(16.dp)
                        )
                    }
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    repeat(4) {
                        GlassShimmerBox(
                            modifier = Modifier.fillMaxWidth().height(72.dp),
                            shape = RoundedCornerShape(18.dp)
                        )
                    }
                }
            }
        } else {
            if (rows.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(bottom = listBottomPadding),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(64.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Outlined.DeleteOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(30.dp)
                                )
                            }
                        }
                        Text(
                            bi("回收站为空", "Recycle bin is empty"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            bi("从文件或相册移入回收站的项目可恢复到原目录", "Items moved here from Files or Photos can be restored to their original folders"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                AnimatedContent(
                    targetState = isGridView,
                    transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                    label = "recycleViewMode",
                    modifier = Modifier.fillMaxWidth().weight(1f)
                ) { showGrid ->
                    if (showGrid) {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(gridCols),
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(top = 2.dp, bottom = listBottomPadding),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            gridItems(rows, key = { it.id }) { r ->
                                val isSelected = r.id in selected
                                fun toggle() {
                                    selected = if (isSelected) selected - r.id else selected + r.id
                                }
                                val thumbModel = remember(r.id, r.name, r.at, r.sizeBytes, r.ready, r.isDir, centralStorage, origin) {
                                    recycleThumbnailModel(repo, r, centralStorage, "medium", origin)
                                }
                                RecycleGridCard(
                                    item = r,
                                    thumbnailModel = thumbModel,
                                    imageLoader = resolvedImageLoader,
                                    isSelected = isSelected,
                                    selectionActive = selected.isNotEmpty(),
                                    busy = busy,
                                    cardColor = cardColor,
                                    hairlineColor = hairlineColor,
                                    onToggleSelect = ::toggle,
                                    onRestoreSingle = { act { applyResult(true, recycle.restore(listOf(r.id))) } }
                                )
                            }
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(top = 2.dp, bottom = listBottomPadding),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(rows, key = { it.id }) { r ->
                                val isSelected = r.id in selected
                                fun toggle() {
                                    selected = if (isSelected) selected - r.id else selected + r.id
                                }
                                val thumbModel = remember(r.id, r.name, r.at, r.sizeBytes, r.ready, r.isDir, centralStorage, origin) {
                                    recycleThumbnailModel(repo, r, centralStorage, "small", origin)
                                }
                                RecycleListRow(
                                    item = r,
                                    thumbnailModel = thumbModel,
                                    imageLoader = resolvedImageLoader,
                                    isSelected = isSelected,
                                    selectionActive = selected.isNotEmpty(),
                                    busy = busy,
                                    cardColor = cardColor,
                                    hairlineColor = hairlineColor,
                                    onToggleSelect = ::toggle,
                                    onRestoreSingle = { act { applyResult(true, recycle.restore(listOf(r.id))) } }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    GlassFloatingActionBar(
        visible = selected.isNotEmpty() && loaded && rows.isNotEmpty(),
        hazeState = recycleHaze,
        maxWidth = 360.dp,
        modifier = Modifier.align(Alignment.BottomCenter)
    ) {
        GlassBarActionItem(
            icon = Icons.Outlined.Restore,
            label = bi("恢复原目录", "Restore"),
            enabled = !busy,
            tint = MaterialTheme.colorScheme.primary,
            onClick = {
                act { applyResult(true, recycle.restore(selected.toList())) }
            },
            modifier = Modifier.weight(1f)
        )
        GlassBarActionItem(
            icon = Icons.Outlined.DeleteForever,
            label = bi("永久删除", "Delete forever"),
            enabled = !busy,
            tint = MaterialTheme.colorScheme.error,
            onClick = { confirm = true },
            modifier = Modifier.weight(1f)
        )
    }
    }

    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            shape = RoundedCornerShape(22.dp),
            title = { Text(bi("永久删除所选 ${selected.size} 项？", "Permanently delete ${selected.size} items?")) },
            text = { Text(bi("删除后不能从回收站恢复。", "These items will no longer be recoverable from the recycle bin.")) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    act { applyResult(false, api.call("purge", recycleBody("ids", selected.toList()))) }
                }) {
                    Text(bi("永久删除", "Delete forever"), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirm = false }) { Text(bi("取消", "Cancel")) }
            }
        )
    }

    editDays?.let { value ->
        AlertDialog(
            onDismissRequest = { editDays = null },
            shape = RoundedCornerShape(22.dp),
            title = { Text(bi("回收站保留天数", "Recycle bin retention")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = value,
                        onValueChange = { editDays = it },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        bi("0 表示不自动清理。超过新期限的回收项将被永久删除。", "Use 0 to disable cleanup. Items older than the new limit will be permanently deleted."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = value.toIntOrNull()?.let { it in 0..3650 } == true,
                    onClick = {
                        val n = value.toInt()
                        editDays = null
                        act {
                            api.call("retention", buildJsonObject { put("days", n) })
                            note = if (n == 0) bi("已设为永久保留", "Retention set to keep forever")
                                   else bi("已设为自动清理：$n 天", "Retention updated: $n days")
                        }
                    }
                ) { Text(bi("保存", "Save")) }
            },
            dismissButton = {
                TextButton(onClick = { editDays = null }) { Text(bi("取消", "Cancel")) }
            }
        )
    }
}

@Composable
private fun RecycleThumbnailVisual(
    item: Recycled,
    thumbnailModel: Any?,
    imageLoader: ImageLoader,
    showExtensionBadge: Boolean,
    modifier: Modifier = Modifier
) {
    var thumbLoaded by remember(thumbnailModel) { mutableStateOf(false) }
    val isVideo = remember(item.name, item.isDir) { recycleIsVideo(item) }
    val extLabel = remember(item.name, item.isDir) {
        if (showExtensionBadge) recycleFileExtensionLabel(item.name, item.isDir) else null
    }
    val iconSize = if (showExtensionBadge) 36.dp else 22.dp

    Box(
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.72f)),
        contentAlignment = Alignment.Center
    ) {
        if (thumbnailModel != null) {
            AsyncImage(
                model = thumbnailModel,
                imageLoader = imageLoader,
                contentDescription = item.name,
                contentScale = ContentScale.Crop,
                onSuccess = { thumbLoaded = true },
                onError = { thumbLoaded = false },
                modifier = Modifier.fillMaxSize()
            )
        }
        if (!thumbLoaded || thumbnailModel == null) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = recycleFileIcon(item.name, item.isDir),
                    contentDescription = if (thumbnailModel == null) item.name else null,
                    tint = if (item.isDir) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(iconSize)
                )
                if (extLabel != null) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)
                    ) {
                        Text(
                            text = extLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        }
        if (isVideo && thumbLoaded) {
            Surface(
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.56f),
                modifier = Modifier.size(if (showExtensionBadge) 32.dp else 20.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Outlined.PlayCircle,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(if (showExtensionBadge) 20.dp else 14.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecycleGridCard(
    item: Recycled,
    thumbnailModel: Any?,
    imageLoader: ImageLoader,
    isSelected: Boolean,
    selectionActive: Boolean,
    busy: Boolean,
    cardColor: Color,
    hairlineColor: Color,
    onToggleSelect: () -> Unit,
    onRestoreSingle: () -> Unit
) {
    val cardScale by animateFloatAsState(
        targetValue = if (isSelected) 0.97f else 1f,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMedium),
        label = "recycleTileScale"
    )
    val containerColor by animateColorAsState(
        targetValue = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f) else cardColor,
        animationSpec = tween(160),
        label = "recycleTileColor"
    )
    val borderColor by animateColorAsState(
        targetValue = if (isSelected) MaterialTheme.colorScheme.primary else hairlineColor,
        animationSpec = tween(160),
        label = "recycleTileBorder"
    )
    val metaLine = remember(item.sizeBytes, item.at, item.isDir) {
        buildList {
            if (!item.isDir && item.sizeBytes > 0L) add(DsmFormatters.formatBytes(item.sizeBytes))
            if (item.at > 0L) add(DateFormat.getDateInstance(DateFormat.SHORT).format(Date(item.at * 1000L)))
        }.joinToString(" · ")
    }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        border = BorderStroke(width = if (isSelected) 1.5.dp else 1.dp, color = borderColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { scaleX = cardScale; scaleY = cardScale }
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(
                enabled = !busy,
                onLongClick = onToggleSelect,
                onClick = onToggleSelect
            )
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
            ) {
                RecycleThumbnailVisual(
                    item = item,
                    thumbnailModel = thumbnailModel,
                    imageLoader = imageLoader,
                    showExtensionBadge = true,
                    modifier = Modifier.fillMaxSize()
                )
                if (!item.ready) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = Color.Black.copy(alpha = 0.58f),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp)
                    ) {
                        Text(
                            text = bi("待核对", "Pending"),
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                }
                if (selectionActive) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                            .size(26.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (isSelected) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                                contentDescription = null,
                                tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                } else {
                    Surface(
                        onClick = onRestoreSingle,
                        enabled = !busy,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.86f),
                        border = BorderStroke(0.8.dp, hairlineColor),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                            .size(30.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Outlined.Restore,
                                contentDescription = bi("恢复到原目录", "Restore to original"),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = item.original,
                    style = MaterialTheme.typography.labelSmall,
                    lineHeight = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (metaLine.isNotEmpty()) {
                    Text(
                        text = metaLine,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecycleListRow(
    item: Recycled,
    thumbnailModel: Any?,
    imageLoader: ImageLoader,
    isSelected: Boolean,
    selectionActive: Boolean,
    busy: Boolean,
    cardColor: Color,
    hairlineColor: Color,
    onToggleSelect: () -> Unit,
    onRestoreSingle: () -> Unit
) {
    val metaLine = remember(item.sizeBytes, item.at, item.isDir) {
        buildList {
            if (!item.isDir && item.sizeBytes > 0L) add(DsmFormatters.formatBytes(item.sizeBytes))
            if (item.at > 0L) add(DateFormat.getDateTimeInstance().format(Date(item.at * 1000L)))
        }.joinToString(" · ")
    }

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
            } else {
                cardColor
            }
        ),
        border = BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = if (isSelected) MaterialTheme.colorScheme.primary else hairlineColor
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .combinedClickable(
                enabled = !busy,
                onLongClick = onToggleSelect,
                onClick = onToggleSelect
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (selectionActive) {
                Icon(
                    imageVector = if (isSelected) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                    contentDescription = null,
                    tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp)
                )
            } else {
                RecycleThumbnailVisual(
                    item = item,
                    thumbnailModel = thumbnailModel,
                    imageLoader = imageLoader,
                    showExtensionBadge = false,
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(12.dp))
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    item.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    bi("原位置：", "Original: ") + item.original,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (metaLine.isNotEmpty()) {
                    Text(
                        metaLine,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (!item.ready) {
                    Text(bi("等待群晖核对", "Waiting for NAS verification"), style = MaterialTheme.typography.labelSmall)
                }
            }
            if (!selectionActive) {
                IconButton(enabled = !busy, onClick = onRestoreSingle) {
                    Icon(
                        Icons.Outlined.Restore,
                        contentDescription = bi("恢复到原目录", "Restore to original"),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}
