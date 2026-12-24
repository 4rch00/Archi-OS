package com.nuvio.app.music

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** How a service's status chip reads: connected, neutral (not connected or paused) or needs attention. */
internal enum class IntegrationTone { Ok, Neutral, Warn }

/** One service in the hero row: its icon and whether it is connected right now. */
internal data class IntegrationMark(val icon: ImageVector, val connected: Boolean)

/** The status pill beside a service name: a dot and a word, in the tone's colour. */
@Composable
internal fun IntegrationStatusChip(
    label: String,
    tone: IntegrationTone = IntegrationTone.Neutral,
    modifier: Modifier = Modifier,
) {
    val fill = when (tone) {
        IntegrationTone.Ok -> Color(0x2446DC8C)
        IntegrationTone.Warn -> Color(0x24FFBE5A)
        IntegrationTone.Neutral -> MusicPalette.surfaceRaised
    }
    val ink = when (tone) {
        IntegrationTone.Ok -> Color(0xFFD3FFE6)
        IntegrationTone.Warn -> Color(0xFFFFE2B8)
        IntegrationTone.Neutral -> MusicPalette.textSecondary
    }
    val dot: Color? = when (tone) {
        IntegrationTone.Ok -> Color(0xFF4EE38F)
        IntegrationTone.Warn -> Color(0xFFFFBE5A)
        IntegrationTone.Neutral -> null
    }
    Row(
        modifier
            .heightIn(min = 26.dp)
            .clip(RoundedCornerShape(50))
            .background(fill)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (dot != null) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(dot))
        }
        Text(
            text = label,
            color = ink,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** A 40dp tile with a tinted icon, the same mark for every service. */
@Composable
internal fun IntegrationIconTile(icon: ImageVector, tint: Color, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(40.dp)
            .clip(RoundedCornerShape(musicCorner(12.dp)))
            .background(tint.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
    }
}

/** Service name with its status chip on one line, and a short summary under it. */
@Composable
private fun IntegrationTitleBlock(
    title: String,
    summary: String?,
    status: String?,
    tone: IntegrationTone,
) {
    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = title,
                modifier = Modifier.weight(1f, fill = false),
                color = MusicPalette.text,
                fontFamily = MusicDisplay,
                fontSize = 17.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.4).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!status.isNullOrBlank()) {
                IntegrationStatusChip(label = status, tone = tone)
            }
        }
        if (!summary.isNullOrBlank()) {
            Text(
                text = summary,
                color = MusicPalette.textSecondary,
                fontSize = 13.sp,
                lineHeight = 17.sp,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
    }
}

/** The header of a service panel: icon tile, name, status chip and summary. */
@Composable
internal fun IntegrationHeader(
    icon: ImageVector,
    tint: Color,
    title: String,
    summary: String?,
    status: String?,
    tone: IntegrationTone,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        IntegrationIconTile(icon = icon, tint = tint)
        Column(Modifier.weight(1f)) {
            IntegrationTitleBlock(title = title, summary = summary, status = status, tone = tone)
        }
    }
}

/**
 * A flat charcoal card for one service: a header with its status, then [content]. The card has no
 * border; its rows sit inside [IntegrationRowGroup] and its controls inside [IntegrationBody].
 */
@Composable
internal fun IntegrationPanel(
    icon: ImageVector,
    tint: Color,
    title: String,
    summary: String?,
    modifier: Modifier = Modifier,
    status: String? = null,
    tone: IntegrationTone = IntegrationTone.Neutral,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(musicCorner(20.dp)))
            .background(MusicPalette.surface)
            .padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        IntegrationHeader(
            icon = icon,
            tint = tint,
            title = title,
            summary = summary,
            status = status,
            tone = tone,
            modifier = Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp)
        )
        content()
    }
}

/** Padded controls inside a panel: fields, pills, notes and state cards. */
@Composable
internal fun IntegrationBody(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content
    )
}

/** Full-width rows (toggles and links) inside a panel, divided by a hairline of the border colour. */
@Composable
internal fun IntegrationRowGroup(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .fillMaxWidth()
            .background(MusicPalette.border),
        verticalArrangement = Arrangement.spacedBy(1.dp),
        content = content
    )
}

/** A whole-card row that opens a page: icon, name with status, summary and a chevron. */
@Composable
internal fun IntegrationLinkRow(
    icon: ImageVector,
    tint: Color,
    title: String,
    summary: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    status: String? = null,
    tone: IntegrationTone = IntegrationTone.Neutral,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(musicCorner(20.dp))
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 76.dp)
            .clip(shape)
            .background(MusicPalette.surface)
            .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent, shape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        IntegrationIconTile(icon = icon, tint = tint)
        Column(Modifier.weight(1f)) {
            IntegrationTitleBlock(title = title, summary = summary, status = status, tone = tone)
        }
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MusicPalette.textMuted,
            modifier = Modifier.size(22.dp)
        )
    }
}

/** The top card of the page: the count of connected services and one small mark per service. */
@Composable
internal fun IntegrationHero(
    kicker: String,
    title: String,
    count: String,
    hint: String,
    marks: List<IntegrationMark>,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(musicCorner(20.dp)))
            .background(
                Brush.verticalGradient(
                    listOf(MusicPalette.accent.copy(alpha = 0.16f), MusicPalette.surface)
                )
            )
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = kicker.uppercase(),
            color = MusicPalette.textSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.9.sp
        )
        Text(
            text = title,
            color = MusicPalette.text,
            fontFamily = MusicDisplay,
            fontSize = 26.sp,
            lineHeight = 28.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-1.0).sp
        )
        Text(
            text = count,
            color = MusicPalette.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold
        )
        Text(text = hint, color = MusicPalette.textSecondary, fontSize = 13.sp)
        Row(
            Modifier.padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            marks.forEach { mark ->
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(musicCorner(12.dp)))
                        .background(
                            if (mark.connected) MusicPalette.accent else MusicPalette.surfaceRaised
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        mark.icon,
                        contentDescription = null,
                        tint = if (mark.connected) MusicPalette.background else MusicPalette.textMuted,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

/** A group heading on the page: a large title with a short line under it. */
@Composable
internal fun IntegrationSectionHeading(title: String, subtitle: String, modifier: Modifier = Modifier) {
    Column(
        modifier
            .fillMaxWidth()
            .padding(start = 4.dp, top = 14.dp, bottom = 2.dp)
    ) {
        Text(
            text = title,
            color = MusicPalette.text,
            fontFamily = MusicDisplay,
            fontSize = 22.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-0.6).sp
        )
        Text(text = subtitle, color = MusicPalette.textSecondary, fontSize = 13.sp)
    }
}
