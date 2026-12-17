package com.nuvio.app.livetv.record

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Wakes the app for a scheduled recording, and sets the alarms again after the device restarts. */
class RecordingAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val scheduler = runCatching { com.nuvio.app.livetv.LiveTv.get(context).scheduler }.getOrNull() ?: return
        when (intent.action) {
            LiveTvRecordingScheduler.ACTION_FIRE -> {
                val id = intent.getStringExtra(LiveTvRecordingScheduler.EXTRA_ID) ?: return
                // Keep the app awake long enough for the recording service to take over.
                val pending = goAsync()
                LiveTvRecordingService.start(context.applicationContext)
                scheduler.fire(id)
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ runCatching { pending.finish() } }, 8_000)
            }
            else -> scheduler.start() // boot: set the alarms again
        }
    }
}
