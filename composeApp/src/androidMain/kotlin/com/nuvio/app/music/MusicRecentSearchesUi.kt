package com.nuvio.app.music

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.KeyboardArrowDown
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.music.engine.data.model.BrowseItem
import com.nuvio.app.music.engine.data.model.BrowseType
import com.nuvio.app.music.engine.data.model.Song
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** The name the source menu and its pill show for [source]. */
@Composable
internal fun musicSearchSourceLabel(source: MusicSearchSource): String = stringResource(
    when (source) {
        MusicSearchSource.EVERYWHERE -> Res.string.music_search_source_everywhere
        MusicSearchSource.ONLINE -> Res.string.music_search_source_online
        MusicSearchSource.LIBRARY -> Res.string.music_search_source_library
        MusicSearchSource.THIS_PHONE -> Res.string.music_search_source_phone
        MusicSearchSource.NAVIDROME -> Res.string.music_search_source_navidrome
        MusicSearchSource.WEBDAV -> Res.string.music_search_source_webdav
        MusicSearchSource.ADDONS -> Res.string.music_search_source_addons
    }
)

/** "Results from [Everywhere v]": one pill that opens the list of sources that are set up. */
@Composable
internal fun MusicSearchSourceRow(
    selected: MusicSearchSource,
    available: List<MusicSearchSource>,
    onSelect: (MusicSearchSource) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    val label = musicSearchSourceLabel(selected)
    val description = stringResource(Res.string.music_search_source_menu_description, label)
    val rotation by animateFloatAsState(
        targetValue = if (open) 180f else 0f,
        animationSpec = motionTween(200),
        label = "sourceChevron"
    )
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = stringResource(Res.string.music_search_results_from),
            color = MusicPalette.textSecondary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold
        )
        Box {
            // The pill looks 36 dp tall, the touch target around it is 44 dp.
            Box(
                Modifier
                    .heightIn(min = 44.dp)
                    .clip(RoundedCornerShape(50))
                    .semantics {
                        role = Role.Button
                        contentDescription = description
                    }
                    .clickable { open = true },
                contentAlignment = Alignment.Center
            ) {
                Row(
                    Modifier
                        .height(36.dp)
                        .clip(RoundedCornerShape(50))
                        .background(MusicPalette.surfaceRaised)
                        .padding(start = 14.dp, end = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = label,
                        color = MusicPalette.text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                    Icon(
                        Icons.Default.KeyboardArrowDown,
                        contentDescription = null,
                        tint = MusicPalette.text,
                        modifier = Modifier.size(18.dp).rotate(rotation)
                    )
                }
            }
            DropdownMenu(
                expanded = open,
                onDismissRequest = { open = false },
                containerColor = MusicPalette.surfaceRaised,
            ) {
                available.forEach { source ->
                    val on = source == selected
                    val checkIcon: @Composable () -> Unit = {
                        Icon(
                            Icons.Default.Check,
                            contentDescription = null,
                            tint = MusicPalette.accent,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = musicSearchSourceLabel(source),
                                color = if (on) MusicPalette.accent else MusicPalette.text,
                                fontWeight = FontWeight.SemiBold
                            )
                        },
                        trailingIcon = if (on) checkIcon else null,
                        onClick = {
                            open = false
                            onSelect(source)
                        }
                    )
                }
            }
        }
    }
}

/**
 * The Recent list shown under the empty search box: searches the user typed and songs, albums,
 * artists and playlists they opened from results. [header] sits above it (the Explore entry).
 */
@Composable
internal fun MusicRecentSearchesList(
    entries: List<MusicRecentEntry>,
    onQueryClick: (String) -> Unit,
    onSongClick: (Song) -> Unit,
    onBrowseClick: (BrowseItem) -> Unit,
    onRemove: (String) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
    header: @Composable () -> Unit = {},
) {
    val clearLabel = stringResource(Res.string.music_search_recent_clear)
    val clearDescription = stringResource(Res.string.music_search_recent_clear_description)
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(bottom = 24.dp + LocalMusicListBottomInset.current)
    ) {
        item(key = "recent-header") { header() }
        item(key = "recent-label") {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 8.dp, top = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(Res.string.music_search_recent).uppercase(),
                    color = MusicPalette.textMuted,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.9.sp
                )
                Box(
                    Modifier
                        .heightIn(min = 44.dp)
                        .clip(RoundedCornerShape(50))
                        .semantics {
                            role = Role.Button
                            contentDescription = clearDescription
                        }
                        .clickable(onClick = onClear)
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = clearLabel,
                        color = MusicPalette.accent,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
        items(items = entries, key = { it.key }) { entry ->
            RecentRow(
                entry = entry,
                onClick = {
                    when (entry.kind) {
                        MusicRecentKind.QUERY -> onQueryClick(entry.title)
                        MusicRecentKind.SONG -> entry.song?.let(onSongClick) ?: onQueryClick(entry.title)
                        MusicRecentKind.BROWSE -> entry.toBrowseItem()?.let(onBrowseClick) ?: onQueryClick(entry.title)
                    }
                },
                onRemove = { onRemove(entry.key) }
            )
        }
    }
}

@Composable
private fun RecentRow(
    entry: MusicRecentEntry,
    onClick: () -> Unit,
    onRemove: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val removeDescription = stringResource(Res.string.music_search_recent_remove, entry.title)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .background(if (focused) MusicPalette.surfaceFocused else androidx.compose.ui.graphics.Color.Transparent)
            .padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (entry.kind == MusicRecentKind.QUERY) {
            Box(
                Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(musicCorner(12.dp)))
                    .background(MusicPalette.surfaceRaised),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Default.History,
                    contentDescription = null,
                    tint = MusicPalette.textSecondary,
                    modifier = Modifier.size(22.dp)
                )
            }
        } else {
            val round = entry.browseType == BrowseType.ARTIST
            MusicArtwork(
                url = entry.thumbnailUrl,
                modifier = Modifier.size(48.dp),
                cornerRadius = if (round) 24.dp else 12.dp,
                iconSize = 20.dp
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = entry.title,
                color = MusicPalette.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val subtitle = if (entry.kind == MusicRecentKind.QUERY) {
                stringResource(Res.string.music_search_recent_query_kind)
            } else {
                entry.subtitle.withoutMusicServiceBrand()
            }
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    color = MusicPalette.textSecondary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Box(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .semantics {
                    role = Role.Button
                    contentDescription = removeDescription
                }
                .clickable(onClick = onRemove),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Default.Close,
                contentDescription = null,
                tint = MusicPalette.textMuted,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/**
 * Albums or artists as one sideways row of tiles: square covers for albums, round ones for artists.
 */
@Composable
internal fun MusicSearchTileRow(
    items: List<BrowseItem>,
    round: Boolean,
    onClick: (BrowseItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        itemsIndexed(items, key = { index, item -> "${item.browseId}#$index" }) { _, item ->
            SearchTile(item = item, round = round, onClick = { onClick(item) })
        }
    }
}

@Composable
private fun SearchTile(
    item: BrowseItem,
    round: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = when {
            pressed -> 0.96f
            focused -> 1.04f
            else -> 1f
        },
        animationSpec = motionSpring(dampingRatio = 1f, stiffness = 500f),
        label = "searchTileScale"
    )
    val size = if (round) 104.dp else 132.dp
    val subtitle = if (round) {
        ""
    } else {
        MusicSearchScope.albumTileSubtitle(item.subtitle.withoutMusicServiceBrand())
    }
    Column(
        Modifier
            .width(size)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        horizontalAlignment = if (round) Alignment.CenterHorizontally else Alignment.Start
    ) {
        MusicArtwork(
            url = item.thumbnailUrl,
            modifier = Modifier.size(size),
            cornerRadius = if (round) size / 2 else 22.dp,
            iconSize = 34.dp
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = item.title,
            color = MusicPalette.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            textAlign = if (round) TextAlign.Center else TextAlign.Start,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth()
        )
        if (subtitle.isNotBlank()) {
            Text(
                text = subtitle,
                color = MusicPalette.textSecondary,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/**
 * One tile of the grid a single-type filter shows: a square cover with 22 dp corners for albums and
 * playlists, a round one for artists. It fills the width of its grid cell.
 */
@Composable
internal fun MusicSearchGridTile(
    item: BrowseItem,
    round: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = when {
            pressed -> 0.96f
            focused -> 1.04f
            else -> 1f
        },
        animationSpec = motionSpring(dampingRatio = 1f, stiffness = 500f),
        label = "searchGridTileScale"
    )
    val subtitle = if (round) {
        item.subtitle.withoutMusicServiceBrand()
    } else {
        MusicSearchScope.albumTileSubtitle(item.subtitle.withoutMusicServiceBrand())
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val cover = maxWidth
        Column(
            Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .onFocusChanged { focused = it.isFocused }
                .clickable(interactionSource = interaction, indication = null, onClick = onClick),
            horizontalAlignment = if (round) Alignment.CenterHorizontally else Alignment.Start
        ) {
            MusicArtwork(
                url = item.thumbnailUrl,
                modifier = Modifier.fillMaxWidth().aspectRatio(1f),
                cornerRadius = if (round) cover / 2 else 22.dp,
                iconSize = 34.dp
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = item.title,
                color = MusicPalette.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                textAlign = if (round) TextAlign.Center else TextAlign.Start,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth()
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    color = MusicPalette.textSecondary,
                    fontSize = 13.sp,
                    textAlign = if (round) TextAlign.Center else TextAlign.Start,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}
