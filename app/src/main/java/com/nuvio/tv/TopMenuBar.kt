package com.nuvio.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.ui.components.ClockFace
import com.nuvio.tv.ui.components.ClockStyle
import com.nuvio.tv.ui.components.ProfileAvatarCircle
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.rememberRawSvgPainter

/** The menu's entry for the clock: OK shows the next one, nothing is opened. */
internal const val CLOCK_ROUTE = "archi_clock"

/**
 * The menu as a slim bar at the top: every page is an icon, and only the highlighted one and the one
 * that is open show their name. The clock stands at the end.
 */
@Composable
internal fun TopMenuBar(
    items: List<DrawerItem>,
    selectedRoute: String?,
    focusEnabled: Boolean,
    requesters: Map<String, FocusRequester>,
    profileRequester: FocusRequester,
    profile: String?,
    profileColor: String,
    profilePicture: String?,
    onProfile: () -> Unit,
    onFocused: (Int) -> Unit,
    onClick: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier
            .height(64.dp)
            .clip(RoundedCornerShape(32.dp))
            .background(Color(0xF2121214))
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        if (profile != null) {
            BarItem(profile, false, focusEnabled, Modifier.focusRequester(profileRequester), { onFocused(items.size) }, onProfile) {
                ProfileAvatarCircle(name = profile, colorHex = profileColor, size = 28.dp, avatarImageUrl = profilePicture, imageCrossfade = false)
            }
        }
        items.forEachIndexed { index, item ->
            key(item.route) {
                val at = Modifier.focusRequester(requesters.getValue(item.route))
                if (item.route == CLOCK_ROUTE) {
                    val context = LocalContext.current
                    BarItem(null, false, focusEnabled, at.semantics { contentDescription = item.label }, { onFocused(index) }, { onClick(item.route) }) { ClockFace(ClockStyle.chosen(context)) }
                } else {
                    BarItem(item.label, item.route == selectedRoute, focusEnabled, at, { onFocused(index) }, { onClick(item.route) }) { tint ->
                        Box {
                            val size = Modifier.size(22.dp)
                            if (item.icon != null) Icon(item.icon, contentDescription = null, tint = tint, modifier = size)
                            else item.iconRes?.let { Icon(rememberRawSvgPainter(it), contentDescription = null, tint = tint, modifier = size) }
                            if (item.badge) Box(Modifier.align(Alignment.TopEnd).size(8.dp).background(Color(0xFFE53935), CircleShape))
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun BarItem(
    label: String?,
    selected: Boolean,
    focusEnabled: Boolean,
    modifier: Modifier,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    icon: @Composable RowScope.(Color) -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(24.dp)
    val ground = if (focused) NuvioTheme.colors.TextPrimary else if (selected) Color.White.copy(alpha = 0.14f) else Color.Transparent
    val ink = if (focused && label != null) NuvioTheme.colors.Background else NuvioTheme.colors.TextPrimary
    Card(
        onClick = onClick,
        onLongClick = { com.nuvio.tv.ui.screens.settings.SideMenuEditor.open = true },
        modifier = modifier
            .height(if (label == null) 60.dp else 46.dp)
            .onFocusChanged {
                focused = it.hasFocus
                if (it.hasFocus) onFocused()
            }
            .focusProperties { canFocus = focusEnabled },
        // The clock keeps its colours, so it only gets a light ground.
        colors = (if (label == null && focused) Color.White.copy(alpha = 0.2f) else ground).let { CardDefaults.colors(containerColor = it, focusedContainerColor = it) },
        border = CardDefaults.border(border = Border.None, focusedBorder = Border.None),
        shape = CardDefaults.shape(shape),
        scale = CardDefaults.scale(focusedScale = 1f, pressedScale = 1f)
    ) {
        Row(
            Modifier.height(if (label == null) 60.dp else 46.dp).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            icon(ink)
            if (label != null && (focused || selected)) Text(label, color = ink, maxLines = 1, softWrap = false, style = MaterialTheme.typography.titleSmall)
        }
    }
}
