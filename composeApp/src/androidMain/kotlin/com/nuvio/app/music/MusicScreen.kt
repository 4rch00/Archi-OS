package com.nuvio.app.music

import com.nuvio.app.core.i18n.tr
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.geometry.Rect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.material.icons.filled.Link
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.LocalNuvioBottomNavigationOverlayPadding
import com.nuvio.app.features.music.MusicHost
import com.nuvio.app.music.engine.data.model.BrowseType
import com.nuvio.app.R
import com.nuvio.app.music.engine.data.model.HomeShelf
import com.nuvio.app.music.engine.data.model.ShelfItem
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.youtube.YouTubeAccountViewModel
import com.nuvio.app.music.LocalOpenSidebar
import com.nuvio.app.music.LocalSidebarExpanded
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.music_add_link
import nuvio.composeapp.generated.resources.music_add_link_detail
import nuvio.composeapp.generated.resources.music_link_loading
import nuvio.composeapp.generated.resources.compose_nav_home
import nuvio.composeapp.generated.resources.compose_nav_library
import nuvio.composeapp.generated.resources.compose_nav_search
import nuvio.composeapp.generated.resources.compose_settings_page_integrations
import nuvio.composeapp.generated.resources.compose_settings_page_root
import nuvio.composeapp.generated.resources.music_settings_title
import nuvio.composeapp.generated.resources.music_tab_explore
import nuvio.composeapp.generated.resources.music_tab_local
import nuvio.composeapp.generated.resources.music_tab_party
import org.jetbrains.compose.resources.stringResource
import nuvio.composeapp.generated.resources.*
import kotlin.math.roundToInt

/** One density scale for the whole Music section. */
private const val MUSIC_UI_SCALE = 0.88f

private data class MusicVideoRequest(val video: Song, val startPositionMs: Long)

/** A queue item that can open the full-screen video player instead of audio-only. */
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
fun MusicScreen() {
    ProvideMusicMotion { MusicScreenContent() }
}

@Composable
private fun MusicScreenContent() {
    val context = LocalContext.current
    // the sync switches are read before the first heart or play is sent to the account
    remember { MusicYtSyncSettings.init(context) }
    remember { MusicSaved.init(context) }
    val viewModel: MusicViewModel = viewModel { MusicViewModel(context) }
    val state by viewModel.state.collectAsState()
    val playback by MusicPlayer.state.collectAsState()
    val liked by MusicLibrary.liked.collectAsState()
    val recents by MusicLibrary.recents.collectAsState()
    val playlists by MusicLibrary.playlists.collectAsState()
    val gemini by MusicGeminiController.state.collectAsState()
    val homeRows by MusicHomeRows.config.collectAsState()
    val party by MusicPartyManager.state.collectAsState()
    val accountViewModel: YouTubeAccountViewModel = viewModel { YouTubeAccountViewModel(context) }
    val account by accountViewModel.state.collectAsState()
    // Read once here: the callbacks below run outside composition.
    val youtubeMusicAccountLabel = stringResource(Res.string.music_ui_youtube_music_account)
    val artistLabel = stringResource(Res.string.music_ui_artist)
    val albumLabel = stringResource(Res.string.music_ui_album)
    val profileState by com.nuvio.app.features.profiles.ProfileRepository.state.collectAsState()
    val profileName = profileState.activeProfile?.name
    androidx.compose.runtime.SideEffect {
        SongMenuNav.openAlbum = { title, artist, thumbnailUrl ->
            viewModel.openAlbumByQuery(title, artist, thumbnailUrl)
        }
        SongMenuNav.openArtist = { browseId, name, thumbnailUrl ->
            if (!browseId.isNullOrBlank()) {
                viewModel.openDetail(
                    browseId = browseId,
                    title = name,
                    subtitle = artistLabel,
                    thumbnailUrl = thumbnailUrl,
                    type = BrowseType.ARTIST
                )
            } else {
                viewModel.openArtistByQuery(name, thumbnailUrl)
            }
        }
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            SongMenuNav.openAlbum = null
            SongMenuNav.openArtist = null
        }
    }
    var showNowPlaying by remember { mutableStateOf(false) }
    // a page opened from Now Playing (the artist, the album) goes back to Now Playing, not to Home
    var returnToNowPlaying by remember { mutableStateOf(false) }
    var showAddMusic by remember { mutableStateOf(false) }
    var miniBounds by remember { mutableStateOf<Rect?>(null) }
    // the player grows out of the mini player and folds back into it under a finger
    val revealScope = androidx.compose.runtime.rememberCoroutineScope()
    val npReveal = remember {
        NpReveal(
            scope = revealScope,
            requestOpen = { showNowPlaying = true },
            requestClose = { showNowPlaying = false }
        )
    }
    androidx.compose.runtime.SideEffect {
        npReveal.canOpen = miniBounds != null && playback.song != null
        npReveal.travelPx = context.resources.displayMetrics.heightPixels * 0.75f
        NpRevealHost.current = npReveal
    }
    DisposableEffect(Unit) {
        onDispose { if (NpRevealHost.current === npReveal) NpRevealHost.current = null }
    }
    LaunchedEffect(MusicHost.openNowPlayingRequest) {
        if (MusicHost.openNowPlayingRequest > MusicHost.handledNowPlayingRequest && playback.song != null) {
            MusicHost.handledNowPlayingRequest = MusicHost.openNowPlayingRequest
            showNowPlaying = true
        }
    }
    DisposableEffect(Unit) {
        onDispose { MusicVideoHost.clear() }
    }
    // full-screen music video: the song's own picture, with the song still playing
    var showVideoMode by remember { mutableStateOf(false) }
    var musicVideo by remember { mutableStateOf<MusicVideoRequest?>(null) }
    var musicVideoMinimized by remember { mutableStateOf(false) }
    var musicVideoMiniPositionMs by remember { mutableStateOf(0L) }
    var miniVideoOffset by remember { mutableStateOf<Offset?>(null) }
    var miniVideoWidthDp by remember { mutableStateOf(220f) }
    LaunchedEffect(musicVideo) {
        if (musicVideo == null) {
            musicVideoMinimized = false
            MusicVideoHost.clear()
        }
    }
    var showSettings by remember { mutableStateOf(false) }
    // Settings opened Integrations or Party: going back from there returns to Settings
    var settingsBelow by remember { mutableStateOf(false) }
    var showParty by remember { mutableStateOf(false) }
    var showWebDav by remember { mutableStateOf(false) }
    var showIntegrations by remember { mutableStateOf(false) }
    var showSources by remember { mutableStateOf(false) }
    var showNavidrome by remember { mutableStateOf(false) }
    var showAccount by remember { mutableStateOf(false) }
    var showYtSync by remember { mutableStateOf(false) }
    var showCustomizeHome by remember { mutableStateOf(false) }
    var showLinkDialog by remember { mutableStateOf(false) }
    var showRecents by remember { mutableStateOf(false) }
    var showAccountSwitcher by remember { mutableStateOf(false) }
    var showStorage by remember { mutableStateOf(false) }
    var showLikesReview by remember { mutableStateOf(false) }
    var showProfile by remember { mutableStateOf(false) }
    var libraryStartOnLiked by remember { mutableStateOf(false) }
    val linkLoadingLabel = stringResource(Res.string.music_link_loading)
    var lastAccountKey by remember { mutableStateOf<String?>(null) }
    var openPlaylistId by remember { mutableStateOf<String?>(null) }
    val topNavFocus = remember { FocusRequester() }
    val openNuvioSidebar = LocalOpenSidebar.current
    val sidebarExpanded = LocalSidebarExpanded.current
    val openPlaylist = playlists.firstOrNull { it.id == openPlaylistId }
    val view = LocalView.current

    /** Opens the video for [song], or returns to Now Playing when it has none. */
    fun showVideoFor(song: Song, startPositionMs: Long, keepMini: Boolean = false) {
        if (!song.hasMusicVideo()) {
            musicVideo = null
            showNowPlaying = true
            return
        }
        MusicPlayer.pause()
        musicVideo = MusicVideoRequest(song, startPositionMs)
        musicVideoMinimized = keepMini
        musicVideoMiniPositionMs = startPositionMs
        showNowPlaying = false
    }

    /**
     * Moves the video screen through the queue. At the end of the queue the audio player
     * decides what happens next (autoplay/stop) and the screen returns to Now Playing.
     */
    fun skipVideo(direction: Int, auto: Boolean = false) {
        val state = MusicPlayer.state.value
        if (state.queue.isEmpty() || state.index !in state.queue.indices) return
        val target = when {
            direction > 0 && state.index < state.queue.lastIndex -> state.index + 1
            direction < 0 && state.index > 0 -> state.index - 1
            direction > 0 && state.repeatMode == RepeatMode.ALL -> 0
            direction < 0 && state.repeatMode == RepeatMode.ALL -> state.queue.lastIndex
            else -> null
        }
        if (target == null) {
            if (auto && direction > 0) {
                MusicPlayer.next(auto = true)
                musicVideo = null
                showNowPlaying = true
            }
            return
        }
        val next = state.queue[target]
        if (next.hasMusicVideo()) {
            MusicPlayer.selectPaused(target)
            showVideoFor(next, 0L, keepMini = musicVideoMinimized)
        } else {
            MusicPlayer.jumpTo(target)
            musicVideo = null
            showNowPlaying = true
        }
    }

    /**
     * Leaves the video screen and returns to the audio player at the same moment, so switching
     * between the video and audio versions does not restart the song.
     */
    fun closeVideo(videoPositionMs: Long) {
        val request = musicVideo ?: return
        val mapped = MusicPlayer.audioPositionForVideo(request.video.videoId, videoPositionMs)
        musicVideo = null
        showNowPlaying = true
        MusicPlayer.jumpTo(MusicPlayer.state.value.index, mapped)
    }

    fun minimizeVideo(videoPositionMs: Long) {
        if (musicVideo == null) return
        musicVideoMiniPositionMs = videoPositionMs
        musicVideoMinimized = true
        showNowPlaying = false
    }

    fun expandVideo(videoPositionMs: Long) {
        if (musicVideo == null) return
        musicVideoMiniPositionMs = videoPositionMs
        musicVideoMinimized = false
    }

    /** Picks a track from the video screen's Up next list and opens its video. */
    fun selectVideoQueue(index: Int) {
        val state = MusicPlayer.state.value
        if (index !in state.queue.indices) return
        val song = state.queue[index]
        if (song.hasMusicVideo()) {
            MusicPlayer.selectPaused(index)
            showVideoFor(song, 0L, keepMini = musicVideoMinimized)
        } else {
            MusicPlayer.jumpTo(index)
            musicVideo = null
            showNowPlaying = true
        }
    }

    // A TV treats a paused video surface as idle and starts its screensaver. Keep the window
    // awake while music is actually playing (or between tracks), while a party is waiting for
    // guests, and let it sleep again when playback stops or the Music section is left.
    val keepAwake = playback.isPlaying || playback.isBuffering || party.running
    DisposableEffect(keepAwake) {
        view.keepScreenOn = keepAwake
        onDispose { view.keepScreenOn = false }
    }

    // Mobile playback keeps running in the background (the foreground service owns the
    // player). Leaving the Music tab, or the app, only saves the queue position.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                MusicPlayer.persistNow()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        MusicLoadTimer.time("init MusicPlayer") { MusicPlayer.init(context) }
        MusicLoadTimer.time("init MusicLibrary (screen)") { MusicLibrary.init(context) }
        MusicLoadTimer.time("init MusicDownloads") { MusicDownloads.init(context) }
        MusicGeminiController.init(context)
        MusicHomeRows.init(context)
        accountViewModel.refresh()
    }

    LaunchedEffect(profileState.activeProfile?.profileIndex) {
        MusicHomeRows.useProfile(com.nuvio.app.features.profiles.ProfileRepository.activeProfileId)
        if (state.home.shelves.isNotEmpty()) {
            MusicHomeRows.syncServiceShelves(state.home.shelves)
        }
    }

    LaunchedEffect(state.home.shelves) {
        if (state.home.shelves.isNotEmpty()) {
            MusicHomeRows.syncServiceShelves(state.home.shelves)
        }
    }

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

    // another YouTube account: close what still shows the last one's songs
    val accountSlot by MusicAccountData.slot.collectAsState()
    var shownSlot by remember { mutableStateOf(accountSlot) }
    LaunchedEffect(accountSlot) {
        if (accountSlot == shownSlot) return@LaunchedEffect
        shownSlot = accountSlot
        openPlaylistId = null
        showRecents = false
        showProfile = false
        showLikesReview = false
        showNowPlaying = false
        returnToNowPlaying = false
        musicVideo = null
        musicVideoMinimized = false
    }

    fun play(items: List<Song>, index: Int) {
        if (items.isEmpty()) return
        viewModel.play(items, index.coerceIn(0, items.lastIndex))
        showNowPlaying = true
    }

    // A pasted YouTube or YouTube Music link: a song plays, a playlist, album or artist opens its page.
    fun openMusicLink(text: String): Boolean {
        val target = parseMusicLink(text) ?: return false
        showAddMusic = false
        when (target) {
            is MusicLinkTarget.SongLink -> play(
                listOf(
                    Song(
                        videoId = target.videoId,
                        title = linkLoadingLabel,
                        artist = "",
                        thumbnailUrl = "https://i.ytimg.com/vi/${target.videoId}/hqdefault.jpg",
                    )
                ),
                0
            )
            is MusicLinkTarget.PlaylistLink ->
                viewModel.openDetail(target.browseId, linkLoadingLabel, "", null, BrowseType.PLAYLIST)
            is MusicLinkTarget.AlbumLink ->
                viewModel.openDetail(target.browseId, linkLoadingLabel, "", null, BrowseType.ALBUM)
            is MusicLinkTarget.ArtistLink ->
                viewModel.openDetail(target.browseId, linkLoadingLabel, "", null, BrowseType.ARTIST)
        }
        return true
    }

    fun openShelfItem(shelf: HomeShelf, index: Int) {
        val item = shelf.items.getOrNull(index) ?: return
        if (item.videoId != null) {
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

    fun selectTab(tab: MusicTab) {
        returnToNowPlaying = false
        openPlaylistId = null
        settingsBelow = false
        showIntegrations = false
        showWebDav = false
        showSources = false
        showNavidrome = false
        // Leave a mood/genre detail instead of keeping it as a hidden overlay that would
        // swallow the first Back press on the new tab.
        if (state.explore.selected != null) viewModel.closeMood()
        if (state.detail.open) viewModel.closeDetail()
        viewModel.selectTab(tab)
    }

    val musicOverlayOpen = showNowPlaying || state.detail.open ||
        state.explore.selected != null || openPlaylistId != null ||
        showSettings || showParty || showWebDav ||
        showIntegrations || showSources || showNavidrome || showAccount || showYtSync ||
        showVideoMode || musicVideo != null && !musicVideoMinimized

    // A phone keeps Music upright whichever way it is held; a tablet turns with its wide layouts. The full-screen music
    // video is let go so it can turn, and the app's own setting is put back when Music is left.
    val phoneScreen = isPhoneScreen()
    val videoFullScreen = musicVideo != null && !musicVideoMinimized
    val hostActivity = androidx.compose.ui.platform.LocalContext.current.let { context ->
        generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }
            .filterIsInstance<android.app.Activity>()
            .firstOrNull()
    }
    androidx.compose.runtime.DisposableEffect(hostActivity, phoneScreen, videoFullScreen) {
        val before = hostActivity?.requestedOrientation
        musicRequestedOrientation(phoneScreen, videoFullScreen)?.let { hostActivity?.requestedOrientation = it }
        onDispose { if (hostActivity != null && before != null) hostActivity.requestedOrientation = before }
    }

    // Re-anchor focus to the selected top tab whenever the tab changes or an overlay closes.
    // Without this, tapping a tab (which does not move focus) or closing Integrations leaves
    // the remote with no focused control, and the next D-pad press lands somewhere random.
    LaunchedEffect(state.tab, musicOverlayOpen) {
        if (!musicOverlayOpen) {
            kotlinx.coroutines.delay(250)
            runCatching { topNavFocus.requestFocus() }
        }
    }
    // Tapping the art (or artist) in Now Playing opens a detail page; close Now Playing
    // once that page is actually open.
    LaunchedEffect(state.detail.open) {
        if (state.detail.open) {
            if (showNowPlaying) returnToNowPlaying = true
            showNowPlaying = false
        } else if (returnToNowPlaying) {
            // back from that page: Now Playing is where you were
            returnToNowPlaying = false
            if (playback.song != null) showNowPlaying = true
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
        openNuvioSidebar()
    }
    // From Library, Search, Local and the rest, Back goes to Home first; from Home it opens Nuvio's menu
    BackHandler(enabled = !musicOverlayOpen && !sidebarExpanded && state.tab != MusicTab.HOME) {
        selectTab(MusicTab.HOME)
    }

    MusicTextTheme {
        BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val phoneHeader = true
        // On the phone the page runs behind the system bars: only the sides keep their room, and the pages and the
        // header pad themselves for the status bar and the gesture bar.
        val statusTop = androidx.compose.foundation.layout.WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        val navInset = if (phoneHeader) {
            androidx.compose.foundation.layout.WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        } else {
            0.dp
        }
        val maxWidthPx = with(density) { maxWidth.toPx() }
        val maxHeightPx = with(density) { maxHeight.toPx() }
        val edgePx = with(density) { 14.dp.toPx() }
        val miniBottomClearancePx = with(density) {
            (maxOf(LocalNuvioBottomNavigationOverlayPadding.current, 120.dp) + 8.dp).toPx()
        }
        val maxMiniWidthPx = minOf(
            maxWidthPx - 2 * edgePx,
            (maxHeightPx - miniBottomClearancePx - 2 * edgePx) * 16f / 9f,
        ).coerceAtLeast(with(density) { 160.dp.toPx() })
        val maxMiniWidthDp = with(density) { maxMiniWidthPx.toDp().value }
        val miniWidthPx = with(density) { miniVideoWidthDp.dp.toPx() }
        val miniHeightPx = miniWidthPx * 9f / 16f
        val defaultMiniX = (maxWidthPx - miniWidthPx - edgePx).coerceAtLeast(0f)
        val defaultMiniY = with(density) { 120.dp.toPx() }
        val miniPos = miniVideoOffset ?: Offset(defaultMiniX, defaultMiniY)
        LaunchedEffect(maxWidthPx, maxHeightPx, miniBottomClearancePx, miniVideoWidthDp) {
            miniVideoOffset = (miniVideoOffset ?: Offset(defaultMiniX, defaultMiniY)).let {
                Offset(
                    it.x.coerceIn(0f, (maxWidthPx - miniWidthPx).coerceAtLeast(0f)),
                    it.y.coerceIn(0f, (maxHeightPx - miniHeightPx - miniBottomClearancePx).coerceAtLeast(0f)),
                )
            }
        }
        // A theme module's app background goes behind everything, over a black base; without one the song's own wash does.
        // a dynamic theme takes its accent from the cover of the song playing
        val dynamicSongColor = rememberSongColor(playback.song?.let { it.thumbnailUrl ?: it.title })
        SideEffect { MusicLookCompose.setSongColor(dynamicSongColor) }
        // the import pill gives way to the folded header's buttons, which sit in the same place
        var importPillHidden by remember { mutableStateOf(false) }
        val appSkin by MusicSkinHost.background.collectAsState()
        val skinBackdrop = appSkin
        Box(Modifier.fillMaxSize().background(MusicPalette.background))
        if (skinBackdrop != null) {
            SkinAppBackdrop(
                skin = skinBackdrop,
                coverUrl = playback.song?.thumbnailUrl,
                modifier = Modifier.fillMaxSize()
            )
        }
        Column(
            Modifier
                .fillMaxSize()
                .then(
                    if (skinBackdrop == null) {
                        Modifier.songWash(playback.song?.let { it.thumbnailUrl ?: it.title })
                    } else {
                        Modifier
                    }
                )
                .windowInsetsPadding(
                    if (phoneHeader) {
                        WindowInsets.safeDrawing
                            .only(androidx.compose.foundation.layout.WindowInsetsSides.Horizontal)
                            .add(WindowInsets.ime)
                    } else {
                        WindowInsets.safeDrawing
                    }
                )
        ) {
            if (!phoneHeader) MusicTopNavigation(
                selectedTab = state.tab,
                onTabSelected = ::selectTab,
                playback = playback,
                accountName = account.accountName,
                accountAvatar = account.accounts.firstOrNull { it.selected }?.avatar,
                partyRunning = party.running,
                partyOpen = showParty,
                integrationsOpen = showIntegrations,
                onOpenNowPlaying = { showNowPlaying = true },
                onOpenAccount = { showAccountSwitcher = true },
                onOpenSettings = { showSettings = true },
                onOpenParty = {
                    settingsBelow = false
                    showParty = true
                },
                onOpenIntegrations = {
                    settingsBelow = false
                    showIntegrations = true
                    showWebDav = false
                    showNavidrome = false
                },
                onOpenNuvioMenu = { openNuvioSidebar() },
                initialFocus = topNavFocus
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
            val navBottomPadding = LocalNuvioBottomNavigationOverlayPadding.current
            val miniVisible = playback.song != null && !showVideoMode && (musicVideo == null || musicVideoMinimized)
            // Lets Nuvio's Floating button sit above this mini player while it is showing.
            androidx.compose.runtime.SideEffect { MusicHost.screenMiniVisible = miniVisible }
            androidx.compose.runtime.DisposableEffect(Unit) {
                onDispose { MusicHost.screenMiniVisible = false }
            }
            // An album or artist page stays on screen while it slides away.
            val motionScale = LocalMotionScale.current
            var detailExiting by remember { mutableStateOf(false) }
            var lastDetail by remember { mutableStateOf<MusicDetailState?>(null) }
            SideEffect { if (state.detail.open) lastDetail = state.detail }
            LaunchedEffect(state.detail.open) {
                if (state.detail.open) {
                    detailExiting = false
                } else if (lastDetail != null) {
                    detailExiting = true
                    kotlinx.coroutines.delay(motionDuration(320, motionScale).toLong())
                    detailExiting = false
                }
            }
            // The folded header floats over the page; a page that has its own top bar or is a pushed page hides it.
            val headerShown = phoneHeader && !state.detail.open && !detailExiting && openPlaylistId == null &&
                state.explore.selected == null && !showWebDav && !showNavidrome && !showSources &&
                !showIntegrations
            SideEffect { importPillHidden = headerShown }
            // Room for Nuvio's bar, and for the mini player above it when a song is loaded.
            val pageBottomInset = navBottomPadding + navInset + MusicHost.miniRise + if (miniVisible) 82.dp else 24.dp
            // Every page's list scrolls on under the mini player instead of stopping above a strip: the rows dissolve
            // into a soft shade there, and each list leaves its own room at the end so the last row can be reached.
            val homeFlows = headerShown
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
            Box(
                Modifier
                    .fillMaxSize()
                    // Home runs up under the header; the other sections start below it.
                    .padding(
                        top = when {
                            !phoneHeader -> 0.dp
                            // a pushed page on a phone runs up behind the status bar and makes room for it itself
                            (state.detail.open || detailExiting) &&
                                isPhoneScreen() -> 0.dp
                            !headerShown -> statusTop
                            state.tab == MusicTab.HOME -> 0.dp
                            else -> OrbHeaderInset + statusTop
                        }
                    )
                    // nothing is held back at the bottom: the mini player floats over the page, and a list leaves its own room
                    .padding(bottom = 0.dp)
            ) {
              androidx.compose.runtime.CompositionLocalProvider(
                  LocalMusicListBottomInset provides if (state.tab != MusicTab.HOME) pageBottomInset else 0.dp
              ) {
                when {
                    // The page itself is drawn above this content, so it can slide out as well as in.
                    state.detail.open && !detailExiting -> Unit
                    state.tab == MusicTab.HOME -> MusicHomeScreen(
                        state = state.home,
                        recentSongs = recents.map { it.toSong() },
                        localPlaylists = playlists,
                        gemini = gemini,
                        curation = state.home.curation,
                        curationLoading = state.home.curationLoading,
                        homeRows = homeRows,
                        onShelfItemClick = ::openShelfItem,
                        onPlayShelfItem = { shelf, index ->
                            viewModel.playShelfItem(shelf, index)
                            showNowPlaying = true
                        },
                        onPlayCurated = { songs, index -> play(songs, index) },
                        onIdentify = { query ->
                            selectTab(MusicTab.SEARCH)
                            viewModel.onSearchQueryChanged(query)
                            viewModel.submitSearch(query)
                        },
                        onCustomizeHome = { showCustomizeHome = true },
                        onOpenRecents = { showRecents = true },
                        orbHeader = phoneHeader,
                        statusTop = statusTop,
                        bottomInset = if (homeFlows) pageBottomInset else 0.dp,
                        onMood = { query ->
                            selectTab(MusicTab.SEARCH)
                            viewModel.onSearchQueryChanged(query)
                            viewModel.submitSearch(query)
                        },
                        onOpenLiked = {
                            libraryStartOnLiked = true
                            selectTab(MusicTab.LIBRARY)
                        },
                        likedCount = liked.size + state.accountLibrary.liked.size,
                        onOpenLocalPlaylist = { openPlaylistId = it.id },
                        onOpenGeminiAlbum = { album ->
                            viewModel.openDetail(
                                browseId = album.id.removePrefix("gemini:album:"),
                                title = album.name,
                                subtitle = album.artist,
                                thumbnailUrl = album.artworkUrl,
                                type = BrowseType.ALBUM
                            )
                        },
                        onHeroDetails = { item ->
                            item.browseId?.let { id ->
                                viewModel.openDetail(
                                    browseId = id,
                                    title = item.title,
                                    subtitle = item.subtitle,
                                    thumbnailUrl = item.thumbnailUrl,
                                    type = browseTypeOf(id)
                                )
                            }
                        },
                        onLoadMore = viewModel::loadMoreHome,
                        onRetry = viewModel::loadHome
                    )
                    state.tab == MusicTab.EXPLORE || state.explore.selected != null -> MusicExploreScreen(
                        state = state.explore,
                        curation = state.home.curation,
                        curationLoading = state.home.curationLoading,
                        onMoodClick = viewModel::openMood,
                        onMoodBack = viewModel::closeMood,
                        onShelfItemClick = ::openShelfItem,
                        onPlayShelfItem = { shelf, index ->
                            viewModel.playShelfItem(shelf, index)
                            showNowPlaying = true
                        },
                        onRetry = viewModel::loadExplore,
                        onPlayCurated = { songs, index -> play(songs, index) },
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
                                subtitle = artistLabel,
                                thumbnailUrl = artist.thumbnailUrl,
                                type = BrowseType.ARTIST
                            )
                        }
                    )
                    state.tab == MusicTab.LIBRARY && openPlaylist != null ->
                        MusicLocalPlaylistPhone(
                            playlist = openPlaylist,
                            onBack = { openPlaylistId = null },
                            onPlay = { songs, index -> play(songs, index) },
                            onDelete = {
                                MusicLibrary.deletePlaylist(openPlaylist.id)
                                openPlaylistId = null
                            },
                            onOpenNowPlaying = { showNowPlaying = true },
                            onArtistClick = { name, artistId ->
                                if (!artistId.isNullOrBlank()) {
                                    viewModel.openDetail(
                                        browseId = artistId,
                                        title = name,
                                        subtitle = "",
                                        thumbnailUrl = null,
                                        type = BrowseType.ARTIST
                                    )
                                } else {
                                    viewModel.openArtistByQuery(name, null)
                                }
                            }
                        )
                    state.tab == MusicTab.LIBRARY && openPlaylist != null ->
                        MusicLocalPlaylistScreen(
                            onPlaySongs = { songs, index -> play(songs, index) },
                            onOpenNowPlaying = { showNowPlaying = true },
                            onArtistClick = { name, artistId ->
                                if (!artistId.isNullOrBlank()) {
                                    viewModel.openDetail(
                                        browseId = artistId,
                                        title = name,
                                        subtitle = "",
                                        thumbnailUrl = null,
                                        type = BrowseType.ARTIST
                                    )
                                } else {
                                    viewModel.openArtistByQuery(name, null)
                                }
                            },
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
                    state.tab == MusicTab.LIBRARY -> MusicLibraryPhone(
                        liked = liked.map { it.toSong() },
                        recents = recents.map { it.toSong() },
                        playlists = playlists,
                        accountName = account.accountName,
                        accountLiked = state.accountLibrary.liked,
                        accountPlaylists = state.accountLibrary.playlists,
                        accountLoading = state.accountLibrary.loading,
                        onRefreshAccount = viewModel::refreshAccountLibrary,
                        onAddMusic = { showAddMusic = true },
                        startOnLiked = libraryStartOnLiked,
                        onStartConsumed = { libraryStartOnLiked = false },
                        onReviewLikes = { showLikesReview = true },
                        onOpenPlaylist = { playlist -> openPlaylistId = playlist.id },
                        onOpenAccountPlaylist = { playlist ->
                            viewModel.openDetail(
                                browseId = "account:playlist:${playlist.id}",
                                title = playlist.title,
                                subtitle = youtubeMusicAccountLabel,
                                thumbnailUrl = playlist.thumbnailUrl,
                                type = BrowseType.PLAYLIST
                            )
                        },
                        onPlay = { songs, index -> play(songs, index) },
                        onOpenBrowse = { browseId, title, subtitle, thumbnailUrl, type ->
                            viewModel.openDetail(
                                browseId = browseId,
                                title = title,
                                subtitle = subtitle,
                                thumbnailUrl = thumbnailUrl,
                                type = type
                            )
                        }
                    )
                    state.tab == MusicTab.LIBRARY -> MusicLibraryScreen(
                        onPlay = { songs, index -> play(songs, index) },
                        onOpenBrowse = { browseId, title, subtitle, thumbnailUrl, type ->
                            viewModel.openDetail(
                                browseId = browseId,
                                title = title,
                                subtitle = subtitle,
                                thumbnailUrl = thumbnailUrl,
                                type = type
                            )
                        },
                        startOnLiked = libraryStartOnLiked,
                        onStartConsumed = { libraryStartOnLiked = false },
                        liked = liked.map { it.toSong() },
                        recents = recents.map { it.toSong() },
                        playlists = playlists,
                        accountName = account.accountName,
                        accountLiked = state.accountLibrary.liked,
                        accountPlaylists = state.accountLibrary.playlists,
                        accountLoading = state.accountLibrary.loading,
                        onRefreshAccount = viewModel::refreshAccountLibrary,
                        onSignIn = {
                            showAccount = true
                            accountViewModel.startSignIn()
                        },
                        onManageAccount = { showAccount = true },
                        onPlayAccountLiked = { index ->
                            play(state.accountLibrary.liked, index)
                        },
                        onOpenAccountPlaylist = { playlist ->
                            viewModel.openDetail(
                                browseId = "account:playlist:${playlist.id}",
                                title = playlist.title,
                                subtitle = youtubeMusicAccountLabel,
                                thumbnailUrl = playlist.thumbnailUrl,
                                type = BrowseType.PLAYLIST
                            )
                        },
                        onCreatePlaylist = {
                            val created = MusicLibrary.createPlaylist()
                            openPlaylistId = created.id
                        },
                        onPlayLiked = { index ->
                            play(liked.map { it.toSong() }, index)
                        },
                        onPlayRecents = { index ->
                            play(recents.map { it.toSong() }, index)
                        },
                        onOpenPlaylist = { playlist -> openPlaylistId = playlist.id },
                        onPlayDownloaded = { songs, index -> play(songs, index) }
                    )
                    state.tab == MusicTab.LOCAL -> MusicLocalScreen(
                        onPlay = { songs, index -> play(songs, index) }
                    )
                    state.tab == MusicTab.RADIO -> {
                        remember { RadioPlatform.start(context) }
                        RadioScreen(18.dp, 12.dp + LocalMusicListBottomInset.current, playing = playback.song?.videoId?.removePrefix("radio:")) { play(listOf(it.asSong()), 0) }
                    }
                    else -> MusicSearchScreen(
                        state = state.search,
                        explore = state.explore,
                        curation = state.home.curation,
                        recommended = remember(state.home.shelves, state.home.curation) {
                            recommendedSongs(state.home.shelves, state.home.curation, MusicTasteSignals.blocked())
                        },
                        onMoodClick = viewModel::openMood,
                        onPlayCurated = { songs, index -> play(songs, index) },
                        onRetryExplore = viewModel::loadExplore,
                        onQueryChange = viewModel::onSearchQueryChanged,
                        onSubmit = { query ->
                            viewModel.submitSearch(query)
                        },
                        onFilterChange = viewModel::setSearchFilter,
                        onSourceChange = viewModel::setSearchSource,
                        onRecentSongClick = { song -> play(listOf(song), 0) },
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
                        onOpenExplore = { selectTab(MusicTab.EXPLORE) }
                    )
                }
              }
                val layerDetail = if (state.detail.open) state.detail else if (detailExiting) lastDetail else null
                if (layerDetail != null) {
                    androidx.compose.runtime.key(layerDetail.browseId) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(MusicPalette.background)
                                .musicEnter(EnterEdge.RIGHT, active = state.detail.open)
                        ) {
                            MusicDetailScreen(
                                state = layerDetail,
                                edgeToEdge = true,
                                onBack = viewModel::closeDetail,
                                onPlay = { index ->
                                    viewModel.playDetail(index)
                                    showNowPlaying = true
                                },
                                onRetry = {
                                    viewModel.openDetail(
                                        browseId = layerDetail.browseId,
                                        title = layerDetail.title,
                                        subtitle = layerDetail.subtitle,
                                        thumbnailUrl = layerDetail.thumbnailUrl,
                                        type = layerDetail.type
                                    )
                                },
                                onShelfItemClick = ::openShelfItem,
                                onLoadMore = viewModel::loadMoreDetail,
                                onArtistClick = { name, artistId ->
                                    if (!artistId.isNullOrBlank()) {
                                        viewModel.openDetail(
                                            browseId = artistId,
                                            title = name,
                                            subtitle = "",
                                            thumbnailUrl = null,
                                            type = BrowseType.ARTIST
                                        )
                                    } else {
                                        viewModel.openArtistByQuery(name, null)
                                    }
                                },
                                onPlaySongs = { songs, index ->
                                    MusicPlayer.playQueue(songs, index)
                                    showNowPlaying = true
                                },
                                onOpenNowPlaying = { showNowPlaying = true }
                            )
                        }
                    }
                }
            }
            // nothing is drawn behind the mini player: it floats over the page, as it does on Home
            if (miniVisible) {
                MusicMiniPlayer(
                    playback = playback,
                    onOpen = { showNowPlaying = true },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 10.dp)
                        .padding(bottom = navBottomPadding + navInset + MusicHost.miniRise + 8.dp)
                        // measured inside the padding: the player grows out of the card itself, not the room around it
                        .onGloballyPositioned { c ->
                            miniBounds = Rect(c.positionOnScreen(), c.size.toSize())
                        }
                )
            }
            if (headerShown) {
                Box(Modifier.align(Alignment.TopCenter)) {
                    // the shade starts at the very top of the screen, over the status bar, so rows scrolling under it dissolve
                    MusicHeaderFade(
                        height = statusTop + 110.dp,
                        strength = if (state.tab == MusicTab.HOME) 0.55f else 0.85f
                    )
                    MusicCollapsedHeader(
                        modifier = Modifier.padding(top = statusTop),
                        selected = state.tab,
                        onSelect = ::selectTab,
                        accountName = account.accountName,
                        accountAvatar = account.accounts.firstOrNull { it.selected }?.avatar,
                        onOpenAccount = { showAccountSwitcher = true },
                        onOpenSettings = { showSettings = true },
                    )
                }
            }
            }
        }
        if (showVideoMode) {
            MusicVideoModeScreen(
                onClose = {
                    showVideoMode = false
                    showNowPlaying = true
                }
            )
        }
        // "Added to queue" / "Added to library" after a swipe on a song
        MusicSwipeNoticeHost(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(bottom = 150.dp)
        )
        // a small status pill at the top while an import runs
        MusicImportStatusPill(
            Modifier
                .align(Alignment.TopCenter)
                .padding(top = androidx.compose.foundation.layout.WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 6.dp),
            hidden = importPillHidden
        )
        }
    }

    // Shows only while Monochrome's site check needs a tap.
    MusicWebCheckCard()

    MusicOverlayDialog(
        show = showNowPlaying,
        onDismiss = { showNowPlaying = false },
        edge = EnterEdge.BOTTOM,
        origin = miniBounds.takeIf { playback.song != null },
        reveal = npReveal
    ) {
        MusicNowPlayingScreen(
            onClose = { showNowPlaying = false },
            onOpenSettings = { showSettings = true },
            onOpenMusicVideo = { _, _ ->
                // the song keeps playing: full screen is another view of it, not a second player
                showNowPlaying = false
                showVideoMode = true
            },
            onOpenAlbum = { browseId, title, artist, thumbnailUrl ->
                returnToNowPlaying = true
                showNowPlaying = false
                if (!browseId.isNullOrBlank()) {
                    viewModel.openDetail(
                        browseId = browseId,
                        title = title,
                        subtitle = artist.ifBlank { albumLabel },
                        thumbnailUrl = thumbnailUrl,
                        type = BrowseType.ALBUM
                    )
                } else {
                    viewModel.openAlbumByQuery(title, artist, thumbnailUrl)
                }
            },
            onOpenArtist = { browseId, name, thumbnailUrl ->
                returnToNowPlaying = true
                showNowPlaying = false
                if (!browseId.isNullOrBlank()) {
                    viewModel.openDetail(
                        browseId = browseId,
                        title = name,
                        subtitle = artistLabel,
                        thumbnailUrl = thumbnailUrl,
                        type = BrowseType.ARTIST
                    )
                } else {
                    viewModel.openArtistByQuery(name, thumbnailUrl)
                }
            }
        )
    }

    MusicOverlayDialog(show = showAddMusic, onDismiss = { showAddMusic = false }, edge = EnterEdge.NONE) {
        MusicMoreSheet(
            title = stringResource(Res.string.music_add_title),
            subtitle = stringResource(Res.string.music_add_sub),
            items = listOf(
                MoreSheetItem(
                    Icons.Default.Download,
                    stringResource(Res.string.music_add_import),
                    stringResource(Res.string.music_add_import_detail),
                ) {
                    settingsBelow = false
                    showIntegrations = true
                    showWebDav = false
                    showNavidrome = false
                },
                MoreSheetItem(
                    Icons.Default.PhoneAndroid,
                    stringResource(Res.string.music_add_files),
                    stringResource(Res.string.music_add_files_detail),
                ) { selectTab(MusicTab.LOCAL) },
                MoreSheetItem(
                    Icons.Default.Link,
                    stringResource(Res.string.music_add_link),
                    stringResource(Res.string.music_add_link_detail),
                ) { showLinkDialog = true },
                MoreSheetItem(
                    Icons.Default.Add,
                    stringResource(Res.string.music_ui_new_playlist),
                    stringResource(Res.string.music_add_new_detail),
                ) {
                    val created = MusicLibrary.createPlaylist()
                    openPlaylistId = created.id
                },
            ),
            onDismiss = { showAddMusic = false }
        )
    }

    if (showAccountSwitcher) {
        MusicAccountSwitcherSheet(
            onDismiss = { showAccountSwitcher = false },
            onAddAccount = {
                showAccount = true
                accountViewModel.startSignIn()
            },
        )
    }

    // Keep the YouTube account state in step after any switch, remove or finished sign-in.
    LaunchedEffect(Unit) {
        MusicAccountRepository.activeAccountChanges.collect { accountViewModel.refresh() }
    }

    if (showLinkDialog) {
        MusicLinkDialog(
            onOpen = { openMusicLink(it) },
            onDismiss = { showLinkDialog = false },
        )
    }

    MusicOverlayDialog(show = showRecents, onDismiss = { showRecents = false }, onOpenNowPlaying = { showNowPlaying = true }, onMiniBounds = { miniBounds = it }) {
        MusicRecentlyPlayedScreen(
            songs = recents.map { it.toSong() },
            playedAt = recents.map { it.addedAt },
            onBack = { showRecents = false },
            onPlay = { songs, index -> play(songs, index) },
        )
    }

    MusicOverlayDialog(show = showCustomizeHome, onDismiss = { showCustomizeHome = false }, onOpenNowPlaying = { showNowPlaying = true }, onMiniBounds = { miniBounds = it }) {
        MusicCustomizeHomeScreen(onClose = { showCustomizeHome = false })
    }

    MusicOverlayDialog(show = showSettings, onDismiss = { showSettings = false }, onOpenNowPlaying = { showNowPlaying = true }, onMiniBounds = { miniBounds = it }) {
        MusicSettingsScreen(
            onClose = { showSettings = false },
            onOpenParty = {
                showSettings = false
                settingsBelow = true
                showParty = true
            },
            onOpenIntegrations = {
                showIntegrations = true
                showWebDav = false
                showNavidrome = false
            },
            onOpenStorage = { showStorage = true },
            onOpenProfile = { showProfile = true },
            onOpenSources = { showSources = true }
        )
    }

    // Integrations and the pages it opens stack one over the other, so Back always lands on the page it came from.
    MusicOverlayDialog(show = showIntegrations, onDismiss = { showIntegrations = false }, onOpenNowPlaying = { showNowPlaying = true }, onMiniBounds = { miniBounds = it }) {
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
            MusicIntegrationsScreen(
                onClose = { showIntegrations = false },
                onOpenWebDav = { showWebDav = true },
                onOpenNavidrome = { showNavidrome = true },
                onOpenSources = { showSources = true },
                onOpenYouTube = { showAccount = true }
            )
        }
    }

    MusicOverlayDialog(show = showWebDav, onDismiss = { showWebDav = false }, onOpenNowPlaying = { showNowPlaying = true }, onMiniBounds = { miniBounds = it }) {
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
            MusicWebDavScreen(
                onClose = { showWebDav = false },
                onPlay = { songs, index ->
                    showWebDav = false
                    showIntegrations = false
                    showSettings = false
                    MusicPlayer.playQueue(songs, index)
                    showNowPlaying = true
                }
            )
        }
    }

    MusicOverlayDialog(show = showNavidrome, onDismiss = { showNavidrome = false }, onOpenNowPlaying = { showNowPlaying = true }, onMiniBounds = { miniBounds = it }) {
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
            MusicNavidromeScreen(
                onClose = { showNavidrome = false },
                onOpenPage = { browseId, title, subtitle, thumbnailUrl, type ->
                    showNavidrome = false
                    showIntegrations = false
                    showSettings = false
                    viewModel.openDetail(browseId, title, subtitle, thumbnailUrl, type)
                },
                onPlay = { songs, index ->
                    showNavidrome = false
                    showIntegrations = false
                    showSettings = false
                    MusicPlayer.playQueue(songs, index)
                    showNowPlaying = true
                }
            )
        }
    }

    MusicOverlayDialog(show = showSources, onDismiss = { showSources = false }, onOpenNowPlaying = { showNowPlaying = true }, onMiniBounds = { miniBounds = it }) {
        MusicSourcesScreen(onClose = { showSources = false })
    }

    MusicOverlayDialog(show = showLikesReview, onDismiss = { showLikesReview = false }, onOpenNowPlaying = { showNowPlaying = true }, onMiniBounds = { miniBounds = it }) {
        MusicLikedReviewPage(
            accountLiked = state.accountLibrary.liked,
            onClose = { showLikesReview = false }
        )
    }

    MusicOverlayDialog(show = showStorage, onDismiss = { showStorage = false }, onOpenNowPlaying = { showNowPlaying = true }, onMiniBounds = { miniBounds = it }) {
        MusicStoragePage(onBack = { showStorage = false })
    }

    MusicOverlayDialog(show = showProfile, onDismiss = { showProfile = false }, onOpenNowPlaying = { showNowPlaying = true }, onMiniBounds = { miniBounds = it }) {
        MusicProfilePage(
            onBack = { showProfile = false },
            onOpenBlocked = {
                showProfile = false
                showSettings = true
            }
        )
    }

    val closeParty = {
        showParty = false
        if (settingsBelow) {
            settingsBelow = false
            showSettings = true
        }
    }
    MusicOverlayDialog(show = showParty, onDismiss = closeParty, onOpenNowPlaying = { showNowPlaying = true }, onMiniBounds = { miniBounds = it }) {
        MusicPartyScreen(onClose = closeParty)
    }

    MusicOverlayDialog(show = showAccount, onDismiss = { showAccount = false }, onOpenNowPlaying = { showNowPlaying = true }, onMiniBounds = { miniBounds = it }) {
        MusicAccountScreen(
            account = account,
            profileName = profileName,
            onClose = { showAccount = false },
            onSignIn = { accountViewModel.startSignIn() },
            onCancelSignIn = { accountViewModel.cancelSignIn() },
            onSelectAccount = { id ->
                accountViewModel.selectAccount(id) { viewModel.reloadForAccount() }
            },
            onAddAccount = { accountViewModel.startSignIn() },
            onSignOut = {
                accountViewModel.signOut { viewModel.reloadForAccount() }
            },
            onLinkToNuvioOne = accountViewModel::linkToNuvioOne,
            onOpenSync = { showYtSync = true }
        )
    }

    MusicOverlayDialog(show = showYtSync, onDismiss = { showYtSync = false }, onOpenNowPlaying = { showNowPlaying = true }, onMiniBounds = { miniBounds = it }) {
        MusicYtSyncScreen(onClose = { showYtSync = false })
    }
}

@Composable
private fun MusicTextTheme(content: @Composable () -> Unit) {
    val base = LocalTextStyle.current
    val density = LocalDensity.current
    CompositionLocalProvider(
        LocalTextStyle provides base.copy(fontFamily = MusicSans),
        // Music is a dense, editorial section; the TV UI reads better slightly tighter than
        // the host shell. One scale here keeps every screen, row and overlay consistent.
        LocalDensity provides Density(
            density = density.density * MUSIC_UI_SCALE,
            fontScale = density.fontScale
        )
    ) {
        content()
    }
}

@Composable
private fun MusicOverlayDialog(
    show: Boolean,
    onDismiss: () -> Unit,
    edge: EnterEdge = EnterEdge.RIGHT,
    origin: Rect? = null,
    reveal: NpReveal? = null,
    // When set, the mini player stays at the bottom of this page, and a tap on it opens the full player.
    onOpenNowPlaying: (() -> Unit)? = null,
    onMiniBounds: ((Rect) -> Unit)? = null,
    content: @Composable () -> Unit
) {
    // Stay composed while the page slides away, then let go of the window.
    var present by remember { mutableStateOf(show) }
    val scale = LocalMotionScale.current
    if (show && !present) present = true
    LaunchedEffect(show) {
        if (!show) {
            kotlinx.coroutines.delay(motionDuration(320, scale).toLong())
            present = false
        }
    }
    if (!present) return
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnBackPress = false,
            dismissOnClickOutside = false
        )
    ) {
        MusicTextTheme {
            // With a known starting rectangle (the mini player) the page grows out of it; otherwise it slides.
            var rootOrigin by remember { mutableStateOf(Offset.Zero) }
            val enter = when {
                edge == EnterEdge.NONE -> Modifier
                origin != null -> Modifier.musicExpand(origin.translate(-rootOrigin), active = show, reveal = reveal)
                else -> Modifier.musicEnter(edge, active = show)
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .onGloballyPositioned { rootOrigin = it.positionOnScreen() }
                    .then(enter)
            ) {
                val playback by MusicPlayer.state.collectAsState()
                val miniShown = onOpenNowPlaying != null && playback.song != null
                val navInset = androidx.compose.foundation.layout.WindowInsets.navigationBars
                    .asPaddingValues().calculateBottomPadding()
                // The page runs to the bottom edge and the mini player floats over it; a list leaves its own room at the end
                // so the last row can be reached.
                Box(
                    Modifier
                        .fillMaxSize()
                        .then(if (miniShown) Modifier.background(Color.Black) else Modifier)
                ) {
                    androidx.compose.runtime.CompositionLocalProvider(
                        LocalMusicListBottomInset provides if (miniShown) navInset + 82.dp else 0.dp
                    ) {
                        content()
                    }
                }
                if (miniShown) {
                    MusicMiniPlayer(
                        playback = playback,
                        onOpen = { onOpenNowPlaying?.invoke() },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 10.dp)
                            .padding(bottom = navInset + 8.dp)
                            .onGloballyPositioned { c ->
                                onMiniBounds?.invoke(Rect(c.positionOnScreen(), c.size.toSize()))
                            }
                    )
                }
            }
        }
    }
}

@Composable
private fun MusicTopNavigation(
    selectedTab: MusicTab,
    onTabSelected: (MusicTab) -> Unit,
    playback: MusicPlayer.State,
    accountName: String?,
    accountAvatar: String?,
    partyRunning: Boolean,
    partyOpen: Boolean,
    integrationsOpen: Boolean,
    onOpenNowPlaying: () -> Unit,
    onOpenAccount: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenParty: () -> Unit,
    onOpenIntegrations: () -> Unit,
    onOpenNuvioMenu: () -> Unit,
    initialFocus: FocusRequester
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // A phone has no room for the brand, the page tabs and the account controls on one line.
        // Stack them into two rows there, with the tabs scrolling sideways like the concept.
        // TVs keep the original single-row layout.
        if (maxWidth < 1040.dp) {
            // Nuvio's own bar owns the bottom, so the four Music sections sit at the top.
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MusicSectionControl(
                    selected = selectedTab,
                    onSelect = onTabSelected,
                    modifier = Modifier.weight(1f)
                )
                MusicHeaderButton(
                    description = accountName
                        ?: stringResource(Res.string.music_ui_sign_in_to_youtube_music),
                    onClick = onOpenAccount
                ) {
                    MusicProfileAvatar(Modifier.fillMaxSize())
                }
                MusicHeaderButton(
                    description = stringResource(Res.string.music_settings_title),
                    onClick = onOpenSettings
                ) {
                    Icon(
                        Icons.Default.Tune,
                        contentDescription = null,
                        tint = MusicPalette.text,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        } else {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(68.dp)
                    .padding(horizontal = 24.dp)
            ) {
                MusicBrand(Modifier.align(Alignment.CenterStart))
                MusicNavigationPill(
                    selectedTab = selectedTab,
                    onTabSelected = onTabSelected,
                    partyRunning = partyRunning,
                    partyOpen = partyOpen,
                    integrationsOpen = integrationsOpen,
                    onOpenParty = onOpenParty,
                    onOpenIntegrations = onOpenIntegrations,
                    onOpenNuvioMenu = onOpenNuvioMenu,
                    initialFocus = initialFocus,
                    modifier = Modifier.align(Alignment.Center)
                )
                Row(
                    modifier = Modifier.align(Alignment.CenterEnd),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    MusicAccountButton(
                        name = accountName,
                        avatar = accountAvatar,
                        onClick = onOpenAccount
                    )
                    MusicSettingsButton(onClick = onOpenSettings)
                }
            }
        }
    }
}

@Composable
private fun MusicNavigationPill(
    selectedTab: MusicTab,
    onTabSelected: (MusicTab) -> Unit,
    partyRunning: Boolean,
    partyOpen: Boolean,
    integrationsOpen: Boolean,
    onOpenParty: () -> Unit,
    onOpenIntegrations: () -> Unit,
    onOpenNuvioMenu: () -> Unit,
    initialFocus: FocusRequester,
    scrollable: Boolean = false,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(50)
    Row(
        modifier
            .height(40.dp)
            .clip(shape)
            .background(MusicPalette.surface.copy(alpha = 0.96f))
            .border(1.dp, Color.White.copy(alpha = 0.08f), shape)
            .padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        if (scrollable) {
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                MusicNavItems(
                    selectedTab = selectedTab,
                    onTabSelected = onTabSelected,
                    partyRunning = partyRunning,
                    partyOpen = partyOpen,
                    integrationsOpen = integrationsOpen,
                    onOpenParty = onOpenParty,
                    onOpenIntegrations = onOpenIntegrations,
                    onOpenNuvioMenu = onOpenNuvioMenu,
                    initialFocus = initialFocus
                )
            }
        } else {
            MusicNavItems(
                selectedTab = selectedTab,
                onTabSelected = onTabSelected,
                partyRunning = partyRunning,
                partyOpen = partyOpen,
                integrationsOpen = integrationsOpen,
                onOpenParty = onOpenParty,
                onOpenIntegrations = onOpenIntegrations,
                onOpenNuvioMenu = onOpenNuvioMenu,
                initialFocus = initialFocus
            )
        }
    }
}

@Composable
private fun RowScope.MusicNavItems(
    selectedTab: MusicTab,
    onTabSelected: (MusicTab) -> Unit,
    partyRunning: Boolean,
    partyOpen: Boolean,
    integrationsOpen: Boolean,
    onOpenParty: () -> Unit,
    onOpenIntegrations: () -> Unit,
    onOpenNuvioMenu: () -> Unit,
    initialFocus: FocusRequester
) {
        val overlayOpen = partyOpen || integrationsOpen
        MusicTopNavItem(
            label = stringResource(Res.string.compose_nav_home),
            selected = !overlayOpen && selectedTab == MusicTab.HOME,
            modifier = if (!overlayOpen && selectedTab == MusicTab.HOME) {
                Modifier.focusRequester(initialFocus)
            } else {
                Modifier
            },
            onLeftEdge = onOpenNuvioMenu,
            onClick = { onTabSelected(MusicTab.HOME) }
        )
        MusicTopNavItem(
            label = stringResource(Res.string.music_tab_explore),
            selected = !overlayOpen && selectedTab == MusicTab.EXPLORE,
            modifier = if (!overlayOpen && selectedTab == MusicTab.EXPLORE) {
                Modifier.focusRequester(initialFocus)
            } else {
                Modifier
            },
            onClick = { onTabSelected(MusicTab.EXPLORE) }
        )
        MusicTopNavItem(
            label = stringResource(Res.string.compose_nav_library),
            selected = !overlayOpen && selectedTab == MusicTab.LIBRARY,
            modifier = if (!overlayOpen && selectedTab == MusicTab.LIBRARY) {
                Modifier.focusRequester(initialFocus)
            } else {
                Modifier
            },
            onClick = { onTabSelected(MusicTab.LIBRARY) }
        )
        MusicTopNavItem(
            label = stringResource(Res.string.music_tab_local),
            selected = !overlayOpen && selectedTab == MusicTab.LOCAL,
            modifier = if (!overlayOpen && selectedTab == MusicTab.LOCAL) {
                Modifier.focusRequester(initialFocus)
            } else {
                Modifier
            },
            onClick = { onTabSelected(MusicTab.LOCAL) }
        )
        MusicTopNavItem(
            label = stringResource(Res.string.compose_nav_search),
            selected = !overlayOpen && selectedTab == MusicTab.SEARCH,
            modifier = if (!overlayOpen && selectedTab == MusicTab.SEARCH) {
                Modifier.focusRequester(initialFocus)
            } else {
                Modifier
            },
            onClick = { onTabSelected(MusicTab.SEARCH) }
        )
        MusicTopNavItem(
            label = stringResource(Res.string.music_tab_party),
            selected = partyOpen || partyRunning,
            live = partyRunning,
            onClick = onOpenParty
        )
        MusicTopNavItem(
            label = stringResource(Res.string.compose_settings_page_integrations),
            selected = integrationsOpen,
            onClick = onOpenIntegrations
        )
}

@Composable
private fun MusicBrand(modifier: Modifier = Modifier, compact: Boolean = false) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Image(
            painter = painterResource(R.drawable.nuvio_one_icon),
            contentDescription = null,
            modifier = Modifier
                .size(if (compact) 30.dp else 34.dp)
                .clip(CircleShape)
        )
        Spacer(Modifier.width(if (compact) 7.dp else 9.dp))
        Text(
            text = tr("Nuvio One Music"),
            color = MusicPalette.text,
            fontSize = if (compact) 12.5.sp else 13.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.2.sp,
            maxLines = 1
        )
    }
}

@Composable
private fun MusicTopNavItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    live: Boolean = false,
    onLeftEdge: (() -> Unit)? = null
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(50)
    val leftEdgeModifier = if (onLeftEdge == null) {
        Modifier
    } else {
        Modifier.onPreviewKeyEvent { event ->
            if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionLeft) {
                onLeftEdge()
                true
            } else {
                false
            }
        }
    }
    Row(
        modifier
            .height(32.dp)
            .then(leftEdgeModifier)
            .clip(shape)
            .background(
                when {
                    selected -> Color.White
                    focused -> MusicPalette.surfaceFocused
                    else -> Color.Transparent
                }
            )
            .border(
                width = 2.dp,
                color = when {
                    focused && selected -> MusicPalette.accent
                    focused -> Color.White
                    else -> Color.Transparent
                },
                shape = shape
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        if (live) {
            Box(
                Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(MusicPalette.accentTeal)
            )
        }
        Text(
            text = label,
            color = when {
                selected -> MusicPalette.background
                focused -> MusicPalette.text
                else -> MusicPalette.textSecondary
            },
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
private fun NowPlayingChip(
    playback: MusicPlayer.State,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier
            .width(185.dp)
            .height(32.dp)
            .clip(RoundedCornerShape(50))
            .background(if (focused) MusicPalette.surfaceFocused else MusicPalette.surface)
            .border(
                2.dp,
                if (focused) Color.White else MusicPalette.border,
                RoundedCornerShape(50)
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(start = 5.dp, end = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MusicArtwork(
            url = playback.song?.thumbnailUrl,
            modifier = Modifier.size(23.dp),
            cornerRadius = 12.dp,
            iconSize = 10.dp,
            artworkPx = 180
        )
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = playback.song?.title.orEmpty(),
                color = MusicPalette.text,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = playback.song?.artist.orEmpty().withoutChannelHandles(),
                color = MusicPalette.textSecondary,
                fontSize = 7.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        MusicPlayingIndicator(
            playing = playback.isPlaying,
            modifier = Modifier.width(13.dp)
        )
    }
}

@Composable
private fun NowPlayingMiniButton(
    playback: MusicPlayer.State,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(MusicPalette.surface)
            .border(
                2.dp,
                if (focused) Color.White else MusicPalette.border,
                CircleShape
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
    ) {
        MusicArtwork(
            url = playback.song?.thumbnailUrl,
            modifier = Modifier.fillMaxSize().padding(2.dp),
            cornerRadius = 17.dp,
            iconSize = 14.dp,
            artworkPx = 180
        )
        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .size(14.dp)
                .clip(CircleShape)
                .background(MusicPalette.accent),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                if (playback.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = stringResource(Res.string.music_ui_now_playing),
                tint = MusicPalette.background,
                modifier = Modifier.size(9.dp)
            )
        }
    }
}

@Composable
private fun MusicSettingsButton(onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(if (focused) MusicPalette.surfaceFocused else MusicPalette.surface)
            .border(
                2.dp,
                if (focused) MusicPalette.text else MusicPalette.border,
                CircleShape
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            Icons.Default.Settings,
            contentDescription = stringResource(Res.string.music_settings_title),
            tint = if (focused) MusicPalette.text else MusicPalette.textSecondary,
            modifier = Modifier.size(17.dp)
        )
    }
}

@Composable
private fun MusicAccountButton(name: String?, avatar: String?, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(if (focused) MusicPalette.surfaceFocused else MusicPalette.surface)
            .border(
                2.dp,
                if (focused) MusicPalette.text else MusicPalette.border,
                CircleShape
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        MusicProfileAvatar(
            Modifier.fillMaxSize(),
            fallbackTint = if (focused) MusicPalette.text else MusicPalette.textSecondary
        )
    }
}

/** The browse id prefixes YouTube Music uses, for cards that don't carry a type. */
private fun browseTypeOf(browseId: String): BrowseType = when {
    browseId.startsWith("navidrome:album:") -> BrowseType.ALBUM
    browseId.startsWith("navidrome:artist:") -> BrowseType.ARTIST
    browseId.startsWith("mpreb") -> BrowseType.ALBUM
    browseId.startsWith("UC") -> BrowseType.ARTIST
    browseId.startsWith("VL") || browseId.startsWith("PL") ||
        browseId.startsWith("OLAK5uy") -> BrowseType.PLAYLIST
    else -> BrowseType.OTHER
}

/** The orientation Music asks the activity for: upright on a phone, except while a music video is open full screen. */
internal fun musicRequestedOrientation(phone: Boolean, videoFullScreen: Boolean): Int? =
    if (phone && !videoFullScreen) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT else null
