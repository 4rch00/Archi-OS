package com.nuvio.app.music

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.music.engine.data.lyrics.LyricLine
import com.nuvio.app.music.engine.data.model.Song
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/*
 * The lyrics page and its parts: the mini header, the lines with their word-by-word sweep, the
 * pills, and the transport dock. Sizes are the mockup's (3 Lyrics).
 */

/**
 * The lyrics themselves: 28 sp lines that grow to 1.26 times when sung while a white sweep fills the
 * words, with the reading and the translation under each line. The sung line is held 74 dp below the
 * top. [translationPending] puts a shimmer where a translation is still on its way.
 */
@Composable
internal fun NpLyricsLines(
    state: MusicLyricsViewModel.State,
    positionMs: Long,
    readings: List<String?>,
    translations: List<String?>,
    translationPending: Boolean,
    tone: NowPlayingTone,
    modifier: Modifier = Modifier,
) {
    when (state) {
        MusicLyricsViewModel.State.Idle -> NpLyricsMessage(
            stringResource(Res.string.music_ui_play_a_track_to_see_its_lyrics),
            modifier
        )
        MusicLyricsViewModel.State.Loading -> NpLyricsLoading(modifier)
        is MusicLyricsViewModel.State.Unavailable -> NpLyricsMessage(state.message, modifier)
        is MusicLyricsViewModel.State.Ready -> NpLyricsReady(
            lyrics = state.lyrics,
            positionMs = positionMs,
            readings = readings,
            translations = translations,
            translationPending = translationPending,
            tone = tone,
            modifier = modifier
        )
    }
}

@Composable
private fun NpLyricsMessage(text: String, modifier: Modifier) {
    Box(modifier.fillMaxSize().padding(start = 22.dp, end = 22.dp, top = 12.dp)) {
        Text(text = text, color = NpColors.Soft, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** Grey bars where the lines will be, while the lyrics are being found. */
@Composable
private fun NpLyricsLoading(modifier: Modifier) {
    Column(
        modifier
            .fillMaxSize()
            .padding(start = 22.dp, end = 22.dp, top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        listOf(0.75f, 0.5f, 0.85f, 0.6f, 0.7f).forEach { share ->
            NpShimmer(
                Modifier
                    .fillMaxWidth(share)
                    .height(30.dp)
            )
        }
    }
}

@Composable
private fun NpLyricsReady(
    lyrics: MusicLyricsRepository.Lyrics,
    positionMs: Long,
    readings: List<String?>,
    translations: List<String?>,
    translationPending: Boolean,
    tone: NowPlayingTone,
    modifier: Modifier,
) {
    val timed = lyrics.hasTiming
    val current = if (timed) {
        lyrics.lines.indexOfLast { it.timeMs <= positionMs }.coerceAtLeast(0)
    } else {
        -1
    }
    val listState = rememberLazyListState()
    val density = LocalDensity.current
    val motionScale = LocalMotionScale.current
    LaunchedEffect(current, lyrics.lines.size) {
        if (timed && current >= 0) {
            // the sung line rests 74 dp from the top: 12 dp of padding plus a 62 dp lead
            val lead = -with(density) { 62.dp.roundToPx() }
            val target = current.coerceIn(0, lyrics.lines.lastIndex.coerceAtLeast(0))
            runCatching {
                if (motionScale <= 0f) {
                    listState.scrollToItem(target, lead)
                } else {
                    listState.animateScrollToItem(target, lead)
                }
            }
        }
    }
    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxSize()
            .npVerticalMask(topFraction = 0.07f, bottomStartFraction = 0.78f),
        contentPadding = PaddingValues(start = 22.dp, end = 22.dp, top = 12.dp, bottom = 260.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (!timed) {
            item(key = "lyrics-untimed") {
                Text(
                    text = stringResource(Res.string.music_ui_lyrics_aren_t_time_synced_for_this_track),
                    color = NpColors.Soft,
                    fontSize = 14.sp
                )
            }
        }
        itemsIndexed(
            items = lyrics.lines,
            key = { index, line -> "$index:${line.timeMs}" }
        ) { index, line ->
            if (line.isGap) {
                Spacer(Modifier.height(8.dp))
            } else {
                val isCurrent = index == current
                NpLyricLine(
                    line = line,
                    current = isCurrent,
                    past = timed && index < current,
                    sweepTarget = if (isCurrent) {
                        lineRevealFraction(line, lyrics.lines.getOrNull(index + 1)?.timeMs, positionMs)
                    } else {
                        0f
                    },
                    reading = readings.getOrNull(index)?.takeIf { it.isNotBlank() },
                    translation = translations.getOrNull(index)?.takeIf { it.isNotBlank() },
                    shimmer = translationPending && (!timed || index >= current),
                    tone = tone
                )
            }
        }
    }
}

/**
 * One lyric line. It lays out at 79 percent of the width and 28 sp, and is scaled by 1.26 about its left
 * edge while it is sung, so it ends up the full width at about 35 sp with no reflow. Upcoming lines are
 * 50 percent white, sung ones 30 percent, the one being sung 40 percent with a white sweep over it.
 */
@Composable
private fun NpLyricLine(
    line: LyricLine,
    current: Boolean,
    past: Boolean,
    sweepTarget: Float,
    reading: String?,
    translation: String?,
    shimmer: Boolean,
    tone: NowPlayingTone,
) {
    val scale by animateFloatAsState(
        targetValue = if (current) 1.26f else 1f,
        animationSpec = motionSpring(0.8f, 400f),
        label = "npLineScale"
    )
    val margin by animateDpAsState(
        targetValue = if (current) 14.dp else 0.dp,
        animationSpec = motionSpring(0.8f, 400f),
        label = "npLineMargin"
    )
    // the player reports its position a few times a second; tween between those so the sweep travels
    val sweep by animateFloatAsState(
        targetValue = sweepTarget,
        animationSpec = tween(durationMillis = 200, easing = LinearEasing),
        label = "npLineSweep"
    )
    val baseColor = when {
        current -> Color.White.copy(alpha = 0.4f)
        past -> Color.White.copy(alpha = 0.3f)
        else -> Color.White.copy(alpha = 0.5f)
    }
    var layout by remember(line.text) { mutableStateOf<TextLayoutResult?>(null) }
    // the reading and translation are 15 sp on screen whatever the line's scale is
    val smallSize = (15.12f / scale).sp
    Column(
        Modifier
            .fillMaxWidth()
            // a spring settling to 0 dips just below it, and padding cannot be negative
            .padding(vertical = margin.coerceAtLeast(0.dp))
    ) {
        Column(
            Modifier
                .fillMaxWidth(0.79f)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = TransformOrigin(0f, 0.55f)
                }
        ) {
            Box(Modifier.fillMaxWidth()) {
                Text(
                    text = line.text,
                    color = baseColor,
                    fontFamily = MusicDisplay,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-1.12).sp,
                    lineHeight = 31.36.sp,
                    onTextLayout = { layout = it },
                    modifier = Modifier.fillMaxWidth()
                )
                val measured = layout
                if (current && measured != null) {
                    Canvas(Modifier.matchParentSize()) {
                        val total = line.text.length.coerceAtLeast(1)
                        val revealed = sweep * total
                        for (row in 0 until measured.lineCount) {
                            val start = measured.getLineStart(row)
                            val end = measured.getLineEnd(row, visibleEnd = true)
                            if (end <= start) continue
                            val fraction = ((revealed - start) / (end - start).toFloat()).coerceIn(0f, 1f)
                            if (fraction <= 0f) continue
                            val left = measured.getLineLeft(row)
                            val right = measured.getLineRight(row)
                            clipRect(
                                left = left,
                                top = measured.getLineTop(row),
                                right = left + (right - left) * fraction,
                                bottom = measured.getLineBottom(row)
                            ) {
                                drawText(measured, color = Color.White, topLeft = Offset.Zero)
                            }
                        }
                    }
                }
            }
            if (reading != null) {
                Text(
                    text = reading,
                    color = Color.White.copy(alpha = if (current) 0.88f else 0.62f),
                    fontSize = smallSize,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 5.dp)
                )
            }
            if (translation != null) {
                Text(
                    text = translation,
                    color = if (current) tone.translation else Color.White.copy(alpha = 0.62f),
                    fontSize = smallSize,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = if (reading != null) 2.dp else 5.dp)
                )
            } else if (shimmer) {
                NpShimmer(
                    Modifier
                        .padding(top = 6.dp)
                        .fillMaxWidth(0.7f)
                        .height(14.dp)
                )
            }
        }
    }
}

/** The song's cover, title and artist in one line (`.mh`), used on the lyrics page. */
@Composable
internal fun NpMiniHeader(
    song: Song?,
    artworkUrl: String?,
    onBack: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        NpCircleButton(NpIcons.Down, stringResource(Res.string.music_np_back), onClick = onBack)
        MusicArtwork(
            url = artworkUrl,
            modifier = Modifier.size(44.dp),
            cornerRadius = 12.dp,
            iconSize = 20.dp,
            artworkPx = 240
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = song?.title ?: stringResource(Res.string.music_ui_nothing_playing),
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = song?.artist.orEmpty().withoutChannelHandles(),
                color = Color.White.copy(alpha = 0.58f),
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        NpCircleButton(NpIcons.More, stringResource(Res.string.music_shell_more), onClick = onMore)
    }
}

/**
 * The glass dock under the lyrics (`.lyb`): the bar, the times and previous, play or pause, next at the
 * smaller 56 dp size.
 */
@Composable
internal fun NpTransportDock(
    state: MusicPlayer.State,
    modifier: Modifier = Modifier,
    playFocus: androidx.compose.ui.focus.FocusRequester? = null,
) {
    val duration = state.durationMs.coerceAtLeast(1L)
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(musicCorner(30.dp)))
            .background(NpColors.Dock)
            .padding(start = 18.dp, end = 18.dp, top = 2.dp, bottom = 8.dp)
    ) {
        NpSeekBar(
            progress = (state.positionMs.toFloat() / duration).coerceIn(0f, 1f),
            onSeekFraction = { fraction -> MusicPlayer.seekTo((fraction * duration).toLong()) }
        )
        NpTimeRow(state.positionMs, state.durationMs, Modifier.npNegativeTop(5.dp))
        NpTransport(
            playing = state.isPlaying,
            onPrevious = { MusicPlayer.previous() },
            onPlayPause = { MusicPlayer.toggle() },
            onNext = { MusicPlayer.next() },
            modifier = Modifier.padding(horizontal = 6.dp),
            buttonSize = 56.dp,
            glyph = 34.dp,
            bigGlyph = 44.dp,
            playFocus = playFocus
        )
    }
}

/** The bottom edge the lyrics page's dock keeps: 16 dp, or the system bar when that is taller. */
@Composable
internal fun npDockBottomInset(): Dp = maxOf(16.dp, WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())

/**
 * The full lyrics page (3 Lyrics): the wash of the song's colours, a mini header, the lines, the
 * Translate, Share and Timing pills, and the glass transport dock. The Timing sheet is drawn by
 * [NpLyricsSheets] over the whole screen.
 */
@Composable
internal fun NowPlayingLyricsPage(
    song: Song?,
    artworkUrl: String?,
    tone: NowPlayingTone,
    state: MusicPlayer.State,
    lyricsState: MusicLyricsViewModel.State,
    lyricsPositionMs: Long,
    lyricsViewModel: MusicLyricsViewModel,
    tools: NpLyricsTools,
    readings: List<String?>,
    translations: List<String?>,
    onBack: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val translationStatus by lyricsViewModel.translationStatus.collectAsState()
    val ready = lyricsState as? MusicLyricsViewModel.State.Ready
    val dockBottom = npDockBottomInset()
    Box(
        modifier
            .fillMaxSize()
            .background(Color.Black)
            .npBlockTouches()
            .npWash(tone)
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(top = 6.dp)
        ) {
            NpMiniHeader(song = song, artworkUrl = artworkUrl, onBack = onBack, onMore = onMore)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                NpLyricsLines(
                    state = lyricsState,
                    positionMs = lyricsPositionMs,
                    readings = readings,
                    translations = translations,
                    translationPending = translationStatus is LyricsTranslationStatus.Translating,
                    tone = tone
                )
            }
            NpTranslationFailedCard(lyricsViewModel)
            NpLyricsPills(
                tools = tools,
                lyricsViewModel = lyricsViewModel,
                ready = ready,
                modifier = Modifier.padding(top = 8.dp, bottom = 172.dp + (dockBottom - 16.dp))
            )
        }
        NpTransportDock(
            state = state,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(start = 10.dp, end = 10.dp, bottom = dockBottom)
                .npRise(0, baseDelayMs = 200, distance = 40.dp, blur = false)
        )
    }
}
