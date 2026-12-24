package com.nuvio.app.music

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.music.engine.data.model.Song
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** m:ss for the playback clock on the party now-playing card. */
internal fun formatPartyTime(ms: Long): String {
    val seconds = ms.coerceAtLeast(0L) / 1000L
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}

/** The idle hero: a flat charcoal card with a soft accent glow and the party mark in the middle. */
@Composable
internal fun PartyHeroCard(modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(184.dp)
            .clip(RoundedCornerShape(musicCorner(28.dp)))
            .background(MusicPalette.surface)
            .background(
                Brush.radialGradient(
                    colors = listOf(MusicPalette.accentSoft, Color.Transparent),
                    radius = 420f
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier
                .size(84.dp)
                .clip(RoundedCornerShape(musicCorner(28.dp)))
                .background(MusicPalette.surfaceRaised),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Default.Groups,
                contentDescription = null,
                tint = MusicPalette.accent,
                modifier = Modifier.size(40.dp)
            )
        }
    }
}

/** A small status pill: teal for live, amber for offline or locked. */
@Composable
internal fun PartyTag(label: String, live: Boolean, modifier: Modifier = Modifier) {
    val ink = if (live) MusicPalette.accentTeal else SrcWarnText
    Row(
        modifier
            .clip(CircleShape)
            .background(if (live) MusicPalette.accentTeal.copy(alpha = 0.16f) else SrcWarnFill)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(ink)
        )
        Text(
            text = label,
            color = ink,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

/** The invite address in the same monospace box the Music pages use for codes and paths. */
@Composable
internal fun PartyAddressChip(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(musicCorner(12.dp)))
            .background(Color(0xFF0C0C0F))
            .padding(horizontal = 9.dp, vertical = 7.dp),
        color = MusicPalette.text.copy(alpha = 0.88f),
        fontFamily = FontFamily.Monospace,
        fontSize = 12.sp,
        lineHeight = 16.sp
    )
}

/** A thin progress line: white track, accent fill. */
@Composable
internal fun PartyProgress(progress: Float, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(4.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.14f))
    ) {
        Box(
            Modifier
                .fillMaxWidth(progress)
                .height(4.dp)
                .background(MusicPalette.accent)
        )
    }
}

/** The now-playing card: cover, state, title, artist, who added it, then the progress and clock. */
@Composable
internal fun PartyNowPlayingCard(
    song: Song?,
    isPlaying: Boolean,
    positionMs: Long,
    durationMs: Long,
    addedBy: String?,
    modifier: Modifier = Modifier
) {
    val progress = if (durationMs > 0L) {
        (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
    } else {
        0f
    }
    val kicker = when {
        song == null -> stringResource(Res.string.music_src_party_waiting)
        isPlaying -> stringResource(Res.string.music_ui_now_playing)
        else -> stringResource(Res.string.music_src_party_paused)
    }
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(musicCorner(20.dp)))
            .background(MusicPalette.surface)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            MusicArtwork(
                url = song?.thumbnailUrl,
                modifier = Modifier.size(64.dp),
                cornerRadius = 16.dp,
                iconSize = 26.dp,
                artworkPx = 320
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = kicker.uppercase(),
                    color = if (song == null) MusicPalette.textMuted else MusicPalette.accentTeal,
                    fontSize = 11.sp,
                    letterSpacing = 0.9.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = song?.title ?: stringResource(Res.string.music_ui_waiting_for_the_first_song_2),
                    color = MusicPalette.text,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.4).sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = song?.artist
                        ?: stringResource(Res.string.music_ui_the_queue_starts_when_a_guest_adds_something),
                    color = MusicPalette.textSecondary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (addedBy != null) {
                    Text(
                        text = stringResource(Res.string.music_src_party_added_by, addedBy),
                        color = MusicPalette.textMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        if (song != null) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PartyProgress(progress = progress)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        text = formatPartyTime(positionMs),
                        color = MusicPalette.textMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (durationMs > 0L) {
                        Text(
                            text = formatPartyTime(durationMs),
                            color = MusicPalette.textMuted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}
