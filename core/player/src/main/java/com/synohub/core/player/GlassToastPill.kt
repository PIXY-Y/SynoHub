package com.synohub.core.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.synohub.core.dsm.AppVisualState
import com.synohub.core.dsm.NeonTokens

private val errorCues = listOf("失败", "未能", "错误", "无法", "error", "failed")
private val successCues = listOf("已", "完成", "成功", "copied", "added", "moved", "restored")

/** Floating iOS-style pill toast replacing Material 3 dark snackbar bricks. */
@Composable
fun GlassToastPill(
    data: SnackbarData,
    forceDark: Boolean = false
) {
    val visualStyle by AppVisualState.style.collectAsStateWithLifecycle()
    val isNeon = visualStyle.isNeon
    val isDark = forceDark || MaterialTheme.colorScheme.background.red < 0.2f
    val msg = data.visuals.message
    val lower = msg.lowercase()
    val dotColor = when {
        errorCues.any { it in lower } -> Color(0xFFDC2626)
        isNeon -> Color(if (isDark) NeonTokens.FILAMENT_ORANGE else NeonTokens.LIGHT_FILAMENT_ORANGE)
        successCues.any { it in lower } -> Color(0xFF16A34A)
        else -> MaterialTheme.colorScheme.primary
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = when {
                isNeon && isDark -> Color(0xFF12100F)
                isNeon -> Color(NeonTokens.LIGHT_SURFACE_IVORY)
                isDark -> Color(0xFF1E1E24)
                else -> Color.White
            },
            border = BorderStroke(
                width = 1.dp,
                color = when {
                    isNeon && isDark -> Color(NeonTokens.FILAMENT_ORANGE).copy(alpha = 0.28f)
                    isNeon -> Color(NeonTokens.LIGHT_BORDER_SAND)
                    isDark -> Color.White.copy(alpha = 0.16f)
                    else -> Color(0xFFE6E8EC)
                }
            ),
            modifier = Modifier
                .widthIn(max = 420.dp)
                .shadow(
                    elevation = 10.dp,
                    shape = RoundedCornerShape(999.dp),
                    ambientColor = Color.Black.copy(alpha = 0.12f),
                    spotColor = Color.Black.copy(alpha = 0.12f),
                    clip = false
                )
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
                Text(
                    text = msg,
                    style = MaterialTheme.typography.labelLarge,
                    color = when {
                        isNeon && isDark -> Color(NeonTokens.TEXT_WARM_WHITE)
                        isNeon -> Color(NeonTokens.LIGHT_TEXT_ESPRESSO)
                        isDark -> Color(0xFFF5F5F7)
                        else -> Color(0xFF141416)
                    },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                data.visuals.actionLabel?.let { label ->
                    TextButton(
                        onClick = { data.performAction() },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}
