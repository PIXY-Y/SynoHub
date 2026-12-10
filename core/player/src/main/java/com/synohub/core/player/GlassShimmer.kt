package com.synohub.core.player

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.synohub.core.dsm.AppVisualState
import com.synohub.core.dsm.NeonTokens

/**
 * Lightweight skeleton shimmer block harmonized for both Neon Nixie smoked glass and Liquid Glass.
 */
@Composable
fun GlassShimmerBox(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(14.dp)
) {
    val visualStyle by AppVisualState.style.collectAsStateWithLifecycle()
    val isDark = MaterialTheme.colorScheme.background.red < 0.2f
    val transition = rememberInfiniteTransition(label = "glassShimmer")
    val shift by transition.animateFloat(
        initialValue = -0.6f,
        targetValue = 1.6f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1150, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "shimmerShift"
    )
    val baseColor = when {
        visualStyle.isNeon && isDark -> Color(NeonTokens.CARD_SMOKED)
        visualStyle.isNeon -> Color(NeonTokens.LIGHT_CARD_ELEVATED)
        isDark -> Color(0xFF17171B)
        else -> Color(0xFFECEEF2)
    }
    val highlightColor = when {
        visualStyle.isNeon && isDark -> Color(NeonTokens.FILAMENT_ORANGE).copy(alpha = 0.14f)
        visualStyle.isNeon -> Color(NeonTokens.LIGHT_FILAMENT_ORANGE).copy(alpha = 0.10f)
        isDark -> Color.White.copy(alpha = 0.08f)
        else -> Color.White.copy(alpha = 0.65f)
    }
    val borderColor = when {
        visualStyle.isNeon && isDark -> Color.White.copy(alpha = 0.10f)
        visualStyle.isNeon -> Color(NeonTokens.LIGHT_BORDER_HAIRLINE)
        isDark -> Color.White.copy(alpha = 0.08f)
        else -> Color(0xFFE6E8EC)
    }
    val brush = Brush.linearGradient(
        colors = listOf(baseColor, highlightColor, baseColor),
        start = Offset(shift * 500f, 0f),
        end = Offset((shift + 0.55f) * 500f, 220f)
    )
    Box(
        modifier = modifier
            .clip(shape)
            .background(brush)
            .border(0.75.dp, borderColor, shape)
    )
}
