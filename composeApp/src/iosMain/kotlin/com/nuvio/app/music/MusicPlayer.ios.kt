package com.nuvio.app.music

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.core.youtube.YtPlayerClient
import com.nuvio.app.core.youtube.YtStreamFormat
import com.nuvio.app.features.player.PlaybackSpeedRange
import com.nuvio.app.music.engine.data.YtMusicRepository
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.music.engine.data.model.durationMillis
import com.nuvio.app.music.engine.data.musicIoDispatcher
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.setActive
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.currentTime
import platform.AVFoundation.duration
import platform.AVFoundation.pause
import platform.AVFoundation.play
import platform.AVFoundation.rate
import platform.AVFoundation.replaceCurrentItemWithPlayerItem
import platform.AVFoundation.seekToTime
import platform.AVFoundation.volume
import platform.CoreMedia.CMTimeGetSeconds
import platform.CoreMedia.CMTimeMakeWithSeconds
import platform.Foundation.NSURL
import kotlin.math.min
import kotlin.time.TimeSource

/**
 * The Music section's iOS player: one AVPlayer fed by the shared queue.
 *
 * Stream URLs come from the shared YouTube player client ([YtPlayerClient]) for YouTube rows,
 * from the track's own `localUri` for WebDAV/Navidrome/local files, and from the music addon
 * registry when the user prefers a matching addon recording. State, queue and persistence follow
 * the Android player so the shared Music screens behave the same on both platforms.
 */
@OptIn(ExperimentalForeignApi::class)
actual object MusicPlayer {
    private const val TAG = "MusicPlayerIos"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val _state = MutableStateFlow(MusicPlaybackState())
    actual val state: StateFlow<MusicPlaybackState> = _state.asStateFlow()

    private var avPlayer: AVPlayer? = null
    private var currentItem: AVPlayerItem? = null
    private var currentStream: ResolvedIosStream? = null
    private var currentHeaders: Map<String, String> = emptyMap()
    /** Whether the listener wants audio playing (play() was requested, not paused). */
    private var wantsPlaying = false
    private var activeSourceBypassesQualityCeiling = false

    private var resolutionJob: Job? = null
    private var prefetchJob: Job? = null
    private var videoJob: Job? = null
    private var tickerJob: Job? = null
    private var fadeJob: Job? = null
    private var fadeOutStarted = false
    private var fastProgress = false
    private var sleepTimerEndsAt: Long? = null
    private var originalQueue: List<Song> = emptyList()
    private var resolvedVideoSong: Song? = null
    private var videoPreparedFor: String? = null
    private var resumeVideoId: String? = null
    private var resumePositionMs: Long = 0L
    private var startPaused = false
    private var reloadingCurrent = false
    private var endedSignaledFor: String? = null
    private var retriedFor: String? = null
    private var listenVideoId: String? = null
    private var listenPlayedMs = 0L
    private var listenRecorded = false
    private var lastListenTickMs = 0L
    private var lastPersistMs = 0L
    private val processStart = TimeSource.Monotonic.markNow()

    private fun monotonicNowMs(): Long = processStart.elapsedNow().inWholeMilliseconds

    actual val isPlayingNow: Boolean
        get() = (avPlayer?.rate ?: 0f) > 0f

    actual fun setFastProgress(enabled: Boolean) {
        fastProgress = enabled
    }

    actual fun refreshSignalPath() {
        val stream = currentStream ?: return
        _state.update {
            it.copy(
                audioCodec = stream.codec,
                audioSampleRateHz = stream.sampleRate,
                audioChannelCount = stream.channels,
                audioBitrate = stream.bitrate,
            )
        }
    }

    actual fun init() {
        if (avPlayer != null) return
        MusicLibrary.init()
        MusicListeningStore.init()
        MusicSettings.init()
        MusicDownloads.init()
        MusicScrobbler.init()
        MusicWebDav.init()
        MusicAddonRegistry.init()
        MusicNavidrome.init()
        MusicNavidromeSync.init()
        avPlayer = AVPlayer()
        configureAudioSession()
        restoreQueue()
        ensureTicker()
        installNowPlaying()
    }

    private fun configureAudioSession() {
        runCatching {
            val session = AVAudioSession.sharedInstance()
            session.setCategory(AVAudioSessionCategoryPlayback, null)
            session.setActive(true, null)
        }.onFailure { InAppLogger.warn(TAG, "audio session setup failed: ${it.message}") }
    }

    /** Lock-screen / Control Center metadata and remote commands, installed once per process. */
    private fun installNowPlaying() {
        IosMusicNowPlaying.install(
            scope = scope,
            state = _state,
            onPlay = {
                val current = _state.value
                if (!current.isPlaying && !current.isBuffering && !isPlayingNow) toggle()
            },
            onPause = { pause() },
            onTogglePlayPause = { toggle() },
            onNext = { next() },
            onPrevious = { previous() },
            onSeekToMs = { positionMs -> seekTo(positionMs) },
            playbackRate = { MusicSettings.playbackSpeed.value },
        )
    }

    // ---- queue and transport ----

    actual fun playQueue(songs: List<Song>, startIndex: Int) {
        ensureInitialized()
        MusicSettings.init()
        val withIds = songs.filter { it.videoId.isNotBlank() }
        val notDisliked = withIds.filterNot { it.isDisliked() }
        val playable = filterExplicit(notDisliked)
        if (playable.isEmpty()) {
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
        val startSong = songs.getOrNull(startIndex)
        resumeVideoId = null
        resumePositionMs = 0L
        retriedFor = null
        endedSignaledFor = null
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

    private fun filterExplicit(songs: List<Song>): List<Song> =
        keepForExplicitFilter(songs, MusicSettings.filterExplicit.value)

    private fun Song.isHiddenAsExplicit(): Boolean =
        MusicSettings.filterExplicit.value && isExplicit == true

    private fun filterQueueSongs(songs: List<Song>): List<Song> =
        filterExplicit(songs.filterNot { it.isDisliked() })

    actual fun toggleDislike(song: Song): Boolean {
        MusicSettings.init()
        ensureInitialized()
        val key = MusicSettings.songKey(song)
        val nowDisliked = !MusicSettings.isDisliked(key)
        MusicSettings.setDisliked(key, nowDisliked)
        if (!nowDisliked) return false
        purgeDislikedQueue()
        return true
    }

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

    private fun stopAfterDislike() {
        resolutionJob?.cancel()
        prefetchJob?.cancel()
        videoJob?.cancel()
        fadeJob?.cancel()
        fadeOutStarted = false
        wantsPlaying = false
        endedSignaledFor = null
        val p = avPlayer
        p?.volume = 1f
        p?.pause()
        p?.replaceCurrentItemWithPlayerItem(null)
        currentItem = null
        currentStream = null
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
        ensureInitialized()
        val p = avPlayer ?: return
        val current = _state.value
        if (current.isPlaying || p.rate > 0f) {
            videoJob?.cancel()
            fadeJob?.cancel()
            fadeOutStarted = false
            p.volume = 1f
            p.pause()
            wantsPlaying = false
            _state.update { it.copy(isPlaying = false, isBuffering = false) }
            persistQueue()
            return
        }
        if (current.song == null || currentItem == null) {
            playCurrent()
            return
        }
        if (current.error != null || currentItem?.error != null) {
            reloadCurrent(play = true)
            return
        }
        configureAudioSession()
        wantsPlaying = true
        p.play()
        applyPlaybackSpeed(p)
        _state.update { it.copy(isPlaying = true, isBuffering = false, error = null) }
    }

    actual fun pause() {
        resolutionJob?.cancel()
        prefetchJob?.cancel()
        fadeJob?.cancel()
        fadeOutStarted = false
        wantsPlaying = false
        val p = avPlayer
        p?.volume = 1f
        p?.pause()
        _state.update { it.copy(isBuffering = false, isPlaying = false) }
        persistQueue()
    }

    actual fun next(auto: Boolean) {
        val current = pruneDislikedQueue() ?: return
        if (current.queue.isEmpty()) return
        val p = avPlayer
        if (auto && current.repeatMode == RepeatMode.ONE) {
            p?.seekToTime(CMTimeMakeWithSeconds(0.0, 600))
            endedSignaledFor = null
            if (wantsPlaying) {
                p?.play()
                p?.let(::applyPlaybackSpeed)
            }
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
                    !MusicAddonRegistry.isAddonTrack(seed.videoId) &&
                    !MusicDownloads.isDownloaded(seed.videoId)
                ) {
                    _state.update { it.copy(isBuffering = true) }
                    startRadio(seed)
                } else {
                    wantsPlaying = false
                    p?.pause()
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
        val p = avPlayer
        val positionMs = if (p != null) currentPositionMs(p) else 0L
        if (p != null && positionMs > 3_000L) {
            p.seekToTime(CMTimeMakeWithSeconds(0.0, 600))
            _state.update { it.copy(positionMs = 0L) }
            persistQueue()
            return
        }
        val current = _state.value
        if (current.queue.isEmpty()) return
        if (current.index > 0) {
            _state.update { it.copy(index = it.index - 1) }
            playCurrent()
        } else {
            p?.seekToTime(CMTimeMakeWithSeconds(0.0, 600))
            _state.update { it.copy(positionMs = 0L) }
        }
    }

    actual fun jumpTo(index: Int, startPositionMs: Long) {
        val current = _state.value
        if (index !in current.queue.indices) return
        val song = current.queue[index]
        if (song.isDisliked()) return
        resumeVideoId = song.videoId
        resumePositionMs = startPositionMs.coerceAtLeast(0L)
        retriedFor = null
        _state.update { it.copy(index = index) }
        playCurrent()
    }

    actual fun selectPaused(index: Int) {
        val current = _state.value
        if (index !in current.queue.indices) return
        val song = current.queue[index]
        if (song.isDisliked()) return
        resolutionJob?.cancel()
        prefetchJob?.cancel()
        videoJob?.cancel()
        fadeJob?.cancel()
        wantsPlaying = false
        avPlayer?.pause()
        avPlayer?.replaceCurrentItemWithPlayerItem(null)
        currentItem = null
        currentStream = null
        endedSignaledFor = null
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

    actual fun enqueue(song: Song): QueueAddResult {
        if (song.videoId.isBlank()) return QueueAddResult.INVALID
        ensureInitialized()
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

    actual fun clearUpcoming() {
        val current = _state.value
        val song = current.queue.getOrNull(current.index) ?: return
        _state.update { it.copy(queue = listOf(song), index = 0) }
        originalQueue = listOf(song)
        persistQueue()
    }

    actual fun seekTo(positionMs: Long) {
        val target = positionMs.coerceAtLeast(0L)
        avPlayer?.seekToTime(CMTimeMakeWithSeconds(target / 1000.0, 600))
        endedSignaledFor = null
        _state.update { it.copy(positionMs = target) }
        persistQueue()
    }

    actual fun setRepeatMode(mode: RepeatMode) {
        _state.update { it.copy(repeatMode = mode) }
        persistQueue()
    }

    actual fun cycleRepeat() {
        val next = when (_state.value.repeatMode) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        _state.update { it.copy(repeatMode = next) }
        persistQueue()
    }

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
        if (_state.value.song != null && currentStream != null) {
            reloadCurrent(play = wantsPlaying)
        }
    }

    actual fun setBitPerfectUsbEnabled(enabled: Boolean) {
        // Exclusive USB audio output is Android-only.
    }

    actual fun setAutoplay(enabled: Boolean) {
        MusicSettings.setAutoplay(enabled)
    }

    actual fun setSkipSilence(enabled: Boolean) {
        MusicSettings.setSkipSilence(enabled)
    }

    actual fun setPlaybackSpeed(speed: Float) {
        val safe = PlaybackSpeedRange.Music.clamp(speed)
        MusicSettings.setPlaybackSpeed(safe)
        val p = avPlayer ?: return
        if (p.rate > 0f) p.rate = safe
    }

    private fun applyPlaybackSpeed(p: AVPlayer) {
        val speed = PlaybackSpeedRange.Music.clamp(MusicSettings.playbackSpeed.value)
        if (speed != 1f) p.rate = speed
    }

    actual fun setFadeSeconds(seconds: Int) {
        MusicSettings.setFadeSeconds(seconds)
        fadeJob?.cancel()
        fadeOutStarted = false
        avPlayer?.volume = 1f
    }

    actual fun setEqualizerPreset(preset: MusicEqualizerPreset) {
        MusicSettings.setEqualizerPreset(preset)
    }

    actual fun setSleepTimer(minutes: Int?) {
        if (minutes == null || minutes <= 0) {
            sleepTimerEndsAt = null
            _state.update {
                it.copy(sleepTimerMinutes = null, sleepTimerRemainingMs = null)
            }
        } else {
            sleepTimerEndsAt = monotonicNowMs() + minutes * 60_000L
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
            val result = withContext(musicIoDispatcher) {
                YtMusicRepository.radio(seed.videoId)
            }
            result.fold(
                onSuccess = { songs ->
                    val wanted = songs.filterIndexed { i, s -> i == 0 || !s.isDisliked() }
                    if (wanted.isEmpty()) {
                        _state.update { it.copy(error = "No radio tracks were found.", isBuffering = false) }
                    } else {
                        playQueue(wanted, 0)
                    }
                },
                onFailure = { error ->
                    _state.update {
                        it.copy(error = error.message ?: "Couldn't start the radio.", isBuffering = false)
                    }
                }
            )
        }
    }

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
            MusicAddonRegistry.isAddonTrack(song.videoId) ||
            MusicDownloads.isDownloaded(song.videoId)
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
            val video = withContext(musicIoDispatcher) {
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

    actual fun videoStartPositionMs(): Long {
        val current = _state.value
        val song = current.song ?: return 0L
        val video = resolvedVideoSong ?: return current.positionMs
        val map = YtMusicRepository.versionTimeMap(song.videoId, video.videoId)
        return map?.map(current.positionMs) ?: current.positionMs
    }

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
        wantsPlaying = false
        endedSignaledFor = null
        val p = avPlayer
        p?.volume = 1f
        p?.pause()
        p?.replaceCurrentItemWithPlayerItem(null)
        currentItem = null
        currentStream = null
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
        wantsPlaying = false
        val p = avPlayer
        p?.pause()
        p?.replaceCurrentItemWithPlayerItem(null)
        avPlayer = null
        currentItem = null
        currentStream = null
        _state.value = MusicPlaybackState()
    }

    actual fun persistNow() {
        persistQueue()
    }

    actual fun markListened(videoId: String) {
        if (videoId.isBlank()) return
        listenVideoId = videoId
        listenPlayedMs = 0L
        listenRecorded = true
        lastListenTickMs = 0L
    }

    // ---- playback ----

    private fun ensureInitialized() {
        if (avPlayer == null) init()
    }

    private fun playCurrent() {
        val song = _state.value.queue.getOrNull(_state.value.index) ?: return
        if (song.isDisliked()) {
            purgeDislikedQueue()
            return
        }
        ensureInitialized()
        val p = avPlayer ?: return
        val paused = startPaused
        startPaused = false
        val reloading = reloadingCurrent
        reloadingCurrent = false
        activeSourceBypassesQualityCeiling = false
        resetListenTracking()
        endedSignaledFor = null
        currentStream = null
        videoJob?.cancel()
        resolvedVideoSong = null
        videoPreparedFor = null
        if (resumeVideoId != null && resumeVideoId != song.videoId) {
            resumeVideoId = null
            resumePositionMs = 0L
        }
        resolutionJob?.cancel()
        prefetchJob?.cancel()
        fadeJob?.cancel()
        p.pause()
        p.replaceCurrentItemWithPlayerItem(null)
        currentItem = null
        wantsPlaying = !paused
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
            val result = resolveTrackStreamForSong(song)
            result.fold(
                onSuccess = { stream ->
                    if (_state.value.song?.videoId != song.videoId) return@fold
                    startStream(p, song, stream, paused, reloading)
                },
                onFailure = { error ->
                    if (_state.value.song?.videoId != song.videoId) return@fold
                    wantsPlaying = false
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

    private fun startStream(
        p: AVPlayer,
        song: Song,
        stream: ResolvedIosStream,
        paused: Boolean,
        reloading: Boolean,
    ) {
        val nsUrl = NSURL.URLWithString(stream.url)
        if (nsUrl == null) {
            wantsPlaying = false
            _state.update {
                it.copy(isBuffering = false, isPlaying = false, error = "This track's stream address isn't valid.")
            }
            return
        }
        val item = buildPlayerItem(nsUrl, stream.headers)
        if (item == null) {
            wantsPlaying = false
            _state.update {
                it.copy(isBuffering = false, isPlaying = false, error = "This track couldn't be played.")
            }
            return
        }
        currentHeaders = stream.headers
        currentStream = stream
        currentItem = item
        p.replaceCurrentItemWithPlayerItem(item)
        p.volume = 1f
        applyQualitySignalPath(stream)
        val resumeAt = if (resumeVideoId == song.videoId) resumePositionMs else 0L
        if (resumeVideoId == song.videoId) {
            resumeVideoId = null
            resumePositionMs = 0L
        }
        if (resumeAt > 0L) {
            p.seekToTime(CMTimeMakeWithSeconds(resumeAt / 1000.0, 600))
            _state.update { it.copy(positionMs = resumeAt) }
        }
        if (paused) {
            wantsPlaying = false
            p.pause()
            _state.update {
                it.copy(isBuffering = false, playbackSource = sourceLabel(song, stream))
            }
        } else {
            configureAudioSession()
            wantsPlaying = true
            p.play()
            applyPlaybackSpeed(p)
            if (reloading) p.volume = 1f else startFadeIn()
            _state.update {
                it.copy(
                    isBuffering = true,
                    playbackSource = sourceLabel(song, stream)
                )
            }
            if (!reloading) MusicLibrary.recordPlayed(song)
            persistQueue()
        }
        prefetchNext()
    }

    private fun buildPlayerItem(nsUrl: NSURL, headers: Map<String, String>): AVPlayerItem? = runCatching {
        if (headers.isEmpty()) {
            AVPlayerItem(uRL = nsUrl)
        } else {
            val asset = AVURLAsset(
                uRL = nsUrl,
                options = mapOf("AVURLAssetHTTPHeaderFieldsKey" to headers),
            )
            AVPlayerItem(asset = asset)
        }
    }.onFailure { InAppLogger.warn(TAG, "could not build player item: ${it.message}") }.getOrNull()

    private fun applyQualitySignalPath(stream: ResolvedIosStream) {
        _state.update {
            it.copy(
                audioCodec = stream.codec,
                audioSampleRateHz = stream.sampleRate,
                audioChannelCount = stream.channels,
                audioBitrate = stream.bitrate,
            )
        }
    }

    /** The real source of the current stream, for the Now Playing tagline; null means this device. */
    private fun sourceLabel(song: Song, stream: ResolvedIosStream? = null): String? {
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

    private suspend fun resolveTrackStreamForSong(song: Song): Result<ResolvedIosStream> =
        withContext(musicIoDispatcher) {
            // Local files, WebDAV and Navidrome rows carry their own playable URL; completed
            // offline downloads resolve to their file under Documents/MusicDownloads.
            val localUri = song.localUri?.takeIf { it.isNotBlank() }
                ?: MusicDownloads.downloadedSong(song.videoId)?.localUri
            if (!localUri.isNullOrBlank()) {
                val url = runCatching {
                    when {
                        localUri.startsWith("http://") || localUri.startsWith("https://") ||
                            localUri.startsWith("file://") -> localUri
                        else -> NSURL.fileURLWithPath(localUri).absoluteString ?: localUri
                    }
                }.getOrDefault(localUri)
                val headers = if (song.videoId.startsWith("webdav:")) {
                    runCatching { MusicWebDav.headersFor(url) }.getOrDefault(emptyMap())
                } else {
                    emptyMap()
                }
                activeSourceBypassesQualityCeiling = true
                return@withContext Result.success(
                    ResolvedIosStream(url = url, headers = headers, sourceName = null)
                )
            }
            if (MusicAddonRegistry.isAddonTrack(song.videoId)) {
                return@withContext runCatching {
                    val stream = MusicAddonRegistry.resolveStream(song.videoId).getOrThrow()
                    activeSourceBypassesQualityCeiling = true
                    ResolvedIosStream(
                        url = stream.url,
                        headers = emptyMap(),
                        mimeType = stream.resolvedMimeType(),
                        sourceName = stream.sourceName ?: MusicAddonRegistry.sourceName(song.videoId)
                    )
                }
            }
            val fromYouTube: suspend () -> Result<ResolvedIosStream> = {
                runCatching {
                    val formats = YtPlayerClient.audioStreams(song.videoId).getOrThrow()
                    val picked = pickAudioFormat(formats) ?: error("No playable audio stream for this track.")
                    activeSourceBypassesQualityCeiling = false
                    ResolvedIosStream(
                        url = picked.url ?: error("No playable audio stream for this track."),
                        headers = emptyMap(),
                        mimeType = picked.mimeBase,
                        sourceName = "YouTube",
                        bitrate = picked.bitrate,
                        codec = picked.codecs,
                        sampleRate = picked.audioSampleRate,
                        channels = picked.audioChannels
                    )
                }
            }
            if (MusicSettings.preferAddonSources.value && !song.isVideo) {
                coroutineScope {
                    val addon = async { runCatching { MusicAddonRegistry.substitute(song) }.getOrNull() }
                    val youtube = async { fromYouTube() }
                    val substitute = withTimeoutOrNull(6_000L) { addon.await() }
                    if (substitute != null) {
                        youtube.cancel()
                        activeSourceBypassesQualityCeiling = true
                        Result.success(
                            ResolvedIosStream(
                                url = substitute.url,
                                headers = emptyMap(),
                                mimeType = substitute.resolvedMimeType(),
                                sourceName = substitute.sourceName
                            )
                        )
                    } else {
                        addon.cancel()
                        youtube.await()
                    }
                }
            } else {
                fromYouTube()
            }
        }

    /** AVPlayer plays AAC in MP4 natively; pick the best one inside the chosen quality ceiling. */
    private fun pickAudioFormat(formats: List<YtStreamFormat>): YtStreamFormat? {
        val cap = MusicSettings.audioQuality.value.maxKbps * 1000
        val aac = formats.filter { it.mimeBase == "audio/mp4" && !it.url.isNullOrBlank() }
            .sortedByDescending { it.bitrate }
        aac.firstOrNull { it.bitrate <= cap }?.let { return it }
        aac.lastOrNull()?.let { return it }
        return formats.firstOrNull { !it.url.isNullOrBlank() }
    }

    /** Ramps the new track up when a fade transition is selected; otherwise leaves it at full. */
    private fun startFadeIn() {
        fadeJob?.cancel()
        fadeOutStarted = false
        val p = avPlayer ?: return
        val seconds = MusicSettings.fadeSeconds.value
        if (seconds <= 0) {
            p.volume = 1f
            return
        }
        p.volume = 0f
        fadeJob = scope.launch {
            val steps = seconds * 20
            for (step in 0..steps) {
                avPlayer?.volume = step / steps.toFloat()
                delay(50L)
            }
            avPlayer?.volume = 1f
        }
    }

    private fun maybeFadeOut(positionMs: Long, durationMs: Long, rate: Float) {
        val p = avPlayer ?: return
        val seconds = MusicSettings.fadeSeconds.value
        if (seconds <= 0 || rate <= 0f) return
        if (durationMs <= 0L) return
        val remaining = durationMs - positionMs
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
                    avPlayer?.volume = step / steps.toFloat()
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
        if (next.localUri != null || MusicDownloads.isDownloaded(next.videoId)) return
        if (MusicAddonRegistry.isAddonTrack(next.videoId)) return
        prefetchJob?.cancel()
        prefetchJob = scope.launch(musicIoDispatcher) {
            runCatching { YtPlayerClient.audioStreams(next.videoId) }
        }
    }

    /**
     * Looks the current track up again with fresh links and carries on from where it stopped:
     * after YouTube refused its links, or when Play is pressed on a track an error stopped.
     */
    private fun reloadCurrent(play: Boolean) {
        val p = avPlayer ?: return
        val song = _state.value.queue.getOrNull(_state.value.index) ?: return
        val at = currentPositionMs(p).takeIf { it > 0L } ?: _state.value.positionMs
        resumeVideoId = song.videoId
        resumePositionMs = at.coerceAtLeast(0L)
        startPaused = !play
        reloadingCurrent = true
        playCurrent()
    }

    private fun handlePlaybackError(message: String) {
        val song = _state.value.song
        val play = wantsPlaying
        if (song != null && retriedFor != song.videoId &&
            song.localUri == null && !MusicDownloads.isDownloaded(song.videoId) &&
            !MusicAddonRegistry.isAddonTrack(song.videoId)
        ) {
            retriedFor = song.videoId
            reloadCurrent(play = play)
            return
        }
        wantsPlaying = false
        _state.update {
            it.copy(
                isPlaying = false,
                isBuffering = false,
                error = "Playback failed: $message"
            )
        }
    }

    private fun currentPositionMs(p: AVPlayer): Long {
        val seconds = CMTimeGetSeconds(p.currentTime())
        return if (seconds.isNaN() || seconds < 0.0) 0L else (seconds * 1000.0).toLong()
    }

    private fun itemDurationMs(item: AVPlayerItem?): Long? {
        val seconds = CMTimeGetSeconds(item?.duration ?: return null)
        return if (seconds.isNaN() || seconds.isInfinite() || seconds <= 0.0) null else (seconds * 1000.0).toLong()
    }

    private fun persistQueue() {
        if (avPlayer == null) return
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
        val originalIndex = restored.index.coerceIn(0, restored.songs.lastIndex)
        val keptWithIndex = restored.songs.mapIndexedNotNull { i, song ->
            if (song.isDisliked() || song.isHiddenAsExplicit()) null else i to song
        }
        if (keptWithIndex.isEmpty()) return
        // Keep the saved track, or move to the next one when it has since been hidden.
        val pickedPos = keptWithIndex.indexOfFirst { it.first >= originalIndex }
            .takeIf { it >= 0 } ?: 0
        val songs = keptWithIndex.map { it.second }
        val index = pickedPos
        val song = songs[index]
        val duration = song.durationMillis().takeIf { it > 0L } ?: restored.durationMs
        val savedPosition = restored.positionMs.coerceAtLeast(0L)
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

    private fun resetListenTracking() {
        listenVideoId = null
        listenPlayedMs = 0L
        listenRecorded = false
        lastListenTickMs = 0L
    }

    /** Count only time the track is actually playing; a pause cannot qualify it. */
    private fun trackListening(song: Song, playing: Boolean, durationMs: Long) {
        if (!playing) {
            lastListenTickMs = 0L
            return
        }
        val now = monotonicNowMs()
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
        val duration = durationMs.takeIf { it > 0L } ?: song.durationMillis()
        val threshold = if (duration > 0L) min(30_000L, duration / 2) else 30_000L
        if (listenPlayedMs >= threshold) {
            listenRecorded = true
            MusicListeningStore.record(song)
        }
    }

    private fun ensureTicker() {
        if (tickerJob?.isActive == true) return
        tickerJob = scope.launch {
            while (isActive) {
                val p = avPlayer
                val item = currentItem
                val song = _state.value.song
                if (p != null && item != null && song != null && currentItem === item) {
                    val itemError = item.error
                    if (itemError != null) {
                        handlePlaybackError(itemError.localizedDescription)
                    } else {
                        val durationMs = itemDurationMs(item) ?: song.durationMillis().takeIf { it > 0L } ?: _state.value.durationMs
                        val positionMs = currentPositionMs(p)
                        val rate = p.rate
                        val playing = rate > 0f
                        val ended = wantsPlaying && !playing && durationMs > 0L && positionMs >= durationMs - 400L
                        _state.update {
                            it.copy(
                                positionMs = positionMs,
                                durationMs = durationMs,
                                isPlaying = playing,
                                isBuffering = wantsPlaying && !playing && !ended
                            )
                        }
                        trackListening(song, playing, durationMs)
                        if (playing) {
                            val now = monotonicNowMs()
                            if (now - lastPersistMs >= 5_000L) {
                                lastPersistMs = now
                                persistQueue()
                            }
                            maybeFadeOut(positionMs, durationMs, rate)
                        }
                        if (ended && endedSignaledFor != song.videoId) {
                            endedSignaledFor = song.videoId
                            next(auto = true)
                        }
                    }
                }
                val end = sleepTimerEndsAt
                if (end != null) {
                    val remaining = (end - monotonicNowMs()).coerceAtLeast(0L)
                    if (remaining == 0L) {
                        sleepTimerEndsAt = null
                        wantsPlaying = false
                        avPlayer?.pause()
                        _state.update {
                            it.copy(
                                isPlaying = false,
                                isBuffering = false,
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
}

private data class ResolvedIosStream(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val mimeType: String? = null,
    val sourceName: String? = null,
    val bitrate: Int? = null,
    val codec: String? = null,
    val sampleRate: Int? = null,
    val channels: Int? = null,
)
