package com.nuvio.app.music

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.app.music.engine.data.model.Song
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.music_hero_about_song
import nuvio.composeapp.generated.resources.music_hero_done
import nuvio.composeapp.generated.resources.music_hero_source
import nuvio.composeapp.generated.resources.music_hero_stream_info
import nuvio.composeapp.generated.resources.music_hero_view
import org.jetbrains.compose.resources.stringResource

/**
 * What tapping the player's picture opens: the song at the top, a few lines about it when its Wikipedia article has
 * them, then the artist, the album, the song's details and its stream. Choosing one closes the sheet and then goes
 * there, so coming back lands on the player.
 */
@Composable
internal fun NpHeroMenuSheet(
    song: Song,
    onViewArtist: (() -> Unit)?,
    onViewAlbum: (() -> Unit)?,
    onAbout: () -> Unit,
    onStreamInfo: () -> Unit,
    onDismiss: () -> Unit,
) {
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    var blurb by remember(song.videoId) { mutableStateOf<SongBlurb?>(null) }
    LaunchedEffect(song.videoId) { blurb = MusicSongBlurbLookup.find(song) }
    // the artist's own picture on the row that opens them, once it is found
    var artistPhoto by remember(song.videoId) { mutableStateOf(MusicArtistPhotos.cached(song.artistId)) }
    LaunchedEffect(song.videoId) { if (artistPhoto == null) artistPhoto = MusicArtistPhotos.find(song) }
    val card = Color.White.copy(alpha = 0.07f)

    NpSheetHost(onDismiss = {
        onDismiss()
        pending?.invoke()
    }) { close ->
        fun go(action: () -> Unit) {
            pending = action
            close()
        }
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                HeroCover(song.thumbnailUrl, 58.dp, 14.dp)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = song.title,
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = song.artist.withoutChannelHandles(),
                        color = Color.White.copy(alpha = 0.6f),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            blurb?.let { found ->
                Spacer(Modifier.height(16.dp))
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(card)
                        .padding(horizontal = 18.dp, vertical = 16.dp)
                ) {
                    Text(
                        text = found.text,
                        color = Color.White.copy(alpha = 0.94f),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 20.sp,
                    )
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = stringResource(Res.string.music_hero_source, found.source),
                        color = Color.White.copy(alpha = 0.5f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.End,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (onViewArtist != null) {
                    HeroRow(
                        title = stringResource(Res.string.music_hero_view, song.artist),
                        card = card,
                        leading = {
                            val photo = artistPhoto
                            if (photo != null) {
                                HeroCover(photo, 38.dp, 19.dp)
                            } else {
                                HeroBadge(Icons.Default.Person, light = false)
                            }
                        },
                    ) { go(onViewArtist) }
                }
                if (onViewAlbum != null) {
                    val album = song.albumName?.takeIf { it.isNotBlank() } ?: song.title
                    HeroRow(
                        title = stringResource(Res.string.music_hero_view, album),
                        card = card,
                        leading = { HeroCover(song.thumbnailUrl, 38.dp, 10.dp) },
                    ) { go(onViewAlbum) }
                }
                HeroRow(
                    title = stringResource(Res.string.music_hero_about_song),
                    card = card,
                    leading = { HeroBadge(Icons.Default.Info, light = true) },
                ) { go(onAbout) }
                HeroRow(
                    title = stringResource(Res.string.music_hero_stream_info),
                    card = card,
                    leading = { HeroBadge(Icons.Default.GraphicEq, light = true) },
                ) { go(onStreamInfo) }
            }
            Spacer(Modifier.height(18.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .background(Color.White.copy(alpha = 0.14f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = close
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(Res.string.music_hero_done),
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun HeroRow(
    title: String,
    card: Color,
    leading: @Composable () -> Unit,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(card)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        leading()
        Spacer(Modifier.width(14.dp))
        Text(
            text = title,
            color = Color.White,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun HeroCover(url: String?, size: androidx.compose.ui.unit.Dp, corner: androidx.compose.ui.unit.Dp) {
    AsyncImage(
        model = url,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(corner))
            .background(Color.White.copy(alpha = 0.08f))
    )
}

@Composable
private fun HeroBadge(icon: ImageVector, light: Boolean) {
    Box(
        Modifier
            .size(38.dp)
            .clip(RoundedCornerShape(if (light) 10.dp else 19.dp))
            .background(if (light) Color(0xFFE9E9EC) else Color.White.copy(alpha = 0.12f)),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (light) Color(0xFF1B1B1F) else Color.White,
            modifier = Modifier.size(22.dp)
        )
    }
}
