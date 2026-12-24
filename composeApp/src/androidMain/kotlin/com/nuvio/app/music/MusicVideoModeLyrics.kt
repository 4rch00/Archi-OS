package com.nuvio.app.music

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.music.engine.data.lyrics.LyricAlignment
import com.nuvio.app.music.engine.data.lyrics.LyricLine
import kotlinx.coroutines.delay
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.music_videolyrics_instrumental
import nuvio.composeapp.generated.resources.music_videolyrics_seek
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

// a gap at least this long between sung lines is an instrumental break: it gets dots, as on the lyrics page
internal const val VideoLyricsMinGapMs = 4_000L

private const val VideoLyricsDotCount = 3
private const val VideoLyricsDotFadeFraction = 0.55f
private val VideoLyricsDotSize = 9.dp
private val VideoLyricsDotGap = 7.dp
private val VideoLyricsBreakRowHeight = 28.dp

// the bottom line: sits above the seek bar, lifts when the controls are up, and is kept off the pane's edge
private val VideoLyricsBottomPad = 28.dp
private val VideoLyricsBottomStart = 12.dp
private val VideoLyricsBottomEnd = 18.dp
private const val VideoLyricsBottomWidth = 0.8f
private val VideoLyricsControlsLift = 54.dp
private const val VideoLyricsControlsDim = 0.55f

// the soft shade under the bottom line, rising from its corner
private const val VideoLyricsShadeWidth = 0.62f
private const val VideoLyricsShadeHeight = 0.5f
private const val VideoLyricsShadeAlpha = 0.38f

private const val VideoLyricsLineChangeMs = 520

// the pane: the sung line rests this far down the list, and the list follows again this long after a drag
private const val VideoLyricsPaneRestFraction = 0.2f
private val VideoLyricsPaneRestMin = 56.dp
private const val VideoLyricsFollowResumeMs = 3_500L
private val VideoLyricsFadeDp = 40.dp
private const val VideoLyricsPaneActiveSp = 26f
private const val VideoLyricsPaneLineSp = 19f
private const val VideoLyricsPastAlpha = 0.4f
private const val VideoLyricsUpcomingAlpha = 0.55f
private const val VideoLyricsDimmedSweepAlpha = 0.42f

// the sung line's place in the song: a line, an instrumental break after one, or nothing to show
internal sealed interface VideoLyricsSlot {
    data object None : VideoLyricsSlot
    data class Line(val index: Int) : VideoLyricsSlot
    data class Break(val gap: VideoLyricsGap) : VideoLyricsSlot
}

// an instrumental break: it follows the sounding line [afterIndex] (-1 for the intro) and runs from [startMs] to [endMs]
internal data class VideoLyricsGap(val afterIndex: Int, val startMs: Long, val endMs: Long)

// what the pane lists: a sung line, or a break's dots, in song order
internal sealed interface VideoLyricsRow {
    val key: String

    data class Line(val index: Int) : VideoLyricsRow {
        override val key: String get() = "line$index"
    }

    data class Break(val gap: VideoLyricsGap) : VideoLyricsRow {
        override val key: String get() = "break${gap.afterIndex}"
    }
}

// how a pane line is drawn: the one being sung, one already sung (or passed), or one still to come
internal enum class VideoLyricsLineState { ACTIVE, PAST, UPCOMING }

/**
 * The instrumental breaks in [lines]. Blank lines are the LRC marks for a break and are not drawn themselves. A break
 * is only found where the song says where a line stops (a word timing or a stated end) or where a blank line marks it;
 * a line-synced line with no stated end is not assumed to run on to the next one.
 */
internal fun videoLyricsGaps(lines: List<LyricLine>): List<VideoLyricsGap> {
    val sounding = lines.indices.filter { !lines[it].isGap }
    if (sounding.isEmpty()) return emptyList()
    val gaps = ArrayList<VideoLyricsGap>()
    val first = sounding.first()
    if (lines[first].timeMs >= VideoLyricsMinGapMs) {
        gaps += VideoLyricsGap(afterIndex = -1, startMs = 0L, endMs = lines[first].timeMs)
    }
    for (k in 0 until sounding.lastIndex) {
        val i = sounding[k]
        val j = sounding[k + 1]
        val start: Long = when {
            // a blank line between the two stamps when the break begins
            j > i + 1 -> lines[i + 1].timeMs
            lines[i].hasKnownEnd -> lines[i].endMs
            else -> continue
        }
        if (lines[j].timeMs - start >= VideoLyricsMinGapMs) {
            gaps += VideoLyricsGap(afterIndex = i, startMs = start, endMs = lines[j].timeMs)
        }
    }
    return gaps
}

/** What the bottom line shows at [positionMs]: the sung line, or the break it is in, or nothing. */
internal fun videoLyricsSlot(lines: List<LyricLine>, gaps: List<VideoLyricsGap>, positionMs: Long): VideoLyricsSlot {
    val first = lines.indexOfFirst { !it.isGap }
    if (first < 0) return VideoLyricsSlot.None
    val at = lines.indexOfLast { it.timeMs <= positionMs }
    val current = if (at < 0) -1 else lines.subList(0, at + 1).indexOfLast { !it.isGap }
    gaps.firstOrNull { it.afterIndex == current && positionMs >= it.startMs && positionMs < it.endMs }
        ?.let { return VideoLyricsSlot.Break(it) }
    return VideoLyricsSlot.Line(if (current < 0) first else current)
}

/**
 * The line the pane rests on at [positionMs]: the last sounding line that has started, or the first one before the song
 * has started. A line still running into the one after it keeps the rest, as the lyrics page does. -1 for no lines.
 */
internal fun videoLyricsAnchor(lines: List<LyricLine>, positionMs: Long): Int {
    val first = lines.indexOfFirst { !it.isGap }
    if (first < 0) return -1
    val at = lines.indexOfLast { it.timeMs <= positionMs }
    val started = if (at < 0) -1 else lines.subList(0, at + 1).indexOfLast { !it.isGap }
    var anchor = if (started < 0) first else started
    while (true) {
        val previous = lines.subList(0, anchor).indexOfLast { !it.isGap }
        if (previous < 0 || !lines[previous].hasKnownEnd || lines[previous].endMs <= positionMs) break
        anchor = previous
    }
    return anchor
}

/**
 * How much of [line] has been sung at [positionMs], 0..1, or null when nothing says how it is sung. Word timings drive
 * it word by word; a provider's stated line end drives it across the line. With neither, null: the line then lights
 * as one piece instead of sweeping over a made-up timing.
 */
internal fun videoLyricsSweep(line: LyricLine, positionMs: Long): Float? {
    if (line.isGap || line.text.isEmpty()) return null
    if (line.isWordSynced) {
        return (line.revealedChars(positionMs) / line.text.length).coerceIn(0f, 1f)
    }
    val until = line.sungUntilMs ?: return null
    val span = (until - line.timeMs).coerceAtLeast(1L)
    return ((positionMs - line.timeMs).toFloat() / span).coerceIn(0f, 1f)
}

/** How far through [gap] the song is at [positionMs], 0..1. */
internal fun videoLyricsBreakProgress(gap: VideoLyricsGap, positionMs: Long): Float {
    val span = (gap.endMs - gap.startMs).coerceAtLeast(1L)
    return ((positionMs - gap.startMs).toFloat() / span).coerceIn(0f, 1f)
}

/** How lit dot [dot] (0 to 2) is at [progress] through a break: each dot takes its own third of the break to light. */
internal fun videoLyricsDotLit(progress: Float, dot: Int): Float {
    val sliceStart = dot.toFloat() / VideoLyricsDotCount
    return videoLyricsSmooth((progress - sliceStart) * VideoLyricsDotCount / VideoLyricsDotFadeFraction)
}

/** How a pane line is drawn: the active one, then everything up to the anchor is past, the rest is to come. */
internal fun videoLyricsLineState(index: Int, activeLine: Int, anchor: Int): VideoLyricsLineState = when {
    index == activeLine -> VideoLyricsLineState.ACTIVE
    index <= anchor -> VideoLyricsLineState.PAST
    else -> VideoLyricsLineState.UPCOMING
}

/** The pane's rows in song order: each sounding line, with its break's dots after it where there is one. Blank lines are not rows. */
internal fun videoLyricsRows(lines: List<LyricLine>, gaps: List<VideoLyricsGap>): List<VideoLyricsRow> {
    val rows = ArrayList<VideoLyricsRow>(lines.size + gaps.size)
    gaps.firstOrNull { it.afterIndex < 0 }?.let { rows += VideoLyricsRow.Break(it) }
    lines.forEachIndexed { index, line ->
        if (line.isGap) return@forEachIndexed
        rows += VideoLyricsRow.Line(index)
        gaps.firstOrNull { it.afterIndex == index }?.let { rows += VideoLyricsRow.Break(it) }
    }
    return rows
}

private fun videoLyricsSmooth(t: Float): Float {
    val x = t.coerceIn(0f, 1f)
    return x * x * (3f - 2f * x)
}

private fun videoLyricsSideOf(lines: List<LyricLine>, slot: VideoLyricsSlot): LyricAlignment = when (slot) {
    is VideoLyricsSlot.Line -> lines.getOrNull(slot.index)?.alignment ?: LyricAlignment.Start
    is VideoLyricsSlot.Break -> lines.getOrNull(slot.gap.afterIndex + 1)?.alignment ?: LyricAlignment.Start
    VideoLyricsSlot.None -> LyricAlignment.Start
}

private fun AnimatedContentTransitionScope<VideoLyricsSlot>.videoLyricsChange(durationMs: Int): ContentTransform {
    val slide = tween<IntOffset>(durationMs, easing = FastOutSlowInEasing)
    val fade = tween<Float>(durationMs, easing = FastOutSlowInEasing)
    return (slideInVertically(slide) { it / 2 } + fadeIn(fade))
        .togetherWith(slideOutVertically(slide) { -it / 2 } + fadeOut(fade))
        .using(SizeTransform(clip = false))
}

/**
 * The sung line along the bottom of the video, for the video mode. The sung part is lit over the rest of the line
 * when the line has word or stated-end timing; otherwise the whole line lights at once. A break shows its three dots
 * filling. The line flies off as the pane opens: [paneProgress] (0 closed, 1 open) fades it out, and [controlsShown]
 * lifts it above the seek bar and dims it a little. The line follows the singer's side (its alignment).
 */
@Composable
internal fun VideoModeBottomLine(
    lines: List<LyricLine>,
    positionMs: Long,
    modifier: Modifier = Modifier,
    controlsShown: Boolean = false,
    paneProgress: Float = 0f,
) {
    val gaps = remember(lines) { videoLyricsGaps(lines) }
    val slot = videoLyricsSlot(lines, gaps, positionMs)
    val side = videoLyricsSideOf(lines, slot)
    val motionScale = LocalMotionScale.current
    val liftPx = with(LocalDensity.current) { VideoLyricsControlsLift.toPx() }
    val lift by animateFloatAsState(
        targetValue = if (controlsShown) 1f else 0f,
        animationSpec = motionTween(260),
        label = "videoLyricsLift",
    )
    val shadeOn by animateFloatAsState(
        targetValue = if (slot == VideoLyricsSlot.None) 0f else 1f,
        animationSpec = motionTween(700),
        label = "videoLyricsShade",
    )
    val shadeSide by animateFloatAsState(
        targetValue = if (side == LyricAlignment.End) 1f else 0f,
        animationSpec = motionTween(700, FastOutSlowInEasing),
        label = "videoLyricsShadeSide",
    )
    val paneFade = 1f - videoLyricsSmooth(paneProgress * 1.6f)
    val lineChangeMs = motionDuration(VideoLyricsLineChangeMs, motionScale)
    val isEnd = side == LyricAlignment.End
    val breakLabel = stringResource(Res.string.music_videolyrics_instrumental)

    Box(
        modifier = modifier
            .fillMaxSize()
            .drawBehind {
                // a soft shade under the line, darkest in the corner it sits in, so the text reads over any picture
                val strength = shadeOn * (1f - paneProgress.coerceIn(0f, 1f))
                if (strength < 0.01f || size.width <= 0f || size.height <= 0f) return@drawBehind
                val radius = size.width * VideoLyricsShadeWidth
                if (radius <= 0f) return@drawBehind
                val center = Offset(size.width * shadeSide, size.height)
                scale(scaleX = 1f, scaleY = size.height * VideoLyricsShadeHeight / radius, pivot = center) {
                    drawCircle(
                        brush = Brush.radialGradient(
                            0f to Color.Black.copy(alpha = VideoLyricsShadeAlpha * strength),
                            0.45f to Color.Black.copy(alpha = VideoLyricsShadeAlpha * 0.55f * strength),
                            1f to Color.Transparent,
                            center = center,
                            radius = radius,
                        ),
                        radius = radius,
                        center = center,
                    )
                }
            },
    ) {
        AnimatedContent(
            targetState = slot,
            modifier = Modifier
                .align(if (isEnd) Alignment.BottomEnd else Alignment.BottomStart)
                .fillMaxWidth(VideoLyricsBottomWidth)
                .padding(start = VideoLyricsBottomStart, end = VideoLyricsBottomEnd, bottom = VideoLyricsBottomPad)
                .graphicsLayer {
                    val resting = 1f - (1f - VideoLyricsControlsDim) * lift
                    translationY = -liftPx * lift
                    alpha = resting * paneFade
                },
            transitionSpec = { videoLyricsChange(lineChangeMs) },
            contentAlignment = if (isEnd) Alignment.CenterEnd else Alignment.CenterStart,
            label = "videoLyricsBottom",
        ) { current ->
            when (current) {
                is VideoLyricsSlot.Line -> {
                    val line = lines.getOrNull(current.index)
                    if (line != null) {
                        VideoLyricsSweptText(
                            text = line.text,
                            sweep = videoLyricsSweep(line, positionMs),
                            litColor = Color.White,
                            dimColor = Color.White.copy(alpha = VideoLyricsDimmedSweepAlpha),
                            fontSize = 24f,
                            weight = FontWeight.Bold,
                            align = if (isEnd) TextAlign.End else TextAlign.Start,
                            maxLines = 2,
                        )
                    }
                }
                is VideoLyricsSlot.Break -> VideoLyricsBreakDots(
                    progress = videoLyricsBreakProgress(current.gap, positionMs),
                    end = isEnd,
                    height = VideoLyricsBreakRowHeight,
                    label = breakLabel,
                    modifier = Modifier.fillMaxWidth(),
                )
                VideoLyricsSlot.None -> Unit
            }
        }
    }
}

/**
 * The song's lines in a list that follows the music, for the video mode's pane. The sung line rests a fifth of the way
 * down the list, the lines before it are past and the ones after it to come; the sung line is lit over the rest of it
 * when word or stated-end timing says how it is sung. Instrumental breaks show their dots between lines. A tap on a
 * line calls [onSeek] with that line's start, and the list follows the song again a few seconds after the user lets go.
 */
@Composable
internal fun VideoModeLyricsList(
    lines: List<LyricLine>,
    positionMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val gaps = remember(lines) { videoLyricsGaps(lines) }
    val rows = remember(lines, gaps) { videoLyricsRows(lines, gaps) }
    val slot = videoLyricsSlot(lines, gaps, positionMs)
    val anchor = videoLyricsAnchor(lines, positionMs)
    val activeLine = (slot as? VideoLyricsSlot.Line)?.index ?: -1
    val activeBreak = (slot as? VideoLyricsSlot.Break)?.gap?.afterIndex ?: Int.MIN_VALUE
    val anchorRow = rows.indexOfFirst { it is VideoLyricsRow.Line && it.index == anchor }
    val seekLabel = stringResource(Res.string.music_videolyrics_seek)
    val breakLabel = stringResource(Res.string.music_videolyrics_instrumental)
    val listState = rememberLazyListState()
    val motionScale = LocalMotionScale.current
    val density = LocalDensity.current

    // the list follows the song until the user drags it; it picks up again a few seconds after they let go
    var following by remember { mutableStateOf(true) }
    var autoScrolling by remember { mutableStateOf(false) }
    val userScrolling = listState.isScrollInProgress && !autoScrolling
    LaunchedEffect(userScrolling) {
        if (userScrolling) {
            following = false
        } else if (!following) {
            delay(VideoLyricsFollowResumeMs)
            following = true
        }
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val restDp = (maxHeight * VideoLyricsPaneRestFraction).coerceAtLeast(VideoLyricsPaneRestMin)
        val restPx = with(density) { restDp.roundToPx() }
        val bottomDp: Dp = maxHeight * 0.6f

        LaunchedEffect(anchorRow, following, restPx, motionScale) {
            if (!following || anchorRow < 0) return@LaunchedEffect
            autoScrolling = true
            try {
                // a negative offset sets the row lower down the list, so the sung line rests at the anchor
                if (motionScale <= 0f) {
                    listState.scrollToItem(anchorRow, -restPx)
                } else {
                    listState.animateScrollToItem(anchorRow, -restPx)
                }
            } finally {
                autoScrolling = false
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .musicEdgeFade(top = VideoLyricsFadeDp, bottom = VideoLyricsFadeDp),
            contentPadding = PaddingValues(bottom = bottomDp),
        ) {
            items(items = rows, key = { row -> row.key }) { row ->
                when (row) {
                    is VideoLyricsRow.Line -> lines.getOrNull(row.index)?.let { line ->
                        VideoLyricsPaneLine(
                            line = line,
                            state = videoLyricsLineState(row.index, activeLine, anchor),
                            positionMs = positionMs,
                            seekLabel = seekLabel,
                            onTap = {
                                onSeek(line.timeMs)
                                following = true
                            },
                        )
                    }
                    is VideoLyricsRow.Break -> {
                        val active = row.gap.afterIndex == activeBreak
                        val breakHeight by animateDpAsState(
                            targetValue = if (active) VideoLyricsBreakRowHeight else 0.dp,
                            animationSpec = motionTween(300),
                            label = "videoLyricsPaneBreak",
                        )
                        VideoLyricsBreakDots(
                            progress = if (active) videoLyricsBreakProgress(row.gap, positionMs) else 0f,
                            end = lines.getOrNull(row.gap.afterIndex + 1)?.alignment == LyricAlignment.End,
                            height = breakHeight,
                            label = breakLabel,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

/** One sung or upcoming line in the pane: the active one large and bright, the others smaller and dimmed. */
@Composable
private fun VideoLyricsPaneLine(
    line: LyricLine,
    state: VideoLyricsLineState,
    positionMs: Long,
    seekLabel: String,
    onTap: () -> Unit,
) {
    val active = state == VideoLyricsLineState.ACTIVE
    val rowAlpha by animateFloatAsState(
        targetValue = when (state) {
            VideoLyricsLineState.ACTIVE -> 1f
            VideoLyricsLineState.PAST -> VideoLyricsPastAlpha
            VideoLyricsLineState.UPCOMING -> VideoLyricsUpcomingAlpha
        },
        animationSpec = motionTween(300),
        label = "videoLyricsPaneAlpha",
    )
    val fontSize by animateFloatAsState(
        targetValue = if (active) VideoLyricsPaneActiveSp else VideoLyricsPaneLineSp,
        animationSpec = motionSpring(0.8f, 400f),
        label = "videoLyricsPaneSize",
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { alpha = rowAlpha }
            .clickable(onClickLabel = seekLabel, role = Role.Button, onClick = onTap)
            .padding(vertical = 10.dp),
    ) {
        VideoLyricsSweptText(
            text = line.text,
            sweep = if (active) videoLyricsSweep(line, positionMs) else null,
            litColor = Color.White,
            dimColor = Color.White.copy(alpha = VideoLyricsDimmedSweepAlpha),
            fontSize = fontSize,
            weight = if (active) FontWeight.ExtraBold else FontWeight.Bold,
            align = if (line.alignment == LyricAlignment.End) TextAlign.End else TextAlign.Start,
            maxLines = 4,
        )
    }
}

/**
 * A line of text with a left-to-right sweep. [sweep] is how far through it the singing is (0..1): the characters up
 * to it are drawn in [litColor] over the [dimColor] text. A null sweep draws the whole line in [litColor]. The sweep
 * follows the real line breaks, so a wrapped line lights row by row.
 */
@Composable
private fun VideoLyricsSweptText(
    text: String,
    sweep: Float?,
    litColor: Color,
    dimColor: Color,
    fontSize: Float,
    weight: FontWeight,
    align: TextAlign,
    maxLines: Int,
) {
    val style = remember {
        TextStyle(shadow = Shadow(color = Color.Black.copy(alpha = 0.6f), offset = Offset(0f, 2f), blurRadius = 8f))
    }
    // read before the early return below, so the composable call order is the same whether or not there is a sweep
    var layout by remember(text, fontSize) { mutableStateOf<TextLayoutResult?>(null) }
    if (sweep == null) {
        Text(
            text = text,
            color = litColor,
            fontFamily = MusicDisplay,
            fontSize = fontSize.sp,
            fontWeight = weight,
            textAlign = align,
            maxLines = maxLines,
            style = style,
            modifier = Modifier.fillMaxWidth(),
        )
        return
    }
    val fraction: Float = sweep
    Box(Modifier.fillMaxWidth()) {
        Text(
            text = text,
            color = dimColor,
            fontFamily = MusicDisplay,
            fontSize = fontSize.sp,
            fontWeight = weight,
            textAlign = align,
            maxLines = maxLines,
            style = style,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = text,
            color = litColor,
            fontFamily = MusicDisplay,
            fontSize = fontSize.sp,
            fontWeight = weight,
            textAlign = align,
            maxLines = maxLines,
            style = style,
            onTextLayout = { layout = it },
            modifier = Modifier
                .fillMaxWidth()
                .drawWithContent {
                    val current = layout
                    val chars = text.length
                    val offset = (fraction * chars).roundToInt().coerceIn(0, chars)
                    if (current == null || offset <= 0) return@drawWithContent
                    if (offset >= chars) {
                        drawContent()
                        return@drawWithContent
                    }
                    // everything on the lines above the sung character is lit, and the line it is on up to that character
                    val row = current.getLineForOffset(offset)
                    val x = current.getHorizontalPosition(offset, usePrimaryDirection = true)
                    val top = current.getLineTop(row)
                    val bottom = current.getLineBottom(row)
                    val path = Path().apply {
                        addRect(Rect(0f, 0f, size.width, top))
                        addRect(Rect(0f, top, x, bottom))
                    }
                    clipPath(path) { this@drawWithContent.drawContent() }
                },
        )
    }
}

/** The three dots of an instrumental break, each lit as the break runs; [end] sets them on the singer's side. */
@Composable
private fun VideoLyricsBreakDots(
    progress: Float,
    end: Boolean,
    height: Dp,
    label: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.height(height).clipToBounds(),
        contentAlignment = if (end) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Row(
            modifier = Modifier.semantics { contentDescription = label },
            horizontalArrangement = Arrangement.spacedBy(VideoLyricsDotGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            repeat(VideoLyricsDotCount) { dot ->
                val lit = videoLyricsDotLit(progress, dot)
                Box(
                    modifier = Modifier
                        .size(VideoLyricsDotSize)
                        .drawBehind { drawCircle(Color.White.copy(alpha = 0.3f + 0.7f * lit)) },
                )
            }
        }
    }
}
