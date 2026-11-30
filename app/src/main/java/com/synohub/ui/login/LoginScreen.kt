package com.synohub.ui.login

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.AppLanguage
import com.synohub.core.dsm.AppLocale
import com.synohub.core.dsm.ProfileImportParser
import com.synohub.core.dsm.ServerProfile
import com.synohub.core.dsm.bi
import com.synohub.core.network.DiscoveredNas
import com.synohub.core.network.EasyTierConfig
import com.synohub.core.network.LanNasDiscovery
import com.synohub.ui.theme.ThemeMode
import com.synohub.ui.theme.ThemeModeMenuButton
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.withTimeoutOrNull
import com.synohub.ui.WakeNasDialog

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LoginScreen(
    lanDiscovery: LanNasDiscovery,
    initialProfile: ServerProfile?,
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    onChangeThemeMode: (ThemeMode) -> Unit = {},
    appLanguage: AppLanguage = AppLanguage.SYSTEM,
    onChangeLanguage: (AppLanguage) -> Unit = {},
    isBusy: Boolean,
    statusMessage: String?,
    errorMessage: String?,
    requireOtp: Boolean,
    onSubmitLogin: (ServerProfile, otpCode: String?, rememberDevice: Boolean) -> Unit,
    onDismissOtp: () -> Unit
) {
    var currentBase by remember { mutableStateOf(initialProfile ?: ServerProfile()) }
    val isEnglish by AppLocale.isEnglishFlow.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var lanHost by remember { mutableStateOf(currentBase.lanHost) }
    var showWake by remember { mutableStateOf(false) }
    var lanPortText by remember { mutableStateOf(currentBase.lanPort.toString()) }
    var useHttps by remember { mutableStateOf(currentBase.useHttps) }
    var trustSelfSigned by remember { mutableStateOf(currentBase.trustSelfSigned) }

    var username by remember { mutableStateOf(currentBase.username) }
    var password by remember { mutableStateOf(currentBase.password) }
    var passwordVisible by remember { mutableStateOf(false) }

    var advancedExpanded by remember { mutableStateOf(false) }
    var etEnabled by remember { mutableStateOf(currentBase.easyTier.enabled) }
    var etNetworkName by remember { mutableStateOf(currentBase.easyTier.networkName) }
    var etNetworkSecret by remember { mutableStateOf(currentBase.easyTier.networkSecret) }
    var etNasVirtualIp by remember { mutableStateOf(currentBase.easyTier.nasVirtualIp) }
    var etPeersText by remember { mutableStateOf(currentBase.easyTier.peers.joinToString("\n")) }
    var etLocalIpv4 by remember { mutableStateOf(currentBase.easyTier.ipv4) }

    var discoveredList by remember { mutableStateOf<List<DiscoveredNas>>(emptyList()) }
    var isScanning by remember { mutableStateOf(true) }
    var scanTrigger by remember { mutableIntStateOf(0) }

    var importNotice by remember { mutableStateOf<String?>(null) }
    var importError by remember { mutableStateOf<String?>(null) }
    var showPasteDialog by remember { mutableStateOf(false) }
    var pasteInput by remember { mutableStateOf("") }

    var otpCode by remember { mutableStateOf("") }
    var rememberDevice by remember { mutableStateOf(true) }
    if (showWake) WakeNasDialog(lanHost) { showWake = false }

    LaunchedEffect(scanTrigger) {
        isScanning = true
        withTimeoutOrNull(4_500L) {
            lanDiscovery.discover().collect { list ->
                discoveredList = list
                if (lanHost.isBlank() && list.isNotEmpty()) {
                    val first = list.first()
                    lanHost = first.host
                    lanPortText = first.port.toString()
                    useHttps = first.useHttps
                }
            }
        }
        isScanning = false
    }

    fun selectNas(nas: DiscoveredNas) {
        lanHost = nas.host
        lanPortText = nas.port.toString()
        useHttps = nas.useHttps
    }

    fun buildProfile(): ServerProfile {
        val port = lanPortText.toIntOrNull() ?: if (useHttps) 5001 else 5000
        val peers = etPeersText.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val cleanUser = username.trim()
        val sameAccount = cleanUser == initialProfile?.username?.trim()
        return currentBase.copy(
            useHttps = useHttps,
            trustSelfSigned = trustSelfSigned,
            lanHost = lanHost.trim(),
            lanPort = port,
            username = cleanUser,
            password = password,
            deviceId = if (sameAccount) currentBase.deviceId else "",
            easyTier = currentBase.easyTier.copy(
                enabled = etEnabled,
                networkName = etNetworkName.trim(),
                networkSecret = etNetworkSecret,
                nasVirtualIp = etNasVirtualIp.trim(),
                nasPort = currentBase.tunnelNasPortForLogin(port),
                peers = peers.ifEmpty { EasyTierConfig().peers },
                ipv4 = etLocalIpv4.trim()
            )
        )
    }

    fun applyImportedText(raw: String) {
        try {
            val result = ProfileImportParser.parseAndMerge(raw, buildProfile())
            val p = result.profile
            currentBase = p
            lanHost = p.lanHost
            lanPortText = p.lanPort.toString()
            useHttps = p.useHttps
            trustSelfSigned = p.trustSelfSigned
            username = p.username
            password = p.password
            etEnabled = p.easyTier.enabled
            etNetworkName = p.easyTier.networkName
            etNetworkSecret = p.easyTier.networkSecret
            etNasVirtualIp = p.easyTier.nasVirtualIp
            etPeersText = p.easyTier.peers.joinToString("\n")
            etLocalIpv4 = p.easyTier.ipv4
            importNotice = result.summary
            importError = null
            showPasteDialog = false
        } catch (e: Exception) {
            importError = e.message ?: "配置解析失败"
            importNotice = null
        }
    }

    val importFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            val raw = context.contentResolver.openInputStream(uri)
                ?.bufferedReader(Charsets.UTF_8)
                ?.use { it.readText() }
                ?: error("无法读取选中的配置文件")
            applyImportedText(raw)
        } catch (e: Exception) {
            importError = e.message ?: "读取文件失败"
            importNotice = null
        }
    }

    val hasLanNas = discoveredList.isNotEmpty() || lanHost.isNotBlank()
    val hasRemoteReady = etEnabled && etNasVirtualIp.isNotBlank()

    Scaffold { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Dns, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("SynoHub", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(
                        bi("在家走局域网自动配置，出门走 EasyTier 一键直连", "Auto-connect on LAN at home, EasyTier P2P anywhere"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                ThemeModeMenuButton(
                    themeMode = themeMode,
                    onChangeThemeMode = onChangeThemeMode,
                    appLanguage = appLanguage,
                    onChangeLanguage = onChangeLanguage
                )
            }

            when {
                isScanning && !hasLanNas && !hasRemoteReady -> {
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(18.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(bi("正在检测是否在家里局域网...", "Scanning home LAN..."), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text(
                                    bi("扫到群晖后只需输账号密码即可登录", "Sign in with your DSM credentials once NAS is found"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                !hasLanNas && !hasRemoteReady -> {
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                    ) {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(
                                bi("当前不在家里局域网", "Not on Home LAN"),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                bi("向家人要一条分享码粘贴即可直接通过 EasyTier 连回家里群晖", "Paste a family invite code to connect via EasyTier"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(
                                onClick = {
                                    val clip = clipboard.getText()?.text.orEmpty()
                                    if (clip.isNotBlank()) {
                                        val parsed = runCatching { ProfileImportParser.parseAndMerge(clip, buildProfile()) }.getOrNull()
                                        if (parsed != null) {
                                            applyImportedText(clip)
                                            return@Button
                                        }
                                    }
                                    pasteInput = clip
                                    showPasteDialog = true
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Icon(Icons.Outlined.ContentPaste, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text(bi("一键粘贴家人分享码", "Paste Family Invite"))
                            }
                            OutlinedButton(
                                onClick = { scanTrigger++ },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Icon(Icons.Outlined.Refresh, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text(bi("重新扫描局域网", "Rescan LAN"))
                            }
                        }
                    }
                }

                else -> {
                    // Ready to login (LAN discovered or EasyTier share code loaded)
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("连接目标", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                IconButton(onClick = { scanTrigger++ }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Outlined.Refresh, contentDescription = "重新扫描")
                                }
                            }

                            if (discoveredList.isNotEmpty()) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    discoveredList.forEach { nas ->
                                        val selected = lanHost == nas.host && lanPortText == nas.port.toString()
                                        FilterChip(
                                            selected = selected,
                                            onClick = { selectNas(nas) },
                                            leadingIcon = if (selected) {
                                                { Icon(Icons.Outlined.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                            } else null,
                                            label = { Text("局域网 ${nas.host}:${nas.port}") }
                                        )
                                    }
                                }
                            } else if (lanHost.isNotBlank()) {
                                Text(
                                    "局域网地址: $lanHost:$lanPortText",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }

                            if (hasRemoteReady) {
                                Text(
                                    "远程直连已就绪：EasyTier P2P ($etNasVirtualIp)",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }
                        }
                    }

                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(bi("群晖账号", "DSM Account"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            OutlinedTextField(
                                value = username,
                                onValueChange = { username = it },
                                label = { Text(bi("用户名", "Username")) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Ascii,
                                    autoCorrectEnabled = false,
                                    imeAction = ImeAction.Next
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = password,
                                onValueChange = { password = it },
                                label = { Text(bi("密码", "Password")) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Password,
                                    autoCorrectEnabled = false,
                                    imeAction = ImeAction.Done
                                ),
                                supportingText = if (password != password.trim()) {
                                    { Text("检测到密码首尾包含空格，将自动兼容重试") }
                                } else {
                                    null
                                },
                                visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                trailingIcon = {
                                    IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                        Icon(
                                            if (passwordVisible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                            contentDescription = "显示/隐藏密码"
                                        )
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }

                    Button(
                        onClick = { onSubmitLogin(buildProfile(), null, true) },
                        enabled = !isBusy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        if (isBusy) {
                            CircularProgressIndicator(strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                        } else {
                            Text(bi("一键登录", "Sign In"))
                        }
                    }
                }
            }

            if (!statusMessage.isNullOrBlank()) {
                Text(statusMessage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            if (!errorMessage.isNullOrBlank()) {
                Text(errorMessage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            if (lanHost.isNotBlank() && !isBusy) {
                TextButton(onClick = { showWake = true }) { Text(bi("局域网唤醒 NAS", "Wake NAS on LAN")) }
            }
            if (!importNotice.isNullOrBlank()) {
                Text(importNotice!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            if (!importError.isNullOrBlank()) {
                Text(importError!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }

            // Collapsible Advanced Settings
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(bi("高级设置（手动地址 / EasyTier / 导入）", "Advanced (Host / EasyTier / Import)"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                bi("在家里登录会自动同步 EasyTier；也可手动改参数或导入文件", "Auto-syncs EasyTier on LAN; or configure manually"),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = { advancedExpanded = !advancedExpanded }) {
                            Icon(
                                if (advancedExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                contentDescription = "展开/收起"
                            )
                        }
                    }

                    AnimatedVisibility(visible = advancedExpanded) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedButton(
                                    onClick = { importFileLauncher.launch(arrayOf("*/*")) },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Outlined.FileOpen, contentDescription = null)
                                    Spacer(Modifier.width(4.dp))
                                    Text("导入文件")
                                }
                                OutlinedButton(
                                    onClick = {
                                        pasteInput = ""
                                        showPasteDialog = true
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Outlined.ContentPaste, contentDescription = null)
                                    Spacer(Modifier.width(4.dp))
                                    Text("粘贴配置")
                                }
                                TextButton(
                                    onClick = {
                                        clipboard.setText(AnnotatedString(ProfileImportParser.exportJson(buildProfile())))
                                        importNotice = "已复制 JSON 模板"
                                        importError = null
                                    }
                                ) {
                                    Icon(Icons.Outlined.ContentCopy, contentDescription = null)
                                }
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedTextField(
                                    value = lanHost,
                                    onValueChange = { lanHost = it },
                                    label = { Text("局域网 IP / 域名") },
                                    placeholder = { Text("192.168.1.100") },
                                    singleLine = true,
                                    modifier = Modifier.weight(2f)
                                )
                                OutlinedTextField(
                                    value = lanPortText,
                                    onValueChange = { lanPortText = it },
                                    label = { Text("端口") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("使用 HTTPS")
                                Switch(
                                    checked = useHttps,
                                    onCheckedChange = {
                                        useHttps = it
                                        if (lanPortText == "5000" && it) lanPortText = "5001"
                                        if (lanPortText == "5001" && !it) lanPortText = "5000"
                                    }
                                )
                            }
                            AnimatedVisibility(visible = useHttps) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text("信任自签名证书（TOFU 指纹固定）")
                                        Switch(checked = trustSelfSigned, onCheckedChange = { trustSelfSigned = it })
                                    }
                                    if (currentBase.pinnedCertSha256.isNotBlank()) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                "已固定指纹: ${currentBase.pinnedCertSha256.take(12)}...",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            TextButton(onClick = {
                                                currentBase = currentBase.copy(pinnedCertSha256 = "")
                                                importNotice = "已清除旧证书指纹，下次连接将重新核对"
                                            }) {
                                                Text("重置")
                                            }
                                        }
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("启用内置 EasyTier P2P")
                                Switch(checked = etEnabled, onCheckedChange = { etEnabled = it })
                            }
                            OutlinedTextField(
                                value = etNetworkName,
                                onValueChange = { etNetworkName = it },
                                label = { Text("网络名称 (network_name)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = etNetworkSecret,
                                onValueChange = { etNetworkSecret = it },
                                label = { Text("网络密钥 (network_secret)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = etNasVirtualIp,
                                onValueChange = { etNasVirtualIp = it },
                                label = { Text("群晖虚拟 IP") },
                                placeholder = { Text("例如 10.126.126.2") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = etPeersText,
                                onValueChange = { etPeersText = it },
                                label = { Text("对等/中继节点 (每行一个)") },
                                minLines = 2,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = etLocalIpv4,
                                onValueChange = { etLocalIpv4 = it },
                                label = { Text("本机虚拟 IP（留空则自动 DHCP）") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }
        }
    }

    if (showPasteDialog) {
        AlertDialog(
            onDismissRequest = { showPasteDialog = false },
            title = { Text("粘贴分享码或配置") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "支持家人分享码 (synohub://join/...)、SynoHub JSON、EasyTier TOML、Compose YAML 或 easytier-core 命令",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    TextButton(
                        onClick = {
                            val clip = clipboard.getText()?.text.orEmpty()
                            if (clip.isNotBlank()) pasteInput = clip
                        }
                    ) {
                        Text("从剪贴板读取")
                    }
                    OutlinedTextField(
                        value = pasteInput,
                        onValueChange = { pasteInput = it },
                        placeholder = { Text("在此粘贴分享码或配置...") },
                        minLines = 5,
                        maxLines = 10,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { applyImportedText(pasteInput) }) {
                    Text("解析并填入")
                }
            },
            dismissButton = {
                TextButton(onClick = { showPasteDialog = false }) { Text("取消") }
            }
        )
    }

    if (requireOtp) {
        AlertDialog(
            onDismissRequest = onDismissOtp,
            title = { Text("二次验证 (OTP)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = otpCode,
                        onValueChange = { otpCode = it },
                        label = { Text("6 位动态验证码") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = rememberDevice, onCheckedChange = { rememberDevice = it })
                        Text("记住此设备（下次切换网络免输验证码）")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { onSubmitLogin(buildProfile(), otpCode, rememberDevice) }) {
                    Text("验证并登录")
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissOtp) { Text("取消") }
            }
        )
    }
}
