package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerStallWatchdogPolicyTest {
    private fun stall(loading: Boolean, rebuiltAt: Long? = null, stalledForMs: Long = PlayerRuntimeController.STALL_WATCHDOG_THRESHOLD_MS) = PlayerStallWatchdogPolicy.evaluate(
        PlayerStallWatchdogPolicy.Input(bufferedPositionMs = 281_740, playheadMs = 255_630, durationMs = 6_509_408, stalledForMs = stalledForMs, isLoading = loading, lastRebuildPositionMs = rebuiltAt),
    )

    @Test fun `a full buffer without a picture gets a fresh player, once at the same place`() {
        assertEquals(PlayerStallWatchdogPolicy.Decision.KeepWaiting, stall(loading = false, stalledForMs = 1_000))
        assertEquals(PlayerStallWatchdogPolicy.Decision.RebuildPlayer(255_630), stall(loading = false))
        assertEquals(PlayerStallWatchdogPolicy.Decision.SkipAlreadyRebuilt, stall(loading = false, rebuiltAt = 250_000))
        assertEquals(PlayerStallWatchdogPolicy.Decision.RebuildPlayer(255_630), stall(loading = false, rebuiltAt = 100_000))
    }

    @Test fun `a request that hangs is still passed by a small jump`() =
        assertTrue(stall(loading = true) is PlayerStallWatchdogPolicy.Decision.SeekPastBufferedEdge)
}
