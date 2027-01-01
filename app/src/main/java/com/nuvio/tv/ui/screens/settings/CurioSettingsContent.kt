package com.nuvio.tv.ui.screens.settings

import com.nuvio.tv.core.i18n.tr
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.R
import com.nuvio.tv.core.di.CurioContractEntryPoint
import com.nuvio.tv.core.curio.CurioHomeType
import com.nuvio.tv.core.curio.CurioMood
import com.nuvio.tv.core.curio.CurioStore
import com.nuvio.tv.core.curio.CurioStoreEntryPoint
import com.nuvio.tv.core.curio.curioRowHomeKey
import com.nuvio.tv.ui.screens.curio.CurioHiddenTitlesCard
import com.nuvio.tv.ui.screens.curio.HiddenTitleItem
import com.nuvio.tv.core.curio.homeRowTitle
import com.nuvio.tv.ui.theme.NuvioTheme
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Curio's own settings. Each kind of Home row (Movies, Series, Documentaries, Anime) is a section that
 * starts closed; opening it lists a switch for each mood. Only Movies for you is on until the viewer
 * chooses otherwise.
 */
@Composable
fun CurioSettingsContent(initialFocusRequester: FocusRequester? = null) {
    val context = LocalContext.current
    val store = remember {
        EntryPointAccessors.fromApplication(context.applicationContext, CurioStoreEntryPoint::class.java).curioStore()
    }
    val homeRowKeys by store.homeRowKeys.collectAsStateWithLifecycle()
    val trailersOn by store.trailersOn.collectAsStateWithLifecycle()
    val trailersMuted by store.trailersMuted.collectAsStateWithLifecycle()
    // The newer switches go through the contract, so the engine can store them however it likes.
    val contractEntry = remember {
        EntryPointAccessors.fromApplication(context.applicationContext, CurioContractEntryPoint::class.java)
    }
    val settingsSource = remember { contractEntry.curioSettingsSource() }
    val picksSource = remember { contractEntry.curioPicksSource() }
    val askAfterWatching by settingsSource.askAfterWatching.collectAsStateWithLifecycle(initialValue = true)
    val traktConnected by settingsSource.traktConnected.collectAsStateWithLifecycle(initialValue = false)
    val traktImport by settingsSource.traktImport.collectAsStateWithLifecycle(initialValue = false)
    val traktExport by settingsSource.traktExport.collectAsStateWithLifecycle(initialValue = false)
    val trackersExport by settingsSource.trackersExport.collectAsStateWithLifecycle(initialValue = false)
    val otherTrackers by settingsSource.otherTrackers.collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()
    val first = initialFocusRequester ?: remember { FocusRequester() }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)) {
        SettingsDetailHeader(
            title = "Curio",
            subtitle = tr("Rows Curio puts on Home, ranked by what you watch and rate. Reorder Home Catalogs sets where they sit.")
        )
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
        ) {
            CurioHomeType.entries.forEachIndexed { index, section ->
                item(key = "section-${section.storageKey}") {
                    if (section.hasMoods) {
                        CurioKindSection(
                            store = store,
                            section = section,
                            homeRowKeys = homeRowKeys,
                            scope = scope,
                            focusRequester = if (index == 0) first else null,
                        )
                    } else {
                        CurioSingleRowSection(
                            store = store,
                            section = section,
                            homeRowKeys = homeRowKeys,
                            scope = scope,
                            focusRequester = if (index == 0) first else null,
                        )
                    }
                }
            }
            item(key = "ratings") {
                SettingsGroupCard(title = stringResource(R.string.curio_settings_ratings)) {
                    SettingsToggleRow(
                        stringResource(R.string.curio_settings_ask_title),
                        stringResource(R.string.curio_settings_ask_sub),
                        askAfterWatching,
                        { scope.launch { settingsSource.setAskAfterWatching(!askAfterWatching) } },
                    )
                    // Trakt switches only appear once Trakt is connected, so there is nothing to explain when it is not.
                    if (traktConnected) {
                        SettingsToggleRow(
                            stringResource(R.string.curio_settings_trakt_import_title),
                            stringResource(R.string.curio_settings_trakt_import_sub),
                            traktImport,
                            { scope.launch { settingsSource.setTraktImport(!traktImport) } },
                        )
                        SettingsToggleRow(
                            stringResource(R.string.curio_settings_trakt_export_title),
                            stringResource(R.string.curio_settings_trakt_export_sub),
                            traktExport,
                            { scope.launch { settingsSource.setTraktExport(!traktExport) } },
                        )
                    }
                    // Simkl, AniList and the like: shown only when one of them is connected.
                    if (otherTrackers.isNotEmpty()) {
                        SettingsToggleRow(
                            stringResource(R.string.curio_settings_trackers_export_title),
                            stringResource(R.string.curio_settings_trackers_export_sub, otherTrackers.joinToString(", ")),
                            trackersExport,
                            { scope.launch { settingsSource.setTrackersExport(!trackersExport) } },
                        )
                    }
                }
            }
            item(key = "hidden") {
                CurioHiddenTitlesSection(store = store, picksSource = picksSource, scope = scope)
            }
            item(key = "trailers") {
                SettingsGroupCard(title = tr("Trailers")) {
                    SettingsToggleRow(
                        tr("Trailers on Curio"),
                        "Play a title's trailer while it's focused on the Curio page",
                        trailersOn,
                        { scope.launch { store.setTrailersOn(!trailersOn) } },
                    )
                    SettingsToggleRow(
                        tr("Play trailers muted"),
                        "Curio's trailers play without sound",
                        trailersMuted,
                        { scope.launch { store.setTrailersMuted(!trailersMuted) } },
                    )
                }
            }
        }
    }
}

/**
 * The titles the profile has marked Not for me. One row here shows how many there are and opens a card of their
 * posters, where OK on a poster brings that title back. A hidden title stays out of Curio, Home and Library until
 * it is unhidden, so this is where the viewer keeps track of them.
 */
@Composable
private fun CurioHiddenTitlesSection(
    store: CurioStore,
    picksSource: com.nuvio.tv.core.curio.contract.CurioPicksSource,
    scope: CoroutineScope,
) {
    val state by store.state.collectAsStateWithLifecycle()
    var cardOpen by rememberSaveable { mutableStateOf(false) }
    val hiddenKeys = remember(state.dismissed, state.ratedAt) {
        val times = state.ratedAt.orEmpty()
        state.dismissed.distinct().sortedByDescending { times[it] ?: 0L }
    }
    // Only titles Curio still knows have a name and poster; the rest show as an unknown title.
    val known = remember(hiddenKeys) { picksSource.ratedTitles(hiddenKeys).associateBy { it.key } }
    val items = remember(hiddenKeys, known) {
        hiddenKeys.map { key -> HiddenTitleItem(key, known[key]?.name, known[key]?.poster) }
    }
    SettingsGroupCard(title = stringResource(R.string.curio_settings_hidden_title)) {
        SettingsActionRow(
            title = stringResource(R.string.curio_settings_hidden_row_title),
            subtitle = stringResource(R.string.curio_settings_hidden_row_sub),
            value = if (hiddenKeys.isEmpty()) stringResource(R.string.curio_settings_hidden_none) else hiddenKeys.size.toString(),
            leadingIcon = Icons.Filled.VisibilityOff,
            onClick = { cardOpen = true },
        )
    }
    if (cardOpen) {
        CurioHiddenTitlesCard(
            items = items,
            onUnhide = { item -> scope.launch { picksSource.rate(item.key, com.nuvio.tv.core.curio.contract.CurioRating.Cleared) } },
            onClose = { cardOpen = false },
        )
    }
}

/** A kind of Curio Home row with no moods (Documentaries, Anime): one switch for the row. */
@Composable
private fun CurioSingleRowSection(
    store: CurioStore,
    section: CurioHomeType,
    homeRowKeys: List<String>,
    scope: CoroutineScope,
    focusRequester: FocusRequester?,
) {
    val shown = curioRowHomeKey(section, CurioMood.ForYou) in homeRowKeys
    SettingsGroupCard(title = section.homeRowTitle()) {
        SettingsToggleRow(
            "${section.homeRowTitle()} row",
            "A row of ${section.homeRowTitle().lowercase()} picks on Home",
            shown,
            { scope.launch { store.setHomeRow(section, CurioMood.ForYou, !shown) } },
            modifier = if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier,
        )
    }
}

/** One kind of Curio Home row: a closed section that lists a switch for each mood once opened. */
@Composable
private fun CurioKindSection(
    store: CurioStore,
    section: CurioHomeType,
    homeRowKeys: List<String>,
    scope: CoroutineScope,
    focusRequester: FocusRequester?,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val onCount = CurioMood.entries.count { curioRowHomeKey(section, it) in homeRowKeys }
    SettingsCollapsibleSection(
        title = section.homeRowTitle(),
        description = if (onCount == 0) tr("No rows on") else "$onCount row${if (onCount == 1) "" else "s"} on",
        expanded = open,
        onToggle = { open = !open },
        focusRequester = focusRequester,
    ) {
        CurioMood.entries.forEach { mood ->
            val shown = curioRowHomeKey(section, mood) in homeRowKeys
            SettingsToggleRow(
                mood.homeRowTitle(),
                "A ${section.homeRowTitle().lowercase()} row of ${mood.homeRowTitle().lowercase()} picks on Home",
                shown,
                { scope.launch { store.setHomeRow(section, mood, !shown) } },
            )
        }
    }
}
