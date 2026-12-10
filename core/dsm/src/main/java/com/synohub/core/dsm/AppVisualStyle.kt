package com.synohub.core.dsm

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class VisualStyle {
    CLASSIC,
    GLASS;

    val isNeon: Boolean get() = this == CLASSIC
    val isGlass: Boolean get() = this == GLASS
    val usesFloatingDock: Boolean get() = true
}

/**
 * Shared ARGB hex tokens for the monochrome Neon Nixie visual style across all modules.
 */
object NeonTokens {
    const val BG_OBSIDIAN = 0xFF060607L
    const val SURFACE_SMOKED = 0xFF0B0A09L
    const val CARD_SMOKED = 0xFF11100FL
    const val CARD_SMOKED_ELEVATED = 0xFF181513L
    const val CARD_SMOKED_HIGH = 0xFF211C19L
    const val CARD_SMOKED_HIGHEST = 0xFF2B2420L
    const val FILAMENT_ORANGE = 0xFFFF6A1FL
    const val FILAMENT_AMBER = 0xFFFF8C3AL
    const val FILAMENT_SOFT = 0xFFFFB27AL
    const val FILAMENT_CONTAINER = 0xFF2D160BL
    const val TEXT_WARM_WHITE = 0xFFF2ECE8L
    const val TEXT_MUTED_ASH = 0xFF9C918AL
    const val BORDER_WARM = 0xFF2C2622L
    const val BORDER_HAIRLINE = 0xFF231E1BL

    const val LIGHT_BG_CERAMIC = 0xFFF4F5F7L
    const val LIGHT_SURFACE_IVORY = 0xFFFFFFFFL
    const val LIGHT_CARD_IVORY = 0xFFFFFFFFL
    const val LIGHT_CARD_ELEVATED = 0xFFF2F3F6L
    const val LIGHT_CARD_HIGH = 0xFFEAECF0L
    const val LIGHT_CARD_HIGHEST = 0xFFE2E5EBL
    const val LIGHT_FILAMENT_ORANGE = 0xFFFF550DL
    const val LIGHT_FILAMENT_AMBER = 0xFFFF7A26L
    const val LIGHT_FILAMENT_CONTAINER = 0xFFFFF1EBL
    const val LIGHT_TEXT_ESPRESSO = 0xFF121316L
    const val LIGHT_TEXT_STONE = 0xFF6B7280L
    const val LIGHT_BORDER_SAND = 0xFFE4E7ECL
    const val LIGHT_BORDER_HAIRLINE = 0xFFEDF0F4L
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
    const val KEY_SPOTLIGHT_TOUR_V2 = "guide_spotlight_tour_v2"
    const val KEY_PHOTOS_GESTURES_V1 = "guide_photos_gestures_v1"
    const val KEY_FILES_GESTURES_V1 = "guide_files_gestures_v1"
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
