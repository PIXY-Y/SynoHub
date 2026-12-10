package com.synohub.core.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.synohub.core.dsm.AppVisualState
import com.synohub.core.dsm.NeonTokens
import com.synohub.core.dsm.VisualStyle
import com.synohub.core.dsm.bi
import dev.chrisbanes.haze.HazeDefaults
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeChild

/**
 * Floating iOS Liquid Glass action bar (or Classic docked bar) replacing the bottom Dock during
 * multi-selection with silky spring slide + scale + fade transitions.
 */
@Composable
fun GlassFloatingActionBar(
    visible: Boolean,
    hazeState: HazeState?,
    modifier: Modifier = Modifier,
    maxWidth: Dp = 440.dp,
    content: @Composable RowScope.() -> Unit
) {
    val visualStyle by AppVisualState.style.collectAsStateWithLifecycle()
    val glassOpacity by AppVisualState.glassOpacity.collectAsStateWithLifecycle()
    val isDark = MaterialTheme.colorScheme.background.red < 0.2f

    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(tween(180)) +
            slideInVertically(
                animationSpec = spring(
                    dampingRatio = 0.82f,
                    stiffness = Spring.StiffnessMediumLow
                )
            ) { it / 2 } +
            scaleIn(initialScale = 0.94f, animationSpec = tween(180)),
        exit = fadeOut(tween(140)) +
            slideOutVertically(animationSpec = tween(140)) { it / 2 } +
            scaleOut(targetScale = 0.94f, animationSpec = tween(140))
    ) {
        if (visualStyle.usesFloatingDock) {
            val isNeon = visualStyle.isNeon
            val glassBg = when {
                isNeon && isDark -> Color(NeonTokens.CARD_SMOKED).copy(alpha = 0.92f)
                isNeon -> Color(NeonTokens.LIGHT_SURFACE_IVORY).copy(alpha = 0.95f)
                isDark -> Color(0xFF18181C).copy(alpha = (glassOpacity * 0.88f).coerceIn(0.45f, 0.88f))
                else -> Color(0xFFECEEF2).copy(alpha = (glassOpacity * 0.84f).coerceIn(0.42f, 0.84f))
            }
            val rimColor = when {
                isNeon && isDark -> Color.White.copy(alpha = 0.14f)
                isNeon -> Color(NeonTokens.LIGHT_BORDER_SAND)
                isDark -> Color.White.copy(alpha = 0.16f)
                else -> Color.White.copy(alpha = 0.92f)
            }
            val blurDp = if (isNeon) 16.dp else (14f + (1f - glassOpacity) * 16f).dp
            val backdropModifier = if (hazeState != null) {
                Modifier.hazeChild(
                    state = hazeState,
                    style = HazeDefaults.style(
                        backgroundColor = Color.Transparent,
                        tint = HazeTint(glassBg),
                        blurRadius = blurDp
                    )
                )
            } else {
                Modifier.background(glassBg)
            }

            Surface(
                shape = RoundedCornerShape(999.dp),
                color = Color.Transparent,
                border = BorderStroke(1.dp, rimColor),
                modifier = Modifier
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .widthIn(max = maxWidth)
                    .shadow(
                        elevation = 16.dp,
                        shape = RoundedCornerShape(999.dp),
                        ambientColor = if (isNeon) Color(NeonTokens.FILAMENT_ORANGE).copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.14f),
                        spotColor = Color.Black.copy(alpha = 0.16f),
                        clip = false
                    )
                    .clip(RoundedCornerShape(999.dp))
                    .then(backdropModifier)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                    content = content
                )
            }
        } else {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 4.dp,
                shadowElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.navigationBarsPadding()) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                        content = content
                    )
                }
            }
        }
    }
}

/**
 * Compact icon + label action item designed for [GlassFloatingActionBar].
 */
@Composable
fun GlassBarActionItem(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = MaterialTheme.colorScheme.onSurface
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .alpha(if (enabled) 1f else 0.38f)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Pure White Liquid Glass top selection header with animated item count pill and trailing actions.
 */
@Composable
fun GlassSelectionHeader(
    selectedCount: Int,
    closeDescription: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val visualStyle by AppVisualState.style.collectAsStateWithLifecycle()
    val isDark = MaterialTheme.colorScheme.background.red < 0.2f
    val isLightGlass = visualStyle == VisualStyle.GLASS && !isDark
    val containerColor = when {
        visualStyle.isNeon && isDark -> Color(0xFF0E0C0B)
        visualStyle.isNeon -> Color(NeonTokens.LIGHT_SURFACE_IVORY)
        isLightGlass -> Color.White
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    val hairlineColor = when {
        visualStyle.isNeon && isDark -> Color.White.copy(alpha = 0.12f)
        visualStyle.isNeon -> Color(NeonTokens.LIGHT_BORDER_SAND)
        isLightGlass -> Color(0xFFE8EAEE)
        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
    }

    Surface(
        color = containerColor,
        tonalElevation = if (isLightGlass) 0.dp else 2.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                IconButton(onClick = onClose) {
                    Icon(Icons.Outlined.Close, contentDescription = closeDescription)
                }
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.1f)
                    ) {
                        AnimatedContent(
                            targetState = selectedCount,
                            transitionSpec = {
                                (fadeIn(tween(140)) + scaleIn(initialScale = 0.92f, animationSpec = tween(140)))
                                    .togetherWith(fadeOut(tween(100)))
                            },
                            label = "selectionCount"
                        ) { count ->
                            Text(
                                text = bi("已选 $count 项", "$count selected"),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
                actions()
            }
            HorizontalDivider(thickness = 0.75.dp, color = hairlineColor)
        }
    }
}

/**
 * Floating translucent Liquid Glass pill for transient HUD readouts (e.g. pinch grid column density).
 */
@Composable
fun GlassHudPill(
    visible: Boolean,
    text: String,
    modifier: Modifier = Modifier
) {
    val visualStyle by AppVisualState.style.collectAsStateWithLifecycle()
    val isDark = MaterialTheme.colorScheme.background.red < 0.2f
    val bgColor = when {
        visualStyle.isNeon && isDark -> Color(0xFF12100F).copy(alpha = 0.94f)
        visualStyle.isNeon -> Color(NeonTokens.LIGHT_SURFACE_IVORY).copy(alpha = 0.95f)
        isDark -> Color(0xFF1F2026).copy(alpha = 0.9f)
        else -> Color.White.copy(alpha = 0.92f)
    }
    val borderColor = when {
        visualStyle.isNeon && isDark -> Color(NeonTokens.FILAMENT_ORANGE).copy(alpha = 0.30f)
        visualStyle.isNeon -> Color(NeonTokens.LIGHT_BORDER_SAND)
        isDark -> Color.White.copy(alpha = 0.18f)
        else -> Color(0xFFE5E7EB)
    }
    val textColor = when {
        visualStyle.isNeon && isDark -> Color(NeonTokens.TEXT_WARM_WHITE)
        visualStyle.isNeon -> Color(NeonTokens.LIGHT_TEXT_ESPRESSO)
        isDark -> Color(0xFFF5F5F7)
        else -> Color(0xFF141416)
    }

    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(tween(150)) + scaleIn(initialScale = 0.88f, animationSpec = tween(150)),
        exit = fadeOut(tween(220)) + scaleOut(targetScale = 0.92f, animationSpec = tween(220))
    ) {
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = bgColor,
            border = BorderStroke(1.dp, borderColor),
            modifier = Modifier.shadow(
                elevation = 10.dp,
                shape = RoundedCornerShape(999.dp),
                ambientColor = Color.Black.copy(alpha = 0.12f),
                spotColor = Color.Black.copy(alpha = 0.12f),
                clip = false
            )
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = textColor,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
            )
        }
    }
}
