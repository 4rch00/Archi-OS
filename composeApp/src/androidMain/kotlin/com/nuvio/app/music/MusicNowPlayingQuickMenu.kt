package com.nuvio.app.music

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import kotlin.math.PI
import kotlin.math.sin

/** One action in the quick menu on the player: a round button with its name beside it. [on] lights it. */
internal data class NpQuickItem(
    val key: String,
    val label: String,
    val icon: ImageVector,
    val on: Boolean = false,
    val enabled: Boolean = true,
    /** False for the ones you press more than once (Repeat) or that show their state (Music video). */
    val closeOnTap: Boolean = true,
    val onClick: () -> Unit,
)

/** The small chevron beside the heart that opens the quick menu; it turns over while the menu is open. */
@Composable
internal fun NpQuickChevron(
    open: Boolean,
    label: String,
    onClick: () -> Unit,
    onBounds: (Rect) -> Unit,
    modifier: Modifier = Modifier,
) {
    val turn by animateFloatAsState(
        targetValue = if (open) 180f else 0f,
        animationSpec = motionSpring(dampingRatio = 0.6f, stiffness = 420f),
        label = "npQuickChevron"
    )
    val haptics = rememberMusicHaptics()
    Box(
        modifier
            .size(44.dp)
            .onGloballyPositioned { onBounds(it.boundsInRoot()) }
            .clip(CircleShape)
            .background(if (open) Color(0x66FFFFFF) else NpColors.CircleButton)
            .semantics {
                role = Role.Button
                contentDescription = label
            }
            .clickable {
                haptics.play(MusicHapticCue.TOGGLE)
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            Icons.Default.KeyboardArrowUp,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(24.dp).graphicsLayer { rotationZ = turn }
        )
    }
}

/**
 * The quick menu: the actions rise out of the chevron one after another, the one nearest it first, each a round button
 * with its name beside it, and the names swell as the menu opens and settle. Tap away to close it. It is laid over the
 * whole player so nothing clips it; [anchor] is where the chevron is.
 */
@Composable
internal fun NpQuickMenuOverlay(
    open: Boolean,
    anchor: Rect?,
    rootWidthPx: Float,
    rootHeightPx: Float,
    items: List<NpQuickItem>,
    onDismiss: () -> Unit,
) {
    val motion = LocalMotionScale.current
    val haptics = rememberMusicHaptics()
    val appear = remember { mutableStateMapOf<String, Animatable<Float, androidx.compose.animation.core.AnimationVector1D>>() }
    items.forEach { appear.getOrPut(it.key) { Animatable(0f) } }
    val keys = items.map { it.key }
    LaunchedEffect(open, keys) {
        coroutineScope {
            items.forEachIndexed { index, item ->
                val a = appear[item.key] ?: return@forEachIndexed
                val fromBottom = items.size - 1 - index
                launch {
                    if (motion <= 0f) {
                        a.snapTo(if (open) 1f else 0f)
                    } else {
                        delay(if (open) fromBottom * 45L else index * 28L)
                        a.animateTo(
                            targetValue = if (open) 1f else 0f,
                            animationSpec = spring(
                                dampingRatio = if (open) 0.55f else 1f,
                                stiffness = if (open) 420f else 700f
                            )
                        )
                    }
                }
            }
        }
    }
    // the names swell as the menu opens or closes and settle back
    val swell = remember { Animatable(1f) }
    var first by remember { androidx.compose.runtime.mutableStateOf(true) }
    LaunchedEffect(open) {
        if (first) {
            first = false
            return@LaunchedEffect
        }
        if (motion > 0f) {
            swell.animateTo(1.22f, tween(130))
            swell.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = 360f))
        }
    }
    val progress = items.maxOfOrNull { appear[it.key]?.value ?: 0f } ?: 0f
    val shown = open || items.any { (appear[it.key]?.value ?: 0f) > 0.001f }
    if (!shown || anchor == null) return

    val density = LocalDensity.current
    val endGap = with(density) { (rootWidthPx - anchor.right).coerceAtLeast(0f).toDp() }
    val bottomGap = with(density) { (rootHeightPx - anchor.top).coerceAtLeast(0f).toDp() } + 10.dp

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = progress.coerceIn(0f, 1f) }
                .background(Color(0x66000000))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
        )
        Column(
            Modifier
                .align(Alignment.BottomEnd)
                .padding(end = endGap, bottom = bottomGap),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items.forEachIndexed { index, item ->
                val a = (appear[item.key]?.value ?: 0f)
                val fromBottom = items.size - 1 - index
                Row(
                    Modifier.graphicsLayer {
                        alpha = a.coerceIn(0f, 1f)
                        // each one comes up out of the chevron
                        translationY = (1f - a) * (fromBottom + 1) * 54.dp.toPx()
                        val scale = 0.55f + 0.45f * a
                        scaleX = scale
                        scaleY = scale
                        transformOrigin = TransformOrigin(1f, 1f)
                    },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = item.label,
                        color = Color.White.copy(alpha = if (item.enabled) 1f else 0.5f),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        modifier = Modifier.graphicsLayer {
                            scaleX = swell.value
                            scaleY = swell.value
                            transformOrigin = TransformOrigin(1f, 0.5f)
                        }
                    )
                    Box(
                        Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    item.on -> Color.White
                                    else -> Color(0xFF2E2E31)
                                }
                            )
                            .graphicsLayer { alpha = if (item.enabled) 1f else 0.45f }
                            .semantics {
                                role = Role.Button
                                contentDescription = item.label
                            }
                            .clickable(enabled = item.enabled) {
                                haptics.play(MusicHapticCue.TAP)
                                item.onClick()
                                if (item.closeOnTap) onDismiss()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            item.icon,
                            contentDescription = null,
                            tint = if (item.on) Color.Black else Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * "Mixing…" over the title while one song is being blended into the next: the letters ripple. It stays on for a couple of
 * seconds after the blend ends, so a short blend still reads as something that happened.
 */
@Composable
internal fun NpMixingLabel(modifier: Modifier = Modifier) {
    val mixing by MusicPlayer.mixing.collectAsState()
    var lingering by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(mixing) {
        if (mixing) {
            lingering = true
        } else if (lingering) {
            kotlinx.coroutines.delay(2_500L)
            lingering = false
        }
    }
    val animate = LocalMotionScale.current > 0f
    AnimatedVisibility(
        visible = mixing || lingering,
        modifier = modifier,
        enter = fadeIn(tween(220)) + slideInVertically(tween(260)) { it / 2 },
        exit = fadeOut(tween(260)) + slideOutVertically(tween(260)) { -it / 2 },
    ) {
        val wave by rememberInfiniteTransition(label = "npMixing").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart),
            label = "npMixingWave"
        )
        val text = stringResource(Res.string.music_np_mixing)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Icon(NpIcons.Mix, contentDescription = null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(13.dp))
            Row {
                text.forEachIndexed { i, ch ->
                    val phase = if (animate) sin(wave * 2f * PI.toFloat() - i * 0.6f) else 0f
                    Text(
                        text = ch.toString(),
                        color = Color.White.copy(alpha = 0.6f + 0.4f * (phase + 1f) / 2f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.graphicsLayer { translationY = phase * -1.6.dp.toPx() }
                    )
                }
            }
        }
    }
}

/** How far up the art's lower edge dissolves into its own blurred reflection. */
internal val NpArtBottomFade = 130.dp

/**
 * The page behind the player: a blurred copy of the art, and under it the same copy turned over at the art's bottom
 * edge, darkening with distance. The sharp art above dissolves into it, so the art runs into the page with no line
 * and the page takes its colours from the art. Needs real blurring (Android 12 and up).
 */
@Composable
internal fun NpArtMirror(
    url: String?,
    artHeight: Dp,
    totalHeight: Dp,
    fadeHeight: Dp,
    modifier: Modifier = Modifier,
) {
    val below = (totalHeight - artHeight).coerceAtLeast(0.dp)
    androidx.compose.animation.Crossfade(
        targetState = url,
        animationSpec = motionTween(600),
        modifier = modifier.fillMaxWidth().height(totalHeight),
        label = "npMirror"
    ) { shown ->
        Box(Modifier.fillMaxSize().clipToBounds()) {
            // the art and its reflection are blurred as one picture, so no seam shows where they meet
            Box(
                Modifier
                    .fillMaxWidth()
                    .requiredHeight(artHeight * 2)
                    .blur(34.dp, BlurredEdgeTreatment.Unbounded)
            ) {
                // while the music video plays in the picture, the reflection moves with it
                val frame = MusicHeroVideo.frame
                NpMirrorPicture(shown, frame, Modifier.fillMaxWidth().height(artHeight).align(Alignment.TopStart))
                NpMirrorPicture(
                    shown,
                    frame,
                    Modifier
                        .fillMaxWidth()
                        .height(artHeight)
                        .align(Alignment.BottomStart)
                        .graphicsLayer {
                            scaleY = -1f
                            transformOrigin = TransformOrigin(0.5f, 0.5f)
                        }
                )
            }
            // darker with distance from the art, so the controls read on any picture; clear at the seam
            val span = below + fadeHeight
            val seam = if (span > 0.dp) (fadeHeight / span).coerceIn(0f, 0.9f) else 0f
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(span)
                    .offset(y = artHeight - fadeHeight)
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = 0f),
                            seam to Color.Black.copy(alpha = 0.12f),
                            (seam + 1f) / 2f to Color.Black.copy(alpha = 0.56f),
                            1f to Color.Black.copy(alpha = 0.88f)
                        )
                    )
            )
        }
    }
}

/** One copy of the picture for the reflection: the video's latest grab while it plays, the cover otherwise. */
@Composable
private fun NpMirrorPicture(url: String?, frame: androidx.compose.ui.graphics.ImageBitmap?, modifier: Modifier) {
    // with a video on, a gap between two frames leaves the reflection dark rather than showing the cover
    val videoOn by MusicHeroVideo.showing.collectAsState()
    if (frame != null) {
        androidx.compose.foundation.Image(
            bitmap = frame,
            contentDescription = null,
            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            modifier = modifier
        )
    } else if (!videoOn) {
        MusicArtwork(
            url = url,
            modifier = modifier,
            cornerRadius = 0.dp,
            iconSize = 1.dp,
            artworkPx = 640,
            preferHighResolutionVideoThumbnail = true
        )
    }
}

/** The sleep timer: the player stops by itself after the time you choose. */
@Composable
internal fun NpSleepSheet(onDismiss: () -> Unit) {
    val playback by MusicPlayer.state.collectAsState()
    val options = listOf<Int?>(null, 5, 15, 30, 45, 60, 90)
    val remaining = playback.sleepTimerRemainingMs
    val running = playback.sleepTimerMinutes != null && remaining != null
    SrcSheet(
        title = stringResource(Res.string.music_settings_sleep_timer),
        subtitle = if (running) stringResource(Res.string.music_np_sleep_left, formatMusicTime(remaining ?: 0L)) else null,
        onDismiss = onDismiss
    ) {
        options.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { minutes ->
                    val selected = minutes == playback.sleepTimerMinutes
                    SrcPill(
                        label = if (minutes == null) {
                            stringResource(Res.string.music_np_sleep_off)
                        } else {
                            stringResource(Res.string.music_setp_minutes_long, minutes)
                        },
                        onClick = {
                            MusicPlayer.setSleepTimer(minutes)
                            onDismiss()
                        },
                        style = if (selected) SrcPillStyle.Main else SrcPillStyle.Quiet,
                        modifier = Modifier.weight(1f)
                    )
                }
                repeat(3 - row.size) { androidx.compose.foundation.layout.Spacer(Modifier.weight(1f)) }
            }
        }
    }
}
