package com.synohub.ui.theme

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BrightnessAuto
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.AppLanguage
import com.synohub.core.dsm.AppVisualState
import com.synohub.core.dsm.NeonTokens
import com.synohub.core.dsm.VisualStyle
import com.synohub.core.dsm.bi
import dev.chrisbanes.haze.HazeDefaults
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.haze
import dev.chrisbanes.haze.hazeChild
import kotlin.math.roundToInt

val LocalVisualStyle = compositionLocalOf { VisualStyle.CLASSIC }
val LocalGlassOpacity = compositionLocalOf { AppVisualState.DEFAULT_GLASS_OPACITY }

enum class ThemeMode(val label: String) {
    SYSTEM("跟随系统"),
    LIGHT("浅色"),
    DARK("深色");

    fun displayLabel(): String = when (this) {
        SYSTEM -> bi("跟随系统", "System")
        LIGHT -> bi("浅色", "Light")
        DARK -> bi("深色", "Dark")
    }
}

private val NeonNixieDarkColors = darkColorScheme(
    primary = Color(NeonTokens.FILAMENT_ORANGE),
    onPrimary = Color(0xFF120804),
    primaryContainer = Color(NeonTokens.FILAMENT_CONTAINER),
    onPrimaryContainer = Color(NeonTokens.FILAMENT_SOFT),
    secondary = Color(NeonTokens.FILAMENT_AMBER),
    onSecondary = Color(0xFF120804),
    secondaryContainer = Color(0xFF1F1611),
    onSecondaryContainer = Color(0xFFE6D9D0),
    tertiary = Color(0xFFB8A99F),
    tertiaryContainer = Color(0xFF1A1512),
    background = Color(NeonTokens.BG_OBSIDIAN),
    onBackground = Color(NeonTokens.TEXT_WARM_WHITE),
    surface = Color(NeonTokens.SURFACE_SMOKED),
    onSurface = Color(NeonTokens.TEXT_WARM_WHITE),
    surfaceVariant = Color(NeonTokens.CARD_SMOKED_ELEVATED),
    onSurfaceVariant = Color(NeonTokens.TEXT_MUTED_ASH),
    surfaceContainerLowest = Color(0xFF090807),
    surfaceContainerLow = Color(NeonTokens.CARD_SMOKED),
    surfaceContainer = Color(NeonTokens.CARD_SMOKED_ELEVATED),
    surfaceContainerHigh = Color(NeonTokens.CARD_SMOKED_HIGH),
    surfaceContainerHighest = Color(NeonTokens.CARD_SMOKED_HIGHEST),
    outline = Color(NeonTokens.BORDER_WARM),
    outlineVariant = Color(NeonTokens.BORDER_HAIRLINE),
    error = Color(0xFFFF4D3D),
    onError = Color(0xFF160403),
    errorContainer = Color(0xFF36100C),
    onErrorContainer = Color(0xFFFFB4AB)
)

private val NeonNixieLightColors = lightColorScheme(
    primary = Color(NeonTokens.LIGHT_FILAMENT_ORANGE),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(NeonTokens.LIGHT_FILAMENT_CONTAINER),
    onPrimaryContainer = Color(0xFFD93F00),
    secondary = Color(NeonTokens.LIGHT_FILAMENT_AMBER),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFF2F3F6),
    onSecondaryContainer = Color(0xFF1E2026),
    tertiary = Color(0xFF6B7280),
    tertiaryContainer = Color(0xFFEDF0F4),
    background = Color(NeonTokens.LIGHT_BG_CERAMIC),
    onBackground = Color(NeonTokens.LIGHT_TEXT_ESPRESSO),
    surface = Color(NeonTokens.LIGHT_SURFACE_IVORY),
    onSurface = Color(NeonTokens.LIGHT_TEXT_ESPRESSO),
    surfaceVariant = Color(NeonTokens.LIGHT_CARD_ELEVATED),
    onSurfaceVariant = Color(NeonTokens.LIGHT_TEXT_STONE),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(NeonTokens.LIGHT_CARD_IVORY),
    surfaceContainer = Color(NeonTokens.LIGHT_CARD_ELEVATED),
    surfaceContainerHigh = Color(NeonTokens.LIGHT_CARD_HIGH),
    surfaceContainerHighest = Color(NeonTokens.LIGHT_CARD_HIGHEST),
    outline = Color(NeonTokens.LIGHT_BORDER_SAND),
    outlineVariant = Color(NeonTokens.LIGHT_BORDER_HAIRLINE),
    error = Color(0xFFC93B2B),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFCE2DE),
    onErrorContainer = Color(0xFF5E160E)
)

private fun glassLightColors(opacity: Float) = lightColorScheme(
    primary = Color(0xFF141416),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFEEEEF1),
    onPrimaryContainer = Color(0xFF141416),
    secondary = Color(0xFF3F3F46),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFF2F2F5),
    onSecondaryContainer = Color(0xFF18181B),
    tertiary = Color(0xFF52525B),
    tertiaryContainer = Color(0xFFF4F4F6),
    background = Color(0xFFF6F7F9),
    onBackground = Color(0xFF111113),
    surface = Color(0xFFF6F7F9),
    onSurface = Color(0xFF111113),
    surfaceVariant = Color(0xFFF0F1F4),
    onSurfaceVariant = Color(0xFF71717A),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFF3F4F6),
    surfaceContainerHigh = Color(0xFFECEEF1),
    surfaceContainerHighest = Color(0xFFE4E6EB),
    outline = Color(0xFFD4D4D8),
    outlineVariant = Color(0xFFE6E8EC)
)

private fun glassDarkColors(opacity: Float) = darkColorScheme(
    primary = Color(0xFFF4F4F5),
    onPrimary = Color(0xFF0A0A0C),
    primaryContainer = Color(0xFF27272C),
    onPrimaryContainer = Color(0xFFF4F4F5),
    secondary = Color(0xFFA1A1AA),
    onSecondary = Color(0xFF0A0A0C),
    secondaryContainer = Color(0xFF222227),
    onSecondaryContainer = Color(0xFFE4E4E7),
    tertiary = Color(0xFF71717A),
    tertiaryContainer = Color(0xFF1E1E22),
    background = Color(0xFF0A0A0C),
    onBackground = Color(0xFFF5F5F7),
    surface = Color(0xFF0A0A0C),
    onSurface = Color(0xFFF5F5F7),
    surfaceVariant = Color(0xFF1A1A1F),
    onSurfaceVariant = Color(0xFFA1A1AA),
    surfaceContainerLowest = Color(0xFF111114),
    surfaceContainerLow = Color(0xFF17171B),
    surfaceContainer = Color(0xFF1F1F24),
    surfaceContainerHigh = Color(0xFF27272D),
    surfaceContainerHighest = Color(0xFF313138),
    outline = Color(0xFF3F3F46),
    outlineVariant = Color(0xFF2A2A30)
)

@Composable
fun SynoHubTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    visualStyle: VisualStyle = VisualStyle.CLASSIC,
    glassOpacity: Float = AppVisualState.DEFAULT_GLASS_OPACITY,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val clampedOpacity = AppVisualState.clampOpacity(glassOpacity)
    val colors = when {
        visualStyle.isNeon && darkTheme -> NeonNixieDarkColors
        visualStyle.isNeon -> NeonNixieLightColors
        visualStyle == VisualStyle.GLASS && darkTheme -> glassDarkColors(clampedOpacity)
        visualStyle == VisualStyle.GLASS -> glassLightColors(clampedOpacity)
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        else -> NeonNixieDarkColors
    }

    CompositionLocalProvider(
        LocalVisualStyle provides visualStyle,
        LocalGlassOpacity provides clampedOpacity
    ) {
        MaterialTheme(
            colorScheme = colors,
            content = content
        )
    }
}

/**
 * Compact monochrome icon button with a dropdown to switch ThemeMode and AppLanguage.
 */
@Composable
fun ThemeModeMenuButton(
    themeMode: ThemeMode,
    onChangeThemeMode: (ThemeMode) -> Unit,
    modifier: Modifier = Modifier,
    appLanguage: AppLanguage = AppLanguage.SYSTEM,
    onChangeLanguage: ((AppLanguage) -> Unit)? = null
) {
    var expanded by remember { mutableStateOf(false) }
    val currentIcon = when (themeMode) {
        ThemeMode.SYSTEM -> Icons.Outlined.BrightnessAuto
        ThemeMode.LIGHT -> Icons.Outlined.LightMode
        ThemeMode.DARK -> Icons.Outlined.DarkMode
    }

    Box {
        IconButton(onClick = { expanded = true }, modifier = modifier) {
            Icon(
                currentIcon,
                contentDescription = bi("外观与语言", "Theme & Language"),
                modifier = Modifier.size(20.dp)
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            val entries = listOf(
                Triple(ThemeMode.SYSTEM, bi("跟随系统", "System Theme"), Icons.Outlined.BrightnessAuto),
                Triple(ThemeMode.LIGHT, bi("浅色模式", "Light Mode"), Icons.Outlined.LightMode),
                Triple(ThemeMode.DARK, bi("深色模式", "Dark Mode"), Icons.Outlined.DarkMode)
            )
            entries.forEach { (mode, title, icon) ->
                DropdownMenuItem(
                    text = { Text(title) },
                    leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    trailingIcon = if (themeMode == mode) {
                        { Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
                    } else null,
                    onClick = {
                        expanded = false
                        onChangeThemeMode(mode)
                    }
                )
            }
            if (onChangeLanguage != null) {
                HorizontalDivider()
                val langEntries = listOf(
                    AppLanguage.SYSTEM to bi("语言：跟随系统", "Language: System"),
                    AppLanguage.ZH to "中文",
                    AppLanguage.EN to "English"
                )
                langEntries.forEach { (lang, label) ->
                    DropdownMenuItem(
                        text = { Text(label) },
                        leadingIcon = { Icon(Icons.Outlined.Translate, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        trailingIcon = if (appLanguage == lang) {
                            { Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
                        } else null,
                        onClick = {
                            expanded = false
                            onChangeLanguage(lang)
                        }
                    )
                }
            }
        }
    }
}

@Composable
internal fun LiveGlassOpacityPreview(
    glassOpacity: Float,
    modifier: Modifier = Modifier
) {
    val previewHaze = remember { HazeState() }
    val isDark = MaterialTheme.colorScheme.background.red < 0.2f
    val glassBg = if (isDark) {
        Color(0xFF18181C).copy(alpha = glassOpacity)
    } else {
        Color(0xFFECEEF2).copy(alpha = (glassOpacity * 0.88f).coerceIn(0.45f, 0.88f))
    }
    val rimColor = if (isDark) Color.White.copy(alpha = 0.20f) else Color.White.copy(alpha = 0.92f)
    val blurDp = (10f + (1f - glassOpacity) * 18f).dp
    val barStrong = if (isDark) Color(0xFFF4F4F5) else Color(0xFF18181B)
    val barMid = Color(0xFF71717A)
    val barSoft = if (isDark) Color(0xFF52525B) else Color(0xFFA1A1AA)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(74.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (isDark) Color(0xFF111114) else Color(0xFFECEEF1))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .haze(state = previewHaze)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(26.dp).clip(CircleShape).background(barStrong.copy(alpha = 0.85f)))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.width(72.dp).height(8.dp).clip(RoundedCornerShape(4.dp)).background(barMid.copy(alpha = 0.72f)))
                    Box(Modifier.width(48.dp).height(6.dp).clip(RoundedCornerShape(3.dp)).background(barSoft.copy(alpha = 0.65f)))
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Box(
                        Modifier
                            .width(56.dp)
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(barMid.copy(alpha = 0.72f))
                    )
                    Box(
                        Modifier
                            .width(36.dp)
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(barSoft.copy(alpha = 0.72f))
                    )
                }
                Box(
                    Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(barSoft.copy(alpha = 0.25f))
                        .border(2.dp, barStrong.copy(alpha = 0.8f), CircleShape)
                )
            }
        }
        Surface(
            color = Color.Transparent,
            shape = RoundedCornerShape(999.dp),
            border = BorderStroke(1.dp, rimColor),
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(999.dp))
                .hazeChild(
                    state = previewHaze,
                    style = HazeDefaults.style(
                        backgroundColor = Color.Transparent,
                        tint = HazeTint(glassBg),
                        blurRadius = blurDp
                    )
                )
        ) {
            Text(
                text = bi(
                    "悬浮玻璃实时效果 · ${(glassOpacity * 100).roundToInt()}%",
                    "Live Glass Preview · ${(glassOpacity * 100).roundToInt()}%"
                ),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
            )
        }
    }
}

@Composable
internal fun LiveNeonNixiePreview(modifier: Modifier = Modifier) {
    val isDark = MaterialTheme.colorScheme.background.red < 0.2f
    val orange = Color(if (isDark) NeonTokens.FILAMENT_ORANGE else NeonTokens.LIGHT_FILAMENT_ORANGE)
    val amber = Color(if (isDark) NeonTokens.FILAMENT_AMBER else NeonTokens.LIGHT_FILAMENT_AMBER)
    val bgColor = Color(if (isDark) NeonTokens.BG_OBSIDIAN else NeonTokens.LIGHT_SURFACE_IVORY)
    val circleBg = Color(if (isDark) NeonTokens.CARD_SMOKED else NeonTokens.LIGHT_CARD_IVORY)
    val titleColor = Color(if (isDark) NeonTokens.TEXT_WARM_WHITE else NeonTokens.LIGHT_TEXT_ESPRESSO)
    val subColor = Color(if (isDark) NeonTokens.TEXT_MUTED_ASH else NeonTokens.LIGHT_TEXT_STONE)
    val rimColor = if (isDark) Color.White.copy(alpha = 0.14f) else Color(NeonTokens.LIGHT_BORDER_SAND)
    val shape = RoundedCornerShape(14.dp)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(74.dp)
            .clip(shape)
            .background(bgColor)
            .border(1.dp, rimColor, shape)
            .drawBehind {
                drawLine(
                    color = orange.copy(alpha = if (isDark) 0.42f else 0.30f),
                    start = Offset(size.width * 0.20f, 1.5f),
                    end = Offset(size.width * 0.80f, 1.5f),
                    strokeWidth = 2f
                )
            }
            .padding(horizontal = 14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(circleBg)
                        .border(2.dp, orange, CircleShape)
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = if (isDark) bi("氖气单色辉光 · 暗夜", "Neon Nixie · Dark") else bi("氖气单色辉光 · 白昼", "Neon Nixie · Light"),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = titleColor
                    )
                    Text(
                        text = if (isDark) bi("黑曜石深色画布 · 单色灯丝高光", "Obsidian smoked glass · single-hue glow")
                        else bi("冷白钛金画布 · 高亮氖橙灯丝", "Alabaster titanium · signal Nixie glow"),
                        style = MaterialTheme.typography.labelSmall,
                        color = subColor
                    )
                }
            }
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = orange.copy(alpha = if (isDark) 0.14f else 0.10f),
                border = BorderStroke(1.dp, orange.copy(alpha = 0.45f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(amber))
                    Text(
                        text = if (isDark) "NIXIE DARK" else "NIXIE LIGHT",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = amber
                    )
                }
            }
        }
    }
}
