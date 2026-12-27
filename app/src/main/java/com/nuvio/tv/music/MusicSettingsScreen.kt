package com.nuvio.tv.music

import com.nuvio.tv.core.i18n.tr
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.SevenBandEqualizerFaders
import com.nuvio.tv.core.audio.SevenBandPreset
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text

/** Playback, sound and timer preferences for the Music section. */
@Composable
internal fun MusicSettingsScreen(onClose: () -> Unit, onOpenIntegrations: () -> Unit = {}) {
    val context = LocalContext.current
    val audioQuality by MusicSettings.audioQuality.collectAsState()
    val autoplay by MusicSettings.autoplay.collectAsState()
    val skipFailedSongs by MusicSettings.skipFailedSongs.collectAsState()
    val preferSongVersions by MusicSettings.preferSongVersions.collectAsState()
    val hideKidsMusic by MusicSettings.hideKidsMusic.collectAsState()
    val skipSilence by MusicSettings.skipSilence.collectAsState()
    val playbackSpeed by MusicSettings.playbackSpeed.collectAsState()
    val keepPlayingWhileBrowsing by MusicSettings.keepPlayingWhileBrowsing.collectAsState()
    val keepPlayingInBackground by MusicSettings.keepPlayingInBackground.collectAsState()
    val hideExplicit by MusicSettings.hideExplicit.collectAsState()
    val fullScreenArt by MusicSettings.fullScreenArt.collectAsState()
    val fadeSeconds by MusicSettings.fadeSeconds.collectAsState()
    val equalizerProfile by MusicSettings.equalizerProfile.collectAsState()
    val equalizerAvailable by MusicEqualizer.available.collectAsState()
    val downloadQuality by MusicSettings.downloadQuality.collectAsState()
    val wifiOnlyDownloads by MusicSettings.wifiOnlyDownloads.collectAsState()
    val downloadFolderUri by MusicSettings.downloadFolderUri.collectAsState()
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            // Keep access across restarts; the picker only grants it for this one pick.
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            MusicSettings.setDownloadFolderUri(uri.toString())
        }
    }
    val homeRows by MusicHomeRows.config.collectAsState()
    val npPlayingFrom by MusicSettings.npPlayingFrom.collectAsState()
    val npSourcePill by MusicSettings.npSourcePill.collectAsState()
    val npUpNextLine by MusicSettings.npUpNextLine.collectAsState()
    val npTabsOnFocus by MusicSettings.npTabsOnFocus.collectAsState()
    val npVisualizer by MusicSettings.npVisualizer.collectAsState()
    val npVideoLyrics by MusicSettings.npVideoLyrics.collectAsState()
    val npVideoKeepOnBack by MusicSettings.npVideoKeepOnBack.collectAsState()
    val npLyricsSize by MusicSettings.npLyricsSize.collectAsState()
    val npLyricsAlign by MusicSettings.npLyricsAlign.collectAsState()
    val npLyricsWidth by MusicSettings.npLyricsWidth.collectAsState()
    val nowButtonOrder by MusicSettings.nowButtonOrder.collectAsState()
    val nowButtonsHidden by MusicSettings.nowButtonsHidden.collectAsState()
    val tabOrder by MusicSettings.tabOrder.collectAsState()
    val tabsHidden by MusicSettings.tabsHidden.collectAsState()
    val combinePages by MusicSettings.combineDiscoverExplore.collectAsState()
    val integrationsInSettings by MusicSettings.integrationsInSettings.collectAsState()
    val backActionIndex by MusicSettings.backActionIndex.collectAsState()
    val playback by MusicPlayer.state.collectAsState()
    val sync = rememberMusicSyncStatus()
    val copyable by MusicLibrarySync.copyOffer.collectAsState()
    val firstFocus = remember { FocusRequester() }
    val windowInfo = LocalWindowInfo.current

    LaunchedEffect(Unit) {
        MusicSettings.init(context)
        MusicHomeRows.init(context)
    }
    LaunchedEffect(windowInfo) {
        snapshotFlow { windowInfo.isWindowFocused }.collect { focused ->
            if (focused) {
                kotlinx.coroutines.delay(120)
                runCatching { firstFocus.requestFocus() }
            }
        }
    }

    BackHandler(onBack = onClose)

    var category by remember { mutableStateOf(SettingsCategory.PLAYBACK) }

    StageWashEffect("settings") { "settings" }
    Column(Modifier.fillMaxSize()) {
        StagePageHeader(
            title = stringResource(R.string.music_settings_screen_title),
            subtitle = stringResource(R.string.music_settings_subtitle)
        )
        Row(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(start = StageFrameX, end = StageFrameX),
            horizontalArrangement = Arrangement.spacedBy(40.mpx)
        ) {
            Column(
                Modifier.width(380.mpx),
                verticalArrangement = Arrangement.spacedBy(6.mpx)
            ) {
                SettingsCategory.entries.forEachIndexed { index, entry ->
                    StageSideItem(
                        label = entry.label,
                        count = 0,
                        selected = category == entry,
                        modifier = if (index == 0) Modifier.focusRequester(firstFocus) else Modifier,
                        onFocus = { category = entry },
                        onClick = { category = entry }
                    )
                }
            }
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .stageFadeMask(top = 10.mpx),
                contentPadding = PaddingValues(bottom = 80.mpx),
                verticalArrangement = Arrangement.spacedBy(6.mpx)
            ) {
                when (category) {
                    SettingsCategory.PLAYBACK -> {
                item(key = "audio-quality") {
                    SettingsSelector(
                        title = stringResource(R.string.music_settings_audio_quality),
                        detail = audioQuality.detail,
                        options = MusicAudioQuality.entries.map { it.label },
                        selectedIndex = MusicAudioQuality.entries.indexOf(audioQuality),
                        onSelect = { MusicPlayer.setAudioQuality(MusicAudioQuality.entries[it]) }
                    )
                }
                item(key = "autoplay") {
                    SettingsSelector(
                        title = stringResource(R.string.music_settings_autoplay),
                        detail = stringResource(R.string.music_settings_detail_radio),
                        options = listOf("Off", "On"),
                        selectedIndex = if (autoplay) 1 else 0,
                        onSelect = { MusicPlayer.setAutoplay(it == 1) }
                    )
                }
                item(key = "skip-failed") {
                    SettingsToggle(
                        title = stringResource(R.string.music_settings_skip_failed),
                        detail = stringResource(R.string.music_settings_skip_failed_detail),
                        checked = skipFailedSongs,
                        onToggle = MusicSettings::setSkipFailedSongs
                    )
                }
                item(key = "prefer-songs") {
                    SettingsToggle(
                        title = stringResource(R.string.music_settings_prefer_songs),
                        detail = stringResource(R.string.music_settings_prefer_songs_detail),
                        checked = preferSongVersions,
                        onToggle = MusicSettings::setPreferSongVersions
                    )
                }
                item(key = "hide-kids") {
                    SettingsToggle(
                        title = stringResource(R.string.music_settings_hide_kids),
                        detail = stringResource(R.string.music_settings_hide_kids_detail),
                        checked = hideKidsMusic,
                        onToggle = MusicSettings::setHideKidsMusic
                    )
                }
                item(key = "keep-playing") {
                    SettingsToggle(
                        title = stringResource(R.string.music_settings_keep_playing),
                        detail = stringResource(R.string.music_settings_detail_keep_playing),
                        checked = keepPlayingWhileBrowsing,
                        onToggle = MusicSettings::setKeepPlayingWhileBrowsing
                    )
                }
                item(key = "keep-playing-background") {
                    SettingsToggle(
                        title = tr("Play in the background"),
                        detail = tr("Music keeps playing when you leave the app, go to the home screen or the screensaver starts."),
                        checked = keepPlayingInBackground,
                        onToggle = MusicSettings::setKeepPlayingInBackground
                    )
                }
                item(key = "hide-explicit") {
                    SettingsToggle(
                        title = stringResource(R.string.music_settings_hide_explicit),
                        detail = stringResource(R.string.music_settings_detail_hide_explicit),
                        checked = hideExplicit,
                        onToggle = MusicPlayer::setHideExplicit
                    )
                }
                item(key = "now-playing-art") {
                    SettingsToggle(
                        title = stringResource(R.string.music_settings_now_playing_art),
                        detail = stringResource(R.string.music_settings_detail_now_playing_art),
                        checked = fullScreenArt,
                        onToggle = MusicSettings::setFullScreenArt
                    )
                }
                item(key = "track-transition") {
                    SettingsSelector(
                        title = stringResource(R.string.music_settings_track_transition),
                        detail = stringResource(R.string.music_settings_detail_gapless),
                        options = listOf("Gapless", tr("Fade 2s"), tr("Fade 4s")),
                        selectedIndex = when (fadeSeconds) {
                            2 -> 1
                            4 -> 2
                            else -> 0
                        },
                        onSelect = {
                            MusicPlayer.setFadeSeconds(if (it == 0) 0 else it * 2)
                        }
                    )
                }
                item(key = "skip-silence") {
                    SettingsSelector(
                        title = stringResource(R.string.music_settings_skip_silence),
                        detail = stringResource(R.string.music_settings_detail_skip_silence),
                        options = listOf("Off", "On"),
                        selectedIndex = if (skipSilence) 1 else 0,
                        onSelect = { MusicPlayer.setSkipSilence(it == 1) }
                    )
                }
                    }
                    SettingsCategory.SOUND -> {
                val speeds = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)
                item(key = "playback-speed") {
                    SettingsSelector(
                        title = stringResource(R.string.music_settings_playback_speed),
                        detail = stringResource(R.string.music_settings_detail_lyrics_speed),
                        options = speeds.map(::speedLabel),
                        selectedIndex = speeds.indexOf(playbackSpeed).coerceAtLeast(0),
                        onSelect = { MusicPlayer.setPlaybackSpeed(speeds[it]) }
                    )
                }
                item(key = "equalizer") {
                    SettingsSelector(
                        title = stringResource(R.string.music_settings_equalizer),
                        detail = if (equalizerAvailable) tr("Seven-band EQ · Music profile") else stringResource(R.string.music_settings_unsupported),
                        options = SevenBandPreset.selectable.map { it.label },
                        selectedIndex = SevenBandPreset.selectable.indexOf(equalizerProfile.preset).coerceAtLeast(0),
                        onSelect = { MusicPlayer.setEqualizerPreset(SevenBandPreset.selectable[it]) }
                    )
                }
                if (equalizerProfile.preset != SevenBandPreset.OFF) {
                    item(key = "music-equalizer-faders") {
                        SevenBandEqualizerFaders(
                            gainsDb = equalizerProfile.gainsDb,
                            onBandChange = MusicPlayer::setEqualizerBand,
                            accent = MusicPalette.accent,
                            text = MusicPalette.text,
                            muted = MusicPalette.textMuted,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 12.dp)
                        )
                    }
                    item(key = "music-equalizer-hint") {
                        Text(
                            text = tr("Focus a band and press Up/Down to adjust it · OK resets that band"),
                            color = MusicPalette.textMuted,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(start = 8.dp, bottom = 8.dp)
                        )
                    }
                }
                    }
                    SettingsCategory.DOWNLOADS -> {
                item(key = "download-quality") {
                    SettingsSelector(
                        title = stringResource(R.string.music_settings_download_quality),
                        detail = tr("{0} · applies to new downloads.", downloadQuality.detail),
                        options = MusicAudioQuality.entries.map { it.label },
                        selectedIndex = MusicAudioQuality.entries.indexOf(downloadQuality),
                        onSelect = { MusicSettings.setDownloadQuality(MusicAudioQuality.entries[it]) }
                    )
                }
                item(key = "wifi-only") {
                    SettingsSelector(
                        title = stringResource(R.string.music_settings_wifi_only),
                        detail = if (wifiOnlyDownloads) {
                            stringResource(R.string.music_settings_downloads_wait)
                        } else {
                            stringResource(R.string.music_settings_downloads_mobile)
                        },
                        options = listOf("Off", "On"),
                        selectedIndex = if (wifiOnlyDownloads) 1 else 0,
                        onSelect = { MusicSettings.setWifiOnlyDownloads(it == 1) }
                    )
                }
                item(key = "download-folder") {
                    SettingsActionRow(
                        title = tr("Save copies to a folder"),
                        detail = downloadFolderUri?.let { tr("On · new downloads are also copied here") }
                            ?: tr("Off · choose a folder to reach downloads from outside the app"),
                        onClick = { folderPicker.launch(null) }
                    )
                }
                if (downloadFolderUri != null) {
                    item(key = "download-folder-off") {
                        SettingsActionRow(
                            title = tr("Stop saving copies to the folder"),
                            detail = tr("Downloads stay in the app. Files already copied are kept."),
                            onClick = { MusicSettings.setDownloadFolderUri(null) }
                        )
                    }
                }
                    }
                    SettingsCategory.HOME -> {
                item(key = "pin-library") {
                    SettingsToggle(
                        title = stringResource(R.string.music_settings_pin_library),
                        detail = stringResource(R.string.music_settings_pin_library_detail),
                        checked = homeRows.pinLibrary,
                        onToggle = { MusicHomeRows.setPinLibrary(it) }
                    )
                }
                homeRows.order.forEachIndexed { index, row ->
                    item(key = "home-row-${row.id}") {
                        SettingsOrderRow(
                            title = stringResource(row.labelRes),
                            status = if (row in homeRows.hidden) {
                                stringResource(R.string.music_settings_row_hidden)
                            } else {
                                stringResource(
                                    R.string.music_settings_row_position,
                                    index + 1,
                                    homeRows.order.size
                                )
                            },
                            detail = stringResource(R.string.music_settings_home_row_hint),
                            hidden = row in homeRows.hidden,
                            canMoveUp = index > 0,
                            canMoveDown = index < homeRows.order.lastIndex,
                            onMove = { MusicHomeRows.move(row, it) },
                            onToggle = { MusicHomeRows.toggleHidden(row) }
                        )
                    }
                }
                item(key = "reset-home-rows") {
                    SettingsActionRow(
                        title = stringResource(R.string.music_settings_reset_rows),
                        detail = stringResource(R.string.music_settings_reset_rows_detail),
                        onClick = { MusicHomeRows.reset() }
                    )
                }
                    }
                    SettingsCategory.NOW_PLAYING -> {
                item(key = "np-playing-from") {
                    SettingsToggle(
                        title = tr("\u201cPlaying from\u201d line"),
                        detail = tr("The source name under the artist."),
                        checked = npPlayingFrom,
                        onToggle = MusicSettings::setNpPlayingFrom
                    )
                }
                item(key = "np-source-pill") {
                    SettingsToggle(
                        title = tr("Source and quality tag"),
                        detail = tr("The small tag with the source, quality and sleep timer."),
                        checked = npSourcePill,
                        onToggle = MusicSettings::setNpSourcePill
                    )
                }
                item(key = "np-up-next-line") {
                    SettingsToggle(
                        title = tr("Up next line"),
                        detail = tr("The next song, shown under the title."),
                        checked = npUpNextLine,
                        onToggle = MusicSettings::setNpUpNextLine
                    )
                }
                item(key = "np-tabs-on-focus") {
                    SettingsToggle(
                        title = tr("Switch tabs on focus"),
                        detail = tr("Lyrics, Queue and Info open as soon as you move onto them."),
                        checked = npTabsOnFocus,
                        onToggle = MusicSettings::setNpTabsOnFocus
                    )
                }
                item(key = "np-visualizer") {
                    SettingsToggle(
                        title = tr("Visualizer"),
                        detail = tr("Animated bars under the title while a song plays."),
                        checked = npVisualizer,
                        onToggle = MusicSettings::setNpVisualizer
                    )
                }
                item(key = "np-video-lyrics") {
                    SettingsToggle(
                        title = tr("Lyrics on music videos"),
                        detail = tr("Shows the current line along the bottom of the video."),
                        checked = npVideoLyrics,
                        onToggle = MusicSettings::setNpVideoLyrics
                    )
                }
                item(key = "np-video-keep-on-back") {
                    SettingsToggle(
                        title = tr("Keep video playing when browsing"),
                        detail = tr("Back from a music video minimizes it into the corner instead of stopping it and resuming the song."),
                        checked = npVideoKeepOnBack,
                        onToggle = MusicSettings::setNpVideoKeepOnBack
                    )
                }
                item(key = "np-lyrics-size") {
                    SettingsSelector(
                        title = tr("Lyrics size"),
                        detail = tr("How large the lyrics are on Now Playing."),
                        options = listOf("Small", "Medium", "Large"),
                        selectedIndex = npLyricsSize,
                        onSelect = MusicSettings::setNpLyricsSize
                    )
                }
                item(key = "np-lyrics-align") {
                    SettingsSelector(
                        title = tr("Lyrics alignment"),
                        detail = tr("Where the lines sit in the pane."),
                        options = listOf("Left", "Center"),
                        selectedIndex = npLyricsAlign,
                        onSelect = MusicSettings::setNpLyricsAlign
                    )
                }
                item(key = "np-lyrics-width") {
                    SettingsSelector(
                        title = tr("Lyrics width"),
                        detail = tr("The widest a lyric line can get before it wraps."),
                        options = listOf("Narrow", "Medium", "Full"),
                        selectedIndex = npLyricsWidth,
                        onSelect = MusicSettings::setNpLyricsWidth
                    )
                }
                nowButtonOrder.forEachIndexed { index, button ->
                    item(key = "np-button-${button.id}") {
                        SettingsOrderRow(
                            title = stringResource(button.labelRes),
                            status = if (button in nowButtonsHidden) {
                                "Hidden"
                            } else {
                                "${index + 1} of ${nowButtonOrder.size}"
                            },
                            detail = when (button.group) {
                                NowButtonGroup.LEFT -> tr("Left of the controls. OK turns it on or off, hold OK to move it.")
                                NowButtonGroup.CENTER -> tr("Beside Play. OK turns it on or off.")
                                NowButtonGroup.RIGHT -> tr("Right of the controls. OK turns it on or off, hold OK to move it.")
                            },
                            hidden = button in nowButtonsHidden,
                            canMoveUp = index > 0,
                            canMoveDown = index < nowButtonOrder.lastIndex,
                            onMove = { MusicSettings.moveNowButton(button, it) },
                            onToggle = { MusicSettings.toggleNowButton(button) }
                        )
                    }
                }
                item(key = "np-reset-buttons") {
                    SettingsActionRow(
                        title = tr("Reset the buttons"),
                        detail = tr("Show every button again, in the original order."),
                        onClick = { MusicSettings.resetNowButtons() }
                    )
                }
                    }
                    SettingsCategory.TABS -> {
                item(key = "nav-combine") {
                    SettingsToggle(
                        title = tr("Combine Discover and Explore"),
                        detail = tr("One tab with a switch between the two pages."),
                        checked = combinePages,
                        onToggle = MusicSettings::setCombineDiscoverExplore
                    )
                }
                item(key = "nav-integrations") {
                    SettingsToggle(
                        title = tr("Integrations in Settings"),
                        detail = tr("Takes the button off the top bar. Open it from Settings, Integrations."),
                        checked = integrationsInSettings,
                        onToggle = MusicSettings::setIntegrationsInSettings
                    )
                }
                item(key = "nav-back") {
                    SettingsSelector(
                        title = tr("Back on the main page"),
                        detail = tr("What Back does when nothing else is open."),
                        options = MusicBackAction.entries.map { it.label },
                        selectedIndex = backActionIndex,
                        onSelect = MusicSettings::setBackActionIndex
                    )
                }
                tabOrder.forEachIndexed { index, tab ->
                    item(key = "nav-tab-${tab.name}") {
                        val alwaysOn = tab == MusicTab.HOME
                        SettingsOrderRow(
                            title = stringResource(tab.titleRes),
                            status = when {
                                alwaysOn -> tr("Always shown")
                                tab in tabsHidden -> "Hidden"
                                else -> "${index + 1} of ${tabOrder.size}"
                            },
                            detail = if (alwaysOn) tr("Hold OK to move it.") else tr("OK turns it on or off, hold OK to move it."),
                            hidden = tab in tabsHidden,
                            canMoveUp = index > 0,
                            canMoveDown = index < tabOrder.lastIndex,
                            onMove = { MusicSettings.moveTab(tab, it) },
                            onToggle = { MusicSettings.toggleTab(tab) }
                        )
                    }
                }
                item(key = "nav-reset-tabs") {
                    SettingsActionRow(
                        title = tr("Reset the tabs"),
                        detail = tr("Show every tab again, in the original order."),
                        onClick = { MusicSettings.resetTabs() }
                    )
                }
                    }
                    SettingsCategory.INTEGRATIONS -> {
                item(key = "open-integrations") {
                    SettingsActionRow(
                        title = tr("Open integrations"),
                        detail = tr("YouTube Music, Navidrome, Emby, WebDAV, Spotify, Last.fm and more."),
                        onClick = onOpenIntegrations
                    )
                }
                    }
                    SettingsCategory.SYNC -> {
                if (sync?.on == true) {
                    item(key = "sync-now") {
                        SettingsActionRow(
                            title = stringResource(R.string.music_sync_now),
                            detail = musicSyncSummary(sync),
                            onClick = { if (!sync.busy) MusicSyncActions.syncNow(context) }
                        )
                    }
                    item(key = "sync-note") {
                        SettingsText(sync.message?.takeIf { it.isNotBlank() && !sync.busy } ?: stringResource(R.string.music_sync_now_detail))
                    }
                } else if (sync?.canTurnOn == true) {
                    item(key = "sync-on") {
                        SettingsActionRow(
                            title = stringResource(R.string.music_sync_turn_on),
                            detail = stringResource(if (sync.busy) R.string.music_sync_busy else R.string.music_sync_turn_on_detail),
                            onClick = { if (!sync.busy) MusicSyncActions.turnOn(context) }
                        )
                    }
                } else {
                    item(key = "sync-sign-in") {
                        SettingsText(stringResource(R.string.music_sync_signin_title) + "\n" + stringResource(R.string.music_sync_signin_body))
                    }
                }
                if (copyable > 0) {
                    item(key = "sync-copy") {
                        SettingsActionRow(
                            title = stringResource(R.string.music_sync_copy_yes),
                            detail = stringResource(R.string.music_sync_copy_body, copyable),
                            onClick = { MusicSyncActions.copySignedOut(context) }
                        )
                    }
                    item(key = "sync-keep-apart") {
                        SettingsActionRow(
                            title = stringResource(R.string.music_sync_copy_no),
                            detail = stringResource(R.string.music_sync_copy_title),
                            onClick = { MusicSyncActions.keepApart(context) }
                        )
                    }
                }
                item(key = "sync-about") { SettingsText(stringResource(R.string.music_sync_about)) }
                    }
                    SettingsCategory.TIMER -> {
                val timerOptions = listOf<Int?>(null, 15, 30, 45, 60, 90)
                val remaining = playback.sleepTimerRemainingMs
                item(key = "sleep-timer") {
                    SettingsSelector(
                        title = stringResource(R.string.music_settings_sleep_timer),
                        detail = if (playback.sleepTimerMinutes != null && remaining != null) {
                            stringResource(R.string.music_settings_pauses_in, formatMusicTime(remaining))
                        } else {
                            stringResource(R.string.music_settings_pauses_after)
                        },
                        options = timerOptions.map { if (it == null) "Off" else "${it}m" },
                        selectedIndex = timerOptions.indexOf(playback.sleepTimerMinutes)
                            .coerceAtLeast(0),
                        onSelect = { MusicPlayer.setSleepTimer(timerOptions[it]) }
                    )
                }
                    }
                }
            }
        }
    }
}

private enum class SettingsCategory(val label: String) {
    PLAYBACK(tr("Playback")),
    SOUND(tr("Sound")),
    DOWNLOADS("Downloads"),
    HOME(tr("Home")),
    NOW_PLAYING(tr("Now Playing")),
    TABS(tr("Tabs")),
    INTEGRATIONS(tr("Integrations")),
    SYNC(tr("Sync")),
    TIMER("Timer")
}

/**
 * The shell every settings row shares: a soft tile that turns white when focused, the title and
 * what it does on the left, the current value on the right. [onKey] gets first go at a key, so a
 * row can use Left and Right; Up and Down always move to the next row.
 */
@Composable
private fun SettingsRowShell(
    title: String,
    detail: String,
    modifier: Modifier = Modifier,
    detailLines: Int = 2,
    dim: Boolean = false,
    onKey: (Key) -> Boolean = { false },
    onClick: () -> Unit,
    trailing: @Composable RowScope.(focused: Boolean) -> Unit
) {
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 96.mpx)
            .stageRowSurface(focused)
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when {
                    onKey(event.key) -> true
                    event.key == Key.DirectionUp -> {
                        focusManager.moveFocus(FocusDirection.Up)
                        true
                    }
                    event.key == Key.DirectionDown -> {
                        focusManager.moveFocus(FocusDirection.Down)
                        true
                    }
                    else -> false
                }
            }
            .clickable(onClick = onClick)
            .padding(horizontal = 30.mpx, vertical = 14.mpx),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = when {
                    focused -> StageFocusInk
                    dim -> StageInk3
                    else -> StageInk
                },
                fontSize = 29.msp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = !focused,
                overflow = if (focused) TextOverflow.Clip else TextOverflow.Ellipsis,
                modifier = Modifier.stageMarquee(focused)
            )
            Spacer(Modifier.height(3.mpx))
            Text(
                text = detail,
                color = if (focused) StageFocusInk.copy(alpha = 0.64f) else StageInk3,
                fontSize = 23.msp,
                maxLines = detailLines,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(24.mpx))
        trailing(focused)
    }
}

/**
 * One focus target per setting. Left/Right (or Center) changes the value, Up/Down moves
 * between rows. The current value is the only option shown, keeping the list compact.
 */
@Composable
private fun SettingsSelector(
    title: String,
    detail: String,
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val safeIndex = selectedIndex.coerceIn(0, options.lastIndex.coerceAtLeast(0))
    val value = options.getOrElse(safeIndex) { "" }
    val step: (Int) -> Unit = { delta ->
        onSelect((safeIndex + delta + options.size) % options.size)
    }
    SettingsRowShell(
        title = title,
        detail = detail,
        modifier = modifier,
        // Only OK changes the value. Left and Right stay free to leave the row.
        onKey = { key ->
            if (key == Key.DirectionCenter || key == Key.Enter) {
                step(1)
                true
            } else {
                false
            }
        },
        onClick = { step(1) }
    ) { focused ->
        Text(
            text = value,
            color = if (focused) StageFocusInk else MusicPalette.accent,
            fontSize = 27.msp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(min = 90.mpx, max = 300.mpx),
            textAlign = androidx.compose.ui.text.style.TextAlign.End
        )
    }
}

@Composable
private fun SettingsToggle(
    title: String,
    detail: String,
    checked: Boolean,
    onToggle: (Boolean) -> Unit
) {
    SettingsRowShell(
        title = title,
        detail = detail,
        onKey = { key ->
            if (key == Key.DirectionCenter || key == Key.Enter) {
                onToggle(!checked)
                true
            } else {
                false
            }
        },
        onClick = { onToggle(!checked) }
    ) { focused ->
        Box(
            Modifier
                .width(84.mpx)
                .height(46.mpx)
                .clip(RoundedCornerShape(50))
                .background(
                    when {
                        checked -> MusicPalette.accent
                        focused -> Color(0x33000000)
                        else -> Color(0x33FFFFFF)
                    }
                )
                .padding(5.mpx),
            contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart
        ) {
            Box(
                Modifier
                    .size(36.mpx)
                    .clip(CircleShape)
                    .background(Color.White)
            )
        }
    }
}

/**
 * One Home row in the order list. OK shows or hides it. Hold OK to pick it up, then Up and Down
 * move it and OK drops it. Left and Right are never used, so the remote can always leave the row.
 */
@Composable
private fun SettingsOrderRow(
    title: String,
    status: String,
    detail: String,
    hidden: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMove: (Int) -> Unit,
    onToggle: () -> Unit
) {
    var moving by remember { mutableStateOf(false) }
    var held by remember { mutableStateOf(false) }
    val holdKeys = Modifier
        .onFocusChanged { if (!it.isFocused) moving = false }
        .onPreviewKeyEvent { event ->
            val ok = event.key == Key.DirectionCenter || event.key == Key.Enter
            when {
                ok && event.type == KeyEventType.KeyDown -> {
                    val repeats = event.nativeKeyEvent.repeatCount
                    if (moving) {
                        if (repeats == 0) {
                            moving = false
                            held = true
                        }
                    } else if (repeats == 1) {
                        moving = true
                        held = true
                    }
                    true
                }
                ok && event.type == KeyEventType.KeyUp -> {
                    if (!held) onToggle()
                    held = false
                    true
                }
                moving && event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp -> {
                    if (canMoveUp) onMove(-1)
                    true
                }
                moving && event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown -> {
                    if (canMoveDown) onMove(1)
                    true
                }
                moving && event.type == KeyEventType.KeyDown &&
                    (event.key == Key.DirectionLeft || event.key == Key.DirectionRight) -> true
                else -> false
            }
        }
    SettingsRowShell(
        title = title,
        detail = if (moving) stringResource(R.string.music_settings_row_moving) else "$status · $detail",
        modifier = holdKeys,
        dim = hidden,
        detailLines = 1,
        onClick = onToggle
    ) { focused ->
        Text(
            text = when {
                moving -> "⇅"
                hidden -> "—"
                else -> "≡"
            },
            color = when {
                focused -> StageFocusInk
                hidden -> StageInk3
                else -> MusicPalette.accent
            },
            fontSize = 36.msp,
            fontWeight = FontWeight.Bold
        )
    }
}

/** A line that only tells something. */
@Composable
private fun SettingsText(text: String) {
    Text(
        text = text,
        color = StageInk2,
        fontSize = 24.msp,
        lineHeight = 34.msp,
        modifier = Modifier.padding(horizontal = 28.mpx, vertical = 14.mpx)
    )
}

@Composable
private fun SettingsActionRow(title: String, detail: String, onClick: () -> Unit) {
    SettingsRowShell(
        title = title,
        detail = detail,
        detailLines = 1,
        onKey = { key ->
            if (key == Key.DirectionCenter || key == Key.Enter) {
                onClick()
                true
            } else {
                false
            }
        },
        onClick = onClick
    ) { focused ->
        Icon(
            Icons.Default.KeyboardArrowRight,
            contentDescription = null,
            tint = if (focused) StageFocusInk else StageInk2,
            modifier = Modifier.size(38.mpx)
        )
    }
}

private fun speedLabel(speed: Float): String =
    if (speed % 1f == 0f) "${speed.toInt()}x" else "${speed}x"
