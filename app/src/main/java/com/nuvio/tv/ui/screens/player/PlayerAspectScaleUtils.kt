package com.nuvio.tv.ui.screens.player

import android.graphics.Rect
import android.graphics.RectF
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import androidx.annotation.StringRes
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.nuvio.tv.R
import kotlin.math.roundToInt

enum class AspectMode(@StringRes val labelResId: Int) {
    ORIGINAL(R.string.player_aspect_fit),
    FULL_SCREEN(R.string.player_aspect_crop),
    STRETCH(R.string.player_aspect_stretch),
    SLIGHT_ZOOM(R.string.player_aspect_mode_slight_zoom),
    CINEMA_ZOOM(R.string.player_aspect_mode_cinema_zoom),
    VERTICAL_STRETCH(R.string.player_aspect_fit_height),
    HORIZONTAL_STRETCH(R.string.player_aspect_fit_width),
    /** The user's own four-edge crop (see [AspectCrop]); set from the fine-adjust card, not the cycle. */
    CUSTOM(R.string.player_aspect_custom)
}

/**
 * The fine-adjust aspect: each edge's trim as a fraction of the picture's own width/height.
 * Positive trims move that edge outward (toward and past the screen edge, cropping the picture
 * there); negative trims move it inward (zooming that side out). Opposite edges may crop at
 * most [MAX_PAIR] of the picture between them.
 */
data class AspectCrop(
    val top: Float = 0f,
    val bottom: Float = 0f,
    val left: Float = 0f,
    val right: Float = 0f
) {
    fun clamped(): AspectCrop {
        var t = top.coerceIn(MIN_EDGE, MAX_EDGE)
        var b = bottom.coerceIn(MIN_EDGE, MAX_EDGE)
        if (t > 0f && b > 0f && t + b > MAX_PAIR) b = MAX_PAIR - t
        var l = left.coerceIn(MIN_EDGE, MAX_EDGE)
        var r = right.coerceIn(MIN_EDGE, MAX_EDGE)
        if (l > 0f && r > 0f && l + r > MAX_PAIR) r = MAX_PAIR - l
        return AspectCrop(top = t, bottom = b, left = l, right = r)
    }

    companion object {
        const val MAX_EDGE = 0.85f
        const val MIN_EDGE = -0.3f
        const val MAX_PAIR = 0.92f
        val Zero = AspectCrop()
    }
}

internal fun aspectModeAppliedToExoSurface(
    tunnelingEnabled: Boolean,
    aspectMode: AspectMode
): AspectMode {
    return if (tunnelingEnabled) AspectMode.ORIGINAL else aspectMode
}

internal fun nextAspectMode(current: AspectMode): AspectMode {
    // The cycle walks the presets only; CUSTOM is entered from the fine-adjust card and
    // cycles back to the first preset.
    val presets = AspectMode.entries.filter { it != AspectMode.CUSTOM }
    val nextIndex = (presets.indexOf(current) + 1) % presets.size
    return presets[nextIndex]
}

internal fun aspectModeLabel(mode: AspectMode, getString: (Int) -> String): String =
    getString(mode.labelResId)

internal data class AspectScale(val scaleX: Float, val scaleY: Float)

/**
 * The distances from the libass overlay frame to the visible video rectangle.
 * Values are signed: a positive value is a letterbox/pillarbox bar, while a negative value
 * means that a zoom or crop extends the video beyond the overlay frame.
 */
internal data class LibassOverlayMargins(
    val top: Int,
    val bottom: Int,
    val left: Int,
    val right: Int
)

internal fun libassOverlayMargins(
    overlayWidth: Int,
    overlayHeight: Int,
    videoBounds: RectF
): LibassOverlayMargins? = libassOverlayMargins(
    overlayWidth, overlayHeight,
    videoBounds.left, videoBounds.top, videoBounds.right, videoBounds.bottom
)

internal fun libassOverlayMargins(
    overlayWidth: Int,
    overlayHeight: Int,
    left: Float,
    top: Float,
    right: Float,
    bottom: Float
): LibassOverlayMargins? {
    if (
        overlayWidth <= 0 || overlayHeight <= 0 ||
        !left.isFinite() || !top.isFinite() ||
        !right.isFinite() || !bottom.isFinite() ||
        right <= left || bottom <= top
    ) {
        return null
    }
    return LibassOverlayMargins(
        top = top.roundToInt(),
        bottom = (overlayHeight - bottom).roundToInt(),
        left = left.roundToInt(),
        right = (overlayWidth - right).roundToInt()
    )
}

/**
 * Maps a direct child's laid-out and transformed bounds into its parent's coordinate space.
 * [exo_content_frame] is a direct child of PlayerView in exo_player_view.xml.
 */
internal fun transformedChildBoundsInParent(child: View): RectF? {
    if (child.width <= 0 || child.height <= 0) return null
    return RectF(0f, 0f, child.width.toFloat(), child.height.toFloat()).also { bounds ->
        child.matrix.mapRect(bounds)
        bounds.offset(child.left.toFloat(), child.top.toFloat())
    }
}

internal fun aspectModeNeedsVideoAspect(mode: AspectMode): Boolean {
    return when (mode) {
        AspectMode.FULL_SCREEN,
        AspectMode.STRETCH,
        AspectMode.VERTICAL_STRETCH,
        AspectMode.HORIZONTAL_STRETCH,
        AspectMode.CUSTOM -> true

        AspectMode.ORIGINAL,
        AspectMode.SLIGHT_ZOOM,
        AspectMode.CINEMA_ZOOM -> false
    }
}

internal fun readViewAspectRatio(width: Int, height: Int): Float {
    return if (width > 0 && height > 0) {
        width.toFloat() / height.toFloat()
    } else {
        0f
    }
}

internal fun readExoVideoAspectRatio(playerView: PlayerView): Float? {
    val videoSize = playerView.player?.videoSize
    return if ((videoSize?.height ?: 0) > 0) {
        ((videoSize?.width ?: 0).toFloat() * (videoSize?.pixelWidthHeightRatio ?: 1f)) /
            videoSize!!.height.toFloat()
    } else {
        null
    }
}

internal fun resolveAspectScale(mode: AspectMode, viewAspect: Float, videoAspect: Float?): AspectScale {
    if (viewAspect <= 0f) {
        return AspectScale(scaleX = 1.0f, scaleY = 1.0f)
    }

    return when (mode) {
        AspectMode.ORIGINAL -> AspectScale(scaleX = 1.0f, scaleY = 1.0f)

        AspectMode.FULL_SCREEN -> {
            val safeVideoAspect = videoAspect?.takeIf { it > 0f }
                ?: return AspectScale(scaleX = 1.0f, scaleY = 1.0f)
            val uniformScale = if (safeVideoAspect > viewAspect) {
                safeVideoAspect / viewAspect
            } else {
                viewAspect / safeVideoAspect
            }
            AspectScale(scaleX = uniformScale, scaleY = uniformScale)
        }

        AspectMode.STRETCH -> {
            val safeVideoAspect = videoAspect?.takeIf { it > 0f }
                ?: return AspectScale(scaleX = 1.0f, scaleY = 1.0f)
            if (safeVideoAspect > viewAspect) {
                AspectScale(scaleX = 1.0f, scaleY = safeVideoAspect / viewAspect)
            } else {
                AspectScale(scaleX = viewAspect / safeVideoAspect, scaleY = 1.0f)
            }
        }

        AspectMode.SLIGHT_ZOOM -> AspectScale(scaleX = 1.15f, scaleY = 1.15f)

        AspectMode.CINEMA_ZOOM -> AspectScale(scaleX = 1.33f, scaleY = 1.33f)

        AspectMode.VERTICAL_STRETCH -> {
            val safeVideoAspect = videoAspect?.takeIf { it > 0f }
                ?: return AspectScale(scaleX = 1.0f, scaleY = 1.0f)
            if (safeVideoAspect > viewAspect) {
                val uniformScale = safeVideoAspect / viewAspect
                AspectScale(scaleX = uniformScale, scaleY = uniformScale)
            } else {
                AspectScale(scaleX = 1.0f, scaleY = 1.0f)
            }
        }

        AspectMode.HORIZONTAL_STRETCH -> {
            val safeVideoAspect = videoAspect?.takeIf { it > 0f }
                ?: return AspectScale(scaleX = 1.0f, scaleY = 1.0f)
            if (safeVideoAspect < viewAspect) {
                val uniformScale = viewAspect / safeVideoAspect
                AspectScale(scaleX = uniformScale, scaleY = uniformScale)
            } else {
                AspectScale(scaleX = 1.0f, scaleY = 1.0f)
            }
        }

        // Applied by resolveCustomAspectTransform, which also sets the translation.
        AspectMode.CUSTOM -> AspectScale(scaleX = 1.0f, scaleY = 1.0f)
    }
}

internal data class AspectTransform(
    val scaleX: Float,
    val scaleY: Float,
    val translationX: Float,
    val translationY: Float
)

/**
 * The transform for [crop]: each kept edge sits where its trim puts it in player coordinates â€”
 * the top edge [AspectCrop.top] of the picture height above the fit rectangle's top (so a trim
 * walks it up, past the player's top edge, and off-screen; a negative trim walks it down into
 * the picture), and likewise for the other edges. The scale then stretches the kept rectangle
 * between those edges. Zero crop is the identity at any fit rectangle. The video rectangle is
 * the picture's fit-sized bounds inside the player (before any transform).
 */
internal fun resolveCustomAspectTransform(
    crop: AspectCrop,
    playerWidth: Int,
    playerHeight: Int,
    videoLeft: Float,
    videoTop: Float,
    videoWidth: Float,
    videoHeight: Float
): AspectTransform {
    if (playerWidth <= 0 || playerHeight <= 0 || videoWidth <= 0f || videoHeight <= 0f) {
        return AspectTransform(1f, 1f, 0f, 0f)
    }
    val c = crop.clamped()
    val keptTop = c.top.coerceIn(0f, AspectCrop.MAX_PAIR)
    val keptBottom = c.bottom.coerceIn(0f, AspectCrop.MAX_PAIR)
    val keptLeft = c.left.coerceIn(0f, AspectCrop.MAX_PAIR)
    val keptRight = c.right.coerceIn(0f, AspectCrop.MAX_PAIR)
    val keptHeight = (1f - keptTop - keptBottom).coerceAtLeast(0.05f)
    val keptWidth = (1f - keptLeft - keptRight).coerceAtLeast(0.05f)
    val topEdgeY = videoTop - c.top * videoHeight
    val bottomEdgeY = videoTop + videoHeight + c.bottom * videoHeight
    val leftEdgeX = videoLeft - c.left * videoWidth
    val rightEdgeX = videoLeft + videoWidth + c.right * videoWidth
    val scaleY = (bottomEdgeY - topEdgeY) / (keptHeight * videoHeight)
    val scaleX = (rightEdgeX - leftEdgeX) / (keptWidth * videoWidth)
    val centerX = playerWidth / 2f
    val centerY = playerHeight / 2f
    val translationX = leftEdgeX - centerX - scaleX * ((videoLeft + keptLeft * videoWidth) - centerX)
    val translationY = topEdgeY - centerY - scaleY * ((videoTop + keptTop * videoHeight) - centerY)
    return AspectTransform(scaleX, scaleY, translationX, translationY)
}

/** The video rectangle inside a view of [viewWidth]Ã—[viewHeight] when fitted without stretching. */
internal fun fitRect(viewWidth: Int, viewHeight: Int, videoAspect: Float?): RectF? {
    if (viewWidth <= 0 || viewHeight <= 0) return null
    val aspect = videoAspect?.takeIf { it > 0f } ?: return RectF(0f, 0f, viewWidth.toFloat(), viewHeight.toFloat())
    val viewAspect = viewWidth.toFloat() / viewHeight
    return if (aspect > viewAspect) {
        val h = viewWidth / aspect
        RectF(0f, (viewHeight - h) / 2f, viewWidth.toFloat(), (viewHeight + h) / 2f)
    } else {
        val w = viewHeight * aspect
        RectF((viewWidth - w) / 2f, 0f, (viewWidth + w) / 2f, viewHeight.toFloat())
    }
}

internal fun applyExoAspectMode(playerView: PlayerView, mode: AspectMode, customCrop: AspectCrop = AspectCrop.Zero) {
    val contentFrame = playerView.findViewById<View>(androidx.media3.ui.R.id.exo_content_frame)
    val surfaceView = resolveVideoSurfaceView(playerView)
    val targetView = contentFrame ?: surfaceView ?: playerView
    val viewAspect = readViewAspectRatio(playerView.width, playerView.height)
    val videoAspect = readExoVideoAspectRatio(playerView)

    resetAspectTransform(playerView)
    contentFrame?.let(::resetAspectTransform)
    surfaceView?.let(::resetAspectTransform)

    if (mode == AspectMode.CUSTOM) {
        // ExoPlayer custom aspect is drawn by the TextureView overlay (see PlayerScreen), which
        // samples the texture with a matrix: no view scaling, so the compositor-safe surface
        // stays screen-sized. The PlayerView surface sits underneath, untouched.
        return
    }

    applyAspectScale(targetView, mode, viewAspect, videoAspect)
    centerTargetInPlayer(playerView, targetView)
}

internal fun applyAspectMode(playerView: PlayerView, mode: AspectMode) {
    val targetView = resolveVideoSurfaceView(playerView) ?: playerView
    val viewAspect = readViewAspectRatio(playerView.width, playerView.height)
    val videoAspect = readExoVideoAspectRatio(playerView)
    resetAspectTransform(playerView)

    applyAspectScale(targetView, mode, viewAspect, videoAspect)
}

internal fun addExoAspectLayoutChangeListener(
    playerView: PlayerView,
    listener: View.OnLayoutChangeListener
): () -> Unit {
    val targets = linkedSetOf<View>()
    targets.add(playerView)
    playerView.findViewById<View>(androidx.media3.ui.R.id.exo_content_frame)?.let(targets::add)
    resolveVideoSurfaceView(playerView)?.let(targets::add)
    targets.forEach { it.addOnLayoutChangeListener(listener) }
    return {
        targets.forEach { it.removeOnLayoutChangeListener(listener) }
    }
}

private fun applyAspectScale(targetView: View, mode: AspectMode, viewAspect: Float, videoAspect: Float?) {
    val scale = resolveAspectScale(
        mode = mode,
        viewAspect = viewAspect,
        videoAspect = videoAspect
    )
    targetView.scaleX = scale.scaleX
    targetView.scaleY = scale.scaleY
}

private fun resetAspectTransform(view: View) {
    view.scaleX = 1.0f
    view.scaleY = 1.0f
    view.translationX = 0.0f
    view.translationY = 0.0f
    if (view.width > 0) {
        view.pivotX = view.width / 2.0f
    }
    if (view.height > 0) {
        view.pivotY = view.height / 2.0f
    }
}

private fun centerTargetInPlayer(playerView: PlayerView, targetView: View) {
    if (
        targetView === playerView ||
        playerView.width <= 0 ||
        playerView.height <= 0 ||
        targetView.width <= 0 ||
        targetView.height <= 0
    ) {
        return
    }

    val targetRect = Rect(0, 0, targetView.width, targetView.height)
    playerView.offsetDescendantRectToMyCoords(targetView, targetRect)
    val playerCenterX = playerView.width / 2.0f
    val playerCenterY = playerView.height / 2.0f
    val targetCenterX = targetRect.left + targetRect.width() / 2.0f
    val targetCenterY = targetRect.top + targetRect.height() / 2.0f
    targetView.translationX = playerCenterX - targetCenterX
    targetView.translationY = playerCenterY - targetCenterY
}

internal fun resolveVideoSurfaceView(playerView: PlayerView): View? {
    return findVideoSurfaceView(playerView)
}

/** A short description of the custom aspect actually applied, shown in the card while testing on a TV. */
internal fun describeExoCustomAspect(playerView: PlayerView, crop: AspectCrop, tunneling: Boolean): String {
    val surface = resolveVideoSurfaceView(playerView)
    val frame = playerView.findViewById<View>(androidx.media3.ui.R.id.exo_content_frame)
    val rect = Rect(0, 0, surface?.width ?: 0, surface?.height ?: 0)
    if (surface != null && rect.width() > 0) playerView.offsetDescendantRectToMyCoords(surface, rect)
    val frameRatio = (frame as? AspectRatioFrameLayout)?.aspectRatioText() ?: 0f
    return "tun=$tunneling player=${playerView.width}x${playerView.height} " +
        "vid=${rect.width()}x${rect.height()} surface=${surface != null} " +
        "crop=$crop frameRatio=${"%.3f".format(frameRatio)} " +
        "tr=${frame?.translationX?.toInt() ?: 0},${frame?.translationY?.toInt() ?: 0}"
}

private fun AspectRatioFrameLayout.aspectRatioText(): Float =
    runCatching {
        val field = AspectRatioFrameLayout::class.java.getDeclaredField("videoAspectRatio")
        field.isAccessible = true
        (field.get(this) as? Float) ?: 0f
    }.getOrDefault(0f)

private fun findVideoSurfaceView(view: View): View? {
    return when (view) {
        is SurfaceView, is TextureView -> view
        is ViewGroup -> {
            for (index in 0 until view.childCount) {
                val child = findVideoSurfaceView(view.getChildAt(index))
                if (child != null) {
                    return child
                }
            }
            null
        }

        else -> null
    }
}
