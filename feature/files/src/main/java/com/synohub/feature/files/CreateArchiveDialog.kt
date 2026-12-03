package com.synohub.feature.files

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.bi

@Composable
internal fun CreateArchiveDialog(
    paths: Set<String>, parent: String, onDismiss: () -> Unit,
    onConfirm: (String, ArchiveFormat, String) -> Unit
) {
    var name by rememberSaveable { mutableStateOf(paths.singleOrNull()?.substringAfterLast('/') ?: "Archive") }
    var format by rememberSaveable { mutableStateOf(ArchiveFormat.ZIP) }
    var password by remember { mutableStateOf("") }
    val fileName = archiveName(name, format)
    AlertDialog(onDismissRequest = onDismiss, title = { Text(bi("创建压缩包", "Create archive")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(bi("选中 ${paths.size} 项 · 保存到 $parent", "${paths.size} selected · Save to $parent"))
                OutlinedTextField(name, { name = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text(bi("压缩包名称", "Archive name")) }, suffix = { Text(".${format.extension}") })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (value in ArchiveFormat.entries) {
                        FilterChip(selected = format == value, onClick = { format = value },
                            label = { Text(if (value == ArchiveFormat.SEVEN_Z) "7z" else value.name) })
                    }
                }
                OutlinedTextField(password, { password = it }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(bi("密码（可选）", "Password (optional)")) },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(name, format, password) }, enabled = fileName != null) {
            Text(bi("创建", "Create"))
        } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(bi("取消", "Cancel")) } })
}
