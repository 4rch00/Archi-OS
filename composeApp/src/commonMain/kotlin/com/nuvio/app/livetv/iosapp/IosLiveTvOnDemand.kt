package com.nuvio.app.livetv.iosapp

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.app.livetv.model.PlaylistSource
import com.nuvio.app.livetv.ondemand.OnDemandRepository
import com.nuvio.app.livetv.ondemand.VodCategory
import com.nuvio.app.livetv.ondemand.VodEpisode
import com.nuvio.app.livetv.ondemand.VodInfo
import com.nuvio.app.livetv.ondemand.VodItem
import com.nuvio.app.livetv.ondemand.VodKind
import com.nuvio.app.livetv.ondemand.VodResume
import com.nuvio.app.livetv.ondemand.VodTitles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val VOD_PAGE_SIZE = 60

/**
 * The On Demand tab of the iOS Live TV screen: the Movies and Series your sources import into
 * the shared On Demand store (Xtream logins and M3U playlists with On Demand import on), with
 * category chips, search and a poster grid. Tapping a movie plays it in the screen's in-screen
 * player; tapping a series opens its details (seasons and episodes) inside this tab, and an
 * episode plays like a movie. Playback progress is kept in [VodResume], like on Android.
 */
@Composable
internal fun IosLiveTvOnDemandTab(
    repo: OnDemandRepository,
    playlists: List<PlaylistSource>?,
    bottomPadding: Dp,
    onPlay: (IosVodPlayback) -> Unit,
    onAddSource: () -> Unit,
    onNotify: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val hasContent by repo.hasContent.collectAsState()
    val version by repo.version.collectAsState()
    val status by repo.status.collectAsState()

    // All state (and the two loaders) sits before the early returns so the grid position and the
    // loaded titles survive opening a series' details.
    var kind by remember { mutableStateOf(VodKind.MOVIE) }
    var categoryUid by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var selectedSeries by remember { mutableStateOf<VodItem?>(null) }
    var categories by remember { mutableStateOf<List<VodCategory>>(emptyList()) }
    var items by remember { mutableStateOf<List<VodItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var loadingMore by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()
    val gridState = rememberLazyGridState()
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    // Tapping a title opens the in-screen player or series details; put the keyboard away first.
    val hideKeyboard: () -> Unit = {
        keyboard?.hide()
        focusManager.clearFocus()
    }

    val selectedCategory = categories.firstOrNull { it.uid == categoryUid }
    val trimmedQuery = query.trim()

    // The provider's categories for this kind (re-read after every import or kind change).
    LaunchedEffect(kind, version, hasContent) {
        if (!hasContent) {
            categories = emptyList()
            return@LaunchedEffect
        }
        val loaded = repo.categories(kind)
        categories = loaded
        val current = categoryUid
        if (current != null && loaded.none { it.uid == current }) categoryUid = null
    }

    // First page (or search results), reloaded whenever the filters or the catalog change.
    // Typing in the search box waits a moment so each letter doesn't start its own search.
    LaunchedEffect(kind, selectedCategory?.uid, trimmedQuery, version, attempt, hasContent) {
        if (!hasContent) return@LaunchedEffect
        loading = true
        loadError = null
        if (trimmedQuery.isNotEmpty()) delay(300L)
        try {
            val first = if (trimmedQuery.isNotEmpty()) {
                repo.search(kind, trimmedQuery, emptySet())
            } else {
                repo.items(
                    kind = kind,
                    category = selectedCategory,
                    hidden = emptySet(),
                    newestFirst = false,
                    limit = VOD_PAGE_SIZE,
                    offset = 0,
                )
            }
            items = first
            more = trimmedQuery.isEmpty() && first.size >= VOD_PAGE_SIZE
            loadError = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            items = emptyList()
            more = false
            loadError = e.message?.takeIf { it.isNotBlank() } ?: "Couldn't load On Demand titles."
        } finally {
            loading = false
        }
    }

    // A new filter starts at the top of the grid; coming back from a series keeps the position.
    LaunchedEffect(kind, selectedCategory?.uid, trimmedQuery) {
        gridState.scrollToItem(0)
    }

    val retry: () -> Unit = { attempt += 1 }
    val loadMore: () -> Unit = {
        if (!loading && !loadingMore && more && trimmedQuery.isEmpty()) {
            loadingMore = true
            scope.launch {
                try {
                    val next = repo.items(
                        kind = kind,
                        category = selectedCategory,
                        hidden = emptySet(),
                        newestFirst = false,
                        limit = VOD_PAGE_SIZE,
                        offset = items.size,
                    )
                    if (next.isEmpty()) {
                        more = false
                    } else {
                        items = items + next
                        more = next.size >= VOD_PAGE_SIZE
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    more = false
                } finally {
                    loadingMore = false
                }
            }
        }
    }

    if (!hasContent) {
        IosOnDemandNoContent(
            statusLoading = status.loading,
            statusMessage = status.message,
            playlists = playlists,
            onRetry = { repo.refreshNow() },
            onAddSource = onAddSource,
            modifier = modifier,
        )
        return
    }

    val series = selectedSeries
    if (series != null) {
        IosVodSeriesDetails(
            repo = repo,
            item = series,
            playlists = playlists,
            version = version,
            bottomPadding = bottomPadding,
            onBack = { selectedSeries = null },
            onPlay = onPlay,
            onNotify = onNotify,
            modifier = modifier,
        )
        return
    }

    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LtvGroupChip(
                label = "Movies",
                selected = kind == VodKind.MOVIE,
                onClick = {
                    if (kind != VodKind.MOVIE) {
                        kind = VodKind.MOVIE
                        categoryUid = null
                    }
                },
            )
            LtvGroupChip(
                label = "Series",
                selected = kind == VodKind.SERIES,
                onClick = {
                    if (kind != VodKind.SERIES) {
                        kind = VodKind.SERIES
                        categoryUid = null
                    }
                },
            )
        }
        LtvSearchField(
            value = query,
            onValueChange = { query = it },
            placeholder = if (kind == VodKind.MOVIE) "Search movies" else "Search series",
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        )
        // Category chips; hidden while searching (search covers the whole kind, like Android).
        if (trimmedQuery.isEmpty()) {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(key = "od-cat-all") {
                    val total = categories.sumOf { it.count }
                    LtvGroupChip(
                        label = "All",
                        count = total.takeIf { it > 0 },
                        selected = selectedCategory == null,
                        onClick = { categoryUid = null },
                    )
                }
                items(categories, key = { category -> "od-cat:${category.uid}" }) { category ->
                    val selected = selectedCategory?.uid == category.uid
                    LtvGroupChip(
                        label = category.name,
                        count = category.count,
                        selected = selected,
                        onClick = { categoryUid = if (selected) null else category.uid },
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        val statusMessage = status.message?.takeIf { it.isNotBlank() }
        if (status.loading) {
            LtvLoadingBanner(
                text = statusMessage ?: "Updating On Demand…",
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 6.dp),
            )
        } else if (statusMessage != null) {
            LtvErrorBanner(
                text = statusMessage,
                onRetry = { repo.refreshNow() },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 6.dp),
            )
        }

        val bodyModifier = Modifier.fillMaxWidth().weight(1f)
        when {
            loading && items.isEmpty() -> LtvLoadingState(
                modifier = bodyModifier,
                label = if (trimmedQuery.isNotEmpty()) "Searching…" else "Loading titles…",
            )
            loadError != null -> LtvErrorState(
                title = "Couldn't load titles",
                message = loadError ?: "Something went wrong while reading On Demand.",
                onRetry = retry,
                modifier = bodyModifier,
            )
            items.isEmpty() -> {
                val selectedName = selectedCategory?.name
                val searching = trimmedQuery.isNotEmpty()
                val clearSearch: () -> Unit = { query = "" }
                val refreshOnDemand: () -> Unit = { repo.refreshNow() }
                LtvEmptyState(
                    icon = if (searching) Icons.Default.Search else Icons.Default.PlayArrow,
                    title = when {
                        searching -> "No matches for \"$trimmedQuery\""
                        selectedName != null -> "Nothing in \"$selectedName\""
                        kind == VodKind.MOVIE -> "No movies here yet"
                        else -> "No series here yet"
                    },
                    message = when {
                        searching -> "Try a different name, or clear the search to see every title again."
                        selectedName != null -> "Pick another category or All above, or refresh On Demand for new titles."
                        kind == VodKind.MOVIE ->
                            "Your sources don't list any movies yet. They're imported when a source is added or refreshed."
                        else ->
                            "Your sources don't list any series yet. They're imported when a source is added or refreshed."
                    },
                    actionText = if (searching) "Clear search" else "Refresh On Demand",
                    actionIcon = if (searching) null else Icons.Default.Refresh,
                    onAction = if (searching) clearSearch else refreshOnDemand,
                    modifier = bodyModifier,
                )
            }
            else -> LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Adaptive(minSize = 108.dp),
                modifier = bodyModifier,
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 2.dp,
                    bottom = bottomPadding + 24.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                gridItems(items, key = { item -> item.uid }) { item ->
                    LtvVodPosterCard(
                        repo = repo,
                        item = item,
                        version = version,
                        onClick = {
                            hideKeyboard()
                            if (item.kind == VodKind.SERIES) {
                                selectedSeries = item
                            } else {
                                scope.launch {
                                    val url = runCatching { repo.movieUrl(item) }.getOrNull()
                                    if (url.isNullOrBlank()) {
                                        onNotify(
                                            "Couldn't build a play link for \"${VodTitles.displayTitle(item.name)}\"."
                                        )
                                    } else {
                                        startVodPlayback(
                                            url = url,
                                            title = VodTitles.displayTitle(item.name),
                                            poster = item.icon,
                                            subtitle = movieSubtitle(item),
                                            plot = null,
                                            playlistId = item.playlistId,
                                            playlists = playlists,
                                            onPlay = onPlay,
                                        )
                                    }
                                }
                            }
                        },
                    )
                }
                if (more) {
                    item(key = "od-load-more", span = { GridItemSpan(maxLineSpan) }) {
                        Box(
                            Modifier.fillMaxWidth().padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (loadingMore) {
                                CircularProgressIndicator(
                                    color = LiveTvIosColors.accent,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(22.dp),
                                )
                            } else {
                                LtvPillButton(text = "Load more", onClick = loadMore)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Shown on the On Demand tab while nothing has been imported (or the first import is running). */
@Composable
private fun IosOnDemandNoContent(
    statusLoading: Boolean,
    statusMessage: String?,
    playlists: List<PlaylistSource>?,
    onRetry: () -> Unit,
    onAddSource: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val problem = statusMessage?.takeIf { it.isNotBlank() }
    if (statusLoading) {
        LtvLoadingState(
            modifier = modifier.fillMaxSize(),
            label = problem ?: "Importing movies and series…",
        )
        return
    }
    val hasSources = !playlists.isNullOrEmpty()
    Column(modifier.fillMaxSize()) {
        if (problem != null) {
            LtvErrorBanner(
                text = problem,
                onRetry = onRetry,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        LtvEmptyState(
            icon = Icons.Default.PlayArrow,
            title = "No movies or series yet",
            message = if (!hasSources) {
                "Add an Xtream login or an M3U playlist in Playlists. Movies and series from sources with On Demand import turned on show up here automatically."
            } else {
                "Your sources haven't sent any movies or series yet. The import runs in the background after a source is added or refreshed; refresh to try again."
            },
            actionText = if (!hasSources) "Add source" else "Refresh On Demand",
            actionIcon = if (!hasSources) null else Icons.Default.Refresh,
            onAction = if (!hasSources) onAddSource else onRetry,
            modifier = Modifier.fillMaxWidth().weight(1f),
        )
    }
}

// ---- Poster grid -------------------------------------------------------------

/** One title in the On Demand grid: poster (with any "Fix poster" result), name, year, rating, genre. */
@Composable
private fun LtvVodPosterCard(
    repo: OnDemandRepository,
    item: VodItem,
    version: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // A poster fixed with "Fix poster" (cached by the repository) wins over the provider's own.
    val fixedPoster by produceState<String?>(null, item.uid, version) {
        value = runCatching { repo.cachedPoster(item)?.first?.takeIf { it.isNotBlank() } }.getOrNull()
    }
    val art = fixedPoster ?: item.icon?.takeIf { it.isNotBlank() }
    val title = VodTitles.displayTitle(item.name)
    Column(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
    ) {
        val shape = RoundedCornerShape(10.dp)
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .clip(shape)
                .background(LiveTvIosColors.surfaceRaised),
            contentAlignment = Alignment.Center,
        ) {
            if (art != null) {
                AsyncImage(
                    model = art,
                    contentDescription = title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Text(
                    text = title.trim().take(2).uppercase().ifBlank { "?" },
                    color = LiveTvIosColors.textMuted,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            if (item.kind == VodKind.SERIES) {
                LtvTag(
                    text = "SERIES",
                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp),
                    background = Color(0xCC000000),
                    foreground = Color.White,
                )
            }
        }
        Spacer(Modifier.height(5.dp))
        Text(
            text = title,
            color = LiveTvIosColors.text,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val meta = listOfNotNull(
            item.year?.toString(),
            item.rating?.takeIf { it.isNotBlank() && it != "0" }?.let { "★ $it" },
        ).joinToString(" · ")
        if (meta.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = meta,
                color = LiveTvIosColors.textSecondary,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val genre = item.genre?.takeIf { it.isNotBlank() }
        if (genre != null) {
            Text(
                text = genre,
                color = LiveTvIosColors.textMuted,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// ---- Series details -----------------------------------------------------------

/** One series inside the On Demand tab: artwork, plot, season chips and its episode list. */
@Composable
private fun IosVodSeriesDetails(
    repo: OnDemandRepository,
    item: VodItem,
    playlists: List<PlaylistSource>?,
    version: Int,
    bottomPadding: Dp,
    onBack: () -> Unit,
    onPlay: (IosVodPlayback) -> Unit,
    onNotify: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val title = VodTitles.displayTitle(item.name)
    var info by remember(item.uid) { mutableStateOf<VodInfo?>(null) }
    var loading by remember(item.uid) { mutableStateOf(true) }
    var failed by remember(item.uid) { mutableStateOf(false) }
    var attempt by remember(item.uid) { mutableStateOf(0) }
    var season by remember(item.uid) { mutableStateOf<Int?>(null) }

    val fixedPoster by produceState<String?>(null, item.uid, version) {
        value = runCatching { repo.cachedPoster(item)?.first?.takeIf { it.isNotBlank() } }.getOrNull()
    }

    LaunchedEffect(item.uid, attempt) {
        loading = true
        failed = false
        val loaded = runCatching { repo.info(item) }.getOrNull()
        info = loaded
        failed = loaded == null
        season = loaded?.episodes?.firstOrNull()?.season
        loading = false
    }

    val episodes = info?.episodes.orEmpty()
    val seasons = episodes.map { it.season }.distinct().sorted()
    val shownSeason = season ?: seasons.firstOrNull()
    val seasonEpisodes = episodes.filter { it.season == shownSeason }

    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp, top = 6.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable(onClick = onBack)
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = LiveTvIosColors.text,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = "Series",
                    color = LiveTvIosColors.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            Spacer(Modifier.width(4.dp))
            Text(
                text = title,
                color = LiveTvIosColors.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        when {
            failed -> LtvErrorState(
                title = "Couldn't load this series",
                message = "The provider didn't send details for this title. Check the source, then try again.",
                onRetry = { attempt += 1 },
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
            loading && info == null -> LtvLoadingState(
                modifier = Modifier.fillMaxWidth().weight(1f),
                label = "Loading series details…",
            )
            else -> LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(bottom = bottomPadding + 24.dp),
            ) {
                item(key = "vod-series-header") {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                        val backdrop = info?.backdrop?.takeIf { it.isNotBlank() }
                        if (backdrop != null) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(148.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(LiveTvIosColors.surfaceRaised),
                            ) {
                                AsyncImage(
                                    model = backdrop,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            Spacer(Modifier.height(12.dp))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            val art = fixedPoster
                                ?: info?.cover?.takeIf { it.isNotBlank() }
                                ?: item.icon?.takeIf { it.isNotBlank() }
                            Box(
                                Modifier
                                    .width(104.dp)
                                    .aspectRatio(2f / 3f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(LiveTvIosColors.surfaceRaised),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (art != null) {
                                    AsyncImage(
                                        model = art,
                                        contentDescription = title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                } else {
                                    Text(
                                        text = title.trim().take(2).uppercase().ifBlank { "?" },
                                        color = LiveTvIosColors.textMuted,
                                        fontSize = 20.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = title,
                                    color = LiveTvIosColors.text,
                                    fontSize = 18.sp,
                                    lineHeight = 23.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val releaseYear = item.year?.toString()
                                    ?: info?.releaseDate?.takeIf { it.isNotBlank() }
                                val meta = listOfNotNull(
                                    releaseYear,
                                    info?.genre?.takeIf { it.isNotBlank() },
                                    item.rating?.takeIf { it.isNotBlank() && it != "0" }?.let { "★ $it" },
                                    info?.durationText?.takeIf { it.isNotBlank() },
                                ).joinToString(" · ")
                                if (meta.isNotBlank()) {
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = meta,
                                        color = LiveTvIosColors.textSecondary,
                                        fontSize = 12.sp,
                                        lineHeight = 16.sp,
                                    )
                                }
                                val tags = listOfNotNull(
                                    info?.tech?.quality,
                                    episodes.size.takeIf { it > 0 }?.let {
                                        "$it episode${if (it == 1) "" else "s"}"
                                    },
                                )
                                if (tags.isNotEmpty()) {
                                    Spacer(Modifier.height(8.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        tags.forEach { tag -> LtvTag(text = tag) }
                                    }
                                }
                            }
                        }
                        val plot = info?.plot?.takeIf { it.isNotBlank() }
                        if (plot != null) {
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = plot,
                                color = LiveTvIosColors.textSecondary,
                                fontSize = 13.sp,
                                lineHeight = 19.sp,
                            )
                        }
                    }
                }
                if (seasons.size > 1) {
                    item(key = "vod-series-seasons") {
                        LazyRow(
                            modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(seasons, key = { s -> "vod-season:$s" }) { s ->
                                LtvGroupChip(
                                    label = "Season $s",
                                    count = episodes.count { it.season == s },
                                    selected = shownSeason == s,
                                    onClick = { season = s },
                                )
                            }
                        }
                    }
                }
                item(key = "vod-series-episodes-title") {
                    Text(
                        text = "Episodes",
                        color = LiveTvIosColors.text,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 4.dp),
                    )
                }
                if (seasonEpisodes.isEmpty()) {
                    item(key = "vod-series-no-episodes") {
                        LtvInlineEmptyCard(
                            title = "No episodes listed",
                            message = "The provider didn't send an episode list for this series yet.",
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                } else {
                    itemsIndexed(
                        items = seasonEpisodes,
                        key = { index, ep -> "vod-ep:${ep.season}:${ep.episode}:${ep.id}:$index" },
                    ) { _, ep ->
                        LtvVodEpisodeRow(
                            episode = ep,
                            onClick = {
                                val url = ep.url
                                if (url.isBlank()) {
                                    onNotify("This episode has no stream link.")
                                } else {
                                    val poster = ep.image ?: info?.cover ?: item.icon
                                    startVodPlayback(
                                        url = url,
                                        title = "$title  S${ep.season}E${ep.episode}",
                                        poster = poster,
                                        subtitle = episodeSubtitle(ep),
                                        plot = ep.plot,
                                        playlistId = item.playlistId,
                                        playlists = playlists,
                                        onPlay = onPlay,
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

/** One episode row: small still (or episode number), season/episode tag, title, length and plot snippet. */
@Composable
private fun LtvVodEpisodeRow(
    episode: VodEpisode,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .width(56.dp)
                .height(36.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(LiveTvIosColors.surfaceRaised),
            contentAlignment = Alignment.Center,
        ) {
            val image = episode.image
            if (!image.isNullOrBlank()) {
                AsyncImage(
                    model = image,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Text(
                    text = "E${episode.episode}",
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
        Column(Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "S${episode.season}E${episode.episode}",
                    color = LiveTvIosColors.accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
                Text(
                    text = episode.title.ifBlank { "Episode ${episode.episode}" },
                    color = LiveTvIosColors.text,
                    fontSize = 14.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            val meta = listOfNotNull(
                formatDurationSeconds(episode.tech?.durationSecs),
                episode.tech?.quality?.takeIf { it.isNotBlank() },
            ).joinToString(" · ")
            if (meta.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = meta,
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val plot = episode.plot
            if (!plot.isNullOrBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = plot,
                    color = LiveTvIosColors.textMuted,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(
            imageVector = Icons.Default.PlayArrow,
            contentDescription = null,
            tint = LiveTvIosColors.textMuted,
            modifier = Modifier.size(20.dp),
        )
    }
}

// ---- Playback helpers ---------------------------------------------------------

/**
 * Starts a movie or episode: notes it in [VodResume] (keeping any saved position) and hands the
 * resolved link to the screen's in-screen player. Mirrors Android's `OnDemandDetails`: remember
 * the title first, then start from [VodResume.positionFor]. The player saves progress with
 * [VodResume.save] under `"livetv:" + VodResume.keyFor(url)`.
 */
private fun startVodPlayback(
    url: String,
    title: String,
    poster: String?,
    subtitle: String?,
    plot: String?,
    playlistId: String,
    playlists: List<PlaylistSource>?,
    onPlay: (IosVodPlayback) -> Unit,
) {
    val userAgent = playlists?.firstOrNull { it.id == playlistId }?.userAgent?.trim().orEmpty()
    val headers = if (userAgent.isNotEmpty()) mapOf("User-Agent" to userAgent) else emptyMap()
    VodResume.remember(title, poster, url, headers)
    val startPositionMs = VodResume.positionFor(url).coerceAtLeast(0L)
    onPlay(
        IosVodPlayback(
            url = url,
            title = title,
            headers = headers,
            startPositionMs = startPositionMs,
            subtitle = subtitle,
            plot = plot,
        )
    )
}

private fun movieSubtitle(item: VodItem): String? = listOfNotNull(
    item.year?.toString(),
    item.genre?.takeIf { it.isNotBlank() },
    item.rating?.takeIf { it.isNotBlank() && it != "0" }?.let { "★ $it" },
    item.ext?.takeIf { it.isNotBlank() }?.uppercase(),
).joinToString(" · ").ifBlank { null }

private fun episodeSubtitle(episode: VodEpisode): String? = listOfNotNull(
    "S${episode.season}E${episode.episode}",
    episode.title.takeIf {
        it.isNotBlank() && !it.equals("Episode ${episode.episode}", ignoreCase = true)
    },
    formatDurationSeconds(episode.tech?.durationSecs),
    episode.tech?.quality?.takeIf { it.isNotBlank() },
).joinToString(" · ").ifBlank { null }

/** "45m" / "1h 5m" for a provider's episode length in seconds; null when unknown. */
private fun formatDurationSeconds(seconds: Int?): String? {
    val s = seconds ?: return null
    if (s <= 0) return null
    val minutes = s / 60
    return when {
        minutes < 1 -> "${s}s"
        minutes < 60 -> "${minutes}m"
        else -> {
            val h = minutes / 60
            val m = minutes % 60
            if (m == 0) "${h}h" else "${h}h ${m}m"
        }
    }
}
