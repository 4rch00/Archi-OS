package com.nuvio.app.music

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.music.engine.data.model.Song
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_back
import org.jetbrains.compose.resources.stringResource

/** How many songs an artist page lists before "Show all songs". */
internal const val TopSongsCount = 5

/**
 * Every song of an artist, on a page of its own above the artist page. The artist page lists only the top songs, so
 * the rest of the songs is fetched here, a page at a time, as the list is scrolled. Back returns to the artist page.
 */
@Composable
internal fun ArtistAllSongsPage(
    title: String,
    songs: List<IndexedValue<Song>>,
    currentId: String?,
    playing: Boolean,
    loadingMore: Boolean,
    statusInset: Dp,
    onBack: () -> Unit,
    onLoadMore: () -> Unit,
    onPlay: (position: Int) -> Unit,
    onMore: (Song) -> Unit,
) {
    BackHandler(onBack = onBack)
    val listState = rememberLazyListState()
    val nearEnd by remember {
        derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= listState.layoutInfo.totalItemsCount - 3
        }
    }
    LaunchedEffect(nearEnd, songs.size) {
        if (nearEnd) onLoadMore()
    }
    val backLabel = stringResource(Res.string.action_back)
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Box(
        Modifier
            .fillMaxSize()
            .background(MusicPalette.background)
            // nothing behind the page takes a touch
            .clickable(enabled = false, onClick = {})
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 68.dp + statusInset, bottom = navBottom + 110.dp),
        ) {
            itemsIndexed(
                items = songs,
                key = { _, entry -> "all:${entry.value.videoId}#${entry.index}" }
            ) { position, entry ->
                val song = entry.value
                MusicTrackRow(
                    song = song,
                    index = position,
                    isCurrent = currentId == song.videoId,
                    isPlaying = playing && currentId == song.videoId,
                    onClick = { onPlay(position) },
                    onMore = { onMore(song) },
                    modifier = Modifier.padding(horizontal = 20.dp)
                )
            }
            if (loadingMore) {
                item(key = "all-more") {
                    Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(
                            color = MusicPalette.accent,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }
        }
        // the top bar: the list scrolls under it
        Row(
            Modifier
                .fillMaxWidth()
                .background(
                    androidx.compose.ui.graphics.Brush.verticalGradient(
                        0f to MusicPalette.background,
                        0.8f to MusicPalette.background,
                        1f to Color.Transparent
                    )
                )
                .padding(start = 14.dp, end = 20.dp, top = 12.dp + statusInset, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(Color(0x33FFFFFF))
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
            Text(
                text = title,
                color = MusicPalette.text,
                fontFamily = MusicDisplay,
                fontSize = 20.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 14.dp)
            )
        }
    }
}
