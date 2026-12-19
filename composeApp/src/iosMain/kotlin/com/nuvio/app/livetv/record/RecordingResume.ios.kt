package com.nuvio.app.livetv.record

import platform.Foundation.NSUserDefaults

/**
 * iOS side of [RecordingResume]: the same values Android keeps in SharedPreferences, stored in
 * `NSUserDefaults` under `livetv_recording_resume:<recordingId>` ("position,length,time",
 * "W,time" when watched, or "X,time" when cleared). Kept out of Continue Watching and watch
 * history; value encoding and sync rules live in [RecordingResumeCodec].
 */
actual object RecordingResume {
    private const val PREFIX = "rec:"
    private const val DEFAULTS_PREFIX = "livetv_recording_resume:"

    actual val CONTENT_TYPE: String = "recording"
    actual val YOUTUBE_CONTENT_TYPE: String = "youtube"

    actual fun contentIdFor(recordingId: String): String = PREFIX + recordingId

    /** YouTube fork: YouTube videos use the same path: own resume point, never Continue Watching, history or Trakt. */
    actual fun isRecording(contentType: String?): Boolean =
        contentType.equals(CONTENT_TYPE, ignoreCase = true) ||
            contentType.equals(YOUTUBE_CONTENT_TYPE, ignoreCase = true)

    private fun defaults(): NSUserDefaults = NSUserDefaults.standardUserDefaults

    private fun key(recordingId: String): String = DEFAULTS_PREFIX + recordingId

    private fun write(recordingId: String, value: String) {
        runCatching { defaults().setObject(value, forKey = key(recordingId)) }
    }

    actual fun save(contentId: String?, positionMs: Long, durationMs: Long) {
        val id = contentId?.removePrefix(PREFIX) ?: return
        val now = RecordingResumeCodec.nowMs()
        val done = RecordingResumeCodec.isDone(positionMs, durationMs)
        write(id, RecordingResumeCodec.encodeSave(positionMs, durationMs, now))
        RecordingWatchedSync.onLocalChanged(id, immediate = done)
    }

    actual fun isWatched(recordingId: String): Boolean =
        RecordingResumeCodec.isWatched(
            runCatching { defaults().stringForKey(key(recordingId)) }.getOrNull()
        )

    actual fun markWatched(recordingId: String) {
        write(recordingId, RecordingResumeCodec.encodeWatched(RecordingResumeCodec.nowMs()))
        RecordingWatchedSync.onLocalChanged(recordingId, immediate = true)
    }

    /** Position and length, or null if not started (or finished). */
    actual fun load(contentId: String?): Pair<Long, Long>? {
        val id = contentId?.removePrefix(PREFIX) ?: return null
        val v = runCatching { defaults().stringForKey(key(id)) }.getOrNull() ?: return null
        return RecordingResumeCodec.decodeResume(v)
    }

    actual fun clear(recordingId: String) {
        write(recordingId, RecordingResumeCodec.encodeCleared(RecordingResumeCodec.nowMs()))
        RecordingWatchedSync.onLocalChanged(recordingId, immediate = true)
    }
}

internal actual object RecordingResumeStore {
    private const val DEFAULTS_PREFIX = "livetv_recording_resume:"

    private fun defaults(): NSUserDefaults = NSUserDefaults.standardUserDefaults

    private fun fullKey(recordingId: String): String = DEFAULTS_PREFIX + recordingId

    actual fun read(recordingId: String): String? =
        runCatching { defaults().stringForKey(fullKey(recordingId)) }.getOrNull()

    actual fun readAll(): Map<String, String> = runCatching {
        val out = LinkedHashMap<String, String>()
        val store = defaults()
        val all = store.dictionaryRepresentation()
        for (key in all.keys) {
            val full = key as? String ?: continue
            if (!full.startsWith(DEFAULTS_PREFIX)) continue
            val value = store.stringForKey(full) ?: continue
            val id = full.removePrefix(DEFAULTS_PREFIX)
            if (id.isNotBlank()) out[id] = value
        }
        out
    }.getOrDefault(emptyMap())

    actual fun write(changes: Map<String, String?>) {
        if (changes.isEmpty()) return
        runCatching {
            val store = defaults()
            changes.forEach { (id, value) ->
                val full = fullKey(id)
                if (value == null) store.removeObjectForKey(full)
                else store.setObject(value, forKey = full)
            }
        }
    }
}
