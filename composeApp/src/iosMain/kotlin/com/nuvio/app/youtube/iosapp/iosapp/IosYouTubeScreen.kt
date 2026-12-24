package com.nuvio.app.youtube.iosapp

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.LocalNuvioBottomNavigationOverlayPadding
import com.nuvio.app.features.youtube.YouTubePlayRequest
import com.nuvio.app.youtube.YtTab
import com.nuvio.app.youtube.YouTubeContinueWatchingRepository
import com.nuvio.app.youtube.YouTubeProgress
import com.nuvio.app.youtube.YouTubeSettings
import com.nuvio.app.youtube.account.YouTubeAccountFeeds
import com.nuvio.app.youtube.account.YouTubeAccountManager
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
    data class Subscriptions(val state: IosSubscriptionsState) : IosYtRoute
    data object History : IosYtRoute
}

/** The video currently open in the in-screen watch view. */
private data class IosWatchTarget(
    val videoId: String,
    val title: String,
    val poster: String?,
    val channelName: String = "",
    val channelId: String? = null,
    val durationText: String? = null,
)

/**
 * Remembers the inline watch page across a trip to the app's full-screen player. The OneTube tab
 * is rebuilt when PlayRoute is popped, so without this returning from landscape/fullscreen would
 * drop you back on the feed instead of the video you were watching.
 */
private object IosInlineWatchMemory {
    var target: IosWatchTarget? = null
}

/**
 * The OneTube (YouTube) experience for iOS: the full OneTube tab set (Home, Search, Subscriptions,
 * History, Playlists, Live, Music, Gaming, News, Sports, Shorts, Channels) backed by the shared
 * [YouTubei] data client and the TVHTML5 feeds, with an in-screen watch page played by MPV.
 */
@Composable
fun IosYouTubeScreen(
    modifier: Modifier = Modifier,
    onPlay: (YouTubePlayRequest) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    // Load the stored YouTube account session before Home decides between the account and
    // anonymous feeds. Safe and idempotent; Music's account UI reads the same manager.
    remember { YouTubeAccountManager.ensureInitialized() }
    val accountState by YouTubeAccountManager.state.collectAsState()
    val signedIn = accountState.signedIn
    val selectedAccountId = accountState.accounts.firstOrNull { it.selected }?.id
    val accountKey = if (signedIn) {
        "in:${selectedAccountId ?: -1}:${accountState.accountName.orEmpty()}"
    } else {
        "out"
    }
    val homeState = remember { IosHomeFeedState() }
    val subscriptionsState = remember { IosSubscriptionsState() }
    val searchState = remember { IosSearchState() }
    val pageStack = remember { mutableStateListOf<IosYtRoute>() }
    val homeListState = rememberLazyListState()
    val liveListState = rememberLazyListState()
    val musicListState = rememberLazyListState()
    val gamingListState = rememberLazyListState()
    val newsListState = rememberLazyListState()
    val sportsListState = rememberLazyListState()
    val historyListState = rememberLazyListState()
    val playlistsListState = rememberLazyListState()
    // Anonymous TVHTML5 topic feeds: TV answers these browse ids with Home-style shelf feeds.
    val topicFeedStates = remember {
        mapOf(
            YtTab.LIVE to IosShelfFeedState({ token -> YouTubei.tvTopicFeed("FEtopics_live", token) }),
            YtTab.MUSIC to IosShelfFeedState({ token -> YouTubei.tvTopicFeed("FEtopics_music", token) }),
            YtTab.GAMING to IosShelfFeedState({ token -> YouTubei.tvTopicFeed("FEtopics_gaming", token) }),
            YtTab.NEWS to IosShelfFeedState({ token -> YouTubei.tvTopicFeed("FEtopics_news", token) }),
            YtTab.SPORTS to IosShelfFeedState({ token -> YouTubei.tvTopicFeed("FEtopics_sports", token) }),
        )
    }
    // Account-backed feeds are keyed by the account so a switch starts from a clean state.
    val historyFeedState = remember(accountKey) {
        IosShelfFeedState({ token -> YouTubeAccountFeeds.browseFeed("FEhistory", token) })
    }
    val playlistsFeedState = remember(accountKey) {
        IosShelfFeedState({ token -> YouTubeAccountFeeds.browseFeed("FEplaylist_aggregation", token) })
    }
    val shortsGridState = remember(accountKey) {
        IosShortsState(initialVideos = emptyList(), feedMode = true)
    }
    var watchTarget by remember { mutableStateOf(IosInlineWatchMemory.target) }
    val setWatchTarget: (IosWatchTarget?) -> Unit = { target ->
        IosInlineWatchMemory.target = target
        watchTarget = target
    }
    var showSettings by remember { mutableStateOf(false) }
    // Bumped whenever the settings sheet changes something, so the screen re-reads YouTubeSettings.
    var settingsRevision by remember { mutableStateOf(0) }
    val visibleTabs = remember(settingsRevision) { YouTubeSettings.visibleTabs() }
    var selectedTab by remember { mutableStateOf(YouTubeSettings.lastTab()) }
    var searchSelected by remember { mutableStateOf(false) }
    var continueEntries by remember {
        mutableStateOf<List<YouTubeProgress.YouTubeContinueEntry>>(emptyList())
    }
    val bottomPadding = LocalNuvioBottomNavigationOverlayPadding.current
    val hideShorts = remember(settingsRevision) { YouTubeSettings.hideShorts() }
    val feedPreview = remember(settingsRevision) { YouTubeSettings.feedPreview() }

    var lastAccountKey by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(accountKey) {
        val initialLoad = lastAccountKey == null
        lastAccountKey = accountKey
        if (!initialLoad) {
            // Sign-in / sign-out / account switch: drop account caches and any personalized or
            // stale shelves, then reload Home (account feed when signed in, anonymous otherwise).
            YouTubeAccountFeeds.invalidate()
            subscriptionsState.reset()
            homeState.reset()
        }
        launch { homeState.loadInitial() }
        if (signedIn) launch { subscriptionsState.load() }
    }

    // Keep the selected feed tab valid when the settings sheet hides it.
    LaunchedEffect(visibleTabs, selectedTab, searchSelected) {
        if (!searchSelected && selectedTab !in visibleTabs) {
            selectedTab = visibleTabs.firstOrNull() ?: YtTab.HOME
            YouTubeSettings.setLastTab(selectedTab)
        }
    }

    // Load the selected tab on demand (Home/Subscriptions are also prefetched above).
    LaunchedEffect(selectedTab, searchSelected, signedIn, accountKey) {
        if (searchSelected) return@LaunchedEffect
        when (selectedTab) {
            YtTab.HOME -> launch { homeState.loadInitial() }
            YtTab.SUBSCRIPTIONS -> if (signedIn) launch { subscriptionsState.load() }
            YtTab.HISTORY -> if (signedIn) launch { historyFeedState.loadInitial() }
            YtTab.PLAYLISTS -> if (signedIn) launch { playlistsFeedState.loadInitial() }
            YtTab.LIVE, YtTab.MUSIC, YtTab.GAMING, YtTab.NEWS, YtTab.SPORTS ->
                launch { topicFeedStates[selectedTab]?.loadInitial() }
            YtTab.SHORTS -> launch { shortsGridState.loadInitial() }
            YtTab.CHANNELS -> if (signedIn) launch { subscriptionsState.load() }
        }
    }

    LaunchedEffect(Unit) {
        continueEntries = YouTubeProgress.localEntries()
        YouTubeContinueWatchingRepository.refresh()
        YouTubeProgress.changes.collect { _ ->
            continueEntries = YouTubeProgress.localEntries()
            YouTubeContinueWatchingRepository.refresh()
        }
    }

    // Portrait opens the inline watch page below (IosYouTubeWatchScreen) for continuous browsing.
    // Rotating to landscape or tapping fullscreen hands the resolved stream to the app's
    // full-screen player (onPlay), which owns landscape orientation and the old player UI.
    val openVideo: (YtVideoItem) -> Unit = { video ->
        setWatchTarget(
            IosWatchTarget(
                videoId = video.videoId,
                title = video.title,
                poster = video.thumbnailUrl,
                channelName = video.channelName,
                channelId = video.channelId,
                durationText = video.durationText,
            ),
        )
    }

    val openContinue: (YouTubeProgress.YouTubeContinueEntry) -> Unit = { entry ->
        setWatchTarget(
            IosWatchTarget(
                videoId = entry.videoId,
                title = entry.title,
                poster = entry.poster,
            ),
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
        setWatchTarget(null)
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

    val refreshing = when {
        searchSelected -> searchState.loading
        selectedTab == YtTab.HOME -> homeState.loading
        selectedTab == YtTab.SUBSCRIPTIONS || selectedTab == YtTab.CHANNELS -> subscriptionsState.loading
        selectedTab == YtTab.HISTORY -> signedIn && historyFeedState.loading
        selectedTab == YtTab.PLAYLISTS -> signedIn && playlistsFeedState.loading
        selectedTab == YtTab.SHORTS -> shortsGridState.loading
        else -> topicFeedStates[selectedTab]?.loading == true
    }
    val refreshCurrent: () -> Unit = {
        when {
            searchSelected -> scope.launch { searchState.refresh() }
            selectedTab == YtTab.HOME -> scope.launch {
                // Fresh account Home + Subscriptions; both drop cached account pages.
                homeState.refresh()
                if (signedIn) subscriptionsState.load(force = true)
            }
            selectedTab == YtTab.SUBSCRIPTIONS || selectedTab == YtTab.CHANNELS -> {
                if (signedIn) scope.launch { subscriptionsState.refresh() }
            }
            selectedTab == YtTab.HISTORY -> {
                if (signedIn) scope.launch { historyFeedState.refresh() }
            }
            selectedTab == YtTab.PLAYLISTS -> {
                if (signedIn) scope.launch { playlistsFeedState.refresh() }
            }
            selectedTab == YtTab.SHORTS -> scope.launch { shortsGridState.retry() }
            else -> scope.launch { topicFeedStates[selectedTab]?.refresh() }
        }
    }

    Box(modifier.fillMaxSize().background(YtIosColors.background)) {
        val target = watchTarget
        if (target != null) {
            key(target.videoId) {
                IosYouTubeWatchScreen(
                    videoId = target.videoId,
                    initialTitle = target.title,
                    initialPoster = target.poster,
                    onBack = { setWatchTarget(null) },
                    onOpenVideo = openVideo,
                    onOpenChannel = openChannelFromWatch,
                    onPlay = onPlay,
                    initialChannelName = target.channelName,
                    initialChannelId = target.channelId,
                    initialDurationText = target.durationText,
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
                is IosYtRoute.Subscriptions -> IosYouTubeSubscriptionsScreen(
                    state = route.state,
                    scope = scope,
                    onBack = popPage,
                    onOpenVideo = openVideo,
                    onOpenChannel = { channel ->
                        openChannel(channel.channelId, channel.title, channel.thumbnailUrl)
                    },
                    onOpenPlaylist = openPlaylist,
                    onOpenShorts = openShorts,
                )
                IosYtRoute.History -> IosYouTubeHistoryScreen(
                    onBack = popPage,
                    onOpenEntry = { entry -> openVideo(entry.toVideoItem()) },
                )
                null -> Column(
                    Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.safeDrawing),
                ) {
                    IosTopBar(
                        tabs = visibleTabs,
                        selectedTab = selectedTab,
                        searchSelected = searchSelected,
                        refreshing = refreshing,
                        onSelectTab = { tab ->
                            searchSelected = false
                            if (selectedTab != tab) selectedTab = tab
                            YouTubeSettings.setLastTab(tab)
                        },
                        onSelectSearch = { searchSelected = true },
                        onRefresh = refreshCurrent,
                        onOpenSettings = { showSettings = true },
                        onOpenHistory = {
                            if (pageStack.lastOrNull() != IosYtRoute.History) {
                                pageStack.add(IosYtRoute.History)
                            }
                        },
                    )
                    when {
                        searchSelected -> IosSearchTab(
                            state = searchState,
                            bottomPadding = bottomPadding,
                            hideShorts = hideShorts,
                            previewEnabled = feedPreview,
                            onQueryChange = { searchState.onQueryEdited(it) },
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
                        selectedTab == YtTab.HOME -> IosHomeTab(
                            state = homeState,
                            listState = homeListState,
                            bottomPadding = bottomPadding,
                            continueWatching = continueEntries,
                            hideShorts = hideShorts,
                            previewEnabled = feedPreview,
                            signedIn = signedIn,
                            subscriptionsState = subscriptionsState,
                            onOpenSubscriptions = {
                                if (pageStack.lastOrNull() !is IosYtRoute.Subscriptions) {
                                    pageStack.add(IosYtRoute.Subscriptions(subscriptionsState))
                                }
                            },
                            onRetrySubscriptions = { scope.launch { subscriptionsState.load(force = true) } },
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
                        selectedTab == YtTab.SUBSCRIPTIONS -> if (!signedIn) {
                            IosSignInPrompt(
                                title = "Sign in to see your subscriptions",
                                message = "Sign in to YouTube to see new videos from channels you subscribe to.",
                                onSignIn = { showSettings = true },
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            IosYouTubeSubscriptionsScreen(
                                state = subscriptionsState,
                                scope = scope,
                                onBack = {},
                                onOpenVideo = openVideo,
                                onOpenChannel = { channel ->
                                    openChannel(channel.channelId, channel.title, channel.thumbnailUrl)
                                },
                                onOpenPlaylist = openPlaylist,
                                onOpenShorts = openShorts,
                                showTopBar = false,
                            )
                        }
                        selectedTab == YtTab.HISTORY -> if (signedIn) {
                            IosShelfFeedTab(
                                state = historyFeedState,
                                listState = historyListState,
                                bottomPadding = bottomPadding,
                                hideShorts = hideShorts,
                                previewEnabled = feedPreview,
                                scope = scope,
                                emptyTitle = "No watch history yet",
                                emptyMessage = "Videos you watch on YouTube show up here.",
                                errorTitle = "Couldn't load watch history",
                                onOpenVideo = openVideo,
                                onOpenChannel = { channel ->
                                    openChannel(channel.channelId, channel.title, channel.thumbnailUrl)
                                },
                                onOpenPlaylist = openPlaylist,
                                onOpenShorts = openShorts,
                            )
                        } else {
                            IosYouTubeHistoryScreen(
                                onBack = {},
                                onOpenEntry = { entry -> openVideo(entry.toVideoItem()) },
                                showTopBar = false,
                            )
                        }
                        selectedTab == YtTab.PLAYLISTS -> if (!signedIn) {
                            IosSignInPrompt(
                                title = "Sign in to see your playlists",
                                message = "Sign in to YouTube to see playlists you created or saved.",
                                onSignIn = { showSettings = true },
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            IosShelfFeedTab(
                                state = playlistsFeedState,
                                listState = playlistsListState,
                                bottomPadding = bottomPadding,
                                hideShorts = hideShorts,
                                previewEnabled = feedPreview,
                                scope = scope,
                                emptyTitle = "No playlists yet",
                                emptyMessage = "Playlists you create or save on YouTube show up here.",
                                errorTitle = "Couldn't load playlists",
                                onOpenVideo = openVideo,
                                onOpenChannel = { channel ->
                                    openChannel(channel.channelId, channel.title, channel.thumbnailUrl)
                                },
                                onOpenPlaylist = openPlaylist,
                                onOpenShorts = openShorts,
                                headerTitle = "Your playlists",
                            )
                        }
                        selectedTab == YtTab.SHORTS -> IosShortsGridTab(
                            state = shortsGridState,
                            scope = scope,
                            bottomPadding = bottomPadding,
                            onOpenShorts = { videos, index -> openShorts(videos, index, null) },
                        )
                        selectedTab == YtTab.CHANNELS -> IosChannelsTab(
                            state = subscriptionsState,
                            signedIn = signedIn,
                            scope = scope,
                            bottomPadding = bottomPadding,
                            onOpenChannel = { channel ->
                                openChannel(channel.channelId, channel.title, channel.thumbnailUrl)
                            },
                            onOpenSettings = { showSettings = true },
                        )
                        else -> {
                            val feed = topicFeedStates[selectedTab]
                            if (feed != null) {
                                IosShelfFeedTab(
                                    state = feed,
                                    listState = when (selectedTab) {
                                        YtTab.LIVE -> liveListState
                                        YtTab.MUSIC -> musicListState
                                        YtTab.GAMING -> gamingListState
                                        YtTab.NEWS -> newsListState
                                        else -> sportsListState
                                    },
                                    bottomPadding = bottomPadding,
                                    hideShorts = hideShorts,
                                    previewEnabled = feedPreview,
                                    scope = scope,
                                    emptyTitle = "Nothing on ${selectedTab.title} right now",
                                    emptyMessage = "Tap refresh to try loading this feed again.",
                                    errorTitle = "Couldn't load ${selectedTab.title}",
                                    onOpenVideo = openVideo,
                                    onOpenChannel = { channel ->
                                        openChannel(channel.channelId, channel.title, channel.thumbnailUrl)
                                    },
                                    onOpenPlaylist = openPlaylist,
                                    onOpenShorts = openShorts,
                                )
                            }
                        }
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
    tabs: List<YtTab>,
    selectedTab: YtTab,
    searchSelected: Boolean,
    refreshing: Boolean,
    onSelectTab: (YtTab) -> Unit,
    onSelectSearch: () -> Unit,
    onRefresh: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenHistory: () -> Unit,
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
                    .clickable(onClick = onOpenHistory),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.History,
                    contentDescription = "History",
                    tint = YtIosColors.textSecondary,
                    modifier = Modifier.size(22.dp),
                )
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
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (YtTab.HOME !in tabs) {
                IosFilterChip("Search", selected = searchSelected, onClick = onSelectSearch)
            }
            tabs.forEach { tab ->
                IosFilterChip(
                    label = tab.title,
                    selected = !searchSelected && tab == selectedTab,
                    onClick = { onSelectTab(tab) },
                )
                if (tab == YtTab.HOME) {
                    IosFilterChip("Search", selected = searchSelected, onClick = onSelectSearch)
                }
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

    private var generation = 0
    private var loadInFlight = false
    private var loadMoreInFlight = false

    /** Clears Home for an account change; results of in-flight loads from the old account are dropped. */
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
        // A manual refresh should bypass the cached account Home feed (and invalidate any
        // personalized page from a previous account/session) before requesting Home again.
        YouTubeAccountFeeds.invalidate()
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
            val result = YouTubei.home()
            if (myGeneration != generation) return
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
            val result = YouTubei.home(token)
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
                    loadMoreError = throwable.message?.takeIf { it.isNotBlank() } ?: "Couldn't load more videos"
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

@Composable
private fun IosHomeTab(
    state: IosHomeFeedState,
    listState: LazyListState,
    bottomPadding: Dp,
    continueWatching: List<YouTubeProgress.YouTubeContinueEntry>,
    hideShorts: Boolean,
    previewEnabled: Boolean,
    signedIn: Boolean,
    subscriptionsState: IosSubscriptionsState,
    onOpenSubscriptions: () -> Unit,
    onRetrySubscriptions: () -> Unit,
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

    // Active-card preview: track the bounds of the Home list and each video row so the topmost
    // mostly-visible row/card is chosen once both the list and its rows stop scrolling.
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
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { listBounds = it.boundsInRoot() },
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
            if (signedIn) {
                item(key = "home-subscriptions") {
                    IosSubscriptionsHomeRow(
                        state = subscriptionsState,
                        onOpenVideo = onOpenVideo,
                        onOpenChannel = onOpenChannel,
                        onOpenPlaylist = onOpenPlaylist,
                        onOpenShorts = onOpenShorts,
                        onViewMore = onOpenSubscriptions,
                        onRetry = onRetrySubscriptions,
                    )
                }
            }
            itemsIndexed(state.shelves, key = { index, _ -> "home-shelf-$index" }) { index, shelf ->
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
internal fun IosHomeShelfSection(
    shelf: YtHomeShelf,
    shelfIndex: Int,
    rowTrackers: SnapshotStateMap<Int, IosHomeRowTracker>,
    hideShorts: Boolean,
    previewEnabled: Boolean,
    activePreviewKey: String?,
    onOpenVideo: (YtVideoItem) -> Unit,
    onOpenChannel: (YtChannelItem) -> Unit,
    onOpenPlaylist: (YtPlaylistItem) -> Unit,
    onOpenShorts: (List<YtVideoItem>, Int, String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val rowState = rememberLazyListState()
    val tracker = remember(shelfIndex) { IosHomeRowTracker(rowState) }
    val hasVideoRow = shelf.videos.isNotEmpty()
    DisposableEffect(shelfIndex, tracker, hasVideoRow) {
        if (hasVideoRow) {
            rowTrackers[shelfIndex] = tracker
        } else {
            tracker.bounds = Rect.Zero
            if (rowTrackers[shelfIndex] === tracker) rowTrackers.remove(shelfIndex)
        }
        onDispose {
            if (rowTrackers[shelfIndex] === tracker) rowTrackers.remove(shelfIndex)
        }
    }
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
                    state = rowState,
                    modifier = Modifier.onGloballyPositioned { tracker.bounds = it.boundsInRoot() },
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(shelf.videos, key = { video -> iosHomeVideoKey(shelfIndex, video) }) { video ->
                        val key = iosHomeVideoKey(shelfIndex, video)
                        IosVideoCard(
                            video = video,
                            onClick = { onOpenVideo(video) },
                            width = cardWidth,
                            previewActive = previewEnabled && activePreviewKey == key,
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

/** Client-side filter for the loaded search results; applied on top of accumulated pages. */
private enum class IosSearchFilter(val label: String) {
    All("All"),
    Videos("Videos"),
    Shorts("Shorts"),
    Channels("Channels"),
    Playlists("Playlists"),
}

@Stable
private class IosSearchState {
    var query by mutableStateOf("")
    var submittedQuery by mutableStateOf("")
    var filter by mutableStateOf(IosSearchFilter.All)
    var results by mutableStateOf<YtSearchResults?>(null)
    var loading by mutableStateOf(false)
    var loadingMore by mutableStateOf(false)
    var searchError by mutableStateOf<String?>(null)
    var loadMoreError by mutableStateOf<String?>(null)

    private var generation = 0
    private var loadMoreInFlight = false

    /**
     * Updates the field as the user types. Emptying the field returns to the search landing state
     * (showing recent searches) and cancels any search still in flight.
     */
    fun onQueryEdited(text: String) {
        query = text
        if (text.isNotBlank()) return
        generation += 1
        submittedQuery = ""
        filter = IosSearchFilter.All
        results = null
        loading = false
        loadingMore = false
        searchError = null
        loadMoreError = null
        loadMoreInFlight = false
    }

    suspend fun search(rawQuery: String) {
        val q = rawQuery.trim()
        if (q.isEmpty()) return
        IosYouTubeHistory.recordSearch(q)
        query = rawQuery
        submittedQuery = q
        filter = IosSearchFilter.All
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

/** True when the active filter has nothing to show from the loaded results. */
private fun YtSearchResults.isEmptyFor(filter: IosSearchFilter, hideShorts: Boolean): Boolean = when (filter) {
    IosSearchFilter.All -> isEmpty
    IosSearchFilter.Videos -> videos.isEmpty()
    IosSearchFilter.Shorts -> hideShorts || shorts.isEmpty()
    IosSearchFilter.Channels -> channels.isEmpty()
    IosSearchFilter.Playlists -> playlists.isEmpty()
}

@Composable
private fun IosSearchTab(
    state: IosSearchState,
    bottomPadding: Dp,
    hideShorts: Boolean,
    previewEnabled: Boolean,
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
    // Recent searches live in YouTubePrefs; tick whenever a search is saved or removed.
    var recentSearches by remember { mutableStateOf(IosYouTubeHistory.recentSearches()) }
    LaunchedEffect(Unit) {
        recentSearches = IosYouTubeHistory.recentSearches()
        IosYouTubeHistory.changes.collect { _ ->
            recentSearches = IosYouTubeHistory.recentSearches()
        }
    }
    val runSearch: (String) -> Unit = { rawQuery ->
        keyboard?.hide()
        focusManager.clearFocus()
        onSubmit(rawQuery)
    }
    val submit: () -> Unit = { runSearch(state.query) }
    Column(Modifier.fillMaxSize()) {
        IosSearchField(
            query = state.query,
            onQueryChange = onQueryChange,
            onSubmit = submit,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        )
        val results = state.results
        val hasVisibleResults = results != null && !results.isEmpty &&
            !(hideShorts && results.videos.isEmpty() && results.channels.isEmpty() && results.playlists.isEmpty())
        if (hasVisibleResults) {
            IosSearchFilterRow(
                selected = state.filter,
                onSelect = { state.filter = it },
                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
            )
        }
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
                    recentSearches.isNotEmpty() && state.query.isBlank() -> IosRecentSearches(
                        searches = recentSearches,
                        bottomPadding = bottomPadding,
                        onSearch = runSearch,
                        onRemove = { IosYouTubeHistory.removeSearch(it) },
                        onClear = { IosYouTubeHistory.clearSearches() },
                        modifier = Modifier.fillMaxSize(),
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
            } else if (results.isEmptyFor(state.filter, hideShorts)) {
                IosSearchFilterEmptyState(
                    filter = state.filter,
                    hideShorts = hideShorts,
                    loadingMore = state.loadingMore,
                    loadMoreError = state.loadMoreError,
                    hasMore = results.continuation != null,
                    onLoadMore = onLoadMore,
                    onShowAll = { state.filter = IosSearchFilter.All },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                key(state.submittedQuery) {
                    IosSearchResultsList(
                        results = results,
                        filter = state.filter,
                        hideShorts = hideShorts,
                        previewEnabled = previewEnabled,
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
private fun IosSearchFilterRow(
    selected: IosSearchFilter,
    onSelect: (IosSearchFilter) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(IosSearchFilter.entries, key = { filter -> filter.name }) { filter ->
            IosFilterChip(
                label = filter.label,
                selected = filter == selected,
                onClick = { onSelect(filter) },
            )
        }
    }
}

/** Shown when the chosen filter has no items in the loaded pages; offers "Show all" and paging. */
@Composable
private fun IosSearchFilterEmptyState(
    filter: IosSearchFilter,
    hideShorts: Boolean,
    loadingMore: Boolean,
    loadMoreError: String?,
    hasMore: Boolean,
    onLoadMore: () -> Unit,
    onShowAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shortsHidden = filter == IosSearchFilter.Shorts && hideShorts
    val title: String
    val message: String
    when {
        shortsHidden -> {
            title = "Shorts are hidden"
            message = "Turn off Hide Shorts in Settings to see Shorts in search results."
        }
        filter == IosSearchFilter.Videos -> {
            title = "No videos in these results"
            message = "Try Channels or Playlists, load more results, or start a new search."
        }
        filter == IosSearchFilter.Shorts -> {
            title = "No Shorts in these results"
            message = "Try Videos or Channels, load more results, or start a new search."
        }
        filter == IosSearchFilter.Channels -> {
            title = "No channels in these results"
            message = "Try Videos or Playlists, load more results, or start a new search."
        }
        filter == IosSearchFilter.Playlists -> {
            title = "No playlists in these results"
            message = "Try Videos or Channels, load more results, or start a new search."
        }
        else -> {
            title = "No results"
            message = "Try a different search."
        }
    }
    Column(
        modifier.padding(horizontal = 28.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(56.dp).clip(CircleShape).background(YtIosColors.surface),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = null,
                tint = YtIosColors.textMuted,
                modifier = Modifier.size(26.dp),
            )
        }
        Spacer(Modifier.height(14.dp))
        Text(
            text = title,
            color = YtIosColors.text,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = message,
            color = YtIosColors.textSecondary,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IosPillButton(text = "Show all", onClick = onShowAll)
            if (!shortsHidden && hasMore && !loadingMore) {
                IosPillButton(
                    text = if (loadMoreError != null) "Retry" else "Load more",
                    onClick = onLoadMore,
                    icon = if (loadMoreError != null) Icons.Default.Refresh else null,
                    accent = loadMoreError == null,
                )
            }
        }
        if (!shortsHidden && loadingMore) {
            Spacer(Modifier.height(10.dp))
            IosInlineLoading(text = "Loading more results…")
        }
        if (!shortsHidden && loadMoreError != null && !loadingMore) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = loadMoreError,
                color = YtIosColors.textSecondary,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** Landing-state list of saved search queries: tap to search again, X to remove, Clear for all. */
@Composable
private fun IosRecentSearches(
    searches: List<String>,
    bottomPadding: Dp,
    onSearch: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Recent searches",
                color = YtIosColors.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable(onClick = onClear)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = null,
                    tint = YtIosColors.textSecondary,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = "Clear",
                    color = YtIosColors.textSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = bottomPadding + 16.dp),
        ) {
            items(searches, key = { search -> search.lowercase() }) { search ->
                Row(
                    Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSearch(search) }
                            .padding(horizontal = 12.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.History,
                            contentDescription = null,
                            tint = YtIosColors.textMuted,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = search,
                            color = YtIosColors.text,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .clickable { onRemove(search) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Remove search",
                            tint = YtIosColors.textSecondary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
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
    filter: IosSearchFilter,
    hideShorts: Boolean,
    previewEnabled: Boolean,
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
    val activePreviewKey by rememberIosActivePreviewKey(
        enabled = previewEnabled,
        isScrolling = { listState.isScrollInProgress },
        candidates = { listState.iosPreviewCandidates("v:search-") },
    )
    // The active filter only decides which sections are drawn; the full accumulated result
    // stays intact so pagination (continuation pages) keeps appending across the filter.
    val showVideos = filter == IosSearchFilter.All || filter == IosSearchFilter.Videos
    val showShorts = (filter == IosSearchFilter.All || filter == IosSearchFilter.Shorts) && !hideShorts
    val showChannels = filter == IosSearchFilter.All || filter == IosSearchFilter.Channels
    val showPlaylists = filter == IosSearchFilter.All || filter == IosSearchFilter.Playlists
    val itemCount =
        (if (showVideos) results.videos.size else 0) +
            (if (showShorts) results.shorts.size else 0) +
            (if (showChannels) results.channels.size else 0) +
            (if (showPlaylists) results.playlists.size else 0)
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
        if (showVideos && results.videos.isNotEmpty()) {
            item(key = "search-videos-header") {
                IosSectionHeader(title = "Videos")
            }
            items(results.videos, key = { video -> iosSearchVideoKey(video) }) { video ->
                val channelId = video.channelId?.takeIf { it.isNotBlank() }
                val key = iosSearchVideoKey(video)
                IosVideoRow(
                    video = video,
                    showDescriptionSnippet = true,
                    previewActive = previewEnabled && activePreviewKey == key,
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
        if (showShorts && results.shorts.isNotEmpty()) {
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
        if (showChannels && results.channels.isNotEmpty()) {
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
        if (showPlaylists && results.playlists.isNotEmpty()) {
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
