package com.nuvio.app.music

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Timelapse
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

/**
 * The Customisation page of the Music settings. A live preview of the look, then the presets, accent, shape,
 * type, motion and player choices. Each control writes through the same stores the rest of Music reads
 * ([MusicCustomLook], [MusicMotion], [MusicSettings]). Placed by the caller inside a scrolling column.
 */
@Composable
internal fun MusicCustomizeSettingsPage() {
    val accent by MusicCustomLook.accent.collectAsState()
    val corner by MusicCustomLook.cornerScale.collectAsState()
    val cover by MusicCustomLook.coverRounding.collectAsState()
    val font by MusicCustomLook.font.collectAsState()
    val saved by MusicCustomLook.savedPresets.collectAsState()
    val speed by MusicMotion.speed.collectAsState()
    val blur by MusicMotion.blurLevel.collectAsState()
    val follow by MusicMotion.followSystem.collectAsState()
    // matching() reads the values collected above, so the selected preset follows every change
    val matching = MusicCustomLook.matching()

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // draws nothing unless a look module is changing a value
        MusicLookSummaryCard()

        Head(stringResource(Res.string.music_custom_head_preview))
        LookPreviewCard()

        Head(stringResource(Res.string.music_custom_head_presets))
        PresetsCard(matchingId = matching?.id, saved = saved)

        Head(stringResource(Res.string.music_custom_head_accent))
        AccentPanel(accent = accent)

        Head(stringResource(Res.string.music_custom_head_shape))
        CoverRoundingCard(cover = cover)
        CornerScaleCard(corner = corner)

        Head(stringResource(Res.string.music_custom_head_type))
        FontPanel(font = font)

        Head(stringResource(Res.string.music_custom_head_motion))
        SpeedPanel(speed = speed)
        // soft focus needs Android 12's blur effect, as on the Look and motion page
        if (Build.VERSION.SDK_INT >= 31) BlurCard(level = blur, onSelect = MusicMotion::setBlurLevel)
        SettingsCard {
            ToggleRow(
                icon = Icons.Filled.Timelapse,
                title = stringResource(Res.string.music_set_follow_title),
                detail = stringResource(Res.string.music_set_follow_detail),
                checked = follow,
                onChange = MusicMotion::setFollowSystem,
                flat = true
            )
        }

        Head(stringResource(Res.string.music_custom_head_player))
        PlayerStyleCard()
        PlayerSpacingCard()

        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 12.dp),
            horizontalArrangement = Arrangement.Center
        ) {
            PillButton(
                text = stringResource(Res.string.music_custom_reset),
                primary = false,
                onClick = { MusicCustomLook.reset() }
            )
        }
    }
}

/** A flat card: the surface colour, a 20 dp radius and no border. */
@Composable
private fun FlatCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(musicCorner(20.dp)))
            .background(MusicPalette.surface)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content
    )
}

/** A pill: charcoal, or white with black text when [primary]. Round, at least 44 dp tall. */
@Composable
private fun PillButton(
    text: String,
    primary: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier
            .heightIn(min = 44.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(CircleShape)
            .background(if (primary) Color.White else MusicPalette.surfaceRaised)
            .border(2.dp, if (focused && enabled) MusicPalette.accent else Color.Transparent, CircleShape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = if (primary) Color.Black else MusicPalette.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}

/** The preview of the look: a cover, title and artist, a mini player, a primary button and a switch. */
@Composable
private fun LookPreviewCard() {
    val title = stringResource(Res.string.music_custom_preview_title)
    val artist = stringResource(Res.string.music_custom_preview_artist)
    val play = stringResource(Res.string.music_custom_preview_play)
    val previewLabel = stringResource(Res.string.music_custom_preview_a11y)
    FlatCard(Modifier.semantics { contentDescription = previewLabel }) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(
                Modifier
                    .size(96.dp)
                    .clip(RoundedCornerShape(musicCoverCorner(24.dp)))
                    .background(MusicPalette.accent)
            ) {}
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = MusicPalette.text,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.6).sp,
                    fontFamily = MusicSans,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = artist,
                    color = MusicPalette.textSecondary,
                    fontSize = 14.sp,
                    fontFamily = MusicSans,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(musicCorner(22.dp)))
                .background(MusicPalette.surfaceRaised)
                .padding(start = 8.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(musicCoverCorner(10.dp)))
                    .background(MusicPalette.accent)
            ) {}
            Text(
                text = title,
                modifier = Modifier.weight(1f),
                color = MusicPalette.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = MusicSans,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Icon(
                Icons.Filled.PlayArrow,
                contentDescription = null,
                tint = MusicPalette.text,
                modifier = Modifier.size(28.dp)
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                Modifier
                    .heightIn(min = 44.dp)
                    .clip(RoundedCornerShape(musicCorner(22.dp)))
                    .background(MusicPalette.accent)
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = play,
                    color = Color.Black,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = MusicSans
                )
            }
            Spacer(Modifier.weight(1f))
            NpSwitch(on = true, onColor = MusicPalette.accent)
        }
    }
}

/** Presets as a row of chips that scrolls sideways, then the inline save field. */
@Composable
private fun PresetsCard(matchingId: String?, saved: List<MusicLookPreset>) {
    var naming by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()
    FlatCard {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(scroll),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MusicCustomLook.builtInPresets.forEach { preset ->
                PresetChip(
                    label = stringResource(presetNameRes(preset.id)),
                    on = preset.id == matchingId,
                    onClick = { MusicCustomLook.apply(preset) }
                )
            }
            saved.forEach { preset ->
                SavedPresetChip(preset = preset, on = preset.id == matchingId)
            }
            PresetChip(
                label = stringResource(Res.string.music_custom_preset_save),
                on = false,
                onClick = { naming = !naming }
            )
        }
        if (naming) SavePresetField(onDone = { naming = false })
    }
}

private fun presetNameRes(id: String): StringResource = when (id) {
    "neon" -> Res.string.music_custom_preset_neon
    "paper" -> Res.string.music_custom_preset_paper
    else -> Res.string.music_custom_preset_classic
}

@Composable
private fun PresetChip(label: String, on: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .heightIn(min = 44.dp)
            .clip(CircleShape)
            .background(if (on) Color.White else MusicPalette.surfaceRaised)
            .border(2.dp, if (focused && !on) MusicPalette.accent else Color.Transparent, CircleShape)
            .onFocusChanged { focused = it.isFocused }
            .semantics {
                role = Role.Button
                this.selected = on
            }
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 10.dp),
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

/** A saved preset: its name applies it, and a button beside the name deletes it. */
@Composable
private fun SavedPresetChip(preset: MusicLookPreset, on: Boolean) {
    val deleteLabel = stringResource(Res.string.music_custom_preset_delete, preset.name)
    val textColor = if (on) Color.Black else MusicPalette.text
    Row(
        Modifier
            .heightIn(min = 44.dp)
            .clip(CircleShape)
            .background(if (on) Color.White else MusicPalette.surfaceRaised)
            .padding(start = 18.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = preset.name,
            modifier = Modifier
                .semantics {
                    role = Role.Button
                    this.selected = on
                }
                .clickable(onClick = { MusicCustomLook.apply(preset) })
                .padding(vertical = 10.dp),
            color = textColor,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        RoundIconButton(
            icon = Icons.Filled.Close,
            description = deleteLabel,
            onClick = { MusicCustomLook.deleteSaved(preset.id) }
        )
    }
}

/** The inline field for naming the current look. Up to 24 characters; Save stays off until there is a name. */
@Composable
private fun SavePresetField(onDone: () -> Unit) {
    var name by remember { mutableStateOf("") }
    val hint = stringResource(Res.string.music_custom_save_hint)
    val canSave = name.isNotBlank()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .clip(RoundedCornerShape(musicCorner(26.dp)))
                .background(MusicPalette.surfaceRaised)
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            if (name.isEmpty()) {
                Text(text = hint, color = MusicPalette.textSecondary, fontSize = 16.sp)
            }
            BasicTextField(
                value = name,
                onValueChange = { text -> if (text.length <= 24) name = text },
                singleLine = true,
                textStyle = TextStyle(color = MusicPalette.text, fontSize = 16.sp),
                cursorBrush = SolidColor(MusicPalette.accent),
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = hint }
            )
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End
        ) {
            PillButton(
                text = stringResource(Res.string.music_custom_save_cancel),
                primary = false,
                onClick = onDone
            )
            Spacer(Modifier.size(8.dp))
            PillButton(
                text = stringResource(Res.string.music_custom_save_action),
                primary = true,
                enabled = canSave,
                onClick = { if (MusicCustomLook.saveCurrent(name)) onDone() }
            )
        }
    }
}

/** The accent: the song's own colour first, then the eight swatches, in two rows. */
@Composable
private fun AccentPanel(accent: Int?) {
    val songLabel = stringResource(Res.string.music_custom_accent_song)
    val swatches = MusicCustomLook.swatches
    val rows = (listOf<Int?>(null) + swatches).chunked(5)
    SettingsPanel(
        title = stringResource(Res.string.music_custom_accent_title),
        detail = stringResource(Res.string.music_custom_accent_detail),
    ) {
        rows.forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                row.forEach { argb ->
                    val description = if (argb == null) {
                        songLabel
                    } else {
                        stringResource(Res.string.music_custom_accent_swatch, swatches.indexOf(argb) + 1)
                    }
                    AccentSwatch(
                        argb = argb,
                        on = argb == accent,
                        description = description,
                        onClick = { MusicCustomLook.setAccent(argb) }
                    )
                }
            }
        }
    }
}

@Composable
private fun AccentSwatch(argb: Int?, on: Boolean, description: String, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val fill = if (argb == null) MusicPalette.surfaceFocused else Color(argb)
    Box(
        Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(fill)
            .border(
                2.dp,
                when {
                    on -> Color.White
                    focused -> MusicPalette.accent
                    else -> Color.Transparent
                },
                CircleShape
            )
            .onFocusChanged { focused = it.isFocused }
            .semantics {
                role = Role.RadioButton
                this.selected = on
                contentDescription = description
            }
            .clickable(role = Role.RadioButton, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (on) {
            Icon(
                Icons.Filled.Check,
                contentDescription = null,
                tint = if (argb == null) Color.White else Color.Black,
                modifier = Modifier.size(22.dp)
            )
        } else if (argb == null) {
            Icon(
                Icons.Filled.MusicNote,
                contentDescription = null,
                tint = MusicPalette.textMuted,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/** The end labels under a slider, such as Square and Round. */
@Composable
private fun SliderEnds(start: String, end: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(text = start, color = MusicPalette.textSecondary, fontSize = 12.sp)
        Text(text = end, color = MusicPalette.textSecondary, fontSize = 12.sp)
    }
}

@Composable
private fun CoverRoundingCard(cover: Int) {
    val label = stringResource(Res.string.music_custom_cover_title)
    SettingValueCard(
        title = label,
        detail = stringResource(Res.string.music_custom_cover_detail),
        big = "$cover%",
    ) {
        SettingSlider(
            value = cover.toFloat(),
            onValueChange = { MusicCustomLook.setCoverRounding(it.roundToInt()) },
            valueRange = 0f..MusicCustomLook.COVER_MAX.toFloat(),
            steps = MusicCustomLook.COVER_MAX - 1,
            label = label,
            valueText = "$cover%",
        )
        SliderEnds(
            start = stringResource(Res.string.music_custom_cover_square),
            end = stringResource(Res.string.music_custom_cover_round),
        )
    }
}

@Composable
private fun CornerScaleCard(corner: Float) {
    val label = stringResource(Res.string.music_custom_corner_title)
    val percent = (corner * 100f).roundToInt()
    SettingValueCard(
        title = label,
        detail = stringResource(Res.string.music_custom_corner_detail),
        big = "$percent%",
    ) {
        SettingSlider(
            value = corner * 100f,
            onValueChange = { MusicCustomLook.setCornerScale(it.roundToInt() / 100f) },
            valueRange = 60f..140f,
            steps = 79,
            label = label,
            valueText = "$percent%",
        )
        SliderEnds(
            start = stringResource(Res.string.music_custom_corner_sharper),
            end = stringResource(Res.string.music_custom_corner_softer),
        )
    }
}

private class FontChoice(val font: MusicCustomFont, val label: String, val family: FontFamily)

/** The typeface choices, each named in its own face, and the pill that imports a font file. */
@Composable
private fun FontPanel(font: MusicCustomFont) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val imported by MusicCustomLook.fontFamily.collectAsState()
    val hasImport = remember(font) { MusicCustomLook.hasImportedFont() }
    var importResult by remember { mutableStateOf<Boolean?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch { importResult = MusicCustomLook.importFont(context, uri) }
        }
    }
    val choices = listOf(
        FontChoice(MusicCustomFont.DEFAULT, stringResource(Res.string.music_custom_font_default), MusicSans),
        FontChoice(MusicCustomFont.SYSTEM, stringResource(Res.string.music_custom_font_system), FontFamily.Default),
        FontChoice(MusicCustomFont.SERIF, stringResource(Res.string.music_custom_font_serif), FontFamily.Serif),
        FontChoice(MusicCustomFont.MONO, stringResource(Res.string.music_custom_font_mono), FontFamily.Monospace),
        FontChoice(MusicCustomFont.IMPORTED, stringResource(Res.string.music_custom_font_imported), imported ?: MusicSans),
    )
    SettingsPanel(
        title = stringResource(Res.string.music_custom_font_title),
        detail = stringResource(Res.string.music_custom_font_detail),
    ) {
        choices.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { choice ->
                    FontChoicePill(
                        label = choice.label,
                        family = choice.family,
                        on = choice.font == font,
                        enabled = choice.font != MusicCustomFont.IMPORTED || hasImport,
                        onClick = { MusicCustomLook.setFont(choice.font) },
                        modifier = Modifier.weight(1f)
                    )
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        PillButton(
            text = stringResource(Res.string.music_custom_font_import),
            primary = false,
            onClick = { picker.launch("*/*") },
            modifier = Modifier.fillMaxWidth()
        )
        importResult?.let { added ->
            SettingsNote(
                text = stringResource(
                    if (added) Res.string.music_custom_font_added else Res.string.music_custom_font_failed
                )
            )
        }
    }
}

@Composable
private fun FontChoicePill(
    label: String,
    family: FontFamily,
    on: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier
            .heightIn(min = 44.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(RoundedCornerShape(musicCorner(22.dp)))
            .background(if (on) Color.White else MusicPalette.surfaceRaised)
            .border(
                2.dp,
                if (focused && enabled) MusicPalette.accent else Color.Transparent,
                RoundedCornerShape(musicCorner(22.dp))
            )
            .onFocusChanged { focused = it.isFocused }
            .selectable(selected = on, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (on) Color.Black else MusicPalette.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = family,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** Animation speed, in the same four steps as the Look and motion page. */
@Composable
private fun SpeedPanel(speed: MotionSpeed) {
    val label = stringResource(Res.string.music_set_anim_title)
    val options = MotionSpeed.entries
    SettingsPanel(title = label, detail = stringResource(Res.string.music_set_anim_detail)) {
        SegmentedChoice(
            options = listOf(
                stringResource(Res.string.compose_action_off),
                stringResource(Res.string.music_set_anim_half),
                stringResource(Res.string.music_set_anim_normal),
                stringResource(Res.string.music_set_anim_double),
            ),
            selectedIndex = options.indexOf(speed),
            onSelect = { MusicMotion.setSpeed(options[it]) },
            groupLabel = label,
        )
    }
}
