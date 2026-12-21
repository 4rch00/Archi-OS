package com.nuvio.app.livetv.iosapp

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.livetv.model.LiveTvSettings
import com.nuvio.app.livetv.model.LiveUserState
import com.nuvio.app.livetv.model.PlaylistSource
import com.nuvio.app.livetv.ondemand.OnDemandRepository
import com.nuvio.app.livetv.ondemand.VodCategory
import com.nuvio.app.livetv.ondemand.VodEpisode
import com.nuvio.app.livetv.ondemand.VodInfo
import com.nuvio.app.livetv.ondemand.VodItem
import com.nuvio.app.livetv.ondemand.VodKind
import com.nuvio.app.livetv.ondemand.VodResume
import com.nuvio.app.livetv.ondemand.VodSort
import com.nuvio.app.livetv.ondemand.VodTitles
import com.nuvio.app.livetv.parental.ParentalControls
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
    userState: LiveUserState? = null,
    settings: LiveTvSettings = LiveTvSettings(),
) {
    val hasContent by repo.hasContent.collectAsState()
    val version by repo.version.collectAsState()
    val status by repo.status.collectAsState()
    val session = remember { IosLiveTvSession }
    val unlockedIds by session.unlockedGroups.collectAsState()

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
    // Sort picked for the selected category (or "all:" + kind when All is selected).
    var sort by remember { mutableStateOf(VodSort.DEFAULT) }
    var sortSeed by remember { mutableStateOf(1L) }
    var showSortPicker by remember { mutableStateOf(false) }
    var manageCategories by remember { mutableStateOf(false) }
    var askPinFor by remember { mutableStateOf<VodCategory?>(null) }
    val scope = rememberCoroutineScope()
    val gridState = rememberLazyGridState()
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    // Tapping a title opens the in-screen player or series details; put the keyboard away first.
    val hideKeyboard: () -> Unit = {
        keyboard?.hide()
        focusManager.clearFocus()
    }

    // Your On Demand category settings: hidden categories, names, order, sorts and PIN locks.
    val hiddenCategories = userState?.vodHiddenCategories.orEmpty()
    val groupOrder = userState?.vodGroupOrder.orEmpty()
    val groupNames = userState?.vodGroupNames.orEmpty()
    val sorts = userState?.vodSorts.orEmpty()
    val lockedGroupIds = userState?.lockedGroups.orEmpty()

    val selectedCategory = categories.firstOrNull { it.uid == categoryUid }
    val trimmedQuery = query.trim()

    // Categories hidden on this kind, for the "Show hidden" chip.
    val hiddenForKind = remember(hiddenCategories, kind) {
        hiddenCategories.filter { it.startsWith(kind.key + ":") }.toSet()
    }

    // Categories that need the parental PIN right now: locked by hand ("vod:" + uid in
    // lockedGroups) or, with "Lock adult categories automatically" on, an adult-looking name.
    val lockedCategories = remember(
        categories,
        lockedGroupIds,
        settings.parentalPin,
        settings.lockAdultContent,
        groupNames,
        unlockedIds,
    ) {
        if (settings.parentalPin.length < 4) {
            emptySet<String>()
        } else {
            categories.filter { category ->
                val lockId = "vod:${category.uid}"
                if (lockId in unlockedIds) return@filter false
                lockId in lockedGroupIds ||
                    (settings.lockAdultContent && (
                        ParentalControls.isAdult(category.name) ||
                            ParentalControls.isAdult(groupNames[category.uid].orEmpty())
                    ))
            }.map { it.uid }.toSet()
        }
    }
    // What the list and search leave out: hidden categories plus locked ones not opened yet.
    val hiddenNow = remember(hiddenCategories, lockedCategories) { hiddenCategories + lockedCategories }

    // The provider's categories for this kind as you arranged them (names, order, hidden left out).
    val displayCategories = remember(categories, hiddenCategories, groupOrder, groupNames) {
        val rank = groupOrder.withIndex().associate { it.value to it.index }
        categories.filter { it.uid !in hiddenCategories }
            .sortedBy { rank[it.uid] ?: Int.MAX_VALUE }
            .map { category ->
                val renamed = groupNames[category.uid]?.takeIf { it.isNotBlank() }
                if (renamed != null) category.copy(name = renamed) else category
            }
    }
    val selectedCategoryLabel = selectedCategory?.let { category ->
        groupNames[category.uid]?.takeIf { it.isNotBlank() } ?: category.name
    }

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
    // A category you hid (or locked) while it was selected drops the selection.
    LaunchedEffect(hiddenNow) {
        val current = categoryUid
        if (current != null && current in hiddenNow) categoryUid = null
    }

    // Each list remembers the sort you picked there (or the default sort from Settings).
    val sortKey = categoryUid ?: "all:${kind.key}"
    LaunchedEffect(kind, categoryUid, sorts, settings.vodDefaultSort) {
        val saved = sorts[sortKey] ?: settings.vodDefaultSort.takeIf { it != "DEFAULT" }
        val parsed = VodSort.parse(saved)
        if (parsed != null) {
            sort = parsed.first
            sortSeed = parsed.second
        } else {
            sort = VodSort.DEFAULT
            sortSeed = 1L
        }
    }

    // First page (or search results), reloaded whenever the filters or the catalog change.
    // Typing in the search box waits a moment so each letter doesn't start its own search.
    LaunchedEffect(
        kind,
        selectedCategory?.uid,
        trimmedQuery,
        version,
        attempt,
        hasContent,
        hiddenNow,
        sort,
        sortSeed,
    ) {
        if (!hasContent) return@LaunchedEffect
        loading = true
        loadError = null
        if (trimmedQuery.isNotEmpty()) delay(300L)
        try {
            val first = if (trimmedQuery.isNotEmpty()) {
                repo.search(kind, trimmedQuery, hiddenNow, sort = sort)
            } else {
                repo.items(
                    kind = kind,
                    category = selectedCategory,
                    hidden = hiddenNow,
                    newestFirst = false,
                    limit = VOD_PAGE_SIZE,
                    offset = 0,
                    sort = sort,
                    seed = sortSeed,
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
    LaunchedEffect(kind, selectedCategory?.uid, trimmedQuery, sort, sortSeed) {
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
                        hidden = hiddenNow,
                        newestFirst = false,
                        limit = VOD_PAGE_SIZE,
                        offset = items.size,
                        sort = sort,
                        seed = sortSeed,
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

    val pickSort: (VodSort) -> Unit = { picked ->
        val encoded = VodSort.encode(picked)
        val parsedPick = VodSort.parse(encoded)
        sort = picked
        sortSeed = parsedPick?.second ?: 1L
        scope.launch {
            try {
                session.setVodSort(sortKey, encoded)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val saved = VodSort.parse(sorts[sortKey] ?: settings.vodDefaultSort.takeIf { it != "DEFAULT" })
                sort = saved?.first ?: VodSort.DEFAULT
                sortSeed = saved?.second ?: 1L
                onNotify("Couldn't save the sort: ${e.message ?: "unknown error"}")
            }
        }
    }
    val clearSort: (String?) -> Unit = { uid ->
        scope.launch {
            try {
                if (uid == null) session.setVodSorts(emptyMap()) else session.setVodSort(uid, null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                onNotify("Couldn't reset the sort: ${e.message ?: "unknown error"}")
            }
        }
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
            Spacer(Modifier.weight(1f))
            LtvVodRoundIconButton(
                icon = Icons.Default.Sort,
                contentDescription = "Sort titles",
                active = sort != VodSort.DEFAULT,
                onClick = { showSortPicker = true },
            )
            LtvVodRoundIconButton(
                icon = Icons.Default.Edit,
                contentDescription = "Edit categories",
                active = hiddenCategories.isNotEmpty() || groupNames.isNotEmpty() || groupOrder.isNotEmpty(),
                onClick = { manageCategories = true },
            )
        }
        LtvSearchField(
            value = query,
            onValueChange = { query = it },
            placeholder = if (kind == VodKind.MOVIE) "Search movies" else "Search series",
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        )
        // Category chips (hidden categories left out, your order and names applied); hidden while
        // searching, because search covers the whole kind, like Android.
        if (trimmedQuery.isEmpty()) {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(key = "od-cat-all") {
                    val hideKeys = hiddenNow
                    val total = displayCategories.filter { it.uid !in hideKeys }.sumOf { it.count }
                    LtvGroupChip(
                        label = "All",
                        count = total.takeIf { it > 0 },
                        selected = selectedCategory == null,
                        onClick = { categoryUid = null },
                    )
                }
                items(displayCategories, key = { category -> "od-cat:${category.uid}" }) { category ->
                    val selected = categoryUid == category.uid
                    val locked = category.uid in lockedCategories
                    LtvGroupChip(
                        label = category.name,
                        count = category.count,
                        selected = selected,
                        icon = if (locked) Icons.Default.Lock else null,
                        onClick = {
                            if (locked) {
                                askPinFor = category
                            } else {
                                categoryUid = if (selected) null else category.uid
                            }
                        },
                    )
                }
                if (hiddenForKind.isNotEmpty()) {
                    item(key = "od-cat-hidden") {
                        LtvGroupChip(
                            label = "Show hidden (${hiddenForKind.size})",
                            selected = false,
                            icon = Icons.Default.Visibility,
                            onClick = {
                                scope.launch {
                                    try {
                                        session.updateVodHiddenCategories(show = hiddenForKind, hide = emptySet())
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Throwable) {
                                        onNotify("Couldn't show the hidden categories: ${e.message ?: "unknown error"}")
                                    }
                                }
                            },
                        )
                    }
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
                val selectedName = selectedCategoryLabel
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

    if (showSortPicker) {
        LtvVodSortDialog(
            current = sort,
            hasSavedSort = sorts.containsKey(sortKey),
            hasAnySavedSorts = sorts.isNotEmpty(),
            onPick = { picked ->
                showSortPicker = false
                pickSort(picked)
            },
            onResetThis = {
                showSortPicker = false
                clearSort(sortKey)
            },
            onResetAll = {
                showSortPicker = false
                clearSort(null)
            },
            onDismiss = { showSortPicker = false },
        )
    }

    if (manageCategories) {
        LtvVodCategoriesDialog(
            kind = kind,
            categories = categories,
            onDismiss = { manageCategories = false },
            onNotify = onNotify,
        )
    }

    askPinFor?.let { category ->
        val label = groupNames[category.uid]?.takeIf { it.isNotBlank() } ?: category.name
        LtvPinDialog(
            title = "Enter your PIN to open \"$label\"",
            expected = settings.parentalPin,
            onPin = {
                askPinFor = null
                session.unlockGroups(setOf("vod:${category.uid}"))
                categoryUid = category.uid
            },
            onDismiss = { askPinFor = null },
        )
    }
}

/** Small round icon button used in the On Demand header (sort, edit categories). */
@Composable
private fun LtvVodRoundIconButton(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(LiveTvIosColors.surface)
            .border(1.dp, LiveTvIosColors.border, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (active) LiveTvIosColors.accent else LiveTvIosColors.textSecondary,
            modifier = Modifier.size(18.dp),
        )
    }
}

/** Sort picker for the current On Demand list (category or All for this kind). */
@Composable
private fun LtvVodSortDialog(
    current: VodSort,
    hasSavedSort: Boolean,
    hasAnySavedSorts: Boolean,
    onPick: (VodSort) -> Unit,
    onResetThis: () -> Unit,
    onResetAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    PlatformBackHandler(enabled = true) { onDismiss() }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.68f))
            .clickable(onClick = onDismiss)
            .padding(horizontal = 24.dp, vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        val shape = RoundedCornerShape(18.dp)
        Column(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(LiveTvIosColors.surface)
                .border(1.dp, LiveTvIosColors.border, shape)
                .pointerInput(Unit) { detectTapGestures { } }
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            Text(
                text = "Sort by",
                color = LiveTvIosColors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "Saved for the list you are looking at (this category, or All for this kind).",
                color = LiveTvIosColors.textSecondary,
                fontSize = 11.sp,
                lineHeight = 15.sp,
            )
            Spacer(Modifier.height(6.dp))
            VodSort.entries.forEach { option ->
                val selected = option == current
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onPick(option) }
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = option.label,
                        color = if (selected) LiveTvIosColors.accent else LiveTvIosColors.text,
                        fontSize = 14.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (selected) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = "Selected",
                            tint = LiveTvIosColors.accent,
                            modifier = Modifier.size(17.dp),
                        )
                    }
                }
            }
            if (hasSavedSort || hasAnySavedSorts) {
                Spacer(Modifier.height(6.dp))
                LtvDivider()
                Spacer(Modifier.height(8.dp))
                if (hasSavedSort) {
                    LtvPillButton(
                        text = "Use default sort for this list",
                        onClick = onResetThis,
                        icon = Icons.Default.Refresh,
                    )
                }
                if (hasSavedSort && hasAnySavedSorts) Spacer(Modifier.height(6.dp))
                if (hasAnySavedSorts) {
                    LtvPillButton(
                        text = "Reset all sort choices",
                        onClick = onResetAll,
                        icon = Icons.Default.Refresh,
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LtvPillButton(text = "Cancel", onClick = onDismiss)
            }
        }
    }
}

/**
 * "Edit categories": hide or show the provider's categories, rename them (tap a name), reorder
 * them with the arrows and lock/unlock them with the parental PIN. Changes to visibility, order
 * and names are saved together on Done ([IosLiveTvSession.saveVodGroups]); locks apply at once.
 */
@Composable
private fun LtvVodCategoriesDialog(
    kind: VodKind,
    categories: List<VodCategory>,
    onDismiss: () -> Unit,
    onNotify: (String) -> Unit,
) {
    val session = remember { IosLiveTvSession }
    val user by session.userState.collectAsState()
    val settings by session.settings.collectAsState()
    val state = user
    if (state == null) {
        PlatformBackHandler(enabled = true) { onDismiss() }
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.68f))
                .clickable(onClick = onDismiss)
                .padding(horizontal = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            LtvLoadingBanner(text = "Loading categories…")
        }
    } else {
        LtvVodCategoriesDialogContent(
            kind = kind,
            categories = categories,
            state = state,
            settings = settings,
            onDismiss = onDismiss,
            onNotify = onNotify,
        )
    }
}

@Composable
private fun LtvVodCategoriesDialogContent(
    kind: VodKind,
    categories: List<VodCategory>,
    state: LiveUserState,
    settings: LiveTvSettings,
    onDismiss: () -> Unit,
    onNotify: (String) -> Unit,
) {
    val session = remember { IosLiveTvSession }
    val scope = rememberCoroutineScope()
    PlatformBackHandler(enabled = true) { onDismiss() }

    val kindPrefix = kind.key + ":"
    val savedOrder = state.vodGroupOrder
    val savedHidden = state.vodHiddenCategories
    val savedNames = state.vodGroupNames
    val savedLocked = state.lockedGroups
    val kindUids = remember(categories) { categories.mapTo(LinkedHashSet()) { it.uid } }
    val byUid = remember(categories) { categories.associateBy { it.uid } }
    var order by remember(categories) {
        val rank = savedOrder.withIndex().associate { it.value to it.index }
        mutableStateOf(categories.sortedBy { rank[it.uid] ?: Int.MAX_VALUE }.map { it.uid })
    }
    var hidden by remember(categories) { mutableStateOf(savedHidden) }
    var names by remember(categories) { mutableStateOf(savedNames) }
    var renameTarget by remember { mutableStateOf<VodCategory?>(null) }
    var pinTarget by remember { mutableStateOf<VodCategory?>(null) }
    var busy by remember { mutableStateOf(false) }
    val hasPin = settings.parentalPin.length >= 4

    fun runAction(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                onNotify("Couldn't save the change: ${e.message ?: "unknown error"}")
            } finally {
                busy = false
            }
        }
    }

    val saveAndClose: () -> Unit = {
        if (!busy) {
            val otherHidden = savedHidden.filter { !it.startsWith(kindPrefix) }.toSet()
            val currentHidden = hidden.filter { it.startsWith(kindPrefix) && it in kindUids }.toSet()
            val finalHidden = otherHidden + currentHidden
            val otherOrder = savedOrder.filter { !it.startsWith(kindPrefix) }
            val finalOrder = order.filter { it in kindUids } + otherOrder
            val otherNames = savedNames.filterKeys { !it.startsWith(kindPrefix) }
            val currentNames = names.filterKeys { it.startsWith(kindPrefix) && it in kindUids }
                .filterValues { it.isNotBlank() }
            val finalNames = otherNames + currentNames
            busy = true
            scope.launch {
                try {
                    session.saveVodGroups(finalHidden, finalOrder, finalNames)
                    onDismiss()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    busy = false
                    onNotify("Couldn't save the categories: ${e.message ?: "unknown error"}")
                }
            }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.68f))
            .clickable(onClick = onDismiss)
            .padding(horizontal = 16.dp, vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        val shape = RoundedCornerShape(18.dp)
        Column(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(LiveTvIosColors.surface)
                .border(1.dp, LiveTvIosColors.border, shape)
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(16.dp),
        ) {
            Text(
                text = if (kind == VodKind.MOVIE) "Edit movie categories" else "Edit series categories",
                color = LiveTvIosColors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = "Switch a category off to hide it from the chips and lists. Tap a name to rename it, use the arrows to reorder. Locked categories need your parental PIN.",
                color = LiveTvIosColors.textSecondary,
                fontSize = 11.sp,
                lineHeight = 15.sp,
            )
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LtvPillButton(
                    text = "Show all hidden",
                    onClick = {
                        runAction {
                            session.clearVodHiddenCategories()
                            hidden = emptySet()
                        }
                    },
                    icon = Icons.Default.Visibility,
                    enabled = !busy && (savedHidden.isNotEmpty() || hidden.isNotEmpty()),
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = "${order.size} categor${if (order.size == 1) "y" else "ies"}",
                    color = LiveTvIosColors.textMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.height(8.dp))

            if (order.isEmpty()) {
                LtvInlineEmptyCard(
                    title = "No categories yet",
                    message = "Categories come from your provider's catalog for this kind once it has been imported.",
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 330.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    itemsIndexed(order, key = { _, uid -> uid }) { index, uid ->
                        val category = byUid[uid] ?: return@itemsIndexed
                        val shown = uid !in hidden
                        val customName = names[uid]?.takeIf { it.isNotBlank() }
                        val displayName = customName ?: category.name
                        val lockId = "vod:$uid"
                        val explicitlyLocked = lockId in savedLocked
                        val autoLocked = hasPin && settings.lockAdultContent && (
                            ParentalControls.isAdult(category.name) ||
                                ParentalControls.isAdult(displayName)
                            )
                        LtvVodCategoryEditRow(
                            name = displayName,
                            detail = buildString {
                                append(category.count).append(" title").append(if (category.count == 1) "" else "s")
                                if (customName != null) append(" · renamed")
                                if (autoLocked) append(" · adult (auto-lock)")
                            },
                            shown = shown,
                            locked = explicitlyLocked,
                            canMoveUp = index > 0,
                            canMoveDown = index < order.lastIndex,
                            onShownChange = { show ->
                                hidden = if (show) hidden - uid else hidden + uid
                            },
                            onRename = { renameTarget = category },
                            onToggleLock = {
                                when {
                                    explicitlyLocked -> runAction {
                                        session.setVodCategoryLocked(uid, false)
                                    }
                                    !hasPin -> pinTarget = category
                                    else -> runAction {
                                        session.setVodCategoryLocked(uid, true)
                                    }
                                }
                            },
                            onMoveUp = {
                                if (index > 0) {
                                    val next = order.toMutableList()
                                    val tmp = next[index]
                                    next[index] = next[index - 1]
                                    next[index - 1] = tmp
                                    order = next
                                }
                            },
                            onMoveDown = {
                                if (index < order.lastIndex) {
                                    val next = order.toMutableList()
                                    val tmp = next[index]
                                    next[index] = next[index + 1]
                                    next[index + 1] = tmp
                                    order = next
                                }
                            },
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LtvPillButton(text = "Cancel", onClick = onDismiss, enabled = !busy)
                LtvPillButton(text = "Done", onClick = saveAndClose, accent = true, enabled = !busy)
            }
        }
    }

    renameTarget?.let { category ->
        val uid = category.uid
        LtvTextPromptDialog(
            spec = LtvPromptSpec(
                title = "Rename category",
                label = "Category name",
                initial = names[uid]?.takeIf { it.isNotBlank() } ?: category.name,
                placeholder = category.name,
                hint = "Leave it empty to go back to the provider's name.",
                confirmText = "Save",
                onConfirm = { text ->
                    val trimmed = text.trim()
                    names = if (trimmed.isBlank()) names - uid else names + (uid to trimmed)
                    renameTarget = null
                },
            ),
            onDismiss = { renameTarget = null },
        )
    }

    pinTarget?.let { category ->
        val uid = category.uid
        val label = names[uid]?.takeIf { it.isNotBlank() } ?: category.name
        LtvPinDialog(
            title = "Set a PIN to lock \"$label\"",
            setting = true,
            onPin = { newPin ->
                pinTarget = null
                runAction {
                    session.setParentalPin(newPin)
                    session.setVodCategoryLocked(uid, true)
                }
            },
            onDismiss = { pinTarget = null },
        )
    }
}

/** One category row in "Edit categories": show/hide switch, tap-to-rename name, lock, reorder arrows. */
@Composable
private fun LtvVodCategoryEditRow(
    name: String,
    detail: String,
    shown: Boolean,
    locked: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onShownChange: (Boolean) -> Unit,
    onRename: () -> Unit,
    onToggleLock: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(LiveTvIosColors.surfaceRaised)
            .padding(start = 6.dp, end = 4.dp, top = 6.dp, bottom = 2.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Switch(
                checked = shown,
                onCheckedChange = onShownChange,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = LiveTvIosColors.accent,
                    checkedBorderColor = LiveTvIosColors.accent,
                    uncheckedThumbColor = LiveTvIosColors.textSecondary,
                    uncheckedTrackColor = LiveTvIosColors.surface,
                    uncheckedBorderColor = LiveTvIosColors.border,
                ),
            )
            Column(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onRename)
                    .padding(horizontal = 4.dp, vertical = 4.dp),
            ) {
                Text(
                    text = name,
                    color = if (shown) LiveTvIosColors.text else LiveTvIosColors.textMuted,
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(1.dp))
                Text(
                    text = detail,
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            LtvSmallIconButton(
                icon = if (locked) Icons.Default.Lock else Icons.Default.LockOpen,
                contentDescription = if (locked) "Remove PIN lock" else "Lock with PIN",
                tint = if (locked) LiveTvIosColors.accent else LiveTvIosColors.textSecondary,
                onClick = onToggleLock,
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Spacer(Modifier.weight(1f))
            LtvSmallIconButton(
                icon = Icons.Default.KeyboardArrowUp,
                contentDescription = "Move category up",
                enabled = canMoveUp,
                onClick = onMoveUp,
            )
            LtvSmallIconButton(
                icon = Icons.Default.KeyboardArrowDown,
                contentDescription = "Move category down",
                enabled = canMoveDown,
                onClick = onMoveDown,
            )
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
    val userAgent = playlists?.firstOrNull { it.id == playlistId }?.effectiveUserAgent?.trim().orEmpty()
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
