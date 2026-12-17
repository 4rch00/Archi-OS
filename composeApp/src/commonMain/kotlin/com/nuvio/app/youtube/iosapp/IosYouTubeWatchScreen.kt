package com.nuvio.app.youtube.iosapp

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.LocalNuvioBottomNavigationOverlayPadding
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.core.youtube.YtPlaybackUrls
import com.nuvio.app.core.youtube.YtPlayerClient
import com.nuvio.app.features.player.skip.SkipInterval
import com.nuvio.app.youtube.YouTubeProgress
import com.nuvio.app.youtube.YouTubeSettings
import com.nuvio.app.youtube.YouTubeSponsorBlock
import com.nuvio.app.youtube.innertube.YtComment
import com.nuvio.app.youtube.innertube.YtVideoItem
import com.nuvio.app.youtube.innertube.YtWatchInfo
import com.nuvio.app.youtube.innertube.YouTubei
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Clock

/**
 * In-screen OneTube watch view for iOS: real MPV playback of streams resolved through the
 * shared [YtPlayerClient], alongside watch metadata, likes, expandable description, comments
 * (loaded on demand) and the paginated "Up next" list.
 */
@Composable
internal fun IosYouTubeWatchScreen(
    videoId: String,
    initialTitle: String,
    initialPoster: String?,
    onBack: () -> Unit,
    onOpenVideo: (YtVideoItem) -> Unit,
    onOpenChannel: (String, String, String?) -> Unit = { _, _, _ -> },
) {
    PlatformBackHandler(enabled = true) { onBack() }

    val scope = rememberCoroutineScope()
    val state = remember(videoId) { IosWatchState(videoId) }
    val listState = rememberLazyListState()
    val bottomPadding = LocalNuvioBottomNavigationOverlayPadding.current

    var playback by remember(videoId) {
        mutableStateOf<IosPlaybackResolution>(IosPlaybackResolution.Loading)
    }
    var playbackAttempt by remember(videoId) { mutableStateOf(0) }
    val startPositionMs = remember(videoId) {
        YouTubeProgress.localState(videoId)?.first ?: 0L
    }

    LaunchedEffect(videoId) {
        state.load()
    }

    LaunchedEffect(videoId, playbackAttempt) {
        playback = IosPlaybackResolution.Loading
        val preferredHeight = YouTubeSettings.preferredHeight()
        val maxHeight = if (preferredHeight > 0) preferredHeight else 1080
        val resolved: IosPlaybackResolution = YtPlayerClient.playbackUrls(videoId, maxHeight = maxHeight).fold(
            onSuccess = { IosPlaybackResolution.Ready(it) },
            onFailure = { error ->
                IosPlaybackResolution.Failed(
                    error.message?.takeIf { it.isNotBlank() }
                        ?: "Couldn't find a playable stream for this video.",
                )
            },
        )
        playback = resolved
    }

    LaunchedEffect(videoId, state.info?.title) {
        val title = state.info?.title?.takeIf { it.isNotBlank() } ?: initialTitle
        YouTubeProgress.remember(videoId, title, initialPoster)
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(YtIosColors.background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        // Cap the player so landscape phones still have room for the details below it.
        val playerWidth = minOf(maxWidth - 24.dp, 720.dp, maxHeight * 0.42f * (16f / 9f))
            .coerceAtLeast(0.dp)
        Column(Modifier.fillMaxSize()) {
            IosWatchTopBar(
                title = state.info?.title?.takeIf { it.isNotBlank() } ?: initialTitle,
                onBack = onBack,
            )
            Box(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                IosWatchPlayer(
                    videoId = videoId,
                    posterUrl = initialPoster,
                    isLive = state.info?.isLive == true,
                    isUpcoming = state.info?.isUpcoming == true,
                    resolution = playback,
                    startPositionMs = startPositionMs,
                    relatedNext = state.related.firstOrNull(),
                    onRetryResolve = { playbackAttempt += 1 },
                    onOpenVideo = onOpenVideo,
                    modifier = Modifier.width(playerWidth),
                )
            }
            Spacer(Modifier.height(8.dp))
            val info = state.info
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (info != null) {
                    val nearEnd by remember(listState) {
                        derivedStateOf {
                            val layout = listState.layoutInfo
                            val total = layout.totalItemsCount
                            total > 0 && (layout.visibleItemsInfo.lastOrNull()?.index ?: 0) >= total - 2
                        }
                    }
                    LaunchedEffect(
                        nearEnd,
                        info.videoId,
                        state.related.size,
                        state.relatedContinuation,
                        state.relatedLoadingMore,
                        state.relatedError,
                    ) {
                        if (
                            nearEnd &&
                            !state.relatedLoadingMore &&
                            state.relatedContinuation != null &&
                            state.relatedError == null
                        ) {
                            scope.launch { state.loadMoreRelated() }
                        }
                    }
                    IosWatchDetails(
                        info = info,
                        state = state,
                        listState = listState,
                        bottomPadding = bottomPadding,
                        scope = scope,
                        onOpenVideo = onOpenVideo,
                        onOpenChannel = onOpenChannel,
                    )
                } else if (state.loading) {
                    IosLoadingState(
                        modifier = Modifier.fillMaxSize(),
                        label = "Loading video…",
                    )
                } else {
                    IosErrorState(
                        title = "Couldn't load video",
                        message = state.error?.takeIf { it.isNotBlank() }
                            ?: "This video's details are unavailable right now.",
                        onRetry = { scope.launch { state.load() } },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}

@Stable
private class IosWatchState(private val videoId: String) {
    var info by mutableStateOf<YtWatchInfo?>(null)
    var loading by mutableStateOf(true)
    var error by mutableStateOf<String?>(null)

    var related by mutableStateOf<List<YtVideoItem>>(emptyList())
    var relatedContinuation by mutableStateOf<String?>(null)
    var relatedLoadingMore by mutableStateOf(false)
    var relatedError by mutableStateOf<String?>(null)

    var descriptionExpanded by mutableStateOf(false)

    var showComments by mutableStateOf(false)
    var comments by mutableStateOf<List<YtComment>>(emptyList())
    var commentsContinuation by mutableStateOf<String?>(null)
    var commentsLoaded by mutableStateOf(false)
    var commentsLoading by mutableStateOf(false)
    var commentsLoadingMore by mutableStateOf(false)
    var commentsError by mutableStateOf<String?>(null)
    var commentsCountText by mutableStateOf<String?>(null)

    private var loadInFlight = false
    private var relatedInFlight = false
    private var commentsInFlight = false

    suspend fun load() {
        if (loadInFlight) return
        loadInFlight = true
        loading = true
        error = null
        try {
            val result = YouTubei.watch(videoId)
            result.fold(
                onSuccess = { watch ->
                    info = watch
                    related = watch.related
                    relatedContinuation = watch.relatedContinuation
                    relatedError = null
                    commentsContinuation = watch.commentsContinuation
                    commentsCountText = watch.commentsCountText
                },
                onFailure = { throwable ->
                    error = throwable.message?.takeIf { it.isNotBlank() } ?: "Couldn't load this video"
                },
            )
        } finally {
            loading = false
            loadInFlight = false
        }
    }

    suspend fun loadMoreRelated() {
        if (relatedInFlight) return
        val token = relatedContinuation?.takeIf { it.isNotBlank() } ?: return
        relatedInFlight = true
        relatedLoadingMore = true
        relatedError = null
        try {
            val result = YouTubei.related(videoId, token)
            result.fold(
                onSuccess = { page ->
                    val known = related.mapTo(HashSet()) { it.videoId }
                    val added = page.videos.filter { known.add(it.videoId) }
                    if (added.isNotEmpty()) related = related + added
                    // Stop if the server repeats the same token without adding videos.
                    relatedContinuation = if (added.isEmpty() && page.continuation == token) {
                        null
                    } else {
                        page.continuation
                    }
                },
                onFailure = { throwable ->
                    relatedError = throwable.message?.takeIf { it.isNotBlank() }
                        ?: "Couldn't load more videos"
                },
            )
        } finally {
            relatedLoadingMore = false
            relatedInFlight = false
        }
    }

    suspend fun openComments() {
        showComments = true
        if (commentsLoaded || commentsInFlight) return
        val token = commentsContinuation?.takeIf { it.isNotBlank() } ?: return
        commentsInFlight = true
        commentsLoading = true
        commentsError = null
        try {
            val result = YouTubei.comments(token)
            result.fold(
                onSuccess = { page ->
                    comments = page.comments
                    commentsContinuation = page.continuation
                    page.commentsCountText?.takeIf { it.isNotBlank() }?.let { commentsCountText = it }
                    commentsLoaded = true
                },
                onFailure = { throwable ->
                    commentsError = throwable.message?.takeIf { it.isNotBlank() }
                        ?: "Couldn't load comments"
                },
            )
        } finally {
            commentsLoading = false
            commentsInFlight = false
        }
    }

    suspend fun loadMoreComments() {
        if (commentsInFlight) return
        val token = commentsContinuation?.takeIf { it.isNotBlank() } ?: return
        commentsInFlight = true
        commentsLoadingMore = true
        commentsError = null
        try {
            val result = YouTubei.comments(token)
            result.fold(
                onSuccess = { page ->
                    if (page.comments.isNotEmpty()) {
                        val known = comments.mapTo(HashSet()) { commentKey(it) }
                        comments = comments + page.comments.filter { known.add(commentKey(it)) }
                    }
                    commentsContinuation = page.continuation
                    page.commentsCountText?.takeIf { it.isNotBlank() }?.let { commentsCountText = it }
                },
                onFailure = { throwable ->
                    commentsError = throwable.message?.takeIf { it.isNotBlank() }
                        ?: "Couldn't load more comments"
                },
            )
        } finally {
            commentsLoadingMore = false
            commentsInFlight = false
        }
    }
}

private fun commentKey(comment: YtComment): String =
    comment.commentId?.takeIf { it.isNotBlank() } ?: "${comment.author}|${comment.text.take(60)}"

// ---- Watch chrome ------------------------------------------------------------

@Composable
private fun IosWatchTopBar(
    title: String,
    onBack: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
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
                tint = YtIosColors.text,
                modifier = Modifier.size(22.dp),
            )
            Text(
                text = "Back",
                color = YtIosColors.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        Spacer(Modifier.width(4.dp))
        Text(
            text = title.ifBlank { "Video" },
            color = YtIosColors.textSecondary,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(end = 12.dp),
        )
    }
}

// ---- Player -----------------------------------------------------------------

private sealed interface IosPlaybackResolution {
    data object Loading : IosPlaybackResolution
    data class Ready(val urls: YtPlaybackUrls) : IosPlaybackResolution
    data class Failed(val message: String) : IosPlaybackResolution
}

private class IosProgressThrottle {
    var lastRecordedAtMs: Long = 0L
    var recordedEnd: Boolean = false
}

/** 16:9 black player box: resolving spinner, error + retry, or the live MPV surface. */
@Composable
private fun IosWatchPlayer(
    videoId: String,
    posterUrl: String?,
    isLive: Boolean,
    isUpcoming: Boolean,
    resolution: IosPlaybackResolution,
    startPositionMs: Long,
    relatedNext: YtVideoItem?,
    onRetryResolve: () -> Unit,
    onOpenVideo: (YtVideoItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier
            .aspectRatio(16f / 9f)
            .clip(shape)
            .background(Color.Black)
            .border(1.dp, YtIosColors.border, shape),
        contentAlignment = Alignment.Center,
    ) {
        when (resolution) {
            IosPlaybackResolution.Loading -> {
                IosPlayerPoster(posterUrl = posterUrl)
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(30.dp),
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "Loading stream…",
                        color = Color.White.copy(alpha = 0.86f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
            is IosPlaybackResolution.Failed -> {
                IosPlayerPoster(posterUrl = posterUrl)
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "Couldn't play this video",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = resolution.message,
                        color = Color.White.copy(alpha = 0.76f),
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        textAlign = TextAlign.Center,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(10.dp))
                    IosPillButton(
                        text = "Retry",
                        onClick = onRetryResolve,
                        icon = Icons.Default.Refresh,
                    )
                }
            }
            is IosPlaybackResolution.Ready -> {
                IosReadyPlayer(
                    videoId = videoId,
                    urls = resolution.urls,
                    startPositionMs = startPositionMs,
                    relatedNext = relatedNext,
                    onRetryResolve = onRetryResolve,
                    onOpenVideo = onOpenVideo,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        if (isLive) {
            IosLiveBadge(Modifier.align(Alignment.TopStart).padding(10.dp))
        } else if (isUpcoming) {
            IosTag(
                text = "UPCOMING",
                modifier = Modifier.align(Alignment.TopStart).padding(10.dp),
                background = YtIosColors.badge,
                foreground = Color.White,
            )
        }
    }
}

@Composable
private fun IosPlayerPoster(posterUrl: String?) {
    if (!posterUrl.isNullOrBlank()) {
        AsyncImage(
            model = posterUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().alpha(0.3f),
        )
    }
}

@Composable
private fun IosReadyPlayer(
    videoId: String,
    urls: YtPlaybackUrls,
    startPositionMs: Long,
    relatedNext: YtVideoItem?,
    onRetryResolve: () -> Unit,
    onOpenVideo: (YtVideoItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val controller = remember(videoId) { OneTubePlayerController() }
    var playerState by remember(videoId) { mutableStateOf(OneTubePlayerState(isLoading = true)) }
    var playWhenReady by remember(videoId) { mutableStateOf(true) }
    val throttle = remember(videoId) { IosProgressThrottle() }
    val latestRelatedNext = rememberUpdatedState(relatedNext)
    val latestOnOpenVideo = rememberUpdatedState(onOpenVideo)

    // SponsorBlock: community-marked parts of this video, segments already skipped or offered,
    // and the short "Skipped …" notice. Segments come back in seconds; playback is in ms.
    var sponsorSegments by remember(videoId) { mutableStateOf<List<SkipInterval>>(emptyList()) }
    var handledSegments by remember(videoId) { mutableStateOf<Set<String>>(emptySet()) }
    var skipNotice by remember(videoId) { mutableStateOf<String?>(null) }
    val sponsorAsk = YouTubeSettings.sponsorAsk()

    LaunchedEffect(videoId) {
        sponsorSegments = YouTubeSponsorBlock.segments(videoId)
    }

    val togglePlayback: () -> Unit = {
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

    val currentSegment: SkipInterval? = if (playerState.durationMs > 0L) {
        sponsorSegments.firstOrNull { segment ->
            val key = sponsorSegmentKey(segment)
            key !in handledSegments &&
                playerState.positionMs >= sponsorStartMs(segment) &&
                playerState.positionMs < sponsorEndMs(segment)
        }
    } else {
        null
    }

    val skipSegment: (SkipInterval) -> Unit = { segment ->
        handledSegments = handledSegments + sponsorSegmentKey(segment)
        val endMs = sponsorEndMs(segment).let { end ->
            if (playerState.durationMs > 0L) end.coerceAtMost(playerState.durationMs) else end
        }
        controller.seek(endMs)
        if (YouTubeSettings.sponsorNotice()) {
            skipNotice = sponsorSkippedNotice(segment.type)
        }
    }

    // Skip on our own when the setting says to skip rather than ask, once per segment.
    LaunchedEffect(currentSegment, playerState.isPlaying, sponsorAsk) {
        val segment = currentSegment ?: return@LaunchedEffect
        if (sponsorAsk || !playerState.isPlaying) return@LaunchedEffect
        skipSegment(segment)
    }

    LaunchedEffect(skipNotice) {
        if (skipNotice != null) {
            delay(2_500L)
            skipNotice = null
        }
    }

    Box(modifier) {
        OneTubeVideoSurface(
            videoUrl = urls.videoUrl,
            audioUrl = urls.audioUrl,
            headers = urls.headers,
            startPositionMs = startPositionMs,
            playWhenReady = playWhenReady,
            controller = controller,
            onState = { updated ->
                playerState = updated
                val hasProgress = updated.positionMs > 0L && updated.durationMs > 0L
                if (!updated.isEnded) throttle.recordedEnd = false
                val now = Clock.System.now().toEpochMilliseconds()
                val periodic = updated.isPlaying && hasProgress &&
                    now - throttle.lastRecordedAtMs >= 1_000L
                val finished = updated.isEnded && hasProgress && !throttle.recordedEnd
                if (periodic || finished) {
                    throttle.lastRecordedAtMs = now
                    if (finished) throttle.recordedEnd = true
                    YouTubeProgress.record(
                        contentId = YouTubeProgress.ID_PREFIX + videoId,
                        positionMs = updated.positionMs,
                        durationMs = updated.durationMs,
                    )
                }
            },
            onEnded = {
                // Auto-advance to the first related video, like the YouTube watch page.
                if (YouTubeSettings.autoplayNext()) {
                    val next = latestRelatedNext.value
                    if (next != null && next.videoId.isNotBlank() && next.videoId != videoId) {
                        latestOnOpenVideo.value(next)
                    }
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        val error = playerState.error
        when {
            error != null -> {
                Column(
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.72f))
                        .padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.Center,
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
                        onClick = onRetryResolve,
                        icon = Icons.Default.Refresh,
                    )
                }
            }
            playerState.isEnded -> {
                Box(
                    Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)),
                    contentAlignment = Alignment.Center,
                ) {
                    IosRoundPlayerButton(
                        icon = Icons.Default.Replay,
                        contentDescription = "Replay",
                        onClick = togglePlayback,
                    )
                }
            }
            playerState.isLoading && !playerState.isPlaying -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(34.dp),
                    )
                }
            }
            !playerState.isPlaying -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    IosRoundPlayerButton(
                        icon = Icons.Default.PlayArrow,
                        contentDescription = "Play",
                        onClick = togglePlayback,
                    )
                }
            }
        }

        skipNotice?.let { notice ->
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Text(
                    text = notice,
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }

        // Ask mode: offer a small Skip button over the player while inside a marked part.
        val segmentToOffer = currentSegment
        if (sponsorAsk && segmentToOffer != null && error == null && !playerState.isEnded) {
            Row(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 10.dp, bottom = 74.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(YtIosColors.accent)
                    .clickable { skipSegment(segmentToOffer) }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = sponsorSkipButtonLabel(segmentToOffer.type),
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }

        if (error == null) {
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.58f))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                IosPlayerSeekBar(
                    positionMs = playerState.positionMs,
                    durationMs = playerState.durationMs,
                    onSeek = { targetMs -> controller.seek(targetMs) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(4.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .clickable(onClick = togglePlayback),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = when {
                                playerState.isPlaying -> Icons.Default.Pause
                                playerState.isEnded -> Icons.Default.Replay
                                else -> Icons.Default.PlayArrow
                            },
                            contentDescription = if (playerState.isPlaying) "Pause" else "Play",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Text(
                        text = ytTimeLabel(playerState.positionMs, playerState.durationMs),
                        color = Color.White.copy(alpha = 0.92f),
                        fontSize = 11.sp,
                        maxLines = 1,
                    )
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

private fun sponsorSegmentKey(segment: SkipInterval): String =
    "${segment.startTime}|${segment.endTime}|${segment.type}"

private fun sponsorStartMs(segment: SkipInterval): Long =
    (segment.startTime * 1000.0).toLong().coerceAtLeast(0L)

private fun sponsorEndMs(segment: SkipInterval): Long =
    (segment.endTime * 1000.0).toLong().coerceAtLeast(0L)

private fun sponsorCategoryId(type: String): String =
    type.removePrefix("sponsorblock:").substringAfter("sponsorblock:")

private fun sponsorSkipButtonLabel(type: String): String = when (sponsorCategoryId(type)) {
    "sponsor" -> "Skip sponsor"
    "selfpromo" -> "Skip self-promo"
    "interaction" -> "Skip reminder"
    "intro" -> "Skip intro"
    "outro" -> "Skip outro"
    "preview" -> "Skip recap"
    "music_offtopic" -> "Skip non-music part"
    "filler" -> "Skip filler"
    else -> "Skip segment"
}

private fun sponsorSkippedNotice(type: String): String = when (sponsorCategoryId(type)) {
    "sponsor" -> "Skipped sponsor"
    "selfpromo" -> "Skipped self-promo"
    "interaction" -> "Skipped reminder"
    "intro" -> "Skipped intro"
    "outro" -> "Skipped outro"
    "preview" -> "Skipped recap"
    "music_offtopic" -> "Skipped non-music part"
    "filler" -> "Skipped filler"
    else -> "Skipped segment"
}

@Composable
private fun IosRoundPlayerButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(54.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.55f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = Color.White,
            modifier = Modifier.size(32.dp),
        )
    }
}

/** Thin progress bar; tapping seeks to that point (disabled for live streams without a duration). */
@Composable
private fun IosPlayerSeekBar(
    positionMs: Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val fraction = if (durationMs > 0L) {
        (positionMs.toDouble() / durationMs.toDouble()).toFloat().coerceIn(0f, 1f)
    } else {
        0f
    }
    var barWidthPx by remember { mutableStateOf(0) }
    val latestOnSeek = rememberUpdatedState(onSeek)
    Box(
        modifier
            .height(18.dp)
            .onSizeChanged { barWidthPx = it.width }
            .pointerInput(durationMs) {
                detectTapGestures { offset ->
                    if (durationMs > 0L && barWidthPx > 0) {
                        val targetFraction = (offset.x / barWidthPx.toFloat()).coerceIn(0f, 1f)
                        latestOnSeek.value((targetFraction.toDouble() * durationMs.toDouble()).toLong())
                    }
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(3.dp)
                .clip(RoundedCornerShape(50))
                .background(Color.White.copy(alpha = 0.28f)),
        )
        Box(
            Modifier
                .fillMaxWidth(fraction)
                .height(3.dp)
                .clip(RoundedCornerShape(50))
                .background(YtIosColors.accent),
        )
    }
}

private fun ytTimeLabel(positionMs: Long, durationMs: Long): String =
    if (durationMs > 0L) {
        "${ytFormatTime(positionMs)} / ${ytFormatTime(durationMs)}"
    } else {
        ytFormatTime(positionMs)
    }

/** Formats milliseconds as m:ss or h:mm:ss without java.util.Formatter (common-safe). */
internal fun ytFormatTime(ms: Long): String {
    val totalSeconds = ms.coerceAtLeast(0L) / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    val secondsText = if (seconds < 10L) "0$seconds" else seconds.toString()
    return if (hours > 0L) {
        val minutesText = if (minutes < 10L) "0$minutes" else minutes.toString()
        "$hours:$minutesText:$secondsText"
    } else {
        "$minutes:$secondsText"
    }
}

// ---- Watch content -----------------------------------------------------------

@Composable
private fun IosWatchDetails(
    info: YtWatchInfo,
    state: IosWatchState,
    listState: LazyListState,
    bottomPadding: Dp,
    scope: CoroutineScope,
    onOpenVideo: (YtVideoItem) -> Unit,
    onOpenChannel: (String, String, String?) -> Unit,
) {
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = bottomPadding + 24.dp),
    ) {
        item(key = "watch-meta") {
            IosWatchHeader(info = info)
        }
        item(key = "watch-channel") {
            val channelId = info.channelId?.takeIf { it.isNotBlank() }
            IosWatchChannelRow(
                info = info,
                onClick = if (channelId != null) {
                    { onOpenChannel(channelId, info.channelName, info.channelAvatarUrl) }
                } else {
                    null
                },
            )
        }
        val description = info.description?.trim().orEmpty()
        if (description.isNotEmpty()) {
            item(key = "watch-description") {
                IosWatchDescription(
                    description = description,
                    expanded = state.descriptionExpanded,
                    onToggle = { state.descriptionExpanded = !state.descriptionExpanded },
                )
            }
        }
        item(key = "watch-comments-header") {
            IosCommentsHeader(info = info, state = state, scope = scope)
        }
        if (state.showComments) {
            when {
                state.commentsLoading && state.comments.isEmpty() -> item(key = "comments-loading") {
                    IosInlineLoading(text = "Loading comments…")
                }
                state.commentsError != null && state.comments.isEmpty() -> item(key = "comments-error") {
                    IosInlineError(
                        message = state.commentsError.orEmpty(),
                        onRetry = { scope.launch { state.openComments() } },
                    )
                }
                state.comments.isEmpty() && state.commentsLoaded -> item(key = "comments-empty") {
                    Text(
                        text = "No comments yet.",
                        color = YtIosColors.textMuted,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                state.comments.isNotEmpty() -> {
                    itemsIndexed(
                        state.comments,
                        key = { index, comment -> "comment-$index-${comment.commentId.orEmpty()}" },
                    ) { _, comment ->
                        IosCommentRow(comment = comment)
                    }
                    if (
                        state.commentsContinuation != null ||
                        state.commentsLoadingMore ||
                        (state.commentsError != null && state.comments.isNotEmpty())
                    ) {
                        item(key = "comments-footer") {
                            IosCommentsFooter(state = state, scope = scope)
                        }
                    }
                }
                info.commentsContinuation.isNullOrBlank() -> item(key = "comments-unavailable") {
                    Text(
                        text = "Comments are unavailable for this video.",
                        color = YtIosColors.textMuted,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
        }
        item(key = "up-next-header") {
            IosSectionHeader(title = "Up next")
        }
        if (state.related.isEmpty()) {
            item(key = "related-empty") {
                Text(
                    text = if (state.relatedContinuation != null) {
                        "Loading recommendations…"
                    } else {
                        "No related videos."
                    },
                    color = YtIosColors.textMuted,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        } else {
            items(state.related, key = { video -> "related-${video.videoId}" }) { video ->
                val channelId = video.channelId?.takeIf { it.isNotBlank() }
                IosVideoRow(
                    video = video,
                    onClick = { onOpenVideo(video) },
                    onChannelClick = if (channelId != null) {
                        { onOpenChannel(channelId, video.channelName, null) }
                    } else {
                        null
                    },
                )
            }
        }
        item(key = "related-footer") {
            IosListFooter(
                loading = state.relatedLoadingMore,
                error = state.relatedError,
                hasMore = state.relatedContinuation != null,
                onRetry = { scope.launch { state.loadMoreRelated() } },
                endMessage = if (state.related.isNotEmpty() && state.relatedContinuation == null) {
                    "You're all caught up"
                } else {
                    null
                },
            )
        }
    }
}

@Composable
private fun IosWatchHeader(
    info: YtWatchInfo,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Text(
            text = info.title.ifBlank { "Untitled video" },
            color = YtIosColors.text,
            fontSize = 18.sp,
            lineHeight = 24.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
        )
        val meta = ytMetaLine(info.viewCountText, info.dateText)
        if (meta.isNotBlank() || info.isLive || info.isUpcoming) {
            Spacer(Modifier.height(6.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (info.isLive) {
                    IosLiveBadge()
                } else if (info.isUpcoming) {
                    IosTag(text = "UPCOMING")
                }
                if (meta.isNotBlank()) {
                    Text(
                        text = meta,
                        color = YtIosColors.textSecondary,
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (!info.likeText.isNullOrBlank()) {
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(YtIosColors.surface)
                    .border(1.dp, YtIosColors.border, RoundedCornerShape(50))
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.ThumbUp,
                    contentDescription = null,
                    tint = YtIosColors.text,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = info.likeText.orEmpty(),
                    color = YtIosColors.text,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun IosWatchChannelRow(
    info: YtWatchInfo,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    if (info.channelName.isBlank() && info.channelAvatarUrl.isNullOrBlank()) return
    val rowModifier = if (onClick != null) {
        modifier.fillMaxWidth().clickable(onClick = onClick)
    } else {
        modifier.fillMaxWidth()
    }
    Row(
        rowModifier.padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(YtIosColors.surfaceRaised),
            contentAlignment = Alignment.Center,
        ) {
            if (!info.channelAvatarUrl.isNullOrBlank()) {
                AsyncImage(
                    model = info.channelAvatarUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Text(
                    text = info.channelName.take(1).uppercase().ifBlank { "?" },
                    color = YtIosColors.text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = info.channelName.ifBlank { "Unknown channel" },
                color = YtIosColors.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!info.subscriberText.isNullOrBlank()) {
                Text(
                    text = info.subscriberText.orEmpty(),
                    color = YtIosColors.textSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (onClick != null) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = "Open channel",
                tint = YtIosColors.textMuted,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun IosWatchDescription(
    description: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var hasOverflow by remember(description) { mutableStateOf(false) }
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(YtIosColors.surface)
            .padding(12.dp),
    ) {
        Text(
            text = description,
            color = YtIosColors.textSecondary,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            maxLines = if (expanded) Int.MAX_VALUE else 3,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { result ->
                if (!expanded) hasOverflow = result.hasVisualOverflow
            },
        )
        if (hasOverflow || expanded) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = if (expanded) "Show less" else "Show more",
                color = YtIosColors.text,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onToggle)
                    .padding(horizontal = 2.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun IosCommentsHeader(
    info: YtWatchInfo,
    state: IosWatchState,
    scope: CoroutineScope,
) {
    val count = state.commentsCountText ?: info.commentsCountText
    Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Comments",
                color = YtIosColors.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
            if (!count.isNullOrBlank()) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = count,
                    color = YtIosColors.textSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.weight(1f))
            if (state.showComments) {
                Text(
                    text = "Hide",
                    color = YtIosColors.textSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable { state.showComments = false }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }
        if (!state.showComments) {
            if (info.commentsContinuation.isNullOrBlank()) {
                Text(
                    text = "Comments are unavailable for this video.",
                    color = YtIosColors.textMuted,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            } else {
                Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    IosPillButton(
                        text = "Show comments",
                        onClick = { scope.launch { state.openComments() } },
                    )
                }
            }
        }
    }
}

@Composable
private fun IosCommentsFooter(
    state: IosWatchState,
    scope: CoroutineScope,
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        when {
            state.commentsLoadingMore -> IosInlineLoading(text = "Loading more comments…")
            state.commentsError != null -> {
                Text(
                    text = state.commentsError.orEmpty(),
                    color = YtIosColors.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(8.dp))
                IosPillButton(
                    text = "Retry",
                    onClick = { scope.launch { state.loadMoreComments() } },
                    icon = Icons.Default.Refresh,
                )
            }
            state.commentsContinuation != null -> IosPillButton(
                text = "Load more comments",
                onClick = { scope.launch { state.loadMoreComments() } },
            )
        }
    }
}

@Composable
private fun IosCommentRow(
    comment: YtComment,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier.size(32.dp).clip(CircleShape).background(YtIosColors.surfaceRaised),
            contentAlignment = Alignment.Center,
        ) {
            if (!comment.authorAvatarUrl.isNullOrBlank()) {
                AsyncImage(
                    model = comment.authorAvatarUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Text(
                    text = comment.author.take(1).uppercase().ifBlank { "?" },
                    color = YtIosColors.textSecondary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Column(Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (comment.isPinned) {
                    IosTag(
                        text = "Pinned",
                        background = YtIosColors.accent.copy(alpha = 0.18f),
                        foreground = YtIosColors.accent,
                    )
                }
                Text(
                    text = comment.author,
                    color = YtIosColors.text,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (comment.isHearted) {
                    Icon(
                        imageVector = Icons.Default.Favorite,
                        contentDescription = "Liked by the creator",
                        tint = YtIosColors.accent,
                        modifier = Modifier.size(12.dp),
                    )
                }
                if (!comment.publishedText.isNullOrBlank()) {
                    Text(
                        text = comment.publishedText.orEmpty(),
                        color = YtIosColors.textMuted,
                        fontSize = 11.sp,
                        maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = comment.text,
                color = YtIosColors.text,
                fontSize = 13.sp,
                lineHeight = 18.sp,
            )
            val likeText = comment.likeCountText
            val replyText = comment.replyCountText
            if (!likeText.isNullOrBlank() || !replyText.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (!likeText.isNullOrBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.ThumbUp,
                                contentDescription = null,
                                tint = YtIosColors.textMuted,
                                modifier = Modifier.size(12.dp),
                            )
                            Text(
                                text = likeText,
                                color = YtIosColors.textMuted,
                                fontSize = 11.sp,
                            )
                        }
                    }
                    if (!replyText.isNullOrBlank()) {
                        Text(
                            text = ytReplyLabel(replyText),
                            color = YtIosColors.textSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}

private fun ytReplyLabel(text: String): String {
    val trimmed = text.trim()
    return if (trimmed.isNotEmpty() && trimmed.all { it.isDigit() }) {
        if (trimmed == "1") "1 reply" else "$trimmed replies"
    } else {
        trimmed
    }
}
