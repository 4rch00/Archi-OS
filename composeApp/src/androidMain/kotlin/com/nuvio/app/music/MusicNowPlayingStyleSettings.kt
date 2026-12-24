package com.nuvio.app.music

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/*
 * The two player-look cards on the Playback settings page: Player style (two thumbnails to pick from) and
 * Player spacing (a segmented choice).
 */

/** Cover or Turntable, each shown as a small picture of the player's top, as cards side by side. */
@Composable
internal fun PlayerStyleCard() {
    val style by MusicSettings.playerStyle.collectAsState()
    val groupLabel = stringResource(Res.string.music_player_style_title)
    SettingsPanel(
        title = groupLabel,
        detail = stringResource(Res.string.music_player_style_detail),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .selectableGroup()
                .semantics { contentDescription = groupLabel },
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            MusicPlayerStyle.entries.forEach { option ->
                val selected = option == style
                var focused by remember { mutableStateOf(false) }
                val shape = RoundedCornerShape(musicCorner(22.dp))
                val previewLabel = stringResource(
                    if (option == MusicPlayerStyle.COVER) Res.string.music_player_style_preview_cover
                    else Res.string.music_player_style_preview_turntable
                )
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .heightIn(min = 44.dp)
                        .clip(shape)
                        .background(if (selected) MusicPalette.surfaceRaised else MusicPalette.background)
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
                        .selectable(
                            selected = selected,
                            role = Role.RadioButton,
                            onClick = { MusicSettings.setPlayerStyle(option) }
                        )
                        .padding(10.dp)
                ) {
                    Canvas(
                        Modifier
                            .fillMaxWidth()
                            .aspectRatio(0.8f)
                            .clip(RoundedCornerShape(musicCorner(14.dp)))
                            .semantics { contentDescription = previewLabel }
                    ) {
                        if (option == MusicPlayerStyle.COVER) drawCoverPreview(selected)
                        else drawTurntablePreview(selected)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(option.labelRes),
                        color = MusicPalette.text,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.3).sp
                    )
                    Text(
                        text = stringResource(option.detailRes),
                        color = MusicPalette.textSecondary,
                        fontSize = 12.sp,
                        lineHeight = 16.sp
                    )
                }
            }
        }
    }
}

/** Comfortable or Compact, under the style card. */
@Composable
internal fun PlayerSpacingCard() {
    val spacing by MusicSettings.playerSpacing.collectAsState()
    val options = MusicPlayerSpacing.entries
    val label = stringResource(Res.string.music_player_spacing_title)
    SettingsPanel(
        title = label,
        detail = stringResource(Res.string.music_player_spacing_detail),
    ) {
        SegmentedChoice(
            options = options.map { stringResource(it.labelRes) },
            selectedIndex = options.indexOf(spacing),
            onSelect = { MusicSettings.setPlayerSpacing(options[it]) },
            groupLabel = label,
        )
        SettingsNote(stringResource(spacing.detailRes))
    }
}

/** The cover style in miniature: artwork across the top fading into the controls. */
private fun DrawScope.drawCoverPreview(selected: Boolean) {
    val accent = if (selected) Color(0xFF7A8CF0) else Color(0xFF5A6070)
    drawRect(Color(0xFF0A0A0B))
    drawRect(
        brush = Brush.verticalGradient(
            0f to accent,
            0.55f to accent.copy(alpha = 0.55f),
            0.72f to Color(0xFF14141A),
            1f to Color(0xFF0A0A0B)
        ),
        size = Size(size.width, size.height * 0.72f)
    )
    drawPlayerLines()
}

/** The turntable style in miniature: a record with a label, and a tonearm. */
private fun DrawScope.drawTurntablePreview(selected: Boolean) {
    val accent = if (selected) Color(0xFF7A8CF0) else Color(0xFF5A6070)
    drawRect(Color(0xFF0A0A0B))
    drawRect(
        brush = Brush.verticalGradient(0f to Color(0xFF050506), 1f to Color(0xFF14141A)),
        size = Size(size.width, size.height * 0.72f)
    )
    val r = size.width * 0.34f
    val c = Offset(size.width * 0.46f, size.height * 0.34f)
    drawCircle(Color(0xFF111114), radius = r, center = c)
    for (i in 1..4) {
        drawCircle(
            Color.White.copy(alpha = 0.07f),
            radius = r * (0.55f + i * 0.1f),
            center = c,
            style = Stroke(width = 1f)
        )
    }
    drawCircle(accent, radius = r * 0.46f, center = c)
    drawCircle(Color(0xFF0A0A0B), radius = r * 0.07f, center = c)
    val pivot = Offset(c.x + r * 1.08f, c.y - r * 0.95f)
    val head = Offset(c.x + r * 0.5f, c.y - r * 0.25f)
    drawLine(Color(0xFFD5D8DE), pivot, head, strokeWidth = r * 0.07f, cap = StrokeCap.Round)
    drawCircle(Color(0xFF3A3B41), radius = r * 0.15f, center = pivot)
    drawPlayerLines()
}

/** The title, the bar and the transport of the player, as plain strokes under the picture. */
private fun DrawScope.drawPlayerLines() {
    val left = size.width * 0.1f
    val white = Color.White
    drawRoundRect(white.copy(alpha = 0.85f), Offset(left, size.height * 0.76f), Size(size.width * 0.5f, size.height * 0.035f), CornerRadius(4f))
    drawRoundRect(white.copy(alpha = 0.35f), Offset(left, size.height * 0.83f), Size(size.width * 0.8f, size.height * 0.02f), CornerRadius(3f))
    drawCircle(white.copy(alpha = 0.8f), radius = size.width * 0.045f, center = Offset(size.width * 0.5f, size.height * 0.92f))
}
