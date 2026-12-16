@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.tv.ui.screens.player

import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Log
import android.util.TypedValue
import android.view.ViewGroup
import androidx.media3.common.text.Cue
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import com.nuvio.tv.R
import com.nuvio.tv.data.local.SecondSubtitlePosition
import com.nuvio.tv.data.local.SecondSubtitleStyle
import com.nuvio.tv.data.local.SubtitleStyleSettings
import com.nuvio.tv.domain.model.Subtitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference

/**
 * Dual subtitles: a second add-on subtitle track rendered in its own [SubtitleView] next to
 * the main one, placed above the main line (or at the top). Adapted from Nuvio Arc's second
 * line, drawn with Media3 text cues only, so ASS/SSA second tracks are not offered.
 *
 * Unlike the main sidecar, the second track has its own render ticker, so it also works when
 * the main subtitle is a built-in track. ExoPlayer only: MPV/VLC keep their own pipelines.
 */
private val secondMainHandler = Handler(Looper.getMainLooper())
private const val SECOND_RENDER_INTERVAL_MS = 100L
private const val SECOND_LINE_GAP = 0.25f
/** Media3 pads each cue box by this share of the text size. */
private const val SECOND_SUBTITLE_INNER_PADDING_RATIO = 0.125f

/** Picks (or clears, with null) the second subtitle track. Main thread or any thread. */
internal fun PlayerRuntimeController.selectSecondAddonSubtitle(subtitle: Subtitle?) {
    secondSubtitleJob?.cancel()
    secondSubtitleJob = null
    secondTimedCues = emptyList()
    lastSecondCueSignature = null
    activeSecondSubtitleKey = null
    activeSecondGeneration = 0L
    clearSecondSubtitleViews()

    if (subtitle == null) {
        _uiState.update { it.copy(secondAddonSubtitle = null) }
        return
    }
    if (isUsingMpvEngine()) {
        Log.i(PlayerRuntimeController.TAG, "Second subtitle ignored on MPV (Exo sidecar only)")
        return
    }
    if (!canAttachAddonSubtitleViaSidecar(subtitle)) {
        Log.w(PlayerRuntimeController.TAG, "Second subtitle format not supported for id=${subtitle.id} url=${subtitle.url}")
        return
    }

    val key = subtitle.url
    val generation = ++secondGenerationCounter
    activeSecondGeneration = generation
    activeSecondSubtitleKey = key
    _uiState.update { it.copy(secondAddonSubtitle = subtitle) }
    fun isCurrent() = activeSecondSubtitleKey == key && activeSecondGeneration == generation

    secondSubtitleJob = scope.launch {
        try {
            val body = downloadSubtitleBody(subtitle.url, subtitle.lang, subtitle.headers)
            if (!isCurrent()) return@launch
            val cues = withContext(Dispatchers.Default) {
                parseSidecarTimedCuesRobust(body, subtitle.url).cues
            }
            if (!isCurrent()) return@launch
            if (cues.isEmpty()) {
                Log.w(PlayerRuntimeController.TAG, "Second subtitle parse empty for id=${subtitle.id}")
                activeSecondSubtitleKey = null
                activeSecondGeneration = 0L
                _uiState.update { it.copy(secondAddonSubtitle = null) }
                return@launch
            }
            secondTimedCues = cues
            Log.i(PlayerRuntimeController.TAG, "Second subtitle ready id=${subtitle.id} cues=${cues.size}")
            attachSecondSubtitleViewFromMain()
            while (isActive && isCurrent()) {
                renderSecondCuesAtCurrentPosition()
                delay(SECOND_RENDER_INTERVAL_MS)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isCurrent()) return@launch
            Log.w(PlayerRuntimeController.TAG, "Second subtitle failed id=${subtitle.id}: ${e.message}")
            activeSecondSubtitleKey = null
            activeSecondGeneration = 0L
            secondTimedCues = emptyList()
            clearSecondSubtitleViews()
            _uiState.update { it.copy(secondAddonSubtitle = null) }
        }
    }
}

/** Stops the second track entirely (player teardown, subtitles turned off). */
internal fun PlayerRuntimeController.stopSecondAddonSubtitle(clearState: Boolean = true) {
    secondSubtitleJob?.cancel()
    secondSubtitleJob = null
    activeSecondSubtitleKey = null
    activeSecondGeneration = 0L
    secondTimedCues = emptyList()
    lastSecondCueSignature = null
    clearSecondSubtitleViews()
    if (clearState) {
        _uiState.update { it.copy(secondAddonSubtitle = null) }
    }
}

private fun PlayerRuntimeController.postToSecondView(block: (SubtitleView) -> Unit) {
    val view = secondSubtitleViewRef?.get() ?: return
    if (Looper.myLooper() == Looper.getMainLooper()) {
        block(view)
    } else {
        secondMainHandler.post { secondSubtitleViewRef?.get()?.let(block) }
    }
}

private fun PlayerRuntimeController.clearSecondSubtitleViews() {
    postToSecondView { it.setCues(emptyList()) }
}

internal fun PlayerRuntimeController.renderSecondCuesAtCurrentPosition() {
    val cues = secondTimedCues
    if (cues.isEmpty() || activeSecondSubtitleKey == null) return
    val player = _exoPlayer ?: return
    val positionUs = (
        player.currentPosition.coerceAtLeast(0L) * 1_000L +
            audioDelayUs.get() -
            subtitleDelayUs.get()
        ).coerceAtLeast(0L)
    // The second line places itself; a file's own positions would put it over the main line.
    val active = collectActiveSidecarCues(cues, positionUs).map { cue ->
        cue.buildUpon()
            .setLine(Cue.DIMEN_UNSET, Cue.LINE_TYPE_FRACTION)
            .setPosition(Cue.DIMEN_UNSET)
            .setSize(Cue.DIMEN_UNSET)
            .build()
    }
    val stripSdh = currentPlayerSettingsForReport.subtitleStyle.stripSdh
    // Keep the line clear of the main one even when its own cues are unchanged.
    postToSecondView { placeSecondLine(it) }
    val signature = activeCueSignature(active, stripSdh) * 31 +
        _uiState.value.secondSubtitleStyle.hashCode()
    if (signature == lastSecondCueSignature) return
    lastSecondCueSignature = signature
    val sanitized = active.map { SubtitleMojibakeSanitizer.sanitizeCue(it) }
    val filtered = if (stripSdh) SubtitleSdhFilter.filterCues(sanitized) else sanitized
    val merged = PlayerSubtitleUtils.mergeOverlappingCues(filtered)
    val key = activeSecondSubtitleKey ?: return
    val generation = activeSecondGeneration.takeIf { it != 0L } ?: return
    val mainTexts = currentMainSubtitleTexts()
    secondMainHandler.post {
        if (activeSecondSubtitleKey != key || activeSecondGeneration != generation) return@post
        attachSecondSubtitleView(exoSubtitleViewRef?.get())
        secondSubtitleViewRef?.get()?.let { view -> showSecondSubtitle(view, merged, mainTexts) }
    }
}

/** The main line's visible text, from the cue tracker (sidecar and built-in tracks alike). */
private fun PlayerRuntimeController.currentMainSubtitleTexts(): List<CharSequence> {
    val text = subtitleCueTracker.state.value.text
    if (text.isBlank()) return emptyList()
    return text.split("\n").filter { it.isNotBlank() }
}

/** Puts the second subtitle view next to the main one, in the same frame. Main thread. */
private fun PlayerRuntimeController.attachSecondSubtitleViewFromMain() {
    secondMainHandler.post { attachSecondSubtitleView(exoSubtitleViewRef?.get()) }
}

/** Puts the second subtitle view next to the main one, in the same frame. Main thread. */
internal fun PlayerRuntimeController.attachSecondSubtitleView(main: SubtitleView?) {
    if (activeSecondSubtitleKey == null && _uiState.value.secondAddonSubtitle == null) return
    val parent = main?.parent as? ViewGroup ?: return
    val existing = secondSubtitleViewRef?.get()
    if (existing != null && existing.parent === parent) return
    (existing?.parent as? ViewGroup)?.removeView(existing)
    val second = SubtitleView(main.context).apply {
        id = R.id.second_subtitle_view
        isFocusable = false
    }
    val index = parent.indexOfChild(main) + 1
    parent.addView(
        second,
        index,
        ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
    )
    secondSubtitleViewRef = WeakReference(second)
    appliedSecondStyle = null
    lastSecondLayout = Long.MIN_VALUE
}

/** Draws [cues] on the second line with its own style, placed above the main line or at the top. Main thread. */
internal fun PlayerRuntimeController.showSecondSubtitle(
    view: SubtitleView,
    cues: List<Cue>,
    mainTexts: List<CharSequence>
) {
    val ui = _uiState.value
    val setting = ui.secondSubtitleStyle
    val style = setting.resolve(ui.subtitleStyle, ui.isHdrVideo)
    if (appliedSecondStyle != style) {
        appliedSecondStyle = style
        view.applySecondLineStyle(style)
        lastSecondLayout = Long.MIN_VALUE
    }
    secondShownMainTexts = mainTexts
    placeSecondLine(view)
    val placed = if (setting.position == SecondSubtitlePosition.TOP) {
        cues.map {
            it.buildUpon()
                .setLine(0.06f, Cue.LINE_TYPE_FRACTION)
                .setLineAnchor(Cue.ANCHOR_TYPE_START)
                .build()
        }
    } else {
        cues
    }
    view.setCues(placed)
}

/** Re-places the second line (after a main style change or a resize). Main thread. */
internal fun PlayerRuntimeController.relayoutSecondSubtitle() {
    if (Looper.myLooper() != Looper.getMainLooper()) return
    val view = secondSubtitleViewRef?.get() ?: return
    placeSecondLine(view)
}

private fun PlayerRuntimeController.placeSecondLine(view: SubtitleView) {
    val setting = _uiState.value.secondSubtitleStyle
    val style = appliedSecondStyle ?: return
    if (setting.position == SecondSubtitlePosition.TOP) {
        view.setPadding(0, 0, 0, 0)
        view.setBottomPaddingFraction(0f)
        return
    }
    val main = exoSubtitleViewRef?.get() ?: return
    val height = view.height
    if (height <= 0) return
    val mainStyle = _uiState.value.effectiveSubtitleStyle
    val mainFraction = (main.getTag(R.id.subtitle_view_bottom_fraction_tag) as? Float)
        ?: (0.06f + (mainStyle.verticalOffset / 250f)).coerceIn(0f, 0.4f)
    val metrics = view.resources.displayMetrics
    val mainSizePx = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP,
        EXO_SUBTITLE_BASE_SP_CONST * mainStyle.size / 100f,
        metrics
    )
    val secondSizePx = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP,
        EXO_SUBTITLE_BASE_SP_CONST * style.size / 100f,
        metrics
    )
    // Measured only when the main line's text, size or the width changes, not on every tick.
    val mainText = secondShownMainTexts.joinToString("\n")
    val measureKey = Triple(mainText, mainSizePx, view.width)
    if (secondMeasuredFor != measureKey) {
        secondMeasuredFor = measureKey
        secondMeasuredPx = mainBlockHeightPx(
            texts = secondShownMainTexts,
            textSizePx = mainSizePx,
            viewWidth = view.width,
            typeface = if (mainStyle.bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        )
    }
    val key = (mainFraction.toBits().toLong() * 31 + main.paddingBottom) * 31 +
        secondMeasuredPx * 31 + height
    if (key == lastSecondLayout) return
    lastSecondLayout = key
    val mainBottom = main.paddingBottom + (height - main.paddingBottom) * mainFraction
    val gap = secondSizePx * SECOND_LINE_GAP
    view.setPadding(0, 0, 0, 0)
    view.setBottomPaddingFraction(
        secondLineBottomFraction(mainBottom, secondMeasuredPx.toFloat(), gap, height.toFloat())
    )
}

private const val EXO_SUBTITLE_BASE_SP_CONST = 24f

/** Where the second line's bottom sits, as a share of the view's height: just above the main line. */
internal fun secondLineBottomFraction(
    mainBottomPx: Float,
    mainBlockPx: Float,
    gapPx: Float,
    heightPx: Float
): Float {
    if (heightPx <= 0f) return 0f
    return ((mainBottomPx + mainBlockPx + gapPx) / heightPx).coerceIn(0f, 0.9f)
}

private fun mainBlockHeightPx(
    texts: List<CharSequence>,
    textSizePx: Float,
    viewWidth: Int,
    typeface: Typeface
): Int {
    if (texts.isEmpty() || viewWidth <= 0) return 0
    val padding = textSizePx * SECOND_SUBTITLE_INNER_PADDING_RATIO
    val width = (viewWidth - padding * 2).toInt().coerceAtLeast(1)
    val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
        textSize = textSizePx
        this.typeface = typeface
    }
    return texts.sumOf { text ->
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .build()
            .height
    } + (padding * 2 * texts.size).toInt()
}

private fun SubtitleView.applySecondLineStyle(style: SubtitleStyleSettings) {
    setFixedTextSize(
        TypedValue.COMPLEX_UNIT_SP,
        EXO_SUBTITLE_BASE_SP_CONST * (style.size / 100f)
    )
    setApplyEmbeddedFontSizes(false)
    val edgeType = if (style.outlineEnabled) {
        CaptionStyleCompat.EDGE_TYPE_OUTLINE
    } else {
        CaptionStyleCompat.EDGE_TYPE_NONE
    }
    setStyle(
        CaptionStyleCompat(
            style.textColor,
            style.backgroundColor,
            android.graphics.Color.TRANSPARENT,
            edgeType,
            style.outlineColor,
            if (style.bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        )
    )
    setApplyEmbeddedStyles(true)
}
