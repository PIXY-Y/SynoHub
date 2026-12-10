package com.synohub.feature.dsmweb

import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.synohub.core.dsm.AppVisualState
import com.synohub.core.dsm.NeonTokens
import com.synohub.core.dsm.VisualStyle
import com.synohub.core.dsm.bi
import com.synohub.core.network.PortForwardRule

data class WebShortcut(
    val title: String,
    val subtitle: String,
    val url: String,
    val icon: ImageVector
)

@Composable
fun DsmWebScreen(
    baseUrl: String,
    sid: String?,
    trustSelfSigned: Boolean,
    pinnedCertSha256: String = "",
    extraForwards: List<PortForwardRule>,
    resolveCustomPortUrl: (lanPort: Int, localForwardPort: Int) -> String,
    onOpenNetworkSettings: () -> Unit,
    onOpenPackages: () -> Unit,
    modifier: Modifier = Modifier,
    nativeShortcuts: (@Composable () -> Unit)? = null,
    onOpenAppSettings: (() -> Unit)? = null,
    appSettingsSummary: String = "",
    appSettingsModifier: Modifier = Modifier,
    onOpenAuthenticator: (() -> Unit)? = null,
    authenticatorBound: Boolean = false
) {
    var activeIndex by remember(extraForwards) { mutableStateOf<Int?>(null) }

    val english by com.synohub.core.dsm.AppLocale.isEnglishFlow.collectAsStateWithLifecycle()
    val shortcuts = remember(baseUrl, extraForwards, english) {
        buildList {
            add(WebShortcut(bi("DSM 管理桌面", "DSM desktop"), bi("完整 Web 控制台（免重复登录）", "Full web console (already signed in)"), "$baseUrl/?forceDesktop=1", Icons.Outlined.DesktopWindows))

            add(WebShortcut(bi("控制面板", "Control Panel"), bi("网络、用户、共享权限配置", "Manage network, users and share permissions"), "$baseUrl/?forceDesktop=1&launchApp=SYNO.SDS.AdminCenter.Application", Icons.Outlined.Settings))
            extraForwards.forEach { rule ->
                add(
                    WebShortcut(
                        title = rule.name,
                        subtitle = bi("端口转发 :${rule.remotePort} → :${rule.localPort}", "Port forward :${rule.remotePort} → :${rule.localPort}"),
                        url = resolveCustomPortUrl(rule.remotePort, rule.localPort),
                        icon = Icons.Outlined.Tune
                    )
                )
            }
        }
    }

    val opened = activeIndex?.let(shortcuts::get)
    if (opened != null) {
        key(opened.url, sid) {
            AuthenticatedWebView(
                title = opened.title,
                url = opened.url,
                baseUrl = baseUrl,
                sid = sid,
                trustSelfSigned = trustSelfSigned,
                pinnedCertSha256 = pinnedCertSha256,
                extraTopActions = if (onOpenAuthenticator != null) {
                    {
                        IconButton(onClick = onOpenAuthenticator) {
                            Icon(Icons.Outlined.Key, contentDescription = bi("动态验证码 (2FA)", "Authenticator (2FA)"))
                        }
                    }
                } else null,
                onClose = { activeIndex = null },
                modifier = modifier
            )
        }
        return
    }

    val visualStyle by AppVisualState.style.collectAsStateWithLifecycle()
    val isDark = MaterialTheme.colorScheme.background.red < 0.2f
    val cardColor = MaterialTheme.colorScheme.surfaceContainerLow
    val cardBorder = when {
        visualStyle.isNeon -> BorderStroke(1.dp, Color(if (isDark) NeonTokens.FILAMENT_ORANGE else NeonTokens.LIGHT_FILAMENT_ORANGE).copy(alpha = 0.22f))
        visualStyle == VisualStyle.GLASS -> BorderStroke(1.dp, if (isDark) Color.White.copy(alpha = 0.10f) else Color(0xFFE8EAEE))
        else -> null
    }
    val cardElevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val uriHandler = LocalUriHandler.current

    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 36.dp + navBottom),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (nativeShortcuts != null) {
            item(span = { GridItemSpan(2) }) { nativeShortcuts() }
        }
        item {
            Card(
                onClick = onOpenPackages,
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = cardColor),
                elevation = cardElevation,
                border = cardBorder
            ) {
                Column(Modifier.padding(16.dp)) {
                    Icon(Icons.Outlined.Apps, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(10.dp))
                    Text(
                        bi("套件中心", "Package Center"),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        bi("查看、安装或更新套件", "Browse, install and update packages"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        val primaryShortcuts = shortcuts.take(2)
        val extraShortcuts = shortcuts.drop(2)
        itemsIndexed(primaryShortcuts) { index, item ->
            Card(
                onClick = { activeIndex = index },
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = cardColor),
                elevation = cardElevation,
                border = cardBorder
            ) {
                Column(Modifier.padding(16.dp)) {
                    Icon(item.icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(10.dp))
                    Text(
                        item.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        item.subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        if (onOpenAppSettings != null) {
            item {
                Card(
                    onClick = onOpenAppSettings,
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = cardColor),
                    elevation = cardElevation,
                    border = cardBorder,
                    modifier = appSettingsModifier
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Icon(Icons.Outlined.Palette, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(10.dp))
                        Text(
                            bi("应用设置", "App Settings"),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            appSettingsSummary.ifBlank { bi("外观、透明度、语言与指引", "Theme, opacity, language & guide") },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
        itemsIndexed(extraShortcuts) { offset, item ->
            val realIndex = offset + 2
            Card(
                onClick = { activeIndex = realIndex },
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = cardColor),
                elevation = cardElevation,
                border = cardBorder
            ) {
                Column(Modifier.padding(16.dp)) {
                    Icon(item.icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(10.dp))
                    Text(
                        item.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        item.subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        item(span = { GridItemSpan(2) }) {
            Card(
                onClick = onOpenNetworkSettings,
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = cardColor),
                elevation = cardElevation,
                border = cardBorder
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Outlined.Hub,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(bi("网络调度", "Network Scheduling"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(
                            bi("局域网 / EasyTier 切换与连接状态", "Switch LAN / EasyTier & inspect tunnel"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        if (onOpenAuthenticator != null) {
            item(span = { GridItemSpan(2) }) {
                Card(
                    onClick = onOpenAuthenticator,
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = cardColor),
                    elevation = cardElevation,
                    border = cardBorder
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Outlined.Key,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                bi("动态验证码 (2FA)", "Authenticator (2FA)"),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                if (authenticatorBound) {
                                    bi("已绑定 · 点击查看 6 位动态口令并复制", "Linked · Tap to view & copy 6-digit code")
                                } else {
                                    bi("绑定 DSM 6 位动态口令 · 外网登录免切群晖管家", "Bind DSM 6-digit OTP for remote sign-in")
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        item(span = { GridItemSpan(2) }) {
            Card(
                onClick = { runCatching { uriHandler.openUri("https://github.com/PIXY-Y/SynoHub") } },
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = cardColor),
                elevation = cardElevation,
                border = cardBorder
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Outlined.Code,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            bi("开源项目 · 原版地址", "Open Source · Official Repo"),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            "github.com/PIXY-Y/SynoHub",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Icon(
                        Icons.AutoMirrored.Outlined.OpenInNew,
                        contentDescription = bi("在浏览器中打开", "Open in browser"),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
fun DsmHardwareScreen(baseUrl: String, sid: String?, trustSelfSigned: Boolean, pinnedCertSha256: String, onClose: () -> Unit) {
    val url = baseUrl.trimEnd('/') + "/?forceDesktop=1&launchApp=SYNO.SDS.AdminCenter.Application&launchParam=fn%3DSYNO.SDS.AdminCenter.HardwareControl.Main"
    Surface { AuthenticatedWebView(com.synohub.core.dsm.bi("硬件和电源", "Hardware & Power"), url, baseUrl, sid, trustSelfSigned, pinnedCertSha256, onClose) }
}

@Composable
fun DsmSecurityWebScreen(
    baseUrl: String,
    sid: String?,
    trustSelfSigned: Boolean,
    pinnedCertSha256: String,
    onClose: () -> Unit,
    extraTopActions: (@Composable RowScope.() -> Unit)? = null,
    topBanner: (@Composable () -> Unit)? = null
) {
    val url = baseUrl.trimEnd('/') + "/?forceDesktop=1"
    Surface {
        AuthenticatedWebView(
            title = com.synohub.core.dsm.bi("DSM 管理桌面", "DSM desktop"),
            url = url,
            baseUrl = baseUrl,
            sid = sid,
            trustSelfSigned = trustSelfSigned,
            pinnedCertSha256 = pinnedCertSha256,
            onClose = onClose,
            extraTopActions = extraTopActions,
            topBanner = topBanner
        )
    }
}

@Composable
private fun AuthenticatedWebView(
    title: String,
    url: String,
    baseUrl: String,
    sid: String?,
    trustSelfSigned: Boolean,
    pinnedCertSha256: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    extraTopActions: (@Composable RowScope.() -> Unit)? = null,
    topBanner: (@Composable () -> Unit)? = null
) {
    var progress by remember { mutableIntStateOf(0) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    BackHandler {
        val wv = webViewRef
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            onClose()
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = {
                val wv = webViewRef
                if (wv != null && wv.canGoBack()) wv.goBack() else onClose()
            }) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = bi("后退", "Back"))
            }
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            extraTopActions?.invoke(this)
            IconButton(onClick = {
                loadError = null
                webViewRef?.reload()
            }) {
                Icon(Icons.Outlined.Refresh, contentDescription = bi("刷新", "Refresh"))
            }
            IconButton(onClick = onClose) {
                Icon(Icons.Outlined.Close, contentDescription = bi("关闭", "Close"))
            }
        }
        if (progress in 1..99) {
            LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
        }
        if (!loadError.isNullOrBlank()) {
            Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                Text(
                    loadError!!,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
        }
        topBanner?.invoke()
        Box(Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        configureForSynology(
                            baseUrl = baseUrl,
                            sid = sid,
                            trustSelfSigned = trustSelfSigned,
                            pinnedCertSha256 = pinnedCertSha256,
                            onProgress = { progress = it },
                            onErrorMessage = { loadError = it }
                        )
                        loadUrl(url)
                        webViewRef = this
                    }
                }
            )
        }
    }
}
