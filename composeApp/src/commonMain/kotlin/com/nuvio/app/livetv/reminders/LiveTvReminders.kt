package com.nuvio.app.livetv.reminders

import com.nuvio.app.livetv.model.Reminder

/** Reminders for shows you asked about: a notification a couple of minutes before they start. */
object LiveTvReminders {
    fun schedule(r: Reminder) = LiveTvReminderPlatform.schedule(r)

    fun cancel(r: Reminder) = LiveTvReminderPlatform.cancel(r)

    /** Sets every reminder going again (after the app starts, or the reminders change). */
    fun scheduleAll(reminders: List<Reminder>) = LiveTvReminderPlatform.scheduleAll(reminders)

    /** Creates the notification channels again if the system dropped them (a reinstall, a clear). */
    fun ensureChannels() = LiveTvReminderPlatform.ensureChannels()

    /** A plain notification, for scoring alerts and the like. */
    fun alert(title: String, text: String) = LiveTvReminderPlatform.alert(title, text)

    /**
     * Whether the app may post notifications at all: the Android 13 permission and the app's own
     * notification switch. Scoring alerts and reminders both check this before posting.
     */
    fun canNotify(): Boolean = LiveTvReminderPlatform.canNotify()
}

/** Platform side of [LiveTvReminders]: Android alarms and notifications; iOS local notifications. */
internal expect object LiveTvReminderPlatform {
    fun schedule(r: Reminder)
    fun cancel(r: Reminder)
    fun scheduleAll(reminders: List<Reminder>)
    fun ensureChannels()
    fun alert(title: String, text: String)
    fun canNotify(): Boolean
}
