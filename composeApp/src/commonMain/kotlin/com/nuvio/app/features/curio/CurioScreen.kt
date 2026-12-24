package com.nuvio.app.features.curio

import androidx.compose.foundation.Image
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.util.lerp
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.LocalNuvioBottomNavigationOverlayPadding
import com.nuvio.app.core.ui.NuvioBottomSheetActionRow
import com.nuvio.app.core.ui.NuvioLoadingIndicator
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.NuvioScreen
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.details.MetaExternalRating
import com.nuvio.app.features.details.components.HeroTrailerPlayerSurface
import com.nuvio.app.features.details.selectHeroTrailer
import com.nuvio.app.features.details.youtubePlaybackUrl
import com.nuvio.app.features.trailer.TrailerPlaybackResolver
import com.nuvio.app.features.trailer.TrailerPlaybackSource
import com.nuvio.app.features.home.HomeRepository
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.stableKey
import com.nuvio.app.features.library.LibraryRepository
import com.nuvio.app.features.library.toLibraryItem
import com.nuvio.app.features.mdblist.MdbListMetadataService
import com.nuvio.app.features.mdblist.MdbListSettingsRepository
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.tmdb.TmdbService
import com.nuvio.app.features.watched.WatchedRepository
import com.nuvio.app.features.watching.application.WatchingActions
import com.nuvio.app.features.watching.application.WatchingState
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_back
import nuvio.composeapp.generated.resources.curio_empty
import nuvio.composeapp.generated.resources.curio_empty_history
import nuvio.composeapp.generated.resources.curio_empty_matches
import nuvio.composeapp.generated.resources.curio_empty_type
import nuvio.composeapp.generated.resources.channel_add_to_menu
import nuvio.composeapp.generated.resources.curio_hero_details
import nuvio.composeapp.generated.resources.curio_hero_library_add
import nuvio.composeapp.generated.resources.curio_hero_library_remove
import nuvio.composeapp.generated.resources.curio_hero_mark_unwatched
import nuvio.composeapp.generated.resources.curio_hero_mark_watched
import nuvio.composeapp.generated.resources.curio_hero_play
import nuvio.composeapp.generated.resources.curio_hero_rate
import nuvio.composeapp.generated.resources.curio_hero_trailer
import nuvio.composeapp.generated.resources.curio_like
import nuvio.composeapp.generated.resources.curio_like_remove
import nuvio.composeapp.generated.resources.curio_liked
import nuvio.composeapp.generated.resources.curio_logo
import nuvio.composeapp.generated.resources.curio_love
import nuvio.composeapp.generated.resources.curio_love_remove
import nuvio.composeapp.generated.resources.curio_loved
import nuvio.composeapp.generated.resources.curio_not_for_me
import nuvio.composeapp.generated.resources.curio_stats_button
import nuvio.composeapp.generated.resources.curio_title
import nuvio.composeapp.generated.resources.curio_what_did_you_think
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import kotlin.random.Random
import kotlin.time.Clock
import kotlinx.coroutines.async
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import com.nuvio.app.core.ui.LocalDynamicArtworkBackgroundActive
import com.nuvio.app.core.ui.glass.NuvioBackdrop
import com.nuvio.app.core.ui.glass.nuvioBackdropSource
import com.nuvio.app.core.ui.glass.rememberNuvioBackdrop
import nuvio.composeapp.generated.resources.curio_row_for_you
import nuvio.composeapp.generated.resources.curio_row_because
import nuvio.composeapp.generated.resources.curio_row_hidden_gems
import nuvio.composeapp.generated.resources.curio_row_new
import nuvio.composeapp.generated.resources.curio_row_more
import nuvio.composeapp.generated.resources.curio_hero_info
import nuvio.composeapp.generated.resources.curio_hero_mute
import nuvio.composeapp.generated.resources.curio_hero_unmute
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.rounded.Info
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.Dp
import nuvio.composeapp.generated.resources.curio_fact_awards
import nuvio.composeapp.generated.resources.curio_fact_cast
import nuvio.composeapp.generated.resources.curio_fact_country
import nuvio.composeapp.generated.resources.curio_fact_director
import nuvio.composeapp.generated.resources.curio_fact_genres
import nuvio.composeapp.generated.resources.curio_fact_language
import nuvio.composeapp.generated.resources.curio_fact_writer

/** How long focus rests on a title before its trailer starts, so moving through posters does not start one for each. */
private const val TRAILER_FOCUS_DELAY_MS = 3500L

/** Posters per row on the phone shelf. */
/** Width of a poster on a shelf rail. */
private val CURIO_POSTER_WIDTH = 112.dp

/** The artwork Curio shows for a title: its logo and backdrop, from the catalogue or TMDB. */
internal data class CurioArtwork(val logo: String?, val backdrop: String?)

/** What a title's full details add to the page: the whole synopsis and the people, places and honours behind it. */
internal data class CurioFacts(
    val description: String? = null,
    val genres: List<String> = emptyList(),
    val ageRating: String? = null,
    val runtime: String? = null,
    val director: List<String> = emptyList(),
    val writer: List<String> = emptyList(),
    val cast: List<String> = emptyList(),
    val country: String? = null,
    val language: String? = null,
    val awards: String? = null,
)

/** The trailer, MDBList ratings and full details for a title, from its details. */
internal data class CurioDetails(
    val trailer: TrailerPlaybackSource?,
    val ratings: List<MetaExternalRating>,
    val facts: CurioFacts = CurioFacts(),
)

/** Artwork and details lookups, kept per title for the session, as on TV. */
private object CurioArtworkCache {
    private val artwork = HashMap<String, CurioArtwork>()
    private val details = HashMap<String, CurioDetails>()

    suspend fun artwork(item: MetaPreview): CurioArtwork {
        val key = item.stableKey()
        artwork[key]?.let { return it }
        val movie = item.isMovieType()
        val tmdbId = try {
            if (item.id.startsWith("kitsu:")) {
                CurioKitsu.tmdbIdFor(item.id.removePrefix("kitsu:"), movie)
            } else {
                TmdbService.ensureTmdbId(item.id, if (movie) "movie" else "series", item.id.takeIf { it.startsWith("tt") })
                    ?.toIntOrNull()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        // Anime gets the full HD backdrop from TMDB, as the Home hero does; other titles keep their own.
        val isAnime = item.id.startsWith("kitsu:")
        val logo = item.logo ?: tmdbId?.let { CurioTmdb.logoUrl(it, movie) }
        val backdrop = if (isAnime) tmdbId?.let { CurioTmdb.backdropUrl(it, movie) } ?: item.banner else item.banner
        return CurioArtwork(logo = logo, backdrop = backdrop).also { artwork[key] = it }
    }

    suspend fun details(item: MetaPreview): CurioDetails {
        val key = item.stableKey()
        details[key]?.let { return it }
        val meta = try {
            MetaDetailsRepository.fetch(type = item.type, id = item.id)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        // The YouTube page link is resolved to a playable video and audio pair first, as the Home hero does.
        val trailer = meta?.trailers?.let { selectHeroTrailer(it) }?.let { candidate ->
            try {
                TrailerPlaybackResolver.resolveFromYouTubeUrl(candidate.youtubePlaybackUrl())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }
        val ratings = try {
            meta?.let { MdbListMetadataService.enrichMeta(it, item.id, MdbListSettingsRepository.snapshot()).externalRatings }
                .orEmpty()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
        val facts = meta?.let { m ->
            CurioFacts(
                description = m.description,
                genres = m.genres,
                ageRating = m.ageRating,
                runtime = m.runtime,
                director = m.director,
                writer = m.writer,
                cast = m.cast.map { it.name }.take(8),
                country = m.country,
                language = m.language,
                awards = m.awards,
            )
        } ?: CurioFacts()
        return CurioDetails(trailer, ratings, facts).also { details[key] = it }
    }
}

@Composable
fun CurioScreen(
    onBack: () -> Unit,
    onPosterClick: ((MetaPreview) -> Unit)?,
    modifier: Modifier = Modifier,
    /** Opens the source picker for a film. Series, which need an episode first, open their page instead. */
    onPlaySources: ((MetaPreview) -> Unit)? = null,
) {
    val profileId = ProfileRepository.activeProfileId
    val homeUiState by HomeRepository.uiState.collectAsStateWithLifecycle()
    val watchedUiState by WatchedRepository.uiState.collectAsStateWithLifecycle()
    val fullyWatchedSeriesKeys by WatchedRepository.fullyWatchedSeriesKeys.collectAsStateWithLifecycle()
    val progressUiState by WatchProgressRepository.uiState.collectAsStateWithLifecycle()
    val libraryUiState by LibraryRepository.uiState.collectAsStateWithLifecycle()

    val revision by CurioStateRepository.revision.collectAsStateWithLifecycle()
    val stored = remember(profileId, revision) { CurioStateRepository.current(profileId) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    var contentType by remember { mutableStateOf(CurioContentType.All) }
    // A fresh seed for every visit, so the shelf reshuffles its near-equal picks on each return, as on TV.
    val visitSeed = remember { Random.nextInt(1, Int.MAX_VALUE) }
    var focusedKey by remember { mutableStateOf<String?>(null) }
    var menuTarget by remember { mutableStateOf<MetaPreview?>(null) }
    var showStats by remember { mutableStateOf(false) }
    var showDice by remember { mutableStateOf(false) }
    var diceLoading by remember { mutableStateOf(false) }
    var diceEmpty by remember { mutableStateOf(false) }
    val diceModel = remember { CurioDiceModel(scope) }
    var filterItems by remember { mutableStateOf<List<MetaPreview>>(emptyList()) }
    var filterLoading by remember { mutableStateOf(false) }
    var moodRevision by remember { mutableStateOf(0) }
    var deck by remember { mutableStateOf<CurioDeck?>(null) }
    var deckLoading by remember { mutableStateOf(true) }
    var emptyReason by remember { mutableStateOf<CurioEmpty?>(null) }

    LaunchedEffect(Unit) {
        WatchedRepository.ensureLoaded()
        WatchProgressRepository.ensureLoaded()
        // The mood lists are fetched once a week; the shelf is ranked again as soon as a new list is saved.
        if (CurioMoodLists.refreshIfDue()) moodRevision += 1
    }

    // Documentary and Anime ask the installed addons (and Kitsu for anime) for their titles, as on TV.
    LaunchedEffect(contentType) {
        val filter = contentType.filter
        if (filter == null) {
            filterItems = emptyList()
            filterLoading = false
        } else {
            filterLoading = true
            filterItems = CurioGenreCatalogs.fetch(filter)
            filterLoading = false
        }
        focusedKey = null
    }

    // Quick (Under 100 min) is no longer offered as a mood, so a stored choice of it falls back to For you.
    val mood = stored.mood().takeIf { it != CurioMood.Quick } ?: CurioMood.ForYou
    LaunchedEffect(
        profileId,
        homeUiState.sections,
        watchedUiState.items,
        watchedUiState.watchedKeys,
        fullyWatchedSeriesKeys,
        progressUiState.entries,
        stored,
        contentType,
        filterItems,
        filterLoading,
        moodRevision,
    ) {
        if (filterLoading) {
            deckLoading = true
            return@LaunchedEffect
        }
        deckLoading = true
        val catalog = filterItems + curioCatalogOf(homeUiState.sections)
        val history = curioHistoryOf(progressUiState.entries, watchedUiState.items)
        val recommendations = if (history.isEmpty()) emptyMap() else CurioTmdb.recommendationsFor(history)
        val built = CurioEngine.build(
            catalog = catalog,
            history = history,
            recommendations = recommendations,
            watchedKeys = curioWatchedKeysOf(catalog, watchedUiState.watchedKeys, fullyWatchedSeriesKeys),
            reactions = stored.reactions(),
            dismissed = stored.dismissedKeys(),
            mood = if (contentType.filter != null) CurioMood.ForYou else mood,
            rotationSeed = visitSeed,
            nowYear = curioCurrentYear(),
            filter = contentType.filter,
            episodesWatched = curioEpisodesWatchedOf(watchedUiState.items),
            moodPools = CurioMoodLists.pools(),
        )
        deck = built
        emptyReason = when {
            history.isEmpty() -> CurioEmpty.NoHistory
            built.isEmpty -> CurioEmpty.NoMatches
            else -> null
        }
        deckLoading = false
    }

    // Roll the dice: the pool is built once per visit, the first time the dice is opened.
    LaunchedEffect(showDice) {
        if (!showDice) return@LaunchedEffect
        diceModel.open()
        if (diceModel.dice != null) return@LaunchedEffect
        diceLoading = true
        diceEmpty = false
        val anime = CurioGenreCatalogs.fetch(CurioFilter.Anime)
        val catalog = curioCatalogOf(homeUiState.sections)
        val history = curioHistoryOf(progressUiState.entries, watchedUiState.items)
        val recommendations = if (history.isEmpty()) emptyMap() else CurioTmdb.recommendationsFor(history)
        val watchedKeys = curioWatchedKeysOf(anime + catalog, watchedUiState.watchedKeys, fullyWatchedSeriesKeys)
        val moodPools = CurioMoodLists.pools()
        val episodes = curioEpisodesWatchedOf(watchedUiState.items)
        val reactions = stored.reactions()
        val dismissed = stored.dismissedKeys()
        val year = curioCurrentYear()
        val entries = withContext(Dispatchers.Default) {
            CurioEngine.buildDicePool(
                catalog = catalog,
                history = history,
                watchedKeys = watchedKeys,
                reactions = reactions,
                dismissed = dismissed,
                rotationSeed = visitSeed,
                nowYear = year,
                episodesWatched = episodes,
                recommendations = recommendations,
                moodPools = moodPools,
            ) + CurioEngine.buildDicePool(
                catalog = anime + catalog,
                history = history,
                watchedKeys = watchedKeys,
                reactions = reactions,
                dismissed = dismissed,
                rotationSeed = visitSeed,
                nowYear = year,
                filter = CurioFilter.Anime,
                episodesWatched = episodes,
                recommendations = recommendations,
                moodPools = moodPools,
            )
        }
        if (entries.isEmpty()) {
            diceEmpty = true
        } else {
            diceModel.load(CurioDice(entries, year))
        }
        diceLoading = false
    }

    // One flat shelf for the chosen type, each title once, as the TV page draws it.
    val shelf: List<CurioPick> = remember(deck, contentType) {
        val rows = deck?.rowsFor(contentType.kind)?.flatMap { it.picks }.orEmpty()
        rows.distinctBy { curioKeyOf(it.item) }
    }
    val focused: CurioPick? = shelf.firstOrNull { curioKeyOf(it.item) == focusedKey } ?: shelf.firstOrNull()
    val focusedItem = focused?.item

    // The focused title's artwork and details, looked up once per title and kept for the session.
    var artwork by remember { mutableStateOf<CurioArtwork?>(null) }
    var details by remember { mutableStateOf<CurioDetails?>(null) }
    var trailerSource by remember { mutableStateOf<TrailerPlaybackSource?>(null) }
    var trailerEnded by remember { mutableStateOf(false) }
    LaunchedEffect(focusedItem?.stableKey()) {
        artwork = null
        details = null
        trailerSource = null
        trailerEnded = false
        val item = focusedItem ?: return@LaunchedEffect
        artwork = CurioArtworkCache.artwork(item)
        details = CurioArtworkCache.details(item)
        if (stored.trailers != false) {
            delay(TRAILER_FOCUS_DELAY_MS)
            trailerSource = details?.trailer
        }
    }

    // Library membership is read from the library itself, so the button flips the moment the title is added or removed.
    val inLibrary = focusedItem?.let { item ->
        libraryUiState.let { LibraryRepository.isSaved(item.id, item.type) }
    } ?: false
    val watched = focusedItem?.let {
        WatchingState.isPosterWatched(
            watchedKeys = watchedUiState.watchedKeys,
            item = it,
            fullyWatchedSeriesKeys = fullyWatchedSeriesKeys,
        )
    } ?: false
    val rating = focusedItem?.let { curioRatingFor(stored, it) }

    fun rate(item: MetaPreview, reaction: CurioReaction) {
        val key = curioKeyOf(item) ?: return
        CurioStateRepository.save(profileId, stored.withRating(key, reaction))
    }

    val shelfEmptyText = when {
        emptyReason == CurioEmpty.NoHistory -> stringResource(Res.string.curio_empty_history)
        contentType != CurioContentType.All -> stringResource(Res.string.curio_empty_type)
        else -> stringResource(Res.string.curio_empty_matches)
    }

    val statsEntries = remember(progressUiState.entries) { curioWatchEntriesOf(progressUiState.entries) }
    val genresById = remember(homeUiState.sections, filterItems) {
        val map = HashMap<String, List<String>>()
        (filterItems + curioCatalogOf(homeUiState.sections)).forEach { item ->
            if (item.genres.isNotEmpty()) map.getOrPut(item.id.trim().lowercase()) { item.genres }
        }
        map
    }
    val stats = remember(statsEntries, genresById, watchedUiState.items, stored) {
        buildCurioWatchStats(
            statsEntries,
            genresById,
            watchedItems = watchedUiState.items,
            ratedKeys = stored.reactions().loved + stored.reactions().liked,
        )
    }
    val profileState by ProfileRepository.state.collectAsStateWithLifecycle()
    val profile = profileState.profiles.firstOrNull { it.profileIndex == profileId }

    if (showStats) {
        PlatformBackHandler(enabled = true) { showStats = false }
        CurioWatchStatsPage(
            stats = stats,
            loading = false,
            profileName = profile?.name,
            avatarColorHex = profile?.avatarColorHex,
            loved = stored.reactions().loved.size,
            liked = stored.reactions().liked.size,
            notForMe = stored.reactions().hidden.size,
            onPosterClick = onPosterClick,
            onRollGenre = { genre ->
                diceModel.openWithGenre(genre)
                showStats = false
                showDice = true
            },
            onClose = { showStats = false },
        )
        return
    }

    // The page sits on a fixed layer: the page colour with a glow in the chosen mood's hue. The glass controls read from
    // it, and the hero has a layer of its own for the artwork.
    val pageBackdrop = rememberNuvioBackdrop()
    val displayMood = if (contentType.filter != null) CurioMood.ForYou else mood
    val moodGlow by animateColorAsState(
        targetValue = curioMoodColor(displayMood, 0.75f, 0.45f, 0.42f),
        animationSpec = tween(durationMillis = 600),
        label = "curio-mood-glow",
    )
    val pageBackground = MaterialTheme.nuvio.colors.background
    val reasonText = focused?.let { curioReasonText(it) }
    val shelfSections = rememberCurioSections(shelf)
    var showInfo by remember { mutableStateOf(false) }
    // The speaker button on the trailer overrides the saved "mute trailers" setting for this visit.
    var muteOverride by remember { mutableStateOf<Boolean?>(null) }
    val trailerMuted = muteOverride ?: (stored.trailersMuted == true)

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
    // Landscape is short and wide: the artwork fills the whole screen and the details sit over its left side, as on
    // TV. The filters and the rails of posters are below it, a scroll away.
    val landscape = maxWidth > maxHeight
    val artHeight = if (landscape) {
        maxHeight
    } else {
        (maxHeight - CURIO_BELOW_ART_HEIGHT).coerceIn(CURIO_ART_MIN_HEIGHT, CURIO_ART_MAX_HEIGHT)
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .nuvioBackdropSource(pageBackdrop)
            .background(pageBackground)
            .drawBehind {
                // The glow starts at nothing on the foot of the artwork, so the artwork's fade meets plain page colour
                // and leaves no edge. It builds up behind the filters, where the glass has something to pick up.
                val top = artHeight.toPx()
                drawRect(
                    Brush.verticalGradient(
                        colorStops = arrayOf(
                            0f to moodGlow.copy(alpha = 0f),
                            0.35f to moodGlow,
                            1f to moodGlow.copy(alpha = 0f),
                        ),
                        startY = top,
                        endY = top + 760.dp.toPx(),
                    ),
                )
            },
    )
    CompositionLocalProvider(LocalDynamicArtworkBackgroundActive provides true) {
    NuvioScreen(horizontalPadding = 0.dp, listState = listState, topPadding = 0.dp) {
        if (focusedItem == null) {
            item(key = "curio_header") {
                CurioTopBar(
                    backdrop = pageBackdrop,
                    level = stats.level,
                    levelProgress = stats.levelProgress,
                    onBack = onBack,
                    onStats = { showStats = true },
                    onRoll = { showDice = true },
                )
            }
        } else {
            item(key = "curio_hero") {
                CurioHero(
                    item = focusedItem,
                    reason = reasonText,
                    level = stats.level,
                    levelProgress = stats.levelProgress,
                    onBack = onBack,
                    onStats = { showStats = true },
                    onRoll = { showDice = true },
                    artwork = artwork,
                    details = details,
                    artHeight = artHeight,
                    infoOverArt = landscape,
                    onInfo = { showInfo = true },
                    pageBackdrop = pageBackdrop,
                    trailerSource = if (stored.trailers != false) trailerSource else null,
                    trailerPlaying = !showDice,
                    onTrailerEnded = { trailerEnded = true },
                    trailerEnded = trailerEnded,
                    trailersMuted = trailerMuted,
                    onToggleMute = { muteOverride = !trailerMuted },
                    inLibrary = inLibrary,
                    watched = watched,
                    rating = rating,
                    onPlay = {
                        if (focusedItem.isMovieType() && onPlaySources != null) {
                            onPlaySources(focusedItem)
                        } else {
                            onPosterClick?.invoke(focusedItem)
                        }
                    },
                    onToggleLibrary = {
                        scope.launch {
                            runCatching {
                                LibraryRepository.toggleSaved(focusedItem.toLibraryItem(savedAtEpochMs = Clock.System.now().toEpochMilliseconds()))
                            }
                        }
                    },
                    onToggleWatched = if (focusedItem.isMovieType()) {
                        { scope.launch { runCatching { WatchingActions.togglePosterWatched(focusedItem) } } }
                    } else {
                        null
                    },
                    onTrailer = {
                        trailerEnded = false
                        if (trailerSource == null) {
                            scope.launch { trailerSource = CurioArtworkCache.details(focusedItem).trailer }
                        }
                    },
                    onOpenMenu = { menuTarget = focusedItem },
                )
            }
        }

        item(key = "curio_types") {
            CurioTypeSegmented(
                selected = contentType,
                onSelect = { contentType = it },
                mood = displayMood,
                backdrop = pageBackdrop,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }

        if (contentType.filter == null) {
            item(key = "curio_moods") {
                CurioMoodRow(
                    selected = mood,
                    onSelect = { chosen ->
                        focusedKey = null
                        scope.launch { CurioStateRepository.save(profileId, stored.copy(mood = chosen.storageKey)) }
                    },
                    backdrop = pageBackdrop,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
            }
        }

        if (focusedItem == null) {
            item(key = "curio_state") {
                if (deckLoading || filterLoading) {
                    Box(modifier = Modifier.fillMaxWidth().height(260.dp), contentAlignment = Alignment.Center) {
                        NuvioLoadingIndicator()
                    }
                } else {
                    Box(modifier = Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                        Text(
                            text = if (emptyReason == null) stringResource(Res.string.curio_empty) else shelfEmptyText,
                            color = MaterialTheme.nuvio.colors.textSecondary,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }

        if (shelf.isNotEmpty()) {
            CurioShelfRails(
                sections = shelfSections.take(1),
                focusedKey = focusedItem?.let { curioKeyOf(it) },
                glow = curioMoodColor(displayMood, 0.8f, 0.6f, 0.55f),
                ratingOf = { curioRatingFor(stored, it) },
                onSelect = { pick ->
                    focusedKey = curioKeyOf(pick.item)
                    scope.launch { listState.animateScrollToItem(0) }
                },
                onLongPress = { pick -> menuTarget = pick.item },
            )
            if (landscape) {
                // Room under the last rail so the posters and their titles can scroll up clear of the navigation bar.
                item(key = "curio_landscape_tail") { Spacer(Modifier.height(32.dp)) }
            }
        }
    }
    }
        if (showDice) {
            CurioDiceScreen(
                model = diceModel,
                loading = diceLoading,
                empty = diceEmpty,
                onClose = { showDice = false },
                onPlay = { item ->
                    if (item.isMovieType() && onPlaySources != null) onPlaySources(item) else onPosterClick?.invoke(item)
                },
                onDetails = { item -> onPosterClick?.invoke(item) },
                onNotForMe = { item -> rate(item, CurioReaction.Hidden) },
            )
        }
    }

    if (showInfo && focusedItem != null) {
        CurioInfoSheet(item = focusedItem, details = details, reason = reasonText, onDismiss = { showInfo = false })
    }

    menuTarget?.let { target ->
        CurioTitleMenu(
            item = target,
            inLibrary = LibraryRepository.isSaved(target.id, target.type),
            watched = WatchingState.isPosterWatched(
                watchedKeys = watchedUiState.watchedKeys,
                item = target,
                fullyWatchedSeriesKeys = fullyWatchedSeriesKeys,
            ),
            rating = curioRatingFor(stored, target),
            onDismiss = { menuTarget = null },
            onDetails = {
                menuTarget = null
                onPosterClick?.invoke(target)
            },
            onToggleLibrary = {
                scope.launch {
                    runCatching {
                        LibraryRepository.toggleSaved(target.toLibraryItem(savedAtEpochMs = Clock.System.now().toEpochMilliseconds()))
                    }
                }
            },
            onToggleWatched = if (target.isMovieType()) {
                { scope.launch { runCatching { WatchingActions.togglePosterWatched(target) } } }
            } else {
                null
            },
            onRate = { reaction -> rate(target, reaction) },
        )
    }
}

/** Why the shelf is empty, so the page can say so. */
private enum class CurioEmpty { NoHistory, NoMatches }

private fun MetaPreview.isMovieType(): Boolean = type.trim().lowercase() in setOf("movie", "film")

private fun curioRatingFor(stored: CurioStoredState, item: MetaPreview): CurioReaction? {
    val key = curioKeyOf(item) ?: return null
    val reactions = stored.reactions()
    return when (key) {
        in reactions.loved -> CurioReaction.Loved
        in reactions.liked -> CurioReaction.Liked
        in reactions.hidden -> CurioReaction.Hidden
        else -> null
    }
}

/**
 * The artwork and trailer take whatever height the screen has left once the details, filters and first rail of posters
 * are in, so the page fits one screen without scrolling. These bound that height.
 */
private val CURIO_ART_MIN_HEIGHT = 260.dp
private val CURIO_ART_MAX_HEIGHT = 460.dp

/** Room the page needs below the artwork: details, filters, one rail of posters and the floating navigation bar. */
private val CURIO_BELOW_ART_HEIGHT = 750.dp

/**
 * The top of the page for the focused title. The artwork and trailer take the top of the screen with the back button and
 * level chip floating over them. Below come the title, the ratings, the actions, the full synopsis, the details and,
 * last, why Curio picked it.
 */
@Composable
private fun CurioHero(
    item: MetaPreview,
    details: CurioDetails?,
    reason: String?,
    artwork: CurioArtwork?,
    trailerPlaying: Boolean,
    artHeight: Dp,
    infoOverArt: Boolean,
    onInfo: () -> Unit,
    trailerSource: TrailerPlaybackSource?,
    trailerEnded: Boolean,
    onTrailerEnded: () -> Unit,
    trailersMuted: Boolean,
    onToggleMute: () -> Unit,
    inLibrary: Boolean,
    watched: Boolean,
    rating: CurioReaction?,
    level: Int,
    levelProgress: Float,
    pageBackdrop: NuvioBackdrop,
    onBack: () -> Unit,
    onStats: () -> Unit,
    onRoll: () -> Unit,
    onPlay: () -> Unit,
    onToggleLibrary: () -> Unit,
    onToggleWatched: (() -> Unit)?,
    onTrailer: () -> Unit,
    onOpenMenu: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val heroBackdrop = rememberNuvioBackdrop()
    var trailerReady by remember(trailerSource) { mutableStateOf(false) }
    val dark = Color(0xFF111111)
    val facts = details?.facts ?: CurioFacts()

    val logoImage = artwork?.logo ?: item.logo
    val logoBlock: @Composable (Modifier) -> Unit = { blockModifier ->
        Box(modifier = blockModifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            if (logoImage != null) {
                AsyncImage(
                    model = logoImage,
                    contentDescription = item.name,
                    modifier = Modifier.height(64.dp).widthIn(max = 260.dp),
                    contentScale = ContentScale.Fit,
                    alignment = Alignment.BottomStart,
                )
            } else {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.headlineMedium.copy(fontFamily = curioButtonFontFamily()),
                    fontWeight = FontWeight.Bold,
                    color = tokens.colors.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    val infoBlock: @Composable () -> Unit = {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {

            val meta = listOfNotNull(
                item.releaseInfo?.take(4),
                curioKindLabel(item),
                (facts.runtime ?: item.runtime)?.takeIf { it.isNotBlank() },
                (facts.ageRating ?: item.ageRating)?.takeIf { it.isNotBlank() },
            ).joinToString("  •  ")
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                item.imdbRating?.let { score ->
                    Text(
                        text = "★ $score",
                        color = Color(0xFFFFD24D),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (meta.isNotBlank()) {
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.labelMedium,
                        color = tokens.colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CurioPlayPill(
                    label = stringResource(Res.string.curio_hero_play),
                    onClick = onPlay,
                    modifier = Modifier.weight(1f),
                )
                CurioGlassCircle(
                    backdrop = pageBackdrop,
                    size = 44.dp,
                    onClick = onToggleLibrary,
                    contentDescription = stringResource(
                        if (inLibrary) Res.string.curio_hero_library_remove else Res.string.curio_hero_library_add,
                    ),
                    lit = inLibrary,
                ) {
                    Icon(
                        imageVector = if (inLibrary) Icons.Rounded.Check else Icons.Rounded.Add,
                        contentDescription = null,
                        tint = if (inLibrary) dark else Color.White,
                        modifier = Modifier.size(22.dp),
                    )
                }
                if (onToggleWatched != null) {
                    CurioGlassCircle(
                        backdrop = pageBackdrop,
                    size = 44.dp,
                        onClick = onToggleWatched,
                        contentDescription = stringResource(
                            if (watched) Res.string.curio_hero_mark_unwatched else Res.string.curio_hero_mark_watched,
                        ),
                        lit = watched,
                    ) {
                        Icon(
                            imageVector = if (watched) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                            contentDescription = null,
                            tint = if (watched) dark else Color.White,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
                CurioGlassCircle(
                    backdrop = pageBackdrop,
                    size = 44.dp,
                    onClick = onTrailer,
                    contentDescription = stringResource(Res.string.curio_hero_trailer),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayCircle,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(22.dp),
                    )
                }
                val rated = rating?.takeIf { it != CurioReaction.Cleared }
                CurioGlassCircle(
                    backdrop = pageBackdrop,
                    size = 44.dp,
                    onClick = onOpenMenu,
                    contentDescription = rating?.let { ratingLabel(it) } ?: stringResource(Res.string.curio_hero_rate),
                    lit = rated != null,
                ) {
                    if (rated != null) {
                        CurioRatingIcon(rated, tint = dark)
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.ThumbUp,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
                CurioGlassCircle(
                    backdrop = pageBackdrop,
                    onClick = onInfo,
                    size = 44.dp,
                    contentDescription = stringResource(Res.string.curio_hero_info),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }

            // The whole synopsis: the one from the full details where we have it, the catalogue's otherwise.
            (facts.description ?: item.description)?.takeIf { it.isNotBlank() }?.let { text ->
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.colors.textSecondary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (!reason.isNullOrBlank()) {
                CurioReasonChip(text = reason, backdrop = pageBackdrop)
            }
            Spacer(modifier = Modifier.height(4.dp))
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Box(modifier = Modifier.fillMaxWidth().height(artHeight)) {
            // The layer the glass reads from: the artwork, the trailer and the fade into the page.
            Box(modifier = Modifier.fillMaxSize().nuvioBackdropSource(heroBackdrop)) {
                val backdrop = artwork?.backdrop ?: item.banner ?: item.poster
                if (backdrop != null) {
                    AsyncImage(
                        model = backdrop,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                }
                if (trailerSource != null && !trailerEnded) {
                    HeroTrailerPlayerSurface(
                        sourceUrl = trailerSource.videoUrl,
                        sourceAudioUrl = trailerSource.audioUrl,
                        playWhenReady = trailerPlaying,
                        muted = trailersMuted,
                        modifier = Modifier.fillMaxSize().alpha(if (trailerReady) 1f else 0f),
                        onReady = { trailerReady = true },
                        onEnded = onTrailerEnded,
                        onError = onTrailerEnded,
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            // Eased fade into the page: clear over the picture, then a long soft blend so the
                            // title at the foot reads cleanly and there is no visible edge where the art ends.
                            Brush.verticalGradient(
                                0f to Color.Black.copy(alpha = 0.38f),
                                0.20f to Color.Transparent,
                                0.48f to Color.Transparent,
                                0.62f to tokens.colors.background.copy(alpha = 0.22f),
                                0.76f to tokens.colors.background.copy(alpha = 0.58f),
                                0.89f to tokens.colors.background.copy(alpha = 0.88f),
                                1f to tokens.colors.background,
                            ),
                        ),
                )
            }
            CurioTopBar(
                backdrop = heroBackdrop,
                level = level,
                levelProgress = levelProgress,
                onBack = onBack,
                onStats = onStats,
                onRoll = onRoll,
                modifier = Modifier.align(Alignment.TopStart),
            )
            if (trailerSource != null && !trailerEnded && trailerReady) {
                // Bottom right of the trailer, clear of the title and, in landscape, of the navigation bar.
                CurioGlassCircle(
                    backdrop = heroBackdrop,
                    size = 40.dp,
                    onClick = onToggleMute,
                    contentDescription = stringResource(
                        if (trailersMuted) Res.string.curio_hero_unmute else Res.string.curio_hero_mute,
                    ),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 16.dp, bottom = if (infoOverArt) 92.dp else 14.dp),
                ) {
                    Icon(
                        imageVector = if (trailersMuted) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            if (infoOverArt) {
                // Landscape: a scrim down the left, and the title and details over it, clear of the navigation bar.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.horizontalGradient(
                                0f to tokens.colors.background.copy(alpha = 0.92f),
                                0.42f to tokens.colors.background.copy(alpha = 0.55f),
                                0.62f to Color.Transparent,
                            ),
                        ),
                )
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth(0.46f)
                        .padding(bottom = 76.dp),
                ) {
                    logoBlock(Modifier)
                    infoBlock()
                }
            } else {
                // The title sits on the fade with its bottom edge on the bottom edge of the artwork.
                logoBlock(Modifier.align(Alignment.BottomStart))
            }
        }
        if (!infoOverArt) infoBlock()
    }
}

/** The details a title carries beyond its synopsis: genres, director, writer, cast, country, language and awards. */
@Composable
private fun CurioFactsPanel(facts: CurioFacts, fallbackGenres: List<String>) {
    val tokens = MaterialTheme.nuvio
    val genres = facts.genres.ifEmpty { fallbackGenres }.joinToString(", ") { genreLabel(it) }
    val rows = listOf(
        stringResource(Res.string.curio_fact_genres) to genres,
        stringResource(Res.string.curio_fact_director) to facts.director.joinToString(", "),
        stringResource(Res.string.curio_fact_writer) to facts.writer.joinToString(", "),
        stringResource(Res.string.curio_fact_cast) to facts.cast.joinToString(", "),
        stringResource(Res.string.curio_fact_country) to facts.country.orEmpty(),
        stringResource(Res.string.curio_fact_language) to facts.language.orEmpty(),
        stringResource(Res.string.curio_fact_awards) to facts.awards.orEmpty(),
    ).filter { it.second.isNotBlank() }
    if (rows.isEmpty()) return
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Color.White.copy(alpha = 0.06f))
            .border(0.75.dp, Color.White.copy(alpha = 0.12f), shape)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        rows.forEach { (label, value) ->
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = tokens.colors.textSecondary,
                    modifier = Modifier.width(78.dp),
                )
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** The back button and the level chip, floating over the hero. */
@Composable
private fun CurioTopBar(
    backdrop: NuvioBackdrop,
    level: Int,
    levelProgress: Float,
    onBack: () -> Unit,
    onStats: () -> Unit,
    onRoll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CurioGlassCircle(
            backdrop = backdrop,
            onClick = onBack,
            contentDescription = stringResource(Res.string.action_back),
            size = 44.dp,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(22.dp),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            CurioRollPill(onClick = onRoll, backdrop = backdrop)
            CurioLevelChip(level = level, progress = levelProgress, onClick = onStats, backdrop = backdrop)
        }
    }
}

@Composable
private fun ratingLabel(reaction: CurioReaction): String = when (reaction) {
    CurioReaction.Loved -> stringResource(Res.string.curio_loved)
    CurioReaction.Liked -> stringResource(Res.string.curio_liked)
    CurioReaction.Hidden -> stringResource(Res.string.curio_not_for_me)
    CurioReaction.Cleared -> stringResource(Res.string.curio_hero_rate)
}

@Composable
private fun curioKindLabel(item: MetaPreview): String =
    if (item.isMovieType()) curioTypeLabel(CurioContentType.Movies) else curioTypeLabel(CurioContentType.Series)

/** Genre names as Curio shows them: each word capitalised. */
private fun genreLabel(genre: String): String =
    genre.split(' ').joinToString(" ") { word -> word.replaceFirstChar { it.uppercase() } }

/** One titled rail of posters. */
private data class CurioShelfSection(val key: String, val title: String, val picks: List<CurioPick>)

/**
 * Splits the picks into rails the way the mockup does, each title appearing once: Picked for you, Because you watched
 * the title that produced the most picks, Hidden gems, New for you, then whatever is left under More to try.
 */
@Composable
private fun rememberCurioSections(picks: List<CurioPick>): List<CurioShelfSection> {
    val forYou = stringResource(Res.string.curio_row_for_you)
    val hiddenGems = stringResource(Res.string.curio_row_hidden_gems)
    val newForYou = stringResource(Res.string.curio_row_new)
    val more = stringResource(Res.string.curio_row_more)
    val bestSeed = remember(picks) {
        picks.groupBy { pick -> pick.taste?.seeds?.maxByOrNull { it.strength }?.name }
            .filterKeys { it != null }
            .maxByOrNull { it.value.size }
            ?.key
    }
    val because = bestSeed?.let { stringResource(Res.string.curio_row_because, it) }
    return remember(picks, forYou, hiddenGems, newForYou, more, bestSeed, because) {
        val used = HashSet<String>()
        val out = ArrayList<CurioShelfSection>()
        fun take(key: String, title: String, source: List<CurioPick>) {
            // A rail needs at least two titles that no earlier rail has shown.
            val chosen = source.filter { it.item.id !in used }.take(CURIO_RAIL_MAX)
            if (chosen.size < 2) return
            chosen.forEach { used += it.item.id }
            out += CurioShelfSection(key, title, chosen)
        }
        take("for_you", forYou, picks)
        if (bestSeed != null && because != null) {
            take("because", because, picks.filter { p -> p.taste?.seeds?.maxByOrNull { it.strength }?.name == bestSeed })
        }
        take("gems", hiddenGems, picks.filter { it.reason == CurioReason.HiddenGem })
        take("new", newForYou, picks.filter { it.reason == CurioReason.NewRelease })
        take("more", more, picks)
        out
    }
}

private const val CURIO_RAIL_MAX = 12

/**
 * The shelf: titled rails of posters that scroll sideways, as in the mockup. The poster of the title in the hero is
 * lifted and ringed in white with the mood glow. Tap selects a title; long-press opens its menu.
 */
private fun LazyListScope.CurioShelfRails(
    sections: List<CurioShelfSection>,
    focusedKey: String?,
    glow: Color,
    ratingOf: (MetaPreview) -> CurioReaction?,
    onSelect: (CurioPick) -> Unit,
    onLongPress: (CurioPick) -> Unit,
) {
    sections.forEach { section ->
        item(key = "curio_shelf_${section.key}") {
            Column(modifier = Modifier.fillMaxWidth().padding(top = 20.dp)) {
                Text(
                    text = section.title,
                    style = MaterialTheme.typography.titleMedium.copy(fontFamily = curioButtonFontFamily()),
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.nuvio.colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 18.dp, end = 18.dp, bottom = 10.dp),
                )
                LazyRow(
                    contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(11.dp),
                ) {
                    items(section.picks, key = { it.item.id }) { pick ->
                        CurioShelfCard(
                            pick = pick,
                            selected = curioKeyOf(pick.item) == focusedKey,
                            glow = glow,
                            rating = ratingOf(pick.item),
                            onClick = { onSelect(pick) },
                            onLongClick = { onLongPress(pick) },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CurioShelfCard(
    pick: CurioPick,
    selected: Boolean,
    glow: Color,
    rating: CurioReaction?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val shape = RoundedCornerShape(18.dp)
    // Posters, not banners: a poster keeps its own framing, where a banner cropped to a card often loses the subject.
    val image = pick.item.poster ?: pick.item.banner
    val lift by animateDpAsState(if (selected) (-3).dp else 0.dp, tween(250), label = "curio-poster-lift")
    Column(modifier = Modifier.width(CURIO_POSTER_WIDTH).offset(y = lift)) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .then(
                    if (selected) {
                        Modifier.shadow(14.dp, shape, ambientColor = glow, spotColor = glow)
                    } else {
                        Modifier.shadow(8.dp, shape)
                    },
                )
                .clip(shape)
                .background(MaterialTheme.nuvio.colors.surface)
                .then(if (selected) Modifier.border(2.dp, Color.White, shape) else Modifier)
                .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        ) {
            if (image != null) {
                AsyncImage(
                    model = image,
                    contentDescription = pick.item.name,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
            if (rating != null && rating != CurioReaction.Cleared) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(26.dp)
                        .background(Color.Black.copy(alpha = 0.55f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    CurioRatingIcon(rating, tint = Color.White)
                }
            }
        }
        Text(
            text = pick.item.name,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.nuvio.colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 2.dp, end = 2.dp, top = 7.dp),
        )
    }
}

/** Everything about the focused title that does not fit on the page: ratings, the whole synopsis, the details and why it was picked. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CurioInfoSheet(item: MetaPreview, details: CurioDetails?, reason: String?, onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val tokens = MaterialTheme.nuvio
    val facts = details?.facts ?: CurioFacts()
    val ratings = details?.ratings.orEmpty()
    NuvioModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = tokens.colors.textPrimary,
            )
            if (!reason.isNullOrBlank()) {
                Text(
                    text = reason,
                    style = MaterialTheme.typography.labelLarge,
                    color = tokens.colors.textSecondary,
                )
            }
            if (ratings.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ratings.forEach { ratingItem ->
                        Text(
                            text = "${ratingItem.source} ${ratingItem.value}",
                            color = tokens.colors.textPrimary,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color.White.copy(alpha = 0.10f))
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
            }
            (facts.description ?: item.description)?.takeIf { it.isNotBlank() }?.let { text ->
                Text(text = text, style = MaterialTheme.typography.bodyMedium, color = tokens.colors.textSecondary)
            }
            CurioFactsPanel(facts = facts, fallbackGenres = item.genres)
        }
    }
}

/** The menu for a title, opened by long-press or from the Rate button: Details, library, watched (films) and Rate. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CurioTitleMenu(
    item: MetaPreview,
    inLibrary: Boolean,
    watched: Boolean,
    rating: CurioReaction?,
    onDismiss: () -> Unit,
    onDetails: () -> Unit,
    onToggleLibrary: () -> Unit,
    onToggleWatched: (() -> Unit)?,
    onRate: (CurioReaction) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showAddToChannel by remember { mutableStateOf(false) }
    if (showAddToChannel) {
        com.nuvio.app.features.livetv.LiveTvHost.addToChannelDialog?.invoke(item, null, item.poster) {
            showAddToChannel = false
        }
    }
    NuvioModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Text(
            text = item.name,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.nuvio.colors.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        // Reactions first, above Details, as on TV's poster menus.
        Text(
            text = stringResource(Res.string.curio_what_did_you_think),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.nuvio.colors.textSecondary,
            modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 4.dp),
        )
        NuvioBottomSheetActionRow(
            title = stringResource(if (rating == CurioReaction.Loved) Res.string.curio_love_remove else Res.string.curio_love),
            iconSlot = { CurioRatingIcon(CurioReaction.Loved, tint = MaterialTheme.nuvio.colors.accent) },
            selected = rating == CurioReaction.Loved,
            onClick = {
                onRate(if (rating == CurioReaction.Loved) CurioReaction.Cleared else CurioReaction.Loved)
                onDismiss()
            },
        )
        NuvioBottomSheetActionRow(
            title = stringResource(if (rating == CurioReaction.Liked) Res.string.curio_like_remove else Res.string.curio_like),
            iconSlot = { CurioRatingIcon(CurioReaction.Liked, tint = MaterialTheme.nuvio.colors.accent) },
            selected = rating == CurioReaction.Liked,
            onClick = {
                onRate(if (rating == CurioReaction.Liked) CurioReaction.Cleared else CurioReaction.Liked)
                onDismiss()
            },
        )
        NuvioBottomSheetActionRow(
            title = stringResource(Res.string.curio_not_for_me),
            iconSlot = { CurioRatingIcon(CurioReaction.Hidden, tint = MaterialTheme.nuvio.colors.accent) },
            selected = rating == CurioReaction.Hidden,
            onClick = {
                onRate(CurioReaction.Hidden)
                onDismiss()
            },
        )
        NuvioBottomSheetActionRow(title = stringResource(Res.string.curio_hero_details), onClick = onDetails)
        NuvioBottomSheetActionRow(
            title = stringResource(if (inLibrary) Res.string.curio_hero_library_remove else Res.string.curio_hero_library_add),
            selected = inLibrary,
            onClick = {
                onToggleLibrary()
                onDismiss()
            },
        )
        if (com.nuvio.app.features.livetv.LiveTvHost.addToChannelDialog != null &&
            (item.type.equals("series", true) || item.type.equals("movie", true))
        ) {
            NuvioBottomSheetActionRow(
                title = stringResource(Res.string.channel_add_to_menu),
                onClick = {
                    onDismiss()
                    showAddToChannel = true
                },
            )
        }
        if (onToggleWatched != null) {
            NuvioBottomSheetActionRow(
                title = stringResource(if (watched) Res.string.curio_hero_mark_unwatched else Res.string.curio_hero_mark_watched),
                selected = watched,
                onClick = {
                    onToggleWatched()
                    onDismiss()
                },
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}
