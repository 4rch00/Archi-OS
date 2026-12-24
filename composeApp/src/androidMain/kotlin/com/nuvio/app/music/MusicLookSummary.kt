package com.nuvio.app.music

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Palette
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.music_looks_changing
import nuvio.composeapp.generated.resources.music_looks_changing_detail
import nuvio.composeapp.generated.resources.music_looks_field_accent
import nuvio.composeapp.generated.resources.music_looks_field_animation
import nuvio.composeapp.generated.resources.music_looks_field_blur
import nuvio.composeapp.generated.resources.music_looks_field_corners
import nuvio.composeapp.generated.resources.music_looks_field_font
import nuvio.composeapp.generated.resources.music_looks_field_player_spacing
import nuvio.composeapp.generated.resources.music_looks_field_player_style
import nuvio.composeapp.generated.resources.music_looks_reset
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The plain name of a thing a look module can change, as the listener reads it. */
private fun MusicLookField.labelRes(): StringResource = when (this) {
    MusicLookField.ACCENT -> Res.string.music_looks_field_accent
    MusicLookField.CORNERS -> Res.string.music_looks_field_corners
    MusicLookField.BLUR -> Res.string.music_looks_field_blur
    MusicLookField.ANIMATION -> Res.string.music_looks_field_animation
    MusicLookField.PLAYER_STYLE -> Res.string.music_looks_field_player_style
    MusicLookField.PLAYER_SPACING -> Res.string.music_looks_field_player_spacing
    MusicLookField.FONT -> Res.string.music_looks_field_font
}

/**
 * Shown at the top of Music settings while a look module is changing something: which things it changes, and one
 * tap to switch those modules off so the listener's own settings are in charge again. Draws nothing when no look is on.
 */
@Composable
internal fun MusicLookSummaryCard(modifier: Modifier = Modifier) {
    val changed by MusicLook.changedFields.collectAsState()
    if (changed.isEmpty()) return
    val names = changed.map { stringResource(it.labelRes()) }.joinToString(", ")
    MusicStateCard(
        icon = Icons.Default.Palette,
        title = stringResource(Res.string.music_looks_changing, names),
        body = stringResource(Res.string.music_looks_changing_detail),
        modifier = modifier,
    ) {
        MusicStatePill(
            label = stringResource(Res.string.music_looks_reset),
            primary = true,
            onClick = { MusicLook.reset() },
        )
    }
}
