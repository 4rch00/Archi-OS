package com.nuvio.app.music

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.music_np_queue
import nuvio.composeapp.generated.resources.music_ui_lyrics
import nuvio.composeapp.generated.resources.youtube_watch_up_next
import org.jetbrains.compose.resources.stringResource
import com.nuvio.app.music.engine.data.model.artworkAt

/*
 * The drawing functions for the blocks of a theme's player layout. MusicSkinEnv.kt sends each block here; the
 * containers draw their children again through SkinBlockHost. Every function takes the block, the env (what is
 * playing and the actions) and a modifier from its parent. Nothing here starts playback or changes any state
 * other than the cover's own turn angle.
 */

/** Text in one of the skin's text styles; the block's own values win, the defaults fill in the rest. */
@Composable
private fun SkinTextLine(
    value: String,
    style: SkinText,
    env: SkinEnv,
    defaultSizeSp: Float,
    defaultWeight: Int,
    defaultColor: Color,
    modifier: Modifier,
) {
    val shown = if (style.upper) value.uppercase() else value
    val lines = style.maxLines ?: if (style.wrap) Int.MAX_VALUE else 1
    Text(
        text = shown,
        modifier = modifier,
        color = style.color.resolve(env, defaultColor),
        fontFamily = MusicSans,
        fontWeight = FontWeight((style.weight ?: defaultWeight).coerceIn(1, 1000)),
        fontSize = (style.sizeSp ?: defaultSizeSp).sp,
        textAlign = when (style.align) {
            SkinAlign.Center -> TextAlign.Center
            SkinAlign.End -> TextAlign.End
            SkinAlign.Start, null -> TextAlign.Start
        },
        letterSpacing = style.letterSpacingEm.em,
        maxLines = lines,
        overflow = TextOverflow.Ellipsis,
    )
}

/** The block's own width and height when it fixes them, the parent's full width when [fillWidth], then its place. */
private fun Modifier.skinBlockSize(place: SkinPlace, fillWidth: Boolean): Modifier {
    val fixedWidth = place.widthDp
    val fixedHeight = place.heightDp
    var out = this
    out = when {
        fixedWidth != null -> out.width(fixedWidth.dp)
        fillWidth -> out.fillMaxWidth()
        else -> out
    }
    if (fixedHeight != null) out = out.height(fixedHeight.dp)
    return out.skinPlace(place)
}

/** A row child takes an equal share of the row unless it has a fixed width or sizes itself (cover, picture, spacer). */
private fun SkinBlock.sharesRow(): Boolean = when (this) {
    is SkinBlock.Cover, is SkinBlock.Image, is SkinBlock.Space -> false
    else -> place.widthDp == null
}

/** The function a named action of a box or panel calls; null for a name the player does not know. */
private fun skinActionFor(actions: SkinActions, name: String): (() -> Unit)? = when (name) {
    "like" -> actions.onToggleLike
    "queue" -> actions.onQueue
    "lyrics" -> actions.onOpenLyrics
    "more" -> actions.onMore
    "close" -> actions.onClose
    "radio" -> actions.onRadio
    "add" -> actions.onAdd
    "signalpath" -> actions.onSignalPath
    else -> null
}

@Composable
internal fun SkinTitleBlock(block: SkinBlock.Title, env: SkinEnv, modifier: Modifier) {
    SkinTextLine(
        value = env.song?.title.orEmpty(),
        style = block.text,
        env = env,
        defaultSizeSp = 28f,
        defaultWeight = 700,
        defaultColor = Color.White,
        modifier = modifier.skinBlockSize(block.place, fillWidth = true),
    )
}

@Composable
internal fun SkinArtistBlock(block: SkinBlock.Artist, env: SkinEnv, modifier: Modifier) {
    SkinTextLine(
        value = env.song?.artist.orEmpty(),
        style = block.text,
        env = env,
        defaultSizeSp = 16f,
        defaultWeight = 400,
        defaultColor = Color.White.copy(alpha = 0.7f),
        modifier = modifier.skinBlockSize(block.place, fillWidth = true),
    )
}

@Composable
internal fun SkinAlbumBlock(block: SkinBlock.Album, env: SkinEnv, modifier: Modifier) {
    SkinTextLine(
        value = env.song?.albumName.orEmpty(),
        style = block.text,
        env = env,
        defaultSizeSp = 16f,
        defaultWeight = 400,
        defaultColor = Color.White.copy(alpha = 0.7f),
        modifier = modifier.skinBlockSize(block.place, fillWidth = true),
    )
}

@Composable
internal fun SkinLabelBlock(block: SkinBlock.Label, env: SkinEnv, modifier: Modifier) {
    SkinTextLine(
        value = block.value,
        style = block.text,
        env = env,
        defaultSizeSp = 16f,
        defaultWeight = 400,
        defaultColor = Color.White,
        modifier = modifier.skinBlockSize(block.place, fillWidth = true),
    )
}

/**
 * The song's cover, square unless the place fixes its height. It turns while the song plays (never with motion off)
 * and keeps its angle when paused. A frame picture from the module sits over it, a little larger and not clipped.
 */
@Composable
internal fun SkinCoverBlock(block: SkinBlock.Cover, env: SkinEnv, modifier: Modifier) {
    val spinEnabled = block.spin && LocalMotionScale.current > 0f
    val playing = env.state.isPlaying
    // one turn takes about 20 seconds at speed 1
    val degreesPerMs = 360f * (if (block.spinSpeed > 0f) block.spinSpeed else 1f) / 20_000f
    val angle = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(playing, spinEnabled, degreesPerMs) {
        if (!playing || !spinEnabled) return@LaunchedEffect
        var last = -1L
        while (true) {
            withFrameNanos { now ->
                if (last >= 0L) {
                    angle.floatValue = (angle.floatValue + (now - last) / 1_000_000f * degreesPerMs) % 360f
                }
                last = now
            }
        }
    }

    val fraction = block.sizeFraction.coerceIn(0f, 1f)
    val fixedWidth = block.place.widthDp
    val fixedHeight = block.place.heightDp
    val cornerDp = block.cornerDp
    val frameFile = block.frame?.let { MusicSkinHost.file(env.moduleId, it) }
    val artwork = env.artworkUrl.artworkAt(640)

    BoxWithConstraints(modifier.skinPlace(block.place), contentAlignment = Alignment.Center) {
        val coverWidth = fixedWidth?.dp ?: (maxWidth * fraction)
        val coverHeight = fixedHeight?.dp ?: coverWidth
        val shape: Shape = when (block.shape) {
            SkinCoverShape.Circle -> CircleShape
            SkinCoverShape.Square -> RectangleShape
            SkinCoverShape.Rounded -> RoundedCornerShape(cornerDp.dp)
        }
        Box(Modifier.size(coverWidth, coverHeight)) {
            if (block.shadow) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .shadow(elevation = 18.dp, shape = shape)
                        .background(MusicPalette.surfaceRaised, shape),
                )
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .clip(shape)
                    .graphicsLayer { rotationZ = angle.floatValue }
                    .background(MusicPalette.surfaceRaised),
            ) {
                AsyncImage(
                    model = artwork,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (frameFile != null) {
                AsyncImage(
                    model = frameFile,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = 1.12f
                            scaleY = 1.12f
                        },
                )
            }
        }
    }
}

/** A picture from the module's own folder. Nothing is drawn when the file is not there. */
@Composable
internal fun SkinImageBlock(block: SkinBlock.Image, env: SkinEnv, modifier: Modifier) {
    val file = MusicSkinHost.file(env.moduleId, block.path) ?: return
    val fixedWidth = block.place.widthDp
    val fixedHeight = block.place.heightDp
    val blurred = block.blurDp > 0f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    AsyncImage(
        model = file,
        contentDescription = null,
        contentScale = if (block.fit) ContentScale.Fit else ContentScale.Crop,
        colorFilter = block.tint?.let { ColorFilter.tint(it.resolve(env, Color.White)) },
        modifier = modifier
            .width((fixedWidth ?: 120f).dp)
            .then(if (fixedHeight != null) Modifier.height(fixedHeight.dp) else Modifier)
            .skinPlace(block.place)
            .then(if (blurred) Modifier.blur(block.blurDp.dp) else Modifier)
            .clip(RoundedCornerShape(block.cornerDp.dp)),
    )
}

@Composable
internal fun SkinSpaceBlock(block: SkinBlock.Space, modifier: Modifier) {
    Spacer(modifier.size(block.sizeDp.dp).skinPlace(block.place))
}

/** Children side by side, vertically centred. A grow space takes up what is left. */
@Composable
internal fun SkinRowBlock(block: SkinBlock.Row, env: SkinEnv, modifier: Modifier) {
    Row(
        modifier = modifier.skinBlockSize(block.place, fillWidth = true),
        horizontalArrangement = Arrangement.spacedBy(block.gapDp.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        block.blocks.forEach { child ->
            if (child is SkinBlock.Space && child.grow) {
                if (child.place.isVisible(env)) Spacer(Modifier.weight(1f))
            } else {
                SkinBlockHost(child, env, if (child.sharesRow()) Modifier.weight(1f) else Modifier)
            }
        }
    }
}

/** Children one under another. A scroll child takes the height that is left, unless its place fixes one. */
@Composable
internal fun SkinColumnBlock(block: SkinBlock.Column, env: SkinEnv, modifier: Modifier) {
    Column(
        modifier = modifier.skinBlockSize(block.place, fillWidth = true),
        verticalArrangement = Arrangement.spacedBy(block.gapDp.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        block.blocks.forEach { child ->
            if (child is SkinBlock.Space && child.grow) {
                if (child.place.isVisible(env)) Spacer(Modifier.weight(1f))
            } else {
                val fillsRest = child is SkinBlock.Scroll && child.place.heightDp == null
                SkinBlockHost(child, env, if (fillsRest) Modifier.weight(1f) else Modifier)
            }
        }
    }
}

/** Children laid over one another; each one's own place moves it from the anchor of [SkinBlock.Stack.align]. */
@Composable
internal fun SkinStackBlock(block: SkinBlock.Stack, env: SkinEnv, modifier: Modifier) {
    val anchor = when (block.align) {
        SkinAlign.Start -> Alignment.TopStart
        SkinAlign.Center -> Alignment.TopCenter
        SkinAlign.End -> Alignment.TopEnd
    }
    val fixedHeight = block.heightDp
    Box(
        modifier = modifier
            .skinBlockSize(block.place, fillWidth = true)
            .then(if (fixedHeight != null) Modifier.height(fixedHeight.dp) else Modifier),
        contentAlignment = anchor,
    ) {
        block.blocks.forEach { SkinBlockHost(it, env) }
    }
}

/** A vertically scrolling column of children. */
@Composable
internal fun SkinScrollBlock(block: SkinBlock.Scroll, env: SkinEnv, modifier: Modifier) {
    Column(
        modifier = modifier
            .skinBlockSize(block.place, fillWidth = true)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(block.gapDp.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        block.blocks.forEach { SkinBlockHost(it, env) }
    }
}

/**
 * A rounded panel around its children. `glass` gives a translucent white fill with a fine white edge. An action makes
 * the whole panel a button that calls the player's matching action.
 */
@Composable
internal fun SkinBoxBlock(block: SkinBlock.Box, env: SkinEnv, modifier: Modifier) {
    val shape = RoundedCornerShape(block.cornerDp.dp)
    val fillColor: Color = if (block.glass) {
        Color.White.copy(alpha = 0.10f)
    } else {
        block.fill.resolve(env, Color.Transparent)
    }
    val strokeColor: Color? = when {
        block.glass -> Color.White.copy(alpha = 0.14f)
        block.stroke != null -> block.stroke.resolve(env, Color.White)
        else -> null
    }
    val strokeWidth: Float = when {
        block.glass -> 1f
        block.stroke != null && block.strokeDp > 0f -> block.strokeDp
        block.stroke != null -> 1f
        else -> 0f
    }
    val clickable = block.action != null
    val onClick: () -> Unit = block.action?.let { skinActionFor(env.actions, it) } ?: {}
    Column(
        modifier = modifier
            .skinBlockSize(block.place, fillWidth = true)
            .then(if (clickable) Modifier.heightIn(min = 44.dp) else Modifier)
            .clip(shape)
            .background(fillColor, shape)
            .then(
                if (strokeWidth > 0f && strokeColor != null) Modifier.border(strokeWidth.dp, strokeColor, shape)
                else Modifier
            )
            .then(if (clickable) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(block.paddingDp.dp),
        verticalArrangement = Arrangement.spacedBy(block.gapDp.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        block.blocks.forEach { SkinBlockHost(it, env) }
    }
}

/** The bar's plate only: a rounded strip at the width of its parent. Its children (if any) are not drawn here. */
@Composable
internal fun SkinBottomBarBlock(block: SkinBlock.BottomBar, env: SkinEnv, modifier: Modifier) {
    val shape = RoundedCornerShape(block.cornerDp.dp)
    val fixedWidth = block.place.widthDp
    val fillColor: Color = if (block.glass) {
        Color.White.copy(alpha = 0.10f)
    } else {
        block.fill.resolve(env, Color.White.copy(alpha = 0.08f))
    }
    val ink = block.color.resolve(env, Color.White)
    val soft = ink.copy(alpha = ink.alpha * 0.6f)
    val surface = Modifier
        .clip(shape)
        .background(fillColor, shape)
        .then(if (block.glass) Modifier.border(1.dp, Color.White.copy(alpha = 0.14f), shape) else Modifier)
    val lyricsLabel = stringResource(Res.string.music_ui_lyrics)
    val queueLabel = stringResource(Res.string.music_np_queue)
    Row(
        modifier = modifier
            .then(if (fixedWidth != null) Modifier.width(fixedWidth.dp) else Modifier.fillMaxWidth())
            .height(block.heightDp.dp)
            .skinPlace(block.place),
        horizontalArrangement = Arrangement.spacedBy(block.gapDp.dp),
    ) {
        if (block.style == "cards") {
            // the line being sung, and the song that comes next
            val ready = env.lyricsState as? MusicLyricsViewModel.State.Ready
            val lines = ready?.lyrics?.lines.orEmpty()
            val timed = ready?.lyrics?.hasTiming == true
            val at = if (timed && lines.isNotEmpty()) lines.indexOfLast { it.timeMs <= env.lyricsPositionMs }.coerceAtLeast(0) else 0
            val sung = lines.getOrNull(at)?.text.orEmpty()
            val next = env.state.queue.getOrNull(env.state.index + 1)
            Column(
                Modifier.weight(1f).fillMaxHeight().then(surface).clickable(onClick = env.actions.onOpenLyrics)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(lyricsLabel, color = soft, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(sung, color = ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Column(
                Modifier.weight(1f).fillMaxHeight().then(surface).clickable(onClick = env.actions.onQueue)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(stringResource(Res.string.youtube_watch_up_next), color = soft, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(next?.title.orEmpty(), color = ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        } else {
            // a volume bar is drawn as the same two buttons: the player's own volume lives in its More menu
            listOf(
                Triple(Icons.Default.Lyrics, lyricsLabel, env.actions.onOpenLyrics),
                Triple(NpIcons.Queue, queueLabel, env.actions.onQueue),
            ).forEach { (icon, label, action) ->
                Row(
                    Modifier.weight(1f).fillMaxHeight().then(surface).clickable(onClick = action).padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(label, color = ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
        }
    }
}
