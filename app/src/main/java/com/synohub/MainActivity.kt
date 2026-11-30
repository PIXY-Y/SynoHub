package com.synohub

import android.os.Bundle
import android.util.Log
import android.webkit.CookieManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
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
import com.synohub.core.dsm.AppLanguage
import com.synohub.core.dsm.AppLocale
import com.synohub.core.dsm.DsmException
import com.synohub.core.dsm.ServerProfile
import com.synohub.core.dsm.bi
import com.synohub.core.network.ConnectionState
import com.synohub.core.network.RoutePreference
import com.synohub.ui.MainScreen
import com.synohub.ui.cacheWakeMac
import com.synohub.ui.login.LoginScreen
import com.synohub.ui.theme.SynoHubTheme
import com.synohub.ui.theme.ThemeMode
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    override fun onStart() {
        super.onStart()
        (application as SynoHubApp).container.router.observeNetworkChanges(this)
    }

    override fun onStop() {
        (application as SynoHubApp).container.router.stopObservingNetworkChanges()
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as SynoHubApp).container

        setContent {
            val themeMode by container.themeStore.themeModeFlow.collectAsStateWithLifecycle()
            val appLanguage by container.languageStore.languageFlow.collectAsStateWithLifecycle()
            val isEnglish by AppLocale.isEnglishFlow.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val useDarkTheme = when (themeMode) {
                ThemeMode.SYSTEM -> systemDark
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            LaunchedEffect(useDarkTheme) {
                val barStyle = if (useDarkTheme) {
                    SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
            }
            SynoHubTheme(darkTheme = useDarkTheme) {
                val scope = rememberCoroutineScope()
                val savedProfile by container.profileStore.profileFlow.collectAsStateWithLifecycle()
                val sid by container.sessionManager.sid.collectAsStateWithLifecycle()

                var forceEditConfig by remember { mutableStateOf(false) }
                var sessionGeneration by remember { mutableIntStateOf(0) }
                var isBusy by remember { mutableStateOf(false) }
                var statusText by remember { mutableStateOf<String?>(null) }
                var errorText by remember { mutableStateOf<String?>(null) }
                var requireOtp by remember { mutableStateOf(false) }
                var initialAttemptDone by remember { mutableStateOf(false) }
                var syncMessage by remember { mutableStateOf<String?>(null) }
                var isDetectingEasyTier by remember { mutableStateOf(false) }
                var easyTierDetectStatus by remember { mutableStateOf<String?>(null) }

                suspend fun syncEasyTierFromNas(profile: ServerProfile, silent: Boolean) {
                    isDetectingEasyTier = true
                    if (!silent) {
                        easyTierDetectStatus = "正在扫描群晖 Docker / Compose / 计划任务..."
                    }
                    try {
                        val report = container.easyTierAutoDetector.detectWithReport(profile.lanPort)
                        Log.i("SynoHub-AutoDetect", "trace=${report.trace}, hit=${report.result?.source}, debug=${report.debugSummary}")
                        val detected = report.result
                        if (detected != null) {
                            val currentProfile = container.profileStore.load() ?: profile
                            val mergedEt = detected.config.let { cfg ->
                                if (cfg.nasVirtualIp.isBlank() && currentProfile.easyTier.nasVirtualIp.isNotBlank()) {
                                    cfg.copy(
                                        nasVirtualIp = currentProfile.easyTier.nasVirtualIp,
                                        enabled = true
                                    )
                                } else {
                                    cfg
                                }
                            }
                            val updated = currentProfile.copy(easyTier = mergedEt)
                            container.profileStore.save(updated)
                            container.router.configure(updated.toNetworkConfig())
                            val msg = if (mergedEt.nasVirtualIp.isNotBlank()) {
                                "已从${detected.source}同步 EasyTier（${mergedEt.networkName} · ${mergedEt.nasVirtualIp}）"
                            } else {
                                "已从${detected.source}同步网络「${mergedEt.networkName}」，因群晖走 DHCP，请在「修改配置」补填一次群晖虚拟 IP"
                            }
                            easyTierDetectStatus = msg
                            syncMessage = msg
                        } else {
                            val msg = "未自动读到 EasyTier（${report.trace}），可在「修改配置 → 粘贴配置」粘贴一次"
                            easyTierDetectStatus = msg
                            if (!silent) {
                                syncMessage = msg
                            }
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
                    isBusy = true
                    errorText = null
                    statusText = bi("正在探测最佳连接路线...", "Probing best connection route...")
                    try {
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
                        sessionGeneration++
                        requireOtp = false
                        forceEditConfig = false
                        statusText = null

                        val latest = container.profileStore.load() ?: profile
                        scope.launch { cacheWakeMac(applicationContext, container.dsmClient, latest.lanHost) }
                        if (!latest.easyTier.isConfigured()) {
                            scope.launch { syncEasyTierFromNas(latest, silent = true) }
                        }
                    } catch (e: DsmException) {
                        if (e.requiresTwoFactor) {
                            requireOtp = true
                        }
                        errorText = e.message
                        statusText = null
                    } catch (e: Exception) {
                        errorText = e.message ?: "连接失败"
                        statusText = null
                    } finally {
                        isBusy = false
                    }
                }

                LaunchedEffect(Unit) {
                    val existing = container.profileStore.load()
                    if (existing != null && existing.hasCredentials()) {
                        connectAndLogin(existing, otpCode = null, rememberDevice = true)
                    }
                    initialAttemptDone = true
                }

                when {
                    !initialAttemptDone && sid == null && isBusy -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                CircularProgressIndicator()
                                Spacer(Modifier.height(12.dp))
                                Text(statusText ?: "正在连接群晖...")
                            }
                        }
                    }
                    sid != null && !forceEditConfig && savedProfile != null -> {
                        val activeProfile = savedProfile!!
                        val sessionKey = "${activeProfile.username}@${activeProfile.lanHost}:${activeProfile.lanPort}#$sessionGeneration"
                        key(sessionKey) {
                            MainScreen(
                                container = container,
                                profile = activeProfile,
                                sessionKey = sessionKey,
                                themeMode = themeMode,
                                onChangeThemeMode = container.themeStore::setThemeMode,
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
                                        val updated = activeProfile.copy(routePreference = pref)
                                        container.profileStore.save(updated)
                                        container.router.configure(updated.toNetworkConfig())
                                        container.router.refreshRoute()
                                    }
                                },
                                onRedetectRoute = {
                                    scope.launch { container.router.refreshRoute() }
                                },
                                onEditServer = {
                                    forceEditConfig = true
                                },
                                onLogout = {
                                    scope.launch {
                                        container.sessionManager.logout()
                                        container.router.disconnect()
                                        container.transferManager.clearAll()
                                        CookieManager.getInstance().removeAllCookies(null)
                                        CookieManager.getInstance().flush()
                                        container.imageLoader.memoryCache?.clear()
                                        container.profileStore.load()?.let { current ->
                                            container.profileStore.save(current.copy(password = "", deviceId = ""))
                                        }
                                        viewModelStore.clear()
                                        sessionGeneration++
                                        forceEditConfig = true
                                    }
                                }
                            )
                        }
                    }
                    else -> {
                        LoginScreen(
                            lanDiscovery = container.lanDiscovery,
                            initialProfile = savedProfile,
                            themeMode = themeMode,
                            onChangeThemeMode = container.themeStore::setThemeMode,
                            appLanguage = appLanguage,
                            onChangeLanguage = container.languageStore::setLanguage,
                            isBusy = isBusy,
                            statusMessage = statusText,
                            errorMessage = errorText,
                            requireOtp = requireOtp,
                            onSubmitLogin = { profile, otp, rememberDevice ->
                                scope.launch { connectAndLogin(profile, otp, rememberDevice) }
                            },
                            onDismissOtp = { requireOtp = false }
                        )
                    }
                }
            }
        }
    }
}
