package com.synohub.feature.photos

import com.synohub.core.dsm.bi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.arr
import com.synohub.core.dsm.intVal
import com.synohub.core.dsm.longVal
import com.synohub.core.dsm.obj
import com.synohub.core.dsm.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

internal enum class LibraryAction(private val zh: String, private val en: String) { CREATE("新建文件夹", "New folder"), RENAME("重命名", "Rename"), MOVE("移动", "Move"), COPY("复制", "Copy");

    val label: String get() = bi(zh, en)
}
internal data class LibraryEntry(val space: PhotoSpace, val id: Long, val name: String, val folder: Boolean)
internal data class LibraryDestination(val space: PhotoSpace, val trail: List<LibraryFolder>) {
    val current get() = trail.last()
}
internal fun validLibraryName(value: String): Boolean = value.isNotBlank() && value != "." && value != ".." &&
    value.none { it == '/' || it == '\\' || it.code < 32 }

internal suspend fun PhotosRepository.nameLibraryEntry(action: LibraryAction, target: LibraryEntry, newName: String) {
    require(validLibraryName(newName)) { bi("请输入有效的单个名称", "Enter one valid name") }
    if (target.folder) {
        val (method, param) = when (action) {
            LibraryAction.CREATE -> "create" to "target_id"
            LibraryAction.RENAME -> "rename" to "id"
            else -> error(bi("不是命名操作", "Not a naming operation"))
        }
        client.post("${target.space.apiPrefix}.Browse.Folder", 1, method, mapOf(
            param to target.id.toString(), "name" to JsonPrimitive(newName).toString()
        ))
    } else {
        require(action == LibraryAction.RENAME)
        val data = client.get("${target.space.apiPrefix}.Browse.Item", 7, "get", mapOf(
            "id" to "[${target.id}]", "additional" to """["folder"]"""
        ))
        val item = data.arr("list")?.singleOrNull()?.jsonObject ?: error(bi("照片已不存在", "This photo no longer exists"))
        require(item.longVal("id") == target.id && item.str("filename") == target.name && validLibraryName(target.name)) {
            bi("照片名称已变化，请刷新后再操作", "The photo name has changed. Refresh before continuing.")
        }
        val folder = item.obj("additional")?.str("folder").orEmpty()
        require(folder.startsWith("/") && folder.trim('/').split('/').filter { it.isNotEmpty() }.all(::validLibraryName)) {
            bi("群晖未返回照片所在目录", "The NAS did not return the photo folder")
        }
        val root = if (target.space == PhotoSpace.PERSONAL) "/home/Photos" else "/photo"
        client.post("SYNO.FileStation.Rename", 2, "rename", mapOf(
            "path" to root + folder.trimEnd('/') + "/" + target.name, "name" to newName
        ))
    }
}

internal suspend fun PhotosRepository.transferLibraryEntry(action: LibraryAction, source: LibraryEntry, destination: LibraryDestination): Long =
    transferLibraryEntries(action, listOf(source), destination)

internal suspend fun PhotosRepository.transferLibraryEntries(action: LibraryAction, sources: List<LibraryEntry>, destination: LibraryDestination): Long {
    require(sources.isNotEmpty() && sources.all { it.space == destination.space }) { bi("请选择同一空间内的目录", "Choose a folder in the same space") }
    val folders = sources.filter(LibraryEntry::folder).map(LibraryEntry::id).toSet()
    require(destination.trail.none { it.id in folders }) { bi("目标不能是所选文件夹或其子目录", "The destination cannot be a selected folder or one of its subfolders") }
    val method = when (action) { LibraryAction.COPY -> "copy"; LibraryAction.MOVE -> "move"; else -> error(bi("不是移动或复制操作", "Not a move or copy operation")) }
    val params = buildMap {
        put("target_folder_id", destination.current.id.toString())
        put("folder_id", folders.joinToString(",", "[", "]"))
        put("item_id", sources.filterNot(LibraryEntry::folder).map(LibraryEntry::id).distinct().joinToString(",", "[", "]"))
        put("action", JsonPrimitive("skip").toString())
        if (action == LibraryAction.MOVE) {
            val info = buildJsonObject {
                put("version", 2)
                put("source_library", if (destination.space == PhotoSpace.PERSONAL) "personal_space" else "shared_space")
            }
            put("extra_info", JsonPrimitive(info.toString()).toString())
        }
    }
    val result = client.post("${destination.space.apiPrefix}.BackgroundTask.File", 1, method, params)
    return result.obj("task_info")?.longVal("id")?.takeIf { it > 0 } ?: error(bi("群晖未返回任务编号", "The NAS did not return a task ID"))
}

internal suspend fun PhotosRepository.libraryFinishedTask(id: Long): JsonObject {
    while (true) {
        val data = client.get("SYNO.Foto.BackgroundTask.Info", 1, "get_status", mapOf("id" to "[$id]"))
        val task = data.arr("list")?.firstOrNull { it.jsonObject.longVal("id") == id }?.jsonObject
            ?: error(bi("群晖已移除此任务，结果未知", "The task was removed from the NAS; its result is unknown"))
        when (val status = task.str("status")) {
            "done" -> return task
            "waiting", "processing", "aborting" -> delay(1000)
            else -> error(bi("群晖任务状态：$status", "NAS task status: $status"))
        }
    }
}

internal suspend fun PhotosRepository.libraryTaskResult(id: Long): String {
    val task = libraryFinishedTask(id)
    return when {
        task.intVal("error") > 0 -> bi("群晖处理失败", "The NAS could not complete the operation")
        task.intVal("skip") > 0 -> bi("目标已有同名项，已跳过", "An item with the same name already exists; skipped")
        else -> bi("操作完成", "Operation completed")
    }
}

@Composable
internal fun LibraryActionMenu(entry: LibraryEntry, enabled: Boolean, choose: (LibraryAction, LibraryEntry) -> Unit,
                               delete: (() -> Unit)? = null) {
    var menu by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { menu = true }, enabled = enabled) { Icon(Icons.Outlined.MoreVert, bi("${entry.name}的操作", "Options for ${entry.name}")) }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            listOf(LibraryAction.RENAME, LibraryAction.MOVE, LibraryAction.COPY).forEach { action ->
                DropdownMenuItem(text = { Text(action.label) }, onClick = { menu = false; choose(action, entry) })
            }
            if (delete != null) DropdownMenuItem(text = { Text(bi("删除原始文件", "Delete original")) }, onClick = { menu = false; delete() })
        }
    }
}

@Composable
internal fun LibraryActionDialog(repo: PhotosRepository, action: LibraryAction, entry: LibraryEntry,
                                dismiss: () -> Unit, submitted: (Long?) -> Unit) =
    LibraryActionDialog(repo, action, listOf(entry), dismiss, submitted)

@Composable
internal fun LibraryActionDialog(repo: PhotosRepository, action: LibraryAction, entries: List<LibraryEntry>,
                                dismiss: () -> Unit, submitted: (Long?) -> Unit) {
    val transfer = action == LibraryAction.MOVE || action == LibraryAction.COPY
    val entry = entries.first()
    val selectedFolders = entries.filter(LibraryEntry::folder).map(LibraryEntry::id).toSet()
    var name by remember { mutableStateOf(if (action == LibraryAction.RENAME) entry.name else "") }
    var trail by remember { mutableStateOf(emptyList<LibraryFolder>()) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    if (transfer) LaunchedEffect(Unit) {
        try { trail = listOf(LibraryFolder(repo.libraryRoot(entry.space), "/")) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.message ?: bi("读取目标目录失败", "Could not load the destination folder") }
    }
    val target = trail.lastOrNull()
    AlertDialog(
        onDismissRequest = { if (!busy) dismiss() },
        title = { Text(action.label) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val sourceLabel = if (entries.size == 1) entry.name else bi("${entries.size} 项", "${entries.size} items")
                Text("${entry.space.label} · $sourceLabel", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (!transfer) {
                    OutlinedTextField(
                        value = name, onValueChange = { name = it }, enabled = !busy,
                        singleLine = true, label = { Text(bi("名称", "Name")) }, modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(bi("目标目录：${target?.name ?: "读取中…"}", "Destination: ${target?.name ?: "Loading…"}"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
                            Text(bi("已有同名文件或文件夹时自动跳过。", "Existing files and folders with the same name are skipped."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (trail.size > 1) TextButton(onClick = { trail = trail.dropLast(1) }, enabled = !busy) { Text(bi("‹ 返回上一级", "‹ Parent folder")) }
                    if (target != null) key(target.id) {
                        val children = remember { LibraryListing<LibraryFolder>() }
                        LaunchedEffect(children.request) { children.load { repo.libraryFolders(entry.space, target.id, it) } }
                        LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp)) {
                            items(children.rows, key = { it.id }) { child ->
                                ListItem(
                                    headlineContent = { Text(child.name.substringAfterLast('/')) },
                                    leadingContent = { Icon(Icons.Outlined.Folder, null, tint = MaterialTheme.colorScheme.primary) },
                                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(enabled = !busy && child.id !in selectedFolders) { trail = trail + child }
                                )
                            }
                            item { ListStatus(children.error, children.loading, children.more, bi("更多文件夹", "More folders")) { children.request++ } }
                        }
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            Button(
                enabled = !busy && (if (transfer) target != null else validLibraryName(name) && (action != LibraryAction.RENAME || name != entry.name)),
                onClick = {
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            val task = if (transfer) repo.transferLibraryEntries(action, entries, LibraryDestination(entry.space, trail))
                            else { repo.nameLibraryEntry(action, entry, name); null }
                            submitted(task)
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { error = e.message ?: bi("操作失败", "Operation failed"); busy = false }
                    }
                }
            ) { Text(if (transfer) bi("${action.label}到此目录", "${action.label} to this folder") else bi("确认", "Confirm")) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = dismiss) { Text(bi("取消", "Cancel")) } }
    )
}
