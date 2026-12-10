package com.synohub.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.bi
import com.synohub.core.network.EasyTierUplinkTransport

@Composable
internal fun EasyTierDirectUplinkToggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    isEasyTierConnected: Boolean = false,
    activeTransport: EasyTierUplinkTransport? = null,
    showStatusChip: Boolean = false
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        bi("仅 EasyTier 直走 Wi-Fi 或移动数据", "Use Wi-Fi or mobile data for EasyTier only"),
                        style = MaterialTheme.typography.labelLarge
                    )
                    Text(
                        bi(
                            "默认关闭，不影响其他流量；若当前 VPN 禁止旁路，请去代理软件里排除 SynoHub。",
                            "Off by default; other traffic keeps its routes. If blocked by a VPN, exclude SynoHub in your proxy app."
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = checked, onCheckedChange = null, enabled = enabled)
            }
            if (showStatusChip) {
                val isActuallyDirect = checked && isEasyTierConnected && activeTransport != null
                val (chipBg, dotColor, chipTextColor, chipLabel) = when {
                    isActuallyDirect && activeTransport == EasyTierUplinkTransport.WIFI -> Quad(
                        MaterialTheme.colorScheme.primaryContainer,
                        MaterialTheme.colorScheme.primary,
                        MaterialTheme.colorScheme.onPrimaryContainer,
                        bi("实际生效：已直走 Wi-Fi", "Active: direct via Wi-Fi")
                    )
                    isActuallyDirect && activeTransport == EasyTierUplinkTransport.CELLULAR -> Quad(
                        MaterialTheme.colorScheme.primaryContainer,
                        MaterialTheme.colorScheme.primary,
                        MaterialTheme.colorScheme.onPrimaryContainer,
                        bi("实际生效：已直走移动数据", "Active: direct via mobile data")
                    )
                    checked -> Quad(
                        MaterialTheme.colorScheme.surfaceContainerHigh,
                        MaterialTheme.colorScheme.onSurfaceVariant,
                        MaterialTheme.colorScheme.onSurfaceVariant,
                        bi("开关已打开 · 等待 EasyTier 通道启用", "Switch on · waiting for EasyTier route")
                    )
                    else -> Quad(
                        MaterialTheme.colorScheme.surfaceContainer,
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        MaterialTheme.colorScheme.onSurfaceVariant,
                        bi("开关已关闭 · 跟随系统网络", "Switch off · using default network")
                    )
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = chipBg
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(dotColor)
                        )
                        Text(
                            text = chipLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = chipTextColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
