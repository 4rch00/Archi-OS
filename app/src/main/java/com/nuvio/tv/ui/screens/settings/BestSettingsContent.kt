package com.nuvio.tv.ui.screens.settings

import androidx.compose.material.icons.filled.CheckCircle
import com.nuvio.tv.core.i18n.tr
import android.app.ActivityManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.theme.NuvioTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class BestSettingsViewModel @Inject constructor(
    @ApplicationContext context: Context,
    private val store: BestSettingsStore
) : ViewModel() {
    internal val current: StateFlow<Map<BestSetting, Boolean>?> =
        store.current.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    internal val forThisDevice: SettingsSet = context.getSystemService(ActivityManager::class.java).let { manager ->
        val memory = ActivityManager.MemoryInfo().also { manager?.getMemoryInfo(it) }
        SettingsSet.forThisDevice(lowMemory = MemoryBudget.isLowRamTier || manager?.isLowRamDevice == true, memoryMb = memory.totalMem / (1024 * 1024))
    }

    internal suspend fun easeOff() {
        store.easeOff()
        canUndo = store.canUndo()
    }

    internal suspend fun fitEveryProfile(): Unit = store.profile.collect {
        store.fitOnce(forThisDevice)
        canUndo = store.canUndo()
        mode = store.mode()
    }

    internal var mode by mutableStateOf(store.mode())
        private set

    var canUndo by mutableStateOf(store.canUndo())
        private set

    internal fun apply(set: SettingsSet) = viewModelScope.launch {
        store.apply(set, forThisDevice)
        mode = store.mode()
        canUndo = store.canUndo()
    }

    internal fun turn(setting: BestSetting, on: Boolean) = viewModelScope.launch { store.turn(setting, on) }

    fun undo() = viewModelScope.launch {
        store.undo()
        canUndo = false
        mode = store.mode()
    }
}

/** On the first start with a profile the app fits itself to the device, nobody has to open the settings for it. */
@Composable
internal fun FitToDevice(viewModel: BestSettingsViewModel = hiltViewModel()) {
    androidx.compose.runtime.LaunchedEffect(Unit) { viewModel.fitEveryProfile() }
    val tired by com.nuvio.tv.core.device.Smoothness.tired.collectAsStateWithLifecycle()
    if (tired) androidx.compose.runtime.LaunchedEffect(Unit) { viewModel.easeOff() }
}

/** The best settings for this device with one press, and ready-made sets. */
@Composable
internal fun BestSettingsContent(
    initialFocusRequester: FocusRequester? = null,
    onPage: (SettingsCategory) -> Unit = {},
    viewModel: BestSettingsViewModel = hiltViewModel()
) {
    val current by viewModel.current.collectAsStateWithLifecycle()
    var asking by remember { mutableStateOf<SettingsSet?>(null) }
    val device = viewModel.forThisDevice

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
    ) {
        SettingsDetailHeader(
            title = stringResource(R.string.best_settings_title),
            subtitle = stringResource(R.string.best_settings_text)
        )
        SettingsGroupCard {
            SettingsSet.entries.forEachIndexed { index, set ->
                val chosen = viewModel.mode == set
                val fits = chosen && current?.let { set.changes(it, device).isEmpty() } == true
                SettingsActionRow(
                    title = tr(set.title),
                    subtitle = if (set == SettingsSet.AUTO) tr(set.text) + " · " + tr(device.title) else tr(set.text),
                    leadingIcon = if (chosen) Icons.Default.CheckCircle else null,
                    value = when {
                        fits -> tr("Selected")
                        chosen -> tr("Selected, changed since")
                        else -> null
                    },
                    onClick = {
                        val now = current
                        if (now != null && !fits) if (set.changes(now, device).isEmpty()) viewModel.apply(set) else asking = set
                    },
                    modifier = if (index == 0 && initialFocusRequester != null) Modifier.focusRequester(initialFocusRequester) else Modifier
                )
            }
        }
        DiscoverCard(onPage)
        LeaderCard()
        ForEverybodyCard()
        // Everything one of the sets can touch, how it stands now and what it does.
        current?.let { now ->
            SettingsGroupCard {
                BestSetting.entries.forEach { setting ->
                    SettingsActionRow(
                        title = stringResource(setting.title), subtitle = tr(setting.effect),
                        value = stringResource(if (now[setting] == true) R.string.best_settings_on else R.string.best_settings_off),
                        onClick = { viewModel.turn(setting, now[setting] != true) }
                    )
                }
            }
        }
        if (viewModel.canUndo) {
            SettingsGroupCard {
                SettingsActionRow(
                    title = stringResource(R.string.best_settings_undo),
                    subtitle = stringResource(R.string.best_settings_undo_text),
                    onClick = { viewModel.undo() },
                    leadingIcon = Icons.Default.RestartAlt
                )
            }
        }
    }

    asking?.let { set ->
        val changes = set.changes(current.orEmpty(), device)
        val focus = remember { FocusRequester() }
        NuvioDialog(
            onDismiss = { asking = null },
            title = tr(set.title),
            subtitle = stringResource(R.string.best_settings_changes),
            width = 560.dp,
            scrollContent = true
        ) {
            changes.forEach { (setting, on) ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg)
                ) {
                    androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                        Text(text = stringResource(setting.title), style = MaterialTheme.typography.bodyMedium, color = NuvioTheme.colors.TextPrimary)
                        Text(text = tr(if (on) setting.effect else tr("Switched off to save power, or because something else does it better.")), style = MaterialTheme.typography.bodySmall, color = NuvioTheme.colors.TextSecondary)
                    }
                    Text(
                        text = stringResource(if (on) R.string.best_settings_on else R.string.best_settings_off),
                        style = MaterialTheme.typography.bodyMedium,
                        color = NuvioTheme.colors.TextSecondary
                    )
                }
            }
            SettingsDialogActionRow {
                SettingsDialogActionButton(text = stringResource(R.string.action_cancel), onClick = { asking = null })
                SettingsDialogActionButton(
                    text = stringResource(R.string.action_apply),
                    onClick = { viewModel.apply(set); asking = null },
                    primary = true,
                    modifier = Modifier.focusRequester(focus)
                )
            }
            androidx.compose.runtime.LaunchedEffect(Unit) { focus.requestFocusAfterFrames() }
        }
    }
}
