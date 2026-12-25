package com.nuvio.tv.ui.screens.settings

import com.nuvio.tv.ui.theme.NuvioTheme

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.core.player.VlcEngineUiState
import com.nuvio.tv.data.local.InternalPlayerEngine
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.ui.components.P2pConsentDialog

internal object PlaybackSettingsTestTags {
    fun section(section: PlaybackSection): String = "playback_section_${section.name.lowercase()}"
}

@Composable
internal fun PlaybackSettingsSections(
    playerSettings: PlayerSettings,
    p2p: P2pSettingsUi,
    transparentLetterbox: Boolean,
    releaseDecoderOnBackground: Boolean,
    onUpdate: PlaybackSettingsUpdate,
    onOpenDialog: (PlaybackDialog) -> Unit,
    onMemorySettingChanged: () -> Unit,
    onClearTorrentCache: () -> Unit,
    vlcEngineState: VlcEngineUiState = VlcEngineUiState(installed = true),
    initialFocusRequester: FocusRequester? = null,
    initialSection: PlaybackSection? = null
) {
    val sections = visiblePlaybackSections(playerSettings)
    var expandedSections by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val listState = rememberLazyListState()

    LaunchedEffect(initialSection, sections) {
        val target = initialSection ?: return@LaunchedEffect
        if (target !in sections) return@LaunchedEffect
        if (target.name !in expandedSections) {
            expandedSections = expandedSections + target.name
        }
        val index = sections.indexOf(target)
        if (index >= 0) listState.scrollToItem(index)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = NuvioTheme.spacing.xs, bottom = NuvioTheme.spacing.xxl),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
        ) {
            items(items = sections, key = { it.name }) { section ->
                val expanded = section.name in expandedSections
                SettingsCollapsibleSection(
                    title = stringResource(section.title),
                    description = stringResource(section.description),
                    icon = section.icon,
                    expanded = expanded,
                    onToggle = {
                        expandedSections = if (expanded) {
                            expandedSections - section.name
                        } else {
                            expandedSections + section.name
                        }
                    },
                    focusRequester = if (section == sections.first()) initialFocusRequester else null,
                    modifier = Modifier.testTag(PlaybackSettingsTestTags.section(section))
                ) {
                    PlaybackSectionContent(
                        section = section,
                        playerSettings = playerSettings,
                        p2p = p2p,
                        transparentLetterbox = transparentLetterbox,
                        releaseDecoderOnBackground = releaseDecoderOnBackground,
                        onUpdate = onUpdate,
                        onOpenDialog = onOpenDialog,
                        onMemorySettingChanged = onMemorySettingChanged,
                        onClearTorrentCache = onClearTorrentCache,
                        vlcEngineState = vlcEngineState
                    )
                }
            }
        }
        SettingsVerticalScrollIndicators(state = listState)
    }
}

@Composable
private fun PlaybackSectionContent(
    section: PlaybackSection,
    playerSettings: PlayerSettings,
    p2p: P2pSettingsUi,
    transparentLetterbox: Boolean,
    releaseDecoderOnBackground: Boolean,
    onUpdate: PlaybackSettingsUpdate,
    onOpenDialog: (PlaybackDialog) -> Unit,
    onMemorySettingChanged: () -> Unit,
    onClearTorrentCache: () -> Unit,
    vlcEngineState: VlcEngineUiState
) {
    when (section) {
        PlaybackSection.PLAYER -> PlaybackPlayerSection(
            settings = playerSettings,
            releaseDecoderOnBackground = releaseDecoderOnBackground,
            onUpdate = onUpdate,
            onOpenDialog = onOpenDialog,
            vlcEngineState = vlcEngineState
        )
        PlaybackSection.STREAM_SELECTION -> PlaybackStreamSelectionSection(playerSettings, onUpdate, onOpenDialog)
        PlaybackSection.UP_NEXT -> PlaybackUpNextSection(playerSettings, onUpdate, onOpenDialog)
        PlaybackSection.SKIP_SEGMENTS -> PlaybackSkipSegmentsSection(playerSettings, onUpdate)
        PlaybackSection.PLAYER_INTERFACE -> PlaybackPlayerInterfaceSection(playerSettings, onUpdate, onOpenDialog)
        PlaybackSection.SEEK_THUMBNAILS -> PlaybackSeekThumbnailSection()
        PlaybackSection.AUDIO -> PlaybackAudioSection(playerSettings, onUpdate, onOpenDialog)
        PlaybackSection.SUBTITLES -> PlaybackSubtitlesSection(playerSettings, onUpdate, onOpenDialog)
        PlaybackSection.VIDEO -> PlaybackVideoSection(playerSettings, transparentLetterbox, onUpdate, onOpenDialog)
        PlaybackSection.CAPABILITIES -> PlaybackCapabilitySection(playerSettings, onUpdate)
        PlaybackSection.BUFFER_NETWORK -> PlaybackBufferNetworkSection(playerSettings, onUpdate, onMemorySettingChanged)
        PlaybackSection.P2P -> PlaybackP2pSection(p2p, onUpdate, onOpenDialog, onClearTorrentCache)
    }
}

@Composable
internal fun PlaybackSettingsDialogs(
    dialog: PlaybackDialog?,
    settings: PlayerSettings,
    p2p: P2pSettingsUi,
    installedAddonNames: List<String>,
    enabledPluginNames: List<String>,
    onUpdate: PlaybackSettingsUpdate,
    onDismiss: () -> Unit,
    vlcEngineState: VlcEngineUiState = VlcEngineUiState(installed = true),
    onInstallVlcEngine: (Boolean) -> Unit = {},
    onOpenDialog: (PlaybackDialog) -> Unit = {}
) {
    when (dialog) {
        null -> Unit
        PlaybackDialog.PLAYER_PREFERENCE -> PlayerPreferenceDialog(
            currentPreference = settings.playerPreference,
            onPreferenceSelected = { preference ->
                onUpdate { setPlayerPreference(preference) }
                onDismiss()
            },
            onDismiss = onDismiss
        )
        PlaybackDialog.INTERNAL_ENGINE -> InternalPlayerEngineDialog(
            currentEngine = settings.internalPlayerEngine,
            vlcInstalled = vlcEngineState.installed,
            onEngineSelected = { engine ->
                if (engine == InternalPlayerEngine.VLC_PLAYER && !vlcEngineState.installed) {
                    onOpenDialog(PlaybackDialog.VLC_ENGINE)
                } else {
                    onUpdate { setInternalPlayerEngine(engine) }
                    onDismiss()
                }
            },
            onDismiss = onDismiss
        )
        PlaybackDialog.VLC_ENGINE -> VlcEngineDialog(
            state = vlcEngineState,
            onDownload = { onInstallVlcEngine(true) },
            onUseVlc = {
                onUpdate { setInternalPlayerEngine(InternalPlayerEngine.VLC_PLAYER) }
                onDismiss()
            },
            onDismiss = onDismiss
        )
        PlaybackDialog.P2P_CONSENT -> P2pConsentDialog(
            onEnableP2p = {
                onUpdate { setP2pEnabled(true) }
                onDismiss()
            },
            onDismiss = onDismiss
        )
        PlaybackDialog.PLAYER_BUTTONS -> PlayerButtonsDialog(
            settings = settings,
            onUpdate = onUpdate,
            onDismiss = onDismiss
        )
        else -> {
            AutoPlaySettingsDialogs(dialog, settings, installedAddonNames, enabledPluginNames, onUpdate, onDismiss)
            AudioSettingsDialogs(dialog, settings, onUpdate, onDismiss)
            SubtitleSettingsDialogs(dialog, settings, onUpdate, onDismiss)
            VideoSettingsDialogs(dialog, settings, onUpdate, onDismiss)
            P2pSettingsDialogs(dialog, p2p, onUpdate, onDismiss)
        }
    }
}
