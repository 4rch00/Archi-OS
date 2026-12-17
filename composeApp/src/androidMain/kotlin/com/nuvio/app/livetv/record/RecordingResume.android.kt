package com.nuvio.app.livetv.record

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.app.music.MusicPrefs

/**
 * Android side of [RecordingResume]: the same SharedPreferences file as before
 * (`livetv_recording_resume`), so saved positions survive the port to the shared implementation.
 * The Context overloads are kept for existing Android callers (`NuvioApplication`,
 * `LiveTvViewModel`); the shared recorder uses the Context-free methods, which read the app
 * context from [MusicPrefs].
 */
actual object RecordingResume {
    private const val PREFS = "livetv_recording_resume"
    private const val PREFIX = "rec:"
    /** The saved value that means "watched to the end" (reads as no position, so it plays from the start). */
    private const val WATCHED = "W"

    actual val CONTENT_TYPE: String = "recording"
    actual val YOUTUBE_CONTENT_TYPE: String = "youtube"

    actual fun contentIdFor(recordingId: String): String = PREFIX + recordingId

    /** YouTube fork: YouTube videos use the same path: own resume point, never Continue Watching, history or Trakt. */
    actual fun isRecording(contentType: String?): Boolean =
        contentType.equals(CONTENT_TYPE, ignoreCase = true) ||
            contentType.equals(YOUTUBE_CONTENT_TYPE, ignoreCase = true)

    private fun appContext(): Context? = runCatching { MusicPrefs.applicationContext() }.getOrNull()

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    actual fun save(contentId: String?, positionMs: Long, durationMs: Long) {
        val context = appContext() ?: return
        save(context, contentId, positionMs, durationMs)
    }

    actual fun isWatched(recordingId: String): Boolean {
        val context = appContext() ?: return false
        return isWatched(context, recordingId)
    }

    actual fun markWatched(recordingId: String) {
        val context = appContext() ?: return
        markWatched(context, recordingId)
    }

    actual fun load(contentId: String?): Pair<Long, Long>? {
        val context = appContext() ?: return null
        return load(context, contentId)
    }

    actual fun clear(recordingId: String) {
        val context = appContext() ?: return
        clear(context, recordingId)
    }

    // ---- Context forms (existing Android callers) ----

    fun save(context: Context, contentId: String?, positionMs: Long, durationMs: Long) {
        val id = contentId?.removePrefix(PREFIX) ?: return
        // Near the end counts as watched: start from the beginning next time.
        val done = durationMs > 0 && positionMs >= durationMs - 60_000L
        runCatching {
            prefs(context).edit().apply {
                if (done) putString(id, WATCHED) else putString(id, "$positionMs,$durationMs")
            }.apply()
        }
    }

    fun isWatched(context: Context, recordingId: String): Boolean =
        runCatching { prefs(context).getString(recordingId, null) == WATCHED }.getOrDefault(false)

    fun markWatched(context: Context, recordingId: String) {
        runCatching { prefs(context).edit().putString(recordingId, WATCHED).apply() }
    }

    /** Position and length, or null if not started (or finished). */
    fun load(context: Context, contentId: String?): Pair<Long, Long>? {
        val id = contentId?.removePrefix(PREFIX) ?: return null
        val v = runCatching { prefs(context).getString(id, null) }.getOrNull() ?: return null
        if (v == WATCHED) return null
        val p = v.split(',')
        val pos = p.getOrNull(0)?.toLongOrNull() ?: return null
        return pos to (p.getOrNull(1)?.toLongOrNull() ?: 0L)
    }

    fun clear(context: Context, recordingId: String) {
        runCatching { prefs(context).edit().remove(recordingId).apply() }
    }
}
