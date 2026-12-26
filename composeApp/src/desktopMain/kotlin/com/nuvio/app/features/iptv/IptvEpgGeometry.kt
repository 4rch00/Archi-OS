package com.nuvio.app.features.iptv

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Hours of the timeline shown before and after the current half hour. */
internal const val EpgHoursBack = 6
internal const val EpgHoursForward = 18
internal const val EpgHalfHourMs = 30 * 60 * 1000L

internal fun floorToHalfHour(ms: Long): Long = (ms / EpgHalfHourMs) * EpgHalfHourMs

/**
 * Maps programme times to horizontal pixels for an EPG timeline.
 *
 * Kept separate from the composables so the arithmetic can be tested without a UI: an off-by-one
 * here draws every block in the wrong place, and the Live tab and the Guide tab must agree.
 *
 * @param pxPerMinute pixel width of one minute of timeline.
 */
internal data class EpgGeometry(
    val rangeStart: Long,
    val rangeEnd: Long,
    val pxPerMinute: Float,
    /** The clock instant the timeline is drawn against; drives the now-line and progress. */
    val nowMs: Long,
) {
    init {
        require(rangeEnd > rangeStart) { "EPG range must advance: $rangeStart..$rangeEnd" }
        require(pxPerMinute > 0f) { "EPG scale must be positive: $pxPerMinute" }
    }

    val totalMinutes: Float get() = (rangeEnd - rangeStart) / 60_000f
    val totalWidthPx: Float get() = totalMinutes * pxPerMinute

    /** Pixel position of "now" within the timeline. */
    val nowPx: Float get() = xOf(nowMs)

    fun xOf(ms: Long): Float = ((ms - rangeStart) / 60_000f) * pxPerMinute

    /** Width in pixels of the span [from]..[to]; always positive. */
    fun widthOf(from: Long, to: Long): Float =
        (((to - from) / 60_000f) * pxPerMinute).coerceAtLeast(0f)

    /** True when any part of [program] falls inside the visible range. */
    fun overlaps(program: EpgProgram): Boolean =
        program.stopMs > rangeStart && program.startMs < rangeEnd

    companion object {
        /**
         * Timeline anchored to the current half hour, as both EPG views use it.
         *
         * [hoursBack] and [hoursForward] bound the scrollable range. The view is not automatically
         * scrolled to the middle of a symmetric range: callers position the viewport so "now" is
         * near the left edge, which is what makes the now-line visible on open.
         */
        fun around(
            now: Long,
            pxPerMinute: Float,
            hoursBack: Int = EpgHoursBack,
            hoursForward: Int = EpgHoursForward,
        ): EpgGeometry {
            val anchor = floorToHalfHour(now)
            return EpgGeometry(
                rangeStart = anchor - hoursBack * 60 * 60 * 1000L,
                rangeEnd = anchor + hoursForward * 60 * 60 * 1000L,
                pxPerMinute = pxPerMinute,
                nowMs = now,
            )
        }
    }
}

/**
 * Pixels of timeline advance per minute of guide width.
 *
 * The timeline is fixed at the base scale by default, so a wider window reveals more of the
 * schedule rather than stretching it. On a very wide window the scale is raised a little so the
 * extra room is used for detail instead of leaving a long tail of empty future cells.
 */
internal val EpgMinuteWidth = 4.dp

/**
 * Chooses the timeline scale so a requested number of hours fills the viewport.
 *
 * The guide has an explicit span picker (like other players' "Hours" control), so the scale is
 * whatever makes that span fit exactly. Falls back to the base scale when the viewport is not
 * measurable yet, which is what the first frame sees.
 *
 * @param viewportWidthDp width available to the timeline, excluding the channel column.
 * @param hoursToShow the span the ruler should cover across the viewport.
 * @param basePxPerMinute the scale used before the viewport is known.
 */
internal fun epgPxPerMinuteForSpan(
    viewportWidthDp: Float,
    hoursToShow: Int,
    basePxPerMinute: Float,
    density: Float,
): Float {
    if (viewportWidthDp <= 0f || hoursToShow <= 0 || density <= 0f) return basePxPerMinute
    // dp per minute across the span, converted to pixels per minute to match EpgGeometry.
    val dpPerMinute = viewportWidthDp / (hoursToShow * 60f)
    return dpPerMinute * density
}

/**
 * Chooses the timeline scale for a viewport, growing it only when there is more room than the
 * base scale needs. Retained for callers that do not specify a span.
 */
internal fun epgPxPerMinute(
    viewportWidthDp: Float,
    basePxPerMinute: Float,
): Float {
    if (viewportWidthDp <= 0f || basePxPerMinute <= 0f) return basePxPerMinute
    val hoursVisible = viewportWidthDp / basePxPerMinute / 60f
    return if (hoursVisible >= MaxHoursBeforeZoom) {
        basePxPerMinute * 1.5f
    } else {
        basePxPerMinute
    }
}

/**
 * Above this many hours across the viewport there is more schedule than is comfortable to scan,
 * so the timeline zooms in one step.
 */
internal const val MaxHoursBeforeZoom = 20f

/** Spans offered by the Hours control, matching the choices other players expose. */
internal val EpgHourSpans = listOf(2, 3, 4, 6, 8, 12)

/** Shortest span, so the grid still shows a usable amount of schedule. */
internal const val EpgMinHours = 2

/** Computes the body-relative layout for the Live tab. Pure so it can be unit tested. */
internal data class EpgLiveLayout(
    val railWidth: Dp,
    val infoPanelWidth: Dp,
    val channelColumnWidth: Dp,
    val playerRowHeight: Dp,
    val rowHeight: Dp,
    val iconOnlyRail: Boolean,
    val infoAsStrip: Boolean,
    val showDescription: Boolean,
) {
    companion object {
        private val GridFloor = 220.dp
        private val RulerHeight = 46.dp

        /**
         * @param bodyWidth available width for the tab body, the whole window minus any chrome.
         * @param bodyHeight available height for the tab body, below the header.
         */
        fun forSize(bodyWidth: Dp, bodyHeight: Dp): EpgLiveLayout {
            val iconOnly = bodyWidth < 1024.dp
            val railWidth = when {
                bodyWidth >= 1600.dp -> 250.dp
                bodyWidth >= 1280.dp -> 236.dp
                bodyWidth >= 1024.dp -> 216.dp
                else -> 72.dp
            }
            val infoWidth = when {
                iconOnly -> 0.dp
                // The channel panel is a little wider than the player used to allow, but capped
                // so it never eats the picture.
                else -> (bodyWidth * 0.30f).coerceIn(320.dp, 430.dp)
            }
            // Wide enough for a full channel name without truncating on a typical playlist,
            // e.g. "US : ACCUWEATHER...", which used to clip.
            val channelColumn = when {
                bodyWidth >= 1600.dp -> 260.dp
                bodyWidth >= 1280.dp -> 244.dp
                else -> 220.dp
            }
            val showDescription = bodyWidth >= 1280.dp

            // The grid keeps at least its floor; the player row gives way instead. On a short
            // window both the player floor and the row height drop so nothing is clipped.
            val shortWindow = bodyHeight < 700.dp
            val playerFloor = if (shortWindow) 160.dp else 220.dp
            val playerCeiling = 560.dp
            val gridFloor = if (shortWindow) GridFloor - 40.dp else GridFloor
            val available = bodyHeight - gridFloor
            val playerRow = (bodyHeight * 0.46f)
                .coerceIn(playerFloor, playerCeiling)
                .coerceAtMost(available.coerceAtLeast(playerFloor))

            return EpgLiveLayout(
                railWidth = railWidth,
                infoPanelWidth = infoWidth,
                channelColumnWidth = channelColumn,
                playerRowHeight = playerRow,
                rowHeight = if (shortWindow) 52.dp else 58.dp,
                iconOnlyRail = iconOnly,
                infoAsStrip = iconOnly,
                showDescription = showDescription,
            )
        }

        /** Height of the sticky time ruler above the rows. */
        val RulerRowHeight: Dp get() = RulerHeight
    }
}
