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
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.LocalNuvioBottomNavigationOverlayPadding
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.youtube.innertube.YtChannelPage
import com.nuvio.app.youtube.innertube.YtChannelTab
import com.nuvio.app.youtube.innertube.YtPlaylistItem
import com.nuvio.app.youtube.innertube.YtVideoItem
import com.nuvio.app.youtube.innertube.YouTubei
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Tabs the iOS channel page knows how to render; other tabs (About, Posts, Store...) are hidden. */
internal fun isSupportedChannelTab(title: String): Boolean = when (title.trim().lowercase()) {
    "home", "videos", "uploads", "shorts", "live", "playlists" -> true
    else -> false
}

/** Loaded state for one channel page kept on the navigation stack (survives opening videos). */
@Stable
internal class IosChannelPageState(
    val channelId: String,
    initialTitle: String = "",
    initialAvatarUrl: String? = null,
) {
    var title by mutableStateOf(initialTitle)
    var avatarUrl by mutableStateOf(initialAvatarUrl)
    var bannerUrl by mutableStateOf<String?>(null)
    var handle by mutableStateOf<String?>(null)
    var subscriberText by mutableStateOf<String?>(null)
    var videoCountText by mutableStateOf<String?>(null)
    var description by mutableStateOf<String?>(null)

    var tabs by mutableStateOf<List<YtChannelTab>>(emptyList())
    var selectedTabTitle by mutableStateOf<String?>(null)
    var videos by mutableStateOf<List<YtVideoItem>>(emptyList())
    var shorts by mutableStateOf<List<YtVideoItem>>(emptyList())
    var playlists by mutableStateOf<List<YtPlaylistItem>>(emptyList())
    var continuation by mutableStateOf<String?>(null)

    var loaded by mutableStateOf(false)
    var loading by mutableStateOf(true)
    var error by mutableStateOf<String?>(null)
    var loadingMore by mutableStateOf(false)
    var loadMoreError by mutableStateOf<String?>(null)

    val listState = LazyListState()

    private var generation = 0
    private var loadInFlight = false
    private var loadMoreInFlight = false

    val visibleTabs: List<YtChannelTab>
        get() = tabs.filter { isSupportedChannelTab(it.title) }

    val hasContent: Boolean
        get() = videos.isNotEmpty() || shorts.isNotEmpty() || playlists.isNotEmpty()

    suspend fun loadInitial() {
        if (loaded || loadInFlight) return
        loadInFlight = true
        loading = true
        error = null
        try {
            YouTubei.channel(channelId).fold(
                onSuccess = { page ->
                    applyHeader(page)
                    tabs = page.tabs
                    val supported = page.tabs.filter { isSupportedChannelTab(it.title) }
                    selectedTabTitle = page.selectedTab?.takeIf { selected ->
                        supported.isEmpty() || supported.any { it.title == selected }
                    } ?: supported.firstOrNull { it.title.equals("Videos", ignoreCase = true) }?.title
                        ?: supported.firstOrNull()?.title
                        ?: page.selectedTab
                        ?: "Videos"
                    applyContent(page)
                    loaded = true
                    error = null
                },
                onFailure = { throwable ->
                    error = throwable.message?.takeIf { it.isNotBlank() } ?: "Couldn't load this channel"
                },
            )
        } finally {
            loading = false
            loadInFlight = false
        }
    }

    suspend fun selectTab(tab: YtChannelTab) {
        if (tab.title == selectedTabTitle) return
        reloadTab(tab.title, tab.params)
    }

    suspend fun retry() {
        if (!loaded) {
            loadInitial()
            return
        }
        val currentTitle = selectedTabTitle ?: return
        val params = tabs.firstOrNull { it.title == currentTitle }?.params
        reloadTab(currentTitle, params)
    }

    private suspend fun reloadTab(title: String, params: String?) {
        generation += 1
        val myGeneration = generation
        selectedTabTitle = title
        loading = true
        error = null
        loadingMore = false
        loadMoreError = null
        videos = emptyList()
        shorts = emptyList()
        playlists = emptyList()
        continuation = null
        try {
            YouTubei.channel(channelId, params = params).fold(
                onSuccess = { page ->
                    if (myGeneration != generation) return@fold
                    applyHeader(page)
                    if (page.tabs.isNotEmpty()) tabs = page.tabs
                    applyContent(page)
                },
                onFailure = { throwable ->
                    if (myGeneration != generation) return@fold
                    error = throwable.message?.takeIf { it.isNotBlank() } ?: "Couldn't load this tab"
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
        if (loading || loadingMore || loadMoreInFlight) return
        val token = continuation?.takeIf { it.isNotBlank() } ?: return
        val currentTitle = selectedTabTitle
        val params = tabs.firstOrNull { it.title == currentTitle }?.params
        val myGeneration = generation
        loadMoreInFlight = true
        loadingMore = true
        loadMoreError = null
        try {
            YouTubei.channel(channelId, params = params, continuation = token).fold(
                onSuccess = { page ->
                    if (myGeneration != generation) return@fold
                    val added = appendPage(page)
                    continuation = if (!added && page.continuation == token) null else page.continuation
                },
                onFailure = { throwable ->
                    if (myGeneration != generation) return@fold
                    loadMoreError = throwable.message?.takeIf { it.isNotBlank() }
                        ?: "Couldn't load more videos"
                },
            )
        } finally {
            loadingMore = false
            loadMoreInFlight = false
        }
    }

    private fun applyHeader(page: YtChannelPage) {
        if (page.title.isNotBlank()) title = page.title
        page.avatarUrl?.takeIf { it.isNotBlank() }?.let { avatarUrl = it }
        page.bannerUrl?.takeIf { it.isNotBlank() }?.let { bannerUrl = it }
        page.handle?.takeIf { it.isNotBlank() }?.let { handle = it }
        page.subscriberText?.takeIf { it.isNotBlank() }?.let { subscriberText = it }
        page.videoCountText?.takeIf { it.isNotBlank() }?.let { videoCountText = it }
        page.description?.takeIf { it.isNotBlank() }?.let { description = it }
    }

    private fun applyContent(page: YtChannelPage) {
        videos = withChannelFallback(page.videos)
        shorts = withChannelFallback(page.shorts)
        playlists = page.playlists
        continuation = page.continuation
        loadMoreError = null
    }

    private fun appendPage(page: YtChannelPage): Boolean {
        var added = false
        val newVideos = withChannelFallback(page.videos)
        if (newVideos.isNotEmpty()) {
            val known = videos.mapTo(HashSet()) { it.videoId }
            val fresh = newVideos.filter { known.add(it.videoId) }
            if (fresh.isNotEmpty()) {
                videos = videos + fresh
                added = true
            }
        }
        val newShorts = withChannelFallback(page.shorts)
        if (newShorts.isNotEmpty()) {
            val known = shorts.mapTo(HashSet()) { it.videoId }
            val fresh = newShorts.filter { known.add(it.videoId) }
            if (fresh.isNotEmpty()) {
                shorts = shorts + fresh
                added = true
            }
        }
        if (page.playlists.isNotEmpty()) {
            val known = playlists.mapTo(HashSet()) { it.playlistId }
            val fresh = page.playlists.filter { known.add(it.playlistId) }
            if (fresh.isNotEmpty()) {
                playlists = playlists + fresh
                added = true
            }
        }
        return added
    }

    private fun withChannelFallback(items: List<YtVideoItem>): List<YtVideoItem> {
        val name = title
        if (name.isBlank()) return items
        return items.map { video ->
            if (video.channelName.isBlank()) {
                video.copy(channelName = name, channelId = video.channelId ?: channelId)
            } else {
                video
            }
        }
    }
}

/** Channel page: header, supported tabs and the selected tab's videos / Shorts / playlists. */
@Composable
internal fun IosYouTubeChannelScreen(
    state: IosChannelPageState,
    scope: CoroutineScope,
    onBack: () -> Unit,
    onOpenVideo: (YtVideoItem) -> Unit,
    onOpenPlaylist: (YtPlaylistItem) -> Unit,
    onOpenShorts: (List<YtVideoItem>, Int, String?) -> Unit,
) {
    PlatformBackHandler(enabled = true) { onBack() }
    val bottomPadding = LocalNuvioBottomNavigationOverlayPadding.current

    LaunchedEffect(state.channelId) {
        state.loadInitial()
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(YtIosColors.background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        IosPageTopBar(
            title = state.title.takeIf { it.isNotBlank() } ?: "Channel",
            onBack = onBack,
        )
        val hasIdentity = state.title.isNotBlank() || !state.avatarUrl.isNullOrBlank()
        when {
            !state.loaded && state.loading && !hasIdentity -> IosLoadingState(
                modifier = Modifier.fillMaxSize(),
                label = "Loading channel…",
            )
            !state.loaded && !state.loading && state.error != null && !hasIdentity -> IosErrorState(
                message = state.error.orEmpty(),
                onRetry = { scope.launch { state.retry() } },
                modifier = Modifier.fillMaxSize(),
                title = "Couldn't load channel",
            )
            else -> IosChannelContent(
                state = state,
                scope = scope,
                bottomPadding = bottomPadding,
                onOpenVideo = onOpenVideo,
                onOpenPlaylist = onOpenPlaylist,
                onOpenShorts = onOpenShorts,
            )
        }
    }
}

@Composable
private fun IosChannelContent(
    state: IosChannelPageState,
    scope: CoroutineScope,
    bottomPadding: Dp,
    onOpenVideo: (YtVideoItem) -> Unit,
    onOpenPlaylist: (YtPlaylistItem) -> Unit,
    onOpenShorts: (List<YtVideoItem>, Int, String?) -> Unit,
) {
    val listState = state.listState
    val hasContent = state.hasContent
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
        state.videos.size,
        state.shorts.size,
        state.playlists.size,
        state.continuation,
        state.loadMoreError,
        state.selectedTabTitle,
    ) {
        if (
            nearEnd &&
            state.loaded &&
            !state.loading &&
            !state.loadingMore &&
            state.continuation != null &&
            state.loadMoreError == null &&
            hasContent
        ) {
            state.loadMore()
        }
    }

    val tabTitle = state.selectedTabTitle.orEmpty()
    val isShortsTab = tabTitle.equals("Shorts", ignoreCase = true)
    val isPlaylistsTab = tabTitle.equals("Playlists", ignoreCase = true)
    val showPlaylists = state.playlists.isNotEmpty() &&
        (isPlaylistsTab || (state.videos.isEmpty() && state.shorts.isEmpty()))
    val showShorts = state.shorts.isNotEmpty() && (isShortsTab || !showPlaylists)
    val showVideos = state.videos.isNotEmpty() && !isShortsTab && !isPlaylistsTab

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = bottomPadding + 24.dp),
    ) {
        item(key = "channel-header") {
            IosChannelHeader(state)
        }
        if (state.visibleTabs.isNotEmpty()) {
            item(key = "channel-tabs") {
                IosChannelTabs(
                    tabs = state.visibleTabs,
                    selectedTitle = state.selectedTabTitle,
                    onSelect = { tab ->
                        scope.launch {
                            state.selectTab(tab)
                            runCatching { state.listState.scrollToItem(0) }
                        }
                    },
                )
            }
        }
        when {
            state.loading && !hasContent -> item(key = "channel-loading") {
                Box(Modifier.fillMaxWidth().height(220.dp)) {
                    IosLoadingState(label = "Loading videos…")
                }
            }
            state.error != null && !hasContent -> item(key = "channel-error") {
                IosInlineError(
                    message = state.error.orEmpty(),
                    onRetry = { scope.launch { state.retry() } },
                )
            }
            !hasContent && state.loaded -> item(key = "channel-empty") {
                Text(
                    text = when {
                        isShortsTab -> "No Shorts from this channel yet."
                        isPlaylistsTab -> "No playlists from this channel yet."
                        else -> "No videos from this channel yet."
                    },
                    color = YtIosColors.textMuted,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 28.dp),
                )
            }
            else -> {
                if (showVideos) {
                    itemsIndexed(
                        state.videos,
                        key = { _, video -> "channel-video-${video.videoId}" },
                    ) { _, video ->
                        IosVideoRow(
                            video = video,
                            onClick = { onOpenVideo(video) },
                        )
                    }
                }
                if (showShorts) {
                    if (!isShortsTab) {
                        item(key = "channel-shorts-header") {
                            IosSectionHeader(title = "Shorts")
                        }
                    }
                    itemsIndexed(
                        state.shorts.chunked(2),
                        key = { index, row -> "channel-shorts-row-$index-${row.firstOrNull()?.videoId.orEmpty()}" },
                    ) { rowIndex, row ->
                        Box(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                            IosShortsGridRow(
                                rowIndex = rowIndex,
                                row = row,
                                onClickIndex = { index ->
                                    onOpenShorts(state.shorts, index, state.title)
                                },
                            )
                        }
                    }
                }
                if (showPlaylists) {
                    if (!isPlaylistsTab) {
                        item(key = "channel-playlists-header") {
                            IosSectionHeader(title = "Playlists")
                        }
                    }
                    itemsIndexed(
                        state.playlists,
                        key = { _, playlist -> "channel-playlist-${playlist.playlistId}" },
                    ) { _, playlist ->
                        IosPlaylistRow(
                            playlist = playlist,
                            onClick = { onOpenPlaylist(playlist) },
                        )
                    }
                }
                if (!isShortsTab && showShorts) {
                    item(key = "channel-shorts-spacer") {
                        Spacer(Modifier.height(2.dp))
                    }
                }
            }
        }
        item(key = "channel-footer") {
            IosListFooter(
                loading = state.loadingMore,
                error = state.loadMoreError,
                hasMore = state.continuation != null,
                onRetry = { scope.launch { state.loadMore() } },
                endMessage = if (hasContent && state.loaded && !state.loading && state.continuation == null) {
                    "You're all caught up"
                } else {
                    null
                },
            )
        }
    }
}

@Composable
private fun IosChannelHeader(state: IosChannelPageState) {
    Column(Modifier.fillMaxWidth()) {
        val banner = state.bannerUrl
        if (!banner.isNullOrBlank()) {
            AsyncImage(
                model = banner,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().height(104.dp),
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            IosChannelAvatar(
                url = state.avatarUrl,
                name = state.title,
                size = 64.dp,
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = state.title.ifBlank { "Channel" },
                    color = YtIosColors.text,
                    fontSize = 19.sp,
                    lineHeight = 23.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val identity = ytMetaLine(state.handle, state.subscriberText, state.videoCountText)
                if (identity.isNotBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = identity,
                        color = YtIosColors.textSecondary,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        val description = state.description?.trim().orEmpty()
        if (description.isNotEmpty()) {
            Text(
                text = description,
                color = YtIosColors.textSecondary,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 10.dp),
            )
        }
    }
}

@Composable
private fun IosChannelTabs(
    tabs: List<YtChannelTab>,
    selectedTitle: String?,
    onSelect: (YtChannelTab) -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
    ) {
        items(tabs, key = { tab -> "channel-tab-${tab.title}" }) { tab ->
            val selected = tab.title == selectedTitle
            val shape = RoundedCornerShape(50)
            Box(
                Modifier
                    .clip(shape)
                    .background(if (selected) YtIosColors.accent else YtIosColors.surface)
                    .border(1.dp, if (selected) YtIosColors.accent else YtIosColors.border, shape)
                    .clickable { onSelect(tab) }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Text(
                    text = tab.title,
                    color = if (selected) YtIosColors.text else YtIosColors.textSecondary,
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun IosShortsGridRow(
    rowIndex: Int,
    row: List<YtVideoItem>,
    onClickIndex: (Int) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        val cardWidth = ((maxWidth - 12.dp) / 2).coerceAtLeast(120.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            row.forEachIndexed { position, short ->
                IosShortCard(
                    video = short,
                    onClick = { onClickIndex(rowIndex * 2 + position) },
                    width = cardWidth,
                )
            }
            if (row.size == 1) {
                Spacer(Modifier.width(cardWidth))
            }
        }
    }
}

@Composable
internal fun IosChannelAvatar(
    url: String?,
    name: String,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier.size(size).clip(CircleShape).background(YtIosColors.surfaceRaised),
        contentAlignment = Alignment.Center,
    ) {
        if (!url.isNullOrBlank()) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                text = name.trim().take(1).uppercase().ifBlank { "?" },
                color = YtIosColors.textSecondary,
                fontSize = (size.value * 0.4f).sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}
