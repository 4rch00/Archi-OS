package com.nuvio.app.features.settings

import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.CheckCircle
import com.nuvio.app.isDesktop
import com.nuvio.app.core.i18n.tr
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
    val title: StringResource?,
    val isOn: (PlayerSettingsUiState) -> Boolean,
    val set: (Boolean) -> Unit,
    val words: String = "",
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
    Cache(null, { it.vodCacheEnabled }, PlayerSettingsRepository::setVodCacheEnabled, "Load films further ahead"),
    Upscaling(null, { it.nvidiaRtxSuperResolutionEnabled }, PlayerSettingsRepository::setNvidiaRtxSuperResolutionEnabled, "Sharper picture with an NVIDIA RTX card"),
}

/** How much a device is asked to do. What a set doesn't name stays as it is. */
internal enum class SettingsSet(val title: String, val text: String, val values: Map<BestSetting, Boolean>) {
    Auto(
        "Auto optimization", "Looks at this device and takes the best it can do without stuttering",
        // A computer hangs on the power supply, a phone on its battery.
        reliable + mapOf(BestSetting.Cache to isDesktop),
    ),
    Minimal("Minimal", "Saves data and battery: nothing is loaded ahead", reliable + mapOf(BestSetting.PrepareEpisode to false, BestSetting.Cache to false) + upscaling(false)),
    Balanced("Balanced", "A smooth picture and all the comfort, without straining the device", reliable + mapOf(BestSetting.Cache to false) + upscaling(false)),
    Maximum("Maximum", "Films load further ahead and the picture gets everything the device can do", reliable + mapOf(BestSetting.Cache to true) + upscaling(true));

    fun changes(current: PlayerSettingsUiState): Map<BestSetting, Boolean> =
        values.filter { (setting, on) -> setting.isOn(current) != on }
}

private fun upscaling(on: Boolean): Map<BestSetting, Boolean> = if (isDesktop) mapOf(BestSetting.Upscaling to on) else emptyMap()

private val reliable: Map<BestSetting, Boolean>
    get() = (BestSetting.entries - setOf(BestSetting.PressPlay, BestSetting.Cache, BestSetting.Upscaling)).associateWith { true }

/** Applies a set and can take the last one back exactly, as long as the app is open. */
internal object BestSettings {
    private var before: PlayerSettingsUiState? = null
    private var changed: Set<BestSetting> = emptySet()
    var canUndo by mutableStateOf(false)
        private set

    /** What was chosen last on this device. It stays here and is never shared. */
    private const val MODE = "best_settings_mode"
    var mode by mutableStateOf(com.nuvio.app.features.seerr.SeerrStorage.loadShared(MODE)?.let { name -> SettingsSet.entries.firstOrNull { it.name == name } })
        private set

    private fun choose(set: SettingsSet?) {
        mode = set
        com.nuvio.app.features.seerr.SeerrStorage.saveShared(MODE, set?.name.orEmpty())
    }

    fun apply(set: SettingsSet, current: PlayerSettingsUiState) {
        val changes = set.changes(current)
        choose(set)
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
        choose(null)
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
                    val chosen = BestSettings.mode == set
                    val active = chosen && set.changes(current).isEmpty()
                    SettingsNavigationRow(
                        title = tr(set.title),
                        description = tr(set.text),
                        icon = if (chosen) Icons.Rounded.CheckCircle else if (set == SettingsSet.Auto) Icons.Rounded.AutoAwesome else Icons.Rounded.RadioButtonUnchecked,
                        isTablet = isTablet,
                        trailingContent = if (chosen) {
                            { Text(tr(if (active) "Selected" else "Selected, changed since"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
                        } else null,
                        onClick = { if (!active) if (set.changes(current).isEmpty()) BestSettings.apply(set, current) else asking = set },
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
                title = { Text(tr(set.title)) },
                text = {
                    Column {
                        Text(stringResource(Res.string.best_settings_changes), modifier = Modifier.padding(bottom = 8.dp))
                        set.changes(current).forEach { (setting, on) ->
                            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                                Text(setting.title?.let { stringResource(it) } ?: tr(setting.words), modifier = Modifier.weight(1f))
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
