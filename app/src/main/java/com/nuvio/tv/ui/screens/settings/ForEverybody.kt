package com.nuvio.tv.ui.screens.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.People
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.i18n.tr
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.sync.HomeCatalogSettingsSyncService
import com.nuvio.tv.core.sync.ProfileSettingsSyncService
import com.nuvio.tv.ui.components.NuvioDialog
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.launch

@HiltViewModel
class ForEverybodyViewModel @Inject constructor(
    private val profiles: ProfileManager, private val settings: ProfileSettingsSyncService, private val rows: HomeCatalogSettingsSyncService
) : ViewModel() {
    val all get() = profiles.profiles
    val active get() = profiles.activeProfileId
    var busy by mutableStateOf(false)
        private set
    var result by mutableStateOf<String?>(null)
        private set

    fun start() { result = null }

    fun copy(targets: List<Int>, catalogs: Boolean, choices: Boolean) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            val mine = profiles.activeProfileId.value
            val failed = targets.count { id -> (catalogs && !rows.copyTo(id)) or (choices && settings.copyProfileSetup(mine, id).isFailure) }
            busy = false
            result = if (failed == 0) tr("Done. {0} profiles have it the next time they are opened.", targets.size)
            else tr("{0} of {1} profiles could not be reached. Is this device signed in to the account and online?", failed, targets.size)
        }
    }
}

/** One switch: what is set here counts everywhere, and nobody else writes over it. */
@Composable
internal fun LeaderCard() {
    val leader = com.nuvio.tv.livetv.sync.SetupLeader.decides
    val mine = com.nuvio.tv.livetv.sync.SetupLeader.isMe
    SettingsGroupCard {
        SettingsToggleRow(
            title = tr("Only this device decides"),
            subtitle = when {
                mine -> tr("On. Add-ons, plugins, the order of sources and Live TV go from here to all your devices. Every profile sorts its start page itself.")
                leader != null -> tr("\"{0}\" decides at the moment. What you change here is replaced again. Switch this on to decide here instead.", leader.name)
                else -> tr("Off: every device can change everything, the last change counts. On: only what is set here counts, everywhere.")
            },
            checked = mine,
            onToggle = { com.nuvio.tv.livetv.sync.SetupLeader.choose(!mine) }
        )
    }
}

/** The main profile's setup for everybody else, in one go. Sign-ins and what people watch are never touched. */
@Composable
internal fun ForEverybodyCard(modifier: Modifier = Modifier, viewModel: ForEverybodyViewModel = hiltViewModel()) {
    val all by viewModel.all.collectAsStateWithLifecycle()
    val active by viewModel.active.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    if (active != 1 || all.size < 2 || com.nuvio.tv.livetv.sync.SetupLeader.blocks()) return
    SettingsGroupCard {
        SettingsActionRow(
            title = tr("Use my setup for everybody"), subtitle = tr("Catalogs and settings of the main profile, for every other profile at once."),
            onClick = { viewModel.start(); open = true }, leadingIcon = Icons.Default.People, modifier = modifier
        )
    }
    if (!open) return
    var left by remember { mutableStateOf(emptySet<Int>()) }
    var rows by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(true) }
    val others = all.filter { it.id != active }
    val chosen = others.map { it.id }.filter { it !in left }
    val first = remember { FocusRequester() }
    val done = viewModel.result
    LaunchedEffect(done) { runCatching { first.requestFocus() } }
    NuvioDialog(
        onDismiss = { if (!viewModel.busy) open = false }, title = tr("Use my setup for everybody"),
        subtitle = done ?: tr("What is set here replaces what these profiles have. Sign-ins, favorites and what they watched stay theirs."),
        width = 620.dp, contentSpacing = 8.dp, scrollContent = true
    ) {
        if (done != null) {
            SettingsActionRow(title = tr("Done"), subtitle = null, onClick = { open = false }, modifier = Modifier.focusRequester(first))
            return@NuvioDialog
        }
        SettingsToggleRow(title = tr("Catalogs: which ones, in which order"), subtitle = null, checked = rows, onToggle = { rows = !rows }, modifier = Modifier.focusRequester(first))
        SettingsToggleRow(title = tr("Settings: player, looks, posters, sources"), subtitle = null, checked = settings, onToggle = { settings = !settings })
        others.forEach { p -> SettingsToggleRow(title = p.name, subtitle = null, checked = p.id !in left, onToggle = { left = if (p.id in left) left - p.id else left + p.id }) }
        SettingsActionRow(
            title = tr(if (viewModel.busy) tr("One moment…") else tr("Take it over")), subtitle = null,
            onClick = { if (chosen.isNotEmpty() && (rows || settings)) viewModel.copy(chosen, rows, settings) }
        )
    }
}
