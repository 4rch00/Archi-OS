package com.nuvio.app.features.curio

import com.nuvio.app.core.i18n.tr
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.NuvioScreen
import com.nuvio.app.core.ui.NuvioScreenHeader
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.settings.SettingsGroup
import com.nuvio.app.features.settings.SettingsGroupDivider
import com.nuvio.app.features.settings.SettingsNavigationRow
import com.nuvio.app.features.settings.SettingsSection
import com.nuvio.app.features.settings.SettingsSwitchRow
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.settings_curio_title
import org.jetbrains.compose.resources.stringResource

/** The Curio settings page: the Curio rows on Home, and how trailers play on the Curio page. Ported from TV. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CurioSettingsScreen(
    onBack: () -> Unit,
) {
    val profileId = ProfileRepository.activeProfileId
    val revision by CurioStateRepository.revision.collectAsStateWithLifecycle()
    val stored = remember(profileId, revision) { CurioStateRepository.current(profileId) }
    NuvioScreen(modifier = Modifier.fillMaxSize()) {
        stickyHeader {
            NuvioScreenHeader(
                title = stringResource(Res.string.settings_curio_title),
                onBack = onBack,
            )
        }
        curioSettingsContent(isTablet = false, stored = stored, profileId = profileId)
    }
}

internal fun LazyListScope.curioSettingsContent(
    isTablet: Boolean,
    stored: CurioStoredState,
    profileId: Int,
) {
    val homeKeys = stored.homeRowKeys()
    val setRow: (String, Boolean) -> Unit = { key, shown ->
        val chosen = homeKeys.toMutableSet()
        if (shown) chosen.add(key) else chosen.remove(key)
        CurioStateRepository.save(profileId, stored.copy(homeRows = curioAllRowKeys().filter { it in chosen }))
    }

    item(key = "curio_settings_home_rows") {
        SettingsSection(title = tr("Home rows"), isTablet = isTablet) {
            SettingsGroup(isTablet = isTablet) {
                CurioHomeType.entries.forEachIndexed { index, section ->
                    if (index > 0) SettingsGroupDivider(isTablet = isTablet)
                    if (section.hasMoods) {
                        CurioMoodRowsSetting(
                            section = section,
                            homeKeys = homeKeys,
                            isTablet = isTablet,
                            onSet = setRow,
                        )
                    } else {
                        val key = curioRowHomeKey(section, CurioMood.ForYou)
                        SettingsSwitchRow(
                            title = "${section.homeRowTitle()} row",
                            description = tr("A row of {0} picks on Home", section.homeRowTitle().lowercase()),
                            checked = key in homeKeys,
                            isTablet = isTablet,
                            onCheckedChange = { setRow(key, it) },
                        )
                    }
                }
            }
        }
    }

    item(key = "curio_settings_trailers") {
        SettingsSection(title = tr("Trailers"), isTablet = isTablet) {
            SettingsGroup(isTablet = isTablet) {
                SettingsSwitchRow(
                    title = tr("Trailers on Curio"),
                    description = tr("Play a title's trailer while it's focused on the Curio page"),
                    checked = stored.trailers != false,
                    isTablet = isTablet,
                    onCheckedChange = { CurioStateRepository.save(profileId, stored.copy(trailers = it)) },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = tr("Play trailers muted"),
                    description = tr("Curio's trailers play without sound"),
                    checked = stored.trailersMuted == true,
                    isTablet = isTablet,
                    onCheckedChange = { CurioStateRepository.save(profileId, stored.copy(trailersMuted = it)) },
                )
            }
        }
    }
}

/** Movies or Series: a row to open, then one switch for each mood. */
@Composable
private fun CurioMoodRowsSetting(
    section: CurioHomeType,
    homeKeys: List<String>,
    isTablet: Boolean,
    onSet: (String, Boolean) -> Unit,
) {
    var open by rememberSaveable(section.storageKey) { mutableStateOf(false) }
    val onCount = CurioMood.entries.count { curioRowHomeKey(section, it) in homeKeys }
    SettingsNavigationRow(
        title = section.homeRowTitle(),
        description = if (onCount == 0) tr("No rows on") else "$onCount row${if (onCount == 1) "" else "s"} on",
        isTablet = isTablet,
        onClick = { open = !open },
    )
    if (open) {
        CurioMood.entries.forEach { mood ->
            val key = curioRowHomeKey(section, mood)
            SettingsSwitchRow(
                title = mood.homeRowTitle(),
                description = tr("A {0} row of {1} picks on Home", section.homeRowTitle().lowercase(), mood.homeRowTitle().lowercase()),
                checked = key in homeKeys,
                isTablet = isTablet,
                horizontalPadding = if (isTablet) 36.dp else 32.dp,
                onCheckedChange = { onSet(key, it) },
            )
        }
    }
}
