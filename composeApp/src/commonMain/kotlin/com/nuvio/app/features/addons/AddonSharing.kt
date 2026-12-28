package com.nuvio.app.features.addons

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.i18n.tr
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.profiles.NuvioProfile
import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** The other profiles, for the main one; nobody for all others. */
internal fun profilesToShareWith(active: NuvioProfile?, all: List<NuvioProfile>): List<NuvioProfile> =
    if (active?.profileIndex != 1) emptyList() else all.filter { it.profileIndex != 1 }

/** Which profiles get the main profile's add-ons at all. */
@Composable
internal fun ShareAddonsDialog(profiles: List<NuvioProfile>, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    SharingDialog(
        title = tr("Share your add-ons"),
        text = tr("These profiles use your add-ons. Everyone else has their own."),
        onDismiss = onDismiss,
    ) {
        profiles.forEach { profile ->
            SharingRow(profile.name, checked = profile.usesPrimaryAddons, enabled = !busy) { wanted ->
                busy = true
                scope.launch {
                    try {
                        ProfileRepository.setSharesAddons(profile, wanted)
                    } finally { busy = false }
                }
            }
        }
    }
}

/** Who has one of the main profile's add-ons switched on. */
@Composable
internal fun ShareAddonDialog(addon: ManagedAddon, profiles: List<NuvioProfile>, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val sharing = profiles.filter { it.usesPrimaryAddons }
    var states by remember { mutableStateOf<Map<Int, Boolean>?>(null) }
    var failed by remember { mutableStateOf(false) }
    val noConnection = tr("That needs the internet. Please try again.")
    LaunchedEffect(addon.manifestUrl, sharing.map { it.profileIndex }) {
        failed = false
        try {
            states = AddonRepository.sharedWith(addon.manifestUrl, sharing.map { it.profileIndex })
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }
    SharingDialog(title = addon.displayTitle, text = if (failed) noConnection else tr("Who has this add-on switched on?"), onDismiss = onDismiss) {
        SharingRow(tr("Me"), checked = addon.enabled, enabled = true) { AddonRepository.setAddonEnabled(addon.manifestUrl, it) }
        sharing.forEach { profile ->
            SharingRow(profile.name, checked = states?.get(profile.profileIndex) ?: addon.enabled, enabled = states != null) { wanted ->
                states = states.orEmpty() + (profile.profileIndex to wanted)
                scope.launch {
                    try {
                        AddonRepository.setSharedEnabled(profile.profileIndex, addon.manifestUrl, wanted)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        states = states.orEmpty() + (profile.profileIndex to !wanted)
                        NuvioToastController.show(noConnection)
                    }
                }
            }
        }
        profiles.filter { !it.usesPrimaryAddons }.takeIf { it.isNotEmpty() }?.let { own ->
            Text(tr("With their own add-ons: {0}", own.joinToString(", ") { it.name }), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** An add-on leaves the main profile: with it everybody who gets it from there, except who may keep it. */
@Composable
internal fun DeleteSharedAddonDialog(addon: ManagedAddon, profiles: List<NuvioProfile>, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var keep by remember { mutableStateOf(emptySet<Int>()) }
    var busy by remember { mutableStateOf(false) }
    val noConnection = tr("That needs the internet. Please try again.")
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(tr("Delete {0}?", addon.displayTitle)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("It goes for everybody who gets it from you. Who may keep it? They have an add-on list of their own from then on."), color = MaterialTheme.colorScheme.onSurfaceVariant)
                profiles.filter { it.usesPrimaryAddons }.forEach { profile ->
                    SharingRow(profile.name, checked = profile.profileIndex in keep, enabled = !busy) { on ->
                        keep = if (on) keep + profile.profileIndex else keep - profile.profileIndex
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text(tr("Cancel")) } },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    try {
                        keep.forEach { AddonRepository.giveOwnList(it) }
                        AddonRepository.removeAddon(addon.manifestUrl)
                        onDismiss()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        busy = false
                        NuvioToastController.show(noConnection)
                    }
                }
            }) { Text(if (keep.isEmpty()) tr("Delete for everybody") else tr("Delete"), color = MaterialTheme.colorScheme.error) }
        },
    )
}

@Composable
private fun SharingDialog(title: String, text: String, onDismiss: () -> Unit, rows: @Composable () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
            rows()
        }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text(tr("Done")) } },
)

@Composable
private fun SharingRow(name: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
