package com.nuvio.app.music

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_close
import nuvio.composeapp.generated.resources.action_next
import nuvio.composeapp.generated.resources.action_play
import nuvio.composeapp.generated.resources.action_previous
import nuvio.composeapp.generated.resources.compose_action_pause
import nuvio.composeapp.generated.resources.music_more_add
import nuvio.composeapp.generated.resources.music_np_open_lyrics
import nuvio.composeapp.generated.resources.music_np_queue
import nuvio.composeapp.generated.resources.music_np_seek
import nuvio.composeapp.generated.resources.music_shell_more
import nuvio.composeapp.generated.resources.music_ui_like
import nuvio.composeapp.generated.resources.music_ui_lyrics
import nuvio.composeapp.generated.resources.music_ui_play_a_track_to_see_its_lyrics
import nuvio.composeapp.generated.resources.music_ui_radio
import nuvio.composeapp.generated.resources.music_ui_repeat
import nuvio.composeapp.generated.resources.music_ui_repeat_all
import nuvio.composeapp.generated.resources.music_ui_repeat_one
import nuvio.composeapp.generated.resources.music_ui_shuffle
import nuvio.composeapp.generated.resources.youtube_ui_liked
import org.jetbrains.compose.resources.stringResource

/*
 * The player blocks of a theme layout: transport controls, round buttons, the seek bar, synced lyrics, the
 * up-next list and a decorative visualizer. Each one draws with the player's own state and actions; a theme
 * only picks the place, the size and the colours.
 */

private val PlayerBlockTwoPi = (2.0 * PI).toFloat()

private fun playerBlockSeek(fraction: Float, durationMs: Long) {
    MusicPlayer.seekTo((fraction * durationMs).toLong())
}

/** Previous, play or pause and next, centred, in the style the layout asks for. */
@Composable
internal fun SkinControlsBlock(block: SkinBlock.Controls, env: SkinEnv, modifier: Modifier = Modifier) {
    val playing = env.state.isPlaying
    val play = block.sizeDp.coerceAtLeast(44f).dp
    val side = (block.sizeDp * 0.75f).coerceAtLeast(44f).dp
    val glyph = block.icon.resolve(env, Color.White)
    val circle = block.color.resolve(env, Color.White)
    val prevLabel = stringResource(Res.string.action_previous)
    val nextLabel = stringResource(Res.string.action_next)
    val playLabel = stringResource(if (playing) Res.string.compose_action_pause else Res.string.action_play)
    val inCircle = block.style == SkinControlStyle.Circle
    val rowModifier = if (block.style == SkinControlStyle.Pill) {
        Modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(Color.White.copy(alpha = 0.12f))
            .padding(horizontal = 10.dp, vertical = 6.dp)
    } else {
        Modifier
    }
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Row(
            rowModifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PlayerBlockTransport(NpIcons.Prev, prevLabel, side, side * 0.6f, glyph) { MusicPlayer.previous() }
            Box(
                Modifier
                    .size(play)
                    .npPress(CircleShape, { MusicPlayer.toggle() }, playLabel)
                    .then(if (inCircle) Modifier.clip(CircleShape).background(circle) else Modifier),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (playing) NpIcons.Pause else NpIcons.Play,
                    contentDescription = null,
                    tint = if (inCircle) Color.Black else glyph,
                    modifier = Modifier.size(play * 0.62f)
                )
            }
            PlayerBlockTransport(NpIcons.Next, nextLabel, side, side * 0.6f, glyph) { MusicPlayer.next() }
        }
    }
}

@Composable
private fun PlayerBlockTransport(
    icon: ImageVector,
    label: String,
    size: Dp,
    glyph: Dp,
    tint: Color,
    onClick: () -> Unit,
) {
    Box(Modifier.size(size).npPress(CircleShape, onClick, label), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(glyph))
    }
}

private class PlayerBlockButtonSpec(
    val icon: ImageVector,
    val label: String,
    val on: Boolean,
    val accentWhenOn: Boolean,
    val onClick: () -> Unit,
)

/** One round button for one of the player's actions. A module picture replaces the icon when one is set. */
@Composable
internal fun SkinButtonBlock(block: SkinBlock.Button, env: SkinEnv, modifier: Modifier = Modifier) {
    val state = env.state
    val playing = state.isPlaying
    val repeatOn = state.repeatMode != RepeatMode.OFF
    val playLabel = stringResource(if (playing) Res.string.compose_action_pause else Res.string.action_play)
    val nextLabel = stringResource(Res.string.action_next)
    val prevLabel = stringResource(Res.string.action_previous)
    val shuffleLabel = stringResource(Res.string.music_ui_shuffle)
    val repeatLabel = stringResource(
        when (state.repeatMode) {
            RepeatMode.OFF -> Res.string.music_ui_repeat
            RepeatMode.ALL -> Res.string.music_ui_repeat_all
            RepeatMode.ONE -> Res.string.music_ui_repeat_one
        }
    )
    val likeLabel = stringResource(if (env.liked) Res.string.youtube_ui_liked else Res.string.music_ui_like)
    val queueLabel = stringResource(Res.string.music_np_queue)
    val lyricsLabel = stringResource(Res.string.music_np_open_lyrics)
    val moreLabel = stringResource(Res.string.music_shell_more)
    val closeLabel = stringResource(Res.string.action_close)
    val radioLabel = stringResource(Res.string.music_ui_radio)
    val addLabel = stringResource(Res.string.music_more_add)

    val spec: PlayerBlockButtonSpec = when (block.action) {
        "playpause" -> PlayerBlockButtonSpec(
            icon = if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
            label = playLabel,
            on = playing,
            accentWhenOn = false,
            onClick = { MusicPlayer.toggle() },
        )
        "next" -> PlayerBlockButtonSpec(Icons.Default.SkipNext, nextLabel, false, false) { MusicPlayer.next() }
        "prev" -> PlayerBlockButtonSpec(Icons.Default.SkipPrevious, prevLabel, false, false) { MusicPlayer.previous() }
        "shuffle" -> PlayerBlockButtonSpec(
            icon = Icons.Default.Shuffle,
            label = shuffleLabel,
            on = state.shuffle,
            accentWhenOn = true,
            onClick = { MusicPlayer.setShuffle(!state.shuffle) },
        )
        "repeat" -> PlayerBlockButtonSpec(
            icon = if (state.repeatMode == RepeatMode.ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
            label = repeatLabel,
            on = repeatOn,
            accentWhenOn = true,
            onClick = { MusicPlayer.cycleRepeat() },
        )
        "like" -> PlayerBlockButtonSpec(
            icon = if (env.liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
            label = likeLabel,
            on = env.liked,
            accentWhenOn = false,
            onClick = env.actions.onToggleLike,
        )
        "queue" -> PlayerBlockButtonSpec(Icons.Default.QueueMusic, queueLabel, false, false, env.actions.onQueue)
        "lyrics" -> PlayerBlockButtonSpec(Icons.Default.Lyrics, lyricsLabel, false, false, env.actions.onOpenLyrics)
        "more" -> PlayerBlockButtonSpec(Icons.Default.MoreHoriz, moreLabel, false, false, env.actions.onMore)
        "close" -> PlayerBlockButtonSpec(Icons.Default.Close, closeLabel, false, false, env.actions.onClose)
        "radio" -> PlayerBlockButtonSpec(Icons.Default.Radio, radioLabel, false, false, env.actions.onRadio)
        "add" -> PlayerBlockButtonSpec(Icons.Default.Add, addLabel, false, false, env.actions.onAdd)
        else -> return
    }

    val size = block.sizeDp.coerceAtLeast(44f).dp
    val imageFile = block.image?.let { MusicSkinHost.file(env.moduleId, it) }
    val imageOnFile = block.imageOn?.let { MusicSkinHost.file(env.moduleId, it) }
    val shownFile = if (spec.on && imageOnFile != null) imageOnFile else imageFile
    val tint = if (spec.accentWhenOn && spec.on) env.accent else block.color.resolve(env, Color.White)
    val fill = block.fill.resolve(env, NpColors.CircleButton)
    Box(
        modifier
            .size(size)
            .npPress(CircleShape, spec.onClick, spec.label)
            .clip(CircleShape)
            .background(fill),
        contentAlignment = Alignment.Center
    ) {
        if (shownFile != null) {
            AsyncImage(
                model = shownFile,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
            )
        } else {
            Icon(
                imageVector = spec.icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(size * 0.5f)
            )
        }
    }
}

/** A seek bar over the player's position. Tap or drag to seek; the styles change only how it is drawn. */
@Composable
internal fun SkinProgressBlock(block: SkinBlock.Progress, env: SkinEnv, modifier: Modifier = Modifier) {
    val duration = env.state.durationMs.coerceAtLeast(1L)
    val progress = (env.state.positionMs.toFloat() / duration).coerceIn(0f, 1f)
    val played = block.color.resolve(env, Color.White)
    val track = block.track.resolve(env, Color.White.copy(alpha = 0.2f))
    val label = stringResource(Res.string.music_np_seek)
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val nowDuration by rememberUpdatedState(duration)
    val nowProgress by rememberUpdatedState(progress)
    val shown = (dragFraction ?: progress).coerceIn(0f, 1f)
    val elapsedMs = dragFraction?.let { (it * duration).toLong() } ?: env.state.positionMs
    Column(modifier.fillMaxWidth()) {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(28.dp)
                .semantics { contentDescription = label }
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        if (size.width > 0) playerBlockSeek((offset.x / size.width).coerceIn(0f, 1f), nowDuration)
                    }
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            if (size.width > 0) dragFraction = (offset.x / size.width).coerceIn(0f, 1f)
                        },
                        onDragEnd = {
                            dragFraction?.let { playerBlockSeek(it, nowDuration) }
                            dragFraction = null
                        },
                        onDragCancel = { dragFraction = null },
                        onHorizontalDrag = { change, amount ->
                            change.consume()
                            if (size.width > 0) {
                                dragFraction = ((dragFraction ?: nowProgress) + amount / size.width).coerceIn(0f, 1f)
                            }
                        }
                    )
                }
        ) {
            when (block.style) {
                SkinProgressStyle.Line -> playerBlockDrawBar(4.dp.toPx(), shown, track, played)
                SkinProgressStyle.Thick -> playerBlockDrawBar(10.dp.toPx(), shown, track, played)
                SkinProgressStyle.Dot -> {
                    playerBlockDrawBar(2.dp.toPx(), shown, track, played)
                    drawCircle(
                        color = played,
                        radius = 6.dp.toPx(),
                        center = Offset(size.width * shown, size.height / 2f)
                    )
                }
                SkinProgressStyle.Wave -> playerBlockDrawWave(shown, track, played)
            }
        }
        if (block.times) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = formatMusicTime(elapsedMs),
                    color = Color.White.copy(alpha = 0.6f),
                    fontFamily = MusicSans,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = formatMusicTime(env.state.durationMs),
                    color = Color.White.copy(alpha = 0.6f),
                    fontFamily = MusicSans,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

private fun DrawScope.playerBlockDrawBar(thickness: Float, shown: Float, track: Color, played: Color) {
    val top = size.height / 2f - thickness / 2f
    val corner = CornerRadius(thickness / 2f)
    drawRoundRect(
        color = track,
        topLeft = Offset(0f, top),
        size = Size(size.width, thickness),
        cornerRadius = corner
    )
    val x = size.width * shown
    if (x > 0f) {
        drawRoundRect(
            color = played,
            topLeft = Offset(0f, top),
            size = Size(x, thickness),
            cornerRadius = corner
        )
    }
}

private fun DrawScope.playerBlockDrawWave(shown: Float, track: Color, played: Color) {
    val cy = size.height / 2f
    val amp = 4.dp.toPx()
    val wavelength = 18.dp.toPx()
    val path = Path()
    path.moveTo(0f, cy)
    var px = 0f
    while (px < size.width) {
        px = min(px + 2f, size.width)
        path.lineTo(px, cy + amp * sin(PlayerBlockTwoPi * px / wavelength))
    }
    val stroke = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
    drawPath(path, track, style = stroke)
    val x = size.width * shown
    if (x > 0f) {
        clipRect(left = 0f, top = 0f, right = x, bottom = size.height) {
            drawPath(path, played, style = stroke)
        }
    }
    drawCircle(
        color = played,
        radius = 4.dp.toPx(),
        center = Offset(x, cy + amp * sin(PlayerBlockTwoPi * x / wavelength))
    )
}

/**
 * The synced lyrics as a list that keeps the sung line near the middle. Without timing the lines simply sit from the
 * top; with no lyrics a quiet line says why.
 */
@Composable
internal fun SkinLyricsBlock(block: SkinBlock.Lyrics, env: SkinEnv, modifier: Modifier = Modifier) {
    val height = (block.heightDp ?: 240f).dp
    val sizeSp = block.sizeSp ?: 20f
    val base = block.color.resolve(env, Color.White)
    val activeColor = block.active.resolve(env, Color.White)
    val align = when (block.align ?: SkinAlign.Center) {
        SkinAlign.Start -> TextAlign.Start
        SkinAlign.Center -> TextAlign.Center
        SkinAlign.End -> TextAlign.End
    }
    val ready = env.lyricsState as? MusicLyricsViewModel.State.Ready
    val lines = ready?.lyrics?.lines.orEmpty()
    val timed = ready?.lyrics?.hasTiming == true
    val current = if (timed && lines.isNotEmpty()) {
        lines.indexOfLast { it.timeMs <= env.lyricsPositionMs }.coerceAtLeast(0)
    } else {
        -1
    }
    val listState = rememberLazyListState()
    val density = LocalDensity.current
    val motion = LocalMotionScale.current
    // about half of the sung line's height, so the line rests in the middle of the box
    val activeHalfDp = sizeSp * block.activeScale * 0.65f
    LaunchedEffect(current, lines.size) {
        if (current >= 0) {
            val lead = with(density) { (activeHalfDp.dp - height / 2f).roundToPx() }
            runCatching {
                if (motion <= 0f) {
                    listState.scrollToItem(current, lead)
                } else {
                    listState.animateScrollToItem(current, lead)
                }
            }
        }
    }
    val fade = if (block.edgeFade) Modifier.musicEdgeFade(top = 40.dp, bottom = 40.dp) else Modifier
    Box(modifier.fillMaxWidth().height(height).then(fade)) {
        when (val state = env.lyricsState) {
            MusicLyricsViewModel.State.Idle -> PlayerBlockLyricNote(
                text = stringResource(Res.string.music_ui_play_a_track_to_see_its_lyrics),
                color = base.copy(alpha = 0.5f),
                sizeSp = sizeSp,
            )
            MusicLyricsViewModel.State.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                NpShimmer(Modifier.fillMaxWidth(0.5f).height(18.dp))
            }
            is MusicLyricsViewModel.State.Unavailable -> PlayerBlockLyricNote(
                text = state.message,
                color = base.copy(alpha = 0.5f),
                sizeSp = sizeSp,
            )
            is MusicLyricsViewModel.State.Ready -> {
                if (lines.isEmpty()) {
                    PlayerBlockLyricNote(
                        text = stringResource(Res.string.music_ui_lyrics),
                        color = base.copy(alpha = 0.5f),
                        sizeSp = sizeSp,
                    )
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = height / 2f),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        itemsIndexed(
                            items = lines,
                            key = { index, line -> "$index:${line.timeMs}" }
                        ) { index, line ->
                            if (line.isGap) {
                                Spacer(Modifier.height(8.dp))
                            } else {
                                val isCurrent = index == current
                                val past = timed && index < current
                                val lineSize by animateFloatAsState(
                                    targetValue = if (isCurrent) sizeSp * block.activeScale else sizeSp,
                                    animationSpec = motionSpring(0.8f, 400f),
                                    label = "skinLyricSize"
                                )
                                val lineAlpha by animateFloatAsState(
                                    targetValue = when {
                                        isCurrent -> 1f
                                        past -> block.pastOpacity
                                        else -> block.nextOpacity
                                    },
                                    animationSpec = motionTween(300),
                                    label = "skinLyricAlpha"
                                )
                                val tint = if (isCurrent) activeColor else base
                                PlayerBlockLyricLine(
                                    text = line.text,
                                    fontSize = lineSize,
                                    color = tint.copy(alpha = tint.alpha * lineAlpha),
                                    align = align,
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
private fun PlayerBlockLyricLine(text: String, fontSize: Float, color: Color, align: TextAlign) {
    Text(
        text = text,
        color = color,
        fontFamily = MusicSans,
        fontSize = fontSize.sp,
        fontWeight = FontWeight.Bold,
        textAlign = align,
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun PlayerBlockLyricNote(text: String, color: Color, sizeSp: Float) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = text,
            color = color,
            fontFamily = MusicSans,
            fontSize = (sizeSp * 0.75f).sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        )
    }
}

/** The songs after the one playing, up to the block's limit. A tap plays that song, as the queue sheet does. */
@Composable
internal fun SkinQueueBlock(block: SkinBlock.Queue, env: SkinEnv, modifier: Modifier = Modifier) {
    val rows = env.state.upNext.take(block.limit.coerceAtLeast(0))
    if (rows.isEmpty()) return
    val titleColor = block.color.resolve(env, Color.White)
    val artistColor = block.artistColor.resolve(env, Color.White.copy(alpha = 0.6f))
    val sizeSp = block.sizeSp ?: 15f
    Column(modifier.fillMaxWidth()) {
        rows.forEachIndexed { index, song ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .clickable(role = Role.Button) {
                        MusicPlayer.jumpTo(MusicPlayer.state.value.index + 1 + index)
                    }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (block.covers) {
                    MusicArtwork(
                        url = song.thumbnailUrl,
                        modifier = Modifier.size(block.coverSizeDp.dp),
                        cornerRadius = block.cornerDp.dp,
                        iconSize = (block.coverSizeDp * 0.4f).dp,
                        artworkPx = 240
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = song.title,
                        color = titleColor,
                        fontFamily = MusicSans,
                        fontSize = sizeSp.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = song.artist.withoutChannelHandles(),
                        color = artistColor,
                        fontFamily = MusicSans,
                        fontSize = (sizeSp * 0.87f).sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * A decorative visualizer: 24 bars, a line or a pulsing ring. It moves only while the song plays and animation is on;
 * otherwise it stays still at a low level. It does not read the audio.
 */
@Composable
internal fun SkinVisualizerBlock(block: SkinBlock.Visualizer, env: SkinEnv, modifier: Modifier = Modifier) {
    val color = block.color.resolve(env, Color.White)
    val moving = env.state.isPlaying && LocalMotionScale.current > 0f
    Box(modifier.fillMaxWidth().height(block.heightDp.coerceAtLeast(8f).dp)) {
        if (moving) {
            PlayerBlockMovingVisual(block.style, color)
        } else {
            Canvas(Modifier.fillMaxSize()) {
                playerBlockDrawVisual(block.style, color, 0f, false)
            }
        }
    }
}

@Composable
private fun PlayerBlockMovingVisual(style: String, color: Color) {
    val scale = LocalMotionScale.current
    val transition = rememberInfiniteTransition(label = "skinVisualizer")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(motionDuration(1400, scale), easing = LinearEasing),
            repeatMode = androidx.compose.animation.core.RepeatMode.Restart
        ),
        label = "skinVisualizerPhase"
    )
    Canvas(Modifier.fillMaxSize()) {
        playerBlockDrawVisual(style, color, phase, true)
    }
}

private fun DrawScope.playerBlockDrawVisual(style: String, color: Color, phase: Float, moving: Boolean) {
    when (style) {
        "bars" -> playerBlockDrawBars(color, phase, moving)
        "line" -> playerBlockDrawLine(color, phase, moving)
        else -> playerBlockDrawRing(color, phase, moving)
    }
}

private fun DrawScope.playerBlockDrawBars(color: Color, phase: Float, moving: Boolean) {
    val count = 24
    val gap = 3.dp.toPx()
    val barWidth = (size.width - gap * (count - 1)) / count
    if (barWidth <= 0f) return
    val h = size.height
    for (i in 0 until count) {
        val level = if (moving) {
            0.5f + 0.5f * sin(PlayerBlockTwoPi * phase + i * 0.9f)
        } else {
            0.18f + 0.1f * (((i * 7) % 5) / 4f)
        }
        val barHeight = (h * (0.12f + 0.88f * level)).coerceIn(barWidth, h)
        drawRoundRect(
            color = color,
            topLeft = Offset(i * (barWidth + gap), (h - barHeight) / 2f),
            size = Size(barWidth, barHeight),
            cornerRadius = CornerRadius(barWidth / 2f)
        )
    }
}

private fun DrawScope.playerBlockDrawLine(color: Color, phase: Float, moving: Boolean) {
    val cy = size.height / 2f
    val amp = if (moving) size.height * 0.35f else 0f
    val points = 48
    val path = Path()
    for (k in 0..points) {
        val x = size.width * k / points
        val y = cy + amp * sin(PlayerBlockTwoPi * (2f * k / points + phase))
        if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    drawPath(path, color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
}

private fun DrawScope.playerBlockDrawRing(color: Color, phase: Float, moving: Boolean) {
    val base = min(size.width, size.height) * 0.3f
    val pulse = if (moving) 1f + 0.12f * sin(PlayerBlockTwoPi * phase) else 1f
    drawCircle(
        color = color,
        radius = base * pulse,
        center = Offset(size.width / 2f, size.height / 2f),
        alpha = if (moving) 0.9f else 0.5f,
        style = Stroke(width = 2.dp.toPx())
    )
}
