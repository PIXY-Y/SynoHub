package com.synohub.feature.dsmweb

import com.synohub.core.dsm.bi
import android.net.Uri
import android.webkit.ValueCallback
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

@Composable
fun ChatWebScreen(
    baseUrl: String,
    sid: String?,
    trustSelfSigned: Boolean,
    pinnedCertSha256: String = "",
    isChatInstalled: Boolean,
    onOpenWorkspace: () -> Unit,
    modifier: Modifier = Modifier
) {
    var forceOpenWeb by remember { mutableStateOf(false) }
    var useAliasPath by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var pendingFileCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        pendingFileCallback?.onReceiveValue(uris.toTypedArray())
        pendingFileCallback = null
    }

    if (!isChatInstalled && !forceOpenWeb) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    Icons.AutoMirrored.Outlined.Chat,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    bi("当前登录尚未发现 Synology Chat 服务", "Synology Chat was not found for this account"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    bi("在 SynoHub 套件中心选择安装 Chat Server 后即可使用。", "Install Chat Server from SynoHub Package Center to use chat."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(4.dp))
                Button(onClick = onOpenWorkspace) {
                    Text(bi("查看并安装 Chat Server", "View and install Chat Server"))
                }
                OutlinedButton(onClick = {
                    useAliasPath = true
                    forceOpenWeb = true
                }) {
                    Text(bi("仍尝试打开 /chat", "Try opening /chat anyway"))
                }
            }
        }
        return
    }

    val targetUrl = remember(baseUrl, useAliasPath) {
        if (useAliasPath) "$baseUrl/chat/" else "$baseUrl/?forceDesktop=1&launchApp=SYNO.SDS.Chat.Application"
    }

    BackHandler(enabled = webViewRef?.canGoBack() == true) {
        webViewRef?.goBack()
    }

    Column(modifier = modifier.fillMaxSize()) {
        Surface(tonalElevation = 1.dp) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    bi("群晖 Chat", "Synology Chat"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                FilterChip(
                    selected = !useAliasPath,
                    onClick = {
                        useAliasPath = false
                        loadError = null
                        webViewRef?.loadUrl("$baseUrl/?forceDesktop=1&launchApp=SYNO.SDS.Chat.Application")
                    },
                    label = { Text(bi("DSM 入口", "DSM address")) }
                )
                Spacer(Modifier.width(6.dp))
                FilterChip(
                    selected = useAliasPath,
                    onClick = {
                        useAliasPath = true
                        loadError = null
                        webViewRef?.loadUrl("$baseUrl/chat/")
                    },
                    label = { Text("/chat") }
                )
                IconButton(onClick = {
                    loadError = null
                    webViewRef?.reload()
                }) {
                    Icon(Icons.Outlined.Refresh, contentDescription = bi("刷新", "Refresh"))
                }
            }
        }
        if (progress in 1..99) {
            LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
        } else {
            HorizontalDivider()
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
                            onErrorMessage = { loadError = it },
                            onFileChooser = { callback ->
                                pendingFileCallback?.onReceiveValue(null)
                                pendingFileCallback = callback
                                filePickerLauncher.launch(arrayOf("*/*"))
                                true
                            }
                        )
                        loadUrl(targetUrl)
                        webViewRef = this
                    }
                }
            )
        }
    }
}
