package com.nuvio.app.music

import android.app.Notification
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Requirements
import androidx.media3.exoplayer.scheduler.Scheduler
import com.nuvio.app.R

/** Keeps the Media3 download queue alive while the viewer browses elsewhere. */
@UnstableApi
class MusicDownloadService : DownloadService(
    NOTIFICATION_ID,
    DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL,
    CHANNEL_ID,
    R.string.music_downloads_channel_name,
    R.drawable.ic_music_notification
) {
    override fun getDownloadManager(): DownloadManager {
        val manager = MusicDownloads.downloadManager(this)
        // Data saver gate: with Data saver on, downloads wait for an unmetered network even if the Wi-Fi only
        // switch is off, so nothing starts on mobile data and a queued download resumes when Wi-Fi is back. The
        // download queue sets the same requirement when the setting changes; this makes sure the service never
        // runs with a looser one.
        manager.setRequirements(
            Requirements(
                if (MusicSettings.wifiOnlyDownloads.value) Requirements.NETWORK_UNMETERED
                else Requirements.NETWORK
            )
        )
        return manager
    }

    override fun getScheduler(): Scheduler? = null

    override fun getForegroundNotification(
        downloads: MutableList<Download>,
        notMetRequirements: Int
    ): Notification {
        val helper = DownloadNotificationHelper(this, CHANNEL_ID)
        return helper.buildProgressNotification(
            this,
            R.drawable.ic_music_notification,
            null,
            null,
            downloads,
            notMetRequirements
        )
    }

    private companion object {
        const val CHANNEL_ID = "music_downloads"
        const val NOTIFICATION_ID = 7302
    }
}
