package com.nuvio.app.music

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.music.engine.data.model.ShelfItem
import com.nuvio.app.music.engine.data.model.Song
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** Side margin shared by every section of the new Home. */
internal val HomeSideInset = 18.dp

/** One thing a card or a list row shows. [song] is set when it can be played, queued and liked. */
internal data class MusicHomeCardItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val coverUrl: String?,
    val song: Song? = null,
)

internal fun Song.toCardItem(): MusicHomeCardItem = MusicHomeCardItem(
    id = videoId.ifBlank { title },
    title = title,
    subtitle = artist.withoutMusicServiceBrand().withoutChannelHandles(),
    coverUrl = thumbnailUrl,
    song = this,
)

internal fun ShelfItem.toCardItem(): MusicHomeCardItem = MusicHomeCardItem(
    id = videoId ?: browseId ?: title,
    title = title,
    subtitle = subtitle.withoutMusicServiceBrand().withoutChannelHandles(),
    coverUrl = thumbnailUrl,
    song = videoId?.takeIf { it.isNotBlank() }?.let { id ->
        Song(
            videoId = id,
            title = title,
            artist = subtitle.withoutMusicServiceBrand(),
            thumbnailUrl = thumbnailUrl,
            isVideo = isVideo,
        )
    },
)

/** A 2 dp accent ring while the control has focus, for remotes and keyboards. */
@Composable
internal fun Modifier.homeFocusRing(shape: Shape): Modifier {
    var focused by remember { mutableStateOf(false) }
    return this
        .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent, shape)
        .onFocusChanged { focused = it.isFocused }
}

/** The long-press and three-dots menu of a song: its actions sheet. */
@Composable
internal fun HomeSongMenu(expanded: Boolean, song: Song, full: Boolean = false, onDismiss: () -> Unit) {
    if (expanded) SongActionsSheet(song = song, onDismiss = onDismiss, startFull = full)
}

/** The square card size: two and a bit cards across the phone, between 140 and 180 dp. */
@Composable
internal fun homeCardSize(): Dp {
    val width = LocalConfiguration.current.screenWidthDp
    return ((width - 18) / 2.4f).dp.coerceIn(140.dp, 180.dp)
}

/**
 * One card: a cover, with the title and artist under it (or above it for [titleAbove], as the wide
 * video cards have them). A long press opens the song menu when the card has a [song].
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HomeCardFrame(
    width: Dp,
    coverHeight: Dp,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    song: Song? = null,
    titleAbove: Boolean = false,
    radius: Dp = 28.dp,
    cover: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val haptics = rememberMusicHaptics()
    var menuOpen by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(musicCoverCorner(radius))
    Column(
        modifier
            .width(width)
            .musicPressScale(interaction, 0.96f)
            .semantics { role = Role.Button }
            .homeFocusRing(shape)
            .combinedClickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                onClick = onClick,
                onLongClick = if (song != null) ({
                    haptics.play(MusicHapticCue.SHEET_OPEN)
                    menuOpen = true
                }) else null,
            )
    ) {
        if (titleAbove) {
            HomeCardText(title, subtitle)
            Spacer(Modifier.height(10.dp))
        }
        Box(
            Modifier
                .width(width)
                .height(coverHeight)
                .clip(shape)
        ) {
            cover()
            if (song != null) HomeSongMenu(menuOpen, song) { menuOpen = false }
        }
        if (!titleAbove) {
            Spacer(Modifier.height(10.dp))
            HomeCardText(title, subtitle)
        }
    }
}

@Composable
private fun HomeCardText(title: String, subtitle: String) {
    Text(
        text = title,
        color = MusicPalette.text,
        fontSize = 15.sp,
        lineHeight = 19.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.3).sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    if (subtitle.isNotBlank()) {
        Text(
            text = subtitle,
            color = Color.White.copy(alpha = 0.55f),
            fontSize = 13.sp,
            lineHeight = 17.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * The square-card row: big rounded covers with the next card peeking in from the right. [leading]
 * is an extra first card (the Liked tile).
 */
@Composable
internal fun HomeSquareCardRow(
    items: List<MusicHomeCardItem>,
    onClick: (Int) -> Unit,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
) {
    val size = homeCardSize()
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = HomeSideInset),
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (leading != null) {
            item(key = "leading") { leading() }
        }
        itemsIndexed(items = items, key = { index, item -> "${item.id}#$index" }) { index, item ->
            HomeCardFrame(
                width = size,
                coverHeight = size,
                title = item.title,
                subtitle = item.subtitle,
                onClick = { onClick(index) },
                song = item.song,
            ) {
                MusicArtwork(
                    url = item.coverUrl,
                    modifier = Modifier.fillMaxSize(),
                    cornerRadius = 28.dp,
                    iconSize = 40.dp,
                )
            }
        }
    }
}

/** The Liked tile: a card with a blue-to-violet cover and a heart, first in Recently played. */
@Composable
internal fun HomeLikedCard(title: String, subtitle: String, onClick: () -> Unit) {
    val size = homeCardSize()
    HomeCardFrame(
        width = size,
        coverHeight = size,
        title = title,
        subtitle = subtitle,
        onClick = onClick,
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Brush.linearGradient(listOf(Color(0xFF4C90F0), Color(0xFF9E6CE5)))),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Default.Favorite,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(48.dp)
            )
        }
    }
}

/** Wide 16:9 cards with the title and artist above the picture, for videos and live shows. */
@Composable
internal fun HomeWideCardRow(
    items: List<MusicHomeCardItem>,
    onClick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val width = (LocalConfiguration.current.screenWidthDp - 44).dp.coerceIn(240.dp, 320.dp)
    val height = width * 9f / 16f
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = HomeSideInset),
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        itemsIndexed(items = items, key = { index, item -> "${item.id}#$index" }) { index, item ->
            HomeCardFrame(
                width = width,
                coverHeight = height,
                title = item.title,
                subtitle = item.subtitle,
                onClick = { onClick(index) },
                song = item.song,
                titleAbove = true,
                radius = 24.dp,
            ) {
                MusicArtwork(
                    url = item.coverUrl,
                    modifier = Modifier.fillMaxSize(),
                    cornerRadius = 24.dp,
                    iconSize = 40.dp,
                    artworkPx = 640,
                )
            }
        }
    }
}

/** Open artwork with a year line and no card behind it, for new releases. */
@Composable
internal fun HomeArtworkRow(
    items: List<MusicHomeCardItem>,
    onClick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val size = 140.dp
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = HomeSideInset),
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        itemsIndexed(items = items, key = { index, item -> "${item.id}#$index" }) { index, item ->
            HomeCardFrame(
                width = size,
                coverHeight = size,
                title = item.title,
                subtitle = item.subtitle,
                onClick = { onClick(index) },
                radius = 14.dp,
            ) {
                MusicArtwork(
                    url = item.coverUrl,
                    modifier = Modifier.fillMaxSize(),
                    cornerRadius = 14.dp,
                    iconSize = 34.dp,
                )
            }
        }
    }
}

/**
 * The artist-list card: a large dark card with a heading, a row of small square covers (songs, each with its name
 * and artist under it) and a row of round covers (artists), each row scrolling sideways.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HomeArtistListCard(
    title: String,
    avatarUrl: String?,
    artists: List<MusicRelatedArtist>,
    songs: List<Song>,
    onArtist: (MusicRelatedArtist) -> Unit,
    onSong: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(musicCorner(32.dp))
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = HomeSideInset)
            .clip(shape)
            .background(MusicPalette.surface)
            .padding(vertical = 18.dp)
    ) {
        Row(
            Modifier.padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (!avatarUrl.isNullOrBlank()) {
                MusicArtwork(
                    url = avatarUrl,
                    modifier = Modifier.size(40.dp),
                    cornerRadius = 20.dp,
                    iconSize = 18.dp,
                    artworkPx = 160,
                )
            }
            Text(
                text = title,
                color = MusicPalette.text,
                fontFamily = MusicDisplay,
                fontSize = 20.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.5).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (songs.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            LazyRow(
                contentPadding = PaddingValues(horizontal = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                itemsIndexed(items = songs, key = { index, song -> "song-${song.videoId}#$index" }) { index, song ->
                    val interaction = remember { MutableInteractionSource() }
                    val coverShape = RoundedCornerShape(musicCorner(18.dp))
                    Column(
                        Modifier
                            .width(80.dp)
                            .musicPressScale(interaction, 0.95f)
                            .semantics { role = Role.Button }
                            .combinedClickable(
                                interactionSource = interaction,
                                indication = LocalIndication.current,
                                onClick = { onSong(index) },
                            ),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            Modifier
                                .size(76.dp)
                                .clip(coverShape)
                                .homeFocusRing(coverShape)
                        ) {
                            MusicArtwork(
                                url = song.thumbnailUrl,
                                modifier = Modifier.fillMaxSize(),
                                cornerRadius = 18.dp,
                                iconSize = 24.dp,
                                artworkPx = 240,
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = song.title,
                            color = Color.White.copy(alpha = 0.88f),
                            fontSize = 12.sp,
                            lineHeight = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = song.artist.withoutChannelHandles(),
                            color = Color.White.copy(alpha = 0.55f),
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        LazyRow(
            contentPadding = PaddingValues(horizontal = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            itemsIndexed(items = artists, key = { _, artist -> "artist-${artist.browseId}" }) { _, artist ->
                val interaction = remember { MutableInteractionSource() }
                val openLabel = stringResource(Res.string.music_homex_open_artist, artist.name)
                Column(
                    Modifier
                        .width(80.dp)
                        .musicPressScale(interaction, 0.95f)
                        .semantics { role = Role.Button }
                        .homeFocusRing(RoundedCornerShape(musicCorner(16.dp)))
                        .combinedClickable(
                            interactionSource = interaction,
                            indication = LocalIndication.current,
                            onClickLabel = openLabel,
                            onClick = { onArtist(artist) },
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        Modifier
                            .size(76.dp)
                            .clip(RoundedCornerShape(50))
                    ) {
                        MusicArtwork(
                            url = artist.thumbnailUrl,
                            modifier = Modifier.fillMaxSize(),
                            cornerRadius = 38.dp,
                            iconSize = 26.dp,
                            artworkPx = 240,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = artist.name,
                        color = Color.White.copy(alpha = 0.7f),
                        fontSize = 12.sp,
                        lineHeight = 15.sp,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
