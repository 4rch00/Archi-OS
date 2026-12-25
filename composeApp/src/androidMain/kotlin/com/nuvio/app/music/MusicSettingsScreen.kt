package com.nuvio.app.music

import androidx.activity.compose.BackHandler
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Explicit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.features.settings.DownloadLocationPicker
import com.nuvio.app.features.settings.formatUriForDisplay
import kotlin.math.roundToInt
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** Playback, sound, downloads, data saver and timer preferences for the Music section. */
@Composable
internal fun MusicSettingsScreen(
    onClose: () -> Unit,
    onOpenParty: () -> Unit = {},
    onOpenIntegrations: () -> Unit = {},
    onOpenStorage: () -> Unit = {},
    onOpenProfile: () -> Unit = {},
    onOpenSources: () -> Unit = {},
) {
    val context = LocalContext.current
    val firstFocus = remember { FocusRequester() }
    var groupName by rememberSaveable { mutableStateOf<String?>(null) }
    val group = groupName?.let { name -> runCatching { SettingsGroup.valueOf(name) }.getOrNull() }
    val windowInfo = LocalWindowInfo.current
    val listState = rememberLazyListState()
    // a tablet keeps the overview on the left and opens each page on the right; a phone shows one at a time
    val twoPane = !isPhoneScreen() && LocalConfiguration.current.screenWidthDp >= 700
    val rightFocus = remember { FocusRequester() }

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
    // A page opens at its top, whatever the page before it was scrolled to.
    LaunchedEffect(groupName) { listState.scrollToItem(0) }

    // Back leaves a settings page first, then the whole screen.
    BackHandler { if (group != null && !twoPane) groupName = null else onClose() }

    Box(
        Modifier
            .fillMaxSize()
            .background(MusicPalette.background)
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        if (twoPane) {
            SettingsTwoPane(
                group = group,
                onSelect = { groupName = it.name },
                onClose = onClose,
                leftFocus = firstFocus,
                rightFocus = rightFocus,
                rightListState = listState,
                onOpenParty = onOpenParty,
                onOpenIntegrations = onOpenIntegrations,
                onOpenStorage = onOpenStorage,
                onOpenProfile = onOpenProfile,
                onOpenSources = onOpenSources,
            )
        } else {
        val compact = isPhoneScreen()
        // Landscape phones and tablets: the dashboard sits in a centred column of at most 880 dp, with 24 dp sides.
        val centred = LocalConfiguration.current.screenWidthDp >= 700 && group == null
        Column(
            Modifier
                .fillMaxSize()
                .then(if (centred) Modifier.widthIn(max = 880.dp).align(Alignment.TopCenter) else Modifier)
                .padding(horizontal = if (compact) 20.dp else if (centred) 24.dp else 40.dp, vertical = 20.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                SettingsBackButton(
                    description = stringResource(
                        if (group == null) Res.string.music_settings_close else Res.string.music_setp_back
                    ),
                    onClick = { if (group != null) groupName = null else onClose() },
                    onDown = { runCatching { firstFocus.requestFocus() } }
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        text = if (group == null) {
                            stringResource(Res.string.music_settings_title)
                        } else {
                            stringResource(group.titleRes)
                        },
                        color = MusicPalette.text,
                        fontFamily = MusicDisplay,
                        fontSize = 32.sp,
                        lineHeight = 34.sp,
                        letterSpacing = (-1.2).sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    if (group == null) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = stringResource(Res.string.music_settings_subtitle),
                            color = MusicPalette.textMuted,
                            fontSize = 13.sp
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 24.dp + LocalMusicListBottomInset.current),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item(key = "settings-page") {
                    // a page slides in from the right and, going back, the list slides in from the left
                    val slideInSpec = motionTween<androidx.compose.ui.unit.IntOffset>(340)
                    val slideOutSpec = motionTween<androidx.compose.ui.unit.IntOffset>(260)
                    val fadeInSpec = motionTween<Float>(260)
                    val fadeOutSpec = motionTween<Float>(160)
                    androidx.compose.animation.AnimatedContent(
                        targetState = group,
                        transitionSpec = {
                            val forward = targetState != null
                            (androidx.compose.animation.slideInHorizontally(slideInSpec) {
                                if (forward) it / 3 else -it / 3
                            } + androidx.compose.animation.fadeIn(fadeInSpec)) togetherWith
                                (androidx.compose.animation.slideOutHorizontally(slideOutSpec) {
                                    if (forward) -it / 3 else it / 3
                                } + androidx.compose.animation.fadeOut(fadeOutSpec))
                        },
                        label = "settingsPage"
                    ) { shownGroup ->
                    when (shownGroup) {
                        null -> SettingsOverview(
                            onOpen = { groupName = it.name },
                            firstFocus = firstFocus,
                            onOpenParty = onOpenParty,
                            onOpenIntegrations = onOpenIntegrations,
                            onOpenStorage = onOpenStorage,
                            onOpenProfile = onOpenProfile
                        )
                        else -> SettingsGroupPage(shownGroup, firstFocus, onOpenSources)
                    }
                    }
                }
            }
        }
        }
    }
}

/** The page for one settings group. */
@Composable
private fun SettingsGroupPage(group: SettingsGroup, firstFocus: FocusRequester, onOpenSources: () -> Unit) {
    when (group) {
        SettingsGroup.PLAYBACK -> PlaybackSettingsPage(firstFocus)
        SettingsGroup.TRANSITIONS -> TransitionsSettingsPage()
        SettingsGroup.EQUALIZER -> EqualizerSettingsPage()
        SettingsGroup.LYRICS -> LyricsSettingsPage()
        SettingsGroup.SOURCES -> androidx.compose.foundation.layout.Column(
            Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            AddonSourcesSection(onManage = onOpenSources)
            Head(stringResource(Res.string.music_monochrome_title))
            MonochromeSettingsSection()
        }
        SettingsGroup.SYNC -> MusicSyncSettingsPage()
        SettingsGroup.DOWNLOADS -> DownloadsSettingsPage()
        SettingsGroup.DATA_SAVER -> DataSaverSettingsPage()
        SettingsGroup.HOME -> HomeSettingsPage()
        SettingsGroup.TIMER -> TimerSettingsPage()
        SettingsGroup.BLOCKED -> BlockedSettingsContent()
        SettingsGroup.MODULES -> MusicModulesPage()
        SettingsGroup.MODULE_STORE -> MusicModulesPage(startInStore = true)
        SettingsGroup.LOOK -> MusicCustomizeSettingsPage()
    }
}

/**
 * Tablet Settings: the overview stays on the left while the page you open fills the right, so nothing is a trip away.
 * Playback is open until another page is chosen.
 */
@Composable
private fun SettingsTwoPane(
    group: SettingsGroup?,
    onSelect: (SettingsGroup) -> Unit,
    onClose: () -> Unit,
    leftFocus: FocusRequester,
    rightFocus: FocusRequester,
    rightListState: androidx.compose.foundation.lazy.LazyListState,
    onOpenParty: () -> Unit,
    onOpenIntegrations: () -> Unit,
    onOpenStorage: () -> Unit,
    onOpenProfile: () -> Unit,
    onOpenSources: () -> Unit,
) {
    val shown = group ?: SettingsGroup.PLAYBACK
    Row(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(28.dp)
    ) {
        Column(
            Modifier
                .width(400.dp)
                .fillMaxHeight()
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                SettingsBackButton(
                    description = stringResource(Res.string.music_settings_close),
                    onClick = onClose,
                    onDown = { runCatching { leftFocus.requestFocus() } }
                )
                Text(
                    text = stringResource(Res.string.music_settings_title),
                    color = MusicPalette.text,
                    fontFamily = MusicDisplay,
                    fontSize = 32.sp,
                    lineHeight = 34.sp,
                    letterSpacing = (-1.2).sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }
            Spacer(Modifier.height(14.dp))
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 24.dp + LocalMusicListBottomInset.current),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item(key = "settings-overview") {
                    SettingsOverview(
                        onOpen = onSelect,
                        firstFocus = leftFocus,
                        onOpenParty = onOpenParty,
                        onOpenIntegrations = onOpenIntegrations,
                        onOpenStorage = onOpenStorage,
                        onOpenProfile = onOpenProfile,
                        narrow = true
                    )
                }
            }
        }
        Column(
            Modifier
                .weight(1f)
                .fillMaxHeight()
        ) {
            Text(
                text = stringResource(shown.titleRes),
                color = MusicPalette.text,
                fontFamily = MusicDisplay,
                fontSize = 32.sp,
                lineHeight = 34.sp,
                letterSpacing = (-1.2).sp,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.padding(top = 6.dp)
            )
            Spacer(Modifier.height(14.dp))
            LazyColumn(
                state = rightListState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 24.dp + LocalMusicListBottomInset.current),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item(key = "settings-page") {
                    androidx.compose.animation.Crossfade(
                        targetState = shown,
                        animationSpec = motionTween<Float>(200),
                        label = "settingsPane"
                    ) { page -> SettingsGroupPage(page, rightFocus, onOpenSources) }
                }
            }
        }
    }
}

// ---- Playback ----

/** What a quality tier costs, as the figure shown on its card: the bitrate. */
private fun qualityFigure(quality: MusicAudioQuality): String = quality.maxKbps.toString()

/** Rough data use of an hour of listening at [quality]. */
private fun megabytesPerHour(quality: MusicAudioQuality): Int = quality.maxKbps * 450 / 1000

@Composable
private fun qualityCards(): List<ChoiceCard> = MusicAudioQuality.entries.map { quality ->
    ChoiceCard(
        title = stringResource(quality.labelRes),
        figure = qualityFigure(quality),
        detail = stringResource(Res.string.music_setp_quality_card_detail, megabytesPerHour(quality)),
    )
}

@Composable
private fun PlaybackSettingsPage(firstFocus: FocusRequester) {
    val chosenQuality by MusicSettings.chosenAudioQuality.collectAsState()
    val saving by MusicSettings.dataSaverActive.collectAsState()
    val autoplay by MusicSettings.autoplay.collectAsState()
    val skipSilence by MusicSettings.skipSilence.collectAsState()
    val preferSongVersions by MusicSettings.preferSongVersions.collectAsState()
    val hideKidsMusic by MusicSettings.hideKidsMusic.collectAsState()
    val filterExplicitPlayback by MusicSettings.filterExplicit.collectAsState()
    val filterExplicitLyricsPlayback by MusicSettings.filterExplicitLyrics.collectAsState()
    val preloadNext by MusicSettings.preloadNext.collectAsState()
    val replayGainMode by MusicSettings.replayGainMode.collectAsState()
    val replayGainPreampDb by MusicSettings.replayGainPreampDb.collectAsState()
    val bitPerfectUsb by MusicSettings.bitPerfectUsb.collectAsState()
    val resumeOnBluetooth by MusicSettings.resumeOnBluetooth.collectAsState()
    val stopWhenTaskRemoved by MusicSettings.stopWhenTaskRemoved.collectAsState()
    val skipFailedSongs by MusicSettings.skipFailedSongs.collectAsState()
    val rememberShuffleRepeat by MusicSettings.rememberShuffleRepeat.collectAsState()
    val showQualityBadge by MusicSettings.showQualityBadge.collectAsState()

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Head(stringResource(Res.string.music_settings_audio_quality))
        ChoiceCards(
            options = qualityCards(),
            selectedIndex = MusicAudioQuality.entries.indexOf(chosenQuality),
            onSelect = { MusicSettings.chooseAudioQuality(MusicAudioQuality.entries[it]) },
            groupLabel = stringResource(Res.string.music_settings_audio_quality),
            modifier = Modifier.focusRequester(firstFocus)
        )
        SettingsNote(stringResource(chosenQuality.detailRes))
        if (saving) SettingsNote(stringResource(Res.string.music_setp_quality_saving))

        Head(stringResource(Res.string.music_video_setting_head))
        val videoMode by MusicSettings.videoInPlayer.collectAsState()
        val videoModes = listOf("off", "wifi", "always")
        ChoiceCards(
            options = listOf(
                ChoiceCard(
                    stringResource(Res.string.music_video_setting_off),
                    stringResource(Res.string.music_video_figure_off),
                    stringResource(Res.string.music_video_setting_off_detail),
                ),
                ChoiceCard(
                    stringResource(Res.string.music_video_setting_wifi),
                    stringResource(Res.string.music_video_figure_wifi),
                    stringResource(Res.string.music_video_setting_wifi_detail),
                ),
                ChoiceCard(
                    stringResource(Res.string.music_video_setting_always),
                    stringResource(Res.string.music_video_figure_always),
                    stringResource(Res.string.music_video_setting_always_detail),
                ),
            ),
            selectedIndex = videoModes.indexOf(videoMode).coerceAtLeast(0),
            onSelect = { MusicSettings.setVideoInPlayer(videoModes[it]) },
            groupLabel = stringResource(Res.string.music_video_setting_head),
        )
        SettingsNote(stringResource(Res.string.music_video_setting_note))

        Head(stringResource(Res.string.music_setp_head_listening))
        SettingsCard {
            ToggleRow(
                icon = Icons.Default.Autorenew,
                title = stringResource(Res.string.music_settings_autoplay),
                detail = stringResource(Res.string.music_settings_autoplay_detail),
                checked = autoplay,
                onChange = MusicPlayer::setAutoplay,
                flat = true
            )
            ToggleRow(
                icon = Icons.Default.SkipNext,
                title = stringResource(Res.string.music_settings_preload_next),
                detail = stringResource(Res.string.music_setp_preload_detail),
                checked = preloadNext,
                onChange = MusicPlayer::setPreloadNext,
                flat = true
            )
            ToggleRow(
                icon = Icons.Default.GraphicEq,
                title = stringResource(Res.string.music_settings_skip_silence),
                detail = stringResource(Res.string.music_settings_skip_silence_detail),
                checked = skipSilence,
                onChange = MusicPlayer::setSkipSilence,
                flat = true
            )
            ToggleRow(
                icon = Icons.Default.SignalCellularAlt,
                title = stringResource(Res.string.music_settings_quality_badge),
                detail = stringResource(Res.string.music_settings_quality_badge_detail),
                checked = showQualityBadge,
                onChange = MusicSettings::setShowQualityBadge,
                flat = true
            )
            ToggleRow(
                icon = Icons.Default.MusicNote,
                title = stringResource(Res.string.music_settings_prefer_songs),
                detail = stringResource(Res.string.music_settings_prefer_songs_detail),
                checked = preferSongVersions,
                onChange = MusicSettings::setPreferSongVersions,
                flat = true
            )
            ToggleRow(
                icon = Icons.Default.Block,
                title = stringResource(Res.string.music_settings_hide_kids),
                detail = stringResource(Res.string.music_settings_hide_kids_detail),
                checked = hideKidsMusic,
                onChange = MusicSettings::setHideKidsMusic,
                flat = true
            )
            ToggleRow(
                icon = Icons.Default.Explicit,
                title = stringResource(Res.string.music_settings_filter_explicit),
                detail = stringResource(
                    if (filterExplicitPlayback) Res.string.music_settings_filter_explicit_on_detail
                    else Res.string.music_settings_filter_explicit_off_detail
                ),
                checked = filterExplicitPlayback,
                onChange = MusicSettings::setFilterExplicit,
                flat = true
            )
            if (filterExplicitPlayback) {
                ToggleRow(
                    icon = Icons.Default.MusicNote,
                    title = stringResource(Res.string.music_settings_filter_explicit_lyrics),
                    detail = stringResource(
                        if (filterExplicitLyricsPlayback) Res.string.music_settings_filter_explicit_lyrics_on_detail
                        else Res.string.music_settings_filter_explicit_lyrics_off_detail
                    ),
                    checked = filterExplicitLyricsPlayback,
                    onChange = MusicSettings::setFilterExplicitLyrics,
                    flat = true
                )
            }
            ToggleRow(
                icon = Icons.Default.Bluetooth,
                title = stringResource(Res.string.music_settings_resume_bluetooth),
                detail = stringResource(Res.string.music_settings_resume_bluetooth_detail),
                checked = resumeOnBluetooth,
                onChange = MusicSettings::setResumeOnBluetooth,
                flat = true
            )
            ToggleRow(
                icon = Icons.Default.PowerSettingsNew,
                title = stringResource(Res.string.music_settings_stop_on_close),
                detail = stringResource(Res.string.music_settings_stop_on_close_detail),
                checked = stopWhenTaskRemoved,
                onChange = MusicSettings::setStopWhenTaskRemoved,
                flat = true
            )
            ToggleRow(
                icon = Icons.Default.SkipNext,
                title = stringResource(Res.string.music_settings_skip_failed),
                detail = stringResource(Res.string.music_settings_skip_failed_detail),
                checked = skipFailedSongs,
                onChange = MusicSettings::setSkipFailedSongs,
                flat = true
            )
            ToggleRow(
                icon = Icons.Default.Shuffle,
                title = stringResource(Res.string.music_settings_remember_shuffle),
                detail = stringResource(Res.string.music_settings_remember_shuffle_detail),
                checked = rememberShuffleRepeat,
                onChange = MusicSettings::setRememberShuffleRepeat,
                flat = true
            )
        }

        Head(stringResource(Res.string.music_setp_head_volume))
        val gainModes = MusicReplayGainMode.entries
        val gainDetail = stringResource(
            when (replayGainMode) {
                MusicReplayGainMode.OFF -> Res.string.music_setp_volume_off_detail
                MusicReplayGainMode.TRACK -> Res.string.music_setp_volume_track_detail
                MusicReplayGainMode.ALBUM -> Res.string.music_setp_volume_album_detail
            }
        )
        SettingsPanel(
            title = stringResource(Res.string.music_setp_volume_title),
            detail = gainDetail,
        ) {
            SegmentedChoice(
                options = gainModes.map { stringResource(it.labelRes) },
                selectedIndex = gainModes.indexOf(replayGainMode),
                onSelect = { MusicPlayer.setReplayGainMode(gainModes[it]) },
                groupLabel = stringResource(Res.string.music_setp_volume_title),
            )
        }
        val preampSteps = MusicSettings.REPLAY_GAIN_PREAMP_STEPS
        val preampText = stringResource(Res.string.music_settings_db_value, signedDb(replayGainPreampDb))
        val gainOn = replayGainMode != MusicReplayGainMode.OFF
        SettingValueCard(
            title = stringResource(Res.string.music_setp_preamp_title),
            detail = stringResource(Res.string.music_setp_preamp_detail),
            big = preampText,
            modifier = Modifier.alpha(if (gainOn) 1f else 0.5f),
        ) {
            SettingSlider(
                value = preampSteps.indexOf(replayGainPreampDb).coerceAtLeast(0).toFloat(),
                onValueChange = { MusicPlayer.setReplayGainPreampDb(preampSteps[it.roundToInt().coerceIn(0, preampSteps.lastIndex)]) },
                valueRange = 0f..preampSteps.lastIndex.toFloat(),
                steps = preampSteps.size - 2,
                label = stringResource(Res.string.music_setp_preamp_a11y),
                valueText = preampText,
                enabled = gainOn,
            )
        }

        Head(stringResource(Res.string.music_settings_playback_speed))
        SettingsPanel(
            title = stringResource(Res.string.music_settings_playback_speed),
            detail = stringResource(Res.string.music_settings_playback_speed_detail),
        ) {
            MusicSpeedControls()
        }

        Head(stringResource(Res.string.music_setp_head_output))
        SettingsCard {
            ToggleRow(
                icon = Icons.Default.Usb,
                title = stringResource(Res.string.music_settings_bit_perfect_usb),
                detail = stringResource(Res.string.music_setp_bit_perfect_detail),
                checked = bitPerfectUsb,
                onChange = MusicPlayer::setBitPerfectUsbEnabled,
                flat = true
            )
        }
    }
}

// ---- Lyrics ----

@Composable
private fun LyricsSettingsPage() {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        LyricsTranslationSection()
        Head(stringResource(Res.string.music_setp_head_over_apps))
        MusicFloatingSettingsSection()
        Head(stringResource(Res.string.music_setp_head_in_lyrics))
        LyricsToolsNote()
    }
}

// ---- Downloads ----

@Composable
private fun DownloadsSettingsPage() {
    val context = LocalContext.current
    val downloadQuality by MusicSettings.downloadQuality.collectAsState()
    val wifiOnly by MusicSettings.chosenWifiOnlyDownloads.collectAsState()
    val dataSaver by MusicSettings.dataSaverEnabled.collectAsState()
    val exportTreeUri by MusicSettings.exportTreeUri.collectAsState()
    val filterExplicit by MusicSettings.filterExplicit.collectAsState()
    val filterExplicitLyrics by MusicSettings.filterExplicitLyrics.collectAsState()
    val songCacheMb by MusicSettings.songCacheMb.collectAsState()
    val drive by MusicDriveUploader.state.collectAsState()
    var showFolderPicker by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { MusicDriveUploader.init(context) }
    if (showFolderPicker) {
        DownloadLocationPicker(
            onLocationSelected = { MusicSettings.setExportTreeUri(it) },
            onDismiss = { showFolderPicker = false },
        )
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Head(stringResource(Res.string.music_settings_download_quality))
        ChoiceCards(
            options = qualityCards(),
            selectedIndex = MusicAudioQuality.entries.indexOf(downloadQuality),
            onSelect = { MusicSettings.setDownloadQuality(MusicAudioQuality.entries[it]) },
            groupLabel = stringResource(Res.string.music_settings_download_quality),
        )
        SettingsNote(
            stringResource(
                Res.string.music_settings_download_quality_detail,
                stringResource(downloadQuality.detailRes),
            )
        )

        Head(stringResource(Res.string.music_setp_head_cache))
        ChoiceCards(
            options = MusicSettings.SONG_CACHE_CHOICES_MB.map { mb ->
                val gigabytes = mb >= 1024
                ChoiceCard(
                    title = if (gigabytes) "GB" else "MB",
                    figure = (if (gigabytes) mb / 1024 else mb).toString(),
                    detail = stringResource(Res.string.music_settings_cache_size_card),
                )
            },
            selectedIndex = MusicSettings.SONG_CACHE_CHOICES_MB.indexOf(songCacheMb),
            onSelect = { MusicSettings.setSongCacheMb(MusicSettings.SONG_CACHE_CHOICES_MB[it]) },
            groupLabel = stringResource(Res.string.music_settings_cache_size),
        )
        SettingsNote(stringResource(Res.string.music_settings_cache_size_detail))

        Head(stringResource(Res.string.music_export_setting_head))
        val exportFormat by MusicSettings.exportFormat.collectAsState()
        ChoiceCards(
            options = MusicExportFormat.entries.map { format ->
                ChoiceCard(
                    title = if (format == MusicExportFormat.M4a) "Original" else "Compatible",
                    figure = format.extension.uppercase(),
                    detail = exportFormatDetail(format),
                )
            },
            selectedIndex = MusicExportFormat.entries.indexOfFirst { it.extension == exportFormat }.coerceAtLeast(0),
            onSelect = { MusicSettings.setExportFormat(MusicExportFormat.entries[it].extension) },
            groupLabel = stringResource(Res.string.music_export_setting_head),
        )
        SettingsNote(stringResource(Res.string.music_export_setting_note))

        Head(stringResource(Res.string.music_setp_head_where))
        // Any folder the user picks (the system folder picker). Nothing is preset: downloads wait for a folder.
        val folderLabel = exportTreeUri?.let { formatUriForDisplay(it) }
        SettingsCard {
            LinkRow(
                icon = Icons.Default.Folder,
                title = stringResource(Res.string.music_settings_export_folder),
                summary = folderLabel?.let {
                    stringResource(Res.string.music_settings_export_folder_detail, it)
                } ?: stringResource(Res.string.music_settings_export_folder_none),
                onClick = { showFolderPicker = true },
                flat = true
            )
        }

        Head(stringResource(Res.string.music_setp_head_network))
        SettingsCard {
            WifiOnlyRow(wifiOnly)
        }
        if (dataSaver && !wifiOnly) SettingsNote(stringResource(Res.string.music_setp_wifi_only_saver_note))

        Head(stringResource(Res.string.music_setp_head_filters))
        SettingsCard {
            ToggleRow(
                icon = Icons.Default.Explicit,
                title = stringResource(Res.string.music_settings_filter_explicit),
                detail = stringResource(
                    if (filterExplicit) Res.string.music_settings_filter_explicit_on_detail
                    else Res.string.music_settings_filter_explicit_off_detail
                ),
                checked = filterExplicit,
                onChange = MusicSettings::setFilterExplicit,
                flat = true
            )
            if (filterExplicit) {
                ToggleRow(
                    icon = Icons.Default.MusicNote,
                    title = stringResource(Res.string.music_settings_filter_explicit_lyrics),
                    detail = stringResource(
                        if (filterExplicitLyrics) Res.string.music_settings_filter_explicit_lyrics_on_detail
                        else Res.string.music_settings_filter_explicit_lyrics_off_detail
                    ),
                    checked = filterExplicitLyrics,
                    onChange = MusicSettings::setFilterExplicitLyrics,
                    flat = true
                )
            }
        }

        Head(stringResource(Res.string.music_setp_head_drive))
        val driveStatus = when {
            drive.connected && !drive.email.isNullOrBlank() ->
                stringResource(Res.string.music_setp_drive_connected_as, drive.email.orEmpty())
            drive.connected -> stringResource(Res.string.music_setp_drive_connected)
            else -> stringResource(Res.string.music_setp_drive_not_connected)
        }
        SettingsCard {
            InfoRow(
                icon = Icons.Default.CloudUpload,
                title = stringResource(Res.string.music_setp_drive_title),
                detail = if (dataSaver) {
                    "$driveStatus ${stringResource(Res.string.music_setp_drive_saver)}"
                } else {
                    driveStatus
                },
            )
        }
    }
}

@Composable
private fun WifiOnlyRow(wifiOnly: Boolean) {
    ToggleRow(
        icon = Icons.Default.Wifi,
        title = stringResource(Res.string.music_setp_wifi_only_title),
        detail = stringResource(
            if (wifiOnly) Res.string.music_settings_wifi_only_on_detail
            else Res.string.music_settings_wifi_only_off_detail
        ),
        checked = wifiOnly,
        onChange = MusicSettings::setWifiOnlyDownloads,
        flat = true
    )
}

// ---- Data saver ----

@Composable
private fun DataSaverSettingsPage() {
    val enabled by MusicSettings.dataSaverEnabled.collectAsState()
    val saving by MusicSettings.dataSaverActive.collectAsState()
    val onMobile by MusicDataSaver.onMobileData.collectAsState()
    val wifiOnly by MusicSettings.chosenWifiOnlyDownloads.collectAsState()

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        MusicStateCard(
            icon = if (onMobile) Icons.Default.SignalCellularAlt else Icons.Default.Wifi,
            title = stringResource(
                if (onMobile) Res.string.music_setp_saver_status_mobile else Res.string.music_setp_saver_status_wifi
            ),
            body = stringResource(
                when {
                    saving -> Res.string.music_setp_saver_status_saving
                    enabled -> Res.string.music_setp_saver_status_ready
                    else -> Res.string.music_setp_saver_status_off
                }
            ),
        )

        SettingsCard {
            ToggleRow(
                icon = Icons.Default.SignalCellularAlt,
                title = stringResource(Res.string.music_setp_group_data_saver),
                detail = stringResource(Res.string.music_setp_saver_switch_detail),
                checked = enabled,
                onChange = MusicSettings::setDataSaverEnabled,
                flat = true
            )
        }

        Head(stringResource(Res.string.music_setp_saver_head_does))
        val dim = Modifier.alpha(if (enabled) 1f else 0.6f)
        SettingsCard {
            InfoRow(
                icon = Icons.Default.GraphicEq,
                title = stringResource(Res.string.music_setp_saver_quality_title),
                detail = stringResource(
                    Res.string.music_setp_saver_quality_detail,
                    MusicDataSaverPolicy.CAP_QUALITY.maxKbps
                ),
                modifier = dim
            )
            InfoRow(
                icon = Icons.Default.Videocam,
                title = stringResource(Res.string.music_setp_saver_video_title),
                detail = stringResource(Res.string.music_setp_saver_video_detail),
                modifier = dim
            )
            InfoRow(
                icon = Icons.Default.Image,
                title = stringResource(Res.string.music_setp_saver_artwork_title),
                detail = stringResource(Res.string.music_setp_saver_artwork_detail),
                modifier = dim
            )
            InfoRow(
                icon = Icons.Default.Download,
                title = stringResource(Res.string.music_setp_saver_transfers_title),
                detail = stringResource(Res.string.music_setp_saver_transfers_detail),
                modifier = dim
            )
        }

        Head(stringResource(Res.string.music_setp_head_downloads))
        SettingsCard {
            WifiOnlyRow(wifiOnly)
        }
        SettingsNote(stringResource(Res.string.music_setp_saver_footnote))
    }
}

// ---- Home ----

@Composable
private fun HomeSettingsPage() {
    val homeRows by MusicHomeRows.config.collectAsState()
    val settingsRows = homeRows.orderedSettingsRows()

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsCard {
            ToggleRow(
                icon = Icons.Default.LibraryMusic,
                title = stringResource(Res.string.music_settings_pin_playlists),
                detail = stringResource(Res.string.music_settings_pin_playlists_detail),
                checked = homeRows.pinLibrary,
                onChange = { MusicHomeRows.setPinLibrary(it) },
                flat = true
            )
        }

        Head(stringResource(Res.string.music_setp_head_home_rows))
        SettingsCard {
            settingsRows.forEachIndexed { index, row ->
                when (row) {
                    is MusicHomeSettingsRow.Personal -> HomeRowItem(
                        label = stringResource(row.row.labelRes),
                        hidden = row.row in homeRows.hidden,
                        canMoveUp = index > 0,
                        canMoveDown = index < settingsRows.lastIndex,
                        onMove = { MusicHomeRows.moveSettingsRow(row.id, it) },
                        onToggle = { MusicHomeRows.toggleHidden(row.row) },
                    )

                    is MusicHomeSettingsRow.Service -> HomeRowItem(
                        label = row.shelf.title,
                        hidden = row.shelf.id in homeRows.hiddenServiceShelves,
                        canMoveUp = index > 0,
                        canMoveDown = index < settingsRows.lastIndex,
                        onMove = { MusicHomeRows.moveSettingsRow(row.id, it) },
                        onToggle = { MusicHomeRows.toggleHiddenServiceShelf(row.shelf.id) },
                    )
                }
            }
        }

        SettingsCard {
            LinkRow(
                icon = Icons.Default.Refresh,
                title = stringResource(Res.string.music_settings_home_rows_reset),
                summary = stringResource(Res.string.music_setp_home_reset_detail),
                onClick = { MusicHomeRows.reset() },
                flat = true
            )
        }
    }
}

/**
 * One row of the Home list: tap the name to show or hide it, and move it with the two arrow buttons.
 * The name area is its own switch, so a screen reader hears the row's state and the buttons separately.
 */
@Composable
private fun HomeRowItem(
    label: String,
    hidden: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMove: (Int) -> Unit,
    onToggle: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 66.dp)
            .background(MusicPalette.surface)
            .padding(end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            Modifier
                .weight(1f)
                .heightIn(min = 66.dp)
                .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent)
                .onFocusChanged { focused = it.isFocused }
                .toggleable(value = !hidden, role = Role.Switch, onValueChange = { onToggle() })
                .padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            IconTile(if (hidden) Icons.Default.VisibilityOff else Icons.Default.Visibility)
            Column(Modifier.weight(1f)) {
                Text(
                    text = label,
                    color = if (hidden) MusicPalette.textMuted else MusicPalette.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.3).sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = stringResource(
                        if (hidden) Res.string.music_setp_home_row_hidden else Res.string.music_setp_home_row_shown
                    ),
                    color = MusicPalette.textSecondary,
                    fontSize = 13.sp
                )
            }
        }
        RoundIconButton(
            icon = Icons.Default.ArrowUpward,
            description = stringResource(Res.string.music_setp_home_move_up_a11y, label),
            onClick = { onMove(-1) },
            enabled = canMoveUp
        )
        RoundIconButton(
            icon = Icons.Default.ArrowDownward,
            description = stringResource(Res.string.music_setp_home_move_down_a11y, label),
            onClick = { onMove(1) },
            enabled = canMoveDown
        )
    }
}

// ---- Sleep timer ----

@Composable
private fun TimerSettingsPage() {
    val playback by MusicPlayer.state.collectAsState()
    val timerOptions = listOf<Int?>(null, 15, 30, 45, 60, 90)
    val remaining = playback.sleepTimerRemainingMs
    val running = playback.sleepTimerMinutes != null && remaining != null
    val readout = if (running) formatMusicTime(remaining ?: 0L) else stringResource(Res.string.compose_action_off)
    val spoken = if (running) {
        stringResource(Res.string.music_settings_sleep_timer_remaining, readout)
    } else {
        stringResource(Res.string.music_setp_timer_off_spoken)
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(musicCorner(28.dp)))
                .background(MusicPalette.surface)
                .padding(18.dp)
                .semantics(mergeDescendants = true) { contentDescription = spoken }
        ) {
            Text(
                text = stringResource(Res.string.music_settings_sleep_timer),
                color = MusicPalette.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.3).sp
            )
            Text(
                text = stringResource(
                    if (running) Res.string.music_setp_timer_running_detail
                    else Res.string.music_settings_sleep_timer_detail
                ),
                color = MusicPalette.textSecondary,
                fontSize = 13.sp,
                lineHeight = 18.sp
            )
            Text(
                text = readout,
                color = if (running) MusicPalette.accent else MusicPalette.text,
                fontSize = 46.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-2).sp,
                modifier = Modifier.padding(top = 10.dp)
            )
        }

        Head(stringResource(Res.string.music_setp_timer_pick))
        SegmentedChoice(
            options = timerOptions.map {
                if (it == null) stringResource(Res.string.compose_action_off)
                else stringResource(Res.string.music_setp_minutes_long, it)
            },
            selectedIndex = timerOptions.indexOf(playback.sleepTimerMinutes).coerceAtLeast(0),
            onSelect = { MusicPlayer.setSleepTimer(timerOptions[it]) },
            groupLabel = stringResource(Res.string.music_settings_sleep_timer),
            columns = 3,
        )
    }
}

// ---- Blocked ----

/**
 * Everything the listener asked never to hear recommended, with a way to take each one back. Songs skipped early
 * are also kept out of recommendations for a while, but those are automatic and not listed here.
 */
@Composable
private fun BlockedSettingsContent() {
    val context = LocalContext.current
    LaunchedEffect(Unit) { MusicTasteSignals.init(context) }
    // Reading the revision makes this redraw when a row is removed.
    val revision by MusicTasteSignals.revision.collectAsState()
    val songs = remember(revision) { MusicTasteSignals.dontRecommendSongs() }
    val artists = remember(revision) { MusicTasteSignals.dontRecommendArtists() }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsNote(stringResource(Res.string.music_blocked_intro))
        if (songs.isEmpty() && artists.isEmpty()) {
            MusicStateCard(
                icon = Icons.Default.MusicNote,
                title = stringResource(Res.string.music_states_blocked_empty_title),
                body = stringResource(Res.string.music_states_blocked_empty_body),
            )
        } else {
            SettingsCard {
                artists.forEach { artist ->
                    BlockedItem(
                        icon = Icons.Default.Person,
                        title = artist.name,
                        detail = stringResource(Res.string.music_blocked_artist),
                        onUnblock = { MusicTasteSignals.removeDontRecommendArtist(artist.name) },
                    )
                }
                songs.forEach { song ->
                    BlockedItem(
                        icon = Icons.Default.MusicNote,
                        title = song.title,
                        detail = song.artist.withoutChannelHandles(),
                        onUnblock = { MusicTasteSignals.removeDontRecommendSong(song.videoId) },
                    )
                }
            }
        }
    }
}

@Composable
private fun BlockedItem(icon: ImageVector, title: String, detail: String, onUnblock: () -> Unit) {
    val spoken = stringResource(Res.string.music_setp_unblock_a11y, title)
    ActionRow(icon = icon, title = title, detail = detail) {
        MusicStatePill(
            label = stringResource(Res.string.music_blocked_unblock),
            onClick = onUnblock,
            modifier = Modifier.semantics { contentDescription = spoken },
        )
    }
}

// ---- header ----

@Composable
private fun SettingsBackButton(description: String, onClick: () -> Unit, onDown: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(if (focused) Color.White else MusicPalette.surfaceRaised)
            .border(
                2.dp,
                if (focused) Color.White else MusicPalette.border,
                CircleShape
            )
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown) {
                    onDown()
                    true
                } else {
                    false
                }
            }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            Icons.AutoMirrored.Filled.ArrowBack,
            contentDescription = description,
            tint = if (focused) MusicPalette.background else Color.White,
            modifier = Modifier.size(22.dp)
        )
    }
}
