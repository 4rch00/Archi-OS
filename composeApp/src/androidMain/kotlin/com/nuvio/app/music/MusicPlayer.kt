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
import androidx.media3.common.Metadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.audio.AudioFocusRequestCompat
import androidx.media3.common.audio.AudioManagerCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionResult
import com.nuvio.app.music.engine.data.model.SearchResult
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.music.engine.data.model.artworkAt
import com.nuvio.app.music.engine.data.model.durationMillis
import com.nuvio.app.music.engine.data.model.isSameTrackAs
import com.nuvio.app.music.engine.data.YtMusicRepository
import com.nuvio.app.music.engine.data.sources.TrackMatcher
import com.nuvio.app.features.player.PlayerPlaybackNetworking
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.music_source_missed
import nuvio.composeapp.generated.resources.music_source_missed_lossless
import nuvio.composeapp.generated.resources.music_source_switched
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.min
import kotlin.math.pow
import java.io.File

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

/** What [MusicPlayer.previewTransition] did, so the settings page can say it in words. */
enum class MusicTransitionPreview {
    /** The song was moved to just before its end and is playing into the next one. */
    STARTED,
    NOTHING_PLAYING,
    NO_NEXT,
    /** The next song is still loading, or no blend is planned for the pair yet. */
    NOT_READY,
    /** A blend needs the next song preloaded, and Preload next song is off. */
    NEEDS_PRELOAD,
    /** USB direct output plays one song at a time. */
    UNAVAILABLE,
    TOO_SHORT,
}

/**
 * What a [TransportFader] drives: the output of whichever player is playing. [MusicPlayer] implements it on
 * its ExoPlayer; the tests implement it on a recorder, so the ramp logic runs on the JVM with a fake clock.
 */
internal interface TransportFadeHost {
    /** Identity of the player the ramp drives. A ramp that finds another one there stops without touching it. */
    val rampOwner: Any?

    /** Whether sound is coming out right now. */
    val isPlaying: Boolean

    /** True when a ramp may run now: the setting is on, no other fade is running, and it is not USB direct output. */
    fun fadeAllowed(): Boolean

    /** Where the output is now, as a share (0..1) of its full level. */
    fun level(): Float

    /** Puts the output at [level], a share (0..1) of its full level. */
    fun setLevel(level: Float)

    fun startPlayback()
    fun pausePlayback()

    /** A pause started fading out ([pending] true), or stopped being one without landing (false). */
    fun onPendingPauseChanged(pending: Boolean)

    /** A pause fade finished and the player was paused. */
    fun onPauseCommitted()
}

/**
 * The short volume ramp on pause, resume and skip. It owns one ramp at a time; starting another takes over from
 * where the level is, so a ramp that is cut short never leaves the output low, and pressing twice quickly changes
 * its mind instead of stacking fades. Everything that touches the player's volume for these goes through here.
 */
internal class TransportFader(
    private val scope: CoroutineScope,
    private val host: TransportFadeHost,
    private val fadeMs: Long = DEFAULT_FADE_MS,
    private val stepMs: Long = STEP_MS,
) {
    companion object {
        const val DEFAULT_FADE_MS = 400L
        const val STEP_MS = 20L
    }

    private var job: Job? = null
    private var pendingSkip: (() -> Unit)? = null
    private var skipRampIn = false

    /** True from the moment a pause is asked for until it lands or is taken back. */
    var pausePending: Boolean = false
        private set

    /** True while a ramp is running. */
    val isRamping: Boolean get() = job?.isActive == true

    /** True while a skip waits for its fade-out to end. */
    val skipPending: Boolean get() = pendingSkip != null

    /** Whether the next song to start should come up from silence (a skip faded the last one out). */
    val skipRampInPending: Boolean get() = skipRampIn

    private suspend fun ramp(owner: Any?, from: Float, to: Float): Boolean {
        val steps = (fadeMs / stepMs).toInt().coerceAtLeast(1)
        for (step in 1..steps) {
            if (host.rampOwner !== owner) return false
            // the last step lands exactly on the target, so a finished ramp never leaves rounding behind
            host.setLevel(if (step == steps) to else from + (to - from) * step / steps)
            delay(stepMs)
        }
        return host.rampOwner === owner
    }

    /**
     * Ends the ramp where it stands. A pause that was fading out is dropped (the player keeps playing), and so is
     * a skip that was waiting. With [restoreLevel] the output goes back to its full level.
     */
    fun cancel(restoreLevel: Boolean = false, keepSkipRampIn: Boolean = false) {
        job?.cancel()
        job = null
        val wasPending = pausePending
        pausePending = false
        pendingSkip = null
        if (!keepSkipRampIn) skipRampIn = false
        if (wasPending) host.onPendingPauseChanged(false)
        if (restoreLevel) host.setLevel(1f)
    }

    /**
     * Fades out, then pauses. Returns false when the fade is off or not possible, or nothing is playing, and the
     * caller pauses at once. A pause already fading out is taken back (the in-app toggle) unless [idempotent],
     * where a second request just leaves it be.
     */
    fun pause(idempotent: Boolean = false): Boolean {
        if (pausePending) {
            if (!idempotent) undoPause()
            return true
        }
        if (!host.isPlaying || !host.fadeAllowed()) return false
        val owner = host.rampOwner ?: return false
        // a skip that is still fading out is dropped: pausing is the newer wish, and starts from where the level is
        val startLevel = host.level()
        job?.cancel()
        pendingSkip = null
        pausePending = true
        host.onPendingPauseChanged(true)
        job = scope.launch {
            if (!ramp(owner, startLevel, 0f)) {
                // the player was replaced under the ramp: nothing to pause any more
                pausePending = false
                host.onPendingPauseChanged(false)
                return@launch
            }
            pausePending = false
            host.pausePlayback()
            host.setLevel(1f)
            host.onPauseCommitted()
        }
        return true
    }

    /** Play was pressed while a pause was still fading out: carry on, fading back up from where the level is. */
    private fun undoPause() {
        val owner = host.rampOwner ?: return
        val level = host.level()
        job?.cancel()
        pausePending = false
        host.onPendingPauseChanged(false)
        job = scope.launch { ramp(owner, level, 1f) }
    }

    /**
     * Play was asked for. Takes back a pause that is still fading out, or starts from silence and ramps up.
     * Returns false when nothing was done (already playing, or the fade is off or not possible): the caller
     * then starts playback itself.
     */
    fun resume(): Boolean {
        if (pausePending) {
            undoPause()
            return true
        }
        if (host.isPlaying || !host.fadeAllowed()) return false
        val owner = host.rampOwner ?: return false
        job?.cancel()
        host.setLevel(0f)
        // started before play, so anything that reacts to playback starting finds the ramp already running
        job = scope.launch { ramp(owner, 0f, 1f) }
        host.startPlayback()
        return true
    }

    /**
     * Fades the playing song out, then runs [action] (the skip itself); the song that starts then comes up from
     * silence ([consumeSkipRampIn]). Returns false when nothing is playing or the fade is off, and the caller runs
     * [action] straight away. A second skip while one (or a pause) is still fading out does not wait: it goes
     * ahead from the low level, running the earlier skip first.
     */
    fun fadeOutThen(action: () -> Unit): Boolean {
        val owner = host.rampOwner ?: return false
        if (pausePending || pendingSkip != null) {
            job?.cancel()
            job = null
            pausePending = false
            val earlier = pendingSkip
            pendingSkip = null
            skipRampIn = true
            earlier?.invoke()
            action()
            return true
        }
        if (!host.isPlaying || !host.fadeAllowed()) return false
        // a fade-in still under way is faded back out from where it is, not from full level
        val startLevel = host.level()
        job?.cancel()
        pendingSkip = action
        job = scope.launch {
            if (!ramp(owner, startLevel, 0f)) {
                pendingSkip = null
                return@launch
            }
            val run = pendingSkip
            pendingSkip = null
            skipRampIn = true
            run?.invoke()
        }
        return true
    }

    /** Reads and clears "the next song comes up from silence". */
    fun consumeSkipRampIn(): Boolean {
        val value = skipRampIn
        skipRampIn = false
        return value
    }

    fun clearSkipRampIn() {
        skipRampIn = false
    }

    /** Starts at silence and ramps up to full level, for the song that follows a faded-out skip. */
    fun rampInFromSilence() {
        val owner = host.rampOwner ?: return
        job?.cancel()
        host.setLevel(0f)
        job = scope.launch { ramp(owner, 0f, 1f) }
    }
}

@UnstableApi
object MusicPlayer {
    data class State(
        val song: Song? = null,
        val queue: List<Song> = emptyList(),
        val index: Int = -1,
        val isPlaying: Boolean = false,
        val isBuffering: Boolean = false,
        /** Where the current stream came from: YouTube, an addon name, WebDAV, Navidrome; null on this device. */
        val playbackSource: String? = null,
        /** Selected encoded audio track details reported by Media3; null until track selection completes. */
        val audioCodec: String? = null,
        val audioSampleRateHz: Int? = null,
        val audioChannelCount: Int? = null,
        val audioBitrate: Int? = null,
        /** 16, 24 or 32 for lossless PCM audio; null for a lossy codec or while the format is not known. */
        val audioBitDepth: Int? = null,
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
    private val _mixing = MutableStateFlow(false)

    /** True while one song is being blended into the next (a crossfade, crossmix or saved mix). */
    val mixing: StateFlow<Boolean> = _mixing.asStateFlow()

    private var appContext: Context? = null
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
    /**
     * The short ramp on pause, resume and skip ("Fade on pause and skip"). Every way of pausing, resuming or
     * skipping ends up here: the in-app buttons, the notification, the widget, the lock screen, headsets
     * and Bluetooth (through the media session's player, see [sessionPlayerFor]) and audio focus changes.
     */
    private val fader = TransportFader(scope, object : TransportFadeHost {
        override val rampOwner: Any? get() = player
        override val isPlaying: Boolean get() = player?.isPlaying == true
        override fun fadeAllowed(): Boolean = transportFadeAllowed()
        override fun level(): Float = player?.let { currentLevel(it) } ?: 1f
        override fun setLevel(level: Float) {
            player?.volume = levelVolume(level)
        }
        override fun startPlayback() {
            player?.play()
        }
        override fun pausePlayback() {
            player?.pause()
        }
        override fun onPendingPauseChanged(pending: Boolean) {
            if (!pending) {
                // the pause is not happening after all (or something else ended it): no focus resume is owed either
                pausedByFocus = false
                resumeOnFocusGain = false
            }
            _state.update { it.copy(isPlaying = if (pending) false else player?.isPlaying == true) }
        }
        override fun onPauseCommitted() {
            persistQueue()
        }
    })

    // ---- audio focus ----
    /** The share of the full level music is lowered to when another app asks it to duck. */
    private const val DuckVolume = 0.2f
    // Focus is handled here instead of by ExoPlayer so that losing it and getting it back can fade like
    // every other pause and resume. A refused request does not stop the music (as in the video player).
    private var focusRequest: AudioFocusRequestCompat? = null
    private var hasFocus = false
    /** Playback was paused by a transient loss of focus and starts again, fading in, when it comes back. */
    private var resumeOnFocusGain = false
    /** The pause under way (or done) was caused by a focus loss, so the pause event keeps the focus request. */
    private var pausedByFocus = false
    /** Another app asked us to lower the volume; a share of the full level, eased in and out. */
    private var duckLevel = 1f
    private var duckJob: Job? = null
    /** HTTP factory shared by every player, so a standby player can be built with its own headers. */
    private var httpSourceFactory: OkHttpDataSource.Factory? = null
    /** A second player holding the next song, prepared while the current one plays. */
    private var standby: Standby? = null
    private var standbyJob: Job? = null
    /** The song whose standby player is still being prepared; null when none is. */
    private var pendingVideoId: String? = null
    /** The outgoing player while a crossfade plays; released once it has faded out. */
    private var fadingOut: ExoPlayer? = null
    private var crossfadeJob: Job? = null
    /** Crossmix song analyses, read in the background; the store is made on first use. */
    private var crossmixStore: MusicCrossmixStore? = null
    private val crossmixJobs = HashMap<String, Job>()
    /** The pair the planned blend below was made for, so it is planned once per pair. */
    private var crossmixPlanKey: String? = null
    private var crossmixPlan: MusicCrossmixPlan? = null
    /** Waits for the planned bar line, then starts the blend. */
    private var crossmixStartJob: Job? = null
    /** The saved Mix It plan for the pair, made once per pair, saved mix and set of tempo data. */
    private var mixItPlanKey: String? = null
    private var mixItPlan: MusicMixItPlan? = null
    /** Every player's Mix It effect processor, found again from the player when a saved mix is armed. */
    private val playerFx = java.util.Collections.synchronizedMap(java.util.WeakHashMap<ExoPlayer, MusicMixItAudioFx>())
    /** Keeps the outgoing player alive while its echo and reverb tails ring out after the blend. */
    private var mixTailJob: Job? = null
    /** The effects are armed this long before the window opens: the audio is processed well ahead of what is heard. */
    private const val MixItFxArmMs = 3_000L

    private fun fxOf(p: ExoPlayer?): MusicMixItAudioFx? = if (p == null) null else playerFx[p]
    /** A locked incoming tempo eases back to the listener's own speed over this many steps once the blend ends. */
    private const val MixItSpeedEaseSteps = 10
    private const val MixItSpeedEaseStepMs = 100L
    /** The planned start is armed this close to its bar line; the ticker runs every half second. */
    private const val CrossmixArmMs = 1_000L
    /** A planned start this far past its bar line is given up for the plain crossfade. */
    private const val CrossmixLateMs = 1_000L
    /** ReplayGain tags read from the current song's metadata. */
    private var replayGainTags: ReplayGainReading? = null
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
    /** Autoplay adds songs once this many or fewer are left, and waits this long after finding none. */
    private const val AUTOPLAY_RUNWAY = 2
    private const val AUTOPLAY_RETRY_MS = 60_000L

    private var listenVideoId: String? = null
    private var listenPlayedMs: Long = 0L
    private var listenSong: Song? = null
    private var listenRecorded = false
    private var lastListenTickMs: Long = 0L
    /** When playback last started or stopped; a Bluetooth connection starts it again only soon after. */
    private var lastPlayingAtMs: Long? = null
    /** Tracks that failed in a row, the one just failed included. Reset when a track plays or the user moves. */
    private var consecutiveFailures = 0
    private var streamRetryVideoId: String? = null
    private var streamRetryCount = 0
    private var streamRetryJob: Job? = null
    private var lastReadyAtMs = 0L

    /** Headers for the track currently being resolved, read when each data source is opened. */
    @Volatile
    private var currentHeaders: Map<String, String> = emptyMap()

    val mediaSession: MediaSession? get() = session
    /** False as soon as a pause has been asked for, even while its short fade-out is still running. */
    val isPlayingNow: Boolean get() = player?.isPlaying == true && !fader.pausePending

    /** Lyrics and the seek bar run at 5 Hz while the player screen is open. */
    fun setFastProgress(enabled: Boolean) {
        fastProgress = enabled
    }

    /** Refreshes the selected stream format shown by the Signal path sheet. */
    fun refreshSignalPath() {
        player?.currentTracks?.let(::updateSignalPath)
    }

    /**
     * Plays the current song from [providerId] (one of [MusicStreamResolver.providerOptionsFor]'s ids)
     * instead of the source the usual order would pick. The song is looked up again and carries on from
     * the same position, paused or playing as it was. The choice stays for the songs after it, until another source is
     * picked; a song the source has nothing for plays from the usual one.
     */
    fun forceStreamProvider(providerId: String) {
        val song = _state.value.song ?: return
        missToastedFor = null
        MusicStreamResolver.forceProvider(song.videoId, providerId)
        reloadCurrent(play = player?.playWhenReady != false)
    }

    private var missToastedFor: String? = null

    /** Says, once per song, that the source the listener picked has nothing for it. */
    private suspend fun announceMiss(miss: SourceMiss) {
        if (missToastedFor == miss.videoId) return
        missToastedFor = miss.videoId
        val app = appContext ?: return
        val text = if (miss.fallbackLabel != null) {
            org.jetbrains.compose.resources.getString(Res.string.music_source_switched, miss.label, miss.fallbackLabel)
        } else {
            org.jetbrains.compose.resources.getString(
                if (miss.lossless) Res.string.music_source_missed_lossless else Res.string.music_source_missed,
                miss.label,
            )
        }
        withContext(Dispatchers.Main) {
            android.widget.Toast.makeText(app, text, android.widget.Toast.LENGTH_LONG).show()
        }
    }

    /** Safe to call from the service and from the screens; only builds the player once. */
    @Synchronized
    fun init(context: Context) {
        if (player != null) return
        val app = context.applicationContext
        appContext = app
        MusicLibrary.init(app)
        MusicListeningStore.init(app)
        MusicTasteSignals.init(app)
        MusicLyricsOffsetStore.init(app)
        MusicLyricsTapStore.init(app)
        MusicStreamResolver.init(app)
        MusicSongCache.paused = { MusicSettings.dataSaverActive.value }
        MusicSongCache.playhead = { id ->
            _state.value.takeIf { it.song?.videoId == id && it.durationMs > 0L }?.let { it.positionMs.toFloat() / it.durationMs } ?: 0f
        }
        MusicSettings.init(app)
        MusicAutoEq.init(app)
        MusicBitPerfectUsb.init(app)
        MusicDownloads.init(app)
        MusicDiscordPresence.start()
        MusicWebDav.init(app)
        MusicScrobbler.init(app)
        MusicMixItStore.init(app)
        scope.launch {
            kotlinx.coroutines.flow.combine(
                _state.map { it.song?.videoId }.distinctUntilChanged(),
                MusicStreamResolver.missed,
            ) { playingId, miss -> miss?.takeIf { it.videoId == playingId } }
                .filterNotNull()
                .collect { announceMiss(it) }
        }
        MusicAddonRegistry.init(app)
        // source modules: their kinds are registered inside, so they work before the Modules page is ever opened
        MusicModuleHost.init(app)
        MusicNavidrome.init(app)
        MusicNavidromeSync.init(app)
        restoreQueue(app)
        restoreShuffleAndRepeat()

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
        httpSourceFactory = httpFactory

        val exoPlayer = buildPlayer(app, selector) { currentHeaders }
            .apply { addListener(playerListener) }

        player = exoPlayer
        // The audio player holds one item at a time, so ExoPlayer reports Next/Previous as
        // unavailable. The queue lives in MusicPlayer; advertise those commands to the system
        // media controls so their next/previous buttons appear (the callback below handles them).
        // The session is built with the wrapped player: every command from the notification, the lock screen,
        // headsets, Bluetooth and Android Auto reaches ExoPlayer through it (and so through the fade).
        session = MediaSession.Builder(app, sessionPlayerFor(exoPlayer))
            .setCallback(mediaSessionCallback)
            .build()
        MusicEqualizer.configure(MusicSettings.equalizerEnabled.value, MusicSettings.equalizerPreampDb.value)
        MusicEqualizer.attach(audioSessionId)
        MusicEqualizer.apply(MusicSettings.equalizerPreset.value)
        ensureTicker()
    }

    /** Plays [songs] from [startIndex]. The list becomes the up-next queue. */
    fun playQueue(songs: List<Song>, startIndex: Int = 0) {
        if (player == null) appContext?.let { init(it) }
        val playable = filterExplicit(songs.filter { it.videoId.isNotBlank() })
        if (playable.isEmpty()) {
            // Filtering is the difference between a list and an empty one: say so rather than
            // leave a Play button that appears to do nothing.
            _state.update {
                it.copy(
                    error = if (songs.isNotEmpty()) {
                        "Nothing to play: every song here is marked explicit."
                    } else {
                        it.error
                    }
                )
            }
            return
        }
        // The caller asked for songs[s] by position; after filtering the same track is somewhere
        // else in the list, so find it again rather than starting on the wrong one.
        val wanted = songs.getOrNull(startIndex)?.videoId
        resumeVideoId = null
        resumePositionMs = 0L
        topUpJob?.cancel()
        autoplayIds.clear()
        originalQueue = playable
        consecutiveFailures = 0
        val safeStart = playable.indexOfFirst { it.videoId == wanted }
            .takeIf { it >= 0 }
            ?: startIndex.coerceIn(0, playable.lastIndex)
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

    fun toggle() {
        if (player == null) appContext?.let { init(it) }
        val p = player ?: return
        when {
            // pressing again while a pause is still fading out changes its mind and fades back up
            p.isPlaying -> if (!fader.pause()) p.pause()
            p.playbackState == Player.STATE_ENDED || p.mediaItemCount == 0 -> playCurrent()
            // Stopped by an error: play() alone does nothing then. Look the track up again.
            p.playbackState == Player.STATE_IDLE -> reloadCurrent(play = true)
            else -> if (!fader.resume()) {
                ensureAudible(p)
                p.play()
            }
        }
    }

    /** Called when a Bluetooth audio device (headphones, a car) connects. Plays again only when the rule allows it. */
    fun onBluetoothAudioConnected() {
        val wanted = shouldResumeOnBluetooth(
            enabled = MusicSettings.resumeOnBluetooth.value,
            lastPlayingAtMs = lastPlayingAtMs,
            nowMs = System.currentTimeMillis(),
            currentlyPlaying = isPlayingNow,
            hasQueue = _state.value.queue.isNotEmpty()
        )
        if (wanted) toggle()
    }

    /** Moves past a track that failed, if the Skip setting and the failure count allow it. False means show the error. */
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

    // ---- fade on pause and skip ----

    /** A pause, resume or skip fades over this long. */
    private const val TransportFadeMs = TransportFader.DEFAULT_FADE_MS

    /** Pause and skip ramps run on the normal output only, and never over another fade or a crossfade. */
    private fun transportFadeAllowed(): Boolean =
        MusicSettings.fadeOnTransport.value &&
            fadeJob?.isActive != true && crossfadeJob?.isActive != true &&
            !isDirectOutput()

    private fun isDirectOutput(): Boolean =
        MusicSettings.bitPerfectUsb.value || MusicBitPerfectUsb.state.value.active

    /** Ends any pause, resume or skip ramp. The level is not touched: the caller puts it back where it needs it. */
    private fun cancelTransportFade() {
        fader.cancel()
    }

    /** The level [p] is at now, as a share of its full volume. */
    private fun currentLevel(p: ExoPlayer): Float {
        val full = levelVolume(1f)
        return if (full <= 0f) 1f else (p.volume / full).coerceIn(0f, 1f)
    }

    /** A paused player whose volume was left low by an interrupted fade comes back at full level. */
    private fun ensureAudible(p: ExoPlayer) {
        if (fader.isRamping || fadeJob?.isActive == true || crossfadeJob?.isActive == true) return
        p.volume = levelVolume(1f)
    }

    /**
     * Fades the playing song out, then runs [action] (the skip itself). The next song then starts from
     * silence. Returns false when nothing is playing or fading is off, and the caller runs [action]
     * straight away. A second skip during the fade does not wait for it.
     */
    private fun fadeOutThen(action: () -> Unit): Boolean = fader.fadeOutThen(action)

    /**
     * Stops audio without throwing away the queue. Canceling an in-flight resolve matters:
     * without it, leaving the app while a track is buffering would still start playback when
     * the stream comes back.
     */
    fun pause() {
        resolutionJob?.cancel()
        prefetchJob?.cancel()
        fadeJob?.cancel()
        fadeOutStarted = false
        cancelTransportFade()
        cancelCrossfade()
        // a hard pause (a video takes over, say): no focus resume is owed afterwards
        resumeOnFocusGain = false
        pausedByFocus = false
        player?.volume = levelVolume(1f)
        player?.pause()
        abandonFocus()
        _state.update { it.copy(isBuffering = false, isPlaying = false) }
        persistQueue()
    }

    fun next(auto: Boolean = false) {
        NpSkip.direction = 1
        if (!auto) consecutiveFailures = 0
        // A skip fades the song out first (when "Fade on pause and skip" is on); a song ending on its own does not.
        if (!auto && _state.value.queue.isNotEmpty() && fadeOutThen { advance(auto = false) }) return
        advance(auto)
    }

    private fun advance(auto: Boolean) {
        val current = _state.value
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
        NpSkip.direction = -1
        consecutiveFailures = 0
        val p = player
        if (backStartsOver()) {
            startOver()
            return
        }
        val current = _state.value
        if (current.queue.isEmpty()) return
        if (current.index > 0) {
            if (fadeOutThen { goBack() }) return
            goBack()
        } else {
            p?.seekTo(0)
        }
    }

    /** Whether going back now starts the playing song over instead: it does once the song is past its opening seconds. */
    fun backStartsOver(): Boolean = (player?.currentPosition ?: 0L) > 3_000L

    fun startOver() {
        player?.seekTo(0)
        persistQueue()
    }

    /** Goes to the song before this one, for a swipe that has already brought its cover in. */
    fun previousSong() {
        if (_state.value.index <= 0) {
            previous()
            return
        }
        NpSkip.direction = -1
        consecutiveFailures = 0
        if (fadeOutThen { goBack() }) return
        goBack()
    }

    private fun goBack() {
        if (_state.value.index <= 0) return
        _state.update { it.copy(index = it.index - 1) }
        playCurrent()
    }

    /**
     * Jumps to a track already in the queue, optionally starting at [startPositionMs].
     * Used when a music video hands playback back to the audio player at the same moment.
     */
    fun jumpTo(index: Int, startPositionMs: Long = 0L) {
        val current = _state.value
        if (index !in current.queue.indices) return
        // Jumping from the queue is a skip too; a hand-back from a music video has a position to keep and starts at once.
        if (startPositionMs <= 0L && fadeOutThen { jumpNow(index, 0L) }) return
        jumpNow(index, startPositionMs)
    }

    private fun jumpNow(index: Int, startPositionMs: Long) {
        val current = _state.value
        if (index !in current.queue.indices) return
        val song = current.queue[index]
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
    fun selectPaused(index: Int) {
        val current = _state.value
        if (index !in current.queue.indices) return
        val song = current.queue[index]
        resolutionJob?.cancel()
        prefetchJob?.cancel()
        videoJob?.cancel()
        cancelCrossfade()
        releaseStandby()
        // a skip or pause still fading out must not carry on over the video
        fadeJob?.cancel()
        fadeOutStarted = false
        cancelTransportFade()
        player?.volume = levelVolume(1f)
        runCatching { player?.stop() }
        resumeOnFocusGain = false
        pausedByFocus = false
        abandonFocus()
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
    fun enqueue(song: Song): QueueAddResult {
        if (song.videoId.isBlank()) return QueueAddResult.INVALID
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

    /**
     * Puts a song right after the one that is playing. A copy of it already further down the queue moves up, and
     * with nothing queued the song just starts.
     */
    fun playNext(song: Song): QueueAddResult {
        if (song.videoId.isBlank()) return QueueAddResult.INVALID
        if (player == null) appContext?.let { init(it) }
        val current = _state.value
        if (current.queue.isEmpty() || current.index !in current.queue.indices) {
            playQueue(listOf(song))
            return QueueAddResult.STARTED
        }
        val playing = current.queue[current.index]
        if (playing.videoId == song.videoId) return QueueAddResult.ALREADY_QUEUED
        val without = current.queue.filter { it.videoId != song.videoId }
        val at = without.indexOfFirst { it.videoId == playing.videoId }
        if (at < 0) return QueueAddResult.INVALID
        val queue = without.toMutableList().apply { add(at + 1, song) }
        _state.update { it.copy(queue = queue, index = at) }
        originalQueue = if (originalQueue.isEmpty()) queue else originalQueue.filter { it.videoId != song.videoId } + song
        persistQueue()
        prefetchNext()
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
     * Moves an upcoming track to another place in the queue. Both positions count from the first
     * upcoming track, the same order [State.upNext] lists them in. The playing track stays put.
     */
    fun moveUpcoming(from: Int, to: Int): Boolean {
        val current = _state.value
        val base = current.index + 1
        val a = base + from
        val b = base + to
        if (from < 0 || to < 0 || a == b || a !in current.queue.indices || b !in current.queue.indices) {
            return false
        }
        val queue = current.queue.toMutableList().apply { add(b, removeAt(a)) }
        _state.update { it.copy(queue = queue) }
        if (originalQueue == current.queue) originalQueue = queue
        persistQueue()
        // The next song may have changed, so get the right one ready.
        prefetchNext()
        return true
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
        rememberShuffleRepeatChoice()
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
        rememberShuffleRepeatChoice()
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
            rememberShuffleRepeatChoice()
            return
        }
        if (enabled == current.shuffle) return
        if (enabled) {
            val source = filterExplicit(originalQueue.ifEmpty { current.queue })
            val rest = source.filterNot { it.videoId == song.videoId }.shuffled()
            _state.update {
                it.copy(shuffle = true, queue = listOf(song) + rest, index = 0)
            }
        } else {
            val restored = filterExplicit(originalQueue.ifEmpty { current.queue })
            val at = restored.indexOfFirst { it.videoId == song.videoId }.coerceAtLeast(0)
            _state.update {
                it.copy(shuffle = false, queue = restored, index = at)
            }
        }
        rememberShuffleRepeatChoice()
        prefetchNext()
        persistQueue()
    }

    fun setAudioQuality(quality: MusicAudioQuality) {
        MusicSettings.setAudioQuality(quality)
        applyAudioQuality(quality)
    }

    fun setBitPerfectUsbEnabled(enabled: Boolean) {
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

    fun setAutoplay(enabled: Boolean) {
        MusicSettings.setAutoplay(enabled)
        if (enabled) topUpQueue() else dropUpcomingAutoplay()
    }

    fun setSkipSilence(enabled: Boolean) {
        MusicSettings.setSkipSilence(enabled)
        player?.setSkipSilenceEnabled(enabled)
        if (MusicSettings.bitPerfectUsb.value && _state.value.song != null) playCurrent()
    }

    internal fun setSpeedSound(sound: MusicSpeedSound) {
        val hadReverb = MusicSettings.speedSound.value.reverb
        MusicSettings.setSpeedSound(sound)
        player?.playbackParameters = listenerParameters()
        // direct USB output skips every effect and leaves by itself for a new speed or pitch, but not for the reverb
        if (sound.reverb && !hadReverb && sound.speed == 1f && sound.pitch == 1f &&
            MusicBitPerfectUsb.state.value.active && _state.value.song != null
        ) {
            playCurrent()
        }
    }

    /** The speed and pitch the listener chose. */
    private fun listenerParameters(): PlaybackParameters =
        MusicSettings.speedSound.value.let { PlaybackParameters(it.speed, it.pitch) }

    fun setFadeSeconds(seconds: Int) {
        MusicSettings.setFadeSeconds(seconds)
        fadeJob?.cancel()
        fadeOutStarted = false
        player?.volume = levelVolume(1f)
    }

    /** 0 turns crossfade off; otherwise the next song is blended in over the last [seconds]. */
    fun setCrossfadeSeconds(seconds: Int) {
        MusicSettings.setCrossfadeSeconds(seconds)
        // a crossfade needs the next song loaded in a second player; the mode may have changed too
        if (player != null) prefetchNext()
    }

    /**
     * Picks how a song hands over to the next. The mode's settings are written together, then the
     * player is brought in line: fades stop, crossmix analysis starts or stops, and the next song is
     * kept ready (Fade, Crossmix, Gapless) or not (Off).
     */
    fun setTransitionMode(mode: MusicTransitionMode) {
        MusicSettings.setTransitionMode(mode)
        fadeJob?.cancel()
        fadeOutStarted = false
        cancelCrossmixStart()
        if (!MusicSettings.crossmixEnabled.value) {
            crossmixJobs.values.forEach { it.cancel() }
            crossmixJobs.clear()
        }
        if (crossfadeJob?.isActive != true) player?.volume = levelVolume(1f)
        if (player != null) prefetchNext()
    }

    /** How long a crossmix blend lasts: 0 leaves it to the style and the songs, otherwise 4 to 24 seconds. */
    fun setCrossmixLengthSeconds(seconds: Int) {
        MusicSettings.setCrossmixLengthSeconds(seconds)
        cancelCrossmixStart()
    }

    fun setCrossmixMatchBeat(enabled: Boolean) {
        MusicSettings.setCrossmixMatchBeat(enabled)
        cancelCrossmixStart()
    }

    fun setCrossmixCloseOnly(enabled: Boolean) {
        MusicSettings.setCrossmixCloseOnly(enabled)
        cancelCrossmixStart()
    }

    /** Turns the 0.4 second ramp on pause, resume and skip on or off. */
    fun setFadeOnTransport(enabled: Boolean) {
        MusicSettings.setFadeOnTransport(enabled)
        if (!enabled) {
            // a ramp already under way ends where it is: put the level back
            cancelTransportFade()
            if (crossfadeJob?.isActive != true && fadeJob?.isActive != true) player?.volume = levelVolume(1f)
        }
    }

    /** Switches the equalizer and the preamp on or off. Off leaves the sound untouched by either. */
    fun setEqualizerEnabled(enabled: Boolean) {
        MusicSettings.setEqualizerEnabled(enabled)
        MusicEqualizer.setEnabled(enabled)
        refreshVolume()
    }

    /** The preamp in dB, -12 to +12: a boost goes through the loudness enhancer, a cut through the player volume. */
    fun setEqualizerPreampDb(db: Int) {
        MusicSettings.setEqualizerPreampDb(db)
        MusicEqualizer.setPreampDb(MusicSettings.equalizerPreampDb.value)
        refreshVolume()
    }

    /**
     * Plays the end of the current song into the next one with the chosen transition, so it can be
     * heard. The current song jumps to just before its end (about 4 seconds before the blend starts)
     * and the queue then moves on to the next song as it would on its own.
     */
    fun previewTransition(): MusicTransitionPreview {
        val p = player ?: return MusicTransitionPreview.NOTHING_PLAYING
        val state = _state.value
        if (state.song == null || p.mediaItemCount == 0 || p.playbackState == Player.STATE_IDLE ||
            p.playbackState == Player.STATE_ENDED
        ) {
            return MusicTransitionPreview.NOTHING_PLAYING
        }
        val nextIndex = nextQueueIndex(state) ?: return MusicTransitionPreview.NO_NEXT
        val duration = p.duration.takeIf { it > 0L } ?: return MusicTransitionPreview.NOT_READY
        val lead = 4_000L
        val mode = MusicSettings.transitionMode.value
        val target: Long = when (mode) {
            MusicTransitionMode.GAPLESS, MusicTransitionMode.OFF -> duration - 6_000L
            MusicTransitionMode.FADE, MusicTransitionMode.CROSSMIX -> {
                if (!standbyAllowed()) return MusicTransitionPreview.UNAVAILABLE
                if (!MusicSettings.preloadNext.value) return MusicTransitionPreview.NEEDS_PRELOAD
                val ready = standby
                if (ready == null || ready.song.videoId != state.queue[nextIndex].videoId ||
                    ready.player.playbackState != Player.STATE_READY || ready.player.playerError != null
                ) {
                    return MusicTransitionPreview.NOT_READY
                }
                val currentSong = state.queue.getOrNull(state.index)
                val plan = if (mode == MusicTransitionMode.CROSSMIX && currentSong != null) {
                    crossmixPlanFor(p, currentSong, ready)
                } else {
                    null
                }
                if (mode == MusicTransitionMode.CROSSMIX && plan == null) {
                    // Both songs must be read before crossmix can say it cannot blend them; until then wait.
                    val store = appContext?.let { crossmixStore(it) }
                    val analysed = currentSong != null && store != null &&
                        store.inMemory(currentSong.videoId) != null &&
                        store.inMemory(ready.song.videoId) != null
                    if (!analysed) return MusicTransitionPreview.NOT_READY
                }
                if (plan != null) {
                    plan.outStartMs - lead
                } else {
                    val fadeMs = effectiveFadeSeconds() * 1000L
                    if (fadeMs <= 0L) return MusicTransitionPreview.NOT_READY
                    if (duration < fadeMs * 2) return MusicTransitionPreview.TOO_SHORT
                    duration - fadeMs - lead
                }
            }
        }
        fadeJob?.cancel()
        fadeOutStarted = false
        cancelTransportFade()
        val position = target.coerceIn(0L, (duration - 1_000L).coerceAtLeast(0L))
        p.seekTo(position)
        _state.update { it.copy(positionMs = position) }
        // the ramps above were cancelled where they stood: the level goes back whether or not it was playing
        p.volume = levelVolume(1f)
        if (!p.isPlaying) p.play()
        return MusicTransitionPreview.STARTED
    }

    fun setReplayGainMode(mode: MusicReplayGainMode) {
        MusicSettings.setReplayGainMode(mode)
        refreshVolume()
    }

    fun setReplayGainPreampDb(db: Int) {
        MusicSettings.setReplayGainPreampDb(db)
        refreshVolume()
    }

    /** Turning this off drops any next song already loaded; turning it on loads the next one now. */
    fun setPreloadNext(enabled: Boolean) {
        MusicSettings.setPreloadNext(enabled)
        if (!enabled) releaseStandby() else if (player != null) prefetchNext()
    }

    /** Turning crossmix on starts analysing the song that is playing; off drops any planned blend. */
    fun setCrossmixEnabled(enabled: Boolean) {
        MusicSettings.setCrossmixEnabled(enabled)
        if (enabled) {
            startCurrentCrossmixAnalysis()
        } else {
            cancelCrossmixStart()
            crossmixJobs.values.forEach { it.cancel() }
            crossmixJobs.clear()
        }
        // the mode may have moved to or from Off, which decides whether the next song is kept ready
        if (player != null) prefetchNext()
    }

    fun setCrossmixStyle(style: MusicCrossmixStyle) {
        MusicSettings.setCrossmixStyle(style)
        // a blend already waiting for its bar line was planned with the old length
        cancelCrossmixStart()
    }

    fun setEqualizerPreset(preset: MusicEqualizerPreset) {
        // Choosing a preset replaces any AutoEq headphone correction.
        MusicAutoEq.removeProfile()
        MusicSettings.setEqualizerPreset(preset)
        MusicEqualizer.apply(preset)
        if (MusicSettings.bitPerfectUsb.value && _state.value.song != null) playCurrent()
    }

    /** [minutes] null or zero clears the timer; otherwise playback pauses when it expires. */
    fun setSleepTimer(minutes: Int?) {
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

    // ---- autoplay: songs lined up before the queue runs out ----

    private var topUpJob: Job? = null
    private var topUpRetryAt = 0L
    /** Songs autoplay added to this queue, as opposed to the ones the listener picked. */
    private val autoplayIds = HashSet<String>()

    /**
     * Lines up more songs when only a couple are left, so the music carries on without a gap and Up next shows what is
     * coming. They grow from the song playing now. Repeat and the Autoplay switch both hold it back.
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
            val added = filterExplicit(more).filter { it.videoId !in queued }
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
        val slot = MusicAccountData.slot.value
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                YtMusicRepository.radio(seed.videoId)
            }
            // asked for by an account that is no longer in use
            if (MusicAccountData.slot.value != slot) return@launch
            // When autoplay finds no radio, keep going with the listener's own songs by the same artists.
            fun library(): List<Song> = if (fallbackToLibrary) {
                MusicCurator.libraryAutoplayFallback(seed, setOf(seed.videoId))
            } else {
                emptyList()
            }
            result.fold(
                onSuccess = { found ->
                    val songs = if (fallbackToLibrary) {
                        MusicCurator.autoplayPicks(found, _state.value.queue, emptySet(), MusicTasteSignals.blocked())
                    } else {
                        found.withoutRepeats(found.firstOrNull())
                    }
                    if (songs.isEmpty()) {
                        val fallback = library()
                        if (fallback.isNotEmpty()) {
                            playQueue(fallback, 0)
                        } else {
                            _state.update { it.copy(error = "No radio tracks were found.") }
                        }
                    } else {
                        playQueue(songs, 0)
                    }
                },
                onFailure = { error ->
                    val fallback = library()
                    if (fallback.isNotEmpty()) {
                        playQueue(fallback, 0)
                    } else {
                        _state.update {
                            it.copy(error = error.message ?: "Couldn't start the radio.")
                        }
                    }
                }
            )
        }
    }

    /** Looks up the official video for the current track once Now Playing is open. */
    fun prepareVideoForCurrentTrack() {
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
    fun videoStartPositionMs(): Long {
        val current = _state.value
        val song = current.song ?: return 0L
        val video = resolvedVideoSong ?: return current.positionMs
        val map = YtMusicRepository.versionTimeMap(song.videoId, video.videoId)
        return map?.map(current.positionMs) ?: current.positionMs
    }

    /**
     * Where the given video should be this instant: the song's live place (read from the player, not from the
     * half-second state) moved onto the video's own timeline when the video is another cut of the song.
     */
    fun videoPositionNowMs(videoId: String): Long {
        val live = livePositionMs()
        val song = _state.value.song ?: return live
        if (song.videoId == videoId) return live
        return YtMusicRepository.versionTimeMap(song.videoId, videoId)?.map(live) ?: live
    }

    /** Maps a music video's playhead back onto the song's audio stream. */
    fun audioPositionForVideo(videoId: String, videoPositionMs: Long): Long {
        val audio = _state.value.song ?: return videoPositionMs.coerceAtLeast(0L)
        val map = YtMusicRepository.versionTimeMap(videoId, audio.videoId)
            ?: return videoPositionMs.coerceAtLeast(0L)
        return map.map(videoPositionMs.coerceAtLeast(0L))
    }

    fun stop() {
        resolutionJob?.cancel()
        prefetchJob?.cancel()
        videoJob?.cancel()
        fadeJob?.cancel()
        fadeOutStarted = false
        cancelTransportFade()
        cancelCrossfade()
        releaseStandby()
        MusicSongCache.stop()
        sleepTimerEndsAt = null
        player?.volume = levelVolume(1f)
        player?.stop()
        player?.clearMediaItems()
        resumeOnFocusGain = false
        pausedByFocus = false
        abandonFocus()
        _state.value = State()
        persistQueue()
    }

    fun release() {
        persistQueue()
        resolutionJob?.cancel()
        prefetchJob?.cancel()
        videoJob?.cancel()
        tickerJob?.cancel()
        fadeJob?.cancel()
        cancelTransportFade()
        cancelCrossfade()
        releaseStandby()
        duckJob?.cancel()
        duckJob = null
        duckLevel = 1f
        resumeOnFocusGain = false
        pausedByFocus = false
        abandonFocus()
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
        _state.value = State()
    }

    // ---- playback ----

    private fun playCurrent() {
        val queuedSong = _state.value.queue.getOrNull(_state.value.index) ?: return
        val p = player ?: return
        // A music video that has a song version plays as that song. A version looked up before is swapped in
        // at once; one not looked up yet is found first (a few seconds at most), then this runs again.
        val song = cachedSongVersion(queuedSong)
        if (wantsSongVersion(song) && songVersionTried.add(song.videoId)) {
            lookUpSongVersionThenPlay(song, p)
            return
        }
        val paused = startPaused
        startPaused = false
        val reloading = reloadingCurrent
        reloadingCurrent = false
        // the song-specific pick is dropped once the song moves on; the source last picked stays for the next songs
        MusicStreamResolver.releaseForcedExcept(song.videoId)
        MusicSongCache.songChanged(song.videoId)
        activeSourceBypassesQualityCeiling = false
        MusicBitPerfectUsb.setSourceLossless(false)
        applyAudioQuality(MusicSettings.audioQuality.value)
        resetListenTracking(song)
        topUpQueue()
        videoJob?.cancel()
        resolvedVideoSong = null
        videoPreparedFor = null
        if (resumeVideoId != null && resumeVideoId != song.videoId) {
            resumeVideoId = null
            resumePositionMs = 0L
        }
        resolutionJob?.cancel()
        prefetchJob?.cancel()
        standbyJob?.cancel()
        standbyJob = null
        pendingVideoId = null
        cancelCrossfade()
        // A pause or skip still fading out must not carry on over the song being started (it would pause
        // it or skip past it). Whether this start fades in from silence is kept: a skip decided that.
        fader.cancel(keepSkipRampIn = true)
        replayGainTags = null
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
                    audioBitDepth = null,
                    positionMs = if (resumeVideoId == song.videoId) resumePositionMs else 0L,
                    durationMs = song.durationMillis(),
                    error = null,
                    videoAvailable = false,
                    videoLoading = false,
                    videoSong = null
                )
            }
            persistQueue()
            // A song that was already loaded in the standby player starts without a lookup.
            val preloaded = takeStandby(song, reloading)
            if (preloaded != null) {
                val outgoing = p
                promoteStandby(preloaded)
                runCatching { outgoing.release() }
                val incoming = preloaded.player
                applyResumePosition(incoming, song)
                if (paused) {
                    loadPaused(incoming)
                } else {
                    incoming.play()
                    startFadeIn()
                    notePlayed(song)
                }
                _state.update {
                    it.copy(
                        isBuffering = incoming.playbackState == Player.STATE_BUFFERING,
                        playbackSource = sourceLabel(song, preloaded.stream),
                    )
                }
                prefetchNext()
                return@launch
            }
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
                if (paused) loadPaused(p) else {
                    p.play()
                    if (reloading) p.volume = levelVolume(1f) else startFadeIn()
                    if (!reloading) notePlayed(song)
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
                if (paused) loadPaused(p) else {
                    p.play()
                    if (reloading) p.volume = levelVolume(1f) else startFadeIn()
                    if (!reloading) notePlayed(song)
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
                    p.setMediaItem(song.toMediaItem(stream.url, stream.mimeType, MusicCachedSongs.cacheKeyFor(song.videoId, stream.sourceName, stream.mimeType)))
                    p.prepare()
                    applyResumePosition(p, song)
                    if (paused) loadPaused(p) else {
                        p.play()
                        if (reloading) p.volume = levelVolume(1f) else startFadeIn()
                        if (!reloading) notePlayed(song)
                    }
                    _state.update { it.copy(isBuffering = false, playbackSource = sourceLabel(song, stream)) }
                    prefetchNext()
                },
                onFailure = { error ->
                    val original = songVersionOrigin.remove(song.videoId)
                    val cached = MusicCachedSongs.cachedMediaItem(song)
                    val elsewhere = if (cached == null && MusicAddonRegistry.isAddonTrack(song.videoId)) sameSongElsewhere(song) else null
                    if (elsewhere != null && _state.value.queue.none { it.videoId == elsewhere.videoId }) {
                        // the addon lists it but cannot play it: the same song from where it can be had
                        MusicTrace.note("lookup", "addon track without a stream, playing ${elsewhere.videoId} instead")
                        swapQueueSong(song.videoId, elsewhere)
                        startPaused = paused
                        reloadingCurrent = reloading
                        playCurrent()
                        return@fold
                    }
                    if (cached != null) {
                        // No stream could be had (no connection): a song whole in the stream cache plays from there.
                        activeSourceBypassesQualityCeiling = true
                        applyAudioQuality(MusicSettings.audioQuality.value)
                        currentHeaders = emptyMap()
                        appContext?.let { MusicPlaybackService.start(it) }
                        p.setMediaItem(cached)
                        p.prepare()
                        applyResumePosition(p, song)
                        if (paused) loadPaused(p) else {
                            p.play()
                            if (reloading) p.volume = levelVolume(1f) else startFadeIn()
                            if (!reloading) notePlayed(song)
                        }
                        _state.update { it.copy(isBuffering = false, playbackSource = sourceLabel(song)) }
                    } else if (original != null && original.videoId != song.videoId) {
                        // the song version gave no stream: play the music video it replaced instead
                        songVersionBlocked.add(original.videoId)
                        swapQueueSong(song.videoId, original)
                        playCurrent()
                    } else {
                        // nothing is going to fade in: a skip's silence must not be left behind
                        fader.clearSkipRampIn()
                        p.volume = levelVolume(1f)
                        // A track that fails to load while paused stays put; otherwise move on to the next song.
                        if (paused || !skipFailedTrack()) _state.update {
                            it.copy(
                                isBuffering = false,
                                isPlaying = false,
                                error = error.message ?: "This track couldn't be played."
                            )
                        }
                    }
                }
            )
        }
    }

    /** A track loaded without starting it (a reload while paused): it stays at full level and nothing is owed a fade-in. */
    private fun loadPaused(p: ExoPlayer) {
        p.playWhenReady = false
        fader.clearSkipRampIn()
        p.volume = levelVolume(1f)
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
     *
     * Source modules (web services the listener added as modules) slot in around that, in the
     * listener's module order and never ahead of downloads or local files, which are played before
     * this runs: a module that asks to go first goes before Monochrome and the add-ons; the others
     * go with the add-ons, or only once YouTube has failed. Each module call is held to 12 seconds
     * and a module that fails is skipped.
     */
    private suspend fun resolveTrackStream(song: Song): Result<ResolvedMusicStream> =
        withContext(Dispatchers.IO) {
            // A source picked in Stream Info for this song comes before everything else; with none picked
            // (or when it has nothing) this is null and the usual order below applies.
            MusicStreamResolver.resolveForced(song)?.let { return@withContext Result.success(it) }
            MusicModuleSources.resolve(song, MusicModuleSources.FIRST)?.let { return@withContext Result.success(it) }
            // Lossless from Monochrome first, when the listener turned it on; any miss falls through. Monochrome gets a
            // few seconds, and if it has not answered within one and a half, YouTube's lookup starts beside it so a
            // song Monochrome cannot give quickly starts as soon as YouTube answers.
            val earlyYoutube = java.util.concurrent.atomic.AtomicReference<kotlinx.coroutines.Deferred<Result<ResolvedMusicStream>>?>(null)
            if (MusicMonochrome.enabled && !song.isVideo && !MusicAddonRegistry.isAddonTrack(song.videoId)) {
                val lossless = withTimeoutOrNull(6_000L) {
                    val early = launch {
                        kotlinx.coroutines.delay(1_500L)
                        earlyYoutube.set(scope.async(Dispatchers.IO) { lookUpYouTube(song) })
                    }
                    try {
                        MusicStreamResolver.resolveLossless(song)
                    } finally {
                        early.cancel()
                    }
                }
                if (lossless != null) {
                    earlyYoutube.get()?.cancel()
                    return@withContext Result.success(lossless)
                }
            }
            if (!MusicSettings.preferAddonSources.value ||
                song.isVideo ||
                MusicAddonRegistry.isAddonTrack(song.videoId)
            ) {
                val youtube = earlyYoutube.get()?.await() ?: lookUpYouTube(song)
                return@withContext fromModulesAfterYouTube(song, youtube, triedWithAddons = false)
            }
            // Keep both lookups on the player's scope: cancelling a slow addon search must not
            // make the playback coroutine wait for its blocking HTTP call to unwind.
            val youtube = earlyYoutube.get() ?: scope.async(Dispatchers.IO) { lookUpYouTube(song) }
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
                // the modules that sit with the add-ons, before YouTube is waited for
                val viaModule = MusicModuleSources.resolve(song, MusicModuleSources.WITH_ADDONS)
                if (viaModule != null) {
                    youtube.cancel()
                    Result.success(viaModule)
                } else {
                    fromModulesAfterYouTube(song, youtube.await(), triedWithAddons = true)
                }
            }
        }

    /** The song's stream from where it lives, asked for more than once while that can help. */
    private suspend fun lookUpYouTube(song: Song): Result<ResolvedMusicStream> = try {
        Result.success(
            MusicStreamResolver.resolvePatiently(song.videoId) { !hasNetwork() || MusicCachedSongs.isWhole(song.videoId) }
        )
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (failed: Exception) {
        Result.failure(failed)
    }

    /** YouTube had no stream: the source modules that wait for that get their turn; otherwise the failure stands. */
    private suspend fun fromModulesAfterYouTube(
        song: Song,
        youtube: Result<ResolvedMusicStream>,
        triedWithAddons: Boolean,
    ): Result<ResolvedMusicStream> {
        if (youtube.isSuccess) return youtube
        val placements = if (triedWithAddons) MusicModuleSources.ONLY_FALLBACK else MusicModuleSources.WITH_ADDONS_OR_FALLBACK
        MusicModuleSources.resolve(song, placements)?.let { return Result.success(it) }
        return otherCopyStream(song) ?: youtube
    }

    /**
     * YouTube gave no stream for this upload, but the same song often has another one that does: the music video for
     * a song, the album version for a video. It is looked up and played from here, under the song's own id.
     */
    private suspend fun otherCopyStream(song: Song): Result<ResolvedMusicStream>? {
        if (song.localUri != null || MusicAddonRegistry.isAddonTrack(song.videoId)) return null
        val other = withTimeoutOrNull(8_000L) {
            runCatching { if (song.isVideo) YtMusicRepository.resolveAudio(song) else YtMusicRepository.resolveVideo(song) }.getOrNull()
        } ?: return null
        if (other.videoId == song.videoId || other.videoId.isBlank()) return null
        // a video that runs far longer or shorter than the song is fine to watch, not to hear in its place
        if (!song.isVideo && !TrackMatcher.closeInLength(song, other)) return null
        val stream = runCatching { MusicStreamResolver.resolve(other.videoId) }.getOrNull() ?: return null
        Log.i("MusicPlayer", "no stream for ${song.videoId}; playing the copy ${other.videoId}")
        return Result.success(stream.copy(videoId = song.videoId))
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
            val rampIn = fader.consumeSkipRampIn()
            if (rampIn && MusicSettings.fadeOnTransport.value && !isDirectOutput()) {
                // a skip faded the last song out, so this one comes up from silence too
                fader.rampInFromSilence()
            } else {
                fader.cancel()
                p.volume = levelVolume(1f)
            }
            return
        }
        fader.clearSkipRampIn()
        fader.cancel()
        p.volume = 0f
        fadeJob = scope.launch {
            val steps = seconds * 20
            for (step in 0..steps) {
                player?.volume = levelVolume(step / steps.toFloat())
                delay(50L)
            }
            player?.volume = levelVolume(1f)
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
            p.volume = levelVolume(1f)
            return
        }
        if (!fadeOutStarted && remaining in 1..window) {
            fadeOutStarted = true
            fadeJob?.cancel()
            fadeJob = scope.launch {
                val steps = (remaining / 50L).toInt().coerceAtLeast(1)
                for (step in steps downTo 0) {
                    player?.volume = levelVolume(step / steps.toFloat())
                    delay(50L)
                }
            }
        }
    }

    /**
     * The length of the plain fade between songs, in seconds. With crossmix on, a pair it cannot blend (not
     * analysed, tempos too far apart with "Only when songs are close", no bar to start on) gets this
     * fade, at the Fade length if one is set and [MusicSettings.DEFAULT_FADE_SECONDS] otherwise.
     */
    private fun effectiveFadeSeconds(): Int {
        val seconds = MusicSettings.crossfadeSeconds.value
        return when {
            seconds > 0 -> seconds
            MusicSettings.crossmixEnabled.value -> MusicSettings.DEFAULT_FADE_SECONDS
            else -> 0
        }
    }

    /**
     * Starts the crossfade once the current song is in its last [effectiveFadeSeconds] and the next
     * song is loaded. When it is not possible, nothing happens here and the song ends as before.
     */
    private fun maybeCrossfade() {
        logMixSnapshot()
        // a mix the listener saved for this very pair beats the generic crossmix and crossfade
        if (maybeMixIt()) return
        if (MusicSettings.crossmixEnabled.value && maybeCrossmix()) return
        val crossfadeMs = effectiveFadeSeconds() * 1000L
        if (crossfadeMs <= 0L || crossfadeJob?.isActive == true) return
        val outgoing = player ?: return
        if (!outgoing.isPlaying) return
        val duration = outgoing.duration
        if (duration <= 0L || duration < crossfadeMs * 2) return
        val remaining = duration - outgoing.currentPosition
        if (remaining > crossfadeMs || remaining < 500L) return
        if (_state.value.repeatMode == RepeatMode.ONE) return
        val nextIndex = nextQueueIndex(_state.value) ?: return
        val next = _state.value.queue[nextIndex]
        val ready = standby ?: return
        if (ready.song.videoId != next.videoId) return
        if (ready.player.playbackState != Player.STATE_READY || ready.player.playerError != null) return
        if (!standbyAllowed()) return
        beginCrossfade(ready, remaining.coerceAtMost(crossfadeMs), nextIndex)
    }

    private var mixSnapshotFor: String? = null

    /**
     * Writes one line to the log, once per song, when it is in its last eight seconds: what the player has ready for the
     * blend into the next one (the preloaded player, the beat analyses, the settings), so a song that goes on without
     * blending can be explained from the log.
     */
    private fun logMixSnapshot() {
        val p = player ?: return
        val duration = p.duration
        if (duration <= 0L) return
        val remaining = duration - p.currentPosition
        val state = _state.value
        val current = state.queue.getOrNull(state.index) ?: return
        if (remaining > 8_000L || mixSnapshotFor == current.videoId) return
        mixSnapshotFor = current.videoId
        val next = nextQueueIndex(state)?.let { state.queue[it] }
        val ready = standby
        val store = appContext?.let { crossmixStore(it) }
        android.util.Log.i(
            "MusicMix",
            "window song=${current.videoId} next=${next?.videoId} remainingMs=$remaining durationMs=$duration " +
                "mode=${MusicSettings.transitionMode.value} crossmix=${MusicSettings.crossmixEnabled.value} " +
                "preload=${MusicSettings.preloadNext.value} standby=${ready?.song?.videoId} " +
                "standbyState=${ready?.player?.playbackState} standbyError=${ready?.player?.playerError != null} " +
                "analysedNow=${store?.inMemory(current.videoId) != null} " +
                "analysedNext=${next?.let { store?.inMemory(it.videoId) != null }} repeat=${state.repeatMode} " +
                "fadeMs=${effectiveFadeSeconds() * 1000L} standbyAllowed=${standbyAllowed()} " +
                "mixing=${_mixing.value} fadeRamping=${fader.isRamping}"
        )
    }

    /**
     * Blends [next] in over [rampMs]. The standby player becomes the playing one at once, and the
     * outgoing player fades out and is released when the ramp ends.
     */
    private fun beginCrossfade(
        next: Standby,
        rampMs: Long,
        nextIndex: Int,
        startMs: Long = 0L,
        speed: Float = 1f,
        equalPower: Boolean = false,
        mix: MusicMixItPlan? = null,
    ) {
        val outgoing = player ?: return
        android.util.Log.i("MusicMix", "blend begins into ${next.song.videoId} rampMs=$rampMs startMs=$startMs speed=$speed")
        val outgoingGain = currentLevelGain()
        fadeJob?.cancel()
        fadeOutStarted = false
        outgoing.removeListener(playerListener)
        standby = null
        promoteStandby(next)
        // the plan in hand is passed in [mix]; the cached one is for the pair that has just been played
        mixItPlanKey = null
        mixItPlan = null
        val incoming = next.player
        val incomingGain = currentLevelGain()
        // A side that the audio processor shapes keeps its volume and the effects do the fading, so the echo and
        // reverb tails of the outgoing song can ring on after its own level has gone to zero.
        val outFx = fxOf(outgoing)
        val inFx = fxOf(incoming)
        val fxOut = if (mix != null && outFx != null && outFx.isRenderingFor(mix, MusicMixItRole.Outgoing)) outFx else null
        val fxIn = if (mix != null && inFx != null && inFx.isRenderingFor(mix, MusicMixItRole.Incoming)) inFx else null
        if (fxOut == null) outFx?.clear()
        if (fxIn == null && inFx != null && inFx.session != null) {
            // what the held song was buffering went through effects that are not wanted now: play it from a clean seek
            inFx.clear()
            next.seekedToMs = -1L
        }
        val song = next.song
        _state.update {
            it.copy(
                index = nextIndex,
                song = song,
                isBuffering = incoming.playbackState == Player.STATE_BUFFERING,
                isPlaying = incoming.isPlaying,
                playbackSource = sourceLabel(song, next.stream),
                audioCodec = null,
                audioSampleRateHz = null,
                audioChannelCount = null,
                audioBitrate = null,
                positionMs = 0L,
                durationMs = song.durationMillis(),
                error = null,
                videoAvailable = false,
                videoLoading = false,
                videoSong = null
            )
        }
        updateSignalPath(incoming.currentTracks)
        resetListenTracking(song)
        notePlayed(song)
        persistQueue()
        topUpQueue()
        // A crossmix blend starts the incoming song at its planned bar, and at the speed that lays
        // its beats on the outgoing ones. A plain crossfade starts it from the top.
        if (next.seekedToMs != startMs) {
            incoming.seekTo(startMs)
            next.seekedToMs = startMs
        }
        val listenerSpeed = MusicSettings.playbackSpeed.value
        if (speed != 1f) incoming.setPlaybackSpeed(listenerSpeed * speed)
        // a saved Mix It plan may bring the outgoing song to the incoming tempo for the length of the window
        if (mix != null && mix.outSpeed != 1f) outgoing.setPlaybackSpeed(listenerSpeed * mix.outSpeed)
        // the processor holds the incoming song silent until its own fade-in begins, so it can start at full level
        incoming.volume = if (fxIn != null) incomingGain.coerceIn(0f, 1f) else 0f
        if (fxOut != null) outgoing.volume = outgoingGain.coerceIn(0f, 1f)
        incoming.play()
        releaseFadingOut()
        fadingOut = outgoing
        _mixing.value = true
        crossfadeJob = scope.launch {
            try {
                val steps = (rampMs / 50L).toInt().coerceAtLeast(1)
                val stepDelay = rampMs / steps
                val scratch = if (mix != null) MusicMixItFxParams() else null
                for (step in 1..steps) {
                    val t = step / steps.toFloat()
                    if (mix != null && scratch != null) {
                        // the saved plan's own fade shapes, read at this point of the window in beats
                        val beat = mix.exactLengthBeats * t
                        if (fxIn == null) {
                            incoming.volume = (mix.levelAt(MusicMixItRole.Incoming, beat, scratch) * incomingGain).coerceIn(0f, 1f)
                        }
                        if (fxOut == null) {
                            outgoing.volume = (mix.levelAt(MusicMixItRole.Outgoing, beat, scratch) * outgoingGain).coerceIn(0f, 1f)
                        }
                    } else {
                        val inCurve = if (equalPower) crossmixFadeIn(t) else t
                        val outCurve = if (equalPower) crossmixFadeOut(t) else 1f - t
                        incoming.volume = (inCurve * incomingGain).coerceIn(0f, 1f)
                        outgoing.volume = (outCurve * outgoingGain).coerceIn(0f, 1f)
                    }
                    delay(stepDelay)
                }
                // the level is read again here: a duck that began during the blend must not be undone by it
                incoming.volume = levelVolume(1f)
                if (mix != null) {
                    // the outgoing song is silent by now; let it go before the incoming tempo eases back, or, when the
                    // effects shaped it, keep it only until its echo and reverb tails have rung out
                    if (fxOut != null) holdOutgoingForTail(outgoing, mix) else releaseFadingOut()
                    if (speed != 1f) {
                        for (i in 1..MixItSpeedEaseSteps) {
                            val eased = speed + (1f - speed) * (i / MixItSpeedEaseSteps.toFloat())
                            incoming.setPlaybackSpeed(listenerSpeed * eased)
                            delay(MixItSpeedEaseStepMs)
                        }
                    }
                }
                if (speed != 1f) incoming.setPlaybackSpeed(listenerSpeed)
                if (fxOut == null) releaseFadingOut()
            } finally {
                _mixing.value = false
            }
        }
        prefetchNext()
    }

    /**
     * Keeps the outgoing player of a blend the effects shaped until its echo and reverb tails are done: its
     * song's position passes the end of the effects, it ends (tails included), or a safety limit is reached.
     */
    private fun holdOutgoingForTail(outgoing: ExoPlayer, plan: MusicMixItPlan) {
        mixTailJob?.cancel()
        val speed = (MusicSettings.playbackSpeed.value * plan.outSpeed).coerceAtLeast(0.25f)
        val limitMs = (plan.effectEndBeat(MusicMixItRole.Outgoing) * plan.outBeatMs / speed).toLong() + 2_000L
        mixTailJob = scope.launch {
            var waited = 0L
            while (waited < limitMs.coerceAtMost(40_000L)) {
                if (fadingOut !== outgoing) return@launch
                if (outgoing.playbackState == Player.STATE_ENDED) break
                if (outgoing.currentPosition >= plan.outReleaseMs + 250L) break
                delay(100L)
                waited += 100L
            }
            if (fadingOut === outgoing) releaseFadingOut()
        }
    }

    /** Stops any crossfade in progress and releases the outgoing player. */
    private fun cancelCrossfade() {
        crossfadeJob?.cancel()
        crossfadeJob = null
        _mixing.value = false
        cancelCrossmixStart()
        // whatever song loads next must not meet effects bound to the one that was playing
        fxOf(player)?.clear()
        releaseFadingOut()
    }

    /**
     * Crossmix: once both songs are analysed, plans the blend and starts it on the outgoing song's
     * bar line. Returns false when there is no plan, so the plain crossfade decides as before.
     */
    private fun maybeCrossmix(): Boolean {
        val outgoing = player ?: return false
        if (!outgoing.isPlaying || crossfadeJob?.isActive == true) return false
        if (_state.value.repeatMode == RepeatMode.ONE) return false
        val current = _state.value.queue.getOrNull(_state.value.index) ?: return false
        val nextIndex = nextQueueIndex(_state.value) ?: return false
        val next = _state.value.queue[nextIndex]
        val ready = standby ?: return false
        if (ready.song.videoId != next.videoId) return false
        if (ready.player.playbackState != Player.STATE_READY || ready.player.playerError != null) return false
        if (!standbyAllowed()) return false
        val plan = crossmixPlanFor(outgoing, current, ready) ?: return false
        if (crossmixStartJob?.isActive == true) return true
        val position = outgoing.currentPosition
        // a seek past the planned bar leaves this blend to the plain crossfade
        if (position > plan.outStartMs + CrossmixLateMs) return false
        val waitMs = plan.outStartMs - position
        // the start is only armed close to its bar line; before that the song plays on untouched
        if (waitMs > CrossmixArmMs) return true
        val listenerSpeed = MusicSettings.playbackSpeed.value.coerceAtLeast(0.5f)
        crossmixStartJob = scope.launch {
            // media time runs at the listener's speed, so the wait and the blend are in real time
            delay((waitMs.coerceAtLeast(0L) / listenerSpeed).toLong())
            if (player !== outgoing || standby !== ready || !outgoing.isPlaying) return@launch
            beginCrossfade(
                next = ready,
                rampMs = (plan.lengthMs / listenerSpeed).toLong(),
                nextIndex = nextIndex,
                startMs = plan.incomingStartMs,
                speed = plan.incomingSpeed,
                equalPower = true,
            )
        }
        return true
    }

    /** The plan for the pair, made once both songs have analyses in memory. The next song is seeked to its planned start while paused, so it is buffered for the blend. */
    private fun crossmixPlanFor(outgoing: ExoPlayer, current: Song, next: Standby): MusicCrossmixPlan? {
        val app = appContext ?: return null
        val store = crossmixStore(app)
        val style = MusicSettings.crossmixStyle.value
        val options = MusicSettings.crossmixOptions()
        // the plan depends on every option, so a changed switch or length plans the pair again
        val key = "${current.videoId}>${next.song.videoId}>${style.name}>$options"
        if (crossmixPlanKey == key) return crossmixPlan
        val outgoingAnalysis = store.inMemory(current.videoId) ?: return null
        val incomingAnalysis = store.inMemory(next.song.videoId) ?: return null
        val plan = MusicCrossmixPlanner.plan(outgoingAnalysis, outgoing.duration, incomingAnalysis, style, options)
        crossmixPlanKey = key
        crossmixPlan = plan
        plan?.let {
            if (next.seekedToMs != it.incomingStartMs) {
                next.player.seekTo(it.incomingStartMs)
                next.seekedToMs = it.incomingStartMs
            }
        }
        return plan
    }

    /**
     * Mix It: when the listener saved a transition for the pair (this song into the next one), starts it
     * at the start point they chose, in place of the crossmix or the plain crossfade. Returns true while
     * the saved mix owns the pair (waiting for its start or running); false hands the pair back to the
     * usual transition: no mix saved, a setting that rules a blend out, the next song not ready, or a
     * seek that went past the start point.
     */
    private fun maybeMixIt(): Boolean {
        val outgoing = player ?: return false
        if (!outgoing.isPlaying || crossfadeJob?.isActive == true) return false
        val state = _state.value
        val current = state.queue.getOrNull(state.index) ?: return false
        val nextIndex = nextQueueIndex(state) ?: return false
        val next = state.queue[nextIndex]
        if (!MusicMixItStore.hasMix(current.videoId, next.videoId)) {
            disarmMixItFx()
            return false
        }
        val availability = mixItAvailability(
            mode = MusicSettings.transitionMode.value,
            preloadNext = MusicSettings.preloadNext.value,
            usbDirect = !standbyAllowed(),
        )
        if (availability != MusicMixItAvailability.AVAILABLE) {
            disarmMixItFx()
            return false
        }
        val ready = standby ?: return false
        if (ready.song.videoId != next.videoId) return false
        if (ready.player.playbackState != Player.STATE_READY || ready.player.playerError != null) return false
        val plan = mixItPlanFor(outgoing, current, ready)
        if (plan == null) {
            disarmMixItFx()
            return false
        }
        // shortly before the window the audio effects are bound to both songs
        armMixItFx(outgoing, ready, plan)
        if (crossmixStartJob?.isActive == true) return true
        val position = outgoing.currentPosition
        // a seek past the start point leaves this pair to the usual transition
        if (position > plan.outStartMs + CrossmixLateMs) {
            disarmMixItFx()
            return false
        }
        val waitMs = plan.outStartMs - position
        // armed only close to the start point; before that the song plays on untouched
        if (waitMs > CrossmixArmMs) return true
        val listenerSpeed = MusicSettings.playbackSpeed.value.coerceAtLeast(0.5f)
        crossmixStartJob = scope.launch {
            delay((waitMs.coerceAtLeast(0L) / listenerSpeed).toLong())
            if (player !== outgoing || standby !== ready || !outgoing.isPlaying) return@launch
            beginCrossfade(
                next = ready,
                rampMs = plan.blendRealMs(listenerSpeed),
                nextIndex = nextIndex,
                startMs = plan.inBlendStartMs,
                speed = plan.inSpeed,
                mix = plan,
            )
        }
        return true
    }

    /**
     * Binds the plan's audio effects to both songs a few seconds before the window opens. The audio is
     * processed well ahead of what is heard, so the held song is seeked again here (that flush drops what it
     * had buffered untouched) and everything it plays afterwards has been through the effects.
     */
    private fun armMixItFx(outgoing: ExoPlayer, held: Standby, plan: MusicMixItPlan) {
        if (plan.outStartMs - outgoing.currentPosition > MixItFxArmMs) return
        val outFx = fxOf(outgoing) ?: return
        val heldFx = fxOf(held.player) ?: return
        if (!heldFx.isBoundTo(plan, MusicMixItRole.Incoming)) {
            heldFx.bindIncoming(plan, plan.inBlendStartMs)
            held.player.seekTo(plan.inBlendStartMs)
            held.seekedToMs = plan.inBlendStartMs
        }
        if (!outFx.isBoundTo(plan, MusicMixItRole.Outgoing)) {
            outFx.bindOutgoing(plan, outgoing.currentPosition, outgoing.playbackParameters.speed)
        }
    }

    /** Lets go of any armed effects: the playing song and the held one go back to plain audio. */
    private fun disarmMixItFx() {
        // a blend in progress owns the effects of both songs until it is over
        if (crossfadeJob?.isActive == true) return
        // a song that came in through a blend keeps its settling effects; only a pending exit is dropped
        fxOf(player)?.takeIf { it.session?.role == MusicMixItRole.Outgoing }?.clear()
        val held = standby ?: return
        val heldFx = fxOf(held.player) ?: return
        if (heldFx.session != null) {
            heldFx.clear()
            // what it had buffered went through the effects: the next start seeks again
            held.seekedToMs = -1L
        }
    }

    /**
     * The plan for the saved mix of the pair, made once for the pair, the saved transition and the tempo
     * data on hand (so it is made again when an analysis finishes or the listener saves a change). The
     * next song is seeked to its start point while paused, so it is buffered when the window opens.
     */
    private fun mixItPlanFor(outgoing: ExoPlayer, current: Song, next: Standby): MusicMixItPlan? {
        val transition = MusicMixItStore.get(current.videoId, next.song.videoId) ?: return null
        val store = appContext?.let { crossmixStore(it) }
        val outTiming = store?.inMemory(current.videoId)?.let(::MusicCrossmixMixItTiming)
        val inTiming = store?.inMemory(next.song.videoId)?.let(::MusicCrossmixMixItTiming)
        val key = "${current.videoId}>${next.song.videoId}>${transition.hashCode()}>${outTiming != null}>${inTiming != null}"
        if (mixItPlanKey == key) return mixItPlan
        val outDuration = outgoing.duration.takeIf { it > 0L } ?: current.durationMillis()
        val inDuration = next.player.duration.takeIf { it > 0L } ?: next.song.durationMillis()
        val plan = chooseMixItPlan(transition, outDuration, inDuration, outTiming, inTiming)
        mixItPlanKey = key
        mixItPlan = plan
        plan?.let {
            if (next.seekedToMs != it.inBlendStartMs) {
                next.player.seekTo(it.inBlendStartMs)
                next.seekedToMs = it.inBlendStartMs
            }
        }
        return plan
    }

    /**
     * Tempo and beat data for [song] when crossmix has read it. When it has not, and the song is the one
     * playing or the one held ready, starts reading it (even with crossmix off) and answers null; ask again
     * in a moment.
     */
    internal fun mixItAnalysisFor(song: Song): MusicCrossmixTrackAnalysis? {
        val app = appContext ?: return null
        crossmixStore(app).inMemory(song.videoId)?.let { return it }
        val state = _state.value
        val held = standby?.takeIf { it.song.videoId == song.videoId }
        if (held != null) {
            startCrossmixAnalysis(
                song.videoId, held.player.currentMediaItem?.localConfiguration?.uri, held.headers, force = true,
            )
        } else if (state.queue.getOrNull(state.index)?.videoId == song.videoId) {
            startCrossmixAnalysis(
                song.videoId, player?.currentMediaItem?.localConfiguration?.uri, currentHeaders, force = true,
            )
        }
        return null
    }

    /** Where the player is now, read from the player itself rather than the half-second state. */
    internal fun livePositionMs(): Long =
        player?.currentPosition?.coerceAtLeast(0L) ?: _state.value.positionMs

    /** Drops the planned blend and its wait; the next tick plans again from the analyses. */
    private fun cancelCrossmixStart() {
        crossmixStartJob?.cancel()
        crossmixStartJob = null
        crossmixPlanKey = null
        crossmixPlan = null
        mixItPlanKey = null
        mixItPlan = null
        // a dropped start also drops the effects armed for it
        disarmMixItFx()
    }

    private fun crossmixStore(app: Context): MusicCrossmixStore =
        crossmixStore ?: MusicCrossmixStore(File(app.cacheDir, "crossmix-analysis")).also { crossmixStore = it }

    /** Analyses the song that is playing, if crossmix is on. */
    private fun startCurrentCrossmixAnalysis() {
        // the queue entry at the index is the song playCurrent loaded into the player
        val song = _state.value.queue.getOrNull(_state.value.index) ?: return
        // with crossmix off, a song is still read when a saved Mix It transition starts or ends at it
        if (!MusicSettings.crossmixEnabled.value && !MusicMixItStore.involves(song.videoId)) return
        val item = player?.currentMediaItem ?: return
        startCrossmixAnalysis(song.videoId, item.localConfiguration?.uri, currentHeaders)
    }

    /**
     * Reads a song's audio in the background, once, from the same address the player uses. A
     * song that cannot be read is simply not analysed, and its blends fall back to the crossfade.
     */
    private fun startCrossmixAnalysis(
        videoId: String,
        uri: Uri?,
        headers: Map<String, String>,
        force: Boolean = false,
    ) {
        val app = appContext ?: return
        if (uri == null) return
        if (!force && !MusicSettings.crossmixEnabled.value && !MusicMixItStore.involves(videoId)) return
        val store = crossmixStore(app)
        if (store.inMemory(videoId) != null) return
        crossmixJobs.values.removeAll { !it.isActive }
        if (crossmixJobs[videoId]?.isActive == true) return
        crossmixJobs[videoId] = scope.launch(Dispatchers.IO) {
            store.analyze(videoId, app, uri, headers)
        }
    }

    private fun releaseFadingOut() {
        mixTailJob?.cancel()
        mixTailJob = null
        val old = fadingOut ?: return
        fadingOut = null
        runCatching { old.stop() }
        runCatching { old.release() }
    }

    /**
     * Whether a second player may run beside the current one. Crossfade and preloading build
     * players for the normal output, so they stay off while USB direct output is in use.
     */
    private fun standbyAllowed(): Boolean =
        !MusicSettings.bitPerfectUsb.value && !MusicBitPerfectUsb.state.value.active &&
            !MusicBitPerfectUsb.state.value.bitPerfect

    /** Volume for [level] of the full track, scaled by the current song's ReplayGain and the equalizer preamp cut. */
    private fun levelVolume(level: Float): Float = (level * currentLevelGain()).coerceIn(0f, 1f)

    private fun currentReplayGain(): Float =
        replayGainLevel(
            reading = replayGainTags,
            mode = MusicSettings.replayGainMode.value,
            preampDb = MusicSettings.replayGainPreampDb.value.toFloat(),
            directOutput = MusicSettings.bitPerfectUsb.value || MusicBitPerfectUsb.state.value.active
        )

    /**
     * The equalizer preamp as a volume factor. A negative preamp lowers the player volume here; a
     * positive one is a loudness-enhancer boost on the audio session instead ([MusicEqualizer]).
     * Independent of ReplayGain, which has its own mode and pre-amp above.
     */
    private fun currentPreampCut(): Float =
        preampCutFactor(
            preampDb = MusicSettings.equalizerPreampDb.value,
            bypassed = !MusicSettings.equalizerEnabled.value,
            directOutput = isDirectOutput()
        )

    /** Every fixed gain on the output: ReplayGain times the preamp cut. */
    private fun currentLevelGain(): Float = currentReplayGain() * currentPreampCut() * duckLevel

    /** Re-applies the volume after a ReplayGain or preamp setting or tag changes, unless a fade is running. */
    private fun refreshVolume() {
        if (fadeJob?.isActive == true || crossfadeJob?.isActive == true || fader.isRamping) return
        player?.volume = levelVolume(1f)
    }

    /** Index of the song that plays after the current one, or null when playback stops there. */
    private fun nextQueueIndex(state: State): Int? = when {
        state.index !in state.queue.indices || state.repeatMode == RepeatMode.ONE -> null
        state.index < state.queue.lastIndex -> state.index + 1
        state.repeatMode == RepeatMode.ALL -> 0
        else -> null
    }

    /** Gets the next track ready while this one is still playing, so skipping and crossfades are immediate. */
    // ---- song versions: play the song, not the music video's audio ----

    private val songVersionTried = HashSet<String>()
    /** Song versions swapped in for a music video, so a version that will not play can give the video back. */
    private val songVersionOrigin = HashMap<String, Song>()
    /** Music videos whose song version failed to play: they stay as the video. */
    private val songVersionBlocked = HashSet<String>()
    private var songVersionJob: Job? = null

    /** A plain YouTube music video that has not been swapped for its song yet. Local, server and addon tracks are left alone. */
    private fun wantsSongVersion(song: Song): Boolean =
        song.isVideo &&
            song.videoId !in songVersionBlocked &&
            MusicSettings.preferSongVersions.value &&
            song.localUri == null &&
            !song.videoId.startsWith("local:") &&
            !song.videoId.startsWith("webdav:") &&
            !song.videoId.startsWith("navidrome:") &&
            !MusicAddonRegistry.isAddonTrack(song.videoId)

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
        runCatching { p.stop() }
        _state.update {
            it.copy(song = song, isBuffering = true, isPlaying = false, durationMs = song.durationMillis(), error = null)
        }
        resolutionJob = scope.launch {
            val audio = withTimeoutOrNull(SONG_VERSION_WAIT_MS) {
                withContext(Dispatchers.IO) { runCatching { YtMusicRepository.resolveAudio(song) }.getOrNull() }
            }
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
        val upcoming = st.queue.drop(st.index + 1).take(8)
        upcoming.forEach { cachedSongVersion(it) }
        val pending = _state.value.let { now ->
            now.queue.drop(now.index + 1).take(8)
        }.filter { wantsSongVersion(it) && it.videoId !in songVersionTried }
        if (pending.isEmpty()) return false
        val nextIsPending = nextQueueIndex(_state.value)
            ?.let { _state.value.queue.getOrNull(it) }
            ?.let { next -> pending.any { it.videoId == next.videoId } } == true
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

    private const val SONG_VERSION_WAIT_MS = 3_000L

    private fun prefetchNext() {
        startCurrentCrossmixAnalysis()
        if (warmSongVersions()) return
        // Off means one song after another: the next song is only looked up, not kept ready in a second player.
        val keepNextReady = MusicSettings.transitionMode.value != MusicTransitionMode.OFF
        if (keepNextReady && MusicSettings.preloadNext.value && standbyAllowed()) {
            preloadNext()
        } else {
            releaseStandby()
            resolveNextStream()
        }
    }

    /**
     * Loads the next song into a second player and prepares it without starting it. That player
     * takes over at the next song's start, or is blended in during a crossfade.
     */
    private fun preloadNext() {
        val app = appContext ?: return
        val latest = _state.value
        val nextIndex = nextQueueIndex(latest)
        if (nextIndex == null) {
            releaseStandby()
            return
        }
        val next = latest.queue[nextIndex]
        if (standby?.song?.videoId == next.videoId) return
        if (standbyJob?.isActive == true && pendingVideoId == next.videoId) return
        releaseStandby()
        pendingVideoId = next.videoId
        standbyJob = scope.launch {
            val source = runCatching { loadPreloadSource(next) }.getOrNull()
            if (!isActive || source == null) return@launch
            val queued = _state.value.let { now -> nextQueueIndex(now)?.let { now.queue[it] } }
            if (queued?.videoId != next.videoId) return@launch
            val selector = DefaultTrackSelector(app).apply {
                setParameters(
                    buildUponParameters()
                        .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
                        .setMaxAudioBitrate(
                            if (source.bypassesCeiling) Int.MAX_VALUE
                            else MusicSettings.audioQuality.value.maxKbps * 1000
                        )
                        .build()
                )
            }
            val built = runCatching { buildPlayer(app, selector) { source.headers } }.getOrNull()
                ?: return@launch
            val entry = Standby(
                song = next,
                player = built,
                selector = selector,
                stream = source.stream,
                headers = source.headers,
                lossless = source.lossless,
                bypassesCeiling = source.bypassesCeiling,
            )
            entry.listener = standbyListener(entry)
            built.addListener(entry.listener)
            built.volume = 0f
            built.playWhenReady = false
            built.setMediaItem(source.item)
            built.prepare()
            startCrossmixAnalysis(next.videoId, source.item.localConfiguration?.uri, source.headers)
            standby = entry
            pendingVideoId = null
        }
    }

    /** A player holding a song that is not playing yet, with what it needs to become the playing one. */
    private class Standby(
        val song: Song,
        val player: ExoPlayer,
        val selector: DefaultTrackSelector,
        val stream: ResolvedMusicStream?,
        val headers: Map<String, String>,
        val lossless: Boolean,
        val bypassesCeiling: Boolean,
    ) {
        var replayGain: ReplayGainReading? = null
        /** Where the player was last seeked to while paused, for a crossmix blend; 0 when it plays from the top. */
        var seekedToMs: Long = 0L
        lateinit var listener: Player.Listener

        fun release() {
            player.removeListener(listener)
            runCatching { player.release() }
        }
    }

    private class PreloadSource(
        val item: MediaItem,
        val stream: ResolvedMusicStream?,
        val headers: Map<String, String>,
        val lossless: Boolean,
        val bypassesCeiling: Boolean,
    )

    /** Resolves [song] the same way [playCurrent] does, without starting it. */
    private suspend fun loadPreloadSource(song: Song): PreloadSource? {
        val localUri = song.localUri
        if (!localUri.isNullOrBlank()) {
            return PreloadSource(
                item = song.toMediaItem(localUri),
                stream = null,
                headers = MusicWebDav.headersFor(localUri),
                lossless = isLosslessLocalTrack(song),
                bypassesCeiling = true,
            )
        }
        val downloaded = withContext(Dispatchers.IO) { MusicDownloads.downloadedMediaItem(song) }
        if (downloaded != null) {
            return PreloadSource(
                item = downloaded,
                stream = null,
                headers = emptyMap(),
                lossless = isLosslessLocalTrack(song),
                bypassesCeiling = true,
            )
        }
        val stream = resolveTrackStream(song).getOrNull() ?: return null
        val lossless = stream.isLosslessAudio()
        return PreloadSource(
            item = song.toMediaItem(stream.url, stream.mimeType, MusicCachedSongs.cacheKeyFor(song.videoId, stream.sourceName, stream.mimeType)),
            stream = stream,
            headers = stream.headers,
            lossless = lossless,
            bypassesCeiling = stream.sourceName != null ||
                MusicAddonRegistry.isAddonTrack(song.videoId) || lossless,
        )
    }

    /** Only the standby's ReplayGain tags are kept here; its errors and state wait until it plays. */
    private fun standbyListener(owner: Standby): Player.Listener = object : Player.Listener {
        override fun onMetadata(metadata: Metadata) {
            readReplayGain(metadata)?.let { owner.replayGain = it }
        }
    }

    /**
     * The preloaded player for [song], if it can be used now. A player that does not match, has
     * failed, or whose links are stale is released and the song is looked up as usual.
     */
    private fun takeStandby(song: Song, reloading: Boolean): Standby? {
        val ready = standby ?: return null
        standby = null
        val usable = !reloading && standbyAllowed() &&
            ready.song.videoId == song.videoId &&
            ready.player.playerError == null &&
            (ready.stream?.isFresh ?: true)
        if (usable) {
            // armed Mix It effects are dropped, and what the player had buffered through them is seeked away
            fxOf(ready.player)?.let {
                if (it.session != null) {
                    it.clear()
                    ready.seekedToMs = -1L
                }
            }
            // a crossmix seek leaves the player at its planned bar; a normal start plays from the top
            if (ready.seekedToMs != 0L) {
                ready.player.seekTo(0L)
                ready.seekedToMs = 0L
            }
            return ready
        }
        ready.release()
        return null
    }

    /** Makes [next] the player that the session, the screens and the ticker follow. */
    private fun promoteStandby(next: Standby) {
        val incoming = next.player
        incoming.removeListener(next.listener)
        incoming.addListener(playerListener)
        incoming.playbackParameters = listenerParameters()
        incoming.setSkipSilenceEnabled(MusicSettings.skipSilence.value)
        player = incoming
        // its tracks were announced before it took over, so the format shown for the song is read here
        updateSignalPath(incoming.currentTracks)
        // The standby was already READY, so the listener's attach-on-ready never fires for it:
        // move the equalizer (and any AutoEq curve) onto this player's audio session now.
        incoming.audioSessionId.takeIf { it > 0 }?.let { MusicEqualizer.attach(it) }
        trackSelector = next.selector
        replayGainTags = next.replayGain
        currentHeaders = next.headers
        MusicBitPerfectUsb.setSourceLossless(next.lossless)
        activeSourceBypassesQualityCeiling = next.bypassesCeiling
        applyAudioQuality(MusicSettings.audioQuality.value)
        videoJob?.cancel()
        resolvedVideoSong = null
        videoPreparedFor = null
        runCatching { session?.setPlayer(sessionPlayerFor(incoming)) }
        appContext?.let { MusicPlaybackService.start(it) }
        updateSignalPath(incoming.currentTracks)
    }

    private fun releaseStandby() {
        standbyJob?.cancel()
        standbyJob = null
        pendingVideoId = null
        standby?.release()
        standby = null
    }

    /** One ExoPlayer set up the way every music player is; [headers] is read for each request. */
    private fun buildPlayer(
        app: Context,
        selector: DefaultTrackSelector,
        headers: () -> Map<String, String>,
    ): ExoPlayer {
        val httpFactory = checkNotNull(httpSourceFactory) { "MusicPlayer.init() has not been called" }
        // Every data source reads the headers of the track it serves, since they change from one
        // YouTube client fallback to the next.
        val headerAwareFactory = object : DataSource.Factory {
            override fun createDataSource(): DataSource {
                val dataSource = httpFactory.createDataSource()
                if (dataSource is HttpDataSource) {
                    headers().forEach { (name, value) ->
                        dataSource.setRequestProperty(name, value)
                    }
                }
                // YouTube streams are read as short ranges, so a connection closed part way is not the end of the song
                return MusicChunkedDataSource(dataSource)
            }
        }
        // each player has its own effect processor; it only does anything while a saved Mix It blend is armed
        val fx = MusicMixItAudioFx()
        return ExoPlayer.Builder(app)
            .setRenderersFactory(MusicMixItRenderersFactory(app, MusicBitPerfectUsb.audioOutput(), fx))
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
                playerFx[this] = fx
                MusicSongCache.follow(this, headers) { player === this }
                setAudioSessionId(audioSessionId)
                // Audio focus is not left to ExoPlayer: MusicPlayer asks for it when playback starts and fades
                // on losing and regaining it (see requestFocus). Two players (a crossfade) also no longer
                // take focus from each other.
                setAudioAttributes(musicAudioAttributes, false)
                setHandleAudioBecomingNoisy(true)
                setWakeMode(C.WAKE_MODE_NETWORK)
                setSkipSilenceEnabled(MusicSettings.skipSilence.value)
                playbackParameters = listenerParameters()
            }
    }

    /**
     * The view of [p] that the media session uses. The audio player holds one item at a time, so
     * Next and Previous are answered from our queue instead.
     */
    private fun sessionPlayerFor(p: Player): Player = object : ForwardingPlayer(p) {
        override fun getAvailableCommands(): Player.Commands =
            super.getAvailableCommands().buildUpon()
                .addAll(
                    Player.COMMAND_SEEK_TO_NEXT,
                    Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                    Player.COMMAND_SEEK_TO_PREVIOUS,
                    Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                )
                .build()

        // The media session is built with this player, so every command from the media notification, the lock
        // screen, headset and Bluetooth buttons, Android Auto and other controllers lands on one of the methods
        // below. Play, pause and the two skips go through the same fader as the in-app buttons.
        override fun play() {
            if (!sessionPlay(wrappedPlayer)) super.play()
        }

        override fun pause() {
            if (!sessionPause(wrappedPlayer)) super.pause()
        }

        // A controller may set playWhenReady instead of calling play or pause; it is the same request.
        override fun setPlayWhenReady(playWhenReady: Boolean) {
            if (playWhenReady) play() else pause()
        }

        // The queue is ours, not the single-item ExoPlayer playlist, so a skip is a skip in our queue. The
        // session callback answers these commands itself and normally never reaches these overrides; they are
        // here so that no path can fall through to the single-item player's own (silent, no-op) seek.
        override fun seekToNext() {
            this@MusicPlayer.next()
        }

        override fun seekToNextMediaItem() {
            this@MusicPlayer.next()
        }

        override fun seekToPrevious() {
            this@MusicPlayer.previous()
        }

        override fun seekToPreviousMediaItem() {
            this@MusicPlayer.previous()
        }

        // The queue is ours, not the single-item ExoPlayer playlist, so the system media
        // controls need these two answers from the same source.
        override fun hasNextMediaItem(): Boolean = _state.value.queue.isNotEmpty()

        override fun hasPreviousMediaItem(): Boolean = _state.value.queue.isNotEmpty()
    }

    /**
     * A play request from the media session. Returns true when it was handled here (fading in, or taking back
     * a pause that is still fading out); false lets the player start at once, with the level put right first.
     */
    private fun sessionPlay(wrapped: Player): Boolean {
        val p = wrapped as? ExoPlayer ?: return false
        // a player that was swapped out by a crossfade is no longer the one that plays
        if (p !== player) return false
        if (fader.pausePending) return fader.resume()
        if (p.isPlaying) return false
        if (p.playbackState == Player.STATE_READY && fader.resume()) return true
        ensureAudible(p)
        return false
    }

    /**
     * A pause request from the media session. Pausing twice is one pause (a headset button and an audio
     * focus loss can both ask), so a pause that is already fading out is left alone; the in-app toggle is the
     * one that changes its mind.
     */
    private fun sessionPause(wrapped: Player): Boolean {
        val p = wrapped as? ExoPlayer ?: return false
        if (p !== player) return false
        if (fader.pausePending) return true
        if (!p.isPlaying) return false
        return fader.pause(idempotent = true)
    }

    // ---- audio focus (see the fields at the top) ----

    private val musicAudioAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
        .build()

    /** Takes audio focus so other apps pause or duck. A refused request does not stop the music. */
    private fun requestFocus() {
        if (hasFocus) return
        val app = appContext ?: return
        val request = focusRequest ?: AudioFocusRequestCompat.Builder(AudioManagerCompat.AUDIOFOCUS_GAIN)
            .setAudioAttributes(musicAudioAttributes)
            .setOnAudioFocusChangeListener { change -> onFocusChange(change) }
            .build()
            .also { focusRequest = it }
        hasFocus = runCatching {
            AudioManagerCompat.requestAudioFocus(AudioManagerCompat.getAudioManager(app), request)
        }.getOrNull() == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonFocus() {
        val request = focusRequest
        val app = appContext
        val held = hasFocus
        hasFocus = false
        if (request == null || app == null || !held) return
        runCatching { AudioManagerCompat.abandonAudioFocusRequest(AudioManagerCompat.getAudioManager(app), request) }
    }

    /** Another app took focus (or gave it back). Runs on the main thread. */
    private fun onFocusChange(change: Int) {
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                hasFocus = true
                setDuck(1f)
                if (resumeOnFocusGain) {
                    resumeOnFocusGain = false
                    val p = player ?: return
                    if (fader.pausePending) {
                        // focus came back before the fade-out ended: the pause is taken back and fades up again
                        fader.resume()
                    } else if (!p.isPlaying) {
                        // fades back in like any resume; the fade is skipped when it is off or not possible
                        if (!fader.resume()) {
                            ensureAudible(p)
                            p.play()
                        }
                    }
                    pausedByFocus = false
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> setDuck(DuckVolume)
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> pauseForFocus(resumeAfterwards = true)
            AudioManager.AUDIOFOCUS_LOSS -> {
                pauseForFocus(resumeAfterwards = false)
                // the request is over; nothing is owed back
                abandonFocus()
            }
        }
    }

    /**
     * Focus was lost: fade out, then pause (or pause at once when the fade is off). When it is a transient
     * loss and music was playing, it starts again, fading in, on the matching gain.
     */
    private fun pauseForFocus(resumeAfterwards: Boolean) {
        val p = player ?: return
        val wasPlaying = p.playWhenReady && !fader.pausePending
        resumeOnFocusGain = resumeAfterwards && (resumeOnFocusGain || wasPlaying)
        // set before the pause lands, so the pause event does not give the focus request up
        pausedByFocus = resumeAfterwards && resumeOnFocusGain
        if (!p.playWhenReady) return
        if (p.isPlaying) {
            if (!fader.pause(idempotent = true)) p.pause()
        } else {
            p.pause()
        }
    }

    /** Eases the volume to [target] (a share of the full level) for a duck, or back from it. */
    private fun setDuck(target: Float) {
        duckJob?.cancel()
        val from = duckLevel
        if (from == target) {
            duckJob = null
            return
        }
        if (!transportFadeAllowed()) {
            duckLevel = target
            applyDuck()
            return
        }
        duckJob = scope.launch {
            val steps = (TransportFadeMs / 20L).toInt().coerceAtLeast(1)
            for (step in 1..steps) {
                duckLevel = from + (target - from) * step / steps
                applyDuck()
                delay(20L)
            }
            duckLevel = target
            applyDuck()
        }
    }

    /** A running ramp picks the new duck up on its next step; otherwise the level is written here. */
    private fun applyDuck() {
        if (fader.isRamping || fadeJob?.isActive == true || crossfadeJob?.isActive == true) return
        player?.volume = levelVolume(1f)
    }

    /** Resolves the next track's stream URL only. Used when preloading is off or USB output is in use. */
    private fun resolveNextStream() {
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
            .setArtworkUri(thumbnailUrl?.artworkAt(1080)?.let(Uri::parse))
            .setIsPlayable(true)
            .setIsBrowsable(false)
            .build()
        return MediaItem.Builder()
            .setMediaId(videoId)
            .setUri(url)
            .setMediaMetadata(metadata)
            .apply { mimeType?.let { setMimeType(it) } }
            .apply { cacheKey?.let { setCustomCacheKey(it) } }
            .build()
    }

    private val playerListener = object : Player.Listener {
        override fun onTracksChanged(tracks: Tracks) {
            updateSignalPath(tracks)
        }

        override fun onMetadata(metadata: Metadata) {
            readReplayGain(metadata)?.let { replayGainTags = it }
            refreshVolume()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_BUFFERING -> _state.update { it.copy(isBuffering = true) }
                Player.STATE_READY -> {
                    lastReadyAtMs = System.currentTimeMillis()
                    consecutiveFailures = failureCountAfter(consecutiveFailures, failed = false)
                    player?.audioSessionId?.takeIf { it > 0 }?.let { MusicEqualizer.attach(it) }
                    if (_state.value.audioCodec == null) player?.currentTracks?.let(::updateSignalPath)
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
            lastPlayingAtMs = System.currentTimeMillis()
            _state.update { it.copy(isPlaying = isPlaying) }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (playWhenReady) {
                // playback was started again (by anyone): any resume owed to a focus loss is settled
                pausedByFocus = false
                resumeOnFocusGain = false
                requestFocus()
            } else {
                if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY) {
                    // Headphones pulled out: ExoPlayer pauses itself on the spot, with no fade (a fade would
                    // play on through the speaker). Whatever ramp was running ends here and the level goes
                    // back, so the next play does not start muted; a skip still fading out is dropped.
                    pausedByFocus = false
                    fader.cancel(restoreLevel = true)
                }
                if (!pausedByFocus) {
                    resumeOnFocusGain = false
                    abandonFocus()
                }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val failing = _state.value.song
            MusicTrace.note(
                "player",
                "error ${error.errorCodeName} on ${failing?.videoId} at ${(player?.currentPosition ?: 0L) / 1000}s"
            )
            if (failing != null && MusicStreamResolver.activeStream(failing.videoId)?.audioOnly == true &&
                fastLinkRetryId != failing.videoId
            ) {
                // InnertubeX's link died: this song is looked up again the usual way, once
                fastLinkRetryId = failing.videoId
                MusicInnertubeXStreams.noteStreamFailed()
                reloadCurrent(play = player?.playWhenReady != false)
                return
            }
            if (MusicStreamRecovery.shouldRetry(_state.value.song, error)) {
                Log.i("MusicPlayer", "links refused for ${_state.value.song?.videoId}; looking it up again")
                reloadCurrent(play = player?.playWhenReady != false)
                return
            }
            if (retryDroppedStream(_state.value.song, error)) return
            if (player?.playWhenReady != false && skipFailedTrack()) return
            appContext?.let { MusicNotificationExtras.showCouldntPlay(it, _state.value.song) }
            _state.update {
                it.copy(
                    isPlaying = false,
                    isBuffering = false,
                    error = "Playback failed: ${error.errorCodeName}"
                )
            }
        }
    }

    /** The song whose stream already ended far short of its length once, so a second early end moves on. */
    private var endedEarlyRetryId: String? = null

    /** The song whose InnertubeX link already failed once while playing, so its second failure is handled as before. */
    private var fastLinkRetryId: String? = null

    /**
     * A stream that reports the end a long way before the song's own length (a connection the server closed, a cut-off
     * or clipped file) is a dropped stream, not a finished song: the song is looked up again and carries on from where
     * it stopped, once. Returns true while it is doing that; false when the song really ended, or already had its try.
     */
    private fun retryEndedEarly(): Boolean {
        val p = player ?: return false
        val song = _state.value.song ?: return false
        if (song.localUri != null || song.videoId.isBlank() || MusicAddonRegistry.isAddonTrack(song.videoId)) return false
        val expected = song.durationMillis()
        val at = p.currentPosition
        if (expected < 45_000L || at >= expected - 15_000L) {
            if (endedEarlyRetryId == song.videoId) endedEarlyRetryId = null
            return false
        }
        if (endedEarlyRetryId == song.videoId) return false
        endedEarlyRetryId = song.videoId
        Log.w(
            "MusicPlayer",
            "stream for ${song.videoId} ended at ${at / 1000}s of ${expected / 1000}s (player says ${p.duration / 1000}s); looking it up again"
        )
        MusicTrace.note("player", "ended early ${song.videoId} at ${at / 1000}s of ${expected / 1000}s")
        if (MusicStreamResolver.activeStream(song.videoId)?.audioOnly == true) MusicInnertubeXStreams.noteStreamFailed()
        reloadCurrent(play = true)
        return true
    }

    /**
     * A stream that dropped or stalled (network loss, timeout, a server hiccup) is tried again in place instead of
     * failing: it keeps its place, shows buffering, and waits for the network to come back. The first try restarts
     * the stream where it stopped; the later ones look the song up again for fresh links. Returns true while it is
     * handling the error; false once the tries are used up, so the usual skip or error follows.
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
            if (streamRetryLooksUpAgain(attempt)) {
                reloadCurrent(play = wasPlaying)
            } else {
                player?.prepare()
            }
        }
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

    /** Saves the repeat and shuffle choices so the next start can put them back. */
    private fun rememberShuffleRepeatChoice() {
        val state = _state.value
        MusicSettings.saveShuffleRepeat(state.repeatMode, state.shuffle)
    }

    /** Puts back the repeat choice from the last session when remembered. Shuffle comes back only when no queue was restored. */
    private fun restoreShuffleAndRepeat() {
        if (!MusicSettings.rememberShuffleRepeat.value) return
        _state.update {
            it.copy(
                repeatMode = MusicSettings.savedRepeatMode.value,
                shuffle = if (it.queue.isEmpty()) MusicSettings.savedShuffle.value else it.shuffle
            )
        }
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
            if (queueSlot == MusicAccountData.slot.value) return@launch
            persistQueue()
            queueSlot = null
            topUpJob?.cancel()
            autoplayIds.clear()
            // the song did not end by choice, so it is not judged as skipped
            listenSong = null
            listenVideoId = null
            listenPlayedMs = 0L
            stop()
            originalQueue = emptyList()
            resumeVideoId = null
            resumePositionMs = 0L
            videoPreparedFor = null
            restoreQueue(app)
            restoreShuffleAndRepeat()
            MusicWidgetUpdater.updateAll(app)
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
        queueSlot = MusicAccountData.slot.value
        if (_state.value.queue.isNotEmpty()) return
        val restored = MusicQueueStore.restore(app) ?: return
        // A queue saved before the filter was turned on would otherwise come back with the very
        // songs it is meant to keep out, so it is filtered on the way in like any other.
        val songs = filterExplicit(restored.songs)
        if (songs.isEmpty()) return
        val index = restored.index.coerceIn(0, songs.lastIndex)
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
            // The skip is done here, through the fade, and the command is then reported as skipped so the
            // session does not also call the player's own seekToNext/seekToPrevious: one skip, one fade.
            Player.COMMAND_SEEK_TO_NEXT,
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> {
                next()
                SessionResult.RESULT_INFO_SKIPPED
            }
            Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> {
                previous()
                SessionResult.RESULT_INFO_SKIPPED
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
                    // not while a pause, resume or skip ramp owns the volume (and the pause is about to land)
                    if (!fader.isRamping) {
                        maybeCrossfade()
                        maybeFadeOut()
                    }
                }
                val end = sleepTimerEndsAt
                if (end != null) {
                    val remaining = (end - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
                    if (remaining == 0L) {
                        sleepTimerEndsAt = null
                        // fades out like any pause, and drops a skip that was still fading out
                        if (!fader.pause(idempotent = true)) player?.pause()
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
        // The bit depth comes from the PCM encoding: the track's own format when it names one, else the
        // format the audio renderer is playing. A lossy codec has none, so the chip stays off for it.
        val bitDepth = format?.let { track ->
            bitDepthOf(track.pcmEncoding, track.sampleMimeType)
                ?: player?.audioFormat?.let { played -> bitDepthOf(played.pcmEncoding, played.sampleMimeType) }
        }
        _state.update {
            it.copy(
                audioCodec = format?.codecs?.substringBefore(',')?.takeIf(String::isNotBlank)
                    ?: format?.sampleMimeType?.substringAfter('/')?.takeIf(String::isNotBlank),
                audioSampleRateHz = format?.sampleRate?.takeIf { rate -> rate > 0 },
                audioChannelCount = format?.channelCount?.takeIf { channels -> channels > 0 },
                audioBitrate = format?.bitrate?.takeIf { bitrate -> bitrate > 0 },
                audioBitDepth = bitDepth,
            )
        }
    }

    /** Starts counting anew for [incoming]. The song it replaces is judged first: heard only briefly, it was skipped. */
    private fun resetListenTracking(incoming: Song) {
        val left = listenSong
        // the same song loading again, or a video giving way to its song version, is not a skip
        if (left != null && listenVideoId == left.videoId && left.videoId != incoming.videoId && !left.isSameTrackAs(incoming)) {
            MusicTasteSignals.onTrackLeft(left, listenPlayedMs, left.durationMillis())
        }
        listenSong = null
        listenVideoId = null
        listenPlayedMs = 0L
        listenRecorded = false
        lastListenTickMs = 0L
    }

    /** Count only time the track is actually playing; a pause cannot qualify it. */
    private fun trackListening() {
        val p = player ?: return
        val song = _state.value.song ?: return
        if (!queueIsCurrent()) return
        if (!p.isPlaying) {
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

    /** The video player counted this queue item, so resuming its audio copy must not count twice. */
    fun markListened(videoId: String) {
        if (videoId.isBlank()) return
        listenVideoId = videoId
        listenPlayedMs = 0L
        listenRecorded = true
        lastListenTickMs = 0L
    }
}

/** The songs the explicit filter lets through: all of them when it is off, otherwise every song not marked explicit. */
internal fun keepForExplicitFilter(songs: List<Song>, filterOn: Boolean): List<Song> =
    if (!filterOn) songs else songs.filter { it.isExplicit != true }

/**
 * ReplayGain values from a song's tags. Gains are in dB; peaks are linear, where 1.0 is full scale.
 * Adapted from Mochy Music (https://github.com/realidkroo/Mochy-Music), GPL-3.0.
 */
internal data class ReplayGainReading(
    val trackGainDb: Float? = null,
    val trackPeak: Float? = null,
    val albumGainDb: Float? = null,
    val albumPeak: Float? = null,
)

/**
 * Reads the REPLAYGAIN_* tags: Vorbis comments from FLAC and Ogg, TXXX frames from MP3.
 * Returns null when the song carries no gain value.
 * Adapted from Mochy Music (https://github.com/realidkroo/Mochy-Music), GPL-3.0.
 */
internal fun readReplayGain(metadata: Metadata): ReplayGainReading? {
    var reading = ReplayGainReading()
    for (index in 0 until metadata.length()) {
        val entry = metadata.get(index)
        val key: String
        val value: String
        if (entry is VorbisComment) {
            key = entry.key
            value = entry.value
        } else if (entry is TextInformationFrame && entry.id == "TXXX") {
            key = entry.description ?: continue
            value = entry.values.firstOrNull() ?: continue
        } else {
            continue
        }
        when (key.uppercase()) {
            "REPLAYGAIN_TRACK_GAIN" -> reading = reading.copy(trackGainDb = parseReplayGainDb(value))
            "REPLAYGAIN_TRACK_PEAK" -> reading = reading.copy(trackPeak = parseReplayGainPeak(value))
            "REPLAYGAIN_ALBUM_GAIN" -> reading = reading.copy(albumGainDb = parseReplayGainDb(value))
            "REPLAYGAIN_ALBUM_PEAK" -> reading = reading.copy(albumPeak = parseReplayGainPeak(value))
        }
    }
    return reading.takeIf { it.trackGainDb != null || it.albumGainDb != null }
}

private fun parseReplayGainDb(raw: String): Float? =
    raw.replace("dB", "", ignoreCase = true).trim().toFloatOrNull()?.takeIf { it.isFinite() }

private fun parseReplayGainPeak(raw: String): Float? =
    raw.trim().toFloatOrNull()?.takeIf { it.isFinite() && it > 0f }

/**
 * The volume factor (0 to 1) for a song from its ReplayGain [reading], with [preampDb] added.
 *
 * Only lowers songs. The player volume tops out at full scale, so a boost is capped there, and a
 * peak tag keeps the result under 0 dBFS. Always 1 for direct USB output, which must reach the
 * DAC unchanged.
 * Adapted from Mochy Music (https://github.com/realidkroo/Mochy-Music), GPL-3.0.
 */
internal fun replayGainLevel(
    reading: ReplayGainReading?,
    mode: MusicReplayGainMode,
    preampDb: Float,
    directOutput: Boolean,
): Float {
    if (reading == null || directOutput || mode == MusicReplayGainMode.OFF) return 1f
    val useAlbum = mode == MusicReplayGainMode.ALBUM && reading.albumGainDb != null
    val gainDb = (if (useAlbum) reading.albumGainDb else reading.trackGainDb) ?: return 1f
    val peak = if (useAlbum) reading.albumPeak else reading.trackPeak
    var level = 10f.pow((gainDb + preampDb) / 20f)
    if (peak != null) level = min(level, 1f / peak)
    return level.coerceIn(0f, 1f)
}
