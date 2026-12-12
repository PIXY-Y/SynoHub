package com.synohub.ui

import com.synohub.feature.files.hasUsablePairing
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Downloading
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material.icons.outlined.ManageAccounts
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.synohub.AppContainer
import com.synohub.core.player.GlassToastPill
import com.synohub.uploadToNas
import com.synohub.core.dsm.AppLanguage
import com.synohub.core.dsm.AppLocale
import com.synohub.core.dsm.AppVisualState
import com.synohub.core.dsm.FirstVisitGuide
import com.synohub.core.dsm.NeonTokens
import com.synohub.core.dsm.OperationSource
import com.synohub.core.dsm.ProfileImportParser
import com.synohub.core.dsm.ServerProfile
import com.synohub.core.dsm.TransferDirection
import com.synohub.core.dsm.TransferTask
import com.synohub.core.dsm.VisualStyle
import com.synohub.core.dsm.bi
import com.synohub.core.dsm.liveSpeedLabel
import com.synohub.ui.theme.LiveNeonNixiePreview
import com.synohub.core.dsm.storageNamespace
import com.synohub.core.network.CONNECT_BOOTSTRAP_PEERS
import com.synohub.core.network.ConnectionState
import com.synohub.core.network.EasyTierLinkStatus
import com.synohub.core.network.EasyTierPeerProber
import com.synohub.core.network.EasyTierUplinkTransport
import com.synohub.core.network.PeerProbeResult
import com.synohub.core.network.RECOMMENDED_EASYTIER_PEERS
import com.synohub.core.network.RouteMode
import com.synohub.core.network.RoutePreference
import com.synohub.core.network.openPhotoShareLink
import com.synohub.feature.dashboard.DashboardScreen
import com.synohub.feature.dashboard.DashboardViewModel
import com.synohub.feature.downloads.TransferSection
import com.synohub.feature.downloads.TransfersScreen
import com.synohub.feature.dsmweb.ChatAvatarSheet
import com.synohub.feature.dsmweb.ChatUser
import com.synohub.feature.dsmweb.ChatUserAvatar
import com.synohub.feature.dsmweb.ChatViewModel
import com.synohub.feature.dsmweb.DsmWebScreen
import com.synohub.feature.dsmweb.NativeChatScreen
import com.synohub.feature.files.FilesScreen
import com.synohub.feature.files.FilesViewModel
import com.synohub.feature.files.btInstalledState
import com.synohub.feature.photos.PhotosScreen
import com.synohub.feature.photos.PhotosViewModel
import com.synohub.ui.theme.LiveGlassOpacityPreview
import com.synohub.ui.theme.LocalGlassOpacity
import com.synohub.ui.theme.LocalVisualStyle
import com.synohub.ui.theme.ThemeMode
import dev.chrisbanes.haze.HazeDefaults
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeChild
import dev.chrisbanes.haze.haze
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

enum class MainTab(
    val label: String,
    val labelEn: String,
    val unselectedIcon: ImageVector,
    val selectedIcon: ImageVector
) {
    DASHBOARD("状态", "Home", Icons.Outlined.Dashboard, Icons.Filled.Dashboard),
    FILES("文件", "Files", Icons.Outlined.Folder, Icons.Filled.Folder),
    PHOTOS("相册", "Photos", Icons.Outlined.PhotoLibrary, Icons.Filled.PhotoLibrary),
    CHAT("聊天", "Chat", Icons.AutoMirrored.Outlined.Chat, Icons.AutoMirrored.Filled.Chat),
    TRANSFERS("传输", "Transfers", Icons.Outlined.SwapVert, Icons.Outlined.SwapVert),
    CLOUD_SYNC("网盘同步", "Cloud sync", Icons.Outlined.CloudSync, Icons.Outlined.CloudSync),
    BT("BT 下载", "BT", Icons.Outlined.Downloading, Icons.Outlined.Downloading),
    RECYCLE("回收站", "Recycle bin", Icons.Outlined.DeleteOutline, Icons.Outlined.DeleteOutline),
    ACCOUNTS("账号管理", "Accounts", Icons.Outlined.ManageAccounts, Icons.Outlined.ManageAccounts);

    fun displayLabel(): String = bi(label, labelEn)
}

@OptIn(ExperimentalMaterial3Api::class)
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
    onDirectUplinkChange: (Boolean) -> Unit,
    onUpdateEasyTierPeers: (List<String>) -> Unit = {},
    onRedetectRoute: () -> Unit,
    onEditServer: () -> Unit,
    onLogout: () -> Unit,
    cloudSyncContent: @Composable ((OperationSource) -> Unit, () -> Unit) -> Unit,
    accountsContent: @Composable () -> Unit,
    filesCloudUploadContent: (@Composable (List<String>, () -> Unit, () -> Unit) -> Unit)? = null,
    incomingFiles: com.synohub.IncomingFiles? = null,
    onClearIncoming: () -> Unit = {},
    visualStyle: VisualStyle = LocalVisualStyle.current,
    onChangeVisualStyle: (VisualStyle) -> Unit = {},
    glassOpacity: Float = LocalGlassOpacity.current,
    onChangeGlassOpacity: (Float) -> Unit = {},
    showInteractiveTourOnStart: Boolean = false
) {
    val isEnglish by AppLocale.isEnglishFlow.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val isExpanded = screenWidthDp >= 600
    val dockPrefs = remember(context) { context.getSharedPreferences("synohub_dock", 0) }
    var dock by remember(dockPrefs) { mutableStateOf(DockLayout.decode(dockPrefs.getString("order", null))) }
    var currentTab by rememberSaveable { mutableStateOf(dock.tabs.first()) }
    var filesToCloud by remember(sessionKey) { mutableStateOf(emptyList<String>()) }
    var editDock by remember { mutableStateOf(false) }
    var isInChatRoom by remember { mutableStateOf(false) }
    var inSelectionMode by remember(currentTab) { mutableStateOf(false) }
    var showNetworkSheet by remember { mutableStateOf(false) }
    var showConnectSetup by remember { mutableStateOf(false) }
    var showGlobalAvatarSheet by remember { mutableStateOf(false) }
    var showWorkspace by remember { mutableStateOf(false) }
    var workspaceReturn by rememberSaveable { mutableStateOf<MainTab?>(null) }
    var transferReturn by rememberSaveable { mutableStateOf<MainTab?>(null) }
    var recycleReturn by rememberSaveable { mutableStateOf<MainTab?>(null) }
    var transferSection by rememberSaveable { mutableStateOf(TransferSection.NAS) }
    var hasRecycleBadgeDot by remember(sessionKey) { mutableStateOf(false) }
    LaunchedEffect(incomingFiles) {
        if (incomingFiles != null) {
            showWorkspace = false
            filesToCloud = emptyList()
            if (incomingFiles.isTorrent) {
                currentTab = MainTab.BT
                transferReturn = null
                recycleReturn = null
                workspaceReturn = null
            }
        }
    }
    val tabState = rememberSaveableStateHolder()
    fun openTransfers(section: TransferSection) {
        transferSection = section
        if (currentTab != MainTab.TRANSFERS && currentTab != MainTab.RECYCLE) transferReturn = currentTab
        else if (currentTab == MainTab.RECYCLE && transferReturn == null) transferReturn = recycleReturn ?: dock.tabs.first()
        recycleReturn = null
        currentTab = MainTab.TRANSFERS
    }
    fun closeTransfers() {
        currentTab = transferReturn ?: dock.tabs.first()
        transferReturn = null
    }
    fun openRecycle() {
        hasRecycleBadgeDot = false
        if (currentTab != MainTab.RECYCLE && currentTab != MainTab.TRANSFERS) recycleReturn = currentTab
        else if (currentTab == MainTab.TRANSFERS && recycleReturn == null) recycleReturn = transferReturn ?: dock.tabs.first()
        transferReturn = null
        currentTab = MainTab.RECYCLE
    }
    fun closeRecycle() {
        currentTab = recycleReturn ?: dock.tabs.first()
        recycleReturn = null
    }
    fun selectDockTab(tab: MainTab) {
        workspaceReturn = null
        transferReturn = null
        recycleReturn = null
        currentTab = tab
    }
    var showLogoutConfirm by remember { mutableStateOf(false) }
    var showWake by remember { mutableStateOf(false) }
    var marketOrigin by remember(sessionKey) { mutableStateOf<String?>(null) }
    var showHardware by remember { mutableStateOf(false) }
    var showPowerSchedule by remember { mutableStateOf(false) }
    var showAppSettingsSheet by remember { mutableStateOf(false) }
    val coachRegistry = remember { CoachMarkRegistry() }
    val tourSteps = remember(isEnglish) {
        listOf(
            CoachStep(
                id = "dock",
                targetId = "dock_bar",
                title = bi("悬浮 Dock 与手势操作", "Floating Dock & Gestures"),
                body = bi(
                    "底部保留最常用的「状态」「文件」「相册」，切换丝滑。在文件和相册网格中长按不放并滑动即可连续多选，相册还支持双指捏合缩放每行张数。",
                    "Keep Home, Files, and Photos right under your thumb. In Files & Photos grids, long-press and drag to multi-select, or pinch in Photos to resize grid columns."
                )
            ),
            CoachStep(
                id = "route_pill",
                targetId = "route_status_pill",
                title = bi("实时线路与直走开关", "Live Route & Direct Uplink"),
                body = bi(
                    "这里区分显示「局域网 / P2P / 中转」与延迟。点开可切换网络模式，或按需启用「仅 EasyTier 直走 Wi-Fi 或移动数据」（不会影响其他流量）。",
                    "Shows LAN, P2P, or Relay latency. Tap to open Network Scheduling and optionally let only EasyTier bypass to Wi-Fi or mobile data."
                )
            ),
            CoachStep(
                id = "recycle",
                targetId = "btn_recycle",
                title = bi("文件与相册共用回收站", "Shared Recycle Bin"),
                body = bi(
                    "文件和相册共用同一个回收站开关。开启时删除直接入站；列表显示完整原路径，可分别恢复到各自原目录。",
                    "Files and Photos share one Recycle Bin toggle. Deleted items show their original folder path so similarly named files restore accurately."
                )
            ),
            CoachStep(
                id = "transfers",
                targetId = "btn_transfers",
                title = bi("传输中心与红点提醒", "Transfer Center & Badge"),
                body = bi(
                    "手机上传下载、网盘互传和 BT 任务都在这里，支持全部暂停／继续；发起传输时会收进右上角并亮起小红点。",
                    "Uploads, downloads, cloud transfers, and BT live here with Pause/Resume All. Active transfers animate into the top-right icon with a subtle red dot."
                )
            ),
            CoachStep(
                id = "workspace_entry",
                targetId = "btn_workspace",
                title = bi("群晖工作台与设置", "Workspace & Settings"),
                body = bi(
                    "点右上角按钮可进入工作台，集成套件中心、DSM 桌面、聊天、网盘、外观主题与 Dock 定制。",
                    "Tap the top-right settings button to open Workspace for Packages, DSM desktop, Cloud Drives, Appearance, and Dock layout."
                )
            ),
            CoachStep(
                id = "edit_dock",
                targetId = "btn_edit_dock",
                title = bi("自定义底部栏按钮", "Customize Your Dock"),
                body = bi("可以把聊天、网盘同步、BT 下载或账号管理按需固定到底部栏，也能随时调整显示顺序。", "Pin Chat, Cloud Sync, BT, or Accounts to the Dock and reorder tabs anytime."),
                requiresWorkspaceOpen = true
            ),
            CoachStep(
                id = "app_settings",
                targetId = "card_app_settings",
                title = bi("氖气辉光与液态玻璃", "Neon Nixie & Liquid Glass"),
                body = bi(
                    "点这里切换新版「氖气辉光」单色暗夜主题与「液态玻璃」双色通透主题，或随时重看本新手指引。",
                    "Switch between the new Neon Nixie monochrome obsidian theme and Liquid Glass, or replay this interactive guide anytime."
                ),
                requiresWorkspaceOpen = true
            )
        )
    }
    var activeTourStep by remember(sessionKey, showInteractiveTourOnStart) {
        mutableStateOf(
            if (showInteractiveTourOnStart && FirstVisitGuide.isPending(context, FirstVisitGuide.KEY_SPOTLIGHT_TOUR_V2)) 0
            else null
        )
    }
    LaunchedEffect(activeTourStep) {
        activeTourStep?.let { idx ->
            val needWorkspace = tourSteps.getOrNull(idx)?.requiresWorkspaceOpen == true
            if (showWorkspace != needWorkspace) {
                showWorkspace = needWorkspace
            }
        }
    }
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
    var rootSize by remember { mutableStateOf(IntSize.Zero) }
    var transferBtnCenter by remember { mutableStateOf<Offset?>(null) }
    var seenTransferIds by remember(sessionKey) { mutableStateOf<Set<String>?>(null) }
    var flySeq by remember { mutableLongStateOf(0L) }
    var activeFlyToken by remember { mutableStateOf<TransferFlyToken?>(null) }
    var badgePulseTrigger by remember { mutableLongStateOf(0L) }
    val badgeScale = remember { Animatable(1f) }
    var recycleBtnCenter by remember { mutableStateOf<Offset?>(null) }
    var recycleFlySeq by remember { mutableLongStateOf(0L) }
    var activeRecycleFlyToken by remember { mutableStateOf<Long?>(null) }
    var recycleBadgePulseTrigger by remember { mutableLongStateOf(0L) }
    val recycleBadgeScale = remember { Animatable(1f) }
    fun triggerRecycleFly() {
        if (currentTab == MainTab.RECYCLE) return
        if (!showWorkspace) {
            recycleFlySeq += 1L
            activeRecycleFlyToken = recycleFlySeq
        } else {
            hasRecycleBadgeDot = true
            recycleBadgePulseTrigger += 1L
        }
    }
    LaunchedEffect(transferTasks) {
        val currentIds = transferTasks.mapTo(HashSet()) { it.id }
        val prev = seenTransferIds
        if (prev != null) {
            val newlyAdded = transferTasks.firstOrNull { it.id !in prev && it.isActive }
            if (newlyAdded != null && currentTab != MainTab.TRANSFERS && !showWorkspace) {
                flySeq += 1L
                activeFlyToken = TransferFlyToken(flySeq, newlyAdded.direction)
            }
        }
        seenTransferIds = currentIds
    }
    LaunchedEffect(badgePulseTrigger) {
        if (badgePulseTrigger > 0L) {
            badgeScale.snapTo(1f)
            badgeScale.animateTo(1.22f, tween(110, easing = FastOutSlowInEasing))
            badgeScale.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium))
        }
    }
    LaunchedEffect(recycleBadgePulseTrigger) {
        if (recycleBadgePulseTrigger > 0L) {
            recycleBadgeScale.snapTo(1f)
            recycleBadgeScale.animateTo(1.25f, tween(110, easing = FastOutSlowInEasing))
            recycleBadgeScale.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium))
        }
    }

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
        factory = simpleFactory {
            val repository = container.createPhotosRepository()
            PhotosViewModel(repository, container.transferManager) {
                container.dsmClient.sessionManager.gatewayAccountScope()?.let { owner ->
                    com.synohub.feature.files.RecyclePreference.isEnabled(context.applicationContext, owner)
                } == true
            }
        }
    )
    LaunchedEffect(filesVm) {
        filesVm.recycleEvents.collect { triggerRecycleFly() }
    }
    LaunchedEffect(photosVm) {
        photosVm.recycleEvents.collect { triggerRecycleFly() }
    }
    val chatVm: ChatViewModel = viewModel(
        key = "$sessionKey:chat",
        factory = simpleFactory { ChatViewModel(container.createChatRepository(), container.transferManager) }
    )
    val chatState by chatVm.uiState.collectAsStateWithLifecycle()
    var isChatInstalled by remember(sessionKey) { mutableStateOf(container.apiRegistry.hasApiPrefix("SYNO.Chat")) }

    val activeRoute = connectionState as? ConnectionState.Connected
    val activeBaseUrl = activeRoute?.baseUrl
    val btVm: com.synohub.feature.downloads.DownloadsViewModel = viewModel(
        key = "$sessionKey:bt", factory = simpleFactory {
            com.synohub.feature.downloads.DownloadsViewModel(com.synohub.feature.downloads.BtPackageRepository(container.dsmClient),
                container.transferManager.operations, profile.storageNamespace(), container.dsmClient::btInstalledState)
        })
    val showBtProgress = currentTab == MainTab.BT || (currentTab == MainTab.TRANSFERS && transferSection == TransferSection.BT)
    LaunchedEffect(btVm, activeBaseUrl, showBtProgress) {
        if (activeBaseUrl != null && showBtProgress) btVm.observeWhileVisible()
    }
    var wasConnected by remember(sessionKey) { mutableStateOf(false) }
    LaunchedEffect(activeBaseUrl) {
        dashboardVm.onRouteChanged(activeBaseUrl)
        if (activeBaseUrl == null) return@LaunchedEffect
        if (wasConnected || filesVm.uiState.value.error != null) filesVm.refresh()
        if (wasConnected || photosVm.uiState.value.error != null) photosVm.reload()
        if (wasConnected || chatVm.uiState.value.errorMessage != null) chatVm.refreshChannels()
        wasConnected = true
    }

    BackHandler(enabled = !showWorkspace && transferReturn == null && recycleReturn == null && workspaceReturn != null) {
        currentTab = workspaceReturn ?: dock.tabs.first()
        workspaceReturn = null
        showWorkspace = true
    }
    BackHandler(enabled = !showWorkspace && currentTab == MainTab.TRANSFERS && transferReturn != null) { closeTransfers() }
    BackHandler(enabled = !showWorkspace && currentTab == MainTab.RECYCLE && recycleReturn != null) { closeRecycle() }
    if (marketOrigin != null) {
        BackHandler { marketOrigin = null }
        val origin = activeBaseUrl
        if (origin == null) {
            Column(Modifier.fillMaxSize().systemBarsPadding()) {
                TextButton({marketOrigin=null}) { Text(bi("返回","Back")) }
                RouteUnavailable(connectionState, onRedetectRoute)
            }
        } else key(origin, sessionKey) {
            com.synohub.feature.files.DsmPackageCenterScreen(container.dsmClient, origin, marketOrigin=="chat",
                onBack={marketOrigin=null}, onSwitchAccount={marketOrigin=null;showWorkspace=false;currentTab=MainTab.ACCOUNTS},
                onChanged={id ->
                    if(id=="Chat") {
                        container.sessionManager.ensureApiRegistry(force=true)
                        isChatInstalled=container.apiRegistry.hasApiPrefix("SYNO.Chat")
                        if(isChatInstalled) chatVm.refreshChannels()
                    }
                })
        }
        return
    }
    Box(Modifier.fillMaxSize().onGloballyPositioned { rootSize = it.size }) {
        if (showWorkspace) {
            BackHandler { showWorkspace = false }
            val me = if (isChatInstalled) chatState.currentUser else null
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
                        TextButton(
                            onClick = { editDock = true },
                            modifier = Modifier.coachTarget(coachRegistry, "btn_edit_dock")
                        ) { Text(bi("编辑 Dock", "Edit Dock")) }
                    }
                    HorizontalDivider()
                    val appSettingsSummary = buildString {
                        append(
                            if (visualStyle == VisualStyle.GLASS) {
                                bi("液态玻璃 ${(glassOpacity * 100).roundToInt()}% · ", "Liquid Glass ${(glassOpacity * 100).roundToInt()}% · ") + themeMode.displayLabel()
                            } else {
                                bi("氖气辉光 · ", "Neon Nixie · ") + themeMode.displayLabel()
                            }
                        )
                    }
                    val shortcuts: @Composable () -> Unit = {
                        WorkspaceShortcuts(pinnedTabs = dock.tabs, onRequestLogout = { showLogoutConfirm = true }) { tab ->
                            transferReturn = null
                            recycleReturn = null
                            workspaceReturn = if (tab !in dock.tabs) workspaceReturn ?: currentTab else null
                            currentTab = tab
                            showWorkspace = false
                        }
                    }
                    if (activeRoute == null) {
                        val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .verticalScroll(rememberScrollState())
                                .padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 28.dp)
                                .navigationBarsPadding(),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            shortcuts()
                            Surface(
                                onClick = { showAppSettingsSheet = true },
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .coachTarget(coachRegistry, "card_app_settings")
                            ) {
                                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Outlined.Palette, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                    Spacer(Modifier.width(12.dp))
                                    Column {
                                        Text(bi("应用设置", "App Settings"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                        Text(appSettingsSummary, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                            Surface(
                                onClick = { showNetworkSheet = true },
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Outlined.Tune, contentDescription = null)
                                    Spacer(Modifier.width(12.dp))
                                    Column {
                                        Text(bi("网络调度", "Network Scheduling"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                        Text(bi("局域网 / EasyTier 切换与连接状态", "Switch LAN / EasyTier & inspect tunnel"), style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                            RouteUnavailable(connectionState, onRedetectRoute)
                            Surface(
                                onClick = { runCatching { uriHandler.openUri("https://github.com/PIXY-Y/SynoHub") } },
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Outlined.Code, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(bi("开源项目 · 原版地址", "Open Source · Official Repo"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                        Text("github.com/PIXY-Y/SynoHub", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = bi("在浏览器中打开", "Open in browser"), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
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
                            onOpenPackages = { marketOrigin = "workspace" },
                            nativeShortcuts = shortcuts,
                            onOpenAppSettings = { showAppSettingsSheet = true },
                            appSettingsSummary = appSettingsSummary,
                            appSettingsModifier = Modifier.coachTarget(coachRegistry, "card_app_settings"),
                            modifier = Modifier.weight(1f).fillMaxWidth()
                        )
                    }
                }
            }
        } else {
            val isNarrowOuter = screenWidthDp < 380
            val inSecondarySubpage = currentTab == MainTab.TRANSFERS || currentTab == MainTab.RECYCLE
            val showBottomDock = !inSecondarySubpage && !inSelectionMode && (activeBaseUrl == null || !(currentTab == MainTab.CHAT && isInChatRoom))
            val hazeState = remember { HazeState() }
            Scaffold(
                snackbarHost = {
                    val toastBottom = if (showBottomDock && !isExpanded) 92.dp else 0.dp
                    SnackbarHost(
                        hostState = snackbarHostState,
                        modifier = Modifier.padding(bottom = toastBottom)
                    ) { data -> GlassToastPill(data) }
                },
                topBar = {
                    Surface(color = MaterialTheme.colorScheme.surface) {
                        Column {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .statusBarsPadding()
                                    .padding(horizontal = if (isNarrowOuter) 10.dp else 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val showBackFromTransfers = currentTab == MainTab.TRANSFERS && transferReturn != null
                                val showBackFromRecycle = currentTab == MainTab.RECYCLE && recycleReturn != null
                                if (showBackFromTransfers || showBackFromRecycle) {
                                    GlassCircleIconButton(
                                        visualStyle = visualStyle,
                                        onClick = { if (showBackFromTransfers) closeTransfers() else closeRecycle() },
                                        modifier = Modifier.padding(end = 4.dp)
                                    ) {
                                        Icon(
                                            Icons.AutoMirrored.Outlined.ArrowBack,
                                            contentDescription = bi("返回", "Back"),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                Text(
                                    profile.name.ifBlank { "SynoHub" },
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f).padding(end = 4.dp)
                                )
                                RouteStatusPill(
                                    connectionState = connectionState,
                                    tunnelLinkStatus = tunnelLinkStatus,
                                    visualStyle = visualStyle,
                                    glassOpacity = glassOpacity,
                                    compact = isNarrowOuter,
                                    onClick = { showNetworkSheet = true },
                                    modifier = Modifier
                                        .padding(end = 4.dp)
                                        .coachTarget(coachRegistry, "route_status_pill")
                                )
                                if (currentTab != MainTab.RECYCLE) {
                                    Box(
                                        modifier = Modifier
                                            .padding(end = 4.dp)
                                            .onGloballyPositioned { recycleBtnCenter = it.boundsInRoot().center }
                                            .coachTarget(coachRegistry, "btn_recycle")
                                    ) {
                                        GlassCircleIconButton(
                                            visualStyle = visualStyle,
                                            onClick = ::openRecycle,
                                            modifier = Modifier.scale(recycleBadgeScale.value)
                                        ) {
                                            Icon(
                                                Icons.Outlined.DeleteOutline,
                                                contentDescription = bi("回收站", "Recycle bin"),
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                        if (hasRecycleBadgeDot) {
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.TopEnd)
                                                    .offset(x = (-1).dp, y = 1.dp)
                                                    .size(8.dp)
                                                    .scale(recycleBadgeScale.value)
                                                    .clip(CircleShape)
                                                    .background(Color(0xFFEF4444))
                                                    .border(1.5.dp, MaterialTheme.colorScheme.surface, CircleShape)
                                            )
                                        }
                                    }
                                }
                                if (currentTab != MainTab.TRANSFERS) {
                                    Box(
                                        modifier = Modifier
                                            .padding(end = 4.dp)
                                            .onGloballyPositioned { transferBtnCenter = it.boundsInRoot().center }
                                            .coachTarget(coachRegistry, "btn_transfers")
                                    ) {
                                        GlassCircleIconButton(
                                            visualStyle = visualStyle,
                                            onClick = {
                                                openTransfers(
                                                    when (currentTab) {
                                                        MainTab.CLOUD_SYNC -> TransferSection.CLOUD
                                                        MainTab.BT -> TransferSection.BT
                                                        else -> TransferSection.NAS
                                                    }
                                                )
                                            },
                                            modifier = Modifier.scale(badgeScale.value)
                                        ) {
                                            Icon(
                                                Icons.Outlined.SwapVert,
                                                contentDescription = bi("传输中心", "Transfer center"),
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                        if (activeTransferCount > 0) {
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.TopEnd)
                                                    .offset(x = (-1).dp, y = 1.dp)
                                                    .size(8.dp)
                                                    .scale(badgeScale.value)
                                                    .clip(CircleShape)
                                                    .background(Color(0xFFEF4444))
                                                    .border(1.5.dp, MaterialTheme.colorScheme.surface, CircleShape)
                                            )
                                        }
                                    }
                                }
                                GlassCircleIconButton(
                                    visualStyle = visualStyle,
                                    onClick = { showWorkspace = true },
                                    modifier = Modifier.coachTarget(coachRegistry, "btn_workspace")
                                ) {
                                    Icon(
                                        Icons.Outlined.Settings,
                                        contentDescription = bi("工作台", "Workspace"),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            HorizontalDivider(
                                thickness = 0.75.dp,
                                color = when {
                                    visualStyle.isNeon && MaterialTheme.colorScheme.background.red < 0.2f -> Color.White.copy(alpha = 0.08f)
                                    visualStyle.isNeon -> Color(NeonTokens.LIGHT_BORDER_HAIRLINE)
                                    else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                                }
                            )
                        }
                    }
                },
            ) { innerPadding ->
                val mainContent: @Composable () -> Unit = {
                    Box(Modifier.fillMaxSize().onGloballyPositioned { rootSize = it.size }) {
                        when {
                            currentTab == MainTab.DASHBOARD -> DashboardScreen(
                                viewModel = dashboardVm,
                                routeMode = activeRoute?.mode,
                                onNavigateToFiles = { currentTab = MainTab.FILES },
                                onNavigateToPhotos = { currentTab = MainTab.PHOTOS },
                                onNavigateToDownloads = { openTransfers(TransferSection.NAS) },
                                onNavigateToDsmWeb = { showWorkspace = true },
                                onOpenNetworkControl = { showNetworkSheet = true },
                                onOpenHardware = { showHardware = true },
                                onWake = { showWake = true },
                                onSchedule = { showPowerSchedule = true },
                                onReconnect = onRedetectRoute
                            )
                            currentTab == MainTab.TRANSFERS -> tabState.SaveableStateProvider("transfers") {
                                val owner = profile.storageNamespace()
                                val recycleOn = com.synohub.feature.files.RecyclePreference.isEnabled(context, owner)
                                val base = activeBaseUrl
                                val deleter = remember(owner, recycleOn, base) {
                                    com.synohub.feature.downloads.NasOutputDeleteHandler(
                                        recycleEnabled = recycleOn,
                                        deletePaths = { paths, useRecycle ->
                                            val targetBase = base
                                                ?: error(bi("请先连接 NAS 再删除文件。", "Connect to the NAS before deleting files."))
                                            val clean = paths.map { it.trimEnd('/') }.filter { it.startsWith("/") }.distinct()
                                            check(clean.isNotEmpty()) { bi("未找到有效的 NAS 文件路径。", "No valid NAS file paths found.") }
                                            if (useRecycle) {
                                                val bin = com.synohub.feature.files.FileRecycleClient(container.dsmClient, owner, targetBase)
                                                bin.verifyReady()
                                                val result = bin.trash(clean)
                                                if (result.moved.isNotEmpty()) triggerRecycleFly()
                                                check(result.remaining.isEmpty()) {
                                                    result.firstError ?: bi("部分 NAS 文件未能移入回收站。", "Some NAS files could not be moved to Recycle Bin.")
                                                }
                                            } else {
                                                container.createFilesRepository().deleteMultiple(clean)
                                                container.dsmClient.notifyLibraryFilesChanged(owner, clean.toSet())
                                            }
                                        },
                                        onPermanentPathsRemoved = { paths ->
                                            val clean = paths.map { it.trimEnd('/') }.filter { it.startsWith("/") }.toSet()
                                            if (clean.isNotEmpty()) {
                                                container.dsmClient.notifyLibraryFilesChanged(owner, clean)
                                            }
                                        }
                                    )
                                }
                                TransfersScreen(
                                    transferManager = container.transferManager,
                                    section = transferSection,
                                    onSectionChange = { transferSection = it },
                                    nasOutputDeleter = deleter
                                )
                            }
                            currentTab == MainTab.ACCOUNTS -> accountsContent()
                            activeBaseUrl == null -> RouteUnavailable(connectionState, onRedetectRoute)
                            currentTab == MainTab.CLOUD_SYNC -> tabState.SaveableStateProvider(sessionKey) {
                                cloudSyncContent({ openTransfers(TransferSection.forSource(it)) }, { currentTab = MainTab.ACCOUNTS })
                            }
                            currentTab == MainTab.RECYCLE -> com.synohub.feature.files.RecycleScreen(
                                client = container.dsmClient,
                                origin = activeBaseUrl,
                                owner = profile.storageNamespace(),
                                onSwitchAccount = { currentTab = MainTab.ACCOUNTS },
                                imageLoader = container.imageLoader
                            )
                            currentTab == MainTab.BT -> {
                                val folders = remember(container) { container.createFilesRepository() }
                                val seed = incomingFiles?.takeIf { it.isTorrent }?.items?.singleOrNull()
                                com.synohub.feature.downloads.DownloadsScreen(
                                    btVm, accountScope = profile.storageNamespace(),
                                    incomingSeed = seed?.let { com.synohub.feature.downloads.IncomingTorrent(it.uri, it.name, it.size) },
                                    onClearIncomingSeed = onClearIncoming,
                                    installer = {
                                        com.synohub.feature.files.BtPackageInstall(container.dsmClient, activeBaseUrl, onSwitchAccount = { currentTab = MainTab.ACCOUNTS }, onReady = btVm::refresh)
                                    }
                                ) { path, _, pick, close ->
                                    com.synohub.feature.files.CloudNasPicker(
                                        folders, true, path, { selected, _ -> pick(selected) }, close,
                                        writableFolders = true
                                    )
                                }
                            }
                            currentTab == MainTab.FILES -> FilesScreen(
                                baseUrl = activeBaseUrl,
                                viewModel = filesVm,
                                onOpenArchiveTasks = { openTransfers(TransferSection.OPERATIONS) },
                                onUploadToCloud = if (filesCloudUploadContent != null) ({ paths -> filesToCloud = paths }) else null,
                                onRecycle = if (com.synohub.feature.files.RecyclePreference.isEnabled(context, profile.storageNamespace()))
                                    ({ paths -> filesVm.recycleFiles(paths, activeBaseUrl, profile.storageNamespace()) }) else null,
                                imageLoader = container.imageLoader,
                                onSelectionModeChange = { inSelectionMode = it }
                            )
                            currentTab == MainTab.PHOTOS -> PhotosScreen(
                                baseUrl = activeBaseUrl,
                                viewModel = photosVm,
                                imageLoader = container.imageLoader,
                                onSelectionModeChange = { inSelectionMode = it }
                            )
                            currentTab == MainTab.CHAT -> NativeChatScreen(
                                viewModel = chatVm,
                                imageLoader = container.imageLoader,
                                baseUrl = activeBaseUrl,
                                sid = sid,
                                trustSelfSigned = profile.trustSelfSigned,
                                pinnedCertSha256 = profile.pinnedCertSha256,
                                isChatInstalled = isChatInstalled,
                                resolvePhotoShare = { link -> profile.toNetworkConfig().openPhotoShareLink(activeBaseUrl, link) },
                                onOpenWorkspace = { marketOrigin = "chat" },
                                onInRoomChanged = { inRoom -> isInChatRoom = inRoom }
                            )
                        }
                    }
                }
                if (!isExpanded) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .consumeWindowInsets(innerPadding)
                    ) {
                        Box(Modifier.fillMaxSize().haze(state = hazeState)) {
                            mainContent()
                        }
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .padding(horizontal = 20.dp, vertical = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            AnimatedVisibility(
                                visible = showBottomDock,
                                enter = fadeIn(tween(180)) +
                                    slideInVertically(
                                        spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)
                                    ) { it / 2 } +
                                    scaleIn(initialScale = 0.94f, animationSpec = tween(180)),
                                exit = fadeOut(tween(140)) +
                                    slideOutVertically(tween(140)) { it / 2 } +
                                    scaleOut(targetScale = 0.94f, animationSpec = tween(140))
                            ) {
                                FloatingGlassDock(
                                    tabs = dock.tabs,
                                    currentTab = currentTab,
                                    hazeState = hazeState,
                                    visualStyle = visualStyle,
                                    glassOpacity = glassOpacity,
                                    onSelect = ::selectDockTab,
                                    modifier = Modifier
                                        .coachTarget(coachRegistry, "dock_bar")
                                        .widthIn(max = 360.dp)
                                )
                            }
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .consumeWindowInsets(innerPadding)
                    ) {
                        Row(Modifier.fillMaxSize()) {
                            if (!inSelectionMode && (activeBaseUrl == null || !(currentTab == MainTab.CHAT && isInChatRoom))) {
                                NavigationRail(
                                    containerColor = MaterialTheme.colorScheme.surface,
                                    modifier = Modifier.coachTarget(coachRegistry, "dock_bar")
                                ) {
                                    Spacer(Modifier.height(8.dp))
                                    dock.tabs.forEach { tab ->
                                        val selected = currentTab == tab
                                        NavigationRailItem(
                                            selected = selected,
                                            onClick = { selectDockTab(tab) },
                                            icon = {
                                                Icon(
                                                    if (selected) tab.selectedIcon else tab.unselectedIcon,
                                                    contentDescription = tab.displayLabel()
                                                )
                                            },
                                            label = { Text(tab.displayLabel(), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                        )
                                    }
                                }
                                VerticalDivider(
                                    color = when {
                                        visualStyle.isNeon && MaterialTheme.colorScheme.background.red < 0.2f -> Color.White.copy(alpha = 0.08f)
                                        visualStyle.isNeon -> Color(NeonTokens.LIGHT_BORDER_HAIRLINE)
                                        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                                    }
                                )
                            }
                            Box(modifier = Modifier.weight(1f).fillMaxHeight().haze(state = hazeState)) {
                                mainContent()
                            }
                        }
                    }
                }
            }
        }

        activeFlyToken?.let { token ->
            TransferFlyToBadgeOverlay(
                token = token,
                rootSize = rootSize,
                targetCenter = transferBtnCenter,
                onArrived = {
                    badgePulseTrigger += 1L
                    if (activeFlyToken?.seq == token.seq) activeFlyToken = null
                }
            )
        }

        activeRecycleFlyToken?.let { seq ->
            RecycleFlyToBadgeOverlay(
                seq = seq,
                rootSize = rootSize,
                targetCenter = recycleBtnCenter,
                onArrived = {
                    hasRecycleBadgeDot = true
                    recycleBadgePulseTrigger += 1L
                    if (activeRecycleFlyToken == seq) activeRecycleFlyToken = null
                }
            )
        }

        activeTourStep?.let { stepIdx ->
            CoachMarkOverlay(
                steps = tourSteps,
                currentIndex = stepIdx,
                registry = coachRegistry,
                onPrev = {
                    if (stepIdx > 0) activeTourStep = stepIdx - 1
                },
                onNext = {
                    if (stepIdx < tourSteps.lastIndex) {
                        activeTourStep = stepIdx + 1
                    } else {
                        activeTourStep = null
                        showWorkspace = false
                        FirstVisitGuide.dismiss(context, FirstVisitGuide.KEY_SPOTLIGHT_TOUR_V1)
                        FirstVisitGuide.dismiss(context, FirstVisitGuide.KEY_SPOTLIGHT_TOUR_V2)
                    }
                },
                onSkip = {
                    activeTourStep = null
                    showWorkspace = false
                    FirstVisitGuide.dismiss(context, FirstVisitGuide.KEY_SPOTLIGHT_TOUR_V1)
                    FirstVisitGuide.dismiss(context, FirstVisitGuide.KEY_SPOTLIGHT_TOUR_V2)
                }
            )
        }
    }

    if (filesToCloud.isNotEmpty()) {
        filesCloudUploadContent?.invoke(filesToCloud, { filesToCloud = emptyList() }, {
            filesToCloud = emptyList()
            openTransfers(TransferSection.CLOUD)
        })
    }
    UploadNameConflictDialog(container.transferManager.uploadNamePrompts, profile.storageNamespace())
    if (incomingFiles != null && !incomingFiles.isTorrent && activeBaseUrl != null) key(incomingFiles) {
        val folders = remember(container) { container.createFilesRepository() }
        val count = incomingFiles.items.size
        var submitted by remember { mutableStateOf(false) }
        com.synohub.feature.files.CloudNasPicker(folders, true, "", { destination, _ ->
            if (!submitted) {
                submitted = true
                onClearIncoming()
                incomingFiles.uploadToNas(context,container.transferManager,destination)
                openTransfers(TransferSection.NAS)
            }
        }, onClearIncoming, writableFolders = true, allowCreate = true,
            titleText = bi("上传 ${count} 项到 NAS","Upload $count items to NAS"),
            pickText = bi("上传到这里","Upload here"))
    }
    if (editDock) DockSettingsDialog(dock, onDismiss = { editDock = false }) { updated ->
        if (currentTab in dock.tabs && currentTab !in updated.tabs) currentTab = updated.tabs.first()
        dock = updated
        dockPrefs.edit().putString("order", updated.encode()).apply()
        editDock = false
    }
    if (showWake) WakeNasDialog(profile.lanHost) { showWake = false }
    if (showHardware && activeBaseUrl != null) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { showHardware = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
        ) { key(activeBaseUrl, sid) {
            var moreDsm by remember { mutableStateOf(false) }
            if (moreDsm) {
                com.synohub.feature.dsmweb.DsmHardwareScreen(activeBaseUrl, sid, profile.trustSelfSigned, profile.pinnedCertSha256) { moreDsm = false }
            } else {
                com.synohub.feature.dashboard.NasHardwarePanel(container.dsmClient, { moreDsm = true }, { showHardware = false })
            }
        } }
    }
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

    if (showConnectSetup) com.synohub.feature.files.ConnectSetupDialog(container.dsmClient,container.profileStore,
        onConfigured={ updated -> container.router.configure(updated.toNetworkConfig()) },onDismiss={showConnectSetup=false})
    if (showNetworkSheet) {
        NetworkControlSheet(
            profile = profile,
            connectionState = connectionState,
            tunnelRunning = tunnelRunning,
            tunnelLinkStatus = tunnelLinkStatus,
            tunnelLogs = tunnelLogs,
            isDetectingEasyTier = isDetectingEasyTier,
            easyTierDetectStatus = easyTierDetectStatus,
            onAutoDetectEasyTier = onAutoDetectEasyTier,
            onInstallEasyTier = { showNetworkSheet = false; showConnectSetup = true },
            onCopyFamilyInvite = {
                val inviteText = bi("打开 SynoHub，点「一键粘贴家人分享码」即可连回家里群晖：\n${ProfileImportParser.exportFamilyInvite(profile)}", "Open SynoHub and tap Paste family share code to connect to the NAS:\n${ProfileImportParser.exportFamilyInvite(profile)}")
                clipboard.setText(AnnotatedString(inviteText))
                uiScope.launch {
                    snackbarHostState.showSnackbar(bi("已复制家人分享码（不含密码），直接微信发给家人即可", "Family share code copied. It contains the network key, not a DSM password. Share it privately."))
                }
            },
            onChangeRoutePreference = onChangeRoutePreference,
            onDirectUplinkChange = onDirectUplinkChange,
            onUpdateEasyTierPeers = onUpdateEasyTierPeers,
            onRedetect = onRedetectRoute,
            onEditServer = {
                showNetworkSheet = false
                onEditServer()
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

    if (showAppSettingsSheet) {
        val me = if (isChatInstalled) chatState.currentUser else null
        val settingsSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showAppSettingsSheet = false },
            sheetState = settingsSheetState
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, bottom = 24.dp)
                    .navigationBarsPadding()
            ) {
                WorkspaceAppSettingsCard(
                    visualStyle = visualStyle,
                    onChangeVisualStyle = onChangeVisualStyle,
                    glassOpacity = glassOpacity,
                    onChangeGlassOpacity = onChangeGlassOpacity,
                    themeMode = themeMode,
                    onChangeThemeMode = onChangeThemeMode,
                    appLanguage = appLanguage,
                    onChangeLanguage = onChangeLanguage,
                    currentChatUser = me,
                    currentAvatarUrl = if (me != null && activeBaseUrl != null) chatVm.avatarUrl(me, activeBaseUrl) else null,
                    imageLoader = container.imageLoader,
                    onOpenChangeAvatar = {
                        showAppSettingsSheet = false
                        showWorkspace = false
                        showGlobalAvatarSheet = true
                    },
                    onReplayTour = {
                        showAppSettingsSheet = false
                        showWorkspace = false
                        activeTourStep = 0
                    }
                )
            }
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
internal fun RouteStatusPill(
    connectionState: ConnectionState,
    tunnelLinkStatus: EasyTierLinkStatus,
    visualStyle: VisualStyle,
    glassOpacity: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val isDark = MaterialTheme.colorScheme.background.red < 0.2f
    val isNeon = visualStyle.isNeon
    val (dotColor, label) = when (connectionState) {
        is ConnectionState.Connected -> when (connectionState.mode) {
            RouteMode.LAN -> Color(0xFF16A34A) to (
                if (compact) "LAN ${connectionState.latencyMs}ms"
                else bi("局域网", "LAN") + " ${connectionState.latencyMs}ms"
            )
            RouteMode.EASYTIER -> when (tunnelLinkStatus) {
                is EasyTierLinkStatus.P2P -> Color(0xFF16A34A) to "P2P ${connectionState.latencyMs}ms"
                is EasyTierLinkStatus.Relay -> Color(0xFFD97706) to (bi("中转", "Relay") + " ${connectionState.latencyMs}ms")
                else -> Color(0xFF52525B) to ((if (compact) "ET" else "EasyTier") + " ${connectionState.latencyMs}ms")
            }
        }
        is ConnectionState.Probing -> Color(0xFFD97706) to bi("探测中", "Probing")
        ConnectionState.Disconnected, is ConnectionState.Error -> Color(0xFFDC2626) to bi("未连接", "Offline")
    }
    val pillBg = when {
        isNeon && isDark -> Color(NeonTokens.CARD_SMOKED)
        isNeon -> Color(NeonTokens.LIGHT_CARD_IVORY)
        visualStyle == VisualStyle.GLASS -> if (isDark) Color(0xFF1B1B20) else Color.White
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    val pillBorder = when {
        isNeon && isDark -> BorderStroke(1.dp, Color.White.copy(alpha = 0.14f))
        isNeon -> BorderStroke(1.dp, Color(NeonTokens.LIGHT_BORDER_SAND))
        visualStyle == VisualStyle.GLASS -> BorderStroke(1.dp, if (isDark) Color.White.copy(alpha = 0.12f) else Color(0xFFE8EAEE))
        else -> BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
    }
    val pillModifier = if (visualStyle == VisualStyle.GLASS || (isNeon && !isDark)) {
        modifier.shadow(
            elevation = 2.dp,
            shape = RoundedCornerShape(999.dp),
            ambientColor = Color.Black.copy(alpha = 0.07f),
            spotColor = Color.Black.copy(alpha = 0.07f),
            clip = false
        )
    } else {
        modifier
    }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = pillBg,
        border = pillBorder,
        modifier = pillModifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = if (compact) 7.dp else 9.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(dotColor))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun GlassCircleIconButton(
    visualStyle: VisualStyle,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val isDark = MaterialTheme.colorScheme.background.red < 0.2f
    val isNeon = visualStyle.isNeon
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = when {
            isNeon && isDark -> Color(NeonTokens.CARD_SMOKED)
            isNeon -> Color(NeonTokens.LIGHT_CARD_IVORY)
            isDark -> Color(0xFF1B1B20)
            else -> Color.White
        },
        border = BorderStroke(
            width = 1.dp,
            color = when {
                isNeon && isDark -> Color.White.copy(alpha = 0.13f)
                isNeon -> Color(NeonTokens.LIGHT_BORDER_SAND)
                isDark -> Color.White.copy(alpha = 0.12f)
                else -> Color(0xFFE8EAEE)
            }
        ),
        modifier = modifier
            .size(34.dp)
            .then(
                if ((visualStyle == VisualStyle.GLASS || isNeon) && !isDark) {
                    Modifier.shadow(
                        elevation = 3.dp,
                        shape = CircleShape,
                        ambientColor = Color.Black.copy(alpha = 0.06f),
                        spotColor = Color.Black.copy(alpha = 0.06f),
                        clip = false
                    )
                } else Modifier
            )
    ) {
        Box(contentAlignment = Alignment.Center) {
            content()
        }
    }
}

private data class TransferFlyToken(val seq: Long, val direction: TransferDirection)

@Composable
private fun TransferFlyToBadgeOverlay(
    token: TransferFlyToken,
    rootSize: IntSize,
    targetCenter: Offset?,
    onArrived: () -> Unit
) {
    if (rootSize.width <= 0 || rootSize.height <= 0) return
    val density = LocalDensity.current
    val fallbackX = rootSize.width - with(density) { 66.dp.toPx() }
    val fallbackY = with(density) { 46.dp.toPx() }
    val end = targetCenter ?: Offset(fallbackX, fallbackY)
    val start = Offset(rootSize.width * 0.5f, rootSize.height * 0.68f)
    val ctrl = Offset(rootSize.width * 0.88f, rootSize.height * 0.42f)
    val progress = remember(token.seq) { Animatable(0f) }
    LaunchedEffect(token.seq) {
        progress.animateTo(1f, tween(durationMillis = 520, easing = FastOutSlowInEasing))
        onArrived()
    }
    val t = progress.value.coerceIn(0f, 1f)
    val inv = 1f - t
    val cx = inv * inv * start.x + 2f * inv * t * ctrl.x + t * t * end.x
    val cy = inv * inv * start.y + 2f * inv * t * ctrl.y + t * t * end.y
    val scaleVal = 1f - 0.68f * t
    val alphaVal = if (t < 0.80f) 1f else ((1f - t) / 0.20f).coerceIn(0f, 1f)
    val halfSizePx = with(density) { 16.dp.toPx() }
    val icon = when (token.direction) {
        TransferDirection.UPLOAD -> Icons.Outlined.ArrowUpward
        TransferDirection.DOWNLOAD -> Icons.Outlined.ArrowDownward
        TransferDirection.OPERATION -> Icons.Outlined.SwapVert
    }
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        shadowElevation = 6.dp,
        modifier = Modifier
            .offset { IntOffset((cx - halfSizePx).roundToInt(), (cy - halfSizePx).roundToInt()) }
            .size(32.dp)
            .scale(scaleVal)
            .alpha(alphaVal)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun RecycleFlyToBadgeOverlay(
    seq: Long,
    rootSize: IntSize,
    targetCenter: Offset?,
    onArrived: () -> Unit
) {
    if (rootSize.width <= 0 || rootSize.height <= 0) return
    val density = LocalDensity.current
    val fallbackX = rootSize.width - with(density) { 104.dp.toPx() }
    val fallbackY = with(density) { 46.dp.toPx() }
    val end = targetCenter ?: Offset(fallbackX, fallbackY)
    val start = Offset(rootSize.width * 0.5f, rootSize.height * 0.62f)
    val ctrl = Offset(rootSize.width * 0.80f, rootSize.height * 0.36f)
    val progress = remember(seq) { Animatable(0f) }
    LaunchedEffect(seq) {
        progress.animateTo(1f, tween(durationMillis = 500, easing = FastOutSlowInEasing))
        onArrived()
    }
    val t = progress.value.coerceIn(0f, 1f)
    val inv = 1f - t
    val cx = inv * inv * start.x + 2f * inv * t * ctrl.x + t * t * end.x
    val cy = inv * inv * start.y + 2f * inv * t * ctrl.y + t * t * end.y
    val scaleVal = 1f - 0.55f * t
    val alphaVal = if (t < 0.82f) 1f else ((1f - t) / 0.18f).coerceIn(0f, 1f)
    val halfSizePx = with(density) { 9.dp.toPx() }
    Box(
        modifier = Modifier
            .offset { IntOffset((cx - halfSizePx).roundToInt(), (cy - halfSizePx).roundToInt()) }
            .size(18.dp)
            .scale(scaleVal)
            .alpha(alphaVal)
            .shadow(4.dp, CircleShape)
            .clip(CircleShape)
            .background(Color(0xFFEF4444))
            .border(1.5.dp, Color.White, CircleShape)
    )
}

@Composable
private fun FloatingGlassDock(
    tabs: List<MainTab>,
    currentTab: MainTab,
    hazeState: HazeState,
    visualStyle: VisualStyle,
    glassOpacity: Float,
    onSelect: (MainTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val isDark = MaterialTheme.colorScheme.background.red < 0.2f
    val isNeon = visualStyle.isNeon
    val glassBg = when {
        isNeon && isDark -> Color(NeonTokens.CARD_SMOKED).copy(alpha = 0.92f)
        isNeon -> Color(NeonTokens.LIGHT_SURFACE_IVORY).copy(alpha = 0.95f)
        isDark -> Color(0xFF18181C).copy(alpha = (glassOpacity * 0.88f).coerceIn(0.45f, 0.88f))
        else -> Color(0xFFECEEF2).copy(alpha = (glassOpacity * 0.84f).coerceIn(0.42f, 0.84f))
    }
    val rimColor = when {
        isNeon && isDark -> Color.White.copy(alpha = 0.14f)
        isNeon -> Color(NeonTokens.LIGHT_BORDER_SAND)
        isDark -> Color.White.copy(alpha = 0.16f)
        else -> Color.White.copy(alpha = 0.92f)
    }
    val blurDp = if (isNeon) 16.dp else (14f + (1f - glassOpacity) * 16f).dp
    val selectedIdx = tabs.indexOf(currentTab).coerceAtLeast(0)

    Surface(
        shape = RoundedCornerShape(999.dp),
        color = Color.Transparent,
        border = BorderStroke(1.dp, rimColor),
        modifier = modifier
            .shadow(
                elevation = 16.dp,
                shape = RoundedCornerShape(999.dp),
                ambientColor = if (isNeon && isDark) Color(NeonTokens.FILAMENT_ORANGE).copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.12f),
                spotColor = Color.Black.copy(alpha = 0.16f),
                clip = false
            )
            .clip(RoundedCornerShape(999.dp))
            .hazeChild(
                state = hazeState,
                style = HazeDefaults.style(
                    backgroundColor = Color.Transparent,
                    tint = HazeTint(glassBg),
                    blurRadius = blurDp
                )
            )
            .drawBehind {
                if (isNeon) {
                    val glow = Color(if (isDark) NeonTokens.FILAMENT_ORANGE else NeonTokens.LIGHT_FILAMENT_ORANGE)
                    drawLine(
                        brush = Brush.horizontalGradient(
                            colors = listOf(Color.Transparent, glow.copy(alpha = if (isDark) 0.42f else 0.25f), Color.Transparent)
                        ),
                        start = Offset(size.width * 0.20f, 1.dp.toPx()),
                        end = Offset(size.width * 0.80f, 1.dp.toPx()),
                        strokeWidth = 1.5.dp.toPx()
                    )
                }
            }
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 5.dp)
        ) {
            val count = tabs.size.coerceAtLeast(1)
            val gap = 4.dp
            val itemWidth = ((maxWidth - gap * (count - 1)) / count).coerceAtLeast(36.dp)
            val indicatorOffset by animateDpAsState(
                targetValue = (itemWidth + gap) * selectedIdx,
                animationSpec = spring(
                    dampingRatio = 0.85f,
                    stiffness = Spring.StiffnessMediumLow
                ),
                label = "dockIndicatorOffset"
            )
            val bubbleBg = when {
                isNeon && isDark -> Color(NeonTokens.FILAMENT_ORANGE).copy(alpha = 0.14f)
                isNeon -> Color(NeonTokens.LIGHT_FILAMENT_ORANGE).copy(alpha = 0.12f)
                isDark -> Color.White.copy(alpha = 0.15f)
                else -> Color.White.copy(alpha = 0.96f)
            }
            val bubbleBorder = when {
                isNeon && isDark -> Color(NeonTokens.FILAMENT_ORANGE).copy(alpha = 0.22f)
                isNeon -> Color(NeonTokens.LIGHT_FILAMENT_ORANGE).copy(alpha = 0.26f)
                isDark -> Color.White.copy(alpha = 0.22f)
                else -> Color.White
            }

            if (currentTab in tabs) {
                Box(
                    modifier = Modifier
                        .offset(x = indicatorOffset)
                        .width(itemWidth)
                        .height(48.dp)
                        .then(
                            if (!isNeon && !isDark) {
                                Modifier.shadow(4.dp, RoundedCornerShape(999.dp), clip = false)
                            } else Modifier
                        )
                        .clip(RoundedCornerShape(999.dp))
                        .background(
                            when {
                                isNeon && isDark -> {
                                    val c = Color(NeonTokens.FILAMENT_ORANGE)
                                    Brush.verticalGradient(listOf(c.copy(alpha = 0.18f), c.copy(alpha = 0.05f)))
                                }
                                isNeon -> Brush.verticalGradient(listOf(Color(0xFFFFF3EC), Color(0xFFFFE9DC)))
                                else -> Brush.verticalGradient(listOf(bubbleBg, bubbleBg))
                            }
                        )
                        .border(
                            width = if (isNeon && !isDark) 0.75.dp else 0.6.dp,
                            color = if (isNeon && !isDark) Color(NeonTokens.LIGHT_FILAMENT_ORANGE).copy(alpha = 0.30f) else bubbleBorder,
                            shape = RoundedCornerShape(999.dp)
                        )
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(gap),
                verticalAlignment = Alignment.CenterVertically
            ) {
                tabs.forEach { tab ->
                    val selected = currentTab == tab
                    val selectedTint = when {
                        isNeon && isDark -> Color(NeonTokens.FILAMENT_ORANGE)
                        isNeon -> Color(NeonTokens.LIGHT_FILAMENT_ORANGE)
                        isDark -> Color.White
                        else -> Color(0xFF141416)
                    }
                    val idleTint = when {
                        isNeon && isDark -> Color(NeonTokens.TEXT_MUTED_ASH)
                        isNeon -> Color(NeonTokens.LIGHT_TEXT_STONE)
                        isDark -> Color(0xFFA1A1AA)
                        else -> Color(0xFF71717A)
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .selectable(
                                selected = selected,
                                role = Role.Tab,
                                onClick = {
                                    if (!selected) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    onSelect(tab)
                                }
                            )
                            .padding(horizontal = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Icon(
                                if (selected) tab.selectedIcon else tab.unselectedIcon,
                                contentDescription = tab.displayLabel(),
                                tint = if (selected) selectedTint else idleTint,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                tab.displayLabel(),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (selected) selectedTint else idleTint,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkspaceAppSettingsCard(
    visualStyle: VisualStyle,
    onChangeVisualStyle: (VisualStyle) -> Unit,
    glassOpacity: Float,
    onChangeGlassOpacity: (Float) -> Unit,
    themeMode: ThemeMode,
    onChangeThemeMode: (ThemeMode) -> Unit,
    appLanguage: AppLanguage,
    onChangeLanguage: (AppLanguage) -> Unit,
    currentChatUser: ChatUser?,
    currentAvatarUrl: String?,
    imageLoader: coil.ImageLoader,
    onOpenChangeAvatar: () -> Unit,
    onReplayTour: () -> Unit,
    modifier: Modifier = Modifier,
    styleTargetModifier: Modifier = Modifier
) {
    val isDark = MaterialTheme.colorScheme.background.red < 0.2f
    val isNeon = visualStyle.isNeon
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow.copy(
            alpha = if (visualStyle == VisualStyle.GLASS) glassOpacity else 1f
        ),
        border = when {
            isNeon && isDark -> BorderStroke(1.dp, Color.White.copy(alpha = 0.13f))
            isNeon -> BorderStroke(1.dp, Color(NeonTokens.LIGHT_BORDER_SAND))
            visualStyle == VisualStyle.GLASS -> BorderStroke(1.dp, if (isDark) Color.White.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.90f))
            else -> null
        },
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(
                modifier = styleTargetModifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(bi("应用设置", "App Settings"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(bi("界面风格", "Theme Style"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val styles = listOf(
                        VisualStyle.CLASSIC to bi("氖气辉光", "Neon Nixie"),
                        VisualStyle.GLASS to bi("液态玻璃", "Liquid Glass")
                    )
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        styles.forEachIndexed { idx, (style, label) ->
                            SegmentedButton(
                                selected = visualStyle == style,
                                onClick = { onChangeVisualStyle(style) },
                                shape = SegmentedButtonDefaults.itemShape(idx, styles.size)
                            ) {
                                Text(label, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(visible = visualStyle == VisualStyle.CLASSIC) {
                LiveNeonNixiePreview()
            }

            AnimatedVisibility(visible = visualStyle == VisualStyle.GLASS) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(bi("玻璃透明度", "Glass Opacity"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("${(glassOpacity * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    LiveGlassOpacityPreview(glassOpacity = glassOpacity)
                    Slider(
                        value = glassOpacity,
                        onValueChange = onChangeGlassOpacity,
                        valueRange = AppVisualState.MIN_GLASS_OPACITY..AppVisualState.MAX_GLASS_OPACITY
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(bi("明暗模式", "Brightness"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    ThemeMode.entries.forEachIndexed { idx, mode ->
                        SegmentedButton(
                            selected = themeMode == mode,
                            onClick = { onChangeThemeMode(mode) },
                            shape = SegmentedButtonDefaults.itemShape(idx, ThemeMode.entries.size)
                        ) {
                            Text(mode.displayLabel(), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(bi("界面语言", "Language"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val langs = listOf(
                    AppLanguage.SYSTEM to bi("跟随系统", "System"),
                    AppLanguage.ZH to "中文",
                    AppLanguage.EN to "English"
                )
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    langs.forEachIndexed { idx, (lang, label) ->
                        SegmentedButton(
                            selected = appLanguage == lang,
                            onClick = { onChangeLanguage(lang) },
                            shape = SegmentedButtonDefaults.itemShape(idx, langs.size)
                        ) {
                            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }

            if (currentChatUser != null) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ChatUserAvatar(
                        user = currentChatUser,
                        avatarUrl = currentAvatarUrl,
                        imageLoader = imageLoader,
                        sizeDp = 34
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(currentChatUser.displayName, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("@${currentChatUser.username}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    OutlinedButton(onClick = onOpenChangeAvatar) {
                        Text(bi("更换头像", "Avatar"))
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
            OutlinedButton(
                onClick = onReplayTour,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Outlined.HelpOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(bi("重看新手指引", "Replay Interactive Guide"))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NetworkControlSheet(
    profile: ServerProfile,
    connectionState: ConnectionState,
    tunnelRunning: Boolean,
    tunnelLinkStatus: EasyTierLinkStatus,
    tunnelLogs: List<String>,
    isDetectingEasyTier: Boolean,
    easyTierDetectStatus: String?,
    onAutoDetectEasyTier: () -> Unit,
    onCopyFamilyInvite: () -> Unit,
    onInstallEasyTier: () -> Unit,
    onChangeRoutePreference: (RoutePreference) -> Unit,
    onDirectUplinkChange: (Boolean) -> Unit,
    onUpdateEasyTierPeers: (List<String>) -> Unit,
    onRedetect: () -> Unit,
    onEditServer: () -> Unit,
    onDismiss: () -> Unit
) {
    var copiedInlineNotice by remember { mutableStateOf(false) }
    val sheetScope = rememberCoroutineScope()
    var selectedPeers by remember(profile.easyTier.peers) {
        mutableStateOf(profile.easyTier.peers.map { it.trim() }.filter { it.isNotBlank() }.distinct())
    }
    var customPeerInput by remember { mutableStateOf("") }
    var customPeersAdded by remember { mutableStateOf(emptyList<String>()) }
    var isProbingPeers by remember { mutableStateOf(false) }
    var peerProbes by remember { mutableStateOf<Map<String, PeerProbeResult>>(emptyMap()) }
    val recommendedByUri = remember { RECOMMENDED_EASYTIER_PEERS.associateBy { it.uri } }
    val allCandidatePeers = remember(profile.easyTier.peers, customPeersAdded) {
        (selectedPeers + RECOMMENDED_EASYTIER_PEERS.map { it.uri } + customPeersAdded)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 640.dp)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(bi("网络调度与 EasyTier", "Network Scheduling & EasyTier"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)

            val activeConnected = connectionState as? ConnectionState.Connected
            val isEasyTierConnected = activeConnected?.mode == RouteMode.EASYTIER
            val activeUplink = activeConnected?.easyTierUplink
            val detail = when (connectionState) {
                is ConnectionState.Connected -> {
                    val modeName = if (connectionState.mode == RouteMode.LAN) bi("局域网直连", "LAN Direct") else "EasyTier"
                    bi("当前线路: ", "Route: ") + "$modeName · ${connectionState.baseUrl} (${connectionState.latencyMs}ms)"
                }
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
                        Text(label, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            if (profile.easyTier.hasUsablePairing()) {
                EasyTierDirectUplinkToggle(
                    checked = profile.easyTier.directUplink,
                    onCheckedChange = onDirectUplinkChange,
                    isEasyTierConnected = isEasyTierConnected,
                    activeTransport = activeUplink,
                    showStatusChip = true
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onRedetect,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
                ) {
                    Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(bi("探测路线", "Probe Route"), maxLines = 1, softWrap = false)
                }
                OutlinedButton(
                    onClick = onEditServer,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
                ) {
                    Text(bi("修改配置", "Edit Server"), maxLines = 1, softWrap = false)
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
            OutlinedButton(onClick=onInstallEasyTier, modifier=Modifier.fillMaxWidth()) {
                Text(if (profile.easyTier.hasUsablePairing()) bi("重新配对 EasyTier", "Pair EasyTier again") else bi("一键配置 EasyTier 远程连接", "Set up EasyTier remote access"))
            }

            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val summary = if (profile.easyTier.enabled && profile.easyTier.hasUsablePairing()) {
                        bi("EasyTier 已就绪：${profile.easyTier.networkName} → ${profile.easyTier.nasVirtualIp}:${profile.easyTier.nasPort}", "EasyTier ready: ${profile.easyTier.networkName} → ${profile.easyTier.nasVirtualIp}:${profile.easyTier.nasPort}")
                    } else if (profile.easyTier.hasUsablePairing()) {
                        bi("EasyTier 配置已保存，当前未启用", "EasyTier settings are saved but the tunnel is disabled")
                    } else {
                        bi("EasyTier 尚未配置完成", "EasyTier is not configured yet")
                    }
                    Text(
                        summary,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (profile.easyTier.enabled && profile.easyTier.hasUsablePairing()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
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

            if (profile.easyTier.hasUsablePairing()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                bi("引导 / 中继节点", "Bootstrap & Relay Nodes"),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = {
                                    selectedPeers = CONNECT_BOOTSTRAP_PEERS
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text(bi("恢复默认", "Defaults"), maxLines = 1)
                            }
                            FilledTonalButton(
                                onClick = {
                                    if (!isProbingPeers) {
                                        isProbingPeers = true
                                        sheetScope.launch {
                                            try {
                                                val results = EasyTierPeerProber.probePeers(allCandidatePeers)
                                                peerProbes = results.associateBy { it.uri }
                                            } finally {
                                                isProbingPeers = false
                                            }
                                        }
                                    }
                                },
                                enabled = !isProbingPeers,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                if (isProbingPeers) {
                                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(6.dp))
                                }
                                Text(bi(if (isProbingPeers) "测速中..." else "一键测速", if (isProbingPeers) "Testing..." else "Speed Test"), maxLines = 1)
                            }
                        }

                        allCandidatePeers.forEach { uri ->
                            val checked = uri in selectedPeers
                            val preset = recommendedByUri[uri]
                            val probe = peerProbes[uri]
                            val supportsIpv6 = probe?.hasIpv6 == true || preset?.supportsIpv6 == true
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        selectedPeers = if (checked) {
                                            if (selectedPeers.size > 1) selectedPeers - uri else selectedPeers
                                        } else {
                                            selectedPeers + uri
                                        }
                                    }
                                    .padding(vertical = 4.dp, horizontal = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { want ->
                                        selectedPeers = if (!want) {
                                            if (selectedPeers.size > 1) selectedPeers - uri else selectedPeers
                                        } else {
                                            selectedPeers + uri
                                        }
                                    },
                                    modifier = Modifier.size(22.dp)
                                )
                                Column(Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            uri.removePrefix("tcp://").removePrefix("wss://").removePrefix("ws://").removePrefix("udp://")
                                                .let { hostPort -> "${uri.substringBefore("://")}://$hostPort" },
                                            style = MaterialTheme.typography.labelMedium,
                                            fontFamily = FontFamily.Monospace,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        if (supportsIpv6) {
                                            Surface(
                                                color = MaterialTheme.colorScheme.primaryContainer,
                                                shape = RoundedCornerShape(4.dp)
                                            ) {
                                                Text(
                                                    "IPv6",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                                )
                                            }
                                        }
                                    }
                                    if (preset != null) {
                                        Text(
                                            bi(preset.labelZh, preset.labelEn),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                if (probe != null) {
                                    val (badgeColor, label) = when {
                                        !probe.reachable -> MaterialTheme.colorScheme.error to bi("不可达", "Timeout")
                                        (probe.latencyMs ?: 9999L) < 150L -> Color(0xFF16A34A) to "${probe.latencyMs}ms"
                                        else -> Color(0xFFD97706) to "${probe.latencyMs}ms"
                                    }
                                    Text(
                                        label,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = badgeColor,
                                        maxLines = 1
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = customPeerInput,
                                onValueChange = { customPeerInput = it },
                                singleLine = true,
                                placeholder = {
                                    Text(
                                        bi("添加节点如 tcp://host:11010", "Add tcp://host:11010 or wss://..."),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedButton(
                                onClick = {
                                    val trimmed = customPeerInput.trim()
                                    if (EasyTierPeerProber.isValidPeerUri(trimmed)) {
                                        if (trimmed !in customPeersAdded) customPeersAdded = customPeersAdded + trimmed
                                        if (trimmed !in selectedPeers) selectedPeers = selectedPeers + trimmed
                                        customPeerInput = ""
                                    }
                                },
                                enabled = EasyTierPeerProber.isValidPeerUri(customPeerInput.trim()),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                            ) {
                                Text("+", fontWeight = FontWeight.Bold)
                            }
                        }

                        Button(
                            onClick = {
                                val sorted = selectedPeers.sortedWith(
                                    compareBy<String>(
                                        { peerProbes[it]?.reachable != true },
                                        { peerProbes[it]?.latencyMs ?: Long.MAX_VALUE }
                                    )
                                )
                                selectedPeers = sorted
                                onUpdateEasyTierPeers(sorted)
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                if (peerProbes.isNotEmpty()) bi("优先最快节点并重连", "Prioritize Fastest & Reconnect")
                                else bi("保存节点并重连 EasyTier", "Apply Nodes & Reconnect"),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Text(
                            bi(
                                "提示：手机与 NAS 须至少共用一个相同节点（将 NAS 套件 SynoHubConnect 升级至 0.1.0-7 可启用动态双栈打洞、国内 STUN 与全部节点）。",
                                "Tip: Phone and NAS must share at least one node. Upgrade SynoHubConnect on NAS to 0.1.0-7 for dual-stack hole punching, optimized STUN and all new peers."
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (profile.easyTier.enabled && profile.easyTier.hasUsablePairing()) {
                Button(
                    onClick = {
                        copiedInlineNotice = true
                        onCopyFamilyInvite()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(bi("复制分享码给家人（不含密码）", "Copy family share code (no DSM password)"))
                }
                if (copiedInlineNotice) {
                    Text(
                        bi("已复制到剪贴板，直接微信发给家人即可！", "Copied. Send the code privately to your family."),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            val physicalUplinkSummary = when {
                !profile.easyTier.directUplink -> bi("物理网络：跟随系统或当前代理路由", "Physical network: follows system or VPN route")
                isEasyTierConnected && activeUplink == EasyTierUplinkTransport.WIFI -> bi("物理网络：已直走 Wi-Fi", "Physical network: direct via Wi-Fi")
                isEasyTierConnected && activeUplink == EasyTierUplinkTransport.CELLULAR -> bi("物理网络：已直走移动数据", "Physical network: direct via mobile data")
                else -> bi("物理网络：开关已打开 · 等待 EasyTier 启用后直走", "Physical network: switch on · waiting for EasyTier tunnel")
            }
            Text(
                physicalUplinkSummary,
                style = MaterialTheme.typography.bodySmall,
                color = if (isEasyTierConnected && activeUplink != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
            val linkSummary = when {
                !tunnelRunning -> bi("已休眠", "Idle")
                tunnelLinkStatus is EasyTierLinkStatus.P2P -> bi("P2P 直连 (${tunnelLinkStatus.protocol}) · no-tun 端口转发", "Direct P2P (${tunnelLinkStatus.protocol}) · no-tun port forwarding")
                tunnelLinkStatus is EasyTierLinkStatus.Relay -> bi("中转转发 (${tunnelLinkStatus.protocol}) · no-tun 端口转发", "Relay (${tunnelLinkStatus.protocol}) · no-tun port forwarding")
                else -> bi("运行中 (${tunnelLinkStatus.shortLabel()}) · no-tun 端口转发", "Running (${tunnelLinkStatus.shortLabel()}) · no-tun port forwarding")
            }
            Text(
                bi("EasyTier 隧道通道: $linkSummary", "EasyTier tunnel link: $linkSummary"),
                style = MaterialTheme.typography.labelLarge,
                color = when {
                    tunnelRunning && tunnelLinkStatus is EasyTierLinkStatus.P2P -> Color(0xFF16A34A)
                    tunnelRunning && tunnelLinkStatus is EasyTierLinkStatus.Relay -> Color(0xFFD97706)
                    else -> MaterialTheme.colorScheme.onSurface
                }
            )
            if (tunnelRunning) {
                com.synohub.core.network.EasyTierLogTracker.extractDiagnosticHint(tunnelLogs, tunnelLinkStatus)?.let { diagHint ->
                    Text(
                        diagHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(130.dp)
            ) {
                if (tunnelLogs.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(bi("暂无 EasyTier 日志", "No EasyTier log entries yet"), style = MaterialTheme.typography.labelSmall)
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

        }
    }
}

private inline fun <reified T : ViewModel> simpleFactory(crossinline creator: () -> T): ViewModelProvider.Factory =
    object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <VM : ViewModel> create(modelClass: Class<VM>): VM = creator() as VM
    }
