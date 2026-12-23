package com.nuvio.app.youtube

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.media3.exoplayer.ExoPlayer

/**
 * Hands the watch page's already-playing ExoPlayer over to the full-screen player (and back)
 * so expanding or collapsing OneTube continues the same playback instead of reloading the stream.
 *
 * Only one OneTube stream can be in flight at a time:
 *  - [stash] moves the inline player to the full-screen player.
 *  - [peekForFullscreen] / [claimForFullscreen] let the full-screen player adopt it.
 *  - [giveBackFromFullscreen] hands it back when the full-screen player leaves while the inline
 *    watch page still remembers the stream (otherwise the caller releases it).
 *  - [takeReturned] lets the inline watch page resume it.
 */
internal object OneTubePlayerHandoff {
    private var pendingFullPlayer: ExoPlayer? = null
    private var pendingFullUrl: String? = null

    private var fullOwnedPlayer: ExoPlayer? = null
    private var fullOwnedUrl: String? = null

    private var returnedPlayer: ExoPlayer? = null
    private var returnedUrl: String? = null

    /** Bumped whenever a player is given back or dropped, so the inline page can pick it up. */
    var returnTick by mutableIntStateOf(0)
        private set

    /** The inline player is moving to the full-screen player for [url]. */
    fun stash(player: ExoPlayer, url: String) {
        discardPending(except = player)
        discardReturned(except = player)
        pendingFullPlayer = player
        pendingFullUrl = url
    }

    /** The player waiting for / already owned by the full-screen player for [url], if any. */
    fun peekForFullscreen(url: String): ExoPlayer? {
        fullOwnedPlayer?.let { if (fullOwnedUrl == url) return it }
        pendingFullPlayer?.let { if (pendingFullUrl == url) return it }
        return null
    }

    /**
     * Marks [player] as the full-screen player's own adopted player. Returns true when this
     * player came from the inline page and should be returned to it instead of released.
     */
    fun claimForFullscreen(url: String, player: ExoPlayer): Boolean {
        if (fullOwnedPlayer === player) return fullOwnedUrl == url
        if (pendingFullPlayer === player && pendingFullUrl == url) {
            pendingFullPlayer = null
            pendingFullUrl = null
            fullOwnedPlayer = player
            fullOwnedUrl = url
            return true
        }
        return false
    }

    /** True while the inline stream for [url] is playing in full screen or the floating mini player. */
    fun isAway(url: String): Boolean =
        (fullOwnedPlayer != null && fullOwnedUrl == url) ||
            (pendingFullPlayer != null && pendingFullUrl == url)

    /**
     * The full-screen player is leaving. When the inline watch page still remembers [url], keep
     * the player for it (paused until it resumes) and return true; otherwise return false so the
     * caller releases it.
     */
    fun giveBackFromFullscreen(url: String, player: ExoPlayer): Boolean {
        if (fullOwnedPlayer !== player) return false
        fullOwnedPlayer = null
        fullOwnedUrl = null
        if (YouTubeInlineWatchMemory.playable?.url != url) return false
        player.pause()
        discardReturned(except = player)
        discardPending(except = player)
        returnedPlayer = player
        returnedUrl = url
        returnTick += 1
        return true
    }

    /** Takes the player the full-screen player gave back for [url], if it matches. */
    fun takeReturned(url: String): ExoPlayer? {
        val player = returnedPlayer ?: return null
        if (returnedUrl != url) {
            discardReturned()
            return null
        }
        returnedPlayer = null
        returnedUrl = null
        return player
    }

    /** Releases a waiting player the inline page no longer wants. */
    fun discardReturned() {
        discardReturned(except = null)
    }

    /** The full-screen player ended up on another engine; let go of a player handed to it. */
    fun discardPendingFor(url: String) {
        val player = pendingFullPlayer ?: return
        if (pendingFullUrl != url) return
        pendingFullPlayer = null
        pendingFullUrl = null
        releasePlayer(player)
    }

    private fun discardReturned(except: ExoPlayer?) {
        val player = returnedPlayer ?: return
        if (player === except) return
        returnedPlayer = null
        returnedUrl = null
        releasePlayer(player)
        returnTick += 1
    }

    private fun discardPending(except: ExoPlayer?) {
        val player = pendingFullPlayer ?: return
        if (player === except) return
        pendingFullPlayer = null
        pendingFullUrl = null
        releasePlayer(player)
    }

    private fun releasePlayer(player: ExoPlayer) {
        runCatching {
            player.stop()
            player.release()
        }
    }
}
