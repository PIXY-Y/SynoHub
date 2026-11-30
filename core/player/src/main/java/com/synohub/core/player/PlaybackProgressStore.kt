package com.synohub.core.player

import android.content.Context

/**
 * Remembers recent playback resume positions across sessions without storing ephemeral session tokens.
 */
class PlaybackProgressStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getSavedPosition(mediaId: String): Long {
        if (mediaId.isBlank()) return 0L
        return prefs.getLong(posKey(mediaId), 0L).coerceAtLeast(0L)
    }

    fun savePosition(mediaId: String, positionMs: Long, durationMs: Long) {
        if (mediaId.isBlank()) return
        if (durationMs > 0L && positionMs >= (durationMs * 0.96).toLong()) {
            clearPosition(mediaId)
            return
        }
        if (positionMs < MIN_SAVE_MS) return

        val editor = prefs.edit()
        editor.putLong(posKey(mediaId), positionMs)
        editor.putLong(tsKey(mediaId), System.currentTimeMillis())

        val allTimestamps = prefs.all.entries
            .filter { it.key.startsWith(PREFIX_TS) }
            .sortedByDescending { (it.value as? Long) ?: 0L }
        if (allTimestamps.size > MAX_ENTRIES) {
            allTimestamps.drop(MAX_ENTRIES).forEach { entry ->
                val idHash = entry.key.removePrefix(PREFIX_TS)
                editor.remove(PREFIX_POS + idHash)
                editor.remove(PREFIX_TS + idHash)
            }
        }
        editor.apply()
    }

    fun clearPosition(mediaId: String) {
        if (mediaId.isBlank()) return
        prefs.edit()
            .remove(posKey(mediaId))
            .remove(tsKey(mediaId))
            .apply()
    }

    private fun posKey(mediaId: String) = PREFIX_POS + mediaId.hashCode().toUInt().toString(16)
    private fun tsKey(mediaId: String) = PREFIX_TS + mediaId.hashCode().toUInt().toString(16)

    private companion object {
        const val PREFS_NAME = "synohub_player_progress"
        const val PREFIX_POS = "pos_"
        const val PREFIX_TS = "ts_"
        const val MIN_SAVE_MS = 5_000L
        const val MAX_ENTRIES = 50
    }
}
