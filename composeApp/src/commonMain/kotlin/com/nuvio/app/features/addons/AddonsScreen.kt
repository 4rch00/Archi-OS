package com.nuvio.app.features.addons

import com.nuvio.app.core.i18n.tr
import com.nuvio.app.features.home.suggestedHomeRows
import com.nuvio.app.features.home.homeRowKeys
import com.nuvio.app.features.home.HomeCatalogSettingsRepository
import androidx.compose.foundation.background
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.draw.scale
import com.nuvio.app.features.settings.SettingsGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.build.AppFeaturePolicy
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.NuvioIconActionButton
import com.nuvio.app.core.ui.NuvioInputField
import com.nuvio.app.core.ui.NuvioPrimaryButton
import com.nuvio.app.core.ui.NuvioScreen
import com.nuvio.app.core.ui.NuvioScreenHeader
import com.nuvio.app.core.ui.NuvioSectionLabel
import com.nuvio.app.core.ui.NuvioStatusModal
import com.nuvio.app.core.ui.NuvioSurfaceCard
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
fun AddonsScreen(
    modifier: Modifier = Modifier,
    title: String? = null,
    onBack: (() -> Unit)? = null,
) {
    NuvioScreen(modifier = modifier) {
        stickyHeader {
            NuvioScreenHeader(
                title = title ?: stringResource(Res.string.addon_title),
                onBack = onBack,
            ) {
            }
        }
        item {
            AddonsSettingsPageContent()
        }
    }
}

@Composable
internal fun AddonsSettingsPageContent(
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(Unit) {
        AddonRepository.initialize()
    }

    val uiState by AddonRepository.uiState.collectAsStateWithLifecycle()
    val pendingTrackingConsent by AddonRepository.pendingTrackingConsent.collectAsStateWithLifecycle()
    val uriHandler = LocalUriHandler.current
    val coroutineScope = rememberCoroutineScope()
    var addonUrl by rememberSaveable { mutableStateOf("") }
    var formMessage by rememberSaveable { mutableStateOf<String?>(null) }
    var installModalState by remember { mutableStateOf<AddonInstallModalState?>(null) }
    var newSource by remember { mutableStateOf<AddonManifest?>(null) }
    newSource?.let { manifest -> NewSourceRowsDialog(manifest = manifest, onDone = { newSource = null }) }
    var addonPendingDeletionUrl by rememberSaveable { mutableStateOf<String?>(null) }
    val profiles by com.nuvio.app.features.profiles.ProfileRepository.state.collectAsStateWithLifecycle()
    val shareWith = profilesToShareWith(profiles.activeProfile, profiles.profiles)
    var sharingUrl by remember { mutableStateOf<String?>(null) }
    var sharingAll by remember { mutableStateOf(false) }
    val enterAddonUrlMessage = stringResource(Res.string.addons_error_enter_url)
    val usePersonalMediaCopy = AppFeaturePolicy.personalMediaAddonCopyEnabled

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionHeader(stringResource(Res.string.addons_section_add_addon))
        AddAddonCard(
            addonUrl = addonUrl,
            formMessage = formMessage,
            usePersonalMediaCopy = usePersonalMediaCopy,
            onAddonUrlChange = {
                addonUrl = it
                formMessage = null
            },
            onAddClick = {
                val requestedUrl = addonUrl.trim()
                if (requestedUrl.isBlank()) {
                    formMessage = enterAddonUrlMessage
                    return@AddAddonCard
                }

                formMessage = null
                installModalState = AddonInstallModalState.Checking
                coroutineScope.launch {
                    val result = AddonRepository.addAddon(requestedUrl)
                    installModalState = when (result) {
                        is AddAddonResult.Success -> {
                            addonUrl = ""
                            if (result.manifest.homeRowKeys().size > 1) {
                                HomeCatalogSettingsRepository.setRowsShown(
                                    result.manifest.homeRowKeys().associate { (key, _) ->
                                        key to (key in result.manifest.suggestedHomeRows())
                                    },
                                )
                                newSource = result.manifest
                                null
                            } else {
                                AddonInstallModalState.Success(result.manifest.name)
                            }
                        }

                        is AddAddonResult.TrackingConsentRequired -> {
                            AddonRepository.requestTrackingConsent(result.manifest)
                            null
                        }

                        is AddAddonResult.Error -> {
                            AddonInstallModalState.Error(result.message)
                        }
                    }
                }
            },
        )

        com.nuvio.app.features.streams.SourceOrderRow()
        SectionHeader(stringResource(Res.string.addons_section_installed))
        if (shareWith.isNotEmpty()) {
            SettingsGroup(isTablet = true) {
                com.nuvio.app.features.settings.SettingsNavigationRow(
                    title = tr("Share your add-ons"),
                    description = shareWith.filter { it.usesPrimaryAddons }.joinToString(", ") { it.name }.ifEmpty { tr("Nobody uses your add-ons yet") },
                    icon = Icons.Rounded.Group,
                    isTablet = true,
                    onClick = { sharingAll = true },
                )
            }
        }
        AddonOverlapCard(uiState.addons)
        if (uiState.addons.isEmpty()) {
            EmptyStateCard(usePersonalMediaCopy = usePersonalMediaCopy)
        } else {
            val lastIndex = uiState.addons.lastIndex
            // Such a profile shows the main one's add-ons: the arrows would do nothing.
            val usesMainAddons = com.nuvio.app.features.profiles.ProfileRepository.state.collectAsStateWithLifecycle().value.activeProfile?.let { it.profileIndex != 1 && it.usesPrimaryAddons } == true
            if (usesMainAddons) Text(stringResource(Res.string.profile_primary_addons_required), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            var moved by remember { mutableStateOf<String?>(null) }
            uiState.addons.forEachIndexed { index, addon -> androidx.compose.runtime.key(addon.manifestUrl) {
                val manifest = addon.manifest
                // The one that was moved stays in sight, however far it goes.
                val spot = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
                androidx.compose.runtime.LaunchedEffect(index) {
                    if (moved != addon.manifestUrl) return@LaunchedEffect
                    androidx.compose.runtime.withFrameNanos { }
                    spot.bringIntoView()
                }
                val behaviorHints = manifest?.behaviorHints
                val showConfigureAction = behaviorHints?.configurable == true || behaviorHints?.configurationRequired == true
                val configureUrl = addon.manifestUrl.toConfigureUrl()
                androidx.compose.foundation.layout.Box(Modifier.bringIntoViewRequester(spot)) { InstalledAddonCard(
                    addon = addon,
                    onMoveUpClick = if (index > 0 && !usesMainAddons) {
                        { moved = addon.manifestUrl; AddonRepository.moveAddon(index, index - 1) }
                    } else {
                        null
                    },
                    onMoveDownClick = if (index < lastIndex && !usesMainAddons) {
                        { moved = addon.manifestUrl; AddonRepository.moveAddon(index, index + 1) }
                    } else {
                        null
                    },
                    onRefreshClick = {
                        AddonRepository.refreshAddon(
                            manifestUrl = addon.manifestUrl,
                            forceRefresh = true,
                        )
                    },
                    onEnabledChange = { enabled ->
                        AddonRepository.setAddonEnabled(addon.manifestUrl, enabled)
                    },
                    onConfigureClick = if (showConfigureAction && !configureUrl.isNullOrBlank()) {
                        {
                            runCatching {
                                uriHandler.openUri(configureUrl)
                            }
                        }
                    } else {
                        null
                    },
                    onDeleteClick = { addonPendingDeletionUrl = addon.manifestUrl },
                    onShareClick = if (shareWith.any { it.usesPrimaryAddons }) ({ sharingUrl = addon.manifestUrl }) else null,
                ) }
            } }
        }
    }

    uiState.addons.firstOrNull { it.manifestUrl == sharingUrl }?.let { ShareAddonDialog(it, shareWith) { sharingUrl = null } }
    if (sharingAll) ShareAddonsDialog(shareWith) { sharingAll = false }

    val pendingDeletionUrl = addonPendingDeletionUrl
    val sharedDeletion = uiState.addons.firstOrNull { it.manifestUrl == pendingDeletionUrl }?.takeIf { shareWith.any { it.usesPrimaryAddons } }
    if (sharedDeletion != null) {
        DeleteSharedAddonDialog(sharedDeletion, shareWith) { addonPendingDeletionUrl = null }
    } else if (pendingDeletionUrl != null) {
        NuvioStatusModal(
            title = stringResource(Res.string.addons_delete_confirm_title),
            message = stringResource(Res.string.action_delete_confirm_message),
            isVisible = true,
            destructive = true,
            confirmText = stringResource(Res.string.action_yes),
            dismissText = stringResource(Res.string.action_no),
            onConfirm = {
                AddonRepository.removeAddon(pendingDeletionUrl)
                addonPendingDeletionUrl = null
            },
            onDismiss = { addonPendingDeletionUrl = null },
        )
    }

    val trackingConsentManifest = pendingTrackingConsent
    if (trackingConsentManifest != null) {
        TrackingAddonConsentDialog(
            manifest = trackingConsentManifest,
            onInstall = {
                installModalState = AddonInstallModalState.Checking
                coroutineScope.launch {
                    installModalState = when (val result = AddonRepository.installWithTrackingConsent(trackingConsentManifest)) {
                        is AddAddonResult.Success -> {
                            addonUrl = ""
                            AddonInstallModalState.Success(result.manifest.name)
                        }

                        is AddAddonResult.TrackingConsentRequired -> null

                        is AddAddonResult.Error -> AddonInstallModalState.Error(result.message)
                    }
                }
            },
            onDismiss = AddonRepository::dismissTrackingConsent,
        )
    }

    val modalState = installModalState
    if (modalState != null) {
        val modalTitle = when (modalState) {
            AddonInstallModalState.Checking -> stringResource(Res.string.addons_modal_checking_title)
            is AddonInstallModalState.Success -> stringResource(Res.string.addons_modal_success_title)
            is AddonInstallModalState.Error -> stringResource(Res.string.addons_modal_failure_title)
        }
        val modalMessage = when (modalState) {
            AddonInstallModalState.Checking -> stringResource(Res.string.addons_modal_checking_message)
            is AddonInstallModalState.Success -> stringResource(
                Res.string.addons_modal_success_message,
                modalState.addonName,
            )
            is AddonInstallModalState.Error -> modalState.reason
        }
        val modalConfirmText = when (modalState) {
            AddonInstallModalState.Checking -> stringResource(Res.string.addon_installing)
            is AddonInstallModalState.Success -> stringResource(Res.string.action_done)
            is AddonInstallModalState.Error -> stringResource(Res.string.action_close)
        }
        NuvioStatusModal(
            title = modalTitle,
            message = modalMessage,
            isVisible = true,
            isBusy = modalState.isBusy,
            confirmText = modalConfirmText,
            onConfirm = {
                if (!modalState.isBusy) {
                    installModalState = null
                }
            },
        )
    }
}

@Composable
private fun SectionHeader(text: String) {
    NuvioSectionLabel(text = text)
}

@Composable
private fun AddAddonCard(
    addonUrl: String,
    formMessage: String?,
    usePersonalMediaCopy: Boolean,
    onAddonUrlChange: (String) -> Unit,
    onAddClick: () -> Unit,
) {
    NuvioSurfaceCard {
        NuvioInputField(
            value = addonUrl,
            onValueChange = onAddonUrlChange,
            placeholder = stringResource(
                if (usePersonalMediaCopy) {
                    Res.string.addons_appstore_input_placeholder
                } else {
                    Res.string.addons_input_placeholder
                },
            ),
        )
        Spacer(modifier = Modifier.height(18.dp))
        NuvioPrimaryButton(
            text = stringResource(
                if (usePersonalMediaCopy) {
                    Res.string.addons_appstore_install_button
                } else {
                    Res.string.addons_install_button
                },
            ),
            enabled = addonUrl.isNotBlank(),
            onClick = onAddClick,
        )
        if (usePersonalMediaCopy) {
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = stringResource(Res.string.addons_appstore_add_description),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        formMessage?.let { message ->
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

private sealed interface AddonInstallModalState {
    val isBusy: Boolean

    data object Checking : AddonInstallModalState {
        override val isBusy: Boolean = true
    }

    data class Success(
        val addonName: String,
    ) : AddonInstallModalState {
        override val isBusy: Boolean = false
    }

    data class Error(
        val reason: String,
    ) : AddonInstallModalState {
        override val isBusy: Boolean = false
    }
}

@Composable
private fun EmptyStateCard(
    usePersonalMediaCopy: Boolean,
) {
    NuvioSurfaceCard {
        Text(
            text = stringResource(
                if (usePersonalMediaCopy) {
                    Res.string.addons_appstore_empty_title
                } else {
                    Res.string.addons_empty_title
                },
            ),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(
                if (usePersonalMediaCopy) {
                    Res.string.addons_appstore_empty_subtitle
                } else {
                    Res.string.addons_empty_subtitle
                },
            ),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun InstalledAddonCard(
    addon: ManagedAddon,
    onMoveUpClick: (() -> Unit)?,
    onMoveDownClick: (() -> Unit)?,
    onRefreshClick: () -> Unit,
    onEnabledChange: (Boolean) -> Unit,
    onConfigureClick: (() -> Unit)?,
    onDeleteClick: () -> Unit,
    onShareClick: (() -> Unit)? = null,
) {
    val manifest = addon.manifest
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant

    @Composable
    fun actions() {
        onMoveUpClick?.let { NuvioIconActionButton(Icons.Rounded.ArrowUpward, stringResource(Res.string.addons_move_up), tint = quiet, onClick = it) }
        onMoveDownClick?.let { NuvioIconActionButton(Icons.Rounded.ArrowDownward, stringResource(Res.string.addons_move_down), tint = quiet, onClick = it) }
        onShareClick?.let { NuvioIconActionButton(Icons.Rounded.Group, tr("Who gets it"), tint = quiet, onClick = it) }
        NuvioIconActionButton(Icons.Rounded.Refresh, stringResource(Res.string.addons_refresh), tint = quiet, onClick = onRefreshClick)
        onConfigureClick?.let { NuvioIconActionButton(Icons.Rounded.Settings, stringResource(Res.string.addons_configure), tint = quiet, onClick = it) }
        NuvioIconActionButton(Icons.Rounded.Delete, stringResource(Res.string.addons_delete), tint = MaterialTheme.colorScheme.error, onClick = onDeleteClick)
    }

    // One slim row as on the TV; on a narrow phone the buttons move below it.
    SettingsGroup(isTablet = true) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp)) {
            val wide = maxWidth >= 560.dp
            Column {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    AddonIconBadge(imageUrl = manifest?.logoUrl, icon = Icons.Rounded.Extension, tint = quiet)
                    Column(Modifier.weight(1f)) {
                        Text(addon.displayTitle, style = MaterialTheme.typography.titleSmall, color = if (addon.enabled) MaterialTheme.colorScheme.onSurface else quiet, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            when {
                                addon.isRefreshing -> stringResource(Res.string.addons_loading_manifest_details)
                                addon.errorMessage != null -> addon.errorMessage
                                manifest != null -> listOf(stringResource(Res.string.addons_version_format, manifest.version), manifest.description).filter(String::isNotBlank).joinToString(" · ")
                                else -> stringResource(Res.string.addons_badge_unavailable)
                            },
                            style = MaterialTheme.typography.bodySmall, color = if (addon.errorMessage != null && !addon.isRefreshing) MaterialTheme.colorScheme.error else quiet, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (wide) Row(verticalAlignment = Alignment.CenterVertically) { actions() }
                    Switch(
                        checked = addon.enabled,
                        onCheckedChange = onEnabledChange,
                        modifier = Modifier.scale(0.8f),
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                            checkedTrackColor = MaterialTheme.colorScheme.primary,
                            uncheckedThumbColor = quiet,
                            uncheckedTrackColor = MaterialTheme.colorScheme.outlineVariant,
                        ),
                    )
                }
                if (!wide) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) { actions() }
            }
        }
    }
}

@Composable
private fun AddonIconBadge(
    imageUrl: String?,
    icon: ImageVector,
    tint: Color,
) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        if (!imageUrl.isNullOrBlank()) {
            AsyncImage(
                model = imageUrl,
                contentDescription = null,
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.Crop,
            )
        } else {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

private fun String.toConfigureUrl(): String {
    val base = substringBefore("?").trimEnd('/')
    return if (base.endsWith("/manifest.json")) {
        base.removeSuffix("/manifest.json") + "/configure"
    } else {
        "$base/configure"
    }
}
