package com.nuvio.tv.ui.screens.addon

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.core.i18n.tr
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.sync.AddonSyncService
import com.nuvio.tv.core.sync.ProfileSyncService
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.UserProfile
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.settings.SettingsToggleRow
import com.nuvio.tv.ui.theme.NuvioTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Which profiles get the main profile's add-ons, and which of them each one has switched on. */
@HiltViewModel
class AddonSharingViewModel @Inject constructor(
    private val profileManager: ProfileManager,
    private val profileSyncService: ProfileSyncService,
    private val addonSyncService: AddonSyncService
) : ViewModel() {
    /** The other profiles, for the main one; nobody for all others. */
    val others: StateFlow<List<UserProfile>> = combine(profileManager.activeProfileId, profileManager.profiles) { active, all ->
        if (all.none { it.id == active && it.isPrimary }) emptyList() else all.filter { !it.isPrimary }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    data class Choices(val states: Map<Int, Map<String, Boolean>>? = null, val failed: Boolean = false)

    private val _choices = MutableStateFlow(Choices())
    val choices: StateFlow<Choices> = _choices

    fun load() {
        _choices.value = Choices()
        viewModelScope.launch {
            _choices.value = try {
                Choices(addonSyncService.sharedStates(others.value.filter { it.usesPrimaryAddons }.map { it.id }))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Choices(failed = true)
            }
        }
    }

    fun setShares(profile: UserProfile, shares: Boolean) {
        viewModelScope.launch {
            profileManager.updateProfile(profile.copy(usesPrimaryAddons = shares, usesPrimaryPlugins = shares))
            profileSyncService.pushToRemote()
        }
    }

    /** These profiles keep what they have, as a list of their own; only then the add-on may go. */
    fun keepFor(profiles: List<UserProfile>, onDone: (Boolean) -> Unit) {
        viewModelScope.launch {
            val done = try {
                profiles.forEach {
                    addonSyncService.giveOwnList(it.id)
                    profileManager.updateProfile(it.copy(usesPrimaryAddons = false))
                }
                if (profiles.isNotEmpty()) profileSyncService.pushToRemote()
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            onDone(done)
        }
    }

    fun setEnabled(profile: UserProfile, url: String, enabled: Boolean) {
        fun show(value: Boolean, failed: Boolean) = _choices.update {
            Choices(it.states.orEmpty() + (profile.id to (it.states?.get(profile.id).orEmpty() + (url to value))), failed)
        }
        show(enabled, failed = false)
        viewModelScope.launch {
            try {
                addonSyncService.setSharedEnabled(profile.id, url, enabled)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                show(!enabled, failed = true)
            }
        }
    }
}

@Composable
internal fun ShareAddonsDialog(profiles: List<UserProfile>, onDismiss: () -> Unit, viewModel: AddonSharingViewModel = hiltViewModel()) {
    val first = rememberFirstFocus()
    NuvioDialog(
        onDismiss = onDismiss,
        title = tr("Share your add-ons"),
        subtitle = tr("These profiles use your add-ons. Everyone else has their own."),
        suppressFirstKeyUp = false,
        scrollContent = true
    ) {
        profiles.forEachIndexed { index, profile ->
            SettingsToggleRow(
                title = profile.name, subtitle = null, checked = profile.usesPrimaryAddons,
                onToggle = { viewModel.setShares(profile, !profile.usesPrimaryAddons) },
                modifier = if (index == 0) Modifier.focusRequester(first) else Modifier
            )
        }
    }
}

@Composable
internal fun ShareAddonDialog(
    addon: Addon,
    profiles: List<UserProfile>,
    onOwnChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    viewModel: AddonSharingViewModel = hiltViewModel()
) {
    val choices by viewModel.choices.collectAsStateWithLifecycle()
    val first = rememberFirstFocus()
    LaunchedEffect(addon.baseUrl) { viewModel.load() }
    NuvioDialog(
        onDismiss = onDismiss,
        title = addon.displayName,
        subtitle = if (choices.failed) tr("That needs the internet. Please try again.") else tr("Who has this add-on switched on?"),
        suppressFirstKeyUp = false,
        scrollContent = true
    ) {
        SettingsToggleRow(
            title = tr("Me"), subtitle = null, checked = addon.enabled,
            onToggle = { onOwnChange(!addon.enabled) },
            modifier = Modifier.focusRequester(first)
        )
        profiles.filter { it.usesPrimaryAddons }.forEach { profile ->
            val on = choices.states?.get(profile.id)?.get(addon.baseUrl) ?: addon.enabled
            SettingsToggleRow(
                title = profile.name, subtitle = null, checked = on, enabled = choices.states != null,
                onToggle = { viewModel.setEnabled(profile, addon.baseUrl, !on) }
            )
        }
        profiles.filter { !it.usesPrimaryAddons }.takeIf { it.isNotEmpty() }?.let { own ->
            Text(
                tr("With their own add-ons: {0}", own.joinToString(", ") { it.name }),
                Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall, color = NuvioTheme.colors.TextSecondary
            )
        }
    }
}

@Composable
private fun rememberFirstFocus(): FocusRequester {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    return first
}
