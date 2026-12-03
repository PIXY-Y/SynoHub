package com.synohub.ui.theme

import android.content.Context
import com.synohub.core.dsm.AppVisualState
import com.synohub.core.dsm.VisualStyle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Persists user-selected light/dark/system theme, visual style, and glass opacity.
 */
class ThemePreferenceStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _themeModeFlow = MutableStateFlow(loadMode())
    val themeModeFlow: StateFlow<ThemeMode> = _themeModeFlow.asStateFlow()

    private val _visualStyleFlow = MutableStateFlow(loadVisualStyle())
    val visualStyleFlow: StateFlow<VisualStyle> = _visualStyleFlow.asStateFlow()

    private val _glassOpacityFlow = MutableStateFlow(loadGlassOpacity())
    val glassOpacityFlow: StateFlow<Float> = _glassOpacityFlow.asStateFlow()

    init {
        AppVisualState.update(_visualStyleFlow.value, _glassOpacityFlow.value)
    }

    private fun loadMode(): ThemeMode {
        val raw = prefs.getString(KEY_THEME_MODE, null) ?: return ThemeMode.SYSTEM
        return ThemeMode.entries.firstOrNull { it.name == raw } ?: ThemeMode.SYSTEM
    }

    private fun loadVisualStyle(): VisualStyle {
        val raw = prefs.getString(KEY_VISUAL_STYLE, null) ?: return VisualStyle.CLASSIC
        return VisualStyle.entries.firstOrNull { it.name == raw } ?: VisualStyle.CLASSIC
    }

    private fun loadGlassOpacity(): Float =
        AppVisualState.clampOpacity(prefs.getFloat(KEY_GLASS_OPACITY, AppVisualState.DEFAULT_GLASS_OPACITY))

    fun setThemeMode(mode: ThemeMode) {
        if (_themeModeFlow.value == mode && prefs.getString(KEY_THEME_MODE, null) == mode.name) return
        prefs.edit().putString(KEY_THEME_MODE, mode.name).apply()
        _themeModeFlow.value = mode
    }

    fun setVisualStyle(style: VisualStyle) {
        if (_visualStyleFlow.value == style && prefs.getString(KEY_VISUAL_STYLE, null) == style.name) return
        prefs.edit().putString(KEY_VISUAL_STYLE, style.name).apply()
        _visualStyleFlow.value = style
        AppVisualState.update(style, _glassOpacityFlow.value)
    }

    fun setGlassOpacity(opacity: Float) {
        val clamped = AppVisualState.clampOpacity(opacity)
        if (_glassOpacityFlow.value == clamped && prefs.getFloat(KEY_GLASS_OPACITY, -1f) == clamped) return
        prefs.edit().putFloat(KEY_GLASS_OPACITY, clamped).apply()
        _glassOpacityFlow.value = clamped
        AppVisualState.update(_visualStyleFlow.value, clamped)
    }

    private companion object {
        const val PREFS_NAME = "synohub_ui_prefs"
        const val KEY_THEME_MODE = "theme_mode"
        const val KEY_VISUAL_STYLE = "visual_style"
        const val KEY_GLASS_OPACITY = "glass_opacity"
    }
}
