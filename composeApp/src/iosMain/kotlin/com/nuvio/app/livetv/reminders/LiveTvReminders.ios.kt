package com.nuvio.app.livetv.reminders

import com.nuvio.app.livetv.model.Reminder

/**
 * iOS side of [LiveTvReminders].
 *
 * iOS local notifications aren't wired yet: reminders and scoring alerts are accepted and
 * ignored, no notification channels exist, and [canNotify] reports false so the UI does not
 * promise notifications it can't post.
 */
internal actual object LiveTvReminderPlatform {
    actual fun schedule(r: Reminder) = Unit
    actual fun cancel(r: Reminder) = Unit
    actual fun scheduleAll(reminders: List<Reminder>) = Unit
    actual fun ensureChannels() = Unit
    actual fun alert(title: String, text: String) = Unit
    actual fun canNotify(): Boolean = false
}
