package com.nuvio.tv.ui.screens.curio

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.nuvio.tv.keyboard.KeyboardDialog as Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.nuvio.tv.R
import com.nuvio.tv.core.curio.contract.CurioDiceEra
import com.nuvio.tv.core.curio.contract.CurioDiceFilter
import com.nuvio.tv.core.curio.contract.CurioDiceLength
import com.nuvio.tv.core.curio.contract.CurioPick
import com.nuvio.tv.core.player.LocalBackgroundTrailerController
import com.nuvio.tv.ui.screens.home.ModernHeroMediaLayer
import com.nuvio.tv.ui.theme.InterFamily
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow

/** What the dice sheet can ask of the page. */
internal class DiceActions(
    val onFilter: (CurioDiceFilter) -> Unit,
    val onRoll: () -> Unit,
    val onLoosen: () -> Unit,
    val onBack: () -> Unit,
    val onPlay: (CurioPick) -> Unit,
    val onDetails: (CurioPick) -> Unit,
    val onNotForMe: () -> Unit,
    val onGoTo: (CurioPick) -> Unit,
    /** An answer to the question on screen. */
    val onAnswer: (CurioDiceFilter) -> Unit,
    /** Reopens one question from the summary. */
    val onStep: (DiceStep) -> Unit,
    val onMore: () -> Unit,
    /** How many titles a filter would leave, for the counts beside the answers. */
    val countFor: (CurioDiceFilter) -> Int,
    /** Opens the pick's trailer full screen over the reveal. */
    val onTrailer: (CurioPick) -> Unit,
    /** Closes that trailer. */
    val onCloseTrailer: () -> Unit,
)

private val ReelCardWidth = 130.dp
private val ReelCardHeight = 195.dp
private val ReelGap = 20.dp

/** Fast at first, then a long crawl onto the pick: the last second moves almost no distance. */
private val QuintOut = Easing { t -> 1f - (1f - t).pow(5) }

/**
 * Roll the dice: a sheet over the page with one question at a time, a summary, the roll, and the reveal.
 *
 * The questions are cards on a small stack; Ready shows the answers beside a die. Roll slows a reel of covers
 * onto the pick over about six and a half seconds, and the reveal shows the poster beside the title, the reason
 * and Play, Roll again, Trailer, Details and Not for me. With reduced motion on, a short fade stands in for the
 * reel and the sound is off; on a device with little memory the reel is shorter and plainer. Back closes the
 * trailer, then the reveal, then the sheet.
 */
@Composable
internal fun CurioDiceSheet(
    state: DiceState,
    actions: DiceActions,
    reducedMotion: Boolean,
    soundOn: Boolean,
    trailer: CurioViewModel.DiceTrailer? = null,
    trailerMuted: Boolean = false,
    diceLogo: CurioViewModel.DiceLogo? = null,
) {
    if (!state.open) return
    val context = LocalContext.current
    val lowRam = com.nuvio.tv.ui.screens.settings.MemoryBudget.isLowRamTier
    // The posters the reel will pass are loaded ahead of time, so the spin holds its frame rate on a Fire Stick.
    LaunchedEffect(state.reel, state.landing, state.preview) {
        // A short reel passes fewer covers, so only those are loaded.
        (state.reel.take(if (lowRam) 25 else 36) + state.preview + listOfNotNull(state.landing)).mapNotNull { it.poster }.distinct().forEach { url ->
            runCatching { SingletonImageLoader.get(context).enqueue(ImageRequest.Builder(context).data(url).build()) }
        }
    }
    // The sounds are made once per opening of the sheet and let go when it closes.
    val sfx = remember { CurioDiceSfx(context) }
    DisposableEffect(Unit) { onDispose { sfx.release() } }
    // The dice rattle as the roll starts.
    LaunchedEffect(state.rollId) {
        if (state.phase == DicePhase.Spinning && soundOn && !reducedMotion) sfx.roll()
    }
    // The glow behind the sheet takes the chosen mood's colour, easing from one to the next.
    val hue by animateFloatAsState(
        targetValue = state.filter.mood?.let { MoodHues[it] } ?: 265f,
        animationSpec = tween(if (reducedMotion) 0 else 900),
        label = "dice-hue",
    )

    Dialog(
        onDismissRequest = actions.onBack,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(Modifier.fillMaxSize().drawBehind { drawCurioBackdrop(size.width, size.height, hue) }) {
            when (state.phase) {
                DicePhase.Filters -> DiceQuestions(state, actions, reducedMotion)
                DicePhase.NoMatch -> DiceNoMatch(state, actions)
                DicePhase.Spinning -> DiceReel(state, reducedMotion, lowRam, soundOn, sfx)
                DicePhase.Reveal -> DiceReveal(state, actions, reducedMotion, trailer, trailerMuted, diceLogo)
            }
        }
    }
}

// ── The roll ───────────────────────────────────────────────────────────────────────────────────────────

/**
 * Covers pass through one window like a slot reel, slow down, and stop inside a frame on the pick. With reduced
 * motion the window just fades the pick in. On a low-memory device the reel is shorter and the covers do not
 * scale or fade as they pass.
 */
@Composable
private fun DiceReel(state: DiceState, reducedMotion: Boolean, lowRam: Boolean, soundOn: Boolean, sfx: CurioDiceSfx) {
    val landing = state.landing
    if (landing == null) {
        Box(Modifier.fillMaxSize())
        return
    }
    if (reducedMotion) {
        val fade = remember(state.rollId) { Animatable(0f) }
        LaunchedEffect(state.rollId) { fade.animateTo(1f, tween(CurioDiceModel.FADE_MS.toInt())) }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            DicePoster(landing, 150.dp, 225.dp, Modifier.alpha(fade.value))
        }
        return
    }

    val landingIndex = if (lowRam) 18 else 30
    val strip = remember(state.rollId) {
        val base = state.reel.filter { it.key != landing.key }.ifEmpty { listOf(landing) }
        List(landingIndex + 6) { i -> if (i == landingIndex) landing else base[i % base.size] }
    }
    val progress = remember(state.rollId) { Animatable(0f) }
    var landed by remember(state.rollId) { mutableStateOf(false) }
    LaunchedEffect(state.rollId) {
        progress.animateTo(1f, tween(if (lowRam) CurioDiceModel.REEL_LOW_RAM_MS.toInt() else CurioDiceModel.REEL_MS.toInt(), easing = QuintOut))
        landed = true
        if (soundOn) sfx.land()
    }
    // A tick for every cover that passes the frame, once the dice have had their moment. The reel is one card per
    // step of progress, so the cover under the frame is the progress times the landing index.
    LaunchedEffect(state.rollId) {
        if (!soundOn) return@LaunchedEffect
        val startedAt = System.currentTimeMillis()
        snapshotFlow { (progress.value * landingIndex).toInt() }
            .distinctUntilChanged()
            .collect { if (System.currentTimeMillis() - startedAt > 450L && it < landingIndex) sfx.tick() }
    }
    val spin = rememberInfiniteTransition(label = "reel-spin")
    val turn by spin.animateFloat(0f, 360f, infiniteRepeatable(tween(1_100, easing = LinearEasing), RepeatMode.Restart), label = "reel-turn")

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.align(Alignment.TopCenter).padding(top = 85.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Casino, contentDescription = null, tint = StudioInk, modifier = Modifier.size(31.dp).rotate(if (landed) 0f else turn))
                Spacer(Modifier.width(11.dp))
                Text(
                    stringResource(R.string.curio_dice_rolling), color = StudioInk, fontFamily = InterFamily,
                    fontSize = 29.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.02).em,
                )
            }
            Spacer(Modifier.height(5.dp))
            Text(answersLine(state), color = StudioInk2, fontFamily = InterFamily, fontSize = 13.sp)
        }

        BoxWithConstraints(Modifier.align(Alignment.TopStart).padding(top = 165.dp).fillMaxWidth().height(235.dp)) {
            val density = LocalDensity.current
            val stepPx = with(density) { (ReelCardWidth + ReelGap).toPx() }
            val cardPx = with(density) { ReelCardWidth.toPx() }
            val centerPx = with(density) { maxWidth.toPx() } / 2f
            val startX = centerPx - cardPx / 2f
            val endX = centerPx - (landingIndex * stepPx + cardPx / 2f)
            val near = with(density) { 150.dp.toPx() }
            val far = with(density) { 450.dp.toPx() }

            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        // The edges fade out, so covers come out of the dark and go back into it.
                        drawRect(
                            Brush.horizontalGradient(0f to Color.Transparent, 0.22f to Color.Black, 0.78f to Color.Black, 1f to Color.Transparent),
                            blendMode = BlendMode.DstIn,
                        )
                    },
            ) {
                Row(
                    Modifier
                        .padding(top = 20.dp)
                        .wrapContentWidth(Alignment.Start, unbounded = true)
                        .graphicsLayer { translationX = startX + (endX - startX) * progress.value },
                    horizontalArrangement = Arrangement.spacedBy(ReelGap),
                ) {
                    strip.forEachIndexed { index, pick ->
                        DicePoster(
                            pick, ReelCardWidth, ReelCardHeight,
                            Modifier.graphicsLayer {
                                if (!lowRam) {
                                    val x = startX + (endX - startX) * progress.value + index * stepPx + cardPx / 2f
                                    val d = abs(x - centerPx)
                                    val s = 1f + 0.12f * max(0f, 1f - d / near)
                                    scaleX = s
                                    scaleY = s
                                    alpha = 0.35f + 0.65f * max(0f, 1f - d / far)
                                }
                            },
                        )
                    }
                }
            }
            // The frame the pick stops in, with a notch above and below.
            Canvas(Modifier.align(Alignment.TopCenter).offset(y = 0.dp).size(153.dp, 236.dp)) {
                val frameTop = 10.dp.toPx()
                val frameHeight = 214.dp.toPx()
                drawRoundRect(
                    color = Color.White, topLeft = Offset(0f, frameTop), size = Size(size.width, frameHeight),
                    cornerRadius = CornerRadius(13.dp.toPx()), style = Stroke(width = 2.5.dp.toPx()),
                )
                val notch = 7.dp.toPx()
                val up = Path().apply {
                    moveTo(size.width / 2f - notch, frameTop - 2.dp.toPx()); lineTo(size.width / 2f + notch, frameTop - 2.dp.toPx())
                    lineTo(size.width / 2f, frameTop - 2.dp.toPx() - notch); close()
                }
                val down = Path().apply {
                    moveTo(size.width / 2f - notch, frameTop + frameHeight + 2.dp.toPx()); lineTo(size.width / 2f + notch, frameTop + frameHeight + 2.dp.toPx())
                    lineTo(size.width / 2f, frameTop + frameHeight + 2.dp.toPx() + notch); close()
                }
                drawPath(up, Color.White)
                drawPath(down, Color.White)
            }
        }

        val landedAlpha by animateFloatAsState(if (landed) 1f else 0f, tween(500), label = "landed")
        Column(
            Modifier.align(Alignment.TopCenter).padding(top = 418.dp).alpha(landedAlpha),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(landing.title, color = StudioInk, fontFamily = InterFamily, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(landing.year?.toString(), kindWord(landing)).joinToString(" · "),
                color = StudioInk3, fontFamily = InterFamily, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun kindWord(pick: CurioPick): String =
    if (pick.kind == com.nuvio.tv.core.curio.contract.CurioTitleKind.Series) stringResource(R.string.curio_dice_series)
    else stringResource(R.string.curio_dice_films).removeSuffix("s")

/** "Films · Cozy · Any length": the answers the roll was made with. */
@Composable
private fun answersLine(state: DiceState): String = buildList {
    add(answerLabel(DiceStep.Type, state.filter))
    state.filter.mood?.let { add(answerLabel(DiceStep.Mood, state.filter)) }
    state.filter.length?.let { add(answerLabel(DiceStep.Length, state.filter)) }
    state.filter.genre?.let { add(it) }
    state.filter.era?.let { add(answerLabel(DiceStep.Era, state.filter)) }
}.joinToString(" · ")

// ── The reveal ─────────────────────────────────────────────────────────────────────────────────────────

@Composable
private fun DiceReveal(
    state: DiceState,
    actions: DiceActions,
    reducedMotion: Boolean,
    trailer: CurioViewModel.DiceTrailer?,
    trailerMuted: Boolean,
    diceLogo: CurioViewModel.DiceLogo?,
) {
    val pick = state.current ?: return
    val playFocus = remember { FocusRequester() }
    val trailerFocus = remember { FocusRequester() }
    val fade = remember(pick.key) { Animatable(0f) }
    val landIn = remember(pick.key) { Animatable(if (reducedMotion) 1f else 0f) }
    LaunchedEffect(pick.key) {
        launch { fade.animateTo(1f, tween(if (reducedMotion) CurioDiceModel.FADE_MS.toInt() else 250)) }
        launch { if (!reducedMotion) landIn.animateTo(1f, tween(900, easing = androidx.compose.animation.core.CubicBezierEasing(0.2f, 0.85f, 0.2f, 1f))) }
        delay(120)
        runCatching { playFocus.requestFocus() }
    }
    // When the trailer closes, focus goes back to its button.
    var trailerWasOpen by remember { mutableStateOf(false) }
    LaunchedEffect(trailer != null) {
        if (trailer != null) {
            trailerWasOpen = true
        } else if (trailerWasOpen) {
            trailerWasOpen = false
            runCatching { trailerFocus.requestFocus() }
        }
    }
    val hue = state.filter.mood?.let { MoodHues[it] } ?: 265f
    // The trailer plays on the right, where the poster is: the poster fades out as the trailer fades in, and back.
    val source = trailer?.source
    var heldSource by remember { mutableStateOf<com.nuvio.tv.data.trailer.TrailerPlaybackSource?>(null) }
    if (source != null) heldSource = source
    val trailerAlpha by animateFloatAsState(
        targetValue = if (source != null) 1f else 0f,
        animationSpec = tween(if (reducedMotion) 120 else 700),
        label = "dice-trailer-fade",
    )
    LaunchedEffect(trailerAlpha, source) { if (source == null && trailerAlpha <= 0.01f) heldSource = null }

    Box(Modifier.fillMaxSize().alpha(fade.value)) {
        (pick.backdrop ?: pick.poster)?.let {
            AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().alpha(0.42f))
        }
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color(0xE60D0D0D), 0.5f to Color(0x990D0D0D), 1f to Color(0x330D0D0D))))
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(215.dp).background(Brush.verticalGradient(0f to Color.Transparent, 0.86f to CurioBase)))

        // The roll's own cover lands on the right, as the reel stops on it.
        DicePoster(
            pick, 170.dp, 255.dp,
            Modifier
                .align(Alignment.TopStart)
                .offset(x = 700.dp, y = 88.dp)
                .graphicsLayer {
                    translationX = -(1f - landIn.value) * 260.dp.toPx()
                    val s = 0.78f + 0.22f * landIn.value
                    scaleX = s
                    scaleY = s
                    alpha = landIn.value * (1f - trailerAlpha)
                }
                .border(1.5.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(11.dp)),
            corner = 11.dp,
        )

        // The trailer, on the right as the Curio page's hero is: it melts into the page on its left and bottom edges.
        heldSource?.let { playing ->
            CompositionLocalProvider(LocalBackgroundTrailerController provides null) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .size(680.dp, 395.dp)
                        .graphicsLayer {
                            compositingStrategy = CompositingStrategy.Offscreen
                            alpha = trailerAlpha
                        }
                        .drawWithContent {
                            drawContent()
                            // A soft vignette: the picture melts away at the left, top and bottom, and a little at the right,
                            // so no edge of the video ever shows against the page.
                            drawRect(Brush.horizontalGradient(0f to Color.Transparent, 0.36f to Color.Black, 0.9f to Color.Black, 1f to Color(0x66000000)), blendMode = BlendMode.DstIn)
                            drawRect(
                                Brush.verticalGradient(0f to Color.Transparent, 0.26f to Color.Black, 0.62f to Color.Black, 1f to Color.Transparent),
                                blendMode = BlendMode.DstIn,
                            )
                        },
                ) {
                    ModernHeroMediaLayer(
                        heroBackdrop = { pick.backdrop ?: pick.poster },
                        enrichmentActive = { false },
                        shouldPlayHeroTrailer = { source != null },
                        heroTrailerFirstFrameRendered = { true },
                        heroTrailerUrl = { playing.videoUrl },
                        heroTrailerAudioUrl = { playing.audioUrl },
                        heroTrailerPlaybackKey = { playing.videoUrl },
                        muted = { trailerMuted },
                        isFullScreen = { false },
                        onTrailerEnded = actions.onCloseTrailer,
                        onFirstFrameRendered = {},
                        modifier = Modifier.fillMaxSize(),
                        requestWidthPx = 1280,
                        requestHeightPx = 720,
                        // As on Home: trailers carry black cinema bars top and bottom, and this crops them away.
                        trailerOverscanZoom = com.nuvio.tv.ui.screens.home.MODERN_TRAILER_OVERSCAN_ZOOM,
                    )
                    // The video is a surface a fade mask cannot reach, so the page's own colour is drawn over its edges
                    // instead: solid at the top and bottom, clear in the middle, and a soft edge at the left and right.
                    Box(
                        Modifier.fillMaxSize().background(
                            Brush.verticalGradient(
                                0f to CurioBase, 0.07f to CurioBase, 0.3f to Color.Transparent,
                                0.66f to Color.Transparent, 0.97f to CurioBase, 1f to CurioBase,
                            ),
                        ),
                    )
                    Box(
                        Modifier.fillMaxSize().background(
                            Brush.horizontalGradient(
                                0f to CurioBase, 0.1f to CurioBase.copy(alpha = 0.85f), 0.38f to Color.Transparent,
                                0.88f to Color.Transparent, 1f to CurioBase.copy(alpha = 0.55f),
                            ),
                        ),
                    )
                }
            }
        }
        // A short line while the trailer is looked up, or when the title has none.
        if (trailer != null && source == null) {
            Text(
                stringResource(if (trailer.loading) R.string.curio_dice_trailer_loading else R.string.curio_dice_trailer_none),
                color = StudioInk, fontFamily = InterFamily, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .align(Alignment.TopStart).offset(x = 700.dp, y = 350.dp)
                    .clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }

        // Back to the answers, and which roll this is.
        StudioButton(
            label = stringResource(R.string.curio_dice_answers),
            onClick = actions.onBack,
            tone = StudioTone.Soft,
            height = 31.dp,
            horizontalPadding = 14.dp,
            fontSize = 13.sp,
            icon = Icons.Filled.ChevronLeft,
            iconSize = 14.dp,
            modifier = Modifier.align(Alignment.TopStart).padding(start = StudioMargin, top = 27.dp),
        )
        Row(
            Modifier.align(Alignment.TopEnd).padding(end = StudioMargin, top = 27.dp).height(31.dp).clip(CircleShape)
                .background(Color.White.copy(alpha = 0.08f)).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Casino, contentDescription = null, tint = StudioInk, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                stringResource(R.string.curio_dice_roll_number, state.rerolls + 1),
                color = StudioInk, fontFamily = InterFamily, fontSize = 13.sp, fontWeight = FontWeight.Bold,
            )
        }

        Column(Modifier.align(Alignment.TopStart).padding(start = StudioMargin, top = 95.dp).width(480.dp)) {
            // What the roll was for: the mood's colour and the answers.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.height(24.dp).clip(CircleShape)
                        .background(Color.hsv(hue, 0.55f, 0.55f).copy(alpha = 0.55f))
                        .border(0.75.dp, Color.hsv(hue, 0.4f, 0.9f).copy(alpha = 0.5f), CircleShape)
                        .padding(start = 8.dp, end = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Casino, contentDescription = null, tint = StudioInk, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        stringResource(R.string.curio_dice_rolled_chip, answersLine(state)),
                        color = StudioInk, fontFamily = InterFamily, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.height(11.dp))
            // The title's own logo when there is one, in type when not; both sit in the same 58dp box.
            val found = diceLogo?.takeIf { it.key == pick.key }
            val logo = pick.logo ?: found?.url
            CurioTitleArt(
                title = pick.title, logo = logo, textAllowed = logo == null && found?.done == true,
                logoHeight = 66.dp, logoWidth = 340.dp, textSize = 34f, minTextSize = 24f,
                modifier = Modifier.widthIn(max = 480.dp),
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = listOfNotNull(
                    pick.year?.toString(),
                    pick.runtimeMinutes?.let { curioRuntime(it) },
                    pick.certification,
                    pick.rating?.let { "★ " + "%.1f".format(java.util.Locale.US, it) },
                    pick.genres.take(2).joinToString(", ").ifBlank { null },
                ).joinToString("   "),
                color = StudioInk2, fontFamily = InterFamily, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            pick.overview?.let {
                Spacer(Modifier.height(9.dp))
                // The whole synopsis: up to four lines, then smaller type (five lines at 12sp) until it fits.
                var descSize by remember(it) { mutableStateOf(13f) }
                Text(
                    it, color = StudioInk2, fontFamily = InterFamily, fontSize = descSize.sp, lineHeight = (descSize * 1.36f).sp,
                    maxLines = if (descSize <= 12f) 5 else 4,
                    onTextLayout = { r -> if (r.hasVisualOverflow && descSize > 10.5f) descSize -= 0.5f },
                    modifier = Modifier.widthIn(max = 440.dp),
                )
            }
            Spacer(Modifier.height(9.dp))
            ReasonLine(pick)
            Spacer(Modifier.height(15.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                StudioButton(
                    label = stringResource(R.string.curio_dice_play), onClick = { actions.onPlay(pick) }, tone = StudioTone.Primary,
                    height = 32.dp, horizontalPadding = 14.dp, fontSize = 13.sp, icon = Icons.Filled.PlayArrow, iconSize = 14.dp,
                    focusRequester = playFocus,
                )
                StudioButton(
                    label = stringResource(R.string.curio_dice_roll_again), onClick = actions.onRoll, tone = StudioTone.Soft,
                    height = 32.dp, horizontalPadding = 13.dp, fontSize = 13.sp, icon = Icons.Filled.Refresh, iconSize = 14.dp,
                )
                StudioButton(
                    label = stringResource(R.string.curio_dice_trailer), onClick = { actions.onTrailer(pick) }, tone = StudioTone.Soft,
                    height = 32.dp, horizontalPadding = 13.dp, fontSize = 13.sp, icon = Icons.Filled.Movie, iconSize = 14.dp,
                    focusRequester = trailerFocus,
                )
                StudioButton(
                    label = "", onClick = { actions.onDetails(pick) }, tone = StudioTone.Soft, height = 32.dp, iconOnly = true,
                    icon = Icons.Filled.Info, iconSize = 14.dp, contentDescription = stringResource(R.string.curio_dice_details),
                )
                StudioButton(
                    label = stringResource(R.string.curio_dice_not_for_me), onClick = actions.onNotForMe, tone = StudioTone.Soft,
                    height = 32.dp, horizontalPadding = 13.dp, fontSize = 13.sp, icon = Icons.Filled.ThumbDown, iconSize = 14.dp,
                )
            }
        }

        // "Rolled before" after three rerolls; until then a note on how many more are left.
        if (state.showHistory) {
            Column(Modifier.align(Alignment.TopStart).padding(start = StudioMargin, end = StudioMargin, top = 400.dp)) {
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.curio_dice_rolled_before), color = StudioInk, fontFamily = InterFamily, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                }
                Spacer(Modifier.height(9.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 6.dp)) {
                    itemsIndexed(state.history.asReversed().take(5), key = { _, p -> p.key }) { _, earlier ->
                        HistoryCard(earlier, onClick = { actions.onGoTo(earlier) })
                    }
                }
            }
        } else {
            val left = (state.matches - state.history.size - 1).coerceAtLeast(0)
            if (left > 0) {
                Text(
                    pluralStringResource(R.plurals.curio_dice_more_match, left, left),
                    color = StudioInk3, fontFamily = InterFamily, fontSize = 12.5.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.align(Alignment.TopStart).padding(start = StudioMargin, top = 428.dp),
                )
            }
        }

    }
}

/** An earlier pick in the "Rolled before" strip: its picture and name, in a frame that goes white under focus. */
@Composable
private fun HistoryCard(pick: CurioPick, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .size(130.dp, 68.dp)
            .graphicsLayer { val s = if (focused) 1.06f else 1f; scaleX = s; scaleY = s }
            .onFocusChanged { focused = it.isFocused }
            .then(if (focused) Modifier.border(3.dp, Color.White, RoundedCornerShape(8.dp)) else Modifier)
            .clip(RoundedCornerShape(7.dp))
            .background(tintFor(pick.key))
            .clickable(onClick = onClick),
    ) {
        (pick.backdrop ?: pick.poster)?.let { AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.4f to Color.Transparent, 1f to Color(0xD9000000))))
        Text(
            pick.title, color = Color.White, fontFamily = InterFamily, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.BottomStart).padding(7.dp),
        )
    }
}

// ── Pieces ─────────────────────────────────────────────────────────────────────────────────────────────

/** A poster, or a steady tint with the title when there is no picture yet. */
@Composable
internal fun DicePoster(pick: CurioPick, width: Dp, height: Dp, modifier: Modifier = Modifier, corner: Dp = 8.dp) {
    Box(
        modifier
            .size(width, height)
            .clip(RoundedCornerShape(corner))
            .background(tintFor(pick.key)),
        contentAlignment = Alignment.Center,
    ) {
        if (pick.poster != null) {
            AsyncImage(model = pick.poster, contentDescription = pick.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Text(
                pick.title,
                color = Color.White.copy(alpha = 0.85f),
                fontFamily = InterFamily,
                fontSize = 13.sp,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(10.dp),
            )
        }
    }
}

internal fun eraLabel(era: CurioDiceEra): Int = when (era) {
    CurioDiceEra.Seventies -> R.string.curio_dice_era_70s
    CurioDiceEra.Eighties -> R.string.curio_dice_era_80s
    CurioDiceEra.Nineties -> R.string.curio_dice_era_90s
    CurioDiceEra.TwoThousands -> R.string.curio_dice_era_2000s
    CurioDiceEra.TwentyTens -> R.string.curio_dice_era_2010s
    CurioDiceEra.Recent -> R.string.curio_dice_era_recent
}

internal fun lengthLabel(length: CurioDiceLength): Int = when (length) {
    CurioDiceLength.Under90 -> R.string.curio_dice_len_short
    CurioDiceLength.From90To120 -> R.string.curio_dice_len_mid
    CurioDiceLength.Over120 -> R.string.curio_dice_len_long
}

internal fun fieldLabel(field: String): Int = when (field) {
    "genre" -> R.string.curio_dice_field_genre
    "era" -> R.string.curio_dice_field_era
    "length" -> R.string.curio_dice_field_length
    "mood" -> R.string.curio_dice_field_mood
    else -> R.string.curio_dice_field_type
}

/** Whether the system has animations switched off, which is how the page knows to skip the spin. */
internal fun reducedMotionOn(context: Context): Boolean =
    runCatching {
        android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)
