package com.nuvio.tv.music

/** This many failures in a row stop the skipping and show the error. */
internal const val MaxFailuresInARow = 3

/**
 * Whether a track that just failed should be passed over. [failuresInARow] already counts the failure.
 * Never on a single-song queue, never with repeat-one, and at the end of a queue only with repeat-all.
 */
internal fun shouldSkipFailedTrack(
    enabled: Boolean,
    failuresInARow: Int,
    queueSize: Int,
    index: Int,
    repeatMode: RepeatMode
): Boolean {
    if (!enabled || repeatMode == RepeatMode.ONE || queueSize < 2) return false
    if (failuresInARow >= MaxFailuresInARow) return false
    return index < queueSize - 1 || repeatMode == RepeatMode.ALL
}

/** The failure count after a track either failed (one more in a row) or played (back to zero). */
internal fun failureCountAfter(previousInARow: Int, failed: Boolean): Int =
    if (failed) previousInARow + 1 else 0

/** A dropped or stalled stream is tried again this many times before the song is given up on. */
internal const val MaxStreamRetries = 4

/** A run of this long without an error makes the next error a fresh incident, with its full tries back. */
internal const val StreamRetryResetMs = 20_000L

/**
 * Errors that usually pass: the network dropped, a request timed out, the server hiccuped. A refused link (403) is
 * handled on its own, and a file that cannot be decoded or a track that does not exist will not get better by waiting.
 */
internal fun isTransientPlaybackError(errorCode: Int): Boolean = when (errorCode) {
    androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
    androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
    androidx.media3.common.PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
    androidx.media3.common.PlaybackException.ERROR_CODE_TIMEOUT,
    androidx.media3.common.PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
    androidx.media3.common.PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW -> true
    else -> false
}

/** Waits 1, 2, 4, then 8 seconds between tries; [attempt] counts from 1. */
internal fun streamRetryDelayMs(attempt: Int): Long = 1_000L shl (attempt - 1).coerceIn(0, 3)

/** The first try just starts the stream again where it stopped; later tries look the song up again for fresh links. */
internal fun streamRetryLooksUpAgain(attempt: Int): Boolean = attempt >= 2

/** Whether this error starts a fresh set of tries: the song played on for a while since the last one. */
internal fun streamRetryBudgetResets(lastReadyAtMs: Long, nowMs: Long): Boolean =
    lastReadyAtMs > 0L && nowMs - lastReadyAtMs > StreamRetryResetMs

/** Whether a stream that ended at [atMs] stopped well short of a song of [expectedMs]; 0 means the length is unknown. */
internal fun endedTooEarly(atMs: Long, expectedMs: Long): Boolean =
    expectedMs >= 45_000L && atMs < expectedMs - 15_000L
