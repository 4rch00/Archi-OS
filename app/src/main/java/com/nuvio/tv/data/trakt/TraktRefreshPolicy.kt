package com.nuvio.tv.data.trakt

import com.nuvio.tv.core.tracking.TrackingRefreshIntent

const val TRAKT_AUTOMATIC_REFRESH_INTERVAL_MS = 5 * 60_000L
const val TRAKT_ERROR_RETRY_INTERVAL_MS = 60_000L
const val TRAKT_TICKER_INTERVAL_MS = 60_000L
const val TRAKT_TICKER_MAX_BACKOFF_MS = 30 * 60_000L

/** How long the progress ticker waits before its next check after [consecutiveFailures]. */
fun traktTickerDelayMs(consecutiveFailures: Int): Long =
    if (consecutiveFailures <= 0) {
        TRAKT_TICKER_INTERVAL_MS
    } else {
        minOf(
            TRAKT_TICKER_MAX_BACKOFF_MS,
            TRAKT_TICKER_INTERVAL_MS shl (consecutiveFailures - 1).coerceAtMost(5)
        )
    }

fun shouldRunTraktRefresh(
    intent: TrackingRefreshIntent,
    lastCheckedAtEpochMs: Long?,
    nowEpochMs: Long,
    failedAtEpochMs: Long?,
    automaticIntervalMs: Long = TRAKT_AUTOMATIC_REFRESH_INTERVAL_MS,
    errorRetryIntervalMs: Long = TRAKT_ERROR_RETRY_INTERVAL_MS
): Boolean {
    if (intent != TrackingRefreshIntent.AUTOMATIC) return true
    if (failedAtEpochMs != null) {
        val sinceFailureMs = nowEpochMs - failedAtEpochMs
        return sinceFailureMs < 0L || sinceFailureMs >= errorRetryIntervalMs
    }
    if (lastCheckedAtEpochMs == null) return true
    val elapsedMs = nowEpochMs - lastCheckedAtEpochMs
    return elapsedMs < 0L || elapsedMs >= automaticIntervalMs
}
