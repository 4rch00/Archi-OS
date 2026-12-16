package com.nuvio.tv.ui.screens.curio

import android.util.Log
import com.nuvio.tv.BuildConfig
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.curio.CurioDeck
import com.nuvio.tv.core.curio.CurioDeckBuilder
import com.nuvio.tv.core.curio.CurioFilter
import com.nuvio.tv.core.curio.CurioGenreCatalogs
import com.nuvio.tv.core.curio.CurioKind
import com.nuvio.tv.core.curio.CurioMood
import com.nuvio.tv.core.curio.CurioReaction
import com.nuvio.tv.core.curio.CurioStore
import com.nuvio.tv.core.curio.curioRatedHistory
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.repository.parseContentIds
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.LibraryEntryInput
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.repository.LibraryRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import javax.inject.Inject
import kotlin.random.Random

/** Share of a title that must be watched before Curio counts it as taste, so credits can be skipped. */
private const val CURIO_TASTE_THRESHOLD = 0.8f

/**
 * How long focus must rest on a title before its trailer is looked up. Kept long so that moving through
 * posters, or switching mood, does not start a trailer for every title passed on the way.
 */
private const val TRAILER_FOCUS_DELAY_MS = 3500L

/** Log tag for the Curio trailer path, so its stages can be read from logcat. */
private const val TRAILER_LOG = "CurioTrailer"

/** Log tag for the Curio action buttons: library, watched and rating. */
private const val TAG = "CurioActions"

/** What the Curio page is showing right now. */
data class CurioUiState(
    val loading: Boolean = true,
    val deck: CurioDeck = CurioDeck(),
    val kind: CurioKind? = null,
    val mood: CurioMood = CurioMood.ForYou,
    /** Documentary or anime, or null. Choosing one replaces the type, so only one chip is ever selected. */
    val filter: CurioFilter? = null,
    val emptyReason: EmptyReason? = null,
    /** Whether the focused title is in the library. */
    val inLibrary: Boolean = false,
    /** Whether the focused title is already marked watched. */
    val focusedWatched: Boolean = false,
    /** A title logo from TMDB for a title the catalogue has none for: the title it is for, and the image. */
    val focusedLogo: Pair<String, String>? = null,
    /** MDBList ratings (Rotten Tomatoes, Popcornmeter, Metacritic and more) for the focused title, when set up. */
    val focusedRatings: Pair<String, com.nuvio.tv.domain.model.MDBListRatings>? = null,
    /** The rating the viewer has given the focused title, if any, so the Rate button can show it. */
    val focusedReaction: CurioReaction? = null,
    /** TMDB's full HD backdrop for the focused anime title, the same art the Home hero uses. */
    val focusedBackdrop: Pair<String, String>? = null,
) {
    enum class EmptyReason { NO_HISTORY, NO_MATCHES }

    /** The rows the page draws; the type filter is applied here, at draw time. */
    val rows get() = deck.rowsFor(kind)
}

/**
 * The Curio page.
 *
 * The deck is computed here rather than shared with Home, so changing a mood does not push work
 * back into Home's state. The engine is pure and cheap, and both read the same already-loaded
 * catalogs.
 */
@HiltViewModel
class CurioViewModel @Inject constructor(
    private val store: CurioStore,
    private val watchProgressRepository: com.nuvio.tv.domain.repository.WatchProgressRepository,
    private val catalogFeed: com.nuvio.tv.core.curio.CurioCatalogFeed,
    private val trailerService: com.nuvio.tv.data.trailer.TrailerService,
    private val tmdbService: com.nuvio.tv.core.tmdb.TmdbService,
    private val profileManager: ProfileManager,
    private val genreCatalogs: CurioGenreCatalogs,
    private val kitsuTmdb: com.nuvio.tv.core.curio.CurioKitsuTmdb,
    private val tmdbRecommendations: com.nuvio.tv.core.curio.CurioTmdbRecommendations,
    private val libraryRepository: LibraryRepository,
    private val moodLists: com.nuvio.tv.core.curio.CurioMoodLists,
    private val tmdbApi: com.nuvio.tv.data.remote.api.TmdbApi,
    private val mdbList: com.nuvio.tv.data.repository.MDBListRepository,
    @dagger.hilt.android.qualifiers.ApplicationContext private val appContext: android.content.Context,
) : ViewModel() {

    private val _uiState = MutableStateFlow(CurioUiState())
    val uiState: StateFlow<CurioUiState> = _uiState.asStateFlow()

    private val _trailer = MutableStateFlow<com.nuvio.tv.data.trailer.TrailerPlaybackSource?>(null)
    /** The focused title's trailer, or null while it is loading or there is none. */
    val trailer: StateFlow<com.nuvio.tv.data.trailer.TrailerPlaybackSource?> = _trailer.asStateFlow()
    /** Whether Curio's trailers play muted, from Curio settings. */
    val trailersMuted: StateFlow<Boolean> = store.trailersMuted
    private var trailerJob: Job? = null
    /** True once a history load has completed, so rebuilds before that wait instead of showing empty. */
    @Volatile private var historyLoaded = false
    private var libraryJob: Job? = null
    private var logoJob: Job? = null
    private val logoCache = HashMap<String, String>()
    private var backdropJob: Job? = null
    private val backdropCache = HashMap<String, String>()
    private var ratingsJob: Job? = null
    private val ratingsCache = HashMap<String, com.nuvio.tv.domain.model.MDBListRatings>()

    /** MDBList's ratings for a title, or null when MDBList is off, has no key, or has nothing for it. */
    private suspend fun fetchRatings(item: MetaPreview): com.nuvio.tv.domain.model.MDBListRatings? = try {
        val meta = com.nuvio.tv.domain.model.Meta(
            id = item.id,
            type = item.type,
            name = item.name,
            poster = item.poster,
            posterShape = item.posterShape,
            background = item.background,
            logo = item.logo,
            description = item.description,
            releaseInfo = item.releaseInfo,
            imdbRating = item.imdbRating,
            genres = item.genres,
            runtime = null,
            director = emptyList(),
            cast = emptyList(),
            videos = emptyList(),
            country = null,
            awards = null,
            language = null,
            links = emptyList(),
        )
        mdbList.getRatingsForMeta(meta, fallbackItemId = item.id, fallbackItemType = item.apiType)?.ratings
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    /** The TMDB id for a title. Kitsu anime go through their TheTVDB mapping, as the trailer lookup does. */
    private suspend fun tmdbIdOf(item: MetaPreview): Int? {
        val series = item.apiType != "movie"
        return if (item.id.startsWith("kitsu:")) {
            kitsuTmdb.tmdbIdFor(item.id.removePrefix("kitsu:"), item.apiType)?.toIntOrNull()
        } else {
            tmdbService.ensureTmdbId(item.id, if (series) "series" else "movie")?.toIntOrNull()
        }
    }

    /** TMDB's backdrop for an anime title at full HD width, the same art the Home hero uses. */
    private suspend fun fetchBackdrop(item: MetaPreview): String? = try {
        val tmdbId = tmdbIdOf(item) ?: return null
        val key = BuildConfig.TMDB_API_KEY
        if (key.isBlank()) return null
        val series = item.apiType != "movie"
        val response = if (series) tmdbApi.getTvImages(tmdbId, key) else tmdbApi.getMovieImages(tmdbId, key)
        val backdrops = response.body()?.backdrops.orEmpty()
        val pick = backdrops.firstOrNull { it.iso6391 == null || it.iso6391 == "en" } ?: backdrops.firstOrNull()
        pick?.filePath?.let { "https://image.tmdb.org/t/p/w1280$it" }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    /** TMDB's logo for a title, English first, or null when TMDB has none. */
    private suspend fun fetchLogo(item: MetaPreview): String? = try {
        val series = item.apiType != "movie"
        val tmdbId = tmdbIdOf(item) ?: return null
        val key = BuildConfig.TMDB_API_KEY
        if (key.isBlank()) return null
        val response = if (series) tmdbApi.getTvImages(tmdbId, key) else tmdbApi.getMovieImages(tmdbId, key)
        val logos = response.body()?.logos.orEmpty()
        val pick = logos.firstOrNull { it.iso6391 == "en" } ?: logos.firstOrNull()
        pick?.filePath?.let { "https://image.tmdb.org/t/p/w500$it" }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    /**
     * Starts the trailer for the focused title after a short pause, so skipping across posters
     * does not start a lookup for each one. Moving focus cancels the wait and clears the old trailer.
     */
    fun focusTitle(item: MetaPreview) {
        trailerJob?.cancel()
        _trailer.value = null
        // The action buttons follow the focused title: its library membership and whether it is watched.
        libraryJob?.cancel()
        libraryJob = viewModelScope.launch {
            libraryRepository.isInLibrary(itemId = item.id, itemType = item.apiType)
                .distinctUntilChanged()
                .collect { inLibrary -> _uiState.value = _uiState.value.copy(inLibrary = inLibrary) }
        }
        _uiState.value = _uiState.value.copy(
            focusedWatched = CurioDeckBuilder.keyOf(item)?.let { it in watchedKeys } ?: false,
            focusedReaction = reactionOf(item),
        )
        // Anime gets the Home hero's full HD art from TMDB, kept per title for the session.
        if (item.id.startsWith("kitsu:")) {
            backdropJob?.cancel()
            val cachedBackdrop = backdropCache[item.id]
            if (cachedBackdrop != null) {
                _uiState.value = _uiState.value.copy(focusedBackdrop = item.id to cachedBackdrop)
            } else {
                backdropJob = viewModelScope.launch {
                    val url = fetchBackdrop(item)
                    if (url != null) {
                        backdropCache[item.id] = url
                        _uiState.value = _uiState.value.copy(focusedBackdrop = item.id to url)
                    }
                }
            }
        }

        // MDBList ratings for the focused title, kept per title for the session. Nothing shows when MDBList is not set up.
        ratingsJob?.cancel()
        val cachedRatings = ratingsCache[item.id]
        if (cachedRatings != null) {
            _uiState.value = _uiState.value.copy(focusedRatings = item.id to cachedRatings)
        } else {
            ratingsJob = viewModelScope.launch {
                val ratings = fetchRatings(item)
                if (ratings != null) {
                    ratingsCache[item.id] = ratings
                    _uiState.value = _uiState.value.copy(focusedRatings = item.id to ratings)
                }
            }
        }

        // A title with no logo from the catalogue gets TMDB's logo, kept per title for the session.
        if (item.logo == null) {
            logoJob?.cancel()
            val cached = logoCache[item.id]
            if (cached != null) {
                _uiState.value = _uiState.value.copy(focusedLogo = item.id to cached)
            } else {
                logoJob = viewModelScope.launch {
                    val url = fetchLogo(item)
                    if (url != null) {
                        logoCache[item.id] = url
                        _uiState.value = _uiState.value.copy(focusedLogo = item.id to url)
                    }
                }
            }
        }
        Log.d(TRAILER_LOG, "focus ${item.id} ${item.name} (${item.apiType}) imdb=${item.imdbId}")
        // Trailers switched off in Curio settings: the title still shows, but no trailer is looked up.
        if (!store.trailersOn.value) return
        trailerJob = viewModelScope.launch {
            delay(TRAILER_FOCUS_DELAY_MS)
            // The trailer lookup needs a TMDB id; without one the TMDB path returns nothing at all.
            val tmdbId = try {
                // Kitsu titles have no TMDB or IMDb id of their own, so they go through their TheTVDB id.
                if (item.id.startsWith("kitsu:")) {
                    kitsuTmdb.tmdbIdFor(item.id.removePrefix("kitsu:"), item.apiType)
                } else {
                    tmdbService.ensureTmdbId(item.id, item.apiType, item.imdbId)
                }
            } catch (e: CancellationException) {
                // Focus moved on: rethrow so this stale lookup cannot write over the newer one.
                throw e
            } catch (e: Exception) {
                Log.w(TRAILER_LOG, "ensureTmdbId failed for ${item.id}", e)
                null
            }
            Log.i(TRAILER_LOG, "tmdbId for ${item.name} = $tmdbId")
            val source = try {
                trailerService.getTrailerPlaybackSource(
                    title = item.name,
                    year = item.releaseInfo?.take(4),
                    tmdbId = tmdbId,
                    type = item.apiType,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TRAILER_LOG, "trailer lookup failed for ${item.name}", e)
                null
            }
            Log.i(TRAILER_LOG, "trailer for ${item.name} = ${source?.videoUrl != null}")
            _trailer.value = source
        }
    }

    private var catalogRows: List<CatalogRow> = emptyList()
    private var history: List<WatchProgress> = emptyList()
    private var watchedKeys: Set<String> = emptySet()
    private var inProgressKeys: Set<String> = emptySet()
    /** Watched episodes per show for the active profile, keyed by lowercased content id. */
    private var episodesWatched: Map<String, Int> = emptyMap()
    private var historyJob: Job? = null
    /** Titles fetched for the chosen Documentary or Anime chip. They come first, so their genre tags win. */
    private var filterRows: List<CatalogRow> = emptyList()
    private var filterJob: Job? = null

    /** True while a chosen Documentary or Anime filter is still fetching its titles. */
    private var filterPending = false
    private var rebuildJob: Job? = null

    /**
     * The shelves last built for the current inputs, all moods together. A mood switch only picks
     * another mood's shelf from here instead of ranking the catalog again; any change to the inputs
     * starts a rebuild, which clears this first.
     */
    private var shelvesCache: Map<CurioMood, CurioDeck>? = null

    /**
     * The rotation seed for this visit. It is fixed while the page is open, so titles do not move under
     * the focus. [start] picks a new one each time the page is entered, so the shelf reshuffles its
     * near-equal picks on every return to Curio, including after backing out of a title.
     */
    private var visitSeed: Int = Random.nextInt(1, Int.MAX_VALUE)

    /**
     * The poster that had focus last. The page reads it when it is entered again, so the focus goes back to
     * that poster after a title is closed. Lives as long as this view model, which is as long as the page.
     */
    var savedFocusId: String? = null

    /** The shelf (mood, type and filter) last shown, so a return from a title does not reset its scroll and focus. */
    var shownShelf: Triple<CurioMood, CurioKind?, CurioFilter?>? = null

    init {
        // The stored mood is the one the page opens on; it survives between visits, unlike type.
        viewModelScope.launch {
            store.mood.collect { mood ->
                _uiState.value = _uiState.value.copy(mood = mood)
            }
        }
        // Home publishes the catalogs it has loaded; the page re-ranks whenever they change.
        viewModelScope.launch {
            catalogFeed.rows.collect { rows -> supplyCatalogs(rows) }
        }
    }

    /**
     * Collects this profile's history, so the page works from real watch data.
     *
     * Watched and in-progress keys are kept apart from the history because the deck builder needs
     * to exclude them: something already watched is never a suggestion.
     */
    fun start() {
        // A fresh visit gets a new shuffle. Coming back from a title keeps the one already on screen, so the
        // focus can return to the poster that was open rather than to a reshuffled shelf.
        if (_uiState.value.deck.isEmpty) visitSeed = Random.nextInt(1, Int.MAX_VALUE)
        // Reloads whenever the active profile changes, so a second person on the TV never sees the
        // first person's history. Everything read below is scoped to the profile active at that moment.
        historyJob?.cancel()
        historyJob = viewModelScope.launch {
            profileManager.activeProfileId.collectLatest { loadHistory() }
        }
        // The mood lists are fetched once a week, and the shelf is ranked again as soon as a new list is saved.
        viewModelScope.launch {
            if (moodLists.refreshIfDue()) rebuild()
        }
    }

    private suspend fun loadHistory() {
        // Four independent reads; run them together so Curio waits for the slowest, not their sum.
        val watchedMovies: Set<String>
        val seeds: List<WatchProgress>
        val episodes: Map<String, Set<Pair<Int, Int>>>
        val allProgress: List<WatchProgress>
        coroutineScope {
            val watched = async {
                runCatching { watchProgressRepository.observeWatchedMovieIds().first() }
                    .getOrDefault(emptySet())
            }
            val nextUpSeeds = async {
                runCatching { watchProgressRepository.observeNextUpSeeds().first() }
                    .getOrDefault(emptyList())
            }
            val watchedEpisodes = async {
                runCatching { watchProgressRepository.getWatchedShowEpisodes() }
                    .getOrDefault(emptyMap())
            }
            // Every progress entry, started or finished. Titles watched past CURIO_TASTE_THRESHOLD count as
            // taste too, so skipping the credits is fine.
            val progress = async {
                runCatching { watchProgressRepository.allProgress.first() }
                    .getOrDefault(emptyList())
            }
            watchedMovies = watched.await()
            seeds = nextUpSeeds.await()
            episodes = watchedEpisodes.await()
            allProgress = progress.await()
        }
        val enough = allProgress.filter { it.progressPercentage >= CURIO_TASTE_THRESHOLD }

        fun keyOf(p: WatchProgress): String {
            val kind = if (p.season != null) "series" else "movie"
            return "$kind:${p.contentId.trim().lowercase()}"
        }

        watchedKeys = watchedMovies.mapTo(HashSet()) { "movie:${it.trim().lowercase()}" } +
            episodes.keys.mapTo(HashSet()) { "series:${it.trim().lowercase()}" } +
            enough.mapTo(HashSet()) { keyOf(it) }
        // Only watched titles and titles the viewer turned down leave the suggestions. Starting a title,
        // or opening its page, does not, so nothing is dropped from the shelf without a decision.
        inProgressKeys = emptySet()
        history = seeds + enough.filter { p -> seeds.none { s -> s.contentId == p.contentId && s.season == p.season } }
        episodesWatched = episodes.entries.associate { (id, watched) ->
            id.trim().lowercase() to watched.size
        }
        historyLoaded = true
        rebuild()
    }

    /** Called by the screen with the catalogs Home already loaded, so nothing new is fetched. */
    fun supplyCatalogs(rows: List<CatalogRow>) {
        catalogRows = rows
        rebuild()
    }

    /**
     * Chooses All, Films or Series. These share one selection with the filters, so choosing a type
     * clears any filter; the deck is rebuilt only when that changes what is ranked.
     */
    fun setKind(kind: CurioKind?) {
        val hadFilter = _uiState.value.filter != null
        _uiState.value = _uiState.value.copy(kind = kind, filter = null)
        if (hadFilter) {
            filterJob?.cancel()
            filterRows = emptyList()
            filterPending = false
            rebuild()
        }
    }

    /**
     * Chooses Documentary or Anime, or clears it when it is chosen again. It replaces any type, so only
     * one of All, Films, Series, Documentary and Anime is ever selected.
     */
    fun setFilter(filter: CurioFilter) {
        val current = _uiState.value.filter
        val next = if (current == filter) null else filter
        // Choosing a filter clears the old posters and shows the loading state until its titles arrive.
        _uiState.value = _uiState.value.copy(
            kind = null,
            filter = next,
            loading = next != null,
            deck = if (next != null) CurioDeck() else _uiState.value.deck,
            emptyReason = null,
        )
        filterJob?.cancel()
        filterRows = emptyList()
        filterPending = next != null
        if (next != null) {
            // Asks the installed addons for this genre. Home's rows alone rarely hold documentaries or anime.
            filterJob = viewModelScope.launch {
                val rows = genreCatalogs.fetch(next)
                if (_uiState.value.filter == next) {
                    filterRows = rows
                    filterPending = false
                    rebuild()
                }
            }
        }
        rebuild()
    }

    fun setMood(mood: CurioMood) {
        if (_uiState.value.mood == mood) return
        _uiState.value = _uiState.value.copy(mood = mood)
        viewModelScope.launch { store.setMood(mood) }
        // Every mood's shelf is already built together, so switching only picks another one of them
        // and the suggestions change at once instead of ranking the whole catalog again for the mood.
        shelvesCache?.let { shelves ->
            val state = _uiState.value
            val effectiveMood = if (state.filter != null) CurioMood.ForYou else mood
            val deck = shelves[effectiveMood] ?: CurioDeck()
            _uiState.value = state.copy(
                loading = false,
                deck = deck,
                emptyReason = if (deck.isEmpty) CurioUiState.EmptyReason.NO_MATCHES else null,
            )
            return
        }
        // A first build for these inputs may still be running: it reads the selected mood when it
        // lands, so it will show this one without starting another pass over the catalogs.
        if (rebuildJob?.isActive == true) return
        rebuild()
    }

    /** Records an opinion and rebuilds, so the shelf follows immediately. */
    fun react(key: String, reaction: CurioReaction) {
        viewModelScope.launch {
            store.react(key, reaction)
            rebuild()
        }
    }

    /** Rates the focused title from the action row: Not for me, Like it or Love it. */
    fun rate(item: MetaPreview, reaction: CurioReaction) {
        val key = CurioDeckBuilder.keyOf(item) ?: return
        react(key, reaction)
        // Shows the rating on the Rate button straight away, as confirmation.
        if (_uiState.value.focusedReaction != reaction) {
            _uiState.value = _uiState.value.copy(focusedReaction = reaction.takeIf { it != CurioReaction.Cleared })
        }
    }

    /** The rating already saved for a title, from the Curio store. */
    private fun reactionOf(item: MetaPreview): CurioReaction? {
        val key = CurioDeckBuilder.keyOf(item) ?: return null
        val saved = store.state.value.reactions()
        return when (key) {
            in saved.loved -> CurioReaction.Loved
            in saved.liked -> CurioReaction.Liked
            in saved.hidden -> CurioReaction.Hidden
            else -> null
        }
    }

    /** Adds or removes the title from the library, as the details page does. */
    fun toggleLibrary(item: MetaPreview) {
        viewModelScope.launch {
            runCatching { libraryRepository.toggleDefault(item.libraryInput()) }
                .onFailure { error -> Log.w(TAG, "Library toggle failed for ${item.id}: ${error.message}") }
        }
    }

    /** Marks a film watched, or back to unwatched, as the details page does. Other kinds are left alone. */
    fun toggleWatched(item: MetaPreview) {
        if (!item.apiType.equals("movie", ignoreCase = true)) return
        val wasWatched = _uiState.value.focusedWatched
        viewModelScope.launch {
            runCatching {
                if (wasWatched) {
                    watchProgressRepository.removeFromHistory(item.id, videoId = item.id)
                } else {
                    watchProgressRepository.markAsCompleted(item.completedProgress())
                }
            }.onFailure { error -> Log.w(TAG, "Watched toggle failed for ${item.id}: ${error.message}") }
            _uiState.value = _uiState.value.copy(focusedWatched = !wasWatched)
            // Says what happened, as the details page does.
            com.nuvio.tv.livetv.record.LiveTvNotice.show(
                appContext.getString(
                    if (wasWatched) com.nuvio.tv.R.string.detail_movie_marked_unwatched
                    else com.nuvio.tv.R.string.detail_movie_marked_watched,
                ),
            )
            // Reloads the history so the title leaves, or rejoins, the shelf.
            loadHistory()
        }
    }

    private fun MetaPreview.libraryInput(): LibraryEntryInput {
        val year = Regex("(\\d{4})").find(releaseInfo ?: "")?.groupValues?.getOrNull(1)?.toIntOrNull()
        val parsedIds = parseContentIds(id)
        return LibraryEntryInput(
            itemId = id,
            itemType = apiType,
            title = name,
            year = year,
            traktId = parsedIds.trakt,
            simklId = parsedIds.simkl,
            imdbId = parsedIds.imdb,
            tmdbId = parsedIds.tmdb,
            poster = poster,
            posterShape = if (posterShape == PosterShape.LANDSCAPE) PosterShape.POSTER else posterShape,
            background = background,
            logo = logo,
            description = description,
            releaseInfo = releaseInfo,
            imdbRating = imdbRating,
            genres = genres,
            addonBaseUrl = null,
        )
    }

    private fun MetaPreview.completedProgress(): WatchProgress = WatchProgress(
        contentId = id,
        contentType = apiType,
        name = name,
        poster = poster,
        backdrop = background,
        logo = logo,
        videoId = id,
        season = null,
        episode = null,
        episodeTitle = null,
        position = 1L,
        duration = 1L,
        lastWatched = System.currentTimeMillis(),
        progressPercent = 100f,
    )

    /**
     * Builds the deck for the current filters.
     *
     * Runs on a background dispatcher: ranking a few thousand catalog entries is quick but not
     * free, and this is exactly the work that makes a Fire Stick stutter on the UI thread.
     */
    private fun rebuild() {
        // A newer change supersedes any shelf still being built, so a slow result cannot land on top of it.
        rebuildJob?.cancel()
        shelvesCache = null
        // The filter's titles are still on their way: wait for them rather than ranking without them.
        if (filterPending) {
            _uiState.value = _uiState.value.copy(loading = true, emptyReason = null)
            return
        }
        val rows = filterRows + catalogRows
        // Rated titles count as taste too, so a rating alone can fill the shelf before anything is watched.
        val history = history + curioRatedHistory(catalogRows, store.state.value.reactions(), history)
        if (history.isEmpty()) {
            // History still loading: keep the spinner up instead of flashing the empty
            // message. (Empty catalog rows alone no longer bail out either: the builder
            // below also ranks mood pools and recommendations, so the shelf can fill
            // before Home's catalog feed lands.)
            val waiting = !historyLoaded
            _uiState.value = _uiState.value.copy(
                loading = waiting,
                deck = if (waiting) _uiState.value.deck else CurioDeck(),
                emptyReason = if (waiting) null else CurioUiState.EmptyReason.NO_HISTORY,
            )
            return
        }
        val watched = watchedKeys
        val inProgress = inProgressKeys
        val episodes = episodesWatched
        val state = _uiState.value
        val filter = state.filter
        rebuildJob = viewModelScope.launch {
            // Each mood's saved list, read from the device rather than fetched on the visit.
            val pools = withContext(Dispatchers.IO) { moodLists.pools() }
            val buildShelves: suspend (Map<String, List<MetaPreview>>) -> Map<CurioMood, CurioDeck> = { recommendationCandidates ->
                withContext(Dispatchers.Default) {
                    val reactions = store.state.value.reactions()
                    // Every mood is ranked in one pass, so the result holds all the shelves for
                    // these inputs. Switching mood then only picks another shelf from the map.
                    CurioDeckBuilder.buildShelves(
                        recommendations = recommendationCandidates,
                        moodPools = pools,
                        catalogRows = rows,
                        history = history,
                        watchedKeys = watched,
                        inProgressKeys = inProgress,
                        reactions = reactions,
                        dismissed = reactions.hidden,
                        filter = filter,
                        rotationSeed = visitSeed,
                        nowYear = Calendar.getInstance().get(Calendar.YEAR),
                        episodesWatched = episodes,
                    )
                }
            }
            // Pick the shelf for the mood selected now, not the one selected when the build started:
            // moving through moods while the first build runs should land on the current choice.
            fun deckFor(shelves: Map<CurioMood, CurioDeck>): CurioDeck {
                val mood = if (filter != null) CurioMood.ForYou else _uiState.value.mood
                return shelves[mood] ?: CurioDeck()
            }
            // Mood pools and the catalogs Home already has are local: paint them now. TMDB's
            // recommendations are network calls (five seeds, several requests each), so they
            // must not hold the first shelf on a black screen.
            val immediateShelves = buildShelves(emptyMap())
            shelvesCache = immediateShelves
            val immediate = deckFor(immediateShelves)
            if (immediate.isEmpty) {
                _uiState.value = _uiState.value.copy(loading = true, deck = CurioDeck(), emptyReason = null)
            } else {
                _uiState.value = _uiState.value.copy(loading = false, deck = immediate, emptyReason = null)
            }
            // TMDB's recommendations for the recent watched titles, kept for the session.
            val recommended = try {
                tmdbRecommendations.forHistory(history)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyMap()
            }
            if (recommended.isEmpty()) {
                val current = deckFor(shelvesCache ?: immediateShelves)
                if (current.isEmpty) {
                    _uiState.value = _uiState.value.copy(
                        loading = false,
                        deck = CurioDeck(),
                        emptyReason = CurioUiState.EmptyReason.NO_MATCHES,
                    )
                } else {
                    _uiState.value = _uiState.value.copy(loading = false, deck = current, emptyReason = null)
                }
                return@launch
            }
            val builtShelves = buildShelves(recommended)
            shelvesCache = builtShelves
            val built = deckFor(builtShelves)
            _uiState.value = _uiState.value.copy(
                loading = false,
                deck = built,
                emptyReason = if (built.isEmpty) CurioUiState.EmptyReason.NO_MATCHES else null,
            )
        }
    }
}
