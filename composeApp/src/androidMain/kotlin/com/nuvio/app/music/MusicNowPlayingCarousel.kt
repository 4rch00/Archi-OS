package com.nuvio.app.music

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Past the first or last song the row only gives this share of the finger's travel. */
private const val EdgeGive = 0.3f

/** Let go past this much of a song and it moves on; short of it, it eases back unless it was flicked. */
private const val Commit = 0.5f

/** A flick faster than this many songs a second moves on even a short way. */
private const val FlickSpeed = 1.1f

/** How long a skip may take to change the song before the row gives up and goes back. */
private const val SkipWaitMs = 1_400L

/** The song leaving slips away at this share of the finger's pace, so the one coming in covers it rather than chasing it. */
private const val LeaveShare = 0.35f

/** The picture is fully faded in once the song coming in has come this far. */
private const val FadeInBy = 0.75f

/**
 * Whether a finished swipe asked to go back: [pulled] is how far the finger went and [speed] how fast it left, both in
 * songs, negative toward the one before.
 */
internal fun npPulledBack(pulled: Float, speed: Float): Boolean =
    pulled < -Commit || (pulled < -0.04f && speed < -FlickSpeed)

private fun smooth(from: Float, to: Float, x: Float): Float {
    val t = ((x - from) / (to - from)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/**
 * The songs of the queue in a row, the playing one with the one before on its left and the one after on its right.
 * A swipe takes the row under the finger: the next song's picture comes in from off the screen, fading in over the
 * playing one as the finger travels, while the playing one slips away underneath. Let go past half a song, or flick,
 * and the row runs the rest of the way and the song changes, otherwise it eases back. The picture and the title read
 * their place from this one row so they move together. [position] is in songs: 0 at rest, +1 a whole song toward the
 * next one.
 *
 * Once a song is past its opening seconds, a swipe back starts it over, as the button does: the playing picture gives a
 * little and settles where it was, and the one before stays out of sight. The next swipe back goes to it.
 *
 * Every song keeps its own layer for as long as it is near the playing one, so when the song changes the picture that
 * was coming in simply becomes the playing one: nothing is swapped, nothing is drawn twice, nothing flashes.
 */
@Stable
internal class NpCarousel(
    private val scope: CoroutineScope,
    private val indexNow: () -> Int = { MusicPlayer.state.value.index },
) {
    var position by mutableFloatStateOf(0f)
        private set

    /** The width of one song, in pixels; the picture reports it. */
    var spacingPx by mutableFloatStateOf(1f)

    /** True from a swipe letting go until the song it chose has taken its place. */
    var committing by mutableStateOf(false)
        private set

    /** The queue place the row rests on while a swipe is settling: [position] counts from here, not from the playing song. */
    private var base by mutableIntStateOf(0)

    /** True while a swipe back would start the song over, so the picture of the song before is not shown. */
    var startingOver by mutableStateOf(false)
        private set

    /** How far the finger went in this swipe, in songs, whatever the row gave. */
    private var pulled = 0f

    private var touching = false
    private var lastIndex = -1
    private var job: Job? = null

    /** How far, in songs, the layer for queue place [index] + [step] sits from the middle. */
    fun relOf(step: Int, index: Int): Int = index + step - (if (committing) base else index)

    /**
     * Called as the page is built with the playing song's queue place. When the song changed some way other than a
     * swipe (a button, the end of a song) the row starts a song away and glides in, so it fades in like a swipe does.
     */
    fun noteIndex(index: Int) {
        val last = lastIndex
        lastIndex = index
        if (last < 0 || last == index || committing || touching || job?.isActive == true) return
        position = (last - index).coerceIn(-1, 1).toFloat()
    }

    fun glide() {
        if (committing || touching) return
        startingOver = false
        if (position == 0f) return
        job?.cancel()
        job = scope.launch {
            animate(position, 0f, animationSpec = spring(dampingRatio = 1f, stiffness = 200f)) { value, _ ->
                position = value
            }
        }
    }

    fun hold(backStartsOver: Boolean = false) {
        job?.cancel()
        job = null
        if (committing) position -= (indexNow() - base).toFloat()
        committing = false
        touching = true
        startingOver = backStartsOver
        pulled = 0f
    }

    fun drag(deltaPx: Float, hasPrevious: Boolean, hasNext: Boolean) {
        val songs = -deltaPx / spacingPx.coerceAtLeast(1f)
        pulled += songs
        val backStops = !hasPrevious || startingOver
        val atEnd = (songs > 0f && position >= 0f && !hasNext) || (songs < 0f && position <= 0f && backStops)
        position = (position + songs * if (atEnd) EdgeGive else 1f).coerceIn(-1f, 1f)
    }

    fun release(
        velocityPx: Float,
        hasPrevious: Boolean,
        hasNext: Boolean,
        songId: () -> String?,
        onStartOver: () -> Unit = {},
        onSkip: (forward: Boolean) -> Unit,
    ) {
        touching = false
        val speed = -velocityPx / spacingPx.coerceAtLeast(1f)
        val forward = position > Commit || (position > 0.04f && speed > FlickSpeed)
        val backward = !startingOver && npPulledBack(position, speed)
        val startOver = startingOver && npPulledBack(pulled, speed)
        if (startOver) onStartOver()
        val target = when {
            forward && hasNext -> 1f
            backward && hasPrevious -> -1f
            else -> 0f
        }
        job?.cancel()
        job = scope.launch {
            animate(position, target, initialVelocity = if (startOver) 0f else speed, animationSpec = spring(dampingRatio = 1f, stiffness = 420f)) { value, _ ->
                position = value
            }
            if (target == 0f) {
                startingOver = false
                return@launch
            }
            val from = songId()
            base = indexNow()
            committing = true
            onSkip(target > 0f)
            var waited = 0L
            while (songId() == from && waited < SkipWaitMs) {
                delay(16)
                waited += 16
            }
            if (songId() == from) {
                // the song never changed: back to where it was
                committing = false
                animate(position, 0f, animationSpec = spring(dampingRatio = 1f, stiffness = 380f)) { value, _ -> position = value }
            } else {
                // the picture that came in is the playing one now, already in the middle: only the count starts over
                position = 0f
                base = indexNow()
                delay(80)
                committing = false
            }
        }
    }
}

/**
 * Places the layer for the song [step] places from the playing one (-1 the one before, 0 the playing one, 1 the next)
 * in the row. [index] is the playing song's queue place. A picture ([text] false) coming in slides in from off the
 * screen with the finger and fades in on top; the one leaving stays solid underneath, slipping away slowly, and lets
 * go at the end. Words ([text] true) swap without sitting on top of each other.
 */
internal fun Modifier.npCarouselSlot(carousel: NpCarousel, step: Int, index: Int, text: Boolean = false): Modifier =
    graphicsLayer {
        val rel = carousel.relOf(step, index)
        val offset = rel - carousel.position
        val away = abs(offset).coerceIn(0f, 1f)
        when {
            rel < 0 && carousel.startingOver -> alpha = 0f
            text -> {
                translationX = offset * carousel.spacingPx * 0.5f
                alpha = 1f - smooth(0f, 0.6f, away)
            }
            rel == 0 -> {
                translationX = offset * carousel.spacingPx * LeaveShare
                alpha = 1f - smooth(0.55f, 1f, away)
            }
            else -> {
                translationX = offset * carousel.spacingPx
                val t = ((1f - away) / FadeInBy).coerceIn(0f, 1f)
                alpha = t * (2f - t)
            }
        }
    }

/** The swipe on the player's picture that moves the row. */
@Composable
internal fun Modifier.npCarouselDrag(
    carousel: NpCarousel,
    enabled: Boolean,
    hasPrevious: Boolean,
    hasNext: Boolean,
    songId: () -> String?,
    backStartsOver: () -> Boolean,
    onStartOver: () -> Unit,
    onSkip: (forward: Boolean) -> Unit,
): Modifier {
    val previous by rememberUpdatedState(hasPrevious)
    val next by rememberUpdatedState(hasNext)
    val id by rememberUpdatedState(songId)
    val skip by rememberUpdatedState(onSkip)
    val startsOver by rememberUpdatedState(backStartsOver)
    val startOver by rememberUpdatedState(onStartOver)
    val state = rememberDraggableState { delta -> carousel.drag(delta, previous, next) }
    return this.draggable(
        state = state,
        orientation = Orientation.Horizontal,
        enabled = enabled,
        onDragStarted = { carousel.hold(startsOver()) },
        onDragStopped = { velocity -> carousel.release(velocity, previous, next, id, startOver, skip) }
    )
}

/** One picture of the row: the song's cover across the whole area; the playing song's opens its page when tapped. */
@Composable
internal fun NpCarouselArt(url: String?, modifier: Modifier = Modifier, onOpenArt: (() -> Unit)? = null) {
    MusicArtwork(
        url = url,
        modifier = modifier
            .fillMaxSize()
            .then(
                if (onOpenArt != null) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onOpenArt
                    )
                } else {
                    Modifier
                }
            ),
        cornerRadius = 0.dp,
        iconSize = 96.dp,
        artworkPx = 1600,
        preferHighResolutionVideoThumbnail = true
    )
}

/** Tells the row how wide one song is: the width of this layer. */
internal fun Modifier.npMeasureSpacing(carousel: NpCarousel): Modifier =
    this.onSizeChanged { carousel.spacingPx = it.width.toFloat() }
