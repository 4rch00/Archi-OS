package com.nuvio.app.music

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaStyleNotificationHelper
import com.nuvio.app.MainActivity
import com.nuvio.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Keeps Music playing when the music screens are not on screen.
 *
 * This deliberately is not a MediaSessionService: Media3's service waits for a player state
 * change before calling startForeground(), and on newer Android versions a startForegroundService()
 * call that isn't followed quickly enough kills the process. A plain foreground service can call
 * startForeground() immediately, every time it is started, and still expose the MediaSession for
 * hardware buttons and the system's media controls.
 */
@UnstableApi
class MusicPlaybackService : Service() {
    companion object {
        private const val CHANNEL_ID = "nuvio_music_playback"
        private const val NOTIFICATION_ID = 7301
        internal const val ACTION_TOGGLE = "com.nuvio.app.music.TOGGLE"
        internal const val ACTION_NEXT = "com.nuvio.app.music.NEXT"
        internal const val ACTION_PREVIOUS = "com.nuvio.app.music.PREVIOUS"
        internal const val ACTION_STOP = "com.nuvio.app.music.STOP"
        internal const val ACTION_LIKE = "com.nuvio.app.music.LIKE"

        @Volatile
        var running = false
            private set

        /** Starts the playback service. Safe to call before the first track plays. */
        fun start(context: Context) {
            if (running) return // the service already exists and follows the player state
            val app = context.applicationContext
            val intent = Intent(app, MusicPlaybackService::class.java)
            runCatching { ContextCompat.startForegroundService(app, intent) }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var notificationJob: Job? = null
    private var audioManager: AudioManager? = null
    /** Hears Bluetooth audio devices connect, so playback can start again (see MusicPlayer.onBluetoothAudioConnected). */
    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<AudioDeviceInfo>) {
            if (addedDevices.any { isBluetoothAudio(it) }) MusicPlayer.onBluetoothAudioConnected()
        }
    }

    override fun onCreate() {
        super.onCreate()
        running = true
        MusicPlayer.init(this)
        MusicLibrary.init(this)
        MusicFloatingLyrics.attach(this)
        audioManager = getSystemService(AudioManager::class.java)?.also {
            it.registerAudioDeviceCallback(audioDeviceCallback, null)
        }
        createChannel()
        // Satisfy the foreground start immediately; the notification is refined as tracks change.
        if (!goForeground()) {
            // Android refuses a foreground start from the background, as when the system restarts this service after
            // it ended the app. Nothing is playing then, so there is nothing to keep alive.
            audioManager?.unregisterAudioDeviceCallback(audioDeviceCallback)
            running = false
            stopSelf()
            return
        }
        notificationJob = scope.launch {
            // The liked flag is part of the key so the heart refreshes when a like changes in the app.
            combine(MusicPlayer.state, MusicVideoHost.state, MusicLibrary.liked) { music, video, liked ->
                val songId = music.song?.videoId
                Pair(
                    Triple(songId, music.isPlaying, video),
                    songId != null && MusicLibrary.isLiked(songId, liked)
                )
            }
                .distinctUntilChanged()
                .collect {
                    goForeground()
                }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // A repeated startForegroundService() still expects a startForeground() call, even when
        // the service is already running. Do it before anything else.
        if (!goForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_TOGGLE -> if (MusicVideoHost.state.value.active) MusicVideoHost.togglePlay() else MusicPlayer.toggle()
            ACTION_NEXT -> if (MusicVideoHost.state.value.active) MusicVideoHost.next() else MusicPlayer.next()
            ACTION_PREVIOUS -> if (MusicVideoHost.state.value.active) MusicVideoHost.previous() else MusicPlayer.previous()
            ACTION_LIKE -> MusicPlayer.state.value.song?.let { MusicNotificationExtras.toggleLike(it) }
            ACTION_STOP -> {
                if (MusicVideoHost.state.value.active) MusicVideoHost.close()
                MusicPlayer.stop()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
        }
        return START_STICKY
    }

    /** Goes foreground with the current notification; false when Android does not allow it right now. */
    private fun goForeground(): Boolean = try {
        startForeground(NOTIFICATION_ID, buildNotification())
        true
    } catch (e: Exception) {
        false
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val video = MusicVideoHost.state.value
        if (MusicSettings.stopWhenTaskRemoved.value) {
            // Closed from recents with the setting on: the music, any video and this service all stop.
            if (video.active) MusicVideoHost.close()
            MusicPlayer.stop()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        } else if (!MusicPlayer.isPlayingNow && (!video.active || (!video.isPlaying && !video.isLoading))) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        running = false
        notificationJob?.cancel()
        audioManager?.unregisterAudioDeviceCallback(audioDeviceCallback)
        audioManager = null
        MusicFloatingLyrics.detach()
        scope.cancel()
        MusicPlayer.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun isBluetoothAudio(device: AudioDeviceInfo): Boolean =
        device.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && device.type == AudioDeviceInfo.TYPE_BLE_HEADSET)

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Music playback",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Controls for music playing in Nuvio"
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val state = MusicPlayer.state.value
        val video = MusicVideoHost.state.value.takeIf { it.active }
        val isPlaying = video?.isPlaying ?: state.isPlaying
        val isLoading = video?.isLoading ?: state.isBuffering
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_small)
            .setContentTitle(video?.video?.title ?: state.song?.title ?: "Nuvio Music")
            .setContentText(video?.video?.artist ?: state.song?.artist ?: "Ready to play")
            .setContentIntent(openAppIntent())
            .setDeleteIntent(serviceIntent(ACTION_STOP, 4))
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setOngoing(isPlaying || isLoading)
            .addAction(
                android.R.drawable.ic_media_previous,
                "Previous",
                serviceIntent(ACTION_PREVIOUS, 1)
            )
            .addAction(
                if (isPlaying) android.R.drawable.ic_media_pause
                else android.R.drawable.ic_media_play,
                if (isPlaying) "Pause" else "Play",
                serviceIntent(ACTION_TOGGLE, 2)
            )
            .addAction(
                android.R.drawable.ic_media_next,
                "Next",
                serviceIntent(ACTION_NEXT, 3)
            )

        // Adapted from Mochy Music (https://github.com/realidkroo/Mochy-Music), GPL-3.0.
        // A heart after Next, so Previous, Play and Next keep their places. Shown only for the
        // audio track, since the heart acts on it and not on a playing video.
        val currentSong = state.song
        if (video == null && currentSong != null) {
            val isLiked = MusicLibrary.isLiked(currentSong.videoId)
            builder.addAction(
                if (isLiked) R.drawable.ic_music_heart_filled else R.drawable.ic_music_heart,
                getString(
                    if (isLiked) R.string.music_playback_unlike_action else R.string.music_playback_like_action
                ),
                serviceIntent(ACTION_LIKE, 5)
            )
        }

        if (video == null) MusicPlayer.mediaSession?.let { session ->
            builder.setStyle(
                MediaStyleNotificationHelper.MediaStyle(session)
                    .setShowActionsInCompactView(0, 1, 2)
            )
        }
        return builder.build()
    }

    private fun openAppIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun serviceIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, MusicPlaybackService::class.java).setAction(action)
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
