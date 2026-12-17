package com.nuvio.app.livetv.reminders

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.nuvio.app.livetv.model.Reminder
import com.nuvio.app.music.MusicPrefs
import kotlin.time.Clock

internal const val EXTRA_CHANNEL = "channel"
internal const val EXTRA_TITLE = "title"
internal const val EXTRA_START = "start"
internal const val EXTRA_KEY = "key"

/** Android side of [LiveTvReminders]: AlarmManager alarms and notification channels. */
internal actual object LiveTvReminderPlatform {
    private const val CHANNEL_ID = "live_tv_reminders"
    private const val SCORING_CHANNEL_ID = "live_tv_scoring"
    private const val LEAD_MS = 2 * 60_000L

    private fun appContext(): Context? = MusicPrefs.applicationContext()

    private fun intentFor(context: Context, r: Reminder): PendingIntent {
        val intent = Intent(context, LiveTvReminderReceiver::class.java)
            .putExtra(EXTRA_CHANNEL, r.channelName)
            .putExtra(EXTRA_TITLE, r.title)
            .putExtra(EXTRA_START, r.startMs)
            .putExtra(EXTRA_KEY, r.channelKey)
        val id = (r.channelKey + r.startMs).hashCode()
        return PendingIntent.getBroadcast(context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    actual fun schedule(r: Reminder) {
        val context = appContext() ?: return
        val at = r.startMs - LEAD_MS
        if (at <= Clock.System.now().toEpochMilliseconds()) return
        val alarms = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        // Inexact on purpose: it needs no special permission, and a minute either way doesn't matter here.
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intentFor(context, r))
    }

    actual fun cancel(r: Reminder) {
        val context = appContext() ?: return
        val alarms = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarms.cancel(intentFor(context, r))
    }

    /** Sets every reminder going again (after the app starts, or the reminders change). */
    actual fun scheduleAll(reminders: List<Reminder>) {
        reminders.forEach { schedule(it) }
    }

    /** Creates the notification channels again if the system dropped them (a reinstall, a clear). */
    actual fun ensureChannels() {
        val context = appContext() ?: return
        ensureChannels(context)
    }

    private fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        fun channel(id: String, name: String, description: String) {
            if (manager.getNotificationChannel(id) != null) return
            manager.createNotificationChannel(
                NotificationChannel(id, name, NotificationManager.IMPORTANCE_HIGH).apply {
                    this.description = description
                    enableVibration(true)
                    enableLights(true)
                }
            )
        }
        channel(CHANNEL_ID, "Live TV reminders", "A notification before a show or game you asked about starts.")
        channel(SCORING_CHANNEL_ID, "Scoring alerts", "A notification when a team you follow scores.")
    }

    internal fun notify(context: Context, channel: String, title: String, startMs: Long) {
        if (!canNotify(context)) return
        ensureChannels(context)
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val tap = open?.let { PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }
        val text = if (startMs - Clock.System.now().toEpochMilliseconds() > 60_000L) "Starting soon on $channel" else "Starting now on $channel"
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(com.nuvio.app.R.drawable.ic_notification_small)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(tap)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        manager.notify((channel + startMs).hashCode(), n)
    }

    /** A plain notification, for scoring alerts and the like. */
    actual fun alert(title: String, text: String) {
        val context = appContext() ?: return
        if (!canNotify(context)) return
        ensureChannels(context)
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val tap = open?.let { PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }
        val n = NotificationCompat.Builder(context, SCORING_CHANNEL_ID)
            .setSmallIcon(com.nuvio.app.R.drawable.ic_notification_small)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(tap)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .build()
        manager.notify((title + text).hashCode(), n)
    }

    actual fun canNotify(): Boolean {
        val context = appContext() ?: return false
        return canNotify(context)
    }

    internal fun canNotify(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.POST_NOTIFICATIONS
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }
}

class LiveTvReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val channel = intent.getStringExtra(EXTRA_CHANNEL) ?: return
        val title = intent.getStringExtra(EXTRA_TITLE) ?: return
        val start = intent.getLongExtra(EXTRA_START, 0L)
        if (!LiveTvReminderPlatform.canNotify(context)) return
        LiveTvReminderPlatform.notify(context, channel, title, start)
    }
}
