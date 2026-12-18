package com.nuvio.tv.ui.screens.curio

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.tv.ui.theme.InterFamily

/*
 * The Curio design's "Studio" look, taken from the mockup (a 1920 by 1080 stage; every size here is the mockup's
 * pixel value halved, since the TV runs at two pixels to the dp): a near black page, soft white tints for buttons at
 * rest, and a solid white button with dark text for whatever has focus, grown 5 percent.
 */

/** The page's base colour. */
internal val StudioBase = Color(0xFF0D0D0D)

/** Main text, and the two softer tones of it. */
internal val StudioInk = Color(0xFFF5F5F5)
internal val StudioInk2 = Color(0xFFF5F5F5).copy(alpha = 0.76f)
internal val StudioInk3 = Color(0xFFF5F5F5).copy(alpha = 0.58f)

/** The small violet used for the current type's dot and the level ring. */
internal val StudioAccent = Color(0xFF9A7CF6)

/** The mockup's page margin: 96 px. */
internal val StudioMargin = 48.dp

/** How a button looks when it is not focused. Focus is always a solid white button with dark text. */
internal enum class StudioTone {
    /** Bare text, as in the type picker. */
    Plain,

    /** The chosen one in a group: a soft white tint. */
    Current,

    /** An ordinary button: a faint white tint. */
    Soft,

    /** The main action: solid off-white with dark text. */
    Primary,

    /** A small status chip: a faint tint with a thin edge. */
    Chip,
}

/**
 * The Studio button: fully rounded, flat, and solid white under focus. [height], padding and type size default to
 * the mockup's action buttons; the type picker and the level chip pass their own.
 */
@Composable
internal fun StudioButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tone: StudioTone = StudioTone.Soft,
    height: Dp = 34.dp,
    horizontalPadding: Dp = 15.dp,
    fontSize: TextUnit = 13.sp,
    fontWeight: FontWeight = FontWeight.Bold,
    icon: ImageVector? = null,
    iconSize: Dp = 14.dp,
    /** A custom icon, given the button's current text colour. */
    iconSlot: (@Composable (Color) -> Unit)? = null,
    /** A round, icon-only button as wide as it is tall. */
    iconOnly: Boolean = false,
    contentDescription: String? = null,
    /** The small violet dot after the label that marks the chosen type. */
    dot: Boolean = false,
    /** A button that cannot be chosen is dimmed and skipped by focus. */
    enabled: Boolean = true,
    /** Fully rounded by default; the dice answers that are tiles use a softly rounded rectangle. */
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(50),
    focusRequester: FocusRequester? = null,
    focusUp: FocusRequester? = null,
    focusDown: FocusRequester? = null,
    focusLeft: FocusRequester? = null,
    focusRight: FocusRequester? = null,
    onFocusChange: ((Boolean) -> Unit)? = null,
    /** Replaces everything inside, given the button's current text colour. */
    content: (@Composable RowScope.(Color) -> Unit)? = null,
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.05f else 1f, tween(140), label = "studio-scale")
    val background = when {
        focused -> Color.White
        tone == StudioTone.Plain -> Color.Transparent
        tone == StudioTone.Current -> Color.White.copy(alpha = 0.16f)
        tone == StudioTone.Soft -> Color.White.copy(alpha = 0.10f)
        tone == StudioTone.Primary -> StudioInk
        else -> Color.White.copy(alpha = 0.08f)
    }
    val ink = when {
        focused || tone == StudioTone.Primary -> StudioBase
        tone == StudioTone.Plain -> StudioInk2
        else -> StudioInk
    }
    Box(
        modifier
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .focusProperties {
                canFocus = enabled
                focusUp?.let { up = it }
                focusDown?.let { down = it }
                focusLeft?.let { left = it }
                focusRight?.let { right = it }
            }
            .onFocusChanged {
                focused = it.isFocused
                onFocusChange?.invoke(it.isFocused)
            }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .height(height)
            .then(if (iconOnly) Modifier.width(height) else Modifier)
            .clip(shape)
            .background(background, shape)
            .then(if (tone == StudioTone.Chip && !focused) Modifier.border(0.75.dp, Color.White.copy(alpha = 0.12f), shape) else Modifier)
            .alpha(if (enabled) 1f else 0.38f)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = if (iconOnly) 0.dp else horizontalPadding),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (content != null) {
                content(ink)
            } else {
                if (iconSlot != null) {
                    iconSlot(ink)
                } else if (icon != null) {
                    Icon(icon, contentDescription = contentDescription, tint = ink, modifier = Modifier.size(iconSize))
                }
                if (label.isNotEmpty()) {
                    if (icon != null || iconSlot != null) Spacer(Modifier.width(7.dp))
                    Text(label, color = ink, fontFamily = InterFamily, fontSize = fontSize, fontWeight = fontWeight, maxLines = 1)
                }
                if (dot) {
                    Spacer(Modifier.width(5.dp))
                    Box(Modifier.size(4.dp).clip(CircleShape).background(StudioAccent))
                }
            }
        }
    }
}

/**
 * One row of a Studio menu (the hold-OK menu on a poster): a soft pill the width of the menu, its icon and name at
 * the left. Focus turns it solid white with dark type, like every other Studio button. [current] marks the choice
 * already made with a lit tone and a tick.
 */
@Composable
internal fun StudioMenuRow(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    iconSlot: (@Composable (Color) -> Unit)? = null,
    current: Boolean = false,
    focusRequester: FocusRequester? = null,
) {
    StudioButton(
        label = "",
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        tone = if (current) StudioTone.Current else StudioTone.Soft,
        height = 36.dp,
        horizontalPadding = 14.dp,
        shape = RoundedCornerShape(12.dp),
        focusRequester = focusRequester,
        content = { ink ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (iconSlot != null) {
                    iconSlot(ink)
                    Spacer(Modifier.width(10.dp))
                } else if (icon != null) {
                    Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(10.dp))
                }
                Text(label, color = ink, fontFamily = InterFamily, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.weight(1f))
                if (current) Icon(Icons.Filled.Check, contentDescription = null, tint = ink, modifier = Modifier.size(14.dp))
            }
        },
    )
}
