// Adapted from Mochy Music (https://github.com/realidkroo/Mochy-Music), GPL-3.0.
package com.nuvio.app.music

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlinx.coroutines.flow.StateFlow
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import kotlin.math.hypot
import kotlin.math.roundToInt

// the pill keeps this far from the screen edge it rests on
private const val EdgeGapDp = 8f

// the pill slides onto its edge in this long once it is let go
private const val SettleMs = 220L

private const val FallbackStatusBarDp = 24f
private val MaxPillWidth = 300.dp
private val PillColor = Color(0xE6202124)
private const val PausedAlpha = 0.55f

/** What the pill's controls and taps do; implemented by the service-side controller. */
internal interface MusicFloatingPillActions {
    fun onOpenApp()
    fun onTogglePlay()
    fun onNext()
    fun onPrevious()
    fun onClose()

    /** The pill came to rest: [dockEnd] is true when it sits on the right edge, [y] is its top in screen pixels. */
    fun onMoved(dockEnd: Boolean, y: Int)
}

/**
 * The overlay window the floating lyrics pill lives in. It is sized to its content and dragged
 * from its raw touch position, so moving the window under the finger never feeds back into the drag.
 * On release it slides to the nearest screen edge. Compose draws the pill; the window owns its
 * lifecycle because no activity hosts it.
 */
internal class MusicFloatingPillWindow(
    private val context: Context,
    initialDockEnd: Boolean,
    initialY: Int?,
    private val snapshot: StateFlow<MusicFloatingLyrics.Snapshot>,
    private val actions: MusicFloatingPillActions,
) {
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val density = context.resources.displayMetrics.density
    private val gap = (EdgeGapDp * density).roundToInt()
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val owner = OverlayOwner()
    private val view = ComposeView(context)
    private var attached = false
    private var placed = false
    private var dockEnd = initialDockEnd
    private var animator: ValueAnimator? = null

    // the touch that started a drag, in screen pixels, and the window's place when it started
    private var downRawX = 0f
    private var downRawY = 0f
    private var downX = 0
    private var downY = 0
    private var moved = false

    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        overlayType(),
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        // hidden until the first layout puts it on its edge, so it never shows up at the screen's corner
        alpha = 0f
        x = 0
        y = initialY ?: (displayHeight() / 6)
    }

    /** False when the system refused the window, for example when the permission was taken back. */
    fun show(): Boolean {
        view.setViewTreeLifecycleOwner(owner)
        view.setViewTreeSavedStateRegistryOwner(owner)
        view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
        view.setContent {
            MusicFloatingPill(
                snapshot = snapshot,
                onDrag = { event -> onDragEvent(event) },
                actions = actions,
            )
        }
        view.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (attached && !moved && animator == null && right - left != oldRight - oldLeft) reanchor()
        }
        owner.start()
        return runCatching { windowManager.addView(view, params) }
            .onFailure { owner.destroy() }
            .isSuccess
            .also { attached = it }
    }

    fun remove() {
        animator?.cancel()
        animator = null
        moved = false
        if (attached) {
            attached = false
            view.disposeComposition()
            runCatching { windowManager.removeView(view) }
        }
        owner.destroy()
    }

    /** The screen turned: the pill goes back to its edge on the new screen. */
    fun reposition() {
        if (!attached || moved) return
        animator?.cancel()
        animator = null
        reanchor()
    }

    // keeps the pill on its chosen edge; called when the pill's width changes, for example with a longer lyric line
    private fun reanchor() {
        if (view.width <= 0) return
        if (!placed) {
            placed = true
            params.alpha = 1f
        }
        placeAt(
            MusicFloatingLyricsLogic.anchoredX(dockEnd, view.width, displayWidth(), gap),
            clampY(params.y),
        )
    }

    private fun onDragEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                animator?.cancel()
                animator = null
                downRawX = event.rawX
                downRawY = event.rawY
                downX = params.x
                downY = params.y
                moved = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                if (!moved && hypot(dx, dy) > slop) moved = true
                if (moved) {
                    val maxX = (displayWidth() - view.width).coerceAtLeast(0)
                    placeAt((downX + dx.roundToInt()).coerceIn(0, maxX), clampY(downY + dy.roundToInt()))
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (moved) settle() else actions.onOpenApp()
                moved = false
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                if (moved) settle()
                moved = false
                return true
            }
        }
        return false
    }

    // slides the pill to whichever edge it is nearer to, then reports where it rests
    private fun settle() {
        val width = view.width
        val screenWidth = displayWidth()
        val fromX = params.x
        val fromY = params.y
        dockEnd = MusicFloatingLyricsLogic.dockEndFor(fromX, width, screenWidth)
        val toX = MusicFloatingLyricsLogic.anchoredX(dockEnd, width, screenWidth, gap)
        val toY = clampY(fromY)
        val slide = ValueAnimator.ofFloat(0f, 1f)
        slide.duration = SettleMs
        slide.interpolator = DecelerateInterpolator()
        slide.addUpdateListener { anim ->
            val f = anim.animatedFraction
            placeAt(lerp(fromX, toX, f), lerp(fromY, toY, f))
        }
        slide.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (animator === slide) {
                    animator = null
                    actions.onMoved(dockEnd, params.y)
                }
            }
        })
        animator = slide
        slide.start()
    }

    private fun placeAt(x: Int, y: Int) {
        params.x = x
        params.y = y
        if (attached) runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun clampY(y: Int): Int {
        val (top, bottom) = systemBars()
        return MusicFloatingLyricsLogic.clampY(y, view.height, displayHeight(), top + gap, bottom + gap)
    }

    private fun displayWidth(): Int = context.resources.displayMetrics.widthPixels

    private fun displayHeight(): Int = context.resources.displayMetrics.heightPixels

    // status bar and navigation bar heights, so the pill stays clear of both
    @SuppressLint("DiscouragedApi", "InternalInsetResource")
    private fun systemBars(): Pair<Int, Int> {
        val resources = context.resources
        val statusId = resources.getIdentifier("status_bar_height", "dimen", "android")
        val navigationId = resources.getIdentifier("navigation_bar_height", "dimen", "android")
        val top = if (statusId > 0) resources.getDimensionPixelSize(statusId)
        else (FallbackStatusBarDp * density).roundToInt()
        val bottom = if (navigationId > 0) resources.getDimensionPixelSize(navigationId) else 0
        return top to bottom
    }

    private fun lerp(from: Int, to: Int, fraction: Float): Int =
        (from + (to - from) * fraction).roundToInt()
}

@Composable
private fun MusicFloatingPill(
    snapshot: StateFlow<MusicFloatingLyrics.Snapshot>,
    onDrag: (MotionEvent) -> Boolean,
    actions: MusicFloatingPillActions,
) {
    val state by snapshot.collectAsState()
    val pillAlpha by animateFloatAsState(
        targetValue = if (state.playing) 1f else PausedAlpha,
        label = "musicFloatingAlpha",
    )
    Row(
        modifier = Modifier
            .alpha(pillAlpha)
            .widthIn(max = MaxPillWidth)
            .clip(RoundedCornerShape(percent = 50))
            .background(PillColor)
            .padding(start = 14.dp, top = 4.dp, bottom = 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // the text is the handle: a drag moves the pill, a tap opens the app
        Column(
            modifier = Modifier
                .widthIn(min = 56.dp)
                .pointerInteropFilter { event -> onDrag(event) },
        ) {
            Text(
                text = state.primary,
                color = Color.White,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            state.secondary?.let { artist ->
                Text(
                    text = artist,
                    color = Color.White.copy(alpha = 0.7f),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        IconButton(onClick = { actions.onPrevious() }, modifier = Modifier.size(40.dp)) {
            Icon(
                imageVector = Icons.Filled.SkipPrevious,
                contentDescription = stringResource(Res.string.music_floating_previous),
                tint = Color.White,
            )
        }
        IconButton(onClick = { actions.onTogglePlay() }, modifier = Modifier.size(40.dp)) {
            Icon(
                imageVector = if (state.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = stringResource(
                    if (state.playing) Res.string.music_floating_pause else Res.string.music_floating_play,
                ),
                tint = Color.White,
            )
        }
        IconButton(onClick = { actions.onNext() }, modifier = Modifier.size(40.dp)) {
            Icon(
                imageVector = Icons.Filled.SkipNext,
                contentDescription = stringResource(Res.string.music_floating_next),
                tint = Color.White,
            )
        }
        IconButton(onClick = { actions.onClose() }, modifier = Modifier.size(40.dp)) {
            Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = stringResource(Res.string.music_floating_close),
                tint = Color.White,
            )
        }
    }
}

// overlays have their own window type from android 8; before that the phone type stood in for it
private fun overlayType(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
} else {
    @Suppress("DEPRECATION")
    WindowManager.LayoutParams.TYPE_PHONE
}

// the lifecycle and saved state compose expects from a window, which an overlay has to bring itself
private class OverlayOwner : SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry

    fun start() {
        if (registry.currentState != Lifecycle.State.INITIALIZED) return
        savedState.performAttach()
        savedState.performRestore(null)
        registry.currentState = Lifecycle.State.RESUMED
    }

    fun destroy() {
        if (registry.currentState == Lifecycle.State.INITIALIZED || registry.currentState == Lifecycle.State.DESTROYED) return
        registry.currentState = Lifecycle.State.DESTROYED
    }
}
