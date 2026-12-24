package com.nuvio.app.music

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import com.nuvio.app.music.engine.data.model.BrowseItem
import com.nuvio.app.music.engine.data.model.BrowseType
import com.nuvio.app.music.engine.data.model.SearchFilter
import com.nuvio.app.music.engine.data.model.SearchResult
import com.nuvio.app.music.engine.data.model.Song
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun MusicSearchScreen(
    state: MusicSearchState,
    onQueryChange: (String) -> Unit,
    onSubmit: (String) -> Unit,
    onFilterChange: (SearchFilter) -> Unit,
    onTrackClick: (Song) -> Unit,
    onBrowseClick: (BrowseItem) -> Unit,
    onLoadMore: () -> Unit,
    onOpenExplore: () -> Unit = {},
    onSourceChange: (MusicSearchSource) -> Unit = {},
    onRecentSongClick: ((Song) -> Unit)? = null,
    explore: MusicExploreState = MusicExploreState(),
    curation: MusicCuration = MusicCuration(),
    recommended: List<Song> = emptyList(),
    onMoodClick: (com.nuvio.app.music.engine.data.model.MoodGenre) -> Unit = {},
    onPlayCurated: (List<Song>, Int) -> Unit = { _, _ -> },
    onRetryExplore: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val boxFocus = remember { FocusRequester() }
    val textFocus = remember { FocusRequester() }
    val firstFilterFocus = remember { FocusRequester() }
    var editing by remember { mutableStateOf(false) }
    var showRecognition by remember { mutableStateOf(false) }
    var boxFocused by remember { mutableStateOf(false) }
    val playback by MusicPlayer.state.collectAsState()
    val micLabel = stringResource(Res.string.music_recognition_title)
    val recents by MusicRecentSearchesStore.entries.collectAsState()
    val visibleRecents = remember(recents) { MusicRecentSearchesLogic.visible(recents) }
    // With an empty box the screen shows Recent; the filters, source and results come with a query.
    val idle = state.query.isBlank()
    val openSong: (Song) -> Unit = { song ->
        MusicRecentSearchesStore.recordSong(song)
        onTrackClick(song)
    }
    val openBrowse: (BrowseItem) -> Unit = { item ->
        MusicRecentSearchesStore.recordBrowse(item)
        onBrowseClick(item)
    }
    val searchFor: (String) -> Unit = { text ->
        keyboard?.hide()
        editing = false
        onQueryChange(text)
        onSubmit(text)
    }

    LaunchedEffect(editing) {
        if (editing) runCatching { textFocus.requestFocus() }
    }

    // results go back to the moods and genres before Back leaves Search
    BackHandler(enabled = !idle) {
        keyboard?.hide()
        onQueryChange("")
    }
    BackHandler(enabled = editing) {
        editing = false
        keyboard?.hide()
    }

    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    // Albums, Artists and Playlists on their own are shown as a grid of tiles; everything else is a list.
    val gridMode = state.filter == SearchFilter.ALBUMS ||
        state.filter == SearchFilter.ARTISTS ||
        state.filter == SearchFilter.PLAYLISTS
    val listNearEnd by remember {
        derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= listState.layoutInfo.totalItemsCount - 3
        }
    }
    val gridNearEnd by remember {
        derivedStateOf {
            val last = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= gridState.layoutInfo.totalItemsCount - 3
        }
    }
    val nearEnd = if (gridMode) gridNearEnd else listNearEnd
    LaunchedEffect(nearEnd, state.rows.size, gridMode) {
        if (nearEnd && state.submitted && !idle) onLoadMore()
    }

    Column(modifier.fillMaxSize()) {
        // ---- search box: one rounded field with the single coloured mic button inside ----
        Box(
            Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = 14.dp)
                .height(56.dp)
                .clip(RoundedCornerShape(musicCorner(28.dp)))
                .background(MusicPalette.surfaceRaised)
                .border(
                    2.dp,
                    if (boxFocused || editing) MusicPalette.accent else Color.Transparent,
                    RoundedCornerShape(musicCorner(28.dp))
                )
                .focusProperties { if (!idle) down = firstFilterFocus }
                .focusRequester(boxFocus)
                .onFocusChanged { boxFocused = it.isFocused }
                .clickable {
                    editing = true
                    runCatching { textFocus.requestFocus() }
                    keyboard?.show()
                }
                .padding(horizontal = 18.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(end = 36.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (editing || !idle) {
                    // back out of the search: close the keyboard and empty the box, which shows the moods again
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(Res.string.action_back),
                        tint = MusicPalette.textSecondary,
                        modifier = Modifier
                            .size(24.dp)
                            .clickable {
                                keyboard?.hide()
                                editing = false
                                onQueryChange("")
                            }
                    )
                } else {
                    Icon(
                        Icons.Default.Search,
                        contentDescription = null,
                        tint = MusicPalette.textSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
                BasicTextField(
                    value = state.query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = TextStyle(
                        color = MusicPalette.text,
                        fontSize = 16.sp,
                        fontFamily = MusicSans
                    ),
                    cursorBrush = SolidColor(MusicPalette.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {
                        keyboard?.hide()
                        editing = false
                        onSubmit(state.query)
                        runCatching { firstFilterFocus.requestFocus() }
                    }),
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(textFocus)
                        .focusProperties { canFocus = editing }
                        .onFocusChanged {
                            if (!it.isFocused && editing) editing = false
                        },
                    decorationBox = { inner ->
                        if (state.query.isEmpty()) {
                            Text(
                                text = stringResource(Res.string.music_ui_search_songs_albums_artists_and_playlists),
                                color = MusicPalette.textMuted,
                                fontSize = 16.sp
                            )
                        }
                        inner()
                    }
                )
            }
            if (!editing) {
                Box(
                    Modifier
                        .matchParentSize()
                        .clickable {
                            editing = true
                            runCatching { textFocus.requestFocus() }
                            keyboard?.show()
                        }
                )
            }
            Box(
                Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 5.dp)
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(MusicPalette.accent)
                    .semantics {
                        role = Role.Button
                        contentDescription = micLabel
                    }
                    .clickable {
                        keyboard?.hide()
                        showRecognition = true
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Default.Mic,
                    contentDescription = null,
                    tint = MusicPalette.background,
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        if (showRecognition) {
            MusicRecognitionSheet(
                onResult = { title, artist ->
                    showRecognition = false
                    val query = listOf(title, artist).filter { it.isNotBlank() }.joinToString(" ")
                    onQueryChange(query)
                    onSubmit(query)
                },
                onDismiss = { showRecognition = false }
            )
        }

        // ---- filter pills: one row that scrolls sideways when it runs out of width ----
        if (!idle) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, top = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SearchFilter.entries.forEachIndexed { index, filter ->
                    MusicPill(
                        label = filter.label,
                        selected = state.filter == filter,
                        compact = true,
                        onClick = { onFilterChange(filter) },
                        modifier = if (index == 0) Modifier.focusRequester(firstFilterFocus) else Modifier
                    )
                }
            }

            // "Results from Everywhere": only when something besides the online catalog is set up.
            if (state.availableSources.size > 2) {
                MusicSearchSourceRow(
                    selected = state.source,
                    available = state.availableSources,
                    onSelect = onSourceChange,
                    modifier = Modifier.padding(top = 4.dp)
                )
                if (state.webDavIndexing &&
                    (state.source == MusicSearchSource.WEBDAV || state.source == MusicSearchSource.EVERYWHERE) &&
                    MusicSearchSource.WEBDAV in state.availableSources
                ) {
                    Text(
                        text = stringResource(Res.string.music_search_webdav_indexing),
                        color = MusicPalette.textMuted,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .padding(start = 20.dp, end = 20.dp, top = 2.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite }
                    )
                }
            }
        }

        if (state.suggestions.isNotEmpty() && state.query.isNotBlank()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 10.dp)
            ) {
                itemsIndexed(state.suggestions) { _, suggestion ->
                    SuggestionPill(suggestion) {
                        keyboard?.hide()
                        editing = false
                        onQueryChange(suggestion)
                        onSubmit(suggestion)
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        when {
            // nothing typed and the box shut: the moods and genres, the way Explore used to be, now part of Search
            idle && !editing && (explore.sections.isNotEmpty() || curation.genreRows.isNotEmpty() ||
                explore.loading || explore.error != null) -> SearchExploreContent(
                explore = explore,
                curation = curation,
                onMoodClick = onMoodClick,
                onPlayCurated = onPlayCurated,
                onRetry = onRetryExplore,
                modifier = Modifier.weight(1f).fillMaxWidth()
            )
            // the box is open and empty: recommended songs, with the recent searches under them
            idle -> {
                val playRecommended: (Song) -> Unit = { song ->
                    MusicRecentSearchesStore.recordSong(song)
                    val play = onRecentSongClick
                    if (play != null) play(song) else searchFor("${song.title} ${song.artist}".trim())
                }
                if (visibleRecents.isEmpty() && recommended.isEmpty()) {
                    MusicEmptyState(
                        title = stringResource(Res.string.music_ui_search_music),
                        message = stringResource(Res.string.music_ui_find_a_song_an_album_an_artist_or_a_playlist),
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    MusicRecentSearchesList(
                        entries = visibleRecents,
                        onQueryClick = searchFor,
                        onSongClick = { song ->
                            MusicRecentSearchesStore.recordSong(song)
                            val play = onRecentSongClick
                            if (play != null) play(song) else searchFor("${song.title} ${song.artist}".trim())
                        },
                        onBrowseClick = openBrowse,
                        onRemove = MusicRecentSearchesStore::remove,
                        onClear = MusicRecentSearchesStore::clear,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        header = { SearchRecommendedSection(songs = recommended, onSongClick = playRecommended) }
                    )
                }
            }
            // Addon answers can arrive before YouTube's; show them instead of hiding the list.
            state.loading && state.rows.isEmpty() -> MusicLoading(Modifier.weight(1f).fillMaxWidth())
            !state.submitted -> MusicEmptyState(
                title = stringResource(Res.string.music_ui_search_music),
                message = stringResource(Res.string.music_ui_find_a_song_an_album_an_artist_or_a_playlist),
                modifier = Modifier.weight(1f)
            )
            state.error != null && state.rows.isEmpty() -> MusicErrorState(
                message = state.error,
                onRetry = { onSubmit(state.query) },
                modifier = Modifier.weight(1f)
            )
            state.rows.isEmpty() -> {
                val songsOnly = !MusicSearchScope.usesOnline(state.source) &&
                    !MusicSearchScope.extraSourceAnswers(state.source, state.filter)
                MusicEmptyState(
                    title = stringResource(Res.string.music_ui_no_results),
                    message = if (songsOnly) {
                        stringResource(
                            if (state.source == MusicSearchSource.NAVIDROME) {
                                Res.string.music_search_source_navidrome_limits
                            } else {
                                Res.string.music_search_source_songs_only
                            },
                            musicSearchSourceLabel(state.source)
                        )
                    } else {
                        stringResource(Res.string.music_ui_nothing_matched, state.query)
                    },
                    modifier = Modifier.weight(1f)
                )
            }
            else -> {
                val groups = remember(state.rows) { groupSearchRows(state.rows) }
                // Albums and artists sit in sideways tile rows in the mixed view; a single-type filter
                // shows them as a grid of tiles.
                val tiles = state.filter == SearchFilter.ALL
                val gridItems = when (state.filter) {
                    SearchFilter.ALBUMS -> groups.albums
                    SearchFilter.ARTISTS -> groups.artists
                    SearchFilter.PLAYLISTS -> groups.playlists
                    else -> emptyList()
                }
                val songsLabel = stringResource(Res.string.music_search_section_songs)
                val albumsLabel = stringResource(Res.string.music_search_section_albums)
                val artistsLabel = stringResource(Res.string.music_search_section_artists)
                val playlistsLabel = stringResource(Res.string.music_search_section_playlists)
                val moreLabel = stringResource(Res.string.music_search_section_more)
                Column(Modifier.weight(1f).fillMaxWidth()) {
                    if (gridMode && gridItems.isNotEmpty()) {
                        val round = state.filter == SearchFilter.ARTISTS
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(if (round) 110.dp else 160.dp),
                            state = gridState,
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 24.dp + LocalMusicListBottomInset.current),
                            horizontalArrangement = Arrangement.spacedBy(if (round) 10.dp else 14.dp),
                            verticalArrangement = Arrangement.spacedBy(18.dp)
                        ) {
                            items(
                                count = gridItems.size,
                                key = { index -> "g:${gridItems[index].browseId}#$index" }
                            ) { index ->
                                val item = gridItems[index]
                                MusicSearchGridTile(
                                    item = item,
                                    round = round,
                                    onClick = { openBrowse(item) }
                                )
                            }
                            if (state.loadingMore) {
                                item(
                                    key = "search-loading-more",
                                    span = { GridItemSpan(maxLineSpan) }
                                ) {
                                    Box(
                                        Modifier.fillMaxWidth().padding(20.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        androidx.compose.material3.CircularProgressIndicator(
                                            color = MusicPalette.accent,
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(24.dp)
                                        )
                                    }
                                }
                            }
                        }
                    } else LazyColumn(
                        state = listState,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(bottom = 24.dp + LocalMusicListBottomInset.current),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        groups.top?.let { top ->
                            item(key = "top:${top.videoId}") {
                                Box(Modifier.padding(horizontal = 20.dp)) {
                                    TopResultCard(song = top, onClick = { openSong(top) })
                                }
                            }
                        }
                        if (groups.songs.isNotEmpty()) {
                            item(key = "label-songs") { SearchSectionLabel(text = songsLabel) }
                            itemsIndexed(
                                groups.songs,
                                key = { index, song -> "t:${song.videoId}#$index" }
                            ) { _, song ->
                                Box(Modifier.padding(horizontal = 20.dp)) {
                                    TrackResult(
                                        song = song,
                                        state = state,
                                        playingSongId = playback.song?.videoId,
                                        playing = playback.isPlaying,
                                        onTrackClick = openSong
                                    )
                                }
                            }
                        }
                        browseSection("albums", albumsLabel, groups.albums, tiles, false, openBrowse)
                        browseSection("artists", artistsLabel, groups.artists, tiles, true, openBrowse)
                        browseSection("playlists", playlistsLabel, groups.playlists, false, false, openBrowse)
                        browseSection("other", moreLabel, groups.others, false, false, openBrowse)
                        if (state.loadingMore) {
                            item(key = "search-loading-more") {
                                Box(
                                    Modifier.fillMaxWidth().padding(20.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    androidx.compose.material3.CircularProgressIndicator(
                                        color = MusicPalette.accent,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Search rows sorted into the sections the page shows, each in the order it arrived. */
private class SearchGroups(
    val top: Song?,
    val songs: List<Song>,
    val albums: List<BrowseItem>,
    val artists: List<BrowseItem>,
    val playlists: List<BrowseItem>,
    val others: List<BrowseItem>,
)

private fun groupSearchRows(rows: List<SearchResult>): SearchGroups {
    var top: Song? = null
    val songs = mutableListOf<Song>()
    val albums = mutableListOf<BrowseItem>()
    val artists = mutableListOf<BrowseItem>()
    val playlists = mutableListOf<BrowseItem>()
    val others = mutableListOf<BrowseItem>()
    rows.forEach { row ->
        when (row) {
            is SearchResult.TopTrack -> {
                if (top == null) {
                    top = row.song
                } else {
                    songs.add(row.song)
                }
            }
            is SearchResult.Track -> {
                songs.add(row.song)
            }
            is SearchResult.Browse -> {
                when (row.item.type) {
                    BrowseType.ALBUM -> albums.add(row.item)
                    BrowseType.ARTIST -> artists.add(row.item)
                    BrowseType.PLAYLIST -> playlists.add(row.item)
                    BrowseType.OTHER -> others.add(row.item)
                }
            }
        }
    }
    return SearchGroups(top, songs, albums, artists, playlists, others)
}

/** One labelled group of albums, artists, playlists or other pages: a tile row, or a list down the page. */
private fun LazyListScope.browseSection(
    key: String,
    label: String,
    items: List<BrowseItem>,
    asTiles: Boolean,
    round: Boolean,
    onClick: (BrowseItem) -> Unit
) {
    if (items.isEmpty()) return
    item(key = "label-$key") { SearchSectionLabel(text = label) }
    if (asTiles) {
        item(key = "tiles-$key") {
            MusicSearchTileRow(items = items, round = round, onClick = onClick)
        }
    } else {
        itemsIndexed(items, key = { index, item -> "b:${item.browseId}#$index" }) { _, item ->
            Box(Modifier.padding(horizontal = 20.dp)) {
                MusicBrowseRow(
                    title = item.title,
                    subtitle = item.subtitle,
                    thumbnailUrl = item.thumbnailUrl,
                    type = item.type,
                    onClick = { onClick(item) }
                )
            }
        }
    }
}

@Composable
private fun SearchSectionLabel(text: String) {
    Text(
        text = text.uppercase(),
        color = MusicPalette.textMuted,
        fontSize = 13.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.9.sp,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 6.dp)
    )
}

/** The top hit as one flat charcoal card: cover, big title, and a white Play pill. */
@Composable
private fun TopResultCard(
    song: Song,
    onClick: () -> Unit
) {
    val playLabel = stringResource(Res.string.action_play)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
            .clip(RoundedCornerShape(musicCorner(28.dp)))
            .background(MusicPalette.surface)
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        MusicArtwork(
            url = song.thumbnailUrl,
            modifier = Modifier.size(76.dp),
            cornerRadius = 20.dp,
            iconSize = 28.dp
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = song.title,
                color = MusicPalette.text,
                fontFamily = MusicDisplay,
                fontSize = 22.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.6).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = song.artist.withoutChannelHandles(),
                color = MusicPalette.textSecondary,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier
                    .height(44.dp)
                    .clip(CircleShape)
                    .background(Color.White)
                    .semantics {
                        role = Role.Button
                        contentDescription = playLabel
                    }
                    .clickable(onClick = onClick)
                    .padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = MusicPalette.background,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = playLabel,
                    color = MusicPalette.background,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun TrackResult(
    song: Song,
    state: MusicSearchState,
    playingSongId: String?,
    playing: Boolean,
    onTrackClick: (Song) -> Unit
) {
    val index = state.songs.indexOfFirst { it.videoId == song.videoId }.coerceAtLeast(0)
    MusicTrackRow(
        song = song,
        index = index,
        isCurrent = playingSongId == song.videoId,
        isPlaying = playing && playingSongId == song.videoId,
        onClick = { onTrackClick(song) }
    )
}

@Composable
private fun SuggestionPill(
    text: String,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (focused) MusicPalette.surfaceFocused else MusicPalette.surface)
            .border(
                2.dp,
                if (focused) MusicPalette.text else MusicPalette.border,
                RoundedCornerShape(50)
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .heightIn(min = 44.dp)
            .padding(horizontal = 16.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = MusicPalette.text,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** The way into Explore (moods, new releases, artists to try), shown before anything is searched. */
@Composable
private fun ExploreEntry(onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(musicCorner(24.dp))
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .heightIn(min = 64.dp)
            .clip(shape)
            .background(MusicPalette.surface)
            .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent, shape)
            .semantics { role = Role.Button }
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(
            Icons.Default.Explore,
            contentDescription = null,
            tint = MusicPalette.text,
            modifier = Modifier.size(24.dp)
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(Res.string.music_tab_explore),
                color = MusicPalette.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = stringResource(Res.string.music_explore_entry_detail),
                color = MusicPalette.textSecondary,
                fontSize = 13.sp
            )
        }
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MusicPalette.textMuted,
            modifier = Modifier.size(22.dp)
        )
    }
}
