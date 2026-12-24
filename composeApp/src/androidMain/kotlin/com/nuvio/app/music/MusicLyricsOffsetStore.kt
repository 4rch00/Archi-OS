package com.nuvio.app.music

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The lyric timing offset kept for each song. An automatic offset comes from listening to the
 * song ([MusicLyricsAutoSync]); a manual one is set by hand and wins over the automatic one.
 *
 * Stored in SharedPreferences, one int per song and kind. Call [init] once before use; until then
 * reads give no offset and writes are dropped.
 */
object MusicLyricsOffsetStore {

    /** Offsets this store keeps, in ms: the same range as the offset control. */
    const val MaxOffsetMs = 10_000

    /** One press of the control's minus or plus, in ms. */
    const val StepMs = 100

    data class Offsets(
        val automaticMs: Int? = null,
        val manualMs: Int? = null,
    ) {
        /** What the lyrics view adds to the playback position: the manual offset wins over the automatic one. */
        val effectiveMs: Int get() = manualMs ?: automaticMs ?: 0

        val isManual: Boolean get() = manualMs != null
    }

    private const val PrefsName = "music_lyrics_offsets"
    private const val AutomaticPrefix = "automatic:"
    private const val ManualPrefix = "manual:"

    private var prefs: SharedPreferences? = null

    private val changes = MutableStateFlow(0)

    /** Goes up on every change, so a screen can read the offset again for the song it shows. */
    val revision: StateFlow<Int> = changes.asStateFlow()

    fun init(context: Context) {
        if (prefs != null) return
        prefs = context.applicationContext.getSharedPreferences(PrefsName, Context.MODE_PRIVATE)
    }

    fun offsetsFor(songId: String): Offsets {
        val store = prefs ?: return Offsets()
        return Offsets(
            automaticMs = store.readInt(AutomaticPrefix + songId),
            manualMs = store.readInt(ManualPrefix + songId),
        )
    }

    /**
     * Keeps the offset that listening found for [songId]. The manual offset is cleared, so the
     * automatic result is what shows: the Auto button means "use what it heard".
     */
    @Synchronized
    fun applyAutomatic(songId: String, offsetMs: Int) {
        write(AutomaticPrefix + songId, clampLyricsOffsetMs(offsetMs))
        remove(ManualPrefix + songId)
    }

    /** Sets a hand-picked offset for [songId]. It wins over the automatic one until cleared. */
    @Synchronized
    fun setManual(songId: String, offsetMs: Int) {
        write(ManualPrefix + songId, clampLyricsOffsetMs(offsetMs))
    }

    /** Moves what the lyrics show by [deltaMs], starting from the current value, and keeps it as manual. */
    @Synchronized
    fun nudge(songId: String, deltaMs: Int) {
        setManual(songId, offsetsFor(songId).effectiveMs + deltaMs)
    }

    /** Drops the manual offset so the automatic one, if there is one, applies again. */
    @Synchronized
    fun clearManual(songId: String) {
        remove(ManualPrefix + songId)
    }

    /** No offset at all for [songId]: removes both the manual and the automatic one. */
    @Synchronized
    fun reset(songId: String) {
        remove(ManualPrefix + songId)
        remove(AutomaticPrefix + songId)
    }

    private fun write(key: String, value: Int) {
        val store = prefs ?: return
        store.edit().putInt(key, value).apply()
        changes.value = changes.value + 1
    }

    private fun remove(key: String) {
        val store = prefs ?: return
        if (!store.contains(key)) return
        store.edit().remove(key).apply()
        changes.value = changes.value + 1
    }

    private fun SharedPreferences.readInt(key: String): Int? =
        if (contains(key)) getInt(key, 0) else null
}

/** Keeps an offset within the range the control offers. */
internal fun clampLyricsOffsetMs(offsetMs: Int): Int =
    offsetMs.coerceIn(-MusicLyricsOffsetStore.MaxOffsetMs, MusicLyricsOffsetStore.MaxOffsetMs)
