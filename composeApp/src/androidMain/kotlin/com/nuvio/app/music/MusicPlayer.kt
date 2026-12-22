package com.nuvio.app.music

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionResult
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.music.engine.data.model.artworkAt
import com.nuvio.app.music.engine.data.model.durationMillis
import com.nuvio.app.music.engine.data.YtMusicRepository
import com.nuvio.app.features.player.PlaybackSpeedRange
import com.nuvio.app.features.player.PlayerPlaybackNetworking
import com.nuvio.app.music.audio.MusicAudioRenderersFactory
import com.nuvio.app.music.audio.MusicBitPerfectUsb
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

@UnstableApi
actual object MusicPlayer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(MusicPlaybackState())
    actual val state: StateFlow<MusicPlaybackState> = _state.asStateFlow()

    private val appContext: Context? get() = MusicPrefs.applicationContext()
    private var player: ExoPlayer? = null
    private var session: MediaSession? = null
    private var trackSelector: DefaultTrackSelector? = null
    private var audioSessionId: Int = C.AUDIO_SESSION_ID_UNSET
    /** Third-party/local renditions keep their source quality; the YouTube cap is not applied. */
    private var activeSourceBypassesQualityCeiling = false
    private var resolutionJob: Job? = null
    private var prefetchJob: Job? = null
    private var videoJob: Job? = null
    private var tickerJob: Job? = null
    private var fadeJob: Job? = null
    private var fadeOutStarted = false
    @Volatile private var fastProgress = false
    private var sleepTimerEndsAt: Long? = null
    /** The queue before shuffle; used to restore the original order. */
    private var originalQueue: List<Song> = emptyList()
    private var resolvedVideoSong: Song? = null
    private var videoPreparedFor: String? = null

    /** Playhead to restore when the persisted queue is started again. */
    private var resumeVideoId: String? = null
    private var resumePositionMs: Long = 0L
    /** The next [playCurrent] loads the track without starting it (a reload after an error, paused). */
    private var startPaused = false
    /** The next [playCurrent] reloads the same track mid-way: no fade-in, not counted as played again. */
    private var reloadingCurrent = false
    private var listenVideoId: String? = null
    private var listenPlayedMs: Long = 0L
    private var listenRecorded = false
    private var lastListenTickMs: Long = 0L

    /** Headers for the track currently being resolved, read when each data source is opened. */
    @Volatile
    private var currentHeaders: Map<String, String> = emptyMap()

    val mediaSession: MediaSession? get() = session
    actual val isPlayingNow: Boolean get() = player?.isPlaying == true

    /** Lyrics and the seek bar run at 5 Hz while the player screen is open. */
    actual fun setFastProgress(enabled: Boolean) {
        fastProgress = enabled
    }

    /** Refreshes the selected stream format shown by the Signal path sheet. */
    actual fun refreshSignalPath() {
        player?.currentTracks?.let(::updateSignalPath)
    }

    /** Safe to call from the service and from the screens; only builds the player once. */
    @Synchronized
    actual fun init() {
        if (player != null) return
        val app = MusicPrefs.applicationContext() ?: return
        MusicLibrary.init()
        MusicListeningStore.init()
        MusicStreamResolver.init(app)
        MusicSettings.init()
        MusicBitPerfectUsb.init(app)
        MusicDownloads.init()
        MusicWebDav.init()
        MusicScrobbler.init()
        MusicAddonRegistry.init()
        MusicNavidrome.init()
        MusicNavidromeSync.init()
        restoreQueue()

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
                return dataSource
            }
        }

        val exoPlayer = ExoPlayer.Builder(app)
            .setRenderersFactory(MusicAudioRenderersFactory(app, MusicBitPerfectUsb.audioOutput()))
            .setTrackSelector(selector)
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
        // The audio player holds one item at a time, so ExoPlayer reports Next/Previous as
        // unavailable. The queue lives in MusicPlayer; advertise those commands to the system
        // media controls so their next/previous buttons appear (the callback below handles them).
        val sessionPlayer = object : ForwardingPlayer(exoPlayer) {
            override fun getAvailableCommands(): Player.Commands =
                super.getAvailableCommands().buildUpon()
                    .addAll(
                        Player.COMMAND_SEEK_TO_NEXT,
                        Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                        Player.COMMAND_SEEK_TO_PREVIOUS,
                        Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                    )
                    .build()

            // The queue is ours, not the single-item ExoPlayer playlist, so the system media
            // controls need these two answers from the same source.
            override fun hasNextMediaItem(): Boolean = _state.value.queue.isNotEmpty()

            override fun hasPreviousMediaItem(): Boolean = _state.value.queue.isNotEmpty()
        }
        session = MediaSession.Builder(app, sessionPlayer)
            .setCallback(mediaSessionCallback)
            .build()
        MusicEqualizer.attach(audioSessionId)
        MusicEqualizer.apply(MusicSettings.equalizerPreset.value)
        ensureTicker()
    }

    /** Plays [songs] from [startIndex]. The list becomes the up-next queue. */
    actual fun playQueue(songs: List<Song>, startIndex: Int) {
        if (player == null) appContext?.let { init() }
        MusicSettings.init()
        val withIds = songs.filter { it.videoId.isNotBlank() }
        val notDisliked = withIds.filterNot { it.isDisliked() }
        val playable = filterExplicit(notDisliked)
        if (playable.isEmpty()) {
            // Filtering is the difference between a list and an empty one: say so rather than
            // leave a Play button that appears to do nothing.
            _state.update {
                it.copy(
                    error = when {
                        withIds.isEmpty() -> it.error
                        notDisliked.isNotEmpty() ->
                            "Nothing to play: every song here is marked explicit."
                        else -> "Nothing to play: every song here is disliked."
                    }
                )
            }
            return
        }
        // The caller asked for songs[s] by position; after filtering the same track is somewhere
        // else in the list, so find it again rather than starting on the wrong one.
        val startSong = songs.getOrNull(startIndex)
        resumeVideoId = null
        resumePositionMs = 0L
        originalQueue = playable
        val pickedAt = startSong?.let { s -> playable.indexOfFirst { it.videoId == s.videoId } } ?: -1
        val safeStart = if (pickedAt >= 0) pickedAt
            else if (startSong?.let { it.isDisliked() || it.isHiddenAsExplicit() } == true) 0
            else startIndex.coerceIn(0, playable.lastIndex)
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
        playCurrent()
    }

    /**
     * Drops explicitly-labelled songs when the listener asked to keep them out.
     *
     * Only a song marked explicit is dropped. [Song.isExplicit] is null when the catalogue did not
     * say, and those songs stay: dropping every unknown song emptied the queue, as TV never does.
     */
    internal fun filterExplicit(songs: List<Song>): List<Song> =
        keepForExplicitFilter(songs, MusicSettings.filterExplicit.value)

    private fun Song.isHiddenAsExplicit(): Boolean =
        MusicSettings.filterExplicit.value && isExplicit == true

    private fun filterQueueSongs(songs: List<Song>): List<Song> =
        filterExplicit(songs.filterNot { it.isDisliked() })

    /**
     * Thumbs the song up or down. Down also clears every other copy still to come in the queue,
     * and moves off the song now if it is the one playing: a disliked song must not play again.
     */
    actual fun toggleDislike(song: Song): Boolean {
        MusicSettings.init()
        if (player == null) appContext?.let { init() }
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
        if (current.queue.isEmpty()) return
        val playing = current.queue.getOrNull(current.index)
        val playingIsDisliked = playing?.isDisliked() == true
        val kept = current.queue.filterNot { it.isDisliked() }
        originalQueue = originalQueue.filterNot { it.isDisliked() }
        if (kept.isEmpty()) {
            stopAfterDislike()
            return
        }
        if (!playingIsDisliked) {
            val newIndex = if (playing == null) 0 else kept.indexOfFirst { it === playing }.coerceAtLeast(0)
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
        prefetchJob?.cancel()
        videoJob?.cancel()
        fadeJob?.cancel()
        fadeOutStarted = false
        player?.volume = 1f
        player?.stop()
        player?.clearMediaItems()
        val current = _state.value
        _state.value = MusicPlaybackState(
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
     * Drops disliked upcoming entries without disturbing the current track. Returns the cleaned
     * state, or null when the current track itself was disliked and had to be moved off.
     */
    private fun pruneDislikedQueue(): MusicPlaybackState? {
        val current = _state.value
        val playing = current.queue.getOrNull(current.index)
        if (playing?.isDisliked() == true) {
            purgeDislikedQueue()
            return null
        }
        val kept = current.queue.filterNot { it.isDisliked() }
        originalQueue = originalQueue.filterNot { it.isDisliked() }
        if (kept.size == current.queue.size) return current
        val newIndex = if (playing == null) 0 else kept.indexOfFirst { it === playing }.coerceAtLeast(0)
        _state.update { it.copy(queue = kept, index = newIndex) }
        persistQueue()
        return _state.value
    }

    actual fun toggle() {
        if (player == null) appContext?.let { init() }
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
    actual fun pause() {
        resolutionJob?.cancel()
        prefetchJob?.cancel()
        fadeJob?.cancel()
        fadeOutStarted = false
        player?.volume = 1f
        player?.pause()
        _state.update { it.copy(isBuffering = false, isPlaying = false) }
        persistQueue()
    }

    actual fun next(auto: Boolean) {
        val current = pruneDislikedQueue() ?: return
        if (current.queue.isEmpty()) return
        // Repeat-one only applies when the track ends on its own; pressing Next still moves on.
        if (auto && current.repeatMode == RepeatMode.ONE) {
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
                    startRadio(seed)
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

    actual fun previous() {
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
     * Jumps to a track already in the queue, optionally starting at [startPositionMs].
     * Used when a music video hands playback back to the audio player at the same moment.
     */
    actual fun jumpTo(index: Int, startPositionMs: Long) {
        val current = _state.value
        if (index !in current.queue.indices) return
        val song = current.queue[index]
        if (song.isDisliked()) return
        resumeVideoId = song.videoId
        resumePositionMs = startPositionMs.coerceAtLeast(0L)
        _state.update { it.copy(index = index) }
        playCurrent()
    }

    /**
     * Makes [index] the current track without starting audio. Used when a music video takes over
     * the screen: the video brings its own sound, and returning to Now Playing should show this
     * track paused rather than briefly starting the audio stream behind the video.
     */
    actual fun selectPaused(index: Int) {
        val current = _state.value
        if (index !in current.queue.indices) return
        val song = current.queue[index]
        if (song.isDisliked()) return
        resolutionJob?.cancel()
        prefetchJob?.cancel()
        videoJob?.cancel()
        runCatching { player?.stop() }
        _state.update {
            it.copy(
                index = index,
                song = song,
                isBuffering = false,
                isPlaying = false,
                positionMs = 0L,
                durationMs = song.durationMillis(),
                error = null,
                videoAvailable = false,
                videoLoading = false,
                videoSong = null
            )
        }
        persistQueue()
    }

    /**
     * Appends a song to the shared queue, starting playback when nothing is queued yet.
     * Used by Party Mode, where additions arrive from phones rather than the TV screen.
     */
    actual fun enqueue(song: Song): QueueAddResult {
        if (song.videoId.isBlank()) return QueueAddResult.INVALID
        if (player == null) appContext?.let { init() }
        MusicSettings.init()
        if (song.isDisliked()) return QueueAddResult.INVALID
        val current = _state.value
        if (current.queue.any { it.videoId == song.videoId }) {
            return QueueAddResult.ALREADY_QUEUED
        }
        if (current.queue.isEmpty() || current.index !in current.queue.indices) {
            playQueue(listOf(song), 0)
            return QueueAddResult.STARTED
        }
        val queue = current.queue + song
        _state.update { it.copy(queue = queue) }
        originalQueue = if (originalQueue.isEmpty()) queue else originalQueue + song
        persistQueue()
        return QueueAddResult.ADDED
    }

    /** Removes an upcoming track; the playing track cannot be removed this way. */
    actual fun removeUpcoming(videoId: String): Boolean {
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

    /** Drops everything after the current track, keeping playback untouched. */
    actual fun clearUpcoming() {
        val current = _state.value
        val song = current.queue.getOrNull(current.index) ?: return
        _state.update { it.copy(queue = listOf(song), index = 0) }
        originalQueue = listOf(song)
        persistQueue()
    }

    actual fun seekTo(positionMs: Long) {
        player?.seekTo(positionMs.coerceAtLeast(0L))
        _state.update { it.copy(positionMs = positionMs.coerceAtLeast(0L)) }
        persistQueue()
    }

    actual fun setRepeatMode(mode: RepeatMode) {
        _state.update { it.copy(repeatMode = mode) }
        persistQueue()
    }

    /** Off -> all -> one -> off, for the single remote button. */
    actual fun cycleRepeat() {
        val next = when (_state.value.repeatMode) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        _state.update { it.copy(repeatMode = next) }
        persistQueue()
    }

    /**
     * Shuffles the rest of the queue while keeping the current track. Turning it off restores
     * the order the queue was started in.
     */
    actual fun setShuffle(enabled: Boolean) {
        val current = _state.value
        val song = current.song
        if (song == null) {
            _state.update { it.copy(shuffle = enabled) }
            return
        }
        if (enabled == current.shuffle) return
        if (enabled) {
            val source = filterQueueSongs(originalQueue.ifEmpty { current.queue })
            val rest = source.filterNot { it.videoId == song.videoId }.shuffled()
            _state.update {
                it.copy(shuffle = true, queue = listOf(song) + rest, index = 0)
            }
        } else {
            val restored = filterQueueSongs(originalQueue.ifEmpty { current.queue })
            if (restored.isEmpty()) {
                stopAfterDislike()
                return
            }
            val at = restored.indexOfFirst { it.videoId == song.videoId }.takeIf { it >= 0 } ?: 0
            _state.update {
                it.copy(shuffle = false, queue = restored, index = at)
            }
        }
        prefetchNext()
        persistQueue()
    }

    actual fun setAudioQuality(quality: MusicAudioQuality) {
        MusicSettings.setAudioQuality(quality)
        applyAudioQuality(quality)
    }

    actual fun setBitPerfectUsbEnabled(enabled: Boolean) {
        if (!enabled) {
            MusicSettings.setBitPerfectUsb(false)
            MusicBitPerfectUsb.setEnabled(false)
            if (_state.value.song != null) playCurrent()
            return
        }
        MusicBitPerfectUsb.setEnabled(true) { granted, _ ->
            MusicSettings.setBitPerfectUsb(granted)
            if (granted && _state.value.song != null) playCurrent()
        }
    }

    actual fun setAutoplay(enabled: Boolean) {
        MusicSettings.setAutoplay(enabled)
    }

    actual fun setSkipSilence(enabled: Boolean) {
        MusicSettings.setSkipSilence(enabled)
        player?.setSkipSilenceEnabled(enabled)
        if (MusicSettings.bitPerfectUsb.value && _state.value.song != null) playCurrent()
    }

    actual fun setPlaybackSpeed(speed: Float) {
        val safe = PlaybackSpeedRange.Music.clamp(speed)
        MusicSettings.setPlaybackSpeed(safe)
        player?.playbackParameters = PlaybackParameters(safe)
    }

    actual fun setFadeSeconds(seconds: Int) {
        MusicSettings.setFadeSeconds(seconds)
        fadeJob?.cancel()
        fadeOutStarted = false
        player?.volume = 1f
    }

    actual fun setEqualizerPreset(preset: MusicEqualizerPreset) {
        MusicSettings.setEqualizerPreset(preset)
        MusicEqualizer.apply(preset)
        if (MusicSettings.bitPerfectUsb.value && _state.value.song != null) playCurrent()
    }

    /** [minutes] null or zero clears the timer; otherwise playback pauses when it expires. */
    actual fun setSleepTimer(minutes: Int?) {
        if (minutes == null || minutes <= 0) {
            sleepTimerEndsAt = null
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

    actual fun startRadio(seed: Song) {
        if (seed.videoId.isBlank() || MusicAddonRegistry.isAddonTrack(seed.videoId)) return
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                YtMusicRepository.radio(seed.videoId)
            }
            result.fold(
                onSuccess = { songs ->
                    // Songs given a thumbs-down stay out of radio and autoplay; the seed always stays first.
                    val wanted = songs.filterIndexed { i, s -> i == 0 || !s.isDisliked() }
                    if (wanted.isEmpty()) {
                        _state.update { it.copy(error = "No radio tracks were found.") }
                    } else {
                        playQueue(wanted, 0)
                    }
                },
                onFailure = { error ->
                    _state.update {
                        it.copy(error = error.message ?: "Couldn't start the radio.")
                    }
                }
            )
        }
    }

    /** Looks up the official video for the current track once Now Playing is open. */
    actual fun prepareVideoForCurrentTrack() {
        val song = _state.value.song ?: return
        if (videoPreparedFor == song.videoId) return
        videoJob?.cancel()
        videoPreparedFor = song.videoId
        resolvedVideoSong = null
        _state.update {
            it.copy(videoAvailable = false, videoLoading = false, videoSong = null)
        }
        if (song.localUri != null ||
            song.videoId.startsWith("local:") ||
            song.videoId.startsWith("webdav:") ||
            song.videoId.startsWith("navidrome:") ||
            MusicAddonRegistry.isAddonTrack(song.videoId)
        ) {
            return
        }
        if (song.isVideo) {
            resolvedVideoSong = song
            _state.update { it.copy(videoAvailable = true, videoSong = song) }
            return
        }
        _state.update { it.copy(videoLoading = true) }
        videoJob = scope.launch {
            val video = withContext(Dispatchers.IO) {
                runCatching { YtMusicRepository.resolveVideo(song) }.getOrNull()
            }
            if (_state.value.song?.videoId != song.videoId) return@launch
            resolvedVideoSong = video
            _state.update {
                it.copy(
                    videoAvailable = video != null,
                    videoLoading = false,
                    videoSong = video
                )
            }
        }
    }

    /** Where to start the video so it lands on the moment the song is at. */
    actual fun videoStartPositionMs(): Long {
        val current = _state.value
        val song = current.song ?: return 0L
        val video = resolvedVideoSong ?: return current.positionMs
        val map = YtMusicRepository.versionTimeMap(song.videoId, video.videoId)
        return map?.map(current.positionMs) ?: current.positionMs
    }

    /** Maps a music video's playhead back onto the song's audio stream. */
    actual fun audioPositionForVideo(videoId: String, videoPositionMs: Long): Long {
        val audio = _state.value.song ?: return videoPositionMs.coerceAtLeast(0L)
        val map = YtMusicRepository.versionTimeMap(videoId, audio.videoId)
            ?: return videoPositionMs.coerceAtLeast(0L)
        return map.map(videoPositionMs.coerceAtLeast(0L))
    }

    actual fun stop() {
        resolutionJob?.cancel()
        prefetchJob?.cancel()
        videoJob?.cancel()
        fadeJob?.cancel()
        fadeOutStarted = false
        sleepTimerEndsAt = null
        player?.volume = 1f
        player?.stop()
        player?.clearMediaItems()
        _state.value = MusicPlaybackState()
        persistQueue()
    }

    actual fun release() {
        persistQueue()
        resolutionJob?.cancel()
        prefetchJob?.cancel()
        videoJob?.cancel()
        tickerJob?.cancel()
        fadeJob?.cancel()
        tickerJob = null
        sleepTimerEndsAt = null
        MusicEqualizer.release()
        MusicBitPerfectUsb.release()
        runCatching { session?.release() }
        session = null
        runCatching { player?.release() }
        player = null
        trackSelector = null
        audioSessionId = C.AUDIO_SESSION_ID_UNSET
        _state.value = MusicPlaybackState()
    }

    // ---- playback ----

    private fun playCurrent() {
        val song = _state.value.queue.getOrNull(_state.value.index) ?: return
        if (song.isDisliked()) {
            purgeDislikedQueue()
            return
        }
        val p = player ?: return
        val paused = startPaused
        startPaused = false
        val reloading = reloadingCurrent
        reloadingCurrent = false
        activeSourceBypassesQualityCeiling = false
        MusicBitPerfectUsb.setSourceLossless(false)
        applyAudioQuality(MusicSettings.audioQuality.value)
        resetListenTracking()
        videoJob?.cancel()
        resolvedVideoSong = null
        videoPreparedFor = null
        if (resumeVideoId != null && resumeVideoId != song.videoId) {
            resumeVideoId = null
            resumePositionMs = 0L
        }
        resolutionJob?.cancel()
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
                    audioCodec = null,
                    audioSampleRateHz = null,
                    audioChannelCount = null,
                    audioBitrate = null,
                    positionMs = if (resumeVideoId == song.videoId) resumePositionMs else 0L,
                    durationMs = song.durationMillis(),
                    error = null,
                    videoAvailable = false,
                    videoLoading = false,
                    videoSong = null
                )
            }
            persistQueue()
            // Local files skip YouTube lookup entirely.
            val localUri = song.localUri
            if (!localUri.isNullOrBlank()) {
                activeSourceBypassesQualityCeiling = true
                MusicBitPerfectUsb.setSourceLossless(isLosslessLocalTrack(song))
                applyAudioQuality(MusicSettings.audioQuality.value)
                currentHeaders = MusicWebDav.headersFor(localUri)
                appContext?.let { MusicPlaybackService.start(it) }
                p.setMediaItem(song.toMediaItem(localUri))
                p.prepare()
                applyResumePosition(p, song)
                if (paused) p.playWhenReady = false else {
                    p.play()
                    if (reloading) p.volume = 1f else startFadeIn()
                    if (!reloading) MusicLibrary.recordPlayed(song)
                }
                _state.update { it.copy(isBuffering = false, playbackSource = sourceLabel(song)) }
                prefetchNext()
                return@launch
            }
            // A completed download is a cache-backed copy, so this also works with no network.
            val downloaded = MusicDownloads.downloadedMediaItem(song)
            if (downloaded != null) {
                activeSourceBypassesQualityCeiling = true
                MusicBitPerfectUsb.setSourceLossless(isLosslessLocalTrack(song))
                applyAudioQuality(MusicSettings.audioQuality.value)
                currentHeaders = emptyMap()
                appContext?.let { MusicPlaybackService.start(it) }
                p.setMediaItem(downloaded)
                p.prepare()
                applyResumePosition(p, song)
                if (paused) p.playWhenReady = false else {
                    p.play()
                    if (reloading) p.volume = 1f else startFadeIn()
                    if (!reloading) MusicLibrary.recordPlayed(song)
                }
                _state.update { it.copy(isBuffering = false, playbackSource = sourceLabel(song)) }
                prefetchNext()
                return@launch
            }
            val result = resolveTrackStream(song)
            result.fold(
                onSuccess = { stream ->
                    MusicBitPerfectUsb.setSourceLossless(stream.isLosslessAudio())
                    activeSourceBypassesQualityCeiling = stream.sourceName != null ||
                        MusicAddonRegistry.isAddonTrack(song.videoId) || stream.isLosslessAudio()
                    applyAudioQuality(MusicSettings.audioQuality.value)
                    currentHeaders = stream.headers
                    appContext?.let { MusicPlaybackService.start(it) }
                    p.setMediaItem(song.toMediaItem(stream.url, stream.mimeType))
                    p.prepare()
                    applyResumePosition(p, song)
                    if (paused) p.playWhenReady = false else {
                        p.play()
                        if (reloading) p.volume = 1f else startFadeIn()
                        if (!reloading) MusicLibrary.recordPlayed(song)
                    }
                    _state.update { it.copy(isBuffering = false, playbackSource = sourceLabel(song, stream)) }
                    prefetchNext()
                },
                onFailure = { error ->
                    _state.update {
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

    /** The real source of the current stream, for the Now Playing tagline; null means this device. */
    private fun sourceLabel(song: Song, stream: ResolvedMusicStream? = null): String? {
        stream?.sourceName?.takeIf { it.isNotBlank() }?.let { return it }
        val id = song.videoId
        return when {
            id.startsWith("webdav:") -> "WebDAV"
            id.startsWith("navidrome:") -> "Navidrome"
            id.startsWith("local:") || song.localUri != null -> null
            MusicAddonRegistry.isAddonTrack(id) -> MusicAddonRegistry.sourceName(id) ?: "Addon"
            else -> "YouTube"
        }
    }

    /**
     * Resolves a YouTube row, optionally preferring a matching addon recording.
     *
     * The addon search runs beside the YouTube lookup and only gets a short window: if it has not
     * found a confident match by then, YouTube starts as usual. Setting is off by default.
     */
    private suspend fun resolveTrackStream(song: Song): Result<ResolvedMusicStream> =
        withContext(Dispatchers.IO) {
            if (!MusicSettings.preferAddonSources.value ||
                song.isVideo ||
                MusicAddonRegistry.isAddonTrack(song.videoId)
            ) {
                return@withContext runCatching { MusicStreamResolver.resolve(song.videoId) }
            }
            // Keep both lookups on the player's scope: cancelling a slow addon search must not
            // make the playback coroutine wait for its blocking HTTP call to unwind.
            val youtube = scope.async(Dispatchers.IO) {
                runCatching { MusicStreamResolver.resolve(song.videoId) }
            }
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
        val bitrateCeiling = if (activeSourceBypassesQualityCeiling) Int.MAX_VALUE else quality.maxKbps * 1000
        selector.setParameters(
            selector.buildUponParameters()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
                .setMaxAudioBitrate(bitrateCeiling)
                .build()
        )
    }

    private fun ResolvedMusicStream.isLosslessAudio(): Boolean = when (
        mimeType?.substringBefore(';')?.trim()?.lowercase()
    ) {
        "audio/flac", "audio/x-flac", "audio/wav", "audio/x-wav", "audio/alac", "audio/aiff" -> true
        else -> false
    }

    private fun isLosslessLocalTrack(song: Song): Boolean {
        val uriMime = song.localUri?.let { rawUri ->
            runCatching { appContext?.contentResolver?.getType(Uri.parse(rawUri)) }.getOrNull()
        }
        val mime = uriMime?.substringBefore(';')?.trim()?.lowercase()
        if (mime in setOf("audio/flac", "audio/x-flac", "audio/wav", "audio/x-wav", "audio/alac", "audio/aiff")) {
            return true
        }
        val path = song.localPath ?: song.localUri.orEmpty()
        return path.substringBefore('?').substringAfterLast('.', "").lowercase() in
            setOf("flac", "wav", "aiff", "aif", "alac")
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
    private fun prefetchNext() {
        val current = _state.value
        if (current.repeatMode == RepeatMode.ONE) return
        val next: Song = current.queue.getOrNull(current.index + 1)
            ?: (if (current.repeatMode == RepeatMode.ALL) current.queue.firstOrNull() else null)
            ?: return
        if (next.localUri != null) return
        if (MusicStreamResolver.cached(next.videoId) != null) return
        prefetchJob?.cancel()
        prefetchJob = scope.launch(Dispatchers.IO) {
            runCatching { MusicStreamResolver.resolve(next.videoId) }
        }
    }

    private fun Song.toMediaItem(url: String, mimeType: String? = null): MediaItem {
        val metadata = MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artist)
            .setAlbumTitle(albumName)
            .setArtworkUri(thumbnailUrl?.artworkAt(1080)?.let(Uri::parse))
            .setIsPlayable(true)
            .setIsBrowsable(false)
            .build()
        return MediaItem.Builder()
            .setMediaId(videoId)
            .setUri(url)
            .setMediaMetadata(metadata)
            .apply { mimeType?.let { setMimeType(it) } }
            .build()
    }

    private val playerListener = object : Player.Listener {
        override fun onTracksChanged(tracks: Tracks) {
            updateSignalPath(tracks)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_BUFFERING -> _state.update { it.copy(isBuffering = true) }
                Player.STATE_READY -> {
                    player?.audioSessionId?.takeIf { it > 0 }?.let { MusicEqualizer.attach(it) }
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
                Player.STATE_ENDED -> next(auto = true)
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
            _state.update {
                it.copy(
                    isPlaying = false,
                    isBuffering = false,
                    error = "Playback failed: ${error.errorCodeName}"
                )
            }
        }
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
    actual fun persistNow() {
        persistQueue()
    }

    private fun persistQueue() {
        if (appContext == null) return
        runCatching { MusicQueueStore.save(_state.value) }
    }

    /**
     * Restores only the queue and playhead, never playback. The first press of Play starts the
     * saved track at the saved position; opening the app does not make noise on its own.
     */
    private fun restoreQueue() {
        if (_state.value.queue.isNotEmpty()) return
        val restored = MusicQueueStore.restore() ?: return
        if (restored.songs.isEmpty()) return
        // A queue saved before the filters were turned on would otherwise come back with the very
        // songs they are meant to keep out, so it is filtered on the way in like any other.
        // Keep the saved track, or move to the next one when it has since been hidden.
        val originalIndex = restored.index.coerceIn(0, restored.songs.lastIndex)
        val keptWithIndex = restored.songs.mapIndexedNotNull { i, song ->
            if (song.isDisliked() || song.isHiddenAsExplicit()) null else i to song
        }
        if (keptWithIndex.isEmpty()) return
        val pickedPos = keptWithIndex.indexOfFirst { it.first >= originalIndex }
            .takeIf { it >= 0 } ?: 0
        val songs = keptWithIndex.map { it.second }
        val index = pickedPos
        val song = songs[index]
        val duration = song.durationMillis().takeIf { it > 0L } ?: restored.durationMs
        val savedPosition = restored.positionMs.coerceAtLeast(0L)
        // Treat a track that was effectively finished as starting from the top.
        val resumeAt = if (duration > 0L && savedPosition >= duration - 3_000L) 0L else savedPosition
        _state.value = MusicPlaybackState(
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

    private fun ensureTicker() {
        if (tickerJob?.isActive == true) return
        tickerJob = scope.launch {
            var lastPersistMs = 0L
            while (isActive) {
                val p = player
                trackListening()
                if (p != null && p.isPlaying) {
                    _state.update {
                        it.copy(
                            positionMs = p.currentPosition.coerceAtLeast(0L),
                            durationMs = p.duration.takeIf { duration -> duration > 0L }
                                ?: it.durationMs
                        )
                    }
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
                        _state.update {
                            it.copy(
                                isPlaying = false,
                                sleepTimerMinutes = null,
                                sleepTimerRemainingMs = null
                            )
                        }
                        persistQueue()
                    } else {
                        _state.update { it.copy(sleepTimerRemainingMs = remaining) }
                    }
                }
                delay(if (fastProgress) 200L else 500L)
            }
        }
    }

    private fun updateSignalPath(tracks: Tracks) {
        val format = tracks.groups
            .asSequence()
            .filter { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }
            .flatMap { group ->
                (0 until group.length).asSequence()
                    .filter(group::isTrackSelected)
                    .map(group::getTrackFormat)
            }
            .firstOrNull()
        _state.update {
            it.copy(
                audioCodec = format?.codecs?.substringBefore(',')?.takeIf(String::isNotBlank)
                    ?: format?.sampleMimeType?.substringAfter('/')?.takeIf(String::isNotBlank),
                audioSampleRateHz = format?.sampleRate?.takeIf { rate -> rate > 0 },
                audioChannelCount = format?.channelCount?.takeIf { channels -> channels > 0 },
                audioBitrate = format?.bitrate?.takeIf { bitrate -> bitrate > 0 },
            )
        }
    }

    private fun resetListenTracking() {
        listenVideoId = null
        listenPlayedMs = 0L
        listenRecorded = false
        lastListenTickMs = 0L
    }

    /** Count only time the track is actually playing; a pause cannot qualify it. */
    private fun trackListening() {
        val p = player ?: return
        val song = _state.value.song ?: return
        if (!p.isPlaying) {
            lastListenTickMs = 0L
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (listenVideoId != song.videoId) {
            listenVideoId = song.videoId
            listenPlayedMs = 0L
            listenRecorded = false
            lastListenTickMs = now
            return
        }
        if (lastListenTickMs > 0L) {
            listenPlayedMs += (now - lastListenTickMs).coerceIn(0L, 2_000L)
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

    /** The video player counted this queue item, so resuming its audio copy must not count twice. */
    actual fun markListened(videoId: String) {
        if (videoId.isBlank()) return
        listenVideoId = videoId
        listenPlayedMs = 0L
        listenRecorded = true
        lastListenTickMs = 0L
    }
}
