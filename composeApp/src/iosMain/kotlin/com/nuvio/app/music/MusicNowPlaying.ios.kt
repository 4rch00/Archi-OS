package com.nuvio.app.music

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.music.engine.data.model.artworkAt
import com.nuvio.app.music.engine.data.model.durationMillis
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import platform.CoreGraphics.CGSizeMake
import platform.Foundation.NSURL
import platform.Foundation.NSURLSession
import platform.Foundation.dataTaskWithURL
import platform.MediaPlayer.MPChangePlaybackPositionCommandEvent
import platform.MediaPlayer.MPMediaItemArtwork
import platform.MediaPlayer.MPMediaItemPropertyAlbumTitle
import platform.MediaPlayer.MPMediaItemPropertyArtist
import platform.MediaPlayer.MPMediaItemPropertyArtwork
import platform.MediaPlayer.MPMediaItemPropertyPlaybackDuration
import platform.MediaPlayer.MPMediaItemPropertyTitle
import platform.MediaPlayer.MPNowPlayingInfoCenter
import platform.MediaPlayer.MPNowPlayingInfoMediaTypeAudio
import platform.MediaPlayer.MPNowPlayingInfoPropertyDefaultPlaybackRate
import platform.MediaPlayer.MPNowPlayingInfoPropertyElapsedPlaybackTime
import platform.MediaPlayer.MPNowPlayingInfoPropertyMediaType
import platform.MediaPlayer.MPNowPlayingInfoPropertyPlaybackQueueCount
import platform.MediaPlayer.MPNowPlayingInfoPropertyPlaybackQueueIndex
import platform.MediaPlayer.MPNowPlayingInfoPropertyPlaybackRate
import platform.MediaPlayer.MPRemoteCommandCenter
import platform.MediaPlayer.MPRemoteCommandHandlerStatusSuccess
import platform.MediaPlayer.MPSkipIntervalCommandEvent
import platform.UIKit.UIImage

/**
 * iOS lock-screen / Control Center Now Playing bridge for [MusicPlayer].
 *
 * Publishes the current track, playhead and playback rate to `MPNowPlayingInfoCenter` and routes
 * the system's remote commands (headphones, lock screen, Control Center, CarPlay) back into the
 * AVPlayer-backed [MusicPlayer]. Installed once per process from `MusicPlayer.init()`; every
 * update and command runs on the player's main-thread scope.
 *
 * Artwork is fetched asynchronously from the track's thumbnail URL (512px variant when the URL
 * supports size hints) so metadata appears immediately and the cover fills in when it arrives.
 */
@OptIn(ExperimentalForeignApi::class)
internal object IosMusicNowPlaying {
    private const val TAG = "MusicNowPlayingIos"
    private const val ARTWORK_PX = 512
    private const val ARTWORK_POINTS = 512.0
    private const val DEFAULT_SKIP_SECONDS = 15.0
    private const val MIN_PLAYBACK_RATE = 0.5f
    private const val MAX_PLAYBACK_RATE = 2.0f

    private data class Callbacks(
        val onPlay: () -> Unit,
        val onPause: () -> Unit,
        val onTogglePlayPause: () -> Unit,
        val onNext: () -> Unit,
        val onPrevious: () -> Unit,
        val onSeekToMs: (Long) -> Unit,
        val playbackRate: () -> Float,
    )

    /** Everything that affects the published dictionary; an identical signature skips a rewrite. */
    private data class Signature(
        val videoId: String,
        val title: String,
        val artist: String,
        val album: String?,
        val durationMs: Long,
        val elapsedMs: Long,
        val isPlaying: Boolean,
        val rate: Double,
        val index: Int,
        val queueSize: Int,
        val hasArtwork: Boolean,
    )

    private var installed = false
    private var mainScope: CoroutineScope? = null
    private var callbacks: Callbacks? = null
    private var latestState: MusicPlaybackState? = null
    private var lastSignature: Signature? = null

    private var artworkUrl: String? = null
    private var artworkItem: MPMediaItemArtwork? = null
    private var artworkRequestId = 0L

    /**
     * Registers the remote command handlers once and starts mirroring [state] into the system's
     * Now Playing info. Safe to call again (for example after `release()` + `init()`): only the
     * first call installs the collector and command targets, later calls are no-ops.
     */
    fun install(
        scope: CoroutineScope,
        state: StateFlow<MusicPlaybackState>,
        onPlay: () -> Unit,
        onPause: () -> Unit,
        onTogglePlayPause: () -> Unit,
        onNext: () -> Unit,
        onPrevious: () -> Unit,
        onSeekToMs: (Long) -> Unit,
        playbackRate: () -> Float,
    ) {
        if (installed) return
        installed = true
        mainScope = scope
        callbacks = Callbacks(
            onPlay = onPlay,
            onPause = onPause,
            onTogglePlayPause = onTogglePlayPause,
            onNext = onNext,
            onPrevious = onPrevious,
            onSeekToMs = onSeekToMs,
            playbackRate = playbackRate,
        )
        configureRemoteCommands()
        scope.launch {
            state.collect { update(it) }
        }
    }

    // ---- remote commands ----

    private fun configureRemoteCommands() {
        val center = MPRemoteCommandCenter.sharedCommandCenter()

        center.playCommand.addTargetWithHandler { _ ->
            launchOnMain { callbacks?.onPlay?.invoke() }
            MPRemoteCommandHandlerStatusSuccess
        }
        center.pauseCommand.addTargetWithHandler { _ ->
            launchOnMain { callbacks?.onPause?.invoke() }
            MPRemoteCommandHandlerStatusSuccess
        }
        center.togglePlayPauseCommand.addTargetWithHandler { _ ->
            launchOnMain { callbacks?.onTogglePlayPause?.invoke() }
            MPRemoteCommandHandlerStatusSuccess
        }
        center.nextTrackCommand.addTargetWithHandler { _ ->
            launchOnMain { callbacks?.onNext?.invoke() }
            MPRemoteCommandHandlerStatusSuccess
        }
        center.previousTrackCommand.addTargetWithHandler { _ ->
            launchOnMain { callbacks?.onPrevious?.invoke() }
            MPRemoteCommandHandlerStatusSuccess
        }
        center.skipForwardCommand.addTargetWithHandler { event ->
            val seconds = skipSeconds(event)
            launchOnMain { seekBy(seconds) }
            MPRemoteCommandHandlerStatusSuccess
        }
        center.skipBackwardCommand.addTargetWithHandler { event ->
            val seconds = skipSeconds(event)
            launchOnMain { seekBy(-seconds) }
            MPRemoteCommandHandlerStatusSuccess
        }
        center.seekForwardCommand.addTargetWithHandler { _ ->
            launchOnMain { seekBy(DEFAULT_SKIP_SECONDS) }
            MPRemoteCommandHandlerStatusSuccess
        }
        center.seekBackwardCommand.addTargetWithHandler { _ ->
            launchOnMain { seekBy(-DEFAULT_SKIP_SECONDS) }
            MPRemoteCommandHandlerStatusSuccess
        }
        center.changePlaybackPositionCommand.addTargetWithHandler { event ->
            val positionSeconds = (event as? MPChangePlaybackPositionCommandEvent)?.positionTime
            if (positionSeconds != null) {
                launchOnMain { seekTo(positionSeconds) }
            }
            MPRemoteCommandHandlerStatusSuccess
        }
        setCommandsEnabled(false)
    }

    private fun skipSeconds(event: Any?): Double {
        val interval = (event as? MPSkipIntervalCommandEvent)?.interval ?: 0.0
        return if (interval.isFinite() && interval > 0.0) interval else DEFAULT_SKIP_SECONDS
    }

    private fun launchOnMain(action: () -> Unit) {
        val scope = mainScope
        if (scope != null) {
            scope.launch { action() }
        } else {
            action()
        }
    }

    private fun seekBy(seconds: Double) {
        val state = latestState ?: return
        if (state.song == null) return
        val deltaMs = (seconds * 1000.0).toLong()
        val targetMs = state.positionMs + deltaMs
        val durationMs = effectiveDurationMs(state)
        val clamped = if (durationMs > 0L) targetMs.coerceIn(0L, durationMs) else targetMs.coerceAtLeast(0L)
        callbacks?.onSeekToMs?.invoke(clamped)
    }

    private fun seekTo(positionSeconds: Double) {
        val state = latestState ?: return
        if (state.song == null) return
        val targetMs = (positionSeconds * 1000.0).toLong()
        val durationMs = effectiveDurationMs(state)
        val clamped = if (durationMs > 0L) targetMs.coerceIn(0L, durationMs) else targetMs.coerceAtLeast(0L)
        callbacks?.onSeekToMs?.invoke(clamped)
    }

    private fun setCommandsEnabled(enabled: Boolean) {
        val center = MPRemoteCommandCenter.sharedCommandCenter()
        center.playCommand.enabled = enabled
        center.pauseCommand.enabled = enabled
        center.togglePlayPauseCommand.enabled = enabled
        center.nextTrackCommand.enabled = enabled
        center.previousTrackCommand.enabled = enabled
        center.skipForwardCommand.enabled = enabled
        center.skipBackwardCommand.enabled = enabled
        center.seekForwardCommand.enabled = enabled
        center.seekBackwardCommand.enabled = enabled
        center.changePlaybackPositionCommand.enabled = enabled
    }

    // ---- now playing info ----

    private fun update(state: MusicPlaybackState) {
        latestState = state
        publish(state)
    }

    private fun publish(state: MusicPlaybackState) {
        val song = state.song
        if (song == null) {
            clearArtwork()
            setCommandsEnabled(false)
            lastSignature = null
            MPNowPlayingInfoCenter.defaultCenter().nowPlayingInfo = null
            return
        }
        setCommandsEnabled(true)
        ensureArtwork(song)

        val durationMs = effectiveDurationMs(state)
        val elapsedMs = state.positionMs.coerceAtLeast(0L)
        val rate = if (state.isPlaying) {
            (callbacks?.playbackRate?.invoke() ?: 1f)
                .coerceIn(MIN_PLAYBACK_RATE, MAX_PLAYBACK_RATE)
                .toDouble()
        } else {
            0.0
        }
        val album = song.albumName?.takeIf { it.isNotBlank() }
        val hasQueuePosition = state.index in state.queue.indices
        val signature = Signature(
            videoId = song.videoId,
            title = song.title,
            artist = song.artist,
            album = album,
            durationMs = durationMs,
            elapsedMs = elapsedMs,
            isPlaying = state.isPlaying,
            rate = rate,
            index = if (hasQueuePosition) state.index else -1,
            queueSize = if (hasQueuePosition) state.queue.size else 0,
            hasArtwork = artworkItem != null,
        )
        if (signature == lastSignature) return
        lastSignature = signature

        val artwork = artworkItem
        val info = buildMap<Any?, Any> {
            put(MPMediaItemPropertyTitle, song.title)
            put(MPMediaItemPropertyArtist, song.artist)
            if (album != null) put(MPMediaItemPropertyAlbumTitle, album)
            if (durationMs > 0L) put(MPMediaItemPropertyPlaybackDuration, durationMs / 1000.0)
            put(MPNowPlayingInfoPropertyElapsedPlaybackTime, elapsedMs / 1000.0)
            put(MPNowPlayingInfoPropertyPlaybackRate, rate)
            put(MPNowPlayingInfoPropertyDefaultPlaybackRate, 1.0)
            put(MPNowPlayingInfoPropertyMediaType, MPNowPlayingInfoMediaTypeAudio)
            if (hasQueuePosition) {
                put(MPNowPlayingInfoPropertyPlaybackQueueCount, state.queue.size)
                put(MPNowPlayingInfoPropertyPlaybackQueueIndex, state.index)
            }
            if (artwork != null) put(MPMediaItemPropertyArtwork, artwork)
        }
        MPNowPlayingInfoCenter.defaultCenter().nowPlayingInfo = info
    }

    private fun effectiveDurationMs(state: MusicPlaybackState): Long {
        val reported = state.durationMs
        if (reported > 0L) return reported
        return state.song?.durationMillis() ?: 0L
    }

    // ---- artwork ----

    private fun clearArtwork() {
        artworkUrl = null
        artworkItem = null
        artworkRequestId += 1
    }

    private fun ensureArtwork(song: Song) {
        val urlString = song.artworkAt(ARTWORK_PX)
            ?.trim()
            ?.takeIf { it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true) }
        if (urlString == artworkUrl) return
        artworkUrl = urlString
        artworkItem = null
        artworkRequestId += 1
        val requestId = artworkRequestId
        if (urlString == null) return
        val url = NSURL.URLWithString(urlString) ?: return
        val scope = mainScope ?: return
        runCatching {
            NSURLSession.sharedSession.dataTaskWithURL(url) { data, _, _ ->
                val bytes = data ?: return@dataTaskWithURL
                scope.launch {
                    if (requestId != artworkRequestId) return@launch
                    val image = UIImage.imageWithData(bytes) ?: return@launch
                    artworkItem = MPMediaItemArtwork(
                        boundsSize = CGSizeMake(ARTWORK_POINTS, ARTWORK_POINTS),
                        requestHandler = { _ -> image },
                    )
                    latestState?.let { publish(it) }
                }
            }.resume()
        }.onFailure {
            InAppLogger.warn(TAG, "Now Playing artwork request failed: ${it.message}")
        }
    }
}
