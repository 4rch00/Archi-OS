package com.nuvio.tv.ui.screens.settings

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

    internal val forThisDevice: SettingsSet = SettingsSet.forThisDevice(
        lowMemory = MemoryBudget.isLowRamTier || context.getSystemService(ActivityManager::class.java)?.isLowRamDevice == true
    )

    var canUndo by mutableStateOf(store.canUndo())
        private set

    internal fun apply(set: SettingsSet) = viewModelScope.launch {
        store.apply(set)
        canUndo = store.canUndo()
    }

    fun undo() = viewModelScope.launch {
        store.undo()
        canUndo = false
    }
}

/** The best settings for this device with one press, and ready-made sets. */
@Composable
internal fun BestSettingsContent(
    initialFocusRequester: FocusRequester? = null,
    viewModel: BestSettingsViewModel = hiltViewModel()
) {
    val current by viewModel.current.collectAsStateWithLifecycle()
    var asking by remember { mutableStateOf<SettingsSet?>(null) }
    val rows = remember(viewModel) { listOf(viewModel.forThisDevice) + (SettingsSet.entries - viewModel.forThisDevice) }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
    ) {
        SettingsDetailHeader(
            title = stringResource(R.string.best_settings_title),
            subtitle = stringResource(R.string.best_settings_text)
        )
        SettingsGroupCard {
            rows.forEachIndexed { index, set ->
                val fits = current?.let { set.changes(it).isEmpty() } == true
                SettingsActionRow(
                    title = stringResource(set.title),
                    subtitle = stringResource(set.text),
                    value = when {
                        fits -> stringResource(R.string.best_settings_active)
                        set == viewModel.forThisDevice -> stringResource(R.string.best_settings_for_device)
                        else -> null
                    },
                    onClick = { if (!fits && current != null) asking = set },
                    modifier = if (index == 0 && initialFocusRequester != null) Modifier.focusRequester(initialFocusRequester) else Modifier
                )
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
        val changes = set.changes(current.orEmpty())
        val focus = remember { FocusRequester() }
        NuvioDialog(
            onDismiss = { asking = null },
            title = stringResource(set.title),
            subtitle = stringResource(R.string.best_settings_changes),
            width = 560.dp,
            scrollContent = true
        ) {
            changes.forEach { (setting, on) ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg)
                ) {
                    Text(
                        text = stringResource(setting.title),
                        style = MaterialTheme.typography.bodyMedium,
                        color = NuvioTheme.colors.TextPrimary,
                        modifier = Modifier.weight(1f)
                    )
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
