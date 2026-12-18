package com.nuvio.tv.youtube

import androidx.activity.compose.BackHandler
import com.nuvio.tv.ui.components.GlassBackdropLayer
import com.nuvio.tv.ui.components.rememberGlassBackdrop
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import coil3.compose.AsyncImage
import com.nuvio.tv.R
import com.nuvio.tv.music.mpx
import com.nuvio.tv.music.msp

/** Chapters, up next and comments are three tabs of one card; playlists and replies take the same card. */
private enum class PanelMode { CHAPTERS, HOME, COMMENTS, PLAYLISTS, REPLIES }

/** The card's fill: dark, a little see-through, with the frosted video showing faintly through it. */
private val SheetFill = Brush.verticalGradient(listOf(Color(0xE61A1A1F), Color(0xF20E0E11)))
private val SheetRim = Color(0x24FFFFFF)

private val Accent = Color(0xFFFF0033)

/** One row in the card's lists. */
private class PanelEntry(
    val title: String,
    val detail: String? = null,
    val titleLines: Int = 2,
    val thumbnail: String? = null,
    val extraDetail: String? = null,
    /** A time shown ahead of the title: a chapter's start. */
    val lead: String? = null,
    /** A small label on the picture: the video's length, or LIVE. */
    val badge: String? = null,
    /** Who wrote it, for a comment. */
    val author: String? = null,
    /** The chapter that is playing now. */
    val current: Boolean = false,
    /** Holding OK on the row, when it has something to do for that. */
    val onLongClick: (() -> Unit)? = null,
    val onClick: () -> Unit = {}
)

/**
 * The OneTube card over the player, as in the mockup: Chapters, Up next and Comments as tabs of one card
 * on the right, between the title and the controls, with the video still playing underneath.
 * The video's actions live in the player controls. Back goes up a level, then closes the card.
 */
@Composable
fun BoxScope.YouTubePlayerPanel(
    videoId: String,
    viewModel: YouTubePlayerViewModel,
    onClose: () -> Unit,
    onOpenChannel: (channelId: String, name: String) -> Unit,
    onPlayVideo: (YtItem) -> Unit = {},
    onSeekTo: (Long) -> Unit = {},
    /** Where the video is now, to mark the chapter that is playing. */
    positionMs: () -> Long = { 0L },
    /** Opened by the player's Chapters button. */
    startInChapters: Boolean = false,
    /** Opened by the player's Comments button: show the comments list first. */
    startInComments: Boolean = false,
    /** Opened by the player's Save to playlist button: show the playlists first. */
    startInPlaylists: Boolean = false
) {
    val state by viewModel.state.collectAsState()
    // Frosted copy of the video behind the card, taken once when it opens.
    val backdrop = rememberGlassBackdrop()
    val look = rememberOtLook()
    var mode by remember(videoId, startInChapters, startInComments, startInPlaylists) {
        mutableStateOf(
            when {
                startInComments -> PanelMode.COMMENTS
                startInPlaylists -> PanelMode.PLAYLISTS
                startInChapters -> PanelMode.CHAPTERS
                else -> PanelMode.HOME
            }
        )
    }
    // Where you were in the comments, so coming back from a comment's replies lands on it. Row 0 is the sort row.
    var commentsIndex by remember { mutableIntStateOf(1) }
    var replyingTo by remember { mutableStateOf<YtComment?>(null) }
    // After a tab is picked, the highlight stays on the tabs so Left and Right keep going.
    var headerStart by remember { mutableStateOf(false) }

    LaunchedEffect(videoId) {
        viewModel.load(videoId)
        if (startInComments) viewModel.loadComments()
        if (startInPlaylists) viewModel.loadPlaylists()
        viewModel.loadRelated()
    }
    // Stepping onto the Comments tab loads them the first time.
    LaunchedEffect(mode) {
        if (mode == PanelMode.COMMENTS && !startInComments && state.comments.isEmpty() && !state.commentsLoading) {
            viewModel.loadComments()
        }
    }
    // One Back press moves one level: replies → comments → closed.
    val goBack: () -> Unit = {
        when (mode) {
            PanelMode.REPLIES -> {
                viewModel.clearReplies()
                headerStart = false
                mode = PanelMode.COMMENTS
            }
            else -> onClose()
        }
    }
    BackHandler { goBack() }

    val shape = RoundedCornerShape(30.mpx)
    Box(
        Modifier
            .align(Alignment.TopEnd)
            // Right of the video, low on the screen, so the picture stays visible on the left and above.
            .padding(end = 96.mpx, top = 400.mpx, bottom = 80.mpx)
            .width(640.mpx)
            .fillMaxHeight()
            .otDepth(shape, elevation = 24.dp)
            .clip(shape)
            .background(SheetFill)
            .border(1.dp, SheetRim, shape)
            // Taking Back on the card itself, before the activity's back dispatcher, is what makes
            // one press move one level while the card has the remote.
            .onPreviewKeyEvent { e ->
                if (e.key != Key.Back && e.key != Key.Escape) return@onPreviewKeyEvent false
                // Move one level on the press, and swallow the release too so the activity's back
                // callback can't count the same press a second time.
                if (e.type == KeyEventType.KeyDown) goBack()
                true
            }
    ) {
        GlassBackdropLayer(backdrop)
        Column(
            Modifier
                .fillMaxSize()
                .padding(start = 30.mpx, end = 26.mpx, top = 26.mpx, bottom = 22.mpx)
        ) {
            val info = state.info
            val chapters = info?.chapters.orEmpty()
            val tabs = buildList {
                add(PanelMode.CHAPTERS)
                add(PanelMode.HOME)
                add(PanelMode.COMMENTS)
            }
            val onTabs = mode == PanelMode.CHAPTERS || mode == PanelMode.HOME || mode == PanelMode.COMMENTS

            // The heading for the levels that are not tabs.
            when (mode) {
                PanelMode.PLAYLISTS -> Text(
                    stringResource(R.string.onetube_save_to_playlist),
                    color = OtInk, fontSize = 30.msp, fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.padding(bottom = 12.mpx)
                )
                PanelMode.REPLIES -> {
                    Text(
                        stringResource(R.string.onetube_replies),
                        color = OtInk, fontSize = 30.msp, fontWeight = FontWeight.ExtraBold
                    )
                    replyingTo?.let {
                        Text(
                            "${it.author}: ${it.text}",
                            color = OtInk3, fontSize = 20.msp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(bottom = 12.mpx)
                        )
                    }
                }
                else -> Unit
            }

            val busy = when (mode) {
                PanelMode.CHAPTERS -> state.loading && info == null
                PanelMode.HOME -> state.relatedLoading && state.related.isEmpty()
                PanelMode.PLAYLISTS -> state.playlists == null
                PanelMode.COMMENTS -> state.commentsLoading && state.comments.isEmpty()
                PanelMode.REPLIES -> state.repliesLoading && state.replies.isEmpty()
            }
            if (busy) {
                Box(Modifier.fillMaxWidth().padding(16.mpx), Alignment.Center) { CircularProgressIndicator(color = Accent) }
            }

            val sortTop = stringResource(R.string.onetube_top)
            val sortNewest = stringResource(R.string.onetube_newest)
            val sortBy = stringResource(R.string.onetube_sort_by)
            val now = positionMs()
            val entries: List<PanelEntry> = when (mode) {
                PanelMode.CHAPTERS -> chapters.mapIndexed { i, (title, startMs) ->
                    val next = chapters.getOrNull(i + 1)?.second
                    PanelEntry(
                        title = title,
                        lead = formatChapterTime(startMs),
                        current = now >= startMs && (next == null || now < next)
                    ) {
                        onSeekTo(startMs)
                        onClose()
                    }
                }
                PanelMode.HOME -> state.related.map { item ->
                    if (item.kind == YtKind.CHANNEL) {
                        PanelEntry(
                            title = item.title,
                            detail = item.author ?: item.meta,
                            thumbnail = item.thumbnail,
                            badge = stringResource(R.string.onetube_channel_tag)
                        ) { item.channelId?.let { onOpenChannel(it, item.title) } }
                    } else {
                        PanelEntry(
                            title = item.title,
                            detail = listOfNotNull(item.author, item.meta?.takeIf { it.isNotBlank() }).joinToString("  ·  ")
                                .takeIf { it.isNotBlank() },
                            thumbnail = item.thumbnail,
                            badge = item.badge
                        ) { onPlayVideo(item) }
                    }
                }
                PanelMode.PLAYLISTS -> state.playlists.orEmpty().map { row ->
                    PanelEntry(if (row.contains) "${row.title}   ✓" else row.title) { viewModel.togglePlaylist(row) }
                }
                PanelMode.COMMENTS -> buildList {
                    // The Top / Newest choice is the first row; OK switches it.
                    add(
                        PanelEntry(
                            title = "$sortBy: ${if (state.commentsSort == 1) sortNewest else sortTop}",
                            titleLines = 1
                        ) {
                            commentsIndex = 1
                            viewModel.loadComments(newest = state.commentsSort != 1)
                        }
                    )
                    state.comments.forEach { c ->
                        add(
                            PanelEntry(
                                title = c.text,
                                author = c.author,
                                detail = listOfNotNull(
                                    "Liked  ✓".takeIf { c.liked },
                                    c.published, c.likes?.let { "$it likes" },
                                    c.replyCount?.let { if (c.replyKey == null) null else if (it.any { ch -> ch.isLetter() }) it else "$it replies" }
                                ).joinToString("  ·  "),
                                titleLines = 6,
                                // Hold OK to like a comment (or take the like back), the way SmartTube does.
                                onLongClick = { viewModel.toggleCommentLike(c) },
                                onClick = {
                                    // A comment with replies opens them; the list keeps its place for the way back.
                                    val key = c.replyKey
                                    if (key != null) {
                                        replyingTo = c
                                        headerStart = false
                                        mode = PanelMode.REPLIES
                                        viewModel.loadReplies(key)
                                    }
                                }
                            )
                        )
                    }
                }
                PanelMode.REPLIES -> state.replies.map { c ->
                    PanelEntry(
                        title = c.text,
                        author = c.author,
                        detail = listOfNotNull(c.published, c.likes?.let { "$it likes" }).joinToString("  ·  "),
                        titleLines = 6
                    )
                }
            }

            if (!busy && (entries.isEmpty() || (mode == PanelMode.COMMENTS && entries.size == 1))) {
                Text(
                    when (mode) {
                        PanelMode.CHAPTERS -> stringResource(R.string.onetube_video_no_chapters)
                        PanelMode.HOME -> if (state.relatedLoading) stringResource(R.string.onetube_loading_recommendations) else stringResource(R.string.onetube_no_recommendations)
                        PanelMode.PLAYLISTS -> stringResource(R.string.onetube_no_playlists)
                        PanelMode.COMMENTS -> stringResource(R.string.onetube_no_comments)
                        PanelMode.REPLIES -> stringResource(R.string.onetube_no_replies)
                    },
                    color = OtInk3, fontSize = 22.msp,
                    modifier = Modifier.padding(horizontal = 10.mpx, vertical = 8.mpx)
                )
            }

            // A fresh list for each level; the comments list starts where you left it.
            key(mode, chapters.isNotEmpty()) {
                NavigableList(
                    entries = entries,
                    look = look,
                    modifier = Modifier.weight(1f),
                    startAt = when (mode) {
                        PanelMode.COMMENTS -> commentsIndex
                        PanelMode.CHAPTERS -> entries.indexOfFirst { it.current }.coerceAtLeast(0)
                        else -> 0
                    },
                    startOnHeader = headerStart && onTabs,
                    onSelectedChange = { if (mode == PanelMode.COMMENTS) commentsIndex = it },
                    header = if (onTabs) {
                        { focused -> TabBar(tabs = tabs, current = mode, focused = focused, look = look) }
                    } else null,
                    onHeaderStep = { delta ->
                        val index = tabs.indexOf(mode)
                        val next = (index + delta).coerceIn(0, tabs.lastIndex)
                        if (next != index) {
                            headerStart = true
                            mode = tabs[next]
                        }
                    },
                    onNearEnd = {
                        when (mode) {
                            PanelMode.COMMENTS -> if (state.canLoadMoreComments) viewModel.loadMoreComments()
                            PanelMode.REPLIES -> if (state.canLoadMoreReplies) viewModel.loadMoreReplies()
                            else -> Unit
                        }
                    }
                )
            }

            state.message?.let {
                Text(it, color = Color(0xFFFFC107), fontSize = 20.msp, modifier = Modifier.padding(top = 6.mpx))
            }
            if (mode == PanelMode.COMMENTS && entries.size > 1) {
                Text(
                    if (state.signedIn) stringResource(R.string.onetube_hold_ok_like) else stringResource(R.string.onetube_sign_in_like_comments),
                    color = OtInk3, fontSize = 19.msp,
                    modifier = Modifier.padding(top = 6.mpx)
                )
            }
        }
    }
}

/**
 * A small hint above the bottom of the screen that Down opens the up-next card: a soft pill with a
 * chevron that drifts down and back.
 */
@Composable
fun OtDownHint(modifier: Modifier = Modifier) {
    val transition = androidx.compose.animation.core.rememberInfiniteTransition(label = "down-hint")
    val drift by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            animation = androidx.compose.animation.core.tween(900, easing = androidx.compose.animation.core.FastOutSlowInEasing),
            repeatMode = androidx.compose.animation.core.RepeatMode.Reverse
        ),
        label = "down-hint-drift"
    )
    Row(
        modifier
            .clip(CircleShape)
            .background(Color(0x73000000))
            .border(1.dp, Color(0x2EFFFFFF), CircleShape)
            .padding(start = 22.mpx, end = 14.mpx, top = 8.mpx, bottom = 8.mpx),
        horizontalArrangement = Arrangement.spacedBy(10.mpx),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            stringResource(R.string.onetube_up_next),
            color = OtInk,
            fontSize = 22.msp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
        androidx.compose.material3.Icon(
            imageVector = Icons.Default.KeyboardArrowDown,
            contentDescription = null,
            tint = OtInk,
            modifier = Modifier
                .size(38.mpx)
                .graphicsLayer { translationY = drift * 5.dp.toPx() }
        )
    }
}

/**
 * The tabs along the top of the card. The tab you are on is a soft lit pill, so it reads as "here" without
 * looking like the highlight; only when the highlight is on the tabs does it turn solid, grow and get a ring.
 */
@Composable
private fun TabBar(tabs: List<PanelMode>, current: PanelMode, focused: Boolean, look: OtLook) {
    Row(
        Modifier.fillMaxWidth().padding(bottom = 14.mpx),
        horizontalArrangement = Arrangement.spacedBy(10.mpx)
    ) {
        tabs.forEach { tab ->
            val isCurrent = tab == current
            val lit = focused && isCurrent
            Box(
                Modifier
                    .height(54.mpx)
                    .graphicsLayer {
                        val scale = if (lit) 1.08f else 1f
                        scaleX = scale
                        scaleY = scale
                    }
                    .clip(CircleShape)
                    .background(
                        when {
                            lit -> look.focusFill
                            isCurrent -> Color(0x47FFFFFF)
                            else -> OtSoft
                        }
                    )
                    .then(if (lit) Modifier.border(3.dp, Color.White.copy(alpha = 0.9f), CircleShape) else Modifier)
                    .padding(horizontal = 24.mpx),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    when (tab) {
                        PanelMode.CHAPTERS -> stringResource(R.string.onetube_chapters)
                        PanelMode.HOME -> stringResource(R.string.onetube_up_next)
                        else -> stringResource(R.string.onetube_comments)
                    },
                    color = if (lit) look.focusInk else OtInk,
                    fontSize = 24.msp,
                    fontWeight = if (isCurrent) FontWeight.ExtraBold else FontWeight.SemiBold,
                    maxLines = 1
                )
            }
        }
    }
}

private fun formatChapterTime(timeMs: Long): String {
    val totalSeconds = (timeMs / 1000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) "%d:%02d:%02d".format(hours, minutes, seconds)
    else "%d:%02d".format(minutes, seconds)
}

/**
 * A list that handles the remote itself. Up and Down move a highlight and scroll it into view, OK presses
 * the highlighted row, and Left and Right do nothing. Focus never leaves the list, so scrolling a long list
 * can't drop you back onto the player's controls; Back is how you leave.
 *
 * With a [header], Up from the first row moves onto it; there, Left and Right call [onHeaderStep] and Down
 * goes back to the list.
 */
@Composable
private fun NavigableList(
    entries: List<PanelEntry>,
    look: OtLook,
    modifier: Modifier = Modifier,
    startAt: Int = 0,
    startOnHeader: Boolean = false,
    onSelectedChange: (Int) -> Unit = {},
    header: (@Composable (focused: Boolean) -> Unit)? = null,
    onHeaderStep: (Int) -> Unit = {},
    onNearEnd: () -> Unit = {}
) {
    val listState = rememberLazyListState()
    val focus = remember { FocusRequester() }
    var selected by remember { mutableIntStateOf(startAt.coerceAtLeast(0)) }
    var onHeader by remember { mutableStateOf(startOnHeader && header != null) }
    // OK is held down on a row (and whether that already counted as a long press).
    var pressed by remember { mutableStateOf(false) }
    var longFired by remember { mutableStateOf(false) }

    // This list keeps the remote for as long as it's showing.
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    // A list that gets shorter can't leave the highlight past its end.
    LaunchedEffect(entries.size) {
        if (selected > entries.lastIndex) selected = entries.lastIndex.coerceAtLeast(0)
    }
    LaunchedEffect(selected) { onSelectedChange(selected) }
    // Bring the highlighted row into view, only when it isn't already fully visible.
    LaunchedEffect(selected, entries.size) {
        if (entries.isEmpty()) return@LaunchedEffect
        val info = listState.layoutInfo
        val row = info.visibleItemsInfo.firstOrNull { it.index == selected }
        val fullyVisible = row != null && row.offset >= 0 && row.offset + row.size <= info.viewportEndOffset
        if (!fullyVisible) listState.animateScrollToItem(selected)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .focusRequester(focus)
            .focusable()
            .onPreviewKeyEvent { e ->
                // OK presses the row when it's let go; holding it (long press) does the row's other action, if
                // it has one. A release with no press seen here (the press opened this list) is ignored.
                if (e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter) {
                    if (e.type == KeyEventType.KeyDown) {
                        if (e.nativeKeyEvent.repeatCount == 0) {
                            pressed = true
                            longFired = false
                        } else if (pressed && !longFired && !onHeader) {
                            entries.getOrNull(selected)?.onLongClick?.let { onLong ->
                                longFired = true
                                onLong()
                            }
                        }
                    } else if (e.type == KeyEventType.KeyUp) {
                        if (pressed && !longFired && !onHeader) entries.getOrNull(selected)?.onClick?.invoke()
                        pressed = false
                        longFired = false
                    }
                    return@onPreviewKeyEvent true
                }
                val handled = when (e.key) {
                    Key.DirectionDown, Key.DirectionUp, Key.DirectionLeft, Key.DirectionRight -> true
                    else -> false
                }
                if (handled && e.type == KeyEventType.KeyDown) {
                    when (e.key) {
                        Key.DirectionDown -> {
                            if (onHeader) {
                                onHeader = false
                            } else {
                                if (selected < entries.lastIndex) selected += 1
                                if (selected >= entries.lastIndex - 2) onNearEnd()
                            }
                        }
                        Key.DirectionUp -> {
                            if (!onHeader) {
                                if (selected > 0) selected -= 1 else if (header != null) onHeader = true
                            }
                        }
                        Key.DirectionLeft -> if (onHeader) onHeaderStep(-1)
                        Key.DirectionRight -> if (onHeader) onHeaderStep(1)
                        else -> Unit
                    }
                }
                handled
            }
    ) {
        header?.invoke(onHeader)
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 8.mpx, vertical = 6.mpx)
        ) {
            itemsIndexed(entries) { index, entry ->
                val isSelected = index == selected && !onHeader
                val rowShape = RoundedCornerShape(20.mpx)
                val ink = if (isSelected) look.focusInk else OtInk
                val quiet = if (isSelected) look.focusInk.copy(alpha = 0.64f) else Color.White.copy(alpha = 0.62f)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(bottom = 6.mpx)
                        // The focused row grows a little, as in the mockup.
                        .graphicsLayer {
                            val scale = if (isSelected) 1.02f else 1f
                            scaleX = scale
                            scaleY = scale
                        }
                        .clip(rowShape)
                        .background(
                            when {
                                isSelected -> look.focusFill
                                entry.current -> Color(0x1AFFFFFF)
                                else -> Color.Transparent
                            }
                        )
                        .padding(10.mpx),
                    horizontalArrangement = Arrangement.spacedBy(18.mpx),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (entry.lead != null) {
                        Text(
                            entry.lead,
                            color = if (isSelected) look.focusInk else OtInk2,
                            fontSize = 24.msp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            modifier = Modifier.widthIn(min = 80.mpx)
                        )
                    }
                    if (!entry.thumbnail.isNullOrBlank()) {
                        Box(
                            Modifier
                                .width(216.mpx)
                                .aspectRatio(16f / 9f)
                                .clip(RoundedCornerShape(12.mpx))
                                .background(Color(0xFF1C1F25))
                        ) {
                            AsyncImage(
                                model = entry.thumbnail,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                            if (!entry.badge.isNullOrBlank()) {
                                Text(
                                    entry.badge,
                                    color = Color.White,
                                    fontSize = 17.msp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(6.mpx)
                                        .clip(RoundedCornerShape(6.mpx))
                                        .background(Color.Black.copy(alpha = 0.78f))
                                        .padding(horizontal = 7.mpx, vertical = 2.mpx)
                                )
                            }
                        }
                    }
                    if (entry.author != null) {
                        OtAvatar(entry.author, 52.mpx)
                    }
                    Column(Modifier.weight(1f)) {
                        if (entry.author != null) {
                            Text(
                                entry.author,
                                color = ink,
                                fontSize = 22.msp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            entry.title,
                            color = ink,
                            fontSize = if (entry.author != null) 23.msp else 24.msp,
                            fontWeight = if (entry.author != null) FontWeight.Normal else FontWeight.SemiBold,
                            maxLines = entry.titleLines,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!entry.detail.isNullOrBlank()) {
                            Text(
                                entry.detail,
                                color = quiet,
                                fontSize = 20.msp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 4.mpx)
                            )
                        }
                        if (!entry.extraDetail.isNullOrBlank()) {
                            Text(entry.extraDetail, color = quiet, fontSize = 19.msp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}
