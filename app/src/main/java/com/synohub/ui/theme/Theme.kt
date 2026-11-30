package com.synohub.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BrightnessAuto
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

enum class ThemeMode(val label: String) {
    SYSTEM("跟随系统"),
    LIGHT("浅色"),
    DARK("深色")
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

@Composable
fun SynoHubTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val colors = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColors
        else -> LightColors
    }

    MaterialTheme(
        colorScheme = colors,
        content = content
    )
}

/**
 * Compact monochrome icon button with a dropdown to switch between System, Light, and Dark modes.
 */
@Composable
fun ThemeModeMenuButton(
    themeMode: ThemeMode,
    onChangeThemeMode: (ThemeMode) -> Unit,
    modifier: Modifier = Modifier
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
                contentDescription = "外观主题：${themeMode.label}",
                modifier = Modifier.size(20.dp)
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            val entries = listOf(
                Triple(ThemeMode.SYSTEM, "跟随系统", Icons.Outlined.BrightnessAuto),
                Triple(ThemeMode.LIGHT, "浅色模式", Icons.Outlined.LightMode),
                Triple(ThemeMode.DARK, "深色模式", Icons.Outlined.DarkMode)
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
        }
    }
}
