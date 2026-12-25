package com.nuvio.tv.music

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionResult
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.artworkAt
import com.music.bitchord.data.model.durationMillis
import com.music.bitchord.data.model.isSameTrackAs
import com.music.bitchord.data.YtMusicRepository
import com.nuvio.tv.R
import com.nuvio.tv.core.util.withAppLocale
import com.nuvio.tv.ui.screens.player.PlayerPlaybackNetworking
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The Music section's player: one audio-only ExoPlayer owned by [MusicPlaybackService] and
 * observed directly by the music screens.
 *
 * The queue is kept here rather than in ExoPlayer because each track's stream URL has to be
 * resolved first. The player holds one item at a time and the queue decides what comes next.
 */
enum class RepeatMode { OFF, ALL, ONE }

/** Result of adding a song to the queue from outside the Music screens. */
enum class QueueAddResult { ADDED, STARTED, ALREADY_QUEUED, INVALID }

@UnstableApi
object MusicPlayer {
    /** How long the sleep timer takes to fade out before pausing. */
    private const val SLEEP_FADE_MS = 30_000L

    data class State(
        val song: Song? = null,
        val queue: List<Song> = emptyList(),
        val index: Int = -1,
        val isPlaying: Boolean = false,
        val isBuffering: Boolean = false,
        /** Where the current stream came from: YouTube, an addon name, WebDAV, Navidrome, a download. */
        val playbackSource: String? = null,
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

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /**
     * The same state without the playback clock. The position and the sleep-timer countdown change
     * two to five times a second; a screen that collects [state] is redrawn that often, which is what
     * made the whole app stutter while a song played. Pages that do not show the clock collect this
     * one instead and only change when something they show changes.
     */
    private val _stableState = MutableStateFlow(State())
    val stableState: StateFlow<State> = _stableState.asStateFlow()

    init {
        scope.launch {
            _state.collect { s ->
                val stable = s.copy(positionMs = 0L, sleepTimerRemainingMs = null)
                if (stable != _stableState.value) _stableState.value = stable
            }
        }
    }

    private var appContext: Context? = null
    private var player: ExoPlayer? = null
    private var session: MediaSession? = null
    private var trackSelector: DefaultTrackSelector? = null
    private var musicEqualizerRenderersFactory: MusicEqualizerRenderersFactory? = null
    private var audioSessionId: Int = C.AUDIO_SESSION_ID_UNSET
    private var resolutionJob: Job? = null
    private var prefetchJob: Job? = null
    private var videoJob: Job? = null
    private var tickerJob: Job? = null
    private var fadeJob: Job? = null
    private var fadeOutStarted = false
    @Volatile private var fastProgress = false
    private var listenSong: Song? = null
    private var listenVideoId: String? = null
    private var listenPlayedMs = 0L
    private var listenRecorded = false
    private var lastListenTickMs = 0L
    private var sleepTimerEndsAt: Long? = null
    /** The queue before shuffle; used to restore the original order. */
    private var originalQueue: List<Song> = emptyList()
    private var videoPreparedFor: String? = null
    private var playingStream: ResolvedMusicStream? = null

    /** Songs that failed one after another; enough of them stop the skipping. */
    private var consecutiveFailures = 0
    private var streamRetryVideoId: String? = null
    private var streamRetryCount = 0
    private var streamRetryJob: Job? = null
    private var lastReadyAtMs = 0L
    private var endedEarlyRetryId: String? = null

    /** Playhead to restore when the persisted queue is started again. */
    private var resumeVideoId: String? = null
    private var resumePositionMs: Long = 0L
    /** Prepare the next track without starting audio (used while its music video is open). */
    private var startPaused = false
    /** The next [playCurrent] reloads the same track mid-way: no fade-in, not counted as played again. */
    private var reloadingCurrent = false

    /** Headers for the track currently being resolved, read when each data source is opened. */
    @Volatile
    private var currentHeaders: Map<String, String> = emptyMap()

    val mediaSession: MediaSession? get() = session
    val isPlayingNow: Boolean get() = player?.isPlaying == true

    /** Lyrics and the seek bar run at 5 Hz while the player screen is open. */
    fun setFastProgress(enabled: Boolean) {
        fastProgress = enabled
    }

    /** Safe to call from the service and from the screens; only builds the player once. */
    @Synchronized
    fun init(context: Context) {
        if (player != null) return
        val app = context.applicationContext
        appContext = app
        MusicLibrary.init(app)
        MusicListeningStore.init(app)
        MusicStreamResolver.init(app)
        MusicSettings.init(app)
        MusicTasteSignals.init(app)
        MusicGenres.init(app)
        MusicDownloads.init(app)
        MusicWebDav.init(app)
        MusicScrobbler.init(app)
        MusicAddonRegistry.init(app)
        MusicSourcePick.init(app)
        MusicVideoChoice.init(app)
        MusicNavidrome.init(app)
        MusicNavidromeSync.init(app)
        restoreQueue(app)

        val selector = DefaultTrackSelector(app).apply {
            setParameters(
                buildUponParameters()
                    .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
                    .setMaxAudioBitrate(MusicSettings.audioQuality.value.maxKbps * 1000)
            )
        }
        trackSelector = selector

        val audioManager = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audioSessionId = audioManager.generateAudioSessionId()

        val httpFactory = OkHttpDataSource.Factory(
            PlayerPlaybackNetworking.createHttpClient()
        ).apply {
            setUserAgent(
                "Mozilla/5.0 (Linux; Android 13; Android TV) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"
            )
        }
        // Every data source reads the current track's headers, since they change from one
        // YouTube client fallback to the next.
        val headerAwareFactory = object : DataSource.Factory {
            override fun createDataSource(): DataSource {
                val dataSource = httpFactory.createDataSource()
                val headers = currentHeaders
                if (dataSource is HttpDataSource) {
                    headers.forEach { (name, value) ->
                        dataSource.setRequestProperty(name, value)
                    }
                }
                // read in short ranges, so a connection YouTube closes early is not taken for the song's end
                return MusicChunkedDataSource(dataSource)
            }
        }

        MusicEqualizer.apply()
        val renderersFactory = MusicEqualizerRenderersFactory(
            app,
            MusicEqualizer.audioProcessor,
            arrayOf(MusicSpectrumProcessor())
        )
        musicEqualizerRenderersFactory = renderersFactory
        val exoPlayer = ExoPlayer.Builder(app)
            .setRenderersFactory(renderersFactory)
            .setTrackSelector(selector)
            // Sound starts after one second of buffer; the default waits for two and a half.
            .setLoadControl(
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(
                        DefaultLoadControl.DEFAULT_MIN_BUFFER_MS,
                        DefaultLoadControl.DEFAULT_MAX_BUFFER_MS,
                        1_000,
                        3_000
                    )
                    .build()
            )
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(
                    MusicDownloads.cacheDataSourceFactory(
                        DefaultDataSource.Factory(app, headerAwareFactory)
                    )
                )
            )
            .build()
            .apply {
                setAudioSessionId(audioSessionId)
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                        .build(),
                    true
                )
                setHandleAudioBecomingNoisy(true)
                setWakeMode(C.WAKE_MODE_NETWORK)
                setSkipSilenceEnabled(MusicSettings.skipSilence.value)
                setPlaybackSpeed(MusicSettings.playbackSpeed.value)
                addListener(playerListener)
            }

        player = exoPlayer
        MusicSongCache.playhead = { id ->
            _state.value.takeIf { it.song?.videoId == id && it.durationMs > 0L }?.let { it.positionMs.toFloat() / it.durationMs } ?: 0f
        }
        MusicSongCache.follow(exoPlayer, { currentHeaders }) { true }
        session = MediaSession.Builder(app, exoPlayer)
            .setCallback(mediaSessionCallback)
            .build()
        ensureTicker()
    }

    /** True for a song the Hide explicit songs setting keeps out of the queue. */
    private fun Song.isHiddenAsExplicit(): Boolean =
        MusicSettings.hideExplicit.value && isExplicit == true

    /** True for a song (any version of it, by this artist) the user thumbs-downed. */
    private fun Song.isDisliked(): Boolean = MusicSettings.isDisliked(MusicSettings.songKey(this))

    /**
     * Thumbs the song up or down. Down also clears every other copy still to come in the queue,
     * and moves off the song now if it is the one playing: a disliked song must not play again.
     */
    fun toggleDislike(song: Song): Boolean {
        val key = MusicSettings.songKey(song)
        val nowDisliked = !MusicSettings.isDisliked(key)
        MusicSettings.setDisliked(key, nowDisliked)
        if (!nowDisliked) return false
        purgeDislikedQueue()
        return true
    }

    /**
     * Removes every disliked song from the queue. When the track that was playing is one of them,
     * playback moves to the next surviving track, or stops and clears the player if none is left.
     */
    private fun purgeDislikedQueue() {
        val current = _state.value
        val playing = current.queue.getOrNull(current.index)
        val playingIsDisliked = playing?.isDisliked() == true
        val kept = current.queue.filterNot { it.isDisliked() }
        originalQueue = originalQueue.filterNot { it.isDisliked() }
        if (kept.isEmpty()) {
            stopAfterDislike()
            return
        }
        if (!playingIsDisliked) {
            val newIndex = kept.indexOfFirst { it === playing }.coerceAtLeast(0)
            if (kept.size != current.queue.size || newIndex != current.index) {
                _state.update { it.copy(queue = kept, index = newIndex) }
            }
            persistQueue()
            return
        }
        val next = current.queue.drop(current.index + 1).firstOrNull { !it.isDisliked() }
        val nextIndex = next?.let { song -> kept.indexOfFirst { it === song } }
            ?.takeIf { it >= 0 }
            ?: current.index.coerceIn(0, kept.lastIndex)
        _state.update { it.copy(queue = kept, index = nextIndex) }
        playCurrent()
    }

    /** No playable track is left after a dislike: clear what Now Playing and the queue show. */
    private fun stopAfterDislike() {
        resolutionJob?.cancel()
        streamRetryJob?.cancel()
        prefetchJob?.cancel()
        videoJob?.cancel()
        fadeJob?.cancel()
        fadeOutStarted = false
        player?.volume = 1f
        player?.stop()
        player?.clearMediaItems()
        val current = _state.value
        _state.value = State(
            repeatMode = current.repeatMode,
            shuffle = current.shuffle,
            sleepTimerMinutes = current.sleepTimerMinutes,
            sleepTimerRemainingMs = current.sleepTimerRemainingMs
        )
        originalQueue = emptyList()
        resumeVideoId = null
        resumePositionMs = 0L
        persistQueue()
    }

    /**
     * Turns Hide explicit songs on or off. Turning it on also clears explicit songs out of what
     * is still to come in the queue; the song playing now is left alone.
     */
    fun setHideExplicit(enabled: Boolean) {
        MusicSettings.setHideExplicit(enabled)
        if (!enabled) return
        val current = _state.value
        val playing = current.queue.getOrNull(current.index)
        val kept = current.queue.filterIndexed { i, s -> i == current.index || !s.isHiddenAsExplicit() }
        if (kept.size == current.queue.size) return
        val newIndex = if (playing == null) 0 else kept.indexOfFirst { it === playing }.coerceAtLeast(0)
        _state.update { it.copy(queue = kept, index = newIndex) }
        originalQueue = originalQueue.filterNot { it.isHiddenAsExplicit() && it.videoId != playing?.videoId }
        persistQueue()
    }

    /**
     * Plays [songs] from [startIndex]. The list becomes the up-next queue. [play] false gets the song ready without
     * starting its audio (used when its video opens instead).
     */
    fun playQueue(songs: List<Song>, startIndex: Int = 0, play: Boolean = true) {
        if (player == null) appContext?.let { init(it) }
        val startSong = songs.getOrNull(startIndex)
        // Explicit songs are left out when the setting is on, so a playlist, a shuffle and a
        // radio all come out clean. If the song picked is one of them, play from the top.
        val playable = songs.filter { it.videoId.isNotBlank() && !it.isHiddenAsExplicit() && !it.isDisliked() }
        if (playable.isEmpty()) return
        resumeVideoId = null
        resumePositionMs = 0L
        topUpJob?.cancel()
        autoplayIds.clear()
        originalQueue = playable
        consecutiveFailures = 0
        val pickedAt = startSong?.let { s -> playable.indexOfFirst { it.videoId == s.videoId } } ?: -1
        val safeStart = if (pickedAt >= 0) pickedAt else if (startSong?.isHiddenAsExplicit() == true || startSong?.isDisliked() == true) 0 else startIndex.coerceIn(0, playable.lastIndex)
        val shuffled = _state.value.shuffle
        val queue = if (shuffled) {
            val picked = playable[safeStart]
            listOf(picked) + playable.filterNot { it.videoId == picked.videoId }.shuffled()
        } else {
            playable
        }
        _state.update {
            it.copy(
                queue = queue,
                index = if (shuffled) 0 else safeStart,
                error = null
            )
        }
        startPaused = !play
        playCurrent()
    }

    fun toggle() {
        if (player == null) appContext?.let { init(it) }
        val p = player ?: return
        when {
            p.isPlaying -> p.pause()
            p.playbackState == Player.STATE_ENDED || p.mediaItemCount == 0 -> playCurrent()
            // Stopped by an error: play() alone does nothing then. Look the track up again.
            p.playbackState == Player.STATE_IDLE -> reloadCurrent(play = true)
            else -> p.play()
        }
    }

    /**
     * Stops audio without throwing away the queue. Canceling an in-flight resolve matters:
     * without it, leaving the app while a track is buffering would still start playback when
     * the stream comes back.
     */
    fun pause() {
        resolutionJob?.cancel()
        streamRetryJob?.cancel()
        prefetchJob?.cancel()
        fadeJob?.cancel()
        fadeOutStarted = false
        player?.volume = 1f
        player?.pause()
        _state.update { it.copy(isBuffering = false, isPlaying = false) }
        persistQueue()
    }

    /**
     * The Music section was closed. Music follows the user only when they opted in;
     * otherwise pause it here (the queue and position are kept for the next visit).
     */
    fun onLeaveMusicScreen() {
        if (MusicSettings.keepPlayingWhileBrowsing.value) return
        if (_state.value.isPlaying || _state.value.isBuffering) pause()
    }

    /** A full-screen video is starting: never play music over it. */
    fun pauseForVideo() {
        if (_state.value.isPlaying || _state.value.isBuffering) pause()
    }

    fun next(auto: Boolean = false) {
        if (!auto) consecutiveFailures = 0
        val current = _state.value
        if (current.queue.isEmpty()) return
        // Repeat-one only applies when the track ends on its own; pressing Next still moves on.
        if (auto && current.repeatMode == RepeatMode.ONE) {
            resetListenTracking(current.queue.getOrNull(current.index))
            player?.seekTo(0)
            player?.play()
            _state.update { it.copy(positionMs = 0L) }
            persistQueue()
            return
        }
        when {
            current.index < current.queue.lastIndex -> {
                _state.update { it.copy(index = it.index + 1) }
                playCurrent()
            }
            current.repeatMode == RepeatMode.ALL -> {
                _state.update { it.copy(index = 0) }
                playCurrent()
            }
            auto -> {
                val seed = current.song
                if (MusicSettings.autoplay.value && seed != null &&
                    seed.localUri == null && seed.videoId.isNotBlank() &&
                    !MusicAddonRegistry.isAddonTrack(seed.videoId)
                ) {
                    _state.update { it.copy(isBuffering = true) }
                    startRadio(seed, fallbackToLibrary = true)
                } else {
                    player?.pause()
                    _state.update { it.copy(isPlaying = false, positionMs = it.durationMs) }
                    persistQueue()
                }
            }
            else -> {
                _state.update { it.copy(index = 0) }
                playCurrent()
            }
        }
    }

    fun previous() {
        consecutiveFailures = 0
        val p = player
        if (p != null && p.currentPosition > 3_000L) {
            p.seekTo(0)
            persistQueue()
            return
        }
        val current = _state.value
        if (current.queue.isEmpty()) return
        if (current.index > 0) {
            _state.update { it.copy(index = it.index - 1) }
            playCurrent()
        } else {
            p?.seekTo(0)
        }
    }

    /**
     * Jumps to a track already in the queue. [startPositionMs] is where playback begins;
     * [play] false prepares the track without starting its audio (used while its video plays).
     */
    fun jumpTo(index: Int, startPositionMs: Long = 0L, play: Boolean = true) {
        val current = _state.value
        if (index !in current.queue.indices) return
        val song = current.queue[index]
        if (song.isDisliked()) return
        val target = startPositionMs.coerceAtLeast(0L)
        // Already prepared: seek in place. This is the video-to-audio hand-back, where
        // re-resolving the stream would leave a gap between the two players.
        val p = player
        if (p != null && index == current.index && current.song?.videoId == song.videoId &&
            current.error == null && p.mediaItemCount > 0
        ) {
            runCatching { p.seekTo(target) }
            if (play) {
                if (!p.isPlaying) {
                    p.play()
                    startFadeIn()
                }
            } else if (p.isPlaying) {
                p.pause()
            }
            return
        }
        _state.update { it.copy(index = index) }
        resumeVideoId = song.videoId
        resumePositionMs = target
        startPaused = !play
        playCurrent()
    }

    /**
     * Appends a song to the shared queue, starting playback when nothing is queued yet.
     * Used by Party Mode, where additions arrive from phones rather than the TV screen.
     */
    /** The audio session of the player, for the visualizer. */
    fun currentAudioSessionId(): Int = audioSessionId

    fun enqueue(song: Song): QueueAddResult {
        if (song.videoId.isBlank() || song.isHiddenAsExplicit() || song.isDisliked()) return QueueAddResult.INVALID
        if (player == null) appContext?.let { init(it) }
        val current = _state.value
        if (current.queue.any { it.videoId == song.videoId }) {
            return QueueAddResult.ALREADY_QUEUED
        }
        if (current.queue.isEmpty() || current.index !in current.queue.indices) {
            playQueue(listOf(song))
            return QueueAddResult.STARTED
        }
        // a song someone asked for plays before the ones autoplay lined up
        val at = (current.index + 1..current.queue.lastIndex).firstOrNull { current.queue[it].videoId in autoplayIds }
            ?: current.queue.size
        val queue = current.queue.toMutableList().apply { add(at, song) }
        _state.update { it.copy(queue = queue) }
        originalQueue = if (originalQueue.isEmpty()) queue else originalQueue + song
        persistQueue()
        return QueueAddResult.ADDED
    }

    /** Removes an upcoming track; the playing track cannot be removed this way. */
    fun removeUpcoming(videoId: String): Boolean {
        val current = _state.value
        val at = current.queue.indexOfFirst { it.videoId == videoId }
        if (at < 0 || at == current.index) return false
        val queue = current.queue.toMutableList().apply { removeAt(at) }
        val newIndex = if (at < current.index) current.index - 1 else current.index
        _state.update { it.copy(queue = queue, index = newIndex) }
        originalQueue = originalQueue.filterNot { it.videoId == videoId }
        persistQueue()
        return true
    }

    /**
     * Moves an upcoming track [by] places (negative is earlier). It never goes ahead of the
     * playing track. Returns false when nothing moved.
     */
    fun moveUpcoming(videoId: String, by: Int): Boolean {
        val current = _state.value
        val from = current.queue.indexOfFirst { it.videoId == videoId }
        if (from <= current.index) return false
        val to = (from + by).coerceIn(current.index + 1, current.queue.lastIndex)
        if (to == from) return false
        val queue = current.queue.toMutableList()
        queue.add(to, queue.removeAt(from))
        _state.update { it.copy(queue = queue) }
        persistQueue()
        return true
    }

    /** Puts an upcoming track straight after the playing one. */
    fun playUpcomingNext(videoId: String): Boolean {
        val current = _state.value
        val from = current.queue.indexOfFirst { it.videoId == videoId }
        if (from <= current.index + 1) return false
        return moveUpcoming(videoId, current.index + 1 - from)
    }

    /** Drops everything after the current track, keeping playback untouched. */
    fun clearUpcoming() {
        val current = _state.value
        val song = current.queue.getOrNull(current.index) ?: return
        _state.update { it.copy(queue = listOf(song), index = 0) }
        originalQueue = listOf(song)
        persistQueue()
    }

    fun seekTo(positionMs: Long) {
        player?.seekTo(positionMs.coerceAtLeast(0L))
        _state.update { it.copy(positionMs = positionMs.coerceAtLeast(0L)) }
        persistQueue()
    }

    fun setRepeatMode(mode: RepeatMode) {
        _state.update { it.copy(repeatMode = mode) }
        persistQueue()
        if (mode == RepeatMode.OFF) topUpQueue() else dropUpcomingAutoplay()
    }

    /** Off -> all -> one -> off, for the single remote button. */
    fun cycleRepeat() {
        val next = when (_state.value.repeatMode) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        _state.update { it.copy(repeatMode = next) }
        persistQueue()
        if (next == RepeatMode.OFF) topUpQueue() else dropUpcomingAutoplay()
    }

    /**
     * Shuffles the rest of the queue while keeping the current track. Turning it off restores
     * the order the queue was started in.
     */
    fun setShuffle(enabled: Boolean) {
        val current = _state.value
        val song = current.song
        if (song == null) {
            _state.update { it.copy(shuffle = enabled) }
            return
        }
        if (enabled == current.shuffle) return
        if (enabled) {
            val source = originalQueue.ifEmpty { current.queue }.filterNot { it.isDisliked() }
            val rest = source.filterNot { it.videoId == song.videoId }.shuffled()
            _state.update {
                it.copy(shuffle = true, queue = listOf(song) + rest, index = 0)
            }
        } else {
            val restored = originalQueue.filterNot { it.isDisliked() }
                .ifEmpty { current.queue.filterNot { it.isDisliked() } }
            if (restored.isEmpty()) {
                stopAfterDislike()
                return
            }
            val at = restored.indexOfFirst { it.videoId == song.videoId }
                .takeIf { it >= 0 } ?: 0
            _state.update {
                it.copy(shuffle = false, queue = restored, index = at)
            }
        }
        prefetchNext()
        persistQueue()
    }

    fun setAudioQuality(quality: MusicAudioQuality) {
        MusicSettings.setAudioQuality(quality)
        applyAudioQuality(quality)
    }

    fun setAutoplay(enabled: Boolean) {
        MusicSettings.setAutoplay(enabled)
        if (enabled) topUpQueue() else dropUpcomingAutoplay()
    }

    fun setSkipSilence(enabled: Boolean) {
        MusicSettings.setSkipSilence(enabled)
        player?.setSkipSilenceEnabled(enabled)
    }

    fun setPlaybackSpeed(speed: Float) {
        val safe = speed.coerceIn(0.5f, 2.0f)
        MusicSettings.setPlaybackSpeed(safe)
        player?.setPlaybackSpeed(safe)
    }

    fun setFadeSeconds(seconds: Int) {
        MusicSettings.setFadeSeconds(seconds)
        fadeJob?.cancel()
        fadeOutStarted = false
        player?.volume = 1f
    }

    fun setEqualizerPreset(preset: com.nuvio.tv.core.audio.SevenBandPreset) {
        val wasEnabled = MusicEqualizer.audioProcessor.isEqualizerEnabled()
        MusicSettings.setEqualizerPreset(preset)
        refreshEqualizerActivation(wasEnabled)
    }

    fun setEqualizerBand(index: Int, gainDb: Int) {
        val wasEnabled = MusicEqualizer.audioProcessor.isEqualizerEnabled()
        MusicSettings.setEqualizerBand(index, gainDb)
        refreshEqualizerActivation(wasEnabled)
    }

    private fun refreshEqualizerActivation(wasEnabled: Boolean) {
        if (wasEnabled == MusicEqualizer.audioProcessor.isEqualizerEnabled()) return
        musicEqualizerRenderersFactory?.notifyEqualizerRequirementChanged()
    }

    /** [minutes] null or zero clears the timer; otherwise playback pauses when it expires. */
    fun setSleepTimer(minutes: Int?) {
        if (minutes == null || minutes <= 0) {
            sleepTimerEndsAt = null
            player?.volume = 1f
            _state.update {
                it.copy(sleepTimerMinutes = null, sleepTimerRemainingMs = null)
            }
        } else {
            sleepTimerEndsAt = SystemClock.elapsedRealtime() + minutes * 60_000L
            _state.update {
                it.copy(
                    sleepTimerMinutes = minutes,
                    sleepTimerRemainingMs = minutes * 60_000L
                )
            }
        }
    }

    // ---- autoplay: songs lined up before the queue runs out ----

    private const val AUTOPLAY_RUNWAY = 2
    private const val AUTOPLAY_RETRY_MS = 60_000L
    private var topUpJob: Job? = null
    private var topUpRetryAt = 0L
    /** Songs autoplay added to this queue, as opposed to the ones the listener picked. */
    private val autoplayIds = HashSet<String>()

    /**
     * Lines up more songs when only a couple are left, so the music carries on without a gap and the queue shows what
     * is coming. They grow from the song playing now. Repeat and the Autoplay switch both hold it back.
     */
    private fun topUpQueue() {
        val now = _state.value
        val seed = now.queue.getOrNull(now.index) ?: return
        if (!MusicSettings.autoplay.value || now.repeatMode != RepeatMode.OFF) return
        if (now.queue.lastIndex - now.index > AUTOPLAY_RUNWAY || topUpJob?.isActive == true) return
        if (SystemClock.elapsedRealtime() < topUpRetryAt) return
        if (with(MusicFilters) { !seed.isYouTubeTrack() }) return
        topUpJob = scope.launch {
            val more = withContext(Dispatchers.IO) {
                val radio = YtMusicRepository.radio(seed.videoId).getOrNull() ?: return@withContext emptyList()
                val recent = MusicListeningStore.recentlyPlayed(25).mapTo(HashSet()) { it.videoId }
                MusicCurator.autoplayPicks(radio, now.queue, recent, MusicTasteSignals.blocked()).ifEmpty {
                    MusicCurator.libraryAutoplayFallback(seed, now.queue.mapTo(HashSet()) { it.videoId })
                }
            }
            val current = _state.value
            if (!MusicSettings.autoplay.value || current.repeatMode != RepeatMode.OFF || current.queue.isEmpty()) return@launch
            val queued = current.queue.mapTo(HashSet()) { it.videoId }
            val added = more.filter { it.videoId !in queued && !it.isHiddenAsExplicit() && !it.isDisliked() }
            if (added.isEmpty()) {
                topUpRetryAt = SystemClock.elapsedRealtime() + AUTOPLAY_RETRY_MS
                return@launch
            }
            autoplayIds += added.map { it.videoId }
            originalQueue = originalQueue.ifEmpty { current.queue } + added
            _state.update { it.copy(queue = it.queue + added) }
            persistQueue()
            prefetchNext()
        }
    }

    /** Takes out the songs autoplay lined up that have not played yet. */
    private fun dropUpcomingAutoplay() {
        topUpJob?.cancel()
        val now = _state.value
        val dropped = now.queue.drop(now.index + 1).map { it.videoId }.filterTo(HashSet()) { it in autoplayIds }
        if (dropped.isEmpty()) return
        _state.update { state ->
            state.copy(queue = state.queue.filterIndexed { at, song -> at <= state.index || song.videoId !in dropped })
        }
        originalQueue = originalQueue.filterNot { it.videoId in dropped }
        autoplayIds -= dropped
        persistQueue()
        prefetchNext()
    }

    fun startRadio(seed: Song, fallbackToLibrary: Boolean = false) {
        if (seed.videoId.isBlank() || MusicAddonRegistry.isAddonTrack(seed.videoId)) return
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                YtMusicRepository.radio(seed.videoId)
            }
            // When autoplay finds no radio, keep going with the listener's own songs by the same artists.
            fun library(): List<Song> = if (fallbackToLibrary) {
                MusicCurator.libraryAutoplayFallback(seed, setOf(seed.videoId))
                    .filterNot { it.isDisliked() || it.isHiddenAsExplicit() }
            } else {
                emptyList()
            }
            result.fold(
                onSuccess = { songs ->
                    // Songs given a thumbs-down stay out of radio and autoplay; the seed of a radio always stays first.
                    val wanted = if (fallbackToLibrary) {
                        MusicCurator.autoplayPicks(songs, _state.value.queue, emptySet(), MusicTasteSignals.blocked())
                    } else {
                        songs.filterIndexed { i, s -> i == 0 || !s.isDisliked() }.withoutRepeats(songs.firstOrNull())
                    }.ifEmpty { library() }
                    if (wanted.isEmpty()) {
                        _state.update { it.copy(isBuffering = false, error = appContext?.withAppLocale()?.getString(R.string.music_player_no_radio) ?: "No radio tracks were found.") }
                    } else {
                        playQueue(wanted, 0)
                    }
                },
                onFailure = { error ->
                    val own = library()
                    if (own.isNotEmpty()) {
                        playQueue(own, 0)
                        return@fold
                    }
                    _state.update {
                        it.copy(
                            isBuffering = false,
                            error = error.message ?: appContext?.withAppLocale()?.getString(R.string.music_player_radio_failed) ?: "Couldn't start the radio."
                        )
                    }
                }
            )
        }
    }

    // ---- song versions: play the song, not the music video's audio ----

    private const val SONG_VERSION_WAIT_MS = 3_000L
    private val songVersionTried = HashSet<String>()
    /** Song versions swapped in for a music video, so a version that will not play can give the video back. */
    private val songVersionOrigin = HashMap<String, Song>()
    /** Music videos whose song version failed to play: they stay as the video. */
    private val songVersionBlocked = HashSet<String>()
    private var songVersionJob: Job? = null

    /** A plain YouTube music video that has not been swapped for its song yet. Local, server, addon and downloaded tracks are left alone. */
    private fun wantsSongVersion(song: Song): Boolean =
        song.isVideo &&
            song.videoId !in songVersionBlocked &&
            MusicSettings.preferSongVersions.value &&
            song.localUri == null &&
            ':' !in song.videoId &&
            MusicDownloads.downloadedMediaItem(song) == null

    /** Swaps [song] for the song version found earlier, when there is one; the queue entry is replaced too. */
    private fun cachedSongVersion(song: Song): Song {
        if (!wantsSongVersion(song)) return song
        val cached = YtMusicRepository.cachedAudioVersion(song.videoId)
        if (cached == null || cached.isVideo || cached.videoId == song.videoId) return song
        swapQueueSong(song.videoId, cached)
        return cached
    }

    /** The song of an addon track that will not play, as YouTube Music lists it; null when it has none. */
    private suspend fun sameSongElsewhere(song: Song): Song? = withTimeoutOrNull(10_000L) {
        withContext(Dispatchers.IO) {
            val wanted = MusicImportMatcher.Wanted(
                song.title, song.artist, song.albumName, song.durationMillis().takeIf { it > 0L }?.div(1000.0), null
            )
            MusicImportMatcher.find(wanted, strict = true) { query, filter ->
                YtMusicRepository.searchPage(query, filter).getOrNull()?.rows.orEmpty().mapNotNull {
                    when (it) {
                        is SearchResult.Track -> it.song
                        is SearchResult.TopTrack -> it.song
                        else -> null
                    }
                }
            }
        }
    }

    private fun swapQueueSong(oldId: String, replacement: Song) {
        if (songVersionTried.size > 500) songVersionTried.clear()
        if (songVersionOrigin.size > 500) songVersionOrigin.clear()
        _state.value.queue.firstOrNull { it.videoId == oldId }
            ?.takeIf { it.isVideo && !replacement.isVideo }
            ?.let { songVersionOrigin[replacement.videoId] = it }
        if (oldId in autoplayIds) autoplayIds += replacement.videoId
        MusicPartyManager.songReplaced(oldId, replacement.videoId)
        // A place to pick up from belongs to the video: move it to the same moment of the song.
        if (resumeVideoId == oldId) {
            resumeVideoId = replacement.videoId
            resumePositionMs = YtMusicRepository.versionTimeMap(oldId, replacement.videoId)?.map(resumePositionMs)
                ?: resumePositionMs
        }
        _state.update { st ->
            if (st.queue.none { it.videoId == oldId }) st
            else st.copy(queue = st.queue.map { if (it.videoId == oldId) replacement else it })
        }
        originalQueue = originalQueue.map { if (it.videoId == oldId) replacement else it }
        persistQueue()
    }

    /** Shows the song while its version is looked up (never longer than [SONG_VERSION_WAIT_MS]), then starts playing. */
    private fun lookUpSongVersionThenPlay(song: Song, p: ExoPlayer) {
        resolutionJob?.cancel()
        streamRetryJob?.cancel()
        prefetchJob?.cancel()
        videoJob?.cancel()
        videoPreparedFor = null
        runCatching { p.stop() }
        _state.update {
            it.copy(
                song = song,
                isBuffering = true,
                isPlaying = false,
                positionMs = if (resumeVideoId == song.videoId) resumePositionMs else 0L,
                durationMs = song.durationMillis(),
                error = null,
                videoAvailable = false,
                videoLoading = false,
                videoSong = null
            )
        }
        resolutionJob = scope.launch {
            val audio = withTimeoutOrNull(SONG_VERSION_WAIT_MS) {
                withContext(Dispatchers.IO) { runCatching { YtMusicRepository.resolveAudio(song) }.getOrNull() }
            }
            if (!isActive) return@launch
            val current = _state.value.queue.getOrNull(_state.value.index)
            if (current?.videoId != song.videoId) return@launch
            if (audio != null && !audio.isVideo && audio.videoId != song.videoId) swapQueueSong(song.videoId, audio)
            playCurrent()
        }
    }

    /**
     * Looks up the song versions of the music videos coming up, so each one is already swapped when its turn comes.
     * Returns true when the very next song is one of them: its preload then waits until the swap is done.
     */
    private fun warmSongVersions(): Boolean {
        val st = _state.value
        st.queue.drop(st.index + 1).take(8).forEach { cachedSongVersion(it) }
        val upcoming = _state.value.let { now -> now.queue.drop(now.index + 1).take(8) }
        val pending = upcoming.filter { wantsSongVersion(it) && it.videoId !in songVersionTried }
        if (pending.isEmpty()) return false
        val nextIsPending = pending.first().videoId == upcoming.first().videoId
        pending.forEach { songVersionTried.add(it.videoId) }
        songVersionJob?.cancel()
        songVersionJob = scope.launch {
            for (video in pending) {
                val audio = withTimeoutOrNull(SONG_VERSION_WAIT_MS) {
                    withContext(Dispatchers.IO) { runCatching { YtMusicRepository.resolveAudio(video) }.getOrNull() }
                }
                if (audio != null && !audio.isVideo && audio.videoId != video.videoId) swapQueueSong(video.videoId, audio)
            }
            if (nextIsPending) prefetchNext()
        }
        return nextIsPending
    }

    /** Looks up the official video for the current track once Now Playing is open. */
    fun prepareVideoForCurrentTrack() {
        val song = _state.value.song ?: return
        if (videoPreparedFor == song.videoId) return
        videoJob?.cancel()
        videoPreparedFor = song.videoId
        _state.update {
            it.copy(videoAvailable = false, videoLoading = false, videoSong = null)
        }
        if (song.localUri != null ||
            song.videoId.startsWith("local:") ||
            song.videoId.startsWith("webdav:") ||
            song.videoId.startsWith("navidrome:")
        ) {
            return
        }
        // a track marked as a video goes through the lookup too: some are only the song's sound over its cover
        _state.update { it.copy(videoLoading = true) }
        videoJob = scope.launch {
            val lookup = withContext(Dispatchers.IO) {
                runCatching { YtMusicRepository.resolveVideo(song) }
            }
            val video = lookup.getOrNull()
            if (_state.value.song?.videoId != song.videoId) return@launch
            // a lookup that failed (as opposed to finding nothing) is asked again the next time the player opens
            if (video == null && lookup.isFailure) videoPreparedFor = null
            _state.update {
                it.copy(
                    videoAvailable = video != null,
                    videoLoading = false,
                    videoSong = video
                )
            }
        }
    }

    /**
     * Plays the current song from [providerId] and the songs after it too; null goes back to choosing by itself. The song
     * carries on from where it is, playing or paused as it was.
     */
    fun playFrom(providerId: String?) {
        val song = _state.value.song ?: return
        MusicSourcePick.pick(song.videoId, providerId)
        reloadCurrent(play = player?.playWhenReady != false)
    }

    /** Looks the current song's video up again, after the listener chose another. */
    fun refreshVideo() {
        videoPreparedFor = null
        prepareVideoForCurrentTrack()
    }

    /** The stream the player was given for [videoId]; null for a file on this device. */
    fun streamOf(videoId: String): ResolvedMusicStream? = playingStream?.takeIf { it.videoId == videoId }

    /** What the player is decoding right now. */
    val audioFormat: androidx.media3.common.Format? get() = player?.audioFormat

    /** Where the song is this instant, read from the player instead of the state's slower ticks. */
    fun livePositionMs(): Long {
        val p = player
        val state = _state.value
        // while another track loads, the player still holds the one before
        if (p == null || p.mediaItemCount == 0 || p.currentMediaItem?.mediaId != state.song?.videoId) return state.positionMs
        return p.currentPosition.coerceAtLeast(0L)
    }

    /** Where [videoId] should be this instant: the song's place, moved onto the video's timeline when it is another cut. */
    fun videoPositionNowMs(videoId: String): Long {
        val live = livePositionMs()
        val song = _state.value.song ?: return live
        if (song.videoId == videoId) return live
        return YtMusicRepository.versionTimeMap(song.videoId, videoId)?.map(live) ?: live
    }

    fun stop() {
        resolutionJob?.cancel()
        streamRetryJob?.cancel()
        prefetchJob?.cancel()
        videoJob?.cancel()
        fadeJob?.cancel()
        fadeOutStarted = false
        sleepTimerEndsAt = null
        player?.volume = 1f
        player?.stop()
        player?.clearMediaItems()
        MusicSongCache.stop()
        _state.value = State()
        persistQueue()
    }

    fun release() {
        persistQueue()
        resolutionJob?.cancel()
        streamRetryJob?.cancel()
        prefetchJob?.cancel()
        videoJob?.cancel()
        tickerJob?.cancel()
        fadeJob?.cancel()
        tickerJob = null
        sleepTimerEndsAt = null
        MusicEqualizer.release()
        runCatching { session?.release() }
        session = null
        runCatching { player?.release() }
        player = null
        trackSelector = null
        musicEqualizerRenderersFactory = null
        audioSessionId = C.AUDIO_SESSION_ID_UNSET
        _state.value = State()
    }

    // ---- playback ----

    private fun playCurrent() {
        val queuedSong = _state.value.queue.getOrNull(_state.value.index) ?: return
        if (queuedSong.isDisliked()) {
            purgeDislikedQueue()
            return
        }
        val p = player ?: return
        // A music video that has a song version plays as that song. A version looked up before is swapped in
        // at once; one not looked up yet is found first (a few seconds at most), then this runs again.
        val song = cachedSongVersion(queuedSong)
        if (song.videoId != queuedSong.videoId && song.isDisliked()) {
            purgeDislikedQueue()
            return
        }
        if (wantsSongVersion(song) && songVersionTried.add(song.videoId)) {
            lookUpSongVersionThenPlay(song, p)
            return
        }
        val paused = startPaused
        startPaused = false
        val reloading = reloadingCurrent
        reloadingCurrent = false
        resetListenTracking(song)
        MusicSongCache.songChanged(song.videoId)
        videoJob?.cancel()
        videoPreparedFor = null
        if (resumeVideoId != null && resumeVideoId != song.videoId) {
            resumeVideoId = null
            resumePositionMs = 0L
        }
        resolutionJob?.cancel()
        streamRetryJob?.cancel()
        prefetchJob?.cancel()
        // Stop the previous track straight away; otherwise it keeps playing while the new
        // stream is looked up, which reads as the wrong song being selected.
        runCatching { p.stop() }
        resolutionJob = scope.launch {
            _state.update {
                it.copy(
                    song = song,
                    isBuffering = true,
                    isPlaying = false,
                    playbackSource = sourceLabel(song),
                    positionMs = if (resumeVideoId == song.videoId) resumePositionMs else 0L,
                    durationMs = song.durationMillis(),
                    error = null,
                    videoAvailable = false,
                    videoLoading = false,
                    videoSong = null
                )
            }
            persistQueue()
            topUpQueue()
            // Local files skip YouTube lookup entirely.
            val localUri = song.localUri
            if (!localUri.isNullOrBlank()) {
                currentHeaders = MusicWebDav.headersFor(localUri)
                appContext?.let { MusicPlaybackService.start(it) }
                p.setMediaItem(song.toMediaItem(localUri))
                p.prepare()
                applyResumePosition(p, song)
                if (paused) p.playWhenReady = false else {
                    p.play()
                    if (reloading) p.volume = 1f else startFadeIn()
                    if (!reloading) notePlayed(song)
                }
                _state.update {
                    it.copy(isBuffering = false, playbackSource = sourceLabel(song))
                }
                prefetchNext()
                return@launch
            }
            // A completed download is a cache-backed copy, so this also works with no network.
            val downloaded = MusicDownloads.downloadedMediaItem(song)
            if (downloaded != null) {
                currentHeaders = emptyMap()
                appContext?.let { MusicPlaybackService.start(it) }
                p.setMediaItem(downloaded)
                p.prepare()
                applyResumePosition(p, song)
                if (paused) p.playWhenReady = false else {
                    p.play()
                    if (reloading) p.volume = 1f else startFadeIn()
                    if (!reloading) notePlayed(song)
                }
                _state.update {
                    it.copy(isBuffering = false, playbackSource = "Download")
                }
                prefetchNext()
                return@launch
            }
            val result = resolveTrackStream(song)
            result.fold(
                onSuccess = { stream ->
                    currentHeaders = stream.headers
                    appContext?.let { MusicPlaybackService.start(it) }
                    playingStream = stream
                    p.setMediaItem(song.toMediaItem(stream.url, stream.mimeType, stream.cacheKey ?: MusicCachedSongs.fileKey(song.videoId, stream.sourceName, stream.mimeType)))
                    p.prepare()
                    applyResumePosition(p, song)
                    if (paused) p.playWhenReady = false else {
                        p.play()
                        if (reloading) p.volume = 1f else startFadeIn()
                        if (!reloading) notePlayed(song)
                    }
                    _state.update {
                        it.copy(isBuffering = false, playbackSource = sourceLabel(song, stream))
                    }
                    prefetchNext()
                },
                onFailure = { error ->
                    val original = songVersionOrigin.remove(song.videoId)
                    if (original != null && original.videoId != song.videoId) {
                        // the song version gave no stream: play the music video it replaced instead
                        songVersionBlocked.add(original.videoId)
                        swapQueueSong(song.videoId, original)
                        startPaused = paused
                        reloadingCurrent = reloading
                        playCurrent()
                        return@fold
                    }
                    val elsewhere = if (MusicAddonRegistry.isAddonTrack(song.videoId)) sameSongElsewhere(song) else null
                    if (elsewhere != null && _state.value.queue.none { it.videoId == elsewhere.videoId }) {
                        // the addon lists it but cannot play it: the same song from where it can be had
                        MusicTrace.note("lookup", "addon track without a stream, playing ${elsewhere.videoId} instead")
                        swapQueueSong(song.videoId, elsewhere)
                        startPaused = paused
                        reloadingCurrent = reloading
                        playCurrent()
                        return@fold
                    }
                    if (paused || !skipFailedTrack()) _state.update {
                        it.copy(
                            isBuffering = false,
                            isPlaying = false,
                            error = error.message ?: "This track couldn't be played."
                        )
                    }
                }
            )
        }
    }

    /**
     * Resolves a YouTube row, optionally preferring a matching addon recording.
     *
     * The addon search runs beside the YouTube lookup and only gets a short window: if it has not
     * found a confident match by then, YouTube starts as usual. Setting is off by default.
     */
    /** The real source of the current stream, for the Now Playing tagline. */
    private fun sourceLabel(song: Song, stream: ResolvedMusicStream? = null): String {
        stream?.sourceName?.takeIf { it.isNotBlank() }?.let { return it }
        val id = song.videoId
        return when {
            id.startsWith("webdav:") -> "WebDAV"
            id.startsWith("navidrome:") -> "Navidrome"
            id.startsWith("local:") || song.localUri != null -> "This device"
            MusicAddonRegistry.isAddonTrack(id) -> MusicAddonRegistry.sourceName(id) ?: "Addon"
            else -> "YouTube"
        }
    }

    /** The song's stream; without a connection, or when none can be had, its copy in the cache if that is whole. */
    private suspend fun resolveTrackStream(song: Song): Result<ResolvedMusicStream> {
        if (!hasNetwork()) {
            withContext(Dispatchers.IO) { MusicCachedSongs.offlineStream(song.videoId) }?.let { return Result.success(it) }
        }
        MusicSourcePick.resolve(song)?.let { return Result.success(it) }
        val usual = resolveUsualStream(song)
        if (usual.isSuccess) return usual
        return withContext(Dispatchers.IO) { MusicCachedSongs.offlineStream(song.videoId) }?.let { Result.success(it) } ?: usual
    }

    /** The song's stream from where it lives, asked for more than once while that can help. */
    private suspend fun lookUpYouTube(song: Song): Result<ResolvedMusicStream> = try {
        Result.success(
            MusicStreamResolver.resolvePatiently(song.videoId) {
                !hasNetwork() || MusicCachedSongs.offlineStream(song.videoId) != null
            }
        )
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (failed: Exception) {
        Result.failure(failed)
    }

    private suspend fun resolveUsualStream(song: Song): Result<ResolvedMusicStream> =
        withContext(Dispatchers.IO) {
            if (!MusicSettings.preferAddonSources.value ||
                song.isVideo ||
                MusicAddonRegistry.isAddonTrack(song.videoId)
            ) {
                return@withContext lookUpYouTube(song)
            }
            // Keep both lookups on the player's scope: cancelling a slow addon search must not
            // make the playback coroutine wait for its blocking HTTP call to unwind.
            val youtube = scope.async(Dispatchers.IO) { lookUpYouTube(song) }
            val addon = scope.async(Dispatchers.IO) {
                runCatching { MusicAddonRegistry.substitute(song) }.getOrNull()
            }
            val substitute = withTimeoutOrNull(6_000L) { addon.await() }
            if (substitute != null) {
                youtube.cancel()
                Result.success(
                    ResolvedMusicStream(
                        videoId = song.videoId,
                        url = substitute.url,
                        mimeType = substitute.resolvedMimeType(),
                        sourceName = substitute.sourceName
                    )
                )
            } else {
                addon.cancel()
                youtube.await()
            }
        }

    private fun applyAudioQuality(quality: MusicAudioQuality) {
        val selector = trackSelector ?: return
        selector.setParameters(
            selector.buildUponParameters()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
                .setMaxAudioBitrate(quality.maxKbps * 1000)
                .build()
        )
    }

    /** Ramps the new track up when a fade transition is selected; otherwise leaves it at full. */
    private fun startFadeIn() {
        fadeJob?.cancel()
        fadeOutStarted = false
        val p = player ?: return
        val seconds = MusicSettings.fadeSeconds.value
        if (seconds <= 0) {
            p.volume = 1f
            return
        }
        p.volume = 0f
        fadeJob = scope.launch {
            val steps = seconds * 20
            for (step in 0..steps) {
                player?.volume = step / steps.toFloat()
                delay(50L)
            }
            player?.volume = 1f
        }
    }

    /** Starts the fade-out once the current track is inside the chosen transition window. */
    private fun maybeFadeOut() {
        val p = player ?: return
        val seconds = MusicSettings.fadeSeconds.value
        if (seconds <= 0 || !p.isPlaying) return
        val duration = p.duration
        if (duration <= 0L) return
        val remaining = duration - p.currentPosition
        val window = seconds * 1000L
        if (fadeOutStarted && remaining > window) {
            fadeOutStarted = false
            fadeJob?.cancel()
            p.volume = 1f
            return
        }
        if (!fadeOutStarted && remaining in 1..window) {
            fadeOutStarted = true
            fadeJob?.cancel()
            fadeJob = scope.launch {
                val steps = (remaining / 50L).toInt().coerceAtLeast(1)
                for (step in steps downTo 0) {
                    player?.volume = step / steps.toFloat()
                    delay(50L)
                }
            }
        }
    }

    /** Resolves the next track while this one is still playing, so skipping is immediate. */
    private var warmJob: Job? = null

    /** Gets [song]'s stream link (and its song version, for a music video) ready before it is played. */
    fun warm(song: Song) {
        if (song.localUri != null || song.videoId.isBlank() || MusicAddonRegistry.isAddonTrack(song.videoId)) return
        if (':' in song.videoId || MusicDownloads.downloadedMediaItem(song) != null) return
        // A song that is starting now has the lookup to itself.
        if (_state.value.isBuffering) return
        val wantsVersion = wantsSongVersion(song)
        warmJob?.cancel()
        warmJob = scope.launch(Dispatchers.IO) {
            val version = if (!wantsVersion) null else {
                YtMusicRepository.cachedAudioVersion(song.videoId)
                    ?: runCatching { YtMusicRepository.resolveAudio(song) }.getOrNull()
            }
            if (!isActive) return@launch
            val id = version?.takeIf { !it.isVideo }?.videoId ?: song.videoId
            if (MusicStreamResolver.cached(id) == null) runCatching { MusicStreamResolver.resolve(id) }
        }
    }

    /** Gets [videoId]'s links ready, after the next song's: the two lookups share one YouTube session. */
    suspend fun warmVideo(videoId: String) {
        prefetchJob?.join()
        val ready = withContext(Dispatchers.IO) { MusicStreamResolver.prepareVideo(videoId) }
        MusicTrace.note("video", "$videoId ready ahead=$ready")
    }

    /** Finds the next song's video and gets its links ready, so its picture is there when the song starts. */
    suspend fun warmNextVideo() {
        // the next song may still be swapped for its song version, and its video is kept under that one's id
        songVersionJob?.join()
        val now = _state.value
        if (now.repeatMode == RepeatMode.ONE) return
        val next = now.queue.getOrNull(now.index + 1)
            ?: (if (now.repeatMode == RepeatMode.ALL) now.queue.firstOrNull() else null)
            ?: return
        if (next.localUri != null || listOf("local:", "webdav:", "navidrome:").any { next.videoId.startsWith(it) }) return
        val video = withContext(Dispatchers.IO) {
            runCatching { YtMusicRepository.resolveVideo(next) }.getOrNull()
        } ?: return
        warmVideo(video.videoId)
    }

    private fun prefetchNext() {
        if (warmSongVersions()) return
        val current = _state.value
        if (current.repeatMode == RepeatMode.ONE) return
        val next: Song = current.queue.getOrNull(current.index + 1)
            ?: (if (current.repeatMode == RepeatMode.ALL) current.queue.firstOrNull() else null)
            ?: return
        if (next.localUri != null) return
        prefetchJob?.cancel()
        prefetchJob = scope.launch(Dispatchers.IO) {
            runCatching { MusicStreamResolver.resolve(next.videoId) }
                .onSuccess { MusicSongCache.prepareNext(next.videoId, MusicSettings.audioQuality.value.maxKbps) }
        }
    }

    private fun Song.toMediaItem(url: String, mimeType: String? = null, cacheKey: String? = null): MediaItem {
        val metadata = MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artist.withoutChannelHandles())
            .setAlbumTitle(albumName)
            .setArtworkUri(thumbnailUrl?.artworkAt(if (MusicLowMemoryGraphics) MusicLowArtPx else 720)?.let(Uri::parse))
            .setIsPlayable(true)
            .setIsBrowsable(false)
            .build()
        return MediaItem.Builder()
            .setMediaId(videoId)
            .setUri(url)
            .setMediaMetadata(metadata)
            .apply {
                mimeType?.let { setMimeType(it) }
                cacheKey?.let { setCustomCacheKey(it) }
            }
            .build()
    }

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_BUFFERING -> _state.update { it.copy(isBuffering = true) }
                Player.STATE_READY -> {
                    lastReadyAtMs = System.currentTimeMillis()
                    consecutiveFailures = failureCountAfter(consecutiveFailures, failed = false)
                    MusicEqualizer.apply()
                    val duration = player?.duration?.takeIf { it > 0L }
                        ?: _state.value.song?.durationMillis()
                        ?: 0L
                    _state.update {
                        it.copy(
                            isBuffering = false,
                            isPlaying = player?.isPlaying == true,
                            durationMs = duration
                        )
                    }
                }
                Player.STATE_ENDED -> if (!retryEndedEarly()) next(auto = true)
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.update { it.copy(isPlaying = isPlaying) }
        }

        override fun onPlayerError(error: PlaybackException) {
            if (MusicStreamRecovery.shouldRetry(_state.value.song, error)) {
                Log.i("MusicPlayer", "links refused for ${_state.value.song?.videoId}; looking it up again")
                reloadCurrent(play = player?.playWhenReady != false)
                return
            }
            val refused = MusicStreamRecovery.isRefusedLink(error)
            MusicTrace.note(
                "player",
                "error ${error.errorCodeName} refused=$refused on ${_state.value.song?.videoId} at ${(player?.currentPosition ?: 0L) / 1000}s"
            )
            if (!refused && retryDroppedStream(_state.value.song, error)) return
            if (player?.playWhenReady != false && skipFailedTrack()) return
            _state.update {
                it.copy(
                    isPlaying = false,
                    isBuffering = false,
                    error = if (refused) {
                        appContext?.withAppLocale()?.getString(R.string.music_error_limiting)
                            ?: "YouTube Music is temporarily limiting requests. Wait a few minutes, then try again."
                    } else {
                        appContext?.withAppLocale()?.getString(R.string.music_player_playback_failed, error.errorCodeName)
                            ?: "Playback failed: ${error.errorCodeName}"
                    }
                )
            }
        }
    }

    /**
     * The player reached the end of a stream that is well short of the song's length: the stream was cut off, not the
     * song. It is looked up once more and carries on from there; a second time counts as a real ending.
     */
    private fun retryEndedEarly(): Boolean {
        val p = player ?: return false
        val song = _state.value.song ?: return false
        if (song.localUri != null || song.videoId.isBlank() || MusicAddonRegistry.isAddonTrack(song.videoId)) return false
        val at = p.currentPosition
        if (!endedTooEarly(at, song.durationMillis())) {
            if (endedEarlyRetryId == song.videoId) endedEarlyRetryId = null
            return false
        }
        if (endedEarlyRetryId == song.videoId) return false
        endedEarlyRetryId = song.videoId
        Log.w("MusicPlayer", "stream for ${song.videoId} ended at ${at / 1000}s of ${song.durationMillis() / 1000}s; looking it up again")
        MusicTrace.note("player", "ended early ${song.videoId} at ${at / 1000}s")
        reloadCurrent(play = true)
        return true
    }

    /**
     * A stream that dropped or stalled (network loss, timeout, a server hiccup) is tried again in place instead of
     * stopping the music: first as it is, then with fresh links. Refused links are handled by [MusicStreamRecovery].
     */
    private fun retryDroppedStream(song: Song?, error: PlaybackException): Boolean {
        if (song == null || song.localUri != null || song.videoId.isBlank()) return false
        if (!isTransientPlaybackError(error.errorCode)) return false
        val now = System.currentTimeMillis()
        if (streamRetryVideoId != song.videoId || streamRetryBudgetResets(lastReadyAtMs, now)) {
            streamRetryVideoId = song.videoId
            streamRetryCount = 0
        }
        if (streamRetryCount >= MaxStreamRetries) return false
        val attempt = ++streamRetryCount
        val wasPlaying = player?.playWhenReady != false
        Log.i("MusicPlayer", "stream for ${song.videoId} dropped (${error.errorCodeName}); try $attempt of $MaxStreamRetries")
        _state.update { it.copy(isBuffering = true, error = null) }
        streamRetryJob?.cancel()
        streamRetryJob = scope.launch {
            delay(streamRetryDelayMs(attempt))
            // no network: wait for it (up to two minutes) without using up a try
            var waited = 0L
            while (!hasNetwork() && waited < 120_000L) {
                delay(2_000L)
                waited += 2_000L
            }
            if (_state.value.song?.videoId != song.videoId) return@launch
            if (streamRetryLooksUpAgain(attempt)) reloadCurrent(play = wasPlaying) else player?.prepare()
        }
        return true
    }

    /** Moves past a song that will not play, unless too many in a row have failed. */
    private fun skipFailedTrack(): Boolean {
        consecutiveFailures = failureCountAfter(consecutiveFailures, failed = true)
        val current = _state.value
        if (!shouldSkipFailedTrack(
                enabled = MusicSettings.skipFailedSongs.value,
                failuresInARow = consecutiveFailures,
                queueSize = current.queue.size,
                index = current.index,
                repeatMode = current.repeatMode
            )
        ) return false
        val nextIndex = if (current.index < current.queue.lastIndex) current.index + 1 else 0
        _state.update { it.copy(index = nextIndex, isBuffering = false, error = null) }
        playCurrent()
        return true
    }

    private fun hasNetwork(): Boolean {
        val manager = appContext?.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
            ?: return true
        val capabilities = manager.getNetworkCapabilities(manager.activeNetwork ?: return false) ?: return false
        return capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /**
     * Looks the current track up again with fresh links and carries on from where it stopped:
     * after YouTube refused its links, or when Play is pressed on a track an error stopped.
     */
    private fun reloadCurrent(play: Boolean) {
        val p = player ?: return
        val song = _state.value.queue.getOrNull(_state.value.index) ?: return
        val at = p.currentPosition.takeIf { it > 0L } ?: _state.value.positionMs
        MusicStreamResolver.forget(song.videoId)
        MusicSourceProbe.forget(song.videoId)
        resumeVideoId = song.videoId
        resumePositionMs = at.coerceAtLeast(0L)
        startPaused = !play
        reloadingCurrent = true
        playCurrent()
    }

    /** A track is loaded but an error stopped it (play() alone does nothing then). */
    private fun stoppedByError(): Boolean {
        val p = player ?: return false
        return p.playbackState == Player.STATE_IDLE && p.mediaItemCount > 0
    }

    /** Saves the current queue and playhead without waiting for the next tick. */
    fun persistNow() {
        persistQueue()
    }

    /** Whose queue is loaded (see [MusicAccountData]); null while one account's queue makes way for another's. */
    private var queueSlot: String? = null

    private fun persistQueue() {
        val app = appContext ?: return
        val slot = queueSlot ?: return
        runCatching { MusicQueueStore.save(app, _state.value, slot) }
    }

    /**
     * Another YouTube account is in use: the music stops, its queue is kept for the account it belongs to, and the new
     * account's own queue comes back paused.
     */
    internal fun followAccount() {
        scope.launch {
            val app = appContext ?: return@launch
            if (player == null || queueSlot == MusicAccountData.slot.value) return@launch
            persistQueue()
            queueSlot = null
            topUpJob?.cancel()
            autoplayIds.clear()
            // the song did not end by choice, so it is not judged as skipped
            resetListenTracking(null)
            stop()
            originalQueue = emptyList()
            resumeVideoId = null
            resumePositionMs = 0L
            restoreQueue(app)
        }
    }

    /** True while the loaded queue belongs to the account in use, so what is heard counts for that account. */
    private fun queueIsCurrent(): Boolean = queueSlot == MusicAccountData.slot.value

    private fun notePlayed(song: Song) {
        if (queueIsCurrent()) MusicLibrary.recordPlayed(song)
    }

    /**
     * Restores only the queue and playhead, never playback. The first press of Play starts the
     * saved track at the saved position; opening the app does not make noise on its own.
     */
    private fun restoreQueue(app: Context) {
        MusicAccountData.init(app)
        val slot = MusicAccountData.slot.value
        queueSlot = slot
        if (_state.value.queue.isNotEmpty()) return
        val restored = MusicQueueStore.restore(app, slot) ?: return
        if (restored.songs.isEmpty()) return
        val originalIndex = restored.index.coerceIn(0, restored.songs.lastIndex)
        val keptWithIndex = restored.songs.mapIndexedNotNull { i, s ->
            if (s.isDisliked()) null else i to s
        }
        if (keptWithIndex.isEmpty()) return
        // Keep the saved track, or move to the next one when it has since been disliked.
        val picked = keptWithIndex.firstOrNull { it.first >= originalIndex } ?: keptWithIndex.first()
        val songs = keptWithIndex.map { it.second }
        val index = songs.indexOfFirst { it.videoId == picked.second.videoId }.coerceAtLeast(0)
        val song = songs[index]
        val duration = song.durationMillis().takeIf { it > 0L } ?: restored.durationMs
        val savedPosition = restored.positionMs.coerceAtLeast(0L)
        // Treat a track that was effectively finished as starting from the top.
        val resumeAt = if (duration > 0L && savedPosition >= duration - 3_000L) 0L else savedPosition
        _state.value = State(
            song = song,
            queue = songs,
            index = index,
            positionMs = resumeAt,
            durationMs = duration,
            repeatMode = restored.repeatMode,
            shuffle = restored.shuffle
        )
        originalQueue = songs
        resumeVideoId = song.videoId
        resumePositionMs = resumeAt
    }

    private fun applyResumePosition(p: ExoPlayer, song: Song) {
        val id = resumeVideoId ?: return
        if (id != song.videoId) return
        val position = resumePositionMs
        resumeVideoId = null
        resumePositionMs = 0L
        if (position > 0L) runCatching { p.seekTo(position) }
    }

    /**
     * Hardware and Bluetooth Next/Previous become player commands. The player holds one item
     * at a time, so the default commands have nothing to move through; route them to our queue.
     */
    private val mediaSessionCallback = object : MediaSession.Callback {
        override fun onPlayerCommandRequest(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            @Player.Command command: Int
        ): Int = when (command) {
            Player.COMMAND_SEEK_TO_NEXT,
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> {
                next()
                SessionResult.RESULT_SUCCESS
            }
            Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> {
                previous()
                SessionResult.RESULT_SUCCESS
            }
            // Play from the system's media controls after an error: look the track up again
            // instead of replaying the refused links (not RESULT_SUCCESS, so the default is skipped).
            Player.COMMAND_PLAY_PAUSE -> if (stoppedByError()) {
                toggle()
                SessionResult.RESULT_INFO_SKIPPED
            } else {
                super.onPlayerCommandRequest(session, controller, command)
            }
            else -> super.onPlayerCommandRequest(session, controller, command)
        }

        override fun onMediaButtonEvent(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            intent: Intent
        ): Boolean {
            val event = intent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT)
            return when (event?.keyCode) {
                KeyEvent.KEYCODE_MEDIA_NEXT -> {
                    if (event.action == KeyEvent.ACTION_DOWN) next()
                    true
                }
                KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                    if (event.action == KeyEvent.ACTION_DOWN) previous()
                    true
                }
                // The remote's play/pause key after an error: same as Play on screen.
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                KeyEvent.KEYCODE_MEDIA_PLAY,
                KeyEvent.KEYCODE_HEADSETHOOK -> if (stoppedByError()) {
                    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) toggle()
                    true
                } else {
                    super.onMediaButtonEvent(session, controller, intent)
                }
                else -> super.onMediaButtonEvent(session, controller, intent)
            }
        }
    }

    /** Starts counting anew for [incoming]. The song it replaces is judged first: heard only briefly, it was skipped. */
    private fun resetListenTracking(incoming: Song?) {
        val left = listenSong
        // the same song loading again, or a video giving way to its song version, is not a skip
        if (queueIsCurrent() && left != null && incoming != null && listenVideoId == left.videoId &&
            left.videoId != incoming.videoId && !left.isSameTrackAs(incoming)
        ) {
            MusicTasteSignals.onTrackLeft(left, listenPlayedMs, left.durationMillis())
        }
        listenSong = null
        listenVideoId = null
        listenPlayedMs = 0L
        listenRecorded = false
        lastListenTickMs = 0L
    }

    /** Counts only time the track is actually playing, not pauses or buffering. */
    private fun trackListening() {
        val p = player ?: return
        val song = _state.value.song ?: return
        if (!p.isPlaying || !queueIsCurrent()) {
            lastListenTickMs = 0L
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (listenVideoId != song.videoId) {
            listenSong = song
            listenVideoId = song.videoId
            listenPlayedMs = 0L
            listenRecorded = false
            lastListenTickMs = now
            return
        }
        if (lastListenTickMs > 0L) {
            val heard = (now - lastListenTickMs).coerceIn(0L, 2_000L)
            listenPlayedMs += heard
            MusicListeningStore.recordListenedTime(heard, song.videoId)
        }
        lastListenTickMs = now
        if (listenRecorded) return
        val duration = p.duration.takeIf { it > 0L } ?: song.durationMillis()
        val threshold = if (duration > 0L) minOf(30_000L, duration / 2) else 30_000L
        if (listenPlayedMs >= threshold) {
            listenRecorded = true
            MusicListeningStore.record(song)
        }
    }

    private fun ensureTicker() {
        if (tickerJob?.isActive == true) return
        tickerJob = scope.launch {
            var lastPersistMs = 0L
            while (isActive) {
                val p = player
                if (p != null && p.isPlaying) {
                    _state.update {
                        it.copy(
                            positionMs = p.currentPosition.coerceAtLeast(0L),
                            durationMs = p.duration.takeIf { duration -> duration > 0L }
                                ?: it.durationMs
                        )
                    }
                    trackListening()
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastPersistMs >= 5_000L) {
                        lastPersistMs = now
                        persistQueue()
                    }
                    maybeFadeOut()
                }
                val end = sleepTimerEndsAt
                if (end != null) {
                    val remaining = (end - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
                    if (remaining == 0L) {
                        sleepTimerEndsAt = null
                        p?.pause()
                        p?.volume = 1f
                        _state.update {
                            it.copy(
                                isPlaying = false,
                                sleepTimerMinutes = null,
                                sleepTimerRemainingMs = null
                            )
                        }
                        persistQueue()
                    } else {
                        // Fade the last 30 seconds out instead of stopping abruptly.
                        if (remaining <= SLEEP_FADE_MS && p != null && p.isPlaying) {
                            p.volume = (remaining / SLEEP_FADE_MS.toFloat()).coerceIn(0f, 1f)
                        }
                        _state.update { it.copy(sleepTimerRemainingMs = remaining) }
                    }
                }
                delay(if (fastProgress) 200L else 500L)
            }
        }
    }
}
