package com.nuvio.app.music

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import com.nuvio.app.music.engine.data.YtMusicRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs

/**
 * The banner at the top of Home: full-bleed artwork, soft and a little blurred, fading into black, with a
 * small label, a large title and a Play pill at the bottom left. It turns by itself every
 * [MusicHomeHeroIntervalMs] (a soft crossfade with a slight zoom and blur), can be swiped by hand, and
 * stands still while a finger is on it, while the app is in the background, while it is scrolled out of view
 * and while the list scrolls. With animation switched off in Music settings it does not turn on its own.
 */
@Composable
internal fun MusicHomeHeroPager(
    slides: List<MusicHomeHeroSlide>,
    height: Dp,
    onScreen: Boolean,
    listScrolling: Boolean,
    onPlay: (MusicHomeHeroSlide) -> Unit,
    onOpen: (MusicHomeHeroSlide) -> Unit,
    modifier: Modifier = Modifier,
    /** The height of the status bar and the folded header over the artwork; the picture is darkened a little behind them. */
    topInset: Dp = 0.dp,
) {
    if (slides.isEmpty()) return
    val count = slides.size
    // the banner eases in when Home opens: the picture settles from a slight zoom and rises out of the dark
    val reveal = remember { androidx.compose.animation.core.Animatable(0f) }
    val revealScale = LocalMotionScale.current
    LaunchedEffect(Unit) {
        reveal.animateTo(
            1f,
            tween(motionDuration(900, revealScale), easing = androidx.compose.animation.core.CubicBezierEasing(0.2f, 0f, 0f, 1f))
        )
    }
    val pagerState = rememberPagerState(pageCount = { slides.size })
    val motionScale = LocalMotionScale.current
    var touching by remember { mutableStateOf(false) }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var resumed by remember { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumed = true }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { resumed = false }

    val paused = heroPaused(touching, resumed, onScreen, listScrolling)
    val auto = heroAutoAdvances(count, motionScale, paused)
    val settled = pagerState.settledPage
    LaunchedEffect(settled, auto, count) {
        if (!auto) return@LaunchedEffect
        delay(MusicHomeHeroIntervalMs)
        // Once it starts, the turn finishes even if the app pauses it half way, so no slide is left blended.
        withContext(NonCancellable) {
            pagerState.animateScrollToPage(
                page = nextHeroIndex(pagerState.currentPage, count),
                animationSpec = tween(motionDuration(800, motionScale)),
            )
        }
    }

    val currentIndex = clampHeroIndex(pagerState.currentPage, count)
    val currentSlide = slides[currentIndex]
    val tint = rememberSongColor(currentSlide.coverUrl ?: currentSlide.title) ?: Color.Transparent
    val glow by animateColorAsState(tint, motionTween(700), label = "homeHeroGlow")
    val blurRadius = LocalMotionBlurRadius.current

    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .clipToBounds()
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    touching = true
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                    } while (event.changes.any { it.pressed })
                    touching = false
                }
            }
    ) {
        // The glow takes the colour of the slide in front. It sits behind the picture, so it lights the space above it and never washes over it.
        Box(
            Modifier
                .fillMaxWidth()
                .height(280.dp)
                .drawBehind {
                    if (glow.alpha > 0f) {
                        drawRect(
                            Brush.radialGradient(
                                colors = listOf(glow.copy(alpha = 0.55f), Color.Transparent),
                                center = Offset(size.width * 0.5f, 0f),
                                radius = size.width * 0.95f,
                            )
                        )
                    }
                }
        )
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
            userScrollEnabled = count > 1,
            key = { slides.getOrNull(it)?.key ?: it },
        ) { page ->
            HeroSlidePage(
                slide = slides[page],
                page = page,
                pagerState = pagerState,
                blurRadius = blurRadius,
                topInset = topInset,
                reveal = { reveal.value },
                onPlay = { onPlay(slides[page]) },
                onOpen = { onOpen(slides[page]) },
            )
        }
        if (count > 1) {
            HeroIndicator(
                count = count,
                current = currentIndex,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 20.dp, bottom = 93.dp)
            )
        }
    }
}

/**
 * One slide. The pager's own sideways slide is cancelled, so slides crossfade in place: the page
 * fades, grows a little and softens as it leaves, and does the reverse as it arrives, following the finger
 * when swiped and the animation when it turns by itself.
 */
@Composable
private fun HeroSlidePage(
    slide: MusicHomeHeroSlide,
    page: Int,
    pagerState: PagerState,
    blurRadius: Float,
    topInset: Dp,
    reveal: () -> Float,
    onPlay: () -> Unit,
    onOpen: () -> Unit,
) {
    val playLabel = stringResource(Res.string.music_shell_play)
    val openLabel = stringResource(Res.string.youtube_ui_open)
    val detailsLabel = stringResource(Res.string.settings_meta_details)
    val label = when (slide.kind) {
        MusicHomeHeroKind.BECAUSE -> stringResource(
            if (slide.reasonIsArtist) Res.string.music_because_listen_to else Res.string.music_because_like
        )
        MusicHomeHeroKind.ON_REPEAT -> stringResource(Res.string.music_home_on_repeat)
        MusicHomeHeroKind.JUMP_BACK_IN -> stringResource(Res.string.music_ui_jump_back_in)
        MusicHomeHeroKind.NEW_FROM_ARTIST ->
            stringResource(Res.string.music_homex_label_new_from, slide.subtitle).trim()
        MusicHomeHeroKind.YOUR_MIX -> stringResource(Res.string.music_homex_label_your_mix)
    }
    val title = when {
        slide.mixNumber != null -> stringResource(Res.string.music_home_daily_mix_number, slide.mixNumber)
        slide.discoverWeekly -> stringResource(Res.string.music_discover_weekly)
        else -> slide.title
    }
    val subtitle = if (slide.kind == MusicHomeHeroKind.NEW_FROM_ARTIST) "" else slide.subtitle.withoutMusicServiceBrand()
    val canPlay = slide.queue.isNotEmpty()
    // A song that is a music video has only a video frame for a picture, which is soft when it fills the banner.
    // The song version's own cover is used instead, once it is known (looked up here the first time).
    val lead = slide.queue.firstOrNull()
    var songCover by remember(slide.key) {
        mutableStateOf(
            lead?.takeIf { it.isVideo }
                ?.let { YtMusicRepository.cachedAudioVersion(it.videoId) }
                ?.takeIf { !it.isVideo }
                ?.thumbnailUrl
        )
    }
    LaunchedEffect(slide.key) {
        if (lead != null && lead.isVideo && songCover == null) {
            val audio = withContext(Dispatchers.IO) { runCatching { YtMusicRepository.resolveAudio(lead) }.getOrNull() }
            if (audio != null && !audio.isVideo) songCover = audio.thumbnailUrl
        }
    }
    // Slides overlap, so only the one in front takes touches and is read aloud.
    val interactive = pagerState.currentPage == page

    Box(
        Modifier
            .fillMaxSize()
            .then(if (interactive) Modifier else Modifier.clearAndSetSemantics { })
            .graphicsLayer {
                val offset = (pagerState.currentPage - page) + pagerState.currentPageOffsetFraction
                val distance = abs(offset).coerceIn(0f, 1f)
                translationX = offset * size.width
                alpha = 1f - distance * distance
                val zoom = 1f + 0.06f * distance
                scaleX = zoom
                scaleY = zoom
                val radius = distance * blurRadius
                renderEffect = if (radius > 0.5f && Build.VERSION.SDK_INT >= 31) {
                    BlurEffect(radius, radius, TileMode.Decal)
                } else {
                    null
                }
            }
    ) {
        // The picture fills the banner to the top of the screen, behind the status bar and the folded header. Its bottom
        // edge dissolves into the page, and a shade at the top and a vignette keep the header and the title readable.
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val t = reveal()
                    alpha = t
                    val settle = 1.07f - 0.07f * t
                    scaleX = settle
                    scaleY = settle
                }
                .clipToBounds()
                .musicEdgeFade(bottom = 84.dp)
        ) {
            // sharp: the banner shows the artwork at the size it was drawn, no blur and no stretching
            MusicArtwork(
                url = songCover ?: slide.coverUrl,
                modifier = Modifier.fillMaxSize(),
                cornerRadius = 0.dp,
                iconSize = 64.dp,
                artworkPx = 1600,
                preferHighResolutionVideoThumbnail = true,
            )
            Box(Modifier.fillMaxSize().background(heroScrimBrush()))
            if (topInset > 0.dp) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(topInset + 48.dp)
                        .background(
                            Brush.verticalGradient(
                                0f to Color.Black.copy(alpha = 0.50f),
                                0.35f to Color.Black.copy(alpha = 0.34f),
                                0.7f to Color.Black.copy(alpha = 0.12f),
                                1f to Color.Transparent,
                            )
                        )
                )
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .drawBehind {
                        drawRect(
                            Brush.radialGradient(
                                colorStops = arrayOf(
                                    0f to Color.Transparent,
                                    0.55f to Color.Transparent,
                                    0.9f to Color.Black.copy(alpha = 0.18f),
                                    1f to Color.Black.copy(alpha = 0.40f),
                                ),
                                center = Offset(size.width / 2f, size.height * 0.46f),
                                radius = maxOf(size.width, size.height) * 0.78f,
                            )
                        )
                    }
            )
        }
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .padding(start = 20.dp, end = 76.dp, bottom = 74.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Text(
                    text = label,
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (slide.reason.isNotBlank()) {
                    if (!slide.reasonCoverUrl.isNullOrBlank()) {
                        MusicArtwork(
                            url = slide.reasonCoverUrl,
                            modifier = Modifier.size(22.dp),
                            cornerRadius = if (slide.reasonIsArtist) 11.dp else 5.dp,
                            iconSize = 12.dp,
                            artworkPx = 120,
                        )
                    }
                    Text(
                        text = slide.reason,
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                }
            }
            Text(
                text = title,
                color = MusicPalette.text,
                fontFamily = MusicDisplay,
                fontSize = 30.sp,
                lineHeight = 33.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-1.0).sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp)
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    color = Color.White.copy(alpha = 0.62f),
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (canPlay) {
                    HeroPill(playLabel, primary = true, withPlayIcon = true, enabled = interactive, onClick = onPlay)
                    if (slide.open != null) {
                        HeroPill(detailsLabel, primary = false, withPlayIcon = false, enabled = interactive, onClick = onOpen)
                    }
                } else if (slide.open != null) {
                    HeroPill(openLabel, primary = true, withPlayIcon = false, enabled = interactive, onClick = onOpen)
                }
            }
        }
    }
}

@Composable
private fun HeroPill(label: String, primary: Boolean, withPlayIcon: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val shape = CircleShape
    val content = if (primary) Color.Black else MusicPalette.text
    Row(
        Modifier
            .height(44.dp)
            .clip(shape)
            .background(if (primary) Color.White else Color.White.copy(alpha = 0.16f))
            .semantics {
                role = Role.Button
                contentDescription = label
            }
            .homeFocusRing(shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (withPlayIcon) {
            Icon(
                Icons.Default.PlayArrow,
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(22.dp)
            )
        }
        Text(text = label, color = content, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** A thin segmented bar at the bottom right: one short capsule per slide, the current one longer and bright. */
@Composable
private fun HeroIndicator(count: Int, current: Int, modifier: Modifier = Modifier) {
    val description = stringResource(Res.string.music_homex_slide_position, current + 1, count)
    Row(
        modifier.semantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        repeat(count) { index ->
            val selected = index == current
            val width by animateDpAsState(
                targetValue = if (selected) 22.dp else 6.dp,
                animationSpec = motionTween(250),
                label = "heroIndicatorWidth",
            )
            Box(
                Modifier
                    .size(width = width, height = 4.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = if (selected) 0.95f else 0.35f))
            )
        }
    }
}
