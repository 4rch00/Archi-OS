package com.nuvio.app.livetv.record

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.app.music.MusicPrefs

/**
 * Android side of [RecordingResume]: the same SharedPreferences file as before
 * (`livetv_recording_resume`), so saved positions survive the port to the shared implementation.
 * The Context overloads are kept for existing Android callers (`NuvioApplication`,
 * `LiveTvViewModel`); the shared recorder uses the Context-free methods, which read the app
 * context from [MusicPrefs]. Value encoding and sync rules live in [RecordingResumeCodec].
 */
actual object RecordingResume {
    private const val PREFS = "livetv_recording_resume"
    private const val PREFIX = "rec:"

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
        val now = RecordingResumeCodec.nowMs()
        val done = RecordingResumeCodec.isDone(positionMs, durationMs)
        val value = RecordingResumeCodec.encodeSave(positionMs, durationMs, now)
        runCatching { prefs(context).edit().putString(id, value).apply() }
        RecordingWatchedSync.onLocalChanged(id, immediate = done)
    }

    fun isWatched(context: Context, recordingId: String): Boolean =
        runCatching {
            RecordingResumeCodec.isWatched(prefs(context).getString(recordingId, null))
        }.getOrDefault(false)

    fun markWatched(context: Context, recordingId: String) {
        val now = RecordingResumeCodec.nowMs()
        val value = RecordingResumeCodec.encodeWatched(now)
        runCatching { prefs(context).edit().putString(recordingId, value).apply() }
        RecordingWatchedSync.onLocalChanged(recordingId, immediate = true)
    }

    /** Position and length, or null if not started (or finished). */
    fun load(context: Context, contentId: String?): Pair<Long, Long>? {
        val id = contentId?.removePrefix(PREFIX) ?: return null
        val v = runCatching { prefs(context).getString(id, null) }.getOrNull() ?: return null
        return RecordingResumeCodec.decodeResume(v)
    }

    fun clear(context: Context, recordingId: String) {
        val now = RecordingResumeCodec.nowMs()
        val value = RecordingResumeCodec.encodeCleared(now)
        // A tombstone rather than removing the entry, so the clearing reaches the other devices.
        runCatching { prefs(context).edit().putString(recordingId, value).apply() }
        RecordingWatchedSync.onLocalChanged(recordingId, immediate = true)
    }
}

internal actual object RecordingResumeStore {
    private const val PREFS = "livetv_recording_resume"

    private fun prefs(): SharedPreferences? {
        val context = runCatching { MusicPrefs.applicationContext() }.getOrNull() ?: return null
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    actual fun read(recordingId: String): String? =
        runCatching { prefs()?.getString(recordingId, null) }.getOrNull()

    actual fun readAll(): Map<String, String> = runCatching {
        val out = LinkedHashMap<String, String>()
        prefs()?.all?.forEach { (id, any) ->
            val value = any as? String ?: return@forEach
            if (id.isNotBlank()) out[id] = value
        }
        out
    }.getOrDefault(emptyMap())

    actual fun write(changes: Map<String, String?>) {
        if (changes.isEmpty()) return
        val p = prefs() ?: return
        runCatching {
            val edit = p.edit()
            changes.forEach { (id, value) ->
                if (value == null) edit.remove(id) else edit.putString(id, value)
            }
            edit.apply()
        }
    }
}
