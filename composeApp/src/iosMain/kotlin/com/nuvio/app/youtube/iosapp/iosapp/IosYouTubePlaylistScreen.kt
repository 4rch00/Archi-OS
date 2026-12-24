package com.nuvio.app.youtube.iosapp

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.LocalNuvioBottomNavigationOverlayPadding
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.youtube.innertube.YtPlaylistItem
import com.nuvio.app.youtube.innertube.YtPlaylistPage
import com.nuvio.app.youtube.innertube.YtVideoItem
import com.nuvio.app.youtube.innertube.YouTubei
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Loaded state for one playlist page kept on the navigation stack. */
@Stable
internal class IosPlaylistPageState(
    val playlistId: String,
    initialTitle: String? = null,
    initialThumbnailUrl: String? = null,
    initialAuthor: String? = null,
    initialCountText: String? = null,
) {
    var title by mutableStateOf(initialTitle.orEmpty())
    var thumbnailUrl by mutableStateOf(initialThumbnailUrl)
    var authorName by mutableStateOf(initialAuthor)
    var authorId by mutableStateOf<String?>(null)
    var authorAvatarUrl by mutableStateOf<String?>(null)
    var videoCountText by mutableStateOf(initialCountText)
    var viewCountText by mutableStateOf<String?>(null)
    var description by mutableStateOf<String?>(null)
    var videos by mutableStateOf<List<YtVideoItem>>(emptyList())
    var continuation by mutableStateOf<String?>(null)

    var loaded by mutableStateOf(false)
    var loading by mutableStateOf(true)
    var error by mutableStateOf<String?>(null)
    var loadingMore by mutableStateOf(false)
    var loadMoreError by mutableStateOf<String?>(null)

    val listState = LazyListState()

    private var loadInFlight = false
    private var loadMoreInFlight = false

    suspend fun loadInitial() {
        if (loaded || loadInFlight) return
        loadInFlight = true
        loading = true
        error = null
        try {
            YouTubei.playlist(playlistId).fold(
                onSuccess = { page ->
                    applyPage(page)
                    loaded = true
                    error = null
                },
                onFailure = { throwable ->
                    error = throwable.message?.takeIf { it.isNotBlank() } ?: "Couldn't load this playlist"
                },
            )
        } finally {
            loading = false
            loadInFlight = false
        }
    }

    suspend fun retry() {
        if (loadInFlight) return
        if (!loaded) {
            loadInitial()
            return
        }
        loadInFlight = true
        loading = true
        error = null
        loadMoreError = null
        try {
            YouTubei.playlist(playlistId).fold(
                onSuccess = { page -> applyPage(page) },
                onFailure = { throwable ->
                    error = throwable.message?.takeIf { it.isNotBlank() } ?: "Couldn't load this playlist"
                },
            )
        } finally {
            loading = false
            loadInFlight = false
        }
    }

    suspend fun loadMore() {
        if (loading || loadingMore || loadMoreInFlight) return
        val token = continuation?.takeIf { it.isNotBlank() } ?: return
        loadMoreInFlight = true
        loadingMore = true
        loadMoreError = null
        try {
            YouTubei.playlist(playlistId, continuation = token).fold(
                onSuccess = { page ->
                    val known = videos.mapTo(HashSet()) { it.videoId }
                    val fresh = page.videos.filter { known.add(it.videoId) }
                    if (fresh.isNotEmpty()) videos = videos + fresh
                    continuation = if (fresh.isEmpty() && page.continuation == token) null else page.continuation
                },
                onFailure = { throwable ->
                    loadMoreError = throwable.message?.takeIf { it.isNotBlank() }
                        ?: "Couldn't load more videos"
                },
            )
        } finally {
            loadingMore = false
            loadMoreInFlight = false
        }
    }

    private fun applyPage(page: YtPlaylistPage) {
        if (page.title.isNotBlank()) title = page.title
        page.thumbnailUrl?.takeIf { it.isNotBlank() }?.let { thumbnailUrl = it }
        page.authorName?.takeIf { it.isNotBlank() }?.let { authorName = it }
        page.authorId?.takeIf { it.isNotBlank() }?.let { authorId = it }
        page.authorAvatarUrl?.takeIf { it.isNotBlank() }?.let { authorAvatarUrl = it }
        page.videoCountText?.takeIf { it.isNotBlank() }?.let { videoCountText = it }
        page.viewCountText?.takeIf { it.isNotBlank() }?.let { viewCountText = it }
        page.description?.takeIf { it.isNotBlank() }?.let { description = it }
        videos = page.videos
        continuation = page.continuation
        loadMoreError = null
    }
}

/** Playlist page: header/sidebar info and the indexed video list with continuation paging. */
@Composable
internal fun IosYouTubePlaylistScreen(
    state: IosPlaylistPageState,
    scope: CoroutineScope,
    onBack: () -> Unit,
    onOpenVideo: (YtVideoItem) -> Unit,
    onOpenChannel: (String, String?, String?) -> Unit,
) {
    PlatformBackHandler(enabled = true) { onBack() }
    val bottomPadding = LocalNuvioBottomNavigationOverlayPadding.current

    LaunchedEffect(state.playlistId) {
        state.loadInitial()
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(YtIosColors.background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        IosPageTopBar(
            title = state.title.takeIf { it.isNotBlank() } ?: "Playlist",
            onBack = onBack,
        )
        val hasIdentity = state.title.isNotBlank() ||
            !state.thumbnailUrl.isNullOrBlank() ||
            !state.authorName.isNullOrBlank()
        when {
            !state.loaded && state.loading && !hasIdentity -> IosLoadingState(
                modifier = Modifier.fillMaxSize(),
                label = "Loading playlist…",
            )
            !state.loaded && !state.loading && state.error != null && !hasIdentity -> IosErrorState(
                message = state.error.orEmpty(),
                onRetry = { scope.launch { state.retry() } },
                modifier = Modifier.fillMaxSize(),
                title = "Couldn't load playlist",
            )
            else -> IosPlaylistContent(
                state = state,
                scope = scope,
                bottomPadding = bottomPadding,
                onOpenVideo = onOpenVideo,
                onOpenChannel = onOpenChannel,
            )
        }
    }
}

@Composable
private fun IosPlaylistContent(
    state: IosPlaylistPageState,
    scope: CoroutineScope,
    bottomPadding: Dp,
    onOpenVideo: (YtVideoItem) -> Unit,
    onOpenChannel: (String, String?, String?) -> Unit,
) {
    val listState = state.listState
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
        state.continuation,
        state.loadMoreError,
    ) {
        if (
            nearEnd &&
            state.loaded &&
            !state.loading &&
            !state.loadingMore &&
            state.videos.isNotEmpty() &&
            state.continuation != null &&
            state.loadMoreError == null
        ) {
            state.loadMore()
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = bottomPadding + 24.dp),
    ) {
        item(key = "playlist-header") {
            IosPlaylistHeader(state = state, onOpenChannel = onOpenChannel)
        }
        when {
            state.loading && state.videos.isEmpty() -> item(key = "playlist-loading") {
                Box(Modifier.fillMaxWidth().height(200.dp)) {
                    IosLoadingState(label = "Loading videos…")
                }
            }
            state.error != null && state.videos.isEmpty() -> item(key = "playlist-error") {
                IosInlineError(
                    message = state.error.orEmpty(),
                    onRetry = { scope.launch { state.retry() } },
                )
            }
            state.loaded && state.videos.isEmpty() -> item(key = "playlist-empty") {
                Text(
                    text = "This playlist has no videos yet.",
                    color = YtIosColors.textMuted,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 28.dp),
                )
            }
            state.videos.isNotEmpty() -> {
                item(key = "playlist-videos-header") {
                    IosSectionHeader(title = "Videos")
                }
                itemsIndexed(
                    state.videos,
                    key = { _, video -> "playlist-video-${video.videoId}" },
                ) { index, video ->
                    val authorId = state.authorId?.takeIf { it.isNotBlank() }
                    val authorName = state.authorName?.takeIf { it.isNotBlank() }
                    IosPlaylistVideoRow(
                        index = index,
                        video = video,
                        onClick = { onOpenVideo(video) },
                        onChannelClick = if (authorId != null && authorName != null) {
                            { onOpenChannel(authorId, authorName, state.authorAvatarUrl) }
                        } else {
                            null
                        },
                    )
                }
            }
        }
        item(key = "playlist-footer") {
            IosListFooter(
                loading = state.loadingMore,
                error = state.loadMoreError,
                hasMore = state.continuation != null,
                onRetry = { scope.launch { state.loadMore() } },
                endMessage = if (state.loaded && !state.loading && state.continuation == null && state.videos.isNotEmpty()) {
                    "End of playlist"
                } else {
                    null
                },
            )
        }
    }
}

@Composable
private fun IosPlaylistHeader(
    state: IosPlaylistPageState,
    onOpenChannel: (String, String?, String?) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        val thumb = state.thumbnailUrl
        if (!thumb.isNullOrBlank()) {
            IosThumbnail(
                url = thumb,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).aspectRatio(16f / 9f),
                cornerRadius = 14.dp,
                badgeText = state.videoCountText,
            )
            Spacer(Modifier.height(12.dp))
        }
        Text(
            text = state.title.ifBlank { "Playlist" },
            color = YtIosColors.text,
            fontSize = 19.sp,
            lineHeight = 24.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        val author = state.authorName?.takeIf { it.isNotBlank() }
        val authorId = state.authorId?.takeIf { it.isNotBlank() }
        if (author != null) {
            Spacer(Modifier.height(8.dp))
            val rowModifier = if (authorId != null) {
                Modifier.fillMaxWidth().clickable { onOpenChannel(authorId, author, state.authorAvatarUrl) }
            } else {
                Modifier.fillMaxWidth()
            }
            Row(
                rowModifier.padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IosChannelAvatar(url = state.authorAvatarUrl, name = author, size = 28.dp)
                Text(
                    text = author,
                    color = YtIosColors.text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (authorId != null) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = "Open channel",
                        tint = YtIosColors.textMuted,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
        val meta = ytMetaLine(state.viewCountText, state.videoCountText)
        if (meta.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = meta,
                color = YtIosColors.textSecondary,
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
            )
        }
        val description = state.description?.trim().orEmpty()
        if (description.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = description,
                color = YtIosColors.textSecondary,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        Spacer(Modifier.height(4.dp))
    }
}

/** Compact playlist row used by the channel Playlists tab (thumbnail, title, channel + count). */
@Composable
internal fun IosPlaylistRow(
    playlist: YtPlaylistItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IosThumbnail(
            url = playlist.thumbnailUrl,
            modifier = Modifier.width(140.dp).aspectRatio(16f / 9f),
            cornerRadius = 10.dp,
            badgeText = playlist.videoCountText,
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = playlist.title.ifBlank { "Playlist" },
                color = YtIosColors.text,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = ytMetaLine(playlist.channelName, playlist.videoCountText)
            if (meta.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = meta,
                    color = YtIosColors.textSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Indexed playlist video row: position number, thumbnail + duration badge, title and metadata. */
@Composable
private fun IosPlaylistVideoRow(
    index: Int,
    video: YtVideoItem,
    onClick: () -> Unit,
    onChannelClick: (() -> Unit)? = null,
) {
    val display = rememberDeArrowVideo(video)
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = (index + 1).toString(),
            color = YtIosColors.textMuted,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(22.dp),
        )
        IosThumbnail(
            url = display.thumbnailUrl,
            modifier = Modifier.width(136.dp).aspectRatio(16f / 9f),
            cornerRadius = 10.dp,
            badgeText = video.durationText,
            isLive = video.isLive,
            isUpcoming = video.isUpcoming,
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = display.title.ifBlank { "Untitled video" },
                color = YtIosColors.text,
                fontSize = 13.sp,
                lineHeight = 17.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (video.channelName.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = video.channelName,
                    color = YtIosColors.textSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (onChannelClick != null) {
                        Modifier.clickable(onClick = onChannelClick)
                    } else {
                        Modifier
                    },
                )
            }
            val meta = ytMetaLine(video.viewsText, video.publishedText)
            if (meta.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = meta,
                    color = YtIosColors.textMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
