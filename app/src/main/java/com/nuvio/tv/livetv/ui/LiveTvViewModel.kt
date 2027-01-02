package com.nuvio.tv.livetv.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.livetv.data.CatchupUrlBuilder
import com.nuvio.tv.livetv.data.LiveTvPreferences
import com.nuvio.tv.livetv.data.LiveTvRepository
import com.nuvio.tv.livetv.data.LiveTvStatus
import com.nuvio.tv.livetv.model.ChannelGroup
import com.nuvio.tv.livetv.model.ChannelSort
import com.nuvio.tv.livetv.model.EpgProgram
import com.nuvio.tv.livetv.record.withRecordingGuideDetails
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.model.LiveTvSettings
import com.nuvio.tv.livetv.model.LiveUserState
import com.nuvio.tv.livetv.model.ZapMode
import com.nuvio.tv.livetv.player.LivePlaybackState
import com.nuvio.tv.livetv.player.LiveTvPlaybackController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/** Matches Nuvio's side-menu setting: classic drawer, modern floating panel, or modern with blur. */
enum class LiveMenuStyle { MODERN, MODERN_BLUR }

/**
 * Counts each time the app is opened (MainActivity created fresh). Android TV usually keeps the
 * app running in the background after Back or Home, so "once per app launch" has to mean once
 * per open, not once per process.
 */
object LiveTvAppOpens {
    @Volatile var count = 0
    /** Live TV chosen in the menu: that counts as opening it, coming back from its settings does not. */
    @Volatile var chosen = 0
}

/** In-memory session shared by the guide, the full-screen player and Live TV settings. */
@Singleton
class LiveTvSession @Inject constructor(repository: LiveTvRepository, prefs: LiveTvPreferences) {
    internal val guideFilters by lazy { GuideFilterSession(repository, prefs) }
    val currentGroupId = MutableStateFlow<String?>(null)
    /**
     * The order Recently Watched shows while you stay in it. A channel played from that list is
     * saved as the most recent straight away, but the list itself doesn't jump under you: it moves
     * to the top once you've been to another group (or left Live TV) and come back.
     */
    val heldRecent = MutableStateFlow<List<String>?>(null)
    /** The [LiveTvAppOpens] that "Start in Full Screen" last ran for. */
    var autoPlayedForOpen: Pair<Int, Int>? = null
    /** Set when full screen opens, so Back to the guide returns to the channel, not the groups. */
    var returningFromFullscreen = false
    /** Overlay mode off: Left in full screen returns to the guide with the groups open. */
    var openGroupsOnReturn = false
    val collapsedPlaylists = MutableStateFlow<Set<String>>(emptySet())
    /** The playlist picked in the playlist column; null = All playlists. */
    val selectedPlaylistId = MutableStateFlow<String?>(null)
    /** The saved folded playlists have been loaded into [collapsedPlaylists]. */
    var collapsedLoaded = false
    /** Sleep timer: when playback stops (null = off). Kept while the app is open. */
    val sleepAtMs = MutableStateFlow<Long?>(null)
    /** The "closed while starting" note has been shown (once per app launch). */
    var crashNoticeShown = false
}

data class LiveTvUiState(
    val groups: List<ChannelGroup> = emptyList(),
    val selectedGroupId: String = ChannelGroup.ALL,
    val channels: List<LiveChannel> = emptyList(),
    val allVisibleChannels: List<LiveChannel> = emptyList(),
    val stations: GuideStations? = null,
    val selectedRows: GuideStationRows? = null,
    val allRows: GuideStationRows? = null,
    val ungroupedChannels: List<LiveChannel> = channels,
    val hasSources: Boolean = true,
    val searchQuery: String = "",
    /** Non-special groups in the order shown, used when the user moves a group. */
    val orderableGroupIds: List<String> = emptyList(),
    val customGroups: List<ChannelGroup> = emptyList(),
    /** Where "back" and fallbacks go: All channels, or the first group when that's hidden. */
    val defaultGroupId: String = ChannelGroup.ALL,
    /** False only until the first list has been made from the saved choices. */
    val listReady: Boolean = true
) {
    fun rowKey(key: String?, rows: GuideStationRows? = selectedRows): String? =
        if (key == null || stations == null) key else rows?.representative?.get(stations.station(key)) ?: key

    internal fun alternatives(key: String): List<LiveChannel> =
        stations?.let { selectedRows?.alternatives?.get(it.station(key)) }.orEmpty()

    /** The group to switch to so [channel] is in the list. */
    fun groupFor(channel: LiveChannel): String =
        if (groups.any { it.id == ChannelGroup.ALL }) ChannelGroup.ALL else channel.groupId
}

/** "Until I stop it" recordings still end after this long, so a forgotten one can't fill the drive. */
private const val UNTIL_STOPPED_MAX_MS = 12 * 60 * 60_000L

@HiltViewModel
class LiveTvViewModel @Inject constructor(
    private val repository: LiveTvRepository,
    private val prefs: LiveTvPreferences,
    val playback: LiveTvPlaybackController,
    private val session: LiveTvSession,
    private val channelStore: com.nuvio.tv.livetv.data.LiveTvChannelStore,
    private val posterResolver: com.nuvio.tv.livetv.data.LiveTvPosterResolver,
    private val matcher247: com.nuvio.tv.livetv.data.LiveTv247Matcher,
    layoutPrefs: com.nuvio.tv.data.local.LayoutPreferenceDataStore,
    driveSync: com.nuvio.tv.livetv.sync.LiveTvDriveSync,
    val recorder: com.nuvio.tv.livetv.record.LiveTvRecorder,
    val scheduler: com.nuvio.tv.livetv.record.LiveTvRecordingScheduler,
    private val guideProbeProvider: javax.inject.Provider<com.nuvio.tv.livetv.sports.SportsProbeHost>,
    private val sportsSettings: com.nuvio.tv.livetv.sports.SportsSettingsStore,
    private val sportsRepositoryProvider: javax.inject.Provider<com.nuvio.tv.livetv.sports.SportsRepository>,
    private val addonRepository: com.nuvio.tv.domain.repository.AddonRepository,
    private val hooks: com.nuvio.tv.livetv.player.LiveTvPlayerHooks,
    private val titleFixes: com.nuvio.tv.livetv.data.TitleMatchFixes
) : ViewModel(), com.nuvio.tv.livetv.player.LiveTvPlayerHooks.Owner {

    /** The first profile's name while this profile can still choose how its favorites start. */
    val favoritesOffer: kotlinx.coroutines.flow.Flow<String?> = prefs.favoritesOffer
    fun answerFavoritesOffer(takeOver: Boolean) = viewModelScope.launch { prefs.answerFavoritesOffer(takeOver) }

    init {
        // Google Drive sync (if connected): pick up a newer setup from another TV.
        driveSync.start()
    }


    /** Nuvio's side-menu appearance (Layout settings), so Live TV panels can match it. */
    val menuStyle: StateFlow<LiveMenuStyle> = layoutPrefs.modernSidebarBlurEnabled.map { blur ->
        when {
            blur && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S -> LiveMenuStyle.MODERN_BLUR
            else -> LiveMenuStyle.MODERN
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, LiveMenuStyle.MODERN)

    /** True once the side-menu look has really been read (until then [menuStyle] is only a placeholder). */
    val menuStyleLoaded: StateFlow<Boolean> = layoutPrefs.modernSidebarBlurEnabled.map { true }.stateIn(viewModelScope, SharingStarted.Eagerly, false)


    /**
     * True once the saved settings have really been read. A separate flag, not a check on [settings]
     * itself: when every Live TV setting is still at its default, the saved settings equal the
     * placeholder, so [settings] never changes and the guide would wait forever (a black page).
     * Set on the same read that fills [settings], so the two always arrive together.
     */
    private val _settingsLoaded = MutableStateFlow(false)
    val settingsLoaded: StateFlow<Boolean> = _settingsLoaded

    /**
     * The saved settings and choices of the profile in use, null until they have been read. The
     * channel list is made from these, never from the defaults [settings] and [userState] start
     * with: on a slow box with a huge playlist, a list made from the defaults showed every hidden
     * group until the real one was ready.
     */
    private val savedSettings: StateFlow<LiveTvSettings?> = onceProfileReady(prefs.settings)
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    private val savedUserState: StateFlow<LiveUserState?> = onceProfileReady(prefs.userState)
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Collected only after the saved profile is known, so the first value is never another profile's. */
    private fun <T> onceProfileReady(source: kotlinx.coroutines.flow.Flow<T>): kotlinx.coroutines.flow.Flow<T> =
        flow {
            prefs.activeProfileReady.first { it }
            emitAll(source)
        }

    val settings: StateFlow<LiveTvSettings> = savedSettings.filterNotNull()
        .onEach { _settingsLoaded.value = true }
        .stateIn(viewModelScope, SharingStarted.Eagerly, LiveTvSettings())

    val userState: StateFlow<LiveUserState> = savedUserState.filterNotNull()
        .stateIn(viewModelScope, SharingStarted.Eagerly, LiveUserState())

    /** Picture shape per channel (see [com.nuvio.tv.livetv.player.PictureShape]). */
    val pictureShapes: StateFlow<Map<String, String>> = prefs.pictureShapes
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    fun pictureShapeOf(channelKey: String?): com.nuvio.tv.livetv.player.PictureShape =
        com.nuvio.tv.livetv.player.PictureShape.of(channelKey?.let { pictureShapes.value[it] })

    fun setPictureShape(channelKey: String, shape: com.nuvio.tv.livetv.player.PictureShape) {
        viewModelScope.launch { prefs.setPictureShape(channelKey, shape) }
    }

    val status: StateFlow<LiveTvStatus> = repository.status
    val playbackState: StateFlow<LivePlaybackState> = playback.state

    private val _now = MutableStateFlow(System.currentTimeMillis())
    val now: StateFlow<Long> = _now

    private val searchQuery = MutableStateFlow("")
    /** The channels a search stays in: those of the group it was started from. Null: all of them. */
    private val searchWithin = MutableStateFlow<Set<String>?>(null)
    /** What was asked for last; the list follows a moment later. */
    val askedSearch: StateFlow<String> get() = searchQuery

    /** Channels the current search found in installed add-ons' catalogs (not imported lists). */
    private val addonSearchChannels = MutableStateFlow<List<LiveChannel>>(emptyList())
    private var addonSearchJob: Job? = null

    /**
     * Guide Time Offset: each channel's listings as last moved, by the original list. Declared
     * before [programs], whose first run can start while the rest is still being set up.
     */
    private val shiftedLists = java.util.IdentityHashMap<List<EpgProgram>, List<EpgProgram>>()
    private var shiftedBy = 0L

    /** Programs with the user's EPG time offset applied. */
    val programs: StateFlow<Map<String, List<EpgProgram>>> = combine(
        repository.programs,
        settings.map { it.epgOffsetMinutes }.distinctUntilChanged()
    ) { map, offset ->
        if (offset == 0) { shiftedLists.clear(); map } else {
            val shift = offset * 60_000L
            if (shift != shiftedBy) { shiftedLists.clear(); shiftedBy = shift }
            // Only channels whose listings changed are moved again: each update of the guide
            // (as the hours pass, scrolling ahead) used to copy every show of every channel, and
            // made every guide row redraw. Keyed by the list itself (same list = same listings).
            val next = java.util.IdentityHashMap<List<EpgProgram>, List<EpgProgram>>(map.size)
            val out = map.mapValues { (_, list) ->
                val moved = next[list] ?: shiftedLists[list] ?: list.map { it.copy(startMs = it.startMs + shift, stopMs = it.stopMs + shift) }
                next[list] = moved
                moved
            }
            shiftedLists.clear()
            shiftedLists.putAll(next)
            out
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    private val eventChannels = repository.channels.map(::GuideEventChannels)
        .flowOn(Dispatchers.Default).shareIn(viewModelScope, SharingStarted.WhileSubscribed(5_000, 0), replay = 1)

    private data class SportsGuideData(
        val known: List<com.nuvio.tv.livetv.sports.SportsEvent>,
        val matches: Map<String, List<com.nuvio.tv.livetv.sports.ChannelMatch>>
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    private val sportsGuideData: kotlinx.coroutines.flow.Flow<SportsGuideData> = sportsSettings.showInSidebar
        .flatMapLatest { on ->
            if (!on) flowOf(SportsGuideData(emptyList(), emptyMap()))
            else {
                val repo = sportsRepositoryProvider.get()
                combine(repo.known, repo.matches) { k, m -> SportsGuideData(k, m) }
            }
        }
        .flowOn(Dispatchers.Default)

    private val channelNameSchedules = combine(
        eventChannels.map { it.slots }.distinctUntilChanged(),
        sportsGuideData,
        prefs.playlists.map { list -> list.associate { it.id to it.lastUpdatedMs } }.distinctUntilChanged(),
        now,
    ) { slots, sports, updated, time ->
        EventGuidePrograms.infer(slots, sports.known, sports.matches, updated, time)
    }.distinctUntilChanged()

    private val guideListings = combine(
        programs,
        channelNameSchedules,
        userState.map { it.epgOverrides.keys }.distinctUntilChanged(),
    ) { listings, inferred, assigned ->
        listings to EventGuidePrograms.merge(listings, inferred, assigned)
    }

    private val hasSources: StateFlow<Boolean> = prefs.playlists.map { it.isNotEmpty() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    /**
     * Channels with the user's renames and renumbering applied. Worked out once for the whole
     * app (guide, full screen and search share it) instead of once per screen.
     */
    val displayChannels: StateFlow<List<LiveChannel>> = channelStore.displayChannels
    private val channelKeyLookup = ChannelKeyLookup<LiveChannel> { it.key }

    internal val activeProfileId get() = prefs.activeProfileIdFlow

    /** Resolve just the returning channel, with the same visibility rules as the pane picker. */
    internal suspend fun awaitMultiviewPlaylistChannel(profileId: Int, channelKey: String): LiveChannel? =
        combine(activeProfileId, prefs.activeProfileReady, displayChannels, prefs.userState, prefs.settings) {
                profile, ready, channels, user, settings ->
            profile to if (ready && profile == profileId) {
                channelKeyLookup.find(channels, channelKey)?.takeIf {
                    liveTvChannelVisibility(listOf(it), user, settings).visible.isNotEmpty()
                }
            } else null
        }.first { (profile, channel) -> profile != profileId || channel != null }.second

    internal fun mayResumeMultiviewPlaylistChannel(profileId: Int, channel: LiveChannel): Boolean =
        prefs.activeProfileReady.value && activeProfileId.value == profileId &&
            channelKeyLookup.find(displayChannels.value, channel.key) == channel &&
            liveTvChannelVisibility(listOf(channel), userState.value, settings.value).visible.isNotEmpty()

    internal val guideFilterSession = session.guideFilters
    internal val guideFilters = guideFilterSession.selection
    internal val guideFilterCoverage = guideFilterSession.coverage

    private val englishGuideSelected = guideFilters.map { it.language == "en" }.distinctUntilChanged()

    @OptIn(ExperimentalCoroutinesApi::class)
    internal val guidePresentation = englishGuideSelected.flatMapLatest { english ->
        if (english) {
            combine(guideListings, eventChannels.map { it.eventNames() }.distinctUntilChanged()) { (listings, inferred), names ->
                englishEventGuide(names, listings, inferred)
            }
        } else {
            guideListings.map { (_, inferred) -> GuidePresentation(programOverrides = inferred) }
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000, 0), GuidePresentation())

    @OptIn(ExperimentalCoroutinesApi::class)
    private val hiddenEventKeys = englishGuideSelected.flatMapLatest { english ->
        if (english) guidePresentation.map { it.hiddenEventKeys }.distinctUntilChanged() else flowOf(emptySet())
    }

    private val guideFilteredChannels = combine(
        displayChannels, repository.channels, guideFilters, guideFilterCoverage, hiddenEventKeys
    ) { shown, original, filter, coverage, hiddenEvents ->
        if (!filter.active) shown else {
            val allowed = original.asSequence().filter { channel ->
                (filter.language != "en" || channel.key !in hiddenEvents) &&
                    filter.matchesLanguage(channel.name, channel.group, channel.guideLanguage) &&
                    coverage.includes(channel.key, filter.listings)
            }.mapTo(HashSet()) { it.key }
            shown.filter { it.key in allowed }
        }
    }.flowOn(Dispatchers.Default)

    private val stationIndex = combine(repository.channels, prefs.playlists.map { list -> list.map { it.id } }.distinctUntilChanged(),
        settings.distinctUntilChanged { a, b -> a.groupDuplicateChannels == b.groupDuplicateChannels &&
            a.backupGroupBy == b.backupGroupBy && a.backupSourceOrder == b.backupSourceOrder &&
            a.backupQualityOrder == b.backupQualityOrder && a.backupGroupOrder == b.backupGroupOrder }
    ) { channels, sources, options ->
        if (options.groupDuplicateChannels) GuideStations.build(channels, options, sources,
            if (channels.size >= 1_000) repository.stationCacheFile() else null) else null
    }.flowOn(com.nuvio.tv.livetv.data.BackgroundWork.channelIndexing)

    private val guidePages = GuideGroupPages().also { pages ->
        viewModelScope.coroutineContext[Job]?.invokeOnCompletion { pages.close() }
    }
    // Reuse the filtered snapshot when only the selected group changes. Any new
    // channel list, preference snapshot, profile or lock state invalidates it.
    private class GuideVisibilitySnapshot(
        val rows: List<LiveChannel>, val user: LiveUserState, val settings: LiveTvSettings,
        val unlocked: Set<String>, val adultOpen: Boolean, val profile: Int,
        val visibility: LiveTvChannelVisibility
    )
    private var lastGuideVisibility: GuideVisibilitySnapshot? = null

    private fun visibilityForGuide(rows: List<LiveChannel>, user: LiveUserState, s: LiveTvSettings): LiveTvChannelVisibility {
        val locks = com.nuvio.tv.livetv.parental.ParentalControls
        val unlocked = locks.unlocked.value
        val adultOpen = locks.adultUnlocked.value
        val profile = prefs.activeProfileId
        val previous = lastGuideVisibility
        if (previous != null && previous.rows === rows && previous.user === user &&
            previous.settings === s && previous.unlocked == unlocked &&
            previous.adultOpen == adultOpen && previous.profile == profile) return previous.visibility
        val result = liveTvChannelVisibility(rows, user, s)
        lastGuideVisibility = if (rows.size >= 50_000 && !locks.enabled(s))
            GuideVisibilitySnapshot(rows, user, s, unlocked, adultOpen, profile, result) else null
        return result
    }

    val uiState: StateFlow<LiveTvUiState> = combine(
        // Only what the lists use: saving the last channel, its picture quality or audio track
        // (on every channel change) used to rebuild every list over every channel, right when a
        // slower box needed its processor to start the new channel.
        combine(guideFilteredChannels, savedUserState.filterNotNull().distinctUntilChanged { a, b -> sameForLists(a, b) },
            savedSettings.filterNotNull(), session.heldRecent) { a, b, c, held ->
            Triple(a, if (held != null) b.copy(recent = held) else b, c)
        },
        session.currentGroupId,
        combine(searchQuery, searchWithin) { q, within -> q to within },
        combine(hasSources, com.nuvio.tv.livetv.parental.ParentalControls.unlocked) { h, _ -> h },
        combine(stationIndex, addonSearchChannels) { stations, addonFound -> stations to addonFound }
    ) { (channels, user, s), groupIdRaw, (query, within), hasSrc, (stations, addonFound) ->
        // Search is wide: every imported playlist's channels (add-on lists included), whatever
        // the guide's language/listings filters currently hide from the guide itself.
        val lineup = if (query.isBlank()) channels else if (within == null) displayChannels.value else displayChannels.value.filter { it.key in within }
        val built = buildUi(
            lineup, user, s, groupIdRaw, query, hasSrc,
            rowVisibility = visibilityForGuide(lineup, user, s),
            stations = stations.takeIf { s.groupDuplicateChannels },
            groupPage = guidePages::members
        )
        if (query.isBlank() || addonFound.isEmpty()) built else {
            // Add-on catalog matches that were never pulled into Live TV (or whose list download
            // missed them): appended to the results with the same visibility rules as imported
            // channels, and never duplicating a copy already showing.
            val extra = liveTvChannelVisibility(addonFound, user, s).visible
                .filter { c -> built.channels.none { it.key == c.key } }
            if (extra.isEmpty()) built
            else built.copy(channels = built.channels + extra, ungroupedChannels = built.ungroupedChannels + extra)
        }
    }.flowOn(com.nuvio.tv.livetv.data.BackgroundWork.channelIndexing).stateIn(viewModelScope, SharingStarted.Eagerly, LiveTvUiState(listReady = false))

    /** Channels by backup name (see [backupName]), worked out once for the whole app; null until then. */
    private val backupIndex: com.nuvio.tv.livetv.player.BackupIndex? get() = hooks.backupIndex

    /** A channel that won't play: another channel by the same name, if there is one. */
    override fun onLiveFailure(channelKey: String, canTry: (LiveChannel) -> Boolean): Boolean = switchToBackup(channelKey, canTry)

    /** A replay that stopped: start it again from where it got to. */
    override fun onCatchupStalled(): Boolean {
        val s = _catchup.value
        val pos = catchupPositionMs()
        return if (s == null || pos == null) false else {
            val absolute = s.program.startMs + pos
            // Caught up with what the provider has (a replay is asked for up to just before the
            // moment it was started): nothing newer to ask for, so carry on live.
            if (s.recordingId == null && System.currentTimeMillis() - absolute < 60_000L) {
                backToLive(s.channel)
                return true
            }
            val at = programs.value[s.channel.key].orEmpty().firstOrNull { absolute >= it.startMs && absolute < it.stopMs } ?: s.program
            playCatchup(s.channel, at, absolute - at.startMs)
        }
    }

    init {
        // Gone to another group: Recently Watched shows its real order next time.
        viewModelScope.launch {
            session.currentGroupId.collect { if (it != ChannelGroup.RECENT) session.heldRecent.value = null }
        }
        // The player's settings, audio memory and catch-up notes are kept by [hooks] for the
        // whole app; this screen only answers backup switches and stalled replays while open.
        hooks.register(this)
        viewModelScope.launch {
            displayChannels.collectLatest { channelKeyLookup.update(it, com.nuvio.tv.livetv.data.BackgroundWork.channelIndexing) }
        }
        repository.ensureLoaded()
        // Coming back to Live TV after hours in the background: anything due is updated now.
        repository.refreshIfStale()
        viewModelScope.launch {
            playback.state.map { it.channelKey }.distinctUntilChanged().collect { key ->
                repository.notePlayingChannel(key)
            }
        }
        viewModelScope.launch {
            while (true) {
                // Nothing to keep up to date while a movie or episode plays in Nuvio's player.
                com.nuvio.tv.livetv.data.BackgroundWork.awaitOnDemandIdle()
                _now.value = System.currentTimeMillis()
                if (guideIsPartial.value && com.nuvio.tv.livetv.data.PlaybackMemory.destination.value !=
                    com.nuvio.tv.livetv.data.PlaybackMemory.Destination.GUIDE) {
                    delay(30_000)
                    continue
                }
                // Keep demand for the playing channel and the focused visible row, never the
                // first 32 channels of a group. The bounded repository selection fills the rest.
                val playing = playback.playingChannel?.key
                val focused = guideFocusKey
                val demand = listOfNotNull(playing, focused).distinct()
                if (com.nuvio.tv.livetv.data.BackgroundWork.liveHold.value || com.nuvio.tv.livetv.data.BackgroundWork.nuvioPlaying.value) {
                    // A long full-screen session still needs the playing channel's now/next,
                    // without restarting all-channel browsing work alongside the video.
                    if (playing != null) repository.loadChannelsNow(listOf(playing))
                    // Quick Channels, Up/Down browsing and the Multiview picker show what's on now
                    // on other channels too, and only now/next is kept for them: once the app has
                    // settled (not while the first channel starts), refill the pairs that ran out.
                    // Only channels whose show has ended are read, a few at a time.
                    if (android.os.SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime() > 60_000L) {
                        if (!guideIsPartial.value && demand.isNotEmpty()) repository.loadChannelsNow(demand)
                        repository.ensureRange(_now.value - 3 * 3_600_000L, _now.value + 12 * 3_600_000L)
                    }
                } else {
                    if (!guideIsPartial.value && demand.isNotEmpty()) repository.loadChannelsNow(demand)
                    repository.ensureRange(_now.value - 3 * 3_600_000L, _now.value + 12 * 3_600_000L)
                }
                delay(30_000)
            }
        }
        viewModelScope.launch {
            // Folded playlists in the group list stay folded between visits.
            if (!session.collapsedLoaded) {
                session.collapsedLoaded = true
                val saved = prefs.collapsedPlaylists()
                if (saved != null) session.collapsedPlaylists.value = session.collapsedPlaylists.value + saved else {
                    // Nobody has folded anything yet: every playlist is one tidy line, only the one in use is open.
                    val now = uiState.first { it.groups.isNotEmpty() }
                    val open = now.groups.firstOrNull { it.id == now.selectedGroupId }?.section
                    val sources = now.groups.mapNotNull { it.section }.toSet()
                    if (sources.size > 1) session.collapsedPlaylists.value = sources - setOfNotNull(open)
                }
            }
        }
        viewModelScope.launch {
            // Restore the remembered group once the user state is known.
            val remembered = prefs.userState.first()
            if (session.currentGroupId.value == null) {
                val s = prefs.currentSettings()
                session.currentGroupId.value = if (s.rememberLastGroup) remembered.lastGroupId else null
            }
        }
    }

    private fun sameForLists(a: LiveUserState, b: LiveUserState): Boolean = sameForLiveTvLists(a, b)

    // ------------------------------------------------------------ actions

    fun selectGroup(id: String) {
        session.currentGroupId.value = id
    }

    // ------------------------------------------------------------ sleep timer, quality

    /** Sleep timer: lives in the playback controller, so it works on every screen. */
    val sleepAtMs: StateFlow<Long?> = playback.sleepAtMs

    fun setSleepTimer(minutes: Int?) = playback.setSleepTimer(minutes)

    /** Remembers the picture quality a channel played at, for the guide's badges. */
    fun recordQuality(channelKey: String, height: Int) {
        val q = when {
            height >= 1800 -> "4K"
            height >= 1000 -> "FHD"
            height >= 700 -> "HD"
            height > 0 -> "SD"
            else -> return
        }
        if (userState.value.channelQuality[channelKey] == q) return
        viewModelScope.launch { prefs.setChannelQuality(channelKey, q) }
    }

    // ------------------------------------------------------------ reminders

    /** Sets or cancels "Remind me" for an upcoming show. */
    fun toggleReminder(channel: LiveChannel, program: EpgProgram) = viewModelScope.launch {
        val exists = userState.value.reminders.any { it.channelKey == channel.key && it.startMs == program.startMs }
        if (exists) prefs.removeReminder(channel.key, program.startMs)
        else prefs.addReminder(com.nuvio.tv.livetv.model.Reminder(channel.key, channel.name, program.title, program.startMs))
    }

    // ------------------------------------------------------------ parental controls

    fun parentalEnabled(): Boolean = com.nuvio.tv.livetv.parental.ParentalControls.enabled(settings.value)

    /** Opens a locked group with the PIN; false if the PIN is wrong. */
    fun unlockGroup(group: ChannelGroup, pin: String): Boolean =
        com.nuvio.tv.livetv.parental.ParentalControls.unlock(group.id, pin, settings.value)

    fun isGroupLockSet(groupId: String) = groupId in userState.value.lockedGroups

    fun setGroupLocked(groupId: String, locked: Boolean) = viewModelScope.launch { prefs.setGroupLocked(groupId, locked) }

    fun isGroupFavorite(groupId: String) = groupId in userState.value.favoriteGroups

    /** Stars a group so it's listed first (or takes the star off). */
    fun setGroupFavorite(groupId: String, favorite: Boolean) = viewModelScope.launch { prefs.setGroupFavorite(groupId, favorite) }

    fun checkPin(pin: String) = com.nuvio.tv.livetv.parental.ParentalControls.checkPin(pin, settings.value)

    /** The group the guide was showing before a search, for Back from the results. */
    private var searchReturnGroup: String? = null

    /** The channels of the group a search was started from, kept so a second search can stay there too. */
    private var searchGroupChannels: Set<String>? = null

    /** The group on screen, or the one a search was started from; null when that is not one group of a list. */
    fun groupToSearch(): ChannelGroup? = uiState.value.let { ui ->
        val id = ui.selectedGroupId.takeIf { it != ChannelGroup.SEARCH } ?: searchReturnGroup
        ui.groups.firstOrNull { it.id == id && !it.special && !it.locked }
    }

    /** [here]: only in the group that is open. */
    fun setSearchQuery(q: String, here: Boolean = false) {
        val previous = session.currentGroupId.value
        if (previous != null && previous != ChannelGroup.SEARCH) searchReturnGroup = previous
        if (uiState.value.selectedGroupId != ChannelGroup.SEARCH) searchGroupChannels = uiState.value.ungroupedChannels.mapTo(HashSet()) { it.key }
        searchWithin.value = searchGroupChannels.takeIf { here }
        searchQuery.value = q
        session.currentGroupId.value = ChannelGroup.SEARCH
        startAddonSearch(if (here) "" else q)
    }

    /** Back from search results: the group you were in before searching (or the first group). */
    fun leaveSearch() {
        addonSearchJob?.cancel()
        addonSearchJob = null
        addonSearchChannels.value = emptyList()
        searchQuery.value = ""
        searchWithin.value = null
        searchGroupChannels = null
        val back = searchReturnGroup?.takeIf { id -> uiState.value.groups.any { it.id == id } }
        session.currentGroupId.value = back ?: uiState.value.defaultGroupId
        searchReturnGroup = null
    }

    /**
     * Wide search, wide*er*: also ask the installed add-ons' channel catalogs directly, so a
     * channel that exists there (Home/Nuvio search show it) but was never pulled into Live TV —
     * or was missed by its list download — still shows in Live TV search and plays from there.
     * Already-imported copies are excluded by their add-on channel identity.
     */
    private fun startAddonSearch(q: String) {
        addonSearchJob?.cancel()
        addonSearchChannels.value = emptyList()
        val query = q.trim()
        // Asking every add-on at every letter filled a small TV until it closed. There the lists that are in Live TV are searched.
        if (query.length < 2 || com.nuvio.tv.ui.screens.settings.MemoryBudget.isLowRamTier) {
            addonSearchJob = null
            return
        }
        addonSearchJob = viewModelScope.launch {
            delay(700)
            try {
                var addons = runCatching { addonRepository.getInstalledAddons().first() }
                    .getOrNull().orEmpty()
                if (addons.none { it.enabled }) {
                    // The installed list can still be loading on a fresh start; give it a moment.
                    addons = withTimeoutOrNull(3_000) {
                        addonRepository.getInstalledAddons().first { it.isNotEmpty() }
                    }.orEmpty()
                }
                if (addons.isEmpty()) return@launch
                val known = HashSet<String>()
                displayChannels.value.forEach { ch ->
                    com.nuvio.tv.livetv.data.AddonChannels.refIdentity(ch.url)?.let { known += it }
                    ch.addon?.let {
                        known += com.nuvio.tv.livetv.data.AddonChannels.refIdentity(
                            it.addonBaseUrl, it.channelType, it.channelId
                        )
                    }
                }
                withTimeoutOrNull(120_000) {
                    com.nuvio.tv.livetv.data.AddonChannels.searchCatalogChannels(addons, query, known) { found ->
                        addonSearchChannels.value = found
                        // Favorites saved before stubs existed heal themselves here.
                        viewModelScope.launch { prefs.saveFavoriteStubsFromSearch(found) }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                android.util.Log.w("AddonSearch", "catalog search failed", e)
            }
        }
    }

    /**
     * Switches from a channel that won't play to another one with the same name (a different
     * group or playlist: "US: ESPN HD" / "ESPN Backup"), other playlists first. Each one is tried
     * once; when none are left it stops and the channel shows its error as before.
     */
    private fun switchToBackup(failedKey: String, canTry: (LiveChannel) -> Boolean): Boolean {
        if (!settings.value.autoBackupChannel) return false
        val failed = playback.playingChannel?.takeIf { it.key == failedKey }
            ?: channelByKey(failedKey) ?: return false
        val copies = backupsFor(failed).filter { it.key != failedKey && canTry(it) }
        // The copy that ran well lately first; an order of your own stays, only broken ones step back.
        val pick = runCatching {
            playback.channelMemory.order(copies, com.nuvio.tv.livetv.model.BackupOrder.customized(settings.value)) { it.key }
        }.getOrDefault(copies).firstOrNull() ?: return false
        com.nuvio.tv.livetv.model.LiveTvLoadReport.add("Channel ${failed.name} won't play: switched to ${pick.name} (${pick.group})")
        com.nuvio.tv.livetv.record.LiveTvNotice.show("${failed.name} isn't working right now. Switched to ${pick.name} from ${pick.group}.")
        preview(pick)
        return true
    }

    /**
     * The bar's backup button: [ch] first, then every other channel with the same name (quality and
     * backup notes ignored, see [backupName]), other playlists first. Hidden channels and groups are
     * included; locked groups and other local stations ("FOX (WNYW)" vs "FOX (KTTV)") are not.
     * Empty when there are no others.
     */
    fun backupsFor(ch: LiveChannel): List<LiveChannel> {
        uiState.value.stations?.let { stations ->
            val feeds = stations.backups(ch.key) ?: return emptyList()
            val others = feeds.filter { it.key != ch.key && guideBackupLanguage(it) }
                .mapNotNull { channelByKey(it.key) }.filter(::canOfferAsBackup)
            return if (others.isEmpty()) emptyList() else listOf(ch) + others
        }
        val index = backupIndex ?: return emptyList()
        val name = backupName(ch.name)
        if (name.length < 2) return emptyList()
        val s = settings.value
        val locked = userState.value.lockedGroups
        val note = stationNote(ch.name)
        val others = index[name].orEmpty().asSequence()
            .filter { it.key != ch.key }
            .filter(::guideBackupLanguage)
            .filter { c -> val b = stationNote(c.name); note == null || b == null || note == b }
            .filter { !com.nuvio.tv.livetv.parental.ParentalControls.isLocked(it.groupId, it.group, s, locked) }
            .distinctBy { it.key }
            .sortedBy { if (it.sourceId != ch.sourceId) 0 else 1 }
            .toList()
            // The same channel with another login of the same provider comes before all else.
            .let { found -> com.nuvio.tv.livetv.model.SameProvider.latest.let { p -> found.sortedBy { !p.together(ch.sourceId, it.sourceId) } } }
        return if (others.isEmpty()) emptyList() else listOf(ch) + others
    }

    private fun guideBackupLanguage(ch: LiveChannel): Boolean {
        return guideFilters.value.matchesLanguage(ch.name, ch.group, ch.guideLanguage)
    }

    /** Backup lists: false for channels in a locked group (as in [backupsFor]). */
    fun canOfferAsBackup(ch: LiveChannel): Boolean =
        !com.nuvio.tv.livetv.parental.ParentalControls.isLocked(ch.groupId, ch.group, settings.value, userState.value.lockedGroups)

    private var guideProbe: com.nuvio.tv.livetv.sports.SportsProbeHost? = null
    private var guideProbeOwner: Any? = null

    internal suspend fun watchStationFeeds(key: String, feeds: List<LiveChannel>, onResults: (Map<String, com.nuvio.tv.livetv.sports.probe.SportsProbeResult>) -> Unit) {
        if (feeds.size < 2) return
        val probe = guideProbe ?: guideProbeProvider.get().bindGuide(viewModelScope) { id ->
            channelKeyLookup.find(displayChannels.value, id)
        }.also { guideProbe = it }
        val owner = Any()
        guideProbeOwner = owner
        probe.open(key, feeds, automatic = true)
        try {
            probe.results.collect { onResults(it) }
        } finally {
            if (guideProbeOwner === owner) {
                guideProbeOwner = null
                probe.close(key)
            }
        }
    }

    fun previewGuideChannel(channel: LiveChannel) {
        val feeds = uiState.value.alternatives(channel.key)
        val picked = guideProbe?.checkedGuideFeed(channel, feeds) ?: channel
        preview(if (picked.key == channel.key) channel else picked)
    }

    /** [watchedIn] is the group used for a selection outside the guide, such as Quick Channels. */
    fun preview(channel: LiveChannel, watchedIn: String? = null) {
        guideProbe?.stop()
        _catchup.value = null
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
        // Remember the group you watched in, so Live TV reopens there (Favorites and your own
        // groups included). Only a group you were really looking at is saved: starting straight
        // in full screen, or playing from Sports / the Calendar / a launcher row, no longer
        // replaces it with the channel's own group or the default one.
        val shown = (watchedIn ?: session.currentGroupId.value)?.takeIf { it != ChannelGroup.SEARCH }
        viewModelScope.launch {
            val addToRecent = !isAdultChannel(channel)
            // Played from Recently Watched: keep the list as it is on screen (the change is still saved).
            if (addToRecent && shown == ChannelGroup.RECENT && session.heldRecent.value == null) {
                session.heldRecent.value = prefs.userState.first().recent
            }
            prefs.recordWatched(channel.key, addToRecent = addToRecent)
            val user = prefs.userState.first()
            if (shown != null) {
                if (channelInGroup(channel, shown, user)) {
                    prefs.setLastGroup(shown)
                    // Recently Watched brings you back to this group later (not to Recently
                    // Watched itself, which would replace the group it really lives in).
                    if (addToRecent && shown != ChannelGroup.RECENT) prefs.setRecentGroup(channel.key, shown)
                }
            } else if (user.lastGroupId == null) {
                prefs.setLastGroup(uiState.value.selectedGroupId)
            }
        }
    }

    /** Adult channels never show in Recently watched (by their name or their group's name). */
    fun isAdultChannel(ch: LiveChannel): Boolean =
        com.nuvio.tv.livetv.parental.ParentalControls.isAdult(ch.group) ||
            com.nuvio.tv.livetv.parental.ParentalControls.isAdult(ch.name)

    /**
     * The info panel's Recent row: channels watched before [currentKey], most recent first.
     * Never adult channels or ones in a group that's locked right now.
     */
    fun recentForPanel(currentKey: String?, limit: Int = 20): List<LiveChannel> {
        val user = userState.value
        val s = settings.value
        return user.recent.asSequence()
            .filter { it != currentKey }
            .mapNotNull { channelByKey(it) }
            .filter { ch ->
                !isAdultChannel(ch) &&
                    !com.nuvio.tv.livetv.parental.ParentalControls.isLocked(ch.groupId, ch.group, s, user.lockedGroups)
            }
            .take(limit)
            .toList()
    }

    fun clearRecent() {
        session.heldRecent.value = null
        viewModelScope.launch { prefs.clearRecent() }
    }

    /** One channel out of Recently Watched (it goes from the list on screen straight away). */
    fun removeFromRecent(key: String) {
        session.heldRecent.update { held -> held?.filter { it != key } }
        viewModelScope.launch { prefs.removeRecent(key) }
    }

    /** Recently Watched moves to its saved order: called when Live TV is left. */
    fun releaseRecentOrder() { session.heldRecent.value = null }

    /**
     * The channels in one of the Channel Row's lists (under the full play bar): recently watched
     * (never the channel playing), your favorites (in your favorites order), or one of your
     * playlist or own groups (in the guide's order). Locked groups' channels are never listed.
     */
    fun rowListChannels(listId: String, currentKey: String?): List<LiveChannel> {
        val user = userState.value
        val s = settings.value
        return when (listId) {
            com.nuvio.tv.livetv.model.PanelRowLists.RECENT -> recentForPanel(currentKey)
            com.nuvio.tv.livetv.model.PanelRowLists.FAVORITES -> user.favorites.asSequence()
                .mapNotNull { channelByKey(it) }
                .filter { ch -> !com.nuvio.tv.livetv.parental.ParentalControls.isLocked(ch.groupId, ch.group, s, user.lockedGroups) }
                .take(ROW_LIST_MAX)
                .toList()
            else -> buildUi(displayChannels.value, user, s, listId, "", true, exactGroup = true)
                .channels.distinctBy { it.key }.take(ROW_LIST_MAX)
        }
    }

    /** Every channel in the current group, hidden ones included, for Manage visibility. */
    fun channelsWithHidden(): List<LiveChannel> {
        val user = userState.value.copy(hiddenChannels = emptySet())
        return buildUi(
            displayChannels.value, user, settings.value,
            session.currentGroupId.value ?: uiState.value.selectedGroupId, "", true
        ).channels
    }

    /** Every group you can hide (not Favorites, Recently watched or All), hidden ones included. */
    fun groupsWithHidden(): List<ChannelGroup> {
        val user = userState.value.copy(hiddenGroups = emptySet())
        return buildUi(displayChannels.value, user, settings.value, uiState.value.selectedGroupId, "", true)
            .groups.filter { !it.special && !it.id.startsWith(ChannelGroup.CUSTOM_PREFIX) }
    }

    fun saveGroupVisibility(inList: List<ChannelGroup>, hidden: Set<String>) = viewModelScope.launch {
        val ids = inList.map { it.id }.toSet()
        prefs.updateHiddenGroups(show = ids - hidden, hide = hidden intersect ids)
    }

    /** Saves Manage visibility: [hidden] is the full set of hidden keys among [inList]. */
    fun saveVisibility(inList: List<LiveChannel>, hidden: Set<String>) = viewModelScope.launch {
        val keys = inList.map { it.key }.toSet()
        prefs.updateHiddenChannels(show = keys - hidden, hide = hidden intersect keys)
    }

    fun updateSettings(transform: (LiveTvSettings) -> LiveTvSettings) {
        viewModelScope.launch { prefs.updateSettings(transform) }
    }

    /** Playlists as they are now, for naming groups in the gear panel's Quick Channels page. */
    private val playlistList: StateFlow<List<com.nuvio.tv.livetv.model.PlaylistSource>> = prefs.playlists
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Every group that can go in Quick Channels (the same list Settings shows). */
    fun rowGroupOptions(): List<RowGroupOption> =
        buildRowGroupOptions(userState.value, playlistList.value, repository.channels.value)

    fun requestGroupsOnReturn() {
        session.openGroupsOnReturn = true
    }

    fun consumeGroupsOnReturn(): Boolean =
        session.openGroupsOnReturn.also { session.openGroupsOnReturn = false }

    /** Whether the guide is being shown again after full screen (without using it up). */
    fun isReturningFromFullscreen(): Boolean = session.returningFromFullscreen

    /**
     * The group to show [channel] in when Live TV opens or you come back to it: the group you
     * watched it in (a custom group, Favorites…) if it's still there, otherwise the group on
     * screen, otherwise its own playlist group.
     */
    suspend fun groupToShow(channel: LiveChannel): String? {
        val ui = awaitGroups() ?: uiState.value
        val user = prefs.userState.first()
        val last = user.lastGroupId
        if (last != null && ui.groups.any { it.id == last } && channelInGroup(channel, last, user)) return last
        if (ui.channels.any { it.key == ui.rowKey(channel.key) }) return null // already showing
        return ui.groupFor(channel)
    }

    fun markFullscreenOpened() {
        session.returningFromFullscreen = true
    }

    /** True once, right after coming back from full screen. */
    fun consumeReturningFromFullscreen(): Boolean =
        session.returningFromFullscreen.also { session.returningFromFullscreen = false }

    /** The group list, once it has loaded (for opening Live TV on the groups). */
    suspend fun awaitGroups(): LiveTvUiState? =
        withTimeoutOrNull(10_000) { uiState.first { it.groups.size > 1 } }

    /** The catch-up program playing, and where in it the current stream starts. */
    data class CatchupSession(
        val channel: LiveChannel,
        val program: EpgProgram,
        val baseOffsetMs: Long,
        /** A recording from Recordings playing as its own show (the "program" is the recording). */
        val recordingId: String? = null,
        /** That recording's poster as Recordings showed it (null: looked up here). */
        val recordingPoster: String? = null
    )

    /**
     * Plays a recording (picked in Recordings or the Calendar) full screen in this player, with
     * the catch-up seek bar; from where you left off unless [fromStart]. False if it can't
     * (gone, or nothing saved).
     */
    fun playRecording(recordingId: String, fromStart: Boolean, poster: String? = null): Boolean {
        val rec = recorder.recordings.value.firstOrNull { it.id == recordingId } ?: return false
        val file = recorder.mediaFile(rec)
        // A recording on a share keeps nothing here: its media is read from the share, so only a
        // local recording can be checked for the file.
        if (!rec.smb && !file.isFile) return false
        val ctx = recorder.appContext
        val cid = com.nuvio.tv.livetv.record.RecordingResume.contentIdFor(rec.id)
        val resume = if (fromStart) 0L else com.nuvio.tv.livetv.record.RecordingResume.load(ctx, cid)?.first ?: 0L
        // Its own channel when it's still in a playlist (logo, name); else one made from what the
        // recording kept, which is only shown, never tuned to.
        val channel = channelByKey(rec.channelKey) ?: LiveChannel(
            key = rec.channelKey, sourceId = "", sourceName = "", name = rec.channelName, tvgId = null, tvgName = null,
            logo = rec.channelLogo, groupId = "", group = "", number = 0, url = ""
        )
        // The seek bar spans the recording itself; its times read as when it was recorded.
        val base = if (rec.fromCatchup && rec.programStartMs > 0) rec.programStartMs else rec.startedAtMs
        val lengthMs = (rec.durationSec * 1000).toLong().takeIf { it > 0 }
            ?: (rec.programStopMs - rec.programStartMs).coerceAtLeast(60_000L)
        val program = EpgProgram(
            startMs = base, stopMs = base + lengthMs, title = rec.title,
            description = rec.description, episode = rec.episode
        )
        _catchup.value = CatchupSession(channel, program, 0L, recordingId = rec.id, recordingPoster = poster)
        _recordingEnded.value = null
        recordingSavedAt = 0L
        playback.playSavedRecording(channel, file, rec.title, rec.id, resume, if (rec.smb) recorder.playUrl(rec) else null)
        return true
    }

    /** Leaving a recording played here: keep where you got to (Recordings shows it, Resume uses it), then stop. */
    fun stopRecordingPlayback() {
        val s = _catchup.value
        if (s?.recordingId != null && _recordingEnded.value == null) saveRecordingSpot(s)
        _recordingEnded.value = null
        _catchup.value = null
        playback.stop()
    }

    private var recordingSavedAt = 0L

    /** The next episode in a recording's folder, offered when the recording ends. */
    data class RecordingUpNext(val recordingId: String, val title: String, val episode: String)
    /** A recording played to its end: what comes next in its folder (null: none, so it closes). */
    data class RecordingEnd(val recordingId: String, val next: RecordingUpNext?)

    private val _recordingEnded = MutableStateFlow<RecordingEnd?>(null)
    val recordingEnded: StateFlow<RecordingEnd?> = _recordingEnded

    /** The episode after [recordingId] in its show's folder (Recordings' order), or null. */
    private fun nextInFolder(recordingId: String): RecordingUpNext? {
        val done = recorder.recordings.value.filter { !it.isRecording }
        val show = com.nuvio.tv.livetv.record.groupRecorded(done)
            .filterIsInstance<com.nuvio.tv.livetv.record.RecordedShow>()
            .firstOrNull { sh -> sh.episodes.any { it.id == recordingId } } ?: return null
        val i = show.episodes.indexOfFirst { it.id == recordingId }
        val next = show.episodes.getOrNull(i + 1) ?: return null
        if (!recorder.playlistFile(next).isFile) return null
        return RecordingUpNext(next.id, next.title, com.nuvio.tv.livetv.record.episodeLabel(recorder.appContext, next))
    }

    /** Plays the episode offered at the end. False if it can't be played. */
    fun playNextRecording(): Boolean {
        val next = _recordingEnded.value?.next ?: return false
        return playRecording(next.recordingId, fromStart = false)
    }

    private fun saveRecordingSpot(s: CatchupSession) {
        val id = s.recordingId ?: return
        if (playback.savedRecordingId != id) return
        val p = playback.player ?: return
        val dur = p.duration.takeIf { it != androidx.media3.common.C.TIME_UNSET && it > 0 } ?: (s.program.stopMs - s.program.startMs)
        com.nuvio.tv.livetv.record.RecordingResume.save(
            recorder.appContext, com.nuvio.tv.livetv.record.RecordingResume.contentIdFor(id), p.currentPosition.coerceAtLeast(0), dur
        )
    }

    private val _catchup = MutableStateFlow<CatchupSession?>(null)
    val catchup: StateFlow<CatchupSession?> = _catchup
    init {
        viewModelScope.launch {
            _catchup.map { it?.takeIf { session -> session.recordingId == null }?.channel?.key }
                .distinctUntilChanged().collect { if (it == null) repository.releaseCatchupViewport() }
        }
    }

    /** Plays [program] from the archive, starting [offsetMs] into it. */
    fun playCatchup(channel: LiveChannel, program: EpgProgram, offsetMs: Long = 0L): Boolean {
        if (program.channelNameSchedule != null) return false
        val catchup = channel.catchup ?: return false
        val now = System.currentTimeMillis()
        if (!CatchupUrlBuilder.isAvailable(catchup, program.startMs, now)) return false
        channel.stalkerRef?.let { live ->
            // Portal archive identifiers refer to whole programmes, not Xtream timestamps.
            val programmeId = program.providerProgramId?.takeIf { it.isNotBlank() } ?: return false
            if (program.providerSourceIdentity != live.sourceIdentity) return false
            val archive = live.copy(kind = com.nuvio.stalker.StalkerContentKind.ARCHIVE,
                command = "", programId = programmeId)
            playback.play(channel, catchupTitle = program.title, catchupStartMs = program.startMs,
                catchupLeadMs = offsetMs.coerceAtLeast(0L), stalkerStream = archive)
            _catchup.value = CatchupSession(channel, program, 0L)
            repository.ensureCatchupRange(channel.key, program.startMs + offsetMs - settings.value.epgOffsetMinutes * 60_000L)
            return true
        }
        // The time zone picked for this playlist, else the server's. Not known yet (M3U from an
        // Xtream server, or a login whose server didn't say): learn it first (a few seconds at
        // most), then play, so the replay starts at the right time. Once found it's saved with
        // the playlist; until then it's asked again on later replays.
        val knownZone = playlistZones.value[channel.sourceId]
        if (!knownZone.isNullOrBlank()) {
            // A zone worked out from the server's clock or guide is checked again now and then
            // in the background (clock changes); never one picked in settings.
            if (playlistPickedZones.value[channel.sourceId].isNullOrBlank()) repository.recheckServerZone(channel)
            return startCatchup(channel, catchup, program, offsetMs, knownZone)
        }
        if (Regex("""/(?:live/)?[^/]+/[^/]+/\d+(\.[a-z0-9]+)?(\?.*)?$""", RegexOption.IGNORE_CASE).containsMatchIn(channel.url)) {
            viewModelScope.launch {
                val tz = kotlinx.coroutines.withTimeoutOrNull(ZONE_WAIT_MS) { repository.learnServerZone(channel) }
                startCatchup(channel, catchup, program, offsetMs, tz ?: playlistZones.value[channel.sourceId]?.takeIf { it.isNotBlank() })
            }
            return true
        }
        return startCatchup(channel, catchup, program, offsetMs, playlistZones.value[channel.sourceId])
    }

    private fun startCatchup(
        channel: LiveChannel,
        catchup: com.nuvio.tv.livetv.model.CatchupInfo,
        program: EpgProgram,
        offsetMs: Long,
        zone: String?
    ): Boolean {
        val now = System.currentTimeMillis()
        // The guide's time shift is taken back off (the archive goes by the guide's own times),
        // then the playlist's catch-up time shift added, for providers whose archive is on
        // another clock. (The old one-for-everything values are 0 once moved onto each source.)
        val shift = repository.guideShiftMs(channel, userState.value.epgOverrides) +
            settings.value.epgOffsetMinutes * 60_000L - settings.value.catchupShiftMinutes * 60_000L -
            (playlistCatchupShifts.value[channel.sourceId] ?: 0) * 60_000L
        val start = program.startMs + offsetMs.coerceAtLeast(0)
        // Ask for more than the show itself: up to 3 hours past its end (but not past what has
        // aired). Shows that run over keep playing, and the next show follows on seamlessly.
        val windowStop = maxOf(program.stopMs, minOf(now - 30_000, program.stopMs + CONTINUE_MS))
        val url = CatchupUrlBuilder.build(
            channel.url, catchup, start - shift, windowStop - shift, now,
            preferHls = catchupPrefersHls(channel.sourceId, now),
            serverTimezone = zone
        ) ?: return false
        if (zone.isNullOrBlank()) warnZoneUnknown(channel.sourceId, url)
        // Xtream links only name whole minutes, so the replay begins up to a minute before the
        // point asked for. The player skips that bit once the replay is in, and the seek bar goes
        // by where the replay really begins (before, a 30 s skip could land 20 s further back
        // while the bar said it had gone forward).
        val correctionMs = (catchup.correctionHours * 3_600_000).toLong()
        val lead = if (CatchupUrlBuilder.wholeMinutes(url)) Math.floorMod(start - shift + correctionMs, 60_000L) else 0L
        val from = start - lead
        // The kind of link that worked last time on this provider goes first, so a skip doesn't
        // wait on links the provider never answers (each one that sends nothing costs 15 s).
        val links = CatchupUrlBuilder.preferForm(
            url,
            CatchupUrlBuilder.alternatives(
                url, zone,
                showMinutes = (program.stopMs - from) / 60_000,
                airedMinutes = if (now < program.stopMs) (now - from) / 60_000 else null
            ),
            // A remembered plain TS link never goes ahead of HLS when HLS is wanted: that kept
            // providers on (often much slower) TS for good after one failed HLS replay.
            catchupForms[channel.sourceId]?.takeUnless {
                it.startsWith("ts") && url.substringBefore('?').endsWith(".m3u8", ignoreCase = true)
            }
        )
        playback.play(
            channel, overrideUrl = links.first(), catchupTitle = program.title,
            fallbacks = links.drop(1),
            catchupStartMs = start,
            catchupLeadMs = lead,
            catchupPrimaryUrl = url,
            // Only checked against the stream's own clock when no time shift is set (a shift
            // makes the stream's clock differ from the guide on purpose).
            catchupExpectWallMs = if (shift == 0L && correctionMs == 0L) from else null
        )
        _catchup.value = CatchupSession(channel, program, offsetMs.coerceAtLeast(0) - lead)
        repository.ensureCatchupRange(channel.key, start - settings.value.epgOffsetMinutes * 60_000L)
        return true
    }

    /**
     * The server's time zone couldn't be found, so catch-up times are written in the TV's own
     * zone and can land on a show hours away: says once per playlist (per app run) where to set it.
     */
    private fun warnZoneUnknown(sourceId: String?, url: String) {
        if (sourceId == null || CatchupUrlBuilder.askedStamp(url) == null) return
        if (!zoneWarned.add(sourceId)) return
        viewModelScope.launch {
            val name = prefs.currentPlaylists().firstOrNull { it.id == sourceId }?.name ?: return@launch
            com.nuvio.tv.livetv.record.LiveTvNotice.show(
                "\"$name\" didn't say its time zone, so replays may start at the wrong time. Pick it under Catch-up time zone in the playlist's menu in Settings"
            )
        }
    }

    /** Playlist id -> the kind of catch-up link that last worked there (this session only, shared by every screen). */
    private val catchupForms: java.util.concurrent.ConcurrentHashMap<String, String> get() = hooks.catchupForms

    /**
     * Whether catch-up on this playlist asks for HLS first: its picked catch-up format, else (Automatic)
     * the "Prefer HLS" setting unless HLS failed there in the last day.
     */
    private fun catchupPrefersHls(sourceId: String?, now: Long): Boolean = when (playlistCatchupFormat.value[sourceId]) {
        "hls" -> true
        "ts" -> false
        else -> settings.value.catchupPreferHls && now - (playlistNoHls.value[sourceId] ?: 0L) > HLS_RETRY_MS
    }

    /** Playlist id -> the catch-up format picked in its settings ("" = Automatic). */
    private val playlistCatchupFormat: StateFlow<Map<String, String>> = prefs.playlists
        .map { l -> l.associate { it.id to it.catchupFormat } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /** Playlist id -> when HLS catch-up last failed there (see [PlaylistSource.catchupNoHlsSince]). */
    private val playlistNoHls: StateFlow<Map<String, Long>> = prefs.playlists
        .map { l -> l.associate { it.id to it.catchupNoHlsSince } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /** Playlist id -> its catch-up time shift, in minutes. */
    private val playlistCatchupShifts: StateFlow<Map<String, Int>> = prefs.playlists
        .map { l -> l.associate { it.id to it.catchupShiftMinutes } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /** Playlist id -> the time zone catch-up links are written in (picked in settings, else the server's). */
    private val playlistZones: StateFlow<Map<String, String>> = prefs.playlists
        .map { l -> l.associate { it.id to it.catchupZone } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /** Playlist id -> the catch-up time zone picked in its settings ("" = Automatic). */
    private val playlistPickedZones: StateFlow<Map<String, String>> = prefs.playlists
        .map { l -> l.associate { it.id to it.catchupTimezone } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /**
     * Catch-up carries on into the next show: when playback passes the end of the show it
     * started on, the title, info and seek bar move to the next show; if the replay window
     * ends, a new one starts from that point.
     */
    fun followCatchup() {
        val s = _catchup.value ?: return
        if (s.recordingId != null) {
            // A recording: no provider. Its spot is kept every few seconds; at its end it's marked
            // watched and the next episode in its folder is offered (or it closes).
            val p = playback.player
            if (_recordingEnded.value == null && playback.savedRecordingId == s.recordingId &&
                p?.playbackState == androidx.media3.common.Player.STATE_ENDED
            ) {
                com.nuvio.tv.livetv.record.RecordingResume.markWatched(recorder.appContext, s.recordingId)
                _recordingEnded.value = RecordingEnd(s.recordingId, nextInFolder(s.recordingId))
                return
            }
            // Still being recorded: the seek bar's length grows with it (it was fixed at the
            // length when opened, so you couldn't seek past that point).
            recorder.recordings.value.firstOrNull { it.id == s.recordingId }?.let { rec ->
                val known = p?.duration?.takeIf { it != androidx.media3.common.C.TIME_UNSET && it > 0 } ?: 0L
                val saved = maxOf((rec.durationSec * 1000).toLong(), known)
                if (saved > s.program.stopMs - s.program.startMs + 2_000) {
                    _catchup.value = s.copy(program = s.program.copy(stopMs = s.program.startMs + saved))
                }
            }
            val now = System.currentTimeMillis()
            if (now - recordingSavedAt > 5_000) { recordingSavedAt = now; saveRecordingSpot(s) }
            return
        }
        val pos = catchupPositionMs() ?: return
        val absolute = s.program.startMs + pos
        repository.ensureCatchupRange(s.channel.key, absolute - settings.value.epgOffsetMinutes * 60_000L)
        val list = programs.value[s.channel.key].orEmpty()
        val p = playback.player
        if (p?.playbackState == androidx.media3.common.Player.STATE_ENDED) {
            // The window we asked for ran out: start a new one right where we are.
            val at = list.firstOrNull { absolute >= it.startMs && absolute < it.stopMs } ?: return
            if (absolute < System.currentTimeMillis() - 60_000) playCatchup(s.channel, at, absolute - at.startMs)
            return
        }
        if (absolute < s.program.stopMs) return
        val next = list.firstOrNull { absolute >= it.startMs && absolute < it.stopMs }
            ?: list.firstOrNull { it.startMs >= s.program.stopMs }
            ?: return
        if (next.startMs == s.program.startMs) return
        _catchup.value = CatchupSession(s.channel, next, s.program.startMs + s.baseOffsetMs - next.startMs)
        playback.setCatchupTitle(next.title)
    }

    private fun catchupStartPossible(channel: LiveChannel): Boolean {
        val p = currentProgram(channel.key) ?: return false
        if (channel.stalkerRef != null && (p.providerProgramId.isNullOrBlank() || p.providerSourceIdentity != channel.stalkerRef.sourceIdentity)) return false
        return CatchupUrlBuilder.isAvailable(channel, p, System.currentTimeMillis())
    }

    /** True if the show on now can be watched from its beginning: catch-up, or a recording running on the channel. */
    fun canWatchFromStart(channel: LiveChannel): Boolean =
        catchupStartPossible(channel) || recorder.activeFor(channel.key) != null

    /** What "from the beginning" means here: the whole show (catch-up), or from where the recording began. */
    fun restartLabel(channel: LiveChannel): String =
        if (catchupStartPossible(channel)) "Watch from the beginning" else "Watch from the start of the recording"

    /** Restarts the show that's on now, from its beginning (catch-up), or from the start of the running recording. */
    fun watchFromStart(channel: LiveChannel): Boolean {
        if (catchupStartPossible(channel)) {
            return currentProgram(channel.key)?.let { playCatchup(channel, it, 0L) } ?: false
        }
        val rec = recorder.activeFor(channel.key) ?: return false
        if (playback.playingChannel?.key != channel.key) preview(channel)
        playback.playFromRecording(recorder.mediaFile(rec), fromStart = true, url = if (rec.smb) recorder.playUrl(rec) else null)
        return true
    }

    /** Where playback is, as time into the catch-up program. */
    fun catchupPositionMs(): Long? {
        val s = _catchup.value ?: return null
        // A replay that came as the live stream's rewind window: go by the stream's clock.
        playback.archiveOffsetMs(s.program.startMs)?.let { return it.coerceAtLeast(0) }
        val pos = playback.player?.currentPosition ?: 0L
        return (s.baseOffsetMs + pos.coerceAtLeast(0)).coerceAtLeast(0)
    }

    /**
     * How far into the catch-up program you can seek without waiting (the seek bar's lighter
     * part): the end of what's saved on this box with Faster Catch-Up Skipping, or else what the
     * player has loaded ahead when skips stay inside the replay. Null: the whole show (recordings,
     * which are all on the box) or not known (a replay that asks the provider again on a skip).
     */
    fun catchupReadyUntilMs(): Long? {
        val s = _catchup.value ?: return null
        if (s.recordingId != null) return null
        playback.replaySavedMs()?.let { return s.baseOffsetMs + it }
        if (!playback.catchupSeekInStream()) return null
        val p = playback.player ?: return null
        val ahead = p.bufferedPosition - p.currentPosition
        if (ahead <= 0) return null
        return (catchupPositionMs() ?: return null) + ahead
    }

    /**
     * Seeks the catch-up program to [offsetMs]. Seeks inside the stream when the provider allows
     * it; otherwise asks the provider for the archive again, starting at that point.
     */
    fun seekCatchupTo(offsetMs: Long) {
        val s = _catchup.value ?: return
        val now = System.currentTimeMillis()
        val latest = (minOf(s.program.stopMs, now - 15_000) - s.program.startMs).coerceAtLeast(0)
        if (s.recordingId != null) {
            // A recording: just move within it (never asks the provider).
            val p = playback.player ?: return
            // The longer of what the player has read and what's saved so far (one still being
            // recorded grows before the player next reads its list).
            val dur = maxOf(
                p.duration.takeIf { it != androidx.media3.common.C.TIME_UNSET && it > 0 } ?: 0L,
                s.program.stopMs - s.program.startMs
            )
            p.seekTo(offsetMs.coerceIn(0, (dur - 1_000).coerceAtLeast(0)))
            return
        }
        val target = offsetMs.coerceIn(0, latest)
        playback.cancelCatchupLead()
        if (playback.seekArchiveTo(s.program.startMs, target)) return
        val p = playback.player
        val inStream = target - s.baseOffsetMs
        if (p != null && playback.catchupSeekInStream() && p.isCurrentMediaItemSeekable && p.duration != androidx.media3.common.C.TIME_UNSET &&
            inStream >= 0 && inStream <= p.duration
        ) {
            p.seekTo(inStream)
        } else {
            playCatchup(s.channel, s.program, target)
        }
    }

    fun backToLive(channel: LiveChannel) {
        _catchup.value = null
        playback.play(channel)
    }

    fun toggleFavorite(channel: LiveChannel) = viewModelScope.launch { prefs.toggleFavorite(channel) }
    /** Stars or unstars several channels at once. */
    fun setFavorites(channels: List<LiveChannel>, add: Boolean) =
        saveFavorites(channels, if (add) channels.mapTo(HashSet()) { it.key } else emptySet())

    /** A group's channels as the guide shows them (for Pick favorites from the group menu). */
    fun channelsInGroup(groupId: String): List<LiveChannel> =
        buildUi(displayChannels.value, userState.value, settings.value, groupId, "", true, exactGroup = true).channels

    /** Saves Pick favorites: of [inList], exactly [chosen] are favorites. */
    fun saveFavorites(inList: List<LiveChannel>, chosen: Set<String>) = viewModelScope.launch {
        // A pulled-in copy picked/unpicked here acts on the stub favorite it shows as (same
        // add-on identity, different key), so translate both sides through the alias.
        val user = userState.value
        fun aliasFor(ch: LiveChannel) =
            com.nuvio.tv.livetv.data.favoriteAliasKey(user.favorites, user.favoriteStubs, ch)
        val translatedChosen = chosen.flatMap { key ->
            val alias = inList.firstOrNull { it.key == key }?.let { aliasFor(it) }
            if (alias != null) listOf(alias) else listOf(key)
        }.toSet()
        prefs.setFavoritesIn(inList.map { aliasFor(it) ?: it.key }, translatedChosen)
    }
    fun hideChannel(channel: LiveChannel) = viewModelScope.launch { prefs.setChannelHidden(channel.key, true) }
    fun hideChannels(channels: List<LiveChannel>) = viewModelScope.launch { prefs.updateHiddenChannels(show = emptySet(), hide = channels.map { it.key }.toSet()) }
    fun hideGroup(groupId: String) = viewModelScope.launch {
        // Favorites, Recently watched and All channels are switched off in the settings rather
        // than hidden like a playlist group (hiding them that way did nothing).
        when (groupId) {
            ChannelGroup.FAVORITES -> prefs.updateSettings { it.copy(showFavoritesGroup = false) }
            ChannelGroup.RECENT -> prefs.updateSettings { it.copy(showRecentGroup = false) }
            ChannelGroup.ALL -> prefs.updateSettings { it.copy(showAllChannelsGroup = false) }
            else -> prefs.setGroupHidden(groupId, true)
        }
        if (session.currentGroupId.value == groupId) selectGroup(uiState.value.defaultGroupId)
    }
    fun refresh() = repository.refreshAll(force = true)

    // ------------------------------------------------------------ per-channel EPG

    val epgSources: StateFlow<List<com.nuvio.tv.livetv.model.EpgSourceChannels>> = repository.epgSources
    /** Assign EPG's channel lists are being read (only when they weren't saved). */
    val epgListsLoading: StateFlow<Boolean> = repository.epgListsLoading
    /** Assign EPG opened: makes sure it has the guides' channel lists. */
    fun ensureEpgLists() = repository.ensureSourceLists()
    /** Assign EPG and the logo picker both closed: the guides' channel lists aren't kept in memory. */
    fun releaseEpgLists() = repository.releaseSourceLists()

    // ------------------------------------------------------------ home screen row

    /** One card in the home screen row: the channel, what's on now and what's next. */
    data class HomeRowEntry(val channel: LiveChannel, val now: EpgProgram?, val next: EpgProgram?)

    /**
     * The channels the home screen row shows (Favorites, Recently watched or one of your own
     * groups), loaded first at start-up so the row fills in straight away.
     */
    /** Focus/visible channel demand on the shared guide selection rule. */
    @Volatile private var guideFocusKey: String? = null

    fun noteGuideFocus(channelKey: String?) {
        guideFocusKey = channelKey?.takeIf { it.isNotBlank() }
        repository.noteGuideFocus(channelKey)
    }

    fun loadChannelsNow(keys: List<String>) = repository.loadChannelsNow(keys)

    fun releaseGuideViewport() = repository.releaseGuideViewport()

    /**
     * The home-screen row's priority keys, bounded so a huge group is never materialized just
     * to remember what to load first.
     */
    private fun homeRowPriorityKeys(
        channels: List<LiveChannel>,
        user: LiveUserState,
        s: LiveTvSettings
    ): List<String> {
        if (!s.homeRowEnabled || channels.isEmpty()) return emptyList()
        val limit = 200
        val groupId = when (s.homeRowSource) {
            "favorites", "" -> ChannelGroup.FAVORITES
            "recent" -> ChannelGroup.RECENT
            else -> s.homeRowSource
        }
        return when {
            groupId == ChannelGroup.FAVORITES -> user.favorites.asSequence().take(limit).toList()
            groupId == ChannelGroup.RECENT -> user.recent.asSequence().take(limit).toList()
            groupId.startsWith(ChannelGroup.CUSTOM_PREFIX) ->
                user.customGroups.firstOrNull { it.id == groupId }?.channelKeys.orEmpty()
                    .asSequence().take(limit).toList()
            else -> {
                val hiddenGroups = user.hiddenGroups
                val hiddenChannels = user.hiddenChannels
                val copies = user.channelCopies[groupId].orEmpty()
                channels.asSequence()
                    .filter { c ->
                        c.sourceId !in user.hiddenPlaylists && c.key !in hiddenChannels &&
                            c.groupId !in hiddenGroups && c.group !in hiddenGroups &&
                            c.groupId.substringAfter("::") !in hiddenGroups &&
                            (c.groupId == groupId || c.key in copies)
                    }
                    .map { it.key }
                    .take(limit)
                    .toList()
            }
        }
    }

    private val homeRowKeys: kotlinx.coroutines.flow.Flow<List<String>> =
        combine(displayChannels, userState, settings) { channels, user, s ->
            homeRowPriorityKeys(channels, user, s)
        }.flowOn(Dispatchers.Default).distinctUntilChanged()

    init {
        viewModelScope.launch {
            combine(
                homeRowKeys,
                userState.map { it.favorites.asSequence().take(200).toList() }
                    .flowOn(Dispatchers.Default).distinctUntilChanged()
            ) { home, favorites -> (home + favorites).distinct() }
                .flowOn(Dispatchers.Default)
                .collectLatest { keys ->
                    delay(1_500)
                    if (keys.isNotEmpty()) repository.rememberPriority(keys)
                }
        }
    }

    init {
        // Posters for what's on now in the group on screen, fetched quietly one at a time in the
        // background, so they're already there as you move through the guide.
        viewModelScope.launch {
            uiState.map { it.channels.take(40) }.distinctUntilChanged().collectLatest { channels ->
                delay(2_000)
                if (!settings.value.showPosters) return@collectLatest
                for (ch in channels) {
                    // Never while the video is full screen: that's when it needs the box most.
                    LiveTvFullscreen.active.first { !it }
                    com.nuvio.tv.livetv.data.BackgroundWork.awaitIdle()
                    val nowMs = System.currentTimeMillis()
                    val p = programs.value[ch.key]?.firstOrNull { nowMs >= it.startMs && nowMs < it.stopMs }
                    if (com.nuvio.tv.livetv.data.LiveTvPosterResolver.isChannelFiller(ch, p)) {
                        runCatching { channelPoster(ch, p, urgent = false) }
                        continue
                    }
                    if (p == null || com.nuvio.tv.livetv.data.LiveTvRepository.isPlaceholderTitle(p.title)) continue
                    runCatching { posterFor(p.title, p, ch, urgent = false) }
                }
            }
        }
    }

    /** Guide scrolled ahead or back: load those hours from the guide database if needed. */
    internal val guideIsPartial get() = repository.guideIsPartial

    internal fun useCompleteGuide() = repository.useCompleteGuide()

    internal suspend fun loadChannelWindow(keys: List<String>) {
        val playing = playback.playingChannel?.key
        repository.loadChannelWindow(if (playing == null || playing in keys) keys else keys + playing)
    }

    internal fun requestSearchChannels(keys: List<String>) = repository.loadChannelsNow(keys)

    fun ensureGuideRange(fromMs: Long, toMs: Long, channelKeys: List<String>) {
        val shift = settings.value.epgOffsetMinutes * 60_000L
        repository.ensureRange(fromMs - shift, toMs - shift, channelKeys)
    }

    /**
     * Every airing of a show in the guide: from as far back as catch-up or the past kept goes, to
     * the guide's last day. (channel, show) pairs, soonest first, with the guide's time shift.
     */
    suspend fun searchGuideAirings(query: String, channels: List<LiveChannel>, nowMs: Long): List<Pair<LiveChannel, EpgProgram>> {
        val s = settings.value
        val shift = s.epgOffsetMinutes * 60_000L
        val from = nowMs - s.epgPastHours.coerceAtLeast(1) * 3_600_000L - shift
        val to = nowMs + s.epgFutureDays.coerceAtLeast(1) * 24 * 3_600_000L - shift
        val results = repository.searchAirings(query, channels.map { it.key }, from, to, limit = 150)
        if (results.isEmpty()) return emptyList()
        val wanted = results.mapTo(HashSet()) { it.first }
        val byKey = HashMap<String, LiveChannel>(wanted.size * 2)
        for (ch in channels) if (ch.key in wanted) byKey[ch.key] = ch
        return results.mapNotNull { (key, p) ->
            val ch = byKey[key] ?: return@mapNotNull null
            ch to if (shift == 0L) p else p.copy(startMs = p.startMs + shift, stopMs = p.stopMs + shift)
        }
    }

    suspend fun searchUpcomingGuide(query: String, channelKeys: List<String>, nowMs: Long, windowMs: Long): Map<String, EpgProgram> {
        val shift = settings.value.epgOffsetMinutes * 60_000L
        val found = repository.searchListings(query, channelKeys, nowMs - shift, nowMs + windowMs - shift)
        return if (shift == 0L) found else found.mapValues { (_, p) -> p.copy(startMs = p.startMs + shift, stopMs = p.stopMs + shift) }
    }
    /** The group on screen: its listings for every day the guide keeps (see the repository). */
    fun ensureGroupFullRange(channelKeys: List<String>) = repository.ensureFullRange(channelKeys)
    fun ensureGroupFullRangeChannels(channels: List<LiveChannel>) = repository.ensureFullRangeChannels(channels)
    /** Changes when the guide's days ahead need asking for again (see the repository). */
    val guideGeneration: StateFlow<Int> = repository.guideGeneration

    /** A channel's full schedule (overlay mode's days, catch-up). */
    fun ensureChannelSchedule(channelKey: String) {
        repository.ensureChannelSchedule(channelKey)
        displayChannels.value.firstOrNull { it.key == channelKey }?.let { repository.loadXtreamArchive(listOf(it)) }
    }

    fun ensureSchedulePreview(channelKey: String) = repository.ensureSchedulePreview(channelKey)
    fun releaseScheduleViewport() = repository.releaseScheduleViewport()

    /** Past listings from the Xtream catch-up archive for these channels (browsing back). */
    fun loadCatchupArchive(channels: List<LiveChannel>) = repository.loadXtreamArchive(channels)

    /** Listings from the Xtream API for channels the guide file has nothing for. */
    fun loadMissingListings(channels: List<LiveChannel>) = repository.loadXtreamArchive(channels, missingOnly = true)

    internal suspend fun fillStalkerGuide(channels: List<LiveChannel>, at: Long) =
        repository.fillStalkerGuide(channels, at)

    /** Assign EPG: make sure the full guide-channel lists are loaded (the saved guide skips them). */
    fun ensureEpgDetails() = repository.ensureEpgDetails()
    val epgAutoMatches: StateFlow<Map<String, com.nuvio.tv.livetv.model.EpgAssignment>> = repository.autoMatches

    /** Assign EPG changes waiting to be applied (all at once, when the panel closes). */
    @Volatile private var epgChangesPending = false

    /** What changed in Assign EPG since the last commit: channel key -> new guide (null = automatic). */
    private val pendingEpg = HashMap<String, com.nuvio.tv.livetv.model.EpgAssignment?>()

    private fun notePendingEpg(key: String, a: com.nuvio.tv.livetv.model.EpgAssignment?) {
        synchronized(pendingEpg) { pendingEpg[key] = a }
        epgChangesPending = true
        scheduleEpgCommit()
    }

    fun setChannelEpg(channel: LiveChannel, sourceId: String, xmltvId: String) = viewModelScope.launch {
        val a = com.nuvio.tv.livetv.model.EpgAssignment(sourceId, xmltvId)
        prefs.setEpgOverride(channel.key, a)
        notePendingEpg(channel.key, a)
    }

    private var epgCommitJob: kotlinx.coroutines.Job? = null

    /**
     * Applies Assign EPG changes a moment after the last one, so the guide shows them while the
     * panel is still open (they used to wait for the panel to close, which looked like nothing
     * happened). Several quick changes in a row still mean one rebuild.
     */
    private fun scheduleEpgCommit() {
        epgCommitJob?.cancel()
        epgCommitJob = viewModelScope.launch {
            delay(1_500)
            commitEpgChanges()
        }
    }

    /**
     * Applies the Assign EPG changes in one go. Rebuilding the guide after every single change
     * made assigning many channels slow; now it happens once, when you close the panel.
     */
    fun commitEpgChanges() {
        if (!epgChangesPending) return
        epgChangesPending = false
        val changes = synchronized(pendingEpg) { HashMap(pendingEpg).also { pendingEpg.clear() } }
        // Only the changed channels are updated (see applyEpgChanges); full re-match otherwise.
        if (changes.isEmpty()) repository.rematchEpg() else repository.applyEpgChanges(changes)
    }

    override fun onCleared() {
        hooks.unregister(this)
        commitEpgChanges()
        repository.noteGuideFocus(null)
        repository.notePlayingChannel(null)
        repository.releaseGuideViewport()
        super.onCleared()
    }

    /** Re-downloads every guide and rebuilds the assignable channel lists. */
    fun fullEpgScan() = repository.refreshEpgOnly()

    fun resetChannelEpg(channel: LiveChannel) = viewModelScope.launch {
        prefs.setEpgOverride(channel.key, null)
        notePendingEpg(channel.key, null)
    }

    /**
     * "Unassign" in Assign EPG: the channel shows no guide at all (it used to only undo a
     * hand-picked guide, so automatically matched channels didn't change). Pressed again on an
     * unassigned channel, it goes back to automatic matching.
     */
    fun unassignChannelEpg(channel: LiveChannel) = viewModelScope.launch {
        val cur = prefs.userState.first().epgOverrides[channel.key]
        val next = if (cur?.isNone == true) null else com.nuvio.tv.livetv.model.EpgAssignment.None
        prefs.setEpgOverride(channel.key, next)
        notePendingEpg(channel.key, next)
    }

    // ------------------------------------------------------------ Fix match (guide)

    /**
     * Titles picked by hand with Fix match. One pick per show or movie name: the same pick as
     * Recordings uses, so fixing it in the guide fixes its recordings too, and the other way round.
     */
    val matchFixes: kotlinx.coroutines.flow.StateFlow<Map<String, com.nuvio.tv.livetv.data.LiveTvPosterResolver.Hit>> get() = titleFixes.fixes

    /** The pick for this program's name, if one is set. */
    fun fixFor(title: String): com.nuvio.tv.livetv.data.LiveTvPosterResolver.Hit? =
        titleFixes.fixes.value[com.nuvio.tv.livetv.data.TitleMatchFixes.recordingKey(title)]

    /** The poster of the title picked with Fix match for this name, if one is set. */
    private fun fixedPoster(title: String): String? = fixFor(title)?.meta?.let { it.rawPosterUrl ?: it.poster }

    /** Shows and movies for the Fix match search. */
    suspend fun searchMatches(text: String, series: Boolean?, year: Int?) = titleFixes.search(text, series, year)

    /** Every listing named [title] (and its recordings) uses [picked]; null goes back to automatic. */
    fun setMatch(title: String, picked: com.nuvio.tv.livetv.data.TitleMatchFixes.Candidate?) {
        viewModelScope.launch {
            val hit = picked?.let { titleFixes.toHit(it) }
            titleFixes.set(com.nuvio.tv.livetv.data.TitleMatchFixes.recordingKey(title), hit, picked?.tmdbId)
        }
    }

    /** Whether Fix match is offered for this program (not for games and other sports). */
    fun canFixMatch(program: EpgProgram?, channel: LiveChannel?): Boolean =
        program != null && !LiveTvRepository.isPlaceholderTitle(program.title) &&
            !com.nuvio.tv.livetv.data.LiveTvPosterResolver.isSports(channel, program)

    /** The poster Nuvio's catalogs would show for this program, or null if there's no good match. */
    suspend fun posterFor(
        programTitle: String,
        program: EpgProgram? = null,
        channel: LiveChannel? = null,
        /** The show on screen (fast lane); false for fetching ahead of time (slow lane). */
        urgent: Boolean = true
    ): String? = if (!settings.value.showPosters) null // "Show posters" off: logo only, no lookups
    // Sports: the channel's logo (game titles found random films and shows).
    else if (com.nuvio.tv.livetv.data.LiveTvPosterResolver.isSports(channel, program)) null
    // Picked by hand with Fix match: always wins.
    else if (fixedPoster(programTitle) != null) fixedPoster(programTitle)
    else if (channel != null && com.nuvio.tv.livetv.data.LiveTvPosterResolver.isChannelFiller(channel, program)) {
        // A 24/7 channel whose "listing" is just the channel ("24/7 South Park" all day, or no
        // guide at all): the show's poster, by the channel's name.
        channelPoster(channel, program, urgent)
    } else {
        // Details (year, cast, description) sharpen the match; fetch them if not loaded yet.
        val full = if (program != null && channel != null) details(channel.key, program) else program
        posterResolver.posterFor(
            programTitle,
            com.nuvio.tv.livetv.data.LiveTvPosterResolver.typeHint(full, channel),
            com.nuvio.tv.livetv.data.LiveTvPosterResolver.Clues(
                year = full?.year,
                people = full?.people.orEmpty(),
                description = full?.description
            ),
            urgent = urgent
        ) ?: channel?.let { channelPoster(it, urgent = urgent) } // 24/7 channel, episode not found: the show's poster
    }

    /**
     * The poster for a recording playing here, found the way Recordings finds it: from the
     * recording's own title, description and episode (not as a channel with no guide), and
     * none for sports (the channel's logo, as in Recordings).
     */
    suspend fun recordingPosterFor(session: CatchupSession): String? {
        session.recordingPoster?.let { return it }
        if (!settings.value.showPosters) return null
        val program = session.program
        if (com.nuvio.tv.livetv.data.LiveTvPosterResolver.isSportsRecording(session.channel.name, program.title)) return null
        return posterResolver.posterFor(
            program.title,
            com.nuvio.tv.livetv.data.LiveTvPosterResolver.typeHint(program, null),
            com.nuvio.tv.livetv.data.LiveTvPosterResolver.Clues(description = program.description),
            urgent = true
        )
    }

    // ------------------------------------------------------------ show details on demand

    private val detailCache = com.nuvio.tv.livetv.data.boundedCache<String, EpgProgram>(800)

    /**
     * A show with its full details (description, cast, category, year). The guide keeps only
     * the short form of every listing in memory (much faster to load); the details of the show
     * you're looking at are fetched here, once, and remembered.
     */
    suspend fun details(channelKey: String, program: EpgProgram): EpgProgram {
        if (!repository.lightPrograms || program.description != null || program.people.isNotEmpty()) return program
        val key = "$channelKey|${program.startMs}"
        detailCache[key]?.let { return it }
        val shift = settings.value.epgOffsetMinutes * 60_000L
        val full = repository.programDetails(channelKey, program.startMs - shift) ?: return program
        val merged = program.copy(
            description = full.description,
            category = full.category,
            year = full.year,
            people = full.people,
            episode = program.episode ?: full.episode,
            icon = program.icon ?: full.icon
        )
        detailCache[key] = merged
        return merged
    }

    // ------------------------------------------------------------ 24/7 channels

    /**
     * For 24/7 channels (one show, or one star's films, all day, usually with no guide): what
     * the channel plays, from your addons, by the channel's name. "24/7 Seinfeld" -> Seinfeld's
     * description. Only for channels marked 24/7 (in the name or group), never for others.
     * If the channel's name finds nothing, the name of its one long listing is tried
     * ("24/7 South Park" as the show's title), then the playlist's original channel name.
     */
    suspend fun channelAbout(channel: LiveChannel, programTitle: String? = null, urgent: Boolean = true): com.nuvio.tv.domain.model.MetaPreview? {
        if (!com.nuvio.tv.livetv.data.LiveTvPosterResolver.is247(channel)) return null
        val names = showNames247(channel, programTitle)
        // TMDB first: it knows shows, film series, actors and films by name.
        matcher247.match(channel, names)?.let { return it.toMeta() }
        for (name in names) posterResolver.aboutTitle(name, urgent)?.let { return it }
        return null
    }

    /** The names a 24/7 channel's show can be found by, best first ("24/7: Seinfeld" -> "Seinfeld"). */
    private fun showNames247(channel: LiveChannel, programTitle: String?): List<String> =
        listOfNotNull(channel.name, programTitle?.takeIf { !LiveTvRepository.isPlaceholderTitle(it) }, channel.tvgName)
            .map { com.nuvio.tv.livetv.data.LiveTvPosterResolver.showNameOf(it) }
            // "Netflix Drama", "Horror Movies": only a genre, so no show or film to look up.
            .filter { it.length >= 2 && !com.nuvio.tv.livetv.data.LiveTvPosterResolver.isGenericName(it) }
            .distinctBy { LiveTvRepository.normalize(it) }

    /**
     * A 24/7 channel's show poster, or null for other channels. The cleaned-up channel name goes
     * through the same poster lookup as every other show in the guide (saved on the TV once
     * found, the same limits on how much runs at once); the other names are only tried if that
     * finds nothing.
     */
    suspend fun channelPoster(channel: LiveChannel, program: EpgProgram? = null, urgent: Boolean = true): String? {
        if (!settings.value.showPosters) return null
        if (com.nuvio.tv.livetv.data.LiveTvPosterResolver.isSports(channel, program)) return null
        if (!com.nuvio.tv.livetv.data.LiveTvPosterResolver.is247(channel)) return null
        // TMDB first (a show, a film series' collection cover, an actor's photo or a film);
        // your addons' catalogs if TMDB has nothing by that name.
        matcher247.match(channel, showNames247(channel, program?.title))?.let { return it.poster }
        val hint = com.nuvio.tv.livetv.data.LiveTvPosterResolver.TypeHint(
            com.nuvio.tv.livetv.data.LiveTvPosterResolver.Kind.SERIES,
            strong = false,
            weight = com.nuvio.tv.livetv.data.LiveTvPosterResolver.SHOW_247_WEIGHT
        )
        for (name in showNames247(channel, program?.title)) {
            posterResolver.posterFor(name, hint, com.nuvio.tv.livetv.data.LiveTvPosterResolver.Clues(), urgent)?.let { return it }
        }
        return null
    }

    /**
     * Find & stream in Nuvio: the movie or series this show clearly is in your addons' catalogs
     * ([onTitle]: its page opens, on the episode when the guide gives it), else Nuvio's search
     * for it ([onSearch], as before). Games and other sports events always go to search.
     */
    fun findInNuvio(program: EpgProgram, channel: LiveChannel?, onTitle: (NuvioTitle) -> Unit, onSearch: (String) -> Unit) {
        val searchTitle = com.nuvio.tv.livetv.data.LiveTvPosterResolver.searchTitleFor(program, channel)
        if (LiveTvRepository.isPlaceholderTitle(program.title) ||
            com.nuvio.tv.livetv.data.LiveTvPosterResolver.isSports(channel, program)) { onSearch(searchTitle); return }
        viewModelScope.launch {
            // Picked by hand with Fix match: that title, by its IMDb id with your own addons.
            fixFor(program.title)?.let { fix ->
                val type = fix.meta.rawType.ifBlank { fix.type }
                val series = !type.equals("movie", ignoreCase = true)
                val id = if (fix.addonBaseUrl == com.nuvio.tv.livetv.ondemand.VodMatchJson.TMDB_SOURCE) fix.meta.imdbId else fix.meta.id
                if (id.isNullOrBlank()) { onSearch(fix.meta.name); return@launch }
                val ep = if (series) guideSeasonEpisode(program.episode, program.title) else null
                onTitle(NuvioTitle(id, type, fix.addonBaseUrl.takeIf { it != com.nuvio.tv.livetv.ondemand.VodMatchJson.TMDB_SOURCE }, ep?.first, ep?.second))
                return@launch
            }
            val hint = com.nuvio.tv.livetv.data.LiveTvPosterResolver.typeHint(program, channel)
            com.nuvio.tv.livetv.record.LiveTvNotice.show("Finding \"${titleMarks(program.title).title}\" in Nuvio…")
            val looking = com.nuvio.tv.livetv.record.LiveTvNotice.current.value
            val hit = try {
                withTimeoutOrNull(6_000) {
                    // The guide's year, cast and description pick between same-named titles, the
                    // same way the poster is picked (it used to search by the name alone).
                    val full = if (channel != null) runCatching { details(channel.key, program) }.getOrDefault(program) else program
                    val clues = com.nuvio.tv.livetv.data.LiveTvPosterResolver.Clues(
                        year = full.year, people = full.people, description = full.description
                    )
                    runCatching { posterResolver.titleFor(program.title, hint, clues, urgent = true) }
                        .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.getOrNull()
                }
            } finally {
                looking?.let { com.nuvio.tv.livetv.record.LiveTvNotice.clear(it) }
            }
            if (hit == null || hit.meta.id.isBlank()) { onSearch(searchTitle); return@launch }
            val type = hit.meta.rawType.ifBlank { hit.type }
            val series = !type.equals("movie", ignoreCase = true)
            val ep = if (series) guideSeasonEpisode(program.episode, program.title) else null
            onTitle(NuvioTitle(hit.meta.id, type, hit.addonBaseUrl, ep?.first, ep?.second))
        }
    }

    /** Remembers which channels to fill in first next time (the group on screen, favorites). */
    fun rememberPriority(keys: List<String>) = repository.rememberPriority(keys)

    // ------------------------------------------------------------ channel management

    fun renameChannel(channel: LiveChannel, name: String?) = viewModelScope.launch {
        val original = repository.channels.value.firstOrNull { it.key == channel.key }?.name
        prefs.setChannelName(channel.key, name?.takeIf { it.isNotBlank() && it != original })
    }

    /** "Change Logo": the logo picked for [channel] (null: back to its own). */
    fun setChannelLogo(channel: LiveChannel, url: String?) = viewModelScope.launch {
        prefs.setChannelLogo(channel.key, url)
    }

    /** Whether [channel] has a logo picked with "Change Logo". */
    fun hasPickedLogo(channel: LiveChannel): Boolean = channel.key in userState.value.channelLogos

    /**
     * Logos for [channel], closest first: the same channel in your other playlists, your guides,
     * then the two logo libraries (their lists are fetched here, the first time, and kept a
     * week). [query]: what was typed in Search, instead of the channel's own name.
     */
    suspend fun logoChoices(
        context: android.content.Context,
        channel: LiveChannel,
        query: String,
        withLibrary: Boolean
    ): List<com.nuvio.tv.livetv.data.LogoChoice> = kotlinx.coroutines.withContext(Dispatchers.Default) {
        // Names without tags ("US: ESPN ᴿᴬᵂ" is ESPN), so they match the libraries' names.
        val clean: (String) -> String = { com.nuvio.tv.livetv.data.ChannelNameCleaner.clean(it) }
        val norm: (String) -> String = { com.nuvio.tv.livetv.data.LiveTvRepository.normalize(clean(it)) }
        val off = settings.value.logoSourcesOff.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val original = repository.channels.value.firstOrNull { it.key == channel.key }?.name
        val targets = listOfNotNull(
            norm(channel.name),
            com.nuvio.tv.livetv.data.LiveTvRepository.normalize(channel.name),
            channel.tvgName?.let { norm(it) },
            channel.tvgId?.let { com.nuvio.tv.livetv.data.LiveTvRepository.idName(it) },
            original?.let { norm(it) }
        ).filter { it.length >= 2 }.distinct()
        val words = clean(query).lowercase().split(Regex("\\s+")).map { w -> w.filter { it.isLetterOrDigit() } }.filter { it.isNotEmpty() }
        fun score(key: String): Int {
            if (key.isEmpty()) return 0
            if (words.isNotEmpty()) return if (words.all { key.contains(it) }) 50 + (if (key in targets) 50 else 0) - (key.length / 8) else 0
            var best = 0
            for (t in targets) {
                val sc = when {
                    key == t -> 100
                    (key.startsWith(t) || t.startsWith(key)) && minOf(key.length, t.length) >= 3 ->
                        70 - kotlin.math.abs(key.length - t.length).coerceAtMost(30)
                    t.length >= 4 && key.contains(t) -> 35
                    else -> 0
                }
                if (sc > best) best = sc
            }
            return best
        }
        val out = ArrayList<com.nuvio.tv.livetv.data.LogoChoice>()
        val seen = HashSet<String>()
        fun add(url: String?, name: String, from: String, group: Int, sc: Int) {
            val u = url?.trim()
            if (u.isNullOrEmpty() || sc <= 0 || !seen.add(u)) return
            out += com.nuvio.tv.livetv.data.LogoChoice(u, name, from, group, sc)
        }
        // Your other playlists (and other copies of this channel in the same one).
        if ("playlists" !in off) repository.channels.value.asSequence()
            .filter { it.key != channel.key && !it.logo.isNullOrBlank() }
            .map { it to maxOf(score(norm(it.name)), it.tvgName?.let { n -> score(norm(n)) } ?: 0) }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .take(40)
            .forEach { (c, sc) -> add(c.logo, c.name, c.sourceName, com.nuvio.tv.livetv.data.LogoChoice.PLAYLISTS, sc) }
        // Your guides.
        if ("guides" !in off) repository.epgSources.value.forEach { src ->
            src.channels.asSequence()
                .filter { !it.icon.isNullOrBlank() }
                .map { e -> e to maxOf(score(com.nuvio.tv.livetv.data.LiveTvRepository.idName(e.id)), e.names.maxOfOrNull { score(norm(it)) } ?: 0) }
                .filter { it.second > 0 }
                .sortedByDescending { it.second }
                .take(25)
                .forEach { (e, sc) -> add(e.icon, e.displayName, src.name, com.nuvio.tv.livetv.data.LogoChoice.GUIDES, sc) }
        }
        // A 24/7 channel (or a search): the show's or film's own title logos from TMDB, first.
        val is247 = com.nuvio.tv.livetv.data.LiveTvPosterResolver.is247(channel)
        if (withLibrary && "tmdb" !in off && (is247 || words.isNotEmpty())) {
            val name = clean(query).ifBlank { LiveTvSearchBridge.cleanTitle(clean(channel.name)).trim() }
            runCatching { com.nuvio.tv.livetv.data.TmdbLogos.find(name) }.getOrDefault(emptyList())
                .forEach { add(it.url, it.name, it.from, it.group, it.score) }
        }
        // The libraries.
        if (withLibrary && !("tv-logos" in off && "iptv-org" in off)) {
            com.nuvio.tv.livetv.data.LogoLibrary.entries(context, skip = off).asSequence()
                .map { it to score(it.key) }
                .filter { it.second > 0 }
                .sortedWith(compareByDescending<Pair<com.nuvio.tv.livetv.data.LogoLibrary.Entry, Int>> { it.second }.thenBy { if (it.first.from == "tv-logos") 0 else 1 })
                .take(80)
                .forEach { (e, sc) -> add(e.url, e.label, e.from, com.nuvio.tv.livetv.data.LogoChoice.LIBRARY, sc) }
        }
        // The logo libraries first (clean, consistent logos), TMDB's title logos leading for 24/7
        // channels; the logos your own playlists and guides already use always at the bottom.
        val order = if (is247) listOf(com.nuvio.tv.livetv.data.LogoChoice.TMDB, 2, 0, 1) else listOf(2, com.nuvio.tv.livetv.data.LogoChoice.TMDB, 0, 1)
        out.sortedWith(compareBy<com.nuvio.tv.livetv.data.LogoChoice>({ order.indexOf(it.group) }, { -it.score }))
    }

    fun setChannelNumber(channel: LiveChannel, number: Int?) = viewModelScope.launch {
        val original = repository.channels.value.firstOrNull { it.key == channel.key }?.number
        prefs.setChannelNumber(channel.key, number?.takeIf { it != original })
    }

    fun renameGroup(groupId: String, name: String?) = viewModelScope.launch { prefs.setGroupName(groupId, name) }

    /** Playlist id -> name, for the playlist headings in the group list. */
    val playlistNames: StateFlow<Map<String, String>> = prefs.playlists
        .map { list -> list.associate { it.id to it.name } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /** Add-on channel lists (id → whether guide matching by name is on), for their heading's menu. */
    val addonPlaylists: StateFlow<Map<String, Boolean>> = prefs.playlists
        .map { list -> list.filter { it.isAddon }.associate { it.id to it.guideNameMatch } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    fun setGuideNameMatch(playlistId: String, on: Boolean) = viewModelScope.launch { repository.setGuideNameMatch(playlistId, on) }

    fun updatePlaylistNow(playlistId: String) = repository.updatePlaylistNow(playlistId)

    fun renamePlaylist(playlistId: String, name: String) = viewModelScope.launch { repository.renamePlaylist(playlistId, name) }

    /** Playlists folded away in the group list (saved, so they stay folded next time). */
    val collapsedPlaylists = session.collapsedPlaylists

    /** The playlist picked in the guide's playlist column; null = All playlists. */
    val selectedPlaylistId = session.selectedPlaylistId

    /** Show only [id]'s groups in the guide; null shows every playlist. */
    fun selectPlaylist(id: String?) {
        session.selectedPlaylistId.value = id
    }

    fun togglePlaylistCollapsed(id: String) {
        val cur = session.collapsedPlaylists.value
        // Opening one closes the others, so two accesses never run into each other.
        val next = if (id in cur) uiState.value.groups.mapNotNull { it.section }.toSet() + cur - id else cur + id
        session.collapsedPlaylists.value = next
        viewModelScope.launch { prefs.setCollapsedPlaylists(next) }
    }

    /** Saves the whole group order at once (Reorder groups). */
    fun saveGroupOrder(ids: List<String>) {
        // Reordering by hand means "my order" from now on.
        if (settings.value.groupSort != "custom") viewModelScope.launch { prefs.updateSettings { it.copy(groupSort = "custom") } }
        if (ids.isEmpty()) return
        viewModelScope.launch { prefs.moveGroup(ids.first(), 0, ids) }
    }

    fun createGroupWith(name: String, channel: LiveChannel?) = viewModelScope.launch {
        val id = prefs.createCustomGroup(name)
        channel?.let { prefs.addToCustomGroup(id, it.key) }
    }

    /** Groups that several channels can be copied to: yours and the playlist's, not the special ones. */
    fun bulkCopyTargets(): List<ChannelGroup> = uiState.value.groups.filter { !it.special }

    /**
     * Copies all of [channels] into [groupId] (one of yours, or a playlist group) in one go.
     * Channels already in that group are skipped. Returns how many were added.
     */
    fun copyChannelsToGroup(groupId: String, channels: List<LiveChannel>): Int {
        val user = userState.value
        val isCustom = groupId.startsWith(ChannelGroup.CUSTOM_PREFIX)
        val already: Set<String> = if (isCustom) user.customGroups.firstOrNull { it.id == groupId }?.channelKeys.orEmpty().toSet()
            else user.channelCopies[groupId].orEmpty().toSet()
        val fresh = channels.filter { it.key !in already && (isCustom || it.groupId != groupId) }.distinctBy { it.key }
        if (fresh.isEmpty()) return 0
        viewModelScope.launch {
            if (isCustom) prefs.addManyToCustomGroup(groupId, fresh.map { it.key })
            else prefs.copyChannels(groupId, fresh.map { it.key })
        }
        return fresh.size
    }

    /** Makes a new group of your own holding all of [channels]. */
    fun createGroupWithChannels(name: String, channels: List<LiveChannel>) = viewModelScope.launch {
        val id = prefs.createCustomGroup(name)
        prefs.addManyToCustomGroup(id, channels.map { it.key })
    }

    fun addToGroup(groupId: String, channel: LiveChannel) = viewModelScope.launch { prefs.addToCustomGroup(groupId, channel.key) }
    fun removeFromGroup(groupId: String, channel: LiveChannel) = viewModelScope.launch { prefs.removeFromCustomGroup(groupId, channel.key) }
    fun deleteGroup(groupId: String) = viewModelScope.launch {
        prefs.deleteCustomGroup(groupId)
        if (session.currentGroupId.value == groupId) selectGroup(uiState.value.defaultGroupId)
    }

    fun channelByKey(key: String?): LiveChannel? =
        key?.let { k ->
            channelKeyLookup.find(displayChannels.value, k)
                ?: playback.playingChannel?.takeIf { it.key == k }
                ?: userState.value.favoriteStubs[k]
                ?: com.nuvio.tv.livetv.data.FavoriteKeeper.find(k)
        }

    /**
     * The channel as the current group shows it, for on-screen labels: with "Number channels
     * 1, 2, 3… in each group" on, its number in that group (as in the guide), not the playlist's.
     */
    fun shownChannel(key: String?): LiveChannel? =
        key?.let { k -> uiState.value.channels.firstOrNull { it.key == k } } ?: channelByKey(key)

    // ------------------------------------------------------------ recording

    val schedules = scheduler.schedules
    val seriesRules = scheduler.series

    /** Record a show from the guide (or cancel it if it's already set). */
    fun toggleScheduled(channel: LiveChannel, program: EpgProgram, onResult: (String) -> Unit = com.nuvio.tv.livetv.record.LiveTvNotice::show) {
        if (scheduler.isScheduled(channel.key, program)) {
            scheduler.cancel(channel.key, program.startMs)
            onResult("Recording cancelled")
            return
        }
        // On now, on a channel without catch-up: record it now (sharing the connection if you're
        // watching it). With catch-up, the whole show is saved from catch-up after it ends.
        val now = System.currentTimeMillis()
        if (channel.catchup == null && now >= program.startMs && now < program.stopMs && recorder.activeFor(channel.key) == null) {
            if (LiveTvRepository.isPlaceholderTitle(program.title)) toggleRecording(channel, onResult)
            else startRecording(channel, program.stopMs + settings.value.recordPostMinutes.coerceAtLeast(0) * 60_000L, program, onResult)
            return
        }
        onResult(scheduler.add(channel, program))
    }

    /** Record every airing of this show on this channel (or stop that). Returns a message. */
    fun toggleSeries(channel: LiveChannel, program: EpgProgram, newOnly: Boolean = false): String {
        scheduler.seriesFor(channel.key, titleMarks(program.title).title)?.let {
            scheduler.removeSeries(it.id)
            return "Stopped recording \"${it.title}\""
        }
        return scheduler.addSeries(channel, program, newOnly)
    }

    fun isSeries(channel: LiveChannel, program: EpgProgram): Boolean =
        scheduler.seriesFor(channel.key, titleMarks(program.title).title) != null

    /** Every recording (for the REC marks in the guide and the player). */
    val recordings = recorder.recordings

    /**
     * Record the show on now on [channel] (or stop the recording running on it). Recording
     * starts from now and runs to 5 minutes past the show's end (an hour with no guide). If
     * you're watching this channel, you carry on watching from the recording, so one connection
     * to the provider does both. Reports preparation and completion without blocking the UI.
     */
    fun toggleRecording(channel: LiveChannel, onResult: (String) -> Unit = com.nuvio.tv.livetv.record.LiveTvNotice::show) {
        recorder.activeFor(channel.key)?.let { running ->
            recorder.stop(running.id)
            onResult("Recording stopped. It's in Recordings.")
            return
        }
        startRecording(channel, showEndStopMs(channel) ?: (System.currentTimeMillis() + 60 * 60_000L), onResult)
    }

    /** When "until the show ends" stops: the show on now's end plus Keep Recording After. Null with no listing. */
    fun showEndStopMs(channel: LiveChannel): Long? {
        val now = System.currentTimeMillis()
        val show = currentProgram(channel.key, now)?.takeIf { !LiveTvRepository.isPlaceholderTitle(it.title) } ?: return null
        if (show.stopMs <= now) return null
        return show.stopMs + settings.value.recordPostMinutes.coerceAtLeast(0) * 60_000L
    }

    /**
     * Starts recording the channel from now, stopping at [stopAtMs]; null records until it's
     * stopped by hand (with a safety stop after [UNTIL_STOPPED_MAX_MS], so a forgotten one can't
     * fill the drive). Storage preparation runs before the player lets go of its connection.
     */
    private val startingRecordings = HashSet<String>()

    fun startRecording(channel: LiveChannel, stopAtMs: Long?, onResult: (String) -> Unit) {
        val show = currentProgram(channel.key, System.currentTimeMillis())?.takeIf { !LiveTvRepository.isPlaceholderTitle(it.title) }
        startRecording(channel, stopAtMs, show, onResult)
    }

    private fun startRecording(channel: LiveChannel, stopAtMs: Long?, show: EpgProgram?, onResult: (String) -> Unit) {
        // Custom 24/7 series channels play episodes from the add-ons: recording them is off
        // (the episode can be downloaded from its series page instead).
        if (com.nuvio.tv.livetv.data.SeriesChannels.is24Ref(channel.url)) {
            onResult("Series channels can't be recorded. Download the episode from its series page instead.")
            return
        }
        recorder.activeFor(channel.key)?.let { onResult("This channel is already recording"); return }
        if (!startingRecordings.add(channel.key)) { onResult("This recording is starting"); return }
        val now = System.currentTimeMillis()
        val guideOffsetMs = settings.value.epgOffsetMinutes * 60_000L
        val untilStopped = stopAtMs == null
        val stopAt = (stopAtMs ?: (now + UNTIL_STOPPED_MAX_MS)).coerceAtLeast(now + 60_000L)
        val title = show?.title?.let { titleMarks(it).title } ?: channel.name
        // Roughly 2 GB an hour in HD: say so if it may not fit (an hour's worth when it has no end).
        val needed = ((if (untilStopped) 60 * 60_000L else stopAt - now) / 3_600_000.0) * 2.0 * 1024 * 1024 * 1024
        onResult("Starting recording \"$title\"")
        viewModelScope.launch {
            val request = coroutineContext.job
            var handedOver = false
            try {
                val full = show?.withRecordingGuideDetails(guideOffsetMs) { repository.recordingProgramDetails(channel.key, it) }
                var freeBytes = Long.MAX_VALUE
                withContext(Dispatchers.IO) { freeBytes = recorder.freeBytes() }
                // The user may have changed channels while the recorder was starting.
                val watching = playback.playingChannel?.key == channel.key &&
                    playback.state.value.catchupTitle == null && recorder.activeFor(channel.key) == null
                val url = playback.liveUrlFor(channel)
                // Once the connection is handed over, finish committing it even if this screen
                // closes. Before that point, cancellation leaves live playback untouched.
                withContext(NonCancellable) {
                    if (watching) { playback.handOverForRecording(); handedOver = true }
                    val rec = withContext(Dispatchers.IO) {
                        recorder.start(
                            channel = channel, url = url, title = title,
                            episode = full?.episode, description = full?.description,
                            programStartMs = show?.startMs ?: 0L, programStopMs = show?.stopMs ?: 0L,
                            stopAtMs = stopAt, startDelayMs = if (watching) 1_500L else 0L,
                        )
                    }
                    if (request.isActive && handedOver && playback.playingChannel?.key == channel.key && playback.state.value.catchupTitle == null) {
                        if (rec.isRecording) playback.playFromRecording(recorder.playlistFile(rec))
                        else playback.resumeAfterRecordingFailure()
                    }
                    val until = if (untilStopped) "you stop it" else formatClock(stopAt, settings.value.use24HourClock)
                    if (request.isActive) onResult(when {
                        !rec.isRecording -> rec.problem ?: "The recording could not start"
                        freeBytes < needed -> "Recording \"$title\" until $until. Storage is low, so it may stop early."
                        else -> "Recording \"$title\" until $until"
                    })
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (request.isActive) {
                    if (handedOver && recorder.activeFor(channel.key) == null && playback.playingChannel?.key == channel.key) playback.resumeAfterRecordingFailure()
                    onResult("Couldn't start recording \"$title\": ${failure.message ?: "storage unavailable"}")
                }
            } finally {
                startingRecordings.remove(channel.key)
            }
        }
    }

    fun currentProgram(channelKey: String, at: Long = _now.value): EpgProgram? =
        programs.value[channelKey]?.firstOrNull { at >= it.startMs && at < it.stopMs }

    fun nextProgram(channelKey: String, at: Long = _now.value): EpgProgram? =
        programs.value[channelKey]?.firstOrNull { it.startMs >= at }

    /** Channel list used for up/down zapping in the full-screen player. */
    fun zapList(): List<LiveChannel> {
        val ui = uiState.value
        return if (settings.value.zapMode == ZapMode.ALL || ui.channels.isEmpty()) ui.allRows?.channels ?: ui.allVisibleChannels else ui.channels
    }

    fun zap(currentKey: String?, direction: Int): LiveChannel? {
        val list = zapList()
        if (list.isEmpty()) return null
        val dir = if (settings.value.reverseZap) -direction else direction
        val ui = uiState.value
        val key = ui.rowKey(currentKey, if (settings.value.zapMode == ZapMode.ALL || ui.channels.isEmpty()) ui.allRows else ui.selectedRows)
        val idx = list.indexOfFirst { it.key == key }
        val next = if (idx < 0) 0 else Math.floorMod(idx + dir, list.size)
        return list[next]
    }

    /** The channel with this number, looking in the current group first (numbers can repeat). */
    fun channelByNumber(number: Int): LiveChannel? =
        uiState.value.channels.firstOrNull { it.number == number }
            ?: uiState.value.allVisibleChannels.firstOrNull { it.number == number }

    // ------------------------------------------------------------ reorder / copy

    /**
     * Groups you can reorder: not Search or Recently watched (that one follows what you watch).
     * Playlist groups only with Playlist order (Name and Number sort them, so a moved channel
     * wouldn't stay put); Favorites and your own groups always (they keep your order once moved).
     */
    fun canReorder(groupId: String) = groupId != ChannelGroup.SEARCH && groupId != ChannelGroup.RECENT &&
        (settings.value.channelSort == ChannelSort.PLAYLIST || isOwnList(groupId))

    private fun isOwnList(groupId: String) =
        groupId == ChannelGroup.FAVORITES || groupId.startsWith(ChannelGroup.CUSTOM_PREFIX)

    /** "Sort by name (A–Z)" on Favorites / your own group: saves that order as the list's own. */
    fun sortListByName(groupId: String, bestFirst: Boolean = false) = viewModelScope.launch {
        if (!isOwnList(groupId)) return@launch
        // Shown Favorites keys are translated back to saved favorite keys (search stubs show
        // as their pulled-in copy), so sorting never drops a stubbed favorite to the end.
        val user = userState.value
        val shown = channelsInGroup(groupId)
        val keys = (if (bestFirst) com.nuvio.tv.livetv.data.IptvFavoriteSort.sorted(shown) { it.name } else ChannelNameSort.sort(shown)).map { ch ->
            if (groupId == ChannelGroup.FAVORITES) {
                com.nuvio.tv.livetv.data.favoriteAliasKey(user.favorites, user.favoriteStubs, ch) ?: ch.key
            } else ch.key
        }
        if (groupId == ChannelGroup.FAVORITES) prefs.setFavoritesOrder(keys) else prefs.setCustomGroupOrder(groupId, keys)
        prefs.markOwnOrder(groupId)
    }

    fun saveOrder(groupId: String, keys: List<String>) = viewModelScope.launch {
        if (isOwnList(groupId) && settings.value.channelSort != ChannelSort.PLAYLIST) prefs.markOwnOrder(groupId)
        when {
            groupId == ChannelGroup.FAVORITES -> {
                // A search stub shows as its pulled-in copy: its place is saved under its own key.
                val user = userState.value
                prefs.setFavoritesOrder(if (user.favoriteStubs.isEmpty()) keys else keys.map { key ->
                    channelByKey(key)?.let { com.nuvio.tv.livetv.data.favoriteAliasKey(user.favorites, user.favoriteStubs, it) } ?: key
                })
            }
            groupId.startsWith(ChannelGroup.CUSTOM_PREFIX) -> prefs.setCustomGroupOrder(groupId, keys)
            else -> prefs.setChannelOrder(groupId, keys)
        }
    }

    /** Copy to a playlist group, or add to one of your own groups. */
    fun copyToGroup(groupId: String, channel: LiveChannel) = viewModelScope.launch {
        if (groupId.startsWith(ChannelGroup.CUSTOM_PREFIX)) prefs.addToCustomGroup(groupId, channel.key)
        else prefs.copyChannel(groupId, channel.key)
    }

    /** True if [channel] is only in [groupId] because it was copied there. */
    fun isCopyIn(groupId: String, channel: LiveChannel): Boolean =
        channel.groupId != groupId && channel.key in userState.value.channelCopies[groupId].orEmpty()

    fun removeCopy(groupId: String, channel: LiveChannel) = viewModelScope.launch {
        prefs.removeChannelCopy(groupId, channel.key)
    }

    /** Groups a channel can be copied to (yours and the playlist's), minus the one it's in. */
    fun copyTargets(channel: LiveChannel): List<ChannelGroup> =
        uiState.value.groups.filter { g ->
            !g.special && g.id != channel.groupId &&
                (g.id.startsWith(ChannelGroup.CUSTOM_PREFIX) ||
                    channel.key !in userState.value.channelCopies[g.id].orEmpty())
        }

    fun previousChannel(): LiveChannel? = channelByKey(userState.value.previousChannelKey)

    /** The channel to start in the preview when Live TV opens ("Resume last channel in preview"). */
    suspend fun resumeCandidate(): LiveChannel? {
        val s = prefs.currentSettings()
        if (!s.resumeLastInPreview || !s.showPreview) return null
        val key = prefs.userState.first().lastChannelKey ?: return null
        val channels = withTimeoutOrNull(15_000) {
            displayChannels.first { list -> list.any { it.key == key } }
        } ?: return null
        if (skipCrashed(key)) return null
        return channels.firstOrNull { it.key == key }?.let { upperCopy(it) }
    }

    /**
     * The app closed while [key] was starting last time: don't start it by itself again (a
     * channel that freezes the app would otherwise close it every time Live TV opens).
     */
    private fun skipCrashed(key: String): Boolean {
        if (playback.crashedWhileStarting != key || session.crashNoticeShown) return false
        session.crashNoticeShown = true
        val name = displayChannels.value.firstOrNull { it.key == key }?.name ?: "the last channel"
        com.nuvio.tv.livetv.record.LiveTvNotice.show("Live TV closed while $name was starting last time, so it wasn't started again. Pick it to try again.")
        com.nuvio.tv.livetv.model.LiveTvLoadReport.add("Start-up: the app closed while $name was starting last time; not starting it by itself")
        return true
    }

    /**
     * The channel to go on with. When Favorites have it twice, the one further up: otherwise the list opened
     * at its far end every time, because the lower copy happened to be watched once.
     */
    private suspend fun upperCopy(channel: LiveChannel): LiveChannel {
        val favorites = prefs.userState.first().favorites
        val at = favorites.indexOf(channel.key)
        if (at <= 0) return channel
        val name = backupName(channel.name)
        val byKey = displayChannels.value.associateBy { it.key }
        return favorites.take(at).firstNotNullOfOrNull { key -> byKey[key]?.takeIf { backupName(it.name) == name && !skips(key) } } ?: channel
    }

    private fun skips(key: String) = playback.crashedWhileStarting == key

    /** The last watched channel, each time Live TV is opened, when "Start in Full Screen" is on. */
    suspend fun autoPlayCandidate(): LiveChannel? {
        val open = LiveTvAppOpens.count to LiveTvAppOpens.chosen
        if (session.autoPlayedForOpen == open) return null
        session.autoPlayedForOpen = open
        if (!prefs.currentSettings().autoPlayLastChannel) return null
        val key = prefs.userState.first().lastChannelKey ?: return null
        val channels = withTimeoutOrNull(15_000) {
            repository.channels.first { it.isNotEmpty() }
        } ?: return null
        if (skipCrashed(key)) return null
        return channels.firstOrNull { it.key == key }
            ?.let { c -> upperCopy(displayChannels.value.firstOrNull { it.key == c.key } ?: c) }
    }
}

/** The most channels one Channel Row list shows (a huge group would otherwise mean thousands of tiles). */
private const val ROW_LIST_MAX = 300

/** How far past the end of a show a catch-up replay keeps going (into the next shows). */
private const val CONTINUE_MS = 3L * 60 * 60 * 1000

/** How long a replay waits for the server's time zone before playing without it. */
private const val ZONE_WAIT_MS = 5_000L
/** Playlists already told this run that their server's time zone is unknown (one notice each). */
private val zoneWarned: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

/** A TMDB 24/7 match as the show info the guide's panels already know how to show. */
private fun com.nuvio.tv.livetv.data.LiveTv247Matcher.Match.toMeta() = com.nuvio.tv.domain.model.MetaPreview(
    id = "tmdb247:" + kind + ":" + title,
    type = when (kind) {
        "series" -> com.nuvio.tv.domain.model.ContentType.SERIES
        "movie", "collection" -> com.nuvio.tv.domain.model.ContentType.MOVIE
        else -> com.nuvio.tv.domain.model.ContentType.UNKNOWN
    },
    name = title,
    poster = poster,
    posterShape = com.nuvio.tv.domain.model.PosterShape.POSTER,
    background = backdrop,
    logo = null,
    description = overview,
    releaseInfo = year,
    imdbRating = rating,
    genres = emptyList()
)

/** How long catch-up sticks to TS on a provider whose HLS replays failed, before trying HLS again. */
private const val HLS_RETRY_MS = 24L * 3_600_000L

/**
 * A channel's name without what differs between copies of the same channel: a country or
 * provider prefix ("US: ", "UK | "), bracketed notes and quality or backup words ("HD", "4K",
 * "Backup", "FHD"…). "US: ESPN HD" and "ESPN (Backup)" both give "espn".
 */
// Made once (making a pattern is slow; this runs for every channel in the list).
// Raised and small-capital letters ("ᴿᴬᵂ"): tags, never part of the name (see ChannelNameCleaner).
private val TINY_LETTERS = Regex("[\\u02B0-\\u02FF\\u1D00-\\u1DBF\\u2070-\\u209F\\uA730-\\uA7FF\\u0262\\u026A\\u0274\\u0280\\u028F\\u0299\\u029C\\u029F]+")
private val BACKUP_PREFIX = Regex("""^\s*[a-z]{2,4}\s*[:|]\s*""")
private val BACKUP_PREFIX_DASH = Regex("""^\s*[a-z]{2,3}\s+-\s+""")
private val BACKUP_BRACKETS = Regex("""[\[(][^\])]*[\])]""")
// Sound layout written in the name ("5.1", "7.1", "2.0"): left in, it would read as part of the name.
private val BACKUP_AUDIO = Regex("""(?<![\d.])[257]\.[01](?![\d.])""")
private fun backupNoise(resolutions: String) =
    Regex("""\b(hd|fhd|uhd|sd|4k|8k|hevc|h\.?26[45]|$resolutions|\d{2}\s?fps|backup|bkp|bk|alt|alternate|raw|ᴴᴰ)\b""")
private val BACKUP_NOISE = backupNoise("1080[pi]?|720p?|2160p?")
/** The quality written in a channel's name ("4K", "FHD", "HD", "SD"), or null. */
private val BACKUP_QUALITY_4K = Regex("""\b(4k|uhd|2160p?)\b""")
private val BACKUP_QUALITY_FHD = Regex("""\b(fhd|1080[pi]?)\b""")
private val BACKUP_QUALITY_HD = Regex("""\b(hd|720p?)\b""")
private val BACKUP_QUALITY_SD = Regex("""\bsd\b""")

/** The quality written in a channel's name ("4K", "FHD", "HD", "SD"), or null. */
internal fun backupQuality(name: String, matchers: ChannelNameMatchers? = null): String? {
    val n = name.lowercase()
    fun contains(pattern: Regex) = matchers?.forText(pattern, n)?.find() ?: pattern.containsMatchIn(n)
    return when {
        contains(BACKUP_QUALITY_4K) -> "4K"
        contains(BACKUP_QUALITY_FHD) -> "FHD"
        contains(BACKUP_QUALITY_HD) || n.contains("ᴴᴰ") -> "HD"
        contains(BACKUP_QUALITY_SD) -> "SD"
        else -> null
    }
}

// Spaces left out, so providers that write it "itv1" and "itv 1" still count as the same channel.
internal fun backupName(name: String): String = normalizedChannelName(name, BACKUP_NOISE).replace(" ", "")

private fun normalizedChannelName(name: String, noise: Regex): String {
    // Fancy letters fold first ("ESPN ᴿᴬᵂ" reads as "ESPN RAW"): NFKC turns most raised and
    // small-capital letters into plain ones, and the rest are dropped like ChannelNameCleaner.
    var s = java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFKC)
    s = TINY_LETTERS.replace(s, " ")
    s = s.lowercase()
    s = s.replace(BACKUP_PREFIX, "")
    s = s.replace(BACKUP_PREFIX_DASH, "")
    s = s.replace(BACKUP_BRACKETS, " ")
    s = s.replace(BACKUP_AUDIO, " ")
    s = s.replace(noise, " ")
    return s.filter { it.isLetterOrDigit() || it == ' ' }.split(' ').filter { it.isNotBlank() }.joinToString(" ")
}

private val STATION_NOTE = Regex("""[\[(]([^\])]*)[\])]""")

/** The call sign or region in brackets ("FOX (WNYW)" -> "wnyw"), not quality notes like "(HD)". */
internal fun stationNote(name: String): String? =
    STATION_NOTE.findAll(name.lowercase()).map { it.groupValues[1].trim() }
        .firstOrNull { it.isNotBlank() && backupName(it).isNotBlank() }

/** The parts of the saved user state that [buildUi] reads; keep in step with it. */
internal fun sameForLiveTvLists(a: LiveUserState, b: LiveUserState): Boolean =
    a.favorites == b.favorites && a.favoritesTitle == b.favoritesTitle && a.favoriteStubs == b.favoriteStubs && a.recent == b.recent &&
        a.hiddenChannels == b.hiddenChannels && a.hiddenGroups == b.hiddenGroups &&
        a.hiddenPlaylists == b.hiddenPlaylists && a.groupTagFilters == b.groupTagFilters &&
        a.lockedGroups == b.lockedGroups && a.customGroups == b.customGroups &&
        a.channelOrder == b.channelOrder && a.groupOrder == b.groupOrder &&
        a.channelCopies == b.channelCopies && a.favoriteGroups == b.favoriteGroups && a.ownOrderLists == b.ownOrderLists

/** The guide's groups and the channels of [groupIdRaw], from your saved choices (also used by Home's row). */
internal fun buildUi(
    channels: List<LiveChannel>,
    user: LiveUserState,
    s: LiveTvSettings,
    groupIdRaw: String?,
    query: String,
    hasSrc: Boolean,
    /**
     * Home row: the asked-for group or nothing. Favorites / Recently watched work even when
     * hidden from the guide's group list, and a group that's gone shows no channels instead
     * of falling back to All channels (thousands of cards on the home screen).
     */
    exactGroup: Boolean = false,
    stations: GuideStations? = null,
    rowVisibility: LiveTvChannelVisibility? = null,
    rowOnly: Boolean = false,
    groupPage: ((String, List<LiveChannel>) -> List<LiveChannel>?)? = null
): LiveTvUiState {
    val visibility = rowVisibility ?: liveTvChannelVisibility(channels, user, s)
    val notHidden = visibility.notHidden
    val shown = visibility.shown
    val lockedIds = visibility.lockedIds
    val visible = visibility.visible
    // Only favorites, recents and copies need random access. Keep last-duplicate semantics.
    val requested = HashSet<String>().apply {
        if (!rowOnly || groupIdRaw == ChannelGroup.RECENT) addAll(user.recent)
        if (rowOnly) addAll(user.channelCopies[groupIdRaw.orEmpty()].orEmpty())
        else user.channelCopies.values.forEach { addAll(it) }
    }
    val byKey = HashMap<String, LiveChannel>()
    if (requested.isNotEmpty()) for (channel in visible) {
        if (channel.key in requested) byKey[channel.key] = channel
    }
    // A favorite shows even when its group is hidden from the group list (not when it is locked).
    val favoritePool = HashMap<String, LiveChannel>()
    if (user.favorites.isNotEmpty() && (!rowOnly || groupIdRaw == ChannelGroup.FAVORITES)) {
        val wanted = user.favorites.toHashSet()
        for (channel in notHidden) {
            if (channel.key in wanted && channel.groupId !in lockedIds) favoritePool[channel.key] = channel
        }
    }
    // What your own groups can show: also channels whose playlist group is hidden.
    // Built lazily: on huge playlists this lookup is a full extra copy of the channel
    // list, and most builds never need it (no custom groups to fill).
    val customPool by lazy(LazyThreadSafetyMode.NONE) {
        HashMap<String, LiveChannel>().also { m ->
            val wanted = HashSet<String>()
            user.customGroups.forEach { wanted.addAll(it.channelKeys) }
            notHidden.forEach { if (it.key in wanted && it.groupId !in lockedIds) m[it.key] = it }
        }
    }
    // Pulled-in add-on channels by add-on identity, built only if a favorited search stub
    // needs it: a stub whose channel has since been pulled into a list shows that copy.
    val importedByIdentity by lazy(LazyThreadSafetyMode.NONE) {
        val m = HashMap<String, LiveChannel>()
        for (ch in visible) {
            val identity = com.nuvio.tv.livetv.data.addonIdentityOf(ch)
            if (identity != null && identity !in m) m[identity] = ch
        }
        m
    }
    // Identities whose pulled-in copy is hidden or in a locked group: a stub for one of those
    // must not resurrect it in Favorites under its search group id.
    val suppressedIdentities by lazy(LazyThreadSafetyMode.NONE) {
        val s = HashSet<String>()
        for (ch in channels) {
            if (ch.key in user.hiddenChannels || ch.groupId in lockedIds) {
                com.nuvio.tv.livetv.data.addonIdentityOf(ch)?.let { s.add(it) }
            }
        }
        s
    }
    val favorites = if (rowOnly && groupIdRaw != ChannelGroup.FAVORITES) emptyList() else user.favorites.mapNotNull { key ->
        favoritePool[key]?.also { com.nuvio.tv.livetv.data.FavoriteKeeper.seen(it) } ?: user.favoriteStubs[key]?.let { stub ->
            if (key in user.hiddenChannels) return@let null
            val identity = com.nuvio.tv.livetv.data.AddonChannels.refIdentity(stub.url)
            when {
                identity == null -> stub
                identity in suppressedIdentities -> null
                else -> importedByIdentity[identity] ?: stub
            }
        } ?: com.nuvio.tv.livetv.data.FavoriteKeeper.find(key)?.takeIf { key !in user.favoriteStubs && key !in user.hiddenChannels && it.groupId !in lockedIds }
    }.distinctBy { it.key }
    val recent = if (rowOnly && groupIdRaw != ChannelGroup.RECENT) emptyList() else user.recent.mapNotNull { byKey[it] }

    fun sorted(list: List<LiveChannel>): List<LiveChannel> = sortLiveTvChannels(list, s.channelSort)
    // Needed for search/zapping in every result. All channels can share it; favorites/custom
    // lists keep their own stable tie ordering. PLAYLIST still returns visible directly.
    val sortedVisible by lazy(LazyThreadSafetyMode.NONE) { sorted(visible) }

    /**
     * With Playlist order, your order from "Reorder channels" wins. A channel you haven't placed
     * (one that was hidden when you reordered, or a new one) goes right after the channel above
     * it in the normal order, not at the bottom of the group. Name (A–Z) and Channel number sort
     * every group, reordered ones included (the saved order comes back with Playlist order).
     */
    fun ordered(groupId: String, list: List<LiveChannel>): List<LiveChannel> {
        val order = user.channelOrder[groupId]?.takeIf { s.channelSort == ChannelSort.PLAYLIST }
            ?: return if (list === visible) sortedVisible else sorted(list)
        val byKeyHere = list.associateBy { it.key }
        val placed = order.mapNotNull { byKeyHere[it] }.distinctBy { it.key }
        val placedKeys = placed.mapTo(HashSet()) { it.key }
        if (placedKeys.size == list.size) return placed
        // Each unplaced channel waits behind the nearest placed channel above it.
        val behind = HashMap<String?, MutableList<LiveChannel>>()
        var above: String? = null
        for (c in if (list === visible) sortedVisible else sorted(list)) {
            if (c.key in placedKeys) above = c.key else behind.getOrPut(above) { ArrayList() } += c
        }
        val out = ArrayList<LiveChannel>(list.size)
        behind[null]?.let { out += it }
        for (p in placed) {
            out += p
            behind[p.key]?.let { out += it }
        }
        return out
    }

    /** A playlist group's own channels plus channels copied into it. */
    fun groupChannels(groupId: String): List<LiveChannel> {
        val own = groupPage?.invoke(groupId, visible) ?: visible.filter { it.groupId == groupId }
        if (user.channelCopies[groupId].isNullOrEmpty()) return own
        val ownKeys = own.mapTo(HashSet()) { it.key }
        val copies = user.channelCopies[groupId].orEmpty().mapNotNull { byKey[it] }.filter { it.key !in ownKeys }
        return own + copies
    }

    fun countRows(list: List<LiveChannel>): Int =
        stations?.let { index -> list.mapTo(HashSet()) { index.station(it.key) }.size } ?: list.size
    fun select(groupId: String): List<LiveChannel> = when {
        groupId == ChannelGroup.ALL && s.showAllChannelsGroup -> ordered(ChannelGroup.ALL, visible)
        // Favorites follow Name / Number sort, until you move a channel in them by hand:
        // from then on they keep your order (picking a sort again in Settings undoes that).
        groupId == ChannelGroup.FAVORITES -> if (groupId in user.ownOrderLists) favorites else sorted(favorites)
        groupId == ChannelGroup.RECENT -> recent
        groupId == ChannelGroup.SEARCH -> {
            val q = query.trim()
            if (q.isEmpty()) emptyList() else sorted(visible.filter {
                it.name.contains(q, ignoreCase = true) || it.number.toString() == q
            })
        }
        groupId in lockedIds -> emptyList()
        groupId.startsWith(ChannelGroup.CUSTOM_PREFIX) -> {
            // Your own groups work like Favorites: sorted, or your order once you've moved one.
            val own = user.customGroups.firstOrNull { it.id == groupId }?.channelKeys?.mapNotNull { customPool[it] }.orEmpty()
            if (groupId in user.ownOrderLists) own else sorted(own)
        }
        else -> {
            val orderedGroup = ordered(groupId, groupChannels(groupId))
            if (orderedGroup is GuideGroupPages.RangeList) {
                val keys = HashSet<String>()
                if (orderedGroup.all { keys.add(it.key) }) orderedGroup else orderedGroup.distinctBy { it.key }
            } else orderedGroup.distinctBy { it.key }
        }
    }
    // Home consumes only a single group's membership. Never compute unrelated
    // group counts, station rows or the all-channel sort for these calls.
    if (rowOnly) {
        require(exactGroup && stations == null)
        val id = groupIdRaw.orEmpty()
        val members = select(id)
        val sequential = s.sequentialNumbers || id == ChannelGroup.FAVORITES
        return LiveTvUiState(selectedGroupId = id, channels =
            if (sequential && id != ChannelGroup.SEARCH) numberedChannels(members) else members)
    }

    val groups = mutableListOf<ChannelGroup>()
    groups += ChannelGroup(ChannelGroup.SEARCH, com.nuvio.tv.core.i18n.tr("Search"), 0, special = true)
    if (s.showFavoritesGroup) groups += ChannelGroup(ChannelGroup.FAVORITES, user.favoritesTitle, countRows(favorites), special = true)
    if (s.showRecentGroup) groups += ChannelGroup(ChannelGroup.RECENT, com.nuvio.tv.core.i18n.tr("Recently watched"), countRows(recent), special = true)
    if (s.showAllChannelsGroup) groups += ChannelGroup(ChannelGroup.ALL, com.nuvio.tv.core.i18n.tr("All channels"), countRows(visible), special = true)

    // Your own groups first, then the playlist's groups, then the saved order on top.
    val regular = mutableListOf<ChannelGroup>()
    val custom = user.customGroups
        .filter { it.id !in user.hiddenGroups }
        .map { g -> ChannelGroup(g.id, g.name, if (stations == null) g.channelKeys.count { it in customPool } else countRows(g.channelKeys.mapNotNull(customPool::get)), locked = g.id in lockedIds) }
    regular += custom
    class GroupCount(val title: String, var count: Int = 0)
    val playlistGroups = LinkedHashMap<String, GroupCount>()
    val groupStations = if (stations != null) HashMap<String, MutableSet<String>>() else null
    val groupSource = HashMap<String, String>()
    val sourceIndex = HashMap<String, Int>()
    shown.forEach { c ->
        groupSource.putIfAbsent(c.groupId, c.sourceId)
        sourceIndex.putIfAbsent(c.sourceId, sourceIndex.size)
        if (stations != null && !groupStations!!.getOrPut(c.groupId) { HashSet() }.add(stations.station(c.key))) return@forEach
        playlistGroups.getOrPut(c.groupId) { GroupCount(c.group) }.count++
    }

    // Each playlist's groups in the provider's own order where it gave one (Xtream logins),
    // not the order their channels happen to come in. Groups it didn't name follow.
    val providerRanks = com.nuvio.tv.livetv.model.PlaylistGroupOrder.ranks
    val playlistGroupList = if (providerRanks.isEmpty()) playlistGroups.entries.toList()
    else playlistGroups.entries.sortedWith(
        compareBy({ sourceIndex[groupSource[it.key]] ?: Int.MAX_VALUE }, { providerRanks[it.key] ?: Int.MAX_VALUE })
    )
    playlistGroupList.forEach { (id, v) ->
        val copied = user.channelCopies[id].orEmpty().count { k ->
            byKey[k]?.let { it.groupId != id && (stations == null || groupStations!!.getValue(id).add(stations.station(k))) } == true
        }
        regular += ChannelGroup(id, v.title, v.count + copied, sourceId = groupSource[id], locked = id in lockedIds)
    }
    val orderIndex = user.groupOrder.withIndex().associate { (i, id) -> id to i }
    val orderedRegular = when (s.groupSort) {
        // As the playlist lists them (your own groups first).
        "playlist" -> regular
        // A–Z is one list across every playlist shown (not playlist by playlist).
        "name" -> regular.sortedWith(
            compareBy<ChannelGroup>(
                { g -> if (g.sourceId == null) -1 else 0 },
                { g -> g.title.lowercase() }
            )
        )
        // Your order (Reorder groups). A group you haven't placed yet (e.g. one just added in
        // the playlist) goes right after the group above it in the playlist.
        else -> if (orderIndex.isEmpty()) regular else {
            val result = regular.filter { it.id in orderIndex }.sortedBy { orderIndex[it.id] }.toMutableList()
            regular.forEachIndexed { i, g ->
                if (g.id !in orderIndex) {
                    val above = if (i > 0) result.indexOfFirst { it.id == regular[i - 1].id } else -1
                    result.add(above + 1, g)
                }
            }
            result
        }
    }
    // Favorite groups (starred from the group menu) go first, in the order above.
    val pinned = if (user.favoriteGroups.isEmpty()) orderedRegular else {
        val (fav, rest) = orderedRegular.partition { it.id in user.favoriteGroups }
        fav.map { it.copy(favorite = true) } + rest
    }
    groups += pinned

    val defaultGroupId = when {
        s.showAllChannelsGroup -> ChannelGroup.ALL
        pinned.isNotEmpty() -> pinned.first().id
        s.showFavoritesGroup -> ChannelGroup.FAVORITES
        else -> ChannelGroup.ALL
    }
    val groupId = if (exactGroup) groupIdRaw ?: "" else groupIdRaw?.takeIf { id -> groups.any { it.id == id } } ?: defaultGroupId
    val rawList = select(groupId)
    val selectedRows = stations?.rows(rawList)
    // Search shows every copy (stations would collapse duplicates to one representative).
    val guideList = if (groupId == ChannelGroup.SEARCH) rawList else selectedRows?.channels ?: rawList
    val allRows = if (rawList === sortedVisible) selectedRows else stations?.rows(sortedVisible)
    // TiviMate's number override: 1, 2, 3… in the order the group shows them. Favorites always
    // number this way: the playlist number is meaningless once a favorite is moved up or down.
    val sequential = s.sequentialNumbers || groupId == ChannelGroup.FAVORITES
    val list = if (sequential && groupId != ChannelGroup.SEARCH) {
        numberedChannels(guideList)
    } else guideList
    return LiveTvUiState(
        groups = groups,
        selectedGroupId = groupId,
        channels = list,
        stations = stations, selectedRows = selectedRows, allRows = allRows,
        ungroupedChannels = if (stations == null) list else rawList,
        allVisibleChannels = sortedVisible,
        hasSources = hasSrc,
        searchQuery = query,
        orderableGroupIds = pinned.map { it.id },
        customGroups = custom,
        defaultGroupId = defaultGroupId
    )
}

internal fun channelInGroup(channel: LiveChannel, groupId: String, user: LiveUserState): Boolean = when {
    groupId == ChannelGroup.ALL -> true
    groupId == ChannelGroup.FAVORITES -> channel.key in user.favorites || run {
        // A pulled-in copy of a favorited search stub counts as the favorite it shows as.
        // Only stubs whose key is actually favorited count (an orphan stub shows nowhere).
        val identity = com.nuvio.tv.livetv.data.addonIdentityOf(channel) ?: return@run false
        val favs = user.favorites.toSet()
        user.favoriteStubs.values.any { stub ->
            stub.key in favs && com.nuvio.tv.livetv.data.AddonChannels.refIdentity(stub.url) == identity
        }
    }
    groupId == ChannelGroup.RECENT -> channel.key in user.recent
    groupId.startsWith(ChannelGroup.CUSTOM_PREFIX) ->
        user.customGroups.firstOrNull { it.id == groupId }?.channelKeys?.contains(channel.key) == true
    else -> channel.groupId == groupId || channel.key in user.channelCopies[groupId].orEmpty()
}
