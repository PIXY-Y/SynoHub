package com.synohub.feature.files

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.bi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun CloudNasPicker(repo: FileStationRepository, foldersOnly: Boolean, initial: String, onPick: (String, NasFileItem?) -> Unit, onClose: () -> Unit, allowedRoots:List<String>?=null, writableFolders: Boolean = false, allowCreate: Boolean = false, titleText: String? = null, pickText: String? = null, onPickMany: ((List<String>) -> Unit)? = null) {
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
    LaunchedEffect(path, repo) {
        rows = null; err = ""
        try { val entries = if (path.isNotEmpty()) repo.listFolder(path, writableFolders)
            else if(allowedRoots==null) repo.listShares(writableFolders)
            else allowedRoots.distinct().map{NasFileItem(it,it,true,0,0)}
            if (writableFolders) entries.forEach { knownReadOnly[it.path] = it.canWrite == false }
            rows = entries }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { err = e.localizedMessage ?: "Error" }
    }
    AlertDialog(onDismissRequest = onClose, title = { Text(titleText ?: if (foldersOnly) bi("NAS 目标目录", "NAS destination folder") else bi("NAS 源文件", "NAS source file")) },
        text = { Column {
            Text(path.ifEmpty { "/" })
            if (path.isNotEmpty()) TextButton({ path = if(allowedRoots?.contains(path)==true) "" else path.substringBeforeLast('/', "") }) { Text(bi("↑ 上一级", "↑ Parent folder")) }
            if (allowCreate && path.isNotEmpty() && rows != null && knownReadOnly[path] != true) {
                TextButton(onClick = { name = ""; createError = ""; creating = true }) { Text(bi("新建文件夹", "New folder")) }
            }
            if (err.isNotEmpty()) Text(err) else if (rows == null) LinearProgressIndicator()
            LazyColumn(Modifier.heightIn(max = 320.dp)) {
                items(rows.orEmpty().filter { it.isDir || !foldersOnly }, key = { it.path }) { file ->
                    Row(Modifier.fillMaxWidth().clickable {
                        if (file.isDir) path = file.path else if (onPickMany != null) toggle(file.path) else onPick(path, file)
                    }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (file.isDir) Icons.Outlined.Folder else Icons.Outlined.Description, null)
                        Spacer(Modifier.width(8.dp)); Text(file.name + if (writableFolders && file.canWrite == false) bi("（只读）", " (read-only)") else "", Modifier.weight(1f))
                        if (onPickMany != null && path.isNotEmpty()) DriveCheck(file.name, file.path in selection) { toggle(file.path) }
                    }
                }
            }
        } },
        confirmButton = { if (onPickMany != null) TextButton(enabled = selection.isNotEmpty(), onClick = {
            try { onPickMany(selection) } catch (e: IllegalArgumentException) { err = e.localizedMessage.orEmpty() }
        }) { Text(bi("下一步（${selection.size}）", "Next (${selection.size})")) }
        else if (foldersOnly) TextButton({ onPick(path, null) }, enabled = path.isNotEmpty() && rows != null && knownReadOnly[path] != true) { Text(pickText ?: bi("选此目录", "Use folder")) } },
        dismissButton = { TextButton(onClose) { Text(bi("取消", "Cancel")) } })

    if (creating) AlertDialog(onDismissRequest = { if (!saving) creating = false }, title = { Text(bi("新建文件夹", "New folder")) },
        text = { Column {
            OutlinedTextField(name, { name = it }, singleLine = true, label = { Text(bi("文件夹名称", "Folder name")) })
            if (createError.isNotEmpty()) Text(createError, color = MaterialTheme.colorScheme.error)
        } },
        confirmButton = { TextButton(enabled = !saving && name.isNotBlank() && name.trim() !in setOf(".", "..") &&
            name.none { it == '/' || it == '\\' || it.isISOControl() }, onClick = {
            val parent = path; val child = name.trim()
            saving = true
            scope.launch {
                try {
                    repo.createFolder(parent, child)
                    path = "$parent/$child"
                    creating = false
                } catch (e: CancellationException) { throw e }
                  catch (e: Exception) { createError = e.localizedMessage ?: bi("创建失败", "Creation failed") }
                  finally { saving = false }
            }
        }) { Text(bi("创建", "Create")) } },
        dismissButton = { TextButton(enabled = !saving, onClick = { creating = false }) { Text(bi("取消", "Cancel")) } })
}

