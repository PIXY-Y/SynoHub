package com.synohub.feature.files

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.synohub.core.dsm.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*
import java.text.DateFormat
import java.util.Date

private fun recycleBody(key: String, values: List<String>) = buildJsonObject {
    put(key, JsonArray(values.map(::JsonPrimitive)))
}

internal fun remainingRecyclePaths(paths: List<String>, results: List<JsonObject>): List<String> {
    val moved = results.filter { it["ok"]?.jsonPrimitive?.booleanOrNull == true }.map { it.str("path") }.toSet()
    return paths.filterNot(moved::contains)
}

private data class Recycled(val id: String, val name: String, val original: String, val at: Long)

private fun recycleFileIcon(name: String): ImageVector = when (name.substringAfterLast('.', "").lowercase()) {
    "jpg", "jpeg", "png", "webp", "heic", "gif", "raw", "dng" -> Icons.Outlined.Image
    "mp4", "mkv", "mov", "avi", "wmv", "ts" -> Icons.Outlined.Movie
    "mp3", "flac", "wav", "aac", "m4a", "ogg" -> Icons.Outlined.AudioFile
    "zip", "rar", "7z", "tar", "gz", "bz2" -> Icons.Outlined.FolderZip
    "pdf", "doc", "docx", "txt", "md", "xls", "xlsx", "ppt", "pptx" -> Icons.Outlined.Description
    else -> Icons.Outlined.InsertDriveFile
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RecycleScreen(client: DsmClient, origin: String, owner: String, onSwitchAccount: () -> Unit) = key(owner, origin) {
    val api = remember { NasDriveControl(client, owner, origin, PackageControlEndpoint.RECYCLE) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var recycleOnDelete by remember { mutableStateOf(RecyclePreference.isEnabled(context, owner)) }
    var tick by remember { mutableIntStateOf(0) }
    var install by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var rows by remember { mutableStateOf(emptyList<Recycled>()) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var days by remember { mutableIntStateOf(0) }
    var editDays by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf(false) }

    val visualStyle by AppVisualState.style.collectAsStateWithLifecycle()
    val isGlass = visualStyle == VisualStyle.GLASS
    val isDark = MaterialTheme.colorScheme.background.red < 0.2f
    val cardColor = MaterialTheme.colorScheme.surfaceContainerLow
    val hairlineColor = if (isGlass && !isDark) Color(0xFFE8EAEE) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
    val cardElevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val listBottomPadding = (if (isGlass) 112.dp else 24.dp) + navBottom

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

    suspend fun restore(ids: List<String>): JsonElement {
        val data = api.call("restore", recycleBody("ids", ids))
        val paths = data.jsonObject.getValue("items").jsonArray.map { it.jsonObject }
            .filter { it["ok"]?.jsonPrimitive?.booleanOrNull == true }.map { it.str("path") }.toSet()
        client.notifyLibraryFilesChanged(owner, paths, restored = true)
        return data
    }
    fun applyResult(data: JsonElement) {
        val results = data.jsonObject.getValue("items").jsonArray.map { it.jsonObject }
        val failed = results.filter { it["ok"]?.jsonPrimitive?.booleanOrNull != true }
        note = if (failed.isEmpty()) {
            bi("已处理 ${results.size} 项", "Processed ${results.size} items")
        } else {
            bi(
                "成功 ${results.size - failed.size} 项；${failed.first().str("error")}",
                "Succeeded: ${results.size - failed.size}; ${failed.first().str("error")}"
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
                days = result.getValue("retention_days").jsonPrimitive.int
                rows = result.getValue("items").jsonArray.map { v ->
                    val r = v.jsonObject
                    Recycled(r.str("id"), r.str("name"), r.str("path"), r.longVal("deleted_at"))
                }.sortedByDescending { it.at }
                selected = selected.intersect(rows.map { it.id }.toSet())
                loaded = true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            loaded = false
            note = e.localizedMessage.orEmpty()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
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
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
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
                            bi("文件页使用 SynoHub 回收站", "Use SynoHub’s recycle bin in Files"),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            if (recycleOnDelete) {
                                bi("删除文件时先移入此处，可随时恢复", "Deleted files move here for quick restore")
                            } else {
                                bi("删除文件时直接询问永久删除", "Ask before permanently deleting files")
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
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        bi("未能加载回收站列表", "Unable to load recycle bin"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FilledTonalButton(onClick = { install = true }) {
                        Text(bi("查看回收站套件", "Check recycle package"))
                    }
                }
            }
        } else if (!loaded) {
            Box(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.5.dp)
                    Text(
                        bi("正在加载回收站…", "Loading recycle bin…"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            if (selected.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = cardColor,
                    border = BorderStroke(1.dp, hairlineColor),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            bi("已选 ${selected.size} 项", "${selected.size} selected"),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = {
                                selected = if (selected.size == rows.size) emptySet() else rows.map { it.id }.toSet()
                            },
                            enabled = !busy,
                            contentPadding = PaddingValues(horizontal = 8.dp)
                        ) {
                            Text(if (selected.size == rows.size) bi("取消全选", "None") else bi("全选", "Select all"))
                        }
                        Button(
                            onClick = {
                                act { applyResult(restore(selected.toList())) }
                            },
                            enabled = !busy,
                            shape = RoundedCornerShape(999.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                        ) {
                            Text(bi("恢复", "Restore"))
                        }
                        TextButton(
                            onClick = { confirm = true },
                            enabled = !busy,
                            contentPadding = PaddingValues(horizontal = 8.dp)
                        ) {
                            Text(bi("永久删除", "Delete forever"), color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }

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
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            bi("在文件页删除的文件会暂存在这里，支持一键恢复到原目录", "Deleted files from Files are kept here for one-tap restore"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(top = 2.dp, bottom = listBottomPadding),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(rows, key = { it.id }) { r ->
                        val isSelected = r.id in selected
                        fun toggle() {
                            selected = if (isSelected) selected - r.id else selected + r.id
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
                            elevation = cardElevation,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .combinedClickable(
                                    enabled = !busy,
                                    onLongClick = { toggle() },
                                    onClick = { toggle() }
                                )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (selected.isNotEmpty()) {
                                    Icon(
                                        imageVector = if (isSelected) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                                        contentDescription = null,
                                        tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(24.dp)
                                    )
                                } else {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        modifier = Modifier.size(40.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = recycleFileIcon(r.name),
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        r.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        r.original,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (r.at > 0) {
                                        Text(
                                            DateFormat.getDateTimeInstance().format(Date(r.at * 1000L)),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
                                        )
                                    }
                                }
                                if (selected.isEmpty()) {
                                    IconButton(
                                        enabled = !busy,
                                        onClick = {
                                            act { applyResult(restore(listOf(r.id))) }
                                        }
                                    ) {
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
                }
            }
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
                    act { applyResult(api.call("purge", recycleBody("ids", selected.toList()))) }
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
                        act { api.call("retention", buildJsonObject { put("days", n) }) }
                    }
                ) { Text(bi("保存", "Save")) }
            },
            dismissButton = {
                TextButton(onClick = { editDays = null }) { Text(bi("取消", "Cancel")) }
            }
        )
    }
}
