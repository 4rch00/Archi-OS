package com.nuvio.tv.livetv.data

internal object PlaylistRetryPolicy {
    fun nextMinutes(previous: Int) = (previous.coerceIn(0, 60) * 2).coerceIn(5, 60)
    fun active(failedAt: Long, minutes: Int, now: Long): Boolean =
        failedAt > 0 && now >= failedAt && now - failedAt < minutes.coerceIn(0, 60) * 60_000L
}
