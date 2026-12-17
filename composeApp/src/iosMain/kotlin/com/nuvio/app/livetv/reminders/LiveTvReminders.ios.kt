package com.nuvio.app.livetv.reminders

import com.nuvio.app.livetv.model.Reminder
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import platform.UserNotifications.UNAuthorizationOptionAlert
import platform.UserNotifications.UNAuthorizationOptionBadge
import platform.UserNotifications.UNAuthorizationOptionSound
import platform.UserNotifications.UNAuthorizationStatusAuthorized
import platform.UserNotifications.UNAuthorizationStatusEphemeral
import platform.UserNotifications.UNAuthorizationStatusNotDetermined
import platform.UserNotifications.UNAuthorizationStatusProvisional
import platform.UserNotifications.UNMutableNotificationContent
import platform.UserNotifications.UNNotificationRequest
import platform.UserNotifications.UNNotificationSound
import platform.UserNotifications.UNTimeIntervalNotificationTrigger
import platform.UserNotifications.UNUserNotificationCenter

/**
 * iOS side of [LiveTvReminders]: local notifications through `UNUserNotificationCenter`.
 *
 * Reminders are scheduled as one-shot time-interval notifications two minutes before start;
 * scoring alerts are delivered immediately. The first schedule/alert/ensureChannels call asks
 * for notification permission, and [canNotify] mirrors the last known authorization state.
 * All calls are safe from any thread: work is marshalled onto the main dispatcher.
 */
internal actual object LiveTvReminderPlatform {
    private const val LEAD_MS = 2 * 60_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val center: UNUserNotificationCenter
        get() = UNUserNotificationCenter.currentNotificationCenter()

    private val options = UNAuthorizationOptionAlert or UNAuthorizationOptionSound or UNAuthorizationOptionBadge

    @Volatile
    private var authorized = false

    @Volatile
    private var statusLoaded = false

    private var alertSerial = 0L

    private fun reminderId(r: Reminder): String =
        "livetv-reminder-" + (r.channelKey + "|" + r.startMs).hashCode().toUInt().toString(16)

    private fun refreshAuthorization(requestIfNeeded: Boolean, onAuthorized: (() -> Unit)? = null) {
        center.getNotificationSettingsWithCompletionHandler { settings ->
            val status = settings?.authorizationStatus
            val allowed = status == UNAuthorizationStatusAuthorized ||
                status == UNAuthorizationStatusProvisional ||
                status == UNAuthorizationStatusEphemeral
            statusLoaded = true
            when {
                allowed -> {
                    authorized = true
                    onAuthorized?.invoke()
                }
                requestIfNeeded && status == UNAuthorizationStatusNotDetermined -> {
                    center.requestAuthorizationWithOptions(options) { granted, _ ->
                        authorized = granted
                        if (granted) onAuthorized?.invoke()
                    }
                }
                else -> authorized = false
            }
        }
    }

    actual fun schedule(r: Reminder) {
        val at = r.startMs - LEAD_MS
        if (at <= Clock.System.now().toEpochMilliseconds()) return
        val id = reminderId(r)
        scope.launch {
            refreshAuthorization(requestIfNeeded = true) {
                val now = Clock.System.now().toEpochMilliseconds()
                val delayMs = at - now
                if (delayMs > 0L) {
                    val text = if (r.startMs - now > 60_000L) {
                        "Starting soon on ${r.channelName}"
                    } else {
                        "Starting now on ${r.channelName}"
                    }
                    val content = UNMutableNotificationContent().apply {
                        setTitle(r.title)
                        setBody(text)
                        setSound(UNNotificationSound.defaultSound())
                    }
                    val trigger = UNTimeIntervalNotificationTrigger.triggerWithTimeInterval(
                        delayMs / 1000.0,
                        false,
                    )
                    val request = UNNotificationRequest.requestWithIdentifier(id, content, trigger)
                    center.addNotificationRequest(request) { _ -> }
                }
            }
        }
    }

    actual fun cancel(r: Reminder) {
        val ids = listOf(reminderId(r))
        scope.launch {
            center.removePendingNotificationRequestsWithIdentifiers(ids)
            center.removeDeliveredNotificationsWithIdentifiers(ids)
        }
    }

    actual fun scheduleAll(reminders: List<Reminder>) {
        reminders.forEach { schedule(it) }
    }

    actual fun ensureChannels() {
        scope.launch {
            refreshAuthorization(requestIfNeeded = true)
        }
    }

    actual fun alert(title: String, text: String) {
        scope.launch {
            refreshAuthorization(requestIfNeeded = true) {
                alertSerial += 1L
                val content = UNMutableNotificationContent().apply {
                    setTitle(title)
                    setBody(text)
                    setSound(UNNotificationSound.defaultSound())
                }
                val id = "livetv-alert-" +
                    Clock.System.now().toEpochMilliseconds() + "-" + alertSerial
                val request = UNNotificationRequest.requestWithIdentifier(id, content, null)
                center.addNotificationRequest(request) { _ -> }
            }
        }
    }

    actual fun canNotify(): Boolean {
        if (!statusLoaded) {
            scope.launch { refreshAuthorization(requestIfNeeded = false) }
        }
        return authorized
    }
}
