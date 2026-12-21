package com.nuvio.app.youtube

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
import androidx.compose.material.icons.filled.FullscreenExit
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
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil3.compose.AsyncImage
import com.nuvio.app.features.youtube.WatchFullscreenState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.material.icons.filled.Speed
import com.nuvio.app.features.player.PlaybackSpeedRange
import com.nuvio.app.features.player.PlayerSpeedPopup
import com.nuvio.app.features.player.formatPlaybackSpeedLabel
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.compose_player_speed
import nuvio.composeapp.generated.resources.action_close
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
 * Tapping a video in the feed lands here instead of straight in the fullscreen player; the
 * fullscreen button expands this same player in place (it never pauses) and locks to landscape.
 */
@Composable
internal fun YouTubeWatchPage(
    playable: YtPlayable,
    queue: List<YtItem>,
    holder: WatchPlayerHolder,
    feedVm: YouTubeViewModel,
    onClose: () -> Unit,
    onSwitchVideo: (YtItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current.applicationContext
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
    var playerFullscreen by remember { mutableStateOf(false) }
    var autoEnteredFullscreen by remember { mutableStateOf(false) }

    // While the watch page is inline the phone is held portrait: turning it landscape goes to
    // the player's fullscreen (immersive, landscape-locked) instead of rotating the whole app.
    // Turning back to portrait leaves fullscreen, as in the official app.
    val activityContext = LocalContext.current
    val activity = remember(activityContext) { activityContext.findActivity() }
    DisposableEffect(activity, playerFullscreen) {
        if (!playerFullscreen) {
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            onDispose { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
        } else {
            onDispose { }
        }
    }
    DisposableEffect(activity) {
        val listener = object : OrientationEventListener(context, SensorManager.SENSOR_DELAY_NORMAL) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation == ORIENTATION_UNKNOWN) return
                val landscape = orientation in 60..120 || orientation in 240..300
                val portrait = orientation in 0..40 || orientation in 320..359
                if (!playerFullscreen && landscape) {
                    autoEnteredFullscreen = true
                    playerFullscreen = true
                } else if (playerFullscreen && autoEnteredFullscreen && portrait) {
                    autoEnteredFullscreen = false
                    playerFullscreen = false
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
            if (player.isPlaying) {
                YouTubeProgress.record(context, playable.videoId, player.currentPosition, player.duration.coerceAtLeast(0L))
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
                positionMs = holder.player.currentPosition.coerceAtLeast(0L),
                live = castLive,
            ),
        ) == true
        if (!sent) com.nuvio.app.features.cast.CastHost.stop?.invoke()
    }
    LaunchedEffect(casting, playable.videoId) { if (casting) holder.player.pause() }
    var wasCasting by remember { mutableStateOf(false) }
    LaunchedEffect(casting) {
        if (!casting && wasCasting) {
            val back = com.nuvio.app.features.cast.CastHost.lastPositionMs
            if (!castLive && back > 0L) holder.player.seekTo(back)
            holder.player.play()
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

    if (playerFullscreen) {
        WatchFullscreen(
            holder = holder,
            playable = playable,
            chapters = info?.chapters.orEmpty(),
            onEnded = advanceOnEnd,
            onExit = { playerFullscreen = false },
            onQualityClick = { showQuality = true },
            onPreviousVideo = previousItem?.let { item -> { onSwitchVideo(item) } },
            onNextVideo = nextItem?.let { item -> { onSwitchVideo(item) } },
        )
    } else {
    // The player is pinned above the scrolling column, like the official app in portrait:
    // title, actions, comments and up-next scroll underneath it; it never scrolls away.
    Column(modifier.fillMaxSize().background(WatchBlack)) {
        WatchPlayerSurface(
            holder = holder,
            playable = playable,
            chapters = info?.chapters.orEmpty(),
            onEnded = advanceOnEnd,
            onFullscreen = {
                autoEnteredFullscreen = false
                playerFullscreen = true
            },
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
                                        .clickable { holder.player.seekTo(startMs) }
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

    // Back from a nested origin (e.g. system back while lists are here is handled by BackHandler above).
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, holder, playable.videoId) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && !playerFullscreen) {
                val saved = YouTubeProgress.localState(context, playable.videoId)?.first ?: 0L
                if (saved > holder.player.currentPosition + 15_000L) holder.player.seekTo(saved)
                holder.player.play()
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
private fun WatchFullscreen(
    holder: WatchPlayerHolder,
    playable: YtPlayable,
    chapters: List<Pair<String, Long>>,
    onEnded: () -> Unit = {},
    onExit: () -> Unit,
    onQualityClick: () -> Unit,
    onPreviousVideo: (() -> Unit)? = null,
    onNextVideo: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    DisposableEffect(activity) {
        WatchFullscreenState.active.value = true
        val window = activity?.window
        android.util.Log.i("WatchFullscreen", "activity=${activity?.javaClass?.simpleName} window=${window != null}")
        val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        val previousOrientation = activity?.requestedOrientation
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            window?.decorView?.windowInsetsController?.hide(android.view.WindowInsets.Type.systemBars())
        }
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose {
            WatchFullscreenState.active.value = false
            activity?.requestedOrientation = previousOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            controller?.show(WindowInsetsCompat.Type.systemBars())
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                window?.decorView?.windowInsetsController?.show(android.view.WindowInsets.Type.systemBars())
            }
            WindowCompat.setDecorFitsSystemWindows(window ?: return@onDispose, true)
        }
    }
    BackHandler { onExit() }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        WatchPlayerSurface(
            holder = holder,
            playable = playable,
            chapters = chapters,
            onEnded = onEnded,
            onFullscreen = onExit,
            onClose = onExit,
            onQualityClick = onQualityClick,
            onPreviousVideo = onPreviousVideo,
            onNextVideo = onNextVideo,
            fullscreen = true,
        )
    }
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
    val heights = remember(holder) {
        holder.player.currentTracks.groups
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
                    holder.player.trackSelectionParameters = holder.player.trackSelectionParameters.buildUpon()
                        .setMaxVideoSize(Int.MAX_VALUE, Int.MAX_VALUE).build()
                    onDismiss()
                }) { Text(stringResource(Res.string.youtube_watch_quality) + " (Auto)") }
                heights.forEach { h ->
                    TextButton(onClick = {
                        holder.player.trackSelectionParameters = holder.player.trackSelectionParameters.buildUpon()
                            .setMaxVideoSize(Int.MAX_VALUE, h).build()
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

/** The watch page's own player: one ExoPlayer for the page, released with it. */
internal class WatchPlayerHolder(context: android.content.Context) {
    private val appContext = context.applicationContext
    val player: ExoPlayer = ExoPlayer.Builder(appContext).build()
    var speed by mutableStateOf(PlaybackSpeedRange.Video.clamp(YouTubeSettings.playbackSpeed(appContext)))
        private set

    fun changeSpeed(value: Float) {
        speed = PlaybackSpeedRange.Video.clamp(value)
        player.playbackParameters = PlaybackParameters(speed)
        YouTubeSettings.setPlaybackSpeed(appContext, speed)
    }

    var onEnded: (() -> Unit)? = null
    var errorMessage by mutableStateOf<String?>(null)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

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
                val savedPosition = player.currentPosition.coerceAtLeast(0L)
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
                        play(fresh, startAtMs = resumeAt)
                    }
                }
                return
            }
            errorMessage = oneTubeErrorMessage(error.message ?: error.errorCodeName, videoId)
        }
    }

    init {
        player.addListener(listener)
    }

    private var loadedVideoId: String? = null

    fun play(playable: YtPlayable, startAtMs: Long? = null) {
        // Reopening the same video (miniplayer expand) resumes in place instead of restarting.
        if (startAtMs == null && playable.videoId == loadedVideoId && player.playbackState != Player.STATE_IDLE) {
            player.playWhenReady = true
            return
        }
        loadedVideoId = playable.videoId
        speed = PlaybackSpeedRange.Video.clamp(YouTubeSettings.playbackSpeed(appContext))
        player.playbackParameters = PlaybackParameters(speed)
        errorMessage = null
        player.setMediaItem(MediaItem.fromUri(playable.url))
        val startMs = startAtMs ?: playable.startPositionMs
        if (startMs > 0L) player.seekTo(startMs)
        player.prepare()
        player.playWhenReady = true
    }

    /** Stops playback and forgets the video (miniplayer dismissed). The player stays reusable. */
    fun stop() {
        player.stop()
        player.clearMediaItems()
        loadedVideoId = null
    }

    fun release() {
        scope.cancel()
        player.removeListener(listener)
        player.release()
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
    var playing by remember(playable.videoId) { mutableStateOf(holder.player.isPlaying) }
    var progress by remember(playable.videoId) { mutableStateOf(0f) }
    var pipOffsetX by remember { mutableStateOf(12.dp) }
    var pipOffsetY by remember { mutableStateOf(76.dp) }
    var pipWidth by remember { mutableStateOf(300.dp) }
    val pipDensity = androidx.compose.ui.platform.LocalDensity.current
    val pipHeight = pipWidth * 9f / 16f + 44.dp
    pipWidth = pipWidth.coerceIn(200.dp, minOf(520.dp, (maxWidth - 16.dp).coerceAtLeast(200.dp)))
    pipOffsetX = pipOffsetX.coerceIn(0.dp, (maxWidth - pipWidth).coerceAtLeast(0.dp))
    pipOffsetY = pipOffsetY.coerceIn(0.dp, (maxHeight - pipHeight).coerceAtLeast(0.dp))
    LaunchedEffect(playable.videoId) {
        while (true) {
            val player = holder.player
            playing = player.isPlaying
            val duration = player.duration.coerceAtLeast(1L)
            progress = (player.currentPosition.toFloat() / duration).coerceIn(0f, 1f)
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
                            player = holder.player
                        }
                    },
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
                    if (holder.player.isPlaying) holder.player.pause() else holder.player.play()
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
 * The inline/fullscreen player surface. Single tap toggles the chrome (which also fades out on
 * its own while playing), double-tap seeks ten seconds with a flash, and the thin red progress
 * line stays at the bottom edge even when the chrome is hidden — like the official app.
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
    fullscreen: Boolean = false,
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

    LaunchedEffect(holder, playable.videoId) {
        holder.onEnded = onEnded
    }
    LaunchedEffect(playable.videoId, holder) {
        while (true) {
            val player = holder.player
            positionMs = player.currentPosition.coerceAtLeast(0L)
            durationMs = player.duration.coerceAtLeast(0L)
            playing = player.isPlaying
            buffering = player.playbackState == Player.STATE_BUFFERING
            delay(250)
        }
    }
    // Fade the chrome out a few seconds after the last touch, while playing (official app does
    // the same in portrait and fullscreen; the progress line stays).
    LaunchedEffect(playing, controlsTouch, buffering, showSpeed) {
        if (playing && controlsVisible && !buffering && !showSpeed) {
            delay(3_000)
            if (holder.player.isPlaying) controlsVisible = false
        }
    }
    LaunchedEffect(seekFlash) {
        if (seekFlash.first != 0L) {
            delay(650)
            seekFlash = 0L to 0L
        }
    }

    val playerViewRef = remember(playable.videoId) { mutableStateOf<PlayerView?>(null) }
    var zoomFilled by remember(playable.videoId) { mutableStateOf(false) }

    Box(
        if (fullscreen) Modifier.fillMaxSize().background(Color.Black)
        else Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black),
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                (android.view.LayoutInflater.from(ctx).inflate(com.nuvio.app.R.layout.player_view_texture, null) as PlayerView).apply {
                    // TextureView (layout attr), not SurfaceView: this surface churns on
                    // fullscreen/rotation transitions, and SurfaceView layer transactions race
                    // their destruction into a native crash on some devices.
                    // Keep the video's own aspect (letterbox/pillarbox) instead of stretching to fill.
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    player = holder.player
                    playerViewRef.value = this
                }
            },
            onRelease = { view ->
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
                                            startPosition = holder.player.currentPosition.coerceAtLeast(0L)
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
                                    val dur = holder.player.duration.coerceAtLeast(0L)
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
                                    scrubTarget?.let { holder.player.seekTo(it) }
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
                                        holder.player.seekTo((holder.player.currentPosition + delta).coerceAtLeast(0L))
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
                            if (holder.player.isPlaying) holder.player.pause() else holder.player.play()
                            playing = holder.player.isPlaying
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
                        if (fullscreen) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowDown,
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
                                        holder.player.seekTo(positionMs)
                                        controlsTouch = System.currentTimeMillis()
                                    }
                                }
                                .pointerInput(playable.videoId, durationMs) {
                                    detectDragGestures(
                                        onDragStart = { barDragging = true },
                                        onDragEnd = {
                                            barDragging = false
                                            holder.player.seekTo(positionMs)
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
                            if (fullscreen) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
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
            val castLive = oneTubeVideoIdFromSourceUrl(playable.url) == null
            // Swallows touches so the faded player gestures underneath can't seek or zoom the phone's
            // paused picture while the overlay is up; the overlay's own buttons still get their taps.
            Box(
                Modifier.fillMaxSize().background(Color(0xF2000000))
                    .pointerInput(Unit) { detectTapGestures(onTap = {}, onDoubleTap = {}) },
            ) {
                if (fullscreen) {
                    com.nuvio.app.features.cast.CastOverlay(
                        ui = ui,
                        title = playable.title,
                        live = castLive,
                    )
                } else {
                    // The inline surface is 16:9, shorter than the full overlay, so show the device
                    // and the essentials here; the fullscreen button opens the rest.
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
                                Text("Stop casting", color = Color(0xFFFF6B6B))
                            }
                        }
                    }
                    IconButton(onClick = onFullscreen, modifier = Modifier.align(Alignment.BottomEnd)) {
                        Icon(Icons.Filled.Fullscreen, contentDescription = null, tint = Color.White)
                    }
                }
            }
        }
    }

    if (showSubtitles) {
        val groups = holder.player.currentTracks.groups
        val textGroups = groups.mapIndexedNotNull { index, group ->
            if (group.type == C.TRACK_TYPE_TEXT) index to group else null
        }
        AlertDialog(
            onDismissRequest = { showSubtitles = false },
            title = { Text(stringResource(Res.string.youtube_watch_subtitles)) },
            text = {
                Column {
                    TextButton(onClick = {
                        holder.player.trackSelectionParameters = holder.player.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                            .build()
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
                                ?: "Track ${trackIndex + 1}"
                            val isSelected = selectedSub == (groupIndex to trackIndex)
                            TextButton(onClick = {
                                holder.player.trackSelectionParameters = holder.player.trackSelectionParameters.buildUpon()
                                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                    .setOverrideForType(
                                        androidx.media3.common.TrackSelectionOverride(
                                            group.mediaTrackGroup,
                                            listOf(trackIndex),
                                        )
                                    )
                                    .build()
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
