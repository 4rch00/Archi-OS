package com.nuvio.app.music

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.nuvio.app.MainActivity
import com.nuvio.app.R
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Notification pieces for the Music playback service: the like (heart) toggle and the
 * "Couldn't play" notice shown when a track fails after its recovery attempts.
 */
internal object MusicNotificationExtras {
    /** Separate from the playback channel so the failure notice can be low priority and quiet. */
    internal const val ERRORS_CHANNEL_ID = "nuvio_music_playback_errors"
    internal const val ERRORS_NOTIFICATION_ID = 7302

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Likes or unlikes [song] the same way the Now Playing screen does: the local library first,
     * then the matching account (Navidrome or the YouTube account).
     */
    fun toggleLike(song: Song) {
        if (song.videoId.isBlank()) return
        val likedNow = MusicLibrary.toggleLike(song)
        when {
            song.videoId.startsWith("navidrome:") -> ioScope.launch {
                MusicNavidrome.setStarred(song, likedNow)
            }
            song.localUri.isNullOrBlank() -> MusicAccountRepository.syncLike(song, likedNow)
        }
    }

    /**
     * Posts the "Couldn't play" notice for [song]. Tapping it opens the app; it cancels itself
     * once tapped. Does nothing when there is no song or notifications are blocked.
     */
    fun showCouldntPlay(context: Context, song: Song?) {
        if (song == null) return
        val app = context.applicationContext
        ensureErrorsChannel(app)
        val artistLine = if (song.artist.isBlank()) {
            app.getString(R.string.music_playback_failed_tap)
        } else {
            app.getString(R.string.music_playback_failed_artist, song.artist)
        }
        val notification = NotificationCompat.Builder(app, ERRORS_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_small)
            .setContentTitle(app.getString(R.string.music_playback_failed_title, song.title))
            .setContentText(artistLine)
            .setContentIntent(openAppIntent(app))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .build()
        runCatching {
            NotificationManagerCompat.from(app).notify(ERRORS_NOTIFICATION_ID, notification)
        }
    }

    private fun ensureErrorsChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(ERRORS_CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            ERRORS_CHANNEL_ID,
            context.getString(R.string.music_playback_errors_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = context.getString(R.string.music_playback_errors_channel_description)
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
        }
        manager.createNotificationChannel(channel)
    }

    private fun openAppIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            ERRORS_NOTIFICATION_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
