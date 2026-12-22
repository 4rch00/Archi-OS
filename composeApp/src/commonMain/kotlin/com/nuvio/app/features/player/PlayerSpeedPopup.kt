package com.nuvio.app.features.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.nuvio.app.core.ui.Slider
import com.nuvio.app.core.ui.glass.ambientLiquidGlass
import com.nuvio.app.core.ui.nuvio
import kotlin.math.roundToInt
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.compose_player_speed
import nuvio.composeapp.generated.resources.player_speed_apply
import nuvio.composeapp.generated.resources.player_speed_decrease
import nuvio.composeapp.generated.resources.player_speed_edit
import nuvio.composeapp.generated.resources.player_speed_increase
import nuvio.composeapp.generated.resources.player_speed_input_range
import org.jetbrains.compose.resources.stringResource

private val playbackSpeedPresets = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

@Composable
internal fun PlayerSpeedPopup(
    visible: Boolean,
    currentSpeed: Float,
    onSpeedSelected: (Float) -> Unit,
    onDismiss: () -> Unit,
    range: PlaybackSpeedRange = PlaybackSpeedRange.Video,
) {
    if (!visible) return
    val density = LocalDensity.current
    val gapPx = with(density) { 8.dp.roundToPx() }
    val windowInfo = LocalWindowInfo.current
    val hostIme = WindowInsets.ime
    var popupImeBottom by remember { mutableIntStateOf(0) }
    val availableHeight = remember(density, windowInfo, hostIme) {
        {
            val imeBottom = maxOf(hostIme.getBottom(density), popupImeBottom)
            val windowHeight = windowInfo.containerSize.height
            windowHeight.takeIf { it > 0 && imeBottom > 0 }
                ?.let { (it - imeBottom).coerceAtLeast(0) }
        }
    }
    val positionProvider = remember(gapPx, availableHeight) {
        AboveAnchorPositionProvider(gapPx, availableHeight)
    }

    Popup(
        popupPositionProvider = positionProvider,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
    ) {
        val imeBottom = WindowInsets.ime.getBottom(density)
        SideEffect { popupImeBottom = imeBottom }
        val visibleHeight = availableHeight()
        val heightLimit = if (visibleHeight == null) Modifier else {
            Modifier.heightIn(max = with(density) { visibleHeight.toDp() })
        }
        val shape = RoundedCornerShape(16.dp)
        Column(
            modifier = Modifier
                .width(320.dp)
                .then(heightLimit)
                .clip(shape)
                .ambientLiquidGlass(
                    shape = shape,
                    tint = Color.Black.copy(alpha = 0.45f),
                    fallback = Color.Black.copy(alpha = 0.6f),
                    blurRadius = 16.dp,
                    refractionHeight = 10.dp,
                    refractionAmount = 18.dp,
                )
                .border(1.dp, Color.White.copy(alpha = 0.12f), shape)
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
        ) {
            PlaybackSpeedSelector(currentSpeed, range, onSpeedSelected)
        }
    }
}

@Composable
internal fun PlaybackSpeedSelector(
    currentSpeed: Float,
    range: PlaybackSpeedRange,
    onSpeedSelected: (Float) -> Unit,
) {
    val tick = range.tickFor(currentSpeed)
    val value = formatPlaybackSpeedLabel(currentSpeed)
    val speedLabel = stringResource(Res.string.compose_player_speed)
    val editLabel = stringResource(Res.string.player_speed_edit)
    val applyLabel = stringResource(Res.string.player_speed_apply)
    val accent = MaterialTheme.nuvio.colors.accent
    val keyboard = LocalSoftwareKeyboardController.current
    val inputFocus = remember { FocusRequester() }
    var draft by remember { mutableStateOf<TextFieldState?>(null) }
    val enteredSpeed = draft?.text?.toString()?.let(range::parseInput)

    fun select(speed: Float) {
        if (draft != null) keyboard?.hide()
        draft = null
        onSpeedSelected(speed)
    }

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SpeedStepButton(increase = false, enabled = tick > range.minTick) {
                select(range.speedAt(tick - 1))
            }
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                val input = draft
                if (input == null) {
                    TextButton(
                        onClick = {
                            val number = value.removeSuffix("x")
                            draft = TextFieldState(number, initialSelection = TextRange(0, number.length))
                        },
                        modifier = Modifier.semantics {
                            contentDescription = editLabel
                            stateDescription = value
                        },
                    ) {
                        Text(
                            value,
                            color = Color.White,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Icon(
                            Icons.Rounded.Edit,
                            contentDescription = null,
                            modifier = Modifier.padding(start = 6.dp).size(16.dp),
                            tint = Color.White.copy(alpha = 0.60f),
                        )
                    }
                } else {
                    LaunchedEffect(Unit) {
                        inputFocus.requestFocus()
                        keyboard?.show()
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        BasicTextField(
                            state = input,
                            modifier = Modifier
                                .widthIn(min = 72.dp, max = 112.dp)
                                .background(Color.White.copy(alpha = 0.08f), RoundedCornerShape(8.dp))
                                .padding(horizontal = 8.dp, vertical = 5.dp)
                                .focusRequester(inputFocus)
                                .semantics { contentDescription = speedLabel },
                            lineLimits = TextFieldLineLimits.SingleLine,
                            textStyle = MaterialTheme.typography.titleLarge.copy(
                                color = Color.White,
                                textAlign = TextAlign.Center,
                            ),
                            cursorBrush = SolidColor(accent),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Decimal,
                                imeAction = ImeAction.Done,
                            ),
                            onKeyboardAction = { enteredSpeed?.let(::select) },
                        )
                        IconButton(
                            onClick = { enteredSpeed?.let(::select) },
                            enabled = enteredSpeed != null,
                        ) {
                            Icon(
                                Icons.Rounded.Check,
                                contentDescription = applyLabel,
                                tint = if (enteredSpeed != null) accent else Color.Gray,
                            )
                        }
                    }
                }
            }
            SpeedStepButton(increase = true, enabled = tick < range.maxTick) {
                select(range.speedAt(tick + 1))
            }
        }
        if (draft != null && enteredSpeed == null) {
            Text(
                stringResource(
                    Res.string.player_speed_input_range,
                    formatPlaybackSpeedLabel(range.minSpeed),
                    formatPlaybackSpeedLabel(range.maxSpeed),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.72f),
            )
        }
        Slider(
            value = tick.toFloat(),
            valueRange = range.minTick.toFloat()..range.maxTick.toFloat(),
            steps = range.maxTick - range.minTick - 1,
            onValueChange = { select(range.speedAt(it.roundToInt())) },
            modifier = Modifier.fillMaxWidth().semantics {
                contentDescription = speedLabel
                stateDescription = value
            },
        )
        Row(Modifier.fillMaxWidth()) {
            playbackSpeedPresets.forEach { speed ->
                val isSelected = tick == range.tickFor(speed)
                val shape = RoundedCornerShape(8.dp)
                TextButton(
                    onClick = { select(speed) },
                    modifier = Modifier.weight(1f).semantics { selected = isSelected },
                    contentPadding = PaddingValues(0.dp),
                ) {
                    Text(
                        formatPlaybackSpeedLabel(speed),
                        modifier = Modifier.background(
                            if (isSelected) accent.copy(alpha = 0.18f) else Color.Transparent,
                            shape,
                        ).padding(horizontal = 4.dp, vertical = 4.dp),
                        color = if (isSelected) accent else Color.White,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
    }
}

@Composable
private fun SpeedStepButton(increase: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val step = formatPlaybackSpeedLabel(0.01f)
    val action = if (increase) Res.string.player_speed_increase else Res.string.player_speed_decrease
    IconButton(onClick = onClick, enabled = enabled) {
        Box(
            modifier = Modifier.size(36.dp).background(Color.White.copy(alpha = 0.09f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (increase) Icons.Rounded.Add else Icons.Rounded.Remove,
                contentDescription = stringResource(action, step),
                tint = Color.White.copy(alpha = if (enabled) 1f else 0.35f),
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

internal class AboveAnchorPositionProvider(
    private val gapPx: Int,
    private val availableHeight: () -> Int?,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val maxX = (windowSize.width - popupContentSize.width).coerceAtLeast(0)
        val inset = minOf(gapPx, maxX / 2)
        val x = (anchorBounds.center.x - popupContentSize.width / 2).coerceIn(inset, maxX - inset)
        val above = anchorBounds.top - gapPx - popupContentSize.height
        val y = if (above >= 0) above else (anchorBounds.bottom + gapPx)
        // The popup framework can already report IME-clipped bounds. Use the tighter
        // height instead of subtracting the keyboard from those bounds again.
        val visibleHeight = minOf(windowSize.height, availableHeight() ?: windowSize.height)
        val maxY = (visibleHeight - popupContentSize.height).coerceAtLeast(0)
        return IntOffset(x, y.coerceIn(0, maxY))
    }
}
