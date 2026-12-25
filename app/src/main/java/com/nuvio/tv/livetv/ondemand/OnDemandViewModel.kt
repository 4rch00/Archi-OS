package com.nuvio.tv.livetv.ondemand

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.R
import com.nuvio.tv.core.util.withAppLocale
import com.nuvio.tv.livetv.data.LiveTvPosterResolver
import com.nuvio.tv.livetv.data.LiveTvPreferences
import com.nuvio.tv.livetv.model.LiveTvSettings
import com.nuvio.tv.livetv.model.LiveUserState
import com.nuvio.tv.livetv.parental.ParentalControls
import com.nuvio.tv.ui.util.localizedGenreLabel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

/** The left-hand list: "All", "Recently added", then the providers' categories. */
sealed interface OnDemandSection {
    val key: String
    data object All : OnDemandSection { override val key = "__all__" }
    data object Recent : OnDemandSection { override val key = "__recent__" }
    data class Category(val category: VodCategory, val playlistName: String?) : OnDemandSection {
        override val key: String get() = category.uid
    }
    /** Browsing by genre (from the provider's genre tags). */
    data class Genre(val name: String, val count: Int) : OnDemandSection {
        override val key: String get() = "genre:$name"
    }
}

data class OnDemandUiState(
    val kind: VodKind = VodKind.MOVIE,
    val movieCount: Int = 0,
    val seriesCount: Int = 0,
    val sections: List<OnDemandSection> = listOf(OnDemandSection.All, OnDemandSection.Recent),
    val selectedKey: String = OnDemandSection.All.key,
    val items: List<VodItem> = emptyList(),
    val loading: Boolean = true,
    val endReached: Boolean = false,
    val query: String = "",
    val sort: VodSort = VodSort.DEFAULT,
    /** Left list shows genres instead of the provider's categories. */
    val byGenre: Boolean = false,
    /** Whether this kind has genre information at all (shows the Genres switch). */
    val hasGenres: Boolean = false
)

/** Where selecting a title leads. */
sealed interface OnDemandTarget {
    /** Found in one of your addon catalogs: open it on Nuvio's details page. */
    data class Details(val itemId: String, val itemType: String, val addonBaseUrl: String?, val uid: String) : OnDemandTarget
    /** Not in your catalogs: show the provider's own details. */
    data class Provider(val item: VodItem) : OnDemandTarget
}

@HiltViewModel
class OnDemandViewModel @Inject constructor(
    private val repository: OnDemandRepository,
    private val prefs: LiveTvPreferences,
    private val resolver: LiveTvPosterResolver,
    private val tmdb: com.nuvio.tv.core.tmdb.TmdbService,
    private val tmdbMetadata: com.nuvio.tv.core.tmdb.TmdbMetadataService,
    private val metaRepository: com.nuvio.tv.domain.repository.MetaRepository,
    private val trailerService: com.nuvio.tv.data.trailer.TrailerService,
    private val watchProgressRepository: com.nuvio.tv.domain.repository.WatchProgressRepository,
    private val watchedSeriesStateHolder: com.nuvio.tv.data.local.WatchedSeriesStateHolder,
    private val matchFixes: com.nuvio.tv.livetv.data.TitleMatchFixes,
    private val tidy: TidyViewSource,
    @dagger.hilt.android.qualifiers.ApplicationContext private val appContext: Context
) : ViewModel() {

    private val imdbIds = com.nuvio.tv.livetv.data.boundedCache<String, String>(2_000)

    /** The provider's TMDB id as an IMDb id (what Nuvio and its addons use), if it has one. */
    private suspend fun imdbFor(item: VodItem): String? {
        imdbIds[item.uid]?.let { return it.ifBlank { null } }
        val id = item.tmdbId?.toIntOrNull()?.let { t ->
            runCatching { tmdb.tmdbToImdb(t, if (item.kind == VodKind.SERIES) "tv" else "movie") }.getOrNull()
        }
        imdbIds[item.uid] = id.orEmpty()
        return id
    }

    private fun matchTitle(item: VodItem) = OnDemandDatabase.displayTitle(item.name)

    /**
     * Titles to try in your addons: the cleaned title, then the part after a " - " or ": " when
     * there is one ("007 - A View to a Kill" -> "A View to a Kill", "Marvel - Iron Man" ->
     * "Iron Man"), for series-style names the provider puts in front.
     */
    private fun matchTitles(item: VodItem): List<String> {
        val clean = matchTitle(item)
        val after = AFTER_SEPARATOR.find(clean)?.groupValues?.get(1)?.trim()
        // A series listed by season ("Loki S02", "Dark Season 1"): the show's own name too.
        val show = if (item.kind == VodKind.SERIES) clean.replace(SEASON_TAIL, "").trim().takeIf { it.length >= 2 && it != clean } else null
        return listOfNotNull(clean, show, after?.takeIf { it.length >= 2 }).distinct()
    }

    /**
     * The title in your addons. With "Fix poster", the name you typed; otherwise the cleaned
     * names. [imdb]: the provider's own id for it, when known, which picks out the right one
     * among same-named titles.
     */
    private suspend fun matchAny(item: VodItem, urgent: Boolean, imdb: String? = null): LiveTvPosterResolver.Hit? {
        repository.posterFix(item)?.let { (title, year) ->
            return resolver.matchFor(title, item.kind == VodKind.SERIES, year, urgent = urgent)
        }
        for (t in matchTitles(item)) {
            resolver.matchFor(t, item.kind == VodKind.SERIES, item.year, imdbId = imdb, urgent = urgent)?.let { return it }
        }
        return null
    }

    /** True when the provider's id says the match is another title (a same-named film, a remake). */
    private fun wrongTitle(hit: LiveTvPosterResolver.Hit, imdb: String?): Boolean =
        imdb != null && hit.meta.imdbId != imdb && hit.meta.id != imdb

    /** TMDB's poster for the provider's own TMDB id: exact, whatever the title is called. */
    private suspend fun tmdbPosterById(item: VodItem): String? {
        val id = item.tmdbId?.takeIf { it.isNotBlank() } ?: return null
        val type = if (item.kind == VodKind.SERIES) com.nuvio.tv.domain.model.ContentType.SERIES else com.nuvio.tv.domain.model.ContentType.MOVIE
        return runCatching { tmdbMetadata.fetchEnrichment(tmdbId = id, contentType = type)?.poster }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    /** "Fix poster": look this title up by [title] (and [year]) from now on; a blank title goes back to automatic. */
    fun fixPoster(item: VodItem, title: String, year: Int?) {
        viewModelScope.launch {
            repository.setPosterFix(item, title, year)
            posters.remove(item.uid)
            names.remove(item.uid)
            homeMatched.remove(item.uid)
            homeHits.remove(item.uid)
            homeDetailed.remove(item.uid)
            enrichOne(item, urgent = true)
            if (!homeMatched.containsKey(item.uid)) posterFor(item)
            updateHomeRows()
        }
    }

    /** The name and year set with "Fix poster" for this title, if any. */
    suspend fun posterFixFor(item: VodItem): Pair<String, Int?>? = repository.posterFix(item)

    private val names = com.nuvio.tv.livetv.data.boundedCache<String, String>(3_000)

    /** The proper name from your addons once matched ("A View to a Kill"), else the cleaned title. */
    suspend fun nameFor(item: VodItem): String =
        names[item.uid] ?: repository.cachedTitle(item)?.also { names[item.uid] = it } ?: OnDemandDatabase.displayTitle(item.name)

    /** Every version of a title (qualities, categories, providers), best quality first. */
    suspend fun versions(item: VodItem) = repository.versions(item)

    private val _ui = MutableStateFlow(OnDemandUiState(sort = lastSort))
    val ui: StateFlow<OnDemandUiState> = _ui.asStateFlow()

    val settings: StateFlow<LiveTvSettings> =
        prefs.settings.stateIn(viewModelScope, SharingStarted.Eagerly, LiveTvSettings())
    val user: StateFlow<LiveUserState> =
        prefs.userState.stateIn(viewModelScope, SharingStarted.Eagerly, LiveUserState())
    val status = repository.status
    private val playlistNames: StateFlow<Map<String, String>> = prefs.playlists
        .map { l -> l.associate { it.id to it.name } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /** The playlist of the title last highlighted on the On Demand page. */
    private val focusedPlaylist = MutableStateFlow<String?>(null)

    /** The grid layout's header: "On Demand - <playlist>", for the title you're on. */
    val homeHeader: StateFlow<String> = kotlinx.coroutines.flow.combine(focusedPlaylist, playlistNames) { id, names ->
        id?.let { names[it] }?.takeIf { it.isNotBlank() }?.let { "On Demand - $it" } ?: "On Demand"
    }.stateIn(viewModelScope, SharingStarted.Eagerly, "On Demand")

    private var loadJob: Job? = null
    /** Hidden and locked categories as of the last reload (the settings flow can lag behind). */
    @Volatile private var excludedNow: Set<String> = emptySet()
    private val posters = com.nuvio.tv.livetv.data.boundedCache<String, String>(3_000)

    init {
        repository.start()
        viewModelScope.launch { repository.version.collect { reload() } }
        // New genres from the background fill: refresh the lists, keep your place.
        viewModelScope.launch { repository.genreUpdates.drop(1).collect { refreshGenres() } }
        // Tidy View: a fresher trending list or new directors came in: redraw the page.
        // While the page is still being worked out, the redraw waits for it to finish (starting
        // over each time something came in kept big catalogs loading for minutes).
        viewModelScope.launch {
            tidy.updates.drop(1).collect {
                if (_home.value.tidy) {
                    if (homeLoadJob?.isActive == true) tidyRedrawPending = true else loadHome()
                }
            }
        }
        // Only reload when hidden or locked categories actually change (not on every saved setting).
        viewModelScope.launch {
            prefs.userState.map { it.vodHiddenCategories to it.lockedGroups }
                .distinctUntilChanged()
                .drop(1)
                .collect { reload(keepSelection = true) }
        }
        viewModelScope.launch { ParentalControls.unlocked.drop(1).collect { reload(keepSelection = true) } }
        // Unlocking On Demand's adult content redraws Tidy View (its Adult card opens).
        viewModelScope.launch {
            ParentalControls.adultUnlocked.drop(1).collect {
                reload(keepSelection = true)
                if (_home.value.tidy) loadHome()
            }
        }
    }

    fun selectKind(kind: VodKind) {
        if (kind == _ui.value.kind) return
        _ui.value = _ui.value.copy(kind = kind, selectedKey = OnDemandSection.All.key, query = "")
        reload()
    }

    fun select(section: OnDemandSection) {
        _ui.value = _ui.value.copy(selectedKey = section.key, query = "")
        loadItems(reset = true)
    }

    /**
     * Nuvio's search (the On Demand row): your provider's movies and series whose names match,
     * movies first. Hidden and locked groups are left out, as everywhere else.
     */
    suspend fun searchEverywhere(text: String, limit: Int = 40): List<VodItem> {
        val q = text.trim()
        if (q.length < 2) return emptyList()
        val user = prefs.userState.first()
        val s = prefs.settings.first()
        val all = repository.categories(VodKind.MOVIE) + repository.categories(VodKind.SERIES)
        val hidden = user.vodHiddenCategories + all.filter { c ->
            c.playlistId in user.hiddenPlaylists ||
                ParentalControls.isLocked("vod:${c.uid}", c.name, s, user.lockedGroups)
        }.map { it.uid }
        val merge = s.vodMergeDuplicates
        // Fair between logins: one from each in turn, so the login imported first can't fill
        // every place when two catalogs have similar titles.
        // Movies and series at the same time.
        val (moviesRaw, seriesRaw) = kotlinx.coroutines.coroutineScope {
            val m = async { repository.search(VodKind.MOVIE, q, hidden, merge = merge) }
            val sr = async { repository.search(VodKind.SERIES, q, hidden, merge = merge) }
            m.await() to sr.await()
        }
        val movies = interleaveByPlaylist(moviesRaw)
        val series = interleaveByPlaylist(seriesRaw)
        // Some of each, so a long list of movies doesn't hide the series.
        val half = limit / 2
        val m = movies.take(maxOf(half, limit - series.size))
        val sr = series.take(limit - m.size)
        return m + sr
    }

    fun search(text: String) {
        _ui.value = _ui.value.copy(query = text.trim())
        loadItems(reset = true)
    }

    fun loadMore() {
        val s = _ui.value
        if (s.loading || s.endReached || s.query.isNotBlank()) return
        loadItems(reset = false)
    }

    fun refreshNow() = repository.refreshNow()

    /** New genres arrived: update the genre list (and counts) without reloading the posters. */
    private fun refreshGenres() {
        viewModelScope.launch {
            val genres = repository.genres(_ui.value.kind)
            val cur = _ui.value
            if (!cur.byGenre) {
                _ui.value = cur.copy(hasGenres = genres.isNotEmpty())
                return@launch
            }
            val head = cur.sections.filter { it !is OnDemandSection.Genre }
            _ui.value = cur.copy(
                hasGenres = genres.isNotEmpty(),
                sections = head + genres.map { (g, n) -> OnDemandSection.Genre(g, n) }
            )
        }
    }

    fun toggleGenres() {
        _ui.value = _ui.value.copy(byGenre = !_ui.value.byGenre, selectedKey = OnDemandSection.All.key)
        reload()
    }

    fun setSort(sort: VodSort) {
        if (sort == _ui.value.sort) return
        lastSort = sort
        _ui.value = _ui.value.copy(sort = sort)
        loadItems(reset = true)
    }

    // ------------------------------------------------------------------ locks and hiding

    /** Categories that need the PIN right now. */
    fun isLocked(section: OnDemandSection): Boolean {
        val c = (section as? OnDemandSection.Category)?.category ?: return false
        return ParentalControls.isLocked("vod:${c.uid}", c.name, settings.value, user.value.lockedGroups)
    }

    fun unlock(section: OnDemandSection, pin: String): Boolean {
        val c = (section as? OnDemandSection.Category)?.category ?: return true
        return ParentalControls.unlock("vod:${c.uid}", pin, settings.value)
    }

    fun setLocked(section: OnDemandSection, locked: Boolean) {
        val c = (section as? OnDemandSection.Category)?.category ?: return
        viewModelScope.launch { prefs.setGroupLocked("vod:${c.uid}", locked) }
    }

    /** Every category of this kind, hidden ones included (Manage visibility). */
    suspend fun allCategories(): List<OnDemandSection.Category> {
        val names = playlistNames.value
        val multi = repository.categories(_ui.value.kind).map { it.playlistId }.distinct().size > 1
        return repository.categories(_ui.value.kind).map { OnDemandSection.Category(it, if (multi) names[it.playlistId] else null) }
    }

    fun saveVisibility(all: List<OnDemandSection.Category>, hidden: Set<String>) {
        val ids = all.map { it.key }.toSet()
        viewModelScope.launch { prefs.updateVodHiddenCategories(show = ids - hidden, hide = hidden intersect ids) }
    }

    // ------------------------------------------------------------------ opening and posters

    /** Your own addon's poster when it has the title; otherwise the provider's. */
    suspend fun posterFor(item: VodItem): String? {
        posters[item.uid]?.let { return it }
        // "Use posters from my addons" off: the provider's image, no lookups at all.
        if (!settings.value.onDemandAddonPosters) return item.icon
        // Remembered from an earlier visit (kept between app starts).
        repository.cachedPoster(item)?.let { (cached, _) ->
            if (cached.isNotBlank()) { posters[item.uid] = cached; return cached }
        }
        // The provider's TMDB id, when it sends one, says exactly which title it is: same-named
        // films, remakes and titles in another language no longer get another title's poster.
        // One lookup per title, remembered with the poster. (Not with "Fix poster": then the
        // name you typed decides.)
        val fixed = repository.posterFix(item) != null
        val imdb = if (fixed) null else kotlinx.coroutines.withTimeoutOrNull(4_000) { imdbFor(item) }
        var hit = matchAny(item, urgent = false, imdb = imdb)
        var byId: String? = null
        if (!fixed && (hit == null || wrongTitle(hit, imdb))) {
            byId = tmdbPosterById(item)
            if (byId != null) hit = null
        }
        (hit?.meta?.poster ?: byId)?.takeIf { it.isNotBlank() }?.let {
            repository.cachePoster(item, it, hit?.meta?.name)
        }
        hit?.meta?.name?.let { names[item.uid] = it }
        // The same match carries the title's genres: keep them for "By genre".
        hit?.meta?.genres?.takeIf { it.isNotEmpty() }?.let { repository.fillGenres(item, it) }
        val poster = hit?.meta?.poster ?: byId
        if (!poster.isNullOrBlank()) posters[item.uid] = poster
        return poster?.takeIf { it.isNotBlank() } ?: item.icon
    }

    suspend fun targetFor(item: VodItem): OnDemandTarget {
        // Adult titles never open Nuvio's details page (which would put them in Continue watching).
        if (repository.isAdult(item)) return OnDemandTarget.Provider(item)
        val type = if (item.kind == VodKind.SERIES) "series" else "movie"
        // The catalog search and the TMDB id lookup run at the same time, and neither may hold
        // the screen up for long: past a few seconds we open with whatever we have.
        val (hit, imdb) = kotlinx.coroutines.coroutineScope {
            val idJob = async { kotlinx.coroutines.withTimeoutOrNull(3_000) { imdbFor(item) } }
            val hitJob = async {
                kotlinx.coroutines.withTimeoutOrNull(4_000) { matchAny(item, urgent = true) }
            }
            hitJob.await() to idJob.await()
        }
        hit?.meta?.genres?.takeIf { it.isNotEmpty() }?.let { repository.fillGenres(item, it) }
        return when {
            hit != null && (imdb == null || hit.meta.imdbId == imdb || hit.meta.id == imdb) ->
                OnDemandTarget.Details(hit.meta.id, hit.meta.rawType.ifBlank { hit.type }, hit.addonBaseUrl, item.uid)
            // Known by id: Nuvio opens it with your own metadata addons.
            imdb != null -> OnDemandTarget.Details(imdb, type, null, item.uid)
            hit != null -> OnDemandTarget.Details(hit.meta.id, hit.meta.rawType.ifBlank { hit.type }, hit.addonBaseUrl, item.uid)
            else -> OnDemandTarget.Provider(item)
        }
    }

    suspend fun info(item: VodItem): VodInfo? = repository.info(item)
    suspend fun movieUrl(item: VodItem): String? = repository.movieUrl(item)

    /** The provider title behind a Home/card meta id, even when its rows aren't loaded. */
    suspend fun itemFor(metaId: String): VodItem? {
        val uid = VodHomeIds.uidOf(metaId) ?: return null
        return homeItem(metaId) ?: repository.itemByUid(uid)
    }

    /** Saved progress entries for one provider title (movies and every watched episode). */
    suspend fun watchProgressFor(item: VodItem): List<com.nuvio.tv.domain.model.WatchProgress> = runCatching {
        val contentId = VodHomeIds.metaId(item.uid)
        watchProgressRepository.allProgress.first()
            .filter { it.contentId == contentId }
            .sortedByDescending { it.lastWatched }
    }.getOrDefault(emptyList())

    // ------------------------------------------------------------------ loading

    private fun reload(keepSelection: Boolean = false) {
        viewModelScope.launch {
            val kind = _ui.value.kind
            val user = prefs.userState.first()
            val names = playlistNames.value
            val all = repository.categories(kind)
            val multi = all.map { it.playlistId }.distinct().size > 1
            val visible = all.filter { it.uid !in user.vodHiddenCategories }
                .map { OnDemandSection.Category(it, if (multi) names[it.playlistId] else null) }
            val genres = repository.genres(kind)
            val byGenre = _ui.value.byGenre && genres.isNotEmpty()
            val sections = listOf(OnDemandSection.All, OnDemandSection.Recent) +
                if (byGenre) genres.map { (g, n) -> OnDemandSection.Genre(g, n) } else visible
            val s = prefs.settings.first()
            excludedNow = user.vodHiddenCategories + all.filter { c ->
                ParentalControls.isLocked("vod:${c.uid}", c.name, s, user.lockedGroups)
            }.map { it.uid }
            val selected = _ui.value.selectedKey.takeIf { k -> keepSelection && sections.any { it.key == k } }
                ?: OnDemandSection.All.key
            _ui.value = _ui.value.copy(
                sections = sections,
                selectedKey = selected,
                byGenre = byGenre,
                hasGenres = genres.isNotEmpty(),
                movieCount = runCatching { repository.categories(VodKind.MOVIE).sumOf { it.count } }.getOrDefault(0),
                seriesCount = runCatching { repository.categories(VodKind.SERIES).sumOf { it.count } }.getOrDefault(0)
            )
            loadItems(reset = true)
        }
    }

    /** Hidden categories, plus locked ones (kept out of All, Recently added and search). */
    private fun excluded(): Set<String> = excludedNow

    // ================================================================ the Nuvio-style page

    private val _home = MutableStateFlow(VodHomeState())
    /** Rows (your provider's groups) for the On Demand page in Nuvio's home layouts. */
    val home: StateFlow<VodHomeState> = _home

    private val homeItems = java.util.concurrent.ConcurrentHashMap<String, List<VodItem>>()
    private val homeEnded = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val homeMatched = BoundedHomeMap<com.nuvio.tv.domain.model.MetaPreview>(512, 1_048_576L, ::metaPreviewWeight)
    private val homeTried = BoundedHomeSet(512)
    private val smallPosterBudget =
        com.nuvio.tv.livetv.data.isSmallLiveTvHeap(Runtime.getRuntime().maxMemory()) ||
            com.nuvio.tv.ui.screens.settings.MemoryBudget.isLowRamTier
    private val posterQueue = PosterWorkQueue(if (smallPosterBudget) 2 else ENRICH_AT_ONCE)
    private val busyPosterSlot = kotlinx.coroutines.sync.Semaphore(1)
    private var homeGroups: List<Pair<VodCategory, String>> = emptyList()
    private var homeEnrichJob: kotlinx.coroutines.Job? = null
    private val homeRowKinds = ConcurrentHashMap<String, VodKind>()
    private val homeRowRead = ConcurrentHashMap<String, Int>()
    private val homeRowEnded = ConcurrentHashMap.newKeySet<String>()
    private val homeRowLoading = ConcurrentHashMap.newKeySet<String>()
    private var homeRowsJob: Job? = null
    @Volatile private var homeRowSpecs: List<HomeScreenRowSpec> = emptyList()
    private val _homeScreenRows = MutableStateFlow<Map<String, com.nuvio.tv.domain.model.CatalogRow>>(emptyMap())
    val homeScreenRows: StateFlow<Map<String, com.nuvio.tv.domain.model.CatalogRow>> = _homeScreenRows
    val catalogVersion: StateFlow<Int> = repository.version
    private val continueAt = ConcurrentHashMap<String, com.nuvio.tv.domain.model.WatchProgress>()

    data class HomeScreenRowSpec(
        val rowId: String,
        val source: String,
        val limit: Int,
        val name: String,
        val wide: Boolean = false
    )

    val continueChanges: kotlinx.coroutines.flow.Flow<Int> = watchProgressRepository.allProgress
        .map { progress -> progress.filter { VodHomeIds.uidOf(it.contentId) != null }.map { it.contentId to it.lastWatched }.hashCode() }
        .distinctUntilChanged()

    private fun homeScreenRowKey(id: String) = "homerow:$id"

    fun loadHomeScreenRows(specs: List<HomeScreenRowSpec>) {
        homeRowsJob?.cancel()
        homeRowsJob = viewModelScope.launch {
            val user = prefs.userState.first()
            val settings = prefs.settings.first()
            val categories = repository.categories(VodKind.MOVIE) + repository.categories(VodKind.SERIES)
            val excluded = user.vodHiddenCategories + categories.filter { category ->
                category.playlistId in user.hiddenPlaylists ||
                    ParentalControls.isLocked("vod:${category.uid}", category.name, settings, user.lockedGroups)
            }.map { it.uid }
            val merge = settings.vodMergeDuplicates
            homeItems.keys.filter { it.startsWith("homerow:") && specs.none { spec -> homeScreenRowKey(spec.rowId) == it } }
                .forEach { homeItems.remove(it) }
            for (spec in specs) {
                val requested = if (spec.limit == 0) HOME_PAGE else spec.limit.coerceIn(1, 500)
                val (kind, raw) = readHomeScreenRow(spec, 0, requested, user, settings, categories, excluded, merge)
                val page = dedupe(emptyList(), hideRemovedFromHome(raw, user, spec))
                primePosters(page)
                homeItems[homeScreenRowKey(spec.rowId)] = page
                homeRowRead[spec.rowId] = raw.size
                if (spec.limit != 0 || raw.size < requested || spec.source == com.nuvio.tv.livetv.home.HomeLiveRow.VOD_CONTINUE) homeRowEnded += spec.rowId
                else homeRowEnded -= spec.rowId
                if (kind == null) homeRowKinds.remove(spec.rowId) else homeRowKinds[spec.rowId] = kind
            }
            homeRowSpecs = specs
            publishHomeScreenRows()
            val titles = specs.flatMap { homeItems[homeScreenRowKey(it.rowId)].orEmpty() }
            enrichAll(titles)
        }
    }

    private suspend fun readHomeScreenRow(
        spec: HomeScreenRowSpec,
        offset: Int,
        size: Int,
        user: LiveUserState,
        settings: LiveTvSettings,
        categories: List<VodCategory>,
        excluded: Set<String>,
        merge: Boolean
    ): Pair<VodKind?, List<VodItem>> {
        val recentKind = when (spec.source) {
            "recent:movie" -> VodKind.MOVIE
            "recent:series" -> VodKind.SERIES
            else -> null
        }
        if (spec.source == com.nuvio.tv.livetv.home.HomeLiveRow.VOD_CONTINUE) {
            if (offset > 0) return null to emptyList()
            val started = continueWatching(user, settings, if (spec.limit == 0) 200 else spec.limit)
            return (started.firstOrNull()?.kind ?: VodKind.MOVIE) to started
        }
        if (recentKind != null) {
            return recentKind to repository.items(recentKind, null, excluded, true, size, offset, VodSort.DEFAULT, merge = merge)
        }
        val uid = spec.source.removePrefix(com.nuvio.tv.livetv.home.HomeLiveRow.VOD_GROUP_PREFIX)
        val category = categories.firstOrNull { it.uid == uid }
        if (category == null || category.uid in excluded) return null to emptyList()
        val sort = VodSort.parse(user.vodSorts[category.uid]) ?: VodSort.parse(settings.vodDefaultSort) ?: (VodSort.DEFAULT to 1L)
        return category.kind to repository.items(category.kind, category, emptySet(), false, size, offset, sort.first, merge = merge, seed = sort.second)
    }

    private suspend fun continueWatching(user: LiveUserState, settings: LiveTvSettings, limit: Int): List<VodItem> {
        val progress = runCatching { watchProgressRepository.allProgress.first() }.getOrDefault(emptyList())
            .asSequence()
            .filter { VodHomeIds.uidOf(it.contentId) != null }
            .filter { it.duration <= 0L || it.position < it.duration * 0.92 }
            .filter { it.position > 0L || (it.progressPercent ?: 0f) > 0f }
            .sortedByDescending { it.lastWatched }
            .distinctBy { it.contentId }
            .toList()
        continueAt.clear()
        val result = ArrayList<VodItem>()
        for (place in progress) {
            if (result.size >= limit) break
            val uid = VodHomeIds.uidOf(place.contentId) ?: continue
            val item = repository.itemByUid(uid) ?: continue
            val categoryUid = "${item.kind.key}:${item.playlistId}:${item.categoryId}"
            if (categoryUid in user.vodHiddenCategories) continue
            val categoryName = categoriesName(item)
            if (ParentalControls.isLocked("vod:$categoryUid", categoryName, settings, user.lockedGroups)) continue
            if (repository.isAdult(item)) continue
            continueAt[item.uid] = place
            result += item
        }
        return result
    }

    private suspend fun categoriesName(item: VodItem): String = runCatching {
        repository.categories(item.kind).firstOrNull { it.uid == "${item.kind.key}:${item.playlistId}:${item.categoryId}" }?.name
    }.getOrNull().orEmpty()

    /** Titles removed from Home stay off Home's On Demand rows; Continue Watching keeps its own list. */
    private fun hideRemovedFromHome(items: List<VodItem>, user: LiveUserState, spec: HomeScreenRowSpec): List<VodItem> =
        if (spec.source == com.nuvio.tv.livetv.home.HomeLiveRow.VOD_CONTINUE || user.vodHiddenHome.isEmpty()) items
        else items.filterNot { it.uid in user.vodHiddenHome }

    /**
     * Home's remove on an On Demand card. On a Continue Watching card it removes the saved progress, so it
     * leaves Continue Watching; on any other card the title stops showing on Home (it stays in On Demand).
     */
    fun removeFromHome(metaId: String) {
        val uid = VodHomeIds.uidOf(metaId) ?: return
        viewModelScope.launch {
            if (VodHomeIds.isContinue(metaId)) {
                val contentId = continueAt[uid]?.contentId ?: VodHomeIds.metaId(uid)
                runCatching { watchProgressRepository.removeProgress(contentId) }
            } else {
                prefs.hideVodOnHome(uid)
                val continueRowKeys = homeRowSpecs
                    .filter { it.source == com.nuvio.tv.livetv.home.HomeLiveRow.VOD_CONTINUE }
                    .mapTo(HashSet()) { homeScreenRowKey(it.rowId) }
                homeItems.keys.filter { it.startsWith("homerow:") && it !in continueRowKeys }.forEach { key ->
                    homeItems[key] = homeItems[key].orEmpty().filterNot { it.uid == uid }
                }
                publishHomeScreenRows()
            }
        }
    }

    fun continueTarget(metaId: String): Pair<VodItem, com.nuvio.tv.domain.model.WatchProgress>? {
        if (!VodHomeIds.isContinue(metaId)) return null
        val item = homeItem(metaId) ?: return null
        return continueAt[item.uid]?.let { item to it }
    }

    fun loadMoreHomeScreenRow(catalogId: String) {
        val id = catalogId.removePrefix("home:")
        val spec = homeRowSpecs.firstOrNull { it.rowId == id } ?: return
        if (spec.limit != 0 || id in homeRowEnded || !homeRowLoading.add(id)) return
        viewModelScope.launch {
            try {
                val user = prefs.userState.first()
                val settings = prefs.settings.first()
                val categories = repository.categories(VodKind.MOVIE) + repository.categories(VodKind.SERIES)
                val excluded = user.vodHiddenCategories + categories.filter { category ->
                    category.playlistId in user.hiddenPlaylists || ParentalControls.isLocked("vod:${category.uid}", category.name, settings, user.lockedGroups)
                }.map { it.uid }
                val key = homeScreenRowKey(id)
                val have = homeItems[key].orEmpty()
                var offset = homeRowRead[id] ?: have.size
                val (_, raw) = readHomeScreenRow(spec, offset, HOME_PAGE, user, settings, categories, excluded, settings.vodMergeDuplicates)
                offset += raw.size
                homeRowRead[id] = offset
                if (raw.size < HOME_PAGE) homeRowEnded += id
                val more = dedupe(have, hideRemovedFromHome(raw, user, spec))
                primePosters(more)
                homeItems[key] = have + more
                publishHomeScreenRows()
                enrichAll(more)
            } finally { homeRowLoading.remove(id) }
        }
    }

    private suspend fun publishHomeScreenRows() {
        val specs = homeRowSpecs
        val builtRows = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            specs.mapNotNull { spec ->
                val items = homeItems[homeScreenRowKey(spec.rowId)].orEmpty()
                val kind = homeRowKinds[spec.rowId] ?: return@mapNotNull null
                if (items.isEmpty()) return@mapNotNull null
                spec.rowId to VodHomeIds.row(
                    uid = "home:${spec.rowId}", name = spec.name, kind = kind,
                    items = items.map { item ->
                        VodHomeIds.toMeta(item, homeMatched[item.uid], posters[item.uid], names[item.uid] ?: OnDemandDatabase.displayTitle(item.name))
                            .let { if (spec.source == com.nuvio.tv.livetv.home.HomeLiveRow.VOD_CONTINUE) it.copy(id = VodHomeIds.continueMetaId(item.uid)) else it }
                    },
                    hasMore = spec.limit == 0 && spec.rowId !in homeRowEnded,
                    page = (items.size + HOME_PAGE - 1) / HOME_PAGE
                ).let { it.copy(supportsSkip = it.hasMore) }
            }.toMap()
        }
        if (homeRowSpecs === specs) _homeScreenRows.value = builtRows
    }
    private var homeLoadJob: kotlinx.coroutines.Job? = null
    /** Catalog version the displayed home rows were built from; -1 before the first build. */
    private var homeVersion: Int = -1

    /** True when the page on screen can be kept: it exists and the catalog hasn't changed. */
    fun homeIsCurrent(): Boolean =
        _home.value.rows.isNotEmpty() && homeVersion == repository.version.value

    /** Builds the page: every group in your order, hidden and locked ones left out. */
    fun loadHome() {
        homeLoadJob?.cancel()
        homeLoadJob = viewModelScope.launch {
            val versionAtStart = repository.version.value
            val user = prefs.userState.first()
            val cats = repository.categories(VodKind.MOVIE) + repository.categories(VodKind.SERIES)
            val orderIndex = user.vodGroupOrder.withIndex().associate { (i, uid) -> uid to i }
            val ordered = cats.withIndex()
                .sortedWith(compareBy({ orderIndex[it.value.uid] ?: Int.MAX_VALUE }, { it.index }))
                .map { it.value }
            val entries = ordered.map { c ->
                VodGroupEntry(
                    uid = c.uid,
                    defaultName = c.name,
                    name = user.vodGroupNames[c.uid]?.takeIf { it.isNotBlank() } ?: c.name,
                    visible = c.uid !in user.vodHiddenCategories,
                    kind = c.kind,
                    sort = user.vodSorts[c.uid]
                )
            }
            // The playlist picked for On Demand (every playlist when none is picked); Tidy View only.
            val picked = pickedPlaylistOf(user, cats)
            val visible = ordered.filter { c ->
                c.uid !in user.vodHiddenCategories &&
                    !ParentalControls.isLocked("vod:${c.uid}", c.name, settings.value, user.lockedGroups)
            }
            val tidyOn = user.vodTidy
            var collections: List<com.nuvio.tv.domain.model.Collection> = emptyList()
            if (tidyOn) {
                // Tidy View: Trending rows and the Genres / Directors folders instead of the groups.
                val tidyVisible = ordered.filter { c ->
                    !user.hidesVodCategory(c.uid) && (picked == null || c.playlistId == picked) &&
                        !ParentalControls.isLocked("vod:${c.uid}", c.name, settings.value, user.lockedGroups)
                }
                val visibleUids = tidyVisible.mapTo(HashSet()) { it.uid }
                // Adult groups (by name, as parental controls see them) only go in the Adult
                // folder, and only while they're shown (not locked); never in genres, Trending or Directors.
                fun adultGroup(c: VodCategory) = ParentalControls.isAdult(c.name) ||
                    user.vodGroupNames[c.uid]?.let { ParentalControls.isAdult(it) } == true
                tidyAdult = tidyVisible.filter { adultGroup(it) }.map { it.uid }.toSet()
                // Adult titles in ordinary groups: in the Adult folder only while adult content isn't locked.
                tidyAdultLocked = ParentalControls.adultLocked(settings.value)
                tidyAdultTitles = !tidyAdultLocked
                // Locked adult groups (not ones this profile hid): the Adult card still shows, with a lock.
                tidyAdultHidden = cats.any { c ->
                    adultGroup(c) && c.uid !in visibleUids && !user.hidesVodCategory(c.uid) &&
                        (picked == null || c.playlistId == picked)
                }
                // Titles in adult groups are marked adult, except regular movies and shows (TMDB
                // knows them): those go in their genres like any other title.
                // If they couldn't be checked, adult groups are left out of everything as before.
                val marked = repository.tagAdultTitles(cats.filter { adultGroup(it) }.mapTo(HashSet()) { it.uid })
                if (marked > 0) adultRev++
                tidyExclude = cats.asSequence().filter { (it.uid !in visibleUids || (marked < 0 && it.uid in tidyAdult)) && (picked == null || it.playlistId == picked) }.map { it.uid }.toSet()
                tidyPlaylist = picked
                tidyHidden = user.vodTidyHidden
                tidyStamp = "${repository.version.value}|${settings.value.vodHideNonEnglish}|${settings.value.vodMergeDuplicates}|$adultRev"
                val built = buildTidy(tidyVisible)
                homeGroups = built.groups.map { it to it.name }
                collections = built.collections
            } else {
                homeGroups = visible.map { it to (user.vodGroupNames[it.uid]?.takeIf { n -> n.isNotBlank() } ?: it.name) }
            }
            // Before anything is highlighted, the header names the first group's playlist.
            if (focusedPlaylist.value == null) focusedPlaylist.value = homeGroups.firstOrNull()?.first?.playlistId
            homeItems.clear(); homeEnded.clear(); homeRead.clear()
            homeSorts = user.vodSorts
            // The first page of every group (each a quick read from the device's catalog).
            for ((c, _) in homeGroups) {
                val (sort, seed) = sortOf(c.uid)
                val raw = readHomePage(c, HOME_PAGE, 0, sort, seed)
                val page = dedupe(emptyList(), raw)
                primePosters(page)
                homeItems[c.uid] = page
                homeRead[c.uid] = raw.size
                if (raw.size < HOME_PAGE) homeEnded += c.uid
            }
            _home.value = VodHomeState(
                rows = buildHomeRows(), groups = entries, loading = false,
                tidy = tidyOn, collections = collections, emptyFolders = emptyFolders()
            )
            homeVersion = versionAtStart
            enrichHome()
            // Something new came in while this page was worked out: redraw it once now.
            if (tidyRedrawPending && tidyOn) {
                tidyRedrawPending = false
                viewModelScope.launch { if (_home.value.tidy) loadHome() }
            }
        }
    }

    /** The saved playlist pick, while that playlist still has On Demand and this profile shows it. */
    private fun pickedPlaylistOf(user: LiveUserState, cats: List<VodCategory>): String? =
        user.vodPlaylist?.takeIf { id -> id !in user.hiddenPlaylists && cats.any { it.playlistId == id } }

    // ---- Tidy View

    /** Tidy View's reads: what's left out (hidden, locked, other playlists), the one playlist, the catalog version. */
    @Volatile private var tidyExclude: Set<String> = emptySet()
    @Volatile private var tidyPlaylist: String? = null
    /** Adult groups that are showing (not locked): Tidy View's Adult folder. */
    @Volatile private var tidyAdult: Set<String> = emptySet()
    @Volatile private var tidyAdultTitles = false
    @Volatile private var tidyAdultLocked = false
    @Volatile private var tidyAdultHidden = false

    /** Tidy View's Adult card is locked: opening it asks for the parental PIN. */
    fun isTidyFolderLocked(folderId: String): Boolean = folderId == TidyIds.ADULT_FOLDER && tidyAdultLocked

    /** The parental PIN for On Demand's adult content (stays open until the app closes); the page redraws. */
    fun unlockAdult(pin: String): Boolean = ParentalControls.unlockAdult(pin, settings.value)
    private fun adultFilter() = TidyFilter(adult = true, adultGroups = tidyAdult, adultTitles = tidyAdultTitles)
    @Volatile private var tidyStamp: String = ""
    /** Goes up when titles' adult marks change, so Tidy View's rows are worked out again. */
    @Volatile private var adultRev = 0
    /** Tidy View parts switched off ("part:<id>") and hidden genres / directors (folder ids), for this profile. */
    @Volatile private var tidyHidden: Set<String> = emptySet()
    /** Every genre's and director's name by folder id (also hidden ones), for the hidden list in the settings. */
    @Volatile private var tidyAllNames: Map<String, Pair<String, Boolean>> = emptyMap()
    /** Tidy View's lists changed while the page was being worked out (redrawn when it's done). */
    @Volatile private var tidyRedrawPending = false

    /** Like runCatching, but a stopped page stays stopped (its reads aren't taken as "nothing found"). */
    private inline fun <T> tidyTry(block: () -> T): T? = try {
        block()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        android.util.Log.w("OnDemand", "Tidy View read failed", e)
        null
    }

    /** Text in the app's language. */
    private fun str(@androidx.annotation.StringRes id: Int, vararg args: Any): String =
        appContext.withAppLocale().getString(id, *args)

    private class TidyBuild(
        val groups: List<VodCategory>,
        val collections: List<com.nuvio.tv.domain.model.Collection>,
        /** Per group, what its titles depend on besides the catalog (the trending list, a director's films). */
        val extra: Map<String, String>
    )

    /**
     * Tidy View's rows and folders: Trending Movies, Trending Series, then the Genres collection
     * (one folder per genre, movies and series) and the Directors collection. Everything here
     * comes from lists kept on the device, so the page doesn't wait for TMDB.
     */
    private suspend fun buildTidy(visible: List<VodCategory>): TidyBuild {
        val kinds = VodKind.entries.filter { k -> visible.any { it.kind == k } }
        val folderNames = LinkedHashMap<String, String>()
        val folderCounts = HashMap<String, Int>()
        val groups = ArrayList<VodCategory>()
        val extra = HashMap<String, String>()
        val trendRows = HashMap<VodKind, TidyViewSource.TrendRow>()
        // Genres: one short, fixed list (TidyGenres), each title's genres worked out in the
        // background. The very first time, the page waits a little for that (alongside Trending)
        // and otherwise shows a "Sorting" card until it's done, never a half-sorted list.
        val genresReady = kotlinx.coroutines.coroutineScope {
            val ready = async { tidyTry { tidy.genresReady(TIDY_FIRST_SORT_WAIT_MS) } ?: true }
            tidyTry { tidy.warmLists() }
            // Trending, Popular and Top Rated: a Movies row and a Series row each.
            for (which in TidyList.entries) for (k in kinds) {
                if (TidyParts.of(which) in tidyHidden) continue
                val row = tidyTry { tidy.listRow(which, k, tidyExclude, tidyPlaylist, tidyStamp) } ?: continue
                if (row.items.isEmpty()) continue
                if (which == TidyList.TRENDING) trendRows[k] = row
                val series = k == VodKind.SERIES
                val c = TidyIds.list(which, k, str(when (which) {
                    TidyList.TRENDING -> if (series) R.string.iptv_od_trending_series else R.string.iptv_od_trending_movies
                    TidyList.POPULAR -> if (series) R.string.iptv_od_popular_series else R.string.iptv_od_popular_movies
                    TidyList.TOP_RATED -> if (series) R.string.iptv_od_top_rated_series else R.string.iptv_od_top_rated_movies
                }))
                groups += c
                extra[c.uid] = "${row.items.size}:${row.items.firstOrNull()?.uid}:${row.items.lastOrNull()?.uid}"
            }
            ready.await()
        }
        val genresOn = TidyParts.GENRES !in tidyHidden
        // Only genres this playlist really has titles in are shown.
        val counts = kinds.associateWith { k ->
            (if (genresReady && genresOn) tidyTry { tidy.genreCounts(k, tidyExclude, tidyPlaylist) } else null)
                ?.takeIf { it.size == TidyGenres.ALL.size + 1 } ?: IntArray(TidyGenres.ALL.size + 1)
        }
        val lang = com.nuvio.tv.LocaleCache.localeTag.takeIf { it != com.nuvio.tv.LocaleCache.UNSET && it.isNotBlank() }
            ?: java.util.Locale.getDefault().toLanguageTag()
        val local = tidyTry { tidy.genreNames(lang) } ?: emptyMap()
        fun shown(g: TidyGenres.Genre) = local[g.en.lowercase()]
            // TMDB has no name in this language: upstream Nuvio's own genre names, already
            // translated, instead of the English fallback.
            ?: localizedGenreLabel(appContext.withAppLocale(), g.en)
        val stamp = tidy.genreStamp.toString()
        val shownGenres = TidyGenres.ALL
            .map { g -> g to kinds.sumOf { counts[it]!![g.bit] } }
            .filter { it.second > 0 }
            .map { it.first }
            // Ones you hid (hold OK on the card) stay out.
            .filter { TidyIds.genreFolder(it) !in tidyHidden }
            // A to Z by the name shown (in the app's language); Other stays last.
            .sortedWith(compareBy(java.text.Collator.getInstance().apply { strength = java.text.Collator.PRIMARY }) { shown(it) })
        // Each card its own picture: the backdrop of a trending title in that genre (yours first,
        // else any of this week's trending ones), never one another card already has. Genres
        // with the fewest pictures to pick from choose first.
        val trendTitles = trendRows.values.flatMap { row ->
            row.items.mapIndexedNotNull { i, item -> row.backdrops.getOrNull(i)?.let { Triple(i, item.tidyGenres ?: 0, it) } }
        }.sortedBy { it.first }
        val tmdbTrends = kinds.flatMap { k -> (tidyTry { tidy.trending(k) } ?: emptyList()).withIndex().map { it } }
            .sortedBy { it.index }.mapNotNull { (_, t) -> t.backdrop?.let { t.genres to it } }
        fun pictures(mask: Int): List<String> =
            (trendTitles.filter { it.second and mask != 0 }.map { it.third } + tmdbTrends.filter { it.first and mask != 0 }.map { it.second }).distinct()
        val used = HashSet<String>()
        val covers = HashMap<String, String?>()
        val choices = shownGenres.associateWith { pictures(it.mask) }
        shownGenres.sortedBy { choices[it]!!.size }.forEach { g ->
            val pick = choices[g]!!.firstOrNull { it !in used } ?: choices[g]!!.firstOrNull()
            pick?.let { used += it }
            covers[g.key] = pick
        }
        val genreFolders = ArrayList<com.nuvio.tv.domain.model.CollectionFolder>()
        if (!genresReady && genresOn && kinds.isNotEmpty()) {
            genreFolders += com.nuvio.tv.domain.model.CollectionFolder(
                id = TidyIds.SORTING_FOLDER, title = str(R.string.iptv_od_sorting_genres),
                tileShape = com.nuvio.tv.domain.model.PosterShape.LANDSCAPE, textCardTint = TidyGenres.tint(null),
                heroDescription = str(R.string.iptv_od_sorting_genres_info)
            )
        }
        shownGenres.forEach { g ->
            val name = shown(g)
            kinds.forEach { k ->
                if (counts[k]!![g.bit] > 0) {
                    val c = TidyIds.genre(k, g.key, str(if (k == VodKind.SERIES) R.string.iptv_od_trending_genre_series else R.string.iptv_od_trending_genre_movies, name))
                    groups += c
                    extra[c.uid] = stamp
                }
            }
            folderNames[TidyIds.genreFolder(g)] = name
            folderCounts[TidyIds.genreFolder(g)] = kinds.sumOf { counts[it]!![g.bit] }
            genreFolders += com.nuvio.tv.domain.model.CollectionFolder(
                id = TidyIds.genreFolder(g), title = name, heroBackdropUrl = covers[g.key],
                tileShape = com.nuvio.tv.domain.model.PosterShape.LANDSCAPE, textCardTint = TidyGenres.tint(g.key)
            )
        }
        // Other: titles in none of those genres.
        val otherName = str(R.string.iptv_od_other)
        val otherKinds = if (TidyIds.OTHER_FOLDER in tidyHidden) emptyList() else kinds.filter { k -> counts[k]!![TidyGenres.ALL.size] > 0 }
        if (otherKinds.isNotEmpty()) {
            otherKinds.forEach { k ->
                val c = TidyIds.other(k, str(if (k == VodKind.SERIES) R.string.iptv_od_series else R.string.iptv_od_movies))
                groups += c
                extra[c.uid] = stamp
            }
            val cover = pictures(-1).firstOrNull { it !in used }
            folderNames[TidyIds.OTHER_FOLDER] = otherName
            folderCounts[TidyIds.OTHER_FOLDER] = otherKinds.sumOf { counts[it]!![TidyGenres.ALL.size] }
            genreFolders += com.nuvio.tv.domain.model.CollectionFolder(
                id = TidyIds.OTHER_FOLDER, title = otherName, heroBackdropUrl = cover,
                tileShape = com.nuvio.tv.domain.model.PosterShape.LANDSCAPE, textCardTint = TidyGenres.tint(null)
            )
        }
        // Adult: last, only while parental controls let its groups show.
        val adultOn = genresOn && TidyIds.ADULT_FOLDER !in tidyHidden
        val adultKinds = if (!adultOn) emptyList() else kinds.filter { k ->
            (tidyAdultTitles || tidyAdult.any { it.startsWith(k.key + ":") }) && (tidyTry {
                repository.items(k, null, tidyExclude - tidyAdult, false, 1, 0, playlist = tidyPlaylist, tidy = adultFilter())
            } ?: emptyList()).isNotEmpty()
        }
        // Locked: the card alone (no rows, no picture), when there's adult content behind the lock.
        val adultBehindLock = adultOn && tidyAdultLocked && (tidyAdultHidden || kinds.any { k ->
            (tidyTry { repository.items(k, null, tidyExclude - tidyAdult, false, 1, 0, playlist = tidyPlaylist,
                tidy = TidyFilter(adult = true, adultTitles = true)) } ?: emptyList()).isNotEmpty()
        })
        if (adultBehindLock) {
            val adultName = str(R.string.iptv_od_adult)
            folderNames[TidyIds.ADULT_FOLDER] = adultName
            genreFolders += com.nuvio.tv.domain.model.CollectionFolder(
                id = TidyIds.ADULT_FOLDER, title = adultName,
                tileShape = com.nuvio.tv.domain.model.PosterShape.LANDSCAPE, textCardTint = TidyGenres.tint(null), textCardLocked = true
            )
        } else if (adultKinds.isNotEmpty()) {
            val adultName = str(R.string.iptv_od_adult)
            adultKinds.forEach { k ->
                val c = TidyIds.adult(k, str(if (k == VodKind.SERIES) R.string.iptv_od_series else R.string.iptv_od_movies))
                groups += c
                extra[c.uid] = "${tidyAdult.sorted().hashCode()}|$tidyAdultTitles"
            }
            folderNames[TidyIds.ADULT_FOLDER] = adultName
            genreFolders += com.nuvio.tv.domain.model.CollectionFolder(
                id = TidyIds.ADULT_FOLDER, title = adultName,
                tileShape = com.nuvio.tv.domain.model.PosterShape.LANDSCAPE, textCardTint = TidyGenres.tint(null)
            )
        }
        // Directors: movies only (worked out in the background, a few hundred TMDB requests).
        val directorsOn = TidyParts.DIRECTORS !in tidyHidden
        val directors = (if (VodKind.MOVIE in kinds && directorsOn) tidyTry { tidy.directorsIn(tidyExclude, tidyPlaylist) } ?: emptyList() else emptyList())
            .filter { "dir${it.id}" !in tidyHidden }
        // Names for the settings' hidden list (genres in the app's language, directors by name).
        tidyAllNames = buildMap {
            TidyGenres.ALL.forEach { put(TidyIds.genreFolder(it), shown(it) to false) }
            put(TidyIds.OTHER_FOLDER, str(R.string.iptv_od_other) to false)
            put(TidyIds.ADULT_FOLDER, str(R.string.iptv_od_adult) to false)
            if (tidyHidden.any { it.startsWith("dir") }) (tidyTry { tidy.directors() } ?: emptyList()).forEach { put("dir${it.id}", it.name to true) }
        }
        val directorWord = str(R.string.cast_role_director)
        // The very first look for directors (a few hundred TMDB lookups): a card says so meanwhile.
        val findingDirectors = directors.isEmpty() && directorsOn && VodKind.MOVIE in kinds && tidy.directorsPending()
        val directorFolders = if (findingDirectors) listOf(com.nuvio.tv.domain.model.CollectionFolder(
            id = TidyIds.FINDING_FOLDER, title = str(R.string.iptv_od_finding_directors),
            tileShape = com.nuvio.tv.domain.model.PosterShape.LANDSCAPE, textCardTint = TidyGenres.tint(null),
            heroDescription = str(R.string.iptv_od_finding_directors_info)
        )) else directors.map { d ->
            val c = TidyIds.director(d)
            groups += c
            extra[c.uid] = d.films.size.toString()
            folderNames["dir${d.id}"] = d.name
            folderCounts["dir${d.id}"] = d.films.size
            // The headshot is the card; the page's top shows a wide picture from one of their films
            // (a tall headshot there only showed the top of their head).
            com.nuvio.tv.domain.model.CollectionFolder(
                id = "dir${d.id}", title = d.name, coverImageUrl = d.photo, heroBackdropUrl = d.backdrop,
                tileShape = com.nuvio.tv.domain.model.PosterShape.POSTER,
                // While highlighted, the top shows who they are: born (and died), where, and their story.
                heroDescription = d.bio, heroTypeText = directorWord, heroPlaceText = d.place,
                heroYearText = d.born?.take(4)?.let { b -> d.died?.take(4)?.let { "$b–$it" } ?: b }
            )
        }
        val collections = buildList {
            if (genreFolders.isNotEmpty()) add(com.nuvio.tv.domain.model.Collection(id = TidyIds.GENRES, title = str(R.string.iptv_od_genres), folders = genreFolders))
            if (directorFolders.isNotEmpty()) add(com.nuvio.tv.domain.model.Collection(id = TidyIds.DIRECTORS, title = str(R.string.iptv_od_directors), folders = directorFolders))
        }
        tidyFolderNames = folderNames
        tidyFolderCounts = folderCounts
        return TidyBuild(groups, collections, extra)
    }

    /** One line of Tidy View's part of the On Demand settings: a part with its switch. */
    data class TidyPart(val id: String, val label: String, val on: Boolean)
    /** Something hidden in Tidy View: a genre or a director (its folder id), with its name. */
    data class TidyHiddenEntry(val id: String, val name: String, val director: Boolean)
    data class TidySettings(val parts: List<TidyPart>, val hidden: List<TidyHiddenEntry>)

    /** Tidy View's parts (on or off) and what's hidden, for the top of the On Demand settings. */
    fun tidySettings(): TidySettings {
        val hidden = tidyHidden
        val parts = listOf(
            TidyParts.of(TidyList.TRENDING) to R.string.iptv_od_part_trending,
            TidyParts.of(TidyList.POPULAR) to R.string.iptv_od_part_popular,
            TidyParts.of(TidyList.TOP_RATED) to R.string.iptv_od_part_top_rated,
            TidyParts.GENRES to R.string.iptv_od_genres,
            TidyParts.DIRECTORS to R.string.iptv_od_directors
        ).map { (id, res) -> TidyPart(id, str(res), id !in hidden) }
        val names = tidyAllNames
        val folders = hidden.filterNot { it.startsWith(TidyParts.PREFIX) }.map { id ->
            val known = names[id]
            TidyHiddenEntry(id, known?.first ?: id.removePrefix("dir"), known?.second ?: id.startsWith("dir"))
        }.sortedWith(compareBy({ it.director }, { it.name.lowercase() }))
        return TidySettings(parts, folders)
    }

    /** A Genres or Directors card you can hide (not the first-time "Sorting" / "Finding" cards). */
    fun canHideTidyFolder(folderId: String): Boolean =
        folderId != TidyIds.SORTING_FOLDER && folderId != TidyIds.FINDING_FOLDER

    /** Hold OK on a genre or director → Hide: kept out of Tidy View for this profile (the settings can bring it back). */
    fun hideTidyFolder(folderId: String) {
        if (!canHideTidyFolder(folderId)) return
        saveTidyHidden(tidyHidden + folderId)
    }

    /** The settings' Tidy View part: parts switched off and genres / directors hidden. */
    fun saveTidyHidden(hidden: Set<String>) {
        if (hidden == tidyHidden) return
        tidyHidden = hidden
        viewModelScope.launch {
            prefs.setVodTidyHidden(hidden)
            loadHome()
        }
    }

    /** Tidy View's folders' names, by folder id (the folder page's title). */
    @Volatile private var tidyFolderNames: Map<String, String> = emptyMap()
    /** How many titles each Tidy View folder holds (genres, Other, directors), for the Modern Interface's tiles. */
    @Volatile private var tidyFolderCounts: Map<String, Int> = emptyMap()

    /** One page of a row: the provider's group, or a Tidy View row or folder. */
    private suspend fun readHomePage(c: VodCategory, limit: Int, offset: Int, sort: VodSort, seed: Long): List<VodItem> {
        val merge = settings.value.vodMergeDuplicates
        if (!TidyIds.isTidy(c)) return repository.items(c.kind, c, emptySet(), false, limit, offset, sort, merge = merge, seed = seed)
        // Genre rows: what's trending first, then the rest (or only the sort picked in See all).
        val trendFirst = homeSorts[c.uid] == null
        TidyIds.genreOf(c)?.let { key ->
            val g = TidyGenres.byKey(key) ?: return emptyList()
            return repository.items(c.kind, null, tidyExclude, false, limit, offset, sort, merge = merge, seed = seed, playlist = tidyPlaylist,
                tidy = TidyFilter(genreMask = g.mask, trendFirst = trendFirst))
        }
        if (TidyIds.isOther(c)) return repository.items(c.kind, null, tidyExclude, false, limit, offset, sort, merge = merge, seed = seed,
            playlist = tidyPlaylist, tidy = TidyFilter(other = true, trendFirst = trendFirst))
        if (TidyIds.isAdult(c)) return repository.items(c.kind, null, tidyExclude - tidyAdult, false, limit, offset, sort, merge = merge, seed = seed,
            playlist = tidyPlaylist, tidy = adultFilter())
        val all = TidyIds.directorOf(c)?.let { id -> tidy.directorItems(id, tidyExclude, tidyPlaylist) }
            ?: tidy.listRow(TidyIds.listOfRow(c) ?: TidyList.TRENDING, c.kind, tidyExclude, tidyPlaylist, tidyStamp).items
        return all.drop(offset).take(limit)
    }

    /** A Tidy View folder's rows (a genre's movies, then its series), by uid. */
    fun tidyFolderRows(folderId: String): List<String> =
        homeGroups.map { it.first }.filter { TidyIds.folderIdOf(it) == folderId }.sortedBy { it.kind.ordinal }.map { it.uid }

    /** A Tidy View folder's name ("Comedy", a director's name). */
    fun tidyFolderName(folderId: String): String? = tidyFolderNames[folderId]
    fun tidyFolderCount(folderId: String): Int? = tidyFolderCounts[folderId]

    /** A Tidy View row's or folder's name (shown while its titles are read). */
    fun tidyFolderTitle(uid: String): String? = homeGroups.firstOrNull { it.first.uid == uid && TidyIds.isTidy(it.first) }?.second

    /** The sort saved for a row that isn't one of the provider's groups (a Tidy View folder). */
    fun savedSort(uid: String): String? = homeSorts[uid]

    /** Folders that were read and have nothing in them (their See all says so instead of loading). */
    private fun emptyFolders(): Set<String> = homeGroups.asSequence().map { it.first }
        .filter { TidyIds.isFolder(it) && homeItems[it.uid].isNullOrEmpty() }
        .map { it.uid }.toSet()

    /** Tidy View on or off (saved for this profile); the page is rebuilt. */
    fun setTidy(on: Boolean) {
        if (on == _home.value.tidy) return
        _home.value = _home.value.copy(tidy = on, rows = emptyList(), collections = emptyList(), loading = true)
        viewModelScope.launch {
            prefs.setVodTidy(on)
            loadHome()
        }
    }

    /** More titles for one group, as you scroll along it. */
    fun loadMoreHome(uid: String) {
        if (uid in homeEnded) return
        val (c, _) = homeGroups.firstOrNull { it.first.uid == uid } ?: return
        // One page at a time per group (scrolling asks again and again near the end).
        if (!homeLoadingMore.add(uid)) return
        viewModelScope.launch {
          try {
            val have = homeItems[uid].orEmpty()
            val (sort, seed) = sortOf(uid)
            // Read on from where the catalog left off (not from how many are shown: titles
            // dropped as duplicates would otherwise be read again, page after page).
            var offset = homeRead[uid] ?: have.size
            // A page where every title was already shown (copies of earlier ones) added nothing,
            // and the row never asked for more again: it stopped there (30 titles out of
            // hundreds). Keep reading until there's something new, or the group has ended.
            var more: List<VodItem>
            var pages = 0
            while (true) {
                val raw = readHomePage(c, HOME_PAGE, offset, sort, seed)
                offset += raw.size
                if (raw.size < HOME_PAGE) homeEnded += uid
                more = dedupe(have, raw)
                if (more.isNotEmpty() || uid in homeEnded || ++pages >= 40) break
            }
            homeRead[uid] = offset
            primePosters(more)
            homeItems[uid] = have + more
            updateHomeRows()
            enrichHome()
          } finally { homeLoadingMore.remove(uid) }
        }
    }

    private val homeLoadingMore = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    /** How many catalog rows each group has read so far (its next page starts there). */
    private val homeRead = java.util.concurrent.ConcurrentHashMap<String, Int>()

    // ------------------------------------------------------------------ sorting

    /** The sort picked for each group (saved), as last loaded. */
    @Volatile private var homeSorts: Map<String, String> = emptyMap()

    /**
     * "Merge Duplicates": [more] without titles already in [have] (or earlier in [more]). The
     * catalog merges by TMDB id, or by name and year when there's none, so a copy with a TMDB id
     * and one without stayed apart; sorting A–Z put them side by side. Same name and year, or
     * same TMDB id, counts as the same title here. Play still offers every copy.
     */
    private fun dedupe(have: List<VodItem>, more: List<VodItem>): List<VodItem> {
        if (!settings.value.vodMergeDuplicates) return more
        val tmdbSeen = HashSet<String>()
        // Name -> the years seen with it (0 = no year). A copy without a year matches any year,
        // so "Movie" and "Movie (2019)" are one title.
        val namesSeen = HashMap<String, MutableSet<Int>>()
        fun isDup(i: VodItem): Boolean {
            val t = i.tmdbId?.takeIf { it.isNotBlank() }
            if (t != null && t in tmdbSeen) return true
            val n = OnDemandDatabase.normalize(i.name)
            if (n.isEmpty()) return false
            val years = namesSeen[n] ?: return false
            val y = i.year ?: 0
            return y == 0 || 0 in years || y in years
        }
        fun note(i: VodItem) {
            i.tmdbId?.takeIf { it.isNotBlank() }?.let { tmdbSeen += it }
            val n = OnDemandDatabase.normalize(i.name)
            if (n.isNotEmpty()) namesSeen.getOrPut(n) { HashSet() } += (i.year ?: 0)
        }
        have.forEach { note(it) }
        return more.filter { i -> if (isDup(i)) false else { note(i); true } }
    }

    /** A group's sort: the one picked for it, else Default Sort Order from Settings. */
    private fun sortOf(uid: String): Pair<VodSort, Long> =
        VodSort.parse(homeSorts[uid]) ?: VodSort.parse(settings.value.vodDefaultSort) ?: (VodSort.DEFAULT to 1L)

    /** What a group is sorted by right now (for the Sort button). */
    fun currentSort(uid: String): VodSort = sortOf(uid).first

    /** The default sort's name, for "Default (…)" in the sort list. */
    fun defaultSortLabel(): String = (VodSort.parse(settings.value.vodDefaultSort)?.first ?: VodSort.DEFAULT).label

    /**
     * Sort picked for one group (null = back to the default). Saved for this profile, and the
     * group's row (and its See all) loads again from the top in the new order.
     */
    fun setGroupSort(uid: String, sort: VodSort?) {
        val saved = sort?.let { VodSort.encode(it) }
        homeSorts = if (saved == null) homeSorts - uid else homeSorts + (uid to saved)
        _home.value = _home.value.copy(groups = _home.value.groups.map { if (it.uid == uid) it.copy(sort = saved) else it })
        viewModelScope.launch {
            prefs.setVodSort(uid, saved)
            val (c, _) = homeGroups.firstOrNull { it.first.uid == uid } ?: return@launch
            val (s, seed) = sortOf(uid)
            val raw = readHomePage(c, HOME_PAGE, 0, s, seed)
            val page = dedupe(emptyList(), raw)
            primePosters(page)
            homeItems[uid] = page
            homeRead[uid] = raw.size
            if (raw.size < HOME_PAGE) homeEnded += uid else homeEnded -= uid
            updateHomeRows()
            enrichHome()
        }
    }
    private var seeAllJob: kotlinx.coroutines.Job? = null

    /** "See all" on a row: proper posters and names for every title in it, not just the first few. */
    fun enrichSeeAll(uid: String) {
        seeAllJob?.cancel()
        seeAllJob = viewModelScope.launch {
            val list = homeItems[uid].orEmpty()
            enrichAll(list.filter { posters[it.uid] == null } + list.filter { posters[it.uid] != null })
        }
    }

    /**
     * Posters and names for [queue], a few titles at a time (one at a time took half a minute
     * for a row), in order. The page is redrawn a few times a second while they come in.
     */
    private suspend fun enrichAll(queue: List<VodItem>) {
        val dirty = java.util.concurrent.atomic.AtomicBoolean(false)
        kotlinx.coroutines.coroutineScope {
            val redraw = launch {
                while (true) {
                    kotlinx.coroutines.delay(400)
                    if (dirty.getAndSet(false)) {
                        try {
                            updateHomeRows()
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            dirty.set(true)
                            throw e
                        }
                    }
                }
            }
            posterQueue.process(queue) { item ->
                if (item.uid in homeTried) return@process
                val work = com.nuvio.tv.livetv.data.BackgroundWork
                work.awaitLiveTune()
                work.awaitRemoteIdle()
                val rt = Runtime.getRuntime()
                val busy = smallPosterBudget && (work.heavyJobs.value > 0 ||
                    rt.totalMemory() - rt.freeMemory() >= rt.maxMemory() * 0.75)
                if (busy) {
                    busyPosterSlot.withPermit {
                        kotlinx.coroutines.delay(250)
                        if (tryBackgroundPoster(item)) dirty.set(true)
                    }
                } else if (tryBackgroundPoster(item)) dirty.set(true)
            }
            redraw.cancel()
        }
        if (dirty.get()) updateHomeRows()
    }

    fun stopSeeAll() { seeAllJob?.cancel() }

    /** Posters already found in earlier visits (saved on the device): shown straight away. */
    private suspend fun primePosters(items: List<VodItem>) {
        for (batch in items.asSequence().filter { posters[it.uid] == null }.chunked(400)) {
            val saved = repository.cachedPosters(batch)
            for ((uid, url) in saved) {
                if (url.isNotBlank() && posters[uid] == null) posters[uid] = url
            }
        }
    }

    private val rowRefreshLock = kotlinx.coroutines.sync.Mutex()
    private val rowRequests = java.util.concurrent.atomic.AtomicLong()
    private var publishedThrough = 0L

    // A rebuild covers all requests already queued when it starts. Keep changes made during it.
    private suspend fun updateHomeRows() {
        val request = rowRequests.incrementAndGet()
        rowRefreshLock.withLock {
            if (request <= publishedThrough) return@withLock
            val through = rowRequests.get()
            val rows = buildHomeRows()
            _home.value = _home.value.copy(rows = rows)
            if (homeRowSpecs.isNotEmpty()) publishHomeScreenRows()
            publishedThrough = through
        }
    }

    /**
     * The page's rows, worked out off the main thread: cleaning up thousands of provider titles
     * (tags like "EN -", "4K") on the main thread froze slower devices (Fire TV Stick 4K) long
     * enough for Android to close the app.
     */
    private suspend fun buildHomeRows(): List<com.nuvio.tv.domain.model.CatalogRow> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { buildHomeRowsNow() }

    private fun buildHomeRowsNow(): List<com.nuvio.tv.domain.model.CatalogRow> = homeGroups.mapNotNull { (c, name) ->
        val items = homeItems[c.uid].orEmpty()
        if (items.isEmpty()) return@mapNotNull null
        VodHomeIds.row(
            uid = c.uid,
            name = name,
            kind = c.kind,
            items = items.map { item ->
                val matched = homeMatched[item.uid]
                VodHomeIds.toMeta(item, matched, posters[item.uid], names[item.uid] ?: OnDemandDatabase.displayTitle(item.name))
            },
            hasMore = c.uid !in homeEnded,
            page = (items.size + HOME_PAGE - 1) / HOME_PAGE
        )
    }

    /**
     * Fills in posters, backdrops, logos and details from your addons, a few rows at a time in
     * the background (what's on screen first), so the hero and cards look like Nuvio's own.
     */
    private fun enrichHome() {
        homeEnrichJob?.cancel()
        homeEnrichJob = viewModelScope.launch {
            // What's on screen first (the first titles of the first rows), and titles still
            // showing the provider's picture before ones that already have a saved poster.
            val queue = homeGroups.withIndex().flatMap { (row, g) ->
                homeItems[g.first.uid].orEmpty().take(ENRICH_PER_ROW).withIndex().map { (i, item) -> Triple(row, i, item) }
            }.sortedBy { (row, i, item) ->
                (if (posters[item.uid] != null) 2 else if (row < 4 && i < 8) 0 else 1)
            }.map { it.third }
            enrichAll(queue)
            // Full details (clear logos) for the first few titles of the first rows.
            var detailed = 0
            for ((c, _) in homeGroups.take(3)) {
                for (item in homeItems[c.uid].orEmpty().take(6)) {
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    if (!homeHits.containsKey(item.uid) || item.uid in homeDetailed) continue
                    fetchDetails(item.uid)
                    detailed++
                }
            }
            if (detailed > 0) updateHomeRows()
        }
    }

    /** Titles whose full details (clear logo etc.) were already fetched. */
    private val homeDetailed = BoundedHomeSet(512)
    /** Each match's addon and type, to fetch its full details. */
    private val homeHits = BoundedHomeMap<com.nuvio.tv.livetv.data.LiveTvPosterResolver.Hit>(512, 1_048_576L) {
        metaPreviewWeight(it.meta) + it.addonBaseUrl.length + it.type.length
    }

    /**
     * The title's full details from your addons, the way Home gets them for its hero: search
     * results only sometimes include the clear logo (and backdrop, description, rating), the
     * full details almost always do.
     */
    private suspend fun fetchDetails(uid: String) {
        if (!homeDetailed.add(uid)) return
        val hit = homeHits[uid] ?: return
        val full = runCatching {
            kotlinx.coroutines.withTimeoutOrNull(5_000) {
                // The addon the match came from (one request, not one per addon).
                metaRepository.getMeta(addonBaseUrl = hit.addonBaseUrl, type = hit.type, id = hit.meta.id)
                    .first { it !is com.nuvio.tv.core.network.NetworkResult.Loading }
            }
        }.rethrowCancel().getOrNull()
        val meta = (full as? com.nuvio.tv.core.network.NetworkResult.Success<*>)?.data as? com.nuvio.tv.domain.model.Meta
        if (meta == null) { homeDetailed.remove(uid); return }
        val base = homeMatched[uid] ?: hit.meta
        homeMatched[uid] = base.copy(
            logo = meta.logo?.takeIf { it.isNotBlank() } ?: base.logo,
            background = meta.background?.takeIf { it.isNotBlank() } ?: base.background,
            description = meta.description?.takeIf { it.isNotBlank() } ?: base.description,
            releaseInfo = meta.releaseInfo?.takeIf { it.isNotBlank() } ?: base.releaseInfo,
            imdbRating = meta.imdbRating ?: base.imdbRating,
            genres = meta.genres.takeIf { it.isNotEmpty() } ?: base.genres
        )
    }

    private suspend fun tryBackgroundPoster(item: VodItem): Boolean {
        if (!homeTried.add(item.uid)) return false
        return try {
            enrichOne(item).also { if (!it) homeTried.remove(item.uid) }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            homeTried.remove(item.uid)
            throw cancelled
        } catch (_: Exception) {
            homeTried.remove(item.uid)
            false
        }
    }

    // Empty searches should not trigger a rebuild of every Home row.
    private suspend fun enrichOne(item: VodItem, urgent: Boolean = false): Boolean {
        // Poster and title lookups (addon searches) wait while Nuvio's player is open.
        if (!urgent) com.nuvio.tv.livetv.data.BackgroundWork.awaitIdle()
        // The provider's TMDB id picks out the right title among same-named ones (see posterFor).
        val fixed = repository.posterFix(item) != null
        val imdb = if (fixed) null else kotlinx.coroutines.withTimeoutOrNull(4_000) { runCatching { imdbFor(item) }.getOrNull() }
        val found = runCatching { matchAny(item, urgent = urgent, imdb = imdb) }.rethrowCancel().getOrNull()
        if (!fixed && (found == null || wrongTitle(found, imdb))) {
            // Not in your addons (or only another title by that name): TMDB's poster for the id.
            tmdbPosterById(item)?.let { p ->
                posters[item.uid] = p
                repository.cachePoster(item, p, null)
                return true
            }
        }
        val hit = found ?: return false
        homeHits[item.uid] = hit
        homeMatched[item.uid] = hit.meta
        hit.meta.poster?.let { posters[item.uid] = it; repository.cachePoster(item, it, hit.meta.name) }
        hit.meta.name.takeIf { it.isNotBlank() }?.let { names[item.uid] = it }
        hit.meta.genres.takeIf { it.isNotEmpty() }?.let { repository.fillGenres(item, it) }
        return true
    }

    /** A card was highlighted: its details right away (the hero), if not found yet. */
    fun focusHome(metaId: String) {
        val uid = VodHomeIds.uidOf(metaId) ?: return
        uid.split(':').getOrNull(1)?.let { focusedPlaylist.value = it }
        if (uid in homeDetailed) return
        val item = homeItems.values.asSequence().flatten().firstOrNull { it.uid == uid } ?: return
        homeTried += uid
        viewModelScope.launch {
            if (!homeMatched.containsKey(uid)) enrichOne(item, urgent = true)
            if (!homeMatched.containsKey(uid)) return@launch
            updateHomeRows()
            // Then the full details (clear logo…) for the hero.
            fetchDetails(uid)
            updateHomeRows()
        }
    }

    /** The matching title in your addons behind a card (its real id: trailers, like on Home). */
    fun matchedMeta(metaId: String): com.nuvio.tv.domain.model.MetaPreview? =
        VodHomeIds.uidOf(metaId)?.let { homeMatched[it] }

    // ------------------------------------------------------------ watched marks and the options menu

    /** Nuvio's watched movies and fully watched series, for the watched mark on cards (as on Home). */
    val watched: StateFlow<Pair<Set<String>, Set<String>>> = kotlinx.coroutines.flow.combine(
        watchProgressRepository.observeWatchedMovieIds(),
        watchedSeriesStateHolder.fullyWatchedSeriesIds
    ) { movies, series -> movies to series }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet<String>() to emptySet())

    /**
     * Whether a card's title is watched in Nuvio. Cards carry On Demand's own ids, so this looks
     * at the title it was matched to in your addons (and its IMDb id).
     */
    fun isWatched(card: com.nuvio.tv.domain.model.MetaPreview, sets: Pair<Set<String>, Set<String>>): Boolean {
        val uid = VodHomeIds.uidOf(card.id) ?: return false
        val ids = sets.let { if (card.apiType.equals("series", ignoreCase = true)) it.second else it.first }
        if (ids.isEmpty()) return false
        val m = homeMatched[uid]
        return (m?.id != null && m.id in ids) ||
            (m?.imdbId != null && m.imdbId in ids) ||
            imdbIds[uid]?.takeIf { it.isNotBlank() }?.let { it in ids } == true
    }

    /**
     * What Home's options menu (details, library, watched) works on for a card: the title as
     * your addons know it, with its real id. Null when only your provider has it; those titles
     * can't be added to the library or marked watched, since Nuvio has nothing to file them under.
     */
    suspend fun optionsTarget(metaId: String): Pair<com.nuvio.tv.domain.model.MetaPreview, String?>? {
        val uid = VodHomeIds.uidOf(metaId) ?: return null
        val item = homeItem(metaId) ?: return null
        val t = targetFor(item) as? OnDemandTarget.Details ?: return null
        val isSeries = item.kind == VodKind.SERIES
        val card = VodHomeIds.toMeta(item, homeMatched[uid], posters[item.uid], nameFor(item))
        val meta = card.copy(
            id = t.itemId,
            type = if (isSeries) com.nuvio.tv.domain.model.ContentType.SERIES else com.nuvio.tv.domain.model.ContentType.MOVIE,
            rawType = if (isSeries) "series" else "movie",
            imdbId = card.imdbId ?: t.itemId.takeIf { it.startsWith("tt") } ?: imdbIds[uid]?.takeIf { it.isNotBlank() }
        )
        // The watched mark follows straight away (the match is what the mark looks up).
        if (!homeMatched.containsKey(uid)) homeMatched[uid] = meta
        return meta to t.addonBaseUrl
    }

    // ------------------------------------------------------------ trailers (On Demand's own)

    /**
     * Trailers for the On Demand page, found with Nuvio's own trailer service but kept here,
     * apart from Home's. (Borrowing Home's left Home holding On Demand's trailer: Home's hero
     * kept its picture, and two trailer players ran at once until Android closed the app.)
     * Keyed by the card's id.
     */
    val trailerUrls = androidx.compose.runtime.mutableStateMapOf<String, String>()
    val trailerAudioUrls = androidx.compose.runtime.mutableStateMapOf<String, String>()
    private val trailerMisses = java.util.Collections.synchronizedSet(HashSet<String>())
    private var trailerJob: kotlinx.coroutines.Job? = null

    fun requestTrailer(cardId: String) {
        if (trailerUrls.containsKey(cardId) || cardId in trailerMisses) return
        trailerJob?.cancel()
        trailerJob = viewModelScope.launch {
            kotlinx.coroutines.delay(180) // wait for the highlight to settle
            val uid = VodHomeIds.uidOf(cardId) ?: return@launch
            val hit = homeHits[uid] ?: return@launch
            val real = homeMatched[uid] ?: hit.meta
            val year = YEAR.find(real.releaseInfo.orEmpty())?.value
            val source = runCatching {
                val tmdbId = runCatching { tmdb.ensureTmdbId(real.id, hit.type) }.getOrNull()
                trailerService.getTrailerPlaybackSource(title = real.name, year = year, tmdbId = tmdbId, type = hit.type)
                    ?: real.trailerYtIds.firstOrNull()?.let { yt ->
                        trailerService.getTrailerPlaybackSourceFromYouTubeUrl("https://www.youtube.com/watch?v=$yt", real.name, year)
                    }
            }.rethrowCancel().getOrNull()
            if (source?.videoUrl.isNullOrBlank()) { trailerMisses += cardId; return@launch }
            trailerUrls[cardId] = source!!.videoUrl
            source.audioUrl?.takeIf { it.isNotBlank() }?.let { trailerAudioUrls[cardId] = it }
        }
    }

    /** Leaving the page: no trailer lookups carry on in the background. */
    fun stopTrailers() { trailerJob?.cancel() }

    /** The title behind a card (for opening it). */
    fun homeItem(metaId: String): VodItem? {
        val uid = VodHomeIds.uidOf(metaId) ?: return null
        return homeItems.values.asSequence().flatten().firstOrNull { it.uid == uid }
    }

    /** Manage VOD Groups: save which groups show, their order and names, then rebuild. */
    fun saveGroups(entries: List<VodGroupEntry>) {
        viewModelScope.launch {
            prefs.saveVodGroups(
                hidden = entries.filter { !it.visible }.map { it.uid }.toSet(),
                order = entries.map { it.uid },
                names = entries.filter { it.name.isNotBlank() && it.name != it.defaultName }.associate { it.uid to it.name }
            )
            prefs.setVodSorts(entries.mapNotNull { e -> e.sort?.let { e.uid to it } }.toMap())
            loadHome()
        }
    }

    /** Manage VOD Groups → Reset to Default: every group shown, provider order and names. */
    fun resetGroups() {
        viewModelScope.launch {
            prefs.saveVodGroups(hidden = emptySet(), order = emptyList(), names = emptyMap())
            prefs.setVodSorts(emptyMap())
            loadHome()
        }
    }

    private fun loadItems(reset: Boolean) {
        loadJob?.cancel()
        val state = _ui.value
        val offset = if (reset) 0 else state.items.size
        _ui.value = state.copy(loading = true, items = if (reset) emptyList() else state.items, endReached = if (reset) false else state.endReached)
        loadJob = viewModelScope.launch {
            val section = state.sections.firstOrNull { it.key == state.selectedKey } ?: OnDemandSection.All
            val merge = settings.value.vodMergeDuplicates
            val page = when {
                state.query.isNotBlank() -> repository.search(state.kind, state.query, excluded(), state.sort, merge = merge)
                section is OnDemandSection.Category -> repository.items(state.kind, section.category, emptySet(), false, PAGE, offset, state.sort, merge = merge)
                section is OnDemandSection.Genre -> repository.items(state.kind, null, excluded(), false, PAGE, offset, state.sort, genre = section.name, merge = merge)
                else -> repository.items(state.kind, null, excluded(), section == OnDemandSection.Recent, PAGE, offset, state.sort, merge = merge)
            }
            val cur = _ui.value
            _ui.value = cur.copy(
                items = if (reset) page else cur.items + page,
                loading = false,
                endReached = state.query.isNotBlank() || page.size < PAGE || (section == OnDemandSection.Recent && offset + page.size >= 200)
            )
        }
    }

    private companion object {
        const val HOME_PAGE = 30
        /** How long the first Tidy View open waits for titles to be sorted into genres. */
        const val TIDY_FIRST_SORT_WAIT_MS = 10_000L
        private val AFTER_SEPARATOR = Regex("""^.{1,40}?\s(?:-|–|—|:)\s+(.+)$""")
        /** A season at the end of a series name: "Loki S02", "Dark Season 1", "Casa Temporada 3". */
        private val SEASON_TAIL = Regex("(?i)[\\s\\-–—:._]*(?:(?:season|saison|temporada|staffel)\\s*\\d{1,2}|s\\d{1,2})(?:\\s*(?:e|ep|episode|x)\\s*\\d{1,4})?\\s*$")
        private val YEAR = Regex("""\b(19|20)\d{2}\b""")
        const val ENRICH_PER_ROW = 12
        /** Titles looked up at once for posters. */
        const val ENRICH_AT_ONCE = 4
        /** The sort you picked, kept while the app is open. */
        @Volatile var lastSort: VodSort = VodSort.DEFAULT
        const val PAGE = 120
    }

    /** The title picked with Fix match for this one, if any (it always wins). */
    private suspend fun pinned(item: VodItem): LiveTvPosterResolver.Hit? =
        matchFixes.get(com.nuvio.tv.livetv.data.TitleMatchFixes.vodKey(item.uid))

    /** The pick for this title, for the Fix match window. */
    fun pinnedNow(item: VodItem): LiveTvPosterResolver.Hit? =
        matchFixes.fixes.value[com.nuvio.tv.livetv.data.TitleMatchFixes.vodKey(item.uid)]

    /** Shows and movies for the Fix match search. */
    suspend fun searchMatches(text: String, series: Boolean?, year: Int?) = matchFixes.search(text, series, year)

    /**
     * Fix match: this title is [picked] from now on (poster, artwork, details, and what it opens);
     * null goes back to automatic. Also clears a name typed with the old "Fix poster".
     */
    fun pickMatch(item: VodItem, picked: com.nuvio.tv.livetv.data.TitleMatchFixes.Candidate?) {
        viewModelScope.launch {
            val hit = picked?.let { runCatching { matchFixes.toHit(it) }.rethrowCancel().getOrNull() }
            if (picked != null && hit == null) return@launch
            repository.setPosterFix(item, "", null)
            matchFixes.set(com.nuvio.tv.livetv.data.TitleMatchFixes.vodKey(item.uid), hit, picked?.tmdbId)
            posters.remove(item.uid)
            names.remove(item.uid)
            homeMatched.remove(item.uid)
            homeHits.remove(item.uid)
            homeDetailed.remove(item.uid)
            forgetHomeMatch(item)
            discardHomeCard(item.uid)
            if (hit != null) useMatch(item, hit, detailed = true)
            else {
                enrichOne(item, urgent = true)
                if (!homeMatched.containsKey(item.uid)) posterFor(item)
            }
            updateHomeRows()
        }
    }



    /** Adult titles are kept off the Home screen and out of Continue Watching. */
    suspend fun isAdult(item: VodItem): Boolean = runCatching { repository.isAdult(item) }.getOrDefault(false)

    private fun discardHomeCard(uid: String) { discardedHomeShells += uid; markHomeChanged(uid) }

    private fun rememberHomeMatch(uid: String, id: String) {
        homeItems.values.forEach { (it as? VodHomeItems)?.rememberMatch(uid, id) }
    }

    private fun forgetHomeMatch(item: VodItem) {
        VodHomeIds.forgetMatch(item)
        homeItems.values.forEach { (it as? VodHomeItems)?.forgetMatch(item.uid) }
    }

    /** A title's match: on its card now, and saved for next time (see [VodMatchJson]). */
    private suspend fun useMatch(item: VodItem, hit: LiveTvPosterResolver.Hit, detailed: Boolean) {
        homeHits[item.uid] = hit
        homeMatched[item.uid] = hit.meta
        if (detailed && homeMatched.containsKey(item.uid) && homeHits.containsKey(item.uid)) homeDetailed += item.uid
        // The title's own poster (your poster provider's is made from it when the card is drawn).
        (hit.meta.rawPosterUrl ?: hit.meta.poster)?.let { posters[item.uid] = it; repository.cachePoster(item, it, hit.meta.name) }
        hit.meta.name.takeIf { it.isNotBlank() }?.let { names[item.uid] = it }
        markHomeChanged(item.uid)
        hit.meta.genres.takeIf { it.isNotEmpty() && hit.addonBaseUrl != VodMatchJson.TMDB_SOURCE }?.let { repository.fillGenres(item, it) }
        noteMatch(item, hit, detailed)
    }

    /** Saves a match (and the title's real id, for Home's trailers and details). */
    private suspend fun noteMatch(item: VodItem, hit: LiveTvPosterResolver.Hit, detailed: Boolean) {
        VodHomeIds.rememberReal(item, hit.meta.id)
        rememberHomeMatch(item.uid, hit.meta.id)
        repository.saveMatch(item, VodMatchJson.encode(hit), detailed)
    }

    private val discardedHomeShells = ConcurrentHashMap.newKeySet<String>()
    private val homeRowVersions = ConcurrentHashMap<String, Long>()
    private val homeMetadataClock = java.util.concurrent.atomic.AtomicLong()

    private fun markHomeChanged(uid: String) {
        val stamp = homeMetadataClock.incrementAndGet()
        homeItems.forEach { (row, items) ->
            if ((items as? VodHomeItems)?.containsUid(uid) == true) homeRowVersions[row] = stamp
        }
    }
}

/**
 * Lets a closed page's work stop: [runCatching] also catches the "cancelled" signal, and work
 * that carried on after it ran on the main thread until the app froze.
 */
private fun <T> Result<T>.rethrowCancel(): Result<T> {
    exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it }
    return this
}


/** Takes one result from each login in turn (their own order kept), so no single login crowds out the rest. */
internal fun interleaveByPlaylist(items: List<VodItem>): List<VodItem> {
    if (items.size < 2) return items
    val groups = items.groupBy { it.playlistId }.values.map { it.iterator() }
    if (groups.size < 2) return items
    val out = ArrayList<VodItem>(items.size)
    while (out.size < items.size) for (g in groups) if (g.hasNext()) out += g.next()
    return out
}
