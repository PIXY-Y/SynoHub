package com.synohub.feature.dsmweb

import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DesktopWindows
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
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
    modifier: Modifier = Modifier
) {
    var activeIndex by remember(extraForwards) { mutableStateOf<Int?>(null) }

    val shortcuts = remember(baseUrl, extraForwards) {
        buildList {
            add(WebShortcut("DSM 管理桌面", "完整 Web 控制台（免重复登录）", "$baseUrl/?forceDesktop=1", Icons.Outlined.DesktopWindows))
            add(WebShortcut("套件中心", "安装与更新群晖套件", "$baseUrl/?forceDesktop=1&launchApp=SYNO.SDS.PkgManApp.Instance", Icons.Outlined.Apps))
            add(WebShortcut("控制面板", "网络、用户、共享权限配置", "$baseUrl/?forceDesktop=1&launchApp=SYNO.SDS.AdminCenter.Application", Icons.Outlined.Settings))
            extraForwards.forEach { rule ->
                add(
                    WebShortcut(
                        title = rule.name,
                        subtitle = "端口转发 :${rule.remotePort} → :${rule.localPort}",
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
                onClose = { activeIndex = null },
                modifier = modifier
            )
        }
        return
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(span = { GridItemSpan(2) }) {
            Column {
                Text(
                    "群晖工作台",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "自动同步当前登录态，点击直达 DSM 套件与 Docker 服务",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        itemsIndexed(shortcuts) { index, item ->
            Card(
                onClick = { activeIndex = index },
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Column(Modifier.padding(16.dp)) {
                    Icon(item.icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(10.dp))
                    Text(item.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        item.subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item(span = { GridItemSpan(2) }) {
            Card(
                onClick = onOpenNetworkSettings,
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Outlined.Tune, contentDescription = null)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text("连接路线与 EasyTier 设置", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text("查看 P2P 打洞日志、切换局域网/远程模式或退出登录", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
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
    modifier: Modifier = Modifier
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
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "后退")
            }
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            IconButton(onClick = {
                loadError = null
                webViewRef?.reload()
            }) {
                Icon(Icons.Outlined.Refresh, contentDescription = "刷新")
            }
            IconButton(onClick = onClose) {
                Icon(Icons.Outlined.Close, contentDescription = "关闭")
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
