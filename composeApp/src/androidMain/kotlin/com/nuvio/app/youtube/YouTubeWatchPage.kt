package com.nuvio.app.youtube

import com.nuvio.app.core.i18n.tr
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import android.hardware.SensorManager
import android.media.AudioManager
import android.view.OrientationEventListener
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.LocalScreenActive
import com.nuvio.app.features.player.PlaybackSpeedRange
import com.nuvio.app.features.player.PlayerPlaybackNetworking
import com.nuvio.app.features.player.PlayerSpeedPopup
import com.nuvio.app.features.player.buildOneTubeVodLoadControl
import com.nuvio.app.features.player.formatPlaybackSpeedLabel
import com.nuvio.app.features.player.sanitizePlaybackHeaders
import com.nuvio.app.features.youtube.YouTubeHost
import com.nuvio.app.features.youtube.YouTubePlayRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.material.icons.filled.Speed
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_close
import nuvio.composeapp.generated.resources.compose_player_speed
import nuvio.composeapp.generated.resources.detail_comments_title
import nuvio.composeapp.generated.resources.music_ui_like
import nuvio.composeapp.generated.resources.player_cast
import nuvio.composeapp.generated.resources.player_cast_casting_to
import nuvio.composeapp.generated.resources.settings_stream_badge_position_top
import nuvio.composeapp.generated.resources.youtube_ui_dislike
import nuvio.composeapp.generated.resources.youtube_ui_newest
import nuvio.composeapp.generated.resources.youtube_ui_save_to_playlist
import nuvio.composeapp.generated.resources.youtube_ui_share
import nuvio.composeapp.generated.resources.youtube_ui_subscribe
import nuvio.composeapp.generated.resources.youtube_ui_subscribed
import nuvio.composeapp.generated.resources.youtube_watch_more
import nuvio.composeapp.generated.resources.youtube_watch_no_subtitles
import nuvio.composeapp.generated.resources.youtube_watch_subtitles
import nuvio.composeapp.generated.resources.youtube_watch_brightness
import nuvio.composeapp.generated.resources.youtube_watch_filter_all
import nuvio.composeapp.generated.resources.youtube_watch_filter_from
import nuvio.composeapp.generated.resources.youtube_watch_subtitles_off
import nuvio.composeapp.generated.resources.youtube_watch_volume
import nuvio.composeapp.generated.resources.youtube_watch_unsubscribe
import nuvio.composeapp.generated.resources.youtube_watch_quality
import nuvio.composeapp.generated.resources.youtube_watch_subscribers
import nuvio.composeapp.generated.resources.youtube_watch_up_next
import nuvio.composeapp.generated.resources.youtube_watch_view_all_comments
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.stringResource

private val WatchBlack = Color(0xFF0F0F0F)
private val WatchPill = Color(0xFF272727)
private val WatchMuted = Color(0xFFAAAAAA)

/**
 * The watch page, as in the official YouTube app: the player pinned at the top with the title,
 * channel, actions, description, comments and what to play next scrolling underneath it.
 * The inline player is portrait-only for continuous browsing; tapping fullscreen or turning the
 * phone to landscape hands the stream to the app's full-screen player.
 */
@Composable
internal fun YouTubeWatchPage(
    playable: YtPlayable,
    queue: List<YtItem>,
    holder: WatchPlayerHolder,
    feedVm: YouTubeViewModel,
    onPlay: (YouTubePlayRequest) -> Unit,
    onClose: () -> Unit,
    onSwitchVideo: (YtItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current.applicationContext
    val screenActive = LocalScreenActive.current
    val vm: YouTubePlayerViewModel = viewModel(key = "yt-watch-${playable.videoId}") { YouTubePlayerViewModel(context) }
    val state by vm.state.collectAsStateWithLifecycle()
    val info = state.info
    val upNext by feedVm.upNext.collectAsStateWithLifecycle()
    val relatedItems by feedVm.related.collectAsStateWithLifecycle()
    val subscriptionItems by feedVm.subscriptionVideos.collectAsStateWithLifecycle()
    // The holder is owned by YouTubeScreen so playback survives minimizing into the miniplayer.
    val watchListState = rememberLazyListState()

    var commentsExpanded by remember(playable.videoId) { mutableStateOf(false) }
    var descriptionExpanded by remember(playable.videoId) { mutableStateOf(false) }
    var upNextFilter by remember(playable.videoId) { mutableStateOf(0) }
    var showPlaylists by remember(playable.videoId) { mutableStateOf(false) }
    var showQuality by remember { mutableStateOf(false) }
    var openRepliesKey by remember(playable.videoId) { mutableStateOf<String?>(null) }
    var handedOff by remember(playable.videoId) { mutableStateOf(false) }
    // After returning from the full-screen player, auto-enter on landscape only once the phone has
    // actually been held portrait again, so backing out while still holding it sideways doesn't
    // immediately throw us back into the full-screen player.
    var landscapeArmed by remember(playable.videoId) { mutableStateOf(false) }
    // Inline is portrait-only. Tapping fullscreen or turning the phone to landscape hands the
    // stream to the app's full-screen player, which owns landscape, PiP, speed and lock-screen
    // playback. The inline page stays in memory so Back returns to it.
    val latestFullPlayerTitle = rememberUpdatedState(info?.title?.takeIf { it.isNotBlank() } ?: playable.title)
    val openFullPlayer: (Boolean) -> Unit = openFullPlayer@{ force ->
        if (!force && handedOff) return@openFullPlayer
        val currentPlayer = holder.player ?: run {
            // The stream is still out in the full-screen player / floating mini player; that
            // card expands on tap, so don't start a second player for it.
            if (holder.adoptReturned(playable)) holder.player else null
        }
        if (currentPlayer == null) {
            handedOff = true
            return@openFullPlayer
        }
        handedOff = true
        // The full-screen player takes over orientation immediately; don't leave the inline
        // page's portrait claim active while the player opens in landscape.
        YouTubeHost.inlineWatchActive.value = false
        val isVod = oneTubeVideoIdFromSourceUrl(playable.url) != null
        val currentMs = currentPlayer.currentPosition.coerceAtLeast(0L)
        val saved = YouTubeProgress.localState(playable.videoId)?.first
        val startMs = if (isVod) {
            currentMs.takeIf { it > 0L } ?: saved?.takeIf { it > 0L } ?: playable.startPositionMs
        } else {
            0L
        }
        if (startMs >= 1_000L) {
            YouTubeProgress.record(playable.videoId, startMs, currentPlayer.duration.coerceAtLeast(0L))
        }
        // Continue the same ExoPlayer in the full-screen player when it is already playing,
        // so expanding doesn't reload the stream.
        val engine = com.nuvio.app.features.player.PlayerSettingsRepository.uiState.value.androidPlaybackEngine
        val canContinue = isVod &&
            engine != com.nuvio.app.features.player.AndroidPlaybackEngine.Libmpv &&
            holder.isAttached &&
            currentPlayer.playbackState != Player.STATE_IDLE &&
            currentPlayer.playbackState != Player.STATE_ENDED
        if (canContinue) {
            val handedOver = holder.detachForHandoff(playable.url)
            if (handedOver != null) {
                OneTubePlayerHandoff.stash(handedOver, playable.url)
            } else {
                currentPlayer.pause()
            }
        } else {
            currentPlayer.pause()
        }
        onPlay(
            YouTubePlayRequest(
                url = playable.url,
                title = latestFullPlayerTitle.value,
                poster = playable.poster,
                videoId = playable.videoId,
                startPositionMs = startMs,
                headers = playable.headers,
            ),
        )
    }
    val activityContext = LocalContext.current
    val activity = remember(activityContext) { activityContext.findActivity() }
    // Inline stays portrait while this page is on screen; the full player sets landscape when it opens.
    DisposableEffect(activity, screenActive) {
        if (!screenActive) return@DisposableEffect onDispose { }
        val previous = activity?.requestedOrientation
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        onDispose { activity?.requestedOrientation = previous ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
    // The full player unlocks its landscape orientation while it leaves; make sure the portrait
    // watch page wins once it is back on screen.
    LaunchedEffect(activity, screenActive) {
        if (!screenActive || activity == null) return@LaunchedEffect
        if (activity.requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_PORTRAIT) {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
    }
    DisposableEffect(activity, playable.videoId, screenActive) {
        if (!screenActive) return@DisposableEffect onDispose { }
        val listener = object : OrientationEventListener(context, SensorManager.SENSOR_DELAY_NORMAL) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation == ORIENTATION_UNKNOWN) return
                val portrait = orientation in 0..40 || orientation in 320..359 || orientation in 160..200
                val landscape = orientation in 60..120 || orientation in 240..300
                if (portrait) {
                    landscapeArmed = true
                } else if (landscape && landscapeArmed) {
                    openFullPlayer(false)
                }
            }
        }
        if (listener.canDetectOrientation()) listener.enable()
        onDispose { listener.disable() }
    }

    LaunchedEffect(playable.videoId) {
        vm.load(playable.videoId)
        feedVm.prepareNext(playable.videoId)
        feedVm.loadRelated(playable.videoId)
        feedVm.loadSubscriptionVideos()
        holder.play(playable)
    }
    // Info arrives after load(), so comments can only start once its key is known.
    LaunchedEffect(info?.commentsKey) {
        if (info?.commentsKey != null && state.comments.isEmpty()) vm.loadComments()
    }
    // Fetch the next comments/replies page only as the end of the loaded rows approaches
    // (the official app paginates on scroll; fetching every page up front made this crawl).
    LaunchedEffect(watchListState, commentsExpanded) {
        if (!commentsExpanded) return@LaunchedEffect
        snapshotFlow {
            val layout = watchListState.layoutInfo
            (layout.visibleItemsInfo.lastOrNull()?.index ?: -1) to layout.totalItemsCount
        }.collect { (lastVisible, total) ->
            if (total <= 0 || lastVisible < total - 8) return@collect
            if (state.canLoadMoreComments && !state.commentsLoading) vm.loadMoreComments()
            if (openRepliesKey != null && state.canLoadMoreReplies && !state.repliesLoading) vm.loadMoreReplies()
        }
    }
    // Keep Home's Continue Watching row and YouTube history moving as this plays.
    LaunchedEffect(playable.videoId, holder) {
        while (true) {
            delay(5_000)
            val player = holder.player
            if (player != null && player.isPlaying) {
                YouTubeProgress.record(playable.videoId, player.currentPosition, player.duration.coerceAtLeast(0L))
            }
        }
    }
    // Casting: connecting a device (or opening another video while casting) sends the video to the
    // Cast device and pauses this phone; leaving Cast picks playback up here where the device got to.
    // The live flag comes from the stream: OneTube's live streams are plain HLS URLs, finished
    // videos play from the app's own loopback manifest.
    val castUi by com.nuvio.app.features.cast.CastHost.ui.collectAsStateWithLifecycle()
    val casting = castUi != null
    val castLive = oneTubeVideoIdFromSourceUrl(playable.url) == null
    LaunchedEffect(casting, playable.videoId) {
        if (!casting) return@LaunchedEffect
        val sent = com.nuvio.app.features.cast.CastHost.load?.invoke(
            com.nuvio.app.features.cast.CastLoad(
                url = playable.url,
                headers = playable.headers,
                title = info?.title?.takeIf { it.isNotBlank() } ?: playable.title,
                subtitle = info?.author,
                poster = playable.poster,
                positionMs = holder.player?.currentPosition?.coerceAtLeast(0L) ?: 0L,
                live = castLive,
            ),
        ) == true
        if (!sent) com.nuvio.app.features.cast.CastHost.stop?.invoke()
    }
    LaunchedEffect(casting, playable.videoId) { if (casting) holder.player?.pause() }
    var wasCasting by remember { mutableStateOf(false) }
    LaunchedEffect(casting) {
        if (!casting && wasCasting) {
            val back = com.nuvio.app.features.cast.CastHost.lastPositionMs
            if (!castLive && back > 0L) holder.player?.seekTo(back)
            holder.player?.play()
        }
        wasCasting = casting
    }
    BackHandler { onClose() }

    val nextItems = remember(queue, playable.videoId) {
        queue.filter { it.kind == YtKind.VIDEO && it.videoId != null && it.videoId != playable.videoId }
    }
    // Under the comments the official app mixes related videos with the latest from your
    // subscriptions (and whatever the feed queue had), deduped, instead of one plain list.
    val displayNextItems = remember(nextItems, relatedItems, subscriptionItems, playable.videoId) {
        val seen = mutableSetOf(playable.videoId)
        val merged = mutableListOf<YtItem>()
        var subsIndex = 0
        relatedItems.forEachIndexed { index, item ->
            if (item.videoId != null && seen.add(item.videoId)) merged += item
            if ((index + 1) % 4 == 0) {
                while (subsIndex < subscriptionItems.size) {
                    val sub = subscriptionItems[subsIndex++]
                    if (sub.videoId != null && seen.add(sub.videoId)) {
                        merged += sub
                        break
                    }
                }
            }
        }
        subscriptionItems.forEach { sub ->
            if (sub.videoId != null && seen.add(sub.videoId)) merged += sub
        }
        nextItems.forEach { item ->
            if (item.videoId != null && seen.add(item.videoId)) merged += item
        }
        merged.take(80)
    }
    val queueIndex = remember(queue, playable.videoId) {
        queue.indexOfFirst { it.videoId == playable.videoId }
    }
    val previousItem = if (queueIndex > 0) queue.getOrNull(queueIndex - 1)?.takeIf { it.kind == YtKind.VIDEO } else null
    val nextItem = upNext ?: if (queueIndex >= 0) {
        queue.getOrNull(queueIndex + 1)?.takeIf { it.kind == YtKind.VIDEO }
    } else null ?: nextItems.firstOrNull()
    // Official up-next chips: All, plus "From <channel>" when the queue has same-channel videos.
    val upNextChannelName = info?.author?.substringBefore(" • ")?.trim().orEmpty()
    val channelNextItems = remember(displayNextItems, upNextChannelName) {
        if (upNextChannelName.isBlank()) {
            emptyList()
        } else {
            displayNextItems.filter {
                it.author?.substringBefore(" • ")?.trim().equals(upNextChannelName, ignoreCase = true)
            }
        }
    }
    val visibleNextItems = if (upNextFilter == 1) channelNextItems else displayNextItems
    // Shared by inline and fullscreen: at the end, autoplay the next video like the official app.
    val advanceOnEnd: () -> Unit = {
        val next = upNext ?: displayNextItems.firstOrNull()
        if (next != null) onSwitchVideo(next)
    }

    // The player is pinned above the scrolling column, like the official app in portrait:
    // title, actions, comments and up-next scroll underneath it; it never scrolls away.
    // The inline player is portrait-only; rotating the phone to landscape or tapping fullscreen
    // hands off to the full-screen player (see the orientation listener above).
    Box(modifier = modifier.fillMaxSize().background(WatchBlack)) {
        Column(Modifier.fillMaxSize()) {
                WatchPlayerSurface(
                    holder = holder,
                    playable = playable,
                    chapters = info?.chapters.orEmpty(),
                    onEnded = advanceOnEnd,
                    onFullscreen = { openFullPlayer(true) },
                    onClose = onClose,
                    onQualityClick = { showQuality = true },
                    onPreviousVideo = previousItem?.let { item -> { onSwitchVideo(item) } },
                    onNextVideo = nextItem?.let { item -> { onSwitchVideo(item) } },
                )
                LazyColumn(state = watchListState, modifier = Modifier.fillMaxSize()) {
        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
                Text(
                    text = info?.title?.takeIf { it.isNotBlank() } ?: playable.title,
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp, lineHeight = 24.sp),
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val author = info?.author.orEmpty()
                    if (author.isNotBlank()) {
                        Text(
                            "@$author",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White,
                            maxLines = 1,
                        )
                    }
                    val meta = listOfNotNull(info?.viewCount, info?.publishedDate).joinToString("  ")
                    if (meta.isNotBlank()) {
                        Text(
                            "  $meta",
                            style = MaterialTheme.typography.bodySmall,
                            color = WatchMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    if (!info?.description.isNullOrBlank()) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            stringResource(Res.string.youtube_watch_more),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable { descriptionExpanded = !descriptionExpanded },
                        )
                    }
                }
            }
        }
        item {
            ChannelAndActionsRow(
                state = state,
                vm = vm,
                onSaveClick = {
                    vm.loadPlaylists()
                    showPlaylists = true
                },
                onQualityClick = { showQuality = true },
            )
        }
        val description = info?.description
        if (!description.isNullOrBlank()) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
                        .clip(RoundedCornerShape(12.dp)).clickable { descriptionExpanded = !descriptionExpanded },
                    color = Color(0xFF1F1F1F),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Column(Modifier.padding(12.dp)) {
                        // Chapters sit at the top of the expanded description, like the
                        // official app; tapping one seeks straight there.
                        if (descriptionExpanded && !info?.chapters.isNullOrEmpty()) {
                            info?.chapters.orEmpty().forEach { (chapterTitle, startMs) ->
                                Row(
                                    Modifier.fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { holder.player?.seekTo(startMs) }
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        formatWatchTime(startMs),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = WatchMuted,
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Text(
                                        chapterTitle,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                        }
                        Text(
                            text = description,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White,
                            maxLines = if (descriptionExpanded) Int.MAX_VALUE else 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        if (info?.commentsKey != null) {
            item {
                Row(
                    Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 14.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(Res.string.detail_comments_title), style = MaterialTheme.typography.titleMedium, color = Color.White)
                    if (commentsExpanded) {
                        Spacer(Modifier.width(12.dp))
                        FilterChip(
                            selected = state.commentsSort == 0,
                            onClick = { vm.loadComments(newest = false) },
                            label = { Text(stringResource(Res.string.settings_stream_badge_position_top)) },
                        )
                        Spacer(Modifier.width(8.dp))
                        FilterChip(
                            selected = state.commentsSort == 1,
                            onClick = { vm.loadComments(newest = true) },
                            label = { Text(stringResource(Res.string.youtube_ui_newest)) },
                        )
                    }
                }
            }
            if (!commentsExpanded) {
                val topComment = state.comments.firstOrNull()
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { commentsExpanded = true },
                        color = Color(0xFF1F1F1F),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            if (topComment != null) {
                                Row(verticalAlignment = Alignment.Top) {
                                    if (!topComment.authorImage.isNullOrBlank()) {
                                        AsyncImage(
                                            model = topComment.authorImage,
                                            contentDescription = null,
                                            modifier = Modifier.size(28.dp).clip(CircleShape).background(Color(0xFF3A3A40)),
                                            contentScale = ContentScale.Crop,
                                        )
                                    } else {
                                        Box(
                                            Modifier.size(28.dp).clip(CircleShape).background(Color(0xFF3A3A40)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                topComment.author.take(1).uppercase().ifBlank { "?" },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = Color.White,
                                            )
                                        }
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            topComment.author,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = WatchMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            topComment.text,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = Color.White,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            } else if (state.commentsLoading) {
                                CircularProgressIndicator(Modifier.size(20.dp))
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                stringResource(Res.string.youtube_watch_view_all_comments),
                                style = MaterialTheme.typography.labelMedium,
                                color = WatchMuted,
                            )
                        }
                    }
                }
            } else {
                state.comments.forEach { comment ->
                    item(key = "wc-${comment.author}-${comment.text.hashCode()}") {
                        Box(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                            CommentRow(comment, onLike = { vm.toggleCommentLike(comment) }, onReplies = { key ->
                                if (openRepliesKey == key) {
                                    openRepliesKey = null
                                    vm.clearReplies()
                                } else {
                                    vm.loadReplies(key)
                                    openRepliesKey = key
                                }
                            })
                        }
                    }
                    if (openRepliesKey != null && openRepliesKey == comment.replyKey) {
                        if (state.replies.isEmpty() && state.repliesLoading) {
                            item(key = "wr-loading-${comment.replyKey}") {
                                Box(
                                    Modifier.fillMaxWidth().padding(start = 36.dp, top = 4.dp, bottom = 8.dp).padding(horizontal = 12.dp),
                                ) {
                                    CircularProgressIndicator(Modifier.size(18.dp))
                                }
                            }
                        }
                        items(state.replies, key = { "wr-${it.author}-${it.text.hashCode()}" }) { reply ->
                            Box(Modifier.padding(start = 36.dp, end = 12.dp, top = 4.dp, bottom = 4.dp)) {
                                CommentRow(reply, onLike = { vm.toggleCommentLike(reply) }, onReplies = null)
                            }
                        }
                    }
                }
                if (state.commentsLoading && state.comments.isNotEmpty()) {
                    item {
                        Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                }
            }
        }
        item {
            Column(Modifier.padding(start = 12.dp, top = 16.dp, bottom = 4.dp)) {
                Text(
                    stringResource(Res.string.youtube_watch_up_next),
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                )
                Row(
                    Modifier.padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = upNextFilter == 0,
                        onClick = { upNextFilter = 0 },
                        label = { Text(stringResource(Res.string.youtube_watch_filter_all)) },
                    )
                    if (channelNextItems.isNotEmpty()) {
                        FilterChip(
                            selected = upNextFilter == 1,
                            onClick = { upNextFilter = 1 },
                            label = { Text("${stringResource(Res.string.youtube_watch_filter_from)} $upNextChannelName") },
                        )
                    }
                }
            }
        }
        items(visibleNextItems, key = { "wn-${it.videoId}" }) { item ->
            WatchNextRow(item) { onSwitchVideo(item) }
        }
        item { Spacer(Modifier.height(24.dp)) }
                }
            }
    }

    // Pause the inline player when another screen covers it, take the player back when returning
    // from the full-screen player / floating mini player, and otherwise pick playback up from
    // YouTube's saved place.
    val handoffTick = OneTubePlayerHandoff.returnTick
    LaunchedEffect(screenActive, playable.videoId, holder, handoffTick) {
        if (!screenActive) {
            holder.player?.pause()
            return@LaunchedEffect
        }
        handedOff = false
        if (holder.player == null) {
            // The full-screen / floating mini player gave the stream back: pick it up where it is.
            if (holder.adoptReturned(playable)) holder.consumeJustReturned()
            return@LaunchedEffect
        }
        if (holder.consumeJustReturned()) return@LaunchedEffect
        val player = holder.player ?: return@LaunchedEffect
        val saved = YouTubeProgress.localState(playable.videoId)?.first?.takeIf { it >= 1_000L }
        if (saved != null && kotlin.math.abs(saved - player.currentPosition.coerceAtLeast(0L)) > 2_000L) {
            player.seekTo(saved)
        }
        if (player.playbackState != Player.STATE_IDLE && player.playbackState != Player.STATE_ENDED) {
            player.play()
        }
    }
    // Back from a nested origin / background: the player's own place wins if it moved on.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, holder, playable.videoId, screenActive) {
        val observer = LifecycleEventObserver { _, event ->
            val player = holder.player ?: return@LifecycleEventObserver
            when (event) {
                Lifecycle.Event.ON_STOP -> player.pause()
                Lifecycle.Event.ON_RESUME -> if (screenActive && !holder.consumeJustReturned()) {
                    val saved = YouTubeProgress.localState(playable.videoId)?.first ?: 0L
                    if (saved >= 1_000L && kotlin.math.abs(saved - player.currentPosition.coerceAtLeast(0L)) > 2_000L) {
                        player.seekTo(saved)
                    }
                    if (player.playbackState != Player.STATE_IDLE && player.playbackState != Player.STATE_ENDED) {
                        player.play()
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    if (showPlaylists) {
        AlertDialog(
            onDismissRequest = { showPlaylists = false },
            title = { Text(stringResource(Res.string.youtube_ui_save_to_playlist)) },
            text = {
                Box(Modifier.height(320.dp)) {
                    Playlists(state, vm)
                }
            },
            confirmButton = {
                TextButton(onClick = { showPlaylists = false }) { Text(stringResource(Res.string.action_close)) }
            },
        )
    }
    if (showQuality) {
        WatchQualityDialog(holder) { showQuality = false }
    }
}

private fun Context.findActivity(): Activity? {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

@Composable
private fun ChannelAndActionsRow(
    state: YtPlayerState,
    vm: YouTubePlayerViewModel,
    onSaveClick: () -> Unit,
    onQualityClick: () -> Unit,
) {
    val info = state.info
    val context = LocalContext.current
    var showSubscribeMenu by remember(info?.videoId) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
    // Channel row (Flow/official layout): avatar + name + subscriber count, subscribe pill at the right.
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (!info?.authorImage.isNullOrBlank()) {
            AsyncImage(
                model = info?.authorImage,
                contentDescription = null,
                modifier = Modifier.size(40.dp).clip(CircleShape).background(Color(0xFF3A3A40)),
                contentScale = ContentScale.Crop,
            )
        } else {
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(Color(0xFF3A3A40)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    info?.author.orEmpty().take(1).uppercase().ifBlank { "?" },
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                info?.author.orEmpty(),
                style = MaterialTheme.typography.titleSmall,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val subs = info?.subscribers
            if (!subs.isNullOrBlank()) {
                Text(
                    subs,
                    style = MaterialTheme.typography.bodySmall,
                    color = WatchMuted,
                    maxLines = 1,
                )
            }
        }
        if (info?.subscribed == true) {
            Surface(shape = RoundedCornerShape(50), color = WatchPill) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        Modifier.clickable { showSubscribeMenu = true }.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Notifications, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(Res.string.youtube_ui_subscribed), color = Color.White, style = MaterialTheme.typography.labelLarge)
                    }
                    Box(Modifier.width(1.dp).height(20.dp).background(Color(0xFF3A3A3A)))
                    Box(
                        Modifier.clickable { showSubscribeMenu = true }.padding(horizontal = 8.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.ArrowDropDown, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                }
            }
        } else {
            Button(
                onClick = vm::toggleSubscribe,
                shape = RoundedCornerShape(50),
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                    containerColor = Color.White,
                    contentColor = Color.Black,
                ),
                // Official subscribe button is 32dp tall in total.
                modifier = Modifier.height(32.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
            ) {
                Text(stringResource(Res.string.youtube_ui_subscribe), fontWeight = FontWeight.Bold)
            }
        }
    }
    Spacer(Modifier.height(10.dp))
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Like / dislike as one segmented pill with both counts, like the official app.
        Surface(shape = RoundedCornerShape(50), color = WatchPill) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = vm::toggleLike) {
                    Icon(
                        // Official: outline thumb when inactive, filled when liked, always white.
                        if (info?.liked == true) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = Color.White,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        info?.likeCount ?: stringResource(Res.string.music_ui_like),
                        color = Color.White,
                    )
                }
                Box(Modifier.width(1.dp).height(20.dp).background(Color(0xFF3A3A3A)))
                TextButton(onClick = vm::toggleDislike) {
                    Icon(
                        if (info?.disliked == true) Icons.Filled.ThumbDown else Icons.Outlined.ThumbDown,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = Color.White,
                    )
                    val dislikeCount = info?.dislikeCount
                    if (!dislikeCount.isNullOrBlank()) {
                        Spacer(Modifier.width(6.dp))
                        Text(dislikeCount, color = Color.White)
                    }
                }
            }
        }
        WatchPillButton(
            icon = { Icon(Icons.Filled.Share, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp)) },
            label = stringResource(Res.string.youtube_ui_share),
            onClick = {
                val url = "https://www.youtube.com/watch?v=${info?.videoId.orEmpty()}"
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, url)
                }
                runCatching { context.startActivity(Intent.createChooser(intent, null)) }
            },
        )
        WatchPillButton(
            icon = null,
            label = stringResource(Res.string.youtube_ui_save_to_playlist),
            onClick = onSaveClick,
        )
        WatchPillButton(
            icon = { Icon(Icons.Filled.Settings, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp)) },
            label = stringResource(Res.string.youtube_watch_quality),
            onClick = onQualityClick,
        )
    }
    }

    if (showSubscribeMenu) {
        AlertDialog(
            onDismissRequest = { showSubscribeMenu = false },
            title = { Text(info?.author.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                Column {
                    info?.notificationStates?.forEachIndexed { index, (title, selected) ->
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable {
                                    vm.setNotificationLevel(index)
                                    showSubscribeMenu = false
                                }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            androidx.compose.material3.RadioButton(
                                selected = selected,
                                onClick = {
                                    vm.setNotificationLevel(index)
                                    showSubscribeMenu = false
                                },
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(title)
                        }
                    }
                    androidx.compose.material3.HorizontalDivider()
                    TextButton(onClick = {
                        vm.toggleSubscribe()
                        showSubscribeMenu = false
                    }) {
                        Text(
                            stringResource(Res.string.youtube_watch_unsubscribe),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSubscribeMenu = false }) { Text(stringResource(Res.string.action_close)) }
            },
        )
    }
}

@Composable
private fun WatchPillButton(
    icon: (@Composable () -> Unit)?,
    label: String,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = WatchPill,
        modifier = Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onClick),
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            icon?.invoke()
            if (icon != null) Spacer(Modifier.width(6.dp))
            Text(label, color = Color.White, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun WatchQualityDialog(holder: WatchPlayerHolder, onDismiss: () -> Unit) {
    val activePlayer = holder.player
    val heights = remember(activePlayer) {
        activePlayer?.currentTracks?.groups.orEmpty()
            .filter { it.type == C.TRACK_TYPE_VIDEO }
            .flatMap { group -> (0 until group.length).mapNotNull { group.getTrackFormat(it).height.takeIf { h -> h > 0 } } }
            .distinct().sortedDescending()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.youtube_watch_quality)) },
        text = {
            Column {
                TextButton(onClick = {
                    holder.player?.let { player ->
                        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                            .setMaxVideoSize(Int.MAX_VALUE, Int.MAX_VALUE).build()
                    }
                    onDismiss()
                }) { Text(stringResource(Res.string.youtube_watch_quality) + " (Auto)") }
                heights.forEach { h ->
                    TextButton(onClick = {
                        holder.player?.let { player ->
                            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                                .setMaxVideoSize(Int.MAX_VALUE, h).build()
                        }
                        onDismiss()
                    }) { Text("${h}p") }
                }
                if (heights.isEmpty()) Text(stringResource(Res.string.youtube_watch_quality))
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_close)) }
        },
    )
}

@Composable
private fun WatchNextRow(item: YtItem, onClick: () -> Unit) {
    // Compact related row like Flow's: thumbnail left, title/channel/views right.
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.width(168.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)).background(Color(0xFF222222)),
        ) {
            AsyncImage(
                model = item.thumbnail,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
            item.badge?.let { badge ->
                Text(
                    badge,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)
                        .background(Color(0xCC000000), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                )
            }
        }
        Column(Modifier.weight(1f).padding(top = 2.dp)) {
            Text(
                item.title,
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val details = item.author?.trim().orEmpty()
            if (details.isNotBlank()) {
                Text(
                    details,
                    style = MaterialTheme.typography.bodySmall,
                    color = WatchMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * The watch page's own player. Normally one ExoPlayer owned by this page; while the stream is in
 * the app's full-screen player or its floating mini player, [player] is null and the full-screen
 * player owns the very same ExoPlayer (see [OneTubePlayerHandoff]).
 */
internal class WatchPlayerHolder(context: android.content.Context) {
    private val appContext = context.applicationContext

    /** The player this page controls right now, or null while it is away in the full player. */
    var player by mutableStateOf<ExoPlayer?>(null)
        private set

    val isAttached: Boolean get() = player != null

    /** The stream URL currently playing away from this page (full screen / mini player). */
    var waitingUrl: String? = null
        private set

    var speed by mutableStateOf(PlaybackSpeedRange.Video.clamp(YouTubeSettings.playbackSpeed()))
        private set

    fun changeSpeed(value: Float) {
        speed = PlaybackSpeedRange.Video.clamp(value)
        player?.playbackParameters = PlaybackParameters(speed)
        YouTubeSettings.setPlaybackSpeed(speed)
    }

    var onEnded: (() -> Unit)? = null
    var errorMessage by mutableStateOf<String?>(null)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var boundPlayer: ExoPlayer? = null
    private var loadedVideoId: String? = null
    private var justReturned = false

    // The inline player sends the OneTube client's User-Agent (YouTube ties stream links to the
    // client that asked for them). The factory is kept so fresh links from another client can
    // swap the headers before the same player loads them.
    private var inlineHttpFactory: OkHttpDataSource.Factory? = null
    private var inlineHeaders: Map<String, String> = emptyMap()
    private var ownsInlineNetwork = false

    private fun buildInlinePlayer(headers: Map<String, String>): ExoPlayer {
        val sanitized = sanitizePlaybackHeaders(headers)
        val httpFactory = PlayerPlaybackNetworking.createHttpDataSourceFactory(
            sanitized,
            useLongReadTimeout = true,
        )
        inlineHttpFactory = httpFactory
        inlineHeaders = sanitized
        ownsInlineNetwork = true
        val mediaSourceFactory = DefaultMediaSourceFactory(DefaultDataSource.Factory(appContext, httpFactory))
        return ExoPlayer.Builder(appContext)
            .setLoadControl(buildOneTubeVodLoadControl())
            .setMediaSourceFactory(mediaSourceFactory)
            .build()
    }

    private fun updateInlineHeaders(target: ExoPlayer, headers: Map<String, String>) {
        if (!ownsInlineNetwork || target !== player) return
        val sanitized = sanitizePlaybackHeaders(headers)
        if (sanitized == inlineHeaders) return
        inlineHeaders = sanitized
        inlineHttpFactory?.setDefaultRequestProperties(sanitized)
    }

    /** True once after a player came back from the full-screen player, so callers skip the saved seek. */
    fun consumeJustReturned(): Boolean {
        val value = justReturned
        justReturned = false
        return value
    }

    private fun attach(target: ExoPlayer) {
        target.removeListener(listener)
        target.addListener(listener)
        boundPlayer = target
        player = target
    }

    private fun detach(): ExoPlayer? {
        val current = player ?: return null
        current.removeListener(listener)
        if (boundPlayer === current) boundPlayer = null
        player = null
        return current
    }

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) onEnded?.invoke()
        }

        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            val videoId = loadedVideoId
            // Any OneTube playback error drops the cached links, so opening the video again
            // asks YouTube anew instead of failing the same way at once.
            if (videoId != null) OneTubeStreamRefresh.forget(videoId)
            val refused = error.findInvalidResponseCodeException()?.responseCode == 403
            if (videoId != null && refused && OneTubeStreamRefresh.takeAttempt(videoId)) {
                val savedPosition = boundPlayer?.currentPosition?.coerceAtLeast(0L) ?: 0L
                android.util.Log.i(
                    "OneTubeWatch",
                    "video $videoId got 403 from client=${OneTubeStreamRefresh.clientFor(videoId)} " +
                        "at ${savedPosition}ms; fetching new links",
                )
                errorMessage = "Stream links expired. Looking the video up again…"
                scope.launch {
                    val fresh = OneTubeStreamRefresh.refresh(videoId)
                    if (fresh == null) {
                        android.util.Log.w("OneTubeWatch", "video $videoId: no new links")
                        errorMessage = oneTubeErrorMessage(error.message ?: error.errorCodeName, videoId)
                        return@launch
                    }
                    android.util.Log.i(
                        "OneTubeWatch",
                        "video $videoId: new links from client=${OneTubeStreamRefresh.clientFor(videoId)}",
                    )
                    if (loadedVideoId == videoId) {
                        // Only a finished video resumes at its old position; a live stream starts live.
                        val resumeAt = if (oneTubeVideoIdFromSourceUrl(fresh.url) != null) savedPosition else 0L
                        val current = player
                        if (current != null && ownsInlineNetwork) {
                            load(current, fresh, resumeAt)
                        } else {
                            // A player handed back by the full-screen player uses that player's
                            // network stack; replace it so the fresh client's headers take effect.
                            val old = detach()
                            if (old != null) {
                                old.stop()
                                old.release()
                            }
                            play(fresh, startAtMs = resumeAt)
                        }
                    }
                }
                return
            }
            errorMessage = oneTubeErrorMessage(error.message ?: error.errorCodeName, videoId)
        }
    }

    /** Hands the live player to the full-screen player; this holder no longer owns or releases it. */
    fun detachForHandoff(url: String): ExoPlayer? {
        val current = detach() ?: return null
        waitingUrl = url
        justReturned = false
        return current
    }

    /** Takes back a player the full-screen player returned for [playable]'s stream. */
    fun adoptReturned(playable: YtPlayable): Boolean {
        if (player != null) return false
        val returned = OneTubePlayerHandoff.takeReturned(playable.url) ?: return false
        attach(returned)
        waitingUrl = null
        loadedVideoId = playable.videoId
        errorMessage = null
        ownsInlineNetwork = false
        inlineHttpFactory = null
        inlineHeaders = sanitizePlaybackHeaders(playable.headers)
        speed = PlaybackSpeedRange.Video.clamp(returned.playbackParameters.speed)
        if (returned.playbackState == Player.STATE_IDLE) returned.prepare()
        returned.playWhenReady = true
        justReturned = true
        return true
    }

    fun play(playable: YtPlayable, startAtMs: Long? = null) {
        // Returning from the full-screen player / floating mini player: keep the same buffer.
        if (adoptReturned(playable)) return
        val current = player
        if (current != null) {
            // Reopening the same video (miniplayer expand) resumes in place instead of restarting.
            if (startAtMs == null && playable.videoId == loadedVideoId && current.playbackState != Player.STATE_IDLE) {
                current.playWhenReady = true
                return
            }
            if (ownsInlineNetwork) {
                load(current, playable, startAtMs)
                return
            }
            // The player came back from the full-screen player and uses that player's network
            // stack; rebuild it so this stream's own OneTube client headers are sent.
            val old = detach()
            if (old != null) {
                old.stop()
                old.release()
            }
        }
        // The stream is still playing away from this page (full screen / mini player): wait for it.
        if (OneTubePlayerHandoff.isAway(playable.url)) {
            waitingUrl = playable.url
            return
        }
        if (waitingUrl != null && waitingUrl != playable.url) {
            // A different video is playing in the app's floating mini player; dismiss it first.
            com.nuvio.app.features.player.MiniPlayerController.close()
        }
        waitingUrl = null
        val created = buildInlinePlayer(playable.headers)
        attach(created)
        load(created, playable, startAtMs)
    }

    private fun load(target: ExoPlayer, playable: YtPlayable, startAtMs: Long?) {
        loadedVideoId = playable.videoId
        waitingUrl = null
        justReturned = false
        speed = PlaybackSpeedRange.Video.clamp(YouTubeSettings.playbackSpeed())
        target.playbackParameters = PlaybackParameters(speed)
        errorMessage = null
        updateInlineHeaders(target, playable.headers)
        target.setMediaItem(MediaItem.fromUri(playable.url))
        // Coming back from the app's full-screen player, resume from where YouTube last saved the
        // video. Live streams always start live.
        val saved = if (oneTubeVideoIdFromSourceUrl(playable.url) != null) {
            YouTubeProgress.localState(playable.videoId)?.let { (positionMs, durationMs) ->
                if (positionMs >= 1_000L && durationMs > 0L && positionMs < durationMs - 5_000L) positionMs else null
            }
        } else {
            null
        }
        val startMs = startAtMs ?: saved ?: playable.startPositionMs
        if (startMs > 0L) target.seekTo(startMs)
        target.prepare()
        target.playWhenReady = true
    }

    /** Stops playback and forgets the video (miniplayer dismissed). The player stays reusable. */
    fun stop() {
        val current = player ?: return
        current.stop()
        current.clearMediaItems()
        loadedVideoId = null
    }

    fun release() {
        scope.cancel()
        val current = detach()
        if (current != null) {
            current.stop()
            current.release()
        }
        waitingUrl = null
        loadedVideoId = null
        inlineHttpFactory = null
        inlineHeaders = emptyMap()
        ownsInlineNetwork = false
    }
}

/** Adds the OneTube client to an error message, so a screenshot of it says which client failed. */
private fun oneTubeErrorMessage(message: String, videoId: String?): String =
    videoId?.let { OneTubeStreamRefresh.errorDetail(it) }?.let { "$message\n\n$it" } ?: message

/**
 * The floating miniplayer the watch page shrinks into (official app behavior): the video keeps
 * playing in a small PiP window over the feed — drag to move it, pinch to resize, tap to expand
 * back, X to stop.
 */
@Composable
internal fun WatchMiniPlayer(
    holder: WatchPlayerHolder,
    playable: YtPlayable,
    maxWidth: androidx.compose.ui.unit.Dp,
    maxHeight: androidx.compose.ui.unit.Dp,
    onExpand: () -> Unit,
    onCloseMini: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var playing by remember(playable.videoId) { mutableStateOf(holder.player?.isPlaying == true) }
    var progress by remember(playable.videoId) { mutableStateOf(0f) }
    var pipOffsetX by remember { mutableStateOf(12.dp) }
    var pipOffsetY by remember { mutableStateOf(76.dp) }
    var pipWidth by remember { mutableStateOf(300.dp) }
    val pipDensity = androidx.compose.ui.platform.LocalDensity.current
    val pipPlayer = holder.player
    val pipHeight = pipWidth * 9f / 16f + 44.dp
    pipWidth = pipWidth.coerceIn(200.dp, minOf(520.dp, (maxWidth - 16.dp).coerceAtLeast(200.dp)))
    pipOffsetX = pipOffsetX.coerceIn(0.dp, (maxWidth - pipWidth).coerceAtLeast(0.dp))
    pipOffsetY = pipOffsetY.coerceIn(0.dp, (maxHeight - pipHeight).coerceAtLeast(0.dp))
    LaunchedEffect(playable.videoId) {
        while (true) {
            val player = holder.player
            if (player != null) {
                playing = player.isPlaying
                val duration = player.duration.coerceAtLeast(1L)
                progress = (player.currentPosition.toFloat() / duration).coerceIn(0f, 1f)
            } else {
                playing = false
            }
            delay(250)
        }
    }
    Surface(
        modifier = modifier
            .offset(x = pipOffsetX, y = pipOffsetY)
            .width(pipWidth)
            .shadow(12.dp, RoundedCornerShape(12.dp)),
        color = Color(0xFF1F1F1F),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column {
            Box(
                Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black),
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        (android.view.LayoutInflater.from(ctx).inflate(com.nuvio.app.R.layout.player_view_texture, null) as PlayerView).apply {
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                            setShutterBackgroundColor(android.graphics.Color.BLACK)
                            player = pipPlayer
                        }
                    },
                    update = { view -> if (view.player !== holder.player) view.player = holder.player },
                    onRelease = { view -> view.player = null },
                )
                // One gesture surface: tap expands; drag moves, pinch resizes.
                Box(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(playable.videoId) {
                            kotlinx.coroutines.coroutineScope {
                                launch {
                                    detectTapGestures { onExpand() }
                                }
                                launch {
                                    detectTransformGestures { _, pan, zoom, _ ->
                                        with(pipDensity) {
                                            pipOffsetX = (pipOffsetX + pan.x.toDp()).coerceIn(0.dp, (maxWidth - pipWidth).coerceAtLeast(0.dp))
                                            pipOffsetY = (pipOffsetY + pan.y.toDp()).coerceIn(0.dp, (maxHeight - pipHeight).coerceAtLeast(0.dp))
                                            if (zoom != 1f) {
                                                pipWidth = (pipWidth * zoom).coerceIn(200.dp, 520.dp)
                                            }
                                        }
                                    }
                                }
                            }
                        },
                )
                Row(
                    Modifier.align(Alignment.TopStart).fillMaxWidth().background(Color(0x66000000)),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        playable.title,
                        Modifier.weight(1f).padding(start = 10.dp),
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    IconButton(onClick = onCloseMini) {
                        Icon(Icons.Filled.Close, contentDescription = null, tint = Color.White)
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().height(44.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    playable.title,
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = 12.dp).clickable(onClick = onExpand),
                )
                IconButton(onClick = {
                    val player = holder.player
                    if (player != null) {
                        if (player.isPlaying) player.pause() else player.play()
                    }
                }) {
                    Icon(
                        if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = null,
                        tint = Color.White,
                    )
                }
            }
            Box(Modifier.fillMaxWidth().height(2.dp).background(Color(0x33FFFFFF))) {
                Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(Color(0xFFFF0033)))
            }
        }
    }
}

/**
 * The inline portrait player surface. Single tap toggles the chrome (which also fades out on
 * its own while playing), double-tap seeks ten seconds with a flash, and the thin red progress
 * line stays at the bottom edge even when the chrome is hidden — like the official app.
 * The fullscreen button hands playback to the app's full-screen player.
 */
@Composable
private fun WatchPlayerSurface(
    holder: WatchPlayerHolder,
    playable: YtPlayable,
    chapters: List<Pair<String, Long>>,
    onEnded: () -> Unit,
    onFullscreen: () -> Unit,
    onClose: () -> Unit,
    onQualityClick: () -> Unit,
    onPreviousVideo: (() -> Unit)? = null,
    onNextVideo: (() -> Unit)? = null,
) {
    var playing by remember(playable.videoId) { mutableStateOf(true) }
    var buffering by remember(playable.videoId) { mutableStateOf(true) }
    var positionMs by remember(playable.videoId) { mutableStateOf(playable.startPositionMs) }
    var durationMs by remember(playable.videoId) { mutableStateOf(0L) }
    var controlsVisible by remember(playable.videoId) { mutableStateOf(true) }
    var controlsTouch by remember(playable.videoId) { mutableStateOf(0L) }
    var seekFlash by remember(playable.videoId) { mutableStateOf(0L to 0L) }
    var dragInfo by remember(playable.videoId) { mutableStateOf<String?>(null) }
    var barDragging by remember(playable.videoId) { mutableStateOf(false) }
    val castUi by com.nuvio.app.features.cast.CastHost.ui.collectAsStateWithLifecycle()
    val brightnessLabel = stringResource(Res.string.youtube_watch_brightness)
    val volumeLabel = stringResource(Res.string.youtube_watch_volume)
    val surfaceContext = LocalContext.current
    val surfaceScope = androidx.compose.runtime.rememberCoroutineScope()
    val surfaceActivity = remember(surfaceContext) { surfaceContext.findActivity() }
    // Swipe-changed brightness belongs to this surface only; give the window back on exit.
    DisposableEffect(surfaceActivity) {
        onDispose {
            surfaceActivity?.window?.let { window ->
                val lp = window.attributes
                lp.screenBrightness = -1f
                window.attributes = lp
            }
        }
    }
    var selectedSub by remember(playable.videoId) { mutableStateOf<Pair<Int, Int>?>(null) }
    var showSpeed by remember(playable.videoId) { mutableStateOf(false) }
    var showSubtitles by remember(playable.videoId) { mutableStateOf(false) }
    val captionsOn = selectedSub != null

    val playerViewRef = remember(playable.videoId) { mutableStateOf<PlayerView?>(null) }
    var zoomFilled by remember(playable.videoId) { mutableStateOf(false) }
    val activePlayer = holder.player
    if (activePlayer == null) {
        // The same stream is playing in the full-screen player or its floating mini player;
        // show its poster here until that player is handed back instead of starting another.
        Box(
            Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black),
        ) {
            if (!playable.poster.isNullOrBlank()) {
                AsyncImage(
                    model = playable.poster,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
        }
        return
    }

    LaunchedEffect(holder, playable.videoId) {
        holder.onEnded = onEnded
    }
    LaunchedEffect(playable.videoId, holder) {
        while (true) {
            val player = holder.player
            if (player != null) {
                positionMs = player.currentPosition.coerceAtLeast(0L)
                durationMs = player.duration.coerceAtLeast(0L)
                playing = player.isPlaying
                buffering = player.playbackState == Player.STATE_BUFFERING
                playerViewRef.value?.keepScreenOn = player.isPlaying || buffering
            } else {
                // The stream is in the full-screen / floating mini player.
                playing = false
                buffering = false
                playerViewRef.value?.keepScreenOn = false
            }
            delay(250)
        }
    }
    // Fade the chrome out a few seconds after the last touch, while playing (official app does
    // the same while the progress line stays).
    LaunchedEffect(playing, controlsTouch, buffering, showSpeed) {
        if (playing && controlsVisible && !buffering && !showSpeed) {
            delay(3_000)
            if (holder.player?.isPlaying == true) controlsVisible = false
        }
    }
    LaunchedEffect(seekFlash) {
        if (seekFlash.first != 0L) {
            delay(650)
            seekFlash = 0L to 0L
        }
    }

    Box(
        Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black),
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                (android.view.LayoutInflater.from(ctx).inflate(com.nuvio.app.R.layout.player_view_texture, null) as PlayerView).apply {
                    // TextureView (layout attr), not SurfaceView: this surface used to churn on
                    // fullscreen/rotation transitions, and SurfaceView layer transactions race
                    // their destruction into a native crash on some devices.
                    // Keep the video's own aspect (letterbox/pillarbox) instead of stretching to fill.
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    player = activePlayer
                    playerViewRef.value = this
                    keepScreenOn = activePlayer.isPlaying || activePlayer.playbackState == Player.STATE_BUFFERING
                }
            },
            update = { view ->
                if (view.player !== holder.player) view.player = holder.player
            },
            onRelease = { view ->
                view.keepScreenOn = false
                view.player = null
                if (playerViewRef.value === view) playerViewRef.value = null
            },
        )
        Box(
            Modifier.fillMaxSize()
                .pointerInput(playable.videoId) {
                    // One arbiter for every touch gesture, like the official app: a second
                    // finger always means pinch and cancels tap/drag, so zooming can never
                    // double-tap seek or scrub by mistake. Single-finger drags lock to one
                    // axis after slop (horizontal scrubs; vertical is brightness left,
                    // volume right). Clean taps: double-tap seeks, single tap toggles the
                    // chrome once the double-tap window passes.
                    val audioManager = surfaceContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                    var lastTapUpAt = 0L
                    var lastTapX = 0f
                    var pendingToggle: kotlinx.coroutines.Job? = null
                    awaitPointerEventScope {
                        while (true) {
                            val downChange = awaitPointerEvent(PointerEventPass.Initial)
                                .changes.firstOrNull { it.pressed && !it.previousPressed } ?: continue
                            pendingToggle?.cancel()
                            val downId = downChange.id
                            val downPos = downChange.position
                            var prevPos = downPos
                            var totalX = 0f
                            var totalY = 0f
                            var dragMode = 0 // 1 = scrub, 2 = brightness/volume
                            var pinchSeen = false
                            var prevPinchDist = 0f
                            var zoomTotal = 1f
                            var lastZoomAt = 0L
                            var startPosition = 0L
                            var scrubTarget: Long? = null
                            var startBrightness = 0.5f
                            var startVolume = 0
                            var brightnessZone = downPos.x < size.width / 2f
                            var upAt = 0L
                            var released = false
                            while (!released) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val pressed = event.changes.filter { it.pressed }
                                if (pressed.any { it.id != downId }) pinchSeen = true
                                if (pinchSeen) {
                                    if (dragMode != 0) {
                                        dragMode = 0
                                        scrubTarget = null
                                        dragInfo = null
                                    }
                                    if (pressed.size >= 2) {
                                        val dist = (pressed[0].position - pressed[1].position).getDistance()
                                        if (prevPinchDist > 0f && dist > 0f) {
                                            val now = System.currentTimeMillis()
                                            if (now - lastZoomAt > 400L) zoomTotal = 1f
                                            lastZoomAt = now
                                            zoomTotal *= dist / prevPinchDist
                                            if (zoomTotal > 1.12f && !zoomFilled) {
                                                zoomFilled = true
                                                zoomTotal = 1f
                                                playerViewRef.value?.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                                                controlsTouch = System.currentTimeMillis()
                                            } else if (zoomTotal < 0.89f && zoomFilled) {
                                                zoomFilled = false
                                                zoomTotal = 1f
                                                playerViewRef.value?.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                                                controlsTouch = System.currentTimeMillis()
                                            }
                                        }
                                        prevPinchDist = dist
                                    }
                                    event.changes.forEach { it.consume() }
                                    if (pressed.isEmpty()) released = true
                                    continue
                                }
                                val change = event.changes.firstOrNull { it.id == downId } ?: break
                                if (!change.pressed) {
                                    upAt = change.uptimeMillis
                                    released = true
                                    break
                                }
                                val delta = change.position - prevPos
                                prevPos = change.position
                                if (dragMode == 0) {
                                    totalX += delta.x
                                    totalY += delta.y
                                    if (kotlin.math.hypot(totalX, totalY) > viewConfiguration.touchSlop) {
                                        dragMode = if (kotlin.math.abs(totalX) > kotlin.math.abs(totalY)) 1 else 2
                                        if (dragMode == 1) {
                                            startPosition = holder.player?.currentPosition?.coerceAtLeast(0L) ?: 0L
                                            scrubTarget = null
                                            controlsVisible = false
                                        } else {
                                            brightnessZone = downPos.x < size.width / 2f
                                            val lp = surfaceActivity?.window?.attributes
                                            startBrightness = lp?.screenBrightness?.takeIf { it >= 0f } ?: 0.5f
                                            startVolume = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
                                        }
                                    }
                                }
                                if (dragMode == 1) {
                                    change.consume()
                                    val dur = holder.player?.duration?.coerceAtLeast(0L) ?: 0L
                                    if (dur > 0L) {
                                        val target = (startPosition + (totalX / size.width * dur).toLong()).coerceIn(0L, dur)
                                        scrubTarget = target
                                        dragInfo = "${formatWatchTime(target)} / ${formatWatchTime(dur)}"
                                    }
                                } else if (dragMode == 2) {
                                    change.consume()
                                    val fraction = (-totalY / size.height).coerceIn(-1f, 1f)
                                    if (brightnessZone) {
                                        val value = (startBrightness + fraction).coerceIn(0.05f, 1f)
                                        surfaceActivity?.window?.let { window ->
                                            val lp = window.attributes
                                            lp.screenBrightness = value
                                            window.attributes = lp
                                        }
                                        dragInfo = "$brightnessLabel ${(value * 100).roundToInt()}%"
                                    } else if (audioManager != null) {
                                        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                                        val vol = (startVolume + fraction * max).roundToInt().coerceIn(0, max)
                                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, vol, 0)
                                        dragInfo = "$volumeLabel ${(vol * 100f / max).roundToInt()}%"
                                    }
                                }
                            }
                            when {
                                pinchSeen -> dragInfo = null
                                dragMode == 1 -> {
                                    scrubTarget?.let { target -> holder.player?.seekTo(target) }
                                    dragInfo = null
                                    controlsTouch = System.currentTimeMillis()
                                }
                                dragMode == 2 -> dragInfo = null
                                upAt > 0L && upAt - downChange.uptimeMillis < 300L -> {
                                    val isDouble = upAt - lastTapUpAt < 300L &&
                                        kotlin.math.abs(downPos.x - lastTapX) < size.width / 4f
                                    if (isDouble) {
                                        lastTapUpAt = 0L
                                        val delta = if (downPos.x < size.width / 2) -10_000L else 10_000L
                                        holder.player?.let { active ->
                                            active.seekTo((active.currentPosition + delta).coerceAtLeast(0L))
                                        }
                                        seekFlash = (if (delta < 0) -1L else 1L) to System.currentTimeMillis()
                                        controlsTouch = System.currentTimeMillis()
                                    } else {
                                        lastTapUpAt = upAt
                                        lastTapX = downPos.x
                                        pendingToggle = surfaceScope.launch {
                                            delay(300)
                                            controlsVisible = !controlsVisible
                                            controlsTouch = System.currentTimeMillis()
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
        )
        if (seekFlash.first != 0L) {
            val flashBack = seekFlash.first < 0
            Box(
                Modifier.align(if (flashBack) Alignment.CenterStart else Alignment.CenterEnd)
                    .padding(horizontal = 24.dp).size(72.dp).clip(CircleShape)
                    .background(Color(0x66000000)),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        if (flashBack) Icons.Filled.Replay10 else Icons.Filled.Forward10,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(28.dp),
                    )
                    Text(if (flashBack) "10s" else "10s", color = Color.White, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        if (buffering) {
            CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color.White)
        } else if (controlsVisible || !playing) {
            // The big center transport cluster the official app pops up: previous, play/pause, next
            // (double-tap still seeks ten seconds, as in Flow's gestures).
            Row(
                Modifier.align(Alignment.Center),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                if (onPreviousVideo != null) {
                    IconButton(onClick = {
                        onPreviousVideo()
                        controlsTouch = System.currentTimeMillis()
                    }) {
                        Icon(Icons.Filled.SkipPrevious, contentDescription = null, tint = Color.White, modifier = Modifier.size(40.dp))
                    }
                }
                Box(
                    Modifier.size(80.dp).clip(CircleShape)
                        .background(Color(0x99000000))
                        .clickable {
                            val transport = holder.player ?: return@clickable
                            if (transport.isPlaying) transport.pause() else transport.play()
                            playing = transport.isPlaying
                            controlsTouch = System.currentTimeMillis()
                            controlsVisible = true
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(56.dp),
                    )
                }
                if (onNextVideo != null) {
                    IconButton(onClick = {
                        onNextVideo()
                        controlsTouch = System.currentTimeMillis()
                    }) {
                        Icon(Icons.Filled.SkipNext, contentDescription = null, tint = Color.White, modifier = Modifier.size(40.dp))
                    }
                }
            }
        }
        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(Modifier.fillMaxSize()) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.align(Alignment.TopStart).padding(4.dp),
                ) {
                    Icon(
                        Icons.Filled.KeyboardArrowDown,
                        contentDescription = null,
                        tint = Color.White,
                    )
                }
                Row(
                    Modifier.align(Alignment.TopEnd).padding(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    // Only where casting exists (Google Cast or DLNA on the phone), like the full player.
                    com.nuvio.app.features.cast.CastHost.chooser?.let { openChooser ->
                        IconButton(onClick = {
                            controlsTouch = System.currentTimeMillis()
                            openChooser()
                        }) {
                            Icon(
                                if (castUi != null) Icons.Filled.CastConnected else Icons.Filled.Cast,
                                contentDescription = stringResource(Res.string.player_cast),
                                tint = Color.White,
                            )
                        }
                    }
                    Box {
                        IconButton(onClick = { showSpeed = true }) {
                            Icon(
                                Icons.Filled.Speed,
                                contentDescription = "${stringResource(Res.string.compose_player_speed)} ${formatPlaybackSpeedLabel(holder.speed)}",
                                tint = Color.White,
                            )
                        }
                        PlayerSpeedPopup(
                            visible = showSpeed,
                            currentSpeed = holder.speed,
                            onSpeedSelected = holder::changeSpeed,
                            onDismiss = { showSpeed = false },
                        )
                    }
                    IconButton(onClick = {
                        showSubtitles = true
                        controlsTouch = System.currentTimeMillis()
                    }) {
                        // Proper CC badge like the official app: bordered rectangle, filled white
                        // when captions are on, white outline on a dark plate when off.
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(if (captionsOn) Color.White else Color(0x99000000))
                                .border(1.5.dp, Color.White, RoundedCornerShape(5.dp))
                                .padding(horizontal = 5.dp, vertical = 2.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                "CC",
                                color = if (captionsOn) Color.Black else Color.White,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    IconButton(onClick = {
                        onQualityClick()
                        controlsTouch = System.currentTimeMillis()
                    }) {
                        Icon(Icons.Filled.Settings, contentDescription = null, tint = Color.White)
                    }
                }
                Row(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "${formatWatchTime(positionMs)} / ${formatWatchTime(durationMs)}",
                        color = Color.White,
                        style = MaterialTheme.typography.labelSmall,
                    )
                    if (durationMs > 0L) {
                        // Official scrubber, drawn to spec: 2dp bar in a 42dp touch strip,
                        // 12dp playhead (20dp while dragging), tap or drag to seek.
                        BoxWithConstraints(
                            Modifier.weight(1f).height(42.dp)
                                .padding(horizontal = 8.dp)
                                .pointerInput(playable.videoId, durationMs) {
                                    detectTapGestures { offset ->
                                        val fraction = (offset.x / size.width).coerceIn(0f, 1f)
                                        positionMs = (durationMs * fraction).toLong()
                                        holder.player?.seekTo(positionMs)
                                        controlsTouch = System.currentTimeMillis()
                                    }
                                }
                                .pointerInput(playable.videoId, durationMs) {
                                    detectDragGestures(
                                        onDragStart = { barDragging = true },
                                        onDragEnd = {
                                            barDragging = false
                                            holder.player?.seekTo(positionMs)
                                            controlsTouch = System.currentTimeMillis()
                                        },
                                        onDragCancel = { barDragging = false },
                                    ) { change, _ ->
                                        change.consume()
                                        val fraction = (change.position.x / size.width).coerceIn(0f, 1f)
                                        positionMs = (durationMs * fraction).toLong()
                                        controlsTouch = System.currentTimeMillis()
                                    }
                                },
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            val fraction = (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                            val barInnerWidth = maxWidth - 16.dp
                            Box(Modifier.fillMaxWidth().height(2.dp).background(Color(0x33FFFFFF))) {
                                Box(
                                    Modifier.fillMaxWidth(fraction).fillMaxHeight()
                                        .background(Color(0xFFFF0033)),
                                )
                                // Chapter segment gaps in the bar, like the official app.
                                chapters.drop(1).forEach { (_, startMs) ->
                                    val boundary = (startMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                                    Box(
                                        Modifier.offset(x = barInnerWidth * boundary)
                                            .width(2.dp).fillMaxHeight()
                                            .background(Color.Black),
                                    )
                                }
                            }
                            val thumbSize = if (barDragging) 20.dp else 12.dp
                            Box(
                                Modifier.offset(x = 8.dp + (maxWidth - 16.dp) * fraction - thumbSize / 2)
                                    .size(thumbSize)
                                    .clip(CircleShape).background(Color(0xFFFF0033)),
                            )
                        }
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                    IconButton(onClick = onFullscreen) {
                        Icon(
                            Icons.Filled.Fullscreen,
                            contentDescription = null,
                            tint = Color.White,
                        )
                    }
                }
                dragInfo?.let { info ->
                    Text(
                        info,
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.align(Alignment.TopCenter).padding(top = 52.dp)
                            .clip(RoundedCornerShape(6.dp)).background(Color(0x99000000))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
                if (chapters.isNotEmpty()) {
                    val currentChapter = chapters.lastOrNull { it.second <= positionMs }?.first
                    if (currentChapter != null) {
                        Text(
                            currentChapter,
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.align(Alignment.TopStart).padding(top = 52.dp, start = 12.dp)
                                .clip(RoundedCornerShape(6.dp)).background(Color(0x99000000)).padding(horizontal = 8.dp, vertical = 4.dp),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        holder.errorMessage?.let { message ->
            Box(
                Modifier.align(Alignment.Center).padding(16.dp).clip(RoundedCornerShape(8.dp))
                    .background(Color(0xCC000000)).padding(10.dp),
            ) {
                Text(message, color = Color.White, style = MaterialTheme.typography.bodyMedium)
            }
        }
        // The thin progress line stays even when the chrome hides, like the official app.
        if (durationMs > 0L) {
            Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(2.dp).background(Color(0x33FFFFFF)),
            ) {
                Box(
                    Modifier.fillMaxWidth((positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f))
                        .height(2.dp).background(Color(0xFFFF0033)),
                )
            }
        }
        // While casting, the Cast overlay covers the picture: the device's state and controls.
        castUi?.let { ui ->
            // Swallows touches so the faded player gestures underneath can't seek or zoom the phone's
            // paused picture while the overlay is up; the overlay's own buttons still get their taps.
            Box(
                Modifier.fillMaxSize().background(Color(0xF2000000))
                    .pointerInput(Unit) { detectTapGestures(onTap = {}, onDoubleTap = {}) },
            ) {
                // The inline surface is 16:9, shorter than the full overlay, so show the device
                // and the essentials here; the fullscreen button hands off to the full player.
                Column(
                    Modifier.align(Alignment.Center).padding(horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        stringResource(Res.string.player_cast_casting_to, ui.deviceName),
                        color = Color.White,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        playable.title,
                        color = WatchMuted,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    ui.message?.let {
                        Text(
                            it,
                            color = Color(0xFFFFB74D),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { com.nuvio.app.features.cast.CastHost.togglePlayback?.invoke() }) {
                            Icon(
                                if (ui.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = null,
                                tint = Color.White,
                            )
                        }
                        TextButton(onClick = { com.nuvio.app.features.cast.CastHost.stop?.invoke() }) {
                            Text(tr("Stop casting"), color = Color(0xFFFF6B6B))
                        }
                    }
                }
                IconButton(onClick = onFullscreen, modifier = Modifier.align(Alignment.BottomEnd)) {
                    Icon(Icons.Filled.Fullscreen, contentDescription = null, tint = Color.White)
                }
            }
        }
    }

    if (showSubtitles) {
        val groups = holder.player?.currentTracks?.groups.orEmpty()
        val textGroups = groups.mapIndexedNotNull { index, group ->
            if (group.type == C.TRACK_TYPE_TEXT) index to group else null
        }
        AlertDialog(
            onDismissRequest = { showSubtitles = false },
            title = { Text(stringResource(Res.string.youtube_watch_subtitles)) },
            text = {
                Column {
                    TextButton(onClick = {
                        holder.player?.let { active ->
                            active.trackSelectionParameters = active.trackSelectionParameters.buildUpon()
                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                                .build()
                        }
                        selectedSub = null
                        showSubtitles = false
                    }) {
                        Text(
                            (if (selectedSub == null) "✓ " else "") + stringResource(Res.string.youtube_watch_subtitles_off)
                        )
                    }
                    if (textGroups.isEmpty()) {
                        Text(stringResource(Res.string.youtube_watch_no_subtitles))
                    }
                    textGroups.forEach { (groupIndex, group) ->
                        for (trackIndex in 0 until group.length) {
                            val format = group.getTrackFormat(trackIndex)
                            val label = format.label?.takeIf { it.isNotBlank() }
                                ?: format.language?.takeIf { it.isNotBlank() }
                                ?: tr("Track {0}", trackIndex + 1)
                            val isSelected = selectedSub == (groupIndex to trackIndex)
                            TextButton(onClick = {
                                holder.player?.let { active ->
                                    active.trackSelectionParameters = active.trackSelectionParameters.buildUpon()
                                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                        .setOverrideForType(
                                            androidx.media3.common.TrackSelectionOverride(
                                                group.mediaTrackGroup,
                                                listOf(trackIndex),
                                            )
                                        )
                                        .build()
                                }
                                selectedSub = groupIndex to trackIndex
                                showSubtitles = false
                            }) {
                                Text((if (isSelected) "✓ " else "") + label)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSubtitles = false }) { Text(stringResource(Res.string.action_close)) }
            },
        )
    }
}

private fun formatWatchTime(ms: Long): String {
    val totalSeconds = (ms.coerceAtLeast(0L) / 1000L).toInt()
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds)
    else "%d:%02d".format(minutes, seconds)
}
