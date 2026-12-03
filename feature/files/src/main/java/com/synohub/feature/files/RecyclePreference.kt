package com.synohub.feature.files

import android.content.Context

/** [owner] is ServerProfile.storageNamespace(), shared by LAN and tunnel routes. */
object RecyclePreference {
    private fun prefs(context: Context) =
        context.getSharedPreferences("synohub_recycle_on_delete", Context.MODE_PRIVATE)

    fun isEnabled(context: Context, owner: String): Boolean = prefs(context).getBoolean(owner, true)

    fun setEnabled(context: Context, owner: String, enabled: Boolean) {
        prefs(context).edit().putBoolean(owner, enabled).apply()
    }
}
