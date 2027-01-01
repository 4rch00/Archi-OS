package com.nuvio.tv.ui.screens.curio

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.animation.animateContentSize
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import kotlinx.coroutines.delay
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.vector.ImageVector
import com.nuvio.tv.core.curio.CurioReaction
import androidx.compose.animation.shrinkVertically
import androidx.compose.material.icons.filled.Info
import androidx.compose.ui.input.key.onPreviewKeyEvent
import com.nuvio.tv.keyboard.KeyboardDialog as Dialog
import androidx.compose.ui.window.DialogProperties
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.nuvio.tv.R
import com.nuvio.tv.ui.theme.NuvioTheme

/** The page's base colour, also the colour the Home hero fades into. */
internal val CurioBase = Color(0xFF0D0D0D)

/** The shape of the poster menu: softly rounded, like the glass choices. */
internal val MenuShape = RoundedCornerShape(14.dp)

/**
 * The Rate button in the hold-OK menu. Clicking it pops up a small card with the three ratings. Choosing one
 * closes the card, and this button then shows the rating that was given.
 */
@OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)
@Composable
internal fun MenuRateButton(currentRating: CurioReaction?, onRate: (CurioReaction) -> Unit) {
    var cardOpen by remember { mutableStateOf(false) }
    var returnFocus by remember { mutableStateOf(false) }
    val rateFocus = remember { FocusRequester() }
    val firstChoice = remember { FocusRequester() }
    // Focus moves onto the first rating when the card opens, and back onto this button when it closes.
    LaunchedEffect(cardOpen) {
        if (cardOpen) {
            delay(60)
            runCatching { firstChoice.requestFocus() }
        }
    }
    LaunchedEffect(returnFocus) {
        if (returnFocus) {
            withFrameNanos { }
            runCatching { rateFocus.requestFocus() }
            returnFocus = false
        }
    }
    val loveIcon: (@Composable () -> Unit)? = if (currentRating == CurioReaction.Loved) {
        { DoubleThumbUpIcon() }
    } else {
        null
    }
    // A rated title is cleared by pressing its rating again, and Rate comes back.
    fun clearOrOpen() {
        if (currentRating != null) onRate(CurioReaction.Cleared) else cardOpen = true
    }
    GlassChip(
        label = stringResource(
            when (currentRating) {
                CurioReaction.Hidden -> R.string.curio_rate_not_for_me
                CurioReaction.Liked -> R.string.curio_rate_like
                CurioReaction.Loved -> R.string.curio_rate_love
                else -> R.string.curio_action_rate
            },
        ),
        selected = currentRating != null,
        onSelect = { clearOrOpen() },
        icon = if (loveIcon != null) {
            null
        } else if (currentRating == CurioReaction.Hidden) {
            Icons.Filled.ThumbDown
        } else {
            Icons.Filled.ThumbUp
        },
        iconSlot = loveIcon,
        focusRequester = rateFocus,
        modifier = Modifier.fillMaxWidth(),
    )
    if (cardOpen) {
        fun choose(reaction: CurioReaction) {
            cardOpen = false
            returnFocus = true
            onRate(reaction)
        }
        Dialog(
            onDismissRequest = {
                cardOpen = false
                returnFocus = true
            },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.35f)),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    Modifier
                        .width(300.dp)
                        .clip(MenuShape)
                        .background(CurioBase.copy(alpha = 0.9f), MenuShape)
                        .border(1.dp, Color.White.copy(alpha = 0.5f), MenuShape)
                        .padding(NuvioTheme.spacing.md),
                    verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
                ) {
                    GlassChip(
                        label = stringResource(R.string.curio_rate_not_for_me),
                        selected = false,
                        onSelect = { choose(CurioReaction.Hidden) },
                        icon = Icons.Filled.ThumbDown,
                        focusRequester = firstChoice,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    GlassChip(
                        label = stringResource(R.string.curio_rate_like),
                        selected = false,
                        onSelect = { choose(CurioReaction.Liked) },
                        icon = Icons.Filled.ThumbUp,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    GlassChip(
                        label = stringResource(R.string.curio_rate_love),
                        selected = false,
                        onSelect = { choose(CurioReaction.Loved) },
                        iconSlot = { DoubleThumbUpIcon() },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

/** The keys that count as OK on the TV remote, for the hold-OK menu. */
internal fun isSelectKey(keyCode: Int): Boolean =
    keyCode == AndroidKeyEvent.KEYCODE_DPAD_CENTER ||
        keyCode == AndroidKeyEvent.KEYCODE_ENTER ||
        keyCode == AndroidKeyEvent.KEYCODE_NUMPAD_ENTER

/**
 * The light-blue glow of the focused poster, the same colour as the Nuvio logo focus.
 *
 * Drawn as a stack of rounded rectangles, each a little larger than the last and fainter, so the light
 * fades out softly past the card's edge. No blur filter is used, which keeps it cheap on a Fire Stick.
 */
internal fun DrawScope.drawFocusHalo() {
    drawFocusHaloAround(0f, 0f, size.width, size.height)
}

/** The same glow around a rectangle inside this drawing area (left/top/width/height in pixels). */
internal fun DrawScope.drawFocusHaloAround(left: Float, top: Float, width: Float, height: Float) {
    // Many thin layers, so each step is too small to see as a ring; the falloff is squared for a soft edge.
    val steps = 16
    val stepPx = 1.dp.toPx()
    val baseRadius = 12.dp.toPx()
    for (i in steps downTo 1) {
        val grow = i * stepPx
        val t = 1f - (i - 1f) / steps
        val alpha = 0.10f * t * t
        drawRoundRect(
            color = Color(169f / 255f, 200f / 255f, 1f, alpha),
            topLeft = Offset(left - grow, top - grow),
            size = Size(width + grow * 2, height + grow * 2),
            cornerRadius = CornerRadius(baseRadius + grow),
        )
    }
}

/** The shape every header choice shares: a flat rectangle with softly rounded corners. */
internal val GlassShape = RoundedCornerShape(8.dp)

/**
 * The page background: a deep navy base with soft violet, mauve and blue glows, as in the Glassio reference.
 * When [bitmap] is given, that pre-drawn copy is drawn instead of running the gradients again.
 */
@Composable
internal fun CurioBackdrop(bitmap: ImageBitmap? = null) {
    Canvas(Modifier.fillMaxSize()) {
        if (bitmap != null) drawImage(bitmap) else drawCurioBackdrop(size.width, size.height)
    }
}

/** Renders the backdrop once into an image the same pixel size as the page. */
internal fun curioBackdropBitmap(width: Int, height: Int, hue: Float = 265f): ImageBitmap {
    val bitmap = ImageBitmap(width, height)
    val canvas = androidx.compose.ui.graphics.Canvas(bitmap)
    CanvasDrawScope().draw(
        density = Density(1f),
        layoutDirection = LayoutDirection.Ltr,
        canvas = canvas,
        size = Size(width.toFloat(), height.toFloat()),
    ) {
        drawCurioBackdrop(width.toFloat(), height.toFloat(), hue)
    }
    return bitmap
}

/**
 * Draws the backdrop gradients for a [pageWidth] by [pageHeight] page at the current origin. Passed
 * the page size so an overlay clipped to part of the screen can draw the exact same backdrop there.
 */
internal fun DrawScope.drawCurioBackdrop(pageWidth: Float, pageHeight: Float, hue: Float = 265f) {
    val pageSize = Size(pageWidth, pageHeight)
    // The design's page: a near black base, a soft glow in the colour of the chosen mood at the top left, and a
    // violet one at the bottom right.
    drawRect(CurioBase, size = pageSize)
    drawRect(
        brush = Brush.radialGradient(
            listOf(Color.hsv(hue, 0.62f, 0.62f).copy(alpha = 0.40f), Color.Transparent),
            center = Offset(pageWidth * 0.12f, pageHeight * 0.16f),
            radius = pageWidth * 0.46f,
        ),
        size = pageSize,
    )
    drawRect(
        brush = Brush.radialGradient(
            listOf(Color(0xFF5B3FD0).copy(alpha = 0.38f), Color.Transparent),
            center = Offset(pageWidth * 0.96f, pageHeight),
            radius = pageWidth * 0.40f,
        ),
        size = pageSize,
    )
}

/** The height of a header choice, the same as the mood focus rectangle. */
internal val GlassChipHeight = 48.dp

/**
 * A rectangle for the header choices, drawn the same way as the mood focus: a frosted white sheen with a
 * gradient edge, and the same 8dp corners and height. Lit when chosen or focused.
 */
@Composable
internal fun GlassChip(
    label: String,
    selected: Boolean,
    onSelect: () -> Unit,
    focusRequester: FocusRequester? = null,
    focusDown: FocusRequester? = null,
    focusUp: FocusRequester? = null,
    /** Explicit focus links left and right, so a drawer can be reached sideways from its neighbours. */
    focusLeft: FocusRequester? = null,
    focusRight: FocusRequester? = null,
    /** An icon drawn before the label, or on its own when [iconOnly] is set. */
    icon: ImageVector? = null,
    /** A square, icon-only choice, the height of the rectangle. */
    iconOnly: Boolean = false,
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
    /** Called when the choice gains focus, for drawers that open on focus. */
    onFocused: (() -> Unit)? = null,
    /** Called with true when focus arrives on the choice and false when it leaves, so a drawer can track focus. */
    onFocusChange: ((Boolean) -> Unit)? = null,
    /** A custom icon, drawn in place of [icon] (the double thumbs up for Love it). */
    iconSlot: (@Composable () -> Unit)? = null,
    /** Fully rounded ends, as on the new design's header and action buttons. */
    pill: Boolean = false,
    /** The main action: a solid white fill with dark text, like Play. */
    primary: Boolean = false,
    /** Replaces the icon and label, for a chip that holds something else (the level ring). */
    content: (@Composable androidx.compose.foundation.layout.RowScope.() -> Unit)? = null,
) {
    val chipShape = if (pill) androidx.compose.foundation.shape.RoundedCornerShape(50) else GlassShape
    val contentColor = if (primary) Color(0xFF111111) else Color.White
    var focused by remember { mutableStateOf(false) }
    // Focus is a bright, solid fill with a thick white edge, so the cursor is easy to find from across the room.
    val fill = when {
        focused -> 0.4f
        selected -> 0.16f
        else -> 0.05f
    }
    val edgeAlpha = when {
        focused -> 1f
        selected -> 0.6f
        else -> 0.2f
    }
    val edgeWidth = if (focused) 2.dp else 1.dp
    Box(
        Modifier
            .then(modifier)
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .then(if (focusDown != null) Modifier.focusProperties { down = focusDown } else Modifier)
            .then(if (focusUp != null) Modifier.focusProperties { up = focusUp } else Modifier)
            .then(
                if (focusLeft != null || focusRight != null) {
                    Modifier.focusProperties {
                        focusLeft?.let { left = it }
                        focusRight?.let { right = it }
                    }
                } else {
                    Modifier
                },
            )
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocused?.invoke()
                onFocusChange?.invoke(it.isFocused)
            }
            .height(GlassChipHeight)
            // The same glow as the posters and the mood row, drawn outside the chip.
            .drawBehind { if (focused) drawFocusHalo() }
            .clip(chipShape)
            .background(if (primary) Color.White.copy(alpha = if (focused) 1f else 0.92f) else Color.White.copy(alpha = fill), chipShape)
            .border(edgeWidth, Color.White.copy(alpha = if (primary && !focused) 0f else edgeAlpha), chipShape)
            .clickable(onClick = onSelect)
            .then(
                if (iconOnly) Modifier.width(GlassChipHeight)
                else Modifier.padding(horizontal = NuvioTheme.spacing.md),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (content != null) {
                content()
            } else if (iconSlot != null) {
                iconSlot()
            } else if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    tint = contentColor,
                    modifier = Modifier.size(18.dp),
                )
            }
            if (label.isNotEmpty()) {
                if (icon != null || iconSlot != null) Spacer(Modifier.width(NuvioTheme.spacing.xs))
                Text(
                    label,
                    color = contentColor,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = CurioButtonFont,
                        fontWeight = if (focused || selected) FontWeight.SemiBold else FontWeight.Normal,
                    ),
                )
            }
        }
    }
}

/** A runtime as people say it: 45m, 2h, or 1h 19m. */
internal fun curioRuntime(minutes: Int): String = when {
    minutes < 60 -> "${minutes}m"
    minutes % 60 == 0 -> "${minutes / 60}h"
    else -> "${minutes / 60}h ${minutes % 60}m"
}
