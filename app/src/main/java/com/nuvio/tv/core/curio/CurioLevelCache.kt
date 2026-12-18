package com.nuvio.tv.core.curio

import android.content.Context

/** What the Curio page's Watch stats pill shows: the level, and how far through it the profile is. */
data class CurioLevelSummary(val level: Int, val progress: Float)

/**
 * The level worked out by the Watch stats page, kept per profile so the Curio page can show it without
 * going through the whole history again. It is written whenever the stats are built, and read by the pill.
 * Until the stats page has been opened once for a profile there is nothing to show, and the pill says only
 * "Watch stats".
 */
object CurioLevelCache {
    private const val FILE = "curio_level"

    fun save(context: Context, profileId: Int, stats: CurioWatchStats) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putInt("level_$profileId", stats.level)
            .putFloat("progress_$profileId", stats.levelProgress)
            .apply()
    }

    fun read(context: Context, profileId: Int): CurioLevelSummary? {
        val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val level = prefs.getInt("level_$profileId", 0)
        if (level <= 0) return null
        return CurioLevelSummary(level, prefs.getFloat("progress_$profileId", 0f).coerceIn(0f, 1f))
    }
}
