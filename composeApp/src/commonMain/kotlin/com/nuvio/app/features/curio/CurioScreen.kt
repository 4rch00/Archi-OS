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
import kotlinx.coroutines.delay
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

/** How long focus rests on a title before its trailer starts, so moving through posters does not start one for each. */
private const val TRAILER_FOCUS_DELAY_MS = 3500L

/** Posters per row on the phone shelf. */
private const val CURIO_SHELF_COLUMNS = 2

/** The artwork Curio shows for a title: its logo and backdrop, from the catalogue or TMDB. */
internal data class CurioArtwork(val logo: String?, val backdrop: String?)

/** The trailer and MDBList ratings for a title, from its details. */
internal data class CurioDetails(val trailer: TrailerPlaybackSource?, val ratings: List<MetaExternalRating>)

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
        return CurioDetails(trailer, ratings).also { details[key] = it }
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
            onPosterClick = onPosterClick,
            onClose = { showStats = false },
        )
        return
    }

    NuvioScreen(modifier = modifier, listState = listState, topPadding = 0.dp) {
        item(key = "curio_header") {
            CurioHeader(
                onBack = onBack,
                onStats = { showStats = true },
            )
        }

        item(key = "curio_types") {
            CurioTypeRow(
                selected = contentType,
                onSelect = { contentType = it },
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
        } else {
            item(key = "curio_hero") {
                CurioHero(
                    item = focusedItem,
                    artwork = artwork,
                    ratings = details?.ratings.orEmpty(),
                    trailerSource = if (stored.trailers != false) trailerSource else null,
                    onTrailerEnded = { trailerEnded = true },
                    trailerEnded = trailerEnded,
                    trailersMuted = stored.trailersMuted == true,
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

        if (shelf.isNotEmpty()) {
            CurioShelfGrid(
                picks = shelf,
                focusedKey = focusedItem?.let { curioKeyOf(it) },
                portrait = contentType == CurioContentType.Anime,
                onSelect = { pick ->
                    focusedKey = curioKeyOf(pick.item)
                    scope.launch { listState.animateScrollToItem(0) }
                },
                onLongPress = { pick -> menuTarget = pick.item },
            )
        }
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

@Composable
private fun CurioHeader(onBack: () -> Unit, onStats: () -> Unit) {
    val tokens = MaterialTheme.nuvio
    Box(
        Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 4.dp, vertical = 4.dp)
            .height(60.dp),
    ) {
        IconButton(onClick = onBack, modifier = Modifier.align(Alignment.CenterStart)) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = stringResource(Res.string.action_back),
                tint = tokens.colors.textPrimary,
            )
        }
        Image(
            painter = painterResource(Res.drawable.curio_logo),
            contentDescription = stringResource(Res.string.curio_title),
            modifier = Modifier.align(Alignment.Center).height(52.dp),
            contentScale = ContentScale.Fit,
        )
        CurioGlassChip(
            label = stringResource(Res.string.curio_stats_button),
            selected = false,
            onClick = onStats,
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 12.dp),
        )
    }
}

/** The type choices, on one centred row (wrapping onto a second only on a very narrow screen). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CurioTypeRow(selected: CurioContentType, onSelect: (CurioContentType) -> Unit) {
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        CurioContentType.entries.forEach { type ->
            CurioGlassChip(
                label = curioTypeLabel(type),
                selected = selected == type,
                onClick = { onSelect(type) },
            )
        }
    }
}

/**
 * The mood picker: the chosen mood sits in a glass rectangle, the others are plain text on the same line. The row
 * scrolls to keep the chosen mood in view.
 */
@Composable
private fun CurioMoodRow(selected: CurioMood, onSelect: (CurioMood) -> Unit) {
    val moods = CurioMood.entries.filterNot { it == CurioMood.Quick }
    val buttonFont = curioButtonFontFamily()
    val listState = rememberLazyListState()
    LaunchedEffect(selected) {
        listState.animateScrollToItem(moods.indexOf(selected).coerceAtLeast(0))
    }
    LazyRow(
        state = listState,
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        itemsIndexed(moods) { _, mood ->
            val isSelected = mood == selected
            Box(
                Modifier
                    .height(34.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .then(
                        if (isSelected) {
                            Modifier
                                .background(Color.White.copy(alpha = 0.16f), RoundedCornerShape(8.dp))
                                .border(1.dp, Color.White.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                        } else {
                            Modifier
                        },
                    )
                    .clickable(onClick = { onSelect(mood) })
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = curioMoodLabel(mood),
                    color = Color.White.copy(alpha = if (isSelected) 1f else 0.6f),
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = buttonFont,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    ),
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * The hero for the focused title: backdrop with the trailer over it once it resolves, the logo or title, the IMDb
 * rating and MDBList ratings, the action row, the description and the meta line.
 */
@Composable
private fun CurioHero(
    item: MetaPreview,
    artwork: CurioArtwork?,
    ratings: List<MetaExternalRating>,
    trailerSource: TrailerPlaybackSource?,
    trailerEnded: Boolean,
    onTrailerEnded: () -> Unit,
    trailersMuted: Boolean,
    inLibrary: Boolean,
    watched: Boolean,
    rating: CurioReaction?,
    onPlay: () -> Unit,
    onToggleLibrary: () -> Unit,
    onToggleWatched: (() -> Unit)?,
    onTrailer: () -> Unit,
    onOpenMenu: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    var trailerReady by remember(trailerSource) { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(230.dp)
                .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)),
        ) {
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
                    playWhenReady = true,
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
                    .background(Brush.verticalGradient(listOf(Color.Transparent, tokens.colors.background))),
            )
            val logo = artwork?.logo ?: item.logo
            // While the trailer plays, the logo eases down to the bottom right and shrinks, so it stays visible over the video.
            val trailerPlaying = trailerSource != null && !trailerEnded && trailerReady
            val moved by animateFloatAsState(
                targetValue = if (trailerPlaying) 1f else 0f,
                animationSpec = tween(durationMillis = 700, easing = FastOutSlowInEasing),
                label = "curio-logo-move",
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
            ) {
                Box(
                    modifier = Modifier
                        // Resting: centred at the bottom edge. Playing: pushed into the bottom-right corner.
                        .align(BiasAlignment(horizontalBias = lerp(0f, 1f, moved), verticalBias = 1f))
                        .graphicsLayer {
                            val scale = lerp(1f, 0.5f, moved)
                            scaleX = scale
                            scaleY = scale
                            // Scaling pivots on the same corner the logo is pushed to, so it shrinks into place.
                            val pivot = lerp(0.5f, 1f, moved)
                            transformOrigin = TransformOrigin(pivot, pivot)
                        }
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.Black.copy(alpha = 0.35f * moved))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    if (logo != null) {
                        AsyncImage(
                            model = logo,
                            contentDescription = item.name,
                            modifier = Modifier.height(64.dp).widthIn(max = 260.dp),
                            contentScale = ContentScale.Fit,
                        )
                    } else {
                        Text(
                            text = item.name,
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = tokens.colors.textPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.widthIn(max = 260.dp),
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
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
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color.White.copy(alpha = 0.08f))
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
            } else {
                item.imdbRating?.let { score ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(Color(0xFFF5C518))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text(text = "IMDb", color = Color.Black, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold))
                        }
                        Text(text = score, color = tokens.colors.textPrimary, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CurioGlassChip(
                    label = stringResource(Res.string.curio_hero_play),
                    selected = false,
                    onClick = onPlay,
                    icon = Icons.Rounded.PlayArrow,
                )
                CurioGlassChip(
                    label = "",
                    selected = inLibrary,
                    onClick = onToggleLibrary,
                    icon = if (inLibrary) Icons.Rounded.Check else Icons.Rounded.Add,
                    iconOnly = true,
                    contentDescription = stringResource(
                        if (inLibrary) Res.string.curio_hero_library_remove else Res.string.curio_hero_library_add,
                    ),
                )
                if (onToggleWatched != null) {
                    CurioGlassChip(
                        label = "",
                        selected = watched,
                        onClick = onToggleWatched,
                        icon = if (watched) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                        iconOnly = true,
                        contentDescription = stringResource(
                            if (watched) Res.string.curio_hero_mark_unwatched else Res.string.curio_hero_mark_watched,
                        ),
                    )
                }
                CurioGlassChip(
                    label = "",
                    selected = false,
                    onClick = onTrailer,
                    icon = Icons.Rounded.PlayCircle,
                    iconOnly = true,
                    contentDescription = stringResource(Res.string.curio_hero_trailer),
                )
                CurioGlassChip(
                    label = rating?.let { ratingLabel(it) } ?: stringResource(Res.string.curio_hero_rate),
                    selected = rating != null,
                    onClick = onOpenMenu,
                    iconSlot = rating?.takeIf { it != CurioReaction.Cleared }?.let { r -> { CurioRatingIcon(r) } },
                )
            }

            item.description?.takeIf { it.isNotBlank() }?.let { text ->
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.colors.textSecondary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            val meta = listOfNotNull(
                curioKindLabel(item),
                item.genres.take(2).takeIf { it.isNotEmpty() }?.joinToString("  •  ") { genreLabel(it) },
                item.runtime,
                item.releaseInfo?.take(4),
            ).joinToString("  •  ")
            if (meta.isNotBlank()) {
                Text(text = meta, style = MaterialTheme.typography.labelMedium, color = tokens.colors.textSecondary)
            }
            Spacer(modifier = Modifier.height(4.dp))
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

/**
 * The posters, two to a row. Landscape 16:9 artwork for films and series; portrait 2:3 for the Anime shelf. Each card
 * shows only its art, with the light-blue halo marking the one in the hero. Tap selects it; long-press opens its menu.
 */
private fun LazyListScope.CurioShelfGrid(
    picks: List<CurioPick>,
    focusedKey: String?,
    portrait: Boolean,
    onSelect: (CurioPick) -> Unit,
    onLongPress: (CurioPick) -> Unit,
) {
    picks.chunked(CURIO_SHELF_COLUMNS).forEachIndexed { rowIndex, rowPicks ->
        item(key = "curio_row_$rowIndex") {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                rowPicks.forEach { pick ->
                    val selected = curioKeyOf(pick.item) == focusedKey
                    CurioShelfCard(
                        pick = pick,
                        selected = selected,
                        portrait = portrait,
                        modifier = Modifier.weight(1f),
                        onClick = { onSelect(pick) },
                        onLongClick = { onLongPress(pick) },
                    )
                }
                if (rowPicks.size < CURIO_SHELF_COLUMNS) Spacer(modifier = Modifier.weight(1f))
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CurioShelfCard(
    pick: CurioPick,
    selected: Boolean,
    portrait: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    val image = if (portrait) {
        pick.item.poster ?: pick.item.banner
    } else {
        pick.item.banner ?: pick.item.poster
    }
    Box(
        modifier
            .aspectRatio(if (portrait) 2f / 3f else 16f / 9f)
            .curioHalo(active = selected, cornerRadius = 12.dp)
            .clip(shape)
            .background(MaterialTheme.nuvio.colors.surface)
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
