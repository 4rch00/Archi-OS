package com.nuvio.tv.ui.screens.curio

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.core.curio.CurioStore
import com.nuvio.tv.core.curio.contract.CurioMoodId
import com.nuvio.tv.core.curio.contract.CurioPick
import com.nuvio.tv.core.curio.contract.CurioPicksSource
import com.nuvio.tv.core.curio.contract.CurioRating
import com.nuvio.tv.core.curio.contract.CurioSettingsSource
import com.nuvio.tv.data.repository.parseContentIds
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.LibraryEntryInput
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.repository.LibraryRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * How long focus must rest on a title before its trailer is looked up. Kept long so that moving through
 * posters, or switching mood, does not start a trailer for every title passed on the way.
 */
private const val TRAILER_FOCUS_DELAY_MS = 3500L

/** Log tag for the Curio trailer path, so its stages can be read from logcat. */
private const val TRAILER_LOG = "CurioTrailer"

/** Log tag for the Curio action buttons: library and watched. */
private const val TAG = "CurioActions"

/** The extras that follow the focused title: its library state, artwork and ratings from other services. */
data class CurioFocusState(
    val inLibrary: Boolean = false,
    val watched: Boolean = false,
    /** A title logo from TMDB for a title the picks have none for: the title key, and the image. */
    val logo: Pair<String, String>? = null,
    /** The key of the title whose logo lookup has finished, with or without a logo. Until then the page shows no title. */
    val logoDone: String? = null,
    /** MDBList ratings (Rotten Tomatoes, Popcornmeter, Metacritic and more) for the focused title, when set up. */
    val mdbRatings: Pair<String, com.nuvio.tv.domain.model.MDBListRatings>? = null,
    /** TMDB's full HD backdrop for the focused anime title, the same art the Home hero uses. */
    val backdrop: Pair<String, String>? = null,
)

/**
 * The Curio page.
 *
 * Everything on the shelves comes from [CurioPicksSource], through [CurioPageModel]. This view model adds
 * what the engine does not provide: the focused title's trailer, logo, backdrop, MDBList ratings, library
 * state and the watched toggle.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class CurioViewModel @Inject constructor(
    private val source: CurioPicksSource,
    settings: CurioSettingsSource,
    private val store: CurioStore,
    private val watchProgressRepository: com.nuvio.tv.domain.repository.WatchProgressRepository,
    private val metaRepository: com.nuvio.tv.domain.repository.MetaRepository,
    private val trailerService: com.nuvio.tv.data.trailer.TrailerService,
    private val tmdbService: com.nuvio.tv.core.tmdb.TmdbService,
    private val kitsuTmdb: com.nuvio.tv.core.curio.CurioKitsuTmdb,
    private val libraryRepository: LibraryRepository,
    private val tmdbApi: com.nuvio.tv.data.remote.api.TmdbApi,
    private val mdbList: com.nuvio.tv.data.repository.MDBListRepository,
    private val profileManager: com.nuvio.tv.core.profile.ProfileManager,
    @dagger.hilt.android.qualifiers.ApplicationContext private val appContext: android.content.Context,
) : ViewModel() {

    private val model = CurioPageModel(source, settings, viewModelScope)

    /** Roll the dice. It lives as long as the page, so the filters and what was rolled last for the session. */
    val dice = CurioDiceModel(
        source,
        viewModelScope,
        spinMs = if (com.nuvio.tv.ui.screens.settings.MemoryBudget.isLowRamTier) CurioDiceModel.SPIN_LOW_RAM_MS else CurioDiceModel.SPIN_MS,
    )

    /** The trailer shown over the dice reveal: null while closed, loading while it is looked up, then the source or none. */
    data class DiceTrailer(val loading: Boolean, val source: com.nuvio.tv.data.trailer.TrailerPlaybackSource?)

    private val _diceTrailer = MutableStateFlow<DiceTrailer?>(null)
    val diceTrailer: StateFlow<DiceTrailer?> = _diceTrailer.asStateFlow()
    private var diceTrailerJob: Job? = null

    /** Looks up [pick]'s trailer and opens it full screen over the reveal. A title with none says so and closes itself. */
    fun openDiceTrailer(pick: CurioPick) {
        val item = pick.toMetaPreview()
        diceTrailerJob?.cancel()
        _diceTrailer.value = DiceTrailer(loading = true, source = null)
        diceTrailerJob = viewModelScope.launch {
            val tmdbId = try {
                if (item.id.startsWith("kitsu:")) kitsuTmdb.tmdbIdFor(item.id.removePrefix("kitsu:"), item.apiType)
                else tmdbService.ensureTmdbId(item.id, item.apiType, item.imdbId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            val source = try {
                trailerService.getTrailerPlaybackSource(title = item.name, year = item.releaseInfo?.take(4), tmdbId = tmdbId, type = item.apiType)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            _diceTrailer.value = DiceTrailer(loading = false, source = source)
            if (source == null) {
                // Long enough to read "No trailer for this one".
                delay(1_800)
                _diceTrailer.value = null
            }
        }
    }

    /** The official logo for the title the dice landed on: its key, the logo (null when there is none), and whether the lookup is over. */
    data class DiceLogo(val key: String, val url: String?, val done: Boolean)

    private val _diceLogo = MutableStateFlow<DiceLogo?>(null)
    val diceLogo: StateFlow<DiceLogo?> = _diceLogo.asStateFlow()
    private var diceLogoJob: Job? = null

    /** Finds the logo for a rolled title: the pick's own, or TMDB's, kept per title for the session as the page does. */
    fun loadDiceLogo(pick: CurioPick) {
        diceLogoJob?.cancel()
        pick.logo?.let { _diceLogo.value = DiceLogo(pick.key, it, true); return }
        logoCache[pick.key]?.let { _diceLogo.value = DiceLogo(pick.key, it, true); return }
        if (pick.key in logoNone) {
            _diceLogo.value = DiceLogo(pick.key, null, true)
            return
        }
        _diceLogo.value = DiceLogo(pick.key, null, false)
        val item = pick.toMetaPreview()
        diceLogoJob = viewModelScope.launch {
            val url = fetchLogo(item)
            if (url != null) logoCache[pick.key] = url else logoNone += pick.key
            _diceLogo.value = DiceLogo(pick.key, url, true)
        }
    }

    fun closeDiceTrailer() {
        diceTrailerJob?.cancel()
        _diceTrailer.value = null
    }

    /** Whether the system has animations switched off, so the dice fades in place of spinning. */
    val reducedMotion: Boolean get() = reducedMotionOn(appContext)

    /** The profile's level for the Watch stats pill, from the last time the stats were worked out. */
    val level = MutableStateFlow<com.nuvio.tv.core.curio.CurioLevelSummary?>(null)

    fun refreshLevel() {
        level.value = com.nuvio.tv.core.curio.CurioLevelCache.read(appContext, profileManager.activeProfileId.value)
    }

    /** What the page shows: the shelf, the load and build states, and the undo notice. */
    val page: StateFlow<CurioPageState> = model.state

    private val _focus = MutableStateFlow(CurioFocusState())
    val focus: StateFlow<CurioFocusState> = _focus.asStateFlow()

    private val focusedKey = MutableStateFlow<String?>(null)

    /** The rating saved for the focused title, so the Rate button can show it. */
    val focusedRating: StateFlow<CurioRating?> = focusedKey
        .flatMapLatest { key -> if (key == null) flowOf(null) else model.ratingOf(key) }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _trailer = MutableStateFlow<com.nuvio.tv.data.trailer.TrailerPlaybackSource?>(null)

    /** The focused title's trailer, or null while it is loading or there is none. */
    val trailer: StateFlow<com.nuvio.tv.data.trailer.TrailerPlaybackSource?> = _trailer.asStateFlow()

    /** Whether Curio's trailers play muted, from Curio settings. */
    val trailersMuted: StateFlow<Boolean> = store.trailersMuted

    private var trailerJob: Job? = null
    private var libraryJob: Job? = null
    private var logoJob: Job? = null
    private val logoCache = HashMap<String, String>()
    /** Titles TMDB was asked for a logo and has none, so they are not asked again this session. */
    private val logoNone = HashSet<String>()
    private var backdropJob: Job? = null
    private val backdropCache = HashMap<String, String>()
    private var ratingsJob: Job? = null
    private val ratingsCache = HashMap<String, com.nuvio.tv.domain.model.MDBListRatings>()

    /**
     * The key of the poster that had focus last. The page reads it when it is entered again, so the focus goes
     * back to that poster after a title is closed. Lives as long as this view model, which is as long as the page.
     */
    var savedFocusKey: String? = null

    /** The shelf (view, mood, type) last shown, so a return from a title does not reset its scroll and focus. */
    var shownShelf: String? = null

    /** A visit starts once per view model. Coming back from a title is not a new visit, or every poster still on screen
     *  would be counted as shown again and, after a few opens, as ignored. */
    private var visitStarted = false
    fun start() {
        if (visitStarted) return
        visitStarted = true
        model.startVisit()
    }

    fun setType(choice: CurioTypeChoice) = model.setType(choice)
    fun setMood(mood: CurioMoodId) = model.setMood(mood)
    fun retry() = model.retry()
    fun undoHide() = model.undoHide()
    fun dismissUndo() = model.dismissUndo()
    fun reportShown(key: String) = model.reportShown(key)
    fun reportOpened(key: String) = model.reportOpened(key)
    fun rate(pick: CurioPick, rating: CurioRating) = model.rate(pick, rating)

    /** The rating saved for any title, for the poster menu. */
    fun ratingOf(key: String) = model.ratingOf(key)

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
        val key = com.nuvio.tv.core.tmdb.TmdbKey.value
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
        val key = com.nuvio.tv.core.tmdb.TmdbKey.value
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
     * Follows focus to a title: its library state, MDBList ratings, a logo and backdrop when the picks have
     * none, and its trailer after a short pause so skipping across posters does not start a lookup for each.
     */
    fun focusTitle(pick: CurioPick) {
        val item = pick.toMetaPreview()
        savedFocusKey = pick.key
        focusedKey.value = pick.key
        trailerJob?.cancel()
        _trailer.value = null
        libraryJob?.cancel()
        libraryJob = viewModelScope.launch {
            libraryRepository.isInLibrary(itemId = item.id, itemType = item.apiType)
                .distinctUntilChanged()
                .collect { inLibrary -> _focus.value = _focus.value.copy(inLibrary = inLibrary) }
        }
        _focus.value = _focus.value.copy(watched = false)

        // Anime gets the Home hero's full HD art from TMDB, kept per title for the session.
        if (item.id.startsWith("kitsu:")) {
            backdropJob?.cancel()
            val cached = backdropCache[pick.key]
            if (cached != null) {
                _focus.value = _focus.value.copy(backdrop = pick.key to cached)
            } else {
                backdropJob = viewModelScope.launch {
                    val url = fetchBackdrop(item)
                    if (url != null) {
                        backdropCache[pick.key] = url
                        _focus.value = _focus.value.copy(backdrop = pick.key to url)
                    }
                }
            }
        }

        // MDBList ratings for the focused title, kept per title for the session. Nothing shows when MDBList is not set up.
        ratingsJob?.cancel()
        val cachedRatings = ratingsCache[pick.key]
        if (cachedRatings != null) {
            _focus.value = _focus.value.copy(mdbRatings = pick.key to cachedRatings)
        } else {
            ratingsJob = viewModelScope.launch {
                val ratings = fetchRatings(item)
                if (ratings != null) {
                    ratingsCache[pick.key] = ratings
                    _focus.value = _focus.value.copy(mdbRatings = pick.key to ratings)
                }
            }
        }

        // A title with no logo from the picks gets TMDB's logo, kept per title for the session.
        if (pick.logo == null) {
            logoJob?.cancel()
            val cached = logoCache[pick.key]
            if (cached != null) {
                _focus.value = _focus.value.copy(logo = pick.key to cached, logoDone = pick.key)
            } else if (pick.key in logoNone) {
                _focus.value = _focus.value.copy(logoDone = pick.key)
            } else {
                logoJob = viewModelScope.launch {
                    val url = fetchLogo(item)
                    if (url != null) {
                        logoCache[pick.key] = url
                        _focus.value = _focus.value.copy(logo = pick.key to url, logoDone = pick.key)
                    } else {
                        // TMDB has none: the page shows the title in type from here on.
                        logoNone += pick.key
                        _focus.value = _focus.value.copy(logoDone = pick.key)
                    }
                }
            }
        }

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
            val trailerSource = try {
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
            _trailer.value = trailerSource
        }
    }

    /** Adds or removes the title from the library, as the details page does. */
    fun toggleLibrary(pick: CurioPick) {
        val item = pick.toMetaPreview()
        viewModelScope.launch {
            runCatching { libraryRepository.toggleDefault(item.libraryInput()) }
                .onFailure { error -> Log.w(TAG, "Library toggle failed for ${item.id}: ${error.message}") }
        }
    }

    /** Marks a film watched, or back to unwatched, as the details page does. Other kinds are left alone. */
    fun toggleWatched(pick: CurioPick) {
        val item = pick.toMetaPreview()
        if (!item.apiType.equals("movie", ignoreCase = true)) {
            toggleSeriesWatched(item)
            return
        }
        val wasWatched = _focus.value.watched
        viewModelScope.launch {
            runCatching {
                if (wasWatched) {
                    watchProgressRepository.removeFromHistory(item.id, videoId = item.id)
                } else {
                    watchProgressRepository.markAsCompleted(item.completedProgress())
                }
            }.onFailure { error -> Log.w(TAG, "Watched toggle failed for ${item.id}: ${error.message}") }
            _focus.value = _focus.value.copy(watched = !wasWatched)
            // Says what happened, as the details page does. The engine takes the title off the shelf on its next build.
            com.nuvio.tv.livetv.record.LiveTvNotice.show(
                appContext.getString(
                    if (wasWatched) com.nuvio.tv.R.string.detail_movie_marked_unwatched
                    else com.nuvio.tv.R.string.detail_movie_marked_watched,
                ),
            )
        }
    }

    /**
     * Marks every episode of a series watched, or takes them all back, as the poster menu on Home does it. The
     * episodes come from the series' own addon; with none found nothing is marked and the user is told.
     */
    private fun toggleSeriesWatched(item: MetaPreview) {
        val wasWatched = _focus.value.watched
        viewModelScope.launch {
            val done = runCatching {
                val type = if (item.apiType.equals("tv", true) || item.apiType.equals("anime", true)) "series" else item.apiType
                var videos: List<com.nuvio.tv.domain.model.Video> = emptyList()
                metaRepository.getMetaFromPrimaryAddon(type, item.id).collect { result ->
                    if (result is com.nuvio.tv.core.network.NetworkResult.Success) videos = result.data.videos
                }
                val episodes = videos.filter { it.season != null && it.episode != null && it.season != 0 }
                check(episodes.isNotEmpty()) { "No episodes found for ${item.id}" }
                if (wasWatched) {
                    watchProgressRepository.removeFromHistoryBatch(
                        contentId = item.id,
                        videoId = item.imdbId,
                        episodes = episodes.map { Triple(it.season!!, it.episode!!, it.id) },
                    )
                } else {
                    val now = System.currentTimeMillis()
                    watchProgressRepository.markAsCompletedBatch(
                        episodes.map { video ->
                            com.nuvio.tv.domain.model.WatchProgress(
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
                                lastWatched = now,
                                progressPercent = 100f,
                            )
                        },
                    )
                }
            }.onFailure { error -> Log.w(TAG, "Series watched toggle failed for ${item.id}: ${error.message}") }.isSuccess
            if (done) _focus.value = _focus.value.copy(watched = !wasWatched)
            com.nuvio.tv.livetv.record.LiveTvNotice.show(
                appContext.getString(
                    when {
                        !done -> com.nuvio.tv.R.string.curio_series_watched_failed
                        wasWatched -> com.nuvio.tv.R.string.curio_series_marked_unwatched
                        else -> com.nuvio.tv.R.string.curio_series_marked_watched
                    },
                ),
            )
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
}

/** A pick as the app's shared preview type, for the trailer, ratings, library and details calls that take one. */
internal fun CurioPick.toMetaPreview(): MetaPreview = MetaPreview(
    id = metaId,
    type = ContentType.fromString(metaType),
    rawType = metaType,
    name = title,
    poster = poster,
    posterShape = PosterShape.POSTER,
    background = backdrop,
    logo = logo,
    description = overview,
    releaseInfo = year?.toString(),
    imdbRating = rating,
    genres = genres,
    runtime = runtimeMinutes?.let { "${it / 60}h ${it % 60}m" },
    ageRating = certification,
    landscapePoster = backdrop,
)
