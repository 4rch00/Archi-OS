package com.nuvio.app.features.settings

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.runtime.Composable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

internal fun LazyListScope.settingsRootContent(
    isTablet: Boolean,
    onPageClick: (SettingsPage) -> Unit,
    onSwitchProfileClick: (() -> Unit)? = null,
    onWatchPartyClick: (() -> Unit)? = null,
    showNotificationsEntry: Boolean = true,
    category: SettingsCategory? = null,
) {
    SettingsCategory.entries.filter { (category == null || it == category) && it.isAvailable() }.forEach { group ->
        item(key = group.name) {
            SettingsGroup(isTablet = isTablet) {
                when (group) {
                    SettingsCategory.You -> {
                        var discovering by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
                        SettingsNavigationRow(
                            title = com.nuvio.app.core.i18n.tr("Get to know the app"),
                            description = com.nuvio.app.core.i18n.tr("Short explanations, and straight to the right place."),
                            icon = androidx.compose.material.icons.Icons.Rounded.Explore,
                            isTablet = isTablet,
                            onClick = { discovering = true },
                        )
                        if (discovering) DiscoverDialog(onPage = onPageClick) { discovering = false }
                        SettingsGroupDivider(isTablet = isTablet)
                        SettingsPageRow(
                            page = SettingsPage.BestSettings,
                            description = Res.string.best_settings_text,
                            isTablet = isTablet,
                            onPageClick = onPageClick,
                        )
                        SettingsGroupDivider(isTablet = isTablet)
                        SettingsPageRow(
                            page = SettingsPage.Statistics,
                            description = Res.string.stats_text,
                            isTablet = isTablet,
                            onPageClick = onPageClick,
                        )
                        SettingsGroupDivider(isTablet = isTablet)
                        SettingsPageRow(
                            page = SettingsPage.Account,
                            description = Res.string.compose_settings_root_account_description,
                            isTablet = isTablet,
                            onPageClick = onPageClick,
                        )
                        if (onSwitchProfileClick != null) {
                            SettingsGroupDivider(isTablet = isTablet)
                            SettingsNavigationRow(
                                title = stringResource(Res.string.compose_settings_root_switch_profile_title),
                                description = stringResource(Res.string.compose_settings_root_switch_profile_description),
                                icon = Icons.Default.People,
                                isTablet = isTablet,
                                onClick = onSwitchProfileClick,
                            )
                        }
                        SettingsGroupDivider(isTablet = isTablet)
                        LeaderRow()
                        if (hasOthersToSetUp()) {
                            var open by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
                            SettingsGroupDivider(isTablet = isTablet)
                            SettingsNavigationRow(
                                title = com.nuvio.app.core.i18n.tr("Use my setup for everybody"),
                                description = com.nuvio.app.core.i18n.tr("Catalogs and settings of the main profile, for every other profile at once."),
                                icon = Icons.Default.People,
                                isTablet = isTablet,
                                onClick = { open = true },
                            )
                            if (open) ForEverybodyDialog { open = false }
                        }
                        if (onWatchPartyClick != null) {
                            SettingsGroupDivider(isTablet = isTablet)
                            SettingsNavigationRow(
                                title = stringResource(Res.string.party_title),
                                description = stringResource(Res.string.party_settings_description),
                                icon = Icons.Rounded.Groups,
                                isTablet = isTablet,
                                onClick = onWatchPartyClick,
                            )
                        }
                    }
                    SettingsCategory.Look -> {
                        SettingsPageRow(
                            page = SettingsPage.Appearance,
                            description = Res.string.settings_appearance_description,
                            isTablet = isTablet,
                            onPageClick = onPageClick,
                        )
                        SettingsGroupDivider(isTablet = isTablet)
                        SettingsPageRow(
                            page = SettingsPage.Layout,
                            description = Res.string.compose_settings_root_layout_description,
                            isTablet = isTablet,
                            onPageClick = onPageClick,
                        )
                    }
                    SettingsCategory.Watch -> {
                        SettingsPageRow(
                            page = SettingsPage.ContentDiscovery,
                            description = Res.string.compose_settings_root_content_discovery_description,
                            isTablet = isTablet,
                            onPageClick = onPageClick,
                        )
                        SettingsGroupDivider(isTablet = isTablet)
                        SettingsPageRow(
                            page = SettingsPage.Playback,
                            description = Res.string.settings_playback_subtitle,
                            isTablet = isTablet,
                            onPageClick = onPageClick,
                        )
                    }
                    SettingsCategory.Services -> {
                        SettingsPageRow(
                            page = SettingsPage.Integrations,
                            description = Res.string.compose_settings_root_integrations_description,
                            isTablet = isTablet,
                            onPageClick = onPageClick,
                        )
                        SettingsGroupDivider(isTablet = isTablet)
                        SettingsPageRow(
                            page = SettingsPage.TraktAuthentication,
                            description = Res.string.compose_settings_root_tracking_description,
                            isTablet = isTablet,
                            onPageClick = onPageClick,
                        )
                    }
                    SettingsCategory.Sections -> {
                        SectionSettingsRegistry.entries.forEachIndexed { index, entry ->
                            if (index > 0) SettingsGroupDivider(isTablet = isTablet)
                            SettingsNavigationRow(
                                title = entry.title,
                                description = entry.description,
                                icon = entry.icon,
                                isTablet = isTablet,
                                onClick = {
                                    SectionSettingsRegistry.selectedId = entry.id
                                    onPageClick(SettingsPage.Section)
                                },
                            )
                        }
                    }
                    SettingsCategory.System -> {
                        if (showNotificationsEntry) {
                            SettingsPageRow(
                                page = SettingsPage.Notifications,
                                description = Res.string.compose_settings_root_notifications_description,
                                isTablet = isTablet,
                                onPageClick = onPageClick,
                            )
                            SettingsGroupDivider(isTablet = isTablet)
                        }
                        SettingsPageRow(
                            page = SettingsPage.Advanced,
                            description = Res.string.compose_settings_root_advanced_description,
                            isTablet = isTablet,
                            onPageClick = onPageClick,
                        )
                        SettingsGroupDivider(isTablet = isTablet)
                        SettingsPageRow(
                            page = SettingsPage.About,
                            description = Res.string.compose_settings_root_about_description,
                            isTablet = isTablet,
                            onPageClick = onPageClick,
                        )
                    }
                }
            }
        }
    }
    settingsFooterContent(isTablet = isTablet)
}

@Composable
private fun SettingsPageRow(
    page: SettingsPage,
    description: StringResource,
    isTablet: Boolean,
    onPageClick: (SettingsPage) -> Unit,
) {
    SettingsNavigationRow(
        title = stringResource(page.titleRes),
        description = stringResource(description),
        icon = page.icon,
        isTablet = isTablet,
        onClick = { onPageClick(page) },
    )
}
