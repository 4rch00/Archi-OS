package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.flow.StateFlow

enum class RepeatMode { OFF, ALL, ONE }

/** Result of adding a song to the queue from outside the Music screens. */
enum class QueueAddResult { ADDED, STARTED, ALREADY_QUEUED, INVALID }

/** What the Music player is doing right now; observed by the Music screens and the media controls. */
data class MusicPlaybackState(
    val song: Song? = null,
    val queue: List<Song> = emptyList(),
    val index: Int = -1,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    /** Where the current stream came from: YouTube, an addon name, WebDAV, Navidrome; null on this device. */
    val playbackSource: String? = null,
    /** Selected encoded audio track details; null until the audio engine reports them. */
    val audioCodec: String? = null,
    val audioSampleRateHz: Int? = null,
    val audioChannelCount: Int? = null,
    val audioBitrate: Int? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val shuffle: Boolean = false,
    val error: String? = null,
    val sleepTimerMinutes: Int? = null,
    val sleepTimerRemainingMs: Long? = null,
    val videoAvailable: Boolean = false,
    val videoLoading: Boolean = false,
    val videoSong: Song? = null
) {
    val upNext: List<Song>
        get() = if (queue.isEmpty() || index < 0) emptyList()
        else queue.drop(index + 1).take(40)
}

/**
 * The Music section's player. The queue is kept here rather than in the audio engine because
 * each track's stream URL has to be resolved first; the player holds one item at a time and the
 * queue decides what comes next.
 *
 * Android plays through an audio-only ExoPlayer owned by [MusicPlaybackService]; iOS uses AVPlayer.
 */
expect object MusicPlayer {
    val state: StateFlow<MusicPlaybackState>

    val isPlayingNow: Boolean

    /** Lyrics and the seek bar run at 5 Hz while the player screen is open. */
    fun setFastProgress(enabled: Boolean)

    /** Refreshes the selected stream format shown by the Signal path sheet. */
    fun refreshSignalPath()

    /** Safe to call from the service and from the screens; only builds the player once. */
    fun init()

    /** Plays [songs] from [startIndex]. The list becomes the up-next queue. */
    fun playQueue(songs: List<Song>, startIndex: Int = 0)

    fun toggle()

    /**
     * Thumbs [song] down or back up. Disliking hides every version of the song, drops it from
     * the queue and moves off it if it is playing. Returns true when the song is now disliked.
     */
    fun toggleDislike(song: Song): Boolean

    /**
     * Stops audio without throwing away the queue. Canceling an in-flight resolve matters:
     * without it, leaving the app while a track is buffering would still start playback when
     * the stream comes back.
     */
    fun pause()

    fun next(auto: Boolean = false)

    fun previous()

    /**
     * Jumps to a track already in the queue, optionally starting at [startPositionMs].
     * Used when a music video hands playback back to the audio player at the same moment.
     */
    fun jumpTo(index: Int, startPositionMs: Long = 0L)

    /**
     * Makes [index] the current track without starting audio. Used when a music video takes over
     * the screen: the video brings its own sound, and returning to Now Playing should show this
     * track paused rather than briefly starting the audio stream behind the video.
     */
    fun selectPaused(index: Int)

    /**
     * Appends a song to the shared queue, starting playback when nothing is queued yet.
     * Used by Party Mode, where additions arrive from phones rather than the TV screen.
     */
    fun enqueue(song: Song): QueueAddResult

    /** Removes an upcoming track; the playing track cannot be removed this way. */
    fun removeUpcoming(videoId: String): Boolean

    /** Drops everything after the current track, keeping playback untouched. */
    fun clearUpcoming()

    fun seekTo(positionMs: Long)

    fun setRepeatMode(mode: RepeatMode)

    /** Off -> all -> one -> off, for the single remote button. */
    fun cycleRepeat()

    /**
     * Shuffles the rest of the queue while keeping the current track. Turning it off restores
     * the order the queue was started in.
     */
    fun setShuffle(enabled: Boolean)

    fun setAudioQuality(quality: MusicAudioQuality)

    fun setBitPerfectUsbEnabled(enabled: Boolean)

    fun setAutoplay(enabled: Boolean)

    fun setSkipSilence(enabled: Boolean)

    fun setPlaybackSpeed(speed: Float)

    fun setFadeSeconds(seconds: Int)

    fun setEqualizerPreset(preset: MusicEqualizerPreset)

    /** [minutes] null or zero clears the timer; otherwise playback pauses when it expires. */
    fun setSleepTimer(minutes: Int?)

    fun startRadio(seed: Song)

    /** Looks up the official video for the current track once Now Playing is open. */
    fun prepareVideoForCurrentTrack()

    /** Where to start the video so it lands on the moment the song is at. */
    fun videoStartPositionMs(): Long

    /** Maps a music video's playhead back onto the song's audio stream. */
    fun audioPositionForVideo(videoId: String, videoPositionMs: Long): Long

    fun stop()

    fun release()

    /** Saves the current queue and playhead without waiting for the next tick. */
    fun persistNow()

    /** The video player counted this queue item, so resuming its audio copy must not count twice. */
    fun markListened(videoId: String)
}

/** The songs the explicit filter lets through: all of them when it is off, otherwise every song not marked explicit. */
internal fun keepForExplicitFilter(songs: List<Song>, filterOn: Boolean): List<Song> =
    if (!filterOn) songs else songs.filter { it.isExplicit != true }
