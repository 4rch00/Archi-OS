package com.nuvio.app.music

import com.nuvio.app.features.player.PlaybackSpeedRange
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.compose_action_off
import nuvio.composeapp.generated.resources.music_equalizer_bass
import nuvio.composeapp.generated.resources.music_equalizer_flat
import nuvio.composeapp.generated.resources.music_equalizer_rock
import nuvio.composeapp.generated.resources.music_equalizer_vocal
import nuvio.composeapp.generated.resources.music_quality_high
import nuvio.composeapp.generated.resources.music_quality_high_detail
import nuvio.composeapp.generated.resources.music_quality_low
import nuvio.composeapp.generated.resources.music_quality_low_detail
import nuvio.composeapp.generated.resources.music_quality_medium
import nuvio.composeapp.generated.resources.music_quality_medium_detail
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

/**
 * The Music section's playback preferences. These are deliberately separate from Nuvio's
 * video-player settings: the music player has its own queue, speed and audio effects.
 */
object MusicSettings {
    private const val PREFS_NAME = "nuvio_music_settings"
    private const val KEY_QUALITY = "audio_quality"
    private const val KEY_AUTOPLAY = "autoplay"
    private const val KEY_SKIP_SILENCE = "skip_silence"
    private const val KEY_SPEED = "playback_speed"
    private const val KEY_FADE = "fade_seconds"
    private const val KEY_EQUALIZER = "equalizer_preset"
    private const val KEY_DOWNLOAD_QUALITY = "download_quality"
    private const val KEY_WIFI_ONLY_DOWNLOADS = "wifi_only_downloads"
    private const val KEY_PREFER_ADDON_SOURCES = "prefer_addon_sources"
    private const val KEY_BIT_PERFECT_USB = "bit_perfect_usb"
    private const val KEY_EXPORT_TREE_URI = "export_tree_uri"
    private const val KEY_FILTER_EXPLICIT = "filter_explicit"
    private const val KEY_FILTER_EXPLICIT_LYRICS = "filter_explicit_lyrics"
    private const val KEY_EXPORTED = "exported_tracks"
    private const val KEY_DISLIKED = "disliked_song_keys"

    private val SONG_KEY_PARENS = Regex("\\([^)]*\\)")
    private val SONG_KEY_BRACKETS = Regex("\\[[^\\]]*\\]")
    private val SONG_KEY_VERSION_SUFFIX = Regex(
        """\s+-\s+(remaster.*|live.*|official.*|karaoke.*|instrumental.*|acoustic.*|sped up.*|slowed.*)$"""
    )

    private val lock = SynchronizedObject()
    private var initialized = false

    private val _audioQuality = MutableStateFlow(MusicAudioQuality.HIGH)
    val audioQuality: StateFlow<MusicAudioQuality> = _audioQuality.asStateFlow()

    private val _autoplay = MutableStateFlow(true)
    val autoplay: StateFlow<Boolean> = _autoplay.asStateFlow()

    private val _skipSilence = MutableStateFlow(false)
    val skipSilence: StateFlow<Boolean> = _skipSilence.asStateFlow()

    private val _playbackSpeed = MutableStateFlow(1.0f)
    val playbackSpeed: StateFlow<Float> = _playbackSpeed.asStateFlow()

    /** 0 = gapless, otherwise the fade-in/fade-out length in seconds. */
    private val _fadeSeconds = MutableStateFlow(0)
    val fadeSeconds: StateFlow<Int> = _fadeSeconds.asStateFlow()

    private val _equalizerPreset = MutableStateFlow(MusicEqualizerPreset.OFF)
    val equalizerPreset: StateFlow<MusicEqualizerPreset> = _equalizerPreset.asStateFlow()

    private val _downloadQuality = MutableStateFlow(MusicAudioQuality.HIGH)
    val downloadQuality: StateFlow<MusicAudioQuality> = _downloadQuality.asStateFlow()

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

    /** Songs the listener thumbs-downed, keyed by [songKey] so every version stays hidden. */
    private val _disliked = MutableStateFlow<Set<String>>(emptySet())
    val disliked: StateFlow<Set<String>> = _disliked.asStateFlow()

    fun isDisliked(key: String): Boolean = key in _disliked.value

    fun setDisliked(key: String, disliked: Boolean) {
        if (key.isBlank()) return
        synchronized(lock) {
            val next = if (disliked) _disliked.value + key else _disliked.value - key
            if (next == _disliked.value) return
            _disliked.value = next
            MusicPrefs.putStringSet(PREFS_NAME, KEY_DISLIKED, next)
        }
    }

    /**
     * One song-and-artist identity across versions: titles lose "(Remastered)"-style tails and
     * featured-artist credits, artists lose their featured tail, everything else folds plain.
     */
    fun songKey(title: String, artist: String): String {
        fun norm(raw: String): String {
            var v = MusicMatchKeys.foldAccents(raw).lowercase()
            v = v.replace(SONG_KEY_PARENS, " ")
            v = v.replace(SONG_KEY_BRACKETS, " ")
            v = v.substringBefore(" feat").substringBefore(" ft.").substringBefore(" featuring")
            v = v.replace(SONG_KEY_VERSION_SUFFIX, " ")
            v = v.trimEnd('-', '–', '—', ' ')
            v = v.filter { it.isLetterOrDigit() || it == ' ' }
            return v.split(' ').filter { it.isNotEmpty() }.joinToString(" ")
        }
        val primaryArtist = artist.substringBefore(" feat").substringBefore(" ft.").substringBefore(" featuring")
        return norm(title) + "|" + norm(primaryArtist)
    }

    fun songKey(song: Song): String =
        songKey(song.title, song.artist.ifBlank { song.artists.firstOrNull()?.name.orEmpty() })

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
    private val _filterExplicitLyrics = MutableStateFlow(false)
    val filterExplicitLyrics: StateFlow<Boolean> = _filterExplicitLyrics.asStateFlow()

    fun init() {
        synchronized(lock) {
            if (initialized) return
            initialized = true
            load()
        }
    }

    private fun load() {
        _audioQuality.value = runCatching {
            MusicAudioQuality.valueOf(MusicPrefs.getString(PREFS_NAME, KEY_QUALITY).orEmpty())
        }.getOrDefault(MusicAudioQuality.HIGH)
        _autoplay.value = MusicPrefs.getBoolean(PREFS_NAME, KEY_AUTOPLAY, true)
        _skipSilence.value = MusicPrefs.getBoolean(PREFS_NAME, KEY_SKIP_SILENCE, false)
        _playbackSpeed.value = PlaybackSpeedRange.Music.clamp(MusicPrefs.getFloat(PREFS_NAME, KEY_SPEED, 1.0f))
        _fadeSeconds.value = MusicPrefs.getInt(PREFS_NAME, KEY_FADE, 0).coerceIn(0, 4)
        _equalizerPreset.value = runCatching {
            MusicEqualizerPreset.valueOf(MusicPrefs.getString(PREFS_NAME, KEY_EQUALIZER).orEmpty())
        }.getOrDefault(MusicEqualizerPreset.OFF)
        _downloadQuality.value = runCatching {
            MusicAudioQuality.valueOf(MusicPrefs.getString(PREFS_NAME, KEY_DOWNLOAD_QUALITY).orEmpty())
        }.getOrDefault(MusicAudioQuality.HIGH)
        _wifiOnlyDownloads.value = MusicPrefs.getBoolean(PREFS_NAME, KEY_WIFI_ONLY_DOWNLOADS, true)
        _preferAddonSources.value = MusicPrefs.getBoolean(PREFS_NAME, KEY_PREFER_ADDON_SOURCES, true)
        _bitPerfectUsb.value = MusicPrefs.getBoolean(PREFS_NAME, KEY_BIT_PERFECT_USB, false)
        _exportTreeUri.value = MusicPrefs.getString(PREFS_NAME, KEY_EXPORT_TREE_URI)
        _filterExplicit.value = MusicPrefs.getBoolean(PREFS_NAME, KEY_FILTER_EXPLICIT, false)
        _filterExplicitLyrics.value = MusicPrefs.getBoolean(PREFS_NAME, KEY_FILTER_EXPLICIT_LYRICS, false)
        _exportedTracks.value = MusicPrefs.getStringSet(PREFS_NAME, KEY_EXPORTED).orEmpty()
        // Fold accents on load so keys saved before accent-insensitive matching keep matching.
        _disliked.value = MusicPrefs.getStringSet(PREFS_NAME, KEY_DISLIKED).orEmpty()
            .map { MusicMatchKeys.foldAccents(it) }
            .toSet()
    }

    /** Remembers that [videoId] was exported as [extension], so its row can say so. */
    fun markExported(videoId: String, extension: String) {
        val entry = "$videoId|$extension"
        if (entry in _exportedTracks.value) return
        _exportedTracks.value = _exportedTracks.value + entry
        MusicPrefs.putStringSet(PREFS_NAME, KEY_EXPORTED, _exportedTracks.value)
    }

    fun setAudioQuality(value: MusicAudioQuality) {
        _audioQuality.value = value
        MusicPrefs.putString(PREFS_NAME, KEY_QUALITY, value.name)
    }

    fun setAutoplay(value: Boolean) {
        _autoplay.value = value
        MusicPrefs.putBoolean(PREFS_NAME, KEY_AUTOPLAY, value)
    }

    fun setSkipSilence(value: Boolean) {
        _skipSilence.value = value
        MusicPrefs.putBoolean(PREFS_NAME, KEY_SKIP_SILENCE, value)
    }

    fun setPlaybackSpeed(value: Float) {
        val safe = PlaybackSpeedRange.Music.clamp(value)
        _playbackSpeed.value = safe
        MusicPrefs.putFloat(PREFS_NAME, KEY_SPEED, safe)
    }

    fun setFadeSeconds(value: Int) {
        val safe = value.coerceIn(0, 4)
        _fadeSeconds.value = safe
        MusicPrefs.putInt(PREFS_NAME, KEY_FADE, safe)
    }

    fun setEqualizerPreset(value: MusicEqualizerPreset) {
        _equalizerPreset.value = value
        MusicPrefs.putString(PREFS_NAME, KEY_EQUALIZER, value.name)
    }

    fun setDownloadQuality(value: MusicAudioQuality) {
        _downloadQuality.value = value
        MusicPrefs.putString(PREFS_NAME, KEY_DOWNLOAD_QUALITY, value.name)
    }

    fun setWifiOnlyDownloads(value: Boolean) {
        _wifiOnlyDownloads.value = value
        MusicPrefs.putBoolean(PREFS_NAME, KEY_WIFI_ONLY_DOWNLOADS, value)
    }

    fun setPreferAddonSources(value: Boolean) {
        _preferAddonSources.value = value
        MusicPrefs.putBoolean(PREFS_NAME, KEY_PREFER_ADDON_SOURCES, value)
    }

    fun setBitPerfectUsb(value: Boolean) {
        _bitPerfectUsb.value = value
        MusicPrefs.putBoolean(PREFS_NAME, KEY_BIT_PERFECT_USB, value)
    }

    /** Sets the folder exported tracks go to. Null clears it, and downloads then wait for a folder to be picked. */
    fun setExportTreeUri(value: String?) {
        _exportTreeUri.value = value
        if (value == null) {
            MusicPrefs.remove(PREFS_NAME, KEY_EXPORT_TREE_URI)
        } else {
            MusicPrefs.putString(PREFS_NAME, KEY_EXPORT_TREE_URI, value)
        }
    }

    fun setFilterExplicit(value: Boolean) {
        _filterExplicit.value = value
        MusicPrefs.putBoolean(PREFS_NAME, KEY_FILTER_EXPLICIT, value)
    }

    fun setFilterExplicitLyrics(value: Boolean) {
        _filterExplicitLyrics.value = value
        MusicPrefs.putBoolean(PREFS_NAME, KEY_FILTER_EXPLICIT_LYRICS, value)
    }
}
