package com.nuvio.app.music

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.app.music.engine.data.YtMusicRepository
import com.nuvio.app.music.engine.data.model.BrowseItem
import com.nuvio.app.music.engine.data.model.BrowseType
import com.nuvio.app.music.engine.data.model.HomeShelf
import com.nuvio.app.music.engine.data.model.MoodGenre
import com.nuvio.app.music.engine.data.model.MoodGenreSection
import com.nuvio.app.music.engine.data.model.SearchFilter
import com.nuvio.app.music.engine.data.model.SearchResult
import com.nuvio.app.music.engine.data.model.ShelfItem
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.getString

/** The top tabs of the Music section. Library and Settings join these in a later wave. */
enum class MusicTab(val title: String) {
    HOME("Home"),
    EXPLORE("Explore"),
    LIBRARY("Library"),
    LOCAL("Local"),
    RADIO("Radio"),
    SEARCH("Search")
}

data class MusicHomeState(
    val loading: Boolean = true,
    val shelves: List<HomeShelf> = emptyList(),
    val error: String? = null,
    val loadingMore: Boolean = false,
    val continuation: String? = null,
    /** True when these shelves came from the signed-in YouTube Music account. */
    val account: Boolean = false,
    val curation: MusicCuration = MusicCuration(),
    val curationLoading: Boolean = false
)

data class MusicSearchState(
    val query: String = "",
    val filter: SearchFilter = SearchFilter.ALL,
    val submitted: Boolean = false,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val rows: List<SearchResult> = emptyList(),
    /** Rows from the user's music addons, kept separate so a YouTube page can be replaced. */
    val addonRows: List<SearchResult> = emptyList(),
    val continuation: String? = null,
    val error: String? = null,
    val suggestions: List<String> = emptyList(),
    /** Where the search looks: everywhere, or one source. */
    val source: MusicSearchSource = MusicSearchSource.EVERYWHERE,
    /** The sources that are set up, in menu order. Always starts with Everywhere and Online. */
    val availableSources: List<MusicSearchSource> = listOf(
        MusicSearchSource.EVERYWHERE,
        MusicSearchSource.ONLINE
    ),
    /** True while the WebDAV server's search index is being built or rebuilt. */
    val webDavIndexing: Boolean = false
) {
    /** The playable tracks in this result page, in display order. */
    val songs: List<Song>
        get() = rows.mapNotNull {
            when (it) {
                is SearchResult.TopTrack -> it.song
                is SearchResult.Track -> it.song
                is SearchResult.Browse -> null
            }
        }
}

data class MusicDetailState(
    val open: Boolean = false,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val browseId: String = "",
    val title: String = "",
    val subtitle: String = "",
    val thumbnailUrl: String? = null,
    val type: BrowseType = BrowseType.OTHER,
    val songs: List<Song> = emptyList(),
    val suggested: List<Song> = emptyList(),
    val sections: List<HomeShelf> = emptyList(),
    val continuation: String? = null,
    val error: String? = null
)

data class MusicExploreState(
    val loading: Boolean = true,
    val sections: List<MoodGenreSection> = emptyList(),
    val error: String? = null,
    val selected: MoodGenre? = null,
    val selectedLoading: Boolean = false,
    val selectedShelves: List<HomeShelf> = emptyList(),
    val selectedError: String? = null
)

data class MusicAccountLibraryState(
    val signedIn: Boolean = false,
    val loading: Boolean = false,
    val liked: List<Song> = emptyList(),
    val playlists: List<MusicAccountPlaylist> = emptyList(),
    val error: String? = null
)

data class MusicUiState(
    val tab: MusicTab = MusicTab.HOME,
    val home: MusicHomeState = MusicHomeState(),
    val search: MusicSearchState = MusicSearchState(),
    val detail: MusicDetailState = MusicDetailState(),
    val explore: MusicExploreState = MusicExploreState(),
    val accountLibrary: MusicAccountLibraryState = MusicAccountLibraryState()
)

class MusicViewModel(
    private val context: Context
) : ViewModel() {
    private companion object {
        const val TAG = "MusicVM"
        const val RELOAD_DEDUPE_MS = 2_500L
        const val HOME_RETRY_MS = 1_200L
    }

    private val _state = MutableStateFlow(MusicUiState())
    val state: StateFlow<MusicUiState> = _state.asStateFlow()

    private var homeJob: Job? = null
    private var homeMoreJob: Job? = null
    private var searchJob: Job? = null
    private var searchMoreJob: Job? = null
    private var addonSearchJob: Job? = null
    private var suggestionJob: Job? = null
    private var detailJob: Job? = null
    private var detailMoreJob: Job? = null
    private var exploreJob: Job? = null
    private var moodJob: Job? = null
    private var accountJob: Job? = null
    private var curationJob: Job? = null
    private var reloadJob: Job? = null

    /** The account the last reload was for, and when, so the same switch is not loaded twice. */
    private var lastReloadAccount: String? = null
    private var lastReloadAt = 0L

    private var curationAgain = false

    /** The online rows of the current search, kept apart from rows other sources add. */
    private var onlineRows: List<SearchResult> = emptyList()

    init {
        MusicLoadTimer.attach(context)
        // Each of these reads its saved data on the main thread; the timer says which one is slow.
        MusicLoadTimer.time("init MusicLibrary") { MusicLibrary.init(context) }
        MusicLoadTimer.time("init MusicListeningStore") { MusicListeningStore.init(context) }
        MusicLoadTimer.time("init MusicTasteSignals") { MusicTasteSignals.init(context) }
        MusicLoadTimer.time("init MusicGenres") { MusicGenres.init(context) }
        MusicLoadTimer.time("init MusicAccountRepository") { MusicAccountRepository.init(context) }
        MusicLoadTimer.time("init MusicAddonRegistry") { MusicAddonRegistry.init(context) }
        MusicLoadTimer.time("init MusicRecentSearchesStore") { MusicRecentSearchesStore.init(context) }
        MusicLoadTimer.time("init MusicNavidrome") { MusicNavidrome.init(context) }
        MusicLoadTimer.time("init MusicWebDav") { MusicWebDav.init(context) }
        viewModelScope.launch {
            // Every way the active account can change (the switcher, the Account page, the
            // YouTube section, a finished sign-in) ends up here.
            MusicAccountRepository.activeAccountChanges.collect {
                reloadForAccount()
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            // Adopts the account that was already signed in as account #1 and loads the liked
            // songs of the account that is active, before anything is asked of the account.
            runCatching { MusicAccountRepository.reconcile() }
            // Someone who only uses Music never opens Live TV, which is what starts the setup sync otherwise.
            runCatching { com.nuvio.app.livetv.LiveTv.get(context).cloudSync }
        }
        // the library loads as Music opens, not only when its tab is first visited, so the Liked count is right on Home
        viewModelScope.launch {
            if (MusicAccountRepository.isSignedIn()) loadAccountLibrary()
        }
        viewModelScope.launch {
            MusicWebDavIndex.state
                .map { it.indexing }
                .distinctUntilChanged()
                .collect { indexing ->
                    _state.update { it.copy(search = it.search.copy(webDavIndexing = indexing)) }
                }
        }
        viewModelScope.launch {
            // Re-read which sources are set up whenever one of them changes.
            combine(
                listOf<Flow<Any>>(
                    MusicAddonRegistry.configs,
                    MusicNavidrome.config,
                    MusicWebDav.config,
                    LocalMusicRepository.tracks,
                    MusicLibrary.liked,
                    MusicLibrary.playlists,
                    MusicDownloads.state,
                )
            ) { 0 }
                .collect { refreshSearchSources() }
        }
        viewModelScope.launch {
            // Likes that are music videos get their song looked up, a few at a time.
            combine(
                MusicLibrary.liked,
                _state.map { it.accountLibrary.liked }.distinctUntilChanged(),
                MusicSettings.preferSongVersions,
            ) { liked, accountLiked, _ -> accountLiked + liked.map { it.toSong() } }
                .debounce(3_000L)
                .collectLatest { MusicLikedVersions.run(context, it) }
        }
        viewModelScope.launch {
            combine(
                MusicLibrary.liked,
                MusicLibrary.playlists,
                MusicListeningStore.revision,
                MusicTasteSignals.revision,
            ) { liked, playlists, revision, taste ->
                listOf(liked.hashCode(), playlists.hashCode(), revision.hashCode(), taste.hashCode())
            }
                .distinctUntilChanged()
                .debounce(250L)
                .collect { loadCuration() }
        }
        loadHome()
    }

    /**
     * Shows the last good set immediately and only refreshes after it goes stale. A change that arrives during a
     * build does not restart it: it is looked at once the build is done, so a long import cannot keep Home waiting.
     */
    private fun loadCuration() {
        if (curationJob?.isActive == true) {
            curationAgain = true
            return
        }
        curationJob?.cancel()
        curationAgain = false
        curationJob = viewModelScope.launch {
            refreshCuration()
            while (curationAgain) {
                curationAgain = false
                refreshCuration()
            }
        }
    }

    /** The picks of the account in use. A set built while the account changed is dropped, it may hold both's songs. */
    private suspend fun refreshCuration() {
        val slot = MusicAccountData.slot.value
        // The saved curation is a file read and a parse, so it is done off the main thread: on it, every like
        // or unlike froze the screen for a moment when this ran.
        val cached = withContext(Dispatchers.IO) { MusicCurator.loadCached(context, slot) }
        if (MusicAccountData.slot.value != slot) return
        if (cached != null) {
            _state.update { it.copy(home = it.home.copy(curation = cached.withoutKids())) }
        }
        val liked = MusicLibrary.liked.value
        val recents = MusicLibrary.recents.value
        val playlists = MusicLibrary.playlists.value
        val fingerprint = withContext(Dispatchers.Default) {
            MusicCurator.fingerprint(liked, recents, playlists)
        }
        if (cached != null && !MusicCurator.isStale(cached, fingerprint)) {
            _state.update { it.copy(home = it.home.copy(curationLoading = false)) }
            return
        }
        _state.update { it.copy(home = it.home.copy(curationLoading = true)) }
        val built = withContext(Dispatchers.IO) {
            runCatching { MusicCurator.build(liked, recents, playlists) }.getOrNull()
        }
        if (MusicAccountData.slot.value != slot) return
        if (built != null && (!built.isEmpty || cached == null)) {
            withContext(Dispatchers.IO) { MusicCurator.save(context, built, slot) }
            _state.update {
                it.copy(home = it.home.copy(curation = built.withoutKids(), curationLoading = false))
            }
        } else {
            _state.update { it.copy(home = it.home.copy(curationLoading = false)) }
        }
    }

    // ---- tabs ----

    fun selectTab(tab: MusicTab) {
        if (_state.value.tab == tab) return
        _state.update { it.copy(tab = tab) }
        when (tab) {
            MusicTab.HOME -> {
                loadCuration()
                if (_state.value.home.shelves.isEmpty() && _state.value.home.error == null) loadHome()
            }
            MusicTab.EXPLORE -> if (_state.value.explore.sections.isEmpty() &&
                _state.value.explore.error == null
            ) {
                loadExplore()
            }
            // the moods and genres Explore used to show live in Search now
            MusicTab.SEARCH -> if (_state.value.explore.sections.isEmpty() &&
                _state.value.explore.error == null
            ) {
                loadExplore()
            }
            MusicTab.LIBRARY -> loadAccountLibrary()
            MusicTab.LOCAL, MusicTab.RADIO -> Unit
        }
    }

    // ---- home ----

    fun loadHome() {
        homeJob?.cancel()
        homeJob = viewModelScope.launch {
            _state.update { it.copy(home = it.home.copy(loading = true, error = null)) }
            val signedIn = MusicLoadTimer.time("isSignedIn") { MusicAccountRepository.isSignedIn() }
            val homeStart = android.os.SystemClock.elapsedRealtime()
            suspend fun accountHome(): List<HomeShelf>? = withContext(Dispatchers.IO) {
                MusicAccountRepository.home().getOrNull()?.takeIf { it.isNotEmpty() }
            }
            // right after an account change the first request can fail while the new sign-in settles
            val personal = if (signedIn) {
                accountHome() ?: run {
                    delay(HOME_RETRY_MS)
                    accountHome()
                }
            } else {
                null
            }
            MusicLoadTimer.note("account home request", android.os.SystemClock.elapsedRealtime() - homeStart)
            if (personal != null) {
                android.util.Log.i(TAG, "account home: ${personal.size} shelves")
                _state.update {
                    it.copy(
                        home = it.home.copy(
                            loading = false,
                            shelves = MusicFilters.withoutKids(personal),
                            continuation = null,
                            error = null,
                            account = true
                        )
                    )
                }
                return@launch
            }
            val publicStart = android.os.SystemClock.elapsedRealtime()
            val result = withContext(Dispatchers.IO) { YtMusicRepository.home() }
            MusicLoadTimer.note("public home request", android.os.SystemClock.elapsedRealtime() - publicStart)
            result.fold(
                onSuccess = { feed ->
                    android.util.Log.i(TAG, "home: ${feed.shelves.size} shelves")
                    _state.update {
                        it.copy(
                            home = it.home.copy(
                                loading = false,
                                shelves = MusicFilters.withoutKids(feed.shelves).filter { shelf -> shelf.items.isNotEmpty() },
                                continuation = feed.continuation,
                                error = null,
                                account = false
                            )
                        )
                    }
                },
                onFailure = { error ->
                    _state.update {
                        it.copy(
                            home = it.home.copy(
                                loading = false,
                                error = error.message ?: "Couldn't load your music.",
                                account = false
                            )
                        )
                    }
                }
            )
        }
    }

    fun loadMoreHome() {
        val current = _state.value.home
        if (current.account) return
        val token = current.continuation ?: return
        if (current.loadingMore || current.loading) return
        homeMoreJob?.cancel()
        homeMoreJob = viewModelScope.launch {
            _state.update { it.copy(home = it.home.copy(loadingMore = true)) }
            val result = withContext(Dispatchers.IO) { YtMusicRepository.moreHome(token) }
            result.fold(
                onSuccess = { feed ->
                    _state.update {
                        val seen = it.home.shelves.map { shelf -> shelf.title }.toSet()
                        it.copy(
                            home = it.home.copy(
                                loadingMore = false,
                                shelves = it.home.shelves +
                                    MusicFilters.withoutKids(feed.shelves).filter { shelf ->
                                        shelf.items.isNotEmpty() && shelf.title !in seen
                                    },
                                continuation = feed.continuation
                            )
                        )
                    }
                },
                onFailure = {
                    _state.update { it.copy(home = it.home.copy(loadingMore = false)) }
                }
            )
        }
    }

    /**
     * Reloads everything that depends on the account after a sign-in, sign-out or account
     * switch: Home, the library (likes and playlists), the picks and mixes built from the
     * account's likes. What the previous account showed is cleared first, so two accounts'
     * libraries never appear together. Only downloads are the same for every account.
     */
    fun reloadForAccount() {
        reloadJob?.cancel()
        reloadJob = viewModelScope.launch {
            val accounts = withContext(Dispatchers.IO) { MusicAccountRepository.reconcile() }
            val now = android.os.SystemClock.elapsedRealtime()
            if (accounts.activeId == lastReloadAccount && now - lastReloadAt < RELOAD_DEDUPE_MS) {
                return@launch
            }
            lastReloadAccount = accounts.activeId
            lastReloadAt = now
            MusicAccountRepository.invalidate()
            // nothing still loading for the last account may land on the new one's pages
            homeJob?.cancel()
            homeMoreJob?.cancel()
            accountJob?.cancel()
            curationJob?.cancel()
            curationAgain = false
            closeDetail()
            _state.update {
                it.copy(
                    home = it.home.copy(
                        loading = true,
                        shelves = emptyList(),
                        loadingMore = false,
                        continuation = null,
                        error = null,
                        account = false,
                        curation = MusicCuration(),
                        curationLoading = true
                    ),
                    accountLibrary = MusicAccountLibraryState(signedIn = accounts.activeId != null)
                )
            }
            loadHome()
            loadAccountLibrary()
            loadCuration()
        }
    }

    /** Pulls likes and playlists again without reloading the whole Music home. */
    fun refreshAccountLibrary() {
        if (!MusicAccountRepository.isSignedIn()) {
            loadAccountLibrary()
            return
        }
        MusicAccountRepository.invalidate()
        loadAccountLibrary()
    }

    fun loadAccountLibrary() {
        val signedIn = MusicAccountRepository.isSignedIn()
        if (!signedIn) {
            accountJob?.cancel()
            _state.update {
                it.copy(accountLibrary = MusicAccountLibraryState(signedIn = false))
            }
            return
        }
        accountJob?.cancel()
        accountJob = viewModelScope.launch {
            // What loaded last time shows at once, so Library and the Liked count are not empty on every cold start.
            val accountId = withContext(Dispatchers.IO) { runCatching { MusicAccountRepository.activeAccountId() }.getOrNull() }
            val current = _state.value.accountLibrary
            if (current.liked.isEmpty() && current.playlists.isEmpty()) {
                val saved = withContext(Dispatchers.IO) { MusicAccountLibraryCache.load(context, accountId) }
                if (saved != null) {
                    _state.update {
                        it.copy(accountLibrary = saved.copy(loading = true))
                    }
                }
            }
            _state.update {
                it.copy(
                    accountLibrary = it.accountLibrary.copy(
                        signedIn = true,
                        loading = true,
                        error = null
                    )
                )
            }
            val result = withContext(Dispatchers.IO) {
                MusicAccountRepository.library()
            }
            result.onSuccess { library ->
                withContext(Dispatchers.IO) {
                    MusicAccountLibraryCache.save(context, accountId, library.liked, library.playlists)
                }
                // the songs in those playlists are brought into Liked in the background, a few playlists at a time
                viewModelScope.launch(Dispatchers.IO) {
                    MusicPlaylistLikedSync.run(context, accountId, library.playlists)
                }
                // what the YouTube sync page asks to keep in step runs once a launch, when this is on
                MusicYtSync.syncOnLaunch(context)
                // every playlist's songs are read ahead and kept, so each opens at once
                viewModelScope.launch(Dispatchers.IO) {
                    MusicPlaylistSongsCache.prefetch(context, accountId, library.playlists)
                }
            }
            result.fold(
                onSuccess = { library ->
                    _state.update {
                        it.copy(
                            accountLibrary = MusicAccountLibraryState(
                                signedIn = true,
                                loading = false,
                                liked = library.liked,
                                playlists = library.playlists
                            )
                        )
                    }
                },
                onFailure = { error ->
                    _state.update {
                        it.copy(
                            accountLibrary = it.accountLibrary.copy(
                                loading = false,
                                error = error.message ?: "Couldn't load your music library."
                            )
                        )
                    }
                }
            )
        }
    }

    // ---- search ----

    fun onSearchQueryChanged(value: String) {
        _state.update { it.copy(search = it.search.copy(query = value)) }
        scheduleSuggestions(value)
    }

    fun submitSearch(query: String = _state.value.search.query) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            addonSearchJob?.cancel()
            onlineRows = emptyList()
            _state.update {
                it.copy(
                    search = it.search.copy(
                        submitted = false,
                        rows = emptyList(),
                        addonRows = emptyList()
                    )
                )
            }
            return
        }
        searchJob?.cancel()
        searchMoreJob?.cancel()
        addonSearchJob?.cancel()
        onlineRows = emptyList()
        MusicRecentSearchesStore.recordQuery(trimmed)
        val source = _state.value.search.source
        val filter = _state.value.search.filter
        val usesOnline = MusicSearchScope.usesOnline(source)
        _state.update {
            it.copy(
                search = it.search.copy(
                    query = trimmed,
                    submitted = true,
                    loading = true,
                    loadingMore = false,
                    rows = emptyList(),
                    addonRows = emptyList(),
                    continuation = null,
                    error = null,
                    suggestions = emptyList()
                )
            )
        }
        searchExtraSources(trimmed, filter, source, onlinePending = usesOnline)
        if (!usesOnline) return
        searchJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                YtMusicRepository.searchPage(trimmed, filter)
            }
            result.fold(
                onSuccess = { page ->
                    android.util.Log.i(TAG, "search '$trimmed': ${page.rows.size} rows")
                    if (isCurrentSearch(trimmed, filter, source)) onlineRows = page.rows
                    _state.update {
                        if (!it.isCurrentSearch(trimmed, filter, source)) it
                        else it.copy(
                            search = it.search.copy(
                                loading = false,
                                rows = MusicSearchScope.mergeRows(it.search.addonRows, onlineRows),
                                continuation = page.continuation,
                                error = null
                            )
                        )
                    }
                },
                onFailure = { error ->
                    _state.update {
                        if (!it.isCurrentSearch(trimmed, filter, source)) it
                        else it.copy(
                            search = it.search.copy(
                                loading = false,
                                error = error.message ?: "Search failed."
                            )
                        )
                    }
                }
            )
        }
    }

    private fun isCurrentSearch(query: String, filter: SearchFilter, source: MusicSearchSource): Boolean =
        _state.value.isCurrentSearch(query, filter, source)

    private fun MusicUiState.isCurrentSearch(
        query: String,
        filter: SearchFilter,
        source: MusicSearchSource
    ): Boolean = search.query == query && search.filter == filter && search.source == source

    /**
     * Rows from every source other than the online catalog: the user's addons, the library, files on
     * the phone and a Navidrome server. Each source reports on its own, so a slow one never delays the
     * rest. The songs and combined views ask all of them; Navidrome also answers the albums and artists
     * filters, and playlists are online-only.
     * When the online catalog is not part of the search, the last source to finish ends the loading.
     */
    private fun searchExtraSources(
        query: String,
        filter: SearchFilter,
        source: MusicSearchSource,
        onlinePending: Boolean
    ) {
        val sources = MusicSearchScope
            .extraSources(source, _state.value.search.availableSources)
            .filter { MusicSearchScope.extraSourceAnswers(it, filter) }
        if (sources.isEmpty()) {
            if (!onlinePending) {
                _state.update {
                    if (!it.isCurrentSearch(query, filter, source)) it
                    else it.copy(search = it.search.copy(loading = false))
                }
            }
            return
        }
        // The albums and artists filters are about those rows, so Navidrome gives its full page there.
        val limit = if (source == MusicSearchSource.EVERYWHERE &&
            filter != SearchFilter.ALBUMS && filter != SearchFilter.ARTISTS
        ) {
            MusicSearchScope.EverywhereLimit
        } else {
            MusicSearchScope.ScopedLimit
        }
        addonSearchJob = viewModelScope.launch {
            val found = HashMap<MusicSearchSource, List<SearchResult>>()
            coroutineScope {
                sources.forEach { extra ->
                    launch {
                        val rows = try {
                            withContext(Dispatchers.IO) {
                                MusicSearchSources.search(context, extra, query, limit, filter)
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            android.util.Log.w(TAG, "search in $extra failed: ${error.message}")
                            emptyList()
                        }
                        found[extra] = rows
                        val extraRows = MusicSearchScope.extraOrder.flatMap { found[it].orEmpty() }
                        _state.update { current ->
                            if (!current.isCurrentSearch(query, filter, source)) current
                            else current.copy(
                                search = current.search.copy(
                                    addonRows = extraRows,
                                    rows = MusicSearchScope.mergeRows(extraRows, onlineRows)
                                )
                            )
                        }
                    }
                }
            }
            if (!onlinePending) {
                _state.update {
                    if (!it.isCurrentSearch(query, filter, source)) it
                    else it.copy(search = it.search.copy(loading = false))
                }
            }
        }
    }

    fun setSearchFilter(filter: SearchFilter) {
        if (_state.value.search.filter == filter) return
        _state.update { it.copy(search = it.search.copy(filter = filter)) }
        val query = _state.value.search.query.trim()
        if (query.isNotEmpty() && _state.value.search.submitted) submitSearch(query)
    }

    /**
     * Scopes the search to one source, or back to Everywhere. A source that is not set up is ignored.
     * With a search on screen it runs again against the new scope.
     */
    fun setSearchSource(source: MusicSearchSource) {
        val current = _state.value.search
        if (current.source == source) return
        if (source !in current.availableSources) return
        _state.update { it.copy(search = it.search.copy(source = source)) }
        val query = _state.value.search.query.trim()
        if (query.isNotEmpty() && _state.value.search.submitted) submitSearch(query)
    }

    /** Works out which sources are set up and drops a scope that no longer is. */
    private fun refreshSearchSources() {
        val available = MusicSearchSources.available(context)
        // A WebDAV server that is set up gets its search index built, or rebuilt once it is a day old.
        if (MusicSearchSource.WEBDAV in available) MusicWebDavIndex.ensureFresh(context)
        _state.update {
            val selected = if (it.search.source in available) it.search.source else MusicSearchSource.EVERYWHERE
            if (it.search.availableSources == available && it.search.source == selected) it
            else it.copy(search = it.search.copy(availableSources = available, source = selected))
        }
    }

    fun loadMoreSearch() {
        val current = _state.value.search
        val token = current.continuation ?: return
        if (current.loading || current.loadingMore) return
        searchMoreJob?.cancel()
        searchMoreJob = viewModelScope.launch {
            _state.update { it.copy(search = it.search.copy(loadingMore = true)) }
            val filter = _state.value.search.filter
            val result = withContext(Dispatchers.IO) {
                YtMusicRepository.searchContinuation(token, filter)
            }
            result.fold(
                onSuccess = { page ->
                    onlineRows = onlineRows + page.rows
                    _state.update {
                        it.copy(
                            search = it.search.copy(
                                loadingMore = false,
                                rows = MusicSearchScope.mergeRows(it.search.addonRows, onlineRows),
                                continuation = page.continuation
                            )
                        )
                    }
                },
                onFailure = {
                    _state.update { it.copy(search = it.search.copy(loadingMore = false)) }
                }
            )
        }
    }

    private fun scheduleSuggestions(value: String) {
        suggestionJob?.cancel()
        if (value.isBlank()) {
            _state.update { it.copy(search = it.search.copy(suggestions = emptyList())) }
            return
        }
        suggestionJob = viewModelScope.launch {
            delay(220L)
            val found = withContext(Dispatchers.IO) {
                runCatching { YtMusicRepository.searchSuggestions(value).getOrNull() }.getOrNull()
            }.orEmpty()
            _state.update {
                if (it.search.query != value) it
                else it.copy(search = it.search.copy(suggestions = found.take(8)))
            }
        }
    }

    // ---- detail ----

    fun openDetail(
        browseId: String,
        title: String,
        subtitle: String,
        thumbnailUrl: String?,
        type: BrowseType
    ) {
        if (browseId.isBlank()) return
        if (browseId.startsWith("account:")) {
            openAccountDetail(browseId, title, subtitle, thumbnailUrl, type)
            return
        }
        if (MusicNavidromeIds.isNavidromeBrowseId(browseId)) {
            openNavidromeDetail(browseId, title, subtitle, thumbnailUrl)
            return
        }
        detailJob?.cancel()
        detailMoreJob?.cancel()
        _state.update {
            it.copy(
                detail = MusicDetailState(
                    open = true,
                    loading = true,
                    browseId = browseId,
                    title = title,
                    subtitle = subtitle,
                    thumbnailUrl = thumbnailUrl,
                    type = type
                )
            )
        }
        detailJob = viewModelScope.launch {
            val isArtist = type == BrowseType.ARTIST || browseId.startsWith("UC")
            val result = withContext(Dispatchers.IO) {
                if (isArtist) {
                    YtMusicRepository.artistPage(browseId).map { page ->
                        MusicDetailState(
                            open = true,
                            loading = false,
                            browseId = browseId,
                            title = title,
                            subtitle = subtitle,
                            thumbnailUrl = page.thumbnailUrl ?: thumbnailUrl,
                            type = BrowseType.ARTIST,
                            songs = page.songs,
                            sections = page.sections
                        )
                    }
                } else {
                    YtMusicRepository.browseSongs(browseId).map { page ->
                        MusicDetailState(
                            open = true,
                            loading = false,
                            browseId = browseId,
                            title = title,
                            subtitle = subtitle,
                            thumbnailUrl = thumbnailUrl,
                            type = type,
                            songs = page.songs,
                            suggested = page.suggested,
                            continuation = page.continuation
                        )
                    }
                }
            }
            result.fold(
                onSuccess = { detail ->
                    android.util.Log.i(TAG, "detail ${detail.browseId}: ${detail.songs.size} songs")
                    _state.update {
                        if (it.detail.browseId != browseId) it
                        else it.copy(detail = detail)
                    }
                },
                onFailure = { error ->
                    _state.update {
                        if (it.detail.browseId != browseId) it
                        else it.copy(
                            detail = it.detail.copy(
                                loading = false,
                                error = error.message ?: "Couldn't open this page."
                            )
                        )
                    }
                }
            )
        }
    }

    /** Opens the album page for a track whose row didn't carry an album id. */
    fun openAlbumByQuery(title: String, artist: String, thumbnailUrl: String?) {
        val query = listOf(title, artist)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .trim()
        if (query.isBlank()) return
        viewModelScope.launch {
            val album = withContext(Dispatchers.IO) {
                runCatching {
                    fun findAlbum(results: List<SearchResult>?) =
                        results?.filterIsInstance<SearchResult.Browse>()
                            ?.firstOrNull { it.item.type == BrowseType.ALBUM }
                    fun songOf(result: SearchResult): Song? = when (result) {
                        is SearchResult.TopTrack -> result.song
                        is SearchResult.Track -> result.song
                        is SearchResult.Browse -> null
                    }

                    // The exact track's row is a better source than an album search: it names
                    // the release the song actually belongs to.
                    val exactSong = YtMusicRepository.search(query, SearchFilter.SONGS)
                        .getOrNull()
                        ?.mapNotNull(::songOf)
                        ?.firstOrNull {
                            it.title.equals(title, ignoreCase = true) &&
                                (artist.isBlank() || it.artist.contains(artist, ignoreCase = true))
                        }
                    val exactAlbumId = exactSong?.albumId?.takeIf { it.isNotBlank() }
                    if (exactAlbumId != null) {
                        BrowseItem(
                            browseId = exactAlbumId,
                            title = exactSong.albumName?.takeIf { it.isNotBlank() } ?: title,
                            subtitle = exactSong.artist,
                            thumbnailUrl = exactSong.thumbnailUrl ?: thumbnailUrl,
                            type = BrowseType.ALBUM
                        )
                    } else {
                        (
                            findAlbum(YtMusicRepository.search(query, SearchFilter.ALBUMS).getOrNull())
                                ?: findAlbum(YtMusicRepository.search(query, SearchFilter.ALL).getOrNull())
                            )?.item
                    }
                }.getOrNull()
            } ?: return@launch
            openDetail(
                browseId = album.browseId,
                title = album.title,
                subtitle = album.subtitle,
                thumbnailUrl = album.thumbnailUrl ?: thumbnailUrl,
                type = BrowseType.ALBUM
            )
        }
    }

    /** Opens the artist page for a track whose row didn't carry a channel id. */
    fun openArtistByQuery(name: String, thumbnailUrl: String?) {
        val query = name.trim()
        if (query.isBlank()) return
        viewModelScope.launch {
            val item = withContext(Dispatchers.IO) {
                runCatching {
                    fun findArtist(results: List<SearchResult>?) =
                        results?.filterIsInstance<SearchResult.Browse>()
                            ?.firstOrNull { it.item.type == BrowseType.ARTIST }

                    findArtist(YtMusicRepository.search(query, SearchFilter.ARTISTS).getOrNull())
                        ?: findArtist(YtMusicRepository.search(query, SearchFilter.ALL).getOrNull())
                }.getOrNull()
            } ?: return@launch
            openDetail(
                browseId = item.item.browseId,
                title = item.item.title,
                subtitle = item.item.subtitle,
                thumbnailUrl = item.item.thumbnailUrl ?: thumbnailUrl,
                type = BrowseType.ARTIST
            )
        }
    }

    private fun openAccountDetail(
        browseId: String,
        title: String,
        subtitle: String,
        thumbnailUrl: String?,
        type: BrowseType
    ) {
        detailJob?.cancel()
        detailMoreJob?.cancel()
        _state.update {
            it.copy(
                detail = MusicDetailState(
                    open = true,
                    loading = true,
                    browseId = browseId,
                    title = title,
                    subtitle = subtitle,
                    thumbnailUrl = thumbnailUrl,
                    type = type
                )
            )
        }
        detailJob = viewModelScope.launch {
            val playlistId = browseId.removePrefix("account:playlist:").takeIf { browseId.startsWith("account:playlist:") }
            val accountId = if (playlistId == null) null else {
                withContext(Dispatchers.IO) { runCatching { MusicAccountRepository.activeAccountId() }.getOrNull() }
            }
            // what was read last time is shown at once, and the fresh list replaces it when it arrives
            var shownSaved = false
            if (playlistId != null) {
                val saved = withContext(Dispatchers.IO) { MusicPlaylistSongsCache.load(context, accountId, playlistId) }
                if (saved != null) {
                    shownSaved = true
                    _state.update {
                        if (it.detail.browseId != browseId) it
                        else it.copy(detail = it.detail.copy(loading = false, songs = saved))
                    }
                }
            }
            val result = withContext(Dispatchers.IO) {
                when {
                    browseId.startsWith("account:playlist:") ->
                        MusicAccountRepository.playlistSongs(
                            browseId.removePrefix("account:playlist:")
                        )
                    browseId.startsWith("account:group:") ->
                        MusicAccountRepository.groupSongs(browseId)
                    else -> Result.failure(IllegalArgumentException("Unknown account shelf"))
                }
            }
            result.fold(
                onSuccess = { songs ->
                    if (playlistId != null) {
                        withContext(Dispatchers.IO) { MusicPlaylistSongsCache.save(context, accountId, playlistId, songs) }
                    }
                    _state.update {
                        if (it.detail.browseId != browseId) it
                        else it.copy(
                            detail = it.detail.copy(loading = false, songs = songs)
                        )
                    }
                },
                onFailure = { error ->
                    // a playlist already shown from the saved copy stays as it is; only an empty page shows the error
                    if (shownSaved) return@fold
                    _state.update {
                        if (it.detail.browseId != browseId) it
                        else it.copy(
                            detail = it.detail.copy(
                                loading = false,
                                error = error.message ?: "Couldn't open this page."
                            )
                        )
                    }
                }
            )
        }
    }

    /**
     * Fills the normal detail page from a Navidrome server: "navidrome:album:<id>" is an album and its
     * songs, "navidrome:artist:<id>" an artist with their top songs and an Albums shelf whose items open
     * the album pages. Cover art URLs are signed the same way song covers are.
     */
    private fun openNavidromeDetail(
        browseId: String,
        title: String,
        subtitle: String,
        thumbnailUrl: String?
    ) {
        val albumId = MusicNavidromeIds.albumIdOf(browseId)
        val artistId = MusicNavidromeIds.artistIdOf(browseId)
        val type = if (artistId != null) BrowseType.ARTIST else BrowseType.ALBUM
        detailJob?.cancel()
        detailMoreJob?.cancel()
        _state.update {
            it.copy(
                detail = MusicDetailState(
                    open = true,
                    loading = true,
                    browseId = browseId,
                    title = title,
                    subtitle = subtitle,
                    thumbnailUrl = thumbnailUrl,
                    type = type
                )
            )
        }
        detailJob = viewModelScope.launch {
            val albumsLabel = runCatching { getString(Res.string.music_search_section_albums) }
                .getOrDefault("Albums")
            val result: Result<MusicDetailState> = withContext(Dispatchers.IO) {
                val config = MusicNavidrome.config.value
                when {
                    albumId != null -> MusicNavidrome.album(albumId).mapCatching { detail ->
                        check(detail.songs.isNotEmpty() || detail.album.name.isNotBlank()) {
                            "Navidrome has no album with that id."
                        }
                        MusicDetailState(
                            open = true,
                            loading = false,
                            browseId = browseId,
                            title = detail.album.name.ifBlank { title },
                            subtitle = MusicNavidromeParser.albumSubtitle(
                                detail.album.artist.ifBlank { subtitle },
                                detail.album.year
                            ),
                            thumbnailUrl = MusicNavidrome.coverUrl(config, detail.album.coverArt) ?: thumbnailUrl,
                            type = BrowseType.ALBUM,
                            songs = detail.songs
                        )
                    }
                    artistId != null -> MusicNavidrome.artist(artistId).map { detail ->
                        val albums = detail.albums.map { album ->
                            ShelfItem(
                                title = album.name.ifBlank { "Unknown album" },
                                subtitle = MusicNavidromeParser.albumSubtitle("", album.year),
                                thumbnailUrl = MusicNavidrome.coverUrl(config, album.coverArt),
                                videoId = null,
                                browseId = MusicNavidromeIds.albumBrowseId(album.id)
                            )
                        }
                        MusicDetailState(
                            open = true,
                            loading = false,
                            browseId = browseId,
                            title = detail.artist.name.ifBlank { title },
                            subtitle = subtitle,
                            thumbnailUrl = MusicNavidrome.coverUrl(config, detail.artist.coverArt)
                                ?: thumbnailUrl,
                            type = BrowseType.ARTIST,
                            songs = detail.topSongs,
                            sections = if (albums.isEmpty()) emptyList() else listOf(HomeShelf(albumsLabel, albums))
                        )
                    }
                    else -> Result.failure(IllegalArgumentException("Unknown Navidrome page"))
                }
            }
            result.fold(
                onSuccess = { detail ->
                    _state.update {
                        if (it.detail.browseId != browseId) it
                        else it.copy(detail = detail)
                    }
                },
                onFailure = { error ->
                    _state.update {
                        if (it.detail.browseId != browseId) it
                        else it.copy(
                            detail = it.detail.copy(
                                loading = false,
                                error = error.message ?: "Couldn't open this page."
                            )
                        )
                    }
                }
            )
        }
    }

    fun loadMoreDetail() {
        val current = _state.value.detail
        if (current.browseId.startsWith("account:") || MusicNavidromeIds.isNavidromeBrowseId(current.browseId)) return
        val token = current.continuation ?: return
        if (current.loading || current.loadingMore || !current.open) return
        detailMoreJob?.cancel()
        detailMoreJob = viewModelScope.launch {
            _state.update { it.copy(detail = it.detail.copy(loadingMore = true)) }
            val result = withContext(Dispatchers.IO) { YtMusicRepository.moreSongs(token) }
            result.fold(
                onSuccess = { page ->
                    _state.update {
                        it.copy(
                            detail = it.detail.copy(
                                loadingMore = false,
                                songs = it.detail.songs + page.songs,
                                continuation = page.continuation
                            )
                        )
                    }
                },
                onFailure = {
                    _state.update { it.copy(detail = it.detail.copy(loadingMore = false)) }
                }
            )
        }
    }

    fun closeDetail() {
        detailJob?.cancel()
        detailMoreJob?.cancel()
        _state.update { it.copy(detail = MusicDetailState()) }
    }

    // ---- explore ----

    fun loadExplore() {
        exploreJob?.cancel()
        exploreJob = viewModelScope.launch {
            _state.update { it.copy(explore = it.explore.copy(loading = true, error = null)) }
            val result = withContext(Dispatchers.IO) { YtMusicRepository.moodAndGenres() }
            result.fold(
                onSuccess = { sections ->
                    _state.update {
                        it.copy(
                            explore = it.explore.copy(
                                loading = false,
                                sections = sections,
                                error = null
                            )
                        )
                    }
                },
                onFailure = { error ->
                    _state.update {
                        it.copy(
                            explore = it.explore.copy(
                                loading = false,
                                error = error.message ?: "Couldn't load Explore."
                            )
                        )
                    }
                }
            )
        }
    }

    fun openMood(mood: MoodGenre) {
        moodJob?.cancel()
        _state.update {
            it.copy(
                explore = it.explore.copy(
                    selected = mood,
                    selectedLoading = true,
                    selectedShelves = emptyList(),
                    selectedError = null
                )
            )
        }
        moodJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                YtMusicRepository.moodGenreShelves(mood.browseId, mood.params)
            }
            result.fold(
                onSuccess = { shelves ->
                    _state.update {
                        if (it.explore.selected?.browseId != mood.browseId) it
                        else it.copy(
                            explore = it.explore.copy(
                                selectedLoading = false,
                                selectedShelves = shelves.filter { shelf -> shelf.items.isNotEmpty() }
                            )
                        )
                    }
                },
                onFailure = { error ->
                    _state.update {
                        if (it.explore.selected?.browseId != mood.browseId) it
                        else it.copy(
                            explore = it.explore.copy(
                                selectedLoading = false,
                                selectedError = error.message ?: "Couldn't open this category."
                            )
                        )
                    }
                }
            )
        }
    }

    fun closeMood() {
        moodJob?.cancel()
        _state.update {
            it.copy(
                explore = it.explore.copy(
                    selected = null,
                    selectedShelves = emptyList(),
                    selectedError = null
                )
            )
        }
    }

    // ---- playback helpers ----

    /** Plays a song card and the rest of the row or list it came from. */
    fun play(items: List<Song>, startIndex: Int) {
        MusicPlayer.playQueue(items, startIndex)
    }

    fun playShelfItem(shelf: HomeShelf, itemIndex: Int) {
        val songs = shelf.items.mapNotNull { item ->
            item.videoId?.let { id ->
                Song(
                    videoId = id,
                    title = item.title,
                    artist = item.subtitle,
                    thumbnailUrl = item.thumbnailUrl,
                    isVideo = item.isVideo
                )
            }
        }
        if (songs.isEmpty()) return
        val clicked = shelf.items.getOrNull(itemIndex) ?: return
        val start = songs.indexOfFirst { it.videoId == clicked.videoId }.coerceAtLeast(0)
        MusicPlayer.playQueue(songs, start)
    }

    /** Plays the whole detail page from [startIndex]. */
    fun playDetail(startIndex: Int) {
        val detail = _state.value.detail
        if (detail.songs.isEmpty()) return
        MusicPlayer.playQueue(detail.songs, startIndex)
    }
}
