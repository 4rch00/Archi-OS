package com.nuvio.app.music

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.app.music.engine.data.YtMusicRepository
import com.nuvio.app.music.engine.data.model.SearchFilter
import com.nuvio.app.music.engine.data.model.SearchResult
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.music.engine.data.sources.TrackMatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_retry
import nuvio.composeapp.generated.resources.music_more_info
import nuvio.composeapp.generated.resources.music_ui_album
import nuvio.composeapp.generated.resources.music_ui_artist
import nuvio.composeapp.generated.resources.music_ui_catalogue_track
import nuvio.composeapp.generated.resources.music_ui_duration
import nuvio.composeapp.generated.resources.music_ui_format
import nuvio.composeapp.generated.resources.music_ui_not_liked
import nuvio.composeapp.generated.resources.music_ui_single
import nuvio.composeapp.generated.resources.music_ui_streaming
import nuvio.composeapp.generated.resources.music_ui_unknown_artist
import nuvio.composeapp.generated.resources.music_ui_video_upload
import nuvio.composeapp.generated.resources.music_videomode_quality
import nuvio.composeapp.generated.resources.music_videomode_quality_in_use
import nuvio.composeapp.generated.resources.music_video_info_stream
import nuvio.composeapp.generated.resources.music_video_pick_empty
import nuvio.composeapp.generated.resources.music_video_pick_error
import nuvio.composeapp.generated.resources.music_video_pick_searching
import nuvio.composeapp.generated.resources.music_video_pick_title
import nuvio.composeapp.generated.resources.music_video_stream_adaptive
import nuvio.composeapp.generated.resources.music_video_stream_none
import nuvio.composeapp.generated.resources.music_video_stream_single
import nuvio.composeapp.generated.resources.music_video_stream_streamed
import nuvio.composeapp.generated.resources.profile_insights_stat_library
import nuvio.composeapp.generated.resources.stream_info_source
import nuvio.composeapp.generated.resources.youtube_ui_liked
import org.jetbrains.compose.resources.stringResource

// ---- pure logic (unit tested) ----

/** How the picture reaches the player, read from the stream's mime type. */
internal enum class VideoStreamKind { ADAPTIVE, STREAMED, SINGLE_FILE, UNKNOWN }

/** Adaptive is the local DASH manifest or a YouTube DASH link; streamed is HLS; anything else is one file. */
internal fun videoStreamKindOf(mimeType: String?): VideoStreamKind {
    val mime = mimeType.orEmpty().trim()
    return when {
        mime.isEmpty() -> VideoStreamKind.UNKNOWN
        mime.equals("application/dash+xml", ignoreCase = true) -> VideoStreamKind.ADAPTIVE
        mime.equals("application/x-mpegURL", ignoreCase = true) -> VideoStreamKind.STREAMED
        else -> VideoStreamKind.SINGLE_FILE
    }
}

/** One music video the picker offers. */
internal data class VideoPickCandidate(
    val videoId: String,
    val title: String,
    val channel: String,
    val durationText: String?,
    val thumbnailUrl: String?,
    val isCurrent: Boolean,
)

private val VideoIdShape = Regex("[A-Za-z0-9_-]{11}")

/**
 * The videos a search turned up, as picker rows: only tracks (not albums, artists or playlists), only real video
 * ids, each once, in the order search gave them. [currentVideoId] is marked, not removed.
 */
internal fun videoPickCandidates(rows: List<SearchResult>, currentVideoId: String?): List<VideoPickCandidate> =
    rows
        .mapNotNull { row ->
            when (row) {
                is SearchResult.Track -> row.song
                is SearchResult.TopTrack -> row.song
                is SearchResult.Browse -> null
            }
        }
        .filter { VideoIdShape.matches(it.videoId) }
        .distinctBy { it.videoId }
        .map { song ->
            VideoPickCandidate(
                videoId = song.videoId,
                title = song.title,
                channel = song.artist,
                durationText = song.durationText?.takeIf { it.isNotBlank() },
                thumbnailUrl = song.thumbnailUrl,
                isCurrent = song.videoId == currentVideoId,
            )
        }

/**
 * The text the picker searches for: the first query the track matcher would ask a source for, which is the title
 * without its packaging and the primary artist, or the plain title and artist when the matcher has nothing.
 */
internal fun videoPickQuery(song: Song): String =
    TrackMatcher.queries(TrackMatcher.targetOf(song)).firstOrNull()
        ?: listOf(song.title, song.artist).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")

// ---- song info ----

/**
 * The song's details over the video: the same fields as the Now Playing song info, the song's about and credits from
 * the song-info modules, and how the picture is coming in. Draws in the sheet frame; call it inside the video mode's
 * dialog, as the video menu does.
 */
@Composable
internal fun VideoSongInfoSheet(song: Song, onDismiss: () -> Unit) {
    val liked by MusicLibrary.liked.collectAsState()
    val ink = rememberSheetChrome().ink
    val unknownArtist = stringResource(Res.string.music_ui_unknown_artist)
    val single = stringResource(Res.string.music_ui_single)
    val isLiked = MusicLibrary.isLiked(song.videoId, liked)
    val stream = MusicStreamResolver.activeStream(song.videoId)
    val kindLabel = when (videoStreamKindOf(stream?.mimeType)) {
        VideoStreamKind.ADAPTIVE -> stringResource(Res.string.music_video_stream_adaptive)
        VideoStreamKind.STREAMED -> stringResource(Res.string.music_video_stream_streamed)
        VideoStreamKind.SINGLE_FILE -> stringResource(Res.string.music_video_stream_single)
        VideoStreamKind.UNKNOWN -> stringResource(Res.string.music_video_stream_none)
    }
    val songFields = listOf(
        stringResource(Res.string.music_ui_artist) to song.artist.ifBlank { unknownArtist },
        stringResource(Res.string.music_ui_album) to (song.albumName?.takeIf { it.isNotBlank() } ?: single),
        stringResource(Res.string.music_ui_duration) to (song.durationText?.takeIf { it.isNotBlank() } ?: "—"),
        stringResource(Res.string.music_ui_format) to if (song.isVideo) {
            stringResource(Res.string.music_ui_video_upload)
        } else {
            stringResource(Res.string.music_ui_catalogue_track)
        },
        stringResource(Res.string.profile_insights_stat_library) to if (isLiked) {
            stringResource(Res.string.youtube_ui_liked)
        } else {
            stringResource(Res.string.music_ui_not_liked)
        },
    )
    val pictureFields = listOf(
        stringResource(Res.string.music_video_info_stream) to kindLabel,
        stringResource(Res.string.stream_info_source) to (stream?.sourceName?.takeIf { it.isNotBlank() }
            ?: stringResource(Res.string.music_ui_streaming)),
    )

    NpSheetHost(onDismiss = onDismiss) { _ ->
        NpSheetHeader(
            title = stringResource(Res.string.music_more_info),
            subtitle = listOfNotNull(song.title, song.artist).joinToString(" · "),
        )
        Spacer(Modifier.height(14.dp))
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            InfoFieldGrid(songFields, ink)
            MusicModuleSongInfoSection(song)
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                InfoSectionLabel(stringResource(Res.string.music_videomode_quality), ink)
                InfoFieldGrid(pictureFields, ink)
            }
        }
    }
}

/** Label and value pairs in two columns, the way the Now Playing song info lays them out. */
@Composable
private fun InfoFieldGrid(fields: List<Pair<String, String>>, ink: Color) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        fields.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                pair.forEach { (label, value) ->
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = label.uppercase(),
                            color = ink.copy(alpha = 0.52f),
                            fontSize = 10.sp,
                            letterSpacing = 1.1.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = value,
                            color = ink.copy(alpha = 0.92f),
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InfoSectionLabel(text: String, ink: Color) {
    Text(
        text = text,
        color = ink.copy(alpha = 0.6f),
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
    )
}

// ---- alternate video picker ----

private sealed interface VideoPickState {
    object Loading : VideoPickState
    object Failed : VideoPickState
    class Ready(val rows: List<SearchResult>) : VideoPickState
}

/**
 * Lists other music videos of [song], searched through the music search and off the main thread. The row that is
 * [currentVideoId] is marked "In use" and picking it only closes the sheet. A picked video is handed to [onPick]
 * and the sheet closes. Shows a loading ring while searching, a note when nothing turns up, and a retry when the
 * search fails. Call it inside the video mode's dialog, as the video menu does.
 */
@Composable
internal fun VideoPickerSheet(
    song: Song,
    currentVideoId: String?,
    onPick: (videoId: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var attempt by remember(song.videoId) { mutableIntStateOf(0) }
    var state by remember(song.videoId) { mutableStateOf<VideoPickState>(VideoPickState.Loading) }
    LaunchedEffect(song.videoId, attempt) {
        state = VideoPickState.Loading
        state = try {
            val rows = withContext(Dispatchers.IO) {
                YtMusicRepository.search(videoPickQuery(song), SearchFilter.VIDEOS).getOrThrow()
            }
            VideoPickState.Ready(rows)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            VideoPickState.Failed
        }
    }

    NpSheetHost(onDismiss = onDismiss) { close ->
        NpSheetHeader(
            title = stringResource(Res.string.music_video_pick_title),
            subtitle = listOfNotNull(song.title, song.artist).joinToString(" · "),
        )
        Spacer(Modifier.height(14.dp))
        when (val now = state) {
            VideoPickState.Loading -> PickerNote(
                text = stringResource(Res.string.music_video_pick_searching),
                showRing = true,
            )
            VideoPickState.Failed -> {
                PickerNote(text = stringResource(Res.string.music_video_pick_error))
                RetryPill(label = stringResource(Res.string.action_retry)) { attempt += 1 }
            }
            is VideoPickState.Ready -> {
                val candidates = remember(now.rows, currentVideoId) {
                    videoPickCandidates(now.rows, currentVideoId)
                }
                if (candidates.isEmpty()) {
                    PickerNote(text = stringResource(Res.string.music_video_pick_empty))
                } else {
                    Column(
                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        candidates.forEach { candidate ->
                            VideoPickRow(candidate) {
                                if (!candidate.isCurrent) onPick(candidate.videoId)
                                close()
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PickerNote(text: String, showRing: Boolean = false) {
    val ink = rememberSheetChrome().ink
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showRing) {
            VideoLoadingRing(visible = true)
            Spacer(Modifier.width(12.dp))
        }
        Text(
            text = text,
            color = ink.copy(alpha = 0.7f),
            fontSize = 14.sp,
            lineHeight = 19.sp,
        )
    }
}

@Composable
private fun RetryPill(label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .heightIn(min = 44.dp)
            .clip(CircleShape)
            .background(NpColors.Pill)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = Color.White,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

@Composable
private fun VideoPickRow(candidate: VideoPickCandidate, onClick: () -> Unit) {
    val sheet = rememberSheetChrome()
    val muted = sheet.ink.copy(alpha = 0.58f)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 62.dp)
            .clip(RoundedCornerShape(sheet.rowCorner))
            .background(sheet.rowSurface)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            model = candidate.thumbnailUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(width = 80.dp, height = 46.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Color.White.copy(alpha = 0.08f)),
        )
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(
                text = candidate.title,
                color = sheet.ink,
                fontFamily = MusicDisplay,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (candidate.channel.isNotBlank()) {
                Text(
                    text = candidate.channel,
                    color = muted,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            candidate.durationText?.let {
                Text(text = it, color = muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            if (candidate.isCurrent) {
                Text(
                    text = stringResource(Res.string.music_videomode_quality_in_use),
                    color = sheet.accent ?: MusicPalette.accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}
