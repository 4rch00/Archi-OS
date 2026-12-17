package com.nuvio.app.livetv.record

import platform.Foundation.NSUserDefaults

/**
 * iOS side of [RecordingResume]: the same values Android keeps in SharedPreferences, stored in
 * `NSUserDefaults` under `livetv_recording_resume:<recordingId>` ("W" when watched to the end, or
 * "<positionMs>,<durationMs>"). Kept out of Continue Watching and watch history.
 */
actual object RecordingResume {
    private const val PREFIX = "rec:"
    private const val WATCHED = "W"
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

    actual fun save(contentId: String?, positionMs: Long, durationMs: Long) {
        val id = contentId?.removePrefix(PREFIX) ?: return
        // Near the end counts as watched: start from the beginning next time.
        val done = durationMs > 0 && positionMs >= durationMs - 60_000L
        runCatching {
            defaults().setObject(if (done) WATCHED else "$positionMs,$durationMs", forKey = key(id))
        }
    }

    actual fun isWatched(recordingId: String): Boolean =
        runCatching { defaults().stringForKey(key(recordingId)) == WATCHED }.getOrDefault(false)

    actual fun markWatched(recordingId: String) {
        runCatching { defaults().setObject(WATCHED, forKey = key(recordingId)) }
    }

    /** Position and length, or null if not started (or finished). */
    actual fun load(contentId: String?): Pair<Long, Long>? {
        val id = contentId?.removePrefix(PREFIX) ?: return null
        val v = runCatching { defaults().stringForKey(key(id)) }.getOrNull() ?: return null
        if (v == WATCHED) return null
        val p = v.split(',')
        val pos = p.getOrNull(0)?.toLongOrNull() ?: return null
        return pos to (p.getOrNull(1)?.toLongOrNull() ?: 0L)
    }

    actual fun clear(recordingId: String) {
        runCatching { defaults().removeObjectForKey(key(recordingId)) }
    }
}
