package com.nuvio.app.livetv.record

/**
 * Where you'd got to in each recording, so it carries on from there next time (saved by Nuvio's
 * player while a recording plays; kept out of Continue Watching and your watch history).
 *
 * Each entry also records when it last changed, and a copy is kept in Live TV's synced settings
 * ("recording_watched"), so the newest spot (or watched tick) follows the recording to every TV
 * and phone on the same account. Stored value: "position,length,time", "W,time" (watched) or
 * "X,time" (cleared, kept so the clearing syncs too).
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

/**
 * Raw local storage behind [RecordingResume] (one preference per recording id), shared by the
 * common sync collector [RecordingWatchedSync]. Thin actuals: Android SharedPreferences, iOS
 * NSUserDefaults. A null value in [write] removes the entry.
 */
internal expect object RecordingResumeStore {
    fun read(recordingId: String): String?

    fun readAll(): Map<String, String>

    fun write(changes: Map<String, String?>)
}
