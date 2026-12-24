package com.nuvio.app.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicPlaybackRulesTest {

    private val minuteMs = 60_000L

    // ---- Bluetooth resume ----

    @Test
    fun bluetoothResumesInsideTheWindowWhenPausedWithAQueue() {
        assertTrue(shouldResumeOnBluetooth(true, 0L, 9 * minuteMs, currentlyPlaying = false, hasQueue = true))
        assertTrue(shouldResumeOnBluetooth(true, 0L, 10 * minuteMs, currentlyPlaying = false, hasQueue = true))
    }

    @Test
    fun bluetoothDoesNotResumeAfterTheWindow() {
        assertFalse(shouldResumeOnBluetooth(true, 0L, 10 * minuteMs + 1, currentlyPlaying = false, hasQueue = true))
    }

    @Test
    fun bluetoothDoesNotResumeWhenTheSettingIsOff() {
        assertFalse(shouldResumeOnBluetooth(false, 0L, minuteMs, currentlyPlaying = false, hasQueue = true))
    }

    @Test
    fun bluetoothDoesNotResumeWhenAlreadyPlayingOrNothingQueuedOrNeverPlayed() {
        assertFalse(shouldResumeOnBluetooth(true, 0L, minuteMs, currentlyPlaying = true, hasQueue = true))
        assertFalse(shouldResumeOnBluetooth(true, 0L, minuteMs, currentlyPlaying = false, hasQueue = false))
        assertFalse(shouldResumeOnBluetooth(true, null, minuteMs, currentlyPlaying = false, hasQueue = true))
    }

    // ---- skipping failed songs ----

    @Test
    fun failedSongIsSkippedWhileUnderTheLimit() {
        assertTrue(shouldSkipFailedTrack(true, failuresInARow = 1, queueSize = 5, index = 0, repeatMode = RepeatMode.OFF))
        assertTrue(shouldSkipFailedTrack(true, failuresInARow = 2, queueSize = 5, index = 3, repeatMode = RepeatMode.OFF))
    }

    @Test
    fun thirdFailureInARowStopsWithTheError() {
        assertFalse(shouldSkipFailedTrack(true, failuresInARow = 3, queueSize = 5, index = 0, repeatMode = RepeatMode.ALL))
    }

    @Test
    fun settingOffNeverSkips() {
        assertFalse(shouldSkipFailedTrack(false, failuresInARow = 1, queueSize = 5, index = 0, repeatMode = RepeatMode.ALL))
    }

    @Test
    fun singleSongQueueNeverSkips() {
        assertFalse(shouldSkipFailedTrack(true, failuresInARow = 1, queueSize = 1, index = 0, repeatMode = RepeatMode.OFF))
        assertFalse(shouldSkipFailedTrack(true, failuresInARow = 1, queueSize = 1, index = 0, repeatMode = RepeatMode.ALL))
    }

    @Test
    fun repeatOneNeverSkips() {
        assertFalse(shouldSkipFailedTrack(true, failuresInARow = 1, queueSize = 5, index = 2, repeatMode = RepeatMode.ONE))
    }

    @Test
    fun lastSongOnlySkipsWhenRepeatAllWraps() {
        assertFalse(shouldSkipFailedTrack(true, failuresInARow = 1, queueSize = 5, index = 4, repeatMode = RepeatMode.OFF))
        assertTrue(shouldSkipFailedTrack(true, failuresInARow = 1, queueSize = 5, index = 4, repeatMode = RepeatMode.ALL))
    }

    @Test
    fun failureCountGoesUpOnFailureAndBackToZeroOnPlay() {
        assertEquals(1, failureCountAfter(0, failed = true))
        assertEquals(3, failureCountAfter(2, failed = true))
        assertEquals(0, failureCountAfter(2, failed = false))
    }

    // ---- dropped streams ----

    @Test
    fun networkDropsAndTimeoutsAreWorthRetrying() {
        assertTrue(isTransientPlaybackError(androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED))
        assertTrue(isTransientPlaybackError(androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT))
        assertTrue(isTransientPlaybackError(androidx.media3.common.PlaybackException.ERROR_CODE_TIMEOUT))
        assertFalse(isTransientPlaybackError(androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED))
        assertFalse(isTransientPlaybackError(androidx.media3.common.PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND))
    }

    @Test
    fun retriesBackOffOneTwoFourThenEightSeconds() {
        assertEquals(1_000L, streamRetryDelayMs(1))
        assertEquals(2_000L, streamRetryDelayMs(2))
        assertEquals(4_000L, streamRetryDelayMs(3))
        assertEquals(8_000L, streamRetryDelayMs(4))
        assertEquals(8_000L, streamRetryDelayMs(9))
    }

    @Test
    fun onlyTheFirstRetryReusesTheLinks() {
        assertFalse(streamRetryLooksUpAgain(1))
        assertTrue(streamRetryLooksUpAgain(2))
        assertTrue(streamRetryLooksUpAgain(4))
    }

    @Test
    fun aLongRunOfPlayGivesTheTriesBack() {
        assertFalse(streamRetryBudgetResets(lastReadyAtMs = 0L, nowMs = 100_000L))
        assertFalse(streamRetryBudgetResets(lastReadyAtMs = 90_000L, nowMs = 100_000L))
        assertTrue(streamRetryBudgetResets(lastReadyAtMs = 10_000L, nowMs = 100_000L))
    }
}
