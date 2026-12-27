package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.player.PlayerSettingsRepository
import com.nuvio.app.features.player.PlayerSettingsUiState
import com.nuvio.app.features.player.SubtitleLanguageOption
import com.nuvio.app.features.streams.StreamAutoPlayMode
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The settings a ready-made set may change. Add-ons, sources, sign-ins, the library and the
 * watchlist are not among them on purpose: no set can touch those.
 */
internal enum class BestSetting(
    val title: StringResource,
    val isOn: (PlayerSettingsUiState) -> Boolean,
    val set: (Boolean) -> Unit,
) {
    PressPlay(
        Res.string.best_setting_press_play,
        { it.streamAutoPlayMode != StreamAutoPlayMode.MANUAL },
        { PlayerSettingsRepository.setStreamAutoPlayMode(if (it) StreamAutoPlayMode.FIRST_STREAM else StreamAutoPlayMode.MANUAL) },
    ),
    NextSource(
        Res.string.best_setting_next_source,
        { it.streamAutoPlayFallbackOnFailure },
        PlayerSettingsRepository::setStreamAutoPlayFallbackOnFailure,
    ),
    NextEpisode(
        Res.string.best_setting_next_episode,
        { it.streamAutoPlayNextEpisodeEnabled },
        PlayerSettingsRepository::setStreamAutoPlayNextEpisodeEnabled,
    ),
    PrepareEpisode(
        Res.string.best_setting_prepare_episode,
        { it.preloadNextEpisodeSources },
        PlayerSettingsRepository::setPreloadNextEpisodeSources,
    ),
    SkipIntro(Res.string.best_setting_skip_intro, { it.skipIntroEnabled }, PlayerSettingsRepository::setSkipIntroEnabled),
    SubtitlesOff(
        Res.string.best_setting_subtitles_off,
        { it.preferredSubtitleLanguage == SubtitleLanguageOption.NONE },
        { if (it) PlayerSettingsRepository.setPreferredSubtitleLanguage(SubtitleLanguageOption.NONE) },
    ),
    Loading(Res.string.best_setting_loading, { it.showLoadingOverlay }, PlayerSettingsRepository::setShowLoadingOverlay),
}

/** Ready-made sets: what a set doesn't name stays as it is. */
internal enum class SettingsSet(val title: StringResource, val text: StringResource, val values: Map<BestSetting, Boolean>) {
    Balanced(Res.string.best_set_balanced, Res.string.best_set_balanced_text, reliable),
    Simple(Res.string.best_set_simple, Res.string.best_set_simple_text, reliable + (BestSetting.PressPlay to true));

    fun changes(current: PlayerSettingsUiState): Map<BestSetting, Boolean> =
        values.filter { (setting, on) -> setting.isOn(current) != on }
}

private val reliable: Map<BestSetting, Boolean>
    get() = (BestSetting.entries - BestSetting.PressPlay).associateWith { true }

/** Applies a set and can take the last one back exactly, as long as the app is open. */
internal object BestSettings {
    private var before: PlayerSettingsUiState? = null
    private var changed: Set<BestSetting> = emptySet()
    var canUndo by mutableStateOf(false)
        private set

    fun apply(set: SettingsSet, current: PlayerSettingsUiState) {
        val changes = set.changes(current)
        if (changes.isEmpty()) return
        before = current
        changed = changes.keys
        canUndo = true
        changes.forEach { (setting, on) -> setting.set(on) }
    }

    fun undo() {
        val old = before ?: return
        changed.forEach { setting ->
            when (setting) {
                // These have more than on and off: back to the exact choice.
                BestSetting.PressPlay -> PlayerSettingsRepository.setStreamAutoPlayMode(old.streamAutoPlayMode)
                BestSetting.SubtitlesOff -> PlayerSettingsRepository.setPreferredSubtitleLanguage(old.preferredSubtitleLanguage)
                else -> setting.set(setting.isOn(old))
            }
        }
        before = null
        changed = emptySet()
        canUndo = false
    }
}

internal fun LazyListScope.bestSettingsContent(isTablet: Boolean) {
    item {
        val current by remember {
            PlayerSettingsRepository.ensureLoaded()
            PlayerSettingsRepository.uiState
        }.collectAsStateWithLifecycle()
        var asking by remember { mutableStateOf<SettingsSet?>(null) }
        SettingsSection(title = stringResource(Res.string.best_settings_title), isTablet = isTablet) {
            Text(
                text = stringResource(Res.string.best_settings_text),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
            )
            SettingsGroup(isTablet = isTablet) {
                SettingsSet.entries.forEachIndexed { index, set ->
                    if (index > 0) SettingsGroupDivider(isTablet = isTablet)
                    val active = set.changes(current).isEmpty()
                    SettingsNavigationRow(
                        title = stringResource(set.title),
                        description = stringResource(set.text),
                        icon = Icons.Rounded.AutoAwesome,
                        isTablet = isTablet,
                        trailingContent = if (active) {
                            { Text(stringResource(Res.string.best_settings_active), style = MaterialTheme.typography.labelMedium) }
                        } else null,
                        onClick = { if (!active) asking = set },
                    )
                }
                if (BestSettings.canUndo) {
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsNavigationRow(
                        title = stringResource(Res.string.best_settings_undo),
                        description = stringResource(Res.string.best_settings_undo_text),
                        isTablet = isTablet,
                        onClick = BestSettings::undo,
                    )
                }
            }
        }
        asking?.let { set ->
            AlertDialog(
                onDismissRequest = { asking = null },
                title = { Text(stringResource(set.title)) },
                text = {
                    Column {
                        Text(stringResource(Res.string.best_settings_changes), modifier = Modifier.padding(bottom = 8.dp))
                        set.changes(current).forEach { (setting, on) ->
                            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                                Text(stringResource(setting.title), modifier = Modifier.weight(1f))
                                Text(stringResource(if (on) Res.string.best_settings_on else Res.string.best_settings_off))
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { BestSettings.apply(set, current); asking = null }) {
                        Text(stringResource(Res.string.best_settings_apply))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { asking = null }) { Text(stringResource(Res.string.action_cancel)) }
                },
            )
        }
    }
}
