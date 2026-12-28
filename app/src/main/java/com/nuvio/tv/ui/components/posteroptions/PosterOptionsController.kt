package com.nuvio.tv.ui.components.posteroptions

import android.util.Log
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.core.tracking.TrackingMembershipRemovalConfirmation
import com.nuvio.tv.core.tracking.mergeTrackingMembershipWithTabs
import com.nuvio.tv.core.tracking.toggleTrackingMembershipSelection
import com.nuvio.tv.data.local.WatchedSeriesStateHolder
import com.nuvio.tv.data.repository.parseContentIds
import com.nuvio.tv.domain.model.LibraryEntryInput
import com.nuvio.tv.domain.model.LibrarySourceMode
import com.nuvio.tv.domain.model.ListMembershipChanges
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.model.isSeriesLikeType
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.repository.LibraryRepository
import com.nuvio.tv.domain.repository.MetaRepository
import com.nuvio.tv.domain.repository.WatchProgressRepository
import com.nuvio.tv.livetv.data.CustomChannelDef
import com.nuvio.tv.livetv.data.SeriesChannels
import com.nuvio.tv.livetv.data.SeriesEpisode
import com.nuvio.tv.livetv.data.toCustomEntry
import com.nuvio.tv.livetv.record.LiveTvNotice
import com.nuvio.tv.livetv.series.SeriesChannelEntryPoint
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Reusable controller for the long-press / hold-down poster options menu.
 *
 * Inject into a ViewModel via Hilt and call [bind] from the VM's init with
 * `viewModelScope`. The screen renders [PosterOptionsHost] with [state] and
 * wires [show] to each card's `onLongPress`.
 */
class PosterOptionsController @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext private val appContext: android.content.Context,
    private val libraryRepository: LibraryRepository,
    private val watchProgressRepository: WatchProgressRepository,
    private val metaRepository: MetaRepository,
    private val watchedSeriesStateHolder: WatchedSeriesStateHolder,
    private val tmdbService: TmdbService
) {
    private val _state = MutableStateFlow(PosterOptionsState())
    val state: StateFlow<PosterOptionsState> = _state.asStateFlow()

    /** Live TV fork: series channels, reached through the entry point (no extra constructor dep). */
    private val liveTvRepository: com.nuvio.tv.livetv.data.LiveTvRepository? by lazy {
        runCatching {
            EntryPointAccessors.fromApplication(appContext.applicationContext, SeriesChannelEntryPoint::class.java)
                .liveTvRepository()
        }.getOrNull()
    }

    private val targetFlow = MutableStateFlow<MetaPreview?>(null)

    private var scope: CoroutineScope? = null
    private var bound = false
    private var showJob: kotlinx.coroutines.Job? = null
    private var pendingMembershipChanges: ListMembershipChanges? = null

    @OptIn(ExperimentalCoroutinesApi::class)
    fun bind(scope: CoroutineScope) {
        if (bound) return
        bound = true
        this.scope = scope

        libraryRepository.sourceMode
            .distinctUntilChanged()
            .onEach { mode ->
                _state.update { current ->
                    val resetPicker = mode == LibrarySourceMode.LOCAL
                    if (resetPicker) {
                        current.copy(
                            librarySourceMode = mode,
                            listPickerActive = false,
                            listPickerPending = false,
                            listPickerError = null,
                            listPickerTitle = null,
                            listPickerContentType = null,
                            listPickerMembership = emptyMap()
                        )
                    } else {
                        current.copy(librarySourceMode = mode)
                    }
                }
            }
            .launchIn(scope)

        libraryRepository.membershipListTabs
            .distinctUntilChanged()
            .onEach { tabs ->
                _state.update { current ->
                    current.copy(
                        libraryListTabs = tabs,
                        listPickerMembership = mergeTrackingMembershipWithTabs(
                            tabs = tabs,
                            membership = current.listPickerMembership
                        )
                    )
                }
            }
            .launchIn(scope)

        targetFlow
            .flatMapLatest { item ->
                if (item == null) {
                    flowOf(false to false)
                } else {
                    val isSeries = item.apiType.equals("series", ignoreCase = true) ||
                        item.apiType.equals("tv", ignoreCase = true) ||
                        item.apiType.equals("anime", ignoreCase = true)
                    if (isSeries) {
                        combine(
                            libraryRepository.isInLibrary(item.id, item.apiType),
                            watchedSeriesStateHolder.fullyWatchedSeriesIds
                        ) { lib, watchedIds -> lib to (item.id in watchedIds) }
                    } else {
                        combine(
                            libraryRepository.isInLibrary(item.id, item.apiType),
                            watchProgressRepository.isWatched(item.id, videoId = item.imdbId)
                        ) { lib, watched -> lib to watched }
                    }
                }
            }
            .onEach { (isInLibrary, isWatched) ->
                _state.update { current ->
                    current.copy(
                        isInLibrary = isInLibrary,
                        isWatched = isWatched
                    )
                }
            }
            .launchIn(scope)
    }

    fun show(item: MetaPreview, addonBaseUrl: String?) {
        val launchScope = this.scope ?: return
        showJob?.cancel()
        showJob = launchScope.launch {
            val canonical = canonicalize(item)
            val isSeries = canonical.apiType.equals("series", ignoreCase = true) ||
                canonical.apiType.equals("tv", ignoreCase = true) ||
                canonical.apiType.equals("anime", ignoreCase = true)
            val initialIsInLibrary = runCatching {
                libraryRepository.isInLibrary(canonical.id, canonical.apiType).first()
            }.getOrDefault(false)
            val initialIsWatched = if (isSeries) {
                canonical.id in watchedSeriesStateHolder.fullyWatchedSeriesIds.value
            } else {
                runCatching {
                    watchProgressRepository.isWatched(canonical.id, videoId = canonical.imdbId).first()
                }.getOrDefault(false)
            }

            val initialIsSeriesChannel = if (isSeries) {
                runCatching { liveTvRepository?.hasSeriesChannel(seriesChannelIds(canonical)) }
                    .getOrNull() ?: false
            } else false

            _state.update { current ->
                current.copy(
                    target = canonical,
                    originalItemId = item.id,
                    addonBaseUrl = addonBaseUrl.orEmpty(),
                    isInLibrary = initialIsInLibrary,
                    isWatched = initialIsWatched,
                    isLibraryPending = false,
                    isWatchedPending = false,
                    isSeriesChannel = initialIsSeriesChannel,
                    seriesChannelPending = false
                )
            }
            targetFlow.value = canonical
        }
    }

    private suspend fun canonicalize(item: MetaPreview): MetaPreview {
        if (item.id.startsWith("tt", ignoreCase = false)) return item
        val tmdbNumber = parseContentIds(item.id).tmdb ?: item.id.toIntOrNull() ?: return item
        val mediaType = if (item.apiType.equals("series", ignoreCase = true) ||
            item.apiType.equals("tv", ignoreCase = true) ||
            item.apiType.equals("anime", ignoreCase = true)
        ) "tv" else "movie"
        val imdb = runCatching { tmdbService.tmdbToImdb(tmdbNumber, mediaType) }.getOrNull()
        return if (!imdb.isNullOrBlank()) item.copy(id = imdb) else item
    }

    private suspend fun ensureCanonical(): MetaPreview? {
        val current = _state.value.target ?: return null
        val canonical = canonicalize(current)
        if (canonical.id != current.id && _state.value.target?.id == current.id) {
            _state.update { it.copy(target = canonical) }
            targetFlow.value = canonical
        }
        return canonical
    }

    fun dismiss() {
        showJob?.cancel()
        showJob = null
        targetFlow.value = null
        _state.update { it.copy(target = null) }
    }

    fun toggleLibrary() {
        val state = _state.value
        if (state.target == null) return
        if (state.isLibraryPending) return
        val scope = this.scope ?: return

        _state.update { it.copy(isLibraryPending = true) }
        scope.launch {
            val canonical = ensureCanonical() ?: return@launch
            runCatching {
                libraryRepository.toggleDefault(
                    canonical.toLibraryEntryInput(state.addonBaseUrl.takeIf { it.isNotBlank() })
                )
            }.onFailure { error ->
                Log.w(TAG, "Failed to toggle library for ${canonical.id}: ${error.message}")
            }
            _state.update { it.copy(isLibraryPending = false) }
        }
    }

    fun openListPicker() {
        val state = _state.value
        val item = state.target ?: return
        if (state.librarySourceMode == LibrarySourceMode.LOCAL && state.libraryListTabs.isEmpty()) {
            toggleLibrary()
            dismiss()
            return
        }
        val scope = this.scope ?: return

        _state.update { current ->
            current.copy(
                target = null,
                listPickerActive = true,
                listPickerTitle = item.name,
                listPickerContentType = item.apiType,
                listPickerPending = true,
                listPickerError = null,
                listPickerMembership = mergeTrackingMembershipWithTabs(
                    tabs = current.libraryListTabs,
                    membership = emptyMap()
                )
            )
        }
        targetFlow.value = null

        scope.launch {
            val canonical = canonicalize(item)
            val input = canonical.toLibraryEntryInput(state.addonBaseUrl.takeIf { it.isNotBlank() })
            activeListPickerInput = input
            runCatching {
                libraryRepository.getMembershipSnapshot(input)
            }.onSuccess { snapshot ->
                _state.update { current ->
                    current.copy(
                        listPickerPending = false,
                        listPickerError = null,
                        listPickerMembership = mergeTrackingMembershipWithTabs(
                            tabs = current.libraryListTabs,
                            membership = snapshot.listMembership
                        )
                    )
                }
            }.onFailure { error ->
                Log.w(TAG, "Failed to load list picker for ${canonical.id}: ${error.message}")
                _state.update { current ->
                    current.copy(
                        listPickerPending = false,
                        listPickerError = error.message ?: appContext.getString(com.nuvio.tv.R.string.poster_options_error_load_lists_failed)
                    )
                }
            }
        }
    }

    fun toggleListMembership(listKey: String) {
        _state.update { current ->
            val nextMembership = toggleTrackingMembershipSelection(
                tabs = current.libraryListTabs,
                membership = current.listPickerMembership,
                listKey = listKey,
                contentType = current.listPickerContentType
            ) ?: return@update current
            current.copy(
                listPickerMembership = nextMembership,
                listPickerError = null
            )
        }
    }

    fun saveListPicker() {
        val state = _state.value
        if (state.listPickerPending) return
        if (state.librarySourceMode == LibrarySourceMode.LOCAL && state.libraryListTabs.isEmpty()) return
        val input = activeListPickerInput ?: return
        val scope = this.scope ?: return

        _state.update { it.copy(listPickerPending = true, listPickerError = null) }
        scope.launch {
            runCatching {
                libraryRepository.applyMembershipChanges(
                    item = input,
                    changes = ListMembershipChanges(
                        desiredMembership = _state.value.listPickerMembership
                    )
                )
            }.onSuccess { result ->
                if (result.requiresRemovalConfirmation) {
                    pendingMembershipChanges = ListMembershipChanges(
                        desiredMembership = _state.value.listPickerMembership
                    )
                    _state.update {
                        it.copy(
                            listPickerPending = false,
                            removalConfirmations = result.requiredRemovalConfirmations
                        )
                    }
                } else {
                    closeListPickerAfterSave()
                }
            }.onFailure { error ->
                Log.w(TAG, "Failed to save list picker: ${error.message}")
                _state.update {
                    it.copy(
                        listPickerPending = false,
                        listPickerError = error.message ?: appContext.getString(com.nuvio.tv.R.string.poster_options_error_update_lists_failed)
                    )
                }
            }
        }
    }

    fun dismissListPicker() {
        activeListPickerInput = null
        pendingMembershipChanges = null
        _state.update {
            it.copy(
                listPickerActive = false,
                listPickerPending = false,
                listPickerError = null,
                listPickerTitle = null,
                listPickerContentType = null,
                removalConfirmations = emptyList()
            )
        }
    }

    fun confirmDestructiveRemoval() {
        val input = activeListPickerInput ?: return
        val changes = pendingMembershipChanges ?: return
        val confirmations = _state.value.removalConfirmations
        val scope = this.scope ?: return
        _state.update { it.copy(listPickerPending = true) }
        scope.launch {
            runCatching {
                libraryRepository.applyMembershipChanges(
                    item = input,
                    changes = changes,
                    confirmedRemovalProviders = confirmations.mapTo(linkedSetOf(), TrackingMembershipRemovalConfirmation::providerId)
                )
            }.onSuccess { result ->
                if (result.requiresRemovalConfirmation) {
                    _state.update {
                        it.copy(
                            listPickerPending = false,
                            removalConfirmations = result.requiredRemovalConfirmations
                        )
                    }
                } else {
                    closeListPickerAfterSave()
                }
            }.onFailure { error ->
                _state.update {
                    it.copy(
                        listPickerPending = false,
                        removalConfirmations = emptyList(),
                        listPickerError = error.message
                            ?: appContext.getString(com.nuvio.tv.R.string.poster_options_error_update_lists_failed)
                    )
                }
            }
        }
    }

    fun cancelDestructiveRemoval() {
        pendingMembershipChanges = null
        _state.update { it.copy(removalConfirmations = emptyList()) }
    }

    private fun closeListPickerAfterSave() {
        activeListPickerInput = null
        pendingMembershipChanges = null
        _state.update {
            it.copy(
                listPickerActive = false,
                listPickerPending = false,
                listPickerError = null,
                listPickerTitle = null,
                listPickerContentType = null,
                removalConfirmations = emptyList()
            )
        }
    }

    fun toggleMovieWatched() {
        val state = _state.value
        val item = state.target ?: return
        if (isSeriesLikeType(item.apiType)) return
        if (state.isWatchedPending) return
        val scope = this.scope ?: return

        val currentlyWatched = state.isWatched
        // Collect all known ID variants: original UI id (e.g. "tmdb:123"),
        // canonical id (e.g. "tt1979376"), and imdbId field if available.
        val optimisticIds = buildSet {
            add(item.id)
            state.originalItemId?.takeIf { it != item.id }?.let(::add)
            item.imdbId?.takeIf(String::isNotBlank)?.let(::add)
        }

        watchProgressRepository.applyOptimisticWatchedMovie(optimisticIds, add = !currentlyWatched)

        _state.update { it.copy(isWatchedPending = true) }
        scope.launch {
            val canonical = ensureCanonical() ?: return@launch
            runCatching {
                if (currentlyWatched) {
                    watchProgressRepository.removeFromHistory(canonical.id, videoId = canonical.imdbId)
                } else {
                    watchProgressRepository.markAsCompleted(buildCompletedMovieProgress(canonical))
                }
            }.onFailure { error ->
                Log.w(TAG, "Failed to toggle watched for ${canonical.id}: ${error.message}")
                // Revert optimistic update on failure
                watchProgressRepository.revertOptimisticWatchedMovie(optimisticIds, add = !currentlyWatched)
            }
            _state.update { it.copy(isWatchedPending = false) }
        }
    }

    fun toggleSeriesWatched() {
        val state = _state.value
        val item = state.target ?: return
        val isSeries = item.apiType.equals("series", ignoreCase = true) ||
            item.apiType.equals("tv", ignoreCase = true) ||
            item.apiType.equals("anime", ignoreCase = true)
        if (!isSeries) return
        if (state.isWatchedPending) return
        val scope = this.scope ?: return

        val currentlyWatched = state.isWatched

        // Optimistic UI update — badge changes immediately
        val currentIds = watchedSeriesStateHolder.fullyWatchedSeriesIds.value
        val optimisticIds = if (currentlyWatched) currentIds - item.id else currentIds + item.id
        watchedSeriesStateHolder.update(optimisticIds)

        _state.update { it.copy(isWatchedPending = true) }
        scope.launch {
            val canonical = ensureCanonical() ?: return@launch
            runCatching {
                if (currentlyWatched) {
                    unmarkSeriesWatched(canonical)
                } else {
                    markSeriesWatched(canonical)
                }
            }.onFailure { error ->
                Log.w(TAG, "Failed to toggle series watched for ${canonical.id}: ${error.message}")
                // Revert optimistic update on failure
                watchedSeriesStateHolder.update(currentIds)
            }
            _state.update { it.copy(isWatchedPending = false) }
        }
    }

    /**
     * Live TV fork: turn this series into a 24/7 Live TV channel (or take it back out). The menu
     * stays open while it works, so its line can show the change; success is also announced.
     */
    fun toggleSeriesChannel() {
        val state = _state.value
        val item = state.target ?: return
        if (!isSeriesLikeType(item.apiType)) return
        if (state.seriesChannelPending) return
        val scope = this.scope ?: return
        val repo = liveTvRepository ?: return
        val wasOn = state.isSeriesChannel

        _state.update { it.copy(seriesChannelPending = true) }
        scope.launch {
            val canonical = ensureCanonical()
            if (canonical == null) {
                _state.update { it.copy(seriesChannelPending = false) }
                return@launch
            }
            var nowOn = wasOn
            try {
                if (wasOn) {
                    if (repo.removeSeriesChannel(seriesChannelIds(canonical))) {
                        LiveTvNotice.show(appContext.getString(com.nuvio.tv.R.string.series_channel_removed_notice, canonical.name))
                    }
                } else {
                    val meta = fetchSeriesMeta(canonical)
                    if (meta == null) {
                        LiveTvNotice.show(appContext.getString(com.nuvio.tv.R.string.series_channel_no_episodes, canonical.name))
                    } else if (repo.addSeriesChannelFromMeta(meta)) {
                        LiveTvNotice.show(appContext.getString(com.nuvio.tv.R.string.series_channel_added_notice, canonical.name))
                    }
                }
                nowOn = repo.hasSeriesChannel(seriesChannelIds(canonical))
            } catch (failure: Exception) {
                Log.w(TAG, "Failed to toggle series channel for ${canonical.id}: ${failure.message}")
                LiveTvNotice.show(appContext.getString(com.nuvio.tv.R.string.series_channel_failed_notice, canonical.name))
            }
            _state.update { it.copy(seriesChannelPending = false, isSeriesChannel = nowOn) }
        }
    }

    /** Live TV fork: open the "add to a 24/7 channel" card for this title (series or film). */
    fun openAddToChannel() {
        val item = _state.value.target ?: return
        val scope = this.scope ?: return
        scope.launch {
            val canonical = ensureCanonical() ?: return@launch
            val meta = if (isSeriesLikeType(canonical.apiType)) {
                fetchSeriesMeta(canonical)
            } else {
                fetchAnyMeta(canonical)
            }
            if (meta == null) {
                LiveTvNotice.show(appContext.getString(com.nuvio.tv.R.string.series_channel_failed_notice, canonical.name))
            } else {
                _state.update { it.copy(showAddToChannel = true, addChannelMeta = meta) }
            }
        }
    }

    fun dismissAddToChannel() {
        _state.update { it.copy(showAddToChannel = false, addChannelMeta = null) }
    }

    /** Live TV fork: the custom channels this profile can add the picked title to. */
    suspend fun loadCustomChannels(): List<CustomChannelDef> =
        runCatching { liveTvRepository?.customChannels() }.getOrNull().orEmpty()

    /** Live TV fork: adds the picked items to a new or existing custom 24/7 channel. */
    fun addToCustomChannel(targetChannelId: String?, newName: String?, shuffle: Boolean, entries: List<SeriesEpisode>) {
        val scope = this.scope ?: return
        val repo = liveTvRepository ?: return
        val meta = _state.value.addChannelMeta
        scope.launch {
            try {
                val customEntries = entries.map { it.toCustomEntry() }
                val ok = if (targetChannelId == null) {
                    repo.createCustomChannel(newName.orEmpty(), meta?.poster, shuffle, customEntries) != null
                } else {
                    repo.addEntriesToCustomChannel(targetChannelId, customEntries)
                }
                if (ok) {
                    LiveTvNotice.show(
                        appContext.getString(
                            com.nuvio.tv.R.string.series_channel_added_notice,
                            newName?.takeIf { it.isNotBlank() } ?: meta?.name.orEmpty(),
                        )
                    )
                }
            } catch (failure: Exception) {
                Log.w(TAG, "Failed to add to a 24/7 channel: ${failure.message}")
                LiveTvNotice.show(appContext.getString(com.nuvio.tv.R.string.series_channel_failed_notice, meta?.name.orEmpty()))
            }
            _state.update { it.copy(showAddToChannel = false, addChannelMeta = null) }
            dismiss()
        }
    }

    /** Any meta for a film (no episodes required), primary add-on first, then all add-ons. */
    private suspend fun fetchAnyMeta(item: MetaPreview): Meta? {
        val type = if (item.apiType.equals("tv", ignoreCase = true) ||
            item.apiType.equals("anime", ignoreCase = true)
        ) "series" else item.apiType
        fun NetworkResult<Meta>.successData(): Meta? =
            if (this is NetworkResult.Success) data else null
        val primary = runCatching {
            withTimeoutOrNull(20_000L) {
                metaRepository.getMetaFromPrimaryAddon(type, item.id)
                    .first { it.successData() != null }
            }
        }.getOrNull()?.successData()
        if (primary != null) return primary
        return runCatching {
            withTimeoutOrNull(30_000L) {
                metaRepository.getMetaFromAllAddons(type, item.id)
                    .first { it.successData() != null }
            }
        }.getOrNull()?.successData()
    }

    private fun seriesChannelIds(item: MetaPreview): Set<String> = buildSet {
        add(SeriesChannels.canonicalId(item.id, item.imdbId))
        add(item.id)
        item.imdbId?.takeIf { it.isNotBlank() }?.let { add(it) }
    }

    private suspend fun fetchSeriesMeta(item: MetaPreview): Meta? {
        val type = if (item.apiType.equals("tv", ignoreCase = true) ||
            item.apiType.equals("anime", ignoreCase = true)
        ) "series" else item.apiType
        fun NetworkResult<Meta>.successData(): Meta? =
            if (this is NetworkResult.Success) data.takeIf { it.videos.isNotEmpty() } else null
        val primary = runCatching {
            withTimeoutOrNull(20_000L) {
                metaRepository.getMetaFromPrimaryAddon(type, item.id)
                    .first { it.successData() != null }
            }
        }.getOrNull()?.successData()
        if (primary != null) return primary
        return runCatching {
            withTimeoutOrNull(30_000L) {
                metaRepository.getMetaFromAllAddons(type, item.id)
                    .first { it.successData() != null }
            }
        }.getOrNull()?.successData()
    }

    private suspend fun markSeriesWatched(item: MetaPreview) {
        val episodes = fetchSeriesEpisodes(item).filter { it.season != null && it.episode != null && it.season != 0 }
        // Without episodes the only mark left is a show-level one, which trackers answer by marking
        // every episode watched. Fail instead so the optimistic badge is reverted.
        check(episodes.isNotEmpty()) { "No episodes found for ${item.id}" }

        val progressList = episodes.map { video ->
            WatchProgress(
                contentId = item.id,
                contentType = item.apiType,
                name = item.name,
                poster = item.poster,
                backdrop = item.backdropUrl,
                logo = item.logo,
                videoId = video.id,
                season = video.season,
                episode = video.episode,
                episodeTitle = video.title,
                position = 1L,
                duration = 1L,
                lastWatched = System.currentTimeMillis(),
                progressPercent = 100f
            )
        }
        watchProgressRepository.markAsCompletedBatch(progressList)
    }

    private suspend fun unmarkSeriesWatched(item: MetaPreview) {
        val episodes = fetchSeriesEpisodes(item).filter { it.season != null && it.episode != null && it.season != 0 }
        if (episodes.isEmpty()) {
            watchProgressRepository.removeFromHistory(item.id, videoId = item.imdbId)
            return
        }

        watchProgressRepository.removeFromHistoryBatch(
            contentId = item.id,
            videoId = item.imdbId,
            episodes = episodes.map { Triple(it.season!!, it.episode!!, it.id) }
        )
    }

    private suspend fun fetchSeriesEpisodes(item: MetaPreview): List<Video> {
        val type = if (item.apiType.equals("tv", ignoreCase = true) ||
            item.apiType.equals("anime", ignoreCase = true)
        ) "series" else item.apiType
        var episodes: List<Video> = emptyList()
        metaRepository.getMetaFromPrimaryAddon(type, item.id)
            .collect { networkResult ->
                if (networkResult is NetworkResult.Success) {
                    episodes = networkResult.data.videos
                }
            }
        return episodes
    }

    private var activeListPickerInput: LibraryEntryInput? = null

    companion object {
        private const val TAG = "PosterOptionsCtrl"
    }
}

private fun buildCompletedMovieProgress(item: MetaPreview): WatchProgress {
    return WatchProgress(
        contentId = item.id,
        contentType = item.apiType,
        name = item.name,
        poster = item.poster,
        backdrop = item.backdropUrl,
        logo = item.logo,
        videoId = item.id,
        season = null,
        episode = null,
        episodeTitle = null,
        position = 1L,
        duration = 1L,
        lastWatched = System.currentTimeMillis(),
        progressPercent = 100f
    )
}

private fun MetaPreview.toLibraryEntryInput(addonBaseUrl: String?): LibraryEntryInput {
    val year = Regex("(\\d{4})").find(releaseInfo ?: "")
        ?.groupValues
        ?.getOrNull(1)
        ?.toIntOrNull()
    val parsedIds = parseContentIds(id)
    // The library renders as portrait. If the source MetaPreview was built for landscape
    // display (e.g. TMDB collection / more-like-this), its `poster` field holds the backdrop.
    // Prefer `rawPosterUrl` (the proper portrait) when available so the saved entry isn't a
    // stretched/cropped landscape inside a portrait card.
    val isLandscapeSource = posterShape == com.nuvio.tv.domain.model.PosterShape.LANDSCAPE
    val portraitPoster = rawPosterUrl?.takeIf { it.isNotBlank() }
    val savedPoster = if (isLandscapeSource && portraitPoster != null) portraitPoster else poster
    val savedShape = if (isLandscapeSource) com.nuvio.tv.domain.model.PosterShape.POSTER else posterShape
    return LibraryEntryInput(
        itemId = id,
        itemType = apiType,
        title = name,
        year = year,
        traktId = parsedIds.trakt,
        simklId = parsedIds.simkl,
        imdbId = parsedIds.imdb,
        tmdbId = parsedIds.tmdb,
        poster = savedPoster,
        posterShape = savedShape,
        background = background,
        logo = logo,
        description = description,
        releaseInfo = releaseInfo,
        imdbRating = imdbRating,
        genres = genres,
        addonBaseUrl = addonBaseUrl
    )
}
