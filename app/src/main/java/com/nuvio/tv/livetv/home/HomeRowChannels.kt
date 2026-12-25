package com.nuvio.tv.livetv.home

import com.nuvio.tv.livetv.model.ChannelGroup
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.model.LiveTvSettings
import com.nuvio.tv.livetv.model.LiveUserState
import com.nuvio.tv.livetv.parental.ParentalControls
import com.nuvio.tv.livetv.ui.buildUi
import com.nuvio.tv.livetv.ui.filterOrSame
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn

internal fun homeRowGroup(s: LiveTvSettings): String = when (s.homeRowSource) {
    "favorites", "" -> ChannelGroup.FAVORITES
    "recent" -> ChannelGroup.RECENT
    else -> s.homeRowSource
}

private class HomeRowInputs(
    val channels: List<LiveChannel>,
    val user: LiveUserState,
    val settings: LiveTvSettings,
    val unlocked: Set<String>
)

/** One background selection for both cards and prefetch, reusing the guide's exact-group rules. */
internal fun homeRowChannelSelections(
    channels: Flow<List<LiveChannel>>,
    user: Flow<LiveUserState>,
    settings: Flow<LiveTvSettings>,
    scope: CoroutineScope,
    dispatcher: CoroutineDispatcher = Dispatchers.Default
): SharedFlow<Pair<List<LiveChannel>, LiveTvSettings>> =
    combine(channels, user, settings, ParentalControls.unlocked) { c, u, s, unlocked ->
        // buildUi reads this too: a shared selection must not retain a pre-unlock result.
        HomeRowInputs(c, rowUser(u), s, unlocked)
    }.distinctUntilChanged { a, b ->
        a.channels === b.channels && a.unlocked == b.unlocked &&
            a.user == b.user && sameRowSettings(a.settings, b.settings)
    }.map { input ->
        val s = input.settings
        // Add-on channels (Stremio TV catalogs such as the CNCVerse bridge) belong to the Live TV
        // guide, not Nuvio's Home row. Keep them out of Favorites, Recently watched and All here.
        val homeChannels = if (s.homeRowEnabled) input.channels.filterOrSame { it.addon == null } else emptyList()
        val list = if (!s.homeRowEnabled || homeChannels.isEmpty()) emptyList()
            else buildUi(homeChannels, input.user, s, homeRowGroup(s), "", true, exactGroup = true, rowOnly = true).channels
        list to s
    }.flowOn(dispatcher).distinctUntilChanged()
        // Keep one result, rather than a queue of playlist-sized snapshots for a slow collector.
        .buffer(0).shareIn(scope, SharingStarted.WhileSubscribed(5_000), replay = 1)

// Keep in step with buildUi's saved-state reads (including its group preparation).
// Retain only these collections, not older audio/quality/reminder maps from skipped saves.
private fun rowUser(u: LiveUserState): LiveUserState = LiveUserState(
    hiddenChannels = u.hiddenChannels, hiddenGroups = u.hiddenGroups,
    hiddenPlaylists = u.hiddenPlaylists,
    groupTagFilters = u.groupTagFilters,
    favorites = u.favorites, favoriteStubs = u.favoriteStubs, recent = u.recent, lockedGroups = u.lockedGroups,
    customGroups = u.customGroups, channelOrder = u.channelOrder, ownOrderLists = u.ownOrderLists,
    channelCopies = u.channelCopies, groupOrder = u.groupOrder
)

// buildUi / parental reads, plus every setting consumed by homeRow or its prefetcher.
// Presentation-only row settings (title, compact cards, etc.) are observed by Home separately.
private fun sameRowSettings(a: LiveTvSettings, b: LiveTvSettings): Boolean =
    a.homeRowEnabled == b.homeRowEnabled && a.homeRowSource == b.homeRowSource &&
        a.channelSort == b.channelSort && a.sequentialNumbers == b.sequentialNumbers &&
        a.showFavoritesGroup == b.showFavoritesGroup && a.showRecentGroup == b.showRecentGroup &&
        a.showAllChannelsGroup == b.showAllChannelsGroup && a.groupSort == b.groupSort &&
        a.groupPlaylistHeadings == b.groupPlaylistHeadings && a.parentalPin == b.parentalPin &&
        a.lockAdultContent == b.lockAdultContent && a.epgOffsetMinutes == b.epgOffsetMinutes &&
        a.homeRowHidePlaceholders == b.homeRowHidePlaceholders && a.homeRowSort == b.homeRowSort &&
        a.homeRowLimit == b.homeRowLimit

/** Membership and ending order require all pairs. Ordinary carousels can page. */
internal fun homeGuideKeys(channels: List<LiveChannel>, hidePlaceholders: Boolean, sort: String): List<String> =
    (if (hidePlaceholders || sort == "ending") channels else channels.take(200)).map { it.key }

@androidx.compose.runtime.Composable
internal fun HomeGuideWindow(
    state: androidx.compose.foundation.lazy.LazyListState,
    entries: List<com.nuvio.tv.livetv.ui.LiveTvViewModel.HomeRowEntry>,
    now: Long,
    load: (List<String>) -> Unit
) {
    if (entries.size <= 200) return
    // Reading only an eight-card block and margins keeps the effect key small, even
    // when the user's row is the entire playlist. Also refresh at programme boundaries.
    val block = androidx.compose.runtime.remember(state) {
        androidx.compose.runtime.derivedStateOf { state.firstVisibleItemIndex / 8 }
    }
    val from = (block.value * 8 - 8).coerceIn(0, entries.size)
    val keys = entries.subList(from, minOf(from + 32, entries.size)).map { it.channel.key }
    androidx.compose.runtime.LaunchedEffect(keys, now) { load(keys) }
}
