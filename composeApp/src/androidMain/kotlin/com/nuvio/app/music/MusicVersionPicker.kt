package com.nuvio.app.music

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.music.engine.data.YtMusicRepository
import com.nuvio.app.music.engine.data.model.SearchFilter
import com.nuvio.app.music.engine.data.model.SearchResult
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

private const val PICKER_SEARCH_TIMEOUT_MS = 10_000L
private const val PICKER_MAX_ROWS = 20

/** What searching for a song gave: the songs, or null when the search could not be made. */
private suspend fun pickerSearch(query: String, filter: SearchFilter): List<Song>? {
    val result = try {
        withTimeoutOrNull(PICKER_SEARCH_TIMEOUT_MS) { YtMusicRepository.search(query, filter) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
    val rows = result?.getOrNull() ?: return null
    return rows.mapNotNull { item ->
        when (item) {
            is SearchResult.TopTrack -> item.song
            is SearchResult.Track -> item.song
            else -> null
        }
    }.filter { it.videoId.isNotBlank() }
}

/**
 * A sheet for choosing the right version of a song an import could not match: the search starts with the song as the
 * other service names it and can be changed, since a title in another script or with extra words is what usually
 * defeats a match. Songs come first and videos (live takes, uploads) after them.
 */
@Composable
internal fun MusicVersionPickerSheet(
    title: String,
    artist: String,
    onPick: (Song) -> Unit,
    onDismiss: () -> Unit,
) {
    val first = remember(title, artist) { listOf(title, artist).filter { it.isNotBlank() }.joinToString(" ") }
    var query by remember(first) { mutableStateOf(first) }
    var submitted by remember(first) { mutableStateOf(first) }
    var attempt by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<List<Song>>(emptyList()) }

    LaunchedEffect(submitted, attempt) {
        loading = true
        failed = false
        val songs = pickerSearch(submitted, SearchFilter.SONGS)
        val videos = pickerSearch(submitted, SearchFilter.VIDEOS)
        found = (songs.orEmpty() + videos.orEmpty()).distinctBy { it.videoId }.take(PICKER_MAX_ROWS)
        failed = songs == null && videos == null
        loading = false
    }

    SrcSheet(
        title = stringResource(Res.string.music_pick_title),
        subtitle = listOf(title, artist).filter { it.isNotBlank() }.joinToString(" - "),
        onDismiss = onDismiss
    ) {
        SrcField(
            label = stringResource(Res.string.music_pick_search),
            value = query,
            onValueChange = { query = it },
            imeAction = ImeAction.Search,
            onImeAction = { if (query.isNotBlank()) submitted = query.trim() }
        )
        when {
            loading -> SrcLoadingCard(stringResource(Res.string.music_pick_searching))
            failed -> SrcStateCard(tone = SrcTone.Error, title = stringResource(Res.string.music_pick_failed)) {
                SrcPill(label = stringResource(Res.string.music_src_try_again), onClick = { attempt++ })
            }
            found.isEmpty() -> SrcStateCard(title = stringResource(Res.string.music_pick_none))
            else -> found.forEach { song ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(musicCorner(18.dp)))
                        .clickable { onPick(song) }
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    MusicArtwork(
                        url = song.thumbnailUrl,
                        modifier = Modifier.size(52.dp),
                        cornerRadius = 12.dp,
                        iconSize = 22.dp,
                        artworkPx = 160
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = song.title,
                            color = MusicPalette.text,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val video = stringResource(Res.string.music_pick_video)
                        Text(
                            text = listOfNotNull(
                                song.artist.takeIf { it.isNotBlank() },
                                song.durationText,
                                if (song.isVideo) video else null
                            ).joinToString(" · "),
                            color = MusicPalette.textSecondary,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
