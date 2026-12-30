package com.nuvio.tv.livetv.ui

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import kotlin.math.ceil

/** Settings → Menu & Features → Shrink the Menu to Fit (provided around the side menus). */
val LocalSideMenuFit = compositionLocalOf { true }

/** Smallest size the menu shrinks to; below this it scrolls as before so items stay readable. */
private const val MIN_MENU_SCALE = 0.7f

/** The size it had last, so the menu opens in it instead of shrinking into it. */
private var lastScale = 1f

/** One size for the whole menu: the pages and what stands at its bottom (clock, options). */
@androidx.compose.runtime.Stable
class SideMenuScale {
    internal var scale by androidx.compose.runtime.mutableFloatStateOf(lastScale)
    internal var pinnedHeight by androidx.compose.runtime.mutableIntStateOf(0)
}

@androidx.compose.runtime.Composable
fun rememberSideMenuScale() = androidx.compose.runtime.remember { SideMenuScale() }

/**
 * Side menu: when everything doesn't fit, draw it all a little smaller (down to [MIN_MENU_SCALE])
 * instead of scrolling. [available] is the height left for the pages. Used inside the menu's
 * scrolling column, so if even the smallest size doesn't fit it still scrolls. [originX] 0 = left
 * edge, 0.5 = centre.
 */
fun Modifier.shrinkToFit(enabled: Boolean, available: Dp, originX: Float, menu: SideMenuScale): Modifier =
    if (!enabled) this else layout { measurable, constraints ->
        val p = measurable.measure(constraints)
        // The bottom part shrinks along, so its room counts too; the sum stays the same whatever the size is.
        val room = available.roundToPx() + menu.pinnedHeight * menu.scale
        val all = p.height + menu.pinnedHeight
        val scale = if (all <= room || all == 0) 1f else (room / all).coerceIn(MIN_MENU_SCALE, 1f)
        if (kotlin.math.abs(scale - menu.scale) > 0.004f) {
            menu.scale = scale
            lastScale = scale
        }
        val h = ceil(p.height * scale).toInt()
        layout(p.width, h) { p.placeScaled(this, scale, originX) }
    }

/** The clock and the options at the bottom: exactly the size of the pages above them. */
fun Modifier.shrinkWithMenu(enabled: Boolean, originX: Float, menu: SideMenuScale): Modifier =
    if (!enabled) this else layout { measurable, constraints ->
        val p = measurable.measure(constraints)
        if (menu.pinnedHeight != p.height) menu.pinnedHeight = p.height
        val scale = menu.scale
        layout(p.width, ceil(p.height * scale).toInt()) { p.placeScaled(this, scale, originX) }
    }

private fun androidx.compose.ui.layout.Placeable.placeScaled(scope: androidx.compose.ui.layout.Placeable.PlacementScope, scale: Float, originX: Float) = with(scope) {
    if (scale == 1f) place(0, 0)
    else placeWithLayer(0, 0) {
        scaleX = scale
        scaleY = scale
        transformOrigin = TransformOrigin(originX, 0f)
    }
}
