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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.AppLanguage
import com.synohub.core.dsm.AppVisualState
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

private val LightColors = lightColorScheme(
    primary = Color(0xFF141414),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFEAEAEA),
    onPrimaryContainer = Color(0xFF141414),
    secondary = Color(0xFF404040),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFEFEFEF),
    onSecondaryContainer = Color(0xFF141414),
    tertiary = Color(0xFF666666),
    tertiaryContainer = Color(0xFFF3F3F3),
    background = Color(0xFFFAFAFA),
    onBackground = Color(0xFF111111),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF111111),
    surfaceVariant = Color(0xFFF2F2F2),
    onSurfaceVariant = Color(0xFF666666),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF4F4F4),
    surfaceContainer = Color(0xFFEEEEEE),
    surfaceContainerHigh = Color(0xFFE7E7E7),
    surfaceContainerHighest = Color(0xFFDFDFDF),
    outline = Color(0xFFCCCCCC),
    outlineVariant = Color(0xFFE5E5E5)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFF5F5F5),
    onPrimary = Color(0xFF111111),
    primaryContainer = Color(0xFF2B2B2B),
    onPrimaryContainer = Color(0xFFF5F5F5),
    secondary = Color(0xFFB3B3B3),
    onSecondary = Color(0xFF111111),
    secondaryContainer = Color(0xFF262626),
    onSecondaryContainer = Color(0xFFEAEAEA),
    tertiary = Color(0xFF999999),
    tertiaryContainer = Color(0xFF202020),
    background = Color(0xFF0E0E0E),
    onBackground = Color(0xFFF5F5F5),
    surface = Color(0xFF151515),
    onSurface = Color(0xFFF5F5F5),
    surfaceVariant = Color(0xFF222222),
    onSurfaceVariant = Color(0xFF9E9E9E),
    surfaceContainerLowest = Color(0xFF0A0A0A),
    surfaceContainerLow = Color(0xFF1B1B1B),
    surfaceContainer = Color(0xFF222222),
    surfaceContainerHigh = Color(0xFF2A2A2A),
    surfaceContainerHighest = Color(0xFF333333),
    outline = Color(0xFF424242),
    outlineVariant = Color(0xFF2C2C2C)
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
        visualStyle == VisualStyle.GLASS && darkTheme -> glassDarkColors(clampedOpacity)
        visualStyle == VisualStyle.GLASS -> glassLightColors(clampedOpacity)
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColors
        else -> LightColors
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
