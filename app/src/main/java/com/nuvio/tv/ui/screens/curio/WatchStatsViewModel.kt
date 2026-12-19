package com.nuvio.tv.ui.screens.curio

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.curio.CurioCatalogFeed
import com.nuvio.tv.core.curio.CurioTitleRuntimes
import com.nuvio.tv.core.curio.CurioWatchStats
import com.nuvio.tv.core.curio.buildCurioWatchStats
import com.nuvio.tv.core.curio.curioCleanGenres
import com.nuvio.tv.core.curio.curioContentKind
import com.nuvio.tv.core.curio.curioTypeBalanceTitleKeys
import com.nuvio.tv.core.curio.parseCurioRuntimeMinutes
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.LibraryPreferences
import com.nuvio.tv.data.local.WatchProgressPreferences
import com.nuvio.tv.data.local.WatchedItemsPreferences
import com.nuvio.tv.data.local.WatchedSeriesStateHolder
import com.nuvio.tv.data.remote.supabase.AvatarRepository
import com.nuvio.tv.data.repository.MemberAccessRepository
import com.nuvio.tv.domain.model.CosmeticEntitlement
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.repository.MetaRepository
import com.nuvio.tv.domain.repository.WatchProgressRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/** Which of the three rating tiles on the Watch stats page. */
enum class RatedKind { Loved, Liked, NotForMe }

/** The span the watch time, titles, balance and Taste DNA cover. The level and XP always count everything. */
enum class WatchStatsRange(val days: Int?) { Week(7), Month(30), All(null) }

/**
 * What the Watch stats page is showing. [stats] is null until the first pass over the history is done, and covers
 * everything ever watched: it holds the level and XP. [rangeStats] covers only [range] and is null for All time.
 */
data class WatchStatsUiState(
    val loading: Boolean = true,
    val stats: CurioWatchStats? = null,
    val profile: WatchStatsProfile? = null,
    val range: WatchStatsRange = WatchStatsRange.All,
    val rangeStats: CurioWatchStats? = null,
) {
    /** The numbers to show for the chosen span. */
    val shown: CurioWatchStats? get() = rangeStats ?: stats
}

/** The active profile's name, avatar colour and picture, shown at the top of the stats page. */
data class WatchStatsProfile(
    val name: String,
    val avatarColorHex: String,
    val avatarImageUrl: String?,
)

/**
 * The Watch stats page: watch time, Taste DNA and the viewing level, all worked out from the active profile's history.
 *
 * Genres come from the catalogues Home has loaded, the same source Curio ranks from, so a title Curio cannot
 * see the genres of adds to the watch time and XP but not to the Taste DNA.
 */
@HiltViewModel
class WatchStatsViewModel @Inject constructor(
    private val watchProgressRepository: WatchProgressRepository,
    private val watchProgressPreferences: WatchProgressPreferences,
    private val watchedItemsPreferences: WatchedItemsPreferences,
    private val libraryPreferences: LibraryPreferences,
    private val watchedSeriesStateHolder: WatchedSeriesStateHolder,
    private val metaRepository: MetaRepository,
    private val catalogFeed: CurioCatalogFeed,
    private val profileManager: ProfileManager,
    private val avatarRepository: AvatarRepository,
    private val memberAccessRepository: MemberAccessRepository,
    private val picksSource: com.nuvio.tv.core.curio.contract.CurioPicksSource,
    private val curioStore: com.nuvio.tv.core.curio.CurioStore,
    @dagger.hilt.android.qualifiers.ApplicationContext private val appContext: android.content.Context,
) : ViewModel() {

    /**
     * The titles behind one of the three rating tiles, newest first. Only titles Curio already knows by name are
     * included, so the list can be shorter than the count on the tile; the card says how many more there are.
     */
    fun ratedTitles(kind: RatedKind): List<com.nuvio.tv.core.curio.contract.CurioRatedTitle> {
        val state = curioStore.state.value
        val keys = when (kind) {
            RatedKind.Loved -> state.loved
            RatedKind.Liked -> state.liked
            RatedKind.NotForMe -> state.dismissed
        }
        val ratedAt = state.ratedAt.orEmpty()
        val newestFirst = keys.withIndex()
            .sortedWith(compareByDescending<IndexedValue<String>> { ratedAt[it.value] ?: 0L }.thenByDescending { it.index })
            .map { it.value }
        return picksSource.ratedTitles(newestFirst)
    }

    /** How many titles the profile has loved, liked and marked Not for me, for the three tiles on the page. */
    val ratingCounts: StateFlow<Triple<Int, Int, Int>> = curioStore.reactions
        .map { Triple(it.loved.size, it.liked.size, it.hidden.size) }
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000), Triple(0, 0, 0))

    private val _uiState = MutableStateFlow(WatchStatsUiState())
    val uiState: StateFlow<WatchStatsUiState> = _uiState.asStateFlow()

    /** What Curio has learned about this profile's taste, for the "Your taste" section. Null until the engine has a summary. */
    val taste: StateFlow<com.nuvio.tv.core.curio.contract.CurioTasteSummary?> = picksSource.taste
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000), null)

    /** How Curio's picks have done in the last 30 days, for the "How Curio is doing" card. */
    val health: StateFlow<com.nuvio.tv.core.curio.contract.CurioHealth?> = picksSource.health
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000), null)

    // These sit above init on purpose: init starts the first load straight away, and a property declared below it
    // would still be null when that load reads it.
    private var inputs: Inputs? = null
    private var range = WatchStatsRange.All

    init {
        // Reloads for whichever profile is active, so a second person never sees the first person's numbers.
        viewModelScope.launch {
            profileManager.activeProfileId.collectLatest { profileId -> load(profileId) }
        }
    }

    /** The active profile's name, colour and picture. The picture is looked up the same way Home's sidebar does it. */
    private suspend fun resolveProfile(): WatchStatsProfile? {
        val profile = profileManager.activeProfile ?: return null
        val hasAvatarAccess = memberAccessRepository.access.value.entitlements
            .includes(CosmeticEntitlement.PROFILE_AVATARS)
        val imageUrl = profile.avatarUrl?.takeIf { it.isNotBlank() }
            ?: profile.avatarId?.let { avatarId ->
                val catalog = runCatching { avatarRepository.getAvatarCatalog(hasAvatarAccess) }
                    .getOrDefault(emptyList())
                avatarRepository.getAvatarImageUrl(avatarId, catalog)
            }
        return WatchStatsProfile(
            name = profile.name.trim(),
            avatarColorHex = profile.avatarColorHex,
            avatarImageUrl = imageUrl,
        )
    }

    /** The pools mobile's profile insights are built from, in TV terms (see [loadPools]). */
    private data class StatsPools(
        val progress: List<com.nuvio.tv.domain.model.WatchProgress>,
        val watchedItems: List<com.nuvio.tv.domain.model.WatchedItem>,
        val libraryItems: List<com.nuvio.tv.domain.model.SavedLibraryItem>,
        val fullyWatchedSeriesIds: Set<String>,
    )

    /**
     * This profile's tracked pools: the repository's merged progress (external tracking provider
     * included when the user has one linked) plus the raw local rows, and watched items from the
     * repository (provider when linked) plus local marks. Duplicates across pools are collapsed
     * per activity inside the stats builder, as mobile collapses its synced rows.
     */
    private suspend fun loadPools(profileId: Int): StatsPools {
        val mergedProgress = runCatching { watchProgressRepository.allProgress.first() }.getOrDefault(emptyList())
        val localProgress = runCatching { watchProgressPreferences.observeAllRawProgress(profileId).first() }
            .getOrDefault(emptyList())
        val repositoryWatched = runCatching { watchProgressRepository.watchedItems.first() }.getOrDefault(emptyList())
        val localWatched = runCatching { watchedItemsPreferences.observeAllItems(profileId).first() }
            .getOrDefault(emptyList())
        val libraryItems = runCatching { libraryPreferences.getAllItems(profileId) }.getOrDefault(emptyList())
        runCatching { watchedSeriesStateHolder.loadFromDisk(profileId) }
        return StatsPools(
            progress = mergedProgress + localProgress,
            watchedItems = repositoryWatched + localWatched,
            libraryItems = libraryItems,
            fullyWatchedSeriesIds = watchedSeriesStateHolder.fullyWatchedSeriesIds.value,
        )
    }

    /** What the last pass worked from, kept so a change of span does not read the history again. */
    private class Inputs(
        val pools: StatsPools,
        val genresById: Map<String, List<String>>,
        val runtimes: Map<String, CurioTitleRuntimes>,
    )

    /** Shows the numbers for another span. Level and XP stay as they are. */
    fun setRange(next: WatchStatsRange) {
        range = next
        viewModelScope.launch {
            val current = inputs
            val ranged = current?.let { rangeStatsFor(next, it) }
            _uiState.value = _uiState.value.copy(range = next, rangeStats = ranged)
        }
    }

    /** The numbers for [span], or null for all time, which is the main stats. Only what was watched in the span counts. */
    private suspend fun rangeStatsFor(span: WatchStatsRange, from: Inputs): CurioWatchStats? {
        val days = span.days ?: return null
        val cutoff = System.currentTimeMillis() - days * 86_400_000L
        return withContext(Dispatchers.Default) {
            buildCurioWatchStats(
                from.pools.progress.filter { it.lastWatched >= cutoff },
                from.genresById,
                from.pools.watchedItems.filter { it.watchedAt >= cutoff },
                from.runtimes,
                from.pools.libraryItems,
                emptySet(),
            )
        }
    }

    private suspend fun load(profileId: Int) {
        _uiState.value = WatchStatsUiState(loading = true, range = range)
        val profile = resolveProfile()
        // Stats follow mobile: they sum this profile's tracked history per episode, not the grouped
        // Continue Watching pool. Wait briefly for the remote tracked progress to land first, as
        // mobile does, so a just-signed-in TV does not show a stale local-only total.
        runCatching {
            withTimeoutOrNull(REMOTE_LOAD_WAIT_MS) {
                watchProgressRepository.observeRemoteProgressLoaded().first { it }
            }
        }
        val pools = loadPools(profileId)
        val progress = pools.progress
        val watchedItems = pools.watchedItems
        val genresById = HashMap<String, List<String>>()
        for (row in catalogFeed.rows.value) {
            for (item in row.items) {
                if (item.genres.isEmpty()) continue
                genresById.getOrPut(item.id.trim().lowercase()) { item.genres }
            }
        }
        // Runtimes for watched items come from meta already on this device; anything not cached
        // falls back to the mobile fallback durations inside the stats builder.
        val runtimesByTitleKey = HashMap<String, CurioTitleRuntimes>()
        val titleRefs = LinkedHashSet<Pair<String, String>>()
        progress.forEach { entry ->
            val kind = curioContentKind(entry.contentType) ?: return@forEach
            titleRefs += kind to entry.contentId.trim()
        }
        watchedItems.forEach { item ->
            val kind = curioContentKind(item.contentType) ?: return@forEach
            titleRefs += kind to item.contentId.trim()
        }
        for ((kind, id) in titleRefs) {
            if (id.isBlank()) continue
            val runtimes = runCatching { metaRepository.getCachedMeta(kind, id) }.getOrNull()?.curioRuntimes() ?: continue
            runtimesByTitleKey["$kind:$id"] = runtimes
        }
        val stats = withContext(Dispatchers.Default) {
            buildCurioWatchStats(
                progress, genresById, watchedItems, runtimesByTitleKey,
                pools.libraryItems, pools.fullyWatchedSeriesIds,
            )
        }
        android.util.Log.i(
            TAG,
            "profile=$profileId progress=${progress.size} watched=${watchedItems.size} " +
                "movieMs=${stats.movieWatchedMs} seriesMs=${stats.seriesWatchedMs} totalMs=${stats.totalWatchedMs} " +
                "titles=${stats.titlesWatched} episodes=${stats.episodesWatched}",
        )
        val loadedInputs = Inputs(pools, genresById, runtimesByTitleKey.toMap())
        inputs = loadedInputs
        _uiState.value = WatchStatsUiState(loading = false, stats = stats, profile = profile, range = range, rangeStats = rangeStatsFor(range, loadedInputs))
        com.nuvio.tv.core.curio.CurioLevelCache.save(appContext, profileId, stats)
        hydrateMissingRuntimes(profileId, pools, genresById, runtimesByTitleKey, profile)
    }

    /**
     * Fetches runtimes for watched titles whose meta is not cached yet, like mobile's facts
     * hydration, then rebuilds the stats with the real values instead of the fallbacks. Titles
     * are fetched a few at a time; the page already shows fallback-based numbers meanwhile.
     */
    private fun hydrateMissingRuntimes(
        profileId: Int,
        pools: StatsPools,
        genresById: Map<String, List<String>>,
        runtimesByTitleKey: MutableMap<String, CurioTitleRuntimes>,
        profile: WatchStatsProfile?,
    ) {
        // Mobile hydrates facts for its tracked titles (type-balance titles plus watched titles);
        // those drive both the runtime estimates and the Taste DNA genres.
        val missing = LinkedHashSet<Pair<String, String>>()
        fun addMissing(kind: String, id: String) {
            val cleanId = id.trim()
            if (cleanId.isBlank() || runtimesByTitleKey.containsKey("$kind:$cleanId")) return
            missing += kind to cleanId
        }
        curioTypeBalanceTitleKeys(pools.progress, pools.watchedItems, pools.fullyWatchedSeriesIds).forEach { key ->
            addMissing(key.substringBefore(':'), key.substringAfter(':'))
        }
        pools.watchedItems.forEach { item ->
            val kind = curioContentKind(item.contentType) ?: return@forEach
            addMissing(kind, item.contentId)
        }
        if (missing.isEmpty()) return
        viewModelScope.launch {
            val fetched = withContext(Dispatchers.IO) {
                val found = HashMap<String, CurioTitleRuntimes>()
                missing.chunked(4).forEach { chunk ->
                    val results = coroutineScope {
                        chunk.map { (kind, id) ->
                            async {
                                // First terminal result, not first Success: a not-found title ends
                                // in Error, and first { Success } would throw NoSuchElementException
                                // when the flow completes, crashing the page.
                                val meta = withTimeoutOrNull(FETCH_RUNTIME_TIMEOUT_MS) {
                                    metaRepository.getMetaFromAllAddons(kind, id)
                                        .first { it !is NetworkResult.Loading }
                                } as? NetworkResult.Success ?: return@async null
                                (kind to id) to meta.data.curioRuntimes()
                            }
                        }.awaitAll()
                    }
                    results.forEach { result ->
                        val (kindId, runtimes) = result ?: return@forEach
                        if (runtimes != null) found["${kindId.first}:${kindId.second}"] = runtimes
                    }
                }
                found
            }
            if (fetched.isEmpty()) return@launch
            if (profileManager.activeProfileId.value != profileId) return@launch
            runtimesByTitleKey.putAll(fetched)
            val refreshedPools = loadPools(profileId)
            val refreshed = withContext(Dispatchers.Default) {
                buildCurioWatchStats(
                    refreshedPools.progress, genresById, refreshedPools.watchedItems, runtimesByTitleKey,
                    refreshedPools.libraryItems, refreshedPools.fullyWatchedSeriesIds,
                )
            }
            android.util.Log.i(
                TAG,
                "profile=$profileId hydrated=${fetched.size} movieMs=${refreshed.movieWatchedMs} " +
                    "seriesMs=${refreshed.seriesWatchedMs} totalMs=${refreshed.totalWatchedMs}",
            )
            val refreshedInputs = Inputs(refreshedPools, genresById, runtimesByTitleKey.toMap())
            inputs = refreshedInputs
            _uiState.value = WatchStatsUiState(loading = false, stats = refreshed, profile = profile, range = range, rangeStats = rangeStatsFor(range, refreshedInputs))
            com.nuvio.tv.core.curio.CurioLevelCache.save(appContext, profileId, refreshed)
        }
    }

    private companion object {
        const val TAG = "WatchStatsVM"

        /** Longest the stats page waits for remote tracked progress before showing local numbers. */
        const val REMOTE_LOAD_WAIT_MS = 8_000L

        /** Per-title timeout when fetching a missing runtime for the stats page. */
        const val FETCH_RUNTIME_TIMEOUT_MS = 8_000L
    }
}

/** Known runtimes from one meta, or null when it carries neither a film nor episode runtime. */
private fun Meta.curioRuntimes(): CurioTitleRuntimes? {
    val episodeRuntimes = videos.mapNotNull { video ->
        val season = video.season ?: return@mapNotNull null
        val episode = video.episode ?: return@mapNotNull null
        val runtime = video.runtime?.takeIf { it > 0 } ?: return@mapNotNull null
        (season to episode) to runtime
    }.toMap()
    val movieRuntime = parseCurioRuntimeMinutes(runtime)
    val cleanedGenres = curioCleanGenres(genres)
    return if (movieRuntime != null || episodeRuntimes.isNotEmpty() || cleanedGenres.isNotEmpty()) {
        CurioTitleRuntimes(movieRuntime, episodeRuntimes, cleanedGenres, poster)
    } else {
        null
    }
}
