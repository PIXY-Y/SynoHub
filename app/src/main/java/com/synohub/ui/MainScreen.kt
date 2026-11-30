package com.synohub.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.synohub.AppContainer
import com.synohub.core.dsm.AppLanguage
import com.synohub.core.dsm.AppLocale
import com.synohub.core.dsm.ProfileImportParser
import com.synohub.core.dsm.ServerProfile
import com.synohub.core.dsm.bi
import com.synohub.core.network.ConnectionState
import com.synohub.core.network.EasyTierLinkStatus
import com.synohub.core.network.RouteMode
import com.synohub.core.network.RoutePreference
import com.synohub.feature.dashboard.DashboardScreen
import com.synohub.feature.dashboard.DashboardViewModel
import com.synohub.feature.downloads.TransfersScreen
import com.synohub.feature.dsmweb.ChatAvatarSheet
import com.synohub.feature.dsmweb.ChatUser
import com.synohub.feature.dsmweb.ChatUserAvatar
import com.synohub.feature.dsmweb.ChatViewModel
import com.synohub.core.network.openPhotoShareLink
import com.synohub.feature.dsmweb.DsmWebScreen
import com.synohub.feature.dsmweb.NativeChatScreen
import com.synohub.feature.files.FilesScreen
import com.synohub.feature.files.FilesViewModel
import com.synohub.feature.photos.PhotosScreen
import com.synohub.feature.photos.PhotosViewModel
import com.synohub.ui.theme.ThemeMode
import com.synohub.ui.theme.ThemeModeMenuButton
import kotlinx.coroutines.launch

enum class MainTab(
    val label: String,
    val labelEn: String,
    val unselectedIcon: ImageVector,
    val selectedIcon: ImageVector
) {
    DASHBOARD("状态", "Home", Icons.Outlined.Dashboard, Icons.Filled.Dashboard),
    FILES("文件", "Files", Icons.Outlined.Folder, Icons.Filled.Folder),
    PHOTOS("相册", "Photos", Icons.Outlined.PhotoLibrary, Icons.Filled.PhotoLibrary),
    CHAT("聊天", "Chat", Icons.AutoMirrored.Outlined.Chat, Icons.AutoMirrored.Filled.Chat);

    fun displayLabel(): String = bi(label, labelEn)
}

@Composable
fun MainScreen(
    container: AppContainer,
    profile: ServerProfile,
    sessionKey: String,
    themeMode: ThemeMode,
    onChangeThemeMode: (ThemeMode) -> Unit,
    appLanguage: AppLanguage,
    onChangeLanguage: (AppLanguage) -> Unit,
    syncBannerMessage: String?,
    isDetectingEasyTier: Boolean,
    easyTierDetectStatus: String?,
    onConsumeSyncBanner: () -> Unit,
    onAutoDetectEasyTier: () -> Unit,
    onChangeRoutePreference: (RoutePreference) -> Unit,
    onRedetectRoute: () -> Unit,
    onEditServer: () -> Unit,
    onLogout: () -> Unit
) {
    val isEnglish by AppLocale.isEnglishFlow.collectAsStateWithLifecycle()
    var currentTab by remember { mutableStateOf(MainTab.DASHBOARD) }
    var isInChatRoom by remember { mutableStateOf(false) }
    var showNetworkSheet by remember { mutableStateOf(false) }
    var showGlobalAvatarSheet by remember { mutableStateOf(false) }
    var showWorkspace by remember { mutableStateOf(false) }
    var showTransfers by remember { mutableStateOf(false) }
    var showLogoutConfirm by remember { mutableStateOf(false) }
    var showWake by remember { mutableStateOf(false) }
    var showPowerSchedule by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val uiScope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    LaunchedEffect(syncBannerMessage) {
        if (!syncBannerMessage.isNullOrBlank()) {
            snackbarHostState.showSnackbar(syncBannerMessage)
            onConsumeSyncBanner()
        }
    }

    LaunchedEffect(currentTab) {
        if (currentTab != MainTab.CHAT) {
            isInChatRoom = false
        }
    }

    val connectionState by container.router.state.collectAsStateWithLifecycle()
    val tunnelRunning by container.router.tunnelRunning.collectAsStateWithLifecycle()
    val tunnelLinkStatus by container.router.tunnelLinkStatus.collectAsStateWithLifecycle()
    val tunnelLogs by container.router.tunnelLogs.collectAsStateWithLifecycle()
    val sid by container.sessionManager.sid.collectAsStateWithLifecycle()
    val transferTasks by container.transferManager.tasks.collectAsStateWithLifecycle()
    val activeTransferCount = transferTasks.count { it.isActive }

    val dashboardVm: DashboardViewModel = viewModel(
        key = "$sessionKey:dashboard",
        factory = simpleFactory { DashboardViewModel(container.createDashboardRepository()) }
    )
    val filesVm: FilesViewModel = viewModel(
        key = "$sessionKey:files",
        factory = simpleFactory { FilesViewModel(container.createFilesRepository(), container.transferManager) }
    )
    val photosVm: PhotosViewModel = viewModel(
        key = "$sessionKey:photos",
        factory = simpleFactory { PhotosViewModel(container.createPhotosRepository(), container.transferManager) }
    )
    val chatVm: ChatViewModel = viewModel(
        key = "$sessionKey:chat",
        factory = simpleFactory { ChatViewModel(container.createChatRepository(), container.transferManager) }
    )
    val chatState by chatVm.uiState.collectAsStateWithLifecycle()
    val isChatInstalled = container.apiRegistry.hasApiPrefix("SYNO.Chat")
    val context = LocalContext.current

    val activeRoute = connectionState as? ConnectionState.Connected
    val activeBaseUrl = activeRoute?.baseUrl
    var wasConnected by remember(sessionKey) { mutableStateOf(false) }
    LaunchedEffect(activeBaseUrl) {
        dashboardVm.onRouteChanged(activeBaseUrl)
        if (activeBaseUrl == null) return@LaunchedEffect
        if (wasConnected || filesVm.uiState.value.error != null) filesVm.refresh()
        if (wasConnected || photosVm.uiState.value.error != null) photosVm.reload()
        if (wasConnected || chatVm.uiState.value.errorMessage != null) chatVm.refreshChannels()
        wasConnected = true
    }

    if (showWorkspace) {
        BackHandler { showWorkspace = false }
        Surface(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize().systemBarsPadding()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { showWorkspace = false }) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = bi("返回", "Back"))
                    }
                    Text(
                        bi("群晖工作台", "DSM Workspace"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    RouteStatusPill(
                        state = connectionState,
                        linkStatus = tunnelLinkStatus,
                        onClick = { showNetworkSheet = true }
                    )
                }
                HorizontalDivider()
                if (activeRoute == null) {
                    RouteUnavailable(connectionState, onRedetectRoute)
                } else {
                    DsmWebScreen(
                        baseUrl = activeRoute.baseUrl,
                        sid = sid,
                        trustSelfSigned = profile.trustSelfSigned,
                        pinnedCertSha256 = profile.pinnedCertSha256,
                        extraForwards = profile.easyTier.extraForwards,
                        resolveCustomPortUrl = { lanPort, forwardPort ->
                            val port = if (activeRoute.mode == RouteMode.LAN) lanPort else forwardPort
                            activeRoute.baseUrl.substringBeforeLast(':') + ":" + port
                        },
                        onOpenNetworkSettings = { showNetworkSheet = true },
                        modifier = Modifier.weight(1f).fillMaxWidth()
                    )
                }
            }
        }
    } else if (showTransfers) {
        BackHandler { showTransfers = false }
        Surface(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize().systemBarsPadding()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { showTransfers = false }) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = bi("返回", "Back"))
                    }
                    Text(
                        bi("传输队列", "Transfers"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                }
                HorizontalDivider()
                TransfersScreen(
                    transferManager = container.transferManager,
                    modifier = Modifier.weight(1f).fillMaxWidth()
                )
            }
        }
    } else {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                Surface(color = MaterialTheme.colorScheme.surface) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .statusBarsPadding()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                profile.name.ifBlank { "SynoHub" },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(end = 6.dp)
                            )
                            ThemeModeMenuButton(
                                themeMode = themeMode,
                                onChangeThemeMode = onChangeThemeMode,
                                appLanguage = appLanguage,
                                onChangeLanguage = onChangeLanguage,
                                modifier = Modifier.size(38.dp)
                            )
                            IconButton(
                                onClick = { showTransfers = true },
                                modifier = Modifier.size(38.dp)
                            ) {
                                if (activeTransferCount > 0) {
                                    BadgedBox(
                                        badge = { Badge { Text(activeTransferCount.toString()) } }
                                    ) {
                                        Icon(
                                            Icons.Outlined.SwapVert,
                                            contentDescription = "传输",
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                } else {
                                    Icon(
                                        Icons.Outlined.SwapVert,
                                        contentDescription = "传输",
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            IconButton(
                                onClick = { showWorkspace = true },
                                modifier = Modifier.size(38.dp)
                            ) {
                                Icon(
                                    Icons.Outlined.Apps,
                                    contentDescription = "工作台",
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Spacer(Modifier.width(4.dp))
                            RouteStatusPill(
                                state = connectionState,
                                linkStatus = tunnelLinkStatus,
                                onClick = { showNetworkSheet = true }
                            )
                            Spacer(Modifier.width(2.dp))
                            IconButton(
                                onClick = { showLogoutConfirm = true },
                                modifier = Modifier.size(38.dp)
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Outlined.Logout,
                                    contentDescription = "退出登录",
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    }
                }
            },
            bottomBar = {
                if (activeBaseUrl == null || !(currentTab == MainTab.CHAT && isInChatRoom)) {
                    Column {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface,
                            tonalElevation = 0.dp
                        ) {
                            MainTab.entries.forEach { tab ->
                                val selected = currentTab == tab
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { currentTab = tab },
                                    icon = {
                                        Icon(
                                            if (selected) tab.selectedIcon else tab.unselectedIcon,
                                            contentDescription = tab.displayLabel()
                                        )
                                    },
                                    label = { Text(tab.displayLabel()) }
                                )
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
            ) {
                when {
                    currentTab == MainTab.DASHBOARD -> DashboardScreen(
                        viewModel = dashboardVm,
                        routeMode = activeRoute?.mode,
                        onNavigateToFiles = { currentTab = MainTab.FILES },
                        onNavigateToPhotos = { currentTab = MainTab.PHOTOS },
                        onNavigateToDownloads = { showTransfers = true },
                        onNavigateToDsmWeb = { showWorkspace = true },
                        onOpenNetworkControl = { showNetworkSheet = true },
                        onWake = { showWake = true },
                        onSchedule = { showPowerSchedule = true },
                        onReconnect = onRedetectRoute
                    )
                    activeBaseUrl == null -> RouteUnavailable(connectionState, onRedetectRoute)
                    currentTab == MainTab.FILES -> FilesScreen(
                        baseUrl = activeBaseUrl,
                        viewModel = filesVm,
                        imageLoader = container.imageLoader
                    )
                    currentTab == MainTab.PHOTOS -> PhotosScreen(
                        baseUrl = activeBaseUrl,
                        viewModel = photosVm,
                        imageLoader = container.imageLoader
                    )
                    else -> NativeChatScreen(
                        viewModel = chatVm,
                        imageLoader = container.imageLoader,
                        baseUrl = activeBaseUrl,
                        sid = sid,
                        trustSelfSigned = profile.trustSelfSigned,
                        pinnedCertSha256 = profile.pinnedCertSha256,
                        isChatInstalled = isChatInstalled,
                        resolvePhotoShare = { link -> profile.toNetworkConfig().openPhotoShareLink(activeBaseUrl, link) },
                        onOpenWorkspace = { showWorkspace = true },
                        onInRoomChanged = { inRoom -> isInChatRoom = inRoom }
                    )
                }
            }
        }
    }

    if (showWake) WakeNasDialog(profile.lanHost) { showWake = false }
    if (showPowerSchedule) {
        val schedule = remember(container) { com.synohub.feature.dashboard.DashboardPowerSchedule(container.dsmClient) }
        com.synohub.feature.dashboard.PowerScheduleDialog(schedule) { showPowerSchedule = false }
    }
    if (showLogoutConfirm) {
        AlertDialog(
            onDismissRequest = { showLogoutConfirm = false },
            title = { Text(bi("确认退出登录？", "Sign Out?")) },
            text = {
                Text(
                    bi(
                        "退出后将清除本机保存的密码和登录态（当前账号：${profile.username}），并返回登录页。",
                        "Saved password and session for ${profile.username} will be cleared from this device."
                    )
                )
            },
            confirmButton = {
                Button(onClick = {
                    showLogoutConfirm = false
                    onLogout()
                }) {
                    Text(bi("退出登录", "Sign Out"))
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutConfirm = false }) {
                    Text(bi("取消", "Cancel"))
                }
            }
        )
    }

    if (showNetworkSheet) {
        val me = if (isChatInstalled) chatState.currentUser else null
        NetworkControlSheet(
            profile = profile,
            themeMode = themeMode,
            onChangeThemeMode = onChangeThemeMode,
            appLanguage = appLanguage,
            onChangeLanguage = onChangeLanguage,
            currentChatUser = me,
            currentAvatarUrl = if (me != null && activeBaseUrl != null) chatVm.avatarUrl(me, activeBaseUrl) else null,
            imageLoader = container.imageLoader,
            onOpenChangeAvatar = {
                showNetworkSheet = false
                showGlobalAvatarSheet = true
            },
            connectionState = connectionState,
            tunnelRunning = tunnelRunning,
            tunnelLinkStatus = tunnelLinkStatus,
            tunnelLogs = tunnelLogs,
            isDetectingEasyTier = isDetectingEasyTier,
            easyTierDetectStatus = easyTierDetectStatus,
            onAutoDetectEasyTier = onAutoDetectEasyTier,
            onCopyFamilyInvite = {
                val inviteText = "打开 SynoHub，点「一键粘贴家人分享码」即可连回家里群晖：\n${ProfileImportParser.exportFamilyInvite(profile)}"
                clipboard.setText(AnnotatedString(inviteText))
                uiScope.launch {
                    snackbarHostState.showSnackbar("已复制家人分享码（不含密码），直接微信发给家人即可")
                }
            },
            onChangeRoutePreference = onChangeRoutePreference,
            onRedetect = onRedetectRoute,
            onEditServer = {
                showNetworkSheet = false
                onEditServer()
            },
            onLogout = {
                showNetworkSheet = false
                showLogoutConfirm = true
            },
            onDismiss = { showNetworkSheet = false }
        )
    }

    if (showGlobalAvatarSheet) {
        val me = chatState.currentUser
        val url = activeBaseUrl
        if (me != null && url != null) {
            ChatAvatarSheet(
                user = me,
                avatarUrl = chatVm.avatarUrl(me, url, size = "L"),
                imageLoader = container.imageLoader,
                isUpdating = chatState.isUpdatingAvatar,
                errorMessage = chatState.errorMessage,
                onUploadAvatar = { uri -> chatVm.updateMyAvatar(context, uri) },
                onRemoveAvatar = { chatVm.removeMyAvatar() },
                onDismiss = { showGlobalAvatarSheet = false }
            )
        }
    }
}

@Composable
private fun RouteUnavailable(state: ConnectionState, onRetry: () -> Unit) {
    Box(Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (state is ConnectionState.Probing) {
                CircularProgressIndicator(modifier = Modifier.size(34.dp))
                Text(
                    state.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            } else {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
                    modifier = Modifier.size(56.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Outlined.CloudOff,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }
                Text(
                    bi("尚未连接群晖", "Not Connected to NAS"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    (state as? ConnectionState.Error)?.message ?: bi("请检查局域网或 EasyTier 隧道连接状态", "Check LAN or EasyTier tunnel connection"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(4.dp))
                FilledTonalButton(onClick = onRetry) {
                    Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(bi("重新连接", "Reconnect"))
                }
            }
        }
    }
}

@Composable
private fun RouteStatusPill(
    state: ConnectionState,
    linkStatus: EasyTierLinkStatus,
    onClick: () -> Unit
) {
    val (dotColor, text) = when (state) {
        is ConnectionState.Connected -> when (state.mode) {
            RouteMode.LAN -> Color(0xFF16A34A) to bi("局域网", "LAN") + " · ${state.latencyMs}ms"
            RouteMode.EASYTIER -> when (linkStatus) {
                is EasyTierLinkStatus.P2P -> Color(0xFF16A34A) to "ET P2P · ${state.latencyMs}ms"
                is EasyTierLinkStatus.Relay -> Color(0xFFD97706) to bi("ET 中转", "ET Relay") + " · ${state.latencyMs}ms"
                else -> Color(0xFF2563EB) to "EasyTier · ${state.latencyMs}ms"
            }
        }
        is ConnectionState.Probing -> Color(0xFFD97706) to bi("探测中...", "Probing...")
        is ConnectionState.Error -> Color(0xFFDC2626) to bi("连接异常", "Error")
        ConnectionState.Disconnected -> Color(0xFF64748B) to bi("未连接", "Offline")
    }

    Surface(
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Spacer(Modifier.width(5.dp))
            Text(text, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Medium)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NetworkControlSheet(
    profile: ServerProfile,
    themeMode: ThemeMode,
    onChangeThemeMode: (ThemeMode) -> Unit,
    appLanguage: AppLanguage,
    onChangeLanguage: (AppLanguage) -> Unit,
    currentChatUser: ChatUser?,
    currentAvatarUrl: String?,
    imageLoader: coil.ImageLoader,
    onOpenChangeAvatar: () -> Unit,
    connectionState: ConnectionState,
    tunnelRunning: Boolean,
    tunnelLinkStatus: EasyTierLinkStatus,
    tunnelLogs: List<String>,
    isDetectingEasyTier: Boolean,
    easyTierDetectStatus: String?,
    onAutoDetectEasyTier: () -> Unit,
    onCopyFamilyInvite: () -> Unit,
    onChangeRoutePreference: (RoutePreference) -> Unit,
    onRedetect: () -> Unit,
    onEditServer: () -> Unit,
    onLogout: () -> Unit,
    onDismiss: () -> Unit
) {
    var copiedInlineNotice by remember { mutableStateOf(false) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(bi("连接与 EasyTier 调度", "Connection & EasyTier"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)

            val detail = when (connectionState) {
                is ConnectionState.Connected -> bi("当前路径: ", "Route: ") + "${connectionState.baseUrl} (${connectionState.latencyMs}ms)"
                is ConnectionState.Probing -> connectionState.message
                is ConnectionState.Error -> bi("错误: ", "Error: ") + connectionState.message
                ConnectionState.Disconnected -> bi("尚未建立连接", "Disconnected")
            }
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            val options = listOf(
                RoutePreference.AUTO to bi("自动切换", "Auto"),
                RoutePreference.LAN_ONLY to bi("仅局域网", "LAN Only"),
                RoutePreference.EASYTIER_ONLY to bi("仅 EasyTier", "EasyTier")
            )
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                options.forEachIndexed { idx, (pref, label) ->
                    SegmentedButton(
                        selected = profile.routePreference == pref,
                        onClick = { onChangeRoutePreference(pref) },
                        shape = SegmentedButtonDefaults.itemShape(idx, options.size)
                    ) {
                        Text(label)
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(bi("外观主题", "Appearance"), style = MaterialTheme.typography.labelLarge)
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    ThemeMode.entries.forEachIndexed { idx, mode ->
                        SegmentedButton(
                            selected = themeMode == mode,
                            onClick = { onChangeThemeMode(mode) },
                            shape = SegmentedButtonDefaults.itemShape(idx, ThemeMode.entries.size)
                        ) {
                            Text(mode.displayLabel())
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(bi("界面语言", "Language"), style = MaterialTheme.typography.labelLarge)
                val langOptions = listOf(
                    AppLanguage.SYSTEM to bi("跟随系统", "System"),
                    AppLanguage.ZH to "中文",
                    AppLanguage.EN to "English"
                )
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    langOptions.forEachIndexed { idx, (lang, label) ->
                        SegmentedButton(
                            selected = appLanguage == lang,
                            onClick = { onChangeLanguage(lang) },
                            shape = SegmentedButtonDefaults.itemShape(idx, langOptions.size)
                        ) {
                            Text(label)
                        }
                    }
                }
            }

            if (currentChatUser != null) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ChatUserAvatar(
                            user = currentChatUser,
                            avatarUrl = currentAvatarUrl,
                            imageLoader = imageLoader,
                            sizeDp = 38
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                currentChatUser.displayName,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "@${currentChatUser.username}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        OutlinedButton(onClick = onOpenChangeAvatar) {
                            Text(bi("更换头像", "Change Avatar"))
                        }
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = onRedetect, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Outlined.Refresh, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(bi("重新探测路线", "Probe Route"))
                }
                OutlinedButton(onClick = onEditServer, modifier = Modifier.weight(1f)) {
                    Text(bi("修改配置", "Edit Server"))
                }
            }

            OutlinedButton(
                onClick = onAutoDetectEasyTier,
                enabled = connectionState is ConnectionState.Connected && !isDetectingEasyTier,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (isDetectingEasyTier) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(bi("正在读取群晖 EasyTier...", "Reading NAS EasyTier..."))
                } else {
                    Text(bi("从群晖自动读取 EasyTier 配置", "Auto-detect EasyTier from NAS"))
                }
            }

            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val summary = if (profile.easyTier.isConfigured()) {
                        "EasyTier 已就绪：${profile.easyTier.networkName} → ${profile.easyTier.nasVirtualIp}:${profile.easyTier.nasPort}"
                    } else {
                        "EasyTier 尚未配置完成"
                    }
                    Text(
                        summary,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (profile.easyTier.isConfigured()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (!easyTierDetectStatus.isNullOrBlank()) {
                        Text(
                            easyTierDetectStatus,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (profile.easyTier.isConfigured()) {
                Button(
                    onClick = {
                        copiedInlineNotice = true
                        onCopyFamilyInvite()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("复制分享码给家人（不含密码）")
                }
                if (copiedInlineNotice) {
                    Text(
                        "已复制到剪贴板，直接微信发给家人即可！",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            val linkSummary = when {
                !tunnelRunning -> "已休眠"
                tunnelLinkStatus is EasyTierLinkStatus.P2P -> "P2P 直连 (${tunnelLinkStatus.protocol}) · no-tun 端口转发"
                tunnelLinkStatus is EasyTierLinkStatus.Relay -> "中转转发 (${tunnelLinkStatus.protocol}) · no-tun 端口转发"
                else -> "运行中 (${tunnelLinkStatus.shortLabel()}) · no-tun 端口转发"
            }
            Text(
                "EasyTier 内核状态: $linkSummary",
                style = MaterialTheme.typography.labelLarge,
                color = when {
                    tunnelRunning && tunnelLinkStatus is EasyTierLinkStatus.P2P -> Color(0xFF16A34A)
                    tunnelRunning && tunnelLinkStatus is EasyTierLinkStatus.Relay -> Color(0xFFD97706)
                    else -> MaterialTheme.colorScheme.onSurface
                }
            )
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(130.dp)
            ) {
                if (tunnelLogs.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("暂无 EasyTier 日志", style = MaterialTheme.typography.labelSmall)
                    }
                } else {
                    LazyColumn(modifier = Modifier.padding(8.dp)) {
                        items(tunnelLogs) { line ->
                            Text(
                                line,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }

            TextButton(onClick = onLogout, modifier = Modifier.align(Alignment.End)) {
                Text(bi("退出登录", "Sign Out"), color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

private inline fun <reified T : ViewModel> simpleFactory(crossinline creator: () -> T): ViewModelProvider.Factory =
    object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <VM : ViewModel> create(modelClass: Class<VM>): VM = creator() as VM
    }
