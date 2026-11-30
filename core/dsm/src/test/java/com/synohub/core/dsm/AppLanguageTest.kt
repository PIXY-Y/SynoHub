package com.synohub.core.dsm

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLanguageTest {
    @After
    fun resetLocale() {
        AppLocale.update(AppLanguage.ZH)
    }

    @Test
    fun resolveEnglishRespectsSystemAndExplicitOverrides() {
        assertFalse(AppLocale.resolveEnglish(AppLanguage.ZH, "en"))
        assertTrue(AppLocale.resolveEnglish(AppLanguage.EN, "zh"))
        assertFalse(AppLocale.resolveEnglish(AppLanguage.SYSTEM, "zh"))
        assertTrue(AppLocale.resolveEnglish(AppLanguage.SYSTEM, "en"))
    }

    @Test
    fun biSwitchesImmediatelyWithAppLocaleUpdate() {
        AppLocale.update(AppLanguage.ZH)
        assertEquals("状态", bi("状态", "Home"))

        AppLocale.update(AppLanguage.EN)
        assertEquals("Home", bi("状态", "Home"))
    }
}
