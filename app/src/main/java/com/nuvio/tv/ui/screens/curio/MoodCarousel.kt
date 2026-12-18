package com.nuvio.tv.ui.screens.curio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.tv.core.curio.contract.CurioMoodId
import com.nuvio.tv.ui.theme.InterFamily
import kotlin.math.abs

/** How many moods either side of the highlighted one are drawn. The rest are off screen. */
private const val VISIBLE_SIDE = 3

/** How faint a mood reads at each step from the highlighted one, as in the design. */
private val DistanceAlpha = floatArrayOf(1f, 0.78f, 0.46f, 0.22f)

/**
 * The mood picker, as in the design: one flat line of moods with a chevron at each end. The highlighted mood
 * is a pill with a star and the others are plain text that fades the further it sits. The line goes round with
 * no end, so the last mood leads back to the first. Left and right move the highlight and apply it at once, so
 * the shelf follows. OK applies it too. Up and down are left alone, so focus still moves to the rest of the page.
 * While focus is on the row, the whole line sits in a frame and the pill turns solid white.
 */
@Composable
fun MoodCarousel(
    selected: CurioMoodId,
    labels: Map<CurioMoodId, String>,
    onApply: (CurioMoodId) -> Unit,
    modifier: Modifier = Modifier,
) {
    val moods = CurioMoodId.entries
    val count = moods.size
    var highlight by remember { mutableStateOf(moods.indexOf(selected).coerceAtLeast(0)) }
    LaunchedEffect(selected) {
        highlight = moods.indexOf(selected).coerceAtLeast(0)
    }
    var rowFocused by remember { mutableStateOf(false) }

    Box(
        modifier
            .fillMaxWidth()
            .height(32.dp)
            // onFocusChanged has to sit before focusable(), so it watches the row's own focus.
            .onFocusChanged { rowFocused = it.hasFocus }
            .focusable()
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (event.key) {
                    Key.DirectionLeft -> {
                        highlight = (highlight - 1 + count) % count
                        onApply(moods[highlight])
                        true
                    }
                    Key.DirectionRight -> {
                        highlight = (highlight + 1) % count
                        onApply(moods[highlight])
                        true
                    }
                    Key.Enter, Key.DirectionCenter -> {
                        onApply(moods[highlight])
                        true
                    }
                    else -> false
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val frame = RoundedCornerShape(50)
        Row(
            Modifier
                .height(32.dp)
                .clip(frame)
                .background(if (rowFocused) Color.White.copy(alpha = 0.10f) else Color.Transparent, frame)
                .then(if (rowFocused) Modifier.border(1.dp, Color.White.copy(alpha = 0.55f), frame) else Modifier)
                .padding(horizontal = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Chevron(left = true, focused = rowFocused)
            for (offset in -VISIBLE_SIDE..VISIBLE_SIDE) {
                val mood = moods[(highlight + offset + count * 2) % count]
                val label = labels[mood].orEmpty()
                if (offset == 0) SelectedMood(label, rowFocused) else PlainMood(label, abs(offset))
            }
            Chevron(left = false, focused = rowFocused)
        }
    }
}

@Composable
private fun Chevron(left: Boolean, focused: Boolean) {
    Icon(
        imageVector = if (left) Icons.Filled.ChevronLeft else Icons.Filled.ChevronRight,
        contentDescription = null,
        tint = if (focused) Color.White else StudioInk3.copy(alpha = 0.7f),
        modifier = Modifier.size(19.dp),
    )
}

@Composable
private fun PlainMood(label: String, distance: Int) {
    Text(
        text = label,
        color = StudioInk3.copy(alpha = StudioInk3.alpha * DistanceAlpha[distance.coerceIn(0, DistanceAlpha.lastIndex)]),
        fontFamily = InterFamily,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Clip,
        modifier = Modifier.padding(horizontal = 9.dp),
    )
}

@Composable
private fun SelectedMood(label: String, focused: Boolean) {
    val ink = if (focused) StudioBase else StudioInk
    Row(
        Modifier
            .height(28.dp)
            .clip(RoundedCornerShape(50))
            .background(if (focused) Color.White else Color.White.copy(alpha = 0.16f), RoundedCornerShape(50))
            .padding(horizontal = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = ink, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            color = ink,
            fontFamily = InterFamily,
            fontSize = 16.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
        )
    }
}
