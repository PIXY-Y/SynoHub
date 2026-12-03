package com.synohub.core.dsm

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class AppVisualStyleTest {

    @After
    fun resetState() {
        AppVisualState.update(VisualStyle.CLASSIC, AppVisualState.DEFAULT_GLASS_OPACITY)
    }

    @Test
    fun clampsGlassOpacityAndUpdatesSharedState() {
        assertEquals(AppVisualState.MIN_GLASS_OPACITY, AppVisualState.clampOpacity(0.10f), 0.0001f)
        assertEquals(AppVisualState.MAX_GLASS_OPACITY, AppVisualState.clampOpacity(0.99f), 0.0001f)
        assertEquals(0.15f, AppVisualState.MIN_GLASS_OPACITY, 0.0001f)
        assertEquals(0.65f, AppVisualState.DEFAULT_GLASS_OPACITY, 0.0001f)

        AppVisualState.update(VisualStyle.GLASS, 0.85f)
        assertEquals(VisualStyle.GLASS, AppVisualState.style.value)
        assertEquals(0.85f, AppVisualState.glassOpacity.value, 0.0001f)

        AppVisualState.update(VisualStyle.CLASSIC, 0.05f)
        assertEquals(VisualStyle.CLASSIC, AppVisualState.style.value)
        assertEquals(AppVisualState.MIN_GLASS_OPACITY, AppVisualState.glassOpacity.value, 0.0001f)
    }
}
