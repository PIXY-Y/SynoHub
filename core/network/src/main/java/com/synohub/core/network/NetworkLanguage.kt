package com.synohub.core.network

/** Mirrors the resolved app language without depending on the UI or DSM modules. */
object NetworkLanguage {
    @Volatile var english = false
}

internal fun networkText(zh: String, en: String) = if (NetworkLanguage.english) en else zh
