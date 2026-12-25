package com.nuvio.tv.ui.screens.player

import androidx.media3.common.C
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OneTubeStreamRefreshPolicyTest {

    @Test
    fun `video and audio media 403 allow one recovery attempt`() {
        assertTrue(recoveryAllowed(403, C.TRACK_TYPE_VIDEO, false))
        assertTrue(recoveryAllowed(403, C.TRACK_TYPE_AUDIO, false))
        assertTrue(recoveryAllowed(403, C.TRACK_TYPE_UNKNOWN, false))
        assertTrue(recoveryAllowed(403, null, false))
    }

    @Test
    fun `caption 403 cannot restart healthy media`() {
        assertFalse(recoveryAllowed(403, C.TRACK_TYPE_TEXT, false))
    }

    @Test
    fun `non 403, cancelled or missing status never starts renewal`() {
        assertFalse(recoveryAllowed(null, C.TRACK_TYPE_VIDEO, false))
        assertFalse(recoveryAllowed(404, C.TRACK_TYPE_VIDEO, false))
        assertFalse(recoveryAllowed(410, C.TRACK_TYPE_VIDEO, false))
        assertFalse(recoveryAllowed(403, C.TRACK_TYPE_VIDEO, true))
    }

    @Test
    fun `pause and latest seek position are captured before recovery releases the player`() {
        val pausedAtSeek = oneTubeRecoveryResumeState(positionMs = 61_500L, paused = true)
        assertEquals(61_500L, pausedAtSeek.positionMs)
        assertTrue(pausedAtSeek.paused)

        val playingWithUnknownPosition = oneTubeRecoveryResumeState(positionMs = null, paused = false)
        assertEquals(0L, playingWithUnknownPosition.positionMs)
        assertFalse(playingWithUnknownPosition.paused)
    }

    @Test
    fun `late recovery result is ignored after video switch or reopening the same video`() {
        assertTrue(
            applyRecoveryResult(
                tokenIsCurrent = true,
                requestedVideoId = "v1",
                currentOneTubeVideoId = "v1",
                sessionVideoId = "v1",
                currentVideoId = "v1"
            )
        )
        assertFalse(
            applyRecoveryResult(
                tokenIsCurrent = true,
                requestedVideoId = "v1",
                currentOneTubeVideoId = "v2",
                sessionVideoId = "v1",
                currentVideoId = "v2"
            )
        )
        assertFalse(
            applyRecoveryResult(
                tokenIsCurrent = false,
                requestedVideoId = "v1",
                currentOneTubeVideoId = "v1",
                sessionVideoId = "v1",
                currentVideoId = "v1"
            )
        )
        assertFalse(
            applyRecoveryResult(
                tokenIsCurrent = true,
                requestedVideoId = "v1",
                currentOneTubeVideoId = "v1",
                sessionVideoId = "v1",
                currentVideoId = "v1",
                currentStreamUrl = "http://127.0.0.1/yt/new.mpd"
            )
        )
    }

    private fun recoveryAllowed(
        responseCode: Int?,
        trackType: Int?,
        wasCanceled: Boolean
    ) = shouldAttemptOneTubeRecovery(
        responseCode = responseCode,
        failedLoadTrackType = trackType,
        failedLoadWasCanceled = wasCanceled
    )

    private fun applyRecoveryResult(
        tokenIsCurrent: Boolean,
        requestedVideoId: String,
        currentOneTubeVideoId: String?,
        sessionVideoId: String?,
        currentVideoId: String?,
        currentStreamUrl: String = "http://127.0.0.1/yt/v1.mpd"
    ) = shouldApplyOneTubeRecoveryResult(
        tokenIsCurrent = tokenIsCurrent,
        requestedVideoId = requestedVideoId,
        currentOneTubeVideoId = currentOneTubeVideoId,
        sessionVideoId = sessionVideoId,
        currentVideoId = currentVideoId,
        sessionStreamUrl = "http://127.0.0.1/yt/v1.mpd",
        currentStreamUrl = currentStreamUrl
    )
}
