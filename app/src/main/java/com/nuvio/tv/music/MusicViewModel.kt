package com.nuvio.tv.music

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.MoodGenre
import com.music.bitchord.data.model.MoodGenreSection
import com.music.bitchord.data.model.SearchFilter
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.Song
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.annotation.StringRes
import com.nuvio.tv.R
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.util.withAppLocale
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** The top tabs of the Music section. Library and Settings join these in a later wave. */
enum class MusicTab(val title: String, @StringRes val titleRes: Int) {
    HOME("Home", R.string.music_tab_home),
    DISCOVER("Discover", R.string.music_tab_discover),
    EXPLORE("Explore", R.string.music_tab_explore),
    LIBRARY("Library", R.string.music_tab_library),
    /** Shown only while a server (Navidrome, Emby or Jellyfin, WebDAV) is connected. */
    SERVERS("Servers", R.string.music_tab_servers),
    LOCAL("Local", R.string.music_tab_local),
    RADIO("Radio", R.string.music_tab_radio),
    SEARCH("Search", R.string.music_tab_search)
}

data class MusicHomeState(
    val loading: Boolean = true,
    val shelves: List<HomeShelf> = emptyList(),
    val error: String? = null,
    val loadingMore: Boolean = false,
    val continuation: String? = null,
    /** True when these shelves came from the signed-in YouTube Music account. */
    val account: Boolean = false,
    /** Local, personal Home/Discover sections built from listening history and the library. */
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
    /** Songs and artists YouTube Music offers while the listener is still typing. */
    val typeahead: List<SearchResult> = emptyList()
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

    /** The promoted card at the head of an unfiltered search, or a sensible fallback. */
    val topResult: SearchResult?
        get() = rows.firstOrNull { it is SearchResult.TopTrack }
            ?: rows.filterIsInstance<SearchResult.Browse>()
                .firstOrNull { it.item.type == BrowseType.ARTIST }
            ?: rows.firstOrNull()

    private val topVideoId: String?
        get() = when (val top = topResult) {
            is SearchResult.TopTrack -> top.song.videoId
            is SearchResult.Track -> top.song.videoId
            else -> null
        }

    private val topBrowseId: String?
        get() = (topResult as? SearchResult.Browse)?.item?.browseId

    val songResults: List<SearchResult.Track>
        get() = rows.filterIsInstance<SearchResult.Track>()
            .filter { !it.song.isVideo && it.song.videoId != topVideoId }

    val videoResults: List<SearchResult.Track>
        get() = rows.filterIsInstance<SearchResult.Track>()
            .filter { it.song.isVideo && it.song.videoId != topVideoId }

    val albumResults: List<SearchResult.Browse>
        get() = rows.filterIsInstance<SearchResult.Browse>()
            .filter { it.item.type == BrowseType.ALBUM && it.item.browseId != topBrowseId }

    val artistResults: List<SearchResult.Browse>
        get() = rows.filterIsInstance<SearchResult.Browse>()
            .filter { it.item.type == BrowseType.ARTIST && it.item.browseId != topBrowseId }

    val playlistResults: List<SearchResult.Browse>
        get() = rows.filterIsInstance<SearchResult.Browse>()
            .filter { it.item.type == BrowseType.PLAYLIST && it.item.browseId != topBrowseId }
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
    /** The artist page's own blurb, when it has one. */
    val description: String = "",
    val suggested: List<Song> = emptyList(),
    val sections: List<HomeShelf> = emptyList(),
    val continuation: String? = null,
    val error: String? = null,
    /** The artist page's follow button, when the signed-in account is offered one. */
    val subscription: com.music.bitchord.data.model.SubscriptionState? = null,
    /** The artist is followed, here or on the account. */
    val followed: Boolean = false
)

data class MusicExploreState(
    val loading: Boolean = true,
    val sections: List<MoodGenreSection> = emptyList(),
    val error: String? = null,
    val selected: MoodGenre? = null,
    val selectedLoading: Boolean = false,
    val selectedShelves: List<HomeShelf> = emptyList(),
    val selectedError: String? = null,
    /** Non-personal new-release and chart shelves shown below the moods. */
    val releases: List<HomeShelf> = emptyList(),
    val charts: List<HomeShelf> = emptyList(),
    val extrasLoading: Boolean = false
)

data class MusicAccountLibraryState(
    val signedIn: Boolean = false,
    val loading: Boolean = false,
    val liked: List<Song> = emptyList(),
    val playlists: List<MusicAccountPlaylist> = emptyList(),
    val artists: List<MusicAccountArtist> = emptyList(),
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

@HiltViewModel
class MusicViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val profileManager: ProfileManager,
) : ViewModel() {
    private companion object {
        const val TAG = "MusicVM"
        const val PLAYLISTS_AHEAD = 12
        const val PLAYLIST_AHEAD_AGE_MS = 12 * 60 * 60 * 1000L
    }

    private fun text(@StringRes id: Int, vararg args: Any): String =
        context.withAppLocale().getString(id, *args)

    private val _state = MutableStateFlow(MusicUiState())
    val state: StateFlow<MusicUiState> = _state.asStateFlow()

    private var homeJob: Job? = null
    private var homeMoreJob: Job? = null
    private var searchJob: Job? = null
    private var curationJob: Job? = null
    private var curationAgain = false
    private var searchMoreJob: Job? = null
    private var addonSearchJob: Job? = null
    private var suggestionJob: Job? = null
    private var detailJob: Job? = null
    private var detailMoreJob: Job? = null
    private var exploreJob: Job? = null
    private var moodJob: Job? = null
    private var accountJob: Job? = null
    private var aheadJob: Job? = null
    private var playlistReloadJob: Job? = null
    /** The account the library on screen belongs to (see [MusicAccountRepository.accountKey]). */
    private var libraryAccount: String? = null

    init {
        MusicAccountRepository.init(context)
        MusicAddonRegistry.init(context)
        MusicHomeRows.init(context)
        viewModelScope.launch {
            profileManager.activeProfileId.collectLatest { MusicHomeRows.useProfile(it) }
        }
        viewModelScope.launch {
            _state.map { it.accountLibrary.signedIn to it.accountLibrary.playlists }.distinctUntilChanged()
                .collect { (signedIn, playlists) -> MusicAccountPlaylists.show(signedIn, playlists) }
        }
        viewModelScope.launch { MusicAccountPlaylists.changes.collect(::onAccountPlaylistChange) }
        // Before the Library is opened, so an album saved from Home is kept too.
        viewModelScope.launch(Dispatchers.IO) { MusicSaved.init(context) }
        MusicAccountData.init(context)
        viewModelScope.launch { MusicAccountData.slot.drop(1).collect { showAccount() } }
        viewModelScope.launch {
            showSavedFeed()
            loadHome()
        }
        // Likes and playlist edits change the taste fingerprint. Rebuild quietly while
        // the personal tabs are open; recents are left out so playback does not churn it.
        viewModelScope.launch {
            MusicPlayer.init(context)
            watchLikedVersions()
            combine(MusicLibrary.liked, MusicLibrary.playlists, MusicSettings.hideKidsMusic) { liked, playlists, kids ->
                Triple(liked.size, playlists.size, kids)
            }.distinctUntilChanged().collectLatest {
                delay(2_000L)
                if (_state.value.tab == MusicTab.HOME || _state.value.tab == MusicTab.DISCOVER) {
                    loadCuration()
                }
            }
        }
    }

    /** Shows this account's last feed at once; the network refresh replaces it when it arrives. */
    private suspend fun showSavedFeed() {
        val slot = MusicAccountData.slot.value
        val cached = withContext(Dispatchers.IO) { MusicFeedCache.load(context, slot) }
        if (slot != MusicAccountData.slot.value) return
        if (cached != null) {
            _state.update {
                it.copy(
                    home = it.home.copy(
                        shelves = cached.home,
                        loading = cached.home.isEmpty(),
                        account = cached.account
                    ),
                    explore = it.explore.copy(
                        sections = cached.explore,
                        releases = cached.releases,
                        charts = cached.charts,
                        loading = cached.explore.isEmpty()
                    )
                )
            }
        }
    }

    /** Another YouTube account is in use: nothing recommended or opened for the last one stays on screen. */
    private suspend fun showAccount() {
        curationJob?.cancel()
        curationAgain = false
        homeJob?.cancel()
        homeMoreJob?.cancel()
        closeDetail()
        _state.update { it.copy(home = MusicHomeState(loading = true)) }
        showSavedFeed()
        loadHome()
    }

    /** Finds the song behind each liked music video, a few at a time, whenever the likes change. */
    private fun watchLikedVersions() {
        viewModelScope.launch {
            combine(
                MusicLibrary.liked,
                _state.map { it.accountLibrary.liked }.distinctUntilChanged(),
                MusicSettings.preferSongVersions
            ) { liked, accountLiked, _ -> accountLiked + liked.map { it.toSong() } }
                .collectLatest {
                    delay(3_000L)
                    MusicLikedVersions.run(context, it)
                }
        }
    }

    private fun friendlyMusicError(error: Throwable?, fallback: String): String {
        val raw = error?.message.orEmpty()
        val lower = raw.lowercase()
        return when {
            raw.contains("403") || lower.contains("automated queries") ||
                raw.contains("<html", ignoreCase = true) || lower.contains("unusual traffic") ->
                text(R.string.music_error_limiting)
            raw.isBlank() -> fallback
            else -> raw
        }
    }

    // ---- tabs ----

    fun selectTab(tab: MusicTab) {
        if (_state.value.tab == tab) return
        _state.update { it.copy(tab = tab) }
        when (tab) {
            MusicTab.HOME -> if (_state.value.home.shelves.isEmpty() && _state.value.home.error == null) {
                loadHome()
            } else {
                // Cache/fingerprint check: rebuild only when likes, playlists or seeds changed.
                loadCuration()
            }
            MusicTab.DISCOVER -> if (_state.value.home.curation.isEmpty &&
                !_state.value.home.curationLoading
            ) {
                loadHome()
            } else {
                loadCuration()
            }
            MusicTab.EXPLORE -> if (_state.value.explore.sections.isEmpty() &&
                _state.value.explore.error == null
            ) {
                loadExplore()
            }
            MusicTab.SEARCH -> Unit
            MusicTab.LIBRARY -> loadAccountLibrary()
            MusicTab.LOCAL, MusicTab.RADIO -> Unit
            MusicTab.SERVERS -> Unit
        }
    }

    // ---- home ----

    /**
     * The personal Home/Discover shelves. The cached copy is shown immediately; the
     * network build runs behind it and never blanks the screen on failure.
     */
    private fun loadCuration() {
        if (curationJob?.isActive == true) {
            // Looked at once the running build is done, so a long import cannot keep Home waiting.
            curationAgain = true
            return
        }
        curationAgain = false
        curationJob = viewModelScope.launch {
            refreshCuration()
            while (curationAgain) {
                curationAgain = false
                refreshCuration()
            }
        }
    }

    private suspend fun refreshCuration() {
        MusicPlayer.init(context)
        val slot = MusicAccountData.slot.value
        // A file read and a parse, so off the main thread.
        val cached = withContext(Dispatchers.IO) { MusicCurator.loadCached(context) }
        if (cached != null) {
            _state.update { it.copy(home = it.home.copy(curation = cached.withoutKids())) }
        }
        if (slot != MusicAccountData.slot.value) return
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
        // Grown from the last account's music while another came into use.
        if (slot != MusicAccountData.slot.value) return
        if (built != null && (!built.isEmpty || cached == null)) {
            withContext(Dispatchers.IO) { MusicCurator.save(context, built, slot) }
            if (slot != MusicAccountData.slot.value) return
            _state.update {
                it.copy(home = it.home.copy(curation = built.withoutKids(), curationLoading = false))
            }
        } else {
            // Throttled or empty build: keep the last good curation on screen.
            _state.update { it.copy(home = it.home.copy(curationLoading = false)) }
        }
    }

    fun loadHome() {
        loadCuration()
        homeJob?.cancel()
        val slot = MusicAccountData.slot.value
        homeJob = viewModelScope.launch {
            _state.update { it.copy(home = it.home.copy(loading = true, error = null)) }
            val signedIn = MusicAccountRepository.isSignedIn()
            val personal = if (signedIn) {
                withContext(Dispatchers.IO) {
                    runCatching { MusicAccountRepository.home() }.getOrNull()
                }?.getOrNull()?.takeIf { it.isNotEmpty() }
            } else {
                null
            }
            // The account changed under this read; the new one's Home is loading on its own.
            if (slot != MusicAccountData.slot.value) return@launch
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
                persistFeedCache()
                return@launch
            }
            val result = withContext(Dispatchers.IO) { YtMusicRepository.home() }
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
                    persistFeedCache()
                },
                onFailure = { error ->
                    _state.update {
                        it.copy(
                            home = it.home.copy(
                                loading = false,
                                error = friendlyMusicError(error, text(R.string.music_error_load)),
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

    /** Reloads both halves after a sign-in, sign-out or account switch. */
    fun reloadForAccount() {
        accountJob?.cancel()
        aheadJob?.cancel()
        playlistReloadJob?.cancel()
        viewModelScope.launch {
            // Whose music this is comes first: the likes, history and queue here change hands with it.
            withContext(Dispatchers.IO) {
                MusicAccountRepository.invalidate()
                MusicAccountRepository.noteAccount()
            }
            loadHome()
            loadAccountLibrary()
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
            aheadJob?.cancel()
            libraryAccount = null
            viewModelScope.launch(Dispatchers.IO) {
                MusicAccountRepository.noteAccount()
            }
            _state.update {
                it.copy(accountLibrary = MusicAccountLibraryState(signedIn = false))
            }
            return
        }
        accountJob?.cancel()
        accountJob = viewModelScope.launch {
            // The last copy for this account shows at once; another account's never stays on screen.
            val (account, saved) = withContext(Dispatchers.IO) {
                MusicAccountRepository.noteAccount()
                val key = MusicAccountRepository.accountKey(context)
                key to if (key == libraryAccount) null else MusicPageCache.loadLibrary(context, key)
            }
            val slot = MusicAccountData.slot.value
            val switched = account != libraryAccount
            libraryAccount = account
            _state.update {
                val shown = if (switched) {
                    MusicAccountLibraryState(
                        liked = saved?.liked.orEmpty(),
                        playlists = saved?.playlists.orEmpty(),
                        artists = saved?.artists.orEmpty()
                    )
                } else {
                    it.accountLibrary
                }
                it.copy(accountLibrary = shown.copy(signedIn = true, loading = true, error = null))
            }
            val result = withContext(Dispatchers.IO) {
                MusicAccountRepository.library().onSuccess {
                    if (MusicAccountData.slot.value == slot) MusicPageCache.saveLibrary(context, account, it)
                }
            }
            // Read across an account switch: the lists may be the other account's, which has its own read coming.
            if (MusicAccountData.slot.value != slot) return@launch
            result.fold(
                onSuccess = { library ->
                    _state.update {
                        it.copy(
                            accountLibrary = MusicAccountLibraryState(
                                signedIn = true,
                                loading = false,
                                liked = library.liked,
                                playlists = library.playlists,
                                artists = library.artists
                            )
                        )
                    }
                    savePlaylistsAhead(account, library.playlists)
                },
                onFailure = { error ->
                    _state.update {
                        it.copy(
                            accountLibrary = it.accountLibrary.copy(
                                loading = false,
                                error = friendlyMusicError(error, text(R.string.music_error_library))
                            )
                        )
                    }
                }
            )
        }
    }

    /** Puts a change YouTube accepted on screen, then reads the lists again once YouTube shows it too. */
    private fun onAccountPlaylistChange(change: MusicAccountPlaylists.Change) {
        when (change) {
            is MusicAccountPlaylists.Change.Renamed -> _state.update { state ->
                state.copy(
                    accountLibrary = state.accountLibrary.copy(
                        playlists = state.accountLibrary.playlists.map {
                            if (it.id == change.id) it.copy(title = change.name) else it
                        }
                    ),
                    detail = if (state.detail.browseId == "account:playlist:${change.id}") {
                        state.detail.copy(title = change.name)
                    } else {
                        state.detail
                    }
                )
            }
            is MusicAccountPlaylists.Change.Deleted -> {
                if (_state.value.detail.browseId == "account:playlist:${change.id}") closeDetail()
                _state.update { state ->
                    state.copy(
                        accountLibrary = state.accountLibrary.copy(
                            playlists = state.accountLibrary.playlists.filterNot { it.id == change.id }
                        )
                    )
                }
            }
            is MusicAccountPlaylists.Change.SongRemoved -> _state.update { state ->
                if (state.detail.browseId != "account:playlist:${change.id}") state
                else state.copy(
                    detail = state.detail.copy(songs = state.detail.songs.filterNot { it.videoId == change.videoId })
                )
            }
            MusicAccountPlaylists.Change.Added -> Unit
        }
        viewModelScope.launch(Dispatchers.IO) {
            // The saved copies change with it, so a playlist opened next does not start from the old one.
            val account = MusicAccountRepository.accountKey(context)
            val open = _state.value.detail
            if (change is MusicAccountPlaylists.Change.SongRemoved && open.browseId == "account:playlist:${change.id}") {
                MusicPageCache.savePage(context, account, open)
            }
            val library = _state.value.accountLibrary
            MusicPageCache.saveLibrary(
                context, account,
                MusicAccountRepository.Library(library.liked, library.playlists, library.artists)
            )
        }
        playlistReloadJob?.cancel()
        playlistReloadJob = viewModelScope.launch {
            delay(4_000L)
            refreshAccountLibrary()
        }
    }

    /** Reads the songs of playlists not opened lately in the background, so opening one doesn't wait for them. */
    private fun savePlaylistsAhead(account: String, playlists: List<MusicAccountPlaylist>) {
        aheadJob?.cancel()
        val slot = MusicAccountData.slot.value
        aheadJob = viewModelScope.launch(Dispatchers.IO) {
            delay(3_000L)
            playlists.take(PLAYLISTS_AHEAD).forEach { playlist ->
                val browseId = "account:playlist:${playlist.id}"
                val age = System.currentTimeMillis() - MusicPageCache.pageSavedAt(context, account, browseId)
                if (age < PLAYLIST_AHEAD_AGE_MS) return@forEach
                // A song on its way to playing comes first.
                while (MusicPlayer.state.value.isBuffering) delay(500L)
                val songs = MusicAccountRepository.playlistSongs(playlist.id).getOrNull().orEmpty()
                if (!isActive || MusicAccountData.slot.value != slot) return@launch
                MusicPageCache.savePage(
                    context, account,
                    MusicDetailState(
                        browseId = browseId,
                        title = playlist.title,
                        subtitle = text(R.string.music_screen_youtube_account),
                        thumbnailUrl = playlist.thumbnailUrl,
                        type = BrowseType.PLAYLIST,
                        songs = songs
                    )
                )
                delay(500L)
            }
        }
    }

    // ---- search ----

    fun onSearchQueryChanged(value: String) {
        _state.update { it.copy(search = it.search.copy(query = value, submitted = false)) }
        scheduleSuggestions(value)
    }

    fun submitSearch(query: String = _state.value.search.query) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            addonSearchJob?.cancel()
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
        _state.update {
            it.copy(
                search = it.search.copy(
                    query = trimmed,
                    submitted = true,
                    loading = true,
                    rows = emptyList(),
                    addonRows = emptyList(),
                    continuation = null,
                    error = null,
                    suggestions = emptyList()
                )
            )
        }
        searchAddons(trimmed, _state.value.search.filter)
        searchJob = viewModelScope.launch {
            val filter = _state.value.search.filter
            val result = withContext(Dispatchers.IO) {
                YtMusicRepository.searchPage(trimmed, filter)
            }
            result.fold(
                onSuccess = { page ->
                    android.util.Log.i(TAG, "search '$trimmed': ${page.rows.size} rows")
                    _state.update {
                        if (it.search.query != trimmed || it.search.filter != filter) it
                        else it.copy(
                            search = it.search.copy(
                                loading = false,
                                rows = it.search.addonRows + page.rows,
                                continuation = page.continuation,
                                error = null
                            )
                        )
                    }
                },
                onFailure = { error ->
                    _state.update {
                        if (it.search.query != trimmed || it.search.filter != filter) it
                        else it.copy(
                            search = it.search.copy(
                                loading = false,
                                error = friendlyMusicError(error, text(R.string.music_error_search))
                            )
                        )
                    }
                }
            )
        }
    }

    /**
     * Addon results arrive independently of YouTube's, so a slow addon never delays the normal
     * catalogue. Only songs and the combined view ask for them; albums and artists are YouTube-only.
     */
    private fun searchAddons(query: String, filter: SearchFilter) {
        if (filter != SearchFilter.ALL && filter != SearchFilter.SONGS) return
        if (MusicAddonRegistry.configs.value.none { it.enabled }) return
        addonSearchJob = viewModelScope.launch {
            val hits = withContext(Dispatchers.IO) { MusicAddonRegistry.search(query) }
            val rows = hits.map { SearchResult.Track(it.track.toSong(it.config)) }
            _state.update { current ->
                if (current.search.query != query || current.search.filter != filter) current
                else {
                    val old = current.search.addonRows
                    val youtubeRows = current.search.rows.filterNot { row -> old.any { it == row } }
                    current.copy(
                        search = current.search.copy(
                            addonRows = rows,
                            rows = rows + youtubeRows
                        )
                    )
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
                    _state.update {
                        it.copy(
                            search = it.search.copy(
                                loadingMore = false,
                                rows = it.search.rows + page.rows,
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
            _state.update {
                it.copy(search = it.search.copy(suggestions = emptyList(), typeahead = emptyList()))
            }
            return
        }
        suggestionJob = viewModelScope.launch {
            delay(220L)
            val (found, quick) = withContext(Dispatchers.IO) {
                val suggestions = runCatching {
                    YtMusicRepository.searchSuggestions(value).getOrNull()
                }.getOrNull().orEmpty()
                val typeahead = runCatching {
                    YtMusicRepository.searchTypeahead(value).getOrNull()?.rows
                }.getOrNull().orEmpty()
                suggestions to typeahead
            }
            _state.update {
                if (it.search.query != value) it
                else it.copy(
                    search = it.search.copy(
                        suggestions = found.take(8),
                        typeahead = quick.take(6)
                    )
                )
            }
        }
    }

    // ---- detail ----

    /** Follows or unfollows the artist on the open page. It is kept here either way, and told to the account when signed in. */
    fun toggleFollow() {
        val page = _state.value.detail
        if (page.type != BrowseType.ARTIST || page.browseId.isBlank()) return
        val following = !page.followed
        val channelId = page.subscription?.channelId?.takeIf { it.isNotBlank() } ?: page.browseId
        MusicSaved.init(context)
        MusicSaved.setFollowed(page.browseId, page.title, page.thumbnailUrl, following)
        if (channelId != page.browseId && !following) MusicSaved.setFollowed(channelId, page.title, null, false)
        _state.update { it.copy(detail = it.detail.copy(followed = following)) }
        viewModelScope.launch {
            val told = withContext(Dispatchers.IO) {
                MusicAccountRepository.isSignedIn() && MusicAccountRepository.setFollowing(channelId, following).isSuccess
            }
            // The Library tab's followed artists change with it.
            if (told) refreshAccountLibrary()
        }
    }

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
            val account = if (isArtist) "" else showSavedPage(browseId)
            val result = withContext(Dispatchers.IO) {
                if (isArtist) {
                    YtMusicRepository.artistPage(browseId).map { page ->
                        MusicDetailState(
                            open = true,
                            loading = false,
                            browseId = browseId,
                            title = title,
                            subtitle = page.monthlyListenerCount?.takeIf { it.isNotBlank() } ?: subtitle,
                            thumbnailUrl = page.thumbnailUrl ?: thumbnailUrl,
                            type = BrowseType.ARTIST,
                            songs = page.songs,
                            sections = page.sections,
                            description = page.description.orEmpty(),
                            subscription = page.subscription,
                            // The page is fetched signed out, so it always says "not followed".
                            followed = MusicSaved.isFollowed(browseId) || MusicAccountRepository.isFollowed(
                                _state.value.accountLibrary.artists, page.subscription?.channelId, browseId, title
                            )
                        )
                    }
                } else {
                    YtMusicRepository.browseSongs(browseId).map { page ->
                        MusicDetailState(
                            open = true,
                            loading = false,
                            browseId = browseId,
                            // The page's own header is more accurate than the card that opened
                            // it: a tapped album link arrives with only a browse id, and a
                            // playlist card can carry a preview track's title.
                            title = page.header?.title?.takeIf { it.isNotBlank() } ?: title,
                            subtitle = page.header?.subtitle?.takeIf { it.isNotBlank() }
                                ?: subtitle,
                            thumbnailUrl = page.header?.thumbnailUrl ?: thumbnailUrl,
                            type = type,
                            songs = page.songs,
                            description = page.description.orEmpty(),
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
                    if (!isArtist) withContext(Dispatchers.IO) { MusicPageCache.savePage(context, account, detail) }
                },
                onFailure = { error ->
                    _state.update {
                        if (it.detail.browseId != browseId) it
                        else it.copy(
                            detail = it.detail.copy(
                                loading = false,
                                // A saved copy on screen is still good to play.
                                error = if (it.detail.songs.isNotEmpty()) null
                                else friendlyMusicError(error, text(R.string.music_error_page))
                            )
                        )
                    }
                }
            )
        }
    }

    /** Puts the saved copy of a page on screen while the fresh one loads. Returns whose copy it is. */
    private suspend fun showSavedPage(browseId: String): String {
        val (account, saved) = withContext(Dispatchers.IO) {
            val key = MusicAccountRepository.accountKey(context)
            key to MusicPageCache.loadPage(context, key, browseId)
        }
        if (saved != null) {
            _state.update {
                if (it.detail.browseId != browseId) it
                else it.copy(
                    detail = saved.copy(
                        title = saved.title.ifBlank { it.detail.title },
                        subtitle = saved.subtitle.ifBlank { it.detail.subtitle },
                        thumbnailUrl = saved.thumbnailUrl ?: it.detail.thumbnailUrl,
                        type = it.detail.type
                    )
                )
            }
        }
        return account
    }

    /**
     * Opens [song]'s artist page. Rows from Home and some playlists carry no channel id, so
     * the name is looked up (exact match only) before giving up. [onOpened] runs when the
     * page really opens, so the caller can close Now Playing without leaving a dead screen
     * when no artist page exists.
     */
    fun openArtist(song: Song, onOpened: () -> Unit = {}) {
        val name = song.artist.trim()
        if (name.isEmpty()) return
        val direct = song.artistId?.takeIf { it.isNotBlank() }
            ?: song.artists.firstOrNull { it.name.equals(name, ignoreCase = true) }
                ?.browseId?.takeIf { it.isNotBlank() }
        if (direct != null) {
            openDetail(
                browseId = direct,
                title = name,
                subtitle = text(R.string.music_p2_artist),
                thumbnailUrl = song.thumbnailUrl,
                type = BrowseType.ARTIST
            )
            onOpened()
            return
        }
        viewModelScope.launch {
            val id = withContext(Dispatchers.IO) {
                runCatching { YtMusicRepository.findArtistPageId(name) }
                    .getOrNull()?.getOrNull()
            }
            if (!id.isNullOrBlank()) {
                openDetail(
                    browseId = id,
                    title = name,
                    subtitle = text(R.string.music_p2_artist),
                    thumbnailUrl = song.thumbnailUrl,
                    type = BrowseType.ARTIST
                )
                onOpened()
            }
        }
    }

    /** Opens [song]'s album page, looking the link up when the row didn't carry one. */
    fun openAlbum(song: Song, onOpened: () -> Unit = {}) {
        if (song.localUri != null) return
        val direct = song.albumId?.takeIf { it.isNotBlank() }
        if (direct != null) {
            openDetail(
                browseId = direct,
                title = song.albumName?.takeIf { it.isNotBlank() } ?: text(R.string.music_p2_album),
                subtitle = song.artist,
                thumbnailUrl = song.thumbnailUrl,
                type = BrowseType.ALBUM
            )
            onOpened()
            return
        }
        viewModelScope.launch {
            val full = withContext(Dispatchers.IO) {
                runCatching { YtMusicRepository.trackLinks(song.videoId) }
                    .getOrNull()?.getOrNull()
            }
            val id = full?.albumId?.takeIf { it.isNotBlank() } ?: return@launch
            openDetail(
                browseId = id,
                title = full.albumName?.takeIf { it.isNotBlank() } ?: text(R.string.music_p2_album),
                subtitle = song.artist,
                thumbnailUrl = song.thumbnailUrl,
                type = BrowseType.ALBUM
            )
            onOpened()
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
            val account = showSavedPage(browseId)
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
                    _state.update {
                        if (it.detail.browseId != browseId) it
                        else it.copy(
                            detail = it.detail.copy(loading = false, songs = songs)
                        )
                    }
                    val page = _state.value.detail.takeIf { it.browseId == browseId }
                    if (page != null) withContext(Dispatchers.IO) { MusicPageCache.savePage(context, account, page) }
                },
                onFailure = { error ->
                    _state.update {
                        if (it.detail.browseId != browseId) it
                        else it.copy(
                            detail = it.detail.copy(
                                loading = false,
                                error = if (it.detail.songs.isNotEmpty()) null
                                else friendlyMusicError(error, text(R.string.music_error_page))
                            )
                        )
                    }
                }
            )
        }
    }

    fun loadMoreDetail() {
        val current = _state.value.detail
        if (current.browseId.startsWith("account:")) return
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
            _state.update {
                it.copy(
                    explore = it.explore.copy(
                        loading = true,
                        extrasLoading = true,
                        error = null
                    )
                )
            }
            val (result, releases, charts) = withContext(Dispatchers.IO) {
                coroutineScope {
                    val moods = async { YtMusicRepository.moodAndGenres() }
                    val newReleases = async { YtMusicRepository.newReleases().getOrNull().orEmpty() }
                    val chartShelves = async { YtMusicRepository.charts().getOrNull().orEmpty() }
                    Triple(moods.await(), newReleases.await(), chartShelves.await())
                }
            }
            result.fold(
                onSuccess = { sections ->
                    _state.update {
                        it.copy(
                            explore = it.explore.copy(
                                loading = false,
                                extrasLoading = false,
                                sections = sections,
                                releases = releases,
                                charts = charts,
                                error = null
                            )
                        )
                    }
                    persistFeedCache()
                },
                onFailure = { error ->
                    _state.update {
                        it.copy(
                            explore = it.explore.copy(
                                loading = false,
                                extrasLoading = false,
                                releases = releases,
                                charts = charts,
                                error = if (releases.isEmpty() && charts.isEmpty()) {
                                    friendlyMusicError(error, text(R.string.music_error_explore))
                                } else {
                                    null
                                }
                            )
                        )
                    }
                    if (releases.isNotEmpty() || charts.isNotEmpty()) persistFeedCache()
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
                                selectedError = friendlyMusicError(error, text(R.string.music_error_category))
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
    private fun persistFeedCache() {
        val state = _state.value
        val slot = MusicAccountData.slot.value
        viewModelScope.launch(Dispatchers.IO) {
            MusicFeedCache.save(
                context = context,
                home = state.home.shelves,
                explore = state.explore.sections,
                account = state.home.account,
                releases = state.explore.releases,
                charts = state.explore.charts,
                slot = slot
            )
        }
    }

}
