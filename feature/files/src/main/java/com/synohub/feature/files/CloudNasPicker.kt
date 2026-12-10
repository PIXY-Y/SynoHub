package com.synohub.feature.files

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.synohub.core.dsm.AppVisualState
import com.synohub.core.dsm.VisualStyle
import com.synohub.core.dsm.bi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CloudNasPicker(
    repo: FileStationRepository,
    foldersOnly: Boolean,
    initial: String,
    onPick: (String, NasFileItem?) -> Unit,
    onClose: () -> Unit,
    allowedRoots: List<String>? = null,
    writableFolders: Boolean = false,
    allowCreate: Boolean = false,
    titleText: String? = null,
    pickText: String? = null,
    onPickMany: ((List<String>) -> Unit)? = null,
    boundaryRoot: String? = null,
    folderShortcut: String? = null,
    defaultFolder: String? = null,
    onUseDefault: (() -> Unit)? = null
) {
    var path by rememberSaveable { mutableStateOf(initial) }
    var selection by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    fun toggle(p: String) { selection = ArrayList(if (p in selection) selection - p else selection + p) }
    var rows by remember(path, repo) { mutableStateOf<List<NasFileItem>?>(null) }
    var err by remember { mutableStateOf("") }
    val knownReadOnly = remember { mutableStateMapOf<String, Boolean>() }
    var creating by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var createError by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val visualStyle by AppVisualState.style.collectAsStateWithLifecycle()
    val isDark = MaterialTheme.colorScheme.background.red < 0.2f
    val isLightGlass = visualStyle == VisualStyle.GLASS && !isDark
    val hairline = if (isLightGlass) Color(0xFFE5E7EB) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    val cardSurface = if (isLightGlass) Color(0xFFF7F8FA) else MaterialTheme.colorScheme.surfaceContainerLow

    LaunchedEffect(path, repo) {
        rows = null; err = ""
        try {
            val entries = if (path.isNotEmpty()) repo.listFolder(path, writableFolders)
            else if (allowedRoots == null) repo.listShares(writableFolders)
            else allowedRoots.distinct().map { NasFileItem(it, it, true, 0, 0) }
            if (writableFolders) entries.forEach { knownReadOnly[it.path] = it.canWrite == false }
            rows = if (boundaryRoot == null) entries else entries.filter { withinNasPickerRoot(it.path, boundaryRoot) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            err = e.localizedMessage ?: "Error"
        }
    }
    val canPickHere = path.isNotEmpty() && rows != null && knownReadOnly[path] != true
    val showDefaultCard = path == boundaryRoot && defaultFolder != null && onUseDefault != null && withinNasPickerRoot(defaultFolder, path)

    AlertDialog(
        onDismissRequest = onClose,
        shape = RoundedCornerShape(24.dp),
        containerColor = if (isLightGlass) Color.White else MaterialTheme.colorScheme.surface,
        title = {
            Text(
                titleText ?: if (foldersOnly) bi("NAS 目标目录", "NAS destination folder") else bi("NAS 源文件", "NAS source file"),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(
                modifier = Modifier.animateContentSize(
                    animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AnimatedVisibility(visible = showDefaultCard) {
                    if (defaultFolder != null && onUseDefault != null) {
                        val defaultName = defaultFolder.substringAfterLast('/')
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (isDark) 0.42f else 0.55f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .clickable(enabled = knownReadOnly[defaultFolder] != true, onClick = onUseDefault)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        Icons.Outlined.AutoAwesome,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                    ) {
                                        Text(
                                            bi("使用默认位置", "Use default location"),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                        )
                                    }
                                    Text(
                                        bi("默认：$defaultName（按年/月整理）", "Default: $defaultName (group by year/month)"),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        bi("按群晖原版存到 $defaultName/年/月，不往根目录散放", "Saves into $defaultName/Year/Month like Synology Photos"),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Icon(
                                    Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }

                if (showDefaultCard) {
                    Text(
                        bi("或选择指定文件夹上传到这里", "Or pick a folder to upload here"),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = cardSurface,
                    border = BorderStroke(1.dp, hairline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Outlined.FolderOpen,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            path.ifEmpty { "/" },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                val hasUp = path.isNotEmpty() && path != boundaryRoot
                val hasShortcut = path == boundaryRoot && folderShortcut != null && folderShortcut != path && withinNasPickerRoot(folderShortcut, path)
                val hasCreate = allowCreate && path.isNotEmpty() && rows != null && knownReadOnly[path] != true
                AnimatedVisibility(visible = hasUp || hasShortcut || hasCreate) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (hasUp) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = cardSurface,
                                border = BorderStroke(1.dp, hairline),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable {
                                        path = if (allowedRoots?.contains(path) == true) "" else path.substringBeforeLast('/', "")
                                    }
                            ) {
                                Text(
                                    bi("↑ 上一级", "↑ Parent folder"),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                        if (hasShortcut && folderShortcut != null) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = cardSurface,
                                border = BorderStroke(1.dp, hairline),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable { path = folderShortcut }
                            ) {
                                Text(
                                    bi("前往当前浏览的文件夹", "Go to the folder you were browsing"),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                        if (hasCreate) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable { name = ""; createError = ""; creating = true }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        Icons.Outlined.CreateNewFolder,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        bi("新建文件夹", "New folder"),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }
                }

                when {
                    err.isNotEmpty() -> Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            err,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                    rows == null -> LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(999.dp))
                    )
                    else -> {
                        val displayRows = rows.orEmpty().filter { it.isDir || !foldersOnly }
                        Crossfade(
                            targetState = displayRows,
                            animationSpec = tween(160),
                            label = "pickerRows"
                        ) { itemsList ->
                            if (itemsList.isEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 20.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        bi("此目录下没有子文件夹", "No subfolders here"),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            } else {
                                LazyColumn(
                                    modifier = Modifier.heightIn(max = 300.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    contentPadding = PaddingValues(vertical = 2.dp)
                                ) {
                                    items(itemsList, key = { it.path }) { file ->
                                        val isReadOnly = writableFolders && file.canWrite == false
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(12.dp))
                                                .clickable {
                                                    if (file.isDir) path = file.path
                                                    else if (onPickMany != null) toggle(file.path)
                                                    else onPick(path, file)
                                                }
                                                .padding(horizontal = 8.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(32.dp)
                                                    .clip(CircleShape)
                                                    .background(
                                                        if (file.isDir) MaterialTheme.colorScheme.primary.copy(alpha = 0.1f)
                                                        else MaterialTheme.colorScheme.surfaceContainerHigh
                                                    ),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    if (file.isDir) Icons.Outlined.Folder else Icons.Outlined.Description,
                                                    contentDescription = null,
                                                    tint = if (file.isDir) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                            Spacer(Modifier.width(10.dp))
                                            Text(
                                                file.name + if (isReadOnly) bi("（只读）", " (read-only)") else "",
                                                style = MaterialTheme.typography.bodyMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            if (onPickMany != null && !file.isDir && path.isNotEmpty()) {
                                                DriveCheck(file.name, file.path in selection) { toggle(file.path) }
                                            } else if (file.isDir) {
                                                Icon(
                                                    Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.size(18.dp)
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
        },
        confirmButton = {
            if (onPickMany != null) {
                Button(
                    enabled = selection.isNotEmpty(),
                    shape = RoundedCornerShape(999.dp),
                    onClick = {
                        try { onPickMany(selection) }
                        catch (e: IllegalArgumentException) { err = e.localizedMessage.orEmpty() }
                    }
                ) { Text(bi("下一步（${selection.size}）", "Next (${selection.size})")) }
            } else if (foldersOnly) {
                Button(
                    onClick = { onPick(path, null) },
                    enabled = canPickHere,
                    shape = RoundedCornerShape(999.dp)
                ) { Text(pickText ?: bi("选此目录", "Use folder")) }
            }
        },
        dismissButton = { TextButton(onClose) { Text(bi("取消", "Cancel")) } }
    )

    if (creating) {
        AlertDialog(
            onDismissRequest = { if (!saving) creating = false },
            shape = RoundedCornerShape(22.dp),
            containerColor = if (isLightGlass) Color.White else MaterialTheme.colorScheme.surface,
            title = { Text(bi("新建文件夹", "New folder"), fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        label = { Text(bi("文件夹名称", "Folder name")) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (createError.isNotEmpty()) {
                        Text(createError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !saving && name.isNotBlank() && name.trim() !in setOf(".", "..") &&
                        name.none { it == '/' || it == '\\' || it.isISOControl() },
                    shape = RoundedCornerShape(999.dp),
                    onClick = {
                        val parent = path
                        val child = name.trim()
                        saving = true
                        scope.launch {
                            try {
                                repo.createFolder(parent, child)
                                path = "$parent/$child"
                                creating = false
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                createError = e.localizedMessage ?: bi("创建失败", "Creation failed")
                            } finally {
                                saving = false
                            }
                        }
                    }
                ) { Text(bi("创建", "Create")) }
            },
            dismissButton = {
                TextButton(enabled = !saving, onClick = { creating = false }) { Text(bi("取消", "Cancel")) }
            }
        )
    }
}

internal fun withinNasPickerRoot(path: String, root: String): Boolean =
    path == root || (path.startsWith("$root/") && path.removePrefix("$root/").split('/').all {
        it.isNotEmpty() && it != "." && it != ".." && it.none { c -> c == '\\' || c.isISOControl() }
    })
