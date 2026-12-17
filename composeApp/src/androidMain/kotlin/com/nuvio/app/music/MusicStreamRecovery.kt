package com.nuvio.app.music

import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.youtube.OneTubeStreamRefresh

/**
 * Music's background player (songs, and OneTube videos carried on as audio on Home) when YouTube
 * refuses a stream's links partway through (HTTP 403, seen about a minute in, in some countries).
 * The player looks the track up again, skipping the refused client, and carries on from where it
 * stopped. Two tries per track in ten minutes, the same limit as OneTube's video player.
 */
@androidx.annotation.OptIn(UnstableApi::class)
internal object MusicStreamRecovery {
    /** True when [error] came from the server answering 403. */
    fun isRefusedLink(error: PlaybackException): Boolean {
        var cause: Throwable? = error
        var depth = 0
        while (cause != null && depth++ < 10) {
            if (cause is HttpDataSource.InvalidResponseCodeException) return cause.responseCode == 403
            cause = cause.cause
        }
        return false
    }

    /**
     * Whether to look [song] up again after [error]. A 403 on a YouTube track also marks the
     * client that served it as refused for the rest of the session.
     */
    fun shouldRetry(song: Song?, error: PlaybackException): Boolean {
        if (song == null || song.localUri != null || song.videoId.isBlank()) return false
        if (!isRefusedLink(error)) return false
        if (!MusicAddonRegistry.isAddonTrack(song.videoId)) {
            OneTubeStreamRefresh.refuseClientOf(song.videoId)
        }
        return OneTubeStreamRefresh.takeAttempt(KEY_PREFIX + song.videoId)
    }

    private const val KEY_PREFIX = "music:"
}
