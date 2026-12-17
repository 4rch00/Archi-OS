package com.nuvio.app.livetv.record

/**
 * Where you'd got to in each recording, so it carries on from there next time (saved by Nuvio's
 * player while a recording plays; kept out of Continue Watching and your watch history).
 *
 * Android keeps the existing SharedPreferences file (`livetv_recording_resume`, with `Context`
 * overloads in the Android actual); iOS keeps the same values in `NSUserDefaults`.
 */
expect object RecordingResume {
    val CONTENT_TYPE: String
    val YOUTUBE_CONTENT_TYPE: String

    fun contentIdFor(recordingId: String): String

    /** YouTube fork: YouTube videos use the same path: own resume point, never Continue Watching, history or Trakt. */
    fun isRecording(contentType: String?): Boolean

    /** Saves playback progress for a recording (or YouTube video) content id. */
    fun save(contentId: String?, positionMs: Long, durationMs: Long)

    /** Watched to the end (or marked as watched). */
    fun isWatched(recordingId: String): Boolean

    fun markWatched(recordingId: String)

    /** Position and length in ms, or null if not started (or finished). */
    fun load(contentId: String?): Pair<Long, Long>?

    fun clear(recordingId: String)
}
