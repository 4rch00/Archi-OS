package com.nuvio.app.music

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.sp
import com.nuvio.app.music.engine.data.model.HomeShelf
import com.nuvio.app.music.engine.data.model.ShelfItem
import com.nuvio.app.music.engine.data.model.ShelfLayout
import com.nuvio.app.music.engine.data.model.Song
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/**
 * Music Home. The pinned "Home" title and the section name under it sit over a list that opens with the
 * featured banner and then draws the listener's rows in the order set in Customize Home. Each row picks the
 * layout that fits its data. A row with nothing to show is left out, and the first-run states are unchanged.
 */
@Composable
internal fun MusicHomeScreen(
    state: MusicHomeState,
    recentSongs: List<Song> = emptyList(),
    localPlaylists: List<StoredPlaylist> = emptyList(),
    gemini: MusicGeminiUiState = MusicGeminiUiState(),
    curation: MusicCuration = MusicCuration(),
    curationLoading: Boolean = false,
    homeRows: MusicHomeRowConfig = MusicHomeRowConfig(),
    onShelfItemClick: (HomeShelf, Int) -> Unit,
    onPlayShelfItem: (HomeShelf, Int) -> Unit,
    onPlayCurated: (List<Song>, Int) -> Unit = { _, _ -> },
    onOpenLocalPlaylist: (StoredPlaylist) -> Unit = {},
    onOpenGeminiAlbum: (GeminiAlbum) -> Unit = {},
    onHeroDetails: (ShelfItem) -> Unit,
    onIdentify: ((String) -> Unit)? = null,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    onCustomizeHome: (() -> Unit)? = null,
    /** Tapping a mood pill hands its search query here. The pill row only shows when this is set. */
    onMood: ((query: String) -> Unit)? = null,
    /** Opens the Liked page. The Liked tile in Recently played only shows when this is set. */
    onOpenLiked: (() -> Unit)? = null,
    /** How many songs the Liked tile says. When null it counts the songs liked on this phone. */
    likedCount: Int? = null,
    /** Opens the full Recently played page. The chevron on the Recently played and History headings only shows when this is set. */
    onOpenRecents: (() -> Unit)? = null,
    /** True on the phone, where the folded header sits over the page: Home then draws no title bar of its own. */
    orbHeader: Boolean = false,
    /** The status bar's height; on the phone the page runs behind it, so the banner and the list start below it. */
    statusTop: Dp = 0.dp,
    /** Room kept clear at the bottom for the mini player and the bar below it; the list scrolls on under them. */
    bottomInset: Dp = 0.dp,
    modifier: Modifier = Modifier
) {
    val hasPersonal = recentSongs.isNotEmpty() || localPlaylists.isNotEmpty() || !curation.isEmpty || curationLoading ||
        (gemini.enabled && (gemini.tracks.isNotEmpty() || gemini.albums.isNotEmpty()))
    when {
        state.loading && state.shelves.isEmpty() && !hasPersonal -> MusicLoading(modifier.fillMaxSize())
        state.error != null && state.shelves.isEmpty() && !hasPersonal ->
            MusicErrorState(state.error, onRetry, modifier)
        state.shelves.isEmpty() && !hasPersonal -> MusicEmptyState(
            title = stringResource(Res.string.music_ui_no_music_yet),
            message = stringResource(Res.string.music_ui_the_music_service_didn_t_send_anything_back_check_the_connec),
            modifier = modifier
        )
        else -> MusicHomeFeed(
            state = state,
            recentSongs = recentSongs,
            localPlaylists = localPlaylists,
            gemini = gemini,
            curation = curation,
            curationLoading = curationLoading,
            homeRows = homeRows,
            onShelfItemClick = onShelfItemClick,
            onPlayCurated = onPlayCurated,
            onOpenLocalPlaylist = onOpenLocalPlaylist,
            onOpenGeminiAlbum = onOpenGeminiAlbum,
            onHeroDetails = onHeroDetails,
            onIdentify = onIdentify,
            onLoadMore = onLoadMore,
            onCustomizeHome = onCustomizeHome,
            onMood = onMood,
            onOpenLiked = onOpenLiked,
            likedCount = likedCount,
            onOpenRecents = onOpenRecents,
            orbHeader = orbHeader,
            statusTop = statusTop,
            bottomInset = bottomInset,
            modifier = modifier
        )
    }
}

@Composable
private fun MusicHomeFeed(
    state: MusicHomeState,
    recentSongs: List<Song>,
    localPlaylists: List<StoredPlaylist>,
    gemini: MusicGeminiUiState,
    curation: MusicCuration,
    curationLoading: Boolean,
    homeRows: MusicHomeRowConfig,
    onShelfItemClick: (HomeShelf, Int) -> Unit,
    onPlayCurated: (List<Song>, Int) -> Unit,
    onOpenLocalPlaylist: (StoredPlaylist) -> Unit,
    onOpenGeminiAlbum: (GeminiAlbum) -> Unit,
    onHeroDetails: (ShelfItem) -> Unit,
    onIdentify: ((String) -> Unit)?,
    onLoadMore: () -> Unit,
    onCustomizeHome: (() -> Unit)?,
    onMood: ((query: String) -> Unit)?,
    onOpenLiked: (() -> Unit)?,
    likedCount: Int?,
    onOpenRecents: (() -> Unit)?,
    orbHeader: Boolean,
    statusTop: Dp,
    bottomInset: Dp,
    modifier: Modifier = Modifier
) {
    val localLiked by MusicLibrary.liked.collectAsState()
    val listenRevision by MusicListeningStore.revision.collectAsState()
    val likedTotal = likedCount ?: localLiked.size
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

    // What every row lists, worked out once per change of its sources.
    val content = remember(
        recentSongs, localLiked, localPlaylists, gemini.enabled, gemini.tracks, gemini.albums,
        curation, listenRevision, homeRows.heroKindsOff, onOpenLiked != null, state.shelves
    ) {
        val known = knownHomeSongs(
            recentSongs,
            localLiked.map { it.toSong() },
            localPlaylists.flatMap { playlist -> playlist.songs.map { it.toSong() } },
            curation.quickPicks,
            curation.onRepeat,
            curation.forgotten,
            curation.dailyMixes.flatMap { it.tracks },
            curation.because.flatMap { it.tracks },
        )
        buildMusicHomeContent(
            recents = recentSongs,
            likedTile = onOpenLiked != null,
            playlistCount = localPlaylists.size,
            geminiTrackCount = if (gemini.enabled) gemini.tracks.size else 0,
            geminiAlbumCount = if (gemini.enabled) gemini.albums.size else 0,
            curation = curation,
            listens = MusicListeningStore.allTracks(),
            known = known,
            heroKindsOff = homeRows.heroKindsOff,
            recommended = recommendedSongs(state.shelves, curation, MusicTasteSignals.blocked()),
        )
    }

    val heroShown = musicHomeHeroShown(homeRows, content)
    val serviceShelfById = state.shelves.associateBy(::serviceHomeRowId)
    val pinnedServiceShelves = homeRows.pinnedServiceShelves()
    val pinnedServiceIds = pinnedServiceShelves.mapTo(HashSet()) { it.id }
    val pinLocalPlaylists = homeRows.pinLibrary &&
        MusicHomeRow.PLAYLISTS in homeRows.visibleRows() && localPlaylists.isNotEmpty()
    val bodyRows = visibleMusicHomeRows(homeRows, content).filterNot { row ->
        when (row) {
            is MusicHomeSettingsRow.Personal -> pinLocalPlaylists && row.row == MusicHomeRow.PLAYLISTS
            is MusicHomeSettingsRow.Service -> row.shelf.id in pinnedServiceIds
        }
    }

    val recentlyPlayedTitle = stringResource(Res.string.music_home_row_recents)
    val yourPlaylistsTitle = stringResource(Res.string.music_home_your_playlists)
    val playlistTrackLabels = localPlaylists.map {
        stringResource(Res.string.music_home_playlist_tracks, it.songs.size)
    }
    val geminiPicksTitle = stringResource(Res.string.music_home_gemini_picks)
    val geminiCheckedNote = stringResource(Res.string.music_home_checked_youtube_music)
    val albumsForYouTitle = stringResource(Res.string.music_home_albums_for_you)
    val geminiBuildingText = stringResource(Res.string.music_home_gemini_building)
    val curationBuildingText = stringResource(Res.string.music_discover_refreshing)
    val quickPicksTitle = stringResource(Res.string.music_home_quick_picks)
    val quickPicksNote = stringResource(Res.string.music_recents_quick_picks_note)
    val forYouLabel = stringResource(Res.string.music_homex_label_for_you)
    val onRepeatTitle = stringResource(Res.string.music_home_on_repeat)
    val musicVideosTitle = stringResource(Res.string.music_ui_music_video)
    val forgottenTitle = stringResource(Res.string.music_home_forgotten_favorites)
    val becauseLabel = stringResource(Res.string.music_home_because_you_listened)
    val genreBecauseLabel = stringResource(Res.string.music_genres_label_because)
    val genreNewLabel = stringResource(Res.string.music_genres_label_new)
    val moreLikeLabel = stringResource(Res.string.music_homex_label_more_like)
    val mostPlayedTitle = stringResource(Res.string.music_homex_row_most_played)
    val recommendedTitle = stringResource(Res.string.music_homex_row_recommended)
    val historyTitle = stringResource(Res.string.music_homex_row_history)
    val liveShowsTitle = stringResource(Res.string.music_homex_row_live_shows)
    val newArtistsTitle = stringResource(Res.string.music_homex_row_new_artists)
    val artistListTitle = stringResource(Res.string.music_homex_row_artist_list)
    val likedTitle = stringResource(Res.string.music_lib_liked)
    val likedSubtitle = when (likedTotal) {
        0 -> stringResource(Res.string.music_home_liked_empty)
        1 -> stringResource(Res.string.music_lib_song_count_one)
        else -> stringResource(Res.string.music_lib_song_count, likedTotal)
    }
    val dailyMixTitles = curation.dailyMixes.mapIndexed { index, _ ->
        stringResource(Res.string.music_home_daily_mix_number, index + 1)
    }
    val becauseTitles = curation.because.map { feed ->
        stringResource(Res.string.music_home_because_you_listened_to, feed.title)
    }

    val likedLeading: (@Composable () -> Unit)? = if (onOpenLiked != null) {
        { HomeLikedCard(title = likedTitle, subtitle = likedSubtitle, onClick = onOpenLiked) }
    } else {
        null
    }
    val identifyTrailing: (@Composable () -> Unit)? = if (onIdentify != null) {
        { HomeIdentifyButton(onIdentify) }
    } else {
        null
    }

    val config = LocalConfiguration.current
    val density = LocalDensity.current
    // sideways the screen is short: the banner is kept to about half of it instead of filling it
    val sideways = config.screenWidthDp > config.screenHeightDp
    val heroHeight = if (sideways) {
        (config.screenHeightDp * 0.5f).dp.coerceIn(190.dp, 300.dp)
    } else {
        (config.screenHeightDp * 0.5f).dp.coerceIn(340.dp, 520.dp)
    }
    // the banner's picture runs up behind the folded header and the status bar, so it is taller by their height
    val heroTopInset = if (orbHeader) OrbHeaderInset + statusTop else 0.dp
    val heroPx = with(density) { (heroHeight + heroTopInset).toPx() }
    val headerPx = with(density) { HomePinnedHeaderHeight.toPx() }
    val heroOnScreen by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset < heroPx * 0.7f
        }
    }

    // ---- Block builders. Each returns one entry of the list; its title is what the pinned header shows
    // while it scrolls under it.
    fun songSquare(
        key: String,
        title: String,
        songs: List<Song>,
        label: String? = null,
        avatarUrl: String? = null,
        subtitle: String? = null,
        pinTitle: String = title,
    ) = HomeBlock(key, pinTitle) {
        val items = remember(songs) { songs.map { it.toCardItem() } }
        HomeSquareSection(
            title = title,
            items = items,
            onClick = { index -> onPlayCurated(songs, index) },
            label = label,
            avatarUrl = avatarUrl,
            subtitle = subtitle,
        )
    }

    fun songPaged(
        key: String,
        title: String,
        songs: List<Song>,
        ranked: Boolean = false,
        label: String? = null,
        labelCaps: Boolean = false,
        subtitle: String? = null,
        note: String? = null,
        onOpen: (() -> Unit)? = null,
    ) = HomeBlock(key, title) {
        val items = remember(songs) { songs.map { it.toCardItem() } }
        HomePagedSection(
            title = title,
            items = items,
            onClick = { index -> onPlayCurated(songs, index) },
            ranked = ranked,
            label = label,
            labelCaps = labelCaps,
            subtitle = subtitle,
            note = note,
            onOpen = onOpen,
        )
    }

    fun songWide(key: String, title: String, songs: List<Song>) = HomeBlock(key, title) {
        val items = remember(songs) { songs.map { it.toCardItem() } }
        HomeWideSection(
            title = title,
            items = items,
            onClick = { index -> onPlayCurated(songs, index) },
        )
    }

    fun playlistsBlock(key: String) = HomeBlock(key, yourPlaylistsTitle) {
        val items = remember(localPlaylists, playlistTrackLabels) {
            localPlaylists.mapIndexed { index, playlist ->
                MusicHomeCardItem(
                    id = playlist.id,
                    title = playlist.name,
                    subtitle = playlistTrackLabels.getOrElse(index) { "" },
                    coverUrl = playlist.songs.firstOrNull()?.thumbnailUrl,
                )
            }
        }
        HomeSquareSection(
            title = yourPlaylistsTitle,
            items = items,
            onClick = { index -> localPlaylists.getOrNull(index)?.let(onOpenLocalPlaylist) },
        )
    }

    fun serviceBlock(key: String, shelf: HomeShelf) = HomeBlock(key, shelf.title) {
        // a shelf of songs leaves out the mixes and compilation uploads YouTube puts in it; a tap still maps to its item
        val shown = remember(shelf) {
            shelf.items.withIndex().filter { (_, item) -> shelf.layout != ShelfLayout.LIST || !item.isMixOrCompilation() }
        }
        val items = remember(shown) { shown.map { it.value.toCardItem() } }
        val sub = shelf.subtitle.withoutMusicServiceBrand().takeIf { it.isNotBlank() }
        val click: (Int) -> Unit = { index -> shown.getOrNull(index)?.let { onShelfItemClick(shelf, it.index) } }
        when (shelf.layout) {
            ShelfLayout.CARDS -> HomeSquareSection(title = shelf.title, items = items, onClick = click, subtitle = sub)
            ShelfLayout.LIST -> HomePagedSection(title = shelf.title, items = items, onClick = click, subtitle = sub)
            ShelfLayout.VIDEO -> HomeWideSection(title = shelf.title, items = items, onClick = click, subtitle = sub)
        }
    }

    val blocks = buildList<HomeBlock> {
        if (heroShown) {
            add(
                HomeBlock("home-hero", null) {
                    MusicHomeHeroPager(
                        slides = content.heroSlides,
                        height = heroHeight + heroTopInset,
                        topInset = heroTopInset,
                        onScreen = heroOnScreen,
                        listScrolling = listState.isScrollInProgress,
                        onPlay = { slide -> onPlayCurated(slide.queue, 0) },
                        onOpen = { slide -> slide.open?.let(onHeroDetails) },
                    )
                }
            )
        }
        if (onMood != null) {
            add(
                HomeBlock("home-moods", null) {
                    MusicMoodPills(
                        onMood = onMood,
                        modifier = Modifier.padding(top = if (heroShown) 14.dp else 0.dp)
                    )
                }
            )
        }
        if (pinLocalPlaylists) add(playlistsBlock("pinned-personal-playlists"))
        for (row in pinnedServiceShelves) {
            val shelf = serviceShelfById[row.id] ?: continue
            add(serviceBlock("pinned-service-home-${row.id}", shelf))
        }
        for (entry in bodyRows) {
            when (entry) {
                is MusicHomeSettingsRow.Personal -> when (entry.row) {
                    MusicHomeRow.RECENTS -> add(
                        HomeBlock("personal-recents", recentlyPlayedTitle) {
                            val items = remember(recentSongs) { recentSongs.map { it.toCardItem() } }
                            HomeSquareSection(
                                title = recentlyPlayedTitle,
                                items = items,
                                onClick = { index -> onPlayCurated(recentSongs, index) },
                                onOpen = onOpenRecents,
                                leading = likedLeading,
                            )
                        }
                    )
                    MusicHomeRow.PLAYLISTS -> add(playlistsBlock("personal-playlists"))
                    MusicHomeRow.GEMINI_TRACKS -> add(
                        songPaged(
                            key = "gemini-tracks",
                            title = geminiPicksTitle,
                            songs = gemini.tracks,
                            subtitle = geminiCheckedNote,
                        )
                    )
                    MusicHomeRow.GEMINI_ALBUMS -> add(
                        HomeBlock("gemini-albums", albumsForYouTitle) {
                            val items = remember(gemini.albums) {
                                gemini.albums.map { album ->
                                    MusicHomeCardItem(
                                        id = album.id,
                                        title = album.name,
                                        subtitle = album.artist,
                                        coverUrl = album.artworkUrl,
                                    )
                                }
                            }
                            HomeSquareSection(
                                title = albumsForYouTitle,
                                items = items,
                                onClick = { index -> gemini.albums.getOrNull(index)?.let(onOpenGeminiAlbum) },
                            )
                        }
                    )
                    MusicHomeRow.QUICK_PICKS -> add(
                        songPaged(
                            key = "curated-quick-picks",
                            title = quickPicksTitle,
                            songs = curation.quickPicks,
                            label = forYouLabel,
                            labelCaps = true,
                            note = quickPicksNote,
                        )
                    )
                    MusicHomeRow.DAILY_MIXES -> curation.dailyMixes.forEachIndexed { index, mix ->
                        add(
                            songSquare(
                                key = "curated-daily-mix-${mix.id}",
                                title = dailyMixTitles[index],
                                songs = mix.tracks,
                                subtitle = mix.artists.joinToString(" · ").takeIf { it.isNotBlank() },
                            )
                        )
                    }
                    MusicHomeRow.MUSIC_VIDEOS ->
                        add(songWide("curated-music-videos", musicVideosTitle, curation.musicVideos))
                    MusicHomeRow.ON_REPEAT ->
                        add(songSquare("curated-on-repeat", onRepeatTitle, curation.onRepeat))
                    MusicHomeRow.BECAUSE -> curation.because.forEachIndexed { index, feed ->
                        add(
                            songSquare(
                                key = "curated-because-$index",
                                title = feed.title,
                                songs = feed.tracks,
                                label = becauseLabel,
                                pinTitle = becauseTitles[index],
                            )
                        )
                    }
                    MusicHomeRow.GENRES -> curation.genreRows.forEachIndexed { index, genre ->
                        add(
                            songSquare(
                                key = "curated-genre-$index",
                                title = genre.name,
                                songs = genre.tracks,
                                label = if (genre.isNew) genreNewLabel else genreBecauseLabel,
                            )
                        )
                    }
                    MusicHomeRow.FORGOTTEN ->
                        add(songSquare("curated-forgotten", forgottenTitle, curation.forgotten))
                    MusicHomeRow.RECOMMENDED -> add(
                        songPaged(
                            key = "home-recommended",
                            title = recommendedTitle,
                            songs = content.recommended,
                            label = forYouLabel,
                        )
                    )
                    MusicHomeRow.MOST_PLAYED -> add(
                        songPaged(
                            key = "home-most-played",
                            title = mostPlayedTitle,
                            songs = content.mostPlayed,
                            ranked = true,
                        )
                    )
                    MusicHomeRow.HISTORY -> add(
                        songPaged(
                            key = "home-history",
                            title = historyTitle,
                            songs = content.history,
                            onOpen = onOpenRecents,
                        )
                    )
                    MusicHomeRow.MORE_LIKE -> content.moreLike.forEachIndexed { index, section ->
                        add(
                            songSquare(
                                key = "home-more-like-$index",
                                title = section.artist,
                                songs = section.songs,
                                label = moreLikeLabel,
                                avatarUrl = section.avatarUrl,
                                pinTitle = "$moreLikeLabel ${section.artist}",
                            )
                        )
                    }
                    MusicHomeRow.LIVE_SHOWS ->
                        add(songWide("home-live-shows", liveShowsTitle, content.liveShows))
                    MusicHomeRow.NEW_FROM_ARTISTS -> add(
                        HomeBlock("home-new-from-artists", newArtistsTitle) {
                            val releases = content.newReleases
                            val items = remember(releases) {
                                releases.map { release ->
                                    MusicHomeCardItem(
                                        id = release.browseId,
                                        title = release.title,
                                        subtitle = listOfNotNull(
                                            release.artist.takeIf { it.isNotBlank() },
                                            release.year?.toString(),
                                        ).joinToString(" · "),
                                        coverUrl = release.thumbnailUrl,
                                    )
                                }
                            }
                            HomeArtworkSection(
                                title = newArtistsTitle,
                                items = items,
                                onClick = { index ->
                                    releases.getOrNull(index)?.let { release ->
                                        onHeroDetails(
                                            ShelfItem(
                                                title = release.title,
                                                subtitle = release.artist,
                                                thumbnailUrl = release.thumbnailUrl,
                                                videoId = null,
                                                browseId = release.browseId,
                                            )
                                        )
                                    }
                                },
                            )
                        }
                    )
                    MusicHomeRow.ARTIST_LIST -> content.artistList?.let { list ->
                        add(
                            HomeBlock("home-artist-list", artistListTitle) {
                                Box(Modifier.fillMaxWidth().padding(top = HomeSectionGap)) {
                                    HomeArtistListCard(
                                        title = artistListTitle,
                                        avatarUrl = list.artists.firstOrNull()?.thumbnailUrl,
                                        artists = list.artists,
                                        songs = list.songs,
                                        onArtist = { artist ->
                                            onHeroDetails(
                                                ShelfItem(
                                                    title = artist.name,
                                                    subtitle = "",
                                                    thumbnailUrl = artist.thumbnailUrl,
                                                    videoId = null,
                                                    browseId = artist.browseId,
                                                )
                                            )
                                        },
                                        onSong = { index -> onPlayCurated(list.songs, index) },
                                    )
                                }
                            }
                        )
                    }
                    MusicHomeRow.HERO -> Unit
                }
                is MusicHomeSettingsRow.Service -> {
                    val shelf = serviceShelfById[entry.shelf.id] ?: continue
                    add(serviceBlock("service-home-${entry.shelf.id}", shelf))
                }
            }
        }
        if (gemini.generating) {
            add(
                HomeBlock("gemini-building", null) {
                    Text(
                        text = geminiBuildingText,
                        color = MusicPalette.textMuted,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 26.dp, vertical = 12.dp)
                    )
                }
            )
        }
        if (state.loadingMore) {
            add(
                HomeBlock("loading-more", null) {
                    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                        androidx.compose.material3.CircularProgressIndicator(
                            color = MusicPalette.accent,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }
            )
        }
        if (curationLoading) {
            add(
                HomeBlock("curation-building", null) {
                    Text(
                        text = curationBuildingText,
                        color = MusicPalette.textMuted,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 26.dp, vertical = 12.dp)
                    )
                }
            )
        }
        if (onCustomizeHome != null) {
            add(
                HomeBlock("home-customize", null) {
                    HomeCustomizeEntry(
                        label = stringResource(Res.string.music_home_customize_button),
                        topPadding = HomeSectionGap,
                        onClick = onCustomizeHome,
                    )
                }
            )
        }
    }

    // The name the pinned header shows: the last titled block whose top has reached the header, once the
    // page has scrolled at all.
    val titlesByKey = blocks.mapNotNull { block -> block.title?.let { block.key to it } }.toMap()
    val titles by rememberUpdatedState(titlesByKey)
    val sectionLabel by remember {
        derivedStateOf {
            val scrolled = listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0
            if (!scrolled) {
                null
            } else {
                val hit = listState.layoutInfo.visibleItemsInfo.lastOrNull { info ->
                    val key = info.key
                    key is String && titles.containsKey(key) && info.offset <= headerPx
                }
                (hit?.key as? String)?.let { titles[it] }
            }
        }
    }

    Box(modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            // The banner runs up under the pinned title; without one the list starts below it.
            contentPadding = PaddingValues(
                top = if (heroShown) 0.dp else if (orbHeader) OrbHeaderInset + statusTop else HomePinnedHeaderHeight,
                bottom = 18.dp + bottomInset
            ),
        ) {
            items(items = blocks, key = { it.key }) { block -> block.content() }
        }
        // the phone's folded header already carries the title, so Home draws no bar of its own under it
        if (!orbHeader) MusicHomePinnedHeader(
            sectionLabel = sectionLabel,
            scrim = {
                if (listState.firstVisibleItemIndex > 0) {
                    1f
                } else {
                    val span = if (heroShown) heroPx * 0.5f else 80f
                    (listState.firstVisibleItemScrollOffset / span).coerceIn(0f, 1f)
                }
            },
            modifier = Modifier.align(Alignment.TopStart),
            trailing = identifyTrailing,
        )
    }
}
