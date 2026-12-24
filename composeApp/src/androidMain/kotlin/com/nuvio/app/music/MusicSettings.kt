package com.nuvio.app.music

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.compose_action_off
import nuvio.composeapp.generated.resources.music_replay_gain_album
import nuvio.composeapp.generated.resources.music_replay_gain_track
import nuvio.composeapp.generated.resources.music_equalizer_bass
import nuvio.composeapp.generated.resources.music_equalizer_flat
import nuvio.composeapp.generated.resources.music_equalizer_rock
import nuvio.composeapp.generated.resources.music_equalizer_vocal
import nuvio.composeapp.generated.resources.music_player_spacing_comfortable
import nuvio.composeapp.generated.resources.music_player_spacing_comfortable_detail
import nuvio.composeapp.generated.resources.music_player_spacing_compact
import nuvio.composeapp.generated.resources.music_player_spacing_compact_detail
import nuvio.composeapp.generated.resources.music_player_style_cover
import nuvio.composeapp.generated.resources.music_player_style_cover_detail
import nuvio.composeapp.generated.resources.music_player_style_turntable
import nuvio.composeapp.generated.resources.music_player_style_turntable_detail
import nuvio.composeapp.generated.resources.music_quality_high
import nuvio.composeapp.generated.resources.music_quality_high_detail
import nuvio.composeapp.generated.resources.music_quality_low
import nuvio.composeapp.generated.resources.music_quality_low_detail
import nuvio.composeapp.generated.resources.music_quality_medium
import nuvio.composeapp.generated.resources.music_quality_medium_detail
import nuvio.composeapp.generated.resources.music_trans_mode_crossmix
import nuvio.composeapp.generated.resources.music_trans_mode_crossmix_detail
import nuvio.composeapp.generated.resources.music_trans_mode_fade
import nuvio.composeapp.generated.resources.music_trans_mode_fade_detail
import nuvio.composeapp.generated.resources.music_trans_mode_gapless
import nuvio.composeapp.generated.resources.music_trans_mode_gapless_detail
import nuvio.composeapp.generated.resources.music_trans_mode_off
import nuvio.composeapp.generated.resources.music_trans_mode_off_detail
import org.jetbrains.compose.resources.StringResource

/** Bitrate ceiling applied to the audio track selected from the stream. */
enum class MusicAudioQuality(
    val label: String,
    val labelRes: StringResource,
    val detail: String,
    val detailRes: StringResource,
    val maxKbps: Int
) {
    LOW("Low", Res.string.music_quality_low, "~96 kbps · saves data", Res.string.music_quality_low_detail, 96),
    MEDIUM("Medium", Res.string.music_quality_medium, "~192 kbps", Res.string.music_quality_medium_detail, 192),
    HIGH("High", Res.string.music_quality_high, "Best available", Res.string.music_quality_high_detail, 320)
}

/** The equalizer curves the music player can apply. */
enum class MusicEqualizerPreset(
    val label: String,
    val labelRes: StringResource,
) {
    OFF("Off", Res.string.compose_action_off),
    FLAT("Flat", Res.string.music_equalizer_flat),
    BASS("Bass", Res.string.music_equalizer_bass),
    VOCAL("Vocal", Res.string.music_equalizer_vocal),
    ROCK("Rock", Res.string.music_equalizer_rock)
}

/** Which ReplayGain tag, if any, sets the loudness of a track. */
enum class MusicReplayGainMode(
    val label: String,
    val labelRes: StringResource,
) {
    OFF("Off", Res.string.compose_action_off),
    TRACK("Track", Res.string.music_replay_gain_track),
    ALBUM("Album", Res.string.music_replay_gain_album)
}

/** How the phone player draws the top of the screen: the cover across it, or the cover on a spinning record. */
enum class MusicPlayerStyle(
    val labelRes: StringResource,
    val detailRes: StringResource,
) {
    COVER(Res.string.music_player_style_cover, Res.string.music_player_style_cover_detail),
    TURNTABLE(Res.string.music_player_style_turntable, Res.string.music_player_style_turntable_detail)
}

/**
 * How much air the player keeps between its parts. [scale] multiplies every vertical gap and the height of
 * the artwork area; Comfortable is the design's own values.
 */
enum class MusicPlayerSpacing(
    val labelRes: StringResource,
    val detailRes: StringResource,
    val scale: Float,
) {
    COMFORTABLE(Res.string.music_player_spacing_comfortable, Res.string.music_player_spacing_comfortable_detail, 1f),
    COMPACT(Res.string.music_player_spacing_compact, Res.string.music_player_spacing_compact_detail, 0.8f)
}

/**
 * How one song hands over to the next. Each mode is a preset over the settings the player already
 * reads: the crossfade length, the crossmix switch and the preload switch.
 */
enum class MusicTransitionMode(
    val labelRes: StringResource,
    val detailRes: StringResource,
) {
    /** The two songs overlap while one fades out and the other fades in. */
    FADE(Res.string.music_trans_mode_fade, Res.string.music_trans_mode_fade_detail),

    /** The end of one song is blended into the start of the next on the beat. */
    CROSSMIX(Res.string.music_trans_mode_crossmix, Res.string.music_trans_mode_crossmix_detail),

    /** No overlap; the next song is kept ready so it starts the moment this one ends. */
    GAPLESS(Res.string.music_trans_mode_gapless, Res.string.music_trans_mode_gapless_detail),

    /** No overlap and no next song kept ready: one song after another. */
    OFF(Res.string.music_trans_mode_off, Res.string.music_trans_mode_off_detail)
}

/**
 * The mode that matches the underlying settings. Crossmix wins, then a crossfade length; with
 * neither on, a remembered [MusicTransitionMode.OFF] stays Off and anything else reads as gapless.
 */
internal fun reconcileTransitionMode(
    previous: MusicTransitionMode?,
    crossmixEnabled: Boolean,
    crossfadeSeconds: Int,
): MusicTransitionMode = when {
    crossmixEnabled -> MusicTransitionMode.CROSSMIX
    crossfadeSeconds > 0 -> MusicTransitionMode.FADE
    previous == MusicTransitionMode.OFF -> MusicTransitionMode.OFF
    else -> MusicTransitionMode.GAPLESS
}

/** The crossmix length choices in seconds. 0 leaves the length to the planner and the style. */
internal val CrossmixLengthSteps = listOf(0, 4, 6, 8, 10, 12, 16, 20, 24)

/** The nearest allowed crossmix length: 0 (automatic) or a value from [CrossmixLengthSteps]. */
internal fun normalizeCrossmixLength(seconds: Int): Int =
    if (seconds <= 0) 0 else CrossmixLengthSteps.drop(1).minByOrNull { kotlin.math.abs(it - seconds) } ?: 0

/**
 * The decisions Data saver makes, kept free of Android so they can be tested. Mobile data means a metered
 * network or a cellular one: a Wi-Fi hotspot on someone's phone is metered, so it counts.
 */
internal object MusicDataSaverPolicy {
    /** The tier streaming is held to while Data saver is saving. */
    val CAP_QUALITY: MusicAudioQuality = MusicAudioQuality.LOW

    /** True for a network the listener may pay for by the megabyte. */
    fun isMobileData(metered: Boolean, cellular: Boolean): Boolean = metered || cellular

    /** Data saver saves only while it is on and the phone is on mobile data. */
    fun active(enabled: Boolean, onMobileData: Boolean): Boolean = enabled && onMobileData

    /** The quality streaming really uses: the chosen one, held down to [CAP_QUALITY] while saving. Never raised. */
    fun effectiveQuality(chosen: MusicAudioQuality, saving: Boolean): MusicAudioQuality =
        if (saving && chosen.maxKbps > CAP_QUALITY.maxKbps) CAP_QUALITY else chosen

    /**
     * Whether downloads wait for an unmetered network. The listener's own switch always counts; with Data saver on
     * they wait too, so a download never starts on mobile data and resumes when Wi-Fi is back.
     */
    fun downloadsWaitForWifi(wifiOnlyChosen: Boolean, dataSaverEnabled: Boolean): Boolean =
        wifiOnlyChosen || dataSaverEnabled

    /** Whether something that moves a lot of data (a download, a Drive upload) may start right now. */
    fun allowsTransfers(saving: Boolean, wifiOnlyChosen: Boolean, onMobileData: Boolean): Boolean =
        !saving && !(wifiOnlyChosen && onMobileData)

    /** Video previews are skipped while saving. */
    fun allowsVideoPreviews(saving: Boolean): Boolean = !saving

    /** Large artwork is not fetched ahead of time while saving. */
    fun allowsArtworkPrefetch(saving: Boolean): Boolean = !saving
}

/**
 * Reads whether the phone is on mobile data and tells [MusicSettings] when that changes. Other parts of Music ask
 * through [MusicSettings.dataSaverActive], or the small helpers here.
 */
internal object MusicDataSaver {
    private val _onMobileData = MutableStateFlow(false)
    val onMobileData: StateFlow<Boolean> = _onMobileData.asStateFlow()

    private var registered = false

    /** True while Data saver is on and the phone is on mobile data: skip anything that is only nice to have. */
    fun saving(): Boolean = MusicSettings.dataSaverActive.value

    fun allowsVideoPreviews(): Boolean = MusicDataSaverPolicy.allowsVideoPreviews(saving())

    fun allowsArtworkPrefetch(): Boolean = MusicDataSaverPolicy.allowsArtworkPrefetch(saving())

    /** False for a download or Drive upload that would start on mobile data while Data saver is on. */
    fun allowsTransfers(): Boolean = MusicDataSaverPolicy.allowsTransfers(
        saving = saving(),
        wifiOnlyChosen = MusicSettings.chosenWifiOnlyDownloads.value,
        onMobileData = _onMobileData.value,
    )

    @Synchronized
    fun start(context: Context, onChange: () -> Unit) {
        if (registered) return
        val manager = context.applicationContext
            .getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching { _onMobileData.value = isMobile(manager.getNetworkCapabilities(manager.activeNetwork)) }
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                _onMobileData.value = isMobile(capabilities)
                onChange()
            }

            override fun onLost(network: Network) {
                _onMobileData.value = false
                onChange()
            }
        }
        registered = runCatching { manager.registerDefaultNetworkCallback(callback) }.isSuccess
    }

    private fun isMobile(capabilities: NetworkCapabilities?): Boolean =
        capabilities != null && MusicDataSaverPolicy.isMobileData(
            metered = !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
            cellular = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR),
        )
}

/**
 * The Music section's playback preferences. These are deliberately separate from Nuvio's
 * video-player settings: the music player has its own queue, speed and audio effects.
 */
object MusicSettings {
    /** Longest crossfade offered, in seconds. 0 turns crossfade off. */
    const val CROSSFADE_MAX_SECONDS = 12

    /** Length used the first time Fade is picked, and when crossmix has to fall back to a plain fade. */
    const val DEFAULT_FADE_SECONDS = 6

    /** Sizes the streamed-song cache can be set to, in MB. */
    val SONG_CACHE_CHOICES_MB = listOf(256, 512, 1024, 2048)

    /** The size the cache had before it was a setting. */
    const val DEFAULT_SONG_CACHE_MB = 512

    /** Shortest and longest equalizer preamp, in dB. */
    const val PREAMP_MIN_DB = -12
    const val PREAMP_MAX_DB = 12

    /** Pre-amp choices in dB for ReplayGain. */
    val REPLAY_GAIN_PREAMP_STEPS = listOf(-6, -3, 0, 3, 6)

    private const val PREFS_NAME = "nuvio_music_settings"
    private const val KEY_QUALITY = "audio_quality"
    private const val KEY_AUTOPLAY = "autoplay"
    private const val KEY_SKIP_SILENCE = "skip_silence"
    private const val KEY_SPEED = "playback_speed"
    private const val KEY_PRESERVE_PITCH = "playback_preserve_pitch"
    private const val KEY_SEMITONES = "playback_semitones"
    private const val KEY_REVERB = "playback_reverb"
    private const val KEY_FADE = "fade_seconds"
    private const val KEY_EQUALIZER = "equalizer_preset"
    private const val KEY_DOWNLOAD_QUALITY = "download_quality"
    private const val KEY_WIFI_ONLY_DOWNLOADS = "wifi_only_downloads"
    private const val KEY_PREFER_ADDON_SOURCES = "prefer_addon_sources"
    private const val KEY_BIT_PERFECT_USB = "bit_perfect_usb"
    private const val KEY_EXPORT_TREE_URI = "export_tree_uri"
    private const val KEY_FILTER_EXPLICIT = "filter_explicit"
    private const val KEY_FILTER_EXPLICIT_LYRICS = "filter_explicit_lyrics"
    private const val KEY_PREFER_SONG_VERSIONS = "prefer_song_versions"
    private const val KEY_HIDE_KIDS_MUSIC = "hide_kids_music"
    private const val KEY_PLAYLISTS_FEED_LIKED = "playlists_feed_liked"
    private const val KEY_IMPORTS_LIKED = "imports_liked"
    private const val KEY_VIDEO_SIDEWAYS = "video_sideways"
    private const val KEY_HAPTICS = "haptics_enabled"
    private const val KEY_ANIMATED_ART = "animated_art"
    private const val KEY_TILT_EFFECT = "tilt_effect"
    private const val KEY_RESUME_ON_BLUETOOTH = "resume_on_bluetooth"
    private const val KEY_STOP_WHEN_TASK_REMOVED = "stop_when_task_removed"
    private const val KEY_SKIP_FAILED_SONGS = "skip_failed_songs"
    private const val KEY_REMEMBER_SHUFFLE_REPEAT = "remember_shuffle_repeat"
    private const val KEY_SAVED_REPEAT_MODE = "saved_repeat_mode"
    private const val KEY_SAVED_SHUFFLE = "saved_shuffle"
    private const val KEY_EXPORTED = "exported_tracks"
    private const val KEY_CROSSFADE_SECONDS = "crossfade_seconds"
    private const val KEY_REPLAY_GAIN = "replay_gain_mode"
    private const val KEY_REPLAY_GAIN_PREAMP = "replay_gain_preamp_db"
    private const val KEY_PRELOAD_NEXT = "preload_next"
    private const val KEY_CROSSMIX = "crossmix_enabled"
    private const val KEY_CROSSMIX_STYLE = "crossmix_style"
    private const val KEY_TRANSITION_MODE = "transition_mode"
    private const val KEY_CROSSFADE_LAST = "crossfade_last_seconds"
    private const val KEY_CROSSMIX_LENGTH = "crossmix_length_seconds"
    private const val KEY_CROSSMIX_MATCH_BEAT = "crossmix_match_beat"
    private const val KEY_CROSSMIX_CLOSE_ONLY = "crossmix_close_only"
    private const val KEY_FADE_ON_TRANSPORT = "fade_on_pause_and_skip"
    private const val KEY_EQ_ENABLED = "equalizer_enabled"
    private const val KEY_EQ_PREAMP = "equalizer_preamp_db"
    private const val KEY_DATA_SAVER = "data_saver"
    private const val KEY_PLAYER_STYLE = "player_style"
    private const val KEY_PLAYER_SPACING = "player_spacing"
    private const val KEY_SHOW_QUALITY_BADGE = "show_quality_badge"
    private const val KEY_EXPORT_FORMAT = "export_format"
    private const val KEY_VIDEO_IN_PLAYER = "video_in_player"
    private const val KEY_LIBRARY_SORT = "library_song_sort"
    private const val KEY_LIBRARY_SORT_DESC = "library_song_sort_desc"
    private const val KEY_SONG_CACHE_MB = "song_cache_mb"

    private var prefs: SharedPreferences? = null

    /** The quality the listener picked. The settings pages show and change this one. */
    private val _chosenAudioQuality = MutableStateFlow(MusicAudioQuality.HIGH)
    val chosenAudioQuality: StateFlow<MusicAudioQuality> = _chosenAudioQuality.asStateFlow()

    /**
     * The quality streaming really uses: [chosenAudioQuality], held down to Low while Data saver is saving.
     * The player and the stream info read this one.
     */
    private val _audioQuality = MutableStateFlow(MusicAudioQuality.HIGH)
    val audioQuality: StateFlow<MusicAudioQuality> = _audioQuality.asStateFlow()

    /** Data saver is switched on. */
    private val _dataSaverEnabled = MutableStateFlow(false)
    val dataSaverEnabled: StateFlow<Boolean> = _dataSaverEnabled.asStateFlow()

    /** Data saver is on and the phone is on mobile data right now, so it is saving. */
    private val _dataSaverActive = MutableStateFlow(false)
    val dataSaverActive: StateFlow<Boolean> = _dataSaverActive.asStateFlow()

    /** Set while this object hands the quality in use to the player, so that call is not read as a new choice. */
    @Volatile
    private var applyingEffectiveQuality = false

    private val _autoplay = MutableStateFlow(true)
    val autoplay: StateFlow<Boolean> = _autoplay.asStateFlow()

    private val _skipSilence = MutableStateFlow(false)
    val skipSilence: StateFlow<Boolean> = _skipSilence.asStateFlow()

    private val _playbackSpeed = MutableStateFlow(1.0f)
    val playbackSpeed: StateFlow<Float> = _playbackSpeed.asStateFlow()

    /** The speed together with the pitch and reverb that go with it. */
    private val _speedSound = MutableStateFlow(MusicSpeedSound())
    internal val speedSound: StateFlow<MusicSpeedSound> = _speedSound.asStateFlow()

    /** 0 = gapless, otherwise the fade-in/fade-out length in seconds. */
    private val _fadeSeconds = MutableStateFlow(0)
    val fadeSeconds: StateFlow<Int> = _fadeSeconds.asStateFlow()

    private val _equalizerPreset = MutableStateFlow(MusicEqualizerPreset.OFF)
    val equalizerPreset: StateFlow<MusicEqualizerPreset> = _equalizerPreset.asStateFlow()

    private val _downloadQuality = MutableStateFlow(MusicAudioQuality.HIGH)
    val downloadQuality: StateFlow<MusicAudioQuality> = _downloadQuality.asStateFlow()

    /** The listener's own Wi-Fi only switch. The settings pages show and change this one. */
    private val _chosenWifiOnlyDownloads = MutableStateFlow(true)
    val chosenWifiOnlyDownloads: StateFlow<Boolean> = _chosenWifiOnlyDownloads.asStateFlow()

    /** Whether downloads wait for an unmetered network: the switch above, or Data saver being on. The download queue reads this one. */
    private val _wifiOnlyDownloads = MutableStateFlow(true)
    val wifiOnlyDownloads: StateFlow<Boolean> = _wifiOnlyDownloads.asStateFlow()

    /** Look for a matching addon recording before playing a YouTube track. */
    private val _preferAddonSources = MutableStateFlow(true)
    val preferAddonSources: StateFlow<Boolean> = _preferAddonSources.asStateFlow()

    private val _bitPerfectUsb = MutableStateFlow(false)
    val bitPerfectUsb: StateFlow<Boolean> = _bitPerfectUsb.asStateFlow()

    /**
     * The folder the user picked for exported tracks (a document tree address). Null until one is picked, and
     * a download can't start before then.
     */
    private val _exportTreeUri = MutableStateFlow<String?>(null)
    val exportTreeUri: StateFlow<String?> = _exportTreeUri.asStateFlow()

    /** One "videoId|extension" entry per track that was exported as a file, e.g. "abc|m4a". */
    private val _exportedTracks = MutableStateFlow<Set<String>>(emptySet())
    val exportedTracks: StateFlow<Set<String>> = _exportedTracks.asStateFlow()

    /**
     * Keep explicitly-labelled songs out of queues and shuffle. On for a house with children:
     * the safe default is to hide a track whose catalogue entry we cannot read either way.
     */
    private val _filterExplicit = MutableStateFlow(false)
    val filterExplicit: StateFlow<Boolean> = _filterExplicit.asStateFlow()

    /**
     * Hide the words of explicit songs too. The lyric providers say nothing about content, so
     * this goes by the song's catalogue flag — a best guess, not a reading of the text.
     */
    private val _hideKidsMusic = MutableStateFlow(true)

    private val _animatedArt = MutableStateFlow(true)

    /** An album's looping animated cover plays over its still cover in the player, when one exists. */
    val animatedArt: StateFlow<Boolean> = _animatedArt.asStateFlow()

    private val _tiltEffect = MutableStateFlow<Boolean?>(null)

    /** The artwork follows a tilt of the phone. Null until the listener chooses: then it is on for capable phones. */
    val tiltEffect: StateFlow<Boolean?> = _tiltEffect.asStateFlow()

    private val _hapticsEnabled = MutableStateFlow(true)

    /** A small vibration on taps of play, skip, like and the mini player. */
    val hapticsEnabled: StateFlow<Boolean> = _hapticsEnabled.asStateFlow()

    private val _videoSideways = MutableStateFlow(true)

    /** Full-screen music video laid on its side inside an upright window; off plays it upright. The portrait view of the video is the player's own picture. */
    val videoSideways: StateFlow<Boolean> = _videoSideways.asStateFlow()

    private val _importsLiked = MutableStateFlow(true)

    /** The songs of a playlist imported from another service are liked too. Chosen where an import is started. */
    val importsLiked: StateFlow<Boolean> = _importsLiked.asStateFlow()

    private val _playlistsFeedLiked = MutableStateFlow(true)

    /** Songs in the playlists of the signed-in account are also kept in Liked Songs, a few playlists at a time. */
    val playlistsFeedLiked: StateFlow<Boolean> = _playlistsFeedLiked.asStateFlow()

    /** Keep children's music (nursery rhymes, kids' channels) out of Home, mixes and suggestions. */
    val hideKidsMusic: StateFlow<Boolean> = _hideKidsMusic.asStateFlow()

    private val _preferSongVersions = MutableStateFlow(true)

    /**
     * When a music video comes up to play, play the album/song version of it instead (looked up once, remembered).
     * Videos stay available through the player's video switch. Off plays whatever the list holds.
     */
    val preferSongVersions: StateFlow<Boolean> = _preferSongVersions.asStateFlow()

    /** Start playback again when a Bluetooth audio device connects, if it was playing within the last 10 minutes. */
    private val _resumeOnBluetooth = MutableStateFlow(false)
    val resumeOnBluetooth: StateFlow<Boolean> = _resumeOnBluetooth.asStateFlow()

    /** Closing the app from recents stops playback and the service. Off keeps playing in the background. */
    private val _stopWhenTaskRemoved = MutableStateFlow(false)
    val stopWhenTaskRemoved: StateFlow<Boolean> = _stopWhenTaskRemoved.asStateFlow()

    /** Move on to the next song when one fails to play. Playback stops with the error after three in a row. */
    private val _skipFailedSongs = MutableStateFlow(true)
    val skipFailedSongs: StateFlow<Boolean> = _skipFailedSongs.asStateFlow()

    /** Keep the shuffle and repeat choices from the last session. */
    private val _rememberShuffleRepeat = MutableStateFlow(true)
    val rememberShuffleRepeat: StateFlow<Boolean> = _rememberShuffleRepeat.asStateFlow()

    /** The repeat and shuffle choices as they were last changed, restored at start when remembered. */
    private val _savedRepeatMode = MutableStateFlow(RepeatMode.OFF)
    val savedRepeatMode: StateFlow<RepeatMode> = _savedRepeatMode.asStateFlow()

    private val _savedShuffle = MutableStateFlow(false)
    val savedShuffle: StateFlow<Boolean> = _savedShuffle.asStateFlow()

    private val _filterExplicitLyrics = MutableStateFlow(false)
    val filterExplicitLyrics: StateFlow<Boolean> = _filterExplicitLyrics.asStateFlow()

    /** Seconds the outgoing song overlaps the next one. 0 is off, which switches straight over. */
    private val _crossfadeSeconds = MutableStateFlow(0)
    val crossfadeSeconds: StateFlow<Int> = _crossfadeSeconds.asStateFlow()

    private val _replayGainMode = MutableStateFlow(MusicReplayGainMode.OFF)
    val replayGainMode: StateFlow<MusicReplayGainMode> = _replayGainMode.asStateFlow()

    /** dB added to the ReplayGain value before it is applied. */
    private val _replayGainPreampDb = MutableStateFlow(0)
    val replayGainPreampDb: StateFlow<Int> = _replayGainPreampDb.asStateFlow()

    /** Start loading the next song while the current one plays. */
    private val _preloadNext = MutableStateFlow(true)
    val preloadNext: StateFlow<Boolean> = _preloadNext.asStateFlow()

    /** Beat-matched blends between songs, on top of the crossfade. Off by default. */
    private val _crossmixEnabled = MutableStateFlow(false)
    val crossmixEnabled: StateFlow<Boolean> = _crossmixEnabled.asStateFlow()

    private val _crossmixStyle = MutableStateFlow(MusicCrossmixStyle.AUTO)
    val crossmixStyle: StateFlow<MusicCrossmixStyle> = _crossmixStyle.asStateFlow()

    private val _transitionMode = MutableStateFlow(MusicTransitionMode.GAPLESS)
    val transitionMode: StateFlow<MusicTransitionMode> = _transitionMode.asStateFlow()

    /** The last crossfade length above zero, so switching Fade off and on again keeps it. */
    private var lastCrossfadeSeconds = DEFAULT_FADE_SECONDS

    /** Crossmix blend length in seconds; 0 lets the style and the songs decide. */
    private val _crossmixLengthSeconds = MutableStateFlow(0)
    val crossmixLengthSeconds: StateFlow<Int> = _crossmixLengthSeconds.asStateFlow()

    /** Nudge the next song's speed so its beats land on the outgoing song's. */
    private val _crossmixMatchBeat = MutableStateFlow(true)
    val crossmixMatchBeat: StateFlow<Boolean> = _crossmixMatchBeat.asStateFlow()

    /** Only blend songs whose tempos are close; any other pair gets the plain fade. */
    private val _crossmixCloseOnly = MutableStateFlow(false)
    val crossmixCloseOnly: StateFlow<Boolean> = _crossmixCloseOnly.asStateFlow()

    /** A short volume ramp when playback is paused, resumed or skipped. */
    private val _fadeOnTransport = MutableStateFlow(true)
    val fadeOnTransport: StateFlow<Boolean> = _fadeOnTransport.asStateFlow()

    /** False bypasses the equalizer and the preamp, so songs play untouched by both. */
    private val _equalizerEnabled = MutableStateFlow(true)
    val equalizerEnabled: StateFlow<Boolean> = _equalizerEnabled.asStateFlow()

    /** Gain in dB applied ahead of the equalizer. Separate from ReplayGain. */
    private val _equalizerPreampDb = MutableStateFlow(0)
    val equalizerPreampDb: StateFlow<Int> = _equalizerPreampDb.asStateFlow()

    /** Cover (the artwork across the top) or Turntable (the cover on a spinning record). */
    private val _playerStyle = MutableStateFlow(MusicPlayerStyle.COVER)
    val playerStyle: StateFlow<MusicPlayerStyle> = _playerStyle.asStateFlow()

    /** Comfortable keeps the design's gaps; Compact tightens them for small screens. */
    private val _playerSpacing = MutableStateFlow(MusicPlayerSpacing.COMFORTABLE)
    val playerSpacing: StateFlow<MusicPlayerSpacing> = _playerSpacing.asStateFlow()

    private val _showQualityBadge = MutableStateFlow(true)

    /** Shows the LOSSLESS, HI-RES, HIGH or STANDARD badge beside Stream info on the player. */
    val showQualityBadge: StateFlow<Boolean> = _showQualityBadge.asStateFlow()

    private val _librarySongSort = MutableStateFlow("title")

    /** How the Library's Songs page is ordered: "recent", "title", "artist" or "album". */
    val librarySongSort: StateFlow<String> = _librarySongSort.asStateFlow()

    private val _librarySongSortDesc = MutableStateFlow(false)

    /** True when that order runs the other way round: oldest first, or Z to A. */
    val librarySongSortDesc: StateFlow<Boolean> = _librarySongSortDesc.asStateFlow()

    private val _videoInPlayer = MutableStateFlow("wifi")

    /** When a song's music video plays in the cover of the player: "off", "wifi" (not on a metered connection) or "always". */
    val videoInPlayer: StateFlow<String> = _videoInPlayer.asStateFlow()

    private val _exportFormat = MutableStateFlow("m4a")

    /** The file type a saved copy of a downloaded song is made in: "m4a" (original quality) or "mp3". */
    val exportFormat: StateFlow<String> = _exportFormat.asStateFlow()

    private val _songCacheMb = MutableStateFlow(DEFAULT_SONG_CACHE_MB)

    /** Size of the streamed-song cache in MB. The cache is opened once, so a new size applies at the next start. */
    val songCacheMb: StateFlow<Int> = _songCacheMb.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val store = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = store
        _chosenAudioQuality.value = runCatching {
            MusicAudioQuality.valueOf(store.getString(KEY_QUALITY, null).orEmpty())
        }.getOrDefault(MusicAudioQuality.HIGH)
        _autoplay.value = store.getBoolean(KEY_AUTOPLAY, true)
        _skipSilence.value = store.getBoolean(KEY_SKIP_SILENCE, false)
        _speedSound.value = MusicSpeedSound(
            speed = store.getFloat(KEY_SPEED, 1.0f),
            preservePitch = store.getBoolean(KEY_PRESERVE_PITCH, true),
            semitones = store.getInt(KEY_SEMITONES, 0),
            reverb = store.getBoolean(KEY_REVERB, false),
        ).safe()
        _playbackSpeed.value = _speedSound.value.speed
        _fadeSeconds.value = store.getInt(KEY_FADE, 0).coerceIn(0, 4)
        _equalizerPreset.value = runCatching {
            MusicEqualizerPreset.valueOf(store.getString(KEY_EQUALIZER, null).orEmpty())
        }.getOrDefault(MusicEqualizerPreset.OFF)
        _downloadQuality.value = runCatching {
            MusicAudioQuality.valueOf(store.getString(KEY_DOWNLOAD_QUALITY, null).orEmpty())
        }.getOrDefault(MusicAudioQuality.HIGH)
        _chosenWifiOnlyDownloads.value = store.getBoolean(KEY_WIFI_ONLY_DOWNLOADS, true)
        _showQualityBadge.value = store.getBoolean(KEY_SHOW_QUALITY_BADGE, true)
        _exportFormat.value = if (store.getString(KEY_EXPORT_FORMAT, null) == "mp3") "mp3" else "m4a"
        _videoInPlayer.value = store.getString(KEY_VIDEO_IN_PLAYER, null)?.takeIf { it in setOf("off", "wifi", "always") } ?: "wifi"
        _librarySongSort.value = store.getString(KEY_LIBRARY_SORT, null)?.takeIf { it in setOf("recent", "title", "artist", "album") } ?: "title"
        _librarySongSortDesc.value = store.getBoolean(KEY_LIBRARY_SORT_DESC, false)
        store.getInt(KEY_SONG_CACHE_MB, DEFAULT_SONG_CACHE_MB).let { saved ->
            _songCacheMb.value = if (saved in SONG_CACHE_CHOICES_MB) saved else DEFAULT_SONG_CACHE_MB
        }
        _dataSaverEnabled.value = store.getBoolean(KEY_DATA_SAVER, false)
        _preferAddonSources.value = store.getBoolean(KEY_PREFER_ADDON_SOURCES, true)
        _bitPerfectUsb.value = store.getBoolean(KEY_BIT_PERFECT_USB, false)
        _exportTreeUri.value = store.getString(KEY_EXPORT_TREE_URI, null)
        _filterExplicit.value = store.getBoolean(KEY_FILTER_EXPLICIT, false)
        _filterExplicitLyrics.value = store.getBoolean(KEY_FILTER_EXPLICIT_LYRICS, false)
        _preferSongVersions.value = store.getBoolean(KEY_PREFER_SONG_VERSIONS, true)
        _hideKidsMusic.value = store.getBoolean(KEY_HIDE_KIDS_MUSIC, true)
        _playlistsFeedLiked.value = store.getBoolean(KEY_PLAYLISTS_FEED_LIKED, true)
        _importsLiked.value = store.getBoolean(KEY_IMPORTS_LIKED, true)
        _videoSideways.value = store.getBoolean(KEY_VIDEO_SIDEWAYS, true)
        _hapticsEnabled.value = store.getBoolean(KEY_HAPTICS, true)
        _animatedArt.value = store.getBoolean(KEY_ANIMATED_ART, true)
        _tiltEffect.value = if (store.contains(KEY_TILT_EFFECT)) store.getBoolean(KEY_TILT_EFFECT, true) else null
        _resumeOnBluetooth.value = store.getBoolean(KEY_RESUME_ON_BLUETOOTH, false)
        _stopWhenTaskRemoved.value = store.getBoolean(KEY_STOP_WHEN_TASK_REMOVED, false)
        _skipFailedSongs.value = store.getBoolean(KEY_SKIP_FAILED_SONGS, true)
        _rememberShuffleRepeat.value = store.getBoolean(KEY_REMEMBER_SHUFFLE_REPEAT, true)
        _savedRepeatMode.value = runCatching {
            RepeatMode.valueOf(store.getString(KEY_SAVED_REPEAT_MODE, null).orEmpty())
        }.getOrDefault(RepeatMode.OFF)
        _savedShuffle.value = store.getBoolean(KEY_SAVED_SHUFFLE, false)
        _exportedTracks.value = store.getStringSet(KEY_EXPORTED, emptySet()).orEmpty().toSet()
        _crossfadeSeconds.value = store.getInt(KEY_CROSSFADE_SECONDS, 0).coerceIn(0, CROSSFADE_MAX_SECONDS)
        _replayGainMode.value = runCatching {
            MusicReplayGainMode.valueOf(store.getString(KEY_REPLAY_GAIN, null).orEmpty())
        }.getOrDefault(MusicReplayGainMode.OFF)
        _replayGainPreampDb.value = store.getInt(KEY_REPLAY_GAIN_PREAMP, 0).coerceIn(-6, 6)
        _preloadNext.value = store.getBoolean(KEY_PRELOAD_NEXT, true)
        _crossmixEnabled.value = store.getBoolean(KEY_CROSSMIX, false)
        _crossmixStyle.value = runCatching {
            MusicCrossmixStyle.valueOf(store.getString(KEY_CROSSMIX_STYLE, null).orEmpty())
        }.getOrDefault(MusicCrossmixStyle.AUTO)
        lastCrossfadeSeconds = store.getInt(KEY_CROSSFADE_LAST, DEFAULT_FADE_SECONDS)
            .coerceIn(1, CROSSFADE_MAX_SECONDS)
        _crossmixLengthSeconds.value = normalizeCrossmixLength(store.getInt(KEY_CROSSMIX_LENGTH, 0))
        _crossmixMatchBeat.value = store.getBoolean(KEY_CROSSMIX_MATCH_BEAT, true)
        _crossmixCloseOnly.value = store.getBoolean(KEY_CROSSMIX_CLOSE_ONLY, false)
        _fadeOnTransport.value = store.getBoolean(KEY_FADE_ON_TRANSPORT, true)
        _equalizerEnabled.value = store.getBoolean(KEY_EQ_ENABLED, true)
        _equalizerPreampDb.value = store.getInt(KEY_EQ_PREAMP, 0).coerceIn(PREAMP_MIN_DB, PREAMP_MAX_DB)
        _playerStyle.value = runCatching {
            MusicPlayerStyle.valueOf(store.getString(KEY_PLAYER_STYLE, null).orEmpty())
        }.getOrDefault(MusicPlayerStyle.COVER)
        _playerSpacing.value = runCatching {
            MusicPlayerSpacing.valueOf(store.getString(KEY_PLAYER_SPACING, null).orEmpty())
        }.getOrDefault(MusicPlayerSpacing.COMFORTABLE)
        // The old "track transition" fade (out to silence, then in) is now the Fade mode's overlap.
        if (_crossfadeSeconds.value == 0 && !_crossmixEnabled.value && _fadeSeconds.value > 0) {
            val migrated = _fadeSeconds.value.coerceIn(1, CROSSFADE_MAX_SECONDS)
            _crossfadeSeconds.value = migrated
            _fadeSeconds.value = 0
            edit {
                putInt(KEY_CROSSFADE_SECONDS, migrated)
                putInt(KEY_FADE, 0)
            }
        }
        if (_crossfadeSeconds.value > 0) lastCrossfadeSeconds = _crossfadeSeconds.value
        _transitionMode.value = reconcileTransitionMode(
            previous = runCatching {
                MusicTransitionMode.valueOf(store.getString(KEY_TRANSITION_MODE, null).orEmpty())
            }.getOrNull(),
            crossmixEnabled = _crossmixEnabled.value,
            crossfadeSeconds = _crossfadeSeconds.value,
        )
        recomputeEffective(reapplyToPlayer = false)
        MusicDataSaver.start(context) { recomputeEffective(reapplyToPlayer = true) }
    }

    /**
     * Works out what Data saver changes: the quality streaming uses, whether downloads wait for Wi-Fi, and
     * whether it is saving right now. Called when the choice, the switch or the connection changes. When the
     * quality in use changes mid-song, the player is told so it takes effect without waiting for the next song.
     */
    @Synchronized
    private fun recomputeEffective(reapplyToPlayer: Boolean) {
        val saving = MusicDataSaverPolicy.active(_dataSaverEnabled.value, MusicDataSaver.onMobileData.value)
        val quality = MusicDataSaverPolicy.effectiveQuality(_chosenAudioQuality.value, saving)
        val qualityChanged = quality != _audioQuality.value
        _dataSaverActive.value = saving
        _audioQuality.value = quality
        _wifiOnlyDownloads.value = MusicDataSaverPolicy.downloadsWaitForWifi(
            _chosenWifiOnlyDownloads.value,
            _dataSaverEnabled.value,
        )
        if (reapplyToPlayer && qualityChanged) applyQualityToPlayer()
    }

    /** Hands the quality in use to the player, on the main thread. */
    private fun applyQualityToPlayer() {
        Handler(Looper.getMainLooper()).post {
            applyingEffectiveQuality = true
            try {
                MusicPlayer.setAudioQuality(_audioQuality.value)
            } finally {
                applyingEffectiveQuality = false
            }
        }
    }

    /** Keeps the mode in step when the crossfade or crossmix settings are changed one by one. */
    private fun syncTransitionMode() {
        val mode = reconcileTransitionMode(
            previous = _transitionMode.value,
            crossmixEnabled = _crossmixEnabled.value,
            crossfadeSeconds = _crossfadeSeconds.value,
        )
        _transitionMode.value = mode
        edit { putString(KEY_TRANSITION_MODE, mode.name) }
    }

    /**
     * Picks a transition mode by setting what it stands for: Fade turns on the crossfade (at its
     * last length), Crossmix turns on the crossmix switch (its crossfade length stays as the plain
     * fade for pairs it cannot blend), Gapless and Off clear both. Every mode but Off also turns on
     * preloading the next song, which they all need.
     */
    fun setTransitionMode(mode: MusicTransitionMode) {
        val crossmix = mode == MusicTransitionMode.CROSSMIX
        val crossfade = when (mode) {
            MusicTransitionMode.FADE -> lastCrossfadeSeconds
            MusicTransitionMode.CROSSMIX -> _crossfadeSeconds.value
            else -> 0
        }
        _crossmixEnabled.value = crossmix
        _crossfadeSeconds.value = crossfade
        _fadeSeconds.value = 0
        _transitionMode.value = mode
        val preload = mode != MusicTransitionMode.OFF
        if (preload) _preloadNext.value = true
        edit {
            putBoolean(KEY_CROSSMIX, crossmix)
            putInt(KEY_CROSSFADE_SECONDS, crossfade)
            putInt(KEY_FADE, 0)
            putString(KEY_TRANSITION_MODE, mode.name)
            if (preload) putBoolean(KEY_PRELOAD_NEXT, true)
        }
    }

    fun setCrossfadeSeconds(value: Int) {
        val safe = value.coerceIn(0, CROSSFADE_MAX_SECONDS)
        _crossfadeSeconds.value = safe
        if (safe > 0) lastCrossfadeSeconds = safe
        edit {
            putInt(KEY_CROSSFADE_SECONDS, safe)
            if (safe > 0) putInt(KEY_CROSSFADE_LAST, safe)
        }
        syncTransitionMode()
    }

    fun setCrossmixLengthSeconds(value: Int) {
        val safe = normalizeCrossmixLength(value)
        _crossmixLengthSeconds.value = safe
        edit { putInt(KEY_CROSSMIX_LENGTH, safe) }
    }

    fun setCrossmixMatchBeat(value: Boolean) {
        _crossmixMatchBeat.value = value
        edit { putBoolean(KEY_CROSSMIX_MATCH_BEAT, value) }
    }

    fun setCrossmixCloseOnly(value: Boolean) {
        _crossmixCloseOnly.value = value
        edit { putBoolean(KEY_CROSSMIX_CLOSE_ONLY, value) }
    }

    fun setFadeOnTransport(value: Boolean) {
        _fadeOnTransport.value = value
        edit { putBoolean(KEY_FADE_ON_TRANSPORT, value) }
    }

    fun setEqualizerEnabled(value: Boolean) {
        _equalizerEnabled.value = value
        edit { putBoolean(KEY_EQ_ENABLED, value) }
    }

    fun setEqualizerPreampDb(value: Int) {
        val safe = value.coerceIn(PREAMP_MIN_DB, PREAMP_MAX_DB)
        _equalizerPreampDb.value = safe
        edit { putInt(KEY_EQ_PREAMP, safe) }
    }

    /** The planner options these settings stand for. */
    internal fun crossmixOptions(): MusicCrossmixOptions = MusicCrossmixOptions(
        matchBeat = _crossmixMatchBeat.value,
        closeOnly = _crossmixCloseOnly.value,
        targetLengthMs = _crossmixLengthSeconds.value.takeIf { it > 0 }?.let { it * 1_000L },
    )

    fun setReplayGainMode(value: MusicReplayGainMode) {
        _replayGainMode.value = value
        edit { putString(KEY_REPLAY_GAIN, value.name) }
    }

    fun setReplayGainPreampDb(value: Int) {
        val safe = value.coerceIn(-6, 6)
        _replayGainPreampDb.value = safe
        edit { putInt(KEY_REPLAY_GAIN_PREAMP, safe) }
    }

    fun setPreloadNext(value: Boolean) {
        _preloadNext.value = value
        edit { putBoolean(KEY_PRELOAD_NEXT, value) }
    }

    fun setCrossmixEnabled(value: Boolean) {
        _crossmixEnabled.value = value
        edit { putBoolean(KEY_CROSSMIX, value) }
        syncTransitionMode()
    }

    fun setCrossmixStyle(value: MusicCrossmixStyle) {
        _crossmixStyle.value = value
        edit { putString(KEY_CROSSMIX_STYLE, value.name) }
    }

    /** Remembers that [videoId] was exported as [extension], so its row can say so. */
    fun markExported(videoId: String, extension: String) {
        val entry = "$videoId|$extension"
        if (entry in _exportedTracks.value) return
        _exportedTracks.value = _exportedTracks.value + entry
        edit { putStringSet(KEY_EXPORTED, _exportedTracks.value) }
    }

    /**
     * Remembers the listener's quality choice. The player calls this too when it is handed a quality, and
     * that call is ignored while this object is applying the quality in use (see [applyQualityToPlayer]).
     */
    fun setAudioQuality(value: MusicAudioQuality) {
        if (applyingEffectiveQuality) return
        _chosenAudioQuality.value = value
        edit { putString(KEY_QUALITY, value.name) }
        recomputeEffective(reapplyToPlayer = false)
    }

    /** The settings pages pick a quality here: it is remembered and the player is given the quality that now applies. */
    fun chooseAudioQuality(value: MusicAudioQuality) {
        setAudioQuality(value)
        applyQualityToPlayer()
    }

    fun setDataSaverEnabled(value: Boolean) {
        _dataSaverEnabled.value = value
        edit { putBoolean(KEY_DATA_SAVER, value) }
        recomputeEffective(reapplyToPlayer = true)
    }

    fun setAutoplay(value: Boolean) {
        _autoplay.value = value
        edit { putBoolean(KEY_AUTOPLAY, value) }
    }

    fun setSkipSilence(value: Boolean) {
        _skipSilence.value = value
        edit { putBoolean(KEY_SKIP_SILENCE, value) }
    }

    internal fun setSpeedSound(value: MusicSpeedSound) {
        val safe = value.safe()
        _speedSound.value = safe
        _playbackSpeed.value = safe.speed
        edit {
            putFloat(KEY_SPEED, safe.speed)
            putBoolean(KEY_PRESERVE_PITCH, safe.preservePitch)
            putInt(KEY_SEMITONES, safe.semitones)
            putBoolean(KEY_REVERB, safe.reverb)
        }
    }

    fun setFadeSeconds(value: Int) {
        val safe = value.coerceIn(0, 4)
        _fadeSeconds.value = safe
        edit { putInt(KEY_FADE, safe) }
    }

    fun setEqualizerPreset(value: MusicEqualizerPreset) {
        _equalizerPreset.value = value
        edit { putString(KEY_EQUALIZER, value.name) }
    }

    fun setDownloadQuality(value: MusicAudioQuality) {
        _downloadQuality.value = value
        edit { putString(KEY_DOWNLOAD_QUALITY, value.name) }
    }

    fun setWifiOnlyDownloads(value: Boolean) {
        _chosenWifiOnlyDownloads.value = value
        edit { putBoolean(KEY_WIFI_ONLY_DOWNLOADS, value) }
        recomputeEffective(reapplyToPlayer = false)
    }

    fun setPreferAddonSources(value: Boolean) {
        _preferAddonSources.value = value
        edit { putBoolean(KEY_PREFER_ADDON_SOURCES, value) }
    }

    fun setBitPerfectUsb(value: Boolean) {
        _bitPerfectUsb.value = value
        edit { putBoolean(KEY_BIT_PERFECT_USB, value) }
    }

    /** Sets the folder exported tracks go to. Null clears it, and downloads then wait for a folder to be picked. */
    fun setExportTreeUri(value: String?) {
        _exportTreeUri.value = value
        edit { if (value == null) remove(KEY_EXPORT_TREE_URI) else putString(KEY_EXPORT_TREE_URI, value) }
    }

    fun setFilterExplicit(value: Boolean) {
        _filterExplicit.value = value
        edit { putBoolean(KEY_FILTER_EXPLICIT, value) }
    }

    fun setAnimatedArt(value: Boolean) {
        _animatedArt.value = value
        edit { putBoolean(KEY_ANIMATED_ART, value) }
    }

    fun setTiltEffect(value: Boolean) {
        _tiltEffect.value = value
        edit { putBoolean(KEY_TILT_EFFECT, value) }
    }

    fun setHapticsEnabled(value: Boolean) {
        _hapticsEnabled.value = value
        edit { putBoolean(KEY_HAPTICS, value) }
    }

    fun setVideoSideways(value: Boolean) {
        _videoSideways.value = value
        edit { putBoolean(KEY_VIDEO_SIDEWAYS, value) }
    }

    fun setImportsLiked(value: Boolean) {
        _importsLiked.value = value
        edit { putBoolean(KEY_IMPORTS_LIKED, value) }
    }

    fun setPlaylistsFeedLiked(value: Boolean) {
        _playlistsFeedLiked.value = value
        edit { putBoolean(KEY_PLAYLISTS_FEED_LIKED, value) }
    }

    fun setHideKidsMusic(value: Boolean) {
        _hideKidsMusic.value = value
        edit { putBoolean(KEY_HIDE_KIDS_MUSIC, value) }
    }

    fun setPreferSongVersions(value: Boolean) {
        _preferSongVersions.value = value
        edit { putBoolean(KEY_PREFER_SONG_VERSIONS, value) }
    }

    fun setResumeOnBluetooth(value: Boolean) {
        _resumeOnBluetooth.value = value
        edit { putBoolean(KEY_RESUME_ON_BLUETOOTH, value) }
    }

    fun setStopWhenTaskRemoved(value: Boolean) {
        _stopWhenTaskRemoved.value = value
        edit { putBoolean(KEY_STOP_WHEN_TASK_REMOVED, value) }
    }

    fun setSkipFailedSongs(value: Boolean) {
        _skipFailedSongs.value = value
        edit { putBoolean(KEY_SKIP_FAILED_SONGS, value) }
    }

    fun setRememberShuffleRepeat(value: Boolean) {
        _rememberShuffleRepeat.value = value
        edit { putBoolean(KEY_REMEMBER_SHUFFLE_REPEAT, value) }
    }

    /** Saves the repeat and shuffle choices as they are now. */
    fun saveShuffleRepeat(repeat: RepeatMode, shuffle: Boolean) {
        _savedRepeatMode.value = repeat
        _savedShuffle.value = shuffle
        edit {
            putString(KEY_SAVED_REPEAT_MODE, repeat.name)
            putBoolean(KEY_SAVED_SHUFFLE, shuffle)
        }
    }

    fun setFilterExplicitLyrics(value: Boolean) {
        _filterExplicitLyrics.value = value
        edit { putBoolean(KEY_FILTER_EXPLICIT_LYRICS, value) }
    }

    fun setPlayerStyle(value: MusicPlayerStyle) {
        _playerStyle.value = value
        edit { putString(KEY_PLAYER_STYLE, value.name) }
    }

    fun setPlayerSpacing(value: MusicPlayerSpacing) {
        _playerSpacing.value = value
        edit { putString(KEY_PLAYER_SPACING, value.name) }
    }

    fun setLibrarySongSort(key: String, descending: Boolean) {
        val safe = key.takeIf { it in setOf("recent", "title", "artist", "album") } ?: "title"
        _librarySongSort.value = safe
        _librarySongSortDesc.value = descending
        edit {
            putString(KEY_LIBRARY_SORT, safe)
            putBoolean(KEY_LIBRARY_SORT_DESC, descending)
        }
    }

    fun setVideoInPlayer(mode: String) {
        val safe = mode.takeIf { it in setOf("off", "wifi", "always") } ?: "wifi"
        _videoInPlayer.value = safe
        edit { putString(KEY_VIDEO_IN_PLAYER, safe) }
    }

    fun setExportFormat(extension: String) {
        val safe = if (extension.equals("mp3", ignoreCase = true)) "mp3" else "m4a"
        _exportFormat.value = safe
        edit { putString(KEY_EXPORT_FORMAT, safe) }
    }

    fun setShowQualityBadge(value: Boolean) {
        _showQualityBadge.value = value
        edit { putBoolean(KEY_SHOW_QUALITY_BADGE, value) }
    }

    fun setSongCacheMb(value: Int) {
        val safe = if (value in SONG_CACHE_CHOICES_MB) value else DEFAULT_SONG_CACHE_MB
        _songCacheMb.value = safe
        edit { putInt(KEY_SONG_CACHE_MB, safe) }
    }

    private inline fun edit(block: SharedPreferences.Editor.() -> Unit) {
        val editor = prefs?.edit() ?: return
        editor.block()
        editor.apply()
    }
}
