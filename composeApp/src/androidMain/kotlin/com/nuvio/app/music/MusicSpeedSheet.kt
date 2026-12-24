package com.nuvio.app.music

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.features.player.PlaybackSpeedRange
import kotlin.math.abs
import kotlin.math.roundToInt
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.music_settings_playback_speed
import nuvio.composeapp.generated.resources.music_speed_faster
import nuvio.composeapp.generated.resources.music_speed_nightcore
import nuvio.composeapp.generated.resources.music_speed_normal
import nuvio.composeapp.generated.resources.music_speed_pitch
import nuvio.composeapp.generated.resources.music_speed_pitch_follows
import nuvio.composeapp.generated.resources.music_speed_pitch_stays
import nuvio.composeapp.generated.resources.music_speed_preserve_pitch
import nuvio.composeapp.generated.resources.music_speed_reset
import nuvio.composeapp.generated.resources.music_speed_reverb
import nuvio.composeapp.generated.resources.music_speed_semitones
import nuvio.composeapp.generated.resources.music_speed_slowed
import nuvio.composeapp.generated.resources.music_speed_slowed_reverb
import nuvio.composeapp.generated.resources.music_speed_slower
import nuvio.composeapp.generated.resources.music_speed_speed
import nuvio.composeapp.generated.resources.player_speed_apply
import nuvio.composeapp.generated.resources.player_speed_edit
import nuvio.composeapp.generated.resources.player_speed_input_range
import org.jetbrains.compose.resources.stringResource

/** The sheet for how fast the music plays. */
@Composable
internal fun MusicSpeedSheet(onDismiss: () -> Unit) {
    SrcSheet(
        title = stringResource(Res.string.music_settings_playback_speed),
        onDismiss = onDismiss,
        // typing a speed must not happen behind the keyboard
        modifier = Modifier.imePadding()
    ) {
        MusicSpeedControls()
    }
}

/** What a menu row says is playing now: the preset by name, or the speed. */
@Composable
internal fun musicSpeedLabel(sound: MusicSpeedSound): String =
    sound.preset?.let { presetLabel(it) } ?: speedFigure(sound.speed)

@Composable
private fun presetLabel(preset: MusicSpeedPreset): String = when (preset) {
    MusicSpeedPreset.NORMAL -> stringResource(Res.string.music_speed_normal)
    MusicSpeedPreset.SLOWED -> stringResource(Res.string.music_speed_slowed)
    MusicSpeedPreset.SLOWED_REVERB -> stringResource(Res.string.music_speed_slowed_reverb)
    MusicSpeedPreset.NIGHTCORE -> stringResource(Res.string.music_speed_nightcore)
    else -> speedFigure(preset.sound.speed).replace(Regex("0?×"), "×").replace(".0×", "×")
}

/** The controls of [MusicSpeedSheet], also shown inside a settings panel. Every change is heard at once. */
@Composable
internal fun MusicSpeedControls() {
    val sound by MusicSettings.speedSound.collectAsState()
    val range = PlaybackSpeedRange.Music
    val tick = range.tickFor(sound.speed)
    val set = MusicPlayer::setSpeedSound

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            StepButton(Icons.Default.Remove, stringResource(Res.string.music_speed_slower), tick > range.minTick) {
                set(sound.copy(speed = range.speedAt(tick - 1)))
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                SpeedFigureField(sound) { set(sound.copy(speed = it)) }
                Text(
                    text = stringResource(
                        if (sound.preservePitch) Res.string.music_speed_pitch_stays else Res.string.music_speed_pitch_follows
                    ),
                    color = MusicPalette.textSecondary,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center
                )
            }
            StepButton(Icons.Default.Add, stringResource(Res.string.music_speed_faster), tick < range.maxTick) {
                set(sound.copy(speed = range.speedAt(tick + 1)))
            }
        }

        val current = sound.preset
        Row(
            Modifier.fillMaxWidth().clip(CircleShape).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MusicSpeedPreset.entries.forEach { preset ->
                val on = preset == current
                SrcPill(
                    label = presetLabel(preset),
                    onClick = { set(preset.sound) },
                    style = if (on) SrcPillStyle.Main else SrcPillStyle.Quiet,
                    modifier = Modifier.semantics { selected = on }
                )
            }
        }

        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(musicCorner(24.dp)))
                .background(Color.White.copy(alpha = 0.06f))
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            BarSlider(
                label = stringResource(Res.string.music_speed_speed),
                valueText = speedFigure(sound.speed),
                value = tick.toFloat(),
                valueRange = range.minTick.toFloat()..range.maxTick.toFloat(),
                // normal speed is easy to land on; the buttons above reach the hundredths beside it
                onChange = {
                    val at = it.roundToInt()
                    set(sound.copy(speed = range.speedAt(if (abs(at - 100) <= 2) 100 else at)))
                }
            )
            SwitchLine(stringResource(Res.string.music_speed_preserve_pitch), sound.preservePitch) {
                set(sound.copy(preservePitch = it, semitones = 0))
            }
            AnimatedVisibility(sound.preservePitch) {
                BarSlider(
                    label = stringResource(Res.string.music_speed_pitch),
                    valueText = stringResource(Res.string.music_speed_semitones, signedSemitones(sound.semitones)),
                    value = sound.semitones.toFloat(),
                    valueRange = -MusicSpeedSound.MaxSemitones.toFloat()..MusicSpeedSound.MaxSemitones.toFloat(),
                    onChange = { set(sound.copy(semitones = it.roundToInt())) }
                )
            }
            SwitchLine(stringResource(Res.string.music_speed_reverb), sound.reverb) { set(sound.copy(reverb = it)) }
        }

        SrcPill(
            label = stringResource(Res.string.music_speed_reset),
            icon = Icons.Default.Refresh,
            enabled = !sound.isNormal,
            onClick = { set(MusicSpeedSound()) },
            modifier = Modifier.align(Alignment.End)
        )
    }
}

/** The large speed figure. A tap turns it into a box to type an exact speed in. */
@Composable
private fun SpeedFigureField(sound: MusicSpeedSound, onSpeed: (Float) -> Unit) {
    val range = PlaybackSpeedRange.Music
    // any other control that changes the sound ends the typing
    var draft by remember(sound) { mutableStateOf<TextFieldState?>(null) }
    val figure = speedFigure(sound.speed)
    val style = TextStyle(
        color = MusicPalette.text,
        fontFamily = MusicDisplay,
        fontSize = 34.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = (-1.2).sp,
        textAlign = TextAlign.Center
    )
    val input = draft
    if (input == null) {
        val editLabel = stringResource(Res.string.player_speed_edit)
        Row(
            Modifier
                .heightIn(min = 52.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button) {
                    val number = figure.removeSuffix("×")
                    draft = TextFieldState(number, initialSelection = TextRange(0, number.length))
                }
                .semantics {
                    contentDescription = editLabel
                    stateDescription = figure
                }
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(text = figure, style = style, modifier = Modifier.clearAndSetSemantics { })
            Icon(Icons.Default.Edit, contentDescription = null, tint = MusicPalette.textSecondary, modifier = Modifier.size(18.dp))
        }
        return
    }

    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val typed = range.parseInput(input.text.toString())
    val apply = {
        if (typed != null) {
            draft = null
            onSpeed(typed)
        }
    }
    BackHandler { draft = null }
    LaunchedEffect(input) {
        focus.requestFocus()
        keyboard?.show()
    }
    val fieldLabel = stringResource(Res.string.music_settings_playback_speed)
    val applyLabel = stringResource(Res.string.player_speed_apply)
    Row(
        Modifier.heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        BasicTextField(
            state = input,
            modifier = Modifier
                .width(112.dp)
                .clip(RoundedCornerShape(musicCorner(16.dp)))
                .background(Color.White.copy(alpha = 0.1f))
                .padding(horizontal = 8.dp, vertical = 4.dp)
                .focusRequester(focus)
                .semantics { contentDescription = fieldLabel },
            lineLimits = TextFieldLineLimits.SingleLine,
            textStyle = style,
            cursorBrush = SolidColor(Color.White),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
            onKeyboardAction = { apply() }
        )
        Box(
            Modifier
                .size(44.dp)
                .alpha(if (typed != null) 1f else 0.4f)
                .clip(CircleShape)
                .background(Color.White)
                .clickable(enabled = typed != null, role = Role.Button, onClick = apply)
                .semantics { contentDescription = applyLabel },
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Default.Check, contentDescription = null, tint = Color.Black, modifier = Modifier.size(22.dp))
        }
    }
    if (typed == null) {
        Text(
            text = stringResource(Res.string.player_speed_input_range, speedFigure(range.minSpeed), speedFigure(range.maxSpeed)),
            color = MusicPalette.error,
            fontSize = 13.sp,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun StepButton(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(52.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.12f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
    }
}

@Composable
private fun SwitchLine(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = title,
            color = MusicPalette.text,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            // the switch says the same name
            modifier = Modifier.weight(1f).clearAndSetSemantics { }
        )
        SrcSwitch(checked = checked, onChange = onChange, label = title)
    }
}

/** A slider drawn like the player's own progress line: a white bar that fills, with no knob. */
@Composable
private fun BarSlider(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    val fraction = ((value - valueRange.start) / (valueRange.endInclusive - valueRange.start)).coerceIn(0f, 1f)
    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Row(Modifier.fillMaxWidth().clearAndSetSemantics { }) {
            Text(label, color = MusicPalette.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text(valueText, color = MusicPalette.textSecondary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
        Box(Modifier.fillMaxWidth().height(48.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.2f))
            ) {
                Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().clip(CircleShape).background(Color.White))
            }
            // the slider itself is unseen: it brings the dragging, the keys and the screen reader
            Slider(
                value = value,
                onValueChange = onChange,
                valueRange = valueRange,
                colors = SliderDefaults.colors(
                    thumbColor = Color.Transparent,
                    activeTrackColor = Color.Transparent,
                    inactiveTrackColor = Color.Transparent,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics {
                        contentDescription = label
                        stateDescription = valueText
                    }
            )
        }
    }
}
