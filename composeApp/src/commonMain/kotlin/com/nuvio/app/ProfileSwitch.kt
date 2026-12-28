package com.nuvio.app

import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.withTimeoutOrNull

/** How long the page of the chosen profile takes to cover the screen: the work of switching starts after it. */
internal const val PROFILE_COVER_MS = 260

/**
 * Until the page underneath is put together and frames come evenly again, but never longer than a moment.
 * Fading it in while it still builds is what made a change of profile stutter.
 */
internal suspend fun awaitCalmFrames(atMostMs: Long = 700L) {
    withTimeoutOrNull(atMostMs) {
        var calm = 0
        var last = withFrameNanos { it }
        while (calm < 4) {
            val now = withFrameNanos { it }
            calm = if (now - last < 34_000_000L) calm + 1 else 0
            last = now
        }
    }
}
