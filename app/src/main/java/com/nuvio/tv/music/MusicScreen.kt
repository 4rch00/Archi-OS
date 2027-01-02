package com.nuvio.tv.music

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import android.content.Context
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.tv.keyboard.KeyboardDialog as Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalTextStyle
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.YtMusicRepository
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.model.Song
import com.nuvio.tv.youtube.YouTubeAccountViewModel
import com.nuvio.tv.LocalOpenSidebar
import com.nuvio.tv.LocalSidebarExpanded
import com.nuvio.tv.domain.model.SectionScale
import com.nuvio.tv.domain.model.SectionScales
import com.nuvio.tv.ui.scale.LocalSectionScales
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The music video on screen: [video] belongs to the song [songId], and is null while that is looked up. */
private data class MusicVideoRequest(val songId: String?, val video: Song?)

/** A track that can have a music video on YouTube. */
private fun Song.hasMusicVideo(): Boolean =
    localUri == null &&
        !videoId.startsWith("local:") &&
        !videoId.startsWith("webdav:") &&
        !videoId.startsWith("navidrome:")

/**
 * The Music section: YouTube Music browsing, search and an audio-first player, in BitChord's
 * Apple-Music-inspired layout.
 *
 * Ported from BitChord (GPL-3.0); see the Credits section of the README.
 */
@Composable
fun MusicScreen(
    viewModel: MusicViewModel = hiltViewModel()
) {
    val rawState by viewModel.state.collectAsState()
    val dislikedKeys by MusicSettings.disliked.collectAsState()
    val state = remember(rawState, dislikedKeys) { rawState.withoutDisliked(dislikedKeys) }
    val playback by MusicPlayer.stableState.collectAsState()
    val liked by MusicLibrary.liked.collectAsState()
    val followedArtists by MusicSaved.artists.collectAsState()
    val recents by MusicLibrary.recents.collectAsState()
    val playlists by MusicLibrary.playlists.collectAsState()
    val homeRows by MusicHomeRows.config.collectAsState()
    val pins by MusicPins.items.collectAsState()
    var cardMenu by remember { mutableStateOf<StageCardMenuRequest?>(null) }
    val spotifySync by MusicSpotifyWebSync.state.collectAsState()
    val party by MusicPartyManager.state.collectAsState()
    val accountViewModel: YouTubeAccountViewModel = hiltViewModel()
    val geminiViewModel: MusicGeminiViewModel = hiltViewModel()
    val gemini by geminiViewModel.state.collectAsState()
    // Music keeps its own YouTube profile choice, separate from OneTube's.
    remember(accountViewModel) { accountViewModel.useScope(com.nuvio.tv.youtube.AccountScope.MUSIC) }
    val account by accountViewModel.state.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showNowPlaying by remember { mutableStateOf(false) }
    var musicVideo by remember { mutableStateOf<MusicVideoRequest?>(null) }
    var musicVideoMinimized by remember { mutableStateOf(false) }
    var nowPlayingHadSong by remember { mutableStateOf(false) }
    LaunchedEffect(showNowPlaying, playback.song) {
        if (!showNowPlaying) {
            nowPlayingHadSong = false
        } else if (playback.song != null) {
            nowPlayingHadSong = true
        } else if (nowPlayingHadSong) {
            nowPlayingHadSong = false
            showNowPlaying = false
        }
    }
    var showSettings by remember { mutableStateOf(false) }
    var showDownloads by remember { mutableStateOf(false) }
    var showParty by remember { mutableStateOf(false) }
    var showWebDav by remember { mutableStateOf(false) }
    var showIntegrations by remember { mutableStateOf(false) }
    var showSources by remember { mutableStateOf(false) }
    var showNavidrome by remember { mutableStateOf(false) }
    var showEmby by remember { mutableStateOf(false) }
    // True while a server library was opened from the Servers tab, so Back returns there.
    var serversOrigin by remember { mutableStateOf(false) }
    val connectedServers = rememberConnectedServers()
    // Tab choices live in Settings. Read them before the first frame so the bar does not jump.
    remember { MusicSettings.init(context) }
    val tabOrder by MusicSettings.tabOrder.collectAsState()
    val tabsHidden by MusicSettings.tabsHidden.collectAsState()
    val combinePages by MusicSettings.combineDiscoverExplore.collectAsState()
    val integrationsInSettings by MusicSettings.integrationsInSettings.collectAsState()
    val backActionIndex by MusicSettings.backActionIndex.collectAsState()
    val visibleTabs = remember(connectedServers.isEmpty(), tabOrder, tabsHidden, combinePages) {
        tabOrder.filter {
            (it !in tabsHidden || it == MusicTab.HOME) &&
                (it != MusicTab.SERVERS || connectedServers.isNotEmpty()) &&
                !(combinePages && it == MusicTab.EXPLORE)
        }
    }
    var topBarFocused by remember { mutableStateOf(false) }
    var dockFocused by remember { mutableStateOf(false) }
    var showAccount by remember { mutableStateOf(false) }
    // Bumped by the remote's mic key from any page; Search starts listening when it sees it change.
    var voiceTrigger by remember { mutableStateOf(0) }
    // Bumped to rebuild Home from its first row, for Back set to "Go to Home".
    var homeResetKey by remember { mutableStateOf(0) }
    var lastAccountKey by remember { mutableStateOf<String?>(null) }
    var openPlaylistId by remember { mutableStateOf<String?>(null) }
    var namingPlaylist by remember { mutableStateOf(false) }
    val topNavFocus = remember { FocusRequester() }
    // The top-bar button last used to open a sheet or page, so Back returns focus to it.
    val topTargetFocus = remember { StageTopTarget.entries.associateWith { FocusRequester() } }
    var lastTopTarget by remember { mutableStateOf<StageTopTarget?>(null) }
    val miniPlayerFocus = remember { FocusRequester() }
    val dockFocus = remember { FocusRequester() }
    val openNuvioSidebar = LocalOpenSidebar.current
    val sidebarExpanded = LocalSidebarExpanded.current
    // likes made as music videos are listed as their songs; a downloaded one stays as it was saved
    val songVersions by MusicLikedVersions.songs.collectAsState()
    val preferSongs by MusicSettings.preferSongVersions.collectAsState()
    val savedDownloads by MusicDownloads.state.collectAsState()
    val downloadedIds = remember(savedDownloads.completed) { savedDownloads.completed.mapTo(HashSet()) { it.song.videoId } }
    val shownVersions = if (preferSongs) songVersions else emptyMap()
    val likedSongs = remember(liked, dislikedKeys, shownVersions, downloadedIds) {
        MusicLikedVersions.shown(liked.map { it.toSong() }, shownVersions, downloadedIds).withoutDislikedSongs(dislikedKeys)
    }
    val accountLikedSongs = remember(state.accountLibrary.liked, dislikedKeys, shownVersions, downloadedIds) {
        MusicLikedVersions.shown(state.accountLibrary.liked, shownVersions, downloadedIds).withoutDislikedSongs(dislikedKeys)
    }
    // One Liked list: this library's (the one that syncs), then what only the YouTube account has.
    val allLikedSongs = remember(likedSongs, accountLikedSongs) {
        val ids = likedSongs.mapTo(HashSet()) { it.videoId }
        val keys = likedSongs.mapTo(HashSet()) { MusicMatchKeys.song(it.title, it.artist) }
        likedSongs + accountLikedSongs.filter { it.videoId !in ids && MusicMatchKeys.song(it.title, it.artist) !in keys }
    }
    val recentSongs = remember(recents, dislikedKeys) {
        recents.map { it.toSong() }.withoutDislikedSongs(dislikedKeys)
    }
    val visiblePlaylists = remember(playlists, dislikedKeys) {
        playlists.map { it.withoutDisliked(dislikedKeys) }
    }
    val visiblePins = remember(pins, dislikedKeys) {
        pins.withoutDislikedShelfItems(dislikedKeys)
    }
    val visibleGemini = remember(gemini, dislikedKeys) {
        gemini.withoutDisliked(dislikedKeys)
    }
    val openPlaylist = visiblePlaylists.firstOrNull { it.id == openPlaylistId }

    // A TV treats a paused video surface as idle and starts its screensaver. Keep the window
    // awake while music is actually playing (or between tracks), while a party is waiting for
    // guests, and let it sleep again when playback stops or the Music section is left.
    val keepAwake = playback.isPlaying || playback.isBuffering || party.running
    com.nuvio.tv.livetv.ui.KeepScreenAwake(keepAwake)

    // Leaving the Music section stops the audio unless "Keep music playing" is on.
    DisposableEffect(Unit) {
        onDispose {
            MusicPlayer.onLeaveMusicScreen()
        }
    }

    // Leaving Nuvio for the TV launcher (or another app) must not leave audio running.
    // Pause instead of stop so the queue and position survive for the next visit.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                // The side sheets do not wait for you in the screensaver.
                showParty = false
                showIntegrations = false
                showAccount = false
                val current = MusicPlayer.state.value
                if (!MusicSettings.keepPlayingInBackground.value &&
                    (current.isPlaying || current.isBuffering)
                ) {
                    MusicPlayer.pause()
                }
                MusicPlayer.persistNow()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Ambient mode and a sleeping screen close the side sheets, whether or not the app is stopped.
    DisposableEffect(context) {
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: android.content.Intent?) {
                showParty = false
                showIntegrations = false
                showAccount = false
            }
        }
        val filter = android.content.IntentFilter().apply {
            addAction(android.content.Intent.ACTION_SCREEN_OFF)
            addAction("android.intent.action.DREAMING_STARTED")
        }
        runCatching { context.registerReceiver(receiver, filter) }
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }

    LaunchedEffect(Unit) {
        MusicPlayer.init(context)
        MusicLibrary.init(context)
        MusicPins.init(context)
        MusicDownloads.init(context)
        // The Servers tab only shows when a server is connected, so read the saved ones now.
        MusicNavidrome.init(context)
        MusicEmby.init(context)
        MusicWebDav.init(context)
        accountViewModel.refresh()
    }

    // A playlist opened for one YouTube account is not there for the next.
    val musicAccount by MusicAccountData.slot.collectAsState()
    LaunchedEffect(musicAccount) { openPlaylistId = null }

    LaunchedEffect(account.checked, account.signedIn, account.accountName, account.accounts) {
        if (!account.checked) return@LaunchedEffect
        val key = buildString {
            append(account.signedIn)
            append(':')
            append(account.accountName)
            account.accounts.firstOrNull { it.selected }?.let {
                append(':')
                append(it.id)
            }
        }
        if (key != lastAccountKey) {
            lastAccountKey = key
            viewModel.reloadForAccount()
        }
    }

    fun play(items: List<Song>, index: Int) {
        if (items.isEmpty()) return
        viewModel.play(items, index.coerceIn(0, items.lastIndex))
        showNowPlaying = true
    }

    fun openShelfItem(shelf: HomeShelf, index: Int) {
        val item = shelf.items.getOrNull(index) ?: return
        // Playlist/mix cards can carry a preview track. Open the playlist itself rather than
        // playing that one preview and leaving the rest of the mix behind.
        val playlistId = item.browseId?.takeIf {
            it.startsWith("account:playlist:") ||
                it.startsWith("VL") || it.startsWith("PL") || it.startsWith("OLAK5uy_") ||
                it.startsWith("RD") || it.startsWith("MPRE")
        }
        if (playlistId != null) {
            val isAlbum = playlistId.startsWith("MPRE")
            val detailId = if (playlistId.startsWith("account:") ||
                playlistId.startsWith("VL") || isAlbum
            ) {
                playlistId
            } else {
                "VL$playlistId"
            }
            viewModel.openDetail(
                browseId = detailId,
                title = item.title,
                subtitle = item.subtitle,
                thumbnailUrl = item.thumbnailUrl,
                type = if (isAlbum) BrowseType.ALBUM else BrowseType.PLAYLIST
            )
        } else if (item.videoId != null) {
            viewModel.playShelfItem(shelf, index)
            showNowPlaying = true
        } else {
            item.browseId?.let { id ->
                viewModel.openDetail(
                    browseId = id,
                    title = item.title,
                    subtitle = item.subtitle,
                    thumbnailUrl = item.thumbnailUrl,
                    type = browseTypeOf(id)
                )
            }
        }
    }

    /** Takes the picture away; the song plays on. */
    fun closeVideo(openNowPlaying: Boolean = true) {
        if (musicVideo == null) return
        musicVideo = null
        musicVideoMinimized = false
        if (openNowPlaying) showNowPlaying = true
    }

    // The video follows the song: each new one has its own video looked up while it already plays.
    // A song without an official video is just heard.
    // While videos are being watched, the next song's is found and its links are ready before its turn.
    LaunchedEffect(musicVideo != null, playback.song?.videoId) {
        if (musicVideo == null || playback.song == null) return@LaunchedEffect
        kotlinx.coroutines.delay(8_000)
        MusicPlayer.warmNextVideo()
    }
    LaunchedEffect(musicVideo != null, playback.song?.videoId) {
        if (musicVideo == null) return@LaunchedEffect
        val song = MusicPlayer.state.value.song
        if (song == null) {
            // between two queues there is no song for a moment
            kotlinx.coroutines.delay(1_500)
            closeVideo(openNowPlaying = false)
            return@LaunchedEffect
        }
        if (musicVideo?.songId == song.videoId && musicVideo?.video != null) return@LaunchedEffect
        val fromMini = musicVideoMinimized
        if (!song.hasMusicVideo()) {
            closeVideo(openNowPlaying = !fromMini)
            return@LaunchedEffect
        }
        musicVideo = MusicVideoRequest(song.videoId, null)
        val video = withContext(Dispatchers.IO) {
            runCatching { YtMusicRepository.resolveVideo(song) }.getOrNull()
        }
        ensureActive()
        if (video == null) closeVideo(openNowPlaying = !musicVideoMinimized)
        else if (musicVideo != null) musicVideo = MusicVideoRequest(song.videoId, video)
    }

    fun selectTab(tab: MusicTab) {
        openPlaylistId = null
        showIntegrations = false
        showWebDav = false
        showSources = false
        showNavidrome = false
        showEmby = false
        showSettings = false
        lastTopTarget = null
        serversOrigin = false
        // Leave a mood/genre detail instead of keeping it as a hidden overlay that would
        // swallow the first Back press on the new tab.
        if (state.explore.selected != null) viewModel.closeMood()
        if (state.detail.open) viewModel.closeDetail()
        viewModel.selectTab(tab)
    }

    // A tab that is hidden, or whose server was removed, falls back to Home once Settings is closed.
    LaunchedEffect(visibleTabs, state.tab, showSettings) {
        val shownAs = if (combinePages && state.tab == MusicTab.EXPLORE) MusicTab.DISCOVER else state.tab
        if (!showSettings && shownAs !in visibleTabs) selectTab(MusicTab.HOME)
    }

    // Home's mood chips and Charts row come from the Explore feed, so fetch it once from Home too.
    LaunchedEffect(state.tab, state.explore.sections.isEmpty(), state.explore.error) {
        if (state.tab == MusicTab.HOME && state.explore.sections.isEmpty() &&
            state.explore.error == null
        ) {
            viewModel.loadExplore()
        }
    }

    val musicOverlayOpen = showNowPlaying || state.detail.open ||
        state.explore.selected != null || openPlaylistId != null ||
        showSettings || showDownloads || showParty || showWebDav ||
        showIntegrations || showSources || showNavidrome || showEmby || showAccount ||
        (musicVideo != null && !musicVideoMinimized)

    // Menu jumps to the player bar from every page and side sheet. The Now Playing page and the
    // full-screen video have their own controls, so they keep the key.
    val menuJumpsToDock = playback.song != null && !showNowPlaying &&
        !(musicVideo != null && !musicVideoMinimized)
    var dockOnClose by remember { mutableStateOf(false) }
    val jumpToDock: () -> Unit = {
        cardMenu = null
        showParty = false
        showIntegrations = false
        showAccount = false
        showDownloads = false
        dockOnClose = true
        scope.launch {
            kotlinx.coroutines.delay(320)
            if (dockOnClose) {
                dockOnClose = false
                runCatching { dockFocus.requestFocus() }
            }
        }
    }

    // Re-anchor focus to the selected top tab whenever the tab changes or an overlay closes.
    // Without this, tapping a tab (which does not move focus) or closing Integrations leaves
    // the remote with no focused control, and the next D-pad press lands somewhere random.
    val shownTab = if (combinePages && state.tab == MusicTab.EXPLORE) MusicTab.DISCOVER else state.tab
    LaunchedEffect(shownTab, musicOverlayOpen, musicVideoMinimized) {
        if (!musicOverlayOpen && !musicVideoMinimized) {
            kotlinx.coroutines.delay(250)
            if (!dockOnClose) {
                runCatching { (lastTopTarget?.let { topTargetFocus[it] } ?: topNavFocus).requestFocus() }
            }
        }
    }

    BackHandler(
        enabled = showNowPlaying || state.detail.open ||
            state.explore.selected != null || openPlaylistId != null
    ) {
        when {
            showNowPlaying -> showNowPlaying = false
            state.detail.open -> viewModel.closeDetail()
            openPlaylistId != null -> openPlaylistId = null
            else -> viewModel.closeMood()
        }
    }

    // Music is a menu page like Live TV/Sports. At its root, Back opens Nuvio's side menu
    // instead of letting the navigation stack pop back to Home. Overlays and the open menu
    // keep their own Back handling.
    BackHandler(enabled = !musicOverlayOpen && !sidebarExpanded) {
        when (MusicBackAction.entries.getOrElse(backActionIndex) { MusicBackAction.NUVIO_MENU }) {
            MusicBackAction.NUVIO_MENU -> openNuvioSidebar()
            // First Back goes to Home and its tab; Back again from there opens the menu.
            MusicBackAction.HOME -> when {
                state.tab != MusicTab.HOME -> selectTab(MusicTab.HOME)
                !topBarFocused -> {
                    homeResetKey++
                    runCatching { topNavFocus.requestFocus() }
                }
                else -> openNuvioSidebar()
            }
            MusicBackAction.PLAYER -> {
                if (playback.song != null && !dockFocused) {
                    runCatching { dockFocus.requestFocus() }
                } else {
                    openNuvioSidebar()
                }
            }
        }
    }

    val stageWash = remember { StageWashState() }
    var backHoldActive by remember { mutableStateOf(false) }
    MusicTextTheme {
        CompositionLocalProvider(
            LocalStageWash provides stageWash,
            LocalStageCardMenu provides { request: StageCardMenuRequest -> cardMenu = request }
        ) {
        Box(
            Modifier
                .fillMaxSize()
                .onPreviewKeyEvent { event ->
                    // Hold Back jumps to the player bar, the same target as Menu/Info.
                    // With nothing to jump to, or when the bar already has focus, it opens
                    // the Nuvio menu like it did before.
                    if (event.key == Key.Back && !sidebarExpanded && !showNowPlaying &&
                        !(musicVideo != null && !musicVideoMinimized)
                    ) {
                        if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.isLongPress) {
                            if (!backHoldActive) {
                                backHoldActive = true
                                if (playback.song != null && !dockFocused) {
                                    cardMenu = null
                                    runCatching { dockFocus.requestFocus() }
                                } else {
                                    openNuvioSidebar()
                                }
                            }
                            return@onPreviewKeyEvent true
                        }
                        if (backHoldActive) {
                            if (event.type == KeyEventType.KeyUp) backHoldActive = false
                            return@onPreviewKeyEvent true
                        }
                    }
                    // Menu (or Info) jumps to the corner video; Back from there returns to
                    // browsing. This makes the mini player reachable without hunting through
                    // the whole Home feed.
                    if (
                        // The remote's mic button opens Search and starts voice, from any Music page.
                        !musicOverlayOpen && state.tab != MusicTab.SEARCH &&
                        event.type == KeyEventType.KeyDown &&
                        isMusicVoiceKey(event.nativeKeyEvent.keyCode)
                    ) {
                        selectTab(MusicTab.SEARCH)
                        voiceTrigger++
                        true
                    } else if (
                        musicVideoMinimized &&
                        event.type == KeyEventType.KeyDown &&
                        (event.key == Key.Menu || event.key == Key.Info)
                    ) {
                        runCatching { miniPlayerFocus.requestFocus() }
                        true
                    } else if (
                        // Menu (or Info) jumps to the play button on the player bar, from any page,
                        // and closes a card menu on the way.
                        menuJumpsToDock &&
                        event.type == KeyEventType.KeyDown &&
                        (event.key == Key.Menu || event.key == Key.Info)
                    ) {
                        cardMenu = null
                        runCatching { dockFocus.requestFocus() }.isSuccess
                    } else {
                        false
                    }
                }
        ) {
        Column(
            Modifier
                .fillMaxSize()
                .background(MusicPalette.background)
                .stageWashBehind(stageWash)
        ) {
            StageTopBar(
                tabs = visibleTabs,
                selectedTab = if (combinePages && state.tab == MusicTab.EXPLORE) MusicTab.DISCOVER else state.tab,
                showIntegrations = !integrationsInSettings,
                modifier = Modifier.onFocusChanged { topBarFocused = it.hasFocus },
                onTabSelected = ::selectTab,
                partyRunning = party.running,
                accountName = account.accountName,
                accountAvatar = account.accounts.firstOrNull { it.selected }?.avatar,
                onOpenParty = {
                    lastTopTarget = StageTopTarget.PARTY
                    showParty = true
                },
                onOpenIntegrations = {
                    lastTopTarget = StageTopTarget.INTEGRATIONS
                    showIntegrations = true
                    showWebDav = false
                    showNavidrome = false
                },
                onOpenSettings = {
                    lastTopTarget = StageTopTarget.SETTINGS
                    showSettings = true
                },
                onOpenAccount = {
                    lastTopTarget = StageTopTarget.ACCOUNT
                    showAccount = true
                },
                onOpenNuvioMenu = { openNuvioSidebar() },
                initialFocus = topNavFocus,
                targetFocus = topTargetFocus
            )
            if (playback.error != null && playback.song == null) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 26.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0x33FF6B6B))
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = playback.error.orEmpty(),
                        color = MusicPalette.error,
                        fontSize = 13.sp
                    )
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    showSettings -> MusicSettingsScreen(
                        onClose = { showSettings = false },
                        onOpenIntegrations = {
                            // The page behind would otherwise hide a server library opened from the sheet.
                            showSettings = false
                            lastTopTarget = StageTopTarget.SETTINGS
                            showIntegrations = true
                            showWebDav = false
                            showNavidrome = false
                        }
                    )
                    showWebDav -> MusicWebDavScreen(
                        onClose = {
                            showWebDav = false
                            if (serversOrigin) serversOrigin = false else showIntegrations = true
                        },
                        onPlay = { songs, index ->
                            showWebDav = false
                            serversOrigin = false
                            showIntegrations = false
                            MusicPlayer.playQueue(songs, index)
                            showNowPlaying = true
                        }
                    )
                    showNavidrome -> MusicNavidromeScreen(
                        onClose = {
                            showNavidrome = false
                            if (serversOrigin) serversOrigin = false else showIntegrations = true
                        },
                        onPlay = { songs, index ->
                            showNavidrome = false
                            serversOrigin = false
                            showIntegrations = false
                            MusicPlayer.playQueue(songs, index)
                            showNowPlaying = true
                        }
                    )
                    showEmby -> MusicEmbyScreen(
                        onClose = {
                            showEmby = false
                            if (serversOrigin) serversOrigin = false else showIntegrations = true
                        },
                        onPlay = { songs, index ->
                            showEmby = false
                            serversOrigin = false
                            showIntegrations = false
                            MusicPlayer.playQueue(songs, index)
                            showNowPlaying = true
                        }
                    )
                    showSources -> MusicSourcesScreen(
                        onClose = {
                            showSources = false
                            showIntegrations = true
                        }
                    )
                    state.detail.open -> MusicDetailScreen(
                        state = state.detail,
                        onBack = viewModel::closeDetail,
                        onPlay = { index ->
                            play(state.detail.songs, index)
                            showNowPlaying = true
                        },
                        onRetry = {
                            val detail = state.detail
                            viewModel.openDetail(
                                browseId = detail.browseId,
                                title = detail.title,
                                subtitle = detail.subtitle,
                                thumbnailUrl = detail.thumbnailUrl,
                                type = detail.type
                            )
                        },
                        onShelfItemClick = ::openShelfItem,
                        onLoadMore = viewModel::loadMoreDetail,
                        // Kept in the Library, and on YouTube Music too when signed in.
                        canFollow = !state.detail.browseId.startsWith("account:"),
                        onToggleFollow = viewModel::toggleFollow
                    )
                    state.tab == MusicTab.HOME -> androidx.compose.runtime.key(homeResetKey) { MusicHomeScreen(
                        state = state.home,
                        onShelfItemClick = ::openShelfItem,
                        onLoadMore = viewModel::loadMoreHome,
                        onRetry = viewModel::loadHome,
                        recentSongs = recentSongs,
                        localPlaylists = visiblePlaylists,
                        accountPlaylists = state.accountLibrary.playlists,
                        homeRows = homeRows,
                        gemini = visibleGemini,
                        onPlayCurated = { songs, index -> play(songs, index) },
                        onPlayVideos = { songs, index ->
                            MusicPlayer.playQueue(songs, index)
                            musicVideoMinimized = false
                            // one already open follows the new song by itself
                            if (musicVideo == null) musicVideo = MusicVideoRequest(null, null)
                        },
                        onPlayMix = { mix -> play(mix.tracks, 0) },
                        onOpenRelease = { release ->
                            viewModel.openDetail(
                                browseId = release.browseId,
                                title = release.title,
                                subtitle = release.artist,
                                thumbnailUrl = release.thumbnailUrl,
                                type = BrowseType.ALBUM
                            )
                        },
                        onOpenLocalPlaylist = { playlist ->
                            openPlaylistId = playlist.id
                            viewModel.selectTab(MusicTab.LIBRARY)
                        },
                        onOpenAccountPlaylist = { playlist ->
                            viewModel.openDetail(
                                browseId = "account:playlist:${playlist.id}",
                                title = playlist.title,
                                subtitle = context.getString(R.string.music_screen_playlist),
                                thumbnailUrl = playlist.thumbnailUrl,
                                type = BrowseType.PLAYLIST
                            )
                        },
                        moods = state.explore.sections.firstOrNull()?.items.orEmpty().take(12),
                        charts = state.explore.charts,
                        onMoodClick = { mood ->
                            // Switch first: leaving a tab closes any open mood, so open this one after.
                            selectTab(MusicTab.EXPLORE)
                            viewModel.openMood(mood)
                        },
                        onChartClick = ::openShelfItem,
                        pinned = visiblePins
                    ) }
                    state.tab == MusicTab.DISCOVER || state.tab == MusicTab.EXPLORE -> StageCombinedPages(
                        enabled = combinePages,
                        onExplore = state.tab == MusicTab.EXPLORE,
                        // A mood that is open has its own Back, so the switch stays out of its way.
                        showSwitch = state.explore.selected == null,
                        onPick = { explore -> selectTab(if (explore) MusicTab.EXPLORE else MusicTab.DISCOVER) }
                    ) {
                        if (state.tab == MusicTab.EXPLORE) {
                            MusicExploreScreen(
                        state = state.explore,
                        onMoodClick = viewModel::openMood,
                        onMoodBack = viewModel::closeMood,
                        onShelfItemClick = ::openShelfItem,
                        onPlayShelfItem = { shelf, index ->
                            viewModel.playShelfItem(shelf, index)
                            showNowPlaying = true
                        },
                        onRetry = viewModel::loadExplore
                    )
                        } else {
                            MusicDiscoverScreen(
                        curation = state.home.curation,
                        loading = state.home.curationLoading,
                        onPlaySongs = { songs, index -> play(songs, index) },
                        onOpenRelease = { release ->
                            viewModel.openDetail(
                                browseId = release.browseId,
                                title = release.title,
                                subtitle = release.artist,
                                thumbnailUrl = release.thumbnailUrl,
                                type = BrowseType.ALBUM
                            )
                        },
                        onOpenArtist = { artist ->
                            viewModel.openDetail(
                                browseId = artist.browseId,
                                title = artist.name,
                                subtitle = context.getString(R.string.music_p2_artist),
                                thumbnailUrl = artist.thumbnailUrl,
                                type = BrowseType.ARTIST
                            )
                        }
                    )
                        }
                    }
                    state.tab == MusicTab.LIBRARY && openPlaylist != null ->
                        MusicLocalPlaylistScreen(
                            playlist = openPlaylist,
                            onBack = { openPlaylistId = null },
                            onPlay = { index ->
                                play(openPlaylist.songs.map { it.toSong() }, index)
                            },
                            onDelete = {
                                MusicLibrary.deletePlaylist(openPlaylist.id)
                                openPlaylistId = null
                            }
                        )
                    state.tab == MusicTab.LIBRARY -> MusicLibraryScreen(
                        liked = allLikedSongs,
                        recents = recentSongs,
                        playlists = visiblePlaylists,
                        accountName = account.accountName,
                        accountLiked = emptyList(),
                        accountLists = state.accountLibrary.playlists,
                        accountArtists = remember(followedArtists, state.accountLibrary.artists) {
                            MusicAccountRepository.allFollowed(followedArtists, state.accountLibrary.artists)
                        },
                        accountLoading = state.accountLibrary.loading,
                        onRefreshAccount = viewModel::refreshAccountLibrary,
                        onSignIn = {
                            showAccount = true
                            accountViewModel.startSignIn()
                        },
                        onManageAccount = { showAccount = true },
                        onPlayAccountLiked = { index ->
                            play(accountLikedSongs, index)
                        },
                        onOpenAccountPlaylist = { playlist ->
                            viewModel.openDetail(
                                browseId = "account:playlist:${playlist.id}",
                                title = playlist.title,
                                subtitle = context.getString(R.string.music_screen_youtube_account),
                                thumbnailUrl = playlist.thumbnailUrl,
                                type = BrowseType.PLAYLIST
                            )
                        },
                        onOpenAccountArtist = { artist ->
                            viewModel.openDetail(
                                browseId = artist.browseId,
                                title = artist.name,
                                subtitle = context.getString(R.string.music_p2_artist),
                                thumbnailUrl = artist.thumbnailUrl,
                                type = BrowseType.ARTIST
                            )
                        },
                        onOpenSavedAlbum = { album ->
                            viewModel.openDetail(
                                browseId = album.browseId,
                                title = album.title,
                                subtitle = album.artist,
                                thumbnailUrl = album.thumbnailUrl,
                                type = BrowseType.ALBUM
                            )
                        },
                        onCreatePlaylist = { namingPlaylist = true },
                        onPlayLiked = { index ->
                            play(allLikedSongs, index)
                        },
                        onPlayRecents = { index ->
                            play(recentSongs, index)
                        },
                        onOpenPlaylist = { playlist -> openPlaylistId = playlist.id },
                        onOpenDownloads = { showDownloads = true },
                        onPlayDownloaded = { songs, index -> play(songs, index) }
                    )
                    state.tab == MusicTab.SERVERS -> MusicServersScreen(
                        servers = connectedServers,
                        onOpen = { kind ->
                            serversOrigin = true
                            when (kind) {
                                StageServerKind.NAVIDROME -> showNavidrome = true
                                StageServerKind.WEBDAV -> showWebDav = true
                                StageServerKind.EMBY, StageServerKind.JELLYFIN -> showEmby = true
                            }
                        },
                        onManage = { showIntegrations = true }
                    )
                    state.tab == MusicTab.LOCAL -> MusicLocalScreen(
                        onPlay = { songs, index -> play(songs, index) }
                    )
                    state.tab == MusicTab.RADIO -> {
                        remember { RadioPlatform.start(context) }
                        RadioScreen(StageFrameX, 80.mpx, playing = playback.song?.videoId?.removePrefix("radio:")) { play(listOf(it.asSong()), 0) }
                    }
                    else -> MusicSearchScreen(
                        state = state.search,
                        onQueryChange = viewModel::onSearchQueryChanged,
                        onSubmit = { query ->
                            viewModel.submitSearch(query)
                        },
                        onFilterChange = viewModel::setSearchFilter,
                        onTrackClick = { song ->
                            // the results list one song once for every source that has it; it should play once
                            val songs = state.search.songs.withoutRepeats(keep = song)
                            val index = songs.indexOfFirst { it.videoId == song.videoId }
                                .coerceAtLeast(0)
                            play(songs, index)
                        },
                        onBrowseClick = { item ->
                            viewModel.openDetail(
                                browseId = item.browseId,
                                title = item.title,
                                subtitle = item.subtitle,
                                thumbnailUrl = item.thumbnailUrl,
                                type = item.type
                            )
                        },
                        onLoadMore = viewModel::loadMoreSearch,
                        voiceTrigger = voiceTrigger,
                        moods = state.explore.sections.firstOrNull()?.items.orEmpty()
                            .take(6).map { it.title }
                    )
                }
                if (spotifySync.busy) {
                    Row(
                        Modifier
                            .align(Alignment.BottomEnd)
                            .padding(24.dp)
                            .clip(RoundedCornerShape(50))
                            .background(MusicPalette.surfaceRaised)
                            .border(1.dp, MusicPalette.accent, RoundedCornerShape(50))
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MusicPalette.accent
                        )
                        Text(
                            text = spotifySync.progress ?: stringResource(R.string.music_spotify_syncing),
                            color = MusicPalette.text,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 380.dp)
                        )
                    }
                }
            }
            Box(Modifier.onFocusChanged { dockFocused = it.hasFocus }) {
                StageDock(
                    playback = playback,
                    onOpenNowPlaying = { showNowPlaying = true },
                    onStopAndClear = { MusicPlaybackService.stopAndClear(context) },
                    playFocus = dockFocus
                )
            }
        }
        cardMenu?.let { request ->
            // Back inside the menu closes only the menu, then focus returns to the card.
            StageCardMenuOverlay(request) {
                cardMenu = null
                scope.launch {
                    androidx.compose.runtime.withFrameNanos { }
                    request.restoreFocus()
                }
            }
        }
        musicVideo?.let { request ->
            Box(
                Modifier.then(
                    if (musicVideoMinimized) {
                        Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 28.dp, bottom = 24.dp)
                    } else {
                        Modifier.fillMaxSize()
                    }
                )
            ) {
                MusicVideoPlayerScreen(
                    video = request.video,
                    minimized = musicVideoMinimized,
                    onMinimize = { musicVideoMinimized = true },
                    onExpand = { musicVideoMinimized = false },
                    onMiniFocusExit = { runCatching { topNavFocus.requestFocus() } },
                    miniFocusRequester = miniPlayerFocus,
                    onClose = { closeVideo() },
                    modifier = if (musicVideoMinimized) {
                        Modifier
                            .width(360.dp)
                            .height(203.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .border(
                                2.dp,
                                MusicPalette.accent.copy(alpha = 0.8f),
                                RoundedCornerShape(14.dp)
                            )
                    } else {
                        Modifier
                    }
                )
            }
        }
        }
        }
    }

    if (showNowPlaying) {
        MusicOverlayDialog(onDismiss = { showNowPlaying = false }) {
            MusicNowPlayingScreen(
                onClose = { showNowPlaying = false },
                onOpenSettings = { showSettings = true },
                onOpenMusicVideo = { video ->
                    musicVideoMinimized = false
                    musicVideo = MusicVideoRequest(MusicPlayer.state.value.song?.videoId, video)
                    showNowPlaying = false
                },
                onOpenArtist = { song ->
                    viewModel.openArtist(song) { showNowPlaying = false }
                },
                onOpenAlbum = { song ->
                    viewModel.openAlbum(song) { showNowPlaying = false }
                }
            )
        }
    }

    if (namingPlaylist) {
        val create = stringResource(R.string.music_lib_create)
        MusicNameSheet(
            title = stringResource(R.string.music_action_new_playlist),
            subtitle = null,
            initial = "",
            actions = listOf(create to { name: String ->
                namingPlaylist = false
                openPlaylistId = MusicLibrary.createPlaylist(name.ifBlank { null }).id
            }),
            onDismiss = { namingPlaylist = false }
        )
    }

    if (showDownloads) {
        MusicOverlayDialog(onDismiss = { showDownloads = false }, onMenu = if (menuJumpsToDock) jumpToDock else null) {
            MusicDownloadsScreen(
                onClose = { showDownloads = false },
                onPlay = { songs, index ->
                    showDownloads = false
                    MusicPlayer.playQueue(songs, index)
                    showNowPlaying = true
                }
            )
        }
    }

    if (showIntegrations) {
        MusicOverlayDialog(onDismiss = { showIntegrations = false }, onMenu = if (menuJumpsToDock) jumpToDock else null) {
            MusicIntegrationsScreen(
                onClose = { showIntegrations = false },
                onOpenWebDav = {
                    showIntegrations = false
                    showWebDav = true
                },
                onOpenNavidrome = {
                    showIntegrations = false
                    showNavidrome = true
                },
                onOpenEmby = {
                    showIntegrations = false
                    showEmby = true
                },
                onOpenSources = {
                    showIntegrations = false
                    showSources = true
                },
                onOpenAccount = { showAccount = true },
                accountStatus = if (account.signedIn) {
                    account.accountName ?: stringResource(R.string.music_account_fallback)
                } else {
                    stringResource(R.string.music_account_not_signed_in)
                }
            )
        }
    }

    if (showParty) {
        MusicOverlayDialog(onDismiss = { showParty = false }, onMenu = if (menuJumpsToDock) jumpToDock else null) {
            MusicPartyScreen(onClose = { showParty = false })
        }
    }

    if (showAccount) {
        MusicOverlayDialog(onDismiss = { showAccount = false }, onMenu = if (menuJumpsToDock) jumpToDock else null) {
            MusicAccountScreen(
                account = account,
                onClose = { showAccount = false },
                onSignIn = { accountViewModel.startSignIn() },
                onCancelSignIn = { accountViewModel.cancelSignIn() },
                onSelectAccount = { id ->
                    accountViewModel.selectAccount(id) { viewModel.reloadForAccount() }
                },
                onAddAccount = { accountViewModel.startSignIn() },
                onSignOut = {
                    accountViewModel.signOut { viewModel.reloadForAccount() }
                }
            )
        }
    }
}

@Composable
private fun MusicTextTheme(
    scale: SectionScale? = null,
    content: @Composable () -> Unit
) {
    val base = LocalTextStyle.current
    val density = LocalDensity.current
    // Music is a dense, editorial section. The main screen is scaled by the Music section
    // setting above the NavHost; dialogs open in their own window and lose that density, so
    // MusicOverlayDialog passes the same section scale in here.
    val scaledDensity = if (scale == null || (scale.textPercent == 100 && scale.uiPercent == 100)) {
        density
    } else {
        remember(density, scale) {
            Density(
                density = density.density * scale.uiFactor,
                fontScale = density.fontScale * scale.textFactor
            )
        }
    }
    CompositionLocalProvider(
        LocalTextStyle provides base.copy(fontFamily = MusicSans),
        LocalDensity provides scaledDensity
    ) {
        content()
    }
}

@Composable
internal fun MusicOverlayDialog(
    onDismiss: () -> Unit,
    onMenu: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    // Captured before the dialog opens: the dialog's own window does not inherit the
    // section's density, so the dialog has to apply it itself.
    val musicScale = LocalSectionScales.current[SectionScales.MUSIC]
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnBackPress = false,
            dismissOnClickOutside = false
        )
    ) {
        MusicTextTheme(musicScale) {
            Box(
                Modifier
                    .fillMaxSize()
                    .onPreviewKeyEvent { event ->
                        if (onMenu != null && event.type == KeyEventType.KeyDown &&
                            (event.key == Key.Menu || event.key == Key.Info)
                        ) {
                            onMenu()
                            true
                        } else {
                            false
                        }
                    }
            ) {
                content()
            }
        }
    }
}

/** The browse id prefixes YouTube Music uses, for cards that don't carry a type. */
private fun browseTypeOf(browseId: String): BrowseType = when {
    browseId.startsWith("MPREb") -> BrowseType.ALBUM
    browseId.startsWith("UC") -> BrowseType.ARTIST
    browseId.startsWith("VL") || browseId.startsWith("PL") ||
        browseId.startsWith("OLAK5uy_") -> BrowseType.PLAYLIST
    else -> BrowseType.OTHER
}
