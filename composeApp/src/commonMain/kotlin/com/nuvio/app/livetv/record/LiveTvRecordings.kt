package com.nuvio.app.livetv.record

import com.nuvio.app.livetv.data.LiveTvPreferences
import com.nuvio.app.livetv.data.LiveTvRepository

/**
 * Ready-made wiring of the recording subsystem for a Live TV host: one [LiveTvRecorder] and one
 * [LiveTvRecordingScheduler] built on the app's shared repository and preferences.
 *
 * Android's `LiveTv` uses it for its `recorder` / `scheduler` properties; an iOS host creates one
 * per session, e.g.
 *
 * ```
 * val recordings = LiveTvRecordings(repository, prefs)
 * // in the session init:
 * recordings.start()          // loads saved recordings + schedules, re-arms alarms/notifications
 * // expose: recordings.recorder.recordings, recordings.scheduler.schedules / series
 * ```
 */
class LiveTvRecordings(
    val repository: LiveTvRepository,
    val prefs: LiveTvPreferences,
) {
    val recorder: LiveTvRecorder by lazy { LiveTvRecorder(prefs) }
    val scheduler: LiveTvRecordingScheduler by lazy { LiveTvRecordingScheduler(recorder, repository, prefs) }

    /**
     * Starts the recording subsystem: creates the recorder (which loads saved recordings from
     * disk) and starts the scheduler (loads saved schedules/series, arms alarms and notifications).
     * Safe to call more than once.
     */
    fun start() {
        recorder
        scheduler.start()
    }
}
