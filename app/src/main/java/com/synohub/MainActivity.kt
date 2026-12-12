package com.synohub

import android.os.Bundle
import com.synohub.core.dsm.storageNamespace
import com.synohub.core.dsm.loginKey
import android.webkit.CookieManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.synohub.core.dsm.AppLanguage
import com.synohub.core.dsm.AppLocale
import com.synohub.core.dsm.DsmException
import com.synohub.core.dsm.ProfileImportParser
import com.synohub.core.dsm.ServerProfile
import com.synohub.core.dsm.bi
import com.synohub.core.network.ConnectionState
import com.synohub.core.network.RoutePreference
import com.synohub.feature.files.ConnectPairRead
import com.synohub.feature.files.hasUsablePairing
import com.synohub.feature.files.readConnectPairing
import com.synohub.ui.MainScreen
import com.synohub.ui.SavedAccountsScreen
import com.synohub.ui.cacheWakeMac
import com.synohub.ui.login.LoginScreen
import com.synohub.ui.login.OnboardingPrefs
import com.synohub.ui.login.OnboardingSetupSteps
import com.synohub.ui.login.hasEasyTierSettings
import com.synohub.ui.login.onboardingRoute
import com.synohub.ui.theme.SynoHubTheme
import com.synohub.ui.theme.ThemeMode
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

class MainActivity : ComponentActivity() {
    internal var incoming by mutableStateOf<IncomingFiles?>(null)
        private set
    private var incomingRead: kotlinx.coroutines.Job? = null
    private var delivered = false
    internal fun consumeIncoming() { incoming = null; delivered = true }

    private fun readDelivery(value: android.content.Intent) {
        if (!fileIntent(value.action)) return
        incomingRead?.cancel()
        incoming = null
        delivered = false
        incomingRead = lifecycleScope.launch {
            try { incoming = withContext(Dispatchers.IO) { readIncomingFiles(this@MainActivity, value) } }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) {
                delivered = true
                android.widget.Toast.makeText(this@MainActivity, e.localizedMessage ?: bi("读取文件失败","Could not read shared file"), android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        if (fileIntent(intent.action)) { setIntent(intent); delivered = false; if (ConnectionNotice.accepted(this)) readDelivery(intent) }
    }
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("incoming-file-consumed",delivered)
    }

    override fun onStart() {
        super.onStart()
        if (ConnectionNotice.accepted(this)) (application as SynoHubApp).container.router.observeNetworkChanges(this)
    }

    override fun onStop() {
        (application as SynoHubApp).container.router.stopObservingNetworkChanges()
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        delivered = savedInstanceState?.getBoolean("incoming-file-consumed") ?: false
        if (!delivered && ConnectionNotice.accepted(this)) readDelivery(intent)
        enableEdgeToEdge()
        val container = (application as SynoHubApp).container

        setContent {
            val themeMode by container.themeStore.themeModeFlow.collectAsStateWithLifecycle()
            val visualStyle by container.themeStore.visualStyleFlow.collectAsStateWithLifecycle()
            val glassOpacity by container.themeStore.glassOpacityFlow.collectAsStateWithLifecycle()
            val appLanguage by container.languageStore.languageFlow.collectAsStateWithLifecycle()
            val isEnglish by AppLocale.isEnglishFlow.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val useDarkTheme = when (themeMode) {
                ThemeMode.SYSTEM -> systemDark
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            val effectiveDarkTheme = useDarkTheme
            LaunchedEffect(effectiveDarkTheme) {
                val barStyle = if (effectiveDarkTheme) {
                    SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
            }
            SynoHubTheme(darkTheme = effectiveDarkTheme, visualStyle = visualStyle, glassOpacity = glassOpacity) {
                var noticeAccepted by remember { mutableStateOf(ConnectionNotice.accepted(this@MainActivity)) }
                if (!noticeAccepted) {
                    FirstConnectionNotice(onAgree = {
                        if (ConnectionNotice.accept(this@MainActivity)) {
                            noticeAccepted = true
                            container.router.observeNetworkChanges(this@MainActivity)
                            if (!delivered) readDelivery(intent)
                        } else android.widget.Toast.makeText(this@MainActivity, bi("保存失败，请重试", "Could not save; try again"), android.widget.Toast.LENGTH_SHORT).show()
                    }, onExit = { finish() })
                    return@SynoHubTheme
                }
                val scope = rememberCoroutineScope()
                val savedProfile by container.profileStore.profileFlow.collectAsStateWithLifecycle()
                val accounts by container.profileStore.accounts.collectAsStateWithLifecycle()
                val sid by container.sessionManager.sid.collectAsStateWithLifecycle()
                LaunchedEffect(sid, savedProfile?.storageNamespace()) {
                    if (sid != null) container.transferManager.restorePendingTransfers()
                }

                var forceEditConfig by remember { mutableStateOf(false) }
                var loginDraft by remember { mutableStateOf<ServerProfile?>(null) }
                var loginPicker by remember { mutableStateOf(false) }
                var loginForm by remember { mutableIntStateOf(0) }
                var sessionGeneration by remember { mutableIntStateOf(0) }
                var isBusy by remember { mutableStateOf(false) }
                var statusText by remember { mutableStateOf<String?>(null) }
                var errorText by remember { mutableStateOf<String?>(null) }
                var requireOtp by remember { mutableStateOf(false) }
                var initialAttemptDone by remember { mutableStateOf(false) }
                var onboardingCompleted by remember { mutableStateOf(OnboardingPrefs.isCompleted(this@MainActivity)) }
                var onboardingStep by remember { mutableIntStateOf(2) }
                var syncMessage by remember { mutableStateOf<String?>(null) }
                var isDetectingEasyTier by remember { mutableStateOf(false) }
                var easyTierDetectStatus by remember { mutableStateOf<String?>(null) }

                @OptIn(coil.annotation.ExperimentalCoilApi::class)
                suspend fun endSession() {
                    // Stop old UI/transfer work before changing the authenticated client and tunnel.
                    sessionGeneration++
                    viewModelStore.clear()
                    val http = container.currentHttpClient()
                    withContext(Dispatchers.IO) { http.dispatcher.cancelAll() }
                    container.transferManager.clearAll()
                    container.sessionManager.logout()
                    container.router.disconnect()
                    closeSessionConnections(http)
                    val cookies = CookieManager.getInstance()
                    suspendCoroutine<Unit> { done -> cookies.removeAllCookies { done.resume(Unit) } }
                    cookies.flush()
                    android.webkit.WebStorage.getInstance().deleteAllData()
                    container.imageLoader.memoryCache?.clear()
                    withContext(Dispatchers.IO) { container.imageLoader.diskCache?.clear() }
                    syncMessage = null
                    easyTierDetectStatus = null
                    requireOtp = false
                }

                suspend fun syncEasyTierFromNas(profile: ServerProfile, silent: Boolean) {
                    if (isDetectingEasyTier) return
                    val generation = sessionGeneration
                    fun sameSession(): Boolean = generation == sessionGeneration &&
                        container.sessionManager.sid.value != null && container.profileStore.load()?.loginKey() == profile.loginKey()
                    isDetectingEasyTier = true
                    if (!silent) easyTierDetectStatus = bi("正在从当前群晖读取 EasyTier 配对资料…", "Reading EasyTier pairing details from this NAS…")
                    try {
                        val read = readConnectPairing(container.dsmClient, container.profileStore, profile)
                        val current = container.profileStore.load() ?: return
                        if (!sameSession() || current.easyTier != profile.easyTier) return
                        val message = when (read) {
                            is ConnectPairRead.Found -> {
                                val updated = current.copy(easyTier = read.profile.easyTier)
                                container.profileStore.save(updated)
                                container.router.configure(updated.toNetworkConfig())
                                bi("已从 ${read.source} 读取并保存 EasyTier 配置。", "EasyTier settings read from ${read.source} and saved.")
                            }
                            is ConnectPairRead.DifferentNetwork ->
                                bi("此手机的配置与群晖不同，已保留原配置。要使用这台群晖的网络，请点「重新配对」。",
                                    "Your saved settings differ from this NAS and were kept. Choose Pair again to switch.")
                            is ConnectPairRead.NeedsSetup -> when (read.status) {
                                "non_installed" -> bi("未安装 SynoHubConnect，也未找到可导入的旧配置。请点下方配置按钮，或导入家庭分享码。", "SynoHubConnect is not installed and no legacy profile was found. Use setup below or import a family code.")
                                "stopped" -> bi("SynoHubConnect 已安装但未运行。请启动套件后重新读取。", "SynoHubConnect is installed but stopped. Start it, then read again.")
                                else -> bi("请在配置窗口检查 SynoHubConnect 套件状态和版本，然后重新读取。", "Check the SynoHubConnect package status and version in setup, then read again.")
                            }
                        }
                        easyTierDetectStatus = message
                        if (!silent) syncMessage = message
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (sameSession()) {
                            val message = e.localizedMessage ?: bi("读取配对资料失败，请重试。", "Could not read pairing details. Please try again.")
                            easyTierDetectStatus = message
                            if (!silent) syncMessage = message
                        }
                    } finally {
                        isDetectingEasyTier = false
                    }
                }

                suspend fun connectAndLogin(
                    profile: ServerProfile,
                    otpCode: String?,
                    rememberDevice: Boolean
                ) {
                    if (isBusy) return
                    isBusy = true
                    errorText = null
                    statusText = bi("正在探测最佳连接路线...", "Probing best connection route...")
                    try {
                        if (container.sessionManager.sid.value != null && container.profileStore.load()?.loginKey() != profile.loginKey()) endSession()
                        container.profileStore.save(profile)
                        container.router.configure(profile.toNetworkConfig())
                        val routeState = container.router.refreshRoute()
                        if (routeState !is ConnectionState.Connected) {
                            val errMsg = (routeState as? ConnectionState.Error)?.message ?: bi("无法连接到群晖", "Unable to reach Synology NAS")
                            errorText = errMsg
                            statusText = null
                            return
                        }
                        statusText = bi("路线已就绪，正在登录 DSM...", "Route ready, signing in to DSM...")
                        container.sessionManager.login(profile, otpCode, rememberDevice)
                        container.profileStore.load()?.let(container.profileStore::rememberVerified)
                        sessionGeneration++
                        requireOtp = false
                        forceEditConfig = false
                        loginDraft = null
                        loginPicker = false
                        statusText = null

                        val latest = container.profileStore.load() ?: profile
                        scope.launch {
                            com.synohub.feature.files.refreshBundledConnectPeers(container.dsmClient,container.profileStore)
                                ?.let { container.router.configure(it.toNetworkConfig()) }
                        }
                        scope.launch { cacheWakeMac(applicationContext, container.dsmClient, latest.lanHost) }
                        if (onboardingCompleted && !latest.hasEasyTierSettings() && latest.routePreference != RoutePreference.LAN_ONLY) {
                            scope.launch { syncEasyTierFromNas(latest, silent = true) }
                        }
                    } catch (e: DsmException) {
                        if (e.requiresTwoFactor) {
                            requireOtp = true
                        }
                        errorText = e.message
                        statusText = null
                    } catch (e: Exception) {
                        errorText = e.message ?: bi("连接失败", "Connection failed")
                        statusText = null
                    } finally {
                        isBusy = false
                    }
                }

                LaunchedEffect(Unit) {
                    val existing = container.profileStore.load()
                    if (existing != null && existing.hasCredentials()) {
                        OnboardingPrefs.markCompleted(this@MainActivity)
                        onboardingCompleted = true
                        connectAndLogin(existing, otpCode = null, rememberDevice = true)
                    }
                    initialAttemptDone = true
                }

                fun openLogin(profile: ServerProfile) {
                    loginDraft = profile; forceEditConfig = true; loginPicker = false; loginForm++
                    statusText = null; errorText = null; requireOtp = false
                }
                fun addLogin() {
                    val base = container.profileStore.load() ?: ServerProfile(useHttps = true, lanPort = 5001)
                    openLogin(base.copy(username = "", password = "", deviceId = ""))
                }
                fun switchLogin(profile: ServerProfile) {
                    openLogin(profile); scope.launch { connectAndLogin(profile, null, true) }
                }
                fun removeLogin(profile: ServerProfile) {
                    container.profileStore.forgetLogin(profile)
                    if (container.profileStore.load()?.loginKey() == profile.loginKey()) {
                        val blank = profile.copy(username = "", password = "", deviceId = "")
                        isBusy = true
                        container.profileStore.save(blank)
                        openLogin(blank)
                        scope.launch {
                            try {
                                endSession()
                            } finally { isBusy = false }
                        }
                    }
                }
                BackHandler(enabled = loginPicker) { loginPicker = false }
                BackHandler(enabled = !loginPicker && !isBusy && forceEditConfig && sid != null) {
                    forceEditConfig = false; loginDraft = null; errorText = null; requireOtp = false
                }
                when {
                    loginPicker -> SavedAccountsScreen(accounts, savedProfile.takeIf { sid != null },
                        ::switchLogin, ::addLogin, ::removeLogin, onClose = { loginPicker = false })
                    !initialAttemptDone && sid == null && isBusy -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                CircularProgressIndicator()
                                Spacer(Modifier.height(12.dp))
                                Text(statusText ?: bi("正在连接群晖...", "Connecting to the NAS…"))
                            }
                        }
                    }
                    sid != null && !forceEditConfig && savedProfile != null && !onboardingCompleted -> {
                        val activeProfile = savedProfile!!
                        val account = activeProfile.loginKey()
                        var pairMode by remember(account) { mutableStateOf<RoutePreference?>(null) }
                        var pendingTunnel by remember(account) { mutableStateOf(false) }
                        var probe by remember(account) { mutableIntStateOf(0) }
                        var lastProbe by remember(account) { mutableIntStateOf(-1) }
                        val chosenMode = if (pendingTunnel) RoutePreference.EASYTIER_ONLY else activeProfile.routePreference
                        LaunchedEffect(account, onboardingStep, chosenMode, probe, pairMode) {
                            if (onboardingStep == 2 && pairMode == null && chosenMode != RoutePreference.LAN_ONLY &&
                                lastProbe != probe && (probe > 0 || !activeProfile.hasEasyTierSettings())) {
                                lastProbe = probe
                                syncEasyTierFromNas(activeProfile, silent = false)
                            }
                        }
                        pairMode?.let { requested ->
                            com.synohub.feature.files.ConnectSetupDialog(container.dsmClient, container.profileStore,
                                onConfigured = { paired ->
                                    val updated = paired.copy(routePreference = requested)
                                    container.profileStore.save(updated)
                                    container.router.configure(updated.toNetworkConfig())
                                    pendingTunnel = false
                                    easyTierDetectStatus = null
                                    scope.launch { container.router.refreshRoute() }
                                },
                                onDismiss = { pairMode = null; pendingTunnel = false })
                        }
                        OnboardingSetupSteps(
                            step = onboardingStep,
                            profile = activeProfile.copy(routePreference = chosenMode),
                            isDetectingEasyTier = isDetectingEasyTier,
                            easyTierDetectStatus = easyTierDetectStatus,
                            onSelectNetworkMode = { pref ->
                                val updated = activeProfile.onboardingRoute(pref)
                                if (updated == null) {
                                    // Stay connected over the working LAN while the package is installed and paired.
                                    pendingTunnel = true
                                    pairMode = pref
                                } else {
                                    pendingTunnel = false
                                    container.profileStore.save(updated)
                                    container.router.configure(updated.toNetworkConfig())
                                    scope.launch { container.router.refreshRoute() }
                                }
                            },
                            onRetryEasyTierDetect = { probe++ },
                            onInstallAndPair = { pairMode = chosenMode },
                            onPasteEasyTierConfig = { raw ->
                                try {
                                    val parsed = ProfileImportParser.parseAndMerge(raw, activeProfile).profile
                                    val updated = parsed.copy(
                                        routePreference = if (pendingTunnel && parsed.easyTier.hasUsablePairing()) RoutePreference.EASYTIER_ONLY else parsed.routePreference,
                                        lanHost = parsed.lanHost.ifBlank { activeProfile.lanHost },
                                        username = activeProfile.username,
                                        password = activeProfile.password
                                    )
                                    container.profileStore.save(updated)
                                    container.router.configure(updated.toNetworkConfig())
                                    pendingTunnel = false
                                    scope.launch { container.router.refreshRoute() }
                                    null
                                } catch (e: Exception) {
                                    e.message ?: bi("配置解析失败", "Invalid config")
                                }
                            },
                            themeMode = themeMode,
                            onChangeThemeMode = container.themeStore::setThemeMode,
                            visualStyle = visualStyle,
                            onChangeVisualStyle = container.themeStore::setVisualStyle,
                            glassOpacity = glassOpacity,
                            onChangeGlassOpacity = container.themeStore::setGlassOpacity,
                            appLanguage = appLanguage,
                            onChangeLanguage = container.languageStore::setLanguage,
                            onPrevStep = { onboardingStep = (onboardingStep - 1).coerceAtLeast(2) },
                            onNextStep = { onboardingStep = (onboardingStep + 1).coerceAtMost(4) },
                            onFinish = {
                                OnboardingPrefs.markCompleted(this@MainActivity)
                                onboardingCompleted = true
                            }
                        )
                    }
                    sid != null && !forceEditConfig && savedProfile != null -> {
                        val activeProfile = savedProfile!!
                        val sessionKey = "${activeProfile.username}@${activeProfile.lanHost}:${activeProfile.lanPort}#$sessionGeneration"
                        key(sessionKey) {
                            val route by container.router.state.collectAsStateWithLifecycle()
                            val gateway = com.synohub.feature.files.rememberGatewaySession(activeProfile, route, container.dsmClient, container.transferManager.operations)

                            MainScreen(
                                container = container,
                                incomingFiles = incoming, onClearIncoming = ::consumeIncoming,
                                profile = activeProfile,
                                sessionKey = sessionKey,
                                filesCloudUploadContent = { paths, close, submitted ->
                                    com.synohub.feature.files.FilesCloudUploadDialog(gateway, paths, close, submitted)
                                },
                                cloudSyncContent = { showTasks, showAccounts ->
                                    com.synohub.feature.files.OpenListGatewayScreen(
                                        client = container.dsmClient,
                                        session = gateway,
                                        onOpenTasks = showTasks,
                                        onSwitchAccount = showAccounts,
                                        operations = container.transferManager.operations
                                    )
                                },
                                accountsContent = {
                                    com.synohub.ui.dsmusers.DsmAccountsScreen(container.dsmClient, activeProfile.username) {
                                        SavedAccountsScreen(accounts, activeProfile, ::switchLogin, ::addLogin, ::removeLogin)
                                    }
                                },
                                themeMode = themeMode,
                                onChangeThemeMode = container.themeStore::setThemeMode,
                                visualStyle = visualStyle,
                                onChangeVisualStyle = container.themeStore::setVisualStyle,
                                glassOpacity = glassOpacity,
                                onChangeGlassOpacity = container.themeStore::setGlassOpacity,
                                showInteractiveTourOnStart = true,
                                appLanguage = appLanguage,
                                onChangeLanguage = container.languageStore::setLanguage,
                                syncBannerMessage = syncMessage,
                                isDetectingEasyTier = isDetectingEasyTier,
                                easyTierDetectStatus = easyTierDetectStatus,
                                onConsumeSyncBanner = { syncMessage = null },
                                onAutoDetectEasyTier = {
                                    scope.launch { syncEasyTierFromNas(activeProfile, silent = false) }
                                },
                                onChangeRoutePreference = { pref ->
                                    scope.launch {
                                        val current = container.profileStore.load()
                                            ?.takeIf { it.loginKey() == activeProfile.loginKey() } ?: return@launch
                                        val updated = current.copy(routePreference = pref)
                                        container.profileStore.save(updated)
                                        container.router.configure(updated.toNetworkConfig())
                                        container.router.refreshRoute()
                                    }
                                },
                                onDirectUplinkChange = { direct ->
                                    scope.launch {
                                        val current = container.profileStore.load()
                                            ?.takeIf { it.loginKey() == activeProfile.loginKey() } ?: return@launch
                                        val updated = current.copy(easyTier = current.easyTier.copy(directUplink = direct))
                                        container.profileStore.save(updated)
                                        container.router.configure(updated.toNetworkConfig())
                                        container.router.refreshRoute()
                                    }
                                },
                                onUpdateEasyTierPeers = { peers ->
                                    scope.launch {
                                        val current = container.profileStore.load()
                                            ?.takeIf { it.loginKey() == activeProfile.loginKey() } ?: return@launch
                                        val cleaned = peers.map { it.trim() }.filter { it.isNotBlank() }.distinct()
                                        if (cleaned.isEmpty()) return@launch
                                        val updated = current.copy(easyTier = current.easyTier.copy(peers = cleaned))
                                        container.profileStore.save(updated)
                                        container.router.configure(updated.toNetworkConfig())
                                        container.router.refreshRoute()
                                    }
                                },
                                onRedetectRoute = {
                                    scope.launch { container.router.refreshRoute() }
                                },
                                onEditServer = {
                                    openLogin(activeProfile)
                                },
                                onLogout = {
                                    removeLogin(activeProfile)
                                }
                            )
                        }
                    }
                    else -> {
                        key(loginForm) { LoginScreen(
                            lanDiscovery = container.lanDiscovery,
                            initialProfile = loginDraft ?: savedProfile,
                            isFirstTimeOnboarding = !onboardingCompleted,
                            onProbeEndpoint = { candidate ->
                                container.router.configure(candidate.toNetworkConfig())
                                val res = container.router.refreshRoute()
                                if (res is ConnectionState.Connected) null
                                else (res as? ConnectionState.Error)?.message ?: bi("无法连接到该地址", "Unable to reach that NAS address")
                            },
                            isBusy = isBusy,
                            statusMessage = statusText,
                            errorMessage = errorText,
                            requireOtp = requireOtp,
                            onSubmitLogin = { profile, otp, rememberDevice ->
                                scope.launch { connectAndLogin(profile, otp, rememberDevice) }
                            },
                            onDismissOtp = { requireOtp = false },
                            onSavedAccounts = if (accounts.isEmpty()) null else ({ loginPicker = true })
                        ) }
                    }
                }
            }
        }
    }
}
