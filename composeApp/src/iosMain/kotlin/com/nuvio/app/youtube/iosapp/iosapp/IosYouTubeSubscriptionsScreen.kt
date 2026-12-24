package com.nuvio.app.youtube.iosapp

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.LocalNuvioBottomNavigationOverlayPadding
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.youtube.account.YouTubeAccountFeeds
import com.nuvio.app.youtube.innertube.YtChannelItem
import com.nuvio.app.youtube.innertube.YtHomeShelf
import com.nuvio.app.youtube.innertube.YtPlaylistItem
import com.nuvio.app.youtube.innertube.YtVideoItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

private const val HOME_SUBSCRIPTIONS_VIDEO_LIMIT = 12
private const val HOME_SUBSCRIPTIONS_SHORTS_LIMIT = 10

/**
 * Signed-in Subscriptions feed state shared between the Home row and the full Subscriptions page.
 * Backed by [YouTubeAccountFeeds.subscriptions] (`TVHTML5` browse `FEsubscriptions`).
 */
@Stable
internal class IosSubscriptionsState {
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

    val hasContent: Boolean
        get() = shelves.any { shelf ->
            shelf.videos.isNotEmpty() || shelf.shorts.isNotEmpty() ||
                shelf.channels.isNotEmpty() || shelf.playlists.isNotEmpty()
        }

    fun videos(): List<YtVideoItem> = shelves.flatMap { it.videos }.distinctBy { it.videoId }

    fun shorts(): List<YtVideoItem> = shelves.flatMap { it.shorts }.distinctBy { it.videoId }

    fun channels(): List<YtChannelItem> = shelves.flatMap { it.channels }.distinctBy { it.channelId }

    fun playlists(): List<YtPlaylistItem> = shelves.flatMap { it.playlists }.distinctBy { it.playlistId }

    /** Clears everything for an account change; in-flight loads from the previous account are dropped. */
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

    suspend fun load(force: Boolean = false) {
        if (loadInFlight) return
        if (loaded && !force && error == null) return
        val myGeneration = generation
        loadInFlight = true
        loading = true
        error = null
        loadMoreError = null
        try {
            val result = YouTubeAccountFeeds.subscriptions()
            if (myGeneration != generation) return
            result.fold(
                onSuccess = { feed ->
                    shelves = feed.shelves
                    continuation = feed.continuation
                    loaded = true
                },
                onFailure = { throwable ->
                    error = throwable.message?.takeIf { it.isNotBlank() } ?: "Couldn't load subscriptions"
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

    /** Fresh first page (manual refresh): drops the cached account Subscriptions page first. */
    suspend fun refresh() {
        if (loadInFlight) return
        YouTubeAccountFeeds.invalidate()
        load(force = true)
    }

    suspend fun retry() {
        if (loadInFlight) return
        load(force = true)
    }

    suspend fun loadMore() {
        if (loading || loadMoreInFlight) return
        val token = continuation?.takeIf { it.isNotBlank() } ?: return
        val myGeneration = generation
        loadMoreInFlight = true
        loadingMore = true
        loadMoreError = null
        try {
            val result = YouTubeAccountFeeds.subscriptions(token)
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
                    loadMoreError = throwable.message?.takeIf { it.isNotBlank() } ?: "Couldn't load more subscriptions"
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

/** One shelf of the Subscriptions page after cross-shelf de-duplication. */
private data class IosSubscriptionsSection(
    val title: String?,
    val videos: List<YtVideoItem>,
    val shorts: List<YtVideoItem>,
    val playlists: List<YtPlaylistItem>,
)

private fun buildSubscriptionSections(shelves: List<YtHomeShelf>): List<IosSubscriptionsSection> {
    val seenVideos = HashSet<String>()
    val seenShorts = HashSet<String>()
    val seenPlaylists = HashSet<String>()
    val out = mutableListOf<IosSubscriptionsSection>()
    for (shelf in shelves) {
        val videos = shelf.videos.filter { seenVideos.add(it.videoId) }
        val shorts = shelf.shorts.filter { seenShorts.add(it.videoId) && it.videoId !in seenVideos }
        val playlists = shelf.playlists.filter { seenPlaylists.add(it.playlistId) }
        if (videos.isEmpty() && shorts.isEmpty() && playlists.isEmpty()) continue
        out += IosSubscriptionsSection(
            title = shelf.title?.takeIf { it.isNotBlank() },
            videos = videos,
            shorts = shorts,
            playlists = playlists,
        )
    }
    return out
}

/**
 * Lightweight Subscriptions row shown on Home while signed in: a horizontal row of the newest
 * subscription videos with "View more" opening the full [IosYouTubeSubscriptionsScreen], plus
 * compact loading / empty / error states.
 */
@Composable
internal fun IosSubscriptionsHomeRow(
    state: IosSubscriptionsState,
    onOpenVideo: (YtVideoItem) -> Unit,
    onOpenChannel: (YtChannelItem) -> Unit,
    onOpenPlaylist: (YtPlaylistItem) -> Unit,
    onOpenShorts: (List<YtVideoItem>, Int, String?) -> Unit,
    onViewMore: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val videos = remember(state.shelves) { state.videos().take(HOME_SUBSCRIPTIONS_VIDEO_LIMIT) }
    val shorts = remember(state.shelves) { state.shorts().take(HOME_SUBSCRIPTIONS_SHORTS_LIMIT) }
    val channels = remember(state.shelves) { state.channels() }
    val hasAny = videos.isNotEmpty() || shorts.isNotEmpty() || channels.isNotEmpty() || state.hasContent
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 18.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Subscriptions",
                color = YtIosColors.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (hasAny) {
                Text(
                    text = "View more",
                    color = YtIosColors.accent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(onClick = onViewMore)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
        when {
            state.shelves.isEmpty() && state.error != null -> Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Couldn't load subscriptions",
                    color = YtIosColors.textSecondary,
                    fontSize = 13.sp,
                    modifier = Modifier.weight(1f),
                )
                IosPillButton(
                    text = "Retry",
                    onClick = onRetry,
                    icon = Icons.Default.Refresh,
                )
            }
            state.shelves.isEmpty() && (!state.loaded || state.loading) -> IosInlineLoading(text = "Loading subscriptions…")
            !hasAny -> Text(
                text = "No new videos from your subscriptions.",
                color = YtIosColors.textMuted,
                fontSize = 13.sp,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            )
            videos.isNotEmpty() -> BoxWithConstraints(Modifier.fillMaxWidth()) {
                val cardWidth = (maxWidth * 0.78f).coerceIn(220.dp, 330.dp)
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(videos, key = { video -> "subs-home-video-${video.videoId}" }) { video ->
                        IosVideoCard(
                            video = video,
                            onClick = { onOpenVideo(video) },
                            width = cardWidth,
                        )
                    }
                }
            }
            shorts.isNotEmpty() -> LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                itemsIndexed(
                    shorts,
                    key = { index, video -> "subs-home-short-$index-${video.videoId}" },
                ) { index, video ->
                    IosShortCard(
                        video = video,
                        onClick = { onOpenShorts(shorts, index, null) },
                    )
                }
            }
            channels.isNotEmpty() -> LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(channels, key = { channel -> "subs-home-channel-${channel.channelId}" }) { channel ->
                    IosChannelCard(
                        channel = channel,
                        onClick = { onOpenChannel(channel) },
                    )
                }
            }
            else -> {
                val playlists = remember(state.shelves) { state.playlists() }
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(playlists, key = { playlist -> "subs-home-playlist-${playlist.playlistId}" }) { playlist ->
                        IosPlaylistCard(
                            playlist = playlist,
                            onClick = { onOpenPlaylist(playlist) },
                        )
                    }
                }
            }
        }
    }
}

/**
 * Full signed-in Subscriptions page: subscribed channels row, then each subscription shelf's
 * videos (vertical rows), Shorts and playlists, with continuation paging.
 */
@Composable
internal fun IosYouTubeSubscriptionsScreen(
    state: IosSubscriptionsState,
    scope: CoroutineScope,
    onBack: () -> Unit,
    onOpenVideo: (YtVideoItem) -> Unit,
    onOpenChannel: (YtChannelItem) -> Unit,
    onOpenPlaylist: (YtPlaylistItem) -> Unit,
    onOpenShorts: (List<YtVideoItem>, Int, String?) -> Unit,
    showTopBar: Boolean = true,
) {
    val bottomPadding = LocalNuvioBottomNavigationOverlayPadding.current
    val listState = rememberLazyListState()

    if (showTopBar) {
        PlatformBackHandler(enabled = true) { onBack() }
    }

    LaunchedEffect(Unit) {
        if (!state.loaded) state.load()
    }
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

    Box(
        Modifier
            .fillMaxSize()
            .background(YtIosColors.background)
            .then(if (showTopBar) Modifier.windowInsetsPadding(WindowInsets.safeDrawing) else Modifier),
    ) {
        Column(Modifier.fillMaxSize()) {
            if (showTopBar) {
                IosPageTopBar(
                    title = "Subscriptions",
                    onBack = onBack,
                    trailing = {
                        IosPillButton(
                            text = "Refresh",
                            onClick = { scope.launch { state.refresh() } },
                            icon = Icons.Default.Refresh,
                        )
                    },
                )
            }
            when {
                state.shelves.isEmpty() && state.error != null -> IosErrorState(
                    message = state.error.orEmpty(),
                    onRetry = { scope.launch { state.retry() } },
                    modifier = Modifier.fillMaxSize(),
                    title = "Couldn't load subscriptions",
                )
                state.shelves.isEmpty() && (!state.loaded || state.loading) -> IosLoadingState(
                    modifier = Modifier.fillMaxSize(),
                    label = "Loading subscriptions…",
                )
                !state.hasContent -> IosEmptyState(
                    title = "No subscriptions yet",
                    message = "Subscribe to channels on YouTube and their new videos will show up here.",
                    actionText = "Refresh",
                    actionIcon = Icons.Default.Refresh,
                    onAction = { scope.launch { state.refresh() } },
                    modifier = Modifier.fillMaxSize(),
                )
                else -> {
                    val channels = remember(state.shelves) { state.channels() }
                    val sections = remember(state.shelves) { buildSubscriptionSections(state.shelves) }
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = 4.dp, bottom = bottomPadding + 24.dp),
                    ) {
                        if (state.error != null) {
                            item(key = "subs-error") {
                                IosInlineError(
                                    message = state.error.orEmpty(),
                                    onRetry = { scope.launch { state.retry() } },
                                )
                            }
                        }
                        if (channels.isNotEmpty()) {
                            item(key = "subs-channels") {
                                Column(Modifier.fillMaxWidth()) {
                                    IosSectionHeader(title = "Your channels")
                                    LazyRow(
                                        contentPadding = PaddingValues(horizontal = 16.dp),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        items(
                                            channels,
                                            key = { channel -> "subs-channel-${channel.channelId}" },
                                        ) { channel ->
                                            IosChannelCard(
                                                channel = channel,
                                                onClick = { onOpenChannel(channel) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        sections.forEachIndexed { index, section ->
                            val sectionTitle = section.title
                            if (sectionTitle != null) {
                                item(key = "subs-title-$index") {
                                    IosSectionHeader(title = sectionTitle)
                                }
                            }
                            if (section.videos.isNotEmpty()) {
                                items(
                                    section.videos,
                                    key = { video -> "subs-video-$index-${video.videoId}" },
                                ) { video ->
                                    val channelId = video.channelId?.takeIf { it.isNotBlank() }
                                    IosVideoRow(
                                        video = video,
                                        onClick = { onOpenVideo(video) },
                                        onChannelClick = if (channelId != null) {
                                            {
                                                onOpenChannel(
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
                            if (section.shorts.isNotEmpty()) {
                                item(key = "subs-shorts-$index") {
                                    LazyRow(
                                        contentPadding = PaddingValues(horizontal = 16.dp),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        itemsIndexed(
                                            section.shorts,
                                            key = { shortIndex, video ->
                                                "subs-short-$index-$shortIndex-${video.videoId}"
                                            },
                                        ) { shortIndex, video ->
                                            IosShortCard(
                                                video = video,
                                                onClick = { onOpenShorts(section.shorts, shortIndex, null) },
                                            )
                                        }
                                    }
                                }
                            }
                            if (section.playlists.isNotEmpty()) {
                                item(key = "subs-playlists-$index") {
                                    LazyRow(
                                        contentPadding = PaddingValues(horizontal = 16.dp),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        items(
                                            section.playlists,
                                            key = { playlist -> "subs-playlist-$index-${playlist.playlistId}" },
                                        ) { playlist ->
                                            IosPlaylistCard(
                                                playlist = playlist,
                                                onClick = { onOpenPlaylist(playlist) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        item(key = "subs-footer") {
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
    }
}
