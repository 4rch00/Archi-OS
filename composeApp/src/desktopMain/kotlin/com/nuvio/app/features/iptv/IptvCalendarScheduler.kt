package com.nuvio.app.features.iptv

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Watches the Live TV plans and fires them when their programme starts.
 *
 * There is no OS-level scheduler in this app: the platform notification bridge is a no-op on
 * desktop, so reminders surface in-app and recordings start through [IptvRecorder]. A plan that
 * came due while the app was closed is caught up on the first tick rather than skipped, which is
 * what [duePlans] is for.
 */
internal object IptvCalendarScheduler {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var lastCheckMs = System.currentTimeMillis()

    /** The latest thing the scheduler did, shown as an in-app notice. */
    var notice by mutableStateOf<String?>(null)
        private set

    /** Plans that have fired in this session, so a restart does not repeat them. */
    private val fired = mutableSetOf<String>()

    fun start() {
        if (job?.isActive == true) return
        lastCheckMs = System.currentTimeMillis()
        job = scope.launch {
            while (isActive) {
                runCatching { tick() }
                delay(TickMs)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    fun dismissNotice() {
        notice = null
    }

    /** Shows a notice from something other than the scheduler, such as a booking warning. */
    fun showNotice(text: String) {
        notice = text
    }

    private suspend fun tick() {
        val now = System.currentTimeMillis()
        val plans = IptvCalendarStore.loadPlans()
        if (plans.isEmpty()) {
            // Keep the shared plan list in step with the file (another window may have written it).
            IptvCalendarPlans.reload()
            lastCheckMs = now
            return
        }
        val due = duePlans(plans, lastCheckMs, now).filterNot { it.id in fired }
        lastCheckMs = now
        if (due.isEmpty()) return

        val remaining = plans.toMutableList()
        due.forEach { plan ->
            fired += plan.id
            remaining.removeAll { it.id == plan.id }
            when (plan.kind) {
                IptvCalendarPlan.RECORD -> {
                    if (!IptvRecorder.isRecording) {
                        IptvRecorder.start(
                            name = plan.title.ifBlank { plan.channelName },
                            url = IptvStreamLinks.toRecord(plan.sourceUrl, plan.channelKey),
                            headers = plan.headers,
                        )
                        notice = "Recording \"${plan.title}\" from ${plan.channelName}"
                        DesktopNotifier.notify("Recording started", "${plan.title} on ${plan.channelName}")
                    } else {
                        notice = "\"${plan.title}\" was not recorded: something else is already recording."
                        DesktopNotifier.notify(
                            "Recording skipped",
                            "\"${plan.title}\" is on, but something else is already recording.",
                        )
                    }
                }
                else -> {
                    notice = "\"${plan.title}\" is starting on ${plan.channelName}"
                    DesktopNotifier.notify("Starting now", "${plan.title} on ${plan.channelName}")
                }
            }
        }
        // A plan is one-shot: drop what has fired so it cannot run again on the next launch.
        runCatching { IptvCalendarStore.savePlans(remaining) }
        IptvCalendarPlans.reload()
    }

    /** Fires nothing; used by tests and by callers that want the tick immediately. */
    internal suspend fun runTickNow() = tick()

    private const val TickMs = 15_000L
}
