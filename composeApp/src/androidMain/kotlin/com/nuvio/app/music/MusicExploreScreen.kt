package com.nuvio.app.music

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.music.engine.data.model.HomeShelf
import com.nuvio.app.music.engine.data.model.MoodGenre
import com.nuvio.app.music.engine.data.model.ShelfItem
import com.nuvio.app.music.engine.data.model.Song
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/**
 * Explore: the weekly picks, new releases and artists to try, then the moods and genres as a grid
 * of flat charcoal cards. Tapping a mood opens it as its own page with a back button. Every state
 * (loading, error, empty) is a card under the same 32 sp title.
 */
@Composable
internal fun MusicExploreScreen(
    state: MusicExploreState,
    curation: MusicCuration = MusicCuration(),
    curationLoading: Boolean = false,
    onMoodClick: (MoodGenre) -> Unit,
    onMoodBack: () -> Unit,
    onShelfItemClick: (HomeShelf, Int) -> Unit,
    onPlayShelfItem: (HomeShelf, Int) -> Unit,
    onRetry: () -> Unit,
    onPlayCurated: (List<Song>, Int) -> Unit = { _, _ -> },
    onOpenRelease: (MusicRelease) -> Unit = {},
    onOpenArtist: (MusicRelatedArtist) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val selected = state.selected
    if (selected == null) {
        MoodList(
            state = state,
            curation = curation,
            curationLoading = curationLoading,
            onMoodClick = onMoodClick,
            onRetry = onRetry,
            onPlayCurated = onPlayCurated,
            onOpenRelease = onOpenRelease,
            onOpenArtist = onOpenArtist,
            modifier = modifier
        )
    } else {
        MoodDetail(
            state = state,
            onBack = onMoodBack,
            onRetry = { onMoodClick(selected) },
            onShelfItemClick = onShelfItemClick,
            onPlayShelfItem = onPlayShelfItem,
            modifier = modifier
        )
    }
}

@Composable
private fun MoodList(
    state: MusicExploreState,
    curation: MusicCuration,
    curationLoading: Boolean,
    onMoodClick: (MoodGenre) -> Unit,
    onRetry: () -> Unit,
    onPlayCurated: (List<Song>, Int) -> Unit,
    onOpenRelease: (MusicRelease) -> Unit,
    onOpenArtist: (MusicRelatedArtist) -> Unit,
    modifier: Modifier = Modifier
) {
    val firstMoodFocus = remember { FocusRequester() }
    val screenWidth = LocalConfiguration.current.screenWidthDp
    val columns = (screenWidth / 180).coerceIn(2, 5)
    val artistLabel = stringResource(Res.string.music_ui_artist)
    val moodsLabel = stringResource(Res.string.music_pg_moods_genres)
    val nothingYet = state.sections.isEmpty() && curation.isEmpty
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 6.dp, bottom = 24.dp + LocalMusicListBottomInset.current)
    ) {
        item(key = "explore-header") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                PgTitle(stringResource(Res.string.music_tab_explore))
                Spacer(Modifier.height(2.dp))
                Text(
                    text = stringResource(Res.string.music_ui_moods_moments_and_genres_for_every_listening_room),
                    color = MusicPalette.textSecondary,
                    fontSize = 14.sp,
                    lineHeight = 20.sp
                )
            }
        }

        when {
            state.loading && nothingYet -> item(key = "explore-loading") {
                PgLoadingCard(
                    title = stringResource(Res.string.music_pg_explore_loading_title),
                    body = stringResource(Res.string.music_pg_explore_loading_body),
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp)
                )
            }
            state.error != null && nothingYet -> item(key = "explore-error") {
                PgStateCard(
                    title = stringResource(Res.string.music_pg_explore_error_title),
                    body = state.error,
                    tone = PgTone.Error,
                    live = true,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp)
                ) {
                    PgPill(
                        label = stringResource(Res.string.whats_new_retry),
                        icon = Icons.Default.Refresh,
                        main = true,
                        onClick = onRetry
                    )
                }
            }
            nothingYet -> item(key = "explore-empty") {
                PgStateCard(
                    title = stringResource(Res.string.music_ui_nothing_to_explore),
                    body = stringResource(Res.string.music_ui_the_music_service_didn_t_send_any_moods_or_genres),
                    icon = Icons.Default.Explore,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp)
                ) {
                    PgPill(
                        label = stringResource(Res.string.whats_new_retry),
                        icon = Icons.Default.Refresh,
                        onClick = onRetry
                    )
                }
            }
            else -> Unit
        }

        curation.discoverWeekly?.let { weekly ->
            item(key = "curated-discover-weekly") {
                val title = stringResource(Res.string.music_pg_weekly_picks)
                MusicShelfRow(
                    shelf = curatedSongShelf(title, weekly.tracks, weekly.artists.joinToString(" · ")),
                    compact = true,
                    topPadding = 22.dp,
                    onItemClick = { _, index -> onPlayCurated(weekly.tracks, index) }
                )
            }
        }
        if (curation.releaseRadar.isNotEmpty()) {
            item(key = "curated-release-radar") {
                val title = stringResource(Res.string.music_pg_new_releases)
                MusicShelfRow(
                    shelf = HomeShelf(
                        title = title,
                        items = curation.releaseRadar.map { release ->
                            ShelfItem(
                                title = release.title,
                                subtitle = listOfNotNull(release.artist, release.year?.toString()).joinToString(" · "),
                                thumbnailUrl = release.thumbnailUrl,
                                videoId = release.videoId,
                                browseId = release.browseId,
                            )
                        }
                    ),
                    compact = true,
                    topPadding = 22.dp,
                    onItemClick = { _, index -> curation.releaseRadar.getOrNull(index)?.let(onOpenRelease) }
                )
            }
        }
        if (curation.fansAlsoLike.isNotEmpty()) {
            item(key = "curated-fans-also-like") {
                val title = stringResource(Res.string.music_pg_artists_to_try)
                MusicShelfRow(
                    shelf = HomeShelf(
                        title = title,
                        items = curation.fansAlsoLike.map { artist ->
                            ShelfItem(
                                title = artist.name,
                                subtitle = artistLabel,
                                thumbnailUrl = artist.thumbnailUrl,
                                videoId = null,
                                browseId = artist.browseId,
                            )
                        }
                    ),
                    compact = true,
                    topPadding = 22.dp,
                    onItemClick = { _, index -> curation.fansAlsoLike.getOrNull(index)?.let(onOpenArtist) }
                )
            }
        }
        if (curationLoading) {
            item(key = "curated-discover-loading") {
                Text(
                    text = stringResource(Res.string.music_discover_refreshing),
                    color = MusicPalette.textMuted,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp)
                )
            }
        }

        state.sections.forEachIndexed { sectionIndex, section ->
            item(key = "mood-label-$sectionIndex#${section.title}") {
                PgSectionLabel(
                    text = if (state.sections.size > 1) section.title else moodsLabel,
                    modifier = Modifier.padding(horizontal = 20.dp)
                )
            }
            val rows = section.items.chunked(columns)
            itemsIndexed(
                items = rows,
                key = { rowIndex, _ -> "mood-row-$sectionIndex-$rowIndex" }
            ) { rowIndex, row ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 20.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    row.forEachIndexed { columnIndex, mood ->
                        val first = sectionIndex == 0 && rowIndex == 0 && columnIndex == 0
                        MoodTile(
                            mood = mood,
                            modifier = Modifier
                                .weight(1f)
                                .then(if (first) Modifier.focusRequester(firstMoodFocus) else Modifier),
                            onClick = { onMoodClick(mood) }
                        )
                    }
                    repeat(columns - row.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

private fun curatedSongShelf(title: String, songs: List<Song>, subtitle: String = "") = HomeShelf(
    title = title,
    subtitle = subtitle,
    items = songs.map {
        ShelfItem(
            title = it.title,
            subtitle = it.artist,
            thumbnailUrl = it.thumbnailUrl,
            videoId = it.videoId,
            browseId = null,
            isVideo = it.isVideo
        )
    }
)

/**
 * One mood or genre: a flat charcoal card with an icon tile (the category's cover, or its own
 * colour with a note) and the name. The category's colour lives only in the tile.
 */
@Composable
private fun MoodTile(
    mood: MoodGenre,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val base = mood.stripeColor?.let { Color(it) } ?: MusicPalette.accentPurple
    val tileFill = lerp(PgTileFill, base, 0.5f)
    val shape = RoundedCornerShape(musicCorner(24.dp))
    val openLabel = stringResource(Res.string.music_pg_open_mood, mood.title)
    Row(
        modifier
            .heightIn(min = 72.dp)
            .musicPressScale(interaction, 0.96f)
            .clip(shape)
            .background(MusicPalette.surface)
            .pgFocusRing(shape)
            .semantics {
                role = Role.Button
                contentDescription = openLabel
            }
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                onClick = onClick
            )
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(musicCorner(14.dp)))
                .background(tileFill),
            contentAlignment = Alignment.Center
        ) {
            if (!mood.thumbnailUrl.isNullOrBlank()) {
                MusicArtwork(
                    url = mood.thumbnailUrl,
                    modifier = Modifier.fillMaxSize(),
                    cornerRadius = 14.dp,
                    iconSize = 20.dp
                )
            } else {
                Icon(
                    Icons.Default.MusicNote,
                    contentDescription = null,
                    tint = lerp(base, Color.White, 0.65f),
                    modifier = Modifier.size(22.dp)
                )
            }
        }
        Text(
            text = mood.title,
            color = MusicPalette.text,
            fontSize = 15.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.3).sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun MoodDetail(
    state: MusicExploreState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onShelfItemClick: (HomeShelf, Int) -> Unit,
    onPlayShelfItem: (HomeShelf, Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val mood = state.selected ?: return
    val backFocus = remember { FocusRequester() }
    val view = LocalView.current
    LaunchedEffect(mood.browseId) {
        // Only a remote or keyboard needs focus placed for it; on a touch screen it would draw a ring.
        if (!view.isInTouchMode) runCatching { backFocus.requestFocus() }
    }
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 6.dp, bottom = 24.dp + LocalMusicListBottomInset.current)
    ) {
        item(key = "mood-header") {
            PgTopBar(
                title = mood.title,
                onBack = onBack,
                backModifier = Modifier.focusRequester(backFocus),
                modifier = Modifier.padding(horizontal = 20.dp)
            )
        }
        when {
            state.selectedLoading -> item(key = "mood-loading") {
                PgLoadingCard(
                    title = stringResource(Res.string.music_pg_mood_loading_title),
                    body = stringResource(Res.string.music_pg_explore_loading_body),
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp)
                )
            }
            state.selectedError != null -> item(key = "mood-error") {
                PgStateCard(
                    title = stringResource(Res.string.music_pg_mood_error_title),
                    body = state.selectedError,
                    tone = PgTone.Error,
                    live = true,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp)
                ) {
                    PgPill(
                        label = stringResource(Res.string.whats_new_retry),
                        icon = Icons.Default.Refresh,
                        main = true,
                        onClick = onRetry
                    )
                }
            }
            state.selectedShelves.isEmpty() -> item(key = "mood-empty") {
                PgStateCard(
                    title = stringResource(Res.string.music_pg_mood_empty_title),
                    body = stringResource(Res.string.music_pg_mood_empty_body),
                    icon = Icons.Default.MusicNote,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp)
                )
            }
            else -> itemsIndexed(
                items = state.selectedShelves,
                key = { index, shelf -> "${shelf.title}#$index" }
            ) { _, shelf ->
                MusicShelfRow(
                    shelf = shelf,
                    compact = true,
                    topPadding = 22.dp,
                    onItemClick = { _, index -> onShelfItemClick(shelf, index) }
                )
            }
        }
    }
}
