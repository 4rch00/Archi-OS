package com.nuvio.app.music

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The large highlighted card for the Module store, at the top of the Music settings dashboard. */
@Composable
internal fun ModuleStoreCard(
    title: String,
    detail: String,
    summary: String,
    browseLabel: String,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(musicCorner(24.dp))
    val accent = MusicPalette.accent
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 124.dp)
            .clip(shape)
            // A calm accent tint over the flat card; the only gradient on the page.
            .background(
                Brush.linearGradient(
                    listOf(accent.copy(alpha = 0.38f), MusicPalette.surface)
                )
            )
            .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent, shape)
            .semantics(mergeDescendants = true) { role = Role.Button }
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onOpen)
            .padding(18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = MusicPalette.text,
                fontSize = 20.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.6).sp
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = detail,
                color = MusicPalette.text,
                fontSize = 13.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = summary,
                color = MusicPalette.textSecondary,
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        // Visual only: the whole card is the button, so the pill never needs its own touch target.
        Box(
            Modifier
                .heightIn(min = 44.dp)
                .clip(RoundedCornerShape(musicCorner(22.dp)))
                .background(Color.White)
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = browseLabel,
                color = Color.Black,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

/** One quick-switch pill that flips a real setting. On is white with black text; off is charcoal. */
@Composable
internal fun QuickSwitchPill(
    label: String,
    icon: ImageVector,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(musicCorner(22.dp))
    val background by animateColorAsState(
        targetValue = if (checked) Color.White else MusicPalette.surfaceRaised,
        animationSpec = motionTween(200),
        label = "quickSwitchBackground"
    )
    val content by animateColorAsState(
        targetValue = if (checked) Color.Black else MusicPalette.text,
        animationSpec = motionTween(200),
        label = "quickSwitchContent"
    )
    Row(
        Modifier
            .heightIn(min = 44.dp)
            .clip(shape)
            .background(background)
            .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent, shape)
            .onFocusChanged { focused = it.isFocused }
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(18.dp))
        Text(
            text = label,
            color = content,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** A horizontally scrolling row of quick-switch pills. */
@Composable
internal fun QuickSwitchRow(content: @Composable () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        content()
    }
}

/** A flat dark card with a round icon tile at the top left, a bold title and a one-line summary under it. */
@Composable
internal fun DashboardCard(
    icon: ImageVector,
    title: String,
    summary: String,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    wide: Boolean = false,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(musicCorner(20.dp))
    val textBlock: @Composable (Modifier) -> Unit = { columnModifier ->
        Column(columnModifier) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(MusicPalette.surfaceFocused),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = MusicPalette.text, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.height(12.dp))
            Text(
                text = title,
                color = MusicPalette.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = summary,
                color = MusicPalette.textSecondary,
                fontSize = 13.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 96.dp)
            .fillMaxHeight()
            .clip(shape)
            .background(MusicPalette.surface)
            .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent, shape)
            .semantics(mergeDescendants = true) { role = Role.Button }
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onOpen)
            .padding(16.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        textBlock(Modifier.weight(1f))
        if (wide) {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MusicPalette.textMuted,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}
