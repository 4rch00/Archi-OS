package com.nuvio.app.youtube.iosapp

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.app.youtube.innertube.YtChannelItem
import com.nuvio.app.youtube.innertube.YtHomeFeed
import com.nuvio.app.youtube.innertube.YtHomeShelf
import com.nuvio.app.youtube.innertube.YtPlaylistItem
import com.nuvio.app.youtube.innertube.YtVideoItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Fetches one shelf-feed page: null [continuation] is the first page. */
internal typealias IosYtFeedLoader = suspend (continuation: String?) -> Result<YtHomeFeed>

/**
 * Shared state for OneTube shelf-feed tabs (Live, Music, Gaming, News, Sports, Playlists,
 * History): first load, manual refresh, retry and continuation paging. Account changes are
 * handled by resetting the state (in-flight results for the previous generation are dropped).
 */
@Stable
internal class IosShelfFeedState(
    private val loader: IosYtFeedLoader,
    private val onRefresh: (() -> Unit)? = null,
) {
    var shelves by mutableStateOf<List<YtHomeShelf>>(emptyList())
    var continuation by mutableStateOf<String?>(null)
    var loaded by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var loadingMore by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var loadMoreError by mutableStateOf<String?>(null)

    private var generation = 0
    private var loadInFlight = false
    private var loadMoreInFlight = false

    /** Drops everything; results of in-flight loads from the previous generation are ignored. */
    fun reset() {
        generation += 1
        shelves = emptyList()
        continuation = null
        loaded = false
        loading = false
        loadingMore = false
        error = null
        loadMoreError = null
        loadInFlight = false
        loadMoreInFlight = false
    }

    suspend fun loadInitial() {
        if (loaded || loadInFlight) return
        fetchFirstPage()
    }

    suspend fun refresh() {
        if (loadInFlight) return
        onRefresh?.invoke()
        fetchFirstPage()
    }

    suspend fun retry() {
        if (loadInFlight) return
        fetchFirstPage()
    }

    private suspend fun fetchFirstPage() {
        if (loadInFlight) return
        val myGeneration = generation
        loadInFlight = true
        loading = true
        error = null
        loadMoreError = null
        try {
            val result = loader(null)
            if (myGeneration != generation) return
            result.fold(
                onSuccess = { feed ->
                    shelves = feed.shelves
                    continuation = feed.continuation
                    loaded = true
                },
                onFailure = { throwable ->
                    error = throwable.message?.takeIf { it.isNotBlank() } ?: "Couldn't load this feed"
                    if (shelves.isEmpty()) loaded = false
                },
            )
        } finally {
            if (myGeneration == generation) {
                loading = false
                loadInFlight = false
            }
        }
    }

    suspend fun loadMore() {
        if (loading || loadMoreInFlight) return
        val token = continuation?.takeIf { it.isNotBlank() } ?: return
        val myGeneration = generation
        loadMoreInFlight = true
        loadingMore = true
        loadMoreError = null
        try {
            val result = loader(token)
            if (myGeneration != generation) return
            result.fold(
                onSuccess = { feed ->
                    if (feed.shelves.isNotEmpty()) shelves = shelves + feed.shelves
                    // Stop if the server repeats the same token without adding shelves.
                    continuation = if (feed.shelves.isEmpty() && feed.continuation == token) {
                        null
                    } else {
                        feed.continuation
                    }
                },
                onFailure = { throwable ->
                    loadMoreError = throwable.message?.takeIf { it.isNotBlank() } ?: "Couldn't load more"
                },
            )
        } finally {
            if (myGeneration == generation) {
                loadingMore = false
                loadMoreInFlight = false
            }
        }
    }
}

/**
 * One shelf-feed tab (Live, Music, Gaming, News, Sports, Playlists, History): a vertical list of
 * the Home-style shelf rows with feed previews, continuation paging and loading/error/empty states.
 */
@Composable
internal fun IosShelfFeedTab(
    state: IosShelfFeedState,
    listState: LazyListState,
    bottomPadding: Dp,
    hideShorts: Boolean,
    previewEnabled: Boolean,
    scope: CoroutineScope,
    emptyTitle: String,
    emptyMessage: String,
    errorTitle: String,
    onOpenVideo: (YtVideoItem) -> Unit,
    onOpenChannel: (YtChannelItem) -> Unit,
    onOpenPlaylist: (YtPlaylistItem) -> Unit,
    onOpenShorts: (List<YtVideoItem>, Int, String?) -> Unit,
    modifier: Modifier = Modifier,
    headerTitle: String? = null,
) {
    val nearEnd by remember(listState) {
        derivedStateOf {
            val info = listState.layoutInfo
            val total = info.totalItemsCount
            total > 0 && (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= total - 2
        }
    }
    LaunchedEffect(
        nearEnd,
        state.loaded,
        state.loading,
        state.loadingMore,
        state.shelves.size,
        state.continuation,
        state.loadMoreError,
    ) {
        if (
            nearEnd &&
            state.loaded &&
            !state.loading &&
            !state.loadingMore &&
            state.continuation != null &&
            state.loadMoreError == null
        ) {
            state.loadMore()
        }
    }

    val rowTrackers = remember { mutableStateMapOf<Int, IosHomeRowTracker>() }
    var listBounds by remember { mutableStateOf(Rect.Zero) }
    val activePreviewKey by rememberIosActivePreviewKey(
        enabled = previewEnabled,
        isScrolling = {
            listState.isScrollInProgress || rowTrackers.values.any { it.state.isScrollInProgress }
        },
        candidates = { iosHomePreviewCandidates(listBounds, rowTrackers) },
    )

    when {
        state.shelves.isEmpty() && state.error != null -> IosErrorState(
            message = state.error.orEmpty(),
            onRetry = { scope.launch { state.retry() } },
            modifier = modifier.fillMaxSize(),
            title = errorTitle,
        )
        state.shelves.isEmpty() && (!state.loaded || state.loading) -> IosLoadingState(
            modifier = modifier.fillMaxSize(),
            label = "Loading\u2026",
        )
        state.shelves.isEmpty() -> IosEmptyState(
            title = emptyTitle,
            message = emptyMessage,
            actionText = "Refresh",
            actionIcon = Icons.Default.Refresh,
            onAction = { scope.launch { state.refresh() } },
            modifier = modifier.fillMaxSize(),
        )
        else -> LazyColumn(
            state = listState,
            modifier = modifier
                .fillMaxSize()
                .onGloballyPositioned { listBounds = it.boundsInRoot() },
            contentPadding = PaddingValues(top = 2.dp, bottom = bottomPadding + 24.dp),
        ) {
            if (!headerTitle.isNullOrBlank()) {
                item(key = "feed-header") {
                    IosSectionHeader(title = headerTitle)
                }
            }
            if (state.error != null) {
                item(key = "feed-error") {
                    IosInlineError(
                        message = state.error.orEmpty(),
                        onRetry = { scope.launch { state.retry() } },
                    )
                }
            }
            itemsIndexed(
                state.shelves,
                key = { index, _ -> "feed-shelf-$index" },
            ) { index, shelf ->
                IosHomeShelfSection(
                    shelf = shelf,
                    shelfIndex = index,
                    rowTrackers = rowTrackers,
                    hideShorts = hideShorts,
                    previewEnabled = previewEnabled,
                    activePreviewKey = activePreviewKey,
                    onOpenVideo = onOpenVideo,
                    onOpenChannel = onOpenChannel,
                    onOpenPlaylist = onOpenPlaylist,
                    onOpenShorts = onOpenShorts,
                )
            }
            item(key = "feed-footer") {
                IosListFooter(
                    loading = state.loadingMore,
                    error = state.loadMoreError,
                    hasMore = state.continuation != null,
                    onRetry = { scope.launch { state.loadMore() } },
                    endMessage = if (state.continuation == null) "You're all caught up" else null,
                )
            }
        }
    }
}

/** Two-column grid of the Shorts feed, with continuation paging; tapping opens the vertical viewer. */
@Composable
internal fun IosShortsGridTab(
    state: IosShortsState,
    scope: CoroutineScope,
    bottomPadding: Dp,
    onOpenShorts: (List<YtVideoItem>, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(state) { state.loadInitial() }
    val nearEnd by remember(listState) {
        derivedStateOf {
            val info = listState.layoutInfo
            val total = info.totalItemsCount
            total > 0 && (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= total - 2
        }
    }
    LaunchedEffect(
        nearEnd,
        state.loading,
        state.loadingMore,
        state.videos.size,
        state.continuation,
        state.loadMoreError,
    ) {
        if (
            nearEnd &&
            !state.loading &&
            !state.loadingMore &&
            state.continuation != null &&
            state.loadMoreError == null
        ) {
            state.loadMore()
        }
    }

    when {
        state.videos.isEmpty() && state.error != null -> IosErrorState(
            title = "Couldn't load Shorts",
            message = state.error.orEmpty(),
            onRetry = { scope.launch { state.retry() } },
            modifier = modifier.fillMaxSize(),
        )
        state.videos.isEmpty() && (state.loading || !state.loaded) -> IosLoadingState(
            modifier = modifier.fillMaxSize(),
            label = "Loading Shorts\u2026",
        )
        state.videos.isEmpty() -> IosEmptyState(
            title = "No Shorts",
            message = "There are no Shorts to watch right now.",
            actionText = "Retry",
            actionIcon = Icons.Default.Refresh,
            onAction = { scope.launch { state.retry() } },
            modifier = modifier.fillMaxSize(),
        )
        else -> BoxWithConstraints(modifier.fillMaxSize()) {
            val rowWidth = maxWidth
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 6.dp, bottom = bottomPadding + 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (state.error != null) {
                    item(key = "shorts-grid-error") {
                        IosInlineError(
                            message = state.error.orEmpty(),
                            onRetry = { scope.launch { state.retry() } },
                        )
                    }
                }
                val rows = state.videos.chunked(2)
                itemsIndexed(rows, key = { index, _ -> "shorts-grid-row-$index" }) { rowIndex, row ->
                    val cardWidth = ((rowWidth - 32.dp - 12.dp) / 2).coerceAtLeast(110.dp)
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        row.forEachIndexed { position, short ->
                            IosShortCard(
                                video = short,
                                onClick = { onOpenShorts(state.videos, rowIndex * 2 + position) },
                                width = cardWidth,
                            )
                        }
                        if (row.size == 1) {
                            Spacer(Modifier.width(cardWidth))
                        }
                    }
                }
                item(key = "shorts-grid-footer") {
                    IosListFooter(
                        loading = state.loadingMore,
                        error = state.loadMoreError,
                        hasMore = state.continuation != null,
                        onRetry = { scope.launch { state.loadMore() } },
                        endMessage = if (state.continuation == null) "You're all caught up" else null,
                    )
                }
            }
        }
    }
}

/** Prompt shown on account-only tabs (Subscriptions, Playlists, Channels) while signed out. */
@Composable
internal fun IosSignInPrompt(
    title: String,
    message: String,
    onSignIn: () -> Unit,
    modifier: Modifier = Modifier,
) {
    IosEmptyState(
        title = title,
        message = message,
        actionText = "Sign in",
        onAction = onSignIn,
        modifier = modifier,
    )
}

/** Channels tab: the channels subscribed to on the signed-in YouTube account. */
@Composable
internal fun IosChannelsTab(
    state: IosSubscriptionsState,
    signedIn: Boolean,
    scope: CoroutineScope,
    bottomPadding: Dp,
    onOpenChannel: (YtChannelItem) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!signedIn) {
        IosSignInPrompt(
            title = "Sign in to see your channels",
            message = "Channels you subscribe to on YouTube show up here.",
            onSignIn = onOpenSettings,
            modifier = modifier.fillMaxSize(),
        )
        return
    }
    LaunchedEffect(state, signedIn) {
        if (!state.loaded) state.load()
    }
    val channels = remember(state.shelves) { state.channels() }
    when {
        channels.isEmpty() && state.error != null -> IosErrorState(
            title = "Couldn't load channels",
            message = state.error.orEmpty(),
            onRetry = { scope.launch { state.retry() } },
            modifier = modifier.fillMaxSize(),
        )
        channels.isEmpty() && (!state.loaded || state.loading) -> IosLoadingState(
            modifier = modifier.fillMaxSize(),
            label = "Loading channels\u2026",
        )
        channels.isEmpty() -> IosEmptyState(
            title = "No subscribed channels",
            message = "Subscribe to channels on YouTube and they show up here.",
            actionText = "Refresh",
            actionIcon = Icons.Default.Refresh,
            onAction = { scope.launch { state.refresh() } },
            modifier = modifier.fillMaxSize(),
        )
        else -> BoxWithConstraints(modifier.fillMaxSize()) {
            val columns = (maxWidth / 148.dp).toInt().coerceIn(2, 6)
            val rows = channels.chunked(columns)
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 4.dp, bottom = bottomPadding + 24.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (state.error != null) {
                    item(key = "channels-error") {
                        IosInlineError(
                            message = state.error.orEmpty(),
                            onRetry = { scope.launch { state.retry() } },
                        )
                    }
                }
                item(key = "channels-header") {
                    IosSectionHeader(title = "Your channels")
                }
                itemsIndexed(rows, key = { index, _ -> "channels-row-$index" }) { _, row ->
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        row.forEach { channel ->
                            IosChannelCard(
                                channel = channel,
                                onClick = { onOpenChannel(channel) },
                            )
                        }
                    }
                }
            }
        }
    }
}
