package com.nuvio.app.youtube.iosapp

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.LocalNuvioBottomNavigationOverlayPadding
import com.nuvio.app.features.youtube.YouTubePlayRequest
import com.nuvio.app.youtube.YouTubeContinueWatchingRepository
import com.nuvio.app.youtube.YouTubeProgress
import com.nuvio.app.youtube.YouTubeSettings
import com.nuvio.app.youtube.innertube.YtChannelItem
import com.nuvio.app.youtube.innertube.YtHomeShelf
import com.nuvio.app.youtube.innertube.YtPlaylistItem
import com.nuvio.app.youtube.innertube.YtSearchResults
import com.nuvio.app.youtube.innertube.YtVideoItem
import com.nuvio.app.youtube.innertube.YouTubei
import kotlinx.coroutines.launch

/** One page on the OneTube navigation stack (base Home/Search sits at the bottom). */
private sealed interface IosYtRoute {
    data class Channel(val state: IosChannelPageState) : IosYtRoute
    data class Playlist(val state: IosPlaylistPageState) : IosYtRoute
    data class Shorts(val state: IosShortsState) : IosYtRoute
}

private enum class IosYouTubeTab(val label: String) {
    Home("Home"),
    Search("Search"),
}

/** The video currently open in the in-screen watch view. */
private data class IosWatchTarget(
    val videoId: String,
    val title: String,
    val poster: String?,
)

/**
 * The OneTube (YouTube) experience for iOS: a Home feed and Search backed by the shared
 * [YouTubei] data client, with an in-screen watch page whose player is a placeholder until the
 * playback milestone lands.
 */
@Composable
fun IosYouTubeScreen(
    modifier: Modifier = Modifier,
    onPlay: (YouTubePlayRequest) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val homeState = remember { IosHomeFeedState() }
    val searchState = remember { IosSearchState() }
    val pageStack = remember { mutableStateListOf<IosYtRoute>() }
    val homeListState = rememberLazyListState()
    var selectedTab by remember { mutableStateOf(IosYouTubeTab.Home) }
    var watchTarget by remember { mutableStateOf<IosWatchTarget?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    // Bumped whenever the settings sheet changes something, so the screen re-reads YouTubeSettings.
    var settingsRevision by remember { mutableStateOf(0) }
    var continueEntries by remember {
        mutableStateOf<List<YouTubeProgress.YouTubeContinueEntry>>(emptyList())
    }
    val bottomPadding = LocalNuvioBottomNavigationOverlayPadding.current
    val hideShorts = remember(settingsRevision) { YouTubeSettings.hideShorts() }

    LaunchedEffect(Unit) {
        homeState.loadInitial()
    }

    LaunchedEffect(Unit) {
        continueEntries = YouTubeProgress.localEntries()
        YouTubeContinueWatchingRepository.refresh()
        YouTubeProgress.changes.collect { _ ->
            continueEntries = YouTubeProgress.localEntries()
            YouTubeContinueWatchingRepository.refresh()
        }
    }

    val openVideo: (YtVideoItem) -> Unit = { video ->
        onPlay(
            YouTubePlayRequest(
                url = "",
                title = video.title,
                poster = video.thumbnailUrl,
                videoId = video.videoId,
            ),
        )
        watchTarget = IosWatchTarget(
            videoId = video.videoId,
            title = video.title,
            poster = video.thumbnailUrl,
        )
    }

    val openContinue: (YouTubeProgress.YouTubeContinueEntry) -> Unit = { entry ->
        onPlay(
            YouTubePlayRequest(
                url = "",
                title = entry.title,
                poster = entry.poster,
                videoId = entry.videoId,
            ),
        )
        watchTarget = IosWatchTarget(
            videoId = entry.videoId,
            title = entry.title,
            poster = entry.poster,
        )
    }

    val popPage: () -> Unit = {
        if (pageStack.isNotEmpty()) pageStack.removeAt(pageStack.lastIndex)
    }

    val openChannel: (String, String?, String?) -> Unit = { channelId, channelTitle, avatarUrl ->
        val id = channelId.trim()
        val top = pageStack.lastOrNull()
        if (id.isNotEmpty() && !(top is IosYtRoute.Channel && top.state.channelId == id)) {
            pageStack.add(
                IosYtRoute.Channel(
                    IosChannelPageState(
                        channelId = id,
                        initialTitle = channelTitle.orEmpty(),
                        initialAvatarUrl = avatarUrl,
                    ),
                ),
            )
        }
    }

    val openChannelFromWatch: (String, String, String?) -> Unit = { channelId, channelTitle, avatarUrl ->
        watchTarget = null
        openChannel(channelId, channelTitle, avatarUrl)
    }

    val openPlaylist: (YtPlaylistItem) -> Unit = { playlist ->
        if (playlist.playlistId.isNotBlank()) {
            pageStack.add(
                IosYtRoute.Playlist(
                    IosPlaylistPageState(
                        playlistId = playlist.playlistId,
                        initialTitle = playlist.title,
                        initialThumbnailUrl = playlist.thumbnailUrl,
                        initialAuthor = playlist.channelName,
                        initialCountText = playlist.videoCountText,
                    ),
                ),
            )
        }
    }

    val openShorts: (List<YtVideoItem>, Int, String?) -> Unit = { videos, index, channelName ->
        if (videos.isNotEmpty()) {
            pageStack.add(
                IosYtRoute.Shorts(
                    IosShortsState(
                        initialVideos = videos,
                        initialIndex = index,
                        channelNameFallback = channelName,
                    ),
                ),
            )
        }
    }

    val openShortsFeed: () -> Unit = {
        pageStack.add(
            IosYtRoute.Shorts(
                IosShortsState(initialVideos = emptyList(), feedMode = true),
            ),
        )
    }

    Box(modifier.fillMaxSize().background(YtIosColors.background)) {
        val target = watchTarget
        if (target != null) {
            key(target.videoId) {
                IosYouTubeWatchScreen(
                    videoId = target.videoId,
                    initialTitle = target.title,
                    initialPoster = target.poster,
                    onBack = { watchTarget = null },
                    onOpenVideo = openVideo,
                    onOpenChannel = openChannelFromWatch,
                )
            }
        } else {
            val route = pageStack.lastOrNull()
            when (route) {
                is IosYtRoute.Channel -> IosYouTubeChannelScreen(
                    state = route.state,
                    scope = scope,
                    onBack = popPage,
                    onOpenVideo = openVideo,
                    onOpenPlaylist = openPlaylist,
                    onOpenShorts = openShorts,
                )
                is IosYtRoute.Playlist -> IosYouTubePlaylistScreen(
                    state = route.state,
                    scope = scope,
                    onBack = popPage,
                    onOpenVideo = openVideo,
                    onOpenChannel = openChannel,
                )
                is IosYtRoute.Shorts -> IosShortsViewer(
                    state = route.state,
                    scope = scope,
                    onBack = popPage,
                    onOpenChannel = openChannel,
                )
                null -> Column(
                    Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.safeDrawing),
                ) {
                    val refreshing = when (selectedTab) {
                        IosYouTubeTab.Home -> homeState.loading
                        IosYouTubeTab.Search -> searchState.loading
                    }
                    IosTopBar(
                        selectedTab = selectedTab,
                        refreshing = refreshing,
                        onTabSelected = { selectedTab = it },
                        onRefresh = {
                            when (selectedTab) {
                                IosYouTubeTab.Home -> scope.launch { homeState.refresh() }
                                IosYouTubeTab.Search -> scope.launch { searchState.refresh() }
                            }
                        },
                        onOpenSettings = { showSettings = true },
                        onOpenShorts = openShortsFeed,
                    )
                    when (selectedTab) {
                        IosYouTubeTab.Home -> IosHomeTab(
                            state = homeState,
                            listState = homeListState,
                            bottomPadding = bottomPadding,
                            continueWatching = continueEntries,
                            hideShorts = hideShorts,
                            onOpenVideo = openVideo,
                            onOpenContinue = openContinue,
                            onOpenChannel = { channel ->
                                openChannel(channel.channelId, channel.title, channel.thumbnailUrl)
                            },
                            onOpenPlaylist = openPlaylist,
                            onOpenShorts = openShorts,
                            onLoadMore = { scope.launch { homeState.loadMore() } },
                            onRetry = { scope.launch { homeState.retry() } },
                            onRetryLoadMore = { scope.launch { homeState.loadMore() } },
                        )
                        IosYouTubeTab.Search -> IosSearchTab(
                            state = searchState,
                            bottomPadding = bottomPadding,
                            hideShorts = hideShorts,
                            onQueryChange = { searchState.query = it },
                            onSubmit = { rawQuery -> scope.launch { searchState.search(rawQuery) } },
                            onLoadMore = { scope.launch { searchState.loadMore() } },
                            onRetry = { scope.launch { searchState.retry() } },
                            onRetryLoadMore = { scope.launch { searchState.loadMore() } },
                            onOpenVideo = openVideo,
                            onOpenShorts = openShorts,
                            onPlaylistClick = openPlaylist,
                            onChannelClick = { channel ->
                                openChannel(channel.channelId, channel.title, channel.thumbnailUrl)
                            },
                        )
                    }
                }
            }
        }
        if (showSettings) {
            IosYouTubeSettingsSheet(
                onClose = {
                    showSettings = false
                    settingsRevision += 1
                },
                onChanged = { settingsRevision += 1 },
            )
        }
    }
}

// ---- Top bar -----------------------------------------------------------------

@Composable
private fun IosTopBar(
    selectedTab: IosYouTubeTab,
    refreshing: Boolean,
    onTabSelected: (IosYouTubeTab) -> Unit,
    onRefresh: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenShorts: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(YtIosColors.background)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(26.dp).clip(RoundedCornerShape(8.dp)).background(YtIosColors.accent),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(17.dp),
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = "OneTube",
                color = YtIosColors.text,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.weight(1f))
            Box(
                Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(enabled = !refreshing, onClick = onRefresh),
                contentAlignment = Alignment.Center,
            ) {
                if (refreshing) {
                    CircularProgressIndicator(
                        color = YtIosColors.textSecondary,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Refresh",
                        tint = YtIosColors.textSecondary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            Spacer(Modifier.width(2.dp))
            Box(
                Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onOpenSettings),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.Settings,
                    contentDescription = "Settings",
                    tint = YtIosColors.textSecondary,
                    modifier = Modifier.size(21.dp),
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            IosYouTubeTab.entries.forEach { tab ->
                val selected = tab == selectedTab
                Column(
                    Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onTabSelected(tab) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = tab.label,
                        color = if (selected) YtIosColors.text else YtIosColors.textSecondary,
                        fontSize = 14.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    )
                    Spacer(Modifier.height(5.dp))
                    Box(
                        Modifier
                            .width(if (selected) 22.dp else 0.dp)
                            .height(2.dp)
                            .clip(RoundedCornerShape(1.dp))
                            .background(if (selected) YtIosColors.accent else Color.Transparent),
                    )
                }
            }
            Column(
                Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onOpenShorts)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "Shorts",
                    color = YtIosColors.textSecondary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(Modifier.height(5.dp))
                Box(Modifier.width(0.dp).height(2.dp))
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(YtIosColors.border.copy(alpha = 0.6f)),
        )
    }
}

// ---- Home tab ----------------------------------------------------------------

@Stable
private class IosHomeFeedState {
    var shelves by mutableStateOf<List<YtHomeShelf>>(emptyList())
    var continuation by mutableStateOf<String?>(null)
    var loaded by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var loadingMore by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var loadMoreError by mutableStateOf<String?>(null)

    private var loadInFlight = false
    private var loadMoreInFlight = false

    suspend fun loadInitial() {
        if (loaded || loadInFlight) return
        fetchFirstPage()
    }

    suspend fun refresh() {
        if (loadInFlight) return
        fetchFirstPage()
    }

    suspend fun retry() {
        if (loadInFlight) return
        fetchFirstPage()
    }

    private suspend fun fetchFirstPage() {
        loadInFlight = true
        loading = true
        error = null
        loadMoreError = null
        try {
            val result = YouTubei.home()
            result.fold(
                onSuccess = { feed ->
                    shelves = feed.shelves
                    continuation = feed.continuation
                    loaded = true
                },
                onFailure = { throwable ->
                    error = throwable.message?.takeIf { it.isNotBlank() } ?: "Couldn't load Home"
                    if (shelves.isEmpty()) loaded = false
                },
            )
        } finally {
            loading = false
            loadInFlight = false
        }
    }

    suspend fun loadMore() {
        if (loading || loadMoreInFlight) return
        val token = continuation?.takeIf { it.isNotBlank() } ?: return
        loadMoreInFlight = true
        loadingMore = true
        loadMoreError = null
        try {
            val result = YouTubei.home(token)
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
                    loadMoreError = throwable.message?.takeIf { it.isNotBlank() } ?: "Couldn't load more videos"
                },
            )
        } finally {
            loadingMore = false
            loadMoreInFlight = false
        }
    }
}

@Composable
private fun IosHomeTab(
    state: IosHomeFeedState,
    listState: LazyListState,
    bottomPadding: Dp,
    continueWatching: List<YouTubeProgress.YouTubeContinueEntry>,
    hideShorts: Boolean,
    onOpenVideo: (YtVideoItem) -> Unit,
    onOpenContinue: (YouTubeProgress.YouTubeContinueEntry) -> Unit,
    onOpenChannel: (YtChannelItem) -> Unit,
    onOpenPlaylist: (YtPlaylistItem) -> Unit,
    onOpenShorts: (List<YtVideoItem>, Int, String?) -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    onRetryLoadMore: () -> Unit,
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
            onLoadMore()
        }
    }

    when {
        state.shelves.isEmpty() && state.error != null -> IosErrorState(
            message = state.error.orEmpty(),
            onRetry = onRetry,
            modifier = Modifier.fillMaxSize(),
            title = "Couldn't load Home",
        )
        state.shelves.isEmpty() && (!state.loaded || state.loading) -> IosLoadingState(
            modifier = Modifier.fillMaxSize(),
            label = "Loading Home…",
        )
        state.shelves.isEmpty() -> IosEmptyState(
            title = "No videos on Home",
            message = "Tap refresh to try loading your Home feed again.",
            actionText = "Refresh",
            actionIcon = Icons.Default.Refresh,
            onAction = onRetry,
            modifier = Modifier.fillMaxSize(),
        )
        else -> LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 2.dp, bottom = bottomPadding + 24.dp),
        ) {
            if (state.error != null) {
                item(key = "home-error") {
                    IosInlineError(
                        message = state.error.orEmpty(),
                        onRetry = onRetry,
                    )
                }
            }
            if (continueWatching.isNotEmpty()) {
                item(key = "home-continue-watching") {
                    IosContinueWatchingRow(
                        entries = continueWatching,
                        onOpen = onOpenContinue,
                    )
                }
            }
            itemsIndexed(state.shelves, key = { index, _ -> "home-shelf-$index" }) { _, shelf ->
                IosHomeShelfSection(
                    shelf = shelf,
                    hideShorts = hideShorts,
                    onOpenVideo = onOpenVideo,
                    onOpenChannel = onOpenChannel,
                    onOpenPlaylist = onOpenPlaylist,
                    onOpenShorts = onOpenShorts,
                )
            }
            item(key = "home-footer") {
                IosListFooter(
                    loading = state.loadingMore,
                    error = state.loadMoreError,
                    hasMore = state.continuation != null,
                    onRetry = onRetryLoadMore,
                    endMessage = if (state.continuation == null) "You're all caught up" else null,
                )
            }
        }
    }
}

@Composable
private fun IosHomeShelfSection(
    shelf: YtHomeShelf,
    hideShorts: Boolean,
    onOpenVideo: (YtVideoItem) -> Unit,
    onOpenChannel: (YtChannelItem) -> Unit,
    onOpenPlaylist: (YtPlaylistItem) -> Unit,
    onOpenShorts: (List<YtVideoItem>, Int, String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val showShorts = shelf.shorts.isNotEmpty() && !hideShorts
    Column(modifier.fillMaxWidth()) {
        if (!shelf.title.isNullOrBlank()) {
            IosSectionHeader(title = shelf.title.orEmpty())
        } else {
            Spacer(Modifier.height(10.dp))
        }
        if (shelf.videos.isNotEmpty()) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val cardWidth = (maxWidth * 0.78f).coerceIn(220.dp, 330.dp)
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(shelf.videos, key = { video -> "home-video-${video.videoId}" }) { video ->
                        IosVideoCard(
                            video = video,
                            onClick = { onOpenVideo(video) },
                            width = cardWidth,
                        )
                    }
                }
            }
        }
        if (showShorts) {
            if (shelf.videos.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                Text(
                    text = "Shorts",
                    color = YtIosColors.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp),
                )
            }
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                itemsIndexed(
                    shelf.shorts,
                    key = { index, video -> "home-short-$index-${video.videoId}" },
                ) { index, video ->
                    IosShortCard(
                        video = video,
                        onClick = { onOpenShorts(shelf.shorts, index, null) },
                    )
                }
            }
        }
        if (shelf.channels.isNotEmpty()) {
            if (shelf.videos.isNotEmpty() || showShorts) {
                Spacer(Modifier.height(12.dp))
            }
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(shelf.channels, key = { channel -> "home-channel-${channel.channelId}" }) { channel ->
                    IosChannelCard(
                        channel = channel,
                        onClick = { onOpenChannel(channel) },
                    )
                }
            }
        }
        if (shelf.playlists.isNotEmpty()) {
            if (shelf.videos.isNotEmpty() || showShorts || shelf.channels.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
            }
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(shelf.playlists, key = { playlist -> "home-playlist-${playlist.playlistId}" }) { playlist ->
                    IosPlaylistCard(
                        playlist = playlist,
                        onClick = { onOpenPlaylist(playlist) },
                    )
                }
            }
        }
    }
}

// ---- Search tab --------------------------------------------------------------

@Stable
private class IosSearchState {
    var query by mutableStateOf("")
    var submittedQuery by mutableStateOf("")
    var results by mutableStateOf<YtSearchResults?>(null)
    var loading by mutableStateOf(false)
    var loadingMore by mutableStateOf(false)
    var searchError by mutableStateOf<String?>(null)
    var loadMoreError by mutableStateOf<String?>(null)

    private var generation = 0
    private var loadMoreInFlight = false

    suspend fun search(rawQuery: String) {
        val q = rawQuery.trim()
        if (q.isEmpty()) return
        query = rawQuery
        submittedQuery = q
        generation += 1
        val myGeneration = generation
        results = null
        searchError = null
        loadMoreError = null
        loading = true
        loadingMore = false
        loadMoreInFlight = false
        val result = YouTubei.search(q)
        if (myGeneration != generation) return
        result.fold(
            onSuccess = { page -> results = page },
            onFailure = { throwable ->
                searchError = throwable.message?.takeIf { it.isNotBlank() } ?: "Search failed"
            },
        )
        loading = false
    }

    suspend fun retry() {
        val q = submittedQuery.trim()
        if (q.isNotEmpty()) search(q)
    }

    suspend fun refresh() {
        val q = query.trim().ifEmpty { submittedQuery.trim() }
        if (q.isNotEmpty()) search(q)
    }

    suspend fun loadMore() {
        if (loading || loadMoreInFlight) return
        val current = results ?: return
        val token = current.continuation?.takeIf { it.isNotBlank() } ?: return
        val myGeneration = generation
        loadMoreInFlight = true
        loadingMore = true
        loadMoreError = null
        val result = YouTubei.searchContinuation(token)
        if (myGeneration != generation) {
            // A newer search already reset the load-more flags; leave them alone.
            return
        }
        result.fold(
            onSuccess = { page ->
                val base = results ?: YtSearchResults()
                val videos = (base.videos + page.videos).distinctBy { it.videoId }
                val shorts = (base.shorts + page.shorts).distinctBy { it.videoId }
                val channels = (base.channels + page.channels).distinctBy { it.channelId }
                val playlists = (base.playlists + page.playlists).distinctBy { it.playlistId }
                val grew = videos.size > base.videos.size ||
                    shorts.size > base.shorts.size ||
                    channels.size > base.channels.size ||
                    playlists.size > base.playlists.size
                results = YtSearchResults(
                    videos = videos,
                    shorts = shorts,
                    channels = channels,
                    playlists = playlists,
                    // Stop if the server repeats the same token without adding results.
                    continuation = if (!grew && page.continuation == token) null else page.continuation,
                )
            },
            onFailure = { throwable ->
                loadMoreError = throwable.message?.takeIf { it.isNotBlank() } ?: "Couldn't load more results"
            },
        )
        loadingMore = false
        loadMoreInFlight = false
    }
}

private val YtSearchResults.isEmpty: Boolean
    get() = videos.isEmpty() && shorts.isEmpty() && channels.isEmpty() && playlists.isEmpty()

@Composable
private fun IosSearchTab(
    state: IosSearchState,
    bottomPadding: Dp,
    hideShorts: Boolean,
    onQueryChange: (String) -> Unit,
    onSubmit: (String) -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    onRetryLoadMore: () -> Unit,
    onOpenVideo: (YtVideoItem) -> Unit,
    onOpenShorts: (List<YtVideoItem>, Int, String?) -> Unit,
    onPlaylistClick: (YtPlaylistItem) -> Unit,
    onChannelClick: (YtChannelItem) -> Unit,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val submit: () -> Unit = {
        keyboard?.hide()
        focusManager.clearFocus()
        onSubmit(state.query)
    }
    Column(Modifier.fillMaxSize()) {
        IosSearchField(
            query = state.query,
            onQueryChange = onQueryChange,
            onSubmit = submit,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        )
        val results = state.results
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (results == null) {
                when {
                    state.loading -> IosLoadingState(
                        modifier = Modifier.fillMaxSize(),
                        label = "Searching…",
                    )
                    state.searchError != null -> IosErrorState(
                        message = state.searchError.orEmpty(),
                        onRetry = onRetry,
                        modifier = Modifier.fillMaxSize(),
                        title = "Search failed",
                    )
                    else -> IosEmptyState(
                        title = "Search OneTube",
                        message = "Find videos, Shorts, channels and playlists.",
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            } else if (
                results.isEmpty ||
                (hideShorts && results.videos.isEmpty() && results.channels.isEmpty() && results.playlists.isEmpty())
            ) {
                IosEmptyState(
                    title = "No results",
                    message = "Nothing matched \"${state.submittedQuery}\". Try a different search.",
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                key(state.submittedQuery) {
                    IosSearchResultsList(
                        results = results,
                        hideShorts = hideShorts,
                        loadingMore = state.loadingMore,
                        loadMoreError = state.loadMoreError,
                        bottomPadding = bottomPadding,
                        onLoadMore = onLoadMore,
                        onRetryLoadMore = onRetryLoadMore,
                        onOpenVideo = onOpenVideo,
                        onOpenShorts = onOpenShorts,
                        onPlaylistClick = onPlaylistClick,
                        onChannelClick = onChannelClick,
                    )
                }
            }
        }
    }
}

@Composable
private fun IosSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(24.dp)
    Row(
        modifier
            .height(48.dp)
            .clip(shape)
            .background(YtIosColors.surface)
            .border(
                width = 1.dp,
                color = if (focused) YtIosColors.accent.copy(alpha = 0.85f) else YtIosColors.border,
                shape = shape,
            )
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Default.Search,
            contentDescription = null,
            tint = YtIosColors.textSecondary,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = TextStyle(color = YtIosColors.text, fontSize = 15.sp),
                cursorBrush = SolidColor(YtIosColors.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = { onSubmit() },
                    onDone = { onSubmit() },
                ),
                modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
                decorationBox = { innerTextField ->
                    if (query.isEmpty()) {
                        Text(
                            text = "Search videos, Shorts, channels",
                            color = YtIosColors.textMuted,
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    innerTextField()
                },
            )
        }
        if (query.isNotEmpty()) {
            Spacer(Modifier.width(6.dp))
            Box(
                Modifier.size(28.dp).clip(CircleShape).clickable { onQueryChange("") },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Clear search",
                    tint = YtIosColors.textSecondary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun IosSearchResultsList(
    results: YtSearchResults,
    hideShorts: Boolean,
    loadingMore: Boolean,
    loadMoreError: String?,
    bottomPadding: Dp,
    onLoadMore: () -> Unit,
    onRetryLoadMore: () -> Unit,
    onOpenVideo: (YtVideoItem) -> Unit,
    onOpenShorts: (List<YtVideoItem>, Int, String?) -> Unit,
    onPlaylistClick: (YtPlaylistItem) -> Unit,
    onChannelClick: (YtChannelItem) -> Unit,
) {
    val listState = rememberLazyListState()
    val nearEnd by remember(listState) {
        derivedStateOf {
            val info = listState.layoutInfo
            val total = info.totalItemsCount
            total > 0 && (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= total - 2
        }
    }
    val itemCount = results.videos.size + results.shorts.size + results.channels.size + results.playlists.size
    LaunchedEffect(nearEnd, loadingMore, loadMoreError, results.continuation, itemCount) {
        if (nearEnd && !loadingMore && results.continuation != null && loadMoreError == null) {
            onLoadMore()
        }
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 2.dp, bottom = bottomPadding + 24.dp),
    ) {
        if (results.videos.isNotEmpty()) {
            item(key = "search-videos-header") {
                IosSectionHeader(title = "Videos")
            }
            items(results.videos, key = { video -> "search-video-${video.videoId}" }) { video ->
                val channelId = video.channelId?.takeIf { it.isNotBlank() }
                IosVideoRow(
                    video = video,
                    showDescriptionSnippet = true,
                    onClick = { onOpenVideo(video) },
                    onChannelClick = if (channelId != null) {
                        {
                            onChannelClick(
                                YtChannelItem(
                                    channelId = channelId,
                                    title = video.channelName,
                                    thumbnailUrl = null,
                                ),
                            )
                        }
                    } else {
                        null
                    },
                )
            }
        }
        if (results.shorts.isNotEmpty() && !hideShorts) {
            item(key = "search-shorts-row") {
                Column(Modifier.fillMaxWidth()) {
                    IosSectionHeader(title = "Shorts")
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        itemsIndexed(
                            results.shorts,
                            key = { index, video -> "search-short-$index-${video.videoId}" },
                        ) { index, video ->
                            IosShortCard(
                                video = video,
                                onClick = { onOpenShorts(results.shorts, index, null) },
                            )
                        }
                    }
                }
            }
        }
        if (results.channels.isNotEmpty()) {
            item(key = "search-channels-row") {
                Column(Modifier.fillMaxWidth()) {
                    IosSectionHeader(title = "Channels")
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(results.channels, key = { channel -> "search-channel-${channel.channelId}" }) { channel ->
                            IosChannelCard(
                                channel = channel,
                                onClick = { onChannelClick(channel) },
                            )
                        }
                    }
                }
            }
        }
        if (results.playlists.isNotEmpty()) {
            item(key = "search-playlists-row") {
                Column(Modifier.fillMaxWidth()) {
                    IosSectionHeader(title = "Playlists")
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(results.playlists, key = { playlist -> "search-playlist-${playlist.playlistId}" }) { playlist ->
                            IosPlaylistCard(
                                playlist = playlist,
                                onClick = { onPlaylistClick(playlist) },
                            )
                        }
                    }
                }
            }
        }
        item(key = "search-footer") {
            IosListFooter(
                loading = loadingMore,
                error = loadMoreError,
                hasMore = results.continuation != null,
                onRetry = onRetryLoadMore,
                endMessage = if (results.continuation == null) "You've reached the end of results" else null,
            )
        }
    }
}
