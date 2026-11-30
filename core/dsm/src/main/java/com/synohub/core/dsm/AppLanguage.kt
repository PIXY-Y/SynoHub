package com.synohub.core.dsm

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

enum class AppLanguage {
    SYSTEM,
    ZH,
    EN
}

/**
 * Holds the active in-app language preference so Compose screens recompose immediately on switch.
 */
object AppLocale {
    private val _language = MutableStateFlow(AppLanguage.SYSTEM)
    val language: StateFlow<AppLanguage> = _language.asStateFlow()

    @Volatile
    var isEnglish: Boolean = false
        private set

    private val _isEnglishFlow = MutableStateFlow(false)
    val isEnglishFlow: StateFlow<Boolean> = _isEnglishFlow.asStateFlow()

    fun resolveEnglish(mode: AppLanguage, systemLanguage: String = Locale.getDefault().language): Boolean =
        when (mode) {
            AppLanguage.EN -> true
            AppLanguage.ZH -> false
            AppLanguage.SYSTEM -> !systemLanguage.equals("zh", ignoreCase = true)
        }

    fun update(mode: AppLanguage) {
        val en = resolveEnglish(mode)
        _language.value = mode
        isEnglish = en
        _isEnglishFlow.value = en
    }
}

fun bi(zh: String, en: String): String = if (AppLocale.isEnglish) en else zh

/**
 * Persists user-selected in-app language mode in local SharedPreferences.
 */
class AppLanguageStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _languageFlow = MutableStateFlow(loadLanguage())
    val languageFlow: StateFlow<AppLanguage> = _languageFlow.asStateFlow()

    init {
        AppLocale.update(_languageFlow.value)
    }

    private fun loadLanguage(): AppLanguage {
        val raw = prefs.getString(KEY_LANGUAGE, null) ?: return AppLanguage.SYSTEM
        return AppLanguage.entries.firstOrNull { it.name == raw } ?: AppLanguage.SYSTEM
    }

    fun setLanguage(mode: AppLanguage) {
        if (_languageFlow.value != mode || prefs.getString(KEY_LANGUAGE, null) != mode.name) {
            prefs.edit().putString(KEY_LANGUAGE, mode.name).apply()
            _languageFlow.value = mode
        }
        AppLocale.update(mode)
    }

    private companion object {
        const val PREFS_NAME = "synohub_ui_prefs"
        const val KEY_LANGUAGE = "app_language"
    }
}
