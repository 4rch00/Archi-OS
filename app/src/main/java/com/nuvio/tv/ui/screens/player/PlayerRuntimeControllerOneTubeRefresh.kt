package com.nuvio.tv.ui.screens.player

import android.os.SystemClock
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import com.nuvio.tv.youtube.OneTubeStreamRefresh
import com.nuvio.tv.youtube.YouTubeProgress
import java.util.Collections
import java.util.WeakHashMap
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private val oneTubeRecoveryGates = Collections.synchronizedMap(
    WeakHashMap<PlayerRuntimeController, OneTubeStreamRefresh.RecoveryGate>()
)

private fun PlayerRuntimeController.oneTubeRecoveryGate(): OneTubeStreamRefresh.RecoveryGate =
    synchronized(oneTubeRecoveryGates) {
        oneTubeRecoveryGates.getOrPut(this) { OneTubeStreamRefresh.RecoveryGate() }
    }

// A player release (exit, error rebuild or stream/video change) ends any in-flight recovery session.
internal fun PlayerRuntimeController.invalidateOneTubeRecovery() {
    val gate = synchronized(oneTubeRecoveryGates) { oneTubeRecoveryGates[this] }
    gate?.invalidate()
}

internal fun shouldAttemptOneTubeRecovery(
    responseCode: Int?,
    failedLoadTrackType: Int?,
    failedLoadWasCanceled: Boolean
): Boolean = responseCode == 403 &&
    failedLoadTrackType != C.TRACK_TYPE_TEXT &&
    !failedLoadWasCanceled

internal data class OneTubeRecoveryResumeState(
    val positionMs: Long,
    val paused: Boolean
)

internal fun oneTubeRecoveryResumeState(positionMs: Long?, paused: Boolean) =
    OneTubeRecoveryResumeState(
        positionMs = positionMs?.takeIf { it > 0L } ?: 0L,
        paused = paused
    )

private const val ONE_TUBE_LOAD_FAILURE_CORRELATION_WINDOW_MS = 2_000L

internal fun shouldApplyOneTubeRecoveryResult(
    tokenIsCurrent: Boolean,
    requestedVideoId: String,
    currentOneTubeVideoId: String?,
    sessionVideoId: String?,
    currentVideoId: String?,
    sessionStreamUrl: String,
    currentStreamUrl: String
): Boolean = tokenIsCurrent &&
    currentOneTubeVideoId == requestedVideoId &&
    currentVideoId == sessionVideoId &&
    currentStreamUrl == sessionStreamUrl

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
    val gate = oneTubeRecoveryGate()
    if (gate.isActive()) {
        Log.i(PlayerRuntimeController.TAG, "OneTube $videoId recovery already in flight; ignoring duplicate error")
        return true
    }
    val httpError = error.findInvalidResponseCodeException()
    val responseCode = httpError?.responseCode
    val loadErrorAt = playbackAnalyticsDiagnostics.lastLoadErrorAtElapsedMs()
    // Audio, video and captions can fail in parallel. A canceled sibling request must
    // not suppress recovery for the request reported by the player's terminal error.
    val recentLoadError = httpError != null && loadErrorAt != null &&
        (SystemClock.elapsedRealtime() - loadErrorAt) in 0..ONE_TUBE_LOAD_FAILURE_CORRELATION_WINDOW_MS &&
        playbackAnalyticsDiagnostics.lastLoadErrorMatches(httpError.dataSpec)
    val isMedia403 = shouldAttemptOneTubeRecovery(
        responseCode = responseCode,
        failedLoadTrackType = if (recentLoadError) {
            playbackAnalyticsDiagnostics.lastLoadErrorTrackType()
        } else {
            null
        },
        // A fatal onPlayerError proves this request failed. Media3 can set wasCanceled
        // on terminal load failures as well.
        failedLoadWasCanceled = false
    )
    if (!isMedia403) {
        OneTubeStreamRefresh.forget(videoId)
        if (responseCode == 403) {
            Log.i(PlayerRuntimeController.TAG, "OneTube $videoId caption request was refused; not renewing media")
        }
        return false
    }
    val token = gate.begin()
    if (token == null) {
        Log.i(PlayerRuntimeController.TAG, "OneTube $videoId 403 recovery already in flight; ignoring duplicate")
        return true
    }
    if (!OneTubeStreamRefresh.takeAttempt(videoId)) {
        gate.finish(token)
        OneTubeStreamRefresh.forget(videoId)
        Log.w(PlayerRuntimeController.TAG, "OneTube $videoId refused again; no refresh left")
        return false
    }

    val resumeState = oneTubeRecoveryResumeState(_exoPlayer?.currentPosition, userPausedManually)
    val paused = resumeState.paused
    val savedPosition = resumeState.positionMs
    val bufferedPosition = _exoPlayer?.bufferedPosition?.coerceAtLeast(0L) ?: 0L
    val playerState = _exoPlayer?.playbackState
    val failedClient = OneTubeStreamRefresh.clientFor(videoId)
    val sessionVideoId = currentVideoId
    val sessionStreamUrl = currentStreamUrl
    val fallbackTitle = contentName?.takeIf { it.isNotBlank() } ?: title
    val fallbackPoster = poster
    val startedAtMs = SystemClock.elapsedRealtime()
    Log.i(
        PlayerRuntimeController.TAG,
        "OneTube $videoId got 403 from client=$failedClient at ${savedPosition}ms " +
            "buffered=${bufferedPosition}ms state=$playerState paused=$paused lookupStart=$startedAtMs; fetching new links"
    )

    resetErrorRetryState()
    showRecoveryOverlay()
    // This release belongs to the recovery itself; keep the gate token reserved for its job.
    releasePlayer(flushPlaybackState = false, preserveOneTubeRecovery = true)
    errorRetryJob = scope.launch {
        try {
            val fresh = OneTubeStreamRefresh.refresh(videoId, fallbackTitle, fallbackPoster)
            currentCoroutineContext().ensureActive()
            if (!shouldApplyOneTubeRecoveryResult(
                    tokenIsCurrent = gate.isCurrent(token),
                    requestedVideoId = videoId,
                    currentOneTubeVideoId = oneTubeVideoId(),
                    sessionVideoId = sessionVideoId,
                    currentVideoId = currentVideoId,
                    sessionStreamUrl = sessionStreamUrl,
                    currentStreamUrl = currentStreamUrl
                )
            ) {
                Log.i(PlayerRuntimeController.TAG, "OneTube $videoId recovery ignored after playback session changed")
                return@launch
            }
            val lookupMs = SystemClock.elapsedRealtime() - startedAtMs
            if (fresh == null) {
                Log.w(PlayerRuntimeController.TAG, "OneTube $videoId: no new links after ${lookupMs}ms")
                showErrorUnlessSourceFallback(errorMessage.withOneTubeClient(videoId))
                return@launch
            }
            Log.i(
                PlayerRuntimeController.TAG,
                "OneTube $videoId: new links from client=${OneTubeStreamRefresh.clientFor(videoId)} " +
                    "after ${lookupMs}ms; resuming at ${savedPosition}ms paused=$paused"
            )
            OneTubeStreamRefresh.rememberRefreshed(videoId, fresh)
            // A finished video keeps the same local manifest address; a live one gets a new one.
            currentStreamUrl = fresh.url
            // The links only work with the user agent of the client that asked for them.
            currentHeaders = fresh.headers
            if (savedPosition > 0L && !fresh.isLive) {
                _uiState.update { it.copy(pendingSeekPosition = savedPosition) }
            }
            reinitializeCurrentStream(startPaused = paused)
        } finally {
            gate.finish(token)
        }
    }.also { job ->
        // A cancelled scope may complete before the coroutine body starts; release the reservation.
        job.invokeOnCompletion { gate.finish(token) }
    }
    return true
}

/** Adds the OneTube client to an error message, so a screenshot of it says which client failed. */
internal fun PlayerRuntimeController.oneTubeErrorMessage(message: String): String =
    oneTubeVideoId()?.let { message.withOneTubeClient(it) } ?: message

private fun String.withOneTubeClient(videoId: String): String =
    OneTubeStreamRefresh.errorDetail(videoId)?.let { "$this\n\n$it" } ?: this
