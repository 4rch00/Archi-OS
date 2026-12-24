package com.nuvio.app.music

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.music.engine.data.model.BrowseType
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** What the phone header shows under the title, worked out once by [rememberMusicDetailMeta]. */
internal data class MusicDetailMeta(
    /** The artist of an album, drawn in the accent colour; null on every other page. */
    val accentName: String?,
    /** The rest of the line: the page's own subtitle, without the accent name. */
    val subtitle: String,
    /** "9 songs · 33 min", or "" while nothing has loaded. */
    val stats: String,
    /** The album's artist id, when a song says so; lets the name open the artist page. */
    val accentArtistId: String?,
)

internal fun durationSeconds(text: String?): Int? {
    val parts = text?.trim()?.split(":") ?: return null
    if (parts.size !in 2..3) return null
    var total = 0
    for (part in parts) total = total * 60 + (part.trim().toIntOrNull() ?: return null)
    return total
}

/** The total length of [songs] in seconds, or null when any song does not say how long it is. */
internal fun totalSeconds(songs: List<com.nuvio.app.music.engine.data.model.Song>): Int? {
    if (songs.isEmpty()) return null
    var total = 0
    for (song in songs) total += durationSeconds(song.durationText) ?: return null
    return total
}

@Composable
internal fun rememberMusicDetailMeta(state: MusicDetailState): MusicDetailMeta {
    val songCount = state.songs.size
    val songsText = if (songCount == 1) {
        stringResource(Res.string.music_detail_song_one)
    } else {
        stringResource(Res.string.music_detail_song_many, songCount)
    }
    val minutes = totalSeconds(state.songs)?.let { (it + 30) / 60 }
    val durationText = when {
        minutes == null || minutes <= 0 -> null
        minutes < 60 -> stringResource(Res.string.music_detail_duration_min, minutes)
        else -> stringResource(Res.string.music_detail_duration_hm, minutes / 60, minutes % 60)
    }
    val stats = when {
        songCount == 0 -> ""
        durationText != null -> "$songsText · $durationText"
        else -> songsText
    }
    val subtitle = state.subtitle.withoutMusicServiceBrand()
    if (state.type != BrowseType.ALBUM || songCount == 0) {
        return MusicDetailMeta(null, subtitle, stats, null)
    }
    val parts = subtitle.split("•", "·").map { it.trim() }.filter { it.isNotBlank() }
    val songArtists = state.songs.map { it.artist.trim() }.filter { it.isNotBlank() }
    val artist = parts.firstOrNull { part -> songArtists.any { it.equals(part, ignoreCase = true) } }
        ?: songArtists.firstOrNull()
        ?: return MusicDetailMeta(null, subtitle, stats, null)
    val rest = parts.filterNot { it.equals(artist, ignoreCase = true) }.joinToString(" · ")
    val artistId = state.songs.firstOrNull { it.artist.trim().equals(artist, ignoreCase = true) }?.artistId
    return MusicDetailMeta(artist, rest, stats, artistId)
}

/**
 * The phone layout of an album, playlist or artist page: a centred cover (or a full-bleed
 * photo for an artist), a big title, and a row of round actions. A back button sits top left and a
 * More button top right. TVs keep the side-by-side header.
 *
 * [onSearch] is null on pages with nothing to search, which hides the search button.
 * [onArtistClick] is null when the album's artist cannot be opened, which leaves the name plain.
 * [moreWhenEmpty] keeps the More button on a page with no songs yet (an empty local playlist still
 * needs Rename and Delete).
 */
@Composable
internal fun MusicDetailHeaderPhone(
    state: MusicDetailState,
    meta: MusicDetailMeta,
    downloadActive: Boolean,
    downloadProgress: Float,
    allDownloaded: Boolean,
    onBack: () -> Unit,
    onPlay: () -> Unit,
    onDownload: () -> Unit,
    onShuffle: () -> Unit,
    onRadio: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onMore: () -> Unit,
    searchActive: Boolean = false,
    onSearch: (() -> Unit)? = null,
    onArtistClick: (() -> Unit)? = null,
    moreWhenEmpty: Boolean = false,
    /** The room the status bar takes when the page runs up behind it; 0 when the page sits below it. */
    statusInset: androidx.compose.ui.unit.Dp = 0.dp,
) {
    val isArtist = state.type == BrowseType.ARTIST
    val backLabel = stringResource(Res.string.action_back)
    val moreLabel = stringResource(Res.string.music_detail_more)
    val playLabel = stringResource(Res.string.action_play)
    val shuffleLabel = stringResource(Res.string.music_detail_shuffle)
    val radioLabel = stringResource(Res.string.music_detail_radio)
    val addLabel = stringResource(Res.string.music_detail_add_playlist)
    val searchLabel = stringResource(Res.string.music_detail_search_playlist)
    val downloadLabel = stringResource(
        if (allDownloaded) Res.string.music_detail_downloaded else Res.string.music_detail_download_all
    )
    val ready = !state.loading && state.songs.isNotEmpty()

    Column(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth()) {
            if (isArtist) {
                // sideways the screen is short: the photo is kept to a little over half of it
                val photoHeight = minOf(350.dp, (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.62f).dp)
                Box(Modifier.fillMaxWidth().height(photoHeight + statusInset)) {
                    // the photo runs to the very top of the screen and dissolves into the page at the bottom, so
                    // there is no edge where it stops
                    Box(Modifier.fillMaxSize().musicEdgeFade(bottom = 120.dp)) {
                        MusicArtwork(
                            url = state.thumbnailUrl,
                            modifier = Modifier.fillMaxSize(),
                            cornerRadius = 0.dp,
                            iconSize = 56.dp,
                            artworkPx = 1080,
                        )
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        0f to Color(0x80000000),
                                        0.22f to Color(0x1A000000),
                                        0.45f to Color.Transparent,
                                        0.78f to Color(0x99000000),
                                        1f to Color.Black,
                                    )
                                )
                        )
                    }
                    PageTitle(
                        state = state,
                        meta = meta,
                        onArtistClick = onArtistClick,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(start = 20.dp, end = 20.dp, bottom = 14.dp),
                    )
                }
            } else {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 72.dp + statusInset, bottom = 20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    MusicArtwork(
                        url = state.thumbnailUrl,
                        modifier = Modifier
                            .size(196.dp)
                            .shadow(elevation = 24.dp, shape = RoundedCornerShape(musicCorner(28.dp))),
                        cornerRadius = 28.dp,
                        iconSize = 48.dp,
                        artworkPx = 800,
                    )
                }
            }
            Box(
                Modifier
                    .padding(start = 14.dp, top = 12.dp + statusInset)
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(Color(0x990A0A0C))
                    .semantics {
                        role = Role.Button
                        contentDescription = backLabel
                    }
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = null,
                    tint = MusicPalette.text,
                    modifier = Modifier.size(22.dp)
                )
            }
            if (ready || (moreWhenEmpty && !state.loading)) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(end = 14.dp, top = 12.dp + statusInset)
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Color(0x990A0A0C))
                        .semantics {
                            role = Role.Button
                            contentDescription = moreLabel
                        }
                        .clickable(onClick = onMore),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.MoreHoriz,
                        contentDescription = null,
                        tint = MusicPalette.text,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }
        if (!isArtist) {
            PageTitle(
                state = state,
                meta = meta,
                onArtistClick = onArtistClick,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
        }
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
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
                    fontWeight = FontWeight.Bold
                )
            }
            DetailRoundButton(
                icon = Icons.Default.Shuffle,
                label = shuffleLabel,
                enabled = ready,
                onClick = onShuffle
            )
            if ((isArtist || state.type == BrowseType.ALBUM) &&
                !state.loading && state.browseId.isNotBlank() && !state.browseId.startsWith("account:")
            ) {
                DetailSaveButton(state)
            }
            if (isArtist) {
                // The artist page names the radio, as the design does.
                DetailLabelPill(
                    icon = Icons.Default.Radio,
                    label = radioLabel,
                    enabled = ready,
                    onClick = onRadio
                )
            } else {
                DetailRoundButton(
                    icon = Icons.Default.Radio,
                    label = radioLabel,
                    enabled = ready,
                    onClick = onRadio
                )
            }
            if (onSearch != null) {
                DetailRoundButton(
                    icon = Icons.Default.Search,
                    label = searchLabel,
                    enabled = ready,
                    selected = searchActive,
                    tint = if (searchActive) MusicPalette.accent else MusicPalette.text,
                    onClick = onSearch
                )
            }
            DetailRoundButton(
                icon = Icons.Default.PlaylistAdd,
                label = addLabel,
                enabled = ready,
                onClick = onAddToPlaylist
            )
            DetailRoundButton(
                icon = if (allDownloaded) Icons.Default.DownloadDone else Icons.Default.Download,
                label = downloadLabel,
                enabled = ready,
                tint = if (allDownloaded) MusicPalette.accent else MusicPalette.text,
                progress = if (downloadActive) downloadProgress else null,
                onClick = onDownload
            )
        }
    }
}

/** Follow on an artist's page, Save on an album's: it goes in the Library, and on the YouTube account when that is on. */
@Composable
private fun DetailSaveButton(state: MusicDetailState) {
    val albums by MusicSaved.albums.collectAsState()
    val artists by MusicSaved.artists.collectAsState()
    val haptics = rememberMusicHaptics()
    if (state.type == BrowseType.ARTIST) {
        val on = artists.any { it.browseId == state.browseId }
        DetailLabelPill(
            icon = if (on) Icons.Default.Check else Icons.Default.Add,
            label = stringResource(if (on) Res.string.music_artist_following else Res.string.music_artist_follow),
            onClick = {
                haptics.play(MusicHapticCue.TAP)
                MusicSaved.toggleArtist(state.browseId, state.title, state.thumbnailUrl)
            }
        )
    } else {
        val on = albums.any { it.browseId == state.browseId }
        DetailRoundButton(
            icon = if (on) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
            label = stringResource(if (on) Res.string.music_album_saved else Res.string.music_album_save),
            selected = on,
            tint = if (on) MusicPalette.accent else MusicPalette.text,
            onClick = {
                haptics.play(MusicHapticCue.TAP)
                MusicSaved.toggleAlbum(state.browseId, state.title, state.subtitle, state.thumbnailUrl)
            }
        )
    }
}

/** A 44 dp round action with an icon and no text; [progress] fills it from the left while a download runs. */
@Composable
private fun DetailRoundButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    selected: Boolean = false,
    tint: Color = MusicPalette.text,
    progress: Float? = null,
) {
    Box(
        Modifier
            .size(44.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(CircleShape)
            .background(if (selected) Color(0x4DFFFFFF) else Color(0x33FFFFFF))
            .semantics {
                role = Role.Button
                contentDescription = label
                this.selected = selected
            }
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (progress != null) {
            Box(Modifier.matchParentSize().clip(CircleShape)) {
                Box(
                    Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(progress.coerceIn(0f, 1f))
                        .background(MusicPalette.accent.copy(alpha = 0.45f))
                )
            }
        }
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
    }
}

/** A 44 dp pill with an icon and a word, for the one action the design spells out. */
@Composable
private fun DetailLabelPill(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    Row(
        Modifier
            .height(44.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(CircleShape)
            .background(Color(0x33FFFFFF))
            .semantics {
                role = Role.Button
                contentDescription = label
            }
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(icon, contentDescription = null, tint = MusicPalette.text, modifier = Modifier.size(20.dp))
        Text(
            text = label,
            color = MusicPalette.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun PageTitle(
    state: MusicDetailState,
    meta: MusicDetailMeta,
    onArtistClick: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    val isArtist = state.type == BrowseType.ARTIST
    val isAlbum = state.type == BrowseType.ALBUM && meta.accentName != null
    Column(modifier) {
        Text(
            text = state.title,
            color = MusicPalette.text,
            fontFamily = MusicDisplay,
            // Artist and playlist titles run at the mockup's 40 px; album titles at 32 px.
            fontSize = if (isArtist || state.type == BrowseType.PLAYLIST) 40.sp else 32.sp,
            lineHeight = if (isArtist || state.type == BrowseType.PLAYLIST) 42.sp else 34.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-1.2).sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (isAlbum) {
            // Album: the artist in the accent colour (it opens the artist page), then the rest of the
            // line, then a dim line with the song count and length.
            val artist = meta.accentName.orEmpty()
            val openLabel = stringResource(Res.string.music_detail_open_artist, artist)
            Row(
                Modifier.padding(top = 3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier
                        .weight(1f, fill = false)
                        .then(
                            if (onArtistClick != null) {
                                Modifier
                                    .heightIn(min = 44.dp)
                                    .semantics {
                                        role = Role.Button
                                        contentDescription = openLabel
                                    }
                                    .clickable(onClick = onArtistClick)
                            } else {
                                Modifier
                            }
                        ),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Text(
                        text = artist,
                        color = MusicPalette.accent,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (meta.subtitle.isNotBlank()) {
                    Text(
                        text = " · ${meta.subtitle}",
                        color = MusicPalette.textSecondary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (meta.stats.isNotBlank()) {
                Text(
                    text = meta.stats,
                    color = MusicPalette.textMuted,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(top = if (onArtistClick != null) 0.dp else 4.dp)
                )
            }
        } else {
            val line = buildString {
                if (meta.subtitle.isNotBlank()) append(meta.subtitle)
                if (meta.stats.isNotBlank()) {
                    if (isNotEmpty()) append(" · ")
                    append(meta.stats)
                }
            }
            if (line.isNotBlank()) {
                Text(
                    text = line,
                    color = MusicPalette.textSecondary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 3.dp)
                )
            }
        }
    }
}
