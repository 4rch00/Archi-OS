package com.nuvio.app.music

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.compose_nav_home
import nuvio.composeapp.generated.resources.compose_nav_library
import nuvio.composeapp.generated.resources.compose_nav_search
import nuvio.composeapp.generated.resources.compose_settings_page_integrations
import nuvio.composeapp.generated.resources.compose_settings_page_root
import nuvio.composeapp.generated.resources.music_tab_explore
import nuvio.composeapp.generated.resources.music_tab_local
import nuvio.composeapp.generated.resources.music_shell_sections
import nuvio.composeapp.generated.resources.music_tab_party
import org.jetbrains.compose.resources.stringResource

/**
 * The Music section's own rail in the same look as the phone: pure black, white pill for the
 * selected section, charcoal for the one holding focus, and an accent ring on focus. Every row is at
 * least 48 dp tall and reads as a tab to a screen reader.
 */
@Composable
internal fun MusicSidebar(
    selectedTab: MusicTab,
    onTabSelected: (MusicTab) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenParty: () -> Unit,
    onOpenWebDav: () -> Unit,
    onOpenIntegrations: () -> Unit,
    partyRunning: Boolean,
    onOpenNuvioMenu: () -> Unit,
    initialFocus: FocusRequester,
    modifier: Modifier = Modifier
) {
    val sectionsDescription = stringResource(Res.string.music_shell_sections)
    Column(
        modifier
            .width(224.dp)
            .fillMaxHeight()
            .background(MusicPalette.background)
            .semantics { contentDescription = sectionsDescription }
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionLeft) {
                    onOpenNuvioMenu()
                    true
                } else {
                    false
                }
            }
            .padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 16.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(musicCorner(12.dp)))
                    .background(
                        Brush.linearGradient(
                            listOf(MusicPalette.accent, MusicPalette.accentTeal)
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "N",
                    color = MusicPalette.background,
                    fontFamily = MusicDisplay,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(Modifier.width(9.dp))
            Column {
                Text(
                    text = "NUVIO ONE",
                    color = MusicPalette.text,
                    fontSize = 11.sp,
                    letterSpacing = 1.8.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "MUSIC",
                    color = MusicPalette.accentTeal,
                    fontSize = 8.sp,
                    letterSpacing = 2.2.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Spacer(Modifier.height(24.dp))

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            MusicSidebarItem(
                label = stringResource(Res.string.compose_nav_home),
                icon = Icons.Default.Home,
                selected = selectedTab == MusicTab.HOME,
                modifier = if (selectedTab == MusicTab.HOME) {
                    Modifier.focusRequester(initialFocus)
                } else {
                    Modifier
                },
                onClick = { onTabSelected(MusicTab.HOME) }
            )
            MusicSidebarItem(
                label = stringResource(Res.string.music_tab_explore),
                icon = Icons.Default.Explore,
                selected = selectedTab == MusicTab.EXPLORE,
                modifier = if (selectedTab == MusicTab.EXPLORE) {
                    Modifier.focusRequester(initialFocus)
                } else {
                    Modifier
                },
                onClick = { onTabSelected(MusicTab.EXPLORE) }
            )
            MusicSidebarItem(
                label = stringResource(Res.string.compose_nav_library),
                icon = Icons.Default.LibraryMusic,
                selected = selectedTab == MusicTab.LIBRARY,
                modifier = if (selectedTab == MusicTab.LIBRARY) {
                    Modifier.focusRequester(initialFocus)
                } else {
                    Modifier
                },
                onClick = { onTabSelected(MusicTab.LIBRARY) }
            )
            MusicSidebarItem(
                label = stringResource(Res.string.music_tab_local),
                icon = Icons.Default.Folder,
                selected = selectedTab == MusicTab.LOCAL,
                modifier = if (selectedTab == MusicTab.LOCAL) {
                    Modifier.focusRequester(initialFocus)
                } else {
                    Modifier
                },
                onClick = { onTabSelected(MusicTab.LOCAL) }
            )
            MusicSidebarItem(
                label = "WebDAV",
                icon = Icons.Default.Cloud,
                selected = false,
                onClick = onOpenWebDav
            )
            MusicSidebarItem(
                label = stringResource(Res.string.compose_nav_search),
                icon = Icons.Default.Search,
                selected = selectedTab == MusicTab.SEARCH,
                modifier = if (selectedTab == MusicTab.SEARCH) {
                    Modifier.focusRequester(initialFocus)
                } else {
                    Modifier
                },
                onClick = { onTabSelected(MusicTab.SEARCH) }
            )
            MusicSidebarItem(
                label = stringResource(Res.string.music_tab_party),
                icon = Icons.Default.Groups,
                selected = false,
                live = partyRunning,
                onClick = onOpenParty
            )
            MusicSidebarItem(
                label = stringResource(Res.string.compose_settings_page_integrations),
                icon = Icons.Default.Extension,
                selected = false,
                onClick = onOpenIntegrations
            )
        }

        Spacer(Modifier.weight(1f))

        Spacer(Modifier.height(9.dp))
        MusicSidebarItem(
            label = stringResource(Res.string.compose_settings_page_root),
            icon = Icons.Default.Settings,
            selected = false,
            onClick = onOpenSettings
        )
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun MusicSidebarItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    live: Boolean = false
) {
    var focused by remember { mutableStateOf(false) }
    val shape = CircleShape
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(
                when {
                    selected -> Color.White
                    focused -> MusicPalette.surfaceFocused
                    else -> Color.Transparent
                }
            )
            .border(
                2.dp,
                if (focused) MusicPalette.accent else Color.Transparent,
                shape
            )
            .semantics {
                role = Role.Tab
                this.selected = selected
            }
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = when {
                selected -> MusicPalette.background
                focused -> MusicPalette.text
                else -> MusicPalette.textSecondary
            },
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = label,
            color = when {
                selected -> MusicPalette.background
                focused -> MusicPalette.text
                else -> MusicPalette.textSecondary
            },
            fontSize = 15.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
            maxLines = 1
        )
        if (live) {
            Spacer(Modifier.weight(1f))
            Box(
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(MusicPalette.accentTeal)
            )
        }
    }
}
