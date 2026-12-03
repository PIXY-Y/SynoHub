package com.synohub.core.dsm

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class VisualStyle {
    CLASSIC,
    GLASS
}

/**
 * Shared visual-style state readable across feature modules without extra boilerplate.
 */
object AppVisualState {
    const val MIN_GLASS_OPACITY = 0.15f
    const val MAX_GLASS_OPACITY = 0.92f
    const val DEFAULT_GLASS_OPACITY = 0.65f

    private val _style = MutableStateFlow(VisualStyle.CLASSIC)
    val style: StateFlow<VisualStyle> = _style.asStateFlow()

    private val _glassOpacity = MutableStateFlow(DEFAULT_GLASS_OPACITY)
    val glassOpacity: StateFlow<Float> = _glassOpacity.asStateFlow()

    fun clampOpacity(value: Float): Float = value.coerceIn(MIN_GLASS_OPACITY, MAX_GLASS_OPACITY)

    fun update(style: VisualStyle, opacity: Float) {
        _style.value = style
        _glassOpacity.value = clampOpacity(opacity)
    }
}

/**
 * Tracks one-time onboarding / first-visit hints per screen so clutter never lingers.
 */
object FirstVisitGuide {
    private const val PREFS_NAME = "synohub_first_visit_guides"

    const val KEY_HOME_DOCK = "guide_home_dock"
    const val KEY_SPOTLIGHT_TOUR_V1 = "guide_spotlight_tour_v1"
    const val KEY_BT_DOWNLOADS = "guide_bt_downloads"
    const val KEY_CLOUD_DRIVES = "guide_cloud_drives"
    const val KEY_PHOTO_VIEWER = "guide_photo_viewer"
    const val KEY_PHOTO_VIEWER_TOUR_V1 = "guide_photo_viewer_tour_v1"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isPending(context: Context, key: String): Boolean = !prefs(context).getBoolean(key, false)

    fun dismiss(context: Context, key: String) {
        prefs(context).edit().putBoolean(key, true).apply()
    }

    fun reset(context: Context, key: String) {
        prefs(context).edit().remove(key).apply()
    }
}
