package com.nuvio.app.music

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.pow
import kotlin.math.roundToInt
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

// ---- transitions ----

/**
 * A picture of what the chosen transition does between two songs: two bars for the songs, with the
 * overlap shaded. Gapless and Off show no overlap (Off a wider gap). Fade shows its length. Crossmix
 * shows its length too, or a fixed blend while the length is left to the songs.
 */
@Composable
internal fun TransitionDiagram() {
    val mode by MusicSettings.transitionMode.collectAsState()
    val crossfade by MusicSettings.crossfadeSeconds.collectAsState()
    val crossmixLength by MusicSettings.crossmixLengthSeconds.collectAsState()
    val overlap = when (mode) {
        MusicTransitionMode.CROSSMIX ->
            if (crossmixLength > 0) (crossmixLength / 24f).coerceIn(0.15f, 0.7f) else 0.42f
        MusicTransitionMode.FADE ->
            (crossfade / MusicSettings.CROSSFADE_MAX_SECONDS.toFloat()).coerceIn(0.1f, 0.7f)
        else -> 0f
    }
    val caption = when (mode) {
        MusicTransitionMode.CROSSMIX ->
            if (crossmixLength > 0) stringResource(Res.string.music_trans_visual_crossmix_length, crossmixLength)
            else stringResource(Res.string.music_visual_crossmix)
        MusicTransitionMode.FADE -> stringResource(Res.string.music_visual_crossfade, crossfade)
        MusicTransitionMode.GAPLESS -> stringResource(Res.string.music_visual_gapless)
        MusicTransitionMode.OFF -> stringResource(Res.string.music_trans_visual_off)
    }
    val overlapText = when (mode) {
        MusicTransitionMode.CROSSMIX ->
            if (crossmixLength > 0) stringResource(Res.string.music_trans_visual_overlap, crossmixLength)
            else stringResource(Res.string.music_trans_visual_overlap_auto)
        MusicTransitionMode.FADE -> stringResource(Res.string.music_trans_visual_overlap, crossfade)
        else -> stringResource(Res.string.music_trans_visual_no_overlap)
    }
    val accent = MusicPalette.accent
    val bar = MusicPalette.surfaceFocused
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(musicCorner(28.dp)))
            .background(MusicPalette.surface)
            .padding(18.dp)
            .semantics { contentDescription = caption }
    ) {
        Text(
            text = stringResource(Res.string.music_visual_between).uppercase(),
            color = MusicPalette.textMuted,
            fontSize = 12.sp,
            letterSpacing = 0.8.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(12.dp))
        Canvas(Modifier.fillMaxWidth().height(84.dp)) {
            val rowH = 30.dp.toPx()
            val gap = 12.dp.toPx()
            val corner = CornerRadius(rowH / 2)
            val halfGap = if (mode == MusicTransitionMode.OFF) 9.dp.toPx() else 3.dp.toPx()
            val endA = size.width * (0.5f + overlap / 2f) - if (overlap == 0f) halfGap else 0f
            val startB = size.width * (0.5f - overlap / 2f) + if (overlap == 0f) halfGap else 0f
            val fade = (endA - startB).coerceAtLeast(0f)
            // The shaded overlap, behind both bars.
            if (fade > 0f) {
                drawRoundRect(
                    color = accent.copy(alpha = 0.16f),
                    topLeft = Offset(startB, 0f),
                    size = Size(fade, size.height),
                    cornerRadius = CornerRadius(10.dp.toPx())
                )
            }
            // Song one: solid, then fading out across the overlap.
            drawRoundRect(
                brush = if (fade > 0f) {
                    Brush.horizontalGradient(
                        0f to bar, (startB / endA).coerceIn(0f, 1f) to bar, 1f to bar.copy(alpha = 0.1f),
                        startX = 0f, endX = endA
                    )
                } else {
                    Brush.horizontalGradient(listOf(bar, bar))
                },
                topLeft = Offset(0f, 8.dp.toPx()),
                size = Size(endA, rowH),
                cornerRadius = corner
            )
            // Song two: fading in across the overlap, then solid.
            drawRoundRect(
                brush = if (fade > 0f) {
                    Brush.horizontalGradient(
                        0f to accent.copy(alpha = 0.2f), 0.35f to accent, 1f to accent,
                        startX = startB, endX = size.width
                    )
                } else {
                    Brush.horizontalGradient(listOf(accent, accent))
                },
                topLeft = Offset(startB, 8.dp.toPx() + rowH + gap),
                size = Size(size.width - startB, rowH),
                cornerRadius = corner
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                text = stringResource(mode.labelRes),
                color = MusicPalette.text,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
            Text(text = overlapText, color = MusicPalette.textSecondary, fontSize = 13.sp)
        }
        Spacer(Modifier.height(4.dp))
        Text(text = caption, color = MusicPalette.textSecondary, fontSize = 13.sp, lineHeight = 18.sp)
    }
}

/** The whole Transitions page: the picture, the four modes, the length, the blending switches and the preview. */
@Composable
internal fun TransitionsSettingsPage() {
    val mode by MusicSettings.transitionMode.collectAsState()
    val crossfade by MusicSettings.crossfadeSeconds.collectAsState()
    val crossmixLength by MusicSettings.crossmixLengthSeconds.collectAsState()
    val crossmixStyle by MusicSettings.crossmixStyle.collectAsState()
    val matchBeat by MusicSettings.crossmixMatchBeat.collectAsState()
    val closeOnly by MusicSettings.crossmixCloseOnly.collectAsState()
    val fadeOnTransport by MusicSettings.fadeOnTransport.collectAsState()
    val playback by MusicPlayer.state.collectAsState()
    var preview by remember { mutableStateOf<MusicTransitionPreview?>(null) }
    var previewFrom by remember { mutableStateOf("") }
    var previewInto by remember { mutableStateOf("") }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TransitionDiagram()
        TransitionModeGrid(selected = mode, onSelect = MusicPlayer::setTransitionMode)

        if (mode == MusicTransitionMode.FADE) {
            val seconds = crossfade.coerceIn(1, MusicSettings.CROSSFADE_MAX_SECONDS)
            val valueText = stringResource(Res.string.music_trans_seconds_long, seconds)
            SettingValueCard(
                title = stringResource(Res.string.music_trans_length_title),
                detail = stringResource(Res.string.music_trans_length_detail_fade),
                big = stringResource(Res.string.music_trans_seconds_short, seconds),
            ) {
                SettingSlider(
                    value = seconds.toFloat(),
                    onValueChange = { MusicPlayer.setCrossfadeSeconds(it.roundToInt()) },
                    valueRange = 1f..MusicSettings.CROSSFADE_MAX_SECONDS.toFloat(),
                    steps = MusicSettings.CROSSFADE_MAX_SECONDS - 2,
                    label = stringResource(Res.string.music_trans_length_a11y),
                    valueText = valueText,
                )
            }
        }

        if (mode == MusicTransitionMode.CROSSMIX) {
            val index = CrossmixLengthSteps.indexOf(crossmixLength).coerceAtLeast(0)
            val auto = crossmixLength == 0
            val valueText = if (auto) {
                stringResource(Res.string.music_trans_length_auto_long)
            } else {
                stringResource(Res.string.music_trans_seconds_long, crossmixLength)
            }
            SettingValueCard(
                title = stringResource(Res.string.music_trans_length_title),
                detail = stringResource(Res.string.music_trans_length_detail_crossmix),
                big = if (auto) {
                    stringResource(Res.string.music_trans_length_auto)
                } else {
                    stringResource(Res.string.music_trans_seconds_short, crossmixLength)
                },
            ) {
                SettingSlider(
                    value = index.toFloat(),
                    onValueChange = { MusicPlayer.setCrossmixLengthSeconds(CrossmixLengthSteps[it.roundToInt()]) },
                    valueRange = 0f..CrossmixLengthSteps.lastIndex.toFloat(),
                    steps = CrossmixLengthSteps.size - 2,
                    label = stringResource(Res.string.music_trans_length_a11y),
                    valueText = valueText,
                )
            }
            if (auto) {
                // With the length left to the songs, the old Auto, Short and Long choice still picks how long.
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(musicCorner(28.dp)))
                        .background(MusicPalette.surface)
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column {
                        Text(
                            text = stringResource(Res.string.music_settings_crossmix_style),
                            color = MusicPalette.text,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.3).sp
                        )
                        Text(
                            text = stringResource(Res.string.music_settings_crossmix_style_detail),
                            color = MusicPalette.textSecondary,
                            fontSize = 13.sp
                        )
                    }
                    SegmentedChoice(
                        options = MusicCrossmixStyle.entries.map { stringResource(it.labelRes) },
                        selectedIndex = MusicCrossmixStyle.entries.indexOf(crossmixStyle),
                        onSelect = { MusicPlayer.setCrossmixStyle(MusicCrossmixStyle.entries[it]) },
                        groupLabel = stringResource(Res.string.music_settings_crossmix_style),
                    )
                }
            }

            Head(stringResource(Res.string.music_trans_head_blending))
            SettingsCard {
                ToggleRow(
                    icon = Icons.Default.GraphicEq,
                    title = stringResource(Res.string.music_trans_match_title),
                    detail = stringResource(Res.string.music_trans_match_detail),
                    checked = matchBeat,
                    onChange = MusicPlayer::setCrossmixMatchBeat,
                    flat = true
                )
                ToggleRow(
                    icon = Icons.Default.Tune,
                    title = stringResource(Res.string.music_trans_close_title),
                    detail = stringResource(Res.string.music_trans_close_detail),
                    checked = closeOnly,
                    onChange = MusicPlayer::setCrossmixCloseOnly,
                    flat = true
                )
            }
        }

        Head(stringResource(Res.string.music_trans_head_pause))
        SettingsCard {
            ToggleRow(
                icon = Icons.Default.Pause,
                title = stringResource(Res.string.music_trans_fade_pause_title),
                detail = stringResource(Res.string.music_trans_fade_pause_detail),
                checked = fadeOnTransport,
                onChange = MusicPlayer::setFadeOnTransport,
                flat = true
            )
        }

        Head(stringResource(Res.string.music_trans_head_try))
        SettingsCard {
            LinkRow(
                icon = Icons.Default.PlayArrow,
                title = stringResource(Res.string.music_trans_hear_title),
                summary = stringResource(Res.string.music_trans_hear_detail),
                onClick = {
                    previewFrom = playback.song?.title.orEmpty()
                    previewInto = playback.upNext.firstOrNull()?.title.orEmpty()
                    preview = MusicPlayer.previewTransition()
                },
                flat = true
            )
        }
        val status = when (preview) {
            null -> null
            MusicTransitionPreview.STARTED ->
                stringResource(Res.string.music_trans_hear_started, previewFrom, previewInto)
            MusicTransitionPreview.NOTHING_PLAYING -> stringResource(Res.string.music_trans_hear_nothing)
            MusicTransitionPreview.NO_NEXT -> stringResource(Res.string.music_trans_hear_no_next)
            MusicTransitionPreview.NOT_READY -> stringResource(Res.string.music_trans_hear_not_ready)
            MusicTransitionPreview.NEEDS_PRELOAD -> stringResource(Res.string.music_trans_hear_needs_preload)
            MusicTransitionPreview.UNAVAILABLE -> stringResource(Res.string.music_trans_hear_unavailable)
            MusicTransitionPreview.TOO_SHORT -> stringResource(Res.string.music_trans_hear_too_short)
        }
        // A status line that is read out when it changes, so the result of the press is heard as well as seen.
        Text(
            text = status.orEmpty(),
            color = MusicPalette.textSecondary,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            modifier = Modifier
                .padding(horizontal = 4.dp)
                .semantics { liveRegion = LiveRegionMode.Polite }
        )
    }
}

@Composable
private fun TransitionModeGrid(selected: MusicTransitionMode, onSelect: (MusicTransitionMode) -> Unit) {
    val groupLabel = stringResource(Res.string.music_trans_modes_label)
    Column(
        Modifier
            .fillMaxWidth()
            .selectableGroup()
            .semantics { contentDescription = groupLabel },
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        MusicTransitionMode.entries.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEach { option ->
                    TransitionModeCard(
                        mode = option,
                        selected = option == selected,
                        onClick = { onSelect(option) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun TransitionModeCard(
    mode: MusicTransitionMode,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(musicCorner(24.dp))
    val icon: ImageVector = when (mode) {
        MusicTransitionMode.FADE -> Icons.Default.VolumeUp
        MusicTransitionMode.CROSSMIX -> Icons.Default.SwapHoriz
        MusicTransitionMode.GAPLESS -> Icons.Default.Link
        MusicTransitionMode.OFF -> Icons.Default.Block
    }
    Column(
        modifier
            .heightIn(min = 104.dp)
            .clip(shape)
            .background(if (selected) MusicPalette.surfaceRaised else MusicPalette.surface)
            .border(
                2.dp,
                when {
                    selected -> MusicPalette.accent
                    focused -> MusicPalette.text
                    else -> Color.Transparent
                },
                shape
            )
            .onFocusChanged { focused = it.isFocused }
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(14.dp)
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (selected) MusicPalette.accent else MusicPalette.text,
            modifier = Modifier.size(24.dp)
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(mode.labelRes),
            color = MusicPalette.text,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.3).sp
        )
        Text(
            text = stringResource(mode.detailRes),
            color = MusicPalette.textSecondary,
            fontSize = 13.sp,
            lineHeight = 17.sp
        )
    }
}

// ---- shared controls ----

/** A card with a title, a line of detail and a control under them, and a large value on the right. */
@Composable
internal fun SettingValueCard(
    title: String,
    detail: String,
    big: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(musicCorner(28.dp)))
            .background(MusicPalette.surface)
            .padding(18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = MusicPalette.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.3).sp
            )
            Text(text = detail, color = MusicPalette.textSecondary, fontSize = 13.sp)
            content()
        }
        Text(
            text = big,
            color = MusicPalette.text,
            fontSize = 32.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-1.2).sp,
            // the slider says the same value in words, so the figure is not read a second time
            modifier = Modifier.clearAndSetSemantics { }
        )
    }
}

/**
 * A slider with a name and a spoken value. Steps are whole values, so every change is one the settings
 * can store. Material's slider is at least 48dp tall, and arrow keys move it on a remote or keyboard.
 */
@Composable
internal fun SettingSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    label: String,
    valueText: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Slider(
        value = value.coerceIn(valueRange),
        onValueChange = onValueChange,
        valueRange = valueRange,
        steps = steps,
        enabled = enabled,
        colors = SliderDefaults.colors(
            thumbColor = Color.White,
            activeTrackColor = Color.White,
            inactiveTrackColor = Color.White.copy(alpha = 0.18f),
            activeTickColor = Color.Transparent,
            inactiveTickColor = Color.White.copy(alpha = 0.22f),
            disabledThumbColor = MusicPalette.textMuted,
            disabledActiveTrackColor = MusicPalette.textMuted,
            disabledInactiveTrackColor = MusicPalette.surfaceFocused,
            disabledActiveTickColor = Color.Transparent,
            disabledInactiveTickColor = Color.Transparent,
        ),
        modifier = modifier
            .fillMaxWidth()
            .semantics {
                contentDescription = label
                stateDescription = valueText
            }
    )
}

/**
 * A row of choices where exactly one is on, in the animation-speed style. Each is 44dp or taller. With more
 * options than [columns] the choices wrap onto further rows of the same width.
 */
@Composable
internal fun SegmentedChoice(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    groupLabel: String,
    modifier: Modifier = Modifier,
    columns: Int = options.size,
) {
    val perRow = columns.coerceAtLeast(1)
    Column(
        modifier
            .fillMaxWidth()
            .selectableGroup()
            .semantics { contentDescription = groupLabel },
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.indices.chunked(perRow).forEach { rowIndexes ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                rowIndexes.forEach { index ->
                    val on = index == selectedIndex
                    var focused by remember { mutableStateOf(false) }
                    Box(
                        Modifier
                            .weight(1f)
                            .heightIn(min = 44.dp)
                            .clip(RoundedCornerShape(musicCorner(22.dp)))
                            .background(if (on) Color.White else MusicPalette.surfaceRaised)
                            .border(
                                2.dp,
                                if (focused) MusicPalette.accent else Color.Transparent,
                                RoundedCornerShape(musicCorner(22.dp))
                            )
                            .onFocusChanged { focused = it.isFocused }
                            .selectable(selected = on, role = Role.RadioButton, onClick = { onSelect(index) })
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = options[index],
                            color = if (on) Color.Black else MusicPalette.text,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            maxLines = 2
                        )
                    }
                }
                repeat(perRow - rowIndexes.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** One choice in [ChoiceCards]: a name, a large figure and a line of detail. */
internal class ChoiceCard(val title: String, val figure: String, val detail: String)

/**
 * Choices as cards side by side, the way the Transitions modes are: the picked card is raised and ringed in
 * the song colour. Each one shows what the choice means (a bitrate, for quality), so the effect is seen before
 * it is picked.
 */
@Composable
internal fun ChoiceCards(
    options: List<ChoiceCard>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    groupLabel: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .selectableGroup()
            .semantics { contentDescription = groupLabel },
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        options.forEachIndexed { index, option ->
            val selected = index == selectedIndex
            var focused by remember { mutableStateOf(false) }
            val shape = RoundedCornerShape(musicCorner(24.dp))
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .heightIn(min = 112.dp)
                    .clip(shape)
                    .background(if (selected) MusicPalette.surfaceRaised else MusicPalette.surface)
                    .border(
                        2.dp,
                        when {
                            selected -> MusicPalette.accent
                            focused -> MusicPalette.text
                            else -> Color.Transparent
                        },
                        shape
                    )
                    .onFocusChanged { focused = it.isFocused }
                    .selectable(selected = selected, role = Role.RadioButton, onClick = { onSelect(index) })
                    .padding(14.dp)
            ) {
                Text(
                    text = option.title,
                    color = MusicPalette.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.3).sp
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = option.figure,
                    color = if (selected) MusicPalette.accent else MusicPalette.text,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.6).sp
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = option.detail,
                    color = MusicPalette.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }
        }
    }
}

/** A long list of choices in one row that scrolls sideways. Each chip is 44dp or taller. */
@Composable
internal fun ScrollChoice(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    groupLabel: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .selectableGroup()
            .semantics { contentDescription = groupLabel },
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEachIndexed { index, label ->
            val on = index == selectedIndex
            var focused by remember { mutableStateOf(false) }
            Box(
                Modifier
                    .heightIn(min = 44.dp)
                    .clip(RoundedCornerShape(musicCorner(22.dp)))
                    .background(if (on) Color.White else MusicPalette.surfaceRaised)
                    .border(
                        2.dp,
                        if (focused) MusicPalette.accent else Color.Transparent,
                        RoundedCornerShape(musicCorner(22.dp))
                    )
                    .onFocusChanged { focused = it.isFocused }
                    .selectable(selected = on, role = Role.RadioButton, onClick = { onSelect(index) })
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    color = if (on) Color.Black else MusicPalette.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }
        }
    }
}

/** A card with a title, a line of detail and whatever controls belong under them. */
@Composable
internal fun SettingsPanel(
    title: String,
    modifier: Modifier = Modifier,
    detail: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(musicCorner(28.dp)))
            .background(MusicPalette.surface)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column {
            Text(
                text = title,
                color = MusicPalette.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.3).sp
            )
            if (detail != null) {
                Text(text = detail, color = MusicPalette.textSecondary, fontSize = 13.sp, lineHeight = 18.sp)
            }
        }
        content()
    }
}

/** A short plain line between cards. */
@Composable
internal fun SettingsNote(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = MusicPalette.textSecondary,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp)
    )
}

/** A row that only tells something: an icon tile, a title and a line of detail, 66dp or taller. */
@Composable
internal fun InfoRow(icon: ImageVector, title: String, detail: String, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 66.dp)
            .background(MusicPalette.surface)
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        IconTile(icon)
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = MusicPalette.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.3).sp
            )
            Text(text = detail, color = MusicPalette.textSecondary, fontSize = 13.sp, lineHeight = 18.sp)
        }
    }
}

/** A row with an icon tile, two lines of text and controls on the right ([trailing]). 66dp or taller. */
@Composable
internal fun ActionRow(
    icon: ImageVector,
    title: String,
    detail: String,
    modifier: Modifier = Modifier,
    trailing: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 66.dp)
            .background(MusicPalette.surface)
            .padding(start = 16.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        IconTile(icon)
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = MusicPalette.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.3).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = detail,
                color = MusicPalette.textSecondary,
                fontSize = 13.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        trailing()
    }
}

/** A round 44dp icon button with a spoken name. */
@Composable
internal fun RoundIconButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(if (focused && enabled) MusicPalette.surfaceFocused else MusicPalette.surfaceRaised)
            .border(2.dp, if (focused && enabled) MusicPalette.accent else Color.Transparent, CircleShape)
            .onFocusChanged { focused = it.isFocused }
            .semantics {
                role = Role.Button
                contentDescription = description
            }
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (enabled) MusicPalette.text else MusicPalette.textMuted.copy(alpha = 0.5f),
            modifier = Modifier.size(20.dp)
        )
    }
}

// ---- blur ----

/**
 * The blur-while-moving control: a small preview of a page arriving at the chosen level (tap to play it
 * again), and Off, Low and Full to pick from. The preview uses the same blur the pages do.
 */
@Composable
internal fun BlurCard(level: MotionBlur, onSelect: (MotionBlur) -> Unit) {
    val labels = listOf(
        stringResource(Res.string.compose_action_off),
        stringResource(Res.string.music_blur_low),
        stringResource(Res.string.music_blur_full),
    )
    val levelLabel = labels[MotionBlur.entries.indexOf(level)]
    val previewLabel = stringResource(Res.string.music_blur_preview_a11y)
    val progress = remember { Animatable(1f) }
    var replay by remember { mutableIntStateOf(0) }
    val spec = motionTween<Float>(900)
    LaunchedEffect(level, replay) {
        progress.snapTo(1f)
        progress.animateTo(0f, spec)
    }
    val accent = MusicPalette.accent
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(musicCorner(28.dp)))
            .background(MusicPalette.surface)
            .padding(18.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(Res.string.music_set_blur_title),
                    color = MusicPalette.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.3).sp
                )
                Text(
                    text = stringResource(Res.string.music_set_blur_detail),
                    color = MusicPalette.textSecondary,
                    fontSize = 13.sp
                )
            }
            Text(
                text = levelLabel,
                color = MusicPalette.text,
                fontSize = 32.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-1.2).sp,
                modifier = Modifier.clearAndSetSemantics { }
            )
        }
        Spacer(Modifier.height(14.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(96.dp)
                .clip(RoundedCornerShape(musicCorner(20.dp)))
                .background(MusicPalette.surfaceRaised)
                .semantics {
                    role = Role.Button
                    contentDescription = previewLabel
                    stateDescription = levelLabel
                }
                .clickable { replay++ }
        ) {
            Row(
                Modifier
                    .align(Alignment.CenterStart)
                    .padding(horizontal = 16.dp)
                    .graphicsLayer {
                        val radius = level.pageRadius * progress.value
                        renderEffect = if (Build.VERSION.SDK_INT >= 31 && radius > 0.5f) {
                            BlurEffect(radius, radius, TileMode.Decal)
                        } else {
                            null
                        }
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(musicCorner(16.dp)))
                        .background(Brush.linearGradient(listOf(accent, MusicPalette.accentTeal)))
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(Res.string.music_blur_preview_page),
                        color = MusicPalette.text,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Box(
                        Modifier
                            .width(150.dp)
                            .height(8.dp)
                            .clip(CircleShape)
                            .background(MusicPalette.textMuted.copy(alpha = 0.5f))
                    )
                    Box(
                        Modifier
                            .width(96.dp)
                            .height(8.dp)
                            .clip(CircleShape)
                            .background(MusicPalette.textMuted.copy(alpha = 0.35f))
                    )
                }
            }
            Text(
                text = stringResource(Res.string.music_blur_preview_hint),
                color = MusicPalette.textMuted,
                fontSize = 11.sp,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(10.dp)
                    .clearAndSetSemantics { }
            )
        }
        Spacer(Modifier.height(12.dp))
        SegmentedChoice(
            options = labels,
            selectedIndex = MotionBlur.entries.indexOf(level),
            onSelect = { onSelect(MotionBlur.entries[it]) },
            groupLabel = stringResource(Res.string.music_blur_group_label),
        )
    }
}

// ---- equalizer ----

private val CurveFrequencies = List(48) { i -> 40.0 * (16_000.0 / 40.0).pow(i / 47.0) }

/** The preset's gain at a frequency, as a share of the band range (-1 to 1). Mirrors [MusicEqualizer]. */
private fun presetShare(preset: MusicEqualizerPreset, hz: Double): Float = when (preset) {
    MusicEqualizerPreset.OFF, MusicEqualizerPreset.FLAT -> 0f
    MusicEqualizerPreset.BASS -> when {
        hz < 250 -> 0.6f
        hz < 500 -> 0.25f
        else -> 0f
    }
    MusicEqualizerPreset.VOCAL -> if (hz in 250.0..4_000.0) 0.4f else 0f
    MusicEqualizerPreset.ROCK -> when {
        hz < 250 -> 0.45f
        hz <= 2_000 -> -0.15f
        else -> 0.45f
    }
}

/** The curve's height in dp, and how far from the middle a band's full range reaches (as a share of it). */
private const val CurveHeightDp = 110f
private const val CurveReach = 0.42f

/** The shape of the selected equalizer preset from low to high frequencies, with its dB scale. */
@Composable
internal fun EqualizerCurve() {
    val preset by MusicSettings.equalizerPreset.collectAsState()
    val enabled by MusicSettings.equalizerEnabled.collectAsState()
    val rangeDb by MusicEqualizer.bandRangeDb.collectAsState()
    val accent = MusicPalette.accent
    val line = MusicPalette.border
    val shares = remember(preset) {
        val raw = CurveFrequencies.map { presetShare(preset, it) }
        // Smooth the steps so the curve reads as a curve.
        raw.indices.map { i ->
            val from = (i - 3).coerceAtLeast(0)
            val to = (i + 3).coerceAtMost(raw.lastIndex)
            raw.subList(from, to + 1).average().toFloat()
        }
    }
    val label = stringResource(preset.labelRes)
    val caption = stringResource(
        if (enabled) Res.string.music_visual_eq_caption else Res.string.music_eq_bypassed_caption
    )
    val scale = stringResource(Res.string.music_eq_scale_a11y, rangeDb)
    val top = stringResource(Res.string.music_eq_db_value, signedDb(rangeDb))
    val middle = stringResource(Res.string.music_eq_db_value, "0")
    val bottom = stringResource(Res.string.music_eq_db_value, signedDb(-rangeDb))
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(musicCorner(28.dp)))
            .background(MusicPalette.surface)
            .padding(18.dp)
            .semantics { contentDescription = "$label. $scale. $caption" }
    ) {
        Text(
            text = label,
            color = MusicPalette.text,
            fontSize = 22.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-0.6).sp
        )
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.4f)) {
            // The dB scale: each label sits on its grid line (the top and bottom lines are the band range).
            Box(Modifier.width(52.dp).height(CurveHeightDp.dp)) {
                listOf(
                    top to 0.5f - CurveReach,
                    middle to 0.5f,
                    bottom to 0.5f + CurveReach,
                ).forEach { (text, at) ->
                    Text(
                        text = text,
                        color = MusicPalette.textSecondary,
                        fontSize = 11.sp,
                        maxLines = 1,
                        modifier = Modifier.offset(y = (CurveHeightDp * at - 7f).dp)
                    )
                }
            }
            Canvas(Modifier.weight(1f).height(CurveHeightDp.dp)) {
                val mid = size.height / 2f
                val reach = size.height * CurveReach
                val hairline = 1.dp.toPx()
                drawLine(line, Offset(0f, mid - reach), Offset(size.width, mid - reach), strokeWidth = hairline)
                drawLine(line, Offset(0f, mid + reach), Offset(size.width, mid + reach), strokeWidth = hairline)
                drawLine(line, Offset(0f, mid), Offset(size.width, mid), strokeWidth = hairline)
                val path = Path()
                val fill = Path()
                shares.forEachIndexed { i, share ->
                    val x = size.width * i / shares.lastIndex
                    val y = mid - share * reach
                    if (i == 0) {
                        path.moveTo(x, y)
                        fill.moveTo(x, mid)
                        fill.lineTo(x, y)
                    } else {
                        path.lineTo(x, y)
                        fill.lineTo(x, y)
                    }
                }
                fill.lineTo(size.width, mid)
                fill.close()
                drawPath(fill, accent.copy(alpha = 0.18f))
                drawPath(path, accent, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round))
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 52.dp, top = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            listOf("40 Hz", "1 kHz", "16 kHz").forEach {
                Text(text = it, color = MusicPalette.textSecondary, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(text = caption, color = MusicPalette.textSecondary, fontSize = 13.sp, lineHeight = 18.sp)
    }
}

/** The whole Equalizer page: on and off, the curve, the presets, the preamp and the headphone correction. */
@Composable
internal fun EqualizerSettingsPage() {
    val enabled by MusicSettings.equalizerEnabled.collectAsState()
    val preset by MusicSettings.equalizerPreset.collectAsState()
    val preamp by MusicSettings.equalizerPreampDb.collectAsState()
    val available by MusicEqualizer.available.collectAsState()
    val boostAvailable by MusicEqualizer.boostAvailable.collectAsState()

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsCard {
            ToggleRow(
                icon = Icons.Default.Equalizer,
                title = stringResource(Res.string.music_settings_equalizer),
                detail = stringResource(
                    when {
                        !enabled -> Res.string.music_eq_switch_off_detail
                        available -> Res.string.music_settings_equalizer_detail
                        else -> Res.string.music_settings_equalizer_unavailable
                    }
                ),
                checked = enabled,
                onChange = MusicPlayer::setEqualizerEnabled,
                flat = true
            )
        }

        EqualizerCurve()

        // Presets as tappable pills, the same choice the old left/right selector made.
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MusicEqualizerPreset.entries.forEach { option ->
                MusicPill(
                    label = stringResource(option.labelRes),
                    selected = option == preset,
                    onClick = { MusicPlayer.setEqualizerPreset(option) },
                    compact = true
                )
            }
        }

        val valueText = stringResource(Res.string.music_eq_db_value, signedDb(preamp))
        SettingValueCard(
            title = stringResource(Res.string.music_eq_preamp_title),
            detail = stringResource(Res.string.music_eq_preamp_detail),
            big = valueText,
            modifier = Modifier.alpha(if (enabled) 1f else 0.5f),
        ) {
            SettingSlider(
                value = preamp.toFloat(),
                onValueChange = { MusicPlayer.setEqualizerPreampDb(it.roundToInt()) },
                valueRange = MusicSettings.PREAMP_MIN_DB.toFloat()..MusicSettings.PREAMP_MAX_DB.toFloat(),
                steps = MusicSettings.PREAMP_MAX_DB - MusicSettings.PREAMP_MIN_DB - 1,
                label = stringResource(Res.string.music_eq_preamp_a11y),
                valueText = valueText,
                enabled = enabled,
            )
            if (preamp > 0 && !boostAvailable) {
                Text(
                    text = stringResource(Res.string.music_eq_preamp_no_boost),
                    color = MusicPalette.textMuted,
                    fontSize = 12.sp
                )
            }
            if (preamp != 0 && enabled) {
                Box(
                    Modifier
                        .heightIn(min = 44.dp)
                        .clip(RoundedCornerShape(musicCorner(22.dp)))
                        .semantics { role = Role.Button }
                        .clickable { MusicPlayer.setEqualizerPreampDb(0) }
                        .padding(horizontal = 4.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Text(
                        text = stringResource(Res.string.music_eq_preamp_reset),
                        color = MusicPalette.accent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        AutoEqSection()
    }
}
