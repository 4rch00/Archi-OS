package com.nuvio.app.music

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * How far open the full player is, from 0 (folded into the mini player) to 1 (the whole screen), while a finger moves
 * it. The player grows out of the mini player and shrinks back into it by this one number: a swipe up on the mini
 * player or a swipe down on the player sets it under the finger, and letting go runs it the rest of the way.
 */
@Stable
internal class NpReveal(
    private val scope: CoroutineScope,
    private val requestOpen: () -> Unit,
    private val requestClose: () -> Unit,
) {
    val progress = Animatable(0f)

    /** True while a finger holds the player; the page's own animation stands aside. */
    var dragging by mutableStateOf(false)
        private set

    /** Set by the page that draws the growing player; false while nothing is listening, when a drag changes nothing. */
    var attached by mutableStateOf(false)

    /** Set by the screen: whether the mini player's place is known, so the player has somewhere to grow from. */
    var canOpen = false

    /** The finger travel, in pixels, that opens the player all the way. */
    var travelPx = 1_000f

    private var shown = false
    private var openness = 0f

    /** How open the player is right now, counting the finger's latest move. */
    val current: Float get() = openness

    fun begin(alreadyOpen: Boolean) {
        dragging = true
        shown = alreadyOpen
        openness = if (alreadyOpen) progress.value else 0f
    }

    /** Moves the player by [delta] pixels of finger travel; positive opens it. */
    fun by(delta: Float) {
        openness = (openness + delta / travelPx.coerceAtLeast(1f)).coerceIn(0f, 1f)
        if (!shown && openness > 0.01f) {
            shown = true
            requestOpen()
        }
        val value = openness
        scope.launch { progress.snapTo(value) }
    }

    /** Lets go: the player runs on to open, or folds back into the mini player. */
    fun end(open: Boolean) {
        dragging = false
        shown = false
        if (open) requestOpen() else requestClose()
    }
}

/** The one reveal the Music screen has set up; read when a drag begins, never held on to. */
internal object NpRevealHost {
    var current: NpReveal? = null
}

/** What the artwork area calls while a finger drags down on it: the start, the movement so far, and the release (with its speed). */
internal class NpCloseDrag(
    val onStart: () -> Unit,
    val onDelta: (Float) -> Unit,
    val onStop: (velocity: Float) -> Unit,
)

internal val LocalNpCloseDrag = compositionLocalOf<NpCloseDrag?> { null }

/**
 * Drag the player down and it shrinks toward the mini player under the finger, the page getting smaller and its
 * corners rounder until it is the mini player's size. Let go past a short way, or with a flick, and it carries on into
 * the mini player; let go sooner and it grows back. With animations off it only closes.
 */
@Composable
internal fun NpCloseDragHost(onClose: () -> Unit, content: @Composable () -> Unit) {
    val scope = rememberCoroutineScope()
    val haptics = rememberMusicHaptics()
    val follow = LocalMotionScale.current > 0f
    val currentClose = androidx.compose.runtime.rememberUpdatedState(onClose)
    val controller = remember(follow) {
        NpCloseDrag(
            onStart = {
                NpRevealHost.current?.takeIf { follow && it.attached }?.begin(alreadyOpen = true)
            },
            onDelta = { delta ->
                NpRevealHost.current?.takeIf { follow && it.attached }?.by(-delta)
            },
            onStop = { velocity ->
                val reveal = NpRevealHost.current?.takeIf { follow && it.attached }
                if (reveal != null) {
                    val close = reveal.current < 0.82f || velocity > 1400f
                    if (close) haptics.play(MusicHapticCue.SHEET_OPEN)
                    reveal.end(open = !close)
                } else if (velocity > 1400f) {
                    haptics.play(MusicHapticCue.SHEET_OPEN)
                    currentClose.value()
                }
            }
        )
    }
    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalNpCloseDrag provides controller) { content() }
    }
}

/** Makes this area draggable downwards to close the player; nothing happens outside a player that offers it. */
@Composable
internal fun Modifier.npDragToClose(): Modifier {
    val controller = LocalNpCloseDrag.current
    val state = rememberDraggableState { delta -> controller?.onDelta?.invoke(delta) }
    if (controller == null) return this
    return this.draggable(
        state = state,
        orientation = Orientation.Vertical,
        onDragStarted = { controller.onStart() },
        onDragStopped = { velocity -> controller.onStop(velocity) }
    )
}

/**
 * A swipe up on the mini player opens the player out of it: the page grows from the mini player's place as the finger
 * rises, and runs on to full screen when the swipe has gone far enough or is a flick, or folds back if it has not.
 */
@Composable
internal fun Modifier.miniPlayerSwipeUp(onOpen: () -> Unit): Modifier {
    val haptics = rememberMusicHaptics()
    val currentOpen = androidx.compose.runtime.rememberUpdatedState(onOpen)
    val state = rememberDraggableState { delta ->
        val reveal = NpRevealHost.current
        if (reveal != null && reveal.canOpen) reveal.by(-delta)
    }
    return this.draggable(
        state = state,
        orientation = Orientation.Vertical,
        onDragStarted = {
            val reveal = NpRevealHost.current
            if (reveal != null && reveal.canOpen) reveal.begin(alreadyOpen = false)
        },
        onDragStopped = { velocity ->
            val reveal = NpRevealHost.current
            if (reveal != null && reveal.canOpen) {
                val open = reveal.current > 0.3f || velocity < -900f
                if (open) haptics.play(MusicHapticCue.SHEET_OPEN)
                reveal.end(open = open)
            } else if (velocity < -900f) {
                haptics.play(MusicHapticCue.SHEET_OPEN)
                currentOpen.value()
            }
        }
    )
}
