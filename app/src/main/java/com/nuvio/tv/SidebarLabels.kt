package com.nuvio.tv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import kotlin.math.floor

private const val MIN_LABEL_SP = 11f

/**
 * One text size for every label in the side menu: the largest at which the longest of them still fits.
 * It is known before the menu is drawn for the first time, so no word ever changes its size.
 */
@Composable
internal fun rememberSidebarLabelStyle(labels: List<String>, style: TextStyle, width: Dp): TextStyle {
    val measurer = rememberTextMeasurer(cacheSize = 32)
    val room = with(LocalDensity.current) { width.toPx() }
    return remember(labels, style, room) {
        val longest = labels.maxOfOrNull { measurer.measure(it, style, maxLines = 1, softWrap = false).size.width } ?: 0
        if (longest <= room || room <= 0f) style
        // Rounded down to half sizes: what is measured here and what is drawn may differ by a hair.
        else style.copy(fontSize = (floor(style.fontSize.value * room / longest * 2f) / 2f).coerceAtLeast(MIN_LABEL_SP).sp)
    }
}
