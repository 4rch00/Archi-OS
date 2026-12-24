package com.nuvio.app.music

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

/**
 * The options of a theme module: one flat card per setting, titled with its label. Each card reads the listener's
 * current value and saves a new one through [MusicSkinHost.setValue]. A module without settings draws nothing.
 */
@Composable
internal fun SkinSettingsPanel(skin: SkinModule, modifier: Modifier = Modifier) {
    val all by MusicSkinHost.values.collectAsState()
    if (skin.settings.isEmpty()) return
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Head(stringResource(Res.string.music_skin_options_title))
        skin.settings.forEach { setting ->
            val current = all[skin.moduleId]?.get(setting.key) ?: setting.default
            when (setting.type) {
                SkinSettingType.Select -> SkinChoiceCard(skin.moduleId, setting, current)
                SkinSettingType.Color -> if (setting.options.isNotEmpty()) {
                    SkinChoiceCard(skin.moduleId, setting, current)
                }
                SkinSettingType.Toggle -> SkinToggleCard(skin.moduleId, setting, current)
                SkinSettingType.Slider -> SkinSliderCard(skin.moduleId, setting, current)
            }
        }
    }
}

/** A card with one row per option. The chosen option has a check; a colour option shows its swatch first. */
@Composable
private fun SkinChoiceCard(moduleId: String, setting: SkinSetting, current: String) {
    SettingsCard {
        SkinCardTitle(setting.label)
        setting.options.forEach { option ->
            SkinOptionRow(
                option = option,
                chosen = option.value == current,
                onPick = { MusicSkinHost.setValue(moduleId, setting.key, option.value) },
            )
        }
    }
}

@Composable
private fun SkinOptionRow(option: SkinOption, chosen: Boolean, onPick: () -> Unit) {
    val swatch = option.value.trim()
        .takeIf { it.startsWith("#") }
        ?.let { MusicSkinParser.hex(it) }
        ?.let { Color(it) }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .background(MusicPalette.surface)
            .selectable(selected = chosen, role = Role.RadioButton, onClick = onPick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (swatch != null) {
            Box(
                Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(swatch),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = option.label,
                color = MusicPalette.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = MusicSans,
            )
            option.description?.takeIf { it.isNotBlank() }?.let { description ->
                Text(
                    text = description,
                    color = MusicPalette.textSecondary,
                    fontSize = 13.sp,
                    fontFamily = MusicSans,
                )
            }
        }
        if (chosen) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = null,
                tint = MusicPalette.text,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/** A switch whose on and off value is saved as "true" or "false". */
@Composable
private fun SkinToggleCard(moduleId: String, setting: SkinSetting, current: String) {
    val checked = current.trim().lowercase() in setOf("true", "on", "yes", "1")
    SettingsCard {
        ToggleRow(
            icon = Icons.Default.Tune,
            title = setting.label,
            detail = stringResource(if (checked) Res.string.music_skin_state_on else Res.string.music_skin_state_off),
            checked = checked,
            onChange = { on -> MusicSkinHost.setValue(moduleId, setting.key, if (on) "true" else "false") },
            flat = true,
        )
    }
}

/** A slider between the setting's min and max, saved as a number with two decimals at most. */
@Composable
private fun SkinSliderCard(moduleId: String, setting: SkinSetting, current: String) {
    val value = (current.trim().toFloatOrNull() ?: setting.min).coerceIn(setting.min, setting.max)
    SettingsCard {
        SkinCardTitle(setting.label, trailing = "%.2f".format(value))
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .background(MusicPalette.surface)
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            SettingSlider(
                value = value,
                onValueChange = { next ->
                    val rounded = (next * 100f).roundToInt() / 100f
                    MusicSkinHost.setValue(moduleId, setting.key, rounded.toString())
                },
                valueRange = setting.min..setting.max,
                steps = 0,
                label = setting.label,
                valueText = "%.2f".format(value),
            )
        }
    }
}

/** The bold title at the top of a setting's card, with an optional value on the right. */
@Composable
private fun SkinCardTitle(text: String, trailing: String? = null) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(MusicPalette.surface)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            color = MusicPalette.text,
            fontSize = 16.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-0.3).sp,
            fontFamily = MusicSans,
            modifier = Modifier.weight(1f),
        )
        if (trailing != null) {
            Text(
                text = trailing,
                color = MusicPalette.textSecondary,
                fontSize = 14.sp,
                fontFamily = MusicSans,
            )
        }
    }
}
