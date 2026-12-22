package com.nuvio.app.music

import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.features.player.PlaybackSpeedRange
import com.nuvio.app.features.player.PlaybackSpeedSelector
import com.nuvio.app.features.settings.DownloadLocationPicker
import com.nuvio.app.features.settings.formatUriForDisplay
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import nuvio.composeapp.generated.resources.*
import nuvio.composeapp.generated.resources.compose_action_off
import nuvio.composeapp.generated.resources.compose_action_on
import nuvio.composeapp.generated.resources.music_settings_audio_quality
import nuvio.composeapp.generated.resources.music_settings_autoplay
import nuvio.composeapp.generated.resources.music_settings_autoplay_detail
import nuvio.composeapp.generated.resources.music_settings_close
import nuvio.composeapp.generated.resources.music_settings_download_quality
import nuvio.composeapp.generated.resources.music_settings_download_quality_detail
import nuvio.composeapp.generated.resources.music_settings_equalizer
import nuvio.composeapp.generated.resources.music_settings_equalizer_detail
import nuvio.composeapp.generated.resources.music_settings_equalizer_unavailable
import nuvio.composeapp.generated.resources.music_settings_fade_2s
import nuvio.composeapp.generated.resources.music_settings_fade_4s
import nuvio.composeapp.generated.resources.music_settings_gapless
import nuvio.composeapp.generated.resources.music_settings_keys_to_change
import nuvio.composeapp.generated.resources.music_settings_minutes
import nuvio.composeapp.generated.resources.music_settings_playback_speed
import nuvio.composeapp.generated.resources.music_settings_playback_speed_detail
import nuvio.composeapp.generated.resources.music_settings_section_downloads
import nuvio.composeapp.generated.resources.music_settings_section_playback
import nuvio.composeapp.generated.resources.music_settings_section_sound
import nuvio.composeapp.generated.resources.music_settings_section_timer
import nuvio.composeapp.generated.resources.music_settings_skip_silence
import nuvio.composeapp.generated.resources.music_settings_skip_silence_detail
import nuvio.composeapp.generated.resources.music_settings_sleep_timer
import nuvio.composeapp.generated.resources.music_settings_sleep_timer_detail
import nuvio.composeapp.generated.resources.music_settings_sleep_timer_remaining
import nuvio.composeapp.generated.resources.music_settings_subtitle
import nuvio.composeapp.generated.resources.music_settings_tap_to_change
import nuvio.composeapp.generated.resources.music_settings_title
import nuvio.composeapp.generated.resources.music_settings_track_transition
import nuvio.composeapp.generated.resources.music_settings_track_transition_detail
import nuvio.composeapp.generated.resources.music_settings_wifi_only
import nuvio.composeapp.generated.resources.music_settings_wifi_only_off_detail
import nuvio.composeapp.generated.resources.music_settings_wifi_only_on_detail
import org.jetbrains.compose.resources.stringResource

/** Playback, sound and timer preferences for the Music section. */
@Composable
internal fun MusicSettingsScreen(onClose: () -> Unit) {
    val audioQuality by MusicSettings.audioQuality.collectAsState()
    val autoplay by MusicSettings.autoplay.collectAsState()
    val skipSilence by MusicSettings.skipSilence.collectAsState()
    val playbackSpeed by MusicSettings.playbackSpeed.collectAsState()
    val fadeSeconds by MusicSettings.fadeSeconds.collectAsState()
    val equalizerPreset by MusicSettings.equalizerPreset.collectAsState()
    val equalizerAvailable by MusicEqualizer.available.collectAsState()
    val downloadQuality by MusicSettings.downloadQuality.collectAsState()
    val wifiOnlyDownloads by MusicSettings.wifiOnlyDownloads.collectAsState()
    val bitPerfectUsb by MusicSettings.bitPerfectUsb.collectAsState()
    val exportTreeUri by MusicSettings.exportTreeUri.collectAsState()
    var showFolderPicker by remember { mutableStateOf(false) }
    if (showFolderPicker) {
        DownloadLocationPicker(
            onLocationSelected = { MusicSettings.setExportTreeUri(it) },
            onDismiss = { showFolderPicker = false },
        )
    }
    val filterExplicit by MusicSettings.filterExplicit.collectAsState()
    val filterExplicitLyrics by MusicSettings.filterExplicitLyrics.collectAsState()
    val playback by MusicPlayer.state.collectAsState()
    val homeRows by MusicHomeRows.config.collectAsState()
    val firstFocus = remember { FocusRequester() }
    val windowInfo = LocalWindowInfo.current

    LaunchedEffect(Unit) {
        MusicSettings.init()
        MusicHomeRows.init()
    }
    LaunchedEffect(windowInfo) {
        snapshotFlow { windowInfo.isWindowFocused }.collect { focused ->
            if (focused) {
                kotlinx.coroutines.delay(120)
                runCatching { firstFocus.requestFocus() }
            }
        }
    }

    PlatformBackHandler(enabled = true, onBack = onClose)

    Box(
        Modifier
            .fillMaxSize()
            .background(MusicPalette.background)
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        val compact = rememberMusicScreenSizeDp().width < 600
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = if (compact) 24.dp else 40.dp, vertical = 20.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                SettingsCloseButton(
                    onClick = onClose,
                    onDown = { runCatching { firstFocus.requestFocus() } }
                )
                Column {
                    Text(
                        text = stringResource(Res.string.music_settings_title),
                        color = MusicPalette.text,
                        fontFamily = MusicDisplay,
                        fontSize = 34.sp,
                        lineHeight = 37.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = stringResource(Res.string.music_settings_subtitle),
                        color = MusicPalette.textMuted,
                        fontSize = 13.sp
                    )
                }
                Spacer(Modifier.weight(1f))
                Text(
                    text = stringResource(
                        if (compact) Res.string.music_settings_tap_to_change else Res.string.music_settings_keys_to_change
                    ),
                    color = MusicPalette.textMuted,
                    fontSize = 9.5.sp,
                    letterSpacing = 1.2.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(Modifier.height(14.dp))

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                item(key = "playback-label") { SettingsSection(stringResource(Res.string.music_settings_section_playback)) }
                item(key = "audio-quality") {
                    SettingsSelector(
                        title = stringResource(Res.string.music_settings_audio_quality),
                        detail = stringResource(audioQuality.detailRes),
                        options = MusicAudioQuality.entries.map { stringResource(it.labelRes) },
                        selectedIndex = MusicAudioQuality.entries.indexOf(audioQuality),
                        onSelect = { MusicPlayer.setAudioQuality(MusicAudioQuality.entries[it]) },
                        modifier = Modifier.focusRequester(firstFocus)
                    )
                }
                item(key = "bit-perfect-usb") {
                    SettingsSelector(
                        title = stringResource(Res.string.music_settings_bit_perfect_usb),
                        detail = stringResource(Res.string.music_settings_bit_perfect_usb_detail),
                        options = listOf(stringResource(Res.string.compose_action_off), stringResource(Res.string.compose_action_on)),
                        selectedIndex = if (bitPerfectUsb) 1 else 0,
                        onSelect = { MusicPlayer.setBitPerfectUsbEnabled(it == 1) },
                    )
                }
                item(key = "autoplay") {
                    SettingsSelector(
                        title = stringResource(Res.string.music_settings_autoplay),
                        detail = stringResource(Res.string.music_settings_autoplay_detail),
                        options = listOf(stringResource(Res.string.compose_action_off), stringResource(Res.string.compose_action_on)),
                        selectedIndex = if (autoplay) 1 else 0,
                        onSelect = { MusicPlayer.setAutoplay(it == 1) }
                    )
                }
                item(key = "track-transition") {
                    SettingsSelector(
                        title = stringResource(Res.string.music_settings_track_transition),
                        detail = stringResource(Res.string.music_settings_track_transition_detail),
                        options = listOf(
                            stringResource(Res.string.music_settings_gapless),
                            stringResource(Res.string.music_settings_fade_2s),
                            stringResource(Res.string.music_settings_fade_4s),
                        ),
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
                        title = stringResource(Res.string.music_settings_skip_silence),
                        detail = stringResource(Res.string.music_settings_skip_silence_detail),
                        options = listOf(stringResource(Res.string.compose_action_off), stringResource(Res.string.compose_action_on)),
                        selectedIndex = if (skipSilence) 1 else 0,
                        onSelect = { MusicPlayer.setSkipSilence(it == 1) }
                    )
                }

                item(key = "sound-label") { SettingsSection(stringResource(Res.string.music_settings_section_sound)) }
                item(key = "playback-speed") {
                    var focused by remember { mutableStateOf(false) }
                    Column(
                        Modifier.fillMaxWidth()
                            .settingsSelectorSurface(focused)
                            .onFocusChanged { focused = it.hasFocus }
                            .focusGroup()
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = stringResource(Res.string.music_settings_playback_speed),
                            color = MusicPalette.text,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = stringResource(Res.string.music_settings_playback_speed_detail),
                            color = MusicPalette.textMuted,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        PlaybackSpeedSelector(playbackSpeed, PlaybackSpeedRange.Music, MusicPlayer::setPlaybackSpeed)
                    }
                }
                item(key = "equalizer") {
                    SettingsSelector(
                        title = stringResource(Res.string.music_settings_equalizer),
                        detail = stringResource(
                            if (equalizerAvailable) Res.string.music_settings_equalizer_detail
                            else Res.string.music_settings_equalizer_unavailable
                        ),
                        options = MusicEqualizerPreset.entries.map { stringResource(it.labelRes) },
                        selectedIndex = MusicEqualizerPreset.entries.indexOf(equalizerPreset),
                        onSelect = { MusicPlayer.setEqualizerPreset(MusicEqualizerPreset.entries[it]) }
                    )
                }

                item(key = "downloads-label") { SettingsSection(stringResource(Res.string.music_settings_section_downloads)) }
                item(key = "download-quality") {
                    SettingsSelector(
                        title = stringResource(Res.string.music_settings_download_quality),
                        detail = stringResource(
                            Res.string.music_settings_download_quality_detail,
                            stringResource(downloadQuality.detailRes),
                        ),
                        options = MusicAudioQuality.entries.map { stringResource(it.labelRes) },
                        selectedIndex = MusicAudioQuality.entries.indexOf(downloadQuality),
                        onSelect = { MusicSettings.setDownloadQuality(MusicAudioQuality.entries[it]) }
                    )
                }
                item(key = "wifi-only") {
                    SettingsSelector(
                        title = stringResource(Res.string.music_settings_wifi_only),
                        detail = stringResource(
                            if (wifiOnlyDownloads) Res.string.music_settings_wifi_only_on_detail
                            else Res.string.music_settings_wifi_only_off_detail
                        ),
                        options = listOf(stringResource(Res.string.compose_action_off), stringResource(Res.string.compose_action_on)),
                        selectedIndex = if (wifiOnlyDownloads) 1 else 0,
                        onSelect = { MusicSettings.setWifiOnlyDownloads(it == 1) }
                    )
                }
                item(key = "export-folder") {
                    // Any folder the user picks (the system folder picker). Nothing is preset: downloads wait for a folder.
                    val folderLabel = exportTreeUri?.let { formatUriForDisplay(it) }
                    SettingsSelector(
                        title = stringResource(Res.string.music_settings_export_folder),
                        detail = folderLabel?.let {
                            stringResource(Res.string.music_settings_export_folder_detail, it)
                        } ?: stringResource(Res.string.music_settings_export_folder_none),
                        options = listOf(folderLabel ?: stringResource(Res.string.music_settings_export_folder_choose)),
                        selectedIndex = 0,
                        onSelect = { showFolderPicker = true }
                    )
                }
                item(key = "filter-explicit") {
                    SettingsSelector(
                        title = stringResource(Res.string.music_settings_filter_explicit),
                        detail = stringResource(
                            if (filterExplicit) Res.string.music_settings_filter_explicit_on_detail
                            else Res.string.music_settings_filter_explicit_off_detail
                        ),
                        options = listOf(
                            stringResource(Res.string.compose_action_off),
                            stringResource(Res.string.compose_action_on),
                        ),
                        selectedIndex = if (filterExplicit) 1 else 0,
                        onSelect = { MusicSettings.setFilterExplicit(it == 1) }
                    )
                }
                if (filterExplicit) {
                    item(key = "filter-explicit-lyrics") {
                        SettingsSelector(
                            title = stringResource(Res.string.music_settings_filter_explicit_lyrics),
                            detail = stringResource(
                                if (filterExplicitLyrics) Res.string.music_settings_filter_explicit_lyrics_on_detail
                                else Res.string.music_settings_filter_explicit_lyrics_off_detail
                            ),
                            options = listOf(
                                stringResource(Res.string.compose_action_off),
                                stringResource(Res.string.compose_action_on),
                            ),
                            selectedIndex = if (filterExplicitLyrics) 1 else 0,
                            onSelect = { MusicSettings.setFilterExplicitLyrics(it == 1) }
                        )
                    }
                }

                item(key = "home-rows-label") { SettingsSection(stringResource(Res.string.music_settings_section_home_rows)) }
                item(key = "pin-library") {
                    SettingsSelector(
                        title = stringResource(Res.string.music_settings_pin_playlists),
                        detail = stringResource(Res.string.music_settings_pin_playlists_detail),
                        options = listOf(stringResource(Res.string.compose_action_off), stringResource(Res.string.compose_action_on)),
                        selectedIndex = if (homeRows.pinLibrary) 1 else 0,
                        onSelect = { MusicHomeRows.setPinLibrary(it == 1) }
                    )
                }
                val settingsRows = homeRows.orderedSettingsRows()
                settingsRows.forEachIndexed { index, row ->
                    item(key = "home-row-${row.id}") {
                        when (row) {
                            is MusicHomeSettingsRow.Personal -> HomeRowSetting(
                                label = stringResource(row.row.labelRes),
                                hidden = row.row in homeRows.hidden,
                                canMoveUp = index > 0,
                                canMoveDown = index < settingsRows.lastIndex,
                                onMove = { MusicHomeRows.moveSettingsRow(row.id, it) },
                                onToggle = { MusicHomeRows.toggleHidden(row.row) },
                            )

                            is MusicHomeSettingsRow.Service -> HomeRowSetting(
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
                item(key = "home-rows-reset") {
                    HomeRowReset(onClick = { MusicHomeRows.reset() })
                }

                item(key = "timer-label") { SettingsSection(stringResource(Res.string.music_settings_section_timer)) }
                val timerOptions = listOf<Int?>(null, 15, 30, 45, 60, 90)
                val remaining = playback.sleepTimerRemainingMs
                item(key = "sleep-timer") {
                    SettingsSelector(
                        title = stringResource(Res.string.music_settings_sleep_timer),
                        detail = if (playback.sleepTimerMinutes != null && remaining != null) {
                            stringResource(Res.string.music_settings_sleep_timer_remaining, formatMusicTime(remaining))
                        } else {
                            stringResource(Res.string.music_settings_sleep_timer_detail)
                        },
                        options = timerOptions.map {
                            if (it == null) stringResource(Res.string.compose_action_off)
                            else stringResource(Res.string.music_settings_minutes, it)
                        },
                        selectedIndex = timerOptions.indexOf(playback.sleepTimerMinutes)
                            .coerceAtLeast(0),
                        onSelect = { MusicPlayer.setSleepTimer(timerOptions[it]) }
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeRowSetting(
    label: String,
    hidden: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMove: (Int) -> Unit,
    onToggle: () -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MusicPalette.surfaceRaised)
            .border(1.dp, MusicPalette.border, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Text(
            text = label,
            color = if (hidden) MusicPalette.textMuted else MusicPalette.text,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        SmallSettingAction("\u2191", enabled = canMoveUp) { onMove(-1) }
        SmallSettingAction("\u2193", enabled = canMoveDown) { onMove(1) }
        SmallSettingAction(
            if (hidden) stringResource(Res.string.music_settings_home_row_show)
            else stringResource(Res.string.music_settings_home_row_hide)
        ) { onToggle() }
    }
}

@Composable
private fun HomeRowReset(onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(Res.string.music_settings_home_rows_reset),
            color = MusicPalette.accent,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun SmallSettingAction(
    label: String,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (focused && enabled) MusicPalette.text else MusicPalette.surface)
            .border(1.dp, if (focused && enabled) MusicPalette.text else MusicPalette.border, RoundedCornerShape(50))
            .onFocusChanged { focused = it.isFocused }
            .clickable(enabled = enabled, onClick = onClick)
            .defaultMinSize(minWidth = 40.dp, minHeight = 40.dp)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = when {
                !enabled -> MusicPalette.textMuted
                focused -> MusicPalette.background
                else -> MusicPalette.text
            },
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun SettingsSection(title: String) {
    Text(
        text = title.uppercase(),
        color = MusicPalette.accent,
        fontSize = 10.sp,
        letterSpacing = 1.8.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(start = 4.dp, top = 12.dp, bottom = 2.dp)
    )
}

private fun Modifier.settingsSelectorSurface(focused: Boolean): Modifier {
    val shape = RoundedCornerShape(12.dp)
    return clip(shape)
        .background(if (focused) MusicPalette.surfaceFocused else MusicPalette.surface.copy(alpha = 0.55f))
        .border(
            width = if (focused) 2.dp else 1.dp,
            color = if (focused) MusicPalette.text else MusicPalette.border.copy(alpha = 0.55f),
            shape = shape
        )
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
    val focusManager = LocalFocusManager.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var focused by remember { mutableStateOf(false) }
    val safeIndex = selectedIndex.coerceIn(0, options.lastIndex.coerceAtLeast(0))
    val value = options.getOrElse(safeIndex) { "" }
    val step: (Int) -> Unit = { delta ->
        onSelect((safeIndex + delta + options.size) % options.size)
    }
    Row(
        modifier
            .fillMaxWidth()
            .height(64.dp)
            .settingsSelectorSurface(focused)
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionLeft -> {
                        step(-1)
                        true
                    }
                    Key.DirectionRight -> {
                        step(1)
                        true
                    }
                    Key.DirectionCenter, Key.Enter -> {
                        step(1)
                        true
                    }
                    Key.DirectionUp -> {
                        focusManager.moveFocus(FocusDirection.Up)
                        true
                    }
                    Key.DirectionDown -> {
                        focusManager.moveFocus(FocusDirection.Down)
                        true
                    }
                    else -> false
                }
            }
            .clickable { step(1) }
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = MusicPalette.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = detail,
                color = MusicPalette.textMuted,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(16.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                if (rtl) Icons.Default.KeyboardArrowRight else Icons.Default.KeyboardArrowLeft,
                contentDescription = null,
                tint = if (focused) Color.White else MusicPalette.textMuted,
                modifier = Modifier.size(15.dp)
            )
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (focused) Color.White else MusicPalette.surfaceRaised)
                    .border(
                        1.dp,
                        if (focused) Color.White else MusicPalette.border,
                        RoundedCornerShape(50)
                    )
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(
                    text = value,
                    color = if (focused) MusicPalette.background else MusicPalette.accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                if (rtl) Icons.Default.KeyboardArrowLeft else Icons.Default.KeyboardArrowRight,
                contentDescription = null,
                tint = if (focused) Color.White else MusicPalette.textMuted,
                modifier = Modifier.size(15.dp)
            )
        }
    }
}

@Composable
private fun SettingsCloseButton(onClick: () -> Unit, onDown: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(if (focused) Color.White else Color(0x33FFFFFF))
            .border(
                2.dp,
                if (focused) Color.White else Color.Transparent,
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
            Icons.Default.KeyboardArrowDown,
            contentDescription = stringResource(Res.string.music_settings_close),
            tint = if (focused) MusicPalette.background else Color.White,
            modifier = Modifier.size(22.dp)
        )
    }
}
