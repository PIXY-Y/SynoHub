package com.synohub.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.synohub.core.dsm.AppVisualState
import com.synohub.core.dsm.NeonTokens
import com.synohub.core.dsm.TotpConfig
import com.synohub.core.dsm.VisualStyle
import com.synohub.core.dsm.bi
import com.synohub.core.dsm.generateTotp
import com.synohub.core.dsm.parseTotpInput
import kotlinx.coroutines.delay

@Composable
fun TotpAuthenticatorSheet(
    config: TotpConfig?,
    accountName: String,
    canOpenDsm: Boolean,
    onSave: (TotpConfig) -> Unit,
    onClear: () -> Unit,
    onOpenDsm: () -> Unit,
    onDismiss: () -> Unit,
    inlineOverDsm: Boolean = false
) {
    val visualStyle by AppVisualState.style.collectAsStateWithLifecycle()
    val isDark = MaterialTheme.colorScheme.background.red < 0.2f
    val borderColor = when {
        visualStyle.isNeon -> Color(if (isDark) NeonTokens.FILAMENT_ORANGE else NeonTokens.LIGHT_FILAMENT_ORANGE).copy(alpha = 0.24f)
        visualStyle == VisualStyle.GLASS -> if (isDark) Color.White.copy(alpha = 0.14f) else Color(0xFFE4E7EC)
        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
    }

    var editing by remember(config) { mutableStateOf(config == null) }
    var confirmClear by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(Icons.Outlined.Key, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text(
                    bi("动态验证码 (2FA)", "Authenticator (2FA)"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    bi("本地离线生成，密钥按账号加密保存在本机", "Generated offline; secret encrypted per account on device"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            TextButton(onClick = onDismiss) { Text(bi("关闭", "Close")) }
        }

        if (config != null && !editing) {
            BoundTotpSection(
                config = config,
                accountName = accountName,
                canOpenDsm = canOpenDsm,
                borderColor = borderColor,
                onOpenDsm = onOpenDsm,
                onEdit = { editing = true },
                onRequestClear = { confirmClear = true }
            )
        } else {
            SetupTotpSection(
                initialSecret = config?.secret.orEmpty(),
                hasExisting = config != null,
                accountName = accountName,
                canOpenDsm = canOpenDsm,
                inlineOverDsm = inlineOverDsm,
                borderColor = borderColor,
                onOpenDsm = onOpenDsm,
                onCancelEdit = { editing = false },
                onSave = {
                    onSave(it)
                    editing = false
                }
            )
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            shape = RoundedCornerShape(22.dp),
            title = { Text(bi("移除本机动态验证码？", "Remove saved authenticator?")) },
            text = {
                Text(
                    bi(
                        "仅清除 SynoHub 保存的密钥，不会关闭 DSM 账户上的双重验证。",
                        "Only clears the secret saved in SynoHub; 2FA on your DSM account remains unchanged."
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    onClear()
                }) {
                    Text(bi("移除", "Remove"), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text(bi("取消", "Cancel")) }
            }
        )
    }
}

@Composable
private fun rememberTotpTicker(active: Boolean): Long {
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(active) {
        while (active) {
            nowMillis = System.currentTimeMillis()
            delay(250L)
        }
    }
    return nowMillis
}

@Composable
private fun BoundTotpSection(
    config: TotpConfig,
    accountName: String,
    canOpenDsm: Boolean,
    borderColor: Color,
    onOpenDsm: () -> Unit,
    onEdit: () -> Unit,
    onRequestClear: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val nowMillis = rememberTotpTicker(active = true)
    val totp = remember(config, nowMillis / 1000L) { generateTotp(config, nowMillis) }
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(2000L)
            copied = false
        }
    }
    val expiring = totp.remainingSeconds <= 5
    val accent = if (expiring) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val accountLabel = config.account.ifBlank { accountName }.ifBlank { bi("当前账号", "Current account") }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
            ) {
                Text(
                    text = "${config.issuer} · $accountLabel",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = totp.formatted(),
                    fontSize = 36.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    letterSpacing = 2.sp,
                    color = accent
                )
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = accent.copy(alpha = 0.14f)
                ) {
                    Text(
                        text = "${totp.remainingSeconds}s",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        color = accent,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }

            LinearProgressIndicator(
                progress = { totp.progress },
                color = accent,
                trackColor = accent.copy(alpha = 0.18f),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(999.dp))
            )

            Button(
                onClick = {
                    clipboard.setText(AnnotatedString(totp.code))
                    copied = true
                },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(if (copied) bi("已复制验证码", "Code copied") else bi("复制验证码", "Copy code"))
            }
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (canOpenDsm) {
            FilledTonalButton(
                onClick = onOpenDsm,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Outlined.DesktopWindows, contentDescription = null, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(6.dp))
                Text(bi("打开 DSM", "Open DSM"), maxLines = 1)
            }
        }
        OutlinedButton(
            onClick = onEdit,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.weight(1f)
        ) {
            Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(6.dp))
            Text(bi("更换密钥", "Replace"), maxLines = 1)
        }
        OutlinedButton(
            onClick = onRequestClear,
            shape = RoundedCornerShape(12.dp)
        ) {
            Icon(
                Icons.Outlined.DeleteOutline,
                contentDescription = bi("移除", "Remove"),
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
fun DsmInlineTotpBar(
    config: TotpConfig?,
    copiedHint: String?,
    onOpenOverlay: () -> Unit,
    onCopyCode: (String) -> Unit
) {
    val nowMillis = rememberTotpTicker(active = config != null)
    val totp = remember(config, nowMillis / 1000L) {
        config?.let { generateTotp(it, nowMillis) }
    }
    Surface(
        tonalElevation = 2.dp,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                Icons.Outlined.Key,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
            if (totp == null) {
                Text(
                    text = copiedHint ?: bi("复制 DSM 密钥后点右侧粘贴（不关闭 DSM）", "Copy DSM secret, then tap Paste (keeps DSM open)"),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                FilledTonalButton(
                    onClick = onOpenOverlay,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Text(bi("粘贴密钥", "Paste Secret"), style = MaterialTheme.typography.labelMedium)
                }
            } else {
                Text(
                    text = totp.formatted(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "${totp.remainingSeconds}s",
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!copiedHint.isNullOrBlank()) {
                    Text(
                        text = copiedHint,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
                FilledTonalButton(
                    onClick = { onCopyCode(totp.code) },
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Text(
                        if (copiedHint != null) bi("已复制", "Copied") else bi("复制", "Copy"),
                        style = MaterialTheme.typography.labelMedium
                    )
                }
                TextButton(
                    onClick = onOpenOverlay,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(bi("设置", "Edit"), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun SetupTotpSection(
    initialSecret: String,
    hasExisting: Boolean,
    accountName: String,
    canOpenDsm: Boolean,
    inlineOverDsm: Boolean,
    borderColor: Color,
    onOpenDsm: () -> Unit,
    onCancelEdit: () -> Unit,
    onSave: (TotpConfig) -> Unit
) {
    val clipboard = LocalClipboardManager.current
    var input by remember(initialSecret) { mutableStateOf(initialSecret) }
    val parsedResult = remember(input, accountName) {
        if (input.isBlank()) null else parseTotpInput(input, fallbackAccount = accountName)
    }
    val parsedConfig = parsedResult?.getOrNull()
    val nowMillis = rememberTotpTicker(active = parsedConfig != null)
    val previewCode = remember(parsedConfig, nowMillis / 1000L) {
        parsedConfig?.let { generateTotp(it, nowMillis) }
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (inlineOverDsm) {
                Text(
                    bi(
                        "直接粘贴刚从 DSM 复制的密钥，保存后会自动复制 6 位验证码并返回当前 DSM 页面填写确认",
                        "Paste the secret copied from DSM. Saving auto-copies the 6-digit code and returns to the active DSM wizard."
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Text(
                    bi("绑定步骤", "Setup steps"),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    bi("1. 点下方按钮弹出 DSM 管理桌面（已自动免登录）", "1. Open DSM desktop below (already signed in)"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    bi("2. 点右上角头像 → 个人设置 → 安全性 → 双重验证 → 验证码 (OTP)", "2. Profile → Personal → Security → 2FA → OTP"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    bi(
                        "3. 复制密钥后点 DSM 顶部「粘贴密钥」保存并复制 6 位动态码（页面不会关闭），再直接回 DSM 点确认开启",
                        "3. Copy the secret, tap 'Paste Secret' at the top of DSM to save & copy the 6-digit code without closing DSM, then confirm in DSM"
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(4.dp))
                FilledTonalButton(
                    onClick = onOpenDsm,
                    enabled = canOpenDsm,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Outlined.DesktopWindows, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(bi("打开 DSM 管理桌面", "Open DSM Desktop"))
                }
                if (!canOpenDsm) {
                    Text(
                        bi("当前未连接到 NAS，稍后连上后再弹出 DSM。", "NAS offline right now; connect to open DSM directly."),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }

    OutlinedTextField(
        value = input,
        onValueChange = { input = it },
        label = { Text(bi("密钥或 otpauth:// 链接", "Secret key or otpauth:// URI")) },
        placeholder = { Text("JBSWY3DPEHPK3PXP") },
        singleLine = true,
        isError = input.isNotBlank() && parsedConfig == null,
        trailingIcon = {
            IconButton(onClick = {
                clipboard.getText()?.text?.let { pasted ->
                    if (pasted.isNotBlank()) input = pasted.trim()
                }
            }) {
                Icon(Icons.Outlined.ContentPaste, contentDescription = bi("粘贴", "Paste"))
            }
        },
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    )

    if (previewCode != null) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    bi("预览验证码：", "Live preview: ") + previewCode.formatted(),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Text(
                    "${previewCode.remainingSeconds}s",
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }
    } else if (input.isNotBlank()) {
        val msg = parsedResult?.exceptionOrNull()?.localizedMessage
            ?: bi("请输入有效的 Base32 密钥或 otpauth:// 链接", "Enter a valid Base32 secret or otpauth:// URI")
        Text(
            text = msg,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (hasExisting) {
            OutlinedButton(
                onClick = onCancelEdit,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f)
            ) {
                Text(bi("取消", "Cancel"))
            }
        }
        Button(
            onClick = {
                parsedConfig?.let { cfg ->
                    if (inlineOverDsm) {
                        val code = generateTotp(cfg).code
                        clipboard.setText(AnnotatedString(code))
                    }
                    onSave(cfg)
                }
            },
            enabled = parsedConfig != null,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.weight(1f)
        ) {
            Text(
                if (inlineOverDsm) bi("保存并复制验证码", "Save & Copy Code")
                else bi("保存并启用", "Save & Enable")
            )
        }
    }
}
