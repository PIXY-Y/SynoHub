package com.synohub.feature.downloads

import android.content.Context

internal class BtFolderPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("bt-download-folders", Context.MODE_PRIVATE)
    fun get(accountScope: String): String? = prefs.getString(accountScope, null)
    fun set(accountScope: String, path: String?) = prefs.edit().putString(accountScope, path).apply()
}
