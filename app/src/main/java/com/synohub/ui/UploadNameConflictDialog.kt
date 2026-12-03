package com.synohub.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.synohub.core.dsm.*

@Composable
internal fun UploadNameConflictDialog(prompts: UploadNamePrompts, account: String) {
    val requests by prompts.requests.collectAsStateWithLifecycle()
    val request = requests.firstOrNull { it.account == account } ?: return
    key(request) {
        var renaming by rememberSaveable { mutableStateOf(false) }
        var newName by rememberSaveable { mutableStateOf(request.name) }
        val valid = validUploadName(newName) && newName != request.name
        val back = { if (renaming) renaming = false else prompts.respond(request, UploadNameChoice.Skip) }
        AlertDialog(
            onDismissRequest = back,
            properties = DialogProperties(dismissOnClickOutside = false),
            title = { Text(if (renaming) bi("重命名", "Rename") else bi("存在同名文件", "File already exists")) },
            text = {
                Column {
                    Text(bi("目标位置：", "Destination: ") + request.directory.trimEnd('/') + "/" + request.name)
                    if (renaming) OutlinedTextField(newName, { newName = it }, Modifier.fillMaxWidth(),
                        singleLine = true, label = { Text(bi("新文件名（含扩展名）", "New filename (including extension)")) })
                }
            },
            confirmButton = {
                if (renaming) TextButton(onClick = { prompts.respond(request, UploadNameChoice.Rename(newName)) }, enabled = valid) {
                    Text(bi("使用新文件名", "Use new name"))
                } else TextButton(onClick = { renaming = true }) { Text(bi("重命名", "Rename")) }
            },
            dismissButton = {
                if (renaming) TextButton(onClick = { renaming = false }) { Text(bi("返回", "Back")) }
                else Row {
                    TextButton(onClick = { prompts.respond(request, UploadNameChoice.Skip) }) { Text(bi("跳过", "Skip")) }
                    TextButton(onClick = { prompts.respond(request, UploadNameChoice.Overwrite) }) {
                        Text(bi("覆盖", "Overwrite"), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        )
    }
}
