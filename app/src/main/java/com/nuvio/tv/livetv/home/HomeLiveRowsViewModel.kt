package com.nuvio.tv.livetv.home

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.livetv.data.LiveTvPreferences
import com.nuvio.tv.livetv.data.LiveTvRepository
import com.nuvio.tv.livetv.model.EpgProgram
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.model.LiveTvSettings
import com.nuvio.tv.livetv.model.LiveUserState
import com.nuvio.tv.livetv.parental.ParentalControls
import com.nuvio.tv.livetv.player.LivePlaybackState
import com.nuvio.tv.livetv.player.LiveTvPlaybackController
import com.nuvio.tv.livetv.ui.LiveTvSession
import com.nuvio.tv.livetv.ui.LiveTvViewModel
import com.nuvio.tv.livetv.ui.buildUi
import com.nuvio.tv.livetv.ui.channelInGroup
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** One channel row's bounded, progressively loaded cards. */
@Immutable
data class HomeRowWindow(
    val entries: List<LiveTvViewModel.HomeRowEntry>,
    val hasMore: Boolean,
    val totalChannels: Int
)

private data class RowViewport(val first: Int, val last: Int)

/** Fairness and lookahead constants for Home's Live TV rows. */
internal const val HOME_ROW_PAGE_SIZE = 24
internal const val HOME_ROW_LOOKAHEAD = 8
internal const val HOME_ROW_REQUEST_BUDGET = 512

private class HomeRowsInput(
    val channels: List<LiveChannel>,
    val user: LiveUserState,
    val settings: LiveTvSettings,
    val rows: List<HomeLiveRow>,
    val unlocked: Set<String>
)

/**
 * The channels and what's on them for every Live TV row added to Home (one model for all of
 * them). Row membership is kept independent of guide residency; only each row's visible page
 * (and a small lookahead) is retained as cards and requested from the guide, and the request
 * budget is shared fairly across rows.
 */
@HiltViewModel
class HomeLiveRowsViewModel @Inject constructor(
    private val repository: LiveTvRepository,
    private val prefs: LiveTvPreferences,
    private val playback: LiveTvPlaybackController,
    private val session: LiveTvSession,
    channelStore: com.nuvio.tv.livetv.data.LiveTvChannelStore,
    private val recorder: com.nuvio.tv.livetv.record.LiveTvRecorder,
    private val homeRows: HomeLiveRows,
    private val sportsSettings: com.nuvio.tv.livetv.sports.SportsSettingsStore,
    sportsRepoProvider: javax.inject.Provider<com.nuvio.tv.livetv.sports.SportsRepository>,
    @dagger.hilt.android.qualifiers.ApplicationContext private val appContext: android.content.Context,
    private val posterResolver: com.nuvio.tv.livetv.data.LiveTvPosterResolver
) : ViewModel() {

    /** "Today 7:30 PM", "Tomorrow 1:00 PM", "Sat 3:00 PM". */
    private fun dayAndTime(startMs: Long, now: Long, use24h: Boolean): String {
        val clock = com.nuvio.tv.livetv.ui.formatClock(startMs, use24h)
        val cal = java.util.Calendar.getInstance()
        cal.timeInMillis = now
        val today = cal.get(java.util.Calendar.YEAR) * 1000 + cal.get(java.util.Calendar.DAY_OF_YEAR)
        cal.add(java.util.Calendar.DAY_OF_YEAR, 1)
        val tomorrow = cal.get(java.util.Calendar.YEAR) * 1000 + cal.get(java.util.Calendar.DAY_OF_YEAR)
        cal.timeInMillis = startMs
        val day = cal.get(java.util.Calendar.YEAR) * 1000 + cal.get(java.util.Calendar.DAY_OF_YEAR)
        return when (day) {
            today -> appContext.getString(com.nuvio.tv.R.string.home_rows_upcoming_today, clock)
            tomorrow -> appContext.getString(com.nuvio.tv.R.string.home_rows_upcoming_tomorrow, clock)
            else -> {
                val locale = appContext.resources.configuration.locales[0]
                val weekday = java.text.SimpleDateFormat("EEE", locale).format(java.util.Date(startMs))
                appContext.getString(com.nuvio.tv.R.string.home_rows_upcoming_day, weekday, clock)
            }
        }
    }

    /** Each row's name, by row id. */
    val names: StateFlow<Map<String, String>> = homeRows.names

    private val settings: StateFlow<LiveTvSettings> = prefs.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, LiveTvSettings())
    private val userState: StateFlow<LiveUserState> = prefs.userState
        .stateIn(viewModelScope, SharingStarted.Eagerly, LiveUserState())

    val rows: StateFlow<List<HomeLiveRow>> = homeRows.shownRows
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    init {
        viewModelScope.launch {
            // A Sports row lists games from every league: their saved scores are wanted now.
            rows.first { list -> list.any { it.kind == HomeLiveRow.KIND_SPORTS } }
            if (sportsSettings.showInSidebar.value) sportsRepoProvider.get().wantAllSavedScores()
        }
        viewModelScope.launch {
            // Which games those rows list: channels are looked for without the Sports page open.
            var told = false
            combine(
                rows.map { list -> list.filter { it.kind == HomeLiveRow.KIND_SPORTS }.mapTo(HashSet()) { it.source } }.distinctUntilChanged(),
                sportsSettings.showInSidebar
            ) { sources, on -> if (on) sources else emptySet() }.distinctUntilChanged().collect { sources ->
                if (sources.isEmpty() && !told) return@collect
                told = true
                sportsRepoProvider.get().setHomeRows(sources)
            }
        }
    }

    val playbackState: StateFlow<LivePlaybackState> = playback.state
    val use24h: StateFlow<Boolean> = settings.map { it.use24HourClock }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val _now = MutableStateFlow(System.currentTimeMillis())
    val now: StateFlow<Long> = _now

    private val inputs = combine(
        channelStore.displayChannels, userState, settings,
        rows.map { list -> list.filter { it.kind == HomeLiveRow.KIND_CHANNELS } }.distinctUntilChanged(),
        ParentalControls.unlocked
    ) { c, u, s, r, unlocked -> HomeRowsInput(c, rowUserForLiveRows(u), s, r, unlocked) }
        .distinctUntilChanged { a, b ->
            a.channels === b.channels && a.unlocked == b.unlocked && a.user == b.user &&
                a.rows == b.rows && sameSelectionSettings(a.settings, b.settings)
        }

    /** Each channels row's ordered membership only (no guide listings), by row id. */
    private val rowMembers: StateFlow<Map<String, List<LiveChannel>>> = inputs
        .map { input ->
            if (input.rows.isEmpty() || input.channels.isEmpty()) return@map emptyMap()
            val selectionSettings = input.settings.copy(sequentialNumbers = false)
            val visibility = com.nuvio.tv.livetv.ui.liveTvChannelVisibility(input.channels, input.user, selectionSettings)
            val builtBySource = HashMap<String, List<LiveChannel>>()
            input.rows.associate { row ->
                val members = builtBySource.getOrPut(row.source) {
                    buildUi(
                        input.channels, input.user, selectionSettings, row.source, "", true,
                        exactGroup = true, rowVisibility = visibility, rowOnly = true
                    ).channels
                }
                val sequential = input.settings.sequentialNumbers ||
                    row.source == com.nuvio.tv.livetv.model.ChannelGroup.FAVORITES
                val ordered = if (row.sort == "number" && !sequential) members.sortedBy { it.number } else members
                row.id to ordered
            }
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    private val viewports = MutableStateFlow<Map<String, RowViewport>>(emptyMap())
    private val windowInputs = combine(rowMembers, rows) { members, list -> members to list }

    /** Each channels row's bounded card window (visible page plus a small lookahead). */
    val rowWindows: StateFlow<Map<String, HomeRowWindow>> = combine(
        windowInputs,
        repository.programs,
        repository.confirmedEmptyGuideKeys,
        now,
        settings.map { it.epgOffsetMinutes to it.sequentialNumbers }.distinctUntilChanged()
    ) { input, progs, confirmedEmptyKeys, nowMs, offsetAndSequential ->
        if (input.first.isEmpty()) return@combine emptyMap()
        val offsetMinutes = offsetAndSequential.first
        val sequentialSetting = offsetAndSequential.second
        input.second.associate { row ->
            val members = input.first[row.id].orEmpty()
            if (members.isEmpty()) {
                row.id to HomeRowWindow(emptyList(), false, 0)
            } else {
                row.id to buildHomeRowWindow(
                    row, members, members.size, progs, confirmedEmptyKeys, nowMs, offsetMinutes, sequentialSetting,
                    repository::guideKeyFor
                )
            }
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /** Compatibility view of the bounded card windows, by row id. */
    val channelEntries: StateFlow<Map<String, List<LiveTvViewModel.HomeRowEntry>>> = rowWindows
        .map { windows -> windows.mapValues { (_, window) -> window.entries } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    fun onRowWindow(rowId: String, firstVisible: Int, lastVisible: Int) {
        val viewport = RowViewport(firstVisible, lastVisible)
        viewports.update { map -> if (map[rowId] == viewport) map else map + (rowId to viewport) }
    }

    internal fun requestCards(keys: List<String>) = repository.loadChannelsNow(keys)

    fun onRowFocus(rowId: String, index: Int, key: String) {
        repository.noteGuideFocus(key)
        onRowWindow(rowId, index, index)
    }

    override fun onCleared() {
        repository.noteGuideFocus(null)
        super.onCleared()
    }

    /**
     * Demand keys for Home rows' visible windows, round-robin across rows and bounded by
     * [HOME_ROW_REQUEST_BUDGET]. Kept pure so the fairness/bound rules are testable.
     */
    private val demandKeys: StateFlow<List<String>> = combine(rows, rowWindows, viewports) { rowList, windows, vp ->
        val members = windows.mapValues { (_, window) ->
            object : AbstractList<LiveChannel>() {
                override val size get() = window.entries.size
                override fun get(index: Int) = window.entries[index].channel
            }
        }
        homeRowDemandKeys(rowList, members, vp.mapValues { (_, v) -> v.first to v.last })
    }.flowOn(Dispatchers.Default).distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val sportsClock = kotlinx.coroutines.flow.flow {
        while (true) { emit(System.currentTimeMillis()); delay(60_000) }
    }

    /**
     * Each Sports row's games when none with a channel is on now or about to start: its games
     * on now (channel or not) and the ones coming up in the next week, soonest first. Empty =
     * nothing at all to show (the row is left off Home).
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    internal val sportsFallback: StateFlow<Map<String, List<com.nuvio.tv.livetv.sports.SportsEvent>>> = combine(
        rows.map { list -> list.filter { it.kind == HomeLiveRow.KIND_SPORTS } }.distinctUntilChanged(),
        sportsSettings.showInSidebar,
        sportsClock
    ) { list, sportsOn, nowMs -> Triple(list, sportsOn, nowMs) }
        .distinctUntilChanged()
        .flatMapLatest { (list, sportsOn, _) ->
            if (!sportsOn || list.isEmpty()) {
                flowOf(emptyMap<String, List<com.nuvio.tv.livetv.sports.SportsEvent>>())
            } else {
                val repo = sportsRepoProvider.get()
                combine(repo.events, sportsSettings.settings, sportsClock) { events, ss, now ->
                    list.associate { row -> row.id to homeRowFallbackEvents(events, ss, row, now) }
                }
            }
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    init {
        viewModelScope.launch(Dispatchers.Default) {
            repository.needsHomeGuide.distinctUntilChanged().collectLatest { generation ->
                if (generation == null) return@collectLatest
                _now.value = System.currentTimeMillis()
                val keys = demandKeys.value.ifEmpty {
                    rows.value.asSequence().filter { it.kind == HomeLiveRow.KIND_CHANNELS }
                        .flatMap { row ->
                            homeGuideKeys(rowMembers.value[row.id].orEmpty(), row.hidePlaceholders, row.sort).asSequence()
                        }
                        .distinct().take(HOME_ROW_REQUEST_BUDGET).toList()
                }
                if (keys.isNotEmpty()) repository.loadChannelsNow(keys)
            }
        }
        // Rows with nothing to show are left off Home (no empty gap where they'd be).
        viewModelScope.launch {
            combine(rows, rowWindows, sportsFallback) { list, windows, sports ->
                list.filter { r ->
                    when (r.kind) {
                        HomeLiveRow.KIND_CHANNELS -> windows[r.id]?.entries.isNullOrEmpty()
                        HomeLiveRow.KIND_SPORTS -> sports[r.id].isNullOrEmpty()
                        else -> false
                    }
                }.mapTo(HashSet()) { it.id } as Set<String>
            }.distinctUntilChanged().collect {
                // Releasing listings behind the player is not a Home layout edit.
                if (!com.nuvio.tv.livetv.data.PlaybackMemory.compact.value) homeRows.setEmptyLiveRows(it)
            }
        }
        viewModelScope.launch {
            // Nothing to do until a row is added.
            rows.first { list -> list.any { it.kind == HomeLiveRow.KIND_CHANNELS } }
            repository.ensureLoaded()
            while (true) {
                com.nuvio.tv.livetv.data.BackgroundWork.awaitIdle()
                _now.value = System.currentTimeMillis()
                repository.ensureRange(_now.value - 3 * 3_600_000L, _now.value + 12 * 3_600_000L)
                delay(30_000)
            }
        }
        // Coalesce rapid scrolling/focus changes; only the visible windows and their lookahead
        // are requested, shared fairly across all rows.
        viewModelScope.launch {
            demandKeys.collectLatest { keys ->
                if (keys.isEmpty()) return@collectLatest
                delay(120)
                repository.loadChannelsNow(keys)
            }
        }
    }

    /** Play [channel] from a row: Live TV then opens on [groupId] behind it. */
    fun play(channel: LiveChannel, groupId: String?) {
        if (groupId != null) session.currentGroupId.value = groupId
        // Another channel from a provider that's recording: the recording holds a connection.
        recorder.recordings.value.firstOrNull {
            it.isRecording && it.channelKey != channel.key &&
                repository.channels.value.firstOrNull { c -> c.key == it.channelKey }?.sourceId == channel.sourceId
        }?.let { rec ->
            if (playback.playingChannel?.key != channel.key) {
                com.nuvio.tv.livetv.record.LiveTvNotice.show(
                    "Recording \"${rec.title}\" is using a connection to this provider. If this channel doesn't play, your account may allow only one at a time."
                )
            }
        }
        playback.play(channel)
        val adult = ParentalControls.isAdult(channel.group) || ParentalControls.isAdult(channel.name)
        viewModelScope.launch {
            prefs.recordWatched(channel.key, addToRecent = !adult)
            if (groupId != null && channelInGroup(channel, groupId, prefs.userState.first())) prefs.setLastGroup(groupId)
        }
    }

    /** Home's On Demand rows, as Nuvio catalog rows (by row id). */
    fun setVodRows(rows: Map<String, com.nuvio.tv.domain.model.CatalogRow>) = homeRows.setVodRows(rows)

    fun markFullscreenOpened() {
        session.returningFromFullscreen = true
    }

    private fun sameSelectionSettings(a: LiveTvSettings, b: LiveTvSettings): Boolean =
        a.channelSort == b.channelSort && a.sequentialNumbers == b.sequentialNumbers &&
            a.showFavoritesGroup == b.showFavoritesGroup && a.showRecentGroup == b.showRecentGroup &&
            a.showAllChannelsGroup == b.showAllChannelsGroup && a.groupSort == b.groupSort &&
            a.groupPlaylistHeadings == b.groupPlaylistHeadings && a.parentalPin == b.parentalPin &&
            a.lockAdultContent == b.lockAdultContent
}

/** Builds one row's bounded card window from its membership and loaded listings. */
internal fun buildHomeRowWindow(
    row: HomeLiveRow,
    members: List<LiveChannel>,
    loaded: Int,
    progs: Map<String, List<EpgProgram>>,
    confirmedEmptyKeys: Set<String>,
    nowMs: Long,
    offsetMinutes: Int,
    sequentialSetting: Boolean,
    guideKeyFor: (String) -> String = { it }
): HomeRowWindow {
    val shift = offsetMinutes * 60_000L
    fun moved(p: EpgProgram?) =
        if (p == null || shift == 0L) p else p.copy(startMs = p.startMs + shift, stopMs = p.stopMs + shift)
    val at = nowMs - shift
    val count = loaded.coerceIn(0, members.size)
    val sequential = sequentialSetting ||
        row.source == com.nuvio.tv.livetv.model.ChannelGroup.FAVORITES
    val hide = row.hidePlaceholders && row.source != com.nuvio.tv.livetv.model.ChannelGroup.FAVORITES
    val ending = row.sort == "ending"
    // Only known guide exceptions need positions. Unknown cards stay in source order.
    val skipped = ArrayList<Int>()
    val timed = ArrayList<Pair<Int, Long>>()
    if ((hide || ending) && (progs.isNotEmpty() || confirmedEmptyKeys.isNotEmpty())) {
        for (i in 0 until count) {
            // Read the listing under the same guide key the repository stores it with.
            val key = guideKeyFor(members[i].key)
            val listings = progs[key]
            val current = listings?.firstOrNull { at >= it.startMs && at < it.stopMs }
            if (hide && (if (listings.isNullOrEmpty()) key in confirmedEmptyKeys
                    else current == null || LiveTvRepository.isPlaceholderTitle(current.title))) {
                skipped.add(i)
            } else if (ending && current != null) {
                timed.add(i to current.stopMs)
                skipped.add(i)
            }
        }
    }
    timed.sortBy { it.second }
    val available = count - skipped.size + timed.size
    val limit = if (row.limit == HomeLiveRow.ALL) available else minOf(available, row.limit.coerceAtLeast(1))
    // LazyRow indexes cards directly. Scrolling never retains a growing prefix of models.
    val entries = object : AbstractList<LiveTvViewModel.HomeRowEntry>() {
        override val size = limit
        // Each guide snapshot is distinct. StateFlow must never walk every card to compare snapshots.
        override fun equals(other: Any?) = this === other
        override fun hashCode() = System.identityHashCode(this)
        override fun get(index: Int): LiveTvViewModel.HomeRowEntry {
            if (index !in indices) throw IndexOutOfBoundsException()
            val i = if (index < timed.size) timed[index].first else {
                val rank = index - timed.size
                var low = 0
                var high = skipped.size
                while (low < high) {
                    val mid = (low + high) ushr 1
                    if (skipped[mid] - mid <= rank) low = mid + 1 else high = mid
                }
                rank + low
            }
            val raw = members[i]
            val ch = if (sequential && raw.number != i + 1) raw.copy(number = i + 1) else raw
            val listings = progs[guideKeyFor(ch.key)].orEmpty()
            val cur = listings.firstOrNull { at >= it.startMs && at < it.stopMs }
            val next = listings.firstOrNull { it.startMs >= (cur?.stopMs ?: at) }
            return LiveTvViewModel.HomeRowEntry(ch, moved(cur), moved(next))
        }
    }
    return HomeRowWindow(entries, count < members.size, members.size)
}

/** Round-robin request keys for all channel rows' visible windows within [HOME_ROW_REQUEST_BUDGET]. */
internal fun homeRowDemandKeys(
    rows: List<HomeLiveRow>,
    members: Map<String, List<LiveChannel>>,
    viewports: Map<String, Pair<Int, Int>>,
): List<String> {
    data class RowKeys(val keys: List<String>)
    val perRow = ArrayList<RowKeys>()
    for (row in rows) {
        if (row.kind != HomeLiveRow.KIND_CHANNELS) continue
        val list = members[row.id].orEmpty()
        if (list.isEmpty()) continue
        val capacity = if (row.limit == HomeLiveRow.ALL) list.size else minOf(list.size, row.limit.coerceAtLeast(1))
        if (capacity <= 0) continue
        val (rawFirst, rawLast) = viewports[row.id] ?: (0 to (minOf(capacity, HOME_ROW_PAGE_SIZE) - 1))
        val first = rawFirst.coerceIn(0, capacity - 1)
        val last = rawLast.coerceIn(first, capacity - 1)
        val from = (first - 2).coerceAtLeast(0)
        val to = (last + HOME_ROW_LOOKAHEAD).coerceAtMost(capacity - 1)
        val keys = ArrayList<String>(minOf(to - from + 1, 96))
        var i = from
        while (i <= to && keys.size < 96) {
            keys += list[i].key
            i++
        }
        if (keys.isNotEmpty()) perRow += RowKeys(keys)
    }
    if (perRow.isEmpty()) return emptyList()
    val out = LinkedHashSet<String>(minOf(HOME_ROW_REQUEST_BUDGET, perRow.sumOf { it.keys.size }))
    var index = 0
    while (out.size < HOME_ROW_REQUEST_BUDGET) {
        var added = false
        for (row in perRow) {
            if (out.size >= HOME_ROW_REQUEST_BUDGET) break
            val key = row.keys.getOrNull(index) ?: continue
            out.add(key)
            added = true
        }
        if (!added) break
        index++
    }
    return out.toList()
}

private fun rowUserForLiveRows(u: LiveUserState): LiveUserState = LiveUserState(
    hiddenChannels = u.hiddenChannels,
    hiddenGroups = u.hiddenGroups,
    hiddenPlaylists = u.hiddenPlaylists,
    groupTagFilters = u.groupTagFilters,
    favorites = u.favorites,
    recent = u.recent,
    recentGroups = u.recentGroups,
    channelNames = u.channelNames,
    channelLogos = u.channelLogos,
    channelNumbers = u.channelNumbers,
    groupNames = u.groupNames,
    groupOrder = u.groupOrder,
    customGroups = u.customGroups,
    channelOrder = u.channelOrder,
    channelCopies = u.channelCopies,
    lockedGroups = u.lockedGroups
)
