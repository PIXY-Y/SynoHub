package com.synohub.feature.dashboard

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.synohub.core.dsm.AppLocale
import com.synohub.core.dsm.AppVisualState
import com.synohub.core.dsm.DsmFormatters
import com.synohub.core.dsm.VisualStyle
import com.synohub.core.dsm.bi
import com.synohub.core.network.RouteMode

private enum class NasPowerConfirm {
    REBOOT, SHUTDOWN
}

@Composable
fun DashboardScreen(
    viewModel: DashboardViewModel,
    routeMode: RouteMode?,
    onNavigateToFiles: () -> Unit,
    onNavigateToPhotos: () -> Unit,
    onNavigateToDownloads: () -> Unit,
    onNavigateToDsmWeb: () -> Unit,
    onOpenNetworkControl: () -> Unit = {},
    onOpenHardware: () -> Unit = onNavigateToDsmWeb,
    onWake: () -> Unit,
    onSchedule: () -> Unit,
    onReconnect: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val isEnglish by AppLocale.isEnglishFlow.collectAsStateWithLifecycle()
    var pendingPowerConfirm by remember { mutableStateOf<NasPowerConfirm?>(null) }

    val data = state.data
    val online = data != null && !state.isOffline && !state.shutdownRequested
    val isExpanded = LocalConfiguration.current.screenWidthDp >= 600
    val visualStyle by AppVisualState.style.collectAsStateWithLifecycle()
    val bottomClearance = if (visualStyle == VisualStyle.GLASS) 96.dp else 16.dp

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().widthIn(max = 960.dp),
            contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = bottomClearance),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
        state.powerNotice?.let { notice ->
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            notice,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = viewModel::consumePowerNotice, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Outlined.Close, contentDescription = bi("关闭", "Dismiss"), modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }

        if (data != null && online) {
            if (isExpanded) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            SummaryCard(summary = data.summary, onRefresh = viewModel::refresh)
                            NetworkSpeedCard(util = data.utilization)
                        }
                        Row(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            GaugeCard(bi("CPU", "CPU"), data.utilization.cpuPercent, MaterialTheme.colorScheme.primary, Modifier.weight(1f))
                            GaugeCard(bi("内存", "Memory"), data.utilization.ramPercent, MaterialTheme.colorScheme.primary, Modifier.weight(1f))
                        }
                    }
                }
            } else {
                item { SummaryCard(summary = data.summary, onRefresh = viewModel::refresh) }
                item { UtilizationRow(util = data.utilization) }
            }
        } else item {
            Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(when {
                    state.shutdownRequested && !state.isOffline -> bi("正在关机", "Shutting down")
                    state.isOffline -> bi("NAS 当前未连接", "NAS is offline")
                    state.isLoading -> bi("正在读取 NAS 状态…", "Reading NAS status…")
                    else -> state.error ?: bi("暂无 NAS 状态", "NAS status unavailable")
                }, style = MaterialTheme.typography.titleMedium)
                Text(bi("CPU、内存：暂无实时数据", "CPU and memory: no live readings"),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (state.isOffline || (!state.isLoading && !state.shutdownRequested)) {
                    TextButton(onClick = { onReconnect(); viewModel.refresh() }) { Text(bi("重新连接", "Reconnect")) }
                }
            }
        }

        item {
            QuickJumpGrid(
                isPowerBusy = state.isPowerBusy,
                online = online,
                showWake = state.isOffline || state.shutdownRequested,
                wakeEnabled = state.isOffline,
                onWake = onWake,
                onSchedule = onSchedule,
                onHardware = onOpenHardware,
                onRequestReboot = { pendingPowerConfirm = NasPowerConfirm.REBOOT },
                onRequestShutdown = { pendingPowerConfirm = NasPowerConfirm.SHUTDOWN }
            )
        }

        if (online && data != null && data.volumes.isNotEmpty()) {
            item {
                Text(
                    bi("存储空间", "Storage Volumes"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
            if (isExpanded && data.volumes.size > 1) {
                val pairs = data.volumes.chunked(2)
                items(pairs.size) { rowIndex ->
                    val rowVolumes = pairs[rowIndex]
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        rowVolumes.forEach { volume ->
                            VolumeCard(volume = volume, modifier = Modifier.weight(1f))
                        }
                        if (rowVolumes.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            } else {
                items(data.volumes.size) { index ->
                    VolumeCard(volume = data.volumes[index])
                }
            }
        }

        if (online && data != null && data.disks.isNotEmpty()) {
            item {
                Text(
                    bi("硬盘健康", "Drive Health"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
            items(data.disks.size) { index ->
                DiskCard(disk = data.disks[index])
            }
        }
        }
    }

    pendingPowerConfirm?.let { action ->
        val isReboot = action == NasPowerConfirm.REBOOT
        val remoteShutdown = !isReboot && routeMode == RouteMode.EASYTIER
        AlertDialog(
            onDismissRequest = { pendingPowerConfirm = null },
            title = {
                Text(
                    if (isReboot) bi("确认重启群晖？", "Reboot Synology NAS?")
                    else if (remoteShutdown) bi("通过 EasyTier 远程关机？", "Shut down over EasyTier?")
                    else bi("确认关闭群晖？", "Shut Down Synology NAS?")
                )
            },
            text = {
                Text(
                    if (isReboot) {
                        bi(
                            "重启将断开当前连接与正在进行的传输任务，约需 2-3 分钟恢复服务。",
                            "Rebooting disconnects active sessions and transfers. The NAS takes 2-3 minutes to come back online."
                        )
                    } else if (remoteShutdown) {
                        bi(
                            "关机后 EasyTier 会断开。想用手机点「开机」，得先连回 NAS 所在的局域网。已设置的定时开机仍会执行。",
                            "Shutting down disconnects EasyTier. To use Power On from your phone, reconnect to the NAS’s local network first. Any startup schedule you already set still applies."
                        )
                    } else {
                        bi(
                            "关机会中断传输和 EasyTier 连接。重新开机可用已设置的 NAS 电源计划、同一局域网的网络唤醒，或机身电源键。",
                            "Shutdown stops transfers and EasyTier. To start again, use a NAS power schedule, Wake-on-LAN from the same LAN, or the physical power button."
                        )
                    }
                )
            },
            confirmButton = {
                Button(onClick = {
                    pendingPowerConfirm = null
                    if (isReboot) viewModel.rebootNas() else viewModel.shutdownNas()
                }) {
                    Text(if (isReboot) bi("确认重启", "Reboot") else bi("确认关机", "Shut Down"))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingPowerConfirm = null }) {
                    Text(bi("取消", "Cancel"))
                }
            }
        )
    }
}

@Composable
private fun glassCardContainerColor(): Color = MaterialTheme.colorScheme.surfaceContainerLow

@Composable
private fun glassCardBorder(): BorderStroke? {
    val style by AppVisualState.style.collectAsStateWithLifecycle()
    if (style != VisualStyle.GLASS) return null
    val isDark = MaterialTheme.colorScheme.background.red < 0.2f
    val borderColor = if (isDark) Color.White.copy(alpha = 0.10f) else Color(0xFFE8EAEE)
    return BorderStroke(1.dp, borderColor)
}

@Composable
private fun glassCardElevation(isGlass: Boolean) = CardDefaults.cardElevation(defaultElevation = 0.dp)

@Composable
private fun Modifier.glassCardShadow(isGlass: Boolean, shape: Shape): Modifier {
    val isDark = MaterialTheme.colorScheme.background.red < 0.2f
    return if (isGlass && !isDark) {
        shadow(
            elevation = 5.dp,
            shape = shape,
            ambientColor = Color.Black.copy(alpha = 0.06f),
            spotColor = Color.Black.copy(alpha = 0.06f),
            clip = false
        )
    } else {
        this
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SummaryCard(summary: SystemSummary, onRefresh: () -> Unit, modifier: Modifier = Modifier) {
    val isGlass = AppVisualState.style.collectAsStateWithLifecycle().value == VisualStyle.GLASS
    val cardShape = RoundedCornerShape(if (isGlass) 22.dp else 18.dp)
    Card(
        modifier = modifier.fillMaxWidth().glassCardShadow(isGlass, cardShape),
        shape = cardShape,
        border = glassCardBorder(),
        elevation = glassCardElevation(isGlass),
        colors = CardDefaults.cardColors(
            containerColor = glassCardContainerColor()
        )
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(42.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Outlined.Dns,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        summary.model,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        summary.dsmVersion,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onRefresh) {
                    Icon(Icons.Outlined.Refresh, contentDescription = bi("刷新", "Refresh"))
                }
            }
            Spacer(Modifier.height(12.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                MetricPill(bi("运行 ", "Uptime ") + summary.uptime)
                if (summary.sysTempC > 0) {
                    MetricPill(bi("温度 ", "Temp ") + "${summary.sysTempC}°C")
                }
                if (summary.ramMb > 0) {
                    MetricPill(bi("内存 ", "RAM ") + "${summary.ramMb / 1024} GB")
                }
            }
        }
    }
}

@Composable
private fun MetricPill(text: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
        shape = RoundedCornerShape(10.dp)
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun UtilizationRow(util: UtilizationSnapshot, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            GaugeCard(bi("CPU", "CPU"), util.cpuPercent, MaterialTheme.colorScheme.primary, Modifier.weight(1f))
            GaugeCard(bi("内存", "Memory"), util.ramPercent, MaterialTheme.colorScheme.primary, Modifier.weight(1f))
        }
        NetworkSpeedCard(util = util)
    }
}

@Composable
private fun NetworkSpeedCard(util: UtilizationSnapshot, modifier: Modifier = Modifier) {
    val isGlass = AppVisualState.style.collectAsStateWithLifecycle().value == VisualStyle.GLASS
    val cardShape = RoundedCornerShape(if (isGlass) 20.dp else 14.dp)
    Card(
        modifier = modifier.fillMaxWidth().glassCardShadow(isGlass, cardShape),
        shape = cardShape,
        border = glassCardBorder(),
        elevation = glassCardElevation(isGlass),
        colors = CardDefaults.cardColors(containerColor = glassCardContainerColor())
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                bi("实时下载  ↓ ", "Download  ↓ ") + DsmFormatters.formatSpeed(util.rxBytesPerSec),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            Text(
                bi("实时上传  ↑ ", "Upload  ↑ ") + DsmFormatters.formatSpeed(util.txBytesPerSec),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
private fun GaugeCard(title: String, percent: Int, ringColor: Color, modifier: Modifier = Modifier) {
    val isGlass = AppVisualState.style.collectAsStateWithLifecycle().value == VisualStyle.GLASS
    val accentColor = when {
        percent >= 90 -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.primary
    }
    val cardShape = RoundedCornerShape(if (isGlass) 22.dp else 16.dp)
    Card(
        modifier = modifier.glassCardShadow(isGlass, cardShape),
        shape = cardShape,
        border = glassCardBorder(),
        elevation = glassCardElevation(isGlass),
        colors = CardDefaults.cardColors(containerColor = glassCardContainerColor())
    ) {
        if (isGlass) {
            val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    title,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.Start)
                )
                Box(modifier = Modifier.size(86.dp), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.fillMaxSize()) {
                        val stroke = 8.dp.toPx()
                        drawArc(
                            color = trackColor,
                            startAngle = 0f,
                            sweepAngle = 360f,
                            useCenter = false,
                            style = Stroke(width = stroke, cap = StrokeCap.Round)
                        )
                        drawArc(
                            color = accentColor,
                            startAngle = -90f,
                            sweepAngle = (percent.coerceIn(0, 100) / 100f) * 360f,
                            useCenter = false,
                            style = Stroke(width = stroke, cap = StrokeCap.Round)
                        )
                    }
                    Text(
                        "$percent%",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        } else {
            Column(Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        "$percent%",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = accentColor
                    )
                }
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { (percent / 100f).coerceIn(0f, 1f) },
                    color = accentColor,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                )
            }
        }
    }
}

@Composable
private fun QuickJumpGrid(
    isPowerBusy: Boolean,
    online: Boolean,
    showWake: Boolean,
    wakeEnabled: Boolean,
    onWake: () -> Unit,
    onSchedule: () -> Unit,
    onHardware: () -> Unit,
    onRequestReboot: () -> Unit,
    onRequestShutdown: () -> Unit
) {
    val isGlass = AppVisualState.style.collectAsStateWithLifecycle().value == VisualStyle.GLASS
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(bi("NAS 控制", "NAS Control"), style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold)
        if (isGlass) {
            val containerColor = glassCardContainerColor()
            val contentTint = if (online && !isPowerBusy) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            val fanShape = RoundedCornerShape(18.dp)
            Card(
                onClick = onHardware,
                enabled = online && !isPowerBusy,
                modifier = Modifier.fillMaxWidth().glassCardShadow(true, fanShape),
                shape = fanShape,
                border = glassCardBorder(),
                elevation = glassCardElevation(true),
                colors = CardDefaults.cardColors(
                    containerColor = containerColor,
                    disabledContainerColor = containerColor.copy(alpha = 0.85f)
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 50.dp)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Outlined.Tune, contentDescription = null, tint = contentTint)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        bi("风扇模式 · 指示灯亮度", "Fan mode · LED brightness"),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                        color = if (online && !isPowerBusy) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            FilledTonalButton(
                onClick = onHardware, enabled = online && !isPowerBusy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp), shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Outlined.Tune, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(bi("风扇模式 · 指示灯亮度", "Fan mode · LED brightness"))
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            QuickActionTile(
                label = bi("定时开关机", "Schedule"),
                icon = Icons.Outlined.Schedule,
                enabled = online && !isPowerBusy,
                onClick = onSchedule,
                modifier = Modifier.weight(1f)
            )
            QuickActionTile(
                label = bi("重启", "Reboot"),
                icon = Icons.Outlined.RestartAlt,
                enabled = online && !isPowerBusy,
                onClick = onRequestReboot,
                modifier = Modifier.weight(1f)
            )
            QuickActionTile(
                label = if (showWake) bi("开机", "Power On") else bi("关机", "Shut Down"),
                icon = Icons.Outlined.PowerSettingsNew,
                enabled = !isPowerBusy && (if (showWake) wakeEnabled else online),
                tint = if (showWake) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                onClick = if (showWake) onWake else onRequestShutdown,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun QuickActionTile(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = MaterialTheme.colorScheme.primary
) {
    val isGlass = AppVisualState.style.collectAsStateWithLifecycle().value == VisualStyle.GLASS
    val containerColor = glassCardContainerColor()
    val cardShape = RoundedCornerShape(if (isGlass) 18.dp else 14.dp)
    Card(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.glassCardShadow(isGlass, cardShape),
        shape = cardShape,
        border = glassCardBorder(),
        elevation = glassCardElevation(isGlass),
        colors = CardDefaults.cardColors(
            containerColor = containerColor,
            disabledContainerColor = if (isGlass) containerColor.copy(alpha = 0.85f) else containerColor
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(icon, contentDescription = label, tint = if (enabled) tint else MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun VolumeCard(volume: StorageVolume, modifier: Modifier = Modifier) {
    val isGlass = AppVisualState.style.collectAsStateWithLifecycle().value == VisualStyle.GLASS
    val cardShape = RoundedCornerShape(if (isGlass) 20.dp else 14.dp)
    Card(
        modifier = modifier.fillMaxWidth().glassCardShadow(isGlass, cardShape),
        shape = cardShape,
        border = glassCardBorder(),
        elevation = glassCardElevation(isGlass),
        colors = CardDefaults.cardColors(containerColor = glassCardContainerColor())
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(volume.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    "${DsmFormatters.formatBytes(volume.usedBytes)} / ${DsmFormatters.formatBytes(volume.totalBytes)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { volume.usageRatio },
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                gapSize = 0.dp,
                drawStopIndicator = {},
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (isGlass) 8.dp else 6.dp)
                    .clip(RoundedCornerShape(999.dp))
            )
            Spacer(Modifier.height(6.dp))
            Text(
                bi("状态: ${volume.status} · 已用 ${(volume.usageRatio * 100).toInt()}%", "Status: ${volume.status} · Used ${(volume.usageRatio * 100).toInt()}%"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun DiskCard(disk: DiskHealth) {
    val isGlass = AppVisualState.style.collectAsStateWithLifecycle().value == VisualStyle.GLASS
    val cardShape = RoundedCornerShape(if (isGlass) 20.dp else 14.dp)
    Card(
        modifier = Modifier.fillMaxWidth().glassCardShadow(isGlass, cardShape),
        shape = cardShape,
        border = glassCardBorder(),
        elevation = glassCardElevation(isGlass),
        colors = CardDefaults.cardColors(containerColor = glassCardContainerColor())
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Outlined.Storage, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(disk.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                if (disk.model.isNotBlank()) {
                    Text(
                        disk.model,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh
            ) {
                Text(
                    "${disk.tempC}°C · ${disk.smartStatus}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
        }
    }
}
