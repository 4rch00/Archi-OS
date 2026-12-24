package com.nuvio.app.music

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/**
 * Everything the listener asked never to hear recommended, with a way to take each one back.
 * Songs skipped early are also kept out of recommendations for a while, but those are automatic
 * and not listed here.
 */
@Composable
internal fun BlockedSettingsPage() {
    val context = LocalContext.current
    LaunchedEffect(Unit) { MusicTasteSignals.init(context) }
    // Reading the revision makes this redraw when a row is removed.
    val revision by MusicTasteSignals.revision.collectAsState()
    val songs = remember(revision) { MusicTasteSignals.dontRecommendSongs() }
    val artists = remember(revision) { MusicTasteSignals.dontRecommendArtists() }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = stringResource(Res.string.music_blocked_intro),
            color = MusicPalette.textSecondary,
            fontSize = 14.sp,
            lineHeight = 20.sp
        )
        Spacer(Modifier.height(4.dp))
        if (songs.isEmpty() && artists.isEmpty()) {
            MusicStateCard(
                icon = Icons.Filled.MusicNote,
                title = stringResource(Res.string.music_states_blocked_empty_title),
                body = stringResource(Res.string.music_states_blocked_empty_body),
            )
        } else {
            // One flat group: artists first, then songs, with a hairline between rows.
            val total = artists.size + songs.size
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(musicCorner(24.dp)))
                    .background(MusicPalette.surface)
            ) {
                artists.forEachIndexed { index, artist ->
                    BlockedRow(
                        icon = Icons.Filled.Person,
                        title = artist.name,
                        detail = stringResource(Res.string.music_blocked_artist),
                        onUnblock = { MusicTasteSignals.removeDontRecommendArtist(artist.name) }
                    )
                    if (index < total - 1) GroupDivider()
                }
                songs.forEachIndexed { index, song ->
                    BlockedRow(
                        icon = Icons.Filled.MusicNote,
                        title = song.title,
                        detail = song.artist.withoutChannelHandles(),
                        onUnblock = { MusicTasteSignals.removeDontRecommendSong(song.videoId) }
                    )
                    if (artists.size + index < total - 1) GroupDivider()
                }
            }
        }
    }
}

@Composable
private fun GroupDivider() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(start = 66.dp)
            .height(1.dp)
            .background(Color.White.copy(alpha = 0.07f))
    )
}

@Composable
private fun BlockedRow(icon: ImageVector, title: String, detail: String, onUnblock: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(musicCorner(12.dp)))
                .background(MusicPalette.surfaceRaised),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MusicPalette.text,
                modifier = Modifier.size(20.dp)
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = MusicPalette.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (detail.isNotBlank()) {
                Text(
                    text = detail,
                    color = MusicPalette.textSecondary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        MusicStatePill(
            label = stringResource(Res.string.music_blocked_unblock),
            onClick = onUnblock,
        )
    }
}
