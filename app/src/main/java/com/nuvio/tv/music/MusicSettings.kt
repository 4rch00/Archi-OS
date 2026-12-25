package com.nuvio.tv.music

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.tv.core.audio.EqualizerOwner
import com.nuvio.tv.core.audio.SevenBandEqualizerProfile
import com.nuvio.tv.core.audio.SevenBandEqualizerSettings
import com.nuvio.tv.core.audio.SevenBandPreset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Bitrate ceiling applied to the audio track selected from the stream. */
enum class MusicAudioQuality(
    val label: String,
    val detail: String,
    val maxKbps: Int
) {
    LOW("Low", "~96 kbps · saves data", 96),
    MEDIUM("Medium", "~192 kbps", 192),
    HIGH("High", "Best available", 320)
}

/**
 * The Music section's playback preferences. These are deliberately separate from Nuvio's
 * video-player settings: the music player has its own queue, speed and audio effects.
 */
object MusicSettings {
    private const val PREFS_NAME = "nuvio_music_settings"
    private const val KEY_QUALITY = "audio_quality"
    private const val KEY_AUTOPLAY = "autoplay"
    private const val KEY_SKIP_FAILED_SONGS = "skip_failed_songs"
    private const val KEY_PREFER_SONG_VERSIONS = "prefer_song_versions"
    private const val KEY_HIDE_KIDS_MUSIC = "hide_kids_music"
    private const val KEY_SKIP_SILENCE = "skip_silence"
    private const val KEY_SPEED = "playback_speed"
    private const val KEY_FADE = "fade_seconds"
    private const val KEY_EQUALIZER = "equalizer_preset"
    private const val KEY_DOWNLOAD_QUALITY = "download_quality"
    private const val KEY_WIFI_ONLY_DOWNLOADS = "wifi_only_downloads"
    private const val KEY_PREFER_ADDON_SOURCES = "prefer_addon_sources"
    private const val KEY_KEEP_PLAYING_WHILE_BROWSING = "keep_playing_while_browsing"
    private const val KEY_HIDE_EXPLICIT = "hide_explicit"
    private const val KEY_DISLIKED = "disliked_song_keys"
    private const val KEY_KEEP_PLAYING_BACKGROUND = "keep_playing_background"
    private const val KEY_FULLSCREEN_ART = "now_playing_fullscreen_art"
    private const val KEY_DOWNLOAD_FOLDER = "download_folder_uri"

    private const val KEY_NPPLAYINGFROM = "np_playing_from"
    private const val KEY_NPSOURCEPILL = "np_source_pill"
    private const val KEY_NPUPNEXTLINE = "np_up_next_line"
    private const val KEY_NPTABSONFOCUS = "np_tabs_on_focus"
    private const val KEY_NPVISUALIZER = "np_visualizer"
    private const val KEY_NPVIDEOLYRICS = "np_video_lyrics"
    private const val KEY_NPVIDEOKEEPONBACK = "np_video_keep_on_back"
    private const val KEY_COMBINEDISCOVEREXPLORE = "nav_combine_discover_explore"
    private const val KEY_INTEGRATIONSINSETTINGS = "nav_integrations_in_settings"
    private const val KEY_NPLYRICSSIZE = "np_lyrics_size"
    private const val KEY_NPLYRICSALIGN = "np_lyrics_align"
    private const val KEY_NPLYRICSWIDTH = "np_lyrics_width"
    private const val KEY_BACKACTIONINDEX = "nav_back_action"
    private const val KEY_NP_BUTTON_ORDER = "np_button_order"
    private const val KEY_NP_BUTTONS_HIDDEN = "np_buttons_hidden"
    private const val KEY_TAB_ORDER = "nav_tab_order"
    private const val KEY_TABS_HIDDEN = "nav_tabs_hidden"

    private var prefs: SharedPreferences? = null

    private val _audioQuality = MutableStateFlow(MusicAudioQuality.HIGH)
    val audioQuality: StateFlow<MusicAudioQuality> = _audioQuality.asStateFlow()

    private val _autoplay = MutableStateFlow(true)
    val autoplay: StateFlow<Boolean> = _autoplay.asStateFlow()

    private val _skipFailedSongs = MutableStateFlow(true)
    /** Move on when a song cannot be played, instead of stopping on the error. */
    val skipFailedSongs: StateFlow<Boolean> = _skipFailedSongs.asStateFlow()

    /** When a music video comes up to play, play the song itself instead. The video stays available in the player. */
    private val _preferSongVersions = MutableStateFlow(true)
    val preferSongVersions: StateFlow<Boolean> = _preferSongVersions.asStateFlow()

    /** Keep children's music out of Home, mixes and suggestions. */
    private val _hideKidsMusic = MutableStateFlow(true)
    val hideKidsMusic: StateFlow<Boolean> = _hideKidsMusic.asStateFlow()

    private val _skipSilence = MutableStateFlow(false)
    val skipSilence: StateFlow<Boolean> = _skipSilence.asStateFlow()

    private val _playbackSpeed = MutableStateFlow(1.0f)
    val playbackSpeed: StateFlow<Float> = _playbackSpeed.asStateFlow()

    /** 0 = gapless, otherwise the fade-in/fade-out length in seconds. */
    private val _fadeSeconds = MutableStateFlow(0)
    val fadeSeconds: StateFlow<Int> = _fadeSeconds.asStateFlow()

    val equalizerProfile: StateFlow<SevenBandEqualizerProfile>
        get() = SevenBandEqualizerSettings.profile(EqualizerOwner.MUSIC)

    private val _downloadQuality = MutableStateFlow(MusicAudioQuality.HIGH)
    val downloadQuality: StateFlow<MusicAudioQuality> = _downloadQuality.asStateFlow()

    private val _wifiOnlyDownloads = MutableStateFlow(true)
    val wifiOnlyDownloads: StateFlow<Boolean> = _wifiOnlyDownloads.asStateFlow()

    /** Look for a matching addon recording before playing a YouTube track. */
    private val _preferAddonSources = MutableStateFlow(true)
    val preferAddonSources: StateFlow<Boolean> = _preferAddonSources.asStateFlow()

    /**
     * Keep the audio playing after leaving the Music section. Off by default, so music
     * only follows the user when they ask for it. Full-screen video still stops it.
     */
    private val _keepPlayingWhileBrowsing = MutableStateFlow(false)
    val keepPlayingWhileBrowsing: StateFlow<Boolean> = _keepPlayingWhileBrowsing.asStateFlow()

    /**
     * Keep the audio playing after the app itself is left: the home screen, another app, or the
     * screensaver. Starts out as the browsing setting was, so nothing changes until it is flipped.
     */
    private val _keepPlayingInBackground = MutableStateFlow(false)
    val keepPlayingInBackground: StateFlow<Boolean> = _keepPlayingInBackground.asStateFlow()

    /**
     * Leave out songs the catalogue marks explicit: they are not queued, shuffled in, radioed
     * or added to the queue. Off by default. A song whose source says nothing about it is not
     * treated as explicit, because there is nothing to go on.
     */
    private val _hideExplicit = MutableStateFlow(false)
    val hideExplicit: StateFlow<Boolean> = _hideExplicit.asStateFlow()

    /** Now Playing shows the cover full screen behind everything, under a heavy vignette. */
    private val _fullScreenArt = MutableStateFlow(true)
    val fullScreenArt: StateFlow<Boolean> = _fullScreenArt.asStateFlow()

    /**
     * A folder (SAF tree URI) that finished downloads are also copied into, so the files can be
     * reached from outside the app. Null = off. The app keeps its own copy for offline playback.
     */
    private val _downloadFolderUri = MutableStateFlow<String?>(null)
    val downloadFolderUri: StateFlow<String?> = _downloadFolderUri.asStateFlow()

    /** Whose dislikes these are, see [MusicAccountData]. Every other setting belongs to the TV. */
    private var slot = MusicAccountData.PRIMARY_SLOT
    private val _disliked = MutableStateFlow<Set<String>>(emptySet())
    val disliked: StateFlow<Set<String>> = _disliked.asStateFlow()

    fun isDisliked(key: String): Boolean = key in _disliked.value

    /** Writes the synced dislikes while they are still [expected]'s. */
    @Synchronized
    internal fun replaceDisliked(expected: String, keys: Set<String>) {
        if (slot != expected || keys == _disliked.value) return
        _disliked.value = keys
        edit { putStringSet(MusicAccountData.name(KEY_DISLIKED, slot), keys) }
    }

    @Synchronized
    fun setDisliked(key: String, disliked: Boolean) {
        if (key.isBlank()) return
        val next = if (disliked) _disliked.value + key else _disliked.value - key
        if (next == _disliked.value) return
        _disliked.value = next
        edit { putStringSet(MusicAccountData.name(KEY_DISLIKED, slot), next) }
    }

    /** One song-and-artist identity across versions: titles lose "(Remastered)"-style tails and
     *  featured-artist credits, artists lose their featured tail, everything else folds plain. */
    fun songKey(title: String, artist: String): String {
        fun norm(raw: String): String {
            var v = MusicMatchKeys.foldAccents(raw).lowercase()
            v = v.replace(Regex("\\([^)]*\\)"), " ")
            v = v.replace(Regex("\\[[^\\]]*\\]"), " ")
            v = v.substringBefore(" feat").substringBefore(" ft.").substringBefore(" featuring")
            v = v.replace(Regex("""\s+-\s+(remaster.*|live.*|official.*|karaoke.*|instrumental.*|acoustic.*|sped up.*|slowed.*)$"""), " ")
            v = v.trimEnd('-', '–', '—', ' ')
            v = v.filter { it.isLetterOrDigit() || it == ' ' }
            return v.split(' ').filter { it.isNotEmpty() }.joinToString(" ")
        }
        val primaryArtist = artist.substringBefore(" feat").substringBefore(" ft.").substringBefore(" featuring")
        return norm(title) + "|" + norm(primaryArtist)
    }

    fun songKey(song: com.music.bitchord.data.model.Song): String =
        songKey(song.title, song.artist.ifBlank { song.artists.firstOrNull()?.name.orEmpty() })

    private val _npPlayingFrom = MutableStateFlow(true)
    val npPlayingFrom: StateFlow<Boolean> = _npPlayingFrom.asStateFlow()

    private val _npSourcePill = MutableStateFlow(true)
    val npSourcePill: StateFlow<Boolean> = _npSourcePill.asStateFlow()

    private val _npUpNextLine = MutableStateFlow(true)
    val npUpNextLine: StateFlow<Boolean> = _npUpNextLine.asStateFlow()

    private val _npTabsOnFocus = MutableStateFlow(true)
    val npTabsOnFocus: StateFlow<Boolean> = _npTabsOnFocus.asStateFlow()

    private val _npVisualizer = MutableStateFlow(false)
    val npVisualizer: StateFlow<Boolean> = _npVisualizer.asStateFlow()

    private val _npVideoLyrics = MutableStateFlow(true)
    val npVideoLyrics: StateFlow<Boolean> = _npVideoLyrics.asStateFlow()

    /** Back from a full-screen music video minimizes it instead of closing it and resuming audio. */
    private val _npVideoKeepOnBack = MutableStateFlow(false)
    val npVideoKeepOnBack: StateFlow<Boolean> = _npVideoKeepOnBack.asStateFlow()

    private val _combineDiscoverExplore = MutableStateFlow(false)
    val combineDiscoverExplore: StateFlow<Boolean> = _combineDiscoverExplore.asStateFlow()

    private val _integrationsInSettings = MutableStateFlow(false)
    val integrationsInSettings: StateFlow<Boolean> = _integrationsInSettings.asStateFlow()

    private val _npLyricsSize = MutableStateFlow(1)
    val npLyricsSize: StateFlow<Int> = _npLyricsSize.asStateFlow()

    private val _npLyricsAlign = MutableStateFlow(0)
    val npLyricsAlign: StateFlow<Int> = _npLyricsAlign.asStateFlow()

    private val _npLyricsWidth = MutableStateFlow(2)
    val npLyricsWidth: StateFlow<Int> = _npLyricsWidth.asStateFlow()

    private val _backActionIndex = MutableStateFlow(0)
    val backActionIndex: StateFlow<Int> = _backActionIndex.asStateFlow()

    private val _nowButtonOrder = MutableStateFlow(NowButton.entries.toList())
    val nowButtonOrder: StateFlow<List<NowButton>> = _nowButtonOrder.asStateFlow()

    private val _nowButtonsHidden = MutableStateFlow<Set<NowButton>>(emptySet())
    val nowButtonsHidden: StateFlow<Set<NowButton>> = _nowButtonsHidden.asStateFlow()

    private val _tabOrder = MutableStateFlow(MusicTab.entries.toList())
    val tabOrder: StateFlow<List<MusicTab>> = _tabOrder.asStateFlow()

    private val _tabsHidden = MutableStateFlow<Set<MusicTab>>(emptySet())
    val tabsHidden: StateFlow<Set<MusicTab>> = _tabsHidden.asStateFlow()

    private fun readDisliked(store: SharedPreferences) {
        // Fold accents on load so keys saved before accent-insensitive matching keep matching.
        _disliked.value = (store.getStringSet(MusicAccountData.name(KEY_DISLIKED, slot), emptySet()) ?: emptySet())
            .map { MusicMatchKeys.foldAccents(it) }
            .toSet()
    }

    /** Shows [next]'s dislikes; the ones here stay saved. */
    @Synchronized
    internal fun useSlot(next: String) {
        val store = prefs ?: return
        if (next == slot) return
        slot = next
        readDisliked(store)
    }

    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val store = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = store
        SevenBandEqualizerSettings.init(context)
        _audioQuality.value = runCatching {
            MusicAudioQuality.valueOf(store.getString(KEY_QUALITY, null).orEmpty())
        }.getOrDefault(MusicAudioQuality.HIGH)
        _autoplay.value = store.getBoolean(KEY_AUTOPLAY, true)
        _skipFailedSongs.value = store.getBoolean(KEY_SKIP_FAILED_SONGS, true)
        _preferSongVersions.value = store.getBoolean(KEY_PREFER_SONG_VERSIONS, true)
        _hideKidsMusic.value = store.getBoolean(KEY_HIDE_KIDS_MUSIC, true)
        _skipSilence.value = store.getBoolean(KEY_SKIP_SILENCE, false)
        _playbackSpeed.value = store.getFloat(KEY_SPEED, 1.0f).coerceIn(0.5f, 2.0f)
        _fadeSeconds.value = store.getInt(KEY_FADE, 0).coerceIn(0, 4)
        // Migrate the old preset-only preference once into the new independent seven-band profile.
        if (!SevenBandEqualizerSettings.hasSavedProfile(EqualizerOwner.MUSIC)) {
            val legacyPreset = runCatching {
                store.getString(KEY_EQUALIZER, null)?.uppercase()?.let(SevenBandPreset::valueOf)
            }.getOrNull()
            if (legacyPreset != null) SevenBandEqualizerSettings.selectPreset(EqualizerOwner.MUSIC, legacyPreset)
        }
        _downloadQuality.value = runCatching {
            MusicAudioQuality.valueOf(store.getString(KEY_DOWNLOAD_QUALITY, null).orEmpty())
        }.getOrDefault(MusicAudioQuality.HIGH)
        _wifiOnlyDownloads.value = store.getBoolean(KEY_WIFI_ONLY_DOWNLOADS, true)
        _preferAddonSources.value = store.getBoolean(KEY_PREFER_ADDON_SOURCES, true)
        _keepPlayingWhileBrowsing.value = store.getBoolean(KEY_KEEP_PLAYING_WHILE_BROWSING, false)
        _keepPlayingInBackground.value = store.getBoolean(
            KEY_KEEP_PLAYING_BACKGROUND,
            store.getBoolean(KEY_KEEP_PLAYING_WHILE_BROWSING, false)
        )
        _hideExplicit.value = store.getBoolean(KEY_HIDE_EXPLICIT, false)
        MusicAccountData.init(context)
        slot = MusicAccountData.slot.value
        readDisliked(store)
        _fullScreenArt.value = store.getBoolean(KEY_FULLSCREEN_ART, true)
        _downloadFolderUri.value = store.getString(KEY_DOWNLOAD_FOLDER, null)
        _npPlayingFrom.value = store.getBoolean(KEY_NPPLAYINGFROM, true)
        _npSourcePill.value = store.getBoolean(KEY_NPSOURCEPILL, true)
        _npUpNextLine.value = store.getBoolean(KEY_NPUPNEXTLINE, true)
        _npTabsOnFocus.value = store.getBoolean(KEY_NPTABSONFOCUS, true)
        _npVisualizer.value = store.getBoolean(KEY_NPVISUALIZER, false)
        _npVideoLyrics.value = store.getBoolean(KEY_NPVIDEOLYRICS, true)
        _npVideoKeepOnBack.value = store.getBoolean(KEY_NPVIDEOKEEPONBACK, false)
        _combineDiscoverExplore.value = store.getBoolean(KEY_COMBINEDISCOVEREXPLORE, false)
        _integrationsInSettings.value = store.getBoolean(KEY_INTEGRATIONSINSETTINGS, false)
        _npLyricsSize.value = store.getInt(KEY_NPLYRICSSIZE, 1).coerceIn(0, 2)
        _npLyricsAlign.value = store.getInt(KEY_NPLYRICSALIGN, 0).coerceIn(0, 1)
        _npLyricsWidth.value = store.getInt(KEY_NPLYRICSWIDTH, 2).coerceIn(0, 2)
        _backActionIndex.value = store.getInt(KEY_BACKACTIONINDEX, 0).coerceIn(0, 2)
        _nowButtonOrder.value = (
            store.getString(KEY_NP_BUTTON_ORDER, "").orEmpty().split(',').mapNotNull(NowButton::fromId) +
                NowButton.entries
            ).distinct()
        _nowButtonsHidden.value = store.getStringSet(KEY_NP_BUTTONS_HIDDEN, emptySet()).orEmpty()
            .mapNotNull(NowButton::fromId).toSet()
        _tabOrder.value = (
            store.getString(KEY_TAB_ORDER, "").orEmpty().split(',')
                .mapNotNull { name -> MusicTab.entries.firstOrNull { it.name == name } } +
                MusicTab.entries
            ).distinct()
        _tabsHidden.value = store.getStringSet(KEY_TABS_HIDDEN, emptySet()).orEmpty()
            .mapNotNull { name -> MusicTab.entries.firstOrNull { it.name == name } }
            .filter { it != MusicTab.HOME }
            .toSet()
    }

    fun setDownloadFolderUri(value: String?) {
        _downloadFolderUri.value = value
        edit { if (value == null) remove(KEY_DOWNLOAD_FOLDER) else putString(KEY_DOWNLOAD_FOLDER, value) }
    }

    fun setFullScreenArt(value: Boolean) {
        _fullScreenArt.value = value
        edit { putBoolean(KEY_FULLSCREEN_ART, value) }
    }

    fun setHideExplicit(value: Boolean) {
        _hideExplicit.value = value
        edit { putBoolean(KEY_HIDE_EXPLICIT, value) }
    }

    fun setAudioQuality(value: MusicAudioQuality) {
        _audioQuality.value = value
        edit { putString(KEY_QUALITY, value.name) }
    }

    fun setPreferSongVersions(value: Boolean) {
        _preferSongVersions.value = value
        edit { putBoolean(KEY_PREFER_SONG_VERSIONS, value) }
    }

    fun setHideKidsMusic(value: Boolean) {
        _hideKidsMusic.value = value
        edit { putBoolean(KEY_HIDE_KIDS_MUSIC, value) }
    }

    fun setSkipFailedSongs(value: Boolean) {
        _skipFailedSongs.value = value
        edit { putBoolean(KEY_SKIP_FAILED_SONGS, value) }
    }

    fun setAutoplay(value: Boolean) {
        _autoplay.value = value
        edit { putBoolean(KEY_AUTOPLAY, value) }
    }

    fun setSkipSilence(value: Boolean) {
        _skipSilence.value = value
        edit { putBoolean(KEY_SKIP_SILENCE, value) }
    }

    fun setPlaybackSpeed(value: Float) {
        val safe = value.coerceIn(0.5f, 2.0f)
        _playbackSpeed.value = safe
        edit { putFloat(KEY_SPEED, safe) }
    }

    fun setFadeSeconds(value: Int) {
        val safe = value.coerceIn(0, 4)
        _fadeSeconds.value = safe
        edit { putInt(KEY_FADE, safe) }
    }

    fun setEqualizerPreset(value: SevenBandPreset) {
        SevenBandEqualizerSettings.selectPreset(EqualizerOwner.MUSIC, value)
        MusicEqualizer.apply(SevenBandEqualizerSettings.current(EqualizerOwner.MUSIC))
        edit { putString(KEY_EQUALIZER, value.name) }
    }

    fun setEqualizerBand(index: Int, gainDb: Int) {
        SevenBandEqualizerSettings.setBand(EqualizerOwner.MUSIC, index, gainDb)
        MusicEqualizer.apply(SevenBandEqualizerSettings.current(EqualizerOwner.MUSIC))
    }

    fun setDownloadQuality(value: MusicAudioQuality) {
        _downloadQuality.value = value
        edit { putString(KEY_DOWNLOAD_QUALITY, value.name) }
    }

    fun setWifiOnlyDownloads(value: Boolean) {
        _wifiOnlyDownloads.value = value
        edit { putBoolean(KEY_WIFI_ONLY_DOWNLOADS, value) }
    }

    fun setPreferAddonSources(value: Boolean) {
        _preferAddonSources.value = value
        edit { putBoolean(KEY_PREFER_ADDON_SOURCES, value) }
    }

    fun setKeepPlayingInBackground(value: Boolean) {
        _keepPlayingInBackground.value = value
        edit { putBoolean(KEY_KEEP_PLAYING_BACKGROUND, value) }
    }

    fun setKeepPlayingWhileBrowsing(value: Boolean) {
        _keepPlayingWhileBrowsing.value = value
        edit { putBoolean(KEY_KEEP_PLAYING_WHILE_BROWSING, value) }
    }

    fun setNpPlayingFrom(value: Boolean) {
        _npPlayingFrom.value = value
        edit { putBoolean(KEY_NPPLAYINGFROM, value) }
    }

    fun setNpSourcePill(value: Boolean) {
        _npSourcePill.value = value
        edit { putBoolean(KEY_NPSOURCEPILL, value) }
    }

    fun setNpUpNextLine(value: Boolean) {
        _npUpNextLine.value = value
        edit { putBoolean(KEY_NPUPNEXTLINE, value) }
    }

    fun setNpTabsOnFocus(value: Boolean) {
        _npTabsOnFocus.value = value
        edit { putBoolean(KEY_NPTABSONFOCUS, value) }
    }

    fun setNpVisualizer(value: Boolean) {
        _npVisualizer.value = value
        edit { putBoolean(KEY_NPVISUALIZER, value) }
    }

    fun setNpVideoLyrics(value: Boolean) {
        _npVideoLyrics.value = value
        edit { putBoolean(KEY_NPVIDEOLYRICS, value) }
    }

    fun setNpVideoKeepOnBack(value: Boolean) {
        _npVideoKeepOnBack.value = value
        edit { putBoolean(KEY_NPVIDEOKEEPONBACK, value) }
    }

    fun setCombineDiscoverExplore(value: Boolean) {
        _combineDiscoverExplore.value = value
        edit { putBoolean(KEY_COMBINEDISCOVEREXPLORE, value) }
    }

    fun setIntegrationsInSettings(value: Boolean) {
        _integrationsInSettings.value = value
        edit { putBoolean(KEY_INTEGRATIONSINSETTINGS, value) }
    }

    fun setNpLyricsSize(value: Int) {
        val safe = value.coerceIn(0, 2)
        _npLyricsSize.value = safe
        edit { putInt(KEY_NPLYRICSSIZE, safe) }
    }

    fun setNpLyricsAlign(value: Int) {
        val safe = value.coerceIn(0, 1)
        _npLyricsAlign.value = safe
        edit { putInt(KEY_NPLYRICSALIGN, safe) }
    }

    fun setNpLyricsWidth(value: Int) {
        val safe = value.coerceIn(0, 2)
        _npLyricsWidth.value = safe
        edit { putInt(KEY_NPLYRICSWIDTH, safe) }
    }

    fun setBackActionIndex(value: Int) {
        val safe = value.coerceIn(0, 2)
        _backActionIndex.value = safe
        edit { putInt(KEY_BACKACTIONINDEX, safe) }
    }

    fun moveNowButton(button: NowButton, delta: Int) {
        val order = _nowButtonOrder.value.toMutableList()
        val index = order.indexOf(button)
        val target = (index + delta).coerceIn(0, order.lastIndex)
        if (index < 0 || target == index) return
        order.removeAt(index)
        order.add(target, button)
        _nowButtonOrder.value = order
        edit { putString(KEY_NP_BUTTON_ORDER, order.joinToString(",") { it.id }) }
    }

    fun toggleNowButton(button: NowButton) {
        val hidden = _nowButtonsHidden.value.let { if (button in it) it - button else it + button }
        _nowButtonsHidden.value = hidden
        edit { putStringSet(KEY_NP_BUTTONS_HIDDEN, hidden.mapTo(HashSet()) { it.id }) }
    }

    fun resetNowButtons() {
        _nowButtonOrder.value = NowButton.entries.toList()
        _nowButtonsHidden.value = emptySet()
        edit {
            remove(KEY_NP_BUTTON_ORDER)
            remove(KEY_NP_BUTTONS_HIDDEN)
        }
    }

    fun moveTab(tab: MusicTab, delta: Int) {
        val order = _tabOrder.value.toMutableList()
        val index = order.indexOf(tab)
        val target = (index + delta).coerceIn(0, order.lastIndex)
        if (index < 0 || target == index) return
        order.removeAt(index)
        order.add(target, tab)
        _tabOrder.value = order
        edit { putString(KEY_TAB_ORDER, order.joinToString(",") { it.name }) }
    }

    fun toggleTab(tab: MusicTab) {
        if (tab == MusicTab.HOME) return
        val hidden = _tabsHidden.value.let { if (tab in it) it - tab else it + tab }
        _tabsHidden.value = hidden
        edit { putStringSet(KEY_TABS_HIDDEN, hidden.mapTo(HashSet()) { it.name }) }
    }

    fun resetTabs() {
        _tabOrder.value = MusicTab.entries.toList()
        _tabsHidden.value = emptySet()
        edit {
            remove(KEY_TAB_ORDER)
            remove(KEY_TABS_HIDDEN)
        }
    }

    private inline fun edit(block: SharedPreferences.Editor.() -> Unit) {
        val editor = prefs?.edit() ?: return
        editor.block()
        editor.apply()
    }
}
