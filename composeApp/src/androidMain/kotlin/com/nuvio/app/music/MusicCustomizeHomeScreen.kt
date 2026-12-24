package com.nuvio.app.music

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.ViewCarousel
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

private val CustomizeRowHeight = 72.dp

/**
 * Customize Home: one row per Home section, with a drag handle to reorder, a switch to show or
 * hide it, and a Reset button. Reads and writes [MusicHomeRows], the same store Home draws from,
 * so a change here shows on Home straight away.
 */
@Composable
internal fun MusicCustomizeHomeScreen(
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onClose)

    val config by MusicHomeRows.config.collectAsState()
    val rows = config.orderedSettingsRows()
    val stepPx = with(LocalDensity.current) { CustomizeRowHeight.toPx() }
    var draggingId by remember { mutableStateOf<String?>(null) }
    var dragY by remember { mutableFloatStateOf(0f) }

    val backLabel = stringResource(Res.string.music_home_customize_back)
    val title = stringResource(Res.string.music_home_customize_title)
    val caption = stringResource(Res.string.music_home_customize_caption)
    val resetLabel = stringResource(Res.string.music_home_customize_reset)
    val dragLabel = stringResource(Res.string.music_home_customize_drag)
    val moveUpLabel = stringResource(Res.string.music_home_customize_move_up)
    val moveDownLabel = stringResource(Res.string.music_home_customize_move_down)
    val serviceSub = stringResource(Res.string.music_home_customize_service_sub)

    Column(
        modifier
            .fillMaxSize()
            .background(MusicPalette.background)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 20.dp, vertical = 16.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(MusicPalette.surface)
                    .semantics {
                        role = Role.Button
                        contentDescription = backLabel
                    }
                    .clickable(onClick = onClose),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = null,
                    tint = MusicPalette.text,
                    modifier = Modifier.size(22.dp)
                )
            }
            Text(
                text = title,
                color = MusicPalette.text,
                fontFamily = MusicDisplay,
                fontSize = 32.sp,
                lineHeight = 34.sp,
                letterSpacing = (-1.2).sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(Modifier.height(12.dp))
        Text(
            text = caption,
            color = MusicPalette.textSecondary,
            fontSize = 14.sp,
            modifier = Modifier.padding(horizontal = 2.dp)
        )
        Spacer(Modifier.height(14.dp))

        LazyColumn(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(musicCorner(26.dp)))
                .background(MusicPalette.surface),
            contentPadding = PaddingValues(top = 6.dp, bottom = 6.dp + LocalMusicListBottomInset.current)
        ) {
            itemsIndexed(rows, key = { _, row -> row.id }) { index, row ->
                val label = when (row) {
                    is MusicHomeSettingsRow.Personal -> stringResource(row.row.labelRes)
                    is MusicHomeSettingsRow.Service -> row.shelf.title
                }
                val subtitle = when (row) {
                    is MusicHomeSettingsRow.Personal -> stringResource(row.row.subtitleRes())
                    is MusicHomeSettingsRow.Service -> serviceSub
                }
                val dragging = draggingId == row.id
                val isHero = row is MusicHomeSettingsRow.Personal && row.row == MusicHomeRow.HERO
                Column {
                CustomizeHomeRow(
                    label = label,
                    subtitle = subtitle,
                    icon = row.icon(),
                    on = row.isOn(config),
                    dragging = dragging,
                    offsetY = if (dragging) dragY else 0f,
                    showDivider = index > 0,
                    movable = !isHero,
                    dragLabel = dragLabel,
                    moveUpLabel = moveUpLabel,
                    moveDownLabel = moveDownLabel,
                    stepPx = stepPx,
                    onDragStart = {
                        draggingId = row.id
                        dragY = 0f
                    },
                    onDrag = { dy ->
                        dragY += dy
                        while (dragY >= stepPx) {
                            MusicHomeRows.moveSettingsRow(row.id, 1)
                            dragY -= stepPx
                        }
                        while (dragY <= -stepPx) {
                            MusicHomeRows.moveSettingsRow(row.id, -1)
                            dragY += stepPx
                        }
                    },
                    onDragEnd = {
                        draggingId = null
                        dragY = 0f
                    },
                    onToggle = { row.toggle() },
                    onMove = { delta -> MusicHomeRows.moveSettingsRow(row.id, delta) },
                )
                if (isHero && row.isOn(config)) {
                    HeroKindChips(off = config.heroKindsOff)
                }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        Row(
            Modifier
                .heightIn(min = 44.dp)
                .clip(CircleShape)
                .background(MusicPalette.surfaceRaised)
                .semantics { role = Role.Button }
                .clickable { MusicHomeRows.reset() }
                .padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                Icons.Default.Refresh,
                contentDescription = null,
                tint = MusicPalette.text,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = resetLabel,
                color = MusicPalette.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun CustomizeHomeRow(
    label: String,
    subtitle: String,
    icon: ImageVector,
    on: Boolean,
    dragging: Boolean,
    offsetY: Float,
    showDivider: Boolean,
    movable: Boolean,
    dragLabel: String,
    moveUpLabel: String,
    moveDownLabel: String,
    stepPx: Float,
    onDragStart: () -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onToggle: () -> Unit,
    onMove: (Int) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(CustomizeRowHeight)
            .zIndex(if (dragging) 1f else 0f)
            .offset { IntOffset(0, offsetY.roundToInt()) }
            .background(if (dragging) MusicPalette.surfaceFocused else Color.Transparent)
            .drawBehind {
                if (showDivider) {
                    drawLine(
                        color = Color.White.copy(alpha = 0.07f),
                        start = Offset(62.dp.toPx(), 0f),
                        end = Offset(size.width, 0f),
                        strokeWidth = 1.dp.toPx()
                    )
                }
            }
            .semantics {
                // Screen readers reach reorder through these; the drag handle is for touch.
                if (movable) {
                    customActions = listOf(
                        CustomAccessibilityAction(moveUpLabel) {
                            onMove(-1)
                            true
                        },
                        CustomAccessibilityAction(moveDownLabel) {
                            onMove(1)
                            true
                        }
                    )
                }
            },
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (movable) {
            Box(
                Modifier
                    .padding(start = 4.dp)
                    .size(44.dp)
                    .pointerInput(label, stepPx) {
                        detectDragGestures(
                            onDragStart = { onDragStart() },
                            onDragEnd = { onDragEnd() },
                            onDragCancel = { onDragEnd() },
                            onDrag = { change, amount ->
                                change.consume()
                                onDrag(amount.y)
                            }
                        )
                    }
                    .semantics { contentDescription = dragLabel },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Default.DragHandle,
                    contentDescription = null,
                    tint = MusicPalette.textSecondary,
                    modifier = Modifier.size(22.dp)
                )
            }
        } else {
            // The featured banner is fixed at the top, so its row has no handle; the gap keeps the icons in line.
            Spacer(Modifier.width(48.dp))
        }

        Row(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .toggleable(value = on, role = Role.Switch, onValueChange = { onToggle() })
                .padding(start = 4.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(musicCorner(12.dp)))
                    .background(MusicPalette.surfaceRaised),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = MusicPalette.text,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = label,
                    color = MusicPalette.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    color = MusicPalette.textSecondary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(12.dp))
            // The whole row is the switch for TalkBack, so the inner switch is not read twice.
            Switch(
                checked = on,
                onCheckedChange = null,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = MusicPalette.background,
                    checkedTrackColor = MusicPalette.accent,
                    uncheckedThumbColor = MusicPalette.textSecondary,
                    uncheckedTrackColor = MusicPalette.surfaceFocused,
                    uncheckedBorderColor = Color.Transparent
                ),
                modifier = Modifier.clearAndSetSemantics { }
            )
        }
    }
}

private fun MusicHomeSettingsRow.isOn(config: MusicHomeRowConfig): Boolean = when (this) {
    is MusicHomeSettingsRow.Personal -> row !in config.hidden
    is MusicHomeSettingsRow.Service -> shelf.id !in config.hiddenServiceShelves
}

private fun MusicHomeSettingsRow.toggle() {
    when (this) {
        is MusicHomeSettingsRow.Personal -> MusicHomeRows.toggleHidden(row)
        is MusicHomeSettingsRow.Service -> MusicHomeRows.toggleHiddenServiceShelf(shelf.id)
    }
}

private fun MusicHomeSettingsRow.icon(): ImageVector = when (this) {
    is MusicHomeSettingsRow.Personal -> when (row) {
        MusicHomeRow.RECENTS -> Icons.Default.History
        MusicHomeRow.PLAYLISTS -> Icons.Default.QueueMusic
        MusicHomeRow.GEMINI_TRACKS -> Icons.Default.AutoAwesome
        MusicHomeRow.GEMINI_ALBUMS -> Icons.Default.Album
        MusicHomeRow.QUICK_PICKS -> Icons.Default.Shuffle
        MusicHomeRow.DAILY_MIXES -> Icons.Default.Layers
        MusicHomeRow.MUSIC_VIDEOS -> Icons.Default.PlayCircle
        MusicHomeRow.ON_REPEAT -> Icons.Default.Repeat
        MusicHomeRow.BECAUSE -> Icons.Default.Favorite
        MusicHomeRow.FORGOTTEN -> Icons.Default.HourglassEmpty
        MusicHomeRow.HERO -> Icons.Default.ViewCarousel
        MusicHomeRow.MOST_PLAYED -> Icons.Default.Star
        MusicHomeRow.HISTORY -> Icons.Default.Schedule
        MusicHomeRow.MORE_LIKE -> Icons.Default.Radio
        MusicHomeRow.LIVE_SHOWS -> Icons.Default.LiveTv
        MusicHomeRow.NEW_FROM_ARTISTS -> Icons.Default.NewReleases
        MusicHomeRow.ARTIST_LIST -> Icons.Default.Groups
        MusicHomeRow.GENRES -> Icons.Default.Category
        MusicHomeRow.RECOMMENDED -> Icons.Default.AutoAwesome
    }
    is MusicHomeSettingsRow.Service -> Icons.Default.LibraryMusic
}

private fun MusicHomeRow.subtitleRes(): StringResource = when (this) {
    MusicHomeRow.RECENTS -> Res.string.music_home_sub_recents
    MusicHomeRow.PLAYLISTS -> Res.string.music_home_sub_playlists
    MusicHomeRow.GEMINI_TRACKS -> Res.string.music_home_sub_gemini_tracks
    MusicHomeRow.GEMINI_ALBUMS -> Res.string.music_home_sub_gemini_albums
    MusicHomeRow.QUICK_PICKS -> Res.string.music_home_sub_quick_picks
    MusicHomeRow.DAILY_MIXES -> Res.string.music_home_sub_daily_mixes
    MusicHomeRow.MUSIC_VIDEOS -> Res.string.music_home_sub_music_videos
    MusicHomeRow.ON_REPEAT -> Res.string.music_home_sub_on_repeat
    MusicHomeRow.BECAUSE -> Res.string.music_home_sub_because
    MusicHomeRow.FORGOTTEN -> Res.string.music_home_sub_forgotten
    MusicHomeRow.HERO -> Res.string.music_homex_sub_hero
    MusicHomeRow.MOST_PLAYED -> Res.string.music_homex_sub_most_played
    MusicHomeRow.HISTORY -> Res.string.music_homex_sub_history
    MusicHomeRow.MORE_LIKE -> Res.string.music_homex_sub_more_like
    MusicHomeRow.LIVE_SHOWS -> Res.string.music_homex_sub_live_shows
    MusicHomeRow.NEW_FROM_ARTISTS -> Res.string.music_homex_sub_new_artists
    MusicHomeRow.ARTIST_LIST -> Res.string.music_homex_sub_artist_list
    MusicHomeRow.GENRES -> Res.string.music_genres_sub_row
    MusicHomeRow.RECOMMENDED -> Res.string.music_homex_sub_recommended
}

private fun MusicHomeHeroKind.labelRes(): StringResource = when (this) {
    MusicHomeHeroKind.BECAUSE -> Res.string.music_because_kind
    MusicHomeHeroKind.ON_REPEAT -> Res.string.music_homex_kind_on_repeat
    MusicHomeHeroKind.JUMP_BACK_IN -> Res.string.music_homex_kind_jump_back_in
    MusicHomeHeroKind.NEW_FROM_ARTIST -> Res.string.music_homex_kind_new_release
    MusicHomeHeroKind.YOUR_MIX -> Res.string.music_homex_kind_your_mix
}

/** Under the Featured slides row: which kinds of slide the banner may show. A filled chip is on. */
@Composable
private fun HeroKindChips(off: Set<MusicHomeHeroKind>) {
    val title = stringResource(Res.string.music_homex_hero_kinds_title)
    Column(Modifier.fillMaxWidth().padding(start = 62.dp, bottom = 12.dp)) {
        Text(
            text = title,
            color = MusicPalette.textSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(end = 16.dp)
        ) {
            itemsIndexed(MusicHomeHeroKind.entries) { _, kind ->
                val selected = kind !in off
                val label = stringResource(kind.labelRes())
                Box(
                    Modifier
                        .heightIn(min = 44.dp)
                        .clip(RoundedCornerShape(musicCorner(22.dp)))
                        .background(if (selected) Color.White else MusicPalette.surfaceRaised)
                        .semantics { role = Role.Switch }
                        .toggleable(
                            value = selected,
                            role = Role.Switch,
                            onValueChange = { MusicHomeRows.toggleHeroKind(kind) }
                        )
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        color = if (selected) Color.Black else MusicPalette.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }
        }
    }
}
