package com.nuvio.app.features.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.i18n.tr
import com.nuvio.app.core.sync.ProfileSettingsSync
import com.nuvio.app.features.home.HomeCatalogSettingsSyncService
import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.coroutines.launch

/** True where the main profile is in use and there is somebody to hand its setup to. */
@Composable
internal fun hasOthersToSetUp(): Boolean {
    val state by ProfileRepository.state.collectAsStateWithLifecycle()
    return state.activeProfile?.profileIndex == 1 && state.profiles.size > 1 && !com.nuvio.app.core.sync.SetupLeader.blocks()
}

/** The main profile's setup for everybody else, in one go. Sign-ins and what people watch are never touched. */
@Composable
internal fun ForEverybodyDialog(onDismiss: () -> Unit) {
    val state by ProfileRepository.state.collectAsStateWithLifecycle()
    val others = state.profiles.filter { it.profileIndex != state.activeProfile?.profileIndex }
    val auth by com.nuvio.app.core.auth.AuthRepository.state.collectAsStateWithLifecycle()
    val signedIn = (auth as? com.nuvio.app.core.auth.AuthState.Authenticated)?.isAnonymous == false
    var left by remember { mutableStateOf(emptySet<Int>()) }
    // Off at first: everybody sorts the start page himself, so it is never replaced by accident.
    var rows by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val chosen = others.map { it.profileIndex }.filter { it !in left }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(tr("Use my setup for everybody")) },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (!signedIn) { Text(tr("This device is not signed in. Sign in under Settings, Account, then it works."), style = MaterialTheme.typography.bodyMedium); return@Column }
                result?.let { Text(it, style = MaterialTheme.typography.bodyMedium); return@Column }
                Text(tr("What is set here replaces what these profiles have. Sign-ins, favorites and what they watched stay theirs."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp))
                Tick(tr("Catalogs: which ones, in which order"), rows) { rows = it }
                Tick(tr("Settings: player, looks, posters, sources"), settings) { settings = it }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                others.forEach { p -> Tick(p.name, p.profileIndex !in left) { on -> left = if (on) left - p.profileIndex else left + p.profileIndex } }
            }
        },
        confirmButton = {
            if (result != null) TextButton(onClick = onDismiss) { Text(tr("Done")) }
            else TextButton(enabled = signedIn && !busy && chosen.isNotEmpty() && (rows || settings), onClick = {
                busy = true
                scope.launch {
                    var failed = 0
                    chosen.forEach { id ->
                        val one = !rows || HomeCatalogSettingsSyncService.copyTo(id)
                        val two = !settings || ProfileSettingsSync.copyTo(id)
                        if (!one || !two) failed++
                    }
                    busy = false
                    result = if (failed == 0) tr("Done. {0} profiles have it the next time they are opened.", chosen.size)
                    else tr("{0} of {1} profiles could not be reached. Is this device online? Please try again in a moment.", failed, chosen.size)
                }
            }) { Text(tr(if (busy) tr("One moment…") else tr("Take it over"))) }
        },
        dismissButton = { if (result == null) TextButton(enabled = !busy, onClick = onDismiss) { Text(tr("Cancel")) } },
    )
}

@Composable
private fun Tick(text: String, on: Boolean, change: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().clickable { change(!on) }, verticalAlignment = Alignment.CenterVertically) {
    Checkbox(on, change)
    Text(text, style = MaterialTheme.typography.bodyMedium)
}
