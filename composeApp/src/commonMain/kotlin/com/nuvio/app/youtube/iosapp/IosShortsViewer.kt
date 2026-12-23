package com.nuvio.app.youtube.iosapp

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.LocalNuvioBottomNavigationOverlayPadding
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.core.youtube.YtPlaybackUrls
import com.nuvio.app.core.youtube.YtPlayerClient
import com.nuvio.app.youtube.YouTubeSettings
import com.nuvio.app.youtube.innertube.YtVideoItem
import com.nuvio.app.youtube.innertube.YtWatchInfo
import com.nuvio.app.youtube.innertube.YouTubei
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.time.Clock

/**
 * State for the vertical Shorts viewer. Either wraps a provided list (from Home shelves, Search
 * or a channel's Shorts tab) or, in [feedMode], pages the Shorts feed through [YouTubei.shortsPage].
 */
@Stable
internal class IosShortsState(
    initialVideos: List<YtVideoItem>,
    initialIndex: Int = 0,
    val channelNameFallback: String? = null,
    val feedMode: Boolean = false,
) {
    var videos by mutableStateOf(initialVideos)
    var continuation by mutableStateOf<String?>(null)
    var loaded by mutableStateOf(!feedMode && initialVideos.isNotEmpty())
    var loading by mutableStateOf(feedMode)
    var error by mutableStateOf<String?>(null)
    var loadingMore by mutableStateOf(false)
    var loadMoreError by mutableStateOf<String?>(null)
    var startIndex by mutableStateOf(initialIndex.coerceIn(0, (initialVideos.size - 1).coerceAtLeast(0)))

    private var loadInFlight = false
    private var loadMoreInFlight = false

    suspend fun loadInitial() {
        if (!feedMode || loaded || loadInFlight) return
        fetchFirstPage()
    }

    suspend fun retry() {
        if (!feedMode || loadInFlight) return
        fetchFirstPage()
    }

    private suspend fun fetchFirstPage() {
        loadInFlight = true
        loading = true
        error = null
        loadMoreError = null
        try {
            YouTubei.shortsPage().fold(
                onSuccess = { page ->
                    videos = page.shorts
                    continuation = page.continuation
                    loaded = true
                    error = null
                },
                onFailure = { throwable ->
                    error = throwable.message?.takeIf { it.isNotBlank() } ?: "Couldn't load Shorts"
                },
            )
        } finally {
            loading = false
            loadInFlight = false
        }
    }

    suspend fun loadMore() {
        if (!feedMode || loading || loadingMore || loadMoreInFlight) return
        val token = continuation?.takeIf { it.isNotBlank() } ?: return
        loadMoreInFlight = true
        loadingMore = true
        loadMoreError = null
        try {
            YouTubei.shortsPage(token).fold(
                onSuccess = { page ->
                    val known = videos.mapTo(HashSet()) { it.videoId }
                    val fresh = page.shorts.filter { known.add(it.videoId) }
                    if (fresh.isNotEmpty()) videos = videos + fresh
                    continuation = if (fresh.isEmpty() && page.continuation == token) null else page.continuation
                },
                onFailure = { throwable ->
                    loadMoreError = throwable.message?.takeIf { it.isNotBlank() }
                        ?: "Couldn't load more Shorts"
                },
            )
        } finally {
            loadingMore = false
            loadMoreInFlight = false
        }
    }
}

/** Full-screen vertical Shorts viewer: one MPV surface for the active page, swipe for the next. */
@Composable
internal fun IosShortsViewer(
    state: IosShortsState,
    scope: CoroutineScope,
    onBack: () -> Unit,
    onOpenChannel: (String, String?, String?) -> Unit,
) {
    PlatformBackHandler(enabled = true) { onBack() }

    LaunchedEffect(state) {
        state.loadInitial()
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        when {
            state.videos.isEmpty() && state.error != null -> IosErrorState(
                title = "Couldn't load Shorts",
                message = state.error.orEmpty(),
                onRetry = { scope.launch { state.retry() } },
                modifier = Modifier.fillMaxSize(),
            )
            state.videos.isEmpty() && (state.loading || !state.loaded) -> IosLoadingState(
                modifier = Modifier.fillMaxSize(),
                label = "Loading Shorts…",
            )
            state.videos.isEmpty() -> IosEmptyState(
                title = "No Shorts",
                message = "There are no Shorts to watch right now.",
                actionText = "Retry",
                actionIcon = Icons.Default.Refresh,
                onAction = { scope.launch { state.retry() } },
                modifier = Modifier.fillMaxSize(),
            )
            else -> IosShortsPager(
                state = state,
                scope = scope,
                onOpenChannel = onOpenChannel,
            )
        }

        // Fixed chrome over the pager.
        Box(Modifier.align(Alignment.TopCenter).padding(top = 14.dp)) {
            Text(
                text = "Shorts",
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
        IosShortsOverlayButton(
            icon = Icons.AutoMirrored.Filled.ArrowBack,
            contentDescription = "Back",
            onClick = onBack,
            modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
        )
        if (state.feedMode && state.loadMoreError != null) {
            Box(Modifier.align(Alignment.TopEnd).padding(8.dp)) {
                IosPillButton(
                    text = "Retry",
                    onClick = { scope.launch { state.loadMore() } },
                    icon = Icons.Default.Refresh,
                )
            }
        }
    }
}

@Composable
private fun IosShortsPager(
    state: IosShortsState,
    scope: CoroutineScope,
    onOpenChannel: (String, String?, String?) -> Unit,
) {
    val pagerState = rememberPagerState(
        initialPage = state.startIndex,
        pageCount = { state.videos.size },
    )
    // Remember the current Short so returning from a channel page resumes where the user was.
    LaunchedEffect(pagerState, pagerState.currentPage) {
        if (pagerState.currentPage in state.videos.indices) {
            state.startIndex = pagerState.currentPage
        }
    }

    // Prefetch the next Shorts feed page as the viewer approaches the end of the list.
    LaunchedEffect(
        pagerState.currentPage,
        state.videos.size,
        state.continuation,
        state.loaded,
        state.loading,
        state.loadingMore,
        state.loadMoreError,
    ) {
        val nearEnd = pagerState.currentPage >= state.videos.size - 3
        if (
            state.feedMode &&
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

    VerticalPager(
        state = pagerState,
        modifier = Modifier.fillMaxSize(),
        key = { page -> "short-$page-${state.videos.getOrNull(page)?.videoId.orEmpty()}" },
    ) { page ->
        val video = state.videos.getOrNull(page) ?: return@VerticalPager
        val active = pagerState.currentPage == page
        IosShortsPage(
            video = video,
            active = active,
            channelNameFallback = state.channelNameFallback,
            onOpenChannel = onOpenChannel,
            onEnded = {
                if (YouTubeSettings.autoplayNext()) {
                    scope.launch {
                        val next = pagerState.currentPage + 1
                        if (next < state.videos.size) {
                            pagerState.animateScrollToPage(next)
                        } else if (state.feedMode && state.continuation != null) {
                            state.loadMore()
                            if (next < state.videos.size) {
                                pagerState.animateScrollToPage(next)
                            }
                        }
                    }
                }
            },
        )
    }
}

private sealed interface IosShortPlayback {
    data object Loading : IosShortPlayback
    data class Ready(val urls: YtPlaybackUrls) : IosShortPlayback
    data class Failed(val message: String) : IosShortPlayback
}

@Composable
private fun IosShortsPage(
    video: YtVideoItem,
    active: Boolean,
    channelNameFallback: String?,
    onOpenChannel: (String, String?, String?) -> Unit,
    onEnded: () -> Unit,
) {
    var watchInfo by remember(video.videoId) { mutableStateOf<YtWatchInfo?>(null) }
    LaunchedEffect(video.videoId, active) {
        if (!active || watchInfo != null) return@LaunchedEffect
        YouTubei.watch(video.videoId).onSuccess { watchInfo = it }
    }

    val info = watchInfo
    val originalTitle = info?.title?.takeIf { it.isNotBlank() } ?: video.title
    val display = rememberDeArrowDisplay(
        videoId = video.videoId,
        title = originalTitle,
        thumbnailUrl = video.thumbnailUrl,
        enabled = !video.isLive && !video.isUpcoming,
    )
    val channelName = info?.channelName?.takeIf { it.isNotBlank() }
        ?: video.channelName.takeIf { it.isNotBlank() }
        ?: channelNameFallback.orEmpty()
    val channelId = info?.channelId?.takeIf { it.isNotBlank() }
        ?: video.channelId?.takeIf { it.isNotBlank() }
    val channelAvatar = info?.channelAvatarUrl
    val views = info?.viewCountText?.takeIf { it.isNotBlank() } ?: video.viewsText
    val date = info?.dateText?.takeIf { it.isNotBlank() } ?: video.publishedText
    val bottomOverlayPadding = LocalNuvioBottomNavigationOverlayPadding.current

    // Record each Short in local watch history when it becomes the active page, and refresh the
    // entry once the watch details arrive.
    LaunchedEffect(video.videoId, active, watchInfo) {
        if (!active) return@LaunchedEffect
        IosYouTubeHistory.record(
            IosYouTubeHistoryEntry(
                videoId = video.videoId,
                title = originalTitle,
                channelName = channelName,
                channelId = channelId,
                thumbnailUrl = video.thumbnailUrl?.takeIf { it.isNotBlank() } ?: youtubeThumbnailUrl(video.videoId),
                durationText = video.durationText,
                watchedAtMs = Clock.System.now().toEpochMilliseconds(),
            ),
        )
    }

    var resolution by remember(video.videoId) { mutableStateOf<IosShortPlayback>(IosShortPlayback.Loading) }
    var attempt by remember(video.videoId) { mutableStateOf(0) }
    var preferredClient by remember(video.videoId) { mutableStateOf<String?>(null) }
    var autoRetryCount by remember(video.videoId) { mutableStateOf(0) }
    LaunchedEffect(video.videoId, active, attempt) {
        if (!active) return@LaunchedEffect
        resolution = IosShortPlayback.Loading
        val preferredHeight = YouTubeSettings.preferredHeight()
        val maxHeight = if (preferredHeight > 0) preferredHeight else 1080
        resolution = YtPlayerClient.playbackUrls(
            video.videoId,
            maxHeight = maxHeight,
            preferredClient = preferredClient,
        ).fold(
            onSuccess = { IosShortPlayback.Ready(it) },
            onFailure = { error ->
                IosShortPlayback.Failed(
                    error.message?.takeIf { it.isNotBlank() }
                        ?: "Couldn't find a playable stream for this Short.",
                )
            },
        )
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // Poster remains visible behind the player while loading and for inactive pages.
        if (!display.thumbnailUrl.isNullOrBlank()) {
            AsyncImage(
                model = display.thumbnailUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().alpha(0.55f),
            )
        }
        if (active) {
            when (val result = resolution) {
                is IosShortPlayback.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(
                            color = Color.White,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(32.dp),
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = "Loading Short…",
                            color = Color.White.copy(alpha = 0.86f),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
                is IosShortPlayback.Failed -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = "Couldn't play this Short",
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = result.message,
                            color = Color.White.copy(alpha = 0.78f),
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            textAlign = TextAlign.Center,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(10.dp))
                        IosPillButton(
                            text = "Retry",
                            onClick = { attempt += 1 },
                            icon = Icons.Default.Refresh,
                        )
                    }
                }
                is IosShortPlayback.Ready -> IosShortsPlayer(
                    videoId = video.videoId,
                    urls = result.urls,
                    onEnded = onEnded,
                    onRetry = { attempt += 1 },
                    onPlaybackFailed = {
                        if (autoRetryCount < 2) {
                            autoRetryCount += 1
                            val lastClient = result.urls.clientName
                            preferredClient = when {
                                lastClient.equals("IOS", ignoreCase = true) -> "ANDROID_VR"
                                lastClient.equals("ANDROID_VR", ignoreCase = true) -> "IOS"
                                else -> preferredClient
                            }
                            attempt += 1
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        // Bottom scrim with title / channel / stats.
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f)),
                    ),
                )
                .padding(start = 16.dp, end = 16.dp, top = 56.dp, bottom = 22.dp + bottomOverlayPadding),
        ) {
            Column(Modifier.fillMaxWidth()) {
                if (display.title.isNotBlank()) {
                    Text(
                        text = display.title,
                        color = Color.White,
                        fontSize = 15.sp,
                        lineHeight = 19.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (channelName.isNotBlank() || !views.isNullOrBlank() || !date.isNullOrBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (channelName.isNotBlank()) {
                            IosChannelAvatar(url = channelAvatar, name = channelName, size = 30.dp)
                        }
                        Column(Modifier.weight(1f)) {
                            if (channelName.isNotBlank()) {
                                Text(
                                    text = channelName,
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = if (channelId != null) {
                                        Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .clickable { onOpenChannel(channelId, channelName, channelAvatar) }
                                    } else {
                                        Modifier
                                    },
                                )
                            }
                            val meta = ytMetaLine(views, date)
                            if (meta.isNotBlank()) {
                                Text(
                                    text = meta,
                                    color = Color.White.copy(alpha = 0.78f),
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun IosShortsPlayer(
    videoId: String,
    urls: YtPlaybackUrls,
    onEnded: () -> Unit,
    onRetry: () -> Unit,
    onPlaybackFailed: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val controller = remember(videoId) { OneTubePlayerController() }
    var playWhenReady by remember(videoId) { mutableStateOf(true) }
    var playerState by remember(videoId) { mutableStateOf(OneTubePlayerState(isLoading = true)) }
    val latestOnEnded = rememberUpdatedState(onEnded)
    val latestOnPlaybackFailed = rememberUpdatedState(onPlaybackFailed)
    var autoRetryRequested by remember(videoId, urls.videoUrl) { mutableStateOf(false) }
    val playbackError = playerState.error
    LaunchedEffect(playbackError, urls.videoUrl) {
        if (playbackError != null && !autoRetryRequested) {
            autoRetryRequested = true
            latestOnPlaybackFailed.value()
        }
    }

    Box(modifier) {
        OneTubeVideoSurface(
            videoUrl = urls.videoUrl,
            audioUrl = urls.audioUrl,
            headers = urls.headers,
            startPositionMs = 0L,
            playWhenReady = playWhenReady,
            controller = controller,
            clientName = urls.clientName,
            onState = { updated -> playerState = updated },
            onEnded = { latestOnEnded.value() },
            modifier = Modifier.fillMaxSize(),
        )

        // Tap anywhere on the video to pause / resume (or replay after the end).
        Box(
            Modifier.fillMaxSize().pointerInput(Unit) {
                detectTapGestures {
                    val state = playerState
                    if (state.isEnded) {
                        controller.seek(0L)
                        playWhenReady = true
                        if (!state.isPlaying) controller.togglePlay()
                    } else {
                        playWhenReady = !state.isPlaying
                        controller.togglePlay()
                    }
                }
            },
        )

        val error = playerState.error
        when {
            error != null -> Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f)),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "Playback error",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = error,
                        color = Color.White.copy(alpha = 0.78f),
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        textAlign = TextAlign.Center,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(10.dp))
                    IosPillButton(
                        text = "Retry",
                        onClick = onRetry,
                        icon = Icons.Default.Refresh,
                    )
                }
            }
            playerState.isLoading && !playerState.isPlaying -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    color = Color.White,
                    strokeWidth = 2.5.dp,
                    modifier = Modifier.size(32.dp),
                )
            }
            !playerState.isPlaying && !playerState.isEnded -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Box(
                    Modifier.size(58.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = "Play",
                        tint = Color.White,
                        modifier = Modifier.size(32.dp),
                    )
                }
            }
            playerState.isEnded -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Box(
                    Modifier.size(58.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = "Replay",
                        tint = Color.White,
                        modifier = Modifier.size(32.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun IosShortsOverlayButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.5f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = Color.White,
            modifier = Modifier.size(22.dp),
        )
    }
}
