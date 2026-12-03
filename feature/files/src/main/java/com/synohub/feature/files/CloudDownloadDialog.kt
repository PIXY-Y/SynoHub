package com.synohub.feature.files

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.bi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

internal fun dsmDownloadBody(batch: DriveBatch, parent: String): JsonObject {
    require(parent.startsWith('/') && parent.drop(1).split('/').none { it.isEmpty() || it == "." || it == ".." })
    require(batch.names.isNotEmpty())
    return driveCopyBody(batch, parent)
}

/** A null batch edits the account's default; an ordinary one-off destination does not override it. */
@Composable
internal fun CloudDownloadDialog(owner: String, repo: FileStationRepository, batch: DriveBatch?, provider: String?,
    call: suspend (String, JsonObject) -> JsonElement, close: () -> Unit, submitted: (Int) -> Unit) = key(owner,batch) {
    val prefs = LocalContext.current.getSharedPreferences("dsm_drive_download_defaults", 0)
    val persisted = remember { prefs.getString(owner, null) }
    var parent by rememberSaveable { mutableStateOf(persisted.orEmpty()) }
    var picking by rememberSaveable { mutableStateOf(batch != null && parent.isEmpty()) }
    var saveAsDefault by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    if (picking) {
        CloudNasPicker(repo = repo, foldersOnly = true, initial = parent, writableFolders = true, allowCreate = true,
            onPick = { selected, _ -> parent = selected; error = ""; picking = false },
            onClose = { if (batch != null && parent.isEmpty()) close() else picking = false })
    } else AlertDialog(onDismissRequest = { if (!busy) close() },
        title = { Text(if (batch == null) bi("默认下载目录", "Default download folder") else bi("下载到 NAS", "Download to NAS")) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (parent.isNotEmpty()) {
                Text(bi("父目录：$parent", "Parent folder: $parent"))
                if (batch != null && provider != null) {
                    val dest = driveCopyDestination(parent, provider)
                    Text(bi("实际保存到：$dest", "Files will be saved to: $dest"))
                } else if (batch == null) Text(bi("下载时按来源网盘创建子目录。", "Downloads go into a subfolder named for the source drive."))
            } else Text(bi("未设置，每次下载时选择。", "No default; choose a folder for each download."))
            OutlinedButton(onClick = { picking = true }, enabled = !busy) {
                Text(if (parent.isEmpty()) bi("选择 NAS 目录", "Choose NAS folder") else bi("更改目录", "Change folder"))
            }
            if (batch == null && persisted != null) TextButton(onClick = { prefs.edit().remove(owner).apply(); close() }) {
                Text(bi("取消默认目录", "Clear default folder"))
            }
            if (batch != null && parent.isNotEmpty() && parent != persisted) {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(checked = saveAsDefault, enabled = !busy, onCheckedChange = {saveAsDefault=it})
                    Text(bi("设为默认下载目录", "Set as default download folder"))
                }
            }
            if (batch != null && provider == null) Text(bi("来源网盘类型未知，暂无法确定保存目录。", "The source drive type is unknown."))
            if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
        } },
        confirmButton = { Button(enabled = parent.isNotEmpty() && !busy && (batch == null || provider != null), onClick = {
            if (batch == null) { prefs.edit().putString(owner,parent).apply();close() }
            else {
                busy=true; error=""
                scope.launch {
                    try {
                        val count=call("copy_to_dsm",dsmDownloadBody(batch,parent)).jsonPrimitive.int
                        if(saveAsDefault) prefs.edit().putString(owner,parent).apply()
                        submitted(count)
                    } catch(e:CancellationException){throw e}
                      catch(e:Exception){error=e.localizedMessage ?: bi("NAS 未接受下载任务。", "NAS did not accept the download.")}
                      finally{busy=false}
                }
            }
        }) { Text(if(batch == null) bi("保存", "Save") else bi("下载到这里", "Download here")) } },
        dismissButton = {TextButton(enabled = !busy,onClick=close){Text(bi("取消","Cancel"))}})
}
