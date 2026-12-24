package com.nuvio.app.music

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.music.engine.data.model.MoodGenre
import com.nuvio.app.music.engine.data.model.Song
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

private val CardDark = Color(0xFF17171B)

/**
 * What Search shows before anything is typed: the moods and genres to browse, as cards tinted with each one's colour,
 * under a "For you" row of genres picked from what the listener plays. Tapping a mood opens its page; tapping a genre
 * from "For you" plays it.
 */
@Composable
internal fun SearchExploreContent(
    explore: MusicExploreState,
    curation: MusicCuration,
    onMoodClick: (MoodGenre) -> Unit,
    onPlayCurated: (List<Song>, Int) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val forYouLabel = stringResource(Res.string.music_search_for_you)
    val moodsLabel = stringResource(Res.string.music_pg_moods_genres)
    val columns = 2
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 6.dp, bottom = 24.dp + LocalMusicListBottomInset.current)
    ) {
        if (curation.genreRows.isNotEmpty()) {
            item(key = "search-for-you-title") { SearchSectionTitle(forYouLabel) }
            val rows = curation.genreRows.take(6).chunked(columns)
            items(rows.size, key = { "search-for-you-row-$it" }) { rowIndex ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 20.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    rows[rowIndex].forEach { genre ->
                        SearchMoodCard(
                            title = genre.name,
                            imageUrl = genre.tracks.getOrNull(0)?.thumbnailUrl,
                            secondImageUrl = genre.tracks.getOrNull(1)?.thumbnailUrl,
                            stripeColor = null,
                            modifier = Modifier.weight(1f),
                            onClick = { onPlayCurated(genre.tracks, 0) }
                        )
                    }
                    repeat(columns - rows[rowIndex].size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }

        when {
            explore.loading && explore.sections.isEmpty() -> item(key = "search-explore-loading") {
                Text(
                    text = stringResource(Res.string.music_pg_explore_loading_title),
                    color = MusicPalette.textMuted,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp)
                )
            }
            explore.error != null && explore.sections.isEmpty() -> item(key = "search-explore-error") {
                Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp)) {
                    Text(
                        text = explore.error,
                        color = MusicPalette.textSecondary,
                        fontSize = 14.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = stringResource(Res.string.whats_new_retry),
                        color = MusicPalette.accent,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clickable(onClick = onRetry)
                            .padding(vertical = 8.dp)
                    )
                }
            }
            else -> Unit
        }

        explore.sections.forEachIndexed { sectionIndex, section ->
            item(key = "search-mood-title-$sectionIndex#${section.title}") {
                SearchSectionTitle(if (explore.sections.size > 1) section.title else moodsLabel)
            }
            val rows = section.items.chunked(columns)
            items(rows.size, key = { "search-mood-row-$sectionIndex-$it" }) { rowIndex ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 20.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    rows[rowIndex].forEach { mood ->
                        SearchMoodCard(
                            title = mood.title,
                            imageUrl = mood.thumbnailUrl,
                            secondImageUrl = null,
                            stripeColor = mood.stripeColor,
                            modifier = Modifier.weight(1f),
                            onClick = { onMoodClick(mood) }
                        )
                    }
                    repeat(columns - rows[rowIndex].size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** A section's title with a thin rule under it. */
@Composable
private fun SearchSectionTitle(text: String) {
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 12.dp)) {
        Text(
            text = text,
            color = MusicPalette.text,
            fontFamily = MusicDisplay,
            fontSize = 24.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-0.8).sp
        )
        Spacer(Modifier.height(12.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(Color.White.copy(alpha = 0.12f))
        )
    }
}

/** One mood or genre: a card tinted with its colour, the name on the left, one or two tilted covers on the right. */
@Composable
private fun SearchMoodCard(
    title: String,
    imageUrl: String?,
    secondImageUrl: String?,
    stripeColor: Long?,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val base = stripeColor?.let { Color(it) } ?: rememberSongColor(imageUrl) ?: MusicPalette.accentPurple
    val shape = RoundedCornerShape(musicCorner(22.dp))
    Box(
        modifier
            .height(66.dp)
            .clip(shape)
            .background(
                Brush.horizontalGradient(
                    0f to lerp(CardDark, base, 0.5f),
                    1f to lerp(CardDark, base, 0.2f)
                )
            )
            .semantics { role = Role.Button }
            .clickable(onClick = onClick)
    ) {
        Text(
            text = title,
            color = MusicPalette.text,
            fontSize = 16.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.3).sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 14.dp, end = 86.dp)
        )
        if (imageUrl != null) {
            Box(
                Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 6.dp)
                    .size(width = 84.dp, height = 60.dp)
            ) {
                if (secondImageUrl != null) {
                    MusicArtwork(
                        url = secondImageUrl,
                        modifier = Modifier
                            .size(44.dp)
                            .align(Alignment.CenterStart)
                            .graphicsLayer { rotationZ = -12f; alpha = 0.92f },
                        cornerRadius = 8.dp,
                        iconSize = 16.dp,
                        artworkPx = 160
                    )
                }
                MusicArtwork(
                    url = imageUrl,
                    modifier = Modifier
                        .size(50.dp)
                        .align(Alignment.CenterEnd)
                        .graphicsLayer { rotationZ = 10f },
                    cornerRadius = 8.dp,
                    iconSize = 18.dp,
                    artworkPx = 200
                )
            }
        }
    }
}

/** "Recommended for you": songs picked for the listener, one row each, shown when the search box is open and empty. */
@Composable
internal fun SearchRecommendedSection(
    songs: List<Song>,
    onSongClick: (Song) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (songs.isEmpty()) return
    Column(modifier.fillMaxWidth()) {
        Text(
            text = stringResource(Res.string.music_homex_row_recommended),
            color = MusicPalette.text,
            fontFamily = MusicDisplay,
            fontSize = 24.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-0.8).sp,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 8.dp)
        )
        songs.take(10).forEach { song ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .semantics { role = Role.Button }
                    .clickable { onSongClick(song) }
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                MusicArtwork(
                    url = song.thumbnailUrl,
                    modifier = Modifier.size(56.dp),
                    cornerRadius = 8.dp,
                    iconSize = 20.dp,
                    artworkPx = 200
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        text = song.title,
                        color = MusicPalette.text,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = song.artist.withoutChannelHandles(),
                        color = MusicPalette.textSecondary,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
