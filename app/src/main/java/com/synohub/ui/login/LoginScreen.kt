package com.synohub.ui.login

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.synohub.core.dsm.*
import com.synohub.core.network.DiscoveredNas
import com.synohub.core.network.EasyTierConfig
import com.synohub.core.network.LanNasDiscovery
import com.synohub.ui.EasyTierDirectUplinkToggle
import com.synohub.ui.WakeNasDialog
import com.synohub.ui.theme.LocalVisualStyle
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LoginScreen(
    lanDiscovery: LanNasDiscovery,
    initialProfile: ServerProfile?,
    isFirstTimeOnboarding: Boolean = false,
    onProbeEndpoint: (suspend (ServerProfile) -> String?)? = null,
    isBusy: Boolean,
    statusMessage: String?,
    errorMessage: String?,
    requireOtp: Boolean,
    onSubmitLogin: (ServerProfile, otpCode: String?, rememberDevice: Boolean) -> Unit,
    onDismissOtp: () -> Unit,
    onSavedAccounts: (() -> Unit)? = null,
    savedTotpProvider: ((ServerProfile) -> TotpConfig?)? = null
) {
    var currentBase by remember { mutableStateOf(initialProfile ?: ServerProfile(useHttps=true,lanPort=5001)) }
    val isEnglish by AppLocale.isEnglishFlow.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    var lanHost by remember { mutableStateOf(currentBase.lanHost) }
    var showWake by remember { mutableStateOf(false) }
    var lanPortText by remember { mutableStateOf(currentBase.lanPort.toString()) }
    var useHttps by remember { mutableStateOf(currentBase.useHttps) }
    var trustSelfSigned by remember { mutableStateOf(currentBase.trustSelfSigned) }

    var username by remember { mutableStateOf(currentBase.username) }
    var password by remember { mutableStateOf(currentBase.password) }
    var passwordVisible by remember { mutableStateOf(false) }
    LaunchedEffect(username, lanHost, lanPortText) {
        if (initialProfile != null && password == initialProfile.password &&
            (username.trim() != initialProfile.username || !lanHost.trim().equals(initialProfile.lanHost, true) ||
                lanPortText.toIntOrNull() != initialProfile.lanPort)
        ) {
            password = ""
            passwordVisible = false
        }
    }

    var manualMode by remember { mutableStateOf(false) }
    var discoveryPicked by remember { mutableStateOf(false) }
    var endpointVerified by remember { mutableStateOf(currentBase.lanHost.isNotBlank()) }
    var probingManual by remember { mutableStateOf(false) }
    var probeFeedback by remember { mutableStateOf<String?>(null) }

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
    var showOutsideLanDialog by remember { mutableStateOf(false) }
    var pasteInput by remember { mutableStateOf("") }

    var otpCode by remember { mutableStateOf("") }
    var rememberDevice by remember { mutableStateOf(true) }
    if (showWake) WakeNasDialog(lanHost) { showWake = false }

    LaunchedEffect(scanTrigger) {
        isScanning = true
        withTimeoutOrNull(4_500L) {
            lanDiscovery.discover().collect { list ->
                discoveredList = list
                val first=if(lanHost.isBlank()) list.firstOrNull() else
                    list.firstOrNull { discoveryPicked && !manualMode && !useHttps && it.host==lanHost && it.useHttps }
                if (first!=null) {
                    lanHost = first.host
                    lanPortText = first.port.toString()
                    useHttps = first.useHttps
                    endpointVerified = true
                    manualMode = false
                    discoveryPicked=true
                }
            }
        }
        isScanning = false
    }

    fun selectNas(nas: DiscoveredNas) {
        lanHost = nas.host
        lanPortText = nas.port.toString()
        useHttps = nas.useHttps
        endpointVerified = true
        manualMode = false
        discoveryPicked=true
        probeFeedback = null
    }

    fun buildProfile(): ServerProfile {
        val port = lanPortText.toIntOrNull() ?: if (useHttps) 5001 else 5000
        val peers = etPeersText.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val cleanUser = username.trim()
        val sameEndpoint=currentBase.lanHost.trim().equals(lanHost.trim(),true) && currentBase.lanPort==port && currentBase.useHttps==useHttps
        val sameAccount = cleanUser == initialProfile?.username?.trim() && sameEndpoint
        return currentBase.copy(
            useHttps = useHttps,
            trustSelfSigned = trustSelfSigned,
            pinnedCertSha256=if(sameEndpoint)currentBase.pinnedCertSha256 else "",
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
            endpointVerified = true
            manualMode = false
            importNotice = result.summary
            importError = null
            showPasteDialog = false
        } catch (e: Exception) {
            importError = e.message ?: bi("配置解析失败", "Could not parse config")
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
                ?: error(bi("无法读取选中的配置文件", "Unable to read selected file"))
            applyImportedText(raw)
        } catch (e: Exception) {
            importError = e.message ?: bi("读取文件失败", "Failed to read file")
            importNotice = null
        }
    }

    val hasDiscoveredNas = discoveredList.isNotEmpty()
    val hasRemoteReady = etEnabled && etNasVirtualIp.isNotBlank()
    val isGlass = LocalVisualStyle.current == VisualStyle.GLASS
    val canShowLoginForm = hasRemoteReady || (endpointVerified && lanHost.isNotBlank())

    Scaffold { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding(),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxHeight()
                    .widthIn(max = 540.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                if (isFirstTimeOnboarding) {
                    OnboardingProgressDots(currentStep = 1)
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        bi("连接你的群晖 NAS", "Connect Your Synology NAS"),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        if (isScanning && !hasDiscoveredNas && !hasRemoteReady) {
                            bi("正在扫描同一局域网内的群晖设备…", "Scanning your LAN for Synology NAS devices…")
                        } else {
                            bi("确认 NAS 地址后登录群晖账号即可进入下一步", "Verify your NAS address and sign in to continue")
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (isScanning && !hasDiscoveredNas && !hasRemoteReady && !manualMode) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = if (isGlass) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(18.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.4.dp)
                            Column(Modifier.weight(1f)) {
                                Text(bi("正在扫描局域网 NAS…", "Scanning LAN…"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text(
                                    bi("请确保手机和群晖连在同一个路由器下", "Make sure your phone and NAS share the same router"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            TextButton(onClick = { manualMode = true }) {
                                Text(bi("手动填写", "Manual"))
                            }
                        }
                    }
                }

                if (hasDiscoveredNas) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = if (isGlass) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(bi("已发现局域网群晖", "Discovered on LAN"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                IconButton(onClick = { scanTrigger++ }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Outlined.Refresh, contentDescription = bi("重新扫描", "Rescan"), modifier = Modifier.size(18.dp))
                                }
                            }
                            discoveredList.forEach { nas ->
                                val selected = !manualMode && lanHost == nas.host && lanPortText == nas.port.toString()
                                Surface(
                                    onClick = { selectNas(nas) },
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                                    border = if (selected) BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary) else null,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(Icons.Outlined.Dns, null, tint = MaterialTheme.colorScheme.primary)
                                        Column(Modifier.weight(1f)) {
                                            Text(nas.displayName.ifBlank { "Synology NAS" }, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                            Text("${nas.host}:${nas.port} · ${if (nas.useHttps) "HTTPS" else "HTTP"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        if (selected) {
                                            Text(
                                                bi("已发现", "Found"),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (LocalVisualStyle.current.isNeon) MaterialTheme.colorScheme.primary else Color(0xFF16A34A),
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }
                                }
                            }
                            TextButton(onClick = { manualMode = !manualMode }) {
                                Text(if (manualMode) bi("收起手动地址", "Hide manual entry") else bi("手动输入其他地址", "Enter another address manually"))
                            }
                        }
                    }
                }

                if ((!isScanning && !hasDiscoveredNas && !hasRemoteReady) || manualMode) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = if (isGlass) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    if (!hasDiscoveredNas && !isScanning) bi("未扫到设备，请手动输入地址", "No NAS found; enter address manually")
                                    else bi("手动输入群晖地址", "Enter NAS Address"),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(onClick = { manualMode = false; scanTrigger++ }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Outlined.Refresh, contentDescription = bi("重新扫描", "Rescan"), modifier = Modifier.size(18.dp))
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedTextField(
                                    value = lanHost,
                                    onValueChange = {
                                        lanHost = it
                                        endpointVerified = false
                                        probeFeedback = null
                                    },
                                    label = { Text(bi("局域网 IP / 域名", "LAN IP / Host")) },
                                    placeholder = { Text("192.168.1.100") },
                                    singleLine = true,
                                    modifier = Modifier.weight(2f)
                                )
                                OutlinedTextField(
                                    value = lanPortText,
                                    onValueChange = {
                                        lanPortText = it
                                        endpointVerified = false
                                        probeFeedback = null
                                    },
                                    label = { Text(bi("端口", "Port")) },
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
                                Text(bi("使用 HTTPS（推荐）", "Use HTTPS"), style = MaterialTheme.typography.bodyMedium)
                                Switch(
                                    checked = useHttps,
                                    onCheckedChange = {
                                        useHttps = it
                                        if (lanPortText == "5000" && it) lanPortText = "5001"
                                        if (lanPortText == "5001" && !it) lanPortText = "5000"
                                        endpointVerified = false
                                    }
                                )
                            }
                            FilledTonalButton(
                                enabled = !probingManual && !isBusy && lanHost.isNotBlank(),
                                onClick = {
                                    if (onProbeEndpoint == null) {
                                        endpointVerified = true
                                        manualMode = false
                                    } else {
                                        probingManual = true
                                        probeFeedback = null
                                        scope.launch {
                                            val err = onProbeEndpoint(buildProfile().copy(easyTier = EasyTierConfig(enabled = false)))
                                            probingManual = false
                                            if (err == null) {
                                                endpointVerified = true
                                                manualMode = false
                                                probeFeedback = bi("地址检测通过，请登录群晖账号", "NAS reachable. Enter your credentials below.")
                                            } else {
                                                endpointVerified = false
                                                probeFeedback = err
                                            }
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                if (probingManual) {
                                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Text(bi("正在检测连接…", "Testing connection…"))
                                } else {
                                    Text(bi("检测 NAS 地址并继续", "Test Address & Continue"))
                                }
                            }
                            probeFeedback?.let { msg ->
                                Text(
                                    msg,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (endpointVerified) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }

                if (hasRemoteReady) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Outlined.Hub, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                            Text(
                                bi("已导入 EasyTier 远程配置 ($etNasVirtualIp)", "EasyTier remote config loaded ($etNasVirtualIp)"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }

                if (canShowLoginForm) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = if (isGlass) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(bi("群晖账号登录", "Synology DSM Sign-In"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            OutlinedTextField(
                                value = username,
                                onValueChange = { username = it },
                                label = { Text(bi("群晖账号", "Username")) },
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
                                    { Text(bi("检测到密码首尾包含空格，将自动兼容重试", "Leading/trailing spaces detected; auto-retry enabled")) }
                                } else null,
                                visualTransformation = if (passwordVisible && password != initialProfile?.password) VisualTransformation.None else PasswordVisualTransformation(),
                                trailingIcon = {
                                    IconButton(
                                        onClick = { passwordVisible = !passwordVisible },
                                        enabled = password.isNotEmpty() && password != initialProfile?.password
                                    ) {
                                        Icon(
                                            if (passwordVisible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                            contentDescription = bi("显示/隐藏密码", "Toggle password visibility")
                                        )
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (hasRemoteReady) {
                                EasyTierDirectUplinkToggle(
                                    checked = currentBase.easyTier.directUplink,
                                    onCheckedChange = { direct ->
                                        currentBase = currentBase.copy(easyTier = currentBase.easyTier.copy(directUplink = direct))
                                    },
                                    enabled = !isBusy,
                                    isEasyTierConnected = false,
                                    activeTransport = null,
                                    showStatusChip = currentBase.easyTier.directUplink
                                )
                            }
                            Button(
                                onClick = { onSubmitLogin(buildProfile(), null, true) },
                                enabled = !isBusy && username.isNotBlank() && password.isNotEmpty(),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                if (isBusy) {
                                    CircularProgressIndicator(strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(bi("正在连接…", "Signing in…"))
                                } else {
                                    Text(if (isFirstTimeOnboarding) bi("连接并继续", "Connect & Continue") else bi("登录", "Sign In"))
                                }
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
                if (!importNotice.isNullOrBlank()) {
                    Text(importNotice!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
                if (!importError.isNullOrBlank()) {
                    Text(importError!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    TextButton(onClick = { showOutsideLanDialog = true }) {
                        Text(
                            bi("不在局域网内？", "Not on the local network?"),
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    if (onSavedAccounts != null) {
                        TextButton(onClick = onSavedAccounts, enabled = !isBusy) {
                            Text(bi("已保存的账号", "Saved accounts"), maxLines = 1, softWrap = false)
                        }
                    }
                    if (lanHost.isNotBlank() && !isBusy) {
                        TextButton(onClick = { showWake = true }) {
                            Text(bi("唤醒 NAS", "Wake NAS"), maxLines = 1, softWrap = false)
                        }
                    }
                }

                if (!isFirstTimeOnboarding || advancedExpanded) {
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { advancedExpanded = !advancedExpanded },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(bi("高级连接参数 / 导入", "Advanced / Import"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Icon(
                                    if (advancedExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                    contentDescription = bi("展开/收起", "Toggle")
                                )
                            }
                            AnimatedVisibility(visible = advancedExpanded) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(onClick = { importFileLauncher.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f)) {
                                            Icon(Icons.Outlined.FileOpen, null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text(bi("导入文件", "Import file"))
                                        }
                                        OutlinedButton(onClick = { pasteInput = ""; showPasteDialog = true }, modifier = Modifier.weight(1f)) {
                                            Icon(Icons.Outlined.ContentPaste, null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text(bi("粘贴分享码", "Paste code"))
                                        }
                                        IconButton(onClick = {
                                            clipboard.setText(AnnotatedString(ProfileImportParser.exportJson(buildProfile())))
                                            importNotice = bi("已复制 JSON 模板", "JSON template copied")
                                            importError = null
                                        }) {
                                            Icon(Icons.Outlined.ContentCopy, contentDescription = bi("复制模板", "Copy template"))
                                        }
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(bi("信任自签名证书（TOFU）", "Trust self-signed cert (TOFU)"))
                                        Switch(checked = trustSelfSigned, onCheckedChange = { trustSelfSigned = it })
                                    }
                                    if (currentBase.pinnedCertSha256.isNotBlank()) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            SelectionContainer(Modifier.weight(1f)) {
                                                Text(currentBase.pinnedCertSha256, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                                            }
                                            TextButton(onClick = {
                                                currentBase = currentBase.copy(pinnedCertSha256 = "")
                                                importNotice = bi("已清除旧证书指纹", "Cleared pinned cert")
                                            }) { Text(bi("重置", "Reset")) }
                                        }
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(bi("启用 EasyTier 远程通道", "Enable EasyTier"))
                                        Switch(checked = etEnabled, onCheckedChange = { etEnabled = it })
                                    }
                                    OutlinedTextField(etNetworkName, { etNetworkName = it }, label = { Text("network_name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                    OutlinedTextField(etNetworkSecret, { etNetworkSecret = it }, label = { Text("network_secret") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                    OutlinedTextField(etNasVirtualIp, { etNasVirtualIp = it }, label = { Text(bi("群晖虚拟 IP", "NAS Virtual IP")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                    OutlinedTextField(etPeersText, { etPeersText = it }, label = { Text(bi("中继节点 (每行一个)", "Peer Nodes")) }, minLines = 2, modifier = Modifier.fillMaxWidth())
                                    OutlinedTextField(etLocalIpv4, { etLocalIpv4 = it }, label = { Text(bi("本机虚拟 IP（可空）", "Local Virtual IP")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showOutsideLanDialog) {
        AlertDialog(
            onDismissRequest = { showOutsideLanDialog = false },
            title = { Text(bi("当前不在局域网内？", "Not on Your Home Network?")) },
            text = {
                Text(
                    bi(
                        "当您不在群晖所在的局域网内时，请找一位在局域网内的用户打开 SynoHub，在「工作台 → 网络调度」中复制 EasyTier 分享配置发给您；或者等到回到家里局域网内再进行配置。",
                        "Ask someone on the home network to open SynoHub → Workspace → Network Control, copy the EasyTier share configuration for you, or wait until you are back on your home Wi-Fi."
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showOutsideLanDialog = false
                    pasteInput = clipboard.getText()?.text.orEmpty()
                    showPasteDialog = true
                }) {
                    Text(bi("我已有配置，去粘贴", "Paste Share Config"))
                }
            },
            dismissButton = {
                TextButton(onClick = { showOutsideLanDialog = false }) {
                    Text(bi("知道了", "OK"))
                }
            }
        )
    }

    if (showPasteDialog) {
        AlertDialog(
            onDismissRequest = { showPasteDialog = false },
            title = { Text(bi("粘贴分享码或 EasyTier 配置", "Paste Share Code or Config")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        bi(
                            "支持家人分享码（synohub://join/...）、EasyTier 配置或 JSON",
                            "Supports synohub://join/... share codes, EasyTier TOML/YAML, or JSON"
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    TextButton(
                        onClick = {
                            val clip = clipboard.getText()?.text.orEmpty()
                            if (clip.isNotBlank()) pasteInput = clip
                        }
                    ) {
                        Text(bi("从剪贴板读取", "Read from clipboard"))
                    }
                    OutlinedTextField(
                        value = pasteInput,
                        onValueChange = { pasteInput = it },
                        placeholder = { Text(bi("在此粘贴分享码或配置…", "Paste share code or config…")) },
                        minLines = 4,
                        maxLines = 8,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { applyImportedText(pasteInput) }) {
                    Text(bi("解析并填入", "Apply"))
                }
            },
            dismissButton = {
                TextButton(onClick = { showPasteDialog = false }) { Text(bi("取消", "Cancel")) }
            }
        )
    }

    if (requireOtp) {
        val candidateProfile = buildProfile()
        val savedTotp = remember(candidateProfile, requireOtp) {
            savedTotpProvider?.invoke(candidateProfile)
        }
        var liveTotpMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(savedTotp, requireOtp) {
            while (savedTotp != null) {
                liveTotpMillis = System.currentTimeMillis()
                kotlinx.coroutines.delay(250L)
            }
        }
        val liveCode = remember(savedTotp, liveTotpMillis / 1000L) {
            savedTotp?.let { generateTotp(it, liveTotpMillis) }
        }
        AlertDialog(
            onDismissRequest = onDismissOtp,
            title = { Text(bi("二次验证 (OTP)", "Two-Factor Verification")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = otpCode,
                        onValueChange = { otpCode = it },
                        label = { Text(bi("6 位动态验证码", "6-digit code")) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true
                    )
                    if (liveCode != null) {
                        FilledTonalButton(
                            onClick = { otpCode = liveCode.code },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Outlined.Key, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                bi(
                                    "使用已存动态码（${liveCode.formatted()} · ${liveCode.remainingSeconds}s）",
                                    "Use saved OTP (${liveCode.formatted()} · ${liveCode.remainingSeconds}s)"
                                ),
                                maxLines = 1
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = rememberDevice, onCheckedChange = { rememberDevice = it })
                        Text(bi("记住此设备（下次切换网络免输验证码）", "Trust this device"))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { onSubmitLogin(buildProfile(), otpCode, rememberDevice) }) {
                    Text(bi("验证并登录", "Verify & Sign In"))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissOtp) { Text(bi("取消", "Cancel")) }
            }
        )
    }
}
