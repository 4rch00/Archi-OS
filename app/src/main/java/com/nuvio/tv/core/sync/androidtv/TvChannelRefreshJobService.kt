package com.nuvio.tv.core.sync.androidtv

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log
import com.nuvio.tv.core.util.hasPendingJob
import com.nuvio.tv.core.util.scheduleSafely
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val TAG = "TvChannelSync"
private const val JOB_ID_PERIODIC = 10_010
private const val JOB_ID_IMMEDIATE = 10_011
private const val PERIODIC_INTERVAL_MS = 15 * 60_000L  // 15 minutes (JobScheduler OS minimum)

/**
 * Background job that keeps the Continue Watching preview channel in sync when the app
 * is not in the foreground. Reads from the CW enrichment cache on disk, which is
 * populated by the HomeViewModel CW pipeline during normal app usage.
 *
 * This ensures the launcher channel stays up-to-date even when the app is backgrounded,
 * using the same enriched data and settings-aware filtering as the in-app UI.
 *
 * Dependencies are obtained via Hilt EntryPoint since JobService is not a supported
 * Hilt injection target.
 */
class TvChannelRefreshJobService : JobService() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface TvChannelJobEntryPoint {
        fun channelSyncService(): AndroidTvChannelSyncService
        fun channelManager(): AndroidTvChannelManager
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val jobs = mutableMapOf<Int, Job>()
    private val reconcileMutex = Mutex()

    override fun onStartJob(params: JobParameters): Boolean {
        if (com.nuvio.tv.core.diagnostics.SafeStart.active) return false
        val id = params.jobId
        jobs.remove(id)?.cancel()
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val owner = currentCoroutineContext()[Job]
            try {
                reconcileMutex.withLock {
                    withContext(Dispatchers.IO) {
                        val entryPoint = EntryPointAccessors.fromApplication(
                            applicationContext, TvChannelJobEntryPoint::class.java
                        )
                        if (entryPoint.channelManager().isSupported()) {
                            entryPoint.channelSyncService().reconcileFromCache()
                            Log.d(TAG, "Background job: reconciled from CW cache")
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Background job reconcile failed", e)
            } finally {
                if (jobs[id] === owner) {
                    jobs.remove(id)
                    jobFinished(params, false)
                }
            }
        }
        jobs[id] = job
        job.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        jobs.remove(params.jobId)?.cancel()
        return true // reschedule on stop
    }

    override fun onDestroy() {
        jobs.clear()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        /** Amazon's home screen shows no rows of other apps: waking up for them would only cost an old stick its breath. */
        internal fun hasRows(context: Context) = !context.packageManager.hasSystemFeature("amazon.hardware.fire_tv")

        fun schedulePeriodic(context: Context) {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            if (!hasRows(context)) {
                scheduler.cancel(JOB_ID_PERIODIC)
                scheduler.cancel(JOB_ID_IMMEDIATE)
                return
            }
            if (scheduler.hasPendingJob(JOB_ID_PERIODIC)) return
            val job = JobInfo.Builder(
                JOB_ID_PERIODIC,
                ComponentName(context, TvChannelRefreshJobService::class.java)
            )
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(PERIODIC_INTERVAL_MS)
                .setPersisted(true)
                .build()
            if (!scheduler.scheduleSafely(job)) return
            Log.d(TAG, "Scheduled periodic TV channel refresh every ${PERIODIC_INTERVAL_MS / 60_000}min")
        }

        fun scheduleImmediate(context: Context) {
            if (!hasRows(context)) return
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            val job = JobInfo.Builder(
                JOB_ID_IMMEDIATE,
                ComponentName(context, TvChannelRefreshJobService::class.java)
            )
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setOverrideDeadline(5_000)
                .build()
            if (!scheduler.scheduleSafely(job)) return
            Log.d(TAG, "Scheduled immediate TV channel refresh")
        }
    }
}
