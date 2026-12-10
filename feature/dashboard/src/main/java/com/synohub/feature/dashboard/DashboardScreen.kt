package com.synohub.feature.dashboard

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.synohub.core.dsm.AppLocale
import com.synohub.core.dsm.AppVisualState
import com.synohub.core.dsm.DsmFormatters
import com.synohub.core.dsm.NeonTokens
import com.synohub.core.dsm.VisualStyle
import com.synohub.core.dsm.bi
import com.synohub.core.network.RouteMode
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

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
    val bottomClearance = if (visualStyle.usesFloatingDock) 104.dp else 16.dp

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
                        if (visualStyle.isNeon) {
                            SummaryCard(summary = data.summary, onRefresh = viewModel::refresh, modifier = Modifier.weight(1f))
                            NixieTelemetryCard(util = data.utilization, modifier = Modifier.weight(1f))
                        } else {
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
                }
            } else {
                item { SummaryCard(summary = data.summary, onRefresh = viewModel::refresh) }
                if (visualStyle.isNeon) {
                    item { NixieTelemetryCard(util = data.utilization) }
                } else {
                    item { UtilizationRow(util = data.utilization) }
                }
            }
        } else item {
            Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(when {
                    state.shutdownRequested && !state.isOffline -> bi("正在关机", "Shutting down")
                    state.isOffline -> bi("NAS 当前未连接", "NAS is offline")
                    state.isLoading -> bi("正在读取 NAS 状态…", "Reading NAS status…")
                    else -> state.error ?: bi("暂无 NAS 状态", "NAS status unavailable")
                }, style = MaterialTheme.typography.titleMedium)
                if (state.isLoading && !state.isOffline && !state.shutdownRequested) {
                    DashboardSkeletonBlock()
                } else {
                    Text(
                        bi("CPU、内存：暂无实时数据", "CPU and memory: no live readings"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (state.isOffline || !state.shutdownRequested) {
                        TextButton(onClick = { onReconnect(); viewModel.refresh() }) { Text(bi("重新连接", "Reconnect")) }
                    }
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
    val isDark = MaterialTheme.colorScheme.background.red < 0.2f
    val borderColor = when {
        style.isNeon && isDark -> Color.White.copy(alpha = 0.13f)
        style.isNeon -> Color(NeonTokens.LIGHT_BORDER_SAND)
        isDark -> Color.White.copy(alpha = 0.10f)
        else -> Color(0xFFE8EAEE)
    }
    return BorderStroke(1.dp, borderColor)
}

@Composable
private fun glassCardElevation(isGlass: Boolean) = CardDefaults.cardElevation(defaultElevation = 0.dp)

@Composable
private fun Modifier.glassCardShadow(isGlass: Boolean, shape: Shape): Modifier {
    val style by AppVisualState.style.collectAsStateWithLifecycle()
    val isDark = MaterialTheme.colorScheme.background.red < 0.2f
    return when {
        style.isNeon && isDark -> drawBehind {
            val orange = Color(NeonTokens.FILAMENT_ORANGE)
            val peach = Color(0xFFFFD1A8)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(orange.copy(alpha = 0.16f), orange.copy(alpha = 0.04f), Color.Transparent),
                    center = Offset(size.width * 0.5f, 0f),
                    radius = size.width * 0.52f
                ),
                radius = size.width * 0.52f,
                center = Offset(size.width * 0.5f, 0f)
            )
            drawLine(
                brush = Brush.horizontalGradient(
                    colors = listOf(Color.Transparent, orange.copy(alpha = 0.50f), peach.copy(alpha = 0.72f), orange.copy(alpha = 0.50f), Color.Transparent)
                ),
                start = Offset(size.width * 0.12f, 1.dp.toPx()),
                end = Offset(size.width * 0.88f, 1.dp.toPx()),
                strokeWidth = 1.6.dp.toPx()
            )
            drawLine(
                brush = Brush.horizontalGradient(
                    colors = listOf(Color.Transparent, orange.copy(alpha = 0.34f), Color.Transparent)
                ),
                start = Offset(size.width * 0.22f, size.height - 1.dp.toPx()),
                end = Offset(size.width * 0.78f, size.height - 1.dp.toPx()),
                strokeWidth = 1.2.dp.toPx()
            )
        }
        style.isNeon -> shadow(
            elevation = 4.dp,
            shape = shape,
            ambientColor = Color.Black.copy(alpha = 0.055f),
            spotColor = Color.Black.copy(alpha = 0.045f),
            clip = false
        ).drawBehind {
            val orange = Color(NeonTokens.LIGHT_FILAMENT_ORANGE)
            drawLine(
                brush = Brush.horizontalGradient(
                    colors = listOf(Color.Transparent, orange.copy(alpha = 0.34f), Color.Transparent)
                ),
                start = Offset(size.width * 0.18f, 1.dp.toPx()),
                end = Offset(size.width * 0.82f, 1.dp.toPx()),
                strokeWidth = 1.4.dp.toPx()
            )
        }
        isGlass && !isDark -> shadow(
            elevation = 5.dp,
            shape = shape,
            ambientColor = Color.Black.copy(alpha = 0.06f),
            spotColor = Color.Black.copy(alpha = 0.06f),
            clip = false
        )
        else -> this
    }
}

@Composable
private fun DashboardSkeletonBlock() {
    val style by AppVisualState.style.collectAsStateWithLifecycle()
    val isDark = MaterialTheme.colorScheme.background.red < 0.2f
    val transition = rememberInfiniteTransition(label = "dashShimmer")
    val shift by transition.animateFloat(
        initialValue = -0.5f,
        targetValue = 1.5f,
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart),
        label = "dashShift"
    )
    val base = when {
        style.isNeon && isDark -> Color(NeonTokens.CARD_SMOKED)
        style.isNeon -> Color(NeonTokens.LIGHT_CARD_ELEVATED)
        isDark -> Color(0xFF17171B)
        else -> Color(0xFFECEEF2)
    }
    val hi = when {
        style.isNeon && isDark -> Color(NeonTokens.FILAMENT_ORANGE).copy(alpha = 0.14f)
        style.isNeon -> Color(NeonTokens.LIGHT_FILAMENT_ORANGE).copy(alpha = 0.10f)
        else -> Color.White.copy(alpha = 0.09f)
    }
    val brush = Brush.linearGradient(listOf(base, hi, base), Offset(shift * 500f, 0f), Offset((shift + 0.5f) * 500f, 200f))
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.fillMaxWidth().height(112.dp).clip(RoundedCornerShape(22.dp)).background(brush))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.weight(1f).height(140.dp).clip(RoundedCornerShape(22.dp)).background(brush))
            Box(Modifier.weight(1f).height(140.dp).clip(RoundedCornerShape(22.dp)).background(brush))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SummaryCard(summary: SystemSummary, onRefresh: () -> Unit, modifier: Modifier = Modifier) {
    val style by AppVisualState.style.collectAsStateWithLifecycle()
    val isDark = MaterialTheme.colorScheme.background.red < 0.2f
    val isGlass = style.isGlass
    val isNeon = style.isNeon
    val cardShape = RoundedCornerShape(22.dp)
    if (isNeon) {
        val filament = Color(if (isDark) NeonTokens.FILAMENT_ORANGE else NeonTokens.LIGHT_FILAMENT_ORANGE)
        val wireColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
        Card(
            modifier = modifier.fillMaxWidth().glassCardShadow(isGlass, cardShape),
            shape = cardShape,
            border = glassCardBorder(),
            elevation = glassCardElevation(isGlass),
            colors = CardDefaults.cardColors(containerColor = glassCardContainerColor())
        ) {
            Column(Modifier.padding(horizontal = 18.dp, vertical = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            summary.model,
                            style = MaterialTheme.typography.headlineSmall.copy(
                                fontSize = 25.sp,
                                letterSpacing = (-0.4).sp
                            ),
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            summary.dsmVersion,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Box(
                        modifier = Modifier
                            .size(50.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(role = Role.Button, onClick = onRefresh)
                            .semantics { contentDescription = bi("刷新 NAS 状态", "Refresh NAS status") }
                            .padding(3.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Canvas(Modifier.fillMaxSize()) {
                            val stroke = 1.4.dp.toPx()
                            val r = 5.dp.toPx()
                            val pad = 2.dp.toPx()
                            val w = size.width - pad * 2
                            val h = size.height - pad * 2
                            drawRoundRect(
                                color = wireColor,
                                topLeft = Offset(pad, pad),
                                size = Size(w, h - 2.dp.toPx()),
                                cornerRadius = CornerRadius(r, r),
                                style = Stroke(width = stroke)
                            )
                            val bayW = w * 0.24f
                            val bayH = h * 0.66f
                            val bayTop = pad + h * 0.14f
                            drawRoundRect(
                                color = wireColor,
                                topLeft = Offset(pad + w * 0.12f, bayTop),
                                size = Size(bayW, bayH),
                                cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                                style = Stroke(width = stroke * 0.85f)
                            )
                            drawRoundRect(
                                color = wireColor,
                                topLeft = Offset(pad + w * 0.43f, bayTop),
                                size = Size(bayW, bayH),
                                cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                                style = Stroke(width = stroke * 0.85f)
                            )
                            drawCircle(
                                color = filament,
                                radius = 2.2.dp.toPx(),
                                center = Offset(pad + w * 0.84f, pad + h * 0.25f)
                            )
                            drawCircle(
                                color = wireColor,
                                radius = 1.6.dp.toPx(),
                                center = Offset(pad + w * 0.84f, pad + h * 0.42f)
                            )
                            drawLine(
                                color = wireColor,
                                start = Offset(pad + w * 0.78f, pad + h * 0.70f),
                                end = Offset(pad + w * 0.89f, pad + h * 0.70f),
                                strokeWidth = stroke * 0.85f,
                                cap = StrokeCap.Round
                            )
                        }
                    }
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp)
                        .height(0.8.dp)
                        .background(if (isDark) Color.White.copy(alpha = 0.08f) else Color(NeonTokens.LIGHT_BORDER_HAIRLINE))
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = bi("运行 ", "Uptime ") + summary.uptime,
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (summary.sysTempC > 0) {
                        val tempAccent = when {
                            summary.sysTempC >= 60 -> MaterialTheme.colorScheme.error
                            else -> filament
                        }
                        Text("·", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            text = "${summary.sysTempC}°C",
                            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Medium,
                            color = tempAccent
                        )
                    }
                    if (summary.cpuCores.isNotBlank() || summary.ramMb > 0) {
                        val specText = buildString {
                            if (summary.cpuCores.isNotBlank()) append("${summary.cpuCores} " + bi("核", "Cores"))
                            if (summary.cpuCores.isNotBlank() && summary.ramMb > 0) append(" · ")
                            if (summary.ramMb > 0) append("${summary.ramMb / 1024} GB")
                        }
                        Text("·", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            text = specText,
                            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
        return
    }
    Card(
        modifier = modifier.fillMaxWidth().glassCardShadow(isGlass, cardShape),
        shape = cardShape,
        border = glassCardBorder(),
        elevation = glassCardElevation(isGlass),
        colors = CardDefaults.cardColors(containerColor = glassCardContainerColor())
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(44.dp)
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
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        summary.dsmVersion,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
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
                    val tempAccent = if (summary.sysTempC >= 60) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    MetricPill(
                        text = bi("温度 ", "Temp ") + "${summary.sysTempC}°C",
                        textColor = tempAccent
                    )
                }
                if (summary.cpuCores.isNotBlank()) {
                    MetricPill("${summary.cpuCores} " + bi("核", "Cores"))
                }
                if (summary.ramMb > 0) {
                    MetricPill(bi("内存 ", "RAM ") + "${summary.ramMb / 1024} GB")
                }
            }
        }
    }
}

@Composable
private fun NixieTelemetryCard(util: UtilizationSnapshot, modifier: Modifier = Modifier) {
    val isDark = MaterialTheme.colorScheme.background.red < 0.2f
    val filament = Color(if (isDark) NeonTokens.FILAMENT_ORANGE else NeonTokens.LIGHT_FILAMENT_ORANGE)
    val cardShape = RoundedCornerShape(24.dp)
    Card(
        modifier = modifier.fillMaxWidth().glassCardShadow(isGlass = false, shape = cardShape),
        shape = cardShape,
        border = glassCardBorder(),
        elevation = glassCardElevation(isGlass = false),
        colors = CardDefaults.cardColors(containerColor = glassCardContainerColor())
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val dialSize = minOf(134.dp, ((maxWidth - 20.dp) / 2f).coerceAtLeast(94.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    NixieGaugeDial(
                        title = "CPU",
                        percent = util.cpuPercent,
                        dialSize = dialSize
                    )
                    NixieGaugeDial(
                        title = bi("内存", "RAM"),
                        percent = util.ramPercent,
                        dialSize = dialSize
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(Icons.Outlined.ArrowUpward, contentDescription = null, tint = filament, modifier = Modifier.size(16.dp))
                    Text(
                        DsmFormatters.formatSpeed(util.txBytesPerSec),
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontFamily = FontFamily.Monospace,
                            fontFeatureSettings = "tnum"
                        ),
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(22.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(Icons.Outlined.ArrowDownward, contentDescription = null, tint = filament, modifier = Modifier.size(16.dp))
                    Text(
                        DsmFormatters.formatSpeed(util.rxBytesPerSec),
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontFamily = FontFamily.Monospace,
                            fontFeatureSettings = "tnum"
                        ),
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun NixieGaugeDial(
    title: String,
    percent: Int,
    dialSize: androidx.compose.ui.unit.Dp
) {
    val isDark = MaterialTheme.colorScheme.background.red < 0.2f
    val clamped = percent.coerceIn(0, 100)
    val animatedPercent by animateFloatAsState(
        targetValue = clamped.toFloat(),
        animationSpec = tween(durationMillis = 550, easing = FastOutSlowInEasing),
        label = "nixieDialPercent"
    )
    val baseOrange = when {
        clamped >= 90 -> MaterialTheme.colorScheme.error
        isDark -> Color(NeonTokens.FILAMENT_ORANGE)
        else -> Color(NeonTokens.LIGHT_FILAMENT_ORANGE)
    }
    val coreAmber = when {
        clamped >= 90 -> MaterialTheme.colorScheme.error
        isDark -> Color(0xFFFFAB66)
        else -> Color(NeonTokens.LIGHT_FILAMENT_ORANGE)
    }
    val grooveColor = if (isDark) Color(0xFF231F1D) else Color(0xFFE9ECF1)
    val tickIdle = if (isDark) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.26f) else Color(0xFFC5CAD3)
    val tickActive = baseOrange.copy(alpha = if (isDark) 0.62f else 0.72f)
    val digitColor = when {
        clamped >= 90 -> MaterialTheme.colorScheme.error
        isDark -> Color(0xFFFFAC6B)
        else -> Color(0xFFF04D0A)
    }

    Box(modifier = Modifier.size(dialSize), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val sweep = (animatedPercent / 100f) * 360f
            val center = Offset(size.width / 2f, size.height / 2f)
            val outerR = size.minDimension / 2f - 2.dp.toPx()
            val innerTickR = outerR - 5.5.dp.toPx()

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(baseOrange.copy(alpha = if (isDark) 0.14f else 0.08f), Color.Transparent),
                    center = center,
                    radius = size.minDimension * 0.38f
                ),
                radius = size.minDimension * 0.38f,
                center = center
            )

            val totalTicks = 60
            for (i in 0 until totalTicks) {
                val deg = i * (360f / totalTicks)
                val angleRad = (deg - 90f) * PI / 180.0
                val p1 = Offset(center.x + (outerR * cos(angleRad)).toFloat(), center.y + (outerR * sin(angleRad)).toFloat())
                val p2 = Offset(center.x + (innerTickR * cos(angleRad)).toFloat(), center.y + (innerTickR * sin(angleRad)).toFloat())
                val inside = deg <= sweep + 0.5f && sweep > 0.5f
                drawLine(
                    color = if (inside) tickActive else tickIdle,
                    start = p1,
                    end = p2,
                    strokeWidth = if (i % 5 == 0) 1.6f else 1.0f
                )
            }

            val arcInset = 9.5.dp.toPx()
            val arcSize = Size(size.width - arcInset * 2, size.height - arcInset * 2)
            val topLeft = Offset(arcInset, arcInset)
            drawArc(
                color = grooveColor,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = 3.5.dp.toPx(), cap = StrokeCap.Round)
            )
            if (sweep > 0.5f) {
                drawArc(
                    color = baseOrange.copy(alpha = if (isDark) 0.16f else 0.14f),
                    startAngle = -90f,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = 13.dp.toPx(), cap = StrokeCap.Round)
                )
                drawArc(
                    color = baseOrange.copy(alpha = if (isDark) 0.36f else 0.28f),
                    startAngle = -90f,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round)
                )
                drawArc(
                    color = coreAmber,
                    startAngle = -90f,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
                )
            }
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(1.dp)
        ) {
            Text(
                "$clamped%",
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontSize = 26.sp,
                    fontFeatureSettings = "tnum"
                ),
                color = digitColor,
                fontWeight = if (isDark) FontWeight.Medium else FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false
            )
            Text(
                title,
                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun MetricPill(
    text: String,
    modifier: Modifier = Modifier,
    textColor: Color = MaterialTheme.colorScheme.onSurface,
    borderColor: Color? = null
) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
        border = borderColor?.let { BorderStroke(0.75.dp, it) },
        shape = RoundedCornerShape(10.dp)
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            color = textColor,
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
    val style by AppVisualState.style.collectAsStateWithLifecycle()
    val isGlass = style.isGlass
    val cardShape = RoundedCornerShape(20.dp)
    val accent = MaterialTheme.colorScheme.primary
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
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(Icons.Outlined.ArrowDownward, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
                Text(
                    DsmFormatters.formatSpeed(util.rxBytesPerSec),
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = FontFamily.Monospace,
                        fontFeatureSettings = "tnum"
                    ),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End
            ) {
                Icon(Icons.Outlined.ArrowUpward, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text(
                    DsmFormatters.formatSpeed(util.txBytesPerSec),
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = FontFamily.Monospace,
                        fontFeatureSettings = "tnum"
                    ),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun GaugeCard(title: String, percent: Int, ringColor: Color, modifier: Modifier = Modifier) {
    val style by AppVisualState.style.collectAsStateWithLifecycle()
    val isGlass = style.isGlass
    val isNeon = style.isNeon
    val clamped = percent.coerceIn(0, 100)
    val animatedPercent by animateFloatAsState(
        targetValue = clamped.toFloat(),
        animationSpec = tween(durationMillis = 550, easing = FastOutSlowInEasing),
        label = "gaugePercent"
    )
    val accentColor = when {
        clamped >= 90 -> MaterialTheme.colorScheme.error
        isNeon -> ringColor
        else -> ringColor
    }
    val cardShape = RoundedCornerShape(22.dp)
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
    Card(
        modifier = modifier.glassCardShadow(isGlass, cardShape),
        shape = cardShape,
        border = glassCardBorder(),
        elevation = glassCardElevation(isGlass),
        colors = CardDefaults.cardColors(containerColor = glassCardContainerColor())
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.Start)
            )
            Box(modifier = Modifier.size(92.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val sweep = (animatedPercent / 100f) * 360f
                    if (isNeon) {
                        val center = Offset(size.width / 2f, size.height / 2f)
                        val outerR = size.minDimension / 2f - 4.dp.toPx()
                        val innerTickR = outerR - 5.dp.toPx()
                        val tickColor = Color(NeonTokens.TEXT_MUTED_ASH).copy(alpha = 0.28f)
                        for (i in 0 until 48) {
                            val angleRad = (i * 7.5 - 90.0) * PI / 180.0
                            val p1 = Offset(center.x + (outerR * cos(angleRad)).toFloat(), center.y + (outerR * sin(angleRad)).toFloat())
                            val p2 = Offset(center.x + (innerTickR * cos(angleRad)).toFloat(), center.y + (innerTickR * sin(angleRad)).toFloat())
                            drawLine(color = tickColor, start = p1, end = p2, strokeWidth = if (i % 4 == 0) 1.6f else 1.0f)
                        }
                        val arcInset = 6.5.dp.toPx()
                        val arcSize = androidx.compose.ui.geometry.Size(size.width - arcInset * 2, size.height - arcInset * 2)
                        val topLeft = Offset(arcInset, arcInset)
                        drawArc(
                            color = trackColor,
                            startAngle = 0f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
                        )
                        if (sweep > 0.5f) {
                            drawArc(
                                color = accentColor.copy(alpha = 0.22f),
                                startAngle = -90f,
                                sweepAngle = sweep,
                                useCenter = false,
                                topLeft = topLeft,
                                size = arcSize,
                                style = Stroke(width = 8.dp.toPx(), cap = StrokeCap.Round)
                            )
                            drawArc(
                                color = Color(NeonTokens.FILAMENT_AMBER),
                                startAngle = -90f,
                                sweepAngle = sweep,
                                useCenter = false,
                                topLeft = topLeft,
                                size = arcSize,
                                style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round)
                            )
                        }
                    } else {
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
                            sweepAngle = sweep,
                            useCenter = false,
                            style = Stroke(width = stroke, cap = StrokeCap.Round)
                        )
                    }
                }
                Text(
                    "$clamped%",
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontFamily = if (isNeon) FontFamily.Monospace else FontFamily.Default,
                        fontFeatureSettings = "tnum"
                    ),
                    color = if (isNeon) Color(NeonTokens.FILAMENT_AMBER) else MaterialTheme.colorScheme.onSurface,
                    fontWeight = if (isNeon) FontWeight.SemiBold else FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false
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
    val style by AppVisualState.style.collectAsStateWithLifecycle()
    val isDark = MaterialTheme.colorScheme.background.red < 0.2f
    val isGlass = style.isGlass
    val isNeon = style.isNeon
    if (isNeon) {
        val containerColor = glassCardContainerColor()
        val cardShape = RoundedCornerShape(22.dp)
        val borderStroke = glassCardBorder()
        val iconColor = if (online && !isPowerBusy) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
        val pillBg = if (isDark) Color(NeonTokens.CARD_SMOKED_ELEVATED) else Color(NeonTokens.LIGHT_CARD_ELEVATED)
        val pillBorder = BorderStroke(0.9.dp, if (isDark) Color.White.copy(alpha = 0.14f) else Color(NeonTokens.LIGHT_BORDER_SAND))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                bi("NAS 控制", "NAS Control"),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Card(
                modifier = Modifier.fillMaxWidth().glassCardShadow(isGlass = false, shape = cardShape),
                shape = cardShape,
                border = borderStroke,
                elevation = glassCardElevation(isGlass = false),
                colors = CardDefaults.cardColors(containerColor = containerColor)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        NixieControlPill(
                            label = bi("定时", "Schedule"),
                            icon = Icons.Outlined.Schedule,
                            enabled = online && !isPowerBusy,
                            iconTint = iconColor,
                            bg = pillBg,
                            border = pillBorder,
                            onClick = onSchedule,
                            modifier = Modifier.weight(1f)
                        )
                        NixieControlPill(
                            label = bi("重启", "Reboot"),
                            icon = Icons.Outlined.RestartAlt,
                            enabled = online && !isPowerBusy,
                            iconTint = iconColor,
                            bg = pillBg,
                            border = pillBorder,
                            onClick = onRequestReboot,
                            modifier = Modifier.weight(1f)
                        )
                        NixieControlPill(
                            label = if (showWake) bi("开机", "Power On") else bi("关机", "Shut Down"),
                            icon = Icons.Outlined.PowerSettingsNew,
                            enabled = !isPowerBusy && (if (showWake) wakeEnabled else online),
                            iconTint = if (showWake) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                            bg = pillBg,
                            border = pillBorder,
                            onClick = if (showWake) onWake else onRequestShutdown,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Surface(
                        onClick = onHardware,
                        enabled = online && !isPowerBusy,
                        shape = RoundedCornerShape(999.dp),
                        color = pillBg,
                        border = pillBorder,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 40.dp)
                                .padding(horizontal = 14.dp, vertical = 9.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Outlined.Tune, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(7.dp))
                            Text(
                                bi("风扇模式 · 指示灯亮度", "Fan mode · LED brightness"),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium,
                                color = if (online && !isPowerBusy) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(bi("NAS 控制", "NAS Control"), style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold)
        val containerColor = glassCardContainerColor()
        val contentTint = if (online && !isPowerBusy) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
        val fanShape = RoundedCornerShape(18.dp)
        Card(
            onClick = onHardware,
            enabled = online && !isPowerBusy,
            modifier = Modifier.fillMaxWidth().glassCardShadow(isGlass, fanShape),
            shape = fanShape,
            border = glassCardBorder(),
            elevation = glassCardElevation(isGlass),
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
                    color = if (online && !isPowerBusy) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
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
    val style by AppVisualState.style.collectAsStateWithLifecycle()
    val isGlass = style.isGlass
    val containerColor = glassCardContainerColor()
    val cardShape = RoundedCornerShape(18.dp)
    Card(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.glassCardShadow(isGlass, cardShape),
        shape = cardShape,
        border = glassCardBorder(),
        elevation = glassCardElevation(isGlass),
        colors = CardDefaults.cardColors(
            containerColor = containerColor,
            disabledContainerColor = containerColor.copy(alpha = 0.85f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(icon, contentDescription = label, tint = if (enabled) tint else MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun NixieControlPill(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    iconTint: Color,
    bg: Color,
    border: BorderStroke,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(999.dp),
        color = bg,
        border = border,
        modifier = modifier
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 38.dp)
                .padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                icon,
                contentDescription = label,
                tint = if (enabled) iconTint else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                modifier = Modifier.size(15.dp)
            )
            Spacer(Modifier.width(5.dp))
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun VolumeCard(volume: StorageVolume, modifier: Modifier = Modifier) {
    val style by AppVisualState.style.collectAsStateWithLifecycle()
    val isDark = MaterialTheme.colorScheme.background.red < 0.2f
    val isGlass = style.isGlass
    val isNeon = style.isNeon
    val animatedRatio by animateFloatAsState(
        targetValue = volume.usageRatio.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 550, easing = FastOutSlowInEasing),
        label = "volumeRatio"
    )
    val barColor = if (volume.usageRatio >= 0.88f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val pct = (volume.usageRatio * 100).roundToInt()
    val cardShape = RoundedCornerShape(22.dp)
    Card(
        modifier = modifier.fillMaxWidth().glassCardShadow(isGlass, cardShape),
        shape = cardShape,
        border = glassCardBorder(),
        elevation = glassCardElevation(isGlass),
        colors = CardDefaults.cardColors(containerColor = glassCardContainerColor())
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (isNeon) volume.name.uppercase() else volume.name,
                    style = if (isNeon) MaterialTheme.typography.labelLarge.copy(letterSpacing = 0.8.sp) else MaterialTheme.typography.titleSmall,
                    color = if (isNeon) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    "${DsmFormatters.formatBytes(volume.usedBytes)} / ${DsmFormatters.formatBytes(volume.totalBytes)}",
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false
                )
                if (isNeon) {
                    Text(
                        "· $pct%",
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        color = if (volume.usageRatio >= 0.88f) MaterialTheme.colorScheme.error
                        else Color(if (isDark) NeonTokens.FILAMENT_AMBER else NeonTokens.LIGHT_FILAMENT_ORANGE),
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            if (isNeon) {
                val trackBg = if (isDark) Color(0xFF231F1D) else Color(NeonTokens.LIGHT_CARD_HIGHEST)
                val coreStart = Color(if (isDark) NeonTokens.FILAMENT_ORANGE else NeonTokens.LIGHT_FILAMENT_ORANGE)
                val coreEnd = if (volume.usageRatio >= 0.88f) MaterialTheme.colorScheme.error
                else Color(if (isDark) 0xFFFFB270 else NeonTokens.LIGHT_FILAMENT_AMBER)
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(14.dp)
                ) {
                    val cy = size.height / 2f
                    val pad = 2.dp.toPx()
                    val endX = size.width - pad
                    drawLine(
                        color = trackBg,
                        start = Offset(pad, cy),
                        end = Offset(endX, cy),
                        strokeWidth = 5.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                    val fillW = ((endX - pad) * animatedRatio).coerceAtLeast(0f)
                    if (fillW > 2f) {
                        val fillEnd = Offset(pad + fillW, cy)
                        drawLine(
                            color = coreStart.copy(alpha = if (isDark) 0.24f else 0.16f),
                            start = Offset(pad, cy),
                            end = fillEnd,
                            strokeWidth = 11.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                        drawLine(
                            brush = Brush.horizontalGradient(listOf(coreStart, coreEnd), startX = pad, endX = pad + fillW),
                            start = Offset(pad, cy),
                            end = fillEnd,
                            strokeWidth = 5.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                    }
                }
            } else {
                LinearProgressIndicator(
                    progress = { animatedRatio },
                    color = barColor,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    gapSize = 0.dp,
                    drawStopIndicator = {},
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(999.dp))
                )
            }
            if (!isNeon) {
                Spacer(Modifier.height(7.dp))
                Text(
                    bi("状态: ${volume.status} · 已用 $pct%", "Status: ${volume.status} · Used $pct%"),
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = if (volume.usageRatio >= 0.88f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun DiskCard(disk: DiskHealth) {
    val style by AppVisualState.style.collectAsStateWithLifecycle()
    val isDark = MaterialTheme.colorScheme.background.red < 0.2f
    val isGlass = style.isGlass
    val isNeon = style.isNeon
    val cardShape = RoundedCornerShape(20.dp)
    val tempColor = when {
        disk.tempC >= 55 -> MaterialTheme.colorScheme.error
        disk.tempC >= 45 -> Color(if (isDark) NeonTokens.FILAMENT_AMBER else NeonTokens.LIGHT_FILAMENT_AMBER)
        isNeon -> Color(if (isDark) NeonTokens.FILAMENT_SOFT else NeonTokens.LIGHT_FILAMENT_ORANGE)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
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
                Text(
                    disk.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (disk.model.isNotBlank()) {
                    Text(
                        disk.model,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = if (isNeon) BorderStroke(0.75.dp, tempColor.copy(alpha = 0.30f)) else null
            ) {
                Text(
                    "${disk.tempC}°C · ${disk.smartStatus}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.Medium,
                    color = tempColor,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
        }
    }
}
