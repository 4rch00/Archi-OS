package com.nuvio.app.youtube.iosapp

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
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
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.LocalNuvioBottomNavigationOverlayPadding
import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.core.ui.NativeTabBridge
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.core.youtube.YtAudioTrack
import com.nuvio.app.core.youtube.YtPlaybackUrls
import com.nuvio.app.core.youtube.YtPlayerClient
import com.nuvio.app.features.cast.CastHost
import com.nuvio.app.features.cast.CastLoad
import com.nuvio.app.features.cast.CastUi
import com.nuvio.app.features.player.LockPlayerToLandscape
import com.nuvio.app.features.player.skip.SkipInterval
import com.nuvio.app.features.youtube.WatchFullscreenState
import com.nuvio.app.features.youtube.YouTubePlayRequest
import com.nuvio.app.youtube.OneTubeCastManifest
import com.nuvio.app.youtube.OneTubeStoryboards
import com.nuvio.app.youtube.YouTubeProgress
import com.nuvio.app.youtube.YouTubeSettings
import com.nuvio.app.youtube.YouTubeSponsorBlock
import com.nuvio.app.youtube.YtStoryboard
import com.nuvio.app.youtube.innertube.YtCaptionTrack
import com.nuvio.app.youtube.innertube.YtComment
import com.nuvio.app.youtube.innertube.YtLiveChatMessage
import com.nuvio.app.youtube.innertube.YtVideoItem
import com.nuvio.app.youtube.innertube.YtWatchInfo
import com.nuvio.app.youtube.innertube.YouTubei
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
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
    /** Hands the resolved stream to the app's full-screen player (landscape / fullscreen button). */
    onPlay: (YouTubePlayRequest) -> Unit = {},
    initialChannelName: String = "",
    initialChannelId: String? = null,
    initialDurationText: String? = null,
) {
    val scope = rememberCoroutineScope()
    val state = remember(videoId) { IosWatchState(videoId) }
    val listState = rememberLazyListState()
    val bottomPadding = LocalNuvioBottomNavigationOverlayPadding.current

    // DeArrow: swap the top-bar title and player poster once the watch info is known to be a
    // regular video (live/upcoming videos have no community branding) and the lookup answers.
    val watchInfo = state.info
    val watchTitle = watchInfo?.title?.takeIf { it.isNotBlank() } ?: initialTitle
    val watchDisplay = rememberDeArrowDisplay(
        videoId = videoId,
        title = watchTitle,
        thumbnailUrl = initialPoster,
        enabled = watchInfo != null && !watchInfo.isLive && !watchInfo.isUpcoming,
    )

    // Audio track selection: keyed by video so it resets to the default track when the video
    // changes. The player captures its live position before switching the audio stream.
    var selectedAudioTrackId by remember(videoId) { mutableStateOf<String?>(null) }
    var showAudioTracksSheet by remember(videoId) { mutableStateOf(false) }
    val audioTrackController = remember(videoId) { IosAudioTrackController() }

    // The inline player below is portrait-only (continuous browsing). Tapping fullscreen or
    // rotating to landscape switches this same player into an in-place full-screen layout, so
    // playback continues in the same MPV session without reloading.
    var fullscreen by remember(videoId) { mutableStateOf(false) }
    // True only when full screen was opened by the fullscreen button; rotation-opened full
    // screen follows the device back to portrait.
    var manualFullscreen by remember(videoId) { mutableStateOf(false) }
    // After exiting full screen while still holding the device landscape, wait for a real
    // portrait reading before auto-entering full screen again.
    var landscapeArmed by remember(videoId) { mutableStateOf(true) }

    val exitFullscreen: () -> Unit = {
        fullscreen = false
        manualFullscreen = false
        landscapeArmed = false
    }
    val enterFullscreen: (Boolean) -> Unit = { manual ->
        if (!fullscreen) {
            fullscreen = true
            manualFullscreen = manual
        }
    }
    val toggleFullscreen: () -> Unit = {
        if (fullscreen) exitFullscreen() else enterFullscreen(true)
    }
    SideEffect {
        WatchFullscreenState.active.value = fullscreen
        NativeTabBridge.publishPageFullscreen(fullscreen)
    }
    DisposableEffect(Unit) {
        onDispose {
            WatchFullscreenState.active.value = false
            NativeTabBridge.publishPageFullscreen(false)
        }
    }
    if (fullscreen && manualFullscreen) {
        LockPlayerToLandscape()
    }

    PlatformBackHandler(enabled = true) {
        when {
            showAudioTracksSheet -> showAudioTracksSheet = false
            state.showCaptionsSheet -> state.showCaptionsSheet = false
            state.showLiveChat -> state.showLiveChat = false
            fullscreen -> exitFullscreen()
            else -> onBack()
        }
    }

    // Leaving the watch screen (Back, another video or a channel) ends the cast started here, so
    // the TV doesn't keep playing after the phone has moved on. Unconditional: it also covers a
    // Chromecast session that is still connecting (no CastUi yet) and releases any relay session.
    DisposableEffect(videoId) {
        onDispose { CastHost.stop?.invoke() }
    }

    // Sheets belong to the phone's own player: close them when a cast target connects.
    LaunchedEffect(videoId) {
        CastHost.ui.collect { ui ->
            if (ui == null) return@collect
            showAudioTracksSheet = false
            state.showCaptionsSheet = false
            state.showLiveChat = false
        }
    }

    var playback by remember(videoId) {
        mutableStateOf<IosPlaybackResolution>(IosPlaybackResolution.Loading)
    }
    var playbackAttempt by remember(videoId) { mutableStateOf(0) }
    // Client that should be tried first on the next resolve (rotated after a refused/expired URL).
    var preferredClient by remember(videoId) { mutableStateOf<String?>(null) }
    // Automatic re-resolves after an MPV playback error (e.g. an expired or refused URL): at most 2.
    var autoRetryCount by remember(videoId) { mutableStateOf(0) }
    var resumePositionMs by remember(videoId) {
        mutableStateOf(YouTubeProgress.localState(videoId)?.first ?: 0L)
    }

    LaunchedEffect(videoId) {
        state.load()
    }

    // Caption tracks come from the player response, separately from the watch metadata.
    LaunchedEffect(videoId) {
        state.loadCaptions()
    }

    // Seek-preview storyboard: watch metadata usually carries no sprite spec, so it is fetched
    // from the player response in the background. Live/upcoming streams have no preview.
    var storyboard by remember(videoId) { mutableStateOf<YtStoryboard?>(null) }
    LaunchedEffect(videoId, state.info, state.loading) {
        val info = state.info
        if (info != null && (info.isLive || info.isUpcoming)) {
            storyboard = null
            return@LaunchedEffect
        }
        // Wait for watch metadata (which knows if the stream is live/upcoming) before fetching.
        if (info == null && state.loading) return@LaunchedEffect
        storyboard = OneTubeStoryboards.load(videoId, info?.storyboardSpec)
    }

    // Poll live chat while its panel is open, following the continuation token the API returns.
    val hasLiveChatToken = !state.liveChatContinuation.isNullOrBlank()
    LaunchedEffect(videoId, state.showLiveChat, hasLiveChatToken) {
        if (!state.showLiveChat || !hasLiveChatToken) return@LaunchedEffect
        while (isActive) {
            state.pollLiveChatOnce()
            if (state.liveChatContinuation.isNullOrBlank()) break
            delay(state.liveChatPollDelayMs())
        }
    }

    LaunchedEffect(videoId, playbackAttempt) {
        playback = IosPlaybackResolution.Loading
        showAudioTracksSheet = false
        val preferredHeight = YouTubeSettings.preferredHeight()
        val maxHeight = if (preferredHeight > 0) preferredHeight else 1080
        val resolveStartedAtMs = Clock.System.now().toEpochMilliseconds()
        val resolved: IosPlaybackResolution = YtPlayerClient.playbackUrls(
            videoId,
            maxHeight = maxHeight,
            preferredClient = preferredClient,
        ).fold(
            onSuccess = { urls ->
                val selectedId = selectedAudioTrackId
                if (selectedId != null && urls.audioTracks.none { it.id == selectedId }) {
                    selectedAudioTrackId = null
                }
                InAppLogger.info(
                    "YouTube/Resolve",
                    "watch video=$videoId readyMs=${Clock.System.now().toEpochMilliseconds() - resolveStartedAtMs} " +
                        "client=${urls.clientName.orEmpty()} hls=${!urls.hlsUrl.isNullOrBlank()} " +
                        "audioTracks=${urls.audioTracks.size}",
                )
                IosPlaybackResolution.Ready(urls)
            },
            onFailure = { error ->
                InAppLogger.warn(
                    "YouTube/Resolve",
                    "watch video=$videoId failedMs=${Clock.System.now().toEpochMilliseconds() - resolveStartedAtMs} " +
                        "error=${error.message?.take(160).orEmpty()}",
                )
                IosPlaybackResolution.Failed(
                    error.message?.takeIf { it.isNotBlank() }
                        ?: "Couldn't find a playable stream for this video.",
                )
            },
        )
        playback = resolved
    }

    // Retries after a failed player keep the last position and move to the next InnerTube client so
    // the next resolve asks another client for fresh URLs (a refused URL from the same client is
    // tried on the other client, like the TV app's OneTubeStreamRefresh).
    val retryPlayback: (Long) -> Unit = { positionMs ->
        if (positionMs > 0L) resumePositionMs = positionMs
        val lastClient = (playback as? IosPlaybackResolution.Ready)?.urls?.clientName
        YtPlayerClient.markClientRefused(lastClient)
        preferredClient = YtPlayerClient.nextClientAfter(lastClient)
        playbackAttempt += 1
    }
    val autoRetryPlayback: (Long) -> Unit = { positionMs ->
        if (autoRetryCount < 2) {
            autoRetryCount += 1
            retryPlayback(positionMs)
        }
    }

    LaunchedEffect(videoId, state.info?.title) {
        val title = state.info?.title?.takeIf { it.isNotBlank() } ?: initialTitle
        YouTubeProgress.remember(videoId, title, initialPoster)
    }

    // Save the video to local watch history as soon as it opens, then update the same entry
    // with the watch page's richer metadata once it arrives.
    LaunchedEffect(videoId, state.info) {
        val info = state.info
        val recordId = info?.videoId?.takeIf { it.isNotBlank() } ?: videoId
        if (recordId.isBlank()) return@LaunchedEffect
        IosYouTubeHistory.record(
            IosYouTubeHistoryEntry(
                videoId = recordId,
                title = info?.title?.takeIf { it.isNotBlank() } ?: initialTitle,
                channelName = info?.channelName?.takeIf { it.isNotBlank() } ?: initialChannelName,
                channelId = info?.channelId?.takeIf { it.isNotBlank() } ?: initialChannelId,
                thumbnailUrl = initialPoster?.takeIf { it.isNotBlank() } ?: youtubeThumbnailUrl(recordId),
                durationText = initialDurationText,
                watchedAtMs = Clock.System.now().toEpochMilliseconds(),
            ),
        )
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(YtIosColors.background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        val landscape = maxWidth > maxHeight
        // Landscape enters full screen (once ready); portrait always stays inline. After an
        // explicit exit while still landscape, wait for portrait before auto-entering again.
        LaunchedEffect(videoId, landscape, playback, fullscreen) {
            if (!landscape) {
                landscapeArmed = true
                // Only rotation-entered full screen follows the device back to portrait. Manual
                // full screen keeps its layout while the orientation lock rotates the device.
                if (fullscreen && !manualFullscreen) {
                    fullscreen = false
                }
                return@LaunchedEffect
            }
            if (!fullscreen && landscapeArmed && playback is IosPlaybackResolution.Ready) {
                fullscreen = true
                manualFullscreen = false
            }
        }

        // Inline the player is capped so portrait phones still have room for the details below it.
        val playerWidth = minOf(maxWidth - 24.dp, 720.dp, maxHeight * 0.42f * (16f / 9f))
            .coerceAtLeast(0.dp)
        Column(Modifier.fillMaxSize()) {
            if (!fullscreen) {
                IosWatchTopBar(
                    title = watchDisplay.title,
                    onBack = onBack,
                )
            }
            Box(
                modifier = if (fullscreen) {
                    Modifier.fillMaxWidth().weight(1f)
                } else {
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp)
                },
                contentAlignment = Alignment.Center,
            ) {
                val selectedCaption = state.selectedCaptionTrack()
                val castTitle = watchDisplay.title.ifBlank { watchTitle }
                val castSubtitle = state.info?.channelName?.takeIf { it.isNotBlank() }
                    ?: initialChannelName.takeIf { it.isNotBlank() }
                val castPoster = watchDisplay.thumbnailUrl ?: initialPoster
                IosWatchPlayer(
                    videoId = videoId,
                    posterUrl = watchDisplay.thumbnailUrl,
                    isLive = state.info?.isLive == true,
                    isUpcoming = state.info?.isUpcoming == true,
                    resolution = playback,
                    startPositionMs = resumePositionMs,
                    selectedAudioTrackId = selectedAudioTrackId,
                    audioTrackController = audioTrackController,
                    storyboard = if (state.info?.isLive == true || state.info?.isUpcoming == true) null else storyboard,
                    relatedNext = state.related.firstOrNull(),
                    subtitleTrack = state.subtitleTrack,
                    captionsActive = state.selectedCaptionKey != null && state.subtitleError == null,
                    captionsLoading = state.subtitleLoading,
                    captionsLabel = selectedCaption?.let { captionButtonLabel(it) } ?: "CC",
                    fullscreen = fullscreen,
                    onToggleFullscreen = toggleFullscreen,
                    onOpenCaptions = { state.showCaptionsSheet = true },
                    onOpenLiveChat = { state.showLiveChat = true },
                    onOpenAudioTracks = { showAudioTracksSheet = true },
                    onSelectAudioTrack = { trackId -> selectedAudioTrackId = trackId },
                    onRetryResolve = { playbackAttempt += 1 },
                    onPlaybackFailed = autoRetryPlayback,
                    onRetryPlayback = retryPlayback,
                    onOpenVideo = onOpenVideo,
                    castTitle = castTitle,
                    castSubtitle = castSubtitle,
                    castPoster = castPoster,
                    modifier = if (fullscreen) Modifier.fillMaxSize() else Modifier.width(playerWidth),
                )
            }
            if (!fullscreen) {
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
        if (state.showCaptionsSheet) {
            IosCaptionsSheet(
                state = state,
                scope = scope,
                onDismiss = { state.showCaptionsSheet = false },
            )
        }
        if (state.showLiveChat) {
            IosLiveChatSheet(
                state = state,
                scope = scope,
                onDismiss = { state.showLiveChat = false },
            )
        }
        val readyUrls = (playback as? IosPlaybackResolution.Ready)?.urls
        if (showAudioTracksSheet && readyUrls != null && readyUrls.audioTracks.isNotEmpty()) {
            IosAudioTrackSheet(
                urls = readyUrls,
                selectedTrackId = selectedAudioTrackId,
                onSelect = { track ->
                    audioTrackController.selectTrack?.invoke(track.id)
                    showAudioTracksSheet = false
                },
                onDismiss = { showAudioTracksSheet = false },
            )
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

    // Captions: available tracks from the player response, the chosen track and its WebVTT data.
    var captionTracks by mutableStateOf<List<YtCaptionTrack>>(emptyList())
    var captionsLoading by mutableStateOf(false)
    var captionsError by mutableStateOf<String?>(null)
    var showCaptionsSheet by mutableStateOf(false)
    var selectedCaptionKey by mutableStateOf<String?>(null)
    var subtitleTrack by mutableStateOf<OneTubeSubtitleTrack?>(null)
    var subtitleLoading by mutableStateOf(false)
    var subtitleError by mutableStateOf<String?>(null)

    // Live chat: continuation token, messages seen so far and polling state.
    var showLiveChat by mutableStateOf(false)
    var liveChatContinuation by mutableStateOf<String?>(null)
    var liveChatMessages by mutableStateOf<List<YtLiveChatMessage>>(emptyList())
    var liveChatLoading by mutableStateOf(false)
    var liveChatError by mutableStateOf<String?>(null)
    var liveChatEnded by mutableStateOf(false)
    private var liveChatTimeoutMs: Long? = null

    private var loadInFlight = false
    private var relatedInFlight = false
    private var commentsInFlight = false
    private var captionsInFlight = false
    private var liveChatInFlight = false
    private var captionRequestId = 0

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
                    liveChatContinuation = watch.liveChatContinuation?.takeIf { it.isNotBlank() }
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

    // ---- Captions ----

    suspend fun loadCaptions() {
        if (captionsInFlight) return
        captionsInFlight = true
        captionsLoading = true
        captionsError = null
        try {
            YouTubei.captions(videoId).fold(
                onSuccess = { tracks ->
                    captionTracks = tracks
                    captionsError = null
                },
                onFailure = { throwable ->
                    captionsError = throwable.message?.takeIf { it.isNotBlank() } ?: "Couldn't load captions"
                },
            )
        } finally {
            captionsLoading = false
            captionsInFlight = false
        }
    }

    fun selectedCaptionTrack(): YtCaptionTrack? {
        val key = selectedCaptionKey ?: return null
        return captionTracks.firstOrNull { captionKey(it) == key }
    }

    /** Selects [track] (or turns captions off when null), fetching and converting its WebVTT text. */
    suspend fun chooseCaption(track: YtCaptionTrack?) {
        captionRequestId += 1
        val requestId = captionRequestId
        subtitleError = null
        if (track == null) {
            selectedCaptionKey = null
            subtitleTrack = null
            subtitleLoading = false
            return
        }
        selectedCaptionKey = captionKey(track)
        subtitleLoading = true
        val result = OneTubeCaptions.loadVtt(track)
        // A newer selection (or Off) was made while this track was loading; drop this result.
        if (requestId != captionRequestId) return
        result.fold(
            onSuccess = { vtt ->
                subtitleTrack = OneTubeSubtitleTrack(
                    url = track.baseUrl,
                    language = track.languageCode,
                    name = captionDisplayName(track),
                    content = vtt,
                )
                subtitleError = null
            },
            onFailure = { throwable ->
                subtitleTrack = null
                subtitleError = throwable.message?.takeIf { it.isNotBlank() } ?: "Couldn't load captions"
            },
        )
        subtitleLoading = false
    }

    // ---- Live chat ----

    fun liveChatPollDelayMs(): Long {
        val suggested = liveChatTimeoutMs ?: return LIVE_CHAT_DEFAULT_POLL_MS
        return suggested.coerceIn(LIVE_CHAT_MIN_POLL_MS, LIVE_CHAT_MAX_POLL_MS)
    }

    suspend fun pollLiveChatOnce() {
        val token = liveChatContinuation?.takeIf { it.isNotBlank() } ?: return
        if (liveChatInFlight) return
        liveChatInFlight = true
        if (liveChatMessages.isEmpty()) liveChatLoading = true
        try {
            YouTubei.liveChat(token).fold(
                onSuccess = { page ->
                    liveChatError = null
                    if (page.messages.isNotEmpty()) {
                        val known = HashSet<String>()
                        for (message in liveChatMessages) {
                            message.id?.takeIf { it.isNotBlank() }?.let { known.add(it) }
                        }
                        val fresh = page.messages.filter { message ->
                            val id = message.id?.takeIf { it.isNotBlank() }
                            id == null || known.add(id)
                        }
                        if (fresh.isNotEmpty()) {
                            liveChatMessages = (liveChatMessages + fresh).takeLast(LIVE_CHAT_MAX_MESSAGES)
                        }
                    }
                    page.timeoutMs?.takeIf { it > 0L }?.let { liveChatTimeoutMs = it }
                    val next = page.continuation?.takeIf { it.isNotBlank() }
                    if (next == null) {
                        liveChatEnded = true
                        liveChatContinuation = null
                    } else {
                        liveChatEnded = false
                        liveChatContinuation = next
                    }
                },
                onFailure = { throwable ->
                    // Keep the current token so the poll loop retries on the next tick.
                    liveChatError = throwable.message?.takeIf { it.isNotBlank() } ?: "Couldn't load live chat"
                },
            )
        } finally {
            liveChatLoading = false
            liveChatInFlight = false
        }
    }
}

private const val LIVE_CHAT_DEFAULT_POLL_MS = 4_000L
private const val LIVE_CHAT_MIN_POLL_MS = 2_000L
private const val LIVE_CHAT_MAX_POLL_MS = 8_000L
private const val LIVE_CHAT_MAX_MESSAGES = 200

private fun commentKey(comment: YtComment): String =
    comment.commentId?.takeIf { it.isNotBlank() } ?: "${comment.author}|${comment.text.take(60)}"

private fun captionKey(track: YtCaptionTrack): String =
    "${track.languageCode}|${track.kind.orEmpty()}|${track.baseUrl.hashCode()}"

private fun captionDisplayName(track: YtCaptionTrack): String =
    track.name.ifBlank { track.languageCode.ifBlank { "Captions" } }

/** Compact label for the player's CC chip: the track's primary language subtag ("EN", "FR", ...). */
private fun captionButtonLabel(track: YtCaptionTrack): String {
    val code = track.languageCode.trim()
    if (code.isEmpty()) return "CC"
    return code.substringBefore('-').substringBefore('_').uppercase().take(3)
}

private fun captionSubtitle(track: YtCaptionTrack): String? {
    val parts = ArrayList<String>(2)
    if (track.languageCode.isNotBlank()) parts.add(track.languageCode)
    if (track.isAutoGenerated) parts.add("Auto-generated")
    return parts.joinToString(" · ").takeIf { it.isNotBlank() }
}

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
    selectedAudioTrackId: String?,
    audioTrackController: IosAudioTrackController,
    storyboard: YtStoryboard?,
    relatedNext: YtVideoItem?,
    subtitleTrack: OneTubeSubtitleTrack?,
    captionsActive: Boolean,
    captionsLoading: Boolean,
    captionsLabel: String,
    fullscreen: Boolean = false,
    onToggleFullscreen: () -> Unit = {},
    onOpenCaptions: () -> Unit,
    onOpenLiveChat: () -> Unit,
    onOpenAudioTracks: () -> Unit,
    onSelectAudioTrack: (String) -> Unit,
    onRetryResolve: () -> Unit,
    onPlaybackFailed: (Long) -> Unit,
    onRetryPlayback: (Long) -> Unit,
    onOpenVideo: (YtVideoItem) -> Unit,
    castTitle: String = "",
    castSubtitle: String? = null,
    castPoster: String? = null,
    modifier: Modifier = Modifier,
) {
    // Casting state is collected here (not in the watch screen) so the once-a-second cast ticks
    // only recompose the player box, never the watch details below it.
    val castAvailable = CastHost.chooser != null
    val castUi by CastHost.ui.collectAsState()
    val onOpenCast: () -> Unit = { CastHost.chooser?.invoke() }
    val shape = if (fullscreen) RoundedCornerShape(0.dp) else RoundedCornerShape(14.dp)
    Box(
        modifier
            .then(if (fullscreen) Modifier else Modifier.aspectRatio(16f / 9f))
            .clip(shape)
            .background(Color.Black)
            .then(if (fullscreen) Modifier else Modifier.border(1.dp, YtIosColors.border, shape)),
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
                    selectedAudioTrackId = selectedAudioTrackId,
                    audioTrackController = audioTrackController,
                    storyboard = storyboard,
                    relatedNext = relatedNext,
                    isLive = isLive,
                    subtitleTrack = subtitleTrack,
                    captionsActive = captionsActive,
                    captionsLoading = captionsLoading,
                    captionsLabel = captionsLabel,
                    fullscreen = fullscreen,
                    onToggleFullscreen = onToggleFullscreen,
                    onOpenCaptions = onOpenCaptions,
                    onOpenLiveChat = onOpenLiveChat,
                    onOpenAudioTracks = onOpenAudioTracks,
                    onSelectAudioTrack = onSelectAudioTrack,
                    onPlaybackFailed = onPlaybackFailed,
                    onRetryPlayback = onRetryPlayback,
                    onOpenVideo = onOpenVideo,
                    castAvailable = castAvailable,
                    castUi = castUi,
                    castTitle = castTitle,
                    castSubtitle = castSubtitle,
                    castPoster = castPoster,
                    onOpenCast = onOpenCast,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        if (fullscreen && resolution !is IosPlaybackResolution.Ready) {
            IosPlayerIconChip(
                icon = Icons.Default.FullscreenExit,
                contentDescription = "Exit full screen",
                onClick = onToggleFullscreen,
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
            )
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
        // While a Cast target is connected the player frame shows the cast panel. When the local
        // stream isn't ready there is no ready player to draw it, so draw it here instead.
        val castState = castUi
        if (castState != null && resolution !is IosPlaybackResolution.Ready) {
            IosCastingPanel(
                ui = castState,
                title = castTitle,
                live = isLive,
                errorMessage = (resolution as? IosPlaybackResolution.Failed)?.message,
                modifier = Modifier.fillMaxSize(),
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

/** Lets the full-screen audio-track sheet ask the ready player to switch tracks (capturing position). */
@Stable
private class IosAudioTrackController {
    var selectTrack: ((String) -> Unit)? = null
}

@Composable
private fun IosReadyPlayer(
    videoId: String,
    urls: YtPlaybackUrls,
    startPositionMs: Long,
    selectedAudioTrackId: String?,
    audioTrackController: IosAudioTrackController,
    storyboard: YtStoryboard?,
    relatedNext: YtVideoItem?,
    isLive: Boolean,
    subtitleTrack: OneTubeSubtitleTrack?,
    captionsActive: Boolean,
    captionsLoading: Boolean,
    captionsLabel: String,
    fullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    onOpenCaptions: () -> Unit,
    onOpenLiveChat: () -> Unit,
    onOpenAudioTracks: () -> Unit,
    onSelectAudioTrack: (String) -> Unit,
    onPlaybackFailed: (Long) -> Unit,
    onRetryPlayback: (Long) -> Unit,
    onOpenVideo: (YtVideoItem) -> Unit,
    castAvailable: Boolean,
    castUi: CastUi?,
    castTitle: String,
    castSubtitle: String?,
    castPoster: String?,
    onOpenCast: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val controller = remember(videoId) { OneTubePlayerController() }
    var playerState by remember(videoId) { mutableStateOf(OneTubePlayerState(isLoading = true)) }
    var playWhenReady by remember(videoId) { mutableStateOf(true) }
    // Target time while the user is scrubbing the seek bar; drives the storyboard preview bubble.
    var scrubPositionMs by remember(videoId) { mutableStateOf<Long?>(null) }
    // Resume position handed to the surface; updated to the live position before an audio switch
    // so reloading with another audio URL continues where playback was.
    var audioResumePositionMs by remember(videoId) { mutableStateOf(startPositionMs) }
    val throttle = remember(videoId) { IosProgressThrottle() }
    val latestRelatedNext = rememberUpdatedState(relatedNext)
    val latestOnOpenVideo = rememberUpdatedState(onOpenVideo)
    val subtitles = remember(subtitleTrack) { listOfNotNull(subtitleTrack) }

    val audioTracks = urls.audioTracks
    val selectedAudioTrack = selectedAudioTrackId?.let { id -> audioTracks.firstOrNull { it.id == id } }
    val activeAudioTrack = selectedAudioTrack
        ?: audioTracks.firstOrNull { it.isDefault }
        ?: audioTracks.firstOrNull()
    // The default track's chosen stream is already urls.audioUrl; only a switch picks another URL.
    val activeAudioUrl = selectedAudioTrack?.playableUrl ?: urls.audioUrl
    val hasAudioSelector = hasAudioTrackSelector(audioTracks)
    // HLS master playlists carry several audio groups; tell MPV which one to open first so the
    // default/selected language is used from the very first frame instead of the manifest order.
    val preferredAudioLanguages = remember(activeAudioTrack?.id, activeAudioTrack?.language, activeAudioTrack?.name) {
        audioLanguagePreferences(activeAudioTrack)
    }

    val latestPlayerState = rememberUpdatedState(playerState)
    val latestAudioTracks = rememberUpdatedState(audioTracks)
    val latestSelectedAudioTrackId = rememberUpdatedState(selectedAudioTrackId)
    val latestOnSelectAudioTrack = rememberUpdatedState(onSelectAudioTrack)
    SideEffect {
        audioTrackController.selectTrack = { trackId ->
            val target = latestAudioTracks.value.firstOrNull { it.id == trackId }
            val targetUrl = target?.playableUrl
            // Compare with the explicit selection, not the inferred default track: tapping the
            // default row while on HLS switches to its explicit adaptive audio stream.
            if (target != null && !targetUrl.isNullOrBlank() && target.id != latestSelectedAudioTrackId.value) {
                val current = latestPlayerState.value
                val resumeMs = if (current.isEnded) 0L else current.positionMs.coerceAtLeast(0L)
                audioResumePositionMs = resumeMs
                // Clear stale flags right away; the surface reports the new source's state as it loads.
                playerState = current.copy(
                    isLoading = true,
                    isEnded = false,
                    error = null,
                    positionMs = resumeMs,
                )
                latestOnSelectAudioTrack.value(target.id)
            }
        }
    }
    DisposableEffect(audioTrackController) {
        onDispose { audioTrackController.selectTrack = null }
    }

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

    // ---- Casting ----
    // While a Cast device is connected the phone's own player is paused (it stays loaded behind the
    // cast panel so stopping the cast picks up immediately); stopping hands playback back at the
    // position the device had got to.
    val casting = castUi != null
    val latestCasting = rememberUpdatedState(casting)
    var wasCasting by remember(videoId) { mutableStateOf(false) }
    var castError by remember(videoId) { mutableStateOf<String?>(null) }
    // Bumped by "Try again" in the cast panel to re-send after a sharing/loading problem.
    var castAttempt by remember(videoId) { mutableStateOf(0) }
    // True once this player's load was accepted by the Cast host for the current cast session, so
    // cast progress is only saved to this video's watch history while the TV is actually playing it.
    var castLoaded by remember(videoId) { mutableStateOf(false) }

    LaunchedEffect(casting) {
        if (casting) {
            if (!wasCasting) {
                castError = null
                castLoaded = false
                playWhenReady = false
            }
        } else if (wasCasting) {
            castError = null
            castLoaded = false
            val back = CastHost.lastPositionMs.coerceAtLeast(0L)
            val duration = playerState.durationMs
            val target = when {
                back > 0L && duration > 0L -> back.coerceIn(0L, duration)
                back > 0L -> back
                playerState.isEnded -> 0L
                else -> null
            }
            if (target != null) {
                controller.seek(target)
                audioResumePositionMs = target
                playerState = playerState.copy(positionMs = target, isEnded = false)
            }
            playWhenReady = true
        }
        wasCasting = casting
    }

    // Keeps Continue Watching in step with the TV while casting (leaving stops the cast before the
    // local player gets to save a new position). Only once this player's load went through.
    LaunchedEffect(castUi, castLoaded) {
        val ui = castUi ?: return@LaunchedEffect
        if (!castLoaded || ui.positionMs <= 0L || ui.durationMs <= 0L) return@LaunchedEffect
        YouTubeProgress.record(
            contentId = YouTubeProgress.ID_PREFIX + videoId,
            positionMs = ui.positionMs,
            durationMs = ui.durationMs,
        )
    }

    // Sends the video to the connected Cast device: once when a target connects, and again if the
    // target or the chosen audio track changes while casting (each load replaces the relay session).
    // Live/HLS streams go to the device directly; finished videos with adaptive formats go as a
    // cast-friendly DASH manifest shared over the local Wi-Fi relay (or the normal Cast relay when
    // the stream needs provider headers). Runs once per key change, never per recomposition.
    LaunchedEffect(videoId, casting, castUi?.deviceName, selectedAudioTrackId, isLive, urls, castAttempt) {
        if (!casting) return@LaunchedEffect
        castError = null
        castLoaded = false
        val current = latestPlayerState.value
        val localPosition = if (current.isEnded) 0L else current.positionMs.coerceAtLeast(0L)
        val castPosition = CastHost.ui.value?.positionMs?.takeIf { it > 0L }
        val startAt = castPosition ?: localPosition
        val preferredHeight = YouTubeSettings.preferredHeight()
        val maxHeight = if (preferredHeight > 0) preferredHeight else OneTubeCastManifest.MAX_CAST_HEIGHT
        val plan = buildIosCastPlan(
            urls = urls,
            audioTrackId = selectedAudioTrackId,
            maxHeight = maxHeight,
            isLiveHint = isLive,
        )
        val title = castTitle.ifBlank { "YouTube" }
        val subtitle = castSubtitle?.takeIf { it.isNotBlank() }
        val poster = castPoster?.takeIf { it.isNotBlank() }
        when (plan) {
            is IosCastPlan.Manifest -> {
                val relayUrl = try {
                    CastHost.shareLocalManifest?.invoke(videoId, plan.mpd, urls.headers["User-Agent"])
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    null
                }
                if (relayUrl.isNullOrBlank()) {
                    castError = "Couldn't share this video with the Cast device. Check that both are on the same Wi-Fi network."
                    return@LaunchedEffect
                }
                if (CastHost.ui.value == null) {
                    // Casting ended while the manifest was being shared: release the relay session.
                    CastHost.stop?.invoke()
                    return@LaunchedEffect
                }
                val sent = CastHost.load?.invoke(
                    CastLoad(
                        url = relayUrl,
                        headers = emptyMap(),
                        title = title,
                        subtitle = subtitle,
                        poster = poster,
                        positionMs = startAt,
                        live = false,
                        filename = "manifest.mpd",
                        relayPrepared = true,
                    ),
                ) == true
                if (sent) castLoaded = true else CastHost.stop?.invoke()
            }
            is IosCastPlan.Direct -> {
                if (CastHost.ui.value == null) return@LaunchedEffect
                val sent = CastHost.load?.invoke(
                    CastLoad(
                        url = plan.url,
                        headers = urls.headers,
                        title = title,
                        subtitle = subtitle,
                        poster = poster,
                        positionMs = if (plan.live) 0L else startAt,
                        live = plan.live,
                    ),
                ) == true
                if (sent) castLoaded = true else CastHost.stop?.invoke()
            }
            IosCastPlan.Unsupported -> {
                castError = "This stream only plays on this device, so it can't be cast. Tap Stop casting to keep watching here."
            }
        }
    }

    // If MPV rejects the resolved stream (expired/refused URL, stream hiccup), resolve fresh URLs
    // with the other InnerTube client and resume at the last position. Bounded so a permanent
    // failure stops after two attempts and leaves the error + Retry button on screen.
    var autoRetryRequested by remember(videoId, urls.videoUrl) { mutableStateOf(false) }
    val playbackError = playerState.error
    LaunchedEffect(playbackError, urls.videoUrl) {
        if (playbackError != null && !autoRetryRequested) {
            autoRetryRequested = true
            onPlaybackFailed(playerState.positionMs)
        }
    }

    // The HLS master playlist carries muxed 1080p H.264 + AAC variants in small segment requests,
    // avoiding YouTube's open-range throttling and fragile separate video/audio streams. A
    // selected alternate audio track still uses the adaptive video + audio pair below.
    val hlsUrl = urls.hlsUrl?.takeIf { it.isNotBlank() && selectedAudioTrackId == null && !casting }
    Box(modifier) {
        OneTubeVideoSurface(
            videoUrl = hlsUrl ?: urls.videoUrl,
            audioUrl = if (hlsUrl != null) null else activeAudioUrl,
            headers = urls.headers,
            startPositionMs = audioResumePositionMs,
            playWhenReady = playWhenReady,
            controller = controller,
            subtitles = subtitles,
            preferredAudioLanguages = preferredAudioLanguages,
            clientName = if (hlsUrl != null) "HLS" else urls.clientName,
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
                // Auto-advance to the first related video, like the YouTube watch page. Not while
                // casting: the paused local player must not skip ahead while the TV plays.
                if (!latestCasting.value && YouTubeSettings.autoplayNext()) {
                    val next = latestRelatedNext.value
                    if (next != null && next.videoId.isNotBlank() && next.videoId != videoId) {
                        latestOnOpenVideo.value(next)
                    }
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        val error = playerState.error
        if (!casting) {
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
                            onClick = { onRetryPlayback(playerState.positionMs) },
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
        }

        // While casting, the cast panel covers the phone's own picture and controls.
        if (castUi != null) {
            IosCastingPanel(
                ui = castUi,
                title = castTitle,
                live = isLive,
                errorMessage = castError,
                onRetry = if (castError != null) ({ castAttempt += 1 }) else null,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Audio, captions, live chat and Cast open from the player's top-right corner, opposite the
        // LIVE badge. The fullscreen toggle stays there in both layouts. While casting the panel
        // owns the controls (Stop casting), so no chips are shown.
        val showChipRow = !casting
        if (showChipRow) {
            Row(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (hasAudioSelector) {
                    IosPlayerChip(
                        label = audioTrackChipLabel(activeAudioTrack),
                        active = activeAudioTrack?.isDefault == false,
                        loading = false,
                        onClick = onOpenAudioTracks,
                    )
                }
                if (error == null) {
                    IosPlayerChip(
                        label = captionsLabel,
                        active = captionsActive,
                        loading = captionsLoading,
                        onClick = onOpenCaptions,
                    )
                    if (isLive) {
                        IosPlayerChip(
                            label = "Chat",
                            active = false,
                            loading = false,
                            onClick = onOpenLiveChat,
                        )
                    }
                }
                if (castAvailable) {
                    IosCastChip(connected = false, onClick = onOpenCast)
                }
                IosPlayerIconChip(
                    icon = if (fullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                    contentDescription = if (fullscreen) "Exit full screen" else "Full screen",
                    onClick = onToggleFullscreen,
                )
            }
        }

        if (!casting) {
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
        }

        // Ask mode: offer a small Skip button over the player while inside a marked part.
        val segmentToOffer = currentSegment
        if (!casting && sponsorAsk && segmentToOffer != null && error == null && !playerState.isEnded) {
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

        if (!casting && error == null) {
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
                    onScrub = { positionMs -> scrubPositionMs = positionMs },
                    onScrubEnd = { scrubPositionMs = null },
                    onSeek = { targetMs ->
                        scrubPositionMs = null
                        controller.seek(targetMs)
                    },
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

        // Storyboard thumbnail + target time above the seek bar while the user scrubs.
        val scrubMs = scrubPositionMs
        if (!casting && error == null && scrubMs != null && playerState.durationMs > 0L) {
            IosSeekPreviewBubble(
                positionMs = scrubMs,
                durationMs = playerState.durationMs,
                storyboard = storyboard,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .offset(y = (-80).dp),
            )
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

/** Small translucent chip over the player (CC / Chat). Turns accent-colored while active. */
@Composable
private fun IosPlayerChip(
    label: String,
    active: Boolean,
    loading: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (active) YtIosColors.accent else Color.Black.copy(alpha = 0.62f))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (loading) {
            CircularProgressIndicator(
                color = Color.White,
                strokeWidth = 1.5.dp,
                modifier = Modifier.size(11.dp),
            )
        }
        Text(
            text = label,
            color = Color.White,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

/** Icon-sized player chip (fullscreen toggle). */
@Composable
private fun IosPlayerIconChip(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .size(28.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(Color.Black.copy(alpha = 0.62f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = Color.White,
            modifier = Modifier.size(17.dp),
        )
    }
}

/**
 * Thin progress bar: press/tap to seek to that point and drag to scrub. While pressed, [onScrub]
 * reports the target time so the storyboard preview bubble can follow the finger; [onSeek] fires
 * on release (disabled for live streams without a duration).
 */
@Composable
private fun IosPlayerSeekBar(
    positionMs: Long,
    durationMs: Long,
    onScrub: (Long) -> Unit,
    onScrubEnd: () -> Unit,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val latestDurationMs = rememberUpdatedState(durationMs)
    val latestOnScrub = rememberUpdatedState(onScrub)
    val latestOnScrubEnd = rememberUpdatedState(onScrubEnd)
    val latestOnSeek = rememberUpdatedState(onSeek)
    val fraction = dragFraction ?: if (durationMs > 0L) {
        (positionMs.toDouble() / durationMs.toDouble()).toFloat().coerceIn(0f, 1f)
    } else {
        0f
    }
    Box(
        modifier
            .height(24.dp)
            .pointerInput(durationMs) {
                if (durationMs <= 0L) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val width = size.width
                    val totalMs = latestDurationMs.value
                    if (width <= 0 || totalMs <= 0L) return@awaitEachGesture
                    fun fractionAt(x: Float): Float = (x / width.toFloat()).coerceIn(0f, 1f)
                    fun msAt(f: Float): Long =
                        (f.toDouble() * totalMs.toDouble()).toLong().coerceIn(0L, totalMs)
                    var f = fractionAt(down.position.x)
                    dragFraction = f
                    latestOnScrub.value(msAt(f))
                    down.consume()
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                            if (change == null || !change.pressed) {
                                val target = msAt(f)
                                dragFraction = null
                                latestOnScrubEnd.value()
                                if (change != null) {
                                    change.consume()
                                    latestOnSeek.value(target)
                                }
                                break
                            }
                            f = fractionAt(change.position.x)
                            dragFraction = f
                            latestOnScrub.value(msAt(f))
                            change.consume()
                        }
                    } finally {
                        dragFraction = null
                        latestOnScrubEnd.value()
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

/**
 * Preview bubble shown above the seek bar while scrubbing: the storyboard cell for the target
 * time (when available), cropped from its sprite sheet, with the timestamp overlaid at the bottom.
 */
@Composable
private fun IosSeekPreviewBubble(
    positionMs: Long,
    durationMs: Long,
    storyboard: YtStoryboard?,
    modifier: Modifier = Modifier,
) {
    val fraction = if (durationMs > 0L) {
        (positionMs.toDouble() / durationMs.toDouble()).toFloat().coerceIn(0f, 1f)
    } else {
        0f
    }
    val frame = storyboard?.frameAt(positionMs)
    val aspect = if (frame != null && frame.cellWidth > 0 && frame.cellHeight > 0) {
        (frame.cellWidth.toFloat() / frame.cellHeight.toFloat()).coerceIn(1.2f, 2.4f)
    } else {
        16f / 9f
    }
    val previewWidth = 128.dp
    val previewHeight = (previewWidth.value / aspect).dp
    val density = LocalDensity.current
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp)
            .height(previewHeight),
    ) {
        val containerWidthPx = constraints.maxWidth.toFloat()
        val bubbleWidthPx = with(density) { previewWidth.toPx() }
        val maxOffsetPx = (containerWidthPx - bubbleWidthPx).coerceAtLeast(0f)
        val targetX = (fraction * containerWidthPx - bubbleWidthPx / 2f).coerceIn(0f, maxOffsetPx)
        val usableFrame = frame != null && frame.cellWidth > 0 && frame.cellHeight > 0
        if (!usableFrame) {
            // No storyboard (live, upcoming, or a failed lookup): show just the target time.
            val pillWidthPx = with(density) { 56.dp.toPx() }
            val pillX = (fraction * containerWidthPx - pillWidthPx / 2f)
                .coerceIn(0f, (containerWidthPx - pillWidthPx).coerceAtLeast(0f))
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .offset { IntOffset(pillX.roundToInt(), 0) }
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.Black.copy(alpha = 0.82f))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text(
                    text = ytFormatTime(positionMs),
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
            return@BoxWithConstraints
        }
        val shape = RoundedCornerShape(10.dp)
        val storyboardFrame = frame ?: return@BoxWithConstraints
        Box(
            Modifier
                .offset { IntOffset(targetX.roundToInt(), 0) }
                .width(previewWidth)
                .height(previewHeight)
                .clip(shape)
                .background(YtIosColors.surfaceRaised)
                .border(1.dp, YtIosColors.border, shape),
        ) {
            Box(Modifier.fillMaxSize().clipToBounds()) {
                AsyncImage(
                    model = storyboardFrame.sheetUrl,
                    contentDescription = null,
                    contentScale = ContentScale.FillBounds,
                    modifier = Modifier.layout { measurable, constraints ->
                        // Lay the sprite sheet out at full size (cols/rows cells), then place it
                        // so the cell for the target time sits at the top-left of the bubble.
                        val cellW = constraints.maxWidth.coerceAtLeast(1)
                        val cellH = constraints.maxHeight.coerceAtLeast(1)
                        val sheetW = cellW * storyboardFrame.cols.coerceAtLeast(1)
                        val sheetH = cellH * storyboardFrame.rows.coerceAtLeast(1)
                        val placeable = measurable.measure(Constraints.fixed(sheetW, sheetH))
                        layout(cellW, cellH) {
                            placeable.placeRelative(
                                -storyboardFrame.col * cellW,
                                -storyboardFrame.row * cellH,
                            )
                        }
                    },
                )
            }
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 5.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color.Black.copy(alpha = 0.78f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text(
                    text = ytFormatTime(positionMs),
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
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
    val display = rememberDeArrowDisplay(
        videoId = info.videoId,
        title = info.title,
        thumbnailUrl = null,
        enabled = !info.isLive && !info.isUpcoming,
    )
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Text(
            text = display.title.ifBlank { "Untitled video" },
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

// ---- Audio track, captions & live chat sheets -------------------------------

/** Bottom sheet listing every audio track (language/dub) of the video; picking one reloads audio. */
@Composable
private fun IosAudioTrackSheet(
    urls: YtPlaybackUrls,
    selectedTrackId: String?,
    onSelect: (YtAudioTrack) -> Unit,
    onDismiss: () -> Unit,
) {
    val tracks = urls.audioTrackOptions()
    val selected = urls.audioTrackFor(selectedTrackId)
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.62f))
            .clickable(onClick = onDismiss),
    ) {
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(0.62f)
                .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                .background(YtIosColors.surface)
                // Swallow taps so they don't reach the scrim behind the sheet.
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(top = 12.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Audio track",
                        color = YtIosColors.text,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    val status = selected?.let { audioTrackStatus(it) } ?: "Default audio"
                    Text(
                        text = status,
                        color = YtIosColors.textSecondary,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IosPillButton(text = "Done", onClick = onDismiss, accent = true)
            }
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                itemsIndexed(
                    tracks,
                    key = { index, track -> "audio-${track.id}-$index" },
                ) { _, track ->
                    IosAudioTrackRow(
                        track = track,
                        selected = track.id == selected?.id,
                        onClick = { onSelect(track) },
                    )
                }
            }
        }
    }
}

@Composable
private fun IosAudioTrackRow(
    track: YtAudioTrack,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = track.name.ifBlank { "Audio" },
                    color = if (selected) YtIosColors.text else YtIosColors.textSecondary,
                    fontSize = 14.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (track.isDefault) {
                    IosTag(text = "ORIGINAL")
                }
            }
            val subtitle = audioTrackSubtitle(track)
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    color = YtIosColors.textMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (selected) {
            Text(
                text = "✓",
                color = YtIosColors.accent,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

private fun hasAudioTrackSelector(tracks: List<YtAudioTrack>): Boolean =
    tracks.size > 1 || (tracks.size == 1 && !tracks[0].isDefault)

/**
 * MPV language preferences for a track: the full language tag and its primary subtag
 * (`en-US` -> `["en-US", "en"]`). Blank, unknown and undetermined tags are ignored.
 */
internal fun audioLanguagePreferences(track: YtAudioTrack?): List<String> {
    if (track == null) return emptyList()
    val raw = track.language?.trim().orEmpty()
    if (raw.isEmpty()) return emptyList()
    val lowered = raw.lowercase()
    if (lowered == "und" || lowered == "unknown" || lowered == "auto") return emptyList()
    val normalized = raw.replace('_', '-')
    val primary = normalized.substringBefore('-').trim()
    val out = LinkedHashSet<String>()
    out += normalized
    if (primary.length in 2..3 && primary.all { it.isLetter() } && !primary.equals(normalized, ignoreCase = true)) {
        out += primary
    }
    return out.toList()
}

/** Short label for the player's audio chip: track name without parenthetical, max 12 chars. */
private fun audioTrackChipLabel(track: YtAudioTrack?): String {
    val name = track?.name?.trim().orEmpty()
    if (name.isEmpty()) return "Audio"
    val short = name.substringBefore('(').trim().ifEmpty { name }
    return if (short.length <= 12) short else short.take(11).trimEnd() + "…"
}

private fun audioTrackStatus(track: YtAudioTrack): String {
    val name = track.name.trim().ifEmpty { "Audio" }
    return if (track.isDefault) "$name · Original" else name
}

private fun audioTrackSubtitle(track: YtAudioTrack): String? =
    track.language?.trim()?.takeIf { it.isNotEmpty() }

/** Bottom sheet listing Off plus every caption track of the video; picking one loads its WebVTT. */
@Composable
private fun IosCaptionsSheet(
    state: IosWatchState,
    scope: CoroutineScope,
    onDismiss: () -> Unit,
) {
    val selectedKey = state.selectedCaptionKey
    val selected = state.selectedCaptionTrack()
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.62f))
            .clickable(onClick = onDismiss),
    ) {
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(0.72f)
                .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                .background(YtIosColors.surface)
                // Swallow taps so they don't reach the scrim behind the sheet.
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(top = 12.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Captions",
                        color = YtIosColors.text,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    val status = when {
                        state.subtitleLoading -> "Loading captions…"
                        selected != null && state.subtitleError == null -> "On · ${captionDisplayName(selected)}"
                        else -> "Off"
                    }
                    Text(
                        text = status,
                        color = YtIosColors.textSecondary,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IosPillButton(text = "Done", onClick = onDismiss, accent = true)
            }
            state.subtitleError?.let { message ->
                IosInlineError(
                    message = message,
                    onRetry = {
                        val failed = state.selectedCaptionTrack()
                        if (failed != null) scope.launch { state.chooseCaption(failed) }
                    },
                )
            }
            when {
                state.captionsLoading && state.captionTracks.isEmpty() -> {
                    IosInlineLoading(text = "Loading captions…")
                }
                state.captionsError != null && state.captionTracks.isEmpty() -> {
                    IosInlineError(
                        message = state.captionsError.orEmpty(),
                        onRetry = { scope.launch { state.loadCaptions() } },
                    )
                }
                else -> {
                    LazyColumn(
                        Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(bottom = 16.dp),
                    ) {
                        item(key = "captions-off") {
                            IosCaptionRow(
                                title = "Off",
                                subtitle = null,
                                selected = selectedKey == null,
                                loading = false,
                                onClick = { scope.launch { state.chooseCaption(null) } },
                            )
                        }
                        if (state.captionTracks.isEmpty()) {
                            item(key = "captions-empty") {
                                Text(
                                    text = "No captions are available for this video.",
                                    color = YtIosColors.textMuted,
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                )
                            }
                        } else {
                            itemsIndexed(
                                state.captionTracks,
                                key = { index, track -> "caption-$index-${captionKey(track)}" },
                            ) { _, track ->
                                val key = captionKey(track)
                                val isSelected = selectedKey == key
                                IosCaptionRow(
                                    title = captionDisplayName(track),
                                    subtitle = captionSubtitle(track),
                                    selected = isSelected,
                                    loading = isSelected && state.subtitleLoading,
                                    failed = isSelected && state.subtitleError != null && !state.subtitleLoading,
                                    onClick = {
                                        if (!(isSelected && state.subtitleLoading)) {
                                            scope.launch { state.chooseCaption(track) }
                                        }
                                    },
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
private fun IosCaptionRow(
    title: String,
    subtitle: String?,
    selected: Boolean,
    loading: Boolean,
    failed: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = if (selected) YtIosColors.text else YtIosColors.textSecondary,
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    color = YtIosColors.textMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        when {
            loading -> CircularProgressIndicator(
                color = YtIosColors.accent,
                strokeWidth = 2.dp,
                modifier = Modifier.size(16.dp),
            )
            failed -> Text(
                text = "!",
                color = YtIosColors.error,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
            selected -> Text(
                text = "✓",
                color = YtIosColors.accent,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

/** Bottom sheet showing live chat messages, newest at the bottom, refreshed while it stays open. */
@Composable
private fun IosLiveChatSheet(
    state: IosWatchState,
    scope: CoroutineScope,
    onDismiss: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.62f))
            .clickable(onClick = onDismiss),
    ) {
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(0.72f)
                .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                .background(YtIosColors.surface)
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(top = 12.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Live chat",
                        color = YtIosColors.text,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = when {
                            state.liveChatEnded -> "Chat has ended"
                            state.liveChatError != null && state.liveChatMessages.isEmpty() -> "Reconnecting…"
                            else -> "Messages from the live chat"
                        },
                        color = YtIosColors.textSecondary,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IosPillButton(text = "Close", onClick = onDismiss)
            }
            val hasToken = !state.liveChatContinuation.isNullOrBlank()
            when {
                state.liveChatMessages.isEmpty() &&
                    (state.liveChatLoading || (state.liveChatError == null && hasToken)) -> {
                    IosInlineLoading(text = "Loading live chat…")
                }
                state.liveChatMessages.isEmpty() && state.liveChatError != null -> {
                    IosInlineError(
                        message = state.liveChatError.orEmpty(),
                        onRetry = { scope.launch { state.pollLiveChatOnce() } },
                    )
                }
                state.liveChatMessages.isEmpty() && state.liveChatEnded -> {
                    IosChatNotice("Live chat has ended.")
                }
                state.liveChatMessages.isEmpty() -> {
                    IosChatNotice("Live chat is off or unavailable for this stream.")
                }
                else -> {
                    LazyColumn(
                        Modifier.weight(1f).fillMaxWidth(),
                        reverseLayout = true,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (state.liveChatEnded || state.liveChatError != null) {
                            item(key = "chat-status") {
                                Text(
                                    text = if (state.liveChatEnded) "Live chat has ended." else "Reconnecting…",
                                    color = YtIosColors.textMuted,
                                    fontSize = 11.sp,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                )
                            }
                        }
                        items(state.liveChatMessages.asReversed()) { message ->
                            IosChatMessageRow(message = message)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun IosChatNotice(text: String) {
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = YtIosColors.textMuted,
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun IosChatMessageRow(message: YtLiveChatMessage) {
    val authorColor = when {
        message.isOwner -> YtIosColors.accent
        message.isModerator -> Color(0xFF7FB3FF)
        message.isMember -> Color(0xFF8FD694)
        else -> YtIosColors.textSecondary
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(if (message.isPaid) YtIosColors.surfaceRaised else Color.Transparent)
            .padding(horizontal = if (message.isPaid) 10.dp else 0.dp, vertical = 3.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (message.isOwner || message.isModerator || message.isMember) {
                IosTag(
                    text = when {
                        message.isOwner -> "OWNER"
                        message.isModerator -> "MOD"
                        else -> "MEMBER"
                    },
                    background = authorColor.copy(alpha = 0.18f),
                    foreground = authorColor,
                )
            }
            Text(
                text = message.author,
                color = authorColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            val amount = message.amountText
            if (!amount.isNullOrBlank()) {
                Text(
                    text = amount,
                    color = Color(0xFFFFC857),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            } else if (!message.timestampText.isNullOrBlank()) {
                Text(
                    text = message.timestampText.orEmpty(),
                    color = YtIosColors.textMuted,
                    fontSize = 10.sp,
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = message.text,
            color = if (message.isPaid) YtIosColors.text else YtIosColors.textSecondary,
            fontSize = 13.sp,
            lineHeight = 17.sp,
        )
    }
}
