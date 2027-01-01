package com.nuvio.app.features.curio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import org.jetbrains.compose.resources.Font
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.drawscope.DrawScope
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.outfit_bold
import nuvio.composeapp.generated.resources.outfit_medium
import nuvio.composeapp.generated.resources.outfit_regular
import nuvio.composeapp.generated.resources.outfit_semibold
import androidx.compose.ui.unit.Dp

/** The shape every glass choice shares: a flat rectangle with softly rounded corners. */
internal val CurioGlassShape = RoundedCornerShape(8.dp)

/** The height of a glass choice, the same as the mood focus rectangle. */
internal val CurioGlassChipHeight = 34.dp

/** Two thumbs up side by side, for Love it. */
@Composable
internal fun CurioDoubleThumbUp(tint: Color = Color.White) {
    Box(Modifier.size(width = 22.dp, height = 18.dp)) {
        Icon(
            imageVector = Icons.Rounded.ThumbUp,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(16.dp).align(Alignment.CenterStart),
        )
        Icon(
            imageVector = Icons.Rounded.ThumbUp,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(16.dp).align(Alignment.CenterEnd),
        )
    }
}

/** The icon for a rating: double thumbs up for Love it, thumbs up for Like it, thumbs down for Not for me. */
@Composable
internal fun CurioRatingIcon(reaction: CurioReaction, tint: Color = Color.White) {
    when (reaction) {
        CurioReaction.Loved -> CurioDoubleThumbUp(tint)
        CurioReaction.Liked -> Icon(Icons.Rounded.ThumbUp, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
        CurioReaction.Hidden -> Icon(Icons.Rounded.ThumbDown, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
        CurioReaction.Cleared -> Unit
    }
}

/** The font for the Curio buttons: the same as everywhere. */
@Composable
internal fun curioButtonFontFamily(): FontFamily = FontFamily(
    Font(Res.font.outfit_regular, FontWeight.Normal, FontStyle.Normal),
    Font(Res.font.outfit_medium, FontWeight.Medium, FontStyle.Normal),
    Font(Res.font.outfit_semibold, FontWeight.SemiBold, FontStyle.Normal),
    Font(Res.font.outfit_bold, FontWeight.Bold, FontStyle.Normal),
)

/**
 * The light-blue glow of a selected card or chip, drawn as a stack of rounded rectangles that each grow a little and
 * fade out. No blur is used, which keeps it cheap on a phone.
 */
internal fun DrawScope.drawCurioHalo(cornerRadiusPx: Float = 12.dp.toPx()) {
    val steps = 14
    val stepPx = 1.dp.toPx()
    for (i in steps downTo 1) {
        val grow = i * stepPx
        val t = 1f - (i - 1f) / steps
        val alpha = 0.12f * t * t
        drawRoundRect(
            color = Color(169f / 255f, 200f / 255f, 1f, alpha),
            topLeft = Offset(-grow, -grow),
            size = Size(size.width + grow * 2, size.height + grow * 2),
            cornerRadius = CornerRadius(cornerRadiusPx + grow),
        )
    }
}

/** Draws the glow behind the content when [active]. */
internal fun Modifier.curioHalo(active: Boolean, cornerRadius: Dp = 12.dp): Modifier =
    if (!active) this else this.drawBehind { drawCurioHalo(cornerRadius.toPx()) }

/**
 * A glass choice: a frosted white rectangle with a hairline edge, lit when chosen or pressed. Used for the type
 * choices, the Play button and the other hero actions. [icon] draws before the label; [iconOnly] makes it square.
 */
@Composable
internal fun CurioGlassChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    iconOnly: Boolean = false,
    contentDescription: String? = null,
    /** A custom icon drawn in place of [icon], such as the thumbs for a rating. */
    iconSlot: (@Composable () -> Unit)? = null,
) {
    val buttonFont = curioButtonFontFamily()
    var pressed by remember { mutableStateOf(false) }
    val lit = selected || pressed
    val fill = if (lit) 0.16f else 0.05f
    val edgeAlpha = if (lit) 0.6f else 0.2f
    Box(
        modifier
            .height(CurioGlassChipHeight)
            .clip(CurioGlassShape)
            .background(Color.White.copy(alpha = fill), CurioGlassShape)
            .border(1.dp, Color.White.copy(alpha = edgeAlpha), CurioGlassShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {
                    pressed = true
                    onClick()
                    pressed = false
                },
            )
            .then(if (iconOnly) Modifier.width(CurioGlassChipHeight) else Modifier.padding(horizontal = 12.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (iconSlot != null) {
                iconSlot()
            } else if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp),
                )
            }
            if (label.isNotEmpty()) {
                if (icon != null || iconSlot != null) Spacer(Modifier.width(6.dp))
                Text(
                    text = label,
                    color = Color.White,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = buttonFont,
                        fontWeight = if (lit) FontWeight.SemiBold else FontWeight.Normal,
                    ),
                )
            }
        }
    }
}
