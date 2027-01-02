package com.nuvio.app.music

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/**
 * Pieces of the Music section's phone shell. Nuvio's own navigation bar owns the bottom of the
 * screen, so the Music sections live in a segmented control at the top and the mini player
 * floats just above Nuvio's bar.
 */
internal val MusicSectionTabs = listOf(MusicTab.HOME, MusicTab.SEARCH, MusicTab.LIBRARY, MusicTab.LOCAL, MusicTab.RADIO)

/** On a tablet the section control stops growing here and sits centred in the room it is given. */
internal val MusicSectionControlMaxWidth: Dp = 520.dp

/** On a tablet the mini player stops growing here, matching the 720 dp column the lists use. */
internal val MusicMiniPlayerMaxWidth: Dp = 720.dp

/**
 * The labelled sections with a highlight that slides to the selected one. On a wide window the
 * control stays at most [MusicSectionControlMaxWidth] wide and sits centred in its space; each
 * section takes focus and shows a ring, so a remote or keyboard can walk along it.
 */
@Composable
internal fun MusicSectionControl(
    selected: MusicTab,
    onSelect: (MusicTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val labels = mapOf(
        MusicTab.HOME to stringResource(Res.string.compose_nav_home),
        MusicTab.SEARCH to stringResource(Res.string.compose_nav_search),
        MusicTab.LIBRARY to stringResource(Res.string.compose_nav_library),
        MusicTab.LOCAL to stringResource(Res.string.music_section_files),
        MusicTab.RADIO to "Radio",
    )
    val sectionsDescription = stringResource(Res.string.music_shell_sections)
    val index = MusicSectionTabs.indexOf(selected)
    Box(modifier, contentAlignment = Alignment.Center) {
        BoxWithConstraints(
            Modifier
                .widthIn(max = MusicSectionControlMaxWidth)
                .fillMaxWidth()
                .height(48.dp)
                .clip(RoundedCornerShape(musicCorner(24.dp)))
                .background(MusicPalette.surface)
                .padding(4.dp)
                .semantics { contentDescription = sectionsDescription }
        ) {
            val segment = maxWidth / MusicSectionTabs.size
            val indicatorX by animateDpAsState(
                targetValue = segment * index.coerceAtLeast(0),
                animationSpec = motionSpring(dampingRatio = 0.8f, stiffness = 400f),
                label = "sectionIndicator",
            )
            if (index >= 0) {
                Box(
                    Modifier
                        .offset(x = indicatorX)
                        .width(segment)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(musicCorner(20.dp)))
                        .background(MusicPalette.surfaceFocused)
                )
            }
            Row(Modifier.fillMaxSize()) {
                MusicSectionTabs.forEach { tab ->
                    SectionTab(
                        label = labels.getValue(tab),
                        on = tab == selected,
                        onClick = { onSelect(tab) }
                    )
                }
            }
        }
    }
}

@Composable
private fun RowScope.SectionTab(label: String, on: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(musicCorner(20.dp))
    Box(
        Modifier
            .weight(1f)
            .fillMaxHeight()
            .clip(shape)
            .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent, shape)
            .semantics {
                role = Role.Tab
                this.selected = on
            }
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (on) MusicPalette.text else MusicPalette.textSecondary,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

/** A round 44 dp button used in the header. */
@Composable
internal fun MusicHeaderButton(
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(MusicPalette.surface)
            .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent, CircleShape)
            .semantics {
                role = Role.Button
                contentDescription = description
            }
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { content() }
}

/** The overflow button: Explore, Party, Integrations and Settings. */
@Composable
internal fun MusicOverflowMenu(
    onOpenSettings: () -> Unit,
    onOpenExplore: () -> Unit,
    onOpenParty: () -> Unit,
    onOpenIntegrations: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        MusicHeaderButton(stringResource(Res.string.music_shell_more), onClick = { open = true }) {
            Icon(
                Icons.Default.MoreHoriz,
                contentDescription = null,
                tint = MusicPalette.text,
                modifier = Modifier.size(22.dp)
            )
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            containerColor = MusicPalette.surfaceRaised,
        ) {
            val items = listOf(
                stringResource(Res.string.music_settings_title) to onOpenSettings,
                stringResource(Res.string.music_tab_explore) to onOpenExplore,
                stringResource(Res.string.music_tab_party) to onOpenParty,
                stringResource(Res.string.compose_settings_page_integrations) to onOpenIntegrations,
            )
            items.forEach { (label, action) ->
                DropdownMenuItem(
                    text = { Text(label, color = MusicPalette.text, fontWeight = FontWeight.SemiBold) },
                    onClick = {
                        open = false
                        action()
                    }
                )
            }
        }
    }
}

/** The floating mini player: cover, title, play or pause, next, and a thin progress line. */
@Composable
internal fun MusicMiniPlayer(
    playback: MusicPlayer.State,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val skinMini = rememberSkinMini()
    val haptics = rememberMusicHaptics()
    // a swipe up on the mini player opens the player
    val swipeModifier = modifier.miniPlayerSwipeUp(onOpen)
    val song = playback.song ?: return
    if (skinMini != null) {
        // a theme's mini player stands in for Music's own; a tap on it opens the player the same way
        MusicSkinMiniPlayer(skin = skinMini, song = song, playback = playback, onOpen = onOpen, modifier = swipeModifier)
        return
    }
    val progress = if (playback.durationMs > 0) {
        (playback.positionMs.toFloat() / playback.durationMs).coerceIn(0f, 1f)
    } else 0f
    val openLabel = stringResource(Res.string.music_shell_open_player)
    val playLabel = stringResource(Res.string.music_shell_play)
    val pauseLabel = stringResource(Res.string.music_shell_pause)
    val nextLabel = stringResource(Res.string.music_shell_next)
    val previousLabel = stringResource(Res.string.action_previous)
    // On a tablet the player keeps the width of the lists above it and stays centred.
    Box(
        swipeModifier
            .widthIn(max = MusicMiniPlayerMaxWidth)
            .fillMaxWidth()
            .height(66.dp)
            .clip(RoundedCornerShape(musicCorner(26.dp)))
            .background(Color(0xF5202024))
    ) {
        Row(
            Modifier
                .fillMaxSize()
                .padding(start = 9.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            var openFocused by remember { mutableStateOf(false) }
            val openShape = RoundedCornerShape(musicCorner(22.dp))
            Row(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(openShape)
                    .border(2.dp, if (openFocused) MusicPalette.accent else Color.Transparent, openShape)
                    .semantics {
                        role = Role.Button
                        contentDescription = openLabel
                    }
                    .onFocusChanged { openFocused = it.isFocused }
                    .clickable {
                        haptics.play(MusicHapticCue.SHEET_OPEN)
                        onOpen()
                    },
                verticalAlignment = Alignment.CenterVertically
            ) {
                MusicArtwork(
                    url = song.thumbnailUrl,
                    modifier = Modifier.size(48.dp),
                    cornerRadius = 15.dp,
                    iconSize = 18.dp,
                    artworkPx = 180,
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                    Text(
                        text = song.title,
                        color = MusicPalette.text,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = song.artist.withoutChannelHandles(),
                        color = MusicPalette.textSecondary,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            MiniButton(description = previousLabel, onClick = { haptics.play(MusicHapticCue.SKIP); MusicPlayer.previous() }) {
                Icon(
                    Icons.Default.SkipPrevious,
                    contentDescription = null,
                    tint = MusicPalette.text,
                    modifier = Modifier.size(28.dp)
                )
            }
            MiniButton(
                description = if (playback.isPlaying) pauseLabel else playLabel,
                onClick = {
                    haptics.play(if (playback.isPlaying) MusicHapticCue.PAUSE else MusicHapticCue.PLAY)
                    MusicPlayer.toggle()
                },
            ) {
                Icon(
                    if (playback.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = MusicPalette.text,
                    modifier = Modifier.size(28.dp)
                )
            }
            MiniButton(description = nextLabel, onClick = { haptics.play(MusicHapticCue.SKIP); MusicPlayer.next() }) {
                Icon(
                    Icons.Default.SkipNext,
                    contentDescription = null,
                    tint = MusicPalette.text,
                    modifier = Modifier.size(28.dp)
                )
            }
        }
        Box(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth(progress)
                .height(3.dp)
                .background(MusicPalette.accent)
        )
    }
}

/** The big card at the top of Home: what you keep playing, with one Play button. */
@Composable
internal fun MusicHomeHero(
    song: com.nuvio.app.music.engine.data.model.Song,
    label: String,
    onPlay: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val playLabel = stringResource(Res.string.music_shell_play)
    Box(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .height(300.dp)
            .clip(RoundedCornerShape(musicCorner(32.dp)))
            .background(MusicPalette.surface)
    ) {
        MusicArtwork(
            url = song.thumbnailUrl,
            modifier = Modifier.fillMaxSize(),
            cornerRadius = 0.dp,
            iconSize = 56.dp,
            artworkPx = 800,
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    androidx.compose.ui.graphics.Brush.verticalGradient(
                        0.2f to Color(0x1A000000),
                        1f to Color(0xC7000000),
                    )
                )
        )
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .padding(start = 20.dp, end = 20.dp, bottom = 18.dp)
        ) {
            Text(
                text = label,
                color = Color(0xBFFFFFFF),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = song.title,
                color = MusicPalette.text,
                fontSize = 32.sp,
                lineHeight = 33.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-1.2).sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp, bottom = 12.dp)
            )
            Row(
                Modifier
                    .height(44.dp)
                    .clip(CircleShape)
                    .background(Color.White)
                    .semantics {
                        role = Role.Button
                        contentDescription = playLabel
                    }
                    .clickable(onClick = onPlay)
                    .padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = Color.Black,
                    modifier = Modifier.size(22.dp)
                )
                Text(
                    text = playLabel,
                    color = Color.Black,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
private fun MiniButton(description: String, onClick: () -> Unit, content: @Composable () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .size(46.dp)
            .clip(CircleShape)
            .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent, CircleShape)
            .semantics {
                role = Role.Button
                contentDescription = description
            }
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { content() }
}
