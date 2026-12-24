package com.nuvio.app.music

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.music.engine.data.model.Song
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/**
 * The full "Recently played" page opened from Home: a back button, a 32 sp title, Play and Shuffle,
 * then every remembered song, newest first. [songs] is the stored history as it is kept (newest
 * first); the history carries no play times, so the list is not split into days.
 *
 * The page draws its own black background and keeps clear of the system bars, and the system Back
 * gesture calls [onBack].
 */
@Composable
internal fun MusicRecentlyPlayedScreen(
    songs: List<Song>,
    onBack: () -> Unit,
    onPlay: (List<Song>, Int) -> Unit,
    modifier: Modifier = Modifier,
    /** When each song was last played (milliseconds, parallel to [songs]); 0 or missing means unknown. */
    playedAt: List<Long> = emptyList(),
) {
    val playback by MusicPlayer.state.collectAsState()
    val groups = remember(songs, playedAt) { recentsDayGroups(songs.size, playedAt, System.currentTimeMillis()) }
    val currentId = playback.song?.videoId
    val isPlaying = playback.isPlaying
    val title = stringResource(Res.string.music_home_row_recents)
    val listDescription = stringResource(Res.string.music_recents_list_description)

    BackHandler(onBack = onBack)

    Box(
        modifier
            .fillMaxSize()
            .background(MusicPalette.background)
            .songWash(playback.song?.thumbnailUrl)
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        LazyColumn(
            Modifier
                .fillMaxSize()
                .semantics { contentDescription = listDescription },
            contentPadding = PaddingValues(top = 6.dp, bottom = 24.dp + LocalMusicListBottomInset.current),
        ) {
            item(key = "recents-top") {
                RecentsTopBar(title = title, onBack = onBack)
            }
            if (songs.isEmpty()) {
                item(key = "recents-empty") {
                    Text(
                        text = stringResource(Res.string.music_recents_empty),
                        color = MusicPalette.textSecondary,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        modifier = Modifier.padding(horizontal = 22.dp, vertical = 20.dp)
                    )
                }
            } else {
                item(key = "recents-actions") {
                    Row(
                        Modifier.padding(start = 22.dp, end = 22.dp, top = 12.dp, bottom = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        RecentsPill(
                            label = stringResource(Res.string.action_play),
                            icon = Icons.Default.PlayArrow,
                            main = true,
                            onClick = { onPlay(songs, 0) }
                        )
                        RecentsPill(
                            label = stringResource(Res.string.music_lib_shuffle),
                            icon = Icons.Default.Shuffle,
                            main = false,
                            onClick = { onPlay(songs.shuffled(), 0) }
                        )
                    }
                }
                itemsIndexed(
                    items = songs,
                    key = { index, song -> "recent-$index-${song.videoId}" }
                ) { index, song ->
                    val current = currentId == song.videoId
                    val group = groups.getOrNull(index)
                    if (group != null && group != groups.getOrNull(index - 1)) {
                        Text(
                            text = stringResource(
                                when (group) {
                                    RecentsDay.TODAY -> Res.string.music_recents_today
                                    RecentsDay.YESTERDAY -> Res.string.music_recents_yesterday
                                    RecentsDay.EARLIER -> Res.string.music_recents_earlier
                                }
                            ).uppercase(),
                            color = MusicPalette.textSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp,
                            modifier = Modifier
                                .padding(start = 22.dp, end = 22.dp, top = 18.dp, bottom = 4.dp)
                                .semantics { heading() }
                        )
                    }
                    MusicFlatSongRow(
                        song = song,
                        isCurrent = current,
                        isPlaying = isPlaying && current,
                        onClick = { onPlay(songs, index) },
                    )
                }
            }
        }
    }
}

/** The back button and the big title, as at the top of the design's Songs page. */
@Composable
private fun RecentsTopBar(title: String, onBack: () -> Unit) {
    val backLabel = stringResource(Res.string.action_back)
    val interaction = remember { MutableInteractionSource() }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            Modifier
                .size(44.dp)
                .musicPressScale(interaction, 0.95f)
                .clip(CircleShape)
                .background(Color(0xD9282830))
                .semantics {
                    role = Role.Button
                    contentDescription = backLabel
                }
                .clickable(
                    interactionSource = interaction,
                    indication = LocalIndication.current,
                    onClick = onBack
                ),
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
            lineHeight = 33.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-1.44).sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .semantics { heading() }
        )
    }
}

/** A 44 dp pill: white for the main action, charcoal for the rest. */
@Composable
private fun RecentsPill(
    label: String,
    icon: ImageVector,
    main: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        Modifier
            .height(44.dp)
            .musicPressScale(interaction, 0.95f)
            .clip(CircleShape)
            .background(if (main) Color.White else Color(0xFF26262A))
            .semantics { role = Role.Button }
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                onClick = onClick
            )
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (main) Color.Black else MusicPalette.text,
            modifier = Modifier.size(19.dp)
        )
        Text(
            text = label,
            color = if (main) Color.Black else MusicPalette.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}

/**
 * One flat song row from the design: a 50 dp cover with 12 dp corners, a bold title and a muted
 * artist line. The playing song gets the accent colour, a soft wash and the equaliser mark (still
 * when paused, or when animation is off).
 */
@Composable
internal fun MusicFlatSongRow(
    song: Song,
    isCurrent: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(musicCorner(14.dp))
    val playingLabel = stringResource(Res.string.music_recents_row_playing)
    val pausedLabel = stringResource(Res.string.music_recents_row_paused)
    val animate = LocalMotionScale.current > 0f
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(shape)
            .background(
                when {
                    focused -> Brush.horizontalGradient(
                        listOf(MusicPalette.surfaceFocused, MusicPalette.surfaceFocused)
                    )
                    isCurrent -> Brush.horizontalGradient(
                        listOf(MusicPalette.accent.copy(alpha = 0.22f), Color.Transparent)
                    )
                    else -> Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
                }
            )
            .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent, shape)
            .onFocusChanged { focused = it.isFocused }
            .semantics {
                role = Role.Button
                if (isCurrent) stateDescription = if (isPlaying) playingLabel else pausedLabel
            }
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(13.dp)
    ) {
        MusicArtwork(
            url = song.thumbnailUrl,
            modifier = Modifier.size(50.dp),
            cornerRadius = 12.dp,
            iconSize = 22.dp
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = song.title,
                color = if (isCurrent) MusicPalette.accent else MusicPalette.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = song.artist.withoutMusicServiceBrand().withoutChannelHandles(),
                color = Color.White.copy(alpha = 0.55f),
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (isCurrent) {
            if (isPlaying && animate) {
                MusicPlayingIndicator(playing = true)
            } else {
                Icon(
                    Icons.Default.GraphicEq,
                    contentDescription = null,
                    tint = if (isPlaying) MusicPalette.accent else MusicPalette.textMuted,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

internal enum class RecentsDay { TODAY, YESTERDAY, EARLIER }

/**
 * Which day group each song falls in, from the times it was played. Returns an empty list when no time is
 * known (so the page shows one plain list); songs with an unknown time land in Earlier.
 */
internal fun recentsDayGroups(count: Int, playedAt: List<Long>, now: Long): List<RecentsDay> {
    if (count == 0 || playedAt.none { it > 0L }) return emptyList()
    fun dayNumber(time: Long): Long {
        val zone = java.util.TimeZone.getDefault()
        return Math.floorDiv(time + zone.getOffset(time), 86_400_000L)
    }
    val today = dayNumber(now)
    return List(count) { index ->
        val time = playedAt.getOrNull(index) ?: 0L
        when {
            time <= 0L -> RecentsDay.EARLIER
            dayNumber(time) >= today -> RecentsDay.TODAY
            dayNumber(time) == today - 1 -> RecentsDay.YESTERDAY
            else -> RecentsDay.EARLIER
        }
    }
}
