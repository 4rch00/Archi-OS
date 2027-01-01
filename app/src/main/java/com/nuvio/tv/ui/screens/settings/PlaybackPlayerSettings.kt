package com.nuvio.tv.ui.screens.settings

import com.nuvio.tv.core.i18n.tr
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nuvio.tv.R
import com.nuvio.tv.data.local.AutoSkipSegmentType
import com.nuvio.tv.data.local.InternalPlayerEngine
import com.nuvio.tv.data.local.PlayerPreference
import com.nuvio.tv.data.local.PlayerControlButton
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.core.player.VlcEngineUiState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlin.math.roundToInt

@Composable
internal fun PlaybackPlayerSection(
    settings: PlayerSettings,
    releaseDecoderOnBackground: Boolean,
    onUpdate: PlaybackSettingsUpdate,
    onOpenDialog: (PlaybackDialog) -> Unit,
    vlcEngineState: VlcEngineUiState = VlcEngineUiState(installed = true)
) {
    val usesExternalPlayer = settings.playerPreference == PlayerPreference.EXTERNAL

    SettingsActionRow(
        title = stringResource(R.string.playback_default_player),
        subtitle = null,
        value = playerPreferenceLabel(settings.playerPreference),
        onClick = { onOpenDialog(PlaybackDialog.PLAYER_PREFERENCE) }
    )
    SettingsActionRow(
        title = stringResource(R.string.playback_internal_player_engine),
        subtitle = null,
        value = internalEngineLabel(settings.internalPlayerEngine),
        enabled = !usesExternalPlayer,
        onClick = { onOpenDialog(PlaybackDialog.INTERNAL_ENGINE) }
    )
    if (!usesExternalPlayer && (!vlcEngineState.installed || !vlcEngineState.error.isNullOrBlank())) {
        val downloading = vlcEngineState.downloading
        val subtitle = when {
            downloading -> {
                val percent = vlcEngineState.progressFraction?.let { (it * 100f).roundToInt() }
                if (percent != null) {
                    stringResource(R.string.playback_vlc_engine_downloading_progress, percent)
                } else {
                    stringResource(R.string.playback_vlc_engine_downloading_value)
                }
            }
            vlcEngineState.awaitingInstall -> stringResource(R.string.playback_vlc_engine_dialog_installing)
            !vlcEngineState.error.isNullOrBlank() -> vlcEngineState.error
            else -> stringResource(R.string.playback_vlc_engine_download_sub)
        }
        val value = when {
            downloading -> stringResource(R.string.playback_vlc_engine_downloading_value)
            vlcEngineState.awaitingInstall -> stringResource(R.string.playback_vlc_engine_installing_value)
            !vlcEngineState.error.isNullOrBlank() -> stringResource(R.string.playback_vlc_engine_retry_value)
            else -> stringResource(R.string.playback_vlc_engine_download_value)
        }
        SettingsActionRow(
            title = stringResource(R.string.playback_vlc_engine_title),
            subtitle = subtitle,
            value = value,
            enabled = !downloading,
            onClick = { onOpenDialog(PlaybackDialog.VLC_ENGINE) }
        )
    }
    // Excludes falling back to the next source: both react to the same failure. Only the switch
    // that is off is locked, so both stay reachable if both ended up on.
    val blockedBySourceFallback = settings.sourceFallbackEnabled && !settings.autoSwitchInternalPlayerOnError
    SettingsToggleRow(
        title = stringResource(R.string.playback_auto_switch_internal_player_on_error),
        subtitle = stringResource(
            if (blockedBySourceFallback) {
                R.string.playback_auto_switch_internal_player_blocked_by_fallback
            } else {
                R.string.playback_auto_switch_internal_player_on_error_sub
            }
        ),
        checked = settings.autoSwitchInternalPlayerOnError,
        onToggle = { onUpdate { setAutoSwitchInternalPlayerOnError(!settings.autoSwitchInternalPlayerOnError) } },
        enabled = !usesExternalPlayer && !blockedBySourceFallback
    )
    if (!usesExternalPlayer) {
        SettingsToggleRow(
            title = stringResource(R.string.playback_release_decoder_on_background),
            subtitle = stringResource(R.string.playback_release_decoder_on_background_sub),
            checked = releaseDecoderOnBackground,
            onToggle = { onUpdate { setReleaseDecoderOnBackground(!releaseDecoderOnBackground) } }
        )
    }

    if (settings.playerPreference != PlayerPreference.INTERNAL) {
        SettingsSectionLabel(text = stringResource(R.string.playback_external_player_label))
        SettingsToggleRow(
            title = stringResource(R.string.playback_external_forward_subtitles),
            subtitle = stringResource(R.string.playback_external_forward_subtitles_sub),
            checked = settings.externalPlayerForwardSubtitles,
            onToggle = { onUpdate { setExternalPlayerForwardSubtitles(!settings.externalPlayerForwardSubtitles) } }
        )
        SettingsToggleRow(
            title = stringResource(R.string.playback_external_send_skip_segments),
            subtitle = stringResource(R.string.playback_external_send_skip_segments_sub),
            checked = settings.externalPlayerSendSkipSegments,
            onToggle = { onUpdate { setExternalPlayerSendSkipSegments(!settings.externalPlayerSendSkipSegments) } }
        )
    }
}

@Composable
internal fun PlaybackSkipSegmentsSection(
    settings: PlayerSettings,
    onUpdate: PlaybackSettingsUpdate
) {
    val internalPlayer = settings.playerPreference != PlayerPreference.EXTERNAL
    val autoSkipEnabled = internalPlayer && settings.skipIntroEnabled

    SettingsToggleRow(
        title = stringResource(R.string.playback_skip_intro),
        subtitle = stringResource(R.string.playback_skip_intro_sub),
        checked = settings.skipIntroEnabled,
        onToggle = { onUpdate { setSkipIntroEnabled(!settings.skipIntroEnabled) } },
        enabled = internalPlayer
    )

    SettingsSectionLabel(
        text = stringResource(R.string.playback_auto_skip_segments),
        description = stringResource(R.string.playback_auto_skip_segments_sub)
    )
    AutoSkipToggle(
        segment = AutoSkipSegmentType.INTRO,
        title = stringResource(R.string.auto_skip_intro),
        subtitle = stringResource(R.string.auto_skip_intro_sub),
        settings = settings,
        enabled = autoSkipEnabled,
        onUpdate = onUpdate
    )
    AutoSkipToggle(
        segment = AutoSkipSegmentType.RECAP,
        title = stringResource(R.string.auto_skip_recap),
        subtitle = stringResource(R.string.auto_skip_recap_sub),
        settings = settings,
        enabled = autoSkipEnabled,
        onUpdate = onUpdate
    )
    AutoSkipToggle(
        segment = AutoSkipSegmentType.OUTRO,
        title = stringResource(R.string.auto_skip_outro),
        subtitle = stringResource(R.string.auto_skip_outro_sub),
        settings = settings,
        enabled = autoSkipEnabled,
        onUpdate = onUpdate
    )
    AutoSkipToggle(
        segment = AutoSkipSegmentType.MOVIE_CREDITS,
        title = stringResource(R.string.auto_skip_movie_credits),
        subtitle = stringResource(R.string.auto_skip_movie_credits_sub),
        settings = settings,
        enabled = autoSkipEnabled,
        onUpdate = onUpdate
    )
}

@Composable
private fun AutoSkipToggle(
    segment: AutoSkipSegmentType,
    title: String,
    subtitle: String,
    settings: PlayerSettings,
    enabled: Boolean,
    onUpdate: PlaybackSettingsUpdate
) {
    val checked = segment in settings.autoSkipSegmentTypes
    SettingsToggleRow(
        title = title,
        subtitle = subtitle,
        checked = checked,
        onToggle = { onUpdate { setAutoSkipSegmentTypeEnabled(segment, !checked) } },
        enabled = enabled
    )
}

@Composable
internal fun PlaybackPlayerInterfaceSection(
    settings: PlayerSettings,
    onUpdate: PlaybackSettingsUpdate,
    onOpenDialog: (PlaybackDialog) -> Unit
) {
    val internalPlayer = settings.playerPreference != PlayerPreference.EXTERNAL

    SettingsToggleRow(
        title = stringResource(R.string.playback_loading_overlay),
        subtitle = stringResource(R.string.playback_loading_overlay_sub),
        checked = settings.loadingOverlayEnabled,
        onToggle = { onUpdate { setLoadingOverlayEnabled(!settings.loadingOverlayEnabled) } },
        enabled = internalPlayer
    )
    SettingsToggleRow(
        title = stringResource(R.string.playback_seek_preview),
        subtitle = stringResource(R.string.playback_seek_preview_sub),
        checked = settings.seekPreviewEnabled,
        onToggle = { onUpdate { setSeekPreviewEnabled(!settings.seekPreviewEnabled) } },
        enabled = internalPlayer,
        expandSubtitleOnFocus = true
    )
    SettingsToggleRow(
        title = stringResource(R.string.playback_show_loading_status),
        subtitle = stringResource(R.string.playback_show_loading_status_sub),
        checked = settings.showPlayerLoadingStatus,
        onToggle = { onUpdate { setShowPlayerLoadingStatus(!settings.showPlayerLoadingStatus) } }
    )
    SettingsToggleRow(
        title = stringResource(R.string.playback_info),
        subtitle = stringResource(R.string.playback_info_sub),
        checked = settings.showPlaybackInfo,
        onToggle = { onUpdate { setShowPlaybackInfo(!settings.showPlaybackInfo) } },
        enabled = internalPlayer
    )
    val visibleButtonCount = PlayerControlButton.entries.count { it !in settings.hiddenPlayerControls }
    SettingsActionRow(
        title = stringResource(R.string.playback_visible_buttons),
        subtitle = stringResource(R.string.playback_visible_buttons_sub),
        value = stringResource(
            R.string.playback_visible_buttons_value,
            visibleButtonCount,
            PlayerControlButton.entries.size
        ),
        onClick = { onOpenDialog(PlaybackDialog.PLAYER_BUTTONS) },
        enabled = internalPlayer
    )
    SettingsToggleRow(
        title = stringResource(R.string.playback_pause_overlay),
        subtitle = stringResource(R.string.playback_pause_overlay_sub),
        checked = settings.pauseOverlayEnabled,
        onToggle = { onUpdate { setPauseOverlayEnabled(!settings.pauseOverlayEnabled) } },
        enabled = internalPlayer
    )
    SettingsToggleRow(
        title = stringResource(R.string.playback_osd_clock),
        subtitle = stringResource(R.string.playback_show_clock_sub),
        checked = settings.osdClockEnabled,
        onToggle = { onUpdate { setOsdClockEnabled(!settings.osdClockEnabled) } },
        enabled = internalPlayer
    )
    SettingsToggleRow(
        title = stringResource(R.string.playback_parental_guide),
        subtitle = stringResource(R.string.playback_parental_guide_sub),
        checked = settings.parentalGuideEnabled,
        onToggle = { onUpdate { setParentalGuideEnabled(!settings.parentalGuideEnabled) } },
        enabled = internalPlayer
    )
    // Chapters work on both engines.
    SettingsToggleRow(
        title = stringResource(R.string.playback_exo_chapters_title),
        subtitle = stringResource(R.string.playback_exo_chapters_sub),
        checked = settings.exoChaptersEnabled,
        onToggle = { onUpdate { setExoChaptersEnabled(!settings.exoChaptersEnabled) } },
        enabled = internalPlayer
    )
    SettingsToggleRow(
        title = stringResource(R.string.playback_chapter_title_title),
        subtitle = stringResource(R.string.playback_chapter_title_sub),
        checked = settings.chapterTitleEnabled,
        onToggle = { onUpdate { setChapterTitleEnabled(!settings.chapterTitleEnabled) } },
        enabled = internalPlayer && settings.exoChaptersEnabled
    )
}

@Composable
private fun playerPreferenceLabel(preference: PlayerPreference): String = when (preference) {
    PlayerPreference.INTERNAL -> stringResource(R.string.playback_player_internal)
    PlayerPreference.EXTERNAL -> stringResource(R.string.playback_player_external)
    PlayerPreference.ASK_EVERY_TIME -> stringResource(R.string.playback_player_ask)
}

@Composable
private fun internalEngineLabel(engine: InternalPlayerEngine): String = when (engine) {
    InternalPlayerEngine.EXOPLAYER -> stringResource(R.string.playback_engine_exoplayer)
    InternalPlayerEngine.MVP_PLAYER -> stringResource(R.string.playback_engine_mvplayer)
    InternalPlayerEngine.VLC_PLAYER -> stringResource(R.string.playback_engine_vlc)
    InternalPlayerEngine.AUTO -> stringResource(R.string.playback_player_auto)
}

@Composable
internal fun PlayerPreferenceDialog(
    currentPreference: PlayerPreference,
    onPreferenceSelected: (PlayerPreference) -> Unit,
    onDismiss: () -> Unit
) {
    val options = listOf(
        SettingsPickerOption(PlayerPreference.INTERNAL, stringResource(R.string.playback_player_internal), stringResource(R.string.playback_player_internal_desc)),
        SettingsPickerOption(PlayerPreference.EXTERNAL, stringResource(R.string.playback_player_external), stringResource(R.string.playback_player_external_desc)),
        SettingsPickerOption(PlayerPreference.ASK_EVERY_TIME, stringResource(R.string.playback_player_ask), stringResource(R.string.playback_player_ask_desc))
    )

    SettingsSingleChoiceDialog(
        title = stringResource(R.string.playback_default_player),
        options = options,
        selectedValue = currentPreference,
        onOptionSelected = onPreferenceSelected,
        onDismiss = onDismiss,
        width = 420.dp,
        maxHeight = 320.dp
    )
}

@Composable
internal fun InternalPlayerEngineDialog(
    currentEngine: InternalPlayerEngine,
    onEngineSelected: (InternalPlayerEngine) -> Unit,
    onDismiss: () -> Unit,
    vlcInstalled: Boolean = true
) {
    val options = listOf(
        SettingsPickerOption(
            InternalPlayerEngine.EXOPLAYER,
            stringResource(R.string.playback_engine_exoplayer),
            stringResource(R.string.playback_engine_exoplayer_desc)
        ),
        SettingsPickerOption(
            InternalPlayerEngine.MVP_PLAYER,
            stringResource(R.string.playback_engine_mvplayer),
            stringResource(R.string.playback_engine_mvplayer_desc)
        ),
        SettingsPickerOption(
            InternalPlayerEngine.VLC_PLAYER,
            stringResource(R.string.playback_engine_vlc),
            stringResource(
                if (vlcInstalled) {
                    R.string.playback_engine_vlc_desc
                } else {
                    R.string.playback_engine_vlc_desc_download
                }
            )
        ),
        SettingsPickerOption(
            InternalPlayerEngine.AUTO,
            stringResource(R.string.playback_player_auto),
            stringResource(R.string.playback_player_auto_desc)
        )
    )

    SettingsSingleChoiceDialog(
        title = stringResource(R.string.playback_internal_player_engine),
        options = options,
        selectedValue = currentEngine,
        onOptionSelected = onEngineSelected,
        onDismiss = onDismiss,
        width = 420.dp,
        maxHeight = 420.dp
    )
}

@Composable
internal fun VlcEngineDialog(
    state: VlcEngineUiState,
    onDownload: () -> Unit,
    onUseVlc: () -> Unit,
    onDismiss: () -> Unit
) {
    val subtitle = when {
        !state.error.isNullOrBlank() -> state.error
        state.installed -> stringResource(R.string.playback_vlc_engine_dialog_installed)
        state.downloading -> {
            val percent = state.progressFraction?.let { (it * 100f).roundToInt() }
            if (percent != null) {
                stringResource(R.string.playback_vlc_engine_downloading_progress, percent)
            } else {
                stringResource(R.string.playback_vlc_engine_dialog_downloading)
            }
        }
        state.awaitingInstall -> stringResource(R.string.playback_vlc_engine_dialog_installing)
        else -> stringResource(R.string.playback_vlc_engine_dialog_subtitle)
    }
    NuvioDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.playback_vlc_engine_title),
        subtitle = subtitle,
        width = 520.dp,
        suppressFirstKeyUp = false
    ) {
        SettingsDialogActionRow {
            SettingsDialogActionButton(
                text = stringResource(R.string.action_cancel),
                onClick = onDismiss
            )
            when {
                state.installed -> SettingsDialogActionButton(
                    text = stringResource(R.string.playback_vlc_engine_use_button),
                    primary = true,
                    onClick = onUseVlc
                )
                state.downloading -> Unit
                else -> SettingsDialogActionButton(
                    text = if (!state.error.isNullOrBlank()) {
                        stringResource(R.string.playback_vlc_engine_retry_value)
                    } else {
                        stringResource(R.string.playback_vlc_engine_download_button)
                    },
                    primary = true,
                    onClick = onDownload
                )
            }
        }
    }
}

@Composable
internal fun PlayerButtonsDialog(
    settings: PlayerSettings,
    onUpdate: PlaybackSettingsUpdate,
    onDismiss: () -> Unit
) {
    val options = PlayerControlButton.entries.map { control ->
        SettingsPickerOption(control, playerControlLabel(control), playerControlDescription(control))
    }
    SettingsMultiChoiceDialog(
        title = stringResource(R.string.playback_buttons_dialog_title),
        subtitle = stringResource(R.string.playback_buttons_dialog_sub),
        options = options,
        selectedValues = PlayerControlButton.entries.filter { it !in settings.hiddenPlayerControls },
        onValuesSelected = { shown ->
            onUpdate {
                setHiddenPlayerControls(PlayerControlButton.entries.filter { it !in shown }.toSet())
            }
            onDismiss()
        },
        onDismiss = onDismiss,
        showSelectAll = true
    )
}

private fun playerControlLabel(control: PlayerControlButton): String = when (control) {
    PlayerControlButton.NEXT_EPISODE -> tr("Next Episode Button")
    PlayerControlButton.REPEAT -> tr("Repeat Button")
    PlayerControlButton.SUBTITLES -> tr("Subtitles Button")
    PlayerControlButton.SPEED -> tr("Speed Button")
    PlayerControlButton.QUALITY -> tr("Quality Button")
    PlayerControlButton.AUDIO -> tr("Audio Button")
    PlayerControlButton.CHAPTERS -> tr("Chapters Button")
    PlayerControlButton.SOURCES -> tr("Sources Button")
    PlayerControlButton.EPISODES -> tr("Episodes Button")
    PlayerControlButton.PARTY -> tr("Watch Party Button")
    PlayerControlButton.DOWNLOAD -> tr("Download Button")
    PlayerControlButton.STREAM_INFO -> tr("Info Button")
    PlayerControlButton.MORE -> tr("More Menu")
}

private fun playerControlDescription(control: PlayerControlButton): String = when (control) {
    PlayerControlButton.NEXT_EPISODE -> tr("The next-episode shortcut in the control row. Auto-play is unaffected.")
    PlayerControlButton.REPEAT -> tr("The repeat shortcut for movies and episodes. It loops the current video until you turn it off.")
    PlayerControlButton.SUBTITLES -> tr("The subtitles shortcut. Subtitles keep working.")
    PlayerControlButton.SPEED -> tr("The speed shortcut. Playback speed is unchanged.")
    PlayerControlButton.QUALITY -> tr("The quality shortcut. The current quality is unchanged.")
    PlayerControlButton.AUDIO -> tr("The audio-track shortcut. The selected track is unchanged.")
    PlayerControlButton.CHAPTERS -> tr("The chapter-list shortcut. Chapter titles on the seek bar remain.")
    PlayerControlButton.SOURCES -> tr("The sources shortcut. Automatic fallback still works.")
    PlayerControlButton.EPISODES -> tr("The episode-list shortcut. Auto-play is unaffected.")
    PlayerControlButton.PARTY -> tr("The Watch Party shortcut. An active party is unchanged.")
    PlayerControlButton.DOWNLOAD -> tr("Save a permitted, non-DRM direct video file to device, USB, or SMB storage.")
    PlayerControlButton.STREAM_INFO -> tr("The stream-info shortcut in the More menu. The remote INFO key still opens it.")
    PlayerControlButton.MORE -> tr("Aspect ratio, stream info, engine switch and reports. Turning this off hides the whole menu.")
}

