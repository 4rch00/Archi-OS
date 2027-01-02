package com.nuvio.tv.ui.screens.stream

import com.nuvio.tv.core.streams.isOnlyLive
import android.content.Context
import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.R
import com.nuvio.tv.core.debrid.DebridStreamPresentation
import com.nuvio.tv.core.downloads.VodDownloads
import com.nuvio.tv.livetv.model.LiveTvSettings
import com.nuvio.tv.ui.screens.player.PlayerPlaybackNetworking
import com.nuvio.tv.core.debrid.DirectDebridResolveResult
import com.nuvio.tv.core.debrid.DirectDebridResolver
import com.nuvio.tv.core.debrid.DirectDebridStreamPreparer
import com.nuvio.tv.core.plugin.PluginManager
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.torrent.TorrentSettings
import com.nuvio.tv.core.torrent.TorrentService
import com.nuvio.tv.core.torrent.TorrentState
import com.nuvio.tv.core.player.StreamAutoPlayPolicy
import com.nuvio.tv.core.player.StreamAutoPlaySelector
import com.nuvio.tv.core.tracking.TrackingMediaKind
import com.nuvio.tv.core.tracking.TrackingMediaReference
import com.nuvio.tv.core.tracking.TrackingScrobbleAction
import com.nuvio.tv.core.tracking.TrackingScrobbleCoordinator
import com.nuvio.tv.core.tracking.TrackingScrobbleEvent
import com.nuvio.tv.core.tracking.buildTrackingMediaReference
import com.nuvio.tv.core.util.parseRuntimeMinutes
import com.nuvio.tv.core.streams.StreamBadgePresentation
import com.nuvio.tv.core.streams.YouTubeStreamResolver
import com.nuvio.tv.data.local.BadStreamLinks
import com.nuvio.tv.core.player.isDebridSource
import com.nuvio.tv.data.local.PlayerPreference
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.local.PlayerSettingsDataStore
import com.nuvio.tv.data.local.StreamAutoPlayMode
import com.nuvio.tv.data.local.StreamBadgeSettingsDataStore
import com.nuvio.tv.data.local.CachedStreamLink
import com.nuvio.tv.data.local.StreamLinkCacheDataStore
import com.nuvio.tv.data.local.BingeGroupCacheDataStore
import com.nuvio.tv.data.mediaserver.ServerPlayback
import com.nuvio.tv.data.mediaserver.ServerPlaybackTarget
import com.nuvio.tv.data.mediaserver.ServerStreams
import com.nuvio.tv.data.mediaserver.serverPlaybackMessageRes
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.model.StreamDebridCacheState
import com.nuvio.tv.domain.model.enabledAddons
import com.nuvio.tv.domain.repository.AddonRepository
import com.nuvio.tv.domain.repository.MetaRepository
import com.nuvio.tv.domain.repository.StreamRepository
import com.nuvio.tv.domain.repository.WatchProgressRepository
import com.nuvio.tv.ui.components.SourceChipItem
import com.nuvio.tv.ui.components.SourceChipStatus
import com.nuvio.tv.ui.screens.player.AutoPlayResolveAttempt
import com.nuvio.tv.ui.screens.player.SourceFallbackHandoff
import com.nuvio.tv.ui.screens.player.StreamSidecarSubtitles
import com.nuvio.tv.ui.screens.player.nextSourceFallbackCandidate
import com.nuvio.tv.ui.screens.player.resolveWithSourceFallback
import com.nuvio.tv.ui.util.localizedGenreLabel
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

private const val TAG = "StreamScreenViewModel"
private const val DIRECT_AUTOPLAY_HARD_TIMEOUT_MS = 60_000L
private const val STREAM_FILTER_PAGE_SIZE = 100
private const val STREAM_UI_COALESCE_MS = 250L

@HiltViewModel
class StreamScreenViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val streamRepository: StreamRepository,
    private val addonRepository: AddonRepository,
    private val pluginManager: PluginManager,
    private val metaRepository: MetaRepository,
    private val playerSettingsDataStore: PlayerSettingsDataStore,
    private val streamLinkCacheDataStore: StreamLinkCacheDataStore,
    private val streamBadgePresentation: StreamBadgePresentation,
    streamBadgeSettingsDataStore: StreamBadgeSettingsDataStore,
    private val bingeGroupCacheDataStore: BingeGroupCacheDataStore,
    private val liveTvPreferences: com.nuvio.tv.livetv.data.LiveTvPreferences,
    private val torrentSettings: TorrentSettings,
    private val watchProgressRepository: WatchProgressRepository,
    private val trackingScrobbleCoordinator: TrackingScrobbleCoordinator,
    private val directDebridResolver: DirectDebridResolver,
    private val directDebridStreamPreparer: DirectDebridStreamPreparer,
    private val debridStreamPresentation: DebridStreamPresentation,
    private val youTubeStreamResolver: YouTubeStreamResolver,
    private val externalPlaybackTracker: com.nuvio.tv.core.player.ExternalPlaybackTracker,
    private val subtitleRepository: com.nuvio.tv.domain.repository.SubtitleRepository,
    private val subtitleFileCache: com.nuvio.tv.core.player.SubtitleFileCache,
    private val torrentService: TorrentService,
    private val usenetSourceSettings: com.nuvio.tv.core.usenet.UsenetSourceSettings,
    private val serverStreams: ServerStreams,
    private val serverPlayback: ServerPlayback,
    party: com.nuvio.tv.core.party.PartyRepository,
    profileManager: com.nuvio.tv.core.profile.ProfileManager,
    savedStateHandle: SavedStateHandle
) : ViewModel() {
    private var autoPlayHandledForSession = false
    private var directAutoPlayModeInitializedForSession = false
    private var directAutoPlayFlowEnabledForSession = false

    /** The add-ons the auto source selection picked from, so its fallback picks by the same rules. */
    private var autoPlayInstalledAddonNames: Set<String> = emptySet()
    private var isTorrentStreamStarted = false
    private var streamLoadJob: Job? = null
    private var streamLoadScope: kotlinx.coroutines.CoroutineScope? = null
    private var streamLoadCompleted = false
    private val usenetPrefetchOwner = Any()
    private var usenetSelectionStarted = false
    private var sourceChipErrorDismissJob: Job? = null
    private var pendingCacheSaveJob: Job? = null
    private var streamBadgePresentationJob: Job? = null
    private var streamFilterExpandJob: Job? = null
    private var streamFilterFullList: List<Stream> = emptyList()
    // Best quality first (Settings > Playback > Stream Selection > Sort sources).
    @Volatile private var listSort = com.nuvio.tv.data.local.StreamListSort.SOURCE_ORDER
    /** The add-on names in the order the user set them. Source order and Play best follow it. */
    @Volatile private var addonOrderNames: List<String> = emptyList()
    /** The add-ons' own order, before the user's choice. */
    @Volatile private var ownSourceOrder: List<String> = emptyList()
    @Volatile private var listInstantOnly = false
    /** Settings > Quality rules > "Skip sorting on All": the All view stays in add-on order. */
    @Volatile private var listPlayBestEnabled = true
    @Volatile private var listFilters = com.nuvio.tv.core.player.StreamListFilters()
    @Volatile private var listRememberChoices = true
    @Volatile private var listQualityRules: com.nuvio.tv.domain.model.DebridStreamPreferences? = null
    @Volatile private var listLowQuality = com.nuvio.tv.core.player.LowQualityGroups.PUSH_DOWN
    @Volatile private var listOrder: com.nuvio.tv.core.player.StreamListOrder? = null
    private var listOrderJob: Job? = null
    private val listOrderLock = Any()

    /** Which links the current Instant only / Filters / bad-link state keeps, per link instance (see viewOf). */
    private class KeepMemo(
        val instantOnly: Boolean,
        val filters: com.nuvio.tv.core.player.StreamListFilters,
        val badVersion: Int,
        val keep: java.util.IdentityHashMap<Stream, Boolean>
    )
    @Volatile private var keepMemo: KeepMemo? = null

    /** The finished list of the last viewOf, reused when the same links are kept and the ordering inputs are unchanged. */
    private class ViewMemo(
        val chosen: List<Stream>,
        val sort: com.nuvio.tv.data.local.StreamListSort,
        val skipSort: Boolean,
        val addonOrder: List<String>,
        val order: com.nuvio.tv.core.player.StreamListOrder?,
        val filters: com.nuvio.tv.core.player.StreamListFilters,
        val result: List<Stream>,
        val lastUsed: CachedStreamLink?
    )
    @Volatile private var viewMemo: ViewMemo? = null

    /**
     * badgeMergeKey() per link instance (a pure function of the immutable link). Building that string for
     * every link on every pass is what StreamListOrder.covers/apply spent their time on. Used from the main
     * thread and from the ranking coroutine, so access is guarded; viewOf prunes it to the current links.
     */
    private val mergeKeyCache = java.util.IdentityHashMap<Stream, String>()
    private fun mergeKeyOf(stream: Stream): String = synchronized(mergeKeyCache) {
        mergeKeyCache[stream] ?: stream.badgeMergeKey().also { mergeKeyCache[stream] = it }
    }
    private fun pruneMergeKeys(live: java.util.IdentityHashMap<Stream, Boolean>) {
        synchronized(mergeKeyCache) {
            if (mergeKeyCache.size <= live.size + 64) return
            val iter = mergeKeyCache.keys.iterator()
            while (iter.hasNext()) if (!live.containsKey(iter.next())) iter.remove()
        }
    }

    /** A link with its sort keys read once, so the stable sort compares plain numbers. */
    private class Ranked(val stream: Stream, val k1: Long, val k2: Long = 0L)

    private fun List<Stream>.sortedRanked(comparator: Comparator<Ranked>, key1: (Stream) -> Long, key2: (Stream) -> Long = { 0L }): List<Stream> {
        val items = Array(size) { val s = this[it]; Ranked(s, key1(s), key2(s)) }
        java.util.Arrays.sort(items, comparator) // stable (TimSort), like sortedWith
        return List(items.size) { items[it].stream }
    }
    // Coalescing of the UI-facing rebuild while batches stream in. Every batch is accepted at once into
    // pendingStreamUiApply (the latest raw groups); only the expensive recompute (badge merge, viewOf, state
    // write) is held back to at most once per STREAM_UI_COALESCE_MS, with one trailing run. Guarded by streamUiLock.
    private val streamUiLock = Any()
    private var pendingStreamUiApply: (() -> Unit)? = null
    private var pendingViewRebuild = false
    private var streamUiTrailingJob: Job? = null
    private var lastStreamUiApplyAt = 0L

    /** Runs whatever recompute is still waiting, now. Main thread only. Safe to call when nothing is pending. */
    private fun flushPendingStreamUi() {
        val batch: (() -> Unit)?
        val rebuild: Boolean
        synchronized(streamUiLock) {
            streamUiTrailingJob?.cancel()
            streamUiTrailingJob = null
            batch = pendingStreamUiApply
            rebuild = pendingViewRebuild
            pendingStreamUiApply = null
            pendingViewRebuild = false
            if (batch != null || rebuild) lastStreamUiApplyAt = android.os.SystemClock.elapsedRealtime()
        }
        batch?.invoke()
        if (rebuild) rebuildViewFromState()
    }

    /** Drops anything pending without running it (a new load starts, or the load is cancelled). */
    private fun discardPendingStreamUi(resetClock: Boolean) {
        synchronized(streamUiLock) {
            streamUiTrailingJob?.cancel()
            streamUiTrailingJob = null
            pendingStreamUiApply = null
            pendingViewRebuild = false
            viewRequestSeq += 1 // a list build still running for the old load must not write into the new one
            if (resetClock) lastStreamUiApplyAt = 0L
        }
    }

    /** Re-lists the current view from the state's streams (see rebuildViewAsync). Main thread only. */
    private fun rebuildViewFromState() = rebuildViewAsync()

    /** Lock for the list build: it keeps per-link memos, so only one build may run at a time. */
    private val viewLock = Any()

    /**
     * One background thread at background priority for the heavy stream work (stream-detail prep, list build,
     * ranking, badges). The screen keeps the TV's processor; this work runs one job at a time, latest-wins.
     */
    private val heavyWorkDispatcher by lazy {
        java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
            Thread {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
                runnable.run()
            }.apply {
                isDaemon = true
                name = "StreamListWork"
            }
        }.asCoroutineDispatcher()
    }

    /** Number of the newest list request. Only that request's result is written. Guarded by streamUiLock. */
    private var viewRequestSeq = 0L

    /** The list settings one view is built from, read on the main thread so the build can run elsewhere. */
    private class ViewSettings(
        val sort: com.nuvio.tv.data.local.StreamListSort,
        val instantOnly: Boolean,
        val filters: com.nuvio.tv.core.player.StreamListFilters,
        val playBestEnabled: Boolean,
        val addonOrder: List<String>,
        val order: com.nuvio.tv.core.player.StreamListOrder?
    )

    private fun currentViewSettings(): ViewSettings = ViewSettings(
        sort = listSort,
        instantOnly = listInstantOnly,
        filters = listFilters,
        playBestEnabled = listPlayBestEnabled,
        addonOrder = addonOrderNames,
        order = listOrder
    )

    /**
     * Re-lists the current view from the state's streams, keeping the already shown page size. The list is built
     * on a background dispatcher; only the page is written on the main thread. Only the newest request writes, so an
     * older, slower build can't replace a newer list. Main thread only (it reads the state and takes the request number).
     */
    private fun rebuildViewAsync() {
        val seq = synchronized(streamUiLock) { ++viewRequestSeq }
        val snapshot = _uiState.value
        val all = snapshot.allStreams
        val addonFilter = snapshot.selectedAddonFilter
        val settings = currentViewSettings()
        viewModelScope.launch(heavyWorkDispatcher) {
            val full = viewOf(all, addonFilter, settings)
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                val latest = synchronized(streamUiLock) { seq == viewRequestSeq }
                if (!latest) return@withContext
                streamFilterFullList = full
                updateUiStateIfChanged { state ->
                    val pageEnd = state.filteredStreams.size
                        .coerceAtLeast(STREAM_FILTER_PAGE_SIZE.coerceAtMost(full.size))
                        .coerceAtMost(full.size)
                    state.copy(
                        filteredStreams = if (pageEnd >= full.size) full else full.subList(0, pageEnd),
                        isLoading = if (state.allStreams.isEmpty()) state.isLoading else false
                    )
                }
            }
        }
    }

    /**
     * Asks for the list to be re-listed from the state's streams (a prepared link replaced an original). Safe from
     * any thread; the rebuild runs at most every STREAM_UI_COALESCE_MS on the load scope.
     */
    private fun requestViewRebuild(scope: kotlinx.coroutines.CoroutineScope) {
        synchronized(streamUiLock) {
            pendingViewRebuild = true
            if (streamUiTrailingJob?.isActive == true) return
            val wait = (STREAM_UI_COALESCE_MS - (android.os.SystemClock.elapsedRealtime() - lastStreamUiApplyAt))
                .coerceIn(0L, STREAM_UI_COALESCE_MS)
            streamUiTrailingJob = scope.launch {
                delay(wait)
                flushPendingStreamUi()
            }
        }
    }

    private var streamBadgePresentationRequestId = 0L
    private var badgedAddonNames: Set<String> = emptySet()
    private var playbackMetaVideos: List<Video>? = null

    private val embeddedStreamGroupName: String by lazy {
        context.getString(R.string.stream_embedded_group)
    }
    private val embeddedStreamFallbackName: String by lazy {
        context.getString(R.string.stream_embedded_fallback_name)
    }

    private val videoId: String = savedStateHandle["videoId"] ?: ""
    private val contentType: String = savedStateHandle["contentType"] ?: ""
    private val title: String = savedStateHandle["title"] ?: ""
    private val poster: String? = savedStateHandle.getOptionalString("poster")
    private val backdrop: String? = savedStateHandle.getOptionalString("backdrop")
    private val logo: String? = savedStateHandle.getOptionalString("logo")
    private val season: Int? = savedStateHandle.get<String>("season")?.toIntOrNull()
    private val episode: Int? = savedStateHandle.get<String>("episode")?.toIntOrNull()
    private val episodeName: String? = savedStateHandle.getOptionalString("episodeName")
    private val runtime: Int? = savedStateHandle.get<String>("runtime")?.toIntOrNull()
    private val genres: String? = savedStateHandle.getOptionalString("genres")
    private val year: String? = savedStateHandle.getOptionalString("year")
    private val contentId: String? = savedStateHandle.getOptionalString("contentId")
    private val contentName: String? = savedStateHandle.getOptionalString("contentName")
    private val contentLanguage: String? = savedStateHandle.getOptionalString("contentLanguage")
    private val playbackProfileId: Int = savedStateHandle.get<String>("profileId")?.toIntOrNull()
        ?: profileManager.activeProfileId.value
    private val manualSelection: Boolean = savedStateHandle.get<String>("manualSelection")
        ?.toBooleanStrictOrNull()
        ?: false
    private val streamCacheKey: String = "${contentType.lowercase()}|$videoId"
    private val partyKey: String = com.nuvio.tv.core.party.partyMediaKey(
        metaType = contentType,
        metaId = contentId ?: videoId.substringBefore(":"),
        season = season,
        episode = episode
    )

    val partySource: StateFlow<com.nuvio.tv.core.party.PartySource?> = party.state
        .map { state -> state.party?.media?.takeIf { it.key == partyKey }?.source }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val sharedStream: StateFlow<SharedStream?> = combine(party.state, party.sharedStream) { state, stream ->
        val current = state.party
        if (current == null || current.isHost || stream == null || stream.mediaKey != partyKey) {
            null
        } else {
            SharedStream(
                hostName = current.member(current.hostMemberId)?.displayName.orEmpty(),
                stream = stream.toStream()
            )
        }
    }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _uiState = MutableStateFlow(
        StreamScreenUiState(
            videoId = videoId,
            contentType = contentType,
            title = title,
            poster = poster,
            backdrop = backdrop,
            logo = logo,
            season = season,
            episode = episode,
            episodeName = episodeName,
            runtime = runtime,
            genres = genres,
            year = year
        )
    )
    val uiState: StateFlow<StreamScreenUiState> = _uiState.asStateFlow()
    val watchProgress = run {
        val id = contentId ?: videoId.substringBefore(":")
        if (season != null && episode != null) {
            watchProgressRepository.getEpisodeProgress(id, season, episode, playbackProfileId)
        } else {
            watchProgressRepository.getProgress(id, playbackProfileId)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val streamBadgeSettings = streamBadgeSettingsDataStore.settings

    val playerPreference = playerSettingsDataStore.playerSettings
        .map { it.playerPreference }
        .distinctUntilChanged()

    val p2pEnabled = torrentSettings.settings
        .map { it.p2pEnabled }
        .distinctUntilChanged()

    fun enableP2p() = torrentSettings.setP2pEnabled(true)

    private inline fun updateUiStateIfChanged(
        transform: (StreamScreenUiState) -> StreamScreenUiState
    ) {
        _uiState.update { state ->
            val next = transform(state)
            if (next == state) state else next
        }
    }

    private fun scheduleStreamBadgePresentation(groups: List<AddonStreams>) {
        // Only process addon groups that haven't been badged yet
        val newGroups = groups.filter { it.addonName !in badgedAddonNames }
        if (newGroups.isEmpty()) return

        // Don't cancel a running job — let it finish its current addons.
        // After it completes, it will check for any new addons that arrived.
        if (streamBadgePresentationJob?.isActive == true) return

        streamBadgePresentationJob = viewModelScope.launch(heavyWorkDispatcher) {
            // Nothing can match without active filters, so skip rebuilding the
            // stream lists for every chunk.
            if (!streamBadgePresentation.hasActiveFilters()) {
                badgedAddonNames = badgedAddonNames + newGroups.map { it.addonName }.toSet()
                return@launch
            }
            var pending = newGroups
            while (pending.isNotEmpty()) {
                val allNewStreams = pending.flatMap { it.streams }
                val chunks = allNewStreams.chunked(5)
                for (chunk in chunks) {
                    ensureActive()
                    val chunkGroup = AddonStreams(addonName = "", addonLogo = null, streams = chunk)
                    val badgedChunk = streamBadgePresentation.apply(listOf(chunkGroup))
                        .firstOrNull()?.streams ?: chunk
                    ensureActive()
                    val badgedByKey = badgedChunk.associateBy { it.badgeMergeKey() }
                    updateUiStateIfChanged { state ->
                        val updatedAddonStreams = state.addonStreams.map { group ->
                            group.copy(
                                streams = group.streams.map { stream ->
                                    badgedByKey[stream.badgeMergeKey()] ?: stream
                                }
                            )
                        }
                        val updatedAllStreams = updatedAddonStreams.flatMap { it.streams }
                        state.copy(
                            addonStreams = updatedAddonStreams,
                            allStreams = updatedAllStreams
                        )
                    }
                    // The list over these links is rebuilt off the main thread, coalesced with other rebuilds.
                    requestViewRebuild(viewModelScope)
                }
                // Mark processed addons as done
                badgedAddonNames = badgedAddonNames + pending.map { it.addonName }.toSet()
                // Check if new addons arrived while we were processing
                val currentAddons = _uiState.value.addonStreams
                pending = currentAddons.filter { it.addonName !in badgedAddonNames }
            }
        }
    }

    init {
        // The order was changed on this page: chips and links follow without a new search.
        viewModelScope.launch {
            com.nuvio.tv.core.streams.SourceOrder.choice.collect { choice ->
                val ranking = choice.ranking(ownSourceOrder)
                if (ownSourceOrder.isEmpty() || ranking == addonOrderNames) return@collect
                flushPendingStreamUi()
                addonOrderNames = ranking
                val place = ranking.withIndex().associate { it.value to it.index }
                updateUiStateIfChanged { state ->
                    state.copy(
                        availableAddons = state.availableAddons.sortedBy { place[it] ?: Int.MAX_VALUE },
                        sourceChips = state.sourceChips.sortedBy { place[it.name] ?: Int.MAX_VALUE }
                    )
                }
                rebuildViewAsync()
            }
        }
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            // Links kept by earlier versions still hold their indexer's API key: take it out.
            runCatching {
                val sources = usenetSourceSettings.read()
                if (sources.indexers.isNotEmpty()) streamLinkCacheDataStore.rewriteNzbUrls {
                    com.nuvio.tv.core.usenet.BuiltInUsenetService.withoutApiKeys(it, sources)
                }
            }
        }
        viewModelScope.launch {
            // A release tried while this list is shown is labelled: moved to the end when it failed for good.
            val unplayable = com.nuvio.tv.core.usenet.UnplayableReleases.get(context)
            unplayable.revision.drop(1).collect { arrangeUsenetOutcomes(unplayable) }
        }
        viewModelScope.launch {
            _uiState
                .map { state -> state.directAutoPlayMessage to state.directAutoPlayProgress }
                .distinctUntilChanged()
                .collectLatest { (message, progress) ->
                    externalPlaybackTracker.updateAutoNextOverlayStatus(message, progress)
                }
        }
        if (manualSelection) {
            // Returning from a playback error: keep the user on stream selection.
            autoPlayHandledForSession = true
            directAutoPlayModeInitializedForSession = true
            directAutoPlayFlowEnabledForSession = false
            _uiState.update {
                it.copy(
                    isDirectAutoPlayFlow = false,
                    showDirectAutoPlayOverlay = false,
                    autoPlayDecided = true,
                    autoPlayStream = null,
                    autoPlayPlaybackInfo = null,
                    directAutoPlayMessage = null
                )
            }
        }
        loadMissingMetaDetailsIfNeeded()
        loadStreams()
    }

    private fun SavedStateHandle.getOptionalString(key: String): String? {
        return get<String>(key)?.takeIf { it.isNotBlank() }
    }

    fun onEvent(event: StreamScreenEvent) {
        when (event) {
            is StreamScreenEvent.OnAddonFilterSelected -> filterByAddon(event.addonName)
            is StreamScreenEvent.OnListSortSelected -> applyListChoices(sort = event.sort)
            is StreamScreenEvent.OnInstantOnlyChanged -> applyListChoices(instantOnly = event.enabled)
            is StreamScreenEvent.OnListFiltersChanged -> applyListChoices(filters = event.filters)
            is StreamScreenEvent.OnRememberListChoicesChanged -> setRememberListChoices(event.enabled)
            StreamScreenEvent.OnClearListFilters -> applyListChoices(
                instantOnly = false,
                filters = com.nuvio.tv.core.player.StreamListFilters()
            )
            is StreamScreenEvent.OnStreamSelected -> {
                usenetSelectionStarted = true
                cancelStreamsLoad()
            }
            StreamScreenEvent.OnAutoPlayConsumed -> {
                if (autoPlayHandledForSession &&
                    _uiState.value.autoPlayStream == null &&
                    _uiState.value.autoPlayPlaybackInfo == null
                ) {
                    return
                }
                autoPlayHandledForSession = true
                directAutoPlayFlowEnabledForSession = false
                // Don't dismiss overlay if external player is active - it should
                // stay visible until user returns from external player.
                val keepOverlay = externalPlaybackTracker.isTracking
                updateUiStateIfChanged {
                    it.copy(
                        autoPlayStream = null,
                        autoPlayPlaybackInfo = null,
                        isDirectAutoPlayFlow = false,
                        showDirectAutoPlayOverlay = if (keepOverlay) true else false,
                        directAutoPlayMessage = null
                    )
                }
            }
            StreamScreenEvent.OnRefresh -> {
                updateUiStateIfChanged {
                    it.copy(
                        isLoading = true,
                        error = null,
                        selectedAddonFilter = null,
                        filteredStreams = emptyList()
                    )
                }
                loadStreams(forceRefresh = true)
            }
            StreamScreenEvent.OnMoreSources -> {
                com.nuvio.tv.core.streams.SourceSteps.widen(contentType, videoId)
                loadStreams()
            }
            StreamScreenEvent.OnRetry -> loadStreams()
            StreamScreenEvent.OnBackPress -> { /* Handle in screen */ }
            StreamScreenEvent.OnResume -> {
                hostInForeground.value = true
                usenetSelectionStarted = false
                prefetchTopUsenet()
                if (!externalPlaybackTracker.isTracking) {
                    streamRepository.setLocalPluginSearchPaused(false)
                }
                // Reattach to the repository-owned session if playback stopped
                // this screen's collector before every source finished.
                if (!streamLoadCompleted && streamLoadJob == null) {
                    loadStreams()
                }
            }
        }
    }

    fun cancelStreamsLoad() {
        flushPendingStreamUi() // keep the accepted batches visible when the load is cut short
        if (!usenetSelectionStarted) com.nuvio.tv.core.usenet.UsenetSidecar.peek()?.cancelPrefetch(usenetPrefetchOwner)
        streamLoadScope?.cancel()
        streamLoadScope = null
        streamLoadJob = null
        streamBadgePresentationJob?.cancel()
        streamBadgePresentationRequestId += 1
        updateUiStateIfChanged { it.copy(isLoading = false) }
    }

    private fun shouldUseDirectAutoPlayFlow(
        playerPreference: PlayerPreference,
        streamAutoPlayMode: StreamAutoPlayMode
    ): Boolean {
        return streamAutoPlayMode != StreamAutoPlayMode.MANUAL
    }

    private fun loadStreams(forceRefresh: Boolean = false) {
        usenetSelectionStarted = false
        if (forceRefresh) com.nuvio.tv.core.usenet.UsenetSidecar.peek()?.cancelPrefetch(usenetPrefetchOwner)
        streamRepository.setLocalPluginSearchPaused(false)
        discardPendingStreamUi(resetClock = true)
        // Memory: drop the per-stream caches from the previous load, so old streams can be freed.
        keepMemo = null
        viewMemo = null
        synchronized(mergeKeyCache) { mergeKeyCache.clear() }
        com.nuvio.tv.core.debrid.DirectDebridStreamFilter.clearFactsCache()
        streamLoadScope?.cancel()
        streamLoadScope = null
        streamLoadJob = null
        streamBadgePresentationJob?.cancel()
        streamBadgePresentationRequestId += 1
        if (forceRefresh || _uiState.value.addonStreams.isEmpty()) {
            badgedAddonNames = emptySet()
        }
        sourceChipErrorDismissJob?.cancel()
        val newScope = kotlinx.coroutines.CoroutineScope(viewModelScope.coroutineContext + kotlinx.coroutines.SupervisorJob())
        streamLoadScope = newScope
        streamLoadJob = newScope.launch {
            streamLoadCompleted = false
            val playerSettings = playerSettingsDataStore.playerSettings.first()
            listSort = playerSettings.streamListSort
            listInstantOnly = playerSettings.streamInstantOnly
            listPlayBestEnabled = playerSettings.playBestEnabled
            listFilters = playerSettings.streamListFilters
            listRememberChoices = playerSettings.streamRememberListChoices
            updateUiStateIfChanged {
                it.copy(
                    listSort = listSort,
                    instantOnly = listInstantOnly,
                    playBestEnabled = listPlayBestEnabled,
                    listFilters = listFilters,
                    rememberListChoices = listRememberChoices
                )
            }
            listQualityRules = playerSettings.streamQualityRules
            listLowQuality = playerSettings.streamLowQualityGroups
            listOrder = null
            if (manualSelection) {
                directAutoPlayModeInitializedForSession = true
                directAutoPlayFlowEnabledForSession = false
                autoPlayHandledForSession = true
            } else if (!directAutoPlayModeInitializedForSession) {
                directAutoPlayFlowEnabledForSession = shouldUseDirectAutoPlayFlow(
                    playerPreference = playerSettings.playerPreference,
                    streamAutoPlayMode = playerSettings.streamAutoPlayMode
                )
                // In MANUAL mode, still enable direct auto-play if a persisted
                // binge group exists - same behavior as playNextEpisode in the player.
                if (!directAutoPlayFlowEnabledForSession &&
                    playerSettings.streamAutoPlayPreferBingeGroupForNextEpisode &&
                    playerSettings.streamAutoPlayReuseBingeGroup
                ) {
                    val hasBingeGroup = contentId?.let { bingeGroupCacheDataStore.get(it) } != null
                    if (hasBingeGroup) {
                        directAutoPlayFlowEnabledForSession = true
                    }
                }
                directAutoPlayModeInitializedForSession = true
            }

            if (
                playerSettings.streamAutoPlayMode == StreamAutoPlayMode.REGEX_MATCH &&
                !StreamAutoPlayPolicy.isRegexSelectionConfigured(playerSettings.streamAutoPlayRegex)
            ) {
                directAutoPlayFlowEnabledForSession = false
                autoPlayHandledForSession = true
            }

            val directFlowActive = directAutoPlayFlowEnabledForSession
            var resolvedAutoPlayTarget = false

            if (directFlowActive) {
                updateUiStateIfChanged {
                    it.copy(
                        isDirectAutoPlayFlow = true,
                        showDirectAutoPlayOverlay = true,
                        autoPlayDecided = true,
                        directAutoPlayMessage = if (playerSettings.showPlayerLoadingStatus) {
                            context.getString(R.string.stream_finding_source)
                        } else {
                            null
                        }
                    )
                }
            } else {
                updateUiStateIfChanged {
                    it.copy(autoPlayDecided = true)
                }
            }

            if (!autoPlayHandledForSession && playerSettings.streamReuseLastLinkEnabled) {
                val cached = streamLinkCacheDataStore.getValid(
                    contentKey = streamCacheKey,
                    maxAgeMs = playerSettings.streamReuseLastLinkCacheHours * 60L * 60L * 1000L
                )
                // A Usenet release opens again like a chosen result, with today's providers, unless
                // it has failed since or no provider is enabled; the list then shows as usual.
                val cachedUsenet = cached?.nzbUrl?.let { nzbUrl ->
                    val sources = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching { usenetSourceSettings.read() }.getOrNull()
                    }
                    sources?.let { config ->
                        com.nuvio.tv.core.usenet.BuiltInUsenetService.restoredStream(nzbUrl, cached.streamName,
                            cached.releaseTitle, cached.videoSize, cached.publishedAt, config,
                            series = !contentType.equals("movie", ignoreCase = true))?.also { restored ->
                            // No search lists it: its download and playback count for the indexer its link names.
                            com.nuvio.tv.core.usenet.BuiltInUsenetService.keptLinkIndexer(nzbUrl, config)?.let { indexer ->
                                com.nuvio.tv.core.usenet.UsenetSourceStats.get(context).remember(listOfNotNull(restored.nzbUrl),
                                    indexer.id, com.nuvio.tv.core.usenet.contentKindOf(contentType))
                            }
                        }
                    }?.takeUnless { com.nuvio.tv.core.usenet.UnplayableReleases.get(context).contains(it) }
                }
                if (cachedUsenet != null) {
                    autoPlayHandledForSession = true
                    resolvedAutoPlayTarget = true
                    updateUiStateIfChanged { it.copy(autoPlayStream = cachedUsenet, showDirectAutoPlayOverlay = true) }
                } else if (cached != null && cached.nzbUrl == null) {
                    autoPlayHandledForSession = true
                    resolvedAutoPlayTarget = true
                    val isCachedTorrent = cached.infoHash != null && cached.url.isNullOrBlank()
                    val showOverlay = playerSettings.playerPreference == PlayerPreference.EXTERNAL
                    updateUiStateIfChanged {
                        it.copy(
                            autoPlayPlaybackInfo = StreamPlaybackInfo(
                                url = cached.url.takeIf { u -> u.isNotBlank() },
                                title = title,
                                streamName = cached.streamName,
                                year = cached.year ?: year,
                                isExternal = false,
                                isTorrent = isCachedTorrent,
                                infoHash = cached.infoHash,
                                ytId = null,
                                headers = cached.headers,
                                contentId = contentId ?: videoId.substringBefore(":"),
                                contentType = contentType,
                                contentName = contentName ?: title,
                                poster = poster,
                                backdrop = backdrop,
                                logo = logo,
                                videoId = videoId,
                                season = season,
                                episode = episode,
                                episodeTitle = episodeName,
                                bingeGroup = cached.bingeGroup,
                                profileId = playbackProfileId,
                                filename = cached.filename,
                                videoHash = cached.videoHash,
                                videoSize = cached.videoSize,
                                fileIdx = cached.fileIdx,
                                sources = cached.sources,
                                contentLanguage = cached.contentLanguage ?: contentLanguage,
                                audioDelayMs = cached.audioDelayMs,
                                audioDelayLanguage = cached.audioDelayLanguage,
                                clearKeys = cached.clearKeys,
                                streamType = cached.declaredType,
                                addonName = cached.addonName,
                                addonLogo = cached.addonLogo,
                                streamDescription = cached.streamDescription,
                                fromLinkCache = true
                            ),
                            showDirectAutoPlayOverlay = showOverlay || it.showDirectAutoPlayOverlay,
                            isDirectAutoPlayFlow = showOverlay || it.isDirectAutoPlayFlow
                        )
                    }
                }
            }

            updateUiStateIfChanged {
                it.copy(
                    isLoading = forceRefresh || it.allStreams.isEmpty(),
                    error = null,
                    showDirectAutoPlayOverlay = if (directFlowActive) true else it.showDirectAutoPlayOverlay
                )
            }

            val isNativeServerRequest = serverStreams.isNativeRequest(videoId)
            val serverSourceNames = serverStreams.sources(contentType, videoId, season, episode).map { it.name }
            val preferredServerNames = serverStreams.preferredSourceNames(contentType, videoId)
            val installedAddons = if (isNativeServerRequest) {
                emptyList()
            } else {
                addonRepository.getInstalledAddons().first().enabledAddons()
            }
            val installedAddonOrder = installedAddons.map { it.displayName }
            val usenetAddonsAbove = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { usenetSourceSettings.read().addonsAbove }.getOrNull()
            }
            val sourceOrder = com.nuvio.tv.core.usenet.BuiltInUsenetOrder.sourceOrder(installedAddons, usenetAddonsAbove)
            autoPlayInstalledAddonNames = installedAddonOrder.toSet()
            // Includes built-in Usenet at its configured add-on position: the list body groups by
            // this same order, and unknown names rank last.
            ownSourceOrder = sourceOrder
            addonOrderNames = com.nuvio.tv.core.streams.SourceOrder.current().ranking(sourceOrder)
            val directDebridSourceNames = emptyList<String>()
            val directDebridAvailable = false
            val persistedBingeGroup = if (playerSettings.streamAutoPlayPreferBingeGroupForNextEpisode &&
                playerSettings.streamAutoPlayReuseBingeGroup) {
                contentId?.let { bingeGroupCacheDataStore.get(it) }
            } else null
            val persistedFilename = if (persistedBingeGroup != null) {
                contentId?.let { bingeGroupCacheDataStore.getFilename(it) }
            } else null
            val persistedInfoHash = if (persistedBingeGroup != null) {
                contentId?.let { bingeGroupCacheDataStore.getInfoHash(it) }
            } else null

            // The UI-facing recompute for one (already ordered) batch: badge preserve, viewOf, state write.
            fun applyStreamUi(orderedAddonStreams: List<AddonStreams>, selectedAutoPlayStream: Stream?) {
                // Preserve badges already computed by prior badge jobs so they
                // don't vanish when repository emits fresh (badge-less) streams.
                val existingBadgedStreams = _uiState.value.allStreams
                    .filter { it.badges.isNotEmpty() }
                    .associateBy { mergeKeyOf(it) }

                val mergedAddonStreams = if (existingBadgedStreams.isEmpty()) {
                    orderedAddonStreams
                } else {
                    orderedAddonStreams.map { group ->
                        group.copy(
                            streams = group.streams.map { stream ->
                                val existing = existingBadgedStreams[mergeKeyOf(stream)]
                                if (existing != null && stream.badges.isEmpty()) {
                                    stream.copy(badges = existing.badges)
                                } else {
                                    stream
                                }
                            }
                        )
                    }
                }

                val allStreams = mergedAddonStreams.flatMap { it.streams }
                // Results-page only: no extra search, delay, or request from details.
                prefetchTopUsenet(allStreams)
                val availableAddons = mergedAddonStreams.map { it.addonName }

                updateUiStateIfChanged {
                    it.copy(
                        // Stays loading until the first page is drawn (rebuildViewAsync clears it), so the empty state
                        // never shows between the first batch and its list.
                        isLoading = if (allStreams.isEmpty()) false else it.isLoading,
                        addonStreams = mergedAddonStreams,
                        allStreams = allStreams,
                        availableAddons = availableAddons,
                        sourceChips = mergeSourceChipStatuses(
                            existing = _uiState.value.sourceChips,
                            succeededNames = mergedAddonStreams.map { it.addonName }
                        ),
                        // Preserve an already-resolved stream: the post-collect
                        // "isAllLoaded=true" pass re-runs the selector with
                        // shouldAutoSelect=false once a target is resolved, and
                        // would otherwise clobber the real pick with null before
                        // Compose observes it.
                        autoPlayStream = selectedAutoPlayStream ?: it.autoPlayStream,
                        error = null,
                        // A Usenet release still opening behind the overlay: the list must not show.
                        showDirectAutoPlayOverlay = if (directAutoPlayFlowEnabledForSession || it.autoPlayPlaybackInfo != null ||
                            streamResolutionJob?.isActive == true) {
                            true
                        } else {
                            false
                        }
                    )
                }
                // The page is rebuilt off the main thread from the state written above.
                rebuildViewAsync()
                scheduleStreamBadgePresentation(mergedAddonStreams)
            }

            suspend fun applySuccess(addonStreamGroups: List<AddonStreams>, isAllLoaded: Boolean) {
                val orderedAddonStreams = StreamAutoPlaySelector.orderAddonStreams(
                    addonStreamGroups,
                    sourceOrder,
                    preferredServerNames
                )

                // The resolution / HDR / codec filters read each link's stream details inside viewOf, on the main
                // thread, and those details are costly for a new link. Work them out here, off the main thread,
                // so the list rebuild below only reads cached results. Same values, same list.
                val listFiltersNow = listFilters
                if (listFiltersNow.needsStreamFacts()) {
                    val batchStreams = orderedAddonStreams.flatMap { it.streams }
                    kotlinx.coroutines.withContext(heavyWorkDispatcher) {
                        com.nuvio.tv.core.debrid.DirectDebridStreamFilter.prewarmFacts(
                            batchStreams,
                            com.nuvio.tv.core.player.QualityRules.DEFAULT
                        )
                    }
                }

                // The binge/auto-play pick below only reads the raw (ordered) streams; badges never
                // influence it. The badge merge, viewOf and state write are done by applyStreamUi,
                // coalesced (see the end of this function).
                val allStreams by lazy(LazyThreadSafetyMode.NONE) { orderedAddonStreams.flatMap { it.streams } }

                // Early binge group match: if we have a persisted binge group, try to
                // match it immediately on every emission without waiting for all addons.
                // When a persisted filename is available, prefer binge group + filename first.
                val earlyBingeGroupMatch = if (!autoPlayHandledForSession && !resolvedAutoPlayTarget && persistedBingeGroup != null) {
                    val nextFilename = if (persistedFilename != null) {
                        val extracted = com.nuvio.tv.core.player.FilenameEpisodeMatcher.extractSeasonEpisode(persistedFilename)
                        if (extracted != null) {
                            com.nuvio.tv.core.player.FilenameEpisodeMatcher.buildNextFilename(
                                filename = persistedFilename,
                                currentSeason = extracted.first,
                                currentEpisode = extracted.second,
                                nextSeason = season,
                                nextEpisode = episode ?: 0
                            ) ?: persistedFilename
                        } else {
                            // No episode pattern (e.g. movie) — match the exact filename.
                            persistedFilename
                        }
                    } else null
                    // Try binge group + filename first
                    val bingeAndFilename = if (nextFilename != null) {
                        StreamAutoPlaySelector.selectEarlyBingeGroupMatch(
                            allStreams.filter { stream ->
                                !stream.isExternal() &&
                                    com.nuvio.tv.core.player.FilenameEpisodeMatcher.matches(
                                        stream.behaviorHints?.filename, nextFilename
                                    )
                            },
                            persistedBingeGroup
                        )
                    } else null
                    // Try binge group + infoHash when filename match failed or was unavailable
                    val bingeAndInfoHash = if (bingeAndFilename == null && persistedInfoHash != null) {
                        StreamAutoPlaySelector.selectEarlyBingeGroupMatch(
                            allStreams.filter { stream ->
                                !stream.isExternal() &&
                                    stream.infoHash?.equals(persistedInfoHash, ignoreCase = true) == true
                            },
                            persistedBingeGroup
                        )
                    } else null
                    // Fall back to binge group alone
                    bingeAndFilename ?: bingeAndInfoHash ?: StreamAutoPlaySelector.selectAutoPlayStream(
                        streams = allStreams,
                        mode = playerSettings.streamAutoPlayMode,
                        regexPattern = playerSettings.streamAutoPlayRegex,
                        source = playerSettings.streamAutoPlaySource,
                        installedAddonNames = installedAddonOrder.toSet(),
                        selectedAddons = playerSettings.streamAutoPlaySelectedAddons,
                        selectedPlugins = playerSettings.streamAutoPlaySelectedPlugins,
                        preferredBingeGroup = persistedBingeGroup,
                        preferBingeGroupInSelection = true,
                        bingeGroupOnly = true,
                        qualityRules = playerSettings.streamQualityRules,
                        lowQualityGroups = playerSettings.streamLowQualityGroups
                    )
                } else null

                // Auto-select only after all addons have responded or the
                // configured timeout has elapsed. This gives slower addons a
                // chance to return higher-quality streams before the selector
                // picks from whatever is available.
                val shouldAutoSelect = !autoPlayHandledForSession && !resolvedAutoPlayTarget && isAllLoaded
                val selectedAutoPlayStream = if (earlyBingeGroupMatch != null) {
                    earlyBingeGroupMatch
                } else if (!shouldAutoSelect) {
                    null
                } else {
                    StreamAutoPlaySelector.selectAutoPlayStream(
                        streams = allStreams,
                        mode = playerSettings.streamAutoPlayMode,
                        regexPattern = playerSettings.streamAutoPlayRegex,
                        source = playerSettings.streamAutoPlaySource,
                        installedAddonNames = installedAddonOrder.toSet(),
                        selectedAddons = playerSettings.streamAutoPlaySelectedAddons,
                        selectedPlugins = playerSettings.streamAutoPlaySelectedPlugins,
                        preferredBingeGroup = persistedBingeGroup,
                        preferBingeGroupInSelection = persistedBingeGroup != null,
                        qualityRules = playerSettings.streamQualityRules,
                        lowQualityGroups = playerSettings.streamLowQualityGroups
                    )
                }
                if (selectedAutoPlayStream != null) {
                    resolvedAutoPlayTarget = true
                }

                // Coalescing: the first batch, the final batch (isAllLoaded) and any batch that resolved an
                // auto-play target apply now. Others apply at most every STREAM_UI_COALESCE_MS; a skipped one
                // is kept (latest wins, each batch is a full snapshot) and applied by one trailing job.
                val now = android.os.SystemClock.elapsedRealtime()
                val applyNow = isAllLoaded || selectedAutoPlayStream != null || synchronized(streamUiLock) {
                    lastStreamUiApplyAt == 0L || now - lastStreamUiApplyAt >= STREAM_UI_COALESCE_MS
                }
                if (applyNow) {
                    synchronized(streamUiLock) {
                        streamUiTrailingJob?.cancel()
                        streamUiTrailingJob = null
                        pendingStreamUiApply = null
                        pendingViewRebuild = false
                        lastStreamUiApplyAt = now
                    }
                    applyStreamUi(orderedAddonStreams, selectedAutoPlayStream)
                } else {
                    synchronized(streamUiLock) {
                        pendingStreamUiApply = { applyStreamUi(orderedAddonStreams, null) }
                        if (streamUiTrailingJob?.isActive != true) {
                            val wait = (STREAM_UI_COALESCE_MS - (now - lastStreamUiApplyAt))
                                .coerceIn(0L, STREAM_UI_COALESCE_MS)
                            streamUiTrailingJob = newScope.launch {
                                delay(wait)
                                flushPendingStreamUi()
                            }
                        }
                    }
                }
            }

            if (shouldAttemptEmbeddedMetaStreamLookup()) {
                getEmbeddedStreamsFromMeta()?.let { embeddedAddonStreams ->
                    Log.d(
                        TAG,
                        "Using embedded video streams for videoId=$videoId count=${embeddedAddonStreams.streams.size}"
                    )
                    // The embedded group is complete on its own: apply it at once, like before.
                    var lastEmbeddedData: List<com.nuvio.tv.domain.model.AddonStreams> = listOf(embeddedAddonStreams)
                    applySuccess(lastEmbeddedData, isAllLoaded = true)
                    updateSourceChipsForEmbedded(embeddedAddonStreams.addonName)
                    if (directAutoPlayFlowEnabledForSession && !resolvedAutoPlayTarget) {
                        directAutoPlayFlowEnabledForSession = false
                        updateUiStateIfChanged {
                            it.copy(
                                isDirectAutoPlayFlow = false,
                                showDirectAutoPlayOverlay = false,
                                directAutoPlayMessage = null
                            )
                        }
                    }
                    // The embedded group still gets your provider's On Demand copies alongside it,
                    // like the normal stream search (previously this path returned before merging).
                    // Later passes only add the provider copies and never start auto-selection.
                    com.nuvio.tv.livetv.ondemand.OnDemandStreams.withOnDemand(
                        context = context,
                        source = flowOf(NetworkResult.Success(lastEmbeddedData)),
                        type = contentType,
                        videoId = videoId,
                        season = season,
                        episode = episode,
                        title = contentName ?: title,
                        year = year
                    ).collect { result ->
                        if (result is NetworkResult.Success && result.data != lastEmbeddedData) {
                            lastEmbeddedData = result.data
                            applySuccess(result.data, isAllLoaded = false)
                        }
                    }
                    return@launch
                }
            }

            val alreadySucceededNames = if (forceRefresh) {
                emptySet()
            } else {
                _uiState.value.addonStreams.mapTo(linkedSetOf()) { it.addonName }
            }
            updateSourceChipsForFetchStart(
                installedAddons = installedAddons,
                directDebridSourceNames = directDebridSourceNames,
                serverSourceNames = serverSourceNames,
                includePlugins = !isNativeServerRequest,
                alreadySucceededNames = alreadySucceededNames
            )

            var lastSuccessData: List<AddonStreams>? = null
            var autoSelectTriggered = false
            var timeoutElapsed = false
            var debridPreparationLaunched = false
            val isUnlimitedTimeout = playerSettings.streamAutoPlayTimeoutSeconds == PlayerSettings.STREAM_AUTOPLAY_TIMEOUT_UNLIMITED

            fun launchDirectDebridPreparationIfNeeded(streamGroups: List<AddonStreams>) {
                if (debridPreparationLaunched || streamGroups.none { group -> group.streams.any { it.isReadyForDebridPreparation() } }) {
                    return
                }
                debridPreparationLaunched = true
                // The preparer reads the state's streams: make sure a held-back batch is in it.
                flushPendingStreamUi()
                // Off the main thread: each prepared link rewrites the whole stream list,
                // and the badge job can make that update retry many times.
                viewModelScope.launch(kotlinx.coroutines.Dispatchers.Default) {
                    directDebridStreamPreparer.prepare(
                        streams = _uiState.value.allStreams,
                        season = season,
                        episode = episode,
                        playerSettings = playerSettings,
                        installedAddonNames = installedAddonOrder.toSet()
                    ) { original, prepared ->
                        var changed = false
                        updateUiStateIfChanged { state ->
                            val updatedGroups = directDebridStreamPreparer.replacePreparedStream(
                                groups = state.addonStreams,
                                original = original,
                                prepared = prepared
                            )
                            if (updatedGroups == state.addonStreams) {
                                changed = false
                                state
                            } else {
                                changed = true
                                val updatedAllStreams = updatedGroups.flatMap { addonStreams ->
                                    addonStreams.streams
                                }
                                // The data is replaced at once; the view over it (viewOf) is rebuilt coalesced.
                                state.copy(
                                    addonStreams = updatedGroups,
                                    allStreams = updatedAllStreams
                                )
                            }
                        }
                        if (changed) requestViewRebuild(newScope)
                    }
                }
            }

            val streamLoadInner = launch {
                // Live TV fork: add "Watch On Demand" when an IPTV provider has this title.
                com.nuvio.tv.livetv.ondemand.OnDemandStreams.withOnDemand(
                    context = context,
                    source = streamRepository.getStreamsFromAllAddons(
                        type = contentType,
                        videoId = videoId,
                        season = season,
                        episode = episode,
                        forceRefresh = forceRefresh,
                        priorityBingeGroup = persistedBingeGroup
                    ),
                    type = contentType,
                    videoId = videoId,
                    season = season,
                    episode = episode,
                    title = contentName ?: title,
                    year = year
                ).collect { result ->
                    when (result) {
                        is NetworkResult.Success -> {
                            lastSuccessData = result.data
                            applySuccess(result.data, isAllLoaded = false)
                            launchDirectDebridPreparationIfNeeded(result.data)

                            if (autoSelectTriggered || resolvedAutoPlayTarget || autoPlayHandledForSession) {
                                // Already resolved — nothing more to do.
                            } else if (timeoutElapsed) {
                                // Timeout elapsed: run full auto-select (binge
                                // group preferred, then fallback to mode).
                                applySuccess(result.data, isAllLoaded = true)
                                if (resolvedAutoPlayTarget) {
                                    autoSelectTriggered = true
                                } else if (directAutoPlayFlowEnabledForSession && !isUnlimitedTimeout) {
                                    // Bounded/instant timeout: no match found.
                                    // If there are still torrents with a pending
                                    // debrid cache check, wait for the next emission
                                    // (which will carry the CACHED/NOT_CACHED result)
                                    // instead of showing the picker immediately.
                                    val hasCheckingTorrents = result.data.any { group ->
                                        group.streams.any { s ->
                                            s.isTorrent() && s.debridCacheStatus?.state == com.nuvio.tv.domain.model.StreamDebridCacheState.CHECKING
                                        }
                                    }
                                    if (!hasCheckingTorrents) {
                                        autoPlayHandledForSession = true
                                        directAutoPlayFlowEnabledForSession = false
                                        updateUiStateIfChanged {
                                            it.copy(
                                                isDirectAutoPlayFlow = false,
                                                showDirectAutoPlayOverlay = false,
                                                directAutoPlayMessage = null
                                            )
                                        }
                                    }
                                }
                            } else if (directFlowActive && persistedBingeGroup != null) {
                                // Before timeout: eagerly check binge group only
                                // (no fallback to FIRST_STREAM/REGEX yet). If a
                                // match is found we can start playback immediately
                                // without waiting for the full timeout.
                                val orderedStreams = StreamAutoPlaySelector.orderAddonStreams(
                                    result.data, sourceOrder, preferredServerNames
                                )
                                val allStreams = orderedStreams.flatMap { it.streams }
                                val earlyMatch = StreamAutoPlaySelector.selectAutoPlayStream(
                                    streams = allStreams,
                                    mode = playerSettings.streamAutoPlayMode,
                                    regexPattern = playerSettings.streamAutoPlayRegex,
                                    source = playerSettings.streamAutoPlaySource,
                                    installedAddonNames = installedAddonOrder.toSet(),
                                    selectedAddons = playerSettings.streamAutoPlaySelectedAddons,
                                    selectedPlugins = playerSettings.streamAutoPlaySelectedPlugins,
                                    preferredBingeGroup = persistedBingeGroup,
                                    preferBingeGroupInSelection = true,
                                    bingeGroupOnly = true,
                                    qualityRules = playerSettings.streamQualityRules,
                                    lowQualityGroups = playerSettings.streamLowQualityGroups
                                )
                                if (earlyMatch != null) {
                                    resolvedAutoPlayTarget = true
                                    autoSelectTriggered = true
                                    updateUiStateIfChanged {
                                        it.copy(
                                            autoPlayStream = earlyMatch,
                                            showDirectAutoPlayOverlay = true
                                        )
                                    }
                                }
                            }
                        }
                        is NetworkResult.Error -> {
                            if (directAutoPlayFlowEnabledForSession) {
                                directAutoPlayFlowEnabledForSession = false
                            }
                            updateUiStateIfChanged {
                                it.copy(
                                    isLoading = false,
                                    error = result.message,
                                    isDirectAutoPlayFlow = false,
                                    showDirectAutoPlayOverlay = false,
                                    directAutoPlayMessage = null
                                )
                            }
                        }
                        NetworkResult.Loading -> {
                            updateUiStateIfChanged {
                                it.copy(
                                    isLoading = forceRefresh || it.allStreams.isEmpty(),
                                    showDirectAutoPlayOverlay = if (directAutoPlayFlowEnabledForSession) {
                                        true
                                    } else {
                                        it.showDirectAutoPlayOverlay
                                    }
                                )
                            }
                        }
                    }
                }
                // All addons finished — run auto-select if not yet triggered
                if (!autoSelectTriggered) {
                    autoSelectTriggered = true
                    lastSuccessData?.let { applySuccess(it, isAllLoaded = true) }
                }
                markRemainingSourceChipsAsError()
                val left = streamRepository.sourcesLeft(contentType, videoId)
                updateUiStateIfChanged { it.copy(moreSources = left.count) }
                if (directAutoPlayFlowEnabledForSession && !resolvedAutoPlayTarget) {
                    directAutoPlayFlowEnabledForSession = false
                    // All addons finished with no instant stream to auto-play: drop the loader and
                    // reveal the manual picker now instead of holding until the hard timeout. Clear
                    // isLoading too, so an empty result set doesn't leave the screen stuck loading.
                    updateUiStateIfChanged {
                        it.copy(
                            isLoading = false,
                            isDirectAutoPlayFlow = false,
                            showDirectAutoPlayOverlay = false,
                            directAutoPlayMessage = null
                        )
                    }
                    externalPlaybackTracker.releaseAutoNextOverlay(forceRelease = true)
                }
            }

            // Timeout semantics:
            // - 0 (instant): timeoutElapsed immediately, first addon response
            //   triggers auto-select; if no match -> dismiss overlay at once.
            // - 1-30s (bounded): wait the configured delay, then auto-select
            //   from whatever streams arrived; if no match -> dismiss overlay.
            // - unlimited: check each addon response as it arrives; if a match
            //   is found use it immediately; otherwise keep waiting until all
            //   addons finish or the hard timeout (60s) forces a fallback.
            val timeoutMs = playerSettings.streamAutoPlayTimeoutSeconds * 1_000L
            if (PlayerSettings.isBoundedTimeout(playerSettings.streamAutoPlayTimeoutSeconds)) {
                delay(timeoutMs)
            }
            timeoutElapsed = true
            val directDebridLoadedByTimeout = !directDebridAvailable ||
                lastSuccessData?.any { it.addonName in directDebridSourceNames } == true
            if (!autoSelectTriggered && lastSuccessData != null && directDebridLoadedByTimeout) {
                applySuccess(lastSuccessData, isAllLoaded = true)
                if (resolvedAutoPlayTarget) {
                    autoSelectTriggered = true
                }
            }

            // For instant/bounded timeout: if streams arrived but no auto-play
            // target was resolved, tear down the overlay immediately so the
            // user sees the stream picker.
            // For unlimited: keep the overlay — we continue checking as more
            // addons respond until the hard timeout below.
            if (directFlowActive && !resolvedAutoPlayTarget && lastSuccessData != null && !isUnlimitedTimeout) {
                // If torrents are still pending cache check, the next emission
                // will carry the result — don't tear down yet.
                val hasCheckingTorrents = lastSuccessData?.any { group ->
                    group.streams.any { s ->
                        s.isTorrent() && s.debridCacheStatus?.state == com.nuvio.tv.domain.model.StreamDebridCacheState.CHECKING
                    }
                } == true
                if (!hasCheckingTorrents) {
                    autoPlayHandledForSession = true
                    directAutoPlayFlowEnabledForSession = false
                    updateUiStateIfChanged {
                        it.copy(
                            isDirectAutoPlayFlow = false,
                            showDirectAutoPlayOverlay = false,
                            directAutoPlayMessage = null
                        )
                    }
                }
            }

            // Hard wall-clock fallback: if the upstream stream flow never terminates
            // (e.g. a scraper hangs and keeps the plugin channelFlow open), the direct
            // autoplay overlay would otherwise stay visible indefinitely. Force a
            // teardown so the user lands in the manual stream list with whatever
            // results have already arrived.
            if (directFlowActive) {
                delay(DIRECT_AUTOPLAY_HARD_TIMEOUT_MS)
                // A resolved target that never actually started playback (e.g. a dead
                // Reuse Last Link) leaves the loader up, since every earlier teardown is
                // gated on !resolvedAutoPlayTarget. Only stuck if still foregrounded: a
                // healthy external launch backgrounds us and keeps the VM alive behind
                // the player for the whole episode.
                val hasResolvedOverlay = resolvedAutoPlayTarget &&
                    (_uiState.value.showDirectAutoPlayOverlay || _uiState.value.externalPlayerOverlayVisible)
                if (hasResolvedOverlay) {
                    DirectAutoPlayWatchdogPolicy.awaitForeground(hostInForeground)
                }
                val phantomStuck = DirectAutoPlayWatchdogPolicy.shouldTearDownResolvedTarget(
                    resolvedAutoPlayTarget = resolvedAutoPlayTarget,
                    hostInForeground = hostInForeground.value,
                    showDirectAutoPlayOverlay = _uiState.value.showDirectAutoPlayOverlay,
                    externalPlayerOverlayVisible = _uiState.value.externalPlayerOverlayVisible
                )
                if ((directAutoPlayFlowEnabledForSession && !resolvedAutoPlayTarget) || phantomStuck) {
                    Log.w(TAG, "Direct autoplay hard timeout reached; falling back to manual selection")
                    lastSuccessData?.let {
                        if (!autoSelectTriggered) {
                            autoSelectTriggered = true
                            applySuccess(it, isAllLoaded = true)
                        }
                    }
                    if (!resolvedAutoPlayTarget || phantomStuck) {
                        directAutoPlayFlowEnabledForSession = false
                        updateUiStateIfChanged {
                            it.copy(
                                isLoading = false,
                                isDirectAutoPlayFlow = false,
                                showDirectAutoPlayOverlay = false,
                                externalPlayerOverlayVisible = false,
                                autoPlayPlaybackInfo = null,
                                directAutoPlayMessage = null
                            )
                        }
                        externalPlaybackTracker.releaseAutoNextOverlay(forceRelease = true)
                        streamLoadInner.cancel()
                        markRemainingSourceChipsAsError()
                    }
                }
            }
            // Wait for the inner collection to actually finish before
            // marking the load as completed.  Without this join the outer
            // coroutine races past the timeout/hard-timeout blocks and
            // sets streamLoadCompleted = true while addons are still
            // being fetched — which makes OnResume think there is nothing
            // left to do when the user returns from the player.
            streamLoadInner.join()
            // Only mark completed if the coroutine was NOT cancelled.
            // ensureActive() throws CancellationException if the scope
            // was cancelled (e.g. user selected a stream and navigated
            // to the player), preventing a false "completed" flag that
            // would block resumption on return.
            ensureActive()
            streamLoadCompleted = true
        }
    }

    private fun shouldAttemptEmbeddedMetaStreamLookup(): Boolean {
        if (serverStreams.isNativeRequest(videoId)) return false
        val metaId = contentId?.takeIf { it.isNotBlank() } ?: return false
        if (contentType.isBlank()) return false
        if (metaRepository.getCachedMeta(contentType, metaId)?.videos?.any {
                it.id == videoId && it.streams.isNotEmpty()
            } == true) return true
        if (contentType.equals("other", ignoreCase = true)) return true

        val canonicalVideoMetaId = videoId.substringBefore(":")
        return !metaId.equals(canonicalVideoMetaId, ignoreCase = true)
    }

    private suspend fun updateSourceChipsForFetchStart(
        installedAddons: List<com.nuvio.tv.domain.model.Addon>,
        directDebridSourceNames: List<String>,
        serverSourceNames: List<String>,
        includePlugins: Boolean,
        alreadySucceededNames: Set<String> = emptySet()
    ) {
        val addonNames = installedAddons
            .filter { it.supportsStreamResourceForChip(contentType) && !it.isOnlyLive(contentType, videoId) }
            .map { it.displayName }

        val pluginNames = try {
            if (includePlugins && pluginManager.pluginsEnabled.first()) {
                val groupByRepository = pluginManager.groupStreamsByRepository.first()
                val scrapers = pluginManager.enabledScrapers.first()
                    .filter { it.supportsType(contentType) && !com.nuvio.tv.core.streams.isSportSource(it.name) }
                if (groupByRepository) {
                    val repositoriesById = pluginManager.repositories.first().associateBy { it.id }
                    scrapers
                        .map { scraper ->
                            repositoriesById[scraper.repositoryId]?.name?.takeIf { it.isNotBlank() } ?: scraper.name
                        }
                        .distinct()
                } else {
                    scrapers
                        .map { it.name }
                        .distinct()
                }
            } else {
                emptyList()
            }
        } catch (_: Exception) {
            emptyList()
        }

        val left = streamRepository.sourcesLeft(contentType, videoId)
        updateUiStateIfChanged { it.copy(moreSources = left.count) }
        val orderedNames = com.nuvio.tv.core.streams.SourceOrder.current().sorted((directDebridSourceNames + serverSourceNames + addonNames + pluginNames).distinct() - left.names, { it })
        if (orderedNames.isEmpty()) {
            updateUiStateIfChanged { it.copy(sourceChips = emptyList()) }
            return
        }

        updateUiStateIfChanged { state ->
            state.copy(
                sourceChips = orderedNames.map { name ->
                    if (name in alreadySucceededNames) {
                        SourceChipItem(name = name, status = SourceChipStatus.SUCCESS)
                    } else {
                        SourceChipItem(name = name, status = SourceChipStatus.LOADING)
                    }
                }
            )
        }
    }

    private fun updateSourceChipsForEmbedded(name: String) {
        updateUiStateIfChanged { state ->
            val chips = if (state.sourceChips.any { it.name == name }) {
                state.sourceChips.map { chip ->
                    if (chip.name == name) chip.copy(status = SourceChipStatus.SUCCESS) else chip
                }
            } else {
                listOf(SourceChipItem(name = name, status = SourceChipStatus.SUCCESS))
            }
            state.copy(sourceChips = chips)
        }
    }

    private fun mergeSourceChipStatuses(
        existing: List<SourceChipItem>,
        succeededNames: List<String>
    ): List<SourceChipItem> {
        if (succeededNames.isEmpty()) return existing
        if (existing.isEmpty()) {
            return succeededNames.distinct().map { name ->
                SourceChipItem(name = name, status = SourceChipStatus.SUCCESS)
            }
        }

        val successSet = succeededNames.toSet()
        val updated = existing.map { chip ->
            if (chip.name in successSet) chip.copy(status = SourceChipStatus.SUCCESS) else chip
        }.toMutableList()

        val knownNames = updated.map { it.name }.toSet()
        succeededNames.forEach { name ->
            if (name !in knownNames) {
                updated += SourceChipItem(name = name, status = SourceChipStatus.SUCCESS)
            }
        }
        return updated
    }

    private fun markRemainingSourceChipsAsError() {
        var markedAnyError = false
        updateUiStateIfChanged { state ->
            val hasPending = state.sourceChips.any { it.status == SourceChipStatus.LOADING }
            if (!hasPending) return@updateUiStateIfChanged state
            markedAnyError = true
            state.copy(
                sourceChips = state.sourceChips.map { chip ->
                    if (chip.status == SourceChipStatus.LOADING) {
                        chip.copy(status = SourceChipStatus.ERROR)
                    } else {
                        chip
                    }
                }
            )
        }
        if (markedAnyError) {
            scheduleErrorChipRemoval()
        }
    }

    private fun scheduleErrorChipRemoval() {
        sourceChipErrorDismissJob?.cancel()
        sourceChipErrorDismissJob = viewModelScope.launch {
            delay(1600L)
            updateUiStateIfChanged { state ->
                val remaining = state.sourceChips.filterNot { it.status == SourceChipStatus.ERROR }
                if (remaining.size == state.sourceChips.size) state else state.copy(sourceChips = remaining)
            }
        }
    }

    private fun com.nuvio.tv.domain.model.Addon.supportsStreamResourceForChip(type: String): Boolean {
        return resources.any { resource ->
            resource.name == "stream" &&
                (resource.types.isEmpty() || resource.types.any { it.equals(type, ignoreCase = true) }) &&
                run {
                    val prefixes = resource.idPrefixes?.takeIf { it.isNotEmpty() }
                        ?: idPrefixes.takeIf { it.isNotEmpty() }
                    prefixes == null || prefixes.any { prefix -> videoId.startsWith(prefix) }
                }
        }
    }

    private suspend fun getEmbeddedStreamsFromMeta(): AddonStreams? {
        val metaId = contentId?.takeIf { it.isNotBlank() } ?: return null
        if (com.nuvio.tv.livetv.ondemand.VodHomeIds.isOnDemandContentId(metaId)) return null
        val cached = metaRepository.getCachedMeta(contentType, metaId)
            ?.takeIf { meta -> meta.videos.any { it.id == videoId && it.streams.isNotEmpty() } }
        val meta = cached ?: run {
            val result = metaRepository.getMetaFromAllAddons(type = contentType, id = metaId)
                .first { it !is NetworkResult.Loading }
            (result as? NetworkResult.Success)?.data
        } ?: return null
        val video = meta.videos.firstOrNull { it.id == videoId } ?: return null
        if (video.streams.isEmpty()) return null

        val streams = video.streams.map { stream ->
            stream.copy(
                name = stream.name ?: stream.title ?: stream.description ?: embeddedStreamFallbackName,
                addonName = embeddedStreamGroupName,
                addonLogo = null
            )
        }

        return AddonStreams(
            addonName = embeddedStreamGroupName,
            addonLogo = null,
            streams = streams
        )
    }

    private fun loadMissingMetaDetailsIfNeeded() {
        val requiresMetadataLookup = genres.isNullOrBlank() || year.isNullOrBlank() || runtime == null
        val metaId = contentId ?: videoId.substringBefore(":")
        if (metaId.isBlank() || contentType.isBlank()) return
        if (com.nuvio.tv.livetv.ondemand.VodHomeIds.isOnDemandContentId(metaId)) return

        viewModelScope.launch {
            val result = metaRepository.getMetaFromAllAddons(type = contentType, id = metaId)
                .first { it !is NetworkResult.Loading }

            if (result !is NetworkResult.Success) return@launch

            val meta = result.data
            playbackMetaVideos = meta.videos
            val part = meta.videos.firstOrNull { season != null && it.season == season && it.episode == episode }
            _uiState.update { state ->
                state.copy(
                    rating = (part?.rating ?: meta.imdbRating?.toDouble())?.takeIf { it > 0 }?.let { "★ " + (it * 10).toInt() / 10.0 },
                    ageRating = meta.ageRating,
                    about = (part?.overview?.takeIf(String::isNotBlank) ?: meta.description)?.trim()
                )
            }
            if (!requiresMetadataLookup) return@launch
            val metaGenres = meta.genres.takeIf { it.isNotEmpty() }
                ?.joinToString(" • ") { localizedGenreLabel(context, it) }
            val metaYear = meta.releaseInfo
                ?.substringBefore("-")
                ?.takeIf { it.isNotBlank() }
            val metaRuntime = extractRuntimeMinutes(meta)
            currentRuntimeMinutes = metaRuntime

            _uiState.update { state ->
                val posterValue = state.poster ?: meta.poster
                val backdropValue = state.backdrop ?: meta.backdropUrl
                val logoValue = state.logo ?: meta.logo
                val genresValue = state.genres?.takeIf { it.isNotBlank() } ?: metaGenres
                val yearValue = state.year?.takeIf { it.isNotBlank() } ?: metaYear
                val runtimeValue = state.runtime ?: metaRuntime
                if (state.poster == posterValue &&
                    state.backdrop == backdropValue &&
                    state.logo == logoValue &&
                    state.genres == genresValue &&
                    state.year == yearValue &&
                    state.runtime == runtimeValue
                ) {
                    state
                } else {
                    state.copy(
                        poster = posterValue,
                        backdrop = backdropValue,
                        logo = logoValue,
                        genres = genresValue,
                        year = yearValue,
                        runtime = runtimeValue
                    )
                }
            }
        }
    }

    /** The runtime of the title (or episode) being streamed, for the placeholder length check. */
    private var currentRuntimeMinutes: Int? = null

    private fun extractRuntimeMinutes(meta: Meta): Int? {
        if (season != null && episode != null) {
            return meta.videos.firstOrNull { it.season == season && it.episode == episode }?.runtime
        }
        return parseRuntimeMinutes(meta.runtime)
    }

    private fun arrangeUsenetOutcomes(unplayable: com.nuvio.tv.core.usenet.UnplayableReleases) {
        // Reading the encrypted sources can fail after a restore or a lost keystore key; this
        // collector runs on the main thread, so an uncaught throw would crash the app.
        val availableFirst = runCatching { usenetSourceSettings.read().availableFirst }.getOrDefault(false)
        var changed = false
        updateUiStateIfChanged { state ->
            val groups = com.nuvio.tv.core.usenet.BuiltInUsenetService.arrangeOutcomes(state.addonStreams, unplayable::contains,
                unplayable::played, availableFirst, unplayable::sibling)
            if (groups == state.addonStreams) return@updateUiStateIfChanged state
            changed = true
            // Only the source data changes here. Rebuild the view through the normal path, or a
            // failed release would resurrect links hidden by Filters/Instant only/BadStreamLinks
            // and drop the chosen sort.
            state.copy(addonStreams = groups, allStreams = groups.flatMap { it.streams })
        }
        if (changed) rebuildViewAsync()
    }

    private fun filterByAddon(addonName: String?) {
        streamFilterExpandJob?.cancel()
        flushPendingStreamUi() // the change below must see every batch accepted so far
        updateUiStateIfChanged { state ->
            if (state.selectedAddonFilter == addonName) {
                return@updateUiStateIfChanged state
            }
            state.copy(
                selectedAddonFilter = addonName,
                filteredStreams = emptyList()
            )
        }
        rebuildViewAsync()
    }

    /**
     * The links of one view (All, or one source). With Best quality first they're ranked by the order worked
     * out for every link; while that order is being worked out (off the main thread), links keep their source order.
     */
    private fun viewOf(all: List<Stream>, addonName: String?, s: ViewSettings): List<Stream> =
        synchronized(viewLock) { viewOfLocked(all, addonName, s) }

    private fun viewOfLocked(all: List<Stream>, addonName: String?, s: ViewSettings): List<Stream> {
        // The per-link keep/drop decision (not marked bad, Instant only, Filters sheet) is the expensive part and
        // only depends on the link and those inputs, so it is remembered per link instance: when a new batch
        // arrives, only the new links are checked. The list is then ordered exactly as before, from the same
        // kept links in the same relative order, so the result is identical to a full rebuild.
        val instantOnly = s.instantOnly
        val filters = s.filters
        val badVersion = BadStreamLinks.version
        val previous = keepMemo?.takeIf {
            it.instantOnly == instantOnly && it.badVersion == badVersion && it.filters == filters
        }?.keep
        val keep = java.util.IdentityHashMap<Stream, Boolean>(all.size * 2 + 1)
        val chosen = ArrayList<Stream>(all.size)
        for (stream in all) {
            if (addonName != null && stream.addonName != addonName) {
                // Not in this view: carry an earlier decision over, but don't spend time computing one.
                previous?.get(stream)?.let { keep[stream] = it }
                continue
            }
            val kept = previous?.get(stream) ?: (
                !BadStreamLinks.isBad(stream) &&
                    (!instantOnly || com.nuvio.tv.core.debrid.DirectDebridStreamFilter.isInstantCandidate(stream)) &&
                    filters.matches(stream)
                )
            keep[stream] = kept
            if (kept) chosen.add(stream)
        }
        keepMemo = KeepMemo(instantOnly, filters, badVersion, keep)
        pruneMergeKeys(keep)
        val sort = s.sort
        // All add-ons shown + the setting on: skip the quality/size sort (add-on order, arrival order inside each).
        // Play best ranks allStreams itself (bestMatchStream), so it still gets the ranking scheduled below.
        val skipSort = s.playBestEnabled
        val addonOrder = s.addonOrder
        val bestFirst = all.isNotEmpty() && sort == com.nuvio.tv.data.local.StreamListSort.BEST_QUALITY_FIRST
        val order = if (bestFirst) s.order else null
        // Not yet ranked for these links: rank them off the main thread (no-op once the order covers them all).
        if (bestFirst && (order == null || !order.covers(all))) scheduleListOrder(all)
        // The same links kept, in the same order, under the same sort inputs: the finished list is unchanged.
        val lastUsedNow = _lastPlayedLink.value
        val last = viewMemo
        if (last != null && last.lastUsed === lastUsedNow && last.sort == sort && last.skipSort == skipSort && last.order === order && last.filters == filters &&
            last.addonOrder == addonOrder && last.chosen.size == chosen.size
        ) {
            var same = true
            for (i in chosen.indices) {
                if (last.chosen[i] !== chosen[i]) { same = false; break }
            }
            if (same) return last.result
        }
        val ordered = if (all.isEmpty() || skipSort) groupStreamsByProvider(chosen, addonOrder) else when (sort) {
            com.nuvio.tv.data.local.StreamListSort.SOURCE_ORDER -> groupStreamsByProvider(chosen, addonOrder)
            com.nuvio.tv.data.local.StreamListSort.HIGHEST_QUALITY ->
                chosen.sortedRanked(
                    Comparator { a, b ->
                        val c = b.k1.compareTo(a.k1)
                        if (c != 0) c else b.k2.compareTo(a.k2)
                    },
                    { it.qualityValue.toLong() },
                    { streamSizeBytes(it) ?: -1L }
                )
            com.nuvio.tv.data.local.StreamListSort.SMALLEST_FILE ->
                chosen.sortedRanked(Comparator { a, b -> a.k1.compareTo(b.k1) }, { streamSizeBytes(it) ?: Long.MAX_VALUE })
            com.nuvio.tv.data.local.StreamListSort.LARGEST_FILE ->
                chosen.sortedRanked(Comparator { a, b -> b.k1.compareTo(a.k1) }, { streamSizeBytes(it) ?: -1L })
            com.nuvio.tv.data.local.StreamListSort.BEST_QUALITY_FIRST -> {
                val byQuality = order?.takeIf { it.covers(chosen) }?.apply(chosen) ?: groupStreamsByProvider(chosen, addonOrder)
                // The user's add-on order comes first; the quality order stays inside each add-on (stable sort).
                val addonRank = addonOrder.withIndex().associate { it.value to it.index }
                byQuality.sortedRanked(
                    Comparator { a, b -> a.k1.compareTo(b.k1) },
                    { (addonRank[it.addonName] ?: Int.MAX_VALUE).toLong() }
                )
            }
        }
        val result = if (!filters.debridFirst) ordered else
            ordered.sortedRanked(Comparator { a, b -> a.k1.compareTo(b.k1) }, { if (it.isDebridSource()) 0L else 1L })
        // Play best on, All view: the Best match link goes first; the rest keep their order.
        val best = if (addonName == null && skipSort && result.isNotEmpty()) bestMatchIn(chosen, s) else null
        val shown = if (best == null) result else listOf(best) + result.filter { it !== best }
        // The source played last for this title goes right under Best match (only when there is a Best match).
        val placed = if (best == null || lastUsedNow == null) shown else {
            val pick = shown.firstOrNull { it !== best && it.isLastPlayed(lastUsedNow) }
            if (pick == null) shown else listOf(best, pick) + shown.filter { it !== best && it !== pick }
        }
        viewMemo = ViewMemo(chosen, sort, skipSort, addonOrder, order, filters, placed, lastUsedNow)
        return placed
    }

    /**
     * The Best match link among [pool] (already filtered): the same pick Play best makes (see bestMatchStream), but
     * built from the snapshot so it can run off the main thread.
     */
    private fun bestMatchIn(pool: List<Stream>, s: ViewSettings): Stream? {
        if (pool.isEmpty()) return null
        val order = s.order?.takeIf { it.covers(pool) }
            ?: com.nuvio.tv.core.player.StreamListOrder.of(pool, listQualityRules, listLowQuality) { mergeKeyOf(it) }
        val addonRank = s.addonOrder.withIndex().associate { it.value to it.index }
        val debridFirst = s.filters.debridFirst
        return order.apply(pool).minWithOrNull(
            compareBy<Stream>(
                { if (debridFirst && !it.isDebridSource()) 1 else 0 },
                { addonRank[it.addonName] ?: Int.MAX_VALUE }
            )
        )
    }

    /** Size of a link in bytes when the addon or debrid service reports it. */
    private fun streamSizeBytes(stream: Stream): Long? =
        stream.behaviorHints?.videoSize
            ?: stream.clientResolve?.stream?.raw?.size
            ?: stream.clientResolve?.stream?.raw?.folderSize

    /** Marks a link as not working on this TV: it leaves the list and Play best from now on. */
    fun markNotWorking(stream: Stream) {
        BadStreamLinks.mark(stream)
        applyListChoices()
    }

    /**
     * Sort, Instant only or the Filters sheet changed from the stream screen: re-list this view, and save the
     * choice when "Use for every title" is on.
     */
    fun applyListChoices(
        sort: com.nuvio.tv.data.local.StreamListSort? = null,
        instantOnly: Boolean? = null,
        filters: com.nuvio.tv.core.player.StreamListFilters? = null,
        playBestEnabled: Boolean? = null
    ) {
        streamFilterExpandJob?.cancel()
        flushPendingStreamUi() // apply any held-back batch first, so nothing stale lands after the change
        sort?.let { listSort = it }
        instantOnly?.let { listInstantOnly = it }
        filters?.let { listFilters = it }
        playBestEnabled?.let { listPlayBestEnabled = it }
        updateUiStateIfChanged { state ->
            state.copy(
                listSort = listSort,
                instantOnly = listInstantOnly,
                playBestEnabled = listPlayBestEnabled,
                listFilters = listFilters
            )
        }
        rebuildViewAsync()
        // The sort is the same saved default as Settings > Quality rules, so it is always stored here.
        sort?.let { viewModelScope.launch { playerSettingsDataStore.setStreamListSort(it) } }
        if (listRememberChoices) {
            viewModelScope.launch {
                instantOnly?.let { playerSettingsDataStore.setStreamInstantOnly(it) }
                filters?.let { playerSettingsDataStore.setStreamListFilters(it) }
            }
        }
    }

    /** "Use for every title" switched on or off. Turning it on saves the current sort and filters. */
    fun setRememberListChoices(enabled: Boolean) {
        listRememberChoices = enabled
        updateUiStateIfChanged { it.copy(rememberListChoices = enabled) }
        viewModelScope.launch {
            playerSettingsDataStore.setStreamRememberListChoices(enabled)
            if (enabled) {
                playerSettingsDataStore.setStreamListSort(listSort)
                playerSettingsDataStore.setStreamInstantOnly(listInstantOnly)
                playerSettingsDataStore.setStreamListFilters(listFilters)
            }
        }
    }

    /** Whether Play best has anything to play with the current Instant only and Filters choices. */
    fun canPlayBest(): Boolean = _uiState.value.allStreams.any { stream ->
        (!listInstantOnly || com.nuvio.tv.core.debrid.DirectDebridStreamFilter.isInstantCandidate(stream)) &&
            listFilters.matches(stream)
    }

    /**
     * Play best for this device: the top Best match stream, honouring Instant only and the Filters sheet.
     * Null when nothing matches.
     */
    fun bestMatchStream(): Stream? {
        val all = _uiState.value.allStreams
        // Links marked as not working are never picked (see markNotWorking).
        val pool = (if (listInstantOnly) all.filter { com.nuvio.tv.core.debrid.DirectDebridStreamFilter.isInstantCandidate(it) } else all)
            .filterNot { BadStreamLinks.isBad(it) }
            .filter { listFilters.matches(it) }
        if (pool.isEmpty()) return null
        // The list's order is already worked out as the links arrive; reuse it rather than ranking again
        // (ranking all links here is what made Play best wait). Links that arrived after it sort last.
        val order = listOrder
            ?: com.nuvio.tv.core.player.StreamListOrder.of(pool, listQualityRules, listLowQuality) { it.badgeMergeKey() }
        // The user's add-on order comes first: the best link from the top add-on wins, and a lower add-on
        // only plays when the ones above it have nothing left. Quality order holds inside each add-on.
        val addonRank = addonOrderNames.withIndex().associate { it.value to it.index }
        val debridFirst = listFilters.debridFirst
        val picked = order.apply(pool).minWithOrNull(
            compareBy<Stream>(
                { if (debridFirst && !it.isDebridSource()) 1 else 0 },
                { addonRank[it.addonName] ?: Int.MAX_VALUE }
            )
        )
        android.util.Log.i(
            "BadStreamLinks",
            "play best picked key=${picked?.let { BadStreamLinks.keyOf(it).take(12) }} name=${picked?.name} pool=${pool.size} all=${all.size}"
        )
        return picked
    }

    /** How many links the current view lists (the count header shows it). */
    fun shownStreamCount(): Int = streamFilterFullList.size

    private fun scheduleListOrder(all: List<Stream>) {
        synchronized(listOrderLock) {
            listOrderJob?.cancel()
            listOrderJob = viewModelScope.launch(heavyWorkDispatcher) {
                delay(150) // links arrive in bursts: rank once they settle
                val order = com.nuvio.tv.core.player.StreamListOrder.of(all, listQualityRules, listLowQuality) { mergeKeyOf(it) }
                ensureActive()
                listOrder = order
                if (order.covers(_uiState.value.allStreams)) requestViewRebuild(viewModelScope)
            }
        }
    }

    fun expandFilteredStreamsIfNeeded() {
        val current = _uiState.value.filteredStreams
        val full = streamFilterFullList
        if (current.size >= full.size) return
        val nextEnd = (current.size + STREAM_FILTER_PAGE_SIZE).coerceAtMost(full.size)
        updateUiStateIfChanged {
            it.copy(filteredStreams = full.subList(0, nextEnd))
        }
    }

    private var streamResolutionJob: Job? = null
    private var usenetPlayerLaunchJob: Job? = null
    private val pendingUsenetPlayback = com.nuvio.tv.core.usenet.PendingUsenetPlayback { url ->
        com.nuvio.tv.core.player.StreamFallbackHandoff.take(streamCacheKey, playbackProfileId, url)
        com.nuvio.tv.core.usenet.UsenetSidecar.peek()?.release(url)
    }

    fun abandonPendingUsenetPlayback() {
        pendingUsenetPlayback.release()
        // A dismissed player-choice dialog must not leave the screen believing a Usenet
        // selection still owns the prefetch.
        usenetSelectionStarted = false
    }


    suspend fun resolveStreamForPlayback(stream: Stream, saveLastLink: Boolean = true): StreamPlaybackInfo? {
        // The link as listed (before any debrid resolve), so a placeholder is marked under the key the list uses.
        com.nuvio.tv.core.player.PlaybackLinkCheck.armKeys(
            com.nuvio.tv.data.local.BadStreamLinks.identityKeys(stream),
            currentRuntimeMinutes ?: runtime
        )
        usenetPlayerLaunchJob?.cancel()
        usenetPlayerLaunchJob = null
        abandonPendingUsenetPlayback()
        if (!stream.isUsenet()) {
            // Normal HTTP/debrid/torrent selections never enter the Usenet fallback queue.
            streamResolutionJob?.cancel()
            streamResolutionJob = null
            return resolveForPlayback(stream, saveLastLink) { failure ->
                showDirectDebridPlaybackError(failure.message, failure.refreshStreams)
            }
        }
        val selectionJob = kotlinx.coroutines.currentCoroutineContext()[Job]
        if (streamResolutionJob !== selectionJob) streamResolutionJob?.cancel()
        streamResolutionJob = selectionJob
        val session = com.nuvio.tv.core.player.StreamFallbackSession(
            stream, _uiState.value.filteredStreams.ifEmpty { _uiState.value.allStreams },
            maxAttempts = com.nuvio.tv.core.usenet.UsenetSettings.read(context).fallbackMaxAttempts,
            isEnabled = { com.nuvio.tv.core.usenet.UsenetSettings.read(context).fallbackEnabled },
            isUnplayable = { com.nuvio.tv.core.usenet.UnplayableReleases.get(context).contains(it) },
            messages = com.nuvio.tv.core.player.streamFallbackMessages(context)
        )
        var candidate: Stream? = stream
        var pendingResolutionError: String? = null
        try {
            while (candidate != null) {
                val selectedCandidate = candidate
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (session.attempts > 0) {
                    updateUiStateIfChanged {
                        it.copy(
                            showDirectAutoPlayOverlay = true,
                            directAutoPlayMessage = com.nuvio.tv.core.player.nextStreamMessage(
                                context, session.attempts, session.lastFailureReason
                            ),
                            playbackErrorMessage = null
                        )
                    }
                }
                val result = try {
                    session.prepareCandidate(selectedCandidate) {
                        resolveForPlayback(
                            selectedCandidate, saveLastLink, session.attempts, session.lastFailureReason,
                            onUsenetFailure = { pendingResolutionError = it }
                        ) { failure -> showDirectDebridPlaybackError(failure.message, failure.refreshStreams) }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    pendingResolutionError = error.message
                    null
                }
                if (result != null) {
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    if (session.attempts > 0 && !session.enabled) break
                    session.resolved(selectedCandidate.copy(url = result.url, nzbUrl = null, servers = null))
                    com.nuvio.tv.core.player.StreamFallbackHandoff.put(
                        streamCacheKey, playbackProfileId, playbackUrlFor(result), session
                    )
                    updateUiStateIfChanged { it.copy(showDirectAutoPlayOverlay = false, directAutoPlayMessage = null) }
                    return result
                }
                candidate = session.next()
            }
        } finally {
            if (streamResolutionJob === selectionJob) streamResolutionJob = null
        }
        showDirectDebridPlaybackError(
            session.failureMessage ?: pendingResolutionError ?: context.getString(R.string.player_stream_fallback_exhausted),
            refreshStreams = false
        )
        return null
    }

    /**
     * Whether a source can be saved rather than played.
     *
     * This is decided from the URL alone, because the source has not been opened: a DRM-protected
     * or header-gated stream can still pass here and then fail once the download starts, which
     * the downloads screen reports. HLS and other segmented sources are refused up front, so the
     * Download action is not offered for them at all.
     */
    fun canDownload(info: StreamPlaybackInfo, settings: LiveTvSettings?): Boolean {
        // A Usenet release is served by a sidecar session that ends with this screen (and with
        // the player): the download would lose its source when that session is released.
        if (com.nuvio.tv.core.usenet.UsenetSidecar.isSessionUrl(info.url.orEmpty())) return false
        return VodDownloads.canDownload(downloadRequest(info, settings))
    }

    /** Starts saving a resolved source, to [destinationId]. Returns false when it can't be saved. */
    fun startDownload(
        info: StreamPlaybackInfo,
        destinationId: String,
        permissionConfirmed: Boolean,
        settings: LiveTvSettings?
    ): Boolean {
        // A sidecar session URL is not a durable source; see canDownload.
        if (com.nuvio.tv.core.usenet.UsenetSidecar.isSessionUrl(info.url.orEmpty())) return false
        return VodDownloads.start(
            context,
            downloadRequest(info, settings),
            destinationId,
            permissionConfirmed
        ) { url, headers, method, connectTimeout, readTimeout ->
            PlayerPlaybackNetworking.openConnection(url, headers, method, connectTimeout, readTimeout)
        }
    }

    /** The download setting pair, read once by the screen: they decide where the poster goes. */
    val downloadSettings: kotlinx.coroutines.flow.StateFlow<LiveTvSettings?>
        get() = downloadSettingsFlow

    private val downloadSettingsFlow = kotlinx.coroutines.flow.MutableStateFlow<LiveTvSettings?>(null)

    init {
        viewModelScope.launch { downloadSettingsFlow.value = liveTvPreferences.currentSettings() }
    }

    /**
     * What to save, plus the artwork the downloads library needs later. The poster settings come
     * from the Live TV settings screen; they are passed in because reading them is suspending.
     */
    private fun downloadRequest(info: StreamPlaybackInfo, settings: LiveTvSettings?): VodDownloads.Request =
        VodDownloads.Request(
            url = info.url.orEmpty(),
            headers = info.headers.orEmpty(),
            title = info.title,
            filename = info.filename,
            isLive = false,
            isYoutube = false,
            knownDrm = false,
            poster = poster ?: info.poster,
            contentType = contentType.takeIf { it.isNotBlank() } ?: info.contentType,
            contentId = contentId ?: info.contentId,
            // Carried so the downloads library can group a show's episodes under one poster.
            season = season,
            episode = episode,
            episodeTitle = episodeName,
            savePoster = settings?.downloadPostersEnabled ?: true,
            posterLocation = settings?.downloadPosterLocation ?: "DEVICE"
        )

    /**
     * Resolves [stream] for playback. A debrid result that cannot be played goes to [onDebridFailure]
     * instead of being shown, so the auto-play fallback can try another source before showing it.
     * A Usenet stream is opened by the engine; its failure goes to [onUsenetFailure] and is thrown.
     */
    private suspend fun resolveForPlayback(
        stream: Stream,
        saveLastLink: Boolean,
        fallbackAttempt: Int = 0,
        fallbackReason: String? = null,
        onUsenetFailure: (String) -> Unit = {},
        onDebridFailure: (DebridResolveFailure) -> Unit
    ): StreamPlaybackInfo? {
        usenetSelectionStarted = true
        if (!stream.isUsenet()) com.nuvio.tv.core.usenet.UsenetSidecar.peek()?.cancelPrefetch(usenetPrefetchOwner)
        if (stream.isUsenet()) {
            val showLoadingStatus = playerSettingsDataStore.playerSettings.first().showPlayerLoadingStatus
            updateUiStateIfChanged {
                it.copy(
                    showDirectAutoPlayOverlay = true,
                    directAutoPlayMessage = when {
                        fallbackAttempt > 0 -> com.nuvio.tv.core.player.nextStreamMessage(context, fallbackAttempt, fallbackReason)
                        showLoadingStatus -> context.getString(R.string.usenet_opening)
                        else -> null
                    },
                    playbackErrorMessage = null
                )
            }
            return try {
                val resolved = com.nuvio.tv.core.usenet.UsenetSidecar.get(context).resolve(stream, season, episode, playbackProfileId)
                pendingUsenetPlayback.replace(requireNotNull(resolved.url))
                updateUiStateIfChanged { it.copy(showDirectAutoPlayOverlay = false, directAutoPlayMessage = null) }
                // The session link ends with its session: the release itself is kept for reuse.
                getStreamForPlayback(resolved, saveLastLink = false).also { if (saveLastLink) saveUsenetLastLink(stream) }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (e: Exception) {
                usenetSelectionStarted = false
                onUsenetFailure(e.message ?: context.getString(R.string.usenet_failed))
                throw e
            }
        }
        stream.serverTarget?.let { target -> return prepareServerStream(stream, target) }
        if (stream.youTubeIdToResolve() != null) {
            return resolveYouTubeStreamForPlayback(stream)
        }
        if (!directDebridResolver.shouldResolveToPlayableStream(stream)) {
            Log.d(TAG, "resolveStreamForPlayback: no debrid resolve needed, using direct URL")
            return getStreamForPlayback(stream, saveLastLink)
        }

        Log.d(TAG, "resolveStreamForPlayback: starting debrid resolve for stream=${stream.name} addon=${stream.addonName}")
        val resolveStartMs = System.currentTimeMillis()

        val showLoadingStatus = playerSettingsDataStore.playerSettings.first().showPlayerLoadingStatus
        updateUiStateIfChanged {
            it.copy(
                showDirectAutoPlayOverlay = true,
                directAutoPlayMessage = if (showLoadingStatus) {
                    context.getString(R.string.debrid_resolving_stream)
                } else {
                    null
                },
                playbackErrorMessage = null
            )
        }

        val basePlaybackInfo = getStreamForPlayback(stream)
        val result = directDebridResolver.resolve(stream, season, episode)
        val resolveMs = System.currentTimeMillis() - resolveStartMs
        Log.d(TAG, "resolveStreamForPlayback: debrid resolve completed in ${resolveMs}ms result=${result::class.simpleName}")

        return when (result) {
            is DirectDebridResolveResult.Success -> {
                releaseDebridResolveOverlay()
                cancelStreamsLoad()
                val resolved = basePlaybackInfo.copy(
                    url = result.url,
                    isExternal = false,
                    isTorrent = false,
                    headers = null,
                    filename = result.filename ?: basePlaybackInfo.filename,
                    videoSize = result.videoSize ?: basePlaybackInfo.videoSize
                )
                StreamSidecarSubtitles.set(result.url, stream.subtitles)
                // Save resolved URL to cache for reuse last link
                if (!result.url.isNullOrBlank()) {
                    pendingCacheSaveJob = viewModelScope.launch {
                        streamLinkCacheDataStore.save(
                            contentKey = streamCacheKey,
                            url = result.url,
                            streamName = resolved.streamName,
                            headers = null,
                            filename = resolved.filename,
                            videoHash = resolved.videoHash,
                            videoSize = resolved.videoSize,
                            infoHash = resolved.infoHash,
                            fileIdx = resolved.fileIdx,
                            bingeGroup = resolved.bingeGroup,
                            contentLanguage = contentLanguage,
                            year = year,
                            addonName = resolved.addonName,
                            addonLogo = resolved.addonLogo,
                            streamDescription = resolved.streamDescription
                        )
                    }
                }
                resolved
            }
            DirectDebridResolveResult.MissingApiKey -> {
                onDebridFailure(DebridResolveFailure(context.getString(R.string.debrid_missing_api_key), refreshStreams = false))
                null
            }
            DirectDebridResolveResult.NotCached -> {
                onDebridFailure(DebridResolveFailure(context.getString(R.string.debrid_not_cached), refreshStreams = false))
                null
            }
            DirectDebridResolveResult.Stale -> {
                onDebridFailure(DebridResolveFailure(context.getString(R.string.debrid_stale_stream), refreshStreams = true))
                null
            }
            DirectDebridResolveResult.Error -> {
                onDebridFailure(DebridResolveFailure(context.getString(R.string.debrid_resolution_failed), refreshStreams = false))
                null
            }
        }
    }

    /**
     * Resolves the stream auto source selection picked, falling back past a debrid result that
     * cannot be played.
     *
     * An expired result, one no longer cached or a failed resolve used to end the auto-play here and
     * show the list. With falling back to the next matching source on, the next stream the selection
     * would pick is resolved instead, up to the configured number of further sources, the way the
     * player falls back when a source fails to start. Only the last failure is shown. The sources
     * tried here are handed to the player, so its own fallback skips them and the count covers both.
     */
    suspend fun resolveAutoPlayStreamForPlayback(stream: Stream): StreamPlaybackInfo? {
        val settings = playerSettingsDataStore.playerSettings.first()
        // Usenet keeps its own fallback to the next Usenet results.
        if (!settings.streamAutoPlayFallbackActive || stream.isUsenet()) return resolveStreamForPlayback(stream)
        val run = resolveWithSourceFallback<StreamPlaybackInfo, DebridResolveFailure>(
            first = stream,
            maxSources = settings.streamAutoPlayFallbackMaxSources,
            resolve = { candidate ->
                var failure: DebridResolveFailure? = null
                // A Usenet source goes through the Usenet fallback, which shows its own failure.
                val playbackInfo = if (candidate.isUsenet()) resolveStreamForPlayback(candidate)
                    else resolveForPlayback(candidate, saveLastLink = true) { failure = it }
                when {
                    playbackInfo != null -> AutoPlayResolveAttempt.Resolved(playbackInfo)
                    // A failure other than a debrid one was already shown where it happened.
                    else -> failure?.let { AutoPlayResolveAttempt.Failed(it) } ?: AutoPlayResolveAttempt.Ended
                }
            },
            nextCandidate = { failed, triedKeys ->
                nextSourceFallbackCandidate(
                    streams = _uiState.value.allStreams,
                    settings = settings,
                    installedAddonNames = autoPlayInstalledAddonNames,
                    triedKeys = triedKeys,
                    failedAddonName = failed.addonName,
                    failedInfoHash = failed.getEffectiveInfoHash()
                )?.also { next ->
                    Log.i(
                        TAG,
                        "Auto-selected source from ${failed.addonName} could not be resolved, " +
                            "falling back to ${next.name ?: next.addonName} from ${next.addonName}"
                    )
                }
            }
        )
        val playbackInfo = run.resolved
        if (playbackInfo == null) {
            run.failure?.let { failure -> showDirectDebridPlaybackError(failure.message, failure.refreshStreams) }
            return null
        }
        // A source that needs no debrid resolve does not take down what a failed one showed.
        if (run.attempts > 0) releaseDebridResolveOverlay()
        SourceFallbackHandoff.set(
            url = playbackUrlFor(playbackInfo),
            triedSources = SourceFallbackHandoff.TriedSources(keys = run.triedKeys, attempts = run.attempts)
        )
        return playbackInfo
    }

    private suspend fun prepareServerStream(stream: Stream, target: ServerPlaybackTarget): StreamPlaybackInfo? {
        val session = try {
            serverPlayback.prepare(target)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            updateUiStateIfChanged {
                it.copy(
                    showDirectAutoPlayOverlay = false,
                    directAutoPlayMessage = null,
                    playbackErrorMessage = context.getString(error.serverPlaybackMessageRes())
                )
            }
            return null
        }
        val playbackInfo = getStreamForPlayback(stream).copy(
            url = session.url,
            headers = session.headers.takeIf { it.isNotEmpty() },
            isServerStream = true
        )
        StreamSidecarSubtitles.set(session.url, session.subtitles + stream.subtitles)
        return playbackInfo
    }

    private suspend fun resolveYouTubeStreamForPlayback(stream: Stream): StreamPlaybackInfo? {
        Log.d(TAG, "resolveStreamForPlayback: resolving YouTube stream=${stream.name} addon=${stream.addonName}")
        val showLoadingStatus = playerSettingsDataStore.playerSettings.first().showPlayerLoadingStatus
        updateUiStateIfChanged {
            it.copy(
                showDirectAutoPlayOverlay = true,
                directAutoPlayMessage = if (showLoadingStatus) {
                    context.getString(R.string.youtube_resolving_stream)
                } else {
                    null
                },
                playbackErrorMessage = null
            )
        }

        val resolved = youTubeStreamResolver.resolve(stream)
        if (resolved == null) {
            showDirectDebridPlaybackError(context.getString(R.string.youtube_resolution_failed), refreshStreams = false)
            return null
        }
        if (!_uiState.value.isDirectAutoPlayFlow) {
            updateUiStateIfChanged {
                it.copy(
                    showDirectAutoPlayOverlay = false,
                    directAutoPlayMessage = null
                )
            }
        } else {
            updateUiStateIfChanged {
                it.copy(directAutoPlayMessage = null)
            }
        }
        // The resolved URL stops working after a few hours, so it isn't kept for reusing the last link.
        return getStreamForPlayback(resolved, saveLastLink = false)
    }

    fun onPlaybackErrorShown() {
        updateUiStateIfChanged { it.copy(playbackErrorMessage = null) }
    }

    fun rememberPlayedPlugin(bingeGroup: String?) {
        pluginManager.recordPluginProviderPlay(bingeGroup)
    }

    fun onInternalPlayerLaunching(playbackInfo: StreamPlaybackInfo) {
        pendingUsenetPlayback.handoff(playbackInfo.url)
        usenetSelectionStarted = true
        com.nuvio.tv.core.usenet.UsenetSidecar.peek()?.cancelPrefetch(usenetPrefetchOwner)
        streamRepository.setLocalPluginSearchPaused(true)
        updateUiStateIfChanged {
            it.copy(showDirectAutoPlayOverlay = false, directAutoPlayMessage = null)
        }
    }

    /**
     * Returns true if an external player is currently active (launched but not yet returned).
     * Used to keep the overlay visible while external player is on screen.
     */
    fun isExternalPlayerActive(): Boolean = externalPlaybackTracker.isTracking

    fun isExternalPlayerAutoLaunch(): Boolean = externalPlaybackTracker.isAutoLaunch

    /** True when this screen was reached by an auto-next that the user has since aborted, so its
     *  pending auto-launch should be skipped (fall back to the source list). */
    fun isAutoNextContinuationAborted(): Boolean = externalPlaybackTracker.isAutoNextContinuationAborted()

    fun consumeAbortedAutoNextContinuation() = externalPlaybackTracker.consumeAbortedAutoNextContinuation()

    /** Release the MainActivity auto-next loader once this Stream screen has settled. Hides the
     *  overlay only; it must not abort the chain, or a fast settle would suppress the next advance. */
    fun dismissExternalAutoNextOverlay(forceRelease: Boolean = false) {
        externalPlaybackTracker.releaseAutoNextOverlay(forceRelease = forceRelease)
    }

    /** Set to true when external player is launched, reset on stop. */
    private var externalPlayerLaunched = false
    private var externalPlayerLaunchTimeMs = 0L

    // Foreground gate for the stuck-loader timeout; healthy external playback
    // backgrounds us (ON_STOP). True at init since the screen starts visible.
    private val hostInForeground = MutableStateFlow(true)

    fun onHostStopped() {
        usenetPlayerLaunchJob?.cancel()
        usenetPlayerLaunchJob = null
        abandonPendingUsenetPlayback()
        if (streamResolutionJob?.isActive == true) {
            streamResolutionJob?.cancel()
            streamResolutionJob = null
            updateUiStateIfChanged { it.copy(showDirectAutoPlayOverlay = false, directAutoPlayMessage = null) }
        }
        hostInForeground.value = false
        com.nuvio.tv.core.usenet.UsenetSidecar.peek()?.cancelPrefetch(usenetPrefetchOwner)
    }

    private fun prefetchTopUsenet(streams: List<Stream> = _uiState.value.allStreams) {
        if (usenetSelectionStarted || !hostInForeground.value) return
        val settings = currentViewSettings()
        // Only a link the user can actually see: a hidden or marked-bad release must not open
        // NNTP connections. Prefetch is also off by default: don't start the 100+ MB sidecar on
        // browsing alone, only when a release is opened.
        val candidate = streams.firstOrNull {
            it.isUsenet() && !com.nuvio.tv.data.local.BadStreamLinks.isBad(it) &&
                (!settings.instantOnly || com.nuvio.tv.core.debrid.DirectDebridStreamFilter.isInstantCandidate(it)) &&
                settings.filters.matches(it)
        } ?: return
        val prefetchEnabled = runCatching { com.nuvio.tv.core.usenet.UsenetSettings.read(context).prefetchResults }
            .getOrDefault(false)
        if (!prefetchEnabled) return
        val sidecar = com.nuvio.tv.core.usenet.UsenetSidecar.get(context)
        sidecar.prewarmForSources()
        sidecar.prefetch(usenetPrefetchOwner, candidate, season, episode, playbackProfileId)
    }
    private var externalOverlayHideJob: kotlinx.coroutines.Job? = null

    fun stopExternalPlayerTracking() {
        if (!externalPlayerLaunched) return
        // Ignore if called during subtitle fetch (MAX_VALUE) or within 500ms of
        // actual player launch — this is a spurious ON_RESUME from DisposableEffect
        // registration, not a real return from external player.
        if (externalPlayerLaunchTimeMs == Long.MAX_VALUE) return
        if (System.currentTimeMillis() - externalPlayerLaunchTimeMs < 500L) return
        externalPlayerLaunched = false
        externalPlayerLaunchTimeMs = 0L
        if (isTorrentStreamStarted) {
            torrentService.stopStream()
            isTorrentStreamStarted = false
        }
        // Like the torrent above: otherwise the engine keeps the session's memory and connections.
        pendingUsenetPlayback.externalPlayerReturned()
        if (com.nuvio.tv.core.player.ZidooPlayerMonitor.isZidooDevice()) {
            externalPlaybackTracker.dismissOverlayOnly()
        } else {
            externalPlaybackTracker.stopTracking()
        }
        streamRepository.setLocalPluginSearchPaused(false)
        updateUiStateIfChanged {
            it.copy(
                showDirectAutoPlayOverlay = false,
                directAutoPlayMessage = null,
                directAutoPlayProgress = null
            )
        }
        // Secondary cover. The primary flash fix is the tracker's auto-next loader (raised in
        // MainActivity.onStart on return); this just keeps the stream-screen loader up ~0.7s so
        // the episode list can't paint underneath during the handoff. On auto-next, navigation
        // replaces this screen first; on a plain exit the cover lingers ~0.7s then the list shows.
        externalOverlayHideJob?.cancel()
        externalOverlayHideJob = viewModelScope.launch {
            kotlinx.coroutines.delay(700L)
            updateUiStateIfChanged { it.copy(externalPlayerOverlayVisible = false) }
        }
    }

    /** Takes down what the debrid resolve put on screen, keeping the direct auto-play cover itself. */
    private fun releaseDebridResolveOverlay() {
        if (!_uiState.value.isDirectAutoPlayFlow) {
            updateUiStateIfChanged {
                it.copy(
                    showDirectAutoPlayOverlay = false,
                    directAutoPlayMessage = null
                )
            }
        } else {
            updateUiStateIfChanged {
                it.copy(directAutoPlayMessage = null)
            }
        }
    }

    private fun showDirectDebridPlaybackError(message: String, refreshStreams: Boolean) {
        abandonPendingUsenetPlayback()
        directAutoPlayFlowEnabledForSession = false
        updateUiStateIfChanged {
            it.copy(
                isDirectAutoPlayFlow = false,
                showDirectAutoPlayOverlay = false,
                directAutoPlayMessage = null,
                autoPlayStream = null,
                playbackErrorMessage = message
            )
        }
        if (refreshStreams) {
            loadStreams(forceRefresh = true)
        }
    }

    /**
     * Gets the selected stream for playback
     */
    fun getStreamForPlayback(stream: Stream, saveLastLink: Boolean = true): StreamPlaybackInfo {
        cancelStreamsLoad()
        val playbackInfo = StreamPlaybackInfo(
            url = stream.getStreamUrl(),
            title = _uiState.value.title,
            streamName = stream.name ?: stream.addonName,
            year = year,
            isExternal = stream.isExternal(),
            isTorrent = stream.isTorrent(),
            infoHash = stream.getEffectiveInfoHash(),
            ytId = stream.ytId,
            headers = stream.behaviorHints?.proxyHeaders?.request,
            contentId = contentId ?: videoId.substringBefore(":"),  // Use explicit contentId or extract from videoId
            contentType = contentType,
            contentName = contentName ?: title,
            poster = poster,
            backdrop = backdrop,
            logo = logo,
            videoId = videoId,
            season = season,
            episode = episode,
            episodeTitle = episodeName,
            bingeGroup = stream.behaviorHints?.bingeGroup,
            profileId = playbackProfileId,
            filename = stream.behaviorHints?.filename,
            videoHash = stream.behaviorHints?.videoHash,
            videoSize = stream.behaviorHints?.videoSize,
            addonName = stream.addonName,
            addonLogo = stream.addonLogo,
            streamDescription = stream.description,
            fileIdx = stream.getEffectiveFileIdx(),
            sources = stream.sources,
            contentLanguage = contentLanguage,
            audioDelayMs = stream.behaviorHints?.audioDelayMs,
            audioDelayLanguage = stream.behaviorHints?.audioDelayLanguage,
            clearKeys = stream.behaviorHints?.clearKeys,
            streamType = stream.declaredType
        )
        StreamSidecarSubtitles.set(playbackUrlFor(playbackInfo), stream.subtitles)

        val url = playbackInfo.url
        if (saveLastLink && !url.isNullOrBlank() && !playbackInfo.isExternal) {
            pendingCacheSaveJob = viewModelScope.launch {
                streamLinkCacheDataStore.save(
                    contentKey = streamCacheKey,
                    url = url,
                    streamName = playbackInfo.streamName,
                    headers = playbackInfo.headers,
                    filename = playbackInfo.filename,
                    videoHash = playbackInfo.videoHash,
                    videoSize = playbackInfo.videoSize,
                    infoHash = playbackInfo.infoHash,
                    fileIdx = playbackInfo.fileIdx,
                    bingeGroup = playbackInfo.bingeGroup,
                    contentLanguage = contentLanguage,
                    year = year,
                    audioDelayMs = playbackInfo.audioDelayMs,
                    audioDelayLanguage = playbackInfo.audioDelayLanguage,
                    clearKeys = playbackInfo.clearKeys,
                    declaredType = playbackInfo.streamType,
                    addonName = playbackInfo.addonName,
                    addonLogo = playbackInfo.addonLogo,
                    streamDescription = playbackInfo.streamDescription
                )
            }
        }
        return playbackInfo
    }

    /** Only built-in releases: their providers are rebuilt from today's settings when reused. */
    private fun saveUsenetLastLink(stream: Stream) {
        val nzbUrl = stream.nzbUrl ?: return
        if (stream.addonName != com.nuvio.tv.core.usenet.BuiltInUsenetService.GROUP_NAME) return
        pendingCacheSaveJob = viewModelScope.launch {
            // The link cache is not encrypted: the link is kept without its indexer's API key.
            // Without the sources to find the key in it, the link is not kept at all.
            val sources = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { usenetSourceSettings.read() }.getOrNull()
            } ?: return@launch
            streamLinkCacheDataStore.save(
                contentKey = streamCacheKey,
                url = "",
                streamName = stream.name ?: stream.addonName,
                headers = null,
                videoSize = stream.behaviorHints?.videoSize,
                contentLanguage = contentLanguage,
                year = year,
                nzbUrl = com.nuvio.tv.core.usenet.BuiltInUsenetService.withoutApiKeys(nzbUrl, sources),
                releaseTitle = stream.title,
                publishedAt = stream.publishedAt
            )
        }
    }

    suspend fun awaitStreamLinkCacheSave() {
        pendingCacheSaveJob?.join()
    }

    /** The source last played for this title or episode (what Reuse Last Link keeps), for the LAST USED badge. */
    private val _lastPlayedLink = MutableStateFlow<CachedStreamLink?>(null)
    val lastPlayedLink: StateFlow<CachedStreamLink?> = _lastPlayedLink.asStateFlow()

    fun loadLastPlayedLink() {
        viewModelScope.launch {
            _lastPlayedLink.value = runCatching {
                streamLinkCacheDataStore.getValid(contentKey = streamCacheKey, maxAgeMs = Long.MAX_VALUE)
            }.getOrNull()
        }
    }

    private suspend fun persistBingeGroupForPlayback(playbackInfo: StreamPlaybackInfo) {
        val cid = playbackInfo.contentId?.takeIf { it.isNotBlank() } ?: return
        bingeGroupCacheDataStore.replace(cid, playbackInfo.bingeGroup, playbackInfo.filename, playbackInfo.infoHash)
    }

    fun persistBingeGroupForStream(stream: Stream) {
        val cid = contentId?.takeIf { it.isNotBlank() } ?: return
        val bg = stream.behaviorHints?.bingeGroup
        val fn = stream.behaviorHints?.filename
        val ih = stream.infoHash
        viewModelScope.launch {
            bingeGroupCacheDataStore.replace(cid, bg, fn, ih)
        }
    }

    override fun onCleared() {
        usenetPlayerLaunchJob?.cancel()
        abandonPendingUsenetPlayback()
        pendingUsenetPlayback.externalPlayerReturned()
        streamResolutionJob?.cancel()
        com.nuvio.tv.core.usenet.UsenetSidecar.peek()?.cancelPrefetch(usenetPrefetchOwner)
        super.onCleared()
        if (isTorrentStreamStarted && !externalPlaybackTracker.isOwningTorrentStream) {
            torrentService.stopStream()
            isTorrentStreamStarted = false
        }
        externalOverlayHideJob?.cancel()
        streamLoadScope?.cancel()
        streamLoadScope = null
        streamLoadJob = null
        sourceChipErrorDismissJob?.cancel()
    }

    /**
     * Get the resume position (in ms) for the given playback info.
     * Returns 0 if no progress is saved.
     */
    suspend fun getResumePositionMs(playbackInfo: StreamPlaybackInfo): Long {
        val contentId = playbackInfo.contentId ?: return 0L
        val progress = if (playbackInfo.season != null && playbackInfo.episode != null) {
            watchProgressRepository.getEpisodeProgress(
                contentId,
                playbackInfo.season,
                playbackInfo.episode,
                playbackInfo.profileId
            )
        } else {
            watchProgressRepository.getProgress(contentId, playbackInfo.profileId)
        }
        val wp = progress.first() ?: return 0L
        // Don't resume if completed
        if (wp.isCompleted()) return 0L
        return wp.position
    }

    /**
     * Launch external player via the centralized [ExternalPlaybackTracker].
     * Handles metadata, keep-alive service, Zidoo polling, and ActivityResult - all
     * independently of composable lifecycle.
     *
     * If "Forward subtitles to external player" is enabled, fetches subtitles in
     * preferred language before launching (with overlay feedback).
     */
    suspend fun launchExternalPlayer(
        playbackInfo: StreamPlaybackInfo,
        url: String,
        resumePositionMs: Long = 0L,
        startFromBeginning: Boolean = false,
        autoLaunch: Boolean = false,
        context: android.content.Context
    ) {
        val usenet = com.nuvio.tv.core.usenet.UsenetSidecar.isSessionUrl(url)
        val launchJob = kotlinx.coroutines.currentCoroutineContext()[Job]
        if (usenet) usenetPlayerLaunchJob = launchJob
        try {
            launchExternalPlayerPrepared(playbackInfo, url, resumePositionMs, startFromBeginning, autoLaunch, context)
        } finally {
            if (usenet && usenetPlayerLaunchJob === launchJob) usenetPlayerLaunchJob = null
            // After a successful launch handoff this is a no-op. Otherwise an
            // exception/cancellation during subtitle or resume preparation must
            // release the session that never reached a player.
            if (usenet) pendingUsenetPlayback.release(url)
        }
    }

    private suspend fun launchExternalPlayerPrepared(
        playbackInfo: StreamPlaybackInfo,
        url: String,
        resumePositionMs: Long,
        startFromBeginning: Boolean,
        autoLaunch: Boolean,
        context: android.content.Context
    ) {
        streamRepository.setLocalPluginSearchPaused(true)
        externalOverlayHideJob?.cancel()
        // Preserve the current message; blanking it made the card's Crossfade flash
        // empty before the subtitle/skip fetch set the next one.
        updateUiStateIfChanged {
            it.copy(
                showDirectAutoPlayOverlay = true,
                externalPlayerOverlayVisible = true
            )
        }

        // Persist only the stream that actually launches. A missing group clears stale reuse state.
        persistBingeGroupForPlayback(playbackInfo)

        var playUrl = url
        if (playbackInfo.isTorrent || url.startsWith("torrent:")) {
            val torrentSettingsData = torrentSettings.settings.first()
            val statsHidden = torrentSettingsData.hideTorrentStats

            updateUiStateIfChanged {
                it.copy(
                    directAutoPlayMessage = context.getString(R.string.player_torrent_starting_engine),
                    directAutoPlayProgress = null
                )
            }
            
            val fileLimit = playbackInfo.videoSize ?: Long.MAX_VALUE
            val preloadTarget = minOf(5_242_880L, fileLimit)

            val preloadCompleted = kotlinx.coroutines.CompletableDeferred<Unit>()
            val statsJob = viewModelScope.launch {
                torrentService.state.collectLatest { torrentState ->
                    when (torrentState) {
                        is TorrentState.Idle -> { /* No-op */ }
                        is TorrentState.Connecting -> {
                            updateUiStateIfChanged {
                                it.copy(
                                    directAutoPlayMessage = context.getString(R.string.player_torrent_connecting_peers),
                                    directAutoPlayProgress = null
                                )
                            }
                        }
                        is TorrentState.Streaming -> {
                            val message = if (statsHidden) {
                                null
                            } else {
                                val speed = formatSpeed(context, torrentState.downloadSpeed)
                                val peerInfo = context.getString(R.string.player_torrent_peer_info, torrentState.seeds, torrentState.peers)
                                val mbLoaded = formatMB(context, torrentState.loadedBytes)
                                context.getString(R.string.player_torrent_loading_status, mbLoaded, peerInfo, speed)
                            }

                            val progress = (torrentState.deliveredBytes.toFloat() / preloadTarget).coerceIn(0f, 1f)

                            updateUiStateIfChanged {
                                it.copy(
                                    directAutoPlayMessage = message,
                                    directAutoPlayProgress = progress
                                )
                            }

                            if (torrentState.deliveredBytes >= preloadTarget) {
                                preloadCompleted.complete(Unit)
                            }
                        }
                        is TorrentState.Error -> {
                            preloadCompleted.completeExceptionally(Exception(torrentState.message))
                        }
                    }
                }
            }

            var call: okhttp3.Call? = null
            var fetchJob: kotlinx.coroutines.Job? = null
            var keepStreamForPlayer = false
            try {
                val trackers = playbackInfo.sources
                    ?.filter { it.startsWith("tracker:") }
                    ?.map { it.removePrefix("tracker:") }
                    ?: emptyList()
                val localUrl = torrentService.startStream(
                    infoHash = playbackInfo.infoHash ?: "",
                    fileIdx = playbackInfo.fileIdx,
                    filename = playbackInfo.filename,
                    trackers = trackers
                )
                playUrl = localUrl
                isTorrentStreamStarted = true

                val client = okhttp3.OkHttpClient.Builder()
                    .dns(com.nuvio.tv.core.network.IPv4FirstDns())
                    .socketFactory(com.nuvio.tv.core.network.NoDelaySocketFactory)
                    .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                    .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
                    .build()
                val request = okhttp3.Request.Builder()
                    .url(localUrl)
                    .build()
                val activeCall = client.newCall(request)
                call = activeCall

                fetchJob = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    try {
                        activeCall.execute().use { response ->
                            if (response.isSuccessful) {
                                val byteStream = response.body?.byteStream()
                                val buffer = ByteArray(16384)
                                while (this@launch.isActive) {
                                    val read = byteStream?.read(buffer) ?: -1
                                    if (read == -1) break
                                }
                            }
                        }
                    } catch (e: Exception) {
                        Log.d(TAG, "Preload background HTTP request cancelled or failed: ${e.message}")
                    }
                }

                val preloaded = kotlinx.coroutines.withTimeoutOrNull(60_000L) {
                    preloadCompleted.await()
                    true
                } ?: false

                if (!preloaded) {
                    throw Exception(context.getString(R.string.torrent_error_start_timeout, 60))
                }
                keepStreamForPlayer = true
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start torrent stream for external player", e)
                updateUiStateIfChanged {
                    it.copy(
                        showDirectAutoPlayOverlay = false,
                        externalPlayerOverlayVisible = false,
                        directAutoPlayMessage = null,
                        directAutoPlayProgress = null,
                        playbackErrorMessage = context.getString(
                            R.string.player_error_failed_start_torrent,
                            e.message ?: context.getString(R.string.error_unknown)
                        )
                    )
                }
                externalPlaybackTracker.releaseAutoNextOverlay(forceRelease = true)
                streamRepository.setLocalPluginSearchPaused(false)
                return
            } finally {
                call?.cancel()
                fetchJob?.cancel()
                statsJob.cancel()
                if (!keepStreamForPlayer && isTorrentStreamStarted) {
                    torrentService.stopStream()
                    isTorrentStreamStarted = false
                }
            }
        }

        externalPlayerLaunched = true
        // Block stopExternalPlayerTracking during subtitle fetch and player launch.
        // Will be set to real timestamp right before the player intent is sent.
        externalPlayerLaunchTimeMs = Long.MAX_VALUE

        val contentId = playbackInfo.contentId ?: videoId.substringBefore(":")
        val metadata = com.nuvio.tv.core.player.ExternalPlaybackMetadata(
            contentId = contentId,
            contentType = playbackInfo.contentType ?: "movie",
            contentName = playbackInfo.contentName ?: playbackInfo.title,
            poster = playbackInfo.poster,
            backdrop = playbackInfo.backdrop,
            logo = playbackInfo.logo,
            videoId = playbackInfo.videoId ?: contentId,
            season = playbackInfo.season,
            episode = playbackInfo.episode,
            episodeTitle = playbackInfo.episodeTitle,
            year = playbackInfo.year,
            profileId = playbackInfo.profileId
        )

        var launched = false
        try {
            val settings = playerSettingsDataStore.playerSettings.first()
            val subtitleInputs = if (settings.externalPlayerForwardSubtitles) {
                fetchSubtitlesForExternalPlayer(metadata, playbackInfo, settings)
            } else {
                null
            }
            if (settings.externalPlayerSendSkipSegments) {
                updateUiStateIfChanged {
                    it.copy(
                        directAutoPlayMessage = if (settings.showPlayerLoadingStatus) {
                            context.getString(R.string.external_player_loading_skip_segments)
                        } else {
                            null
                        },
                        directAutoPlayProgress = null
                    )
                }
            }

            // Set timestamp right before actual launch so the 500ms guard
            // protects against spurious ON_RESUME after the player intent is sent.
            externalPlayerLaunchTimeMs = System.currentTimeMillis()

            launched = externalPlaybackTracker.launchPlayer(
                metadata = metadata,
                url = playUrl,
                title = metadata.buildPlayerTitle(),
                headers = playbackInfo.headers,
                resumePositionMs = resumePositionMs,
                startFromBeginning = startFromBeginning,
                subtitles = subtitleInputs,
                autoLaunch = autoLaunch,
                nextEpisodeSnapshot = playbackMetaVideos?.let { videos ->
                    externalPlaybackTracker.resolveNextEpisodeSnapshot(metadata, videos)
                },
                ownsTorrentStream = isTorrentStreamStarted,
                context = context
            )
            if (launched) {
                rememberPlayedPlugin(playbackInfo.bingeGroup)
                // The external player cannot close the Usenet session; stopExternalPlayerTracking does.
                pendingUsenetPlayback.handoffExternal(playbackInfo.url)
            }
        } finally {
            if (!launched) {
                pendingUsenetPlayback.release(playbackInfo.url)
                abortExternalHandoff()
            }
        }
    }

    private fun abortExternalHandoff() {
        if (externalPlaybackTracker.isOwningTorrentStream) return
        streamRepository.setLocalPluginSearchPaused(false)
        externalPlayerLaunched = false
        externalPlayerLaunchTimeMs = 0L
        if (isTorrentStreamStarted) {
            torrentService.stopStream()
            isTorrentStreamStarted = false
        }
        updateUiStateIfChanged {
            it.copy(
                showDirectAutoPlayOverlay = false,
                externalPlayerOverlayVisible = false,
                directAutoPlayMessage = null,
                directAutoPlayProgress = null
            )
        }
    }

    /**
     * Fetch subtitles in preferred language for external player.
     * Shows "Loading subtitles..." on overlay during fetch.
     * Returns null on failure (player launches without subtitles).
     */
    private suspend fun fetchSubtitlesForExternalPlayer(
        metadata: com.nuvio.tv.core.player.ExternalPlaybackMetadata,
        playbackInfo: StreamPlaybackInfo,
        settings: PlayerSettings
    ): List<com.nuvio.tv.core.player.SubtitleInput>? {
        val preferred = settings.subtitleStyle.preferredLanguage.trim().lowercase()
        if (preferred == "none") return null

        val preferredLanguages = listOfNotNull(
            preferred,
            settings.subtitleStyle.secondaryPreferredLanguage?.trim()?.lowercase()
                ?.takeIf { it != "none" && it.isNotBlank() }
        ).distinct()

        if (preferredLanguages.isEmpty()) return null

        val showLoadingStatus = settings.showPlayerLoadingStatus
        updateUiStateIfChanged {
            it.copy(
                directAutoPlayMessage = if (showLoadingStatus) {
                    context.getString(R.string.subtitle_loading_addon)
                } else {
                    null
                }
            )
        }

        return try {
            val addonSubtitles = subtitleRepository.getSubtitles(
                type = metadata.contentType,
                id = metadata.contentId,
                videoId = metadata.videoId,
                videoHash = playbackInfo.videoHash,
                videoSize = playbackInfo.videoSize,
                filename = playbackInfo.filename,
                onProgress = { completed, total, addonName ->
                    val msg = if (completed == 0) {
                        context.getString(R.string.player_loading_subtitles_from, total)
                    } else if (addonName != null) {
                        context.getString(R.string.player_loading_subtitles_addon, addonName, completed, total)
                    } else {
                        context.getString(R.string.player_loading_subtitles_progress, completed, total)
                    }
                    if (showLoadingStatus) {
                        updateUiStateIfChanged { it.copy(directAutoPlayMessage = msg) }
                    }
                }
            )
            val allSubtitles = (
                StreamSidecarSubtitles.forUrl(playbackUrlFor(playbackInfo).orEmpty()) + addonSubtitles
            ).distinctBy { "${it.id}|${it.url}" }

            // Filter to preferred languages only
            val filtered = allSubtitles.filter { subtitle ->
                preferredLanguages.any { lang ->
                    com.nuvio.tv.ui.screens.player.PlayerSubtitleUtils.matchesLanguageCode(
                        subtitle.lang, lang
                    )
                }
            }

            if (filtered.isEmpty()) {
                Log.d(TAG, "No subtitles found for preferred languages: $preferredLanguages")
                null
            } else {
                Log.d(TAG, "Found ${filtered.size} subtitles for external player, downloading to cache...")
                val inputs = filtered.map { subtitle ->
                    com.nuvio.tv.core.player.SubtitleInput(
                        url = subtitle.url,
                        name = "${subtitle.getDisplayLanguage()} - ${subtitle.addonName}",
                        lang = subtitle.lang
                    )
                }
                // Download subtitle files to local cache and convert to content:// URIs
                subtitleFileCache.cacheSubtitles(inputs)
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (e: Exception) {
            Log.w(TAG, "Failed to fetch subtitles for external player", e)
            null
        }
    }

    /**
     * Save watch progress returned by an external player.
     * Called when the external player returns position/duration data via ActivityResult.
     *
     * Sends both scrobbleStart + scrobbleStop to Trakt so the playback session is properly
     * recorded (Trakt requires an active session before stop will persist progress).
     */
    fun saveExternalPlayerProgress(
        playbackInfo: StreamPlaybackInfo,
        positionMs: Long,
        durationMs: Long?
    ) {
        val contentId = playbackInfo.contentId ?: return
        val videoId = playbackInfo.videoId ?: contentId
        val effectiveDuration = durationMs ?: 0L

        viewModelScope.launch {
            val progress = WatchProgress(
                contentId = contentId,
                contentType = playbackInfo.contentType ?: "movie",
                name = playbackInfo.contentName ?: playbackInfo.title,
                poster = playbackInfo.poster,
                backdrop = playbackInfo.backdrop,
                logo = playbackInfo.logo,
                videoId = videoId,
                season = playbackInfo.season,
                episode = playbackInfo.episode,
                episodeTitle = playbackInfo.episodeTitle,
                position = positionMs,
                duration = effectiveDuration,
                lastWatched = System.currentTimeMillis()
            )
            Log.d(TAG, "Saving external player progress: pos=${positionMs}ms, dur=${effectiveDuration}ms, " +
                "content=$contentId, video=$videoId")
            watchProgressRepository.saveProgress(progress, playbackInfo.profileId)

            val progressPercent = if (effectiveDuration > 0L) {
                (positionMs.toFloat() / effectiveDuration.toFloat() * 100f).coerceIn(0f, 100f)
            } else {
                0f
            }
            if (progressPercent > 0f) {
                val scrobbleItem = buildScrobbleItem(playbackInfo)
                if (scrobbleItem != null) {
                    trackingScrobbleCoordinator.scrobble(
                        TrackingScrobbleAction.START,
                        TrackingScrobbleEvent(scrobbleItem, 0.0)
                    )
                    trackingScrobbleCoordinator.scrobble(
                        TrackingScrobbleAction.STOP,
                        TrackingScrobbleEvent(scrobbleItem, progressPercent.toDouble())
                    )
                }
            }
        }
    }

    private fun buildScrobbleItem(playbackInfo: StreamPlaybackInfo): TrackingMediaReference? {
        val rawContentId = playbackInfo.contentId ?: return null
        val reference = buildTrackingMediaReference(
            contentType = playbackInfo.contentType ?: "movie",
            parentMetaId = rawContentId,
            videoId = playbackInfo.videoId,
            title = playbackInfo.contentName ?: playbackInfo.title,
            releaseInfo = playbackInfo.year,
            seasonNumber = playbackInfo.season,
            episodeNumber = playbackInfo.episode,
            episodeTitle = playbackInfo.episodeTitle
        )
        return reference.takeIf { media ->
            media.hasResolvableIdentity &&
                (media.kind == TrackingMediaKind.MOVIE ||
                    media.kind == TrackingMediaKind.ANIME ||
                    media.episode != null)
        }
    }

}

private fun Stream.badgeMergeKey(): String {
    infoHash?.lowercase()?.let { hash -> return "$addonName|$hash:${fileIdx ?: ""}" }
    // Use the playable URL as primary key - but for streams without a playable URL
    // (e.g. statistic/informational entries that only have externalUrl), fall back
    // to name+title+description to avoid all such streams collapsing to one key.
    val playableUrl = url ?: clientResolve?.let { resolve ->
        resolve.stream?.raw?.filename ?: resolve.infoHash
    }
    if (playableUrl != null) {
        val nameSuffix = name?.takeIf { it.isNotBlank() }?.let { "|$it" } ?: ""
        return "$addonName|$playableUrl$nameSuffix"
    }
    return "$addonName|${name}:${title}:${description?.hashCode() ?: 0}"
}

data class StreamPlaybackInfo(
    val url: String?,
    val title: String,
    val streamName: String,
    val year: String?,
    val isExternal: Boolean,
    val isTorrent: Boolean,
    val infoHash: String?,
    val ytId: String?,
    val headers: Map<String, String>?,
    // Watch progress metadata
    val contentId: String?,
    val contentType: String?,
    val contentName: String?,
    val poster: String?,
    val backdrop: String?,
    val logo: String?,
    val videoId: String?,
    val season: Int?,
    val episode: Int?,
    val episodeTitle: String?,
    val bingeGroup: String?,
    val profileId: Int,
    val filename: String? = null,
    val videoHash: String? = null,
    val videoSize: Long? = null,
    val addonName: String? = null,
    val addonLogo: String? = null,
    val streamDescription: String? = null,
    val fileIdx: Int? = null,
    val sources: List<String>? = null,
    val contentLanguage: String? = null,
    val audioDelayMs: Int? = null,
    val audioDelayLanguage: String? = null,
    /** ClearKey DRM pairs: only the internal player can be handed them. */
    val clearKeys: String? = null,
    val isServerStream: Boolean = false,
    /** The link was taken from the reuse-last-link cache, not picked fresh from add-ons. */
    val fromLinkCache: Boolean = false,
    val streamType: String? = null
) {
    /** A media server link or ClearKey keys cannot be handed to an external player. */
    val forcesInternalPlayer: Boolean get() = isServerStream || clearKeys != null
}

/** A debrid result that could not be played: what to show, and whether the results are stale. */
private data class DebridResolveFailure(val message: String, val refreshStreams: Boolean)

private fun playbackUrlFor(playbackInfo: StreamPlaybackInfo): String? =
    playbackInfo.url?.takeIf { it.isNotBlank() }
        ?: if (playbackInfo.isTorrent) playbackInfo.infoHash?.let { "torrent://$it" } else null

private fun Stream.isReadyForDebridPreparation(): Boolean =
    getStreamUrl() == null &&
        (isDirectDebrid() || (needsLocalDebridResolve() && debridCacheStatus?.state == StreamDebridCacheState.CACHED))

private fun formatSpeed(context: android.content.Context, bytesPerSec: Long): String {
    return when {
        bytesPerSec >= 1_048_576 -> context.getString(R.string.unit_speed_mb_s, String.format("%.1f", bytesPerSec / 1_048_576.0))
        bytesPerSec >= 1_024 -> context.getString(R.string.unit_speed_kb_s, String.format("%.0f", bytesPerSec / 1_024.0))
        else -> context.getString(R.string.unit_speed_b_s, bytesPerSec)
    }
}

private fun formatMB(context: android.content.Context, bytes: Long): String =
    context.getString(R.string.unit_size_mb, String.format("%.1f", bytes / 1_048_576.0))
