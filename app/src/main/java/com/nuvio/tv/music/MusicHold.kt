package com.nuvio.tv.music

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.tv.material3.Icon
import androidx.tv.material3.Text

/**
 * Click on OK, and a second action when OK is held. TV remotes send repeated key-down events
 * for a held button instead of pointer input, so the first repeat fires [onHold] and the
 * release afterwards is swallowed. Pointer clicks keep working through combinedClickable.
 * With no [onHold] this is a plain click.
 */
@OptIn(ExperimentalFoundationApi::class)
internal fun Modifier.musicHoldOk(
    onHold: (() -> Unit)?,
    interactionSource: MutableInteractionSource? = null,
    onClick: () -> Unit
): Modifier = composed {
    if (onHold == null) {
        if (interactionSource != null) {
            clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
        } else {
            clickable(onClick = onClick)
        }
    } else {
        var okDown by remember { mutableStateOf(false) }
        var holdFired by remember { mutableStateOf(false) }
        val base = onFocusChanged {
            if (!it.isFocused) {
                okDown = false
                holdFired = false
            }
        }.onPreviewKeyEvent { event ->
            val isOk = event.key == Key.DirectionCenter ||
                event.key == Key.Enter || event.key == Key.NumPadEnter
            if (!isOk) return@onPreviewKeyEvent false
            when (event.type) {
                KeyEventType.KeyDown -> {
                    if (event.nativeKeyEvent.repeatCount == 0) {
                        okDown = true
                        holdFired = false
                    } else if (okDown && !holdFired) {
                        holdFired = true
                        onHold()
                    }
                    true
                }
                KeyEventType.KeyUp -> {
                    if (okDown && !holdFired) onClick()
                    okDown = false
                    holdFired = false
                    true
                }
                else -> false
            }
        }
        if (interactionSource != null) {
            base.combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
                onLongClick = onHold
            )
        } else {
            base.combinedClickable(onClick = onClick, onLongClick = onHold)
        }
    }
}

/**
 * Put on the root of an overlay that a hold-OK opens. The hold is usually still down when the
 * overlay appears, and its repeats and its release would land on the first row and pick it at
 * once. OK is ignored until that release arrives or a fresh press starts (a key-down with
 * repeatCount 0), then everything passes through.
 */
internal fun Modifier.musicIgnoreHeldOk(): Modifier = composed {
    var okArmed by remember { mutableStateOf(false) }
    onPreviewKeyEvent { event ->
        val isOk = event.key == Key.DirectionCenter ||
            event.key == Key.Enter || event.key == Key.NumPadEnter
        if (!isOk || okArmed) return@onPreviewKeyEvent false
        when (event.type) {
            KeyEventType.KeyDown -> {
                if (event.nativeKeyEvent.repeatCount == 0) {
                    okArmed = true
                    false
                } else {
                    true
                }
            }
            KeyEventType.KeyUp -> {
                okArmed = true
                true
            }
            else -> false
        }
    }
}

/** One row of a [MusicChoiceOverlay]. */
internal data class MusicChoice(
    val label: String,
    val icon: ImageVector? = null,
    val selected: Boolean = false,
    val danger: Boolean = false,
    val onPick: () -> Unit
)

/**
 * A small centred menu for the hold-OK actions: a title, a few rows, Back closes it. Focus
 * starts on the first row, or on the selected row when there is one.
 */
@Composable
internal fun MusicChoiceOverlay(
    title: String,
    subtitle: String? = null,
    choices: List<MusicChoice>,
    onDismiss: () -> Unit
) {
    val firstFocus = remember { FocusRequester() }
    val startAt = choices.indexOfFirst { it.selected }.coerceAtLeast(0)
    val focusers = remember(choices.size) { List(choices.size) { FocusRequester() } }
    LaunchedEffect(choices.size) {
        runCatching { (focusers.getOrNull(startAt) ?: firstFocus).requestFocus() }
    }
    androidx.activity.compose.BackHandler(onBack = onDismiss)
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xD9000000))
            .musicIgnoreHeldOk(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier
                .padding(vertical = 24.dp)
                .width(420.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(MusicPalette.surface)
                .padding(20.dp)
        ) {
            Text(
                text = title,
                color = MusicPalette.text,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = MusicPalette.textSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(12.dp))
            Column(
                Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                choices.forEachIndexed { index, choice ->
                    MusicChoiceRow(
                        choice = choice,
                        modifier = Modifier
                            .focusRequester(focusers[index])
                            // The menu is drawn over the page, not in its own window, so the arrows
                            // are kept inside it: past the first or last row they stop instead of
                            // letting focus fall through to the page behind.
                            .onPreviewKeyEvent { event ->
                                if (event.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) {
                                    return@onPreviewKeyEvent false
                                }
                                when (event.key) {
                                    androidx.compose.ui.input.key.Key.DirectionDown -> {
                                        focusers.getOrNull(index + 1)?.let { runCatching { it.requestFocus() } }
                                        true
                                    }
                                    androidx.compose.ui.input.key.Key.DirectionUp -> {
                                        focusers.getOrNull(index - 1)?.let { runCatching { it.requestFocus() } }
                                        true
                                    }
                                    androidx.compose.ui.input.key.Key.DirectionLeft,
                                    androidx.compose.ui.input.key.Key.DirectionRight -> true
                                    else -> false
                                }
                            }
                    )
                }
            }
        }
    }
}

@Composable
private fun MusicChoiceRow(choice: MusicChoice, modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    val tint = when {
        focused -> Color(0xFF0D0D0D)
        choice.danger -> MusicPalette.accentCoral
        else -> MusicPalette.textSecondary
    }
    Row(
        modifier
            .fillMaxWidth()
            .height(46.dp)
            .then(
                if (focused) Modifier.stageRaised(true, RoundedCornerShape(10.dp))
                else Modifier.clip(RoundedCornerShape(10.dp))
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = choice.onPick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (choice.icon != null) {
            Icon(choice.icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
        }
        Text(
            text = choice.label,
            color = when {
                focused -> Color(0xFF0D0D0D)
                choice.danger -> MusicPalette.accentCoral
                else -> MusicPalette.text
            },
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (choice.selected) {
            Icon(Icons.Default.Check, contentDescription = null, tint = MusicPalette.accent, modifier = Modifier.size(18.dp))
        }
    }
}
