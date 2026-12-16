package com.nuvio.tv.ui.screens.player

import android.util.Log
import androidx.media3.common.PlaybackException
import com.nuvio.tv.youtube.OneTubeStreamRefresh
import com.nuvio.tv.youtube.YouTubeProgress
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The YouTube video id when this playback is a OneTube video. */
internal fun PlayerRuntimeController.oneTubeVideoId(): String? =
    contentId?.takeIf { YouTubeProgress.isYouTubeId(it) }?.removePrefix(YouTubeProgress.ID_PREFIX)

/**
 * A OneTube video whose links YouTube refused (HTTP 403) gets new links from another client and
 * continues where it stopped. Any other OneTube error drops the cached links, so opening the
 * video again looks it up anew instead of failing the same way.
 *
 * Returns `true` when a refresh was started and the error must not be shown yet.
 */
internal fun PlayerRuntimeController.tryOneTubeStreamRefresh(
    error: PlaybackException,
    errorMessage: String
): Boolean {
    val videoId = oneTubeVideoId() ?: return false
    OneTubeStreamRefresh.forget(videoId)
    if (error.findInvalidResponseCodeException()?.responseCode != 403) return false
    if (!OneTubeStreamRefresh.takeAttempt(videoId)) {
        Log.w(PlayerRuntimeController.TAG, "OneTube $videoId refused again; no refresh left")
        return false
    }

    val paused = userPausedManually
    val savedPosition = _exoPlayer?.currentPosition?.takeIf { it > 0L } ?: 0L
    val failedClient = OneTubeStreamRefresh.clientFor(videoId)
    Log.i(PlayerRuntimeController.TAG, "OneTube $videoId got 403 from client=$failedClient at ${savedPosition}ms; fetching new links")

    resetErrorRetryState()
    errorRetryJob = scope.launch {
        showRecoveryOverlay()
        releasePlayer(flushPlaybackState = false)
        val fresh = OneTubeStreamRefresh.refresh(videoId)
        if (fresh == null) {
            Log.w(PlayerRuntimeController.TAG, "OneTube $videoId: no new links")
            showErrorUnlessSourceFallback(errorMessage.withOneTubeClient(videoId))
            return@launch
        }
        Log.i(PlayerRuntimeController.TAG, "OneTube $videoId: new links from client=${OneTubeStreamRefresh.clientFor(videoId)}")
        // A finished video keeps the same local manifest address; a live one gets a new one.
        currentStreamUrl = fresh.url
        // The links only work with the user agent of the client that asked for them.
        currentHeaders = fresh.headers
        if (savedPosition > 0L && !fresh.isLive) {
            _uiState.update { it.copy(pendingSeekPosition = savedPosition) }
        }
        reinitializeCurrentStream(startPaused = paused)
    }
    return true
}

/** Adds the OneTube client to an error message, so a screenshot of it says which client failed. */
internal fun PlayerRuntimeController.oneTubeErrorMessage(message: String): String =
    oneTubeVideoId()?.let { message.withOneTubeClient(it) } ?: message

private fun String.withOneTubeClient(videoId: String): String =
    OneTubeStreamRefresh.errorDetail(videoId)?.let { "$this\n\n$it" } ?: this
