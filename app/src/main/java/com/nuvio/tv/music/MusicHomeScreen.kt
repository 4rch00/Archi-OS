package com.nuvio.tv.music

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import com.music.bitchord.data.model.MoodGenre
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.model.Song
import com.nuvio.tv.R

/**
 * The words the Stage hero puts on its second line. Read once in composition, so the hero can
 * be built from a focus callback, which is not composable.
 */
@Immutable
internal class StageLabels(
    val song: String,
    val mix: String,
    val playlist: String,
    val video: String,
    val artist: String,
    private val songsCount: (Int) -> String
) {
    fun count(n: Int): String = songsCount(n)
}

@Composable
internal fun rememberStageLabels(): StageLabels {
    val context = LocalContext.current
    val song = stringResource(R.string.music_np_song)
    val mix = stringResource(R.string.music_stage_mix)
    val playlist = stringResource(R.string.music_screen_playlist)
    val video = stringResource(R.string.music_p2_video)
    val artist = stringResource(R.string.music_p2_artist)
    return remember(song, mix, playlist, video, artist) {
        StageLabels(song, mix, playlist, video, artist) { n ->
            context.getString(R.string.music_stage_songs_count, n)
        }
    }
}

internal fun Song.toStageInfo(labels: StageLabels, note: String = ""): StageInfo = StageInfo(
    title = title,
    meta = listOfNotNull(labels.song, artist.withoutChannelHandles().takeIf { it.isNotBlank() }, durationText).joinToString(" · "),
    desc = note,
    art = thumbnailUrl,
    videoId = videoId
)

internal fun MusicCuratedMix.toStageInfo(labels: StageLabels): StageInfo = StageInfo(
    title = name,
    meta = "${labels.mix} · ${labels.count(tracks.size)}",
    desc = artists.joinToString(" · "),
    art = tracks.firstOrNull()?.thumbnailUrl
)

internal fun ShelfItem.toStageInfo(labels: StageLabels, note: String = ""): StageInfo = StageInfo(
    title = title,
    meta = subtitle.withoutMusicServiceBrand().withoutChannelHandles().ifBlank { if (isVideo) labels.video else "" },
    desc = note,
    art = thumbnailUrl,
    // Only a plain track can be "playing now"; a card with a browse id opens something bigger.
    videoId = if (browseId == null) videoId else null
)

@Composable
internal fun MusicHomeScreen(
    state: MusicHomeState,
    onShelfItemClick: (HomeShelf, Int) -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    recentSongs: List<Song> = emptyList(),
    localPlaylists: List<StoredPlaylist> = emptyList(),
    accountPlaylists: List<MusicAccountPlaylist> = emptyList(),
    homeRows: MusicHomeRowConfig = MusicHomeRowConfig(),
    gemini: MusicGeminiUiState = MusicGeminiUiState(),
    onPlayCurated: (List<Song>, Int) -> Unit = { _, _ -> },
    onPlayVideos: (List<Song>, Int) -> Unit = onPlayCurated,
    onPlayMix: (MusicCuratedMix) -> Unit = {},
    onOpenRelease: (MusicRelease) -> Unit = {},
    onOpenLocalPlaylist: (StoredPlaylist) -> Unit = {},
    onOpenAccountPlaylist: (MusicAccountPlaylist) -> Unit = {},
    moods: List<MoodGenre> = emptyList(),
    charts: List<HomeShelf> = emptyList(),
    onMoodClick: (MoodGenre) -> Unit = {},
    onChartClick: (HomeShelf, Int) -> Unit = { _, _ -> },
    pinned: List<ShelfItem> = emptyList(),
    modifier: Modifier = Modifier
) {
    val hasPersonal = !state.curation.isEmpty || recentSongs.isNotEmpty() ||
        localPlaylists.isNotEmpty() || accountPlaylists.isNotEmpty()
    when {
        state.loading && state.shelves.isEmpty() && !hasPersonal ->
            MusicLoading(modifier.fillMaxSize())
        state.error != null && state.shelves.isEmpty() && !hasPersonal ->
            MusicErrorState(state.error, onRetry, modifier)
        state.shelves.isEmpty() && !hasPersonal -> MusicEmptyState(
            title = stringResource(R.string.music_p2_no_music_yet),
            message = stringResource(R.string.music_p2_the_music_service_didn_t),
            modifier = modifier
        )
        else -> MusicHomeFeed(
            state = state,
            onShelfItemClick = onShelfItemClick,
            onLoadMore = onLoadMore,
            recentSongs = recentSongs,
            localPlaylists = localPlaylists,
            accountPlaylists = accountPlaylists,
            homeRows = homeRows,
            gemini = gemini,
            onPlayCurated = onPlayCurated,
            onPlayVideos = onPlayVideos,
            onPlayMix = onPlayMix,
            onOpenRelease = onOpenRelease,
            onOpenLocalPlaylist = onOpenLocalPlaylist,
            onOpenAccountPlaylist = onOpenAccountPlaylist,
            moods = moods,
            charts = charts,
            onMoodClick = onMoodClick,
            onChartClick = onChartClick,
            pinned = pinned,
            modifier = modifier
        )
    }
}

@Composable
private fun MusicHomeFeed(
    state: MusicHomeState,
    onShelfItemClick: (HomeShelf, Int) -> Unit,
    onLoadMore: () -> Unit,
    recentSongs: List<Song>,
    localPlaylists: List<StoredPlaylist>,
    accountPlaylists: List<MusicAccountPlaylist>,
    homeRows: MusicHomeRowConfig,
    gemini: MusicGeminiUiState,
    onPlayCurated: (List<Song>, Int) -> Unit,
    onPlayVideos: (List<Song>, Int) -> Unit,
    onPlayMix: (MusicCuratedMix) -> Unit,
    onOpenRelease: (MusicRelease) -> Unit,
    onOpenLocalPlaylist: (StoredPlaylist) -> Unit,
    onOpenAccountPlaylist: (MusicAccountPlaylist) -> Unit,
    moods: List<MoodGenre>,
    charts: List<HomeShelf>,
    onMoodClick: (MoodGenre) -> Unit,
    onChartClick: (HomeShelf, Int) -> Unit,
    pinned: List<ShelfItem>,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    val nearEnd by remember {
        derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= listState.layoutInfo.totalItemsCount - 3
        }
    }
    LaunchedEffect(nearEnd, state.shelves.size) {
        if (nearEnd) onLoadMore()
    }

    val labels = rememberStageLabels()
    val moodsLabel = stringResource(R.string.music_home_moods)
    val curation = state.curation
    val curatedIds = remember(curation) {
        buildSet {
            addAll(curation.quickPicks.map { it.videoId })
            curation.dailyMixes.forEach { addAll(it.tracks.map { track -> track.videoId }) }
            addAll(curation.onRepeat.map { it.videoId })
            curation.because.forEach { addAll(it.tracks.map { track -> track.videoId }) }
            addAll(curation.forgotten.map { it.videoId })
            curation.moreLike.forEach { addAll(it.songs.map { track -> track.videoId }) }
            curation.genreRows.forEach { addAll(it.tracks.map { track -> track.videoId }) }
        }
    }
    val jumpBackSongs = recentSongs.filterNot { it.videoId in curatedIds }
    // The play history: read again when a play is counted.
    val listens by MusicListeningStore.revision.collectAsState()
    val disliked by MusicSettings.disliked.collectAsState()
    val (mostPlayed, history) = remember(listens, disliked, recentSongs, curation) {
        val known = knownHomeSongs(recentSongs, curation.quickPicks, curation.onRepeat, curation.forgotten)
        val tracks = MusicListeningStore.allTracks()
        mostPlayedSongs(tracks, known).filterNot { it.isDisliked(disliked) } to
            historySongs(tracks, known).filterNot { it.isDisliked(disliked) }
    }
    val liveShows = remember(curation) { liveShowSongs(curation.musicVideos) }
    val releases = remember(curation) { newReleases(curation.releaseRadar) }

    // The hero follows focus. Until something is focused it shows the first thing on the page.
    val focus = remember { StageFocusState() }
    val onInfo = remember { { info: StageInfo -> focus.info = info } }
    val firstInfo = remember(state.shelves, curation, recentSongs) {
        curation.quickPicks.firstOrNull()?.toStageInfo(labels)
            ?: curation.dailyMixes.firstOrNull()?.toStageInfo(labels)
            ?: state.shelves.firstOrNull { it.items.isNotEmpty() }
                ?.let { shelf -> shelf.items.first().toStageInfo(labels, shelf.title) }
            ?: recentSongs.firstOrNull()?.toStageInfo(labels)
    }
    val heroInfo = { focus.info ?: firstInfo }
    StageWashEffect(firstInfo) { heroInfo()?.let { it.art ?: it.title } }

    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            StageHero(infoProvider = heroInfo)
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .stageFadeMask(),
                contentPadding = PaddingValues(top = 12.mpx, bottom = 300.mpx)
            ) {
                homeRows.visibleRows().forEach { row ->
                    when (row) {
                        MusicHomeRow.PINNED -> if (pinned.isNotEmpty()) {
                            item(key = "home-pinned") {
                                val pinnedShelf = HomeShelf(title = stringResource(R.string.music_home_pinned), items = pinned)
                                StageRow(pinnedShelf.title, stringResource(R.string.music_home_pinned_sub)) {
                                    itemsIndexed(
                                        items = pinned,
                                        key = { index, item -> "${item.browseId ?: item.videoId ?: item.title}#$index" }
                                    ) { index, item ->
                                        StageCard(
                                            title = item.title,
                                            subtitle = item.subtitle,
                                            artUrl = item.thumbnailUrl,
                                            wide = item.isVideo,
                                            menuItem = item,
                                            onFocus = { onInfo(item.toStageInfo(labels, pinnedShelf.title)) },
                                            onClick = { onShelfItemClick(pinnedShelf, index) }
                                        )
                                    }
                                }
                            }
                        }
                        MusicHomeRow.MOODS -> if (moods.isNotEmpty()) {
                            item(key = "home-moods") {
                                StageRow(
                                    title = stringResource(R.string.music_home_moods),
                                    subtitle = stringResource(R.string.music_home_moods_sub)
                                ) {
                                    itemsIndexed(
                                        items = moods,
                                        key = { index, mood -> "${mood.browseId}#${mood.params}#$index" }
                                    ) { _, mood ->
                                        StageMoodChip(
                                            mood = mood,
                                            onFocus = {
                                                onInfo(
                                                    StageInfo(
                                                        title = mood.title,
                                                        meta = moodsLabel,
                                                        art = mood.thumbnailUrl
                                                    )
                                                )
                                            },
                                            onClick = { onMoodClick(mood) }
                                        )
                                    }
                                }
                            }
                        }
                        MusicHomeRow.CHARTS -> charts.firstOrNull()?.takeIf { it.items.isNotEmpty() }?.let { shelf ->
                            item(key = "home-charts") {
                                Column(Modifier.fillMaxWidth().padding(bottom = 20.mpx)) {
                                    StageRowLabel(
                                        title = stringResource(R.string.music_explore_charts),
                                        subtitle = stringResource(R.string.music_home_charts_sub)
                                    )
                                    StageCardsRow(topPadding = 28.mpx, bottomPadding = 26.mpx, bleed = 44.mpx) {
                                        itemsIndexed(
                                            items = shelf.items.take(10),
                                            key = { index, item -> "${item.videoId ?: item.browseId ?: item.title}#$index" }
                                        ) { index, item ->
                                            StageRankCard(
                                                rank = index + 1,
                                                title = item.title,
                                                subtitle = item.subtitle,
                                                artUrl = item.thumbnailUrl,
                                                menuItem = item,
                                                onFocus = { onInfo(item.toStageInfo(labels, shelf.title)) },
                                                onClick = { onChartClick(shelf, index) }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        MusicHomeRow.QUICK_PICKS -> if (curation.quickPicks.isNotEmpty()) {
                            item(key = "curated-quick") {
                                StageSongList(
                                    title = stringResource(R.string.music_home_quick_picks),
                                    subtitle = stringResource(R.string.music_home_quick_picks_sub),
                                    songs = curation.quickPicks,
                                    labels = labels,
                                    onInfo = onInfo,
                                    onPlay = onPlayCurated
                                )
                            }
                        }
                        MusicHomeRow.DAILY_MIXES -> if (curation.dailyMixes.isNotEmpty()) {
                            item(key = "curated-mixes") {
                                StageMixesRow(
                                    title = stringResource(R.string.music_home_daily_mixes),
                                    subtitle = stringResource(R.string.music_home_daily_mixes_sub),
                                    mixes = curation.dailyMixes,
                                    labels = labels,
                                    onInfo = onInfo,
                                    onPlay = onPlayMix
                                )
                            }
                        }
                        MusicHomeRow.MOST_PLAYED -> if (mostPlayed.isNotEmpty()) {
                            item(key = "history-most") {
                                StageSongsRow(
                                    title = stringResource(R.string.music_home_most_played),
                                    subtitle = null,
                                    songs = mostPlayed,
                                    labels = labels,
                                    onInfo = onInfo,
                                    onPlay = onPlayCurated
                                )
                            }
                        }
                        MusicHomeRow.HISTORY -> if (history.isNotEmpty()) {
                            item(key = "history-latest") {
                                StageSongsRow(
                                    title = stringResource(R.string.music_home_history),
                                    subtitle = stringResource(R.string.music_home_history_sub),
                                    songs = history,
                                    labels = labels,
                                    onInfo = onInfo,
                                    onPlay = onPlayCurated
                                )
                            }
                        }
                        MusicHomeRow.LIVE_SHOWS -> if (liveShows.isNotEmpty()) {
                            item(key = "curated-live") {
                                StageSongsRow(
                                    title = stringResource(R.string.music_home_live_shows),
                                    subtitle = stringResource(R.string.music_home_live_shows_sub),
                                    songs = liveShows,
                                    labels = labels,
                                    onInfo = onInfo,
                                    onPlay = onPlayVideos
                                )
                            }
                        }
                        MusicHomeRow.NEW_FROM_ARTISTS -> if (releases.isNotEmpty()) {
                            item(key = "curated-releases") {
                                val shelf = HomeShelf(
                                    title = stringResource(R.string.music_home_new_releases),
                                    items = releases.map { it.toShelfItem() }
                                )
                                StageRow(shelf.title, null) {
                                    itemsIndexed(shelf.items, key = { _, item -> item.browseId.orEmpty() }) { index, item ->
                                        StageCard(
                                            title = item.title,
                                            subtitle = item.subtitle,
                                            artUrl = item.thumbnailUrl,
                                            menuItem = item,
                                            onFocus = { onInfo(item.toStageInfo(labels, shelf.title)) },
                                            onClick = { onOpenRelease(releases[index]) }
                                        )
                                    }
                                }
                            }
                        }
                        MusicHomeRow.JUMP_BACK -> if (jumpBackSongs.isNotEmpty()) {
                            item(key = "curated-recents") {
                                StageSongsRow(
                                    title = stringResource(R.string.music_home_jump_back),
                                    subtitle = null,
                                    songs = jumpBackSongs,
                                    labels = labels,
                                    onInfo = onInfo,
                                    onPlay = onPlayCurated
                                )
                            }
                        }
                        MusicHomeRow.ON_REPEAT -> if (curation.onRepeat.isNotEmpty()) {
                            item(key = "curated-repeat") {
                                StageSongsRow(
                                    title = stringResource(R.string.music_home_on_repeat),
                                    subtitle = stringResource(R.string.music_home_on_repeat_sub),
                                    songs = curation.onRepeat,
                                    labels = labels,
                                    onInfo = onInfo,
                                    onPlay = onPlayCurated
                                )
                            }
                        }
                        MusicHomeRow.BECAUSE -> curation.because.forEachIndexed { index, feed ->
                            item(key = "curated-because-$index") {
                                StageSongsRow(
                                    title = stringResource(R.string.music_home_because_song, feed.title),
                                    subtitle = null,
                                    songs = feed.tracks,
                                    labels = labels,
                                    onInfo = onInfo,
                                    onPlay = onPlayCurated
                                )
                            }
                        }
                        MusicHomeRow.MORE_LIKE -> curation.moreLike.forEachIndexed { index, like ->
                            item(key = "curated-more-like-$index") {
                                StageSongsRow(
                                    title = stringResource(R.string.music_home_more_like_artist, like.artist),
                                    subtitle = null,
                                    songs = like.songs,
                                    labels = labels,
                                    onInfo = onInfo,
                                    onPlay = onPlayCurated
                                )
                            }
                        }
                        MusicHomeRow.GENRES -> curation.genreRows.forEachIndexed { index, genre ->
                            item(key = "curated-genre-$index") {
                                StageSongsRow(
                                    title = stringResource(
                                        if (genre.isNew) R.string.music_home_genre_new else R.string.music_home_genre_because,
                                        genre.name
                                    ),
                                    subtitle = null,
                                    songs = genre.tracks,
                                    labels = labels,
                                    onInfo = onInfo,
                                    onPlay = onPlayCurated
                                )
                            }
                        }
                        MusicHomeRow.MUSIC_VIDEOS -> if (curation.musicVideos.isNotEmpty()) {
                            item(key = "curated-videos") {
                                StageSongsRow(
                                    title = stringResource(R.string.music_home_videos),
                                    subtitle = null,
                                    songs = curation.musicVideos,
                                    labels = labels,
                                    onInfo = onInfo,
                                    onPlay = onPlayVideos
                                )
                            }
                        }
                        MusicHomeRow.FORGOTTEN -> if (curation.forgotten.isNotEmpty()) {
                            item(key = "curated-forgotten") {
                                StageSongList(
                                    title = stringResource(R.string.music_home_forgotten),
                                    subtitle = stringResource(R.string.music_home_forgotten_sub),
                                    songs = curation.forgotten,
                                    labels = labels,
                                    onInfo = onInfo,
                                    onPlay = onPlayCurated
                                )
                            }
                        }
                        MusicHomeRow.GEMINI_TRACKS -> if (gemini.tracks.isNotEmpty()) {
                            item(key = "gemini-tracks") {
                                StageSongsRow(
                                    title = stringResource(R.string.music_gemini_picks_title),
                                    subtitle = stringResource(R.string.music_gemini_picks_subtitle),
                                    songs = gemini.tracks,
                                    labels = labels,
                                    onInfo = onInfo,
                                    onPlay = onPlayCurated
                                )
                            }
                        }
                        MusicHomeRow.GEMINI_ALBUMS -> if (gemini.albums.isNotEmpty()) {
                            item(key = "gemini-albums") {
                                StageMixesRow(
                                    title = stringResource(R.string.music_gemini_albums_title),
                                    subtitle = null,
                                    mixes = gemini.albums,
                                    labels = labels,
                                    onInfo = onInfo,
                                    onPlay = onPlayMix
                                )
                            }
                        }
                        MusicHomeRow.PLAYLISTS -> if (localPlaylists.isNotEmpty()) {
                            item(key = "curated-playlists") {
                                StageRow(stringResource(R.string.music_home_your_playlists), null) {
                                    itemsIndexed(localPlaylists, key = { _, playlist -> playlist.id }) { _, playlist ->
                                        val sub = labels.count(playlist.songs.size)
                                        val art = playlist.songs.firstOrNull()?.thumbnailUrl
                                        StageCard(
                                            title = playlist.name,
                                            subtitle = sub,
                                            artUrl = art,
                                            onFocus = {
                                                onInfo(
                                                    StageInfo(
                                                        title = playlist.name,
                                                        meta = "${labels.playlist} · $sub",
                                                        desc = playlist.songs.take(3).map { it.artist }
                                                            .distinct().joinToString(" · "),
                                                        art = art
                                                    )
                                                )
                                            },
                                            onClick = { onOpenLocalPlaylist(playlist) }
                                        )
                                    }
                                }
                            }
                        }
                        MusicHomeRow.ACCOUNT_PLAYLISTS -> if (accountPlaylists.isNotEmpty()) {
                            item(key = "curated-account-playlists") {
                                StageRow(stringResource(R.string.music_home_from_account), null) {
                                    itemsIndexed(accountPlaylists, key = { _, playlist -> playlist.id }) { _, playlist ->
                                        val sub = playlist.count?.let { labels.count(it) } ?: labels.playlist
                                        StageCard(
                                            title = playlist.title,
                                            subtitle = sub,
                                            artUrl = playlist.thumbnailUrl,
                                            onFocus = {
                                                onInfo(
                                                    StageInfo(
                                                        title = playlist.title,
                                                        meta = "${labels.playlist} · $sub",
                                                        art = playlist.thumbnailUrl
                                                    )
                                                )
                                            },
                                            onClick = { onOpenAccountPlaylist(playlist) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if (gemini.generating) {
                    item(key = "gemini-building") {
                        Text(
                            text = stringResource(R.string.music_gemini_generating),
                            color = MusicPalette.textMuted,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = StageFrameX)
                        )
                    }
                }
                if (state.curationLoading) {
                    item(key = "curated-building") {
                        Text(
                            text = stringResource(R.string.music_home_building),
                            color = MusicPalette.textSecondary,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = StageFrameX)
                        )
                    }
                }
                itemsIndexed(
                    items = state.shelves,
                    key = { index, shelf -> "${shelf.title}#$index" }
                ) { _, shelf ->
                    StageRow(shelf.title, shelf.subtitle.withoutMusicServiceBrand()) {
                        itemsIndexed(
                            items = shelf.items,
                            key = { index, item -> "${item.videoId ?: item.browseId ?: item.title}#$index" }
                        ) { index, item ->
                            StageCard(
                                title = item.title,
                                subtitle = item.subtitle,
                                artUrl = item.thumbnailUrl,
                                wide = item.isVideo,
                                menuItem = item,
                                onFocus = { onInfo(item.toStageInfo(labels, shelf.title)) },
                                onClick = { onShelfItemClick(shelf, index) }
                            )
                        }
                    }
                }
                if (state.loadingMore) {
                    item(key = "loading-more") {
                        Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                            androidx.compose.material3.CircularProgressIndicator(
                                color = MusicPalette.accent,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

/** A labelled row of covers. The content fills a [LazyRow], so it can use item helpers. */
@Composable
internal fun StageRow(
    title: String,
    subtitle: String?,
    content: LazyListScope.() -> Unit
) {
    Column(Modifier.fillMaxWidth().padding(bottom = 20.mpx)) {
        StageRowLabel(title = title, subtitle = subtitle)
        StageCardsRow(content = content)
    }
}

/**
 * A horizontal strip of cards. It is clipped at the mockup's frame, [bleed] outside the first
 * card so the focus ring and the scale-up of an edge card still show. Big cards need more.
 */
@Composable
internal fun StageCardsRow(
    modifier: Modifier = Modifier,
    topPadding: Dp = 28.mpx,
    bottomPadding: Dp = 24.mpx,
    bleed: Dp = 44.mpx,
    centered: Boolean = false,
    content: LazyListScope.() -> Unit
) {
    LazyRow(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = StageFrameX - bleed),
        contentPadding = PaddingValues(start = bleed, end = bleed, top = topPadding, bottom = bottomPadding),
        // Wide video, mix and server cards scale to 1.07, which pushes their focus ring about
        // 36mpx past the card edge; keep more than that between cards so the next card can't
        // cover the ring, and keep the same room at the row's ends so the list doesn't clip it.
        horizontalArrangement = if (centered) {
            Arrangement.spacedBy(40.mpx, Alignment.CenterHorizontally)
        } else {
            Arrangement.spacedBy(40.mpx)
        },
        content = content
    )
}

/** A row of song covers: OK plays the song and queues the rest of the row after it. */
@Composable
internal fun StageSongsRow(
    title: String,
    subtitle: String?,
    songs: List<Song>,
    labels: StageLabels,
    onInfo: (StageInfo) -> Unit,
    onPlay: (List<Song>, Int) -> Unit
) {
    if (songs.isEmpty()) return
    StageRow(title, subtitle) {
        itemsIndexed(songs, key = { index, song -> "${song.videoId}#$index" }) { index, song ->
            StageCard(
                title = song.title,
                subtitle = song.artist,
                artUrl = song.thumbnailUrl,
                menuSong = song,
                onFocus = { onInfo(song.toStageInfo(labels, title)) },
                onClick = { onPlay(songs, index) }
            )
        }
    }
}

/** Songs as the two-column list the mockup uses for Quick picks and Forgotten favorites. */
@Composable
private fun StageSongList(
    title: String,
    subtitle: String?,
    songs: List<Song>,
    labels: StageLabels,
    onInfo: (StageInfo) -> Unit,
    onPlay: (List<Song>, Int) -> Unit
) {
    if (songs.isEmpty()) return
    val shown = remember(songs) { songs.take(6) }
    Column(Modifier.fillMaxWidth().padding(bottom = 20.mpx)) {
        StageRowLabel(title = title, subtitle = subtitle)
        StageTwoColumn(shown) { index, song ->
            StageTrackRow(
                title = song.title,
                artist = song.artist,
                artUrl = song.thumbnailUrl,
                right = song.durationText,
                menuSong = song,
                onFocus = { onInfo(song.toStageInfo(labels, title)) },
                // The whole list queues behind the song, so the picks beyond the six still play.
                onClick = { onPlay(songs, index) }
            )
        }
    }
}

@Composable
private fun StageMixesRow(
    title: String,
    subtitle: String?,
    mixes: List<MusicCuratedMix>,
    labels: StageLabels,
    onInfo: (StageInfo) -> Unit,
    onPlay: (MusicCuratedMix) -> Unit
) {
    if (mixes.isEmpty()) return
    StageRow(title, subtitle) {
        itemsIndexed(mixes, key = { _, mix -> mix.id }) { _, mix ->
            StageCard(
                title = mix.name,
                subtitle = mix.artists.joinToString(" · "),
                artUrl = mix.tracks.firstOrNull()?.thumbnailUrl,
                onFocus = { onInfo(mix.toStageInfo(labels)) },
                onClick = { onPlay(mix) }
            )
        }
    }
}


/** A mood chip: a dot in the mood's own colour and its name. White with dark text when focused. */
@Composable
private fun StageMoodChip(
    mood: MoodGenre,
    onFocus: () -> Unit,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.06f else 1f, tween(140), label = "stageMoodScale")
    val dot = mood.stripeColor?.let { Color(it) } ?: MusicPalette.accentPurple
    Row(
        Modifier
            .height(88.mpx)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .stageRaised(focused, RoundedCornerShape(50))
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocus()
            }
            .clickable(onClick = onClick)
            .padding(horizontal = 36.mpx),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(20.mpx)
    ) {
        Box(
            Modifier
                .size(26.mpx)
                .clip(CircleShape)
                .background(dot.copy(alpha = 1f))
        )
        Text(
            text = mood.title,
            color = if (focused) StageFocusInk else StageInk,
            fontSize = 32.msp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}
