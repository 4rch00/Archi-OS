package com.nuvio.app.music

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.RepeatMode as AnimationRepeatMode
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import com.nuvio.app.music.engine.data.model.Song
import nuvio.composeapp.generated.resources.compose_player_speed
import com.nuvio.app.music.audio.MusicBitPerfectUsb
import com.nuvio.app.sharePlainText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.music_settings_title
import org.jetbrains.compose.resources.stringResource
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.key
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection

/** Something that can be taken back for six seconds: what the bar says and what Undo does. */
private class NpUndo(val message: String, val undo: () -> Unit)

/**
 * Now Playing. On a phone it is the player (artwork, controls, a card with the line being sung), with
 * the lyrics page and the queue page opening over it. At least 600 dp wide, or in landscape, the same
 * parts sit in two panes. Sheets (More, timing, adding to a playlist, a queue row's menu) and the undo
 * bar open over either.
 */
@Composable
internal fun MusicNowPlayingScreen(
    onClose: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenMusicVideo: (Song, Long) -> Unit,
    onOpenAlbum: (browseId: String?, title: String, artist: String, thumbnailUrl: String?) -> Unit,
    onOpenArtist: (browseId: String?, name: String, thumbnailUrl: String?) -> Unit,
    modifier: Modifier = Modifier
) {
    // one spacing scale for the whole player: Comfortable keeps the design's gaps, Compact tightens them
    val spacing by MusicLook.playerSpacing.collectAsState()
    CompositionLocalProvider(LocalPlayerSpacing provides spacing.scale) {
        // a swipe down on the artwork brings the whole player down into the mini player
        NpCloseDragHost(onClose = onClose) {
            MusicNowPlayingContent(
                onClose = onClose,
                onOpenSettings = onOpenSettings,
                onOpenMusicVideo = onOpenMusicVideo,
                onOpenAlbum = onOpenAlbum,
                onOpenArtist = onOpenArtist,
                modifier = modifier
            )
        }
    }
}

@Composable
private fun MusicNowPlayingContent(
    onClose: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenMusicVideo: (Song, Long) -> Unit,
    onOpenAlbum: (browseId: String?, title: String, artist: String, thumbnailUrl: String?) -> Unit,
    onOpenArtist: (browseId: String?, name: String, thumbnailUrl: String?) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val state by MusicPlayer.state.collectAsState()
    val liked by MusicLibrary.liked.collectAsState()
    val playlists by MusicLibrary.playlists.collectAsState()
    val downloads by MusicDownloads.state.collectAsState()
    val scope = rememberCoroutineScope()
    val lyricsViewModel: MusicLyricsViewModel = viewModel { MusicLyricsViewModel() }
    val lyricsState by lyricsViewModel.state.collectAsState()
    val lyricsReadings by lyricsViewModel.readings.collectAsState()
    val lyricsTranslations by lyricsViewModel.translations.collectAsState()
    LaunchedEffect(Unit) {
        MusicLyricsOffsetStore.init(context)
        lyricsViewModel.attachContext(context)
    }
    val song = state.song
    val lyricsOffsetMs = rememberLyricsOffsetMs(song?.videoId)
    val dontRecommendDone = stringResource(Res.string.music_taste_dont_recommend_done)
    val undoLabel = stringResource(Res.string.music_undo)
    val queueRemovedMessage = stringResource(Res.string.music_np_queue_removed)
    var displayArtworkUrl by remember(song?.videoId, song?.thumbnailUrl) {
        mutableStateOf(song?.thumbnailUrl)
    }
    val albumId = song?.albumId?.takeIf { it.isNotBlank() }
    val artistId = song?.artistId?.takeIf { it.isNotBlank() }
        ?: song?.artists?.firstOrNull { !it.browseId.isNullOrBlank() }?.browseId
    val albumTitle = song?.albumName?.takeIf { it.isNotBlank() }
        ?: song?.title?.takeIf { it.isNotBlank() }
    val artistName = song?.artist?.takeIf { it.isNotBlank() }
    val openAlbum: (() -> Unit)? = albumTitle?.let { title ->
        {
            onOpenAlbum(
                albumId,
                title,
                artistName.orEmpty(),
                song?.thumbnailUrl
            )
        }
    }
    val openArtist: (() -> Unit)? = artistName?.let { name ->
        { onOpenArtist(artistId, name, song?.thumbnailUrl) }
    }
    var showHeroMenu by remember { mutableStateOf(false) }
    // tapping the picture opens a small menu (artist, album, about, stream) rather than jumping straight to a page
    val artOpen: (() -> Unit)? = if (song != null) ({ showHeroMenu = true }) else null
    val isLiked = song?.videoId?.let { id -> MusicLibrary.isLiked(id, liked) } == true
    val downloadEntry = song?.videoId?.let { downloads.entry(it) }
    val downloadStarting = song?.videoId?.let { downloads.starting.containsKey(it) } == true
    val downloadActive = downloadStarting ||
        downloadEntry?.status == MusicDownloadStatus.DOWNLOADING ||
        downloadEntry?.status == MusicDownloadStatus.QUEUED ||
        downloadEntry?.status == MusicDownloadStatus.PAUSED
    val downloaded = downloadEntry?.status == MusicDownloadStatus.COMPLETE
    val playFocus = remember { FocusRequester() }
    val windowInfo = LocalWindowInfo.current
    val artworkSeed = displayArtworkUrl ?: song?.title
    val tone = rememberNowPlayingTone(artworkSeed)
    val shareLabel = stringResource(Res.string.music_ui_share)
    val tools = rememberNpLyricsTools(song?.videoId)
    var showPlaylistPicker by remember { mutableStateOf(false) }
    var lyricsOpen by remember { mutableStateOf(false) }
    var queueOpen by remember { mutableStateOf(false) }
    var wideTab by remember { mutableStateOf(NpWideTab.LYRICS) }
    var showStreamInfo by remember { mutableStateOf(false) }
    var showSources by remember { mutableStateOf(false) }
    var showMixIt by remember { mutableStateOf(false) }
    var showMore by remember { mutableStateOf(false) }
    var showInfo by remember { mutableStateOf(false) }
    var showSpeed by remember { mutableStateOf(false) }
    val speedSound by MusicSettings.speedSound.collectAsState()
    var showTransitions by remember { mutableStateOf(false) }
    var queueMenu by remember { mutableStateOf<Pair<Int, Song>?>(null) }
    var undo by remember { mutableStateOf<NpUndo?>(null) }
    var lyricsBounds by remember { mutableStateOf(Rect.Zero) }
    val crossmixOn by MusicSettings.crossmixEnabled.collectAsState()
    val hasRadio = song?.localUri == null

    LaunchedEffect(song?.videoId, song?.title, song?.artist) {
        displayArtworkUrl = song?.thumbnailUrl
        if (song != null) displayArtworkUrl = MusicArtworkResolver.resolve(context, song)
    }

    DisposableEffect(Unit) {
        MusicPlayer.setFastProgress(true)
        onDispose { MusicPlayer.setFastProgress(false) }
    }

    LaunchedEffect(song?.videoId) {
        lyricsViewModel.load(song)
        MusicPlayer.prepareVideoForCurrentTrack()
    }

    LaunchedEffect(windowInfo) {
        // A dialog's window receives focus after its content composes. Wait for that focus,
        // then hand the remote to the play button.
        snapshotFlow { windowInfo.isWindowFocused }.collect { isWindowFocused ->
            if (isWindowFocused) {
                runCatching { playFocus.requestFocus() }
            }
        }
    }

    val toggleLike: () -> Unit = {
        song?.let {
            val likedNow = MusicLibrary.toggleLike(it)
            when {
                it.videoId.startsWith("navidrome:") -> scope.launch(Dispatchers.IO) {
                    MusicNavidrome.setStarred(it, likedNow)
                }
                it.localUri.isNullOrBlank() -> MusicAccountRepository.syncLike(it, likedNow)
            }
        }
    }

    BoxWithConstraints(modifier.fillMaxSize().background(Color.Black)) {
        val pageHeight = maxHeight
        val wide = isWideLayout(maxWidth.value, maxHeight.value)
        val shortWindow = pageHeight < 520.dp
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }
        val heightPx = with(density) { maxHeight.toPx() }

        // the page on top closes first: lyrics, then the queue, then the player itself
        BackHandler(enabled = lyricsOpen) { lyricsOpen = false }
        BackHandler(enabled = !lyricsOpen && queueOpen) { queueOpen = false }
        BackHandler(enabled = !lyricsOpen && !queueOpen) { onClose() }

        val lyricsPositionMs = state.positionMs + lyricsOffsetMs
        val openLyrics: () -> Unit = {
            lyricsOpen = true
        }
        val openRadio: () -> Unit = { song?.let { MusicPlayer.startRadio(it) } }
        val openAdd: () -> Unit = { if (song != null) showPlaylistPicker = true }
        val openRowMenu: (Int, Song) -> Unit = { index, queued -> queueMenu = index to queued }
        // the quality badge: a card to pick the source, or Stream Info when there is nothing to pick between
        val pickSource: () -> Unit = {
            if (song != null && MusicStreamResolver.providerOptionsFor(song).size > 1) showSources = true
            else showStreamInfo = true
        }

            val queueProgress by animateFloatAsState(
                targetValue = if (queueOpen) 1f else 0f,
                animationSpec = if (queueOpen) motionTween<Float>(400, NpEmphasized) else motionTween<Float>(300, NpAccelerate),
                label = "npQueuePage"
            )
            val lyricsProgress by animateFloatAsState(
                targetValue = if (lyricsOpen) 1f else 0f,
                animationSpec = if (lyricsOpen) motionTween<Float>(480, NpEmphasized) else motionTween<Float>(360, NpEmphasized),
                label = "npLyricsPage"
            )

            // a theme's own player is covered by the queue page; Music's own player opens the queue inside itself
            val skinActive = MusicSkinHost.player.collectAsState().value != null && song != null
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        if (skinActive) {
                            translationX = -0.12f * size.width * queueProgress
                            alpha = 1f - 0.65f * queueProgress
                        }
                    }
            ) {
                val themeSkin by MusicSkinHost.player.collectAsState()
                val skin = themeSkin
                if (skin != null && song != null) {
                    // a theme module's player layout is on: it draws the player in place of Music's own
                    val songColor = rememberSongColor(song.thumbnailUrl ?: song.title) ?: Color.White
                    SkinPlayerPage(
                        skin = skin,
                        env = SkinEnv(
                            moduleId = skin.moduleId,
                            values = skin.values,
                            song = song,
                            state = state,
                            artworkUrl = displayArtworkUrl,
                            songColor = songColor,
                            accent = MusicPalette.accent,
                            liked = isLiked,
                            lyricsState = lyricsState,
                            lyricsPositionMs = lyricsPositionMs,
                            actions = SkinActions(
                                onClose = onClose,
                                onMore = { showMore = true },
                                onToggleLike = toggleLike,
                                onQueue = { queueOpen = true },
                                onOpenLyrics = openLyrics,
                                onRadio = openRadio,
                                onAdd = openAdd,
                                onSignalPath = { showStreamInfo = true },
                            ),
                        ),
                        modifier = Modifier.fillMaxSize(),
                    )
                    // the layout may have no way out of its own, so these two always stay
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        NpCircleButton(NpIcons.Down, stringResource(Res.string.action_close), onClick = onClose)
                        NpCircleButton(Icons.Default.MoreHoriz, stringResource(Res.string.music_shell_more), onClick = { showMore = true })
                    }
                } else {
                    NowPlayingPlayerPage(
                        song = song,
                        state = state,
                        artworkUrl = displayArtworkUrl,
                        tone = tone,
                        liked = isLiked,
                        lyricsState = lyricsState,
                        lyricsPositionMs = lyricsPositionMs,
                        showRadio = hasRadio,
                        onClose = onClose,
                        onMore = { if (song != null) showMore = true },
                        onFullVideo = { video -> onOpenMusicVideo(video, MusicPlayer.videoStartPositionMs()) },
                        onToggleLike = toggleLike,
                        onOpenArtist = openArtist,
                        onOpenArt = artOpen,
                        onRadio = openRadio,
                        onAdd = openAdd,
                        onQueue = { queueOpen = true },
                        onOpenLyrics = openLyrics,
                        onSignalPath = { showStreamInfo = true },
                        onPickSource = pickSource,
                        onLyricsBounds = { lyricsBounds = it },
                        playFocus = playFocus,
                        queueProgress = queueProgress,
                        onCloseQueue = { queueOpen = false },
                        onQueueRowMenu = openRowMenu,
                        split = wide
                    )
                }
            }

            if (skinActive && (queueOpen || queueProgress > 0.001f)) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer { translationX = (1f - queueProgress) * size.width }
                ) {
                    NowPlayingQueuePage(
                        state = state,
                        tone = tone,
                        onBack = { queueOpen = false },
                        onTransitions = { showTransitions = true },
                        onRowMenu = openRowMenu
                    )
                }
            }

            if (lyricsOpen || lyricsProgress > 0.001f) {
                // the lyrics card opens up to fill the screen, and shrinks back to it when you leave
                val from = if (lyricsBounds.isEmpty) {
                    Rect(18f, heightPx - 240f, widthPx - 18f, heightPx - 40f)
                } else {
                    lyricsBounds
                }
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val p = lyricsProgress
                            clip = true
                            shape = NpMorphShape(from, p)
                            alpha = 0.2f + 0.8f * p
                        }
                ) {
                    NowPlayingLyricsPage(
                        song = song,
                        artworkUrl = displayArtworkUrl,
                        tone = tone,
                        state = state,
                        lyricsState = lyricsState,
                        lyricsPositionMs = lyricsPositionMs,
                        lyricsViewModel = lyricsViewModel,
                        tools = tools,
                        readings = lyricsReadings,
                        translations = lyricsTranslations,
                        onBack = { lyricsOpen = false },
                        onMore = { if (song != null) showMore = true }
                    )
                }
            }

        if (showPlaylistPicker) {
            PlaylistPickerSheet(
                playlists = playlists,
                subtitle = stringResource(Res.string.music_more_for, song?.title.orEmpty()),
                onDismiss = { showPlaylistPicker = false },
                onPick = { playlist -> song?.let { MusicLibrary.addToPlaylist(playlist.id, it) } },
                onCreate = {
                    val created = MusicLibrary.createPlaylist()
                    song?.let { MusicLibrary.addToPlaylist(created.id, it) }
                }
            )
        }
        if (showMore && song != null) {
            val streamDetail = listOfNotNull(
                state.audioCodec?.uppercase(),
                state.audioBitDepth?.takeIf { it > 0 }?.let { stringResource(Res.string.music_np_quality_bits, it) },
                state.audioSampleRateHz?.let(::formatSignalSampleRate),
                state.audioBitrate?.let { "${it / 1000} kbps" },
            ).joinToString(" · ").ifBlank { stringResource(Res.string.music_signal_path_waiting) }
            // the actions reached for most are large tiles at the top of the sheet
            val moreTileIcons = listOf(
                NpIcons.Radio, NpIcons.Plus, NpIcons.Share, Icons.Default.Speed, Icons.Default.Download,
                Icons.Default.DownloadDone, Icons.Default.Close, Icons.Default.Refresh,
                Icons.Default.Videocam, Icons.Default.Fullscreen, Icons.Default.VideocamOff,
            )
            val heroVideoShowing by MusicHeroVideo.showing.collectAsState()
            val moreItems = buildList {
                // radio and add to playlist are the first two tiles, on every window
                run {
                    if (hasRadio) {
                        add(
                            MoreSheetItem(
                                NpIcons.Radio,
                                stringResource(Res.string.music_ui_radio),
                                stringResource(Res.string.music_more_radio_detail),
                            ) { MusicPlayer.startRadio(song) }
                        )
                    }
                    add(
                        MoreSheetItem(
                            NpIcons.Plus,
                            stringResource(Res.string.music_more_add),
                            stringResource(Res.string.music_np_add_detail),
                        ) { showPlaylistPicker = true }
                    )
                }
                if (pageHeight < 700.dp || wide) {
                    add(
                        MoreSheetItem(
                            Icons.Default.Lyrics,
                            stringResource(Res.string.music_ui_lyrics),
                            stringResource(Res.string.music_more_lyrics_detail),
                        ) { openLyrics() }
                    )
                }
                add(
                    moreSheetToggle(
                        NpIcons.Mix,
                        stringResource(Res.string.music_settings_crossmix),
                        stringResource(
                            if (crossmixOn) Res.string.music_more_crossmix_on
                            else Res.string.music_more_crossmix_off
                        ),
                        crossmixOn,
                    ) { MusicPlayer.setCrossmixEnabled(!crossmixOn) }
                )
                add(
                    MoreSheetItem(
                        NpIcons.Mix,
                        stringResource(Res.string.music_mixit_entry_title),
                        stringResource(Res.string.music_mixit_entry_detail),
                    ) { showMixIt = true }
                )
                add(
                    MoreSheetItem(
                        NpIcons.Info,
                        stringResource(Res.string.music_stream_info_title),
                        streamDetail,
                    ) { showStreamInfo = true }
                )
                add(
                    moreSheetToggle(
                        NpIcons.Shuffle,
                        stringResource(Res.string.music_ui_shuffle),
                        stringResource(
                            if (state.shuffle) Res.string.music_np_shuffle_detail_on
                            else Res.string.music_np_shuffle_detail_off
                        ),
                        state.shuffle,
                    ) { MusicPlayer.setShuffle(!state.shuffle) }
                )
                add(
                    moreSheetToggle(
                        if (state.repeatMode == RepeatMode.ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
                        when (state.repeatMode) {
                            RepeatMode.OFF -> stringResource(Res.string.music_ui_repeat)
                            RepeatMode.ALL -> stringResource(Res.string.music_ui_repeat_all)
                            RepeatMode.ONE -> stringResource(Res.string.music_ui_repeat_one)
                        },
                        stringResource(
                            when (state.repeatMode) {
                                RepeatMode.OFF -> Res.string.music_np_repeat_detail_off
                                RepeatMode.ALL -> Res.string.music_np_repeat_detail_all
                                RepeatMode.ONE -> Res.string.music_np_repeat_detail_one
                            }
                        ),
                        state.repeatMode != RepeatMode.OFF,
                    ) { MusicPlayer.cycleRepeat() }
                )
                if (song.localUri.isNullOrBlank()) {
                    add(
                        MoreSheetItem(
                            when {
                                downloaded -> Icons.Default.DownloadDone
                                downloadActive -> Icons.Default.Close
                                downloadEntry?.status == MusicDownloadStatus.FAILED -> Icons.Default.Refresh
                                else -> Icons.Default.Download
                            },
                            when {
                                downloaded -> stringResource(Res.string.music_more_downloaded)
                                downloadActive -> stringResource(Res.string.music_ui_cancel_download)
                                downloadEntry?.status == MusicDownloadStatus.FAILED ->
                                    stringResource(Res.string.music_ui_retry_download)
                                else -> stringResource(Res.string.music_ui_download_this_track)
                            },
                            stringResource(
                                if (downloaded) Res.string.music_more_dl_done_detail
                                else Res.string.music_more_dl_detail
                            ),
                        ) {
                            when {
                                downloaded -> Unit
                                downloadActive -> MusicDownloads.cancel(song.videoId)
                                downloadEntry?.status == MusicDownloadStatus.FAILED ->
                                    MusicDownloads.retry(downloadEntry)
                                else -> MusicDownloads.download(song)
                            }
                        }
                    )
                }
                add(
                    MoreSheetItem(
                        Icons.Default.Info,
                        stringResource(Res.string.music_more_info),
                        stringResource(Res.string.music_more_info_detail),
                    ) { showInfo = true }
                )
                add(
                    MoreSheetItem(
                        NpIcons.Share,
                        shareLabel,
                        stringResource(Res.string.music_more_share_detail),
                    ) {
                        val publicId = song.videoId.takeIf { it.matches(Regex("[A-Za-z0-9_-]{11}")) }
                        val trackText = buildString {
                            append(song.title)
                            if (song.artist.isNotBlank()) append(" — ${song.artist}")
                            publicId?.let { append("\nhttps://music.youtube.com/watch?v=$it") }
                        }
                        sharePlainText(context = context, chooserTitle = shareLabel, text = trackText)
                    }
                )
                add(
                    MoreSheetItem(
                        Icons.Default.Speed,
                        stringResource(Res.string.compose_player_speed),
                        musicSpeedLabel(speedSound),
                    ) {
                        showMore = false
                        showSpeed = true
                    }
                )
                // The last of the large tiles. It plays the video in the player's own picture first, never by itself; once
                // that picture is up the same tile opens it full screen.
                if (state.videoAvailable && state.videoSong != null && song.localUri == null) {
                    add(
                        MoreSheetItem(
                            if (heroVideoShowing) Icons.Default.Fullscreen else Icons.Default.Videocam,
                            stringResource(
                                if (heroVideoShowing) Res.string.music_np_full_video else Res.string.music_ui_music_video
                            ),
                            stringResource(
                                if (heroVideoShowing) Res.string.music_np_full_video_detail else Res.string.music_more_video_detail
                            ),
                        ) {
                            state.videoSong?.let { video ->
                                showMore = false
                                if (heroVideoShowing) {
                                    // the song keeps playing: full screen is a muted picture that follows it
                                    onOpenMusicVideo(video, MusicPlayer.videoStartPositionMs())
                                } else {
                                    MusicHeroVideo.request(video.videoId)
                                }
                            }
                        }
                    )
                    if (heroVideoShowing) {
                        add(
                            MoreSheetItem(
                                Icons.Default.VideocamOff,
                                stringResource(Res.string.music_np_hide_video),
                                stringResource(Res.string.music_np_hide_video_detail),
                            ) {
                                showMore = false
                                MusicHeroVideo.clear()
                            }
                        )
                    }
                } else if (song.localUri == null && state.videoLoading) {
                    // still looking: the tile is there, and says so
                    add(
                        MoreSheetItem(
                            Icons.Default.Videocam,
                            stringResource(Res.string.music_ui_music_video),
                            stringResource(Res.string.music_np_video_looking),
                        ) { }
                    )
                } else if (song.localUri == null) {
                    // the lookup is done and found none: say so instead of leaving the tile out
                    add(
                        MoreSheetItem(
                            Icons.Default.VideocamOff,
                            stringResource(Res.string.music_np_no_video),
                            stringResource(Res.string.music_np_no_video_detail),
                        ) { }
                    )
                }
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    add(
                        MoreSheetItem(
                            Icons.Default.Cast,
                            stringResource(Res.string.music_more_output),
                            stringResource(Res.string.music_more_output_detail),
                        ) {
                            runCatching {
                                context.startActivity(
                                    android.content.Intent(android.provider.Settings.Panel.ACTION_VOLUME)
                                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                        }
                    )
                }
                add(
                    MoreSheetItem(
                        Icons.Default.Settings,
                        stringResource(Res.string.music_settings_title),
                        stringResource(Res.string.music_more_settings_detail),
                    ) { onOpenSettings() }
                )
                if (song.localUri == null) {
                    add(
                        MoreSheetItem(
                            NpIcons.Shield,
                            stringResource(Res.string.music_taste_dont_recommend),
                            stringResource(Res.string.music_more_dnr_detail),
                        ) {
                            if (MusicTasteSignals.addDontRecommendSong(song)) {
                                undo = NpUndo(dontRecommendDone) {
                                    MusicTasteSignals.removeDontRecommendSong(song.videoId)
                                }
                            }
                        }
                    )
                }
            }
            MusicMoreSheet(
                title = stringResource(Res.string.music_shell_more),
                subtitle = stringResource(Res.string.music_more_for, song.title),
                items = moreItems.onEach { item ->
                    if (item.icon in moreTileIcons) item.tile = true
                },
                onDismiss = { showMore = false },
                tone = tone,
                coverUrl = song.thumbnailUrl,
                showVolume = true
            )
        }
        // the heart that comes up when a song is liked, over everything in the player
        NpLikeBurstOverlay()
        if (showHeroMenu && song != null) {
            NpHeroMenuSheet(
                song = song,
                onViewArtist = openArtist,
                onViewAlbum = openAlbum,
                onAbout = { showInfo = true },
                onStreamInfo = { showStreamInfo = true },
                onDismiss = { showHeroMenu = false },
            )
        }
        if (showInfo) {
            NpInfoSheet(song = song, state = state, isLiked = isLiked, onDismiss = { showInfo = false })
        }
        if (showSpeed) {
            MusicSpeedSheet(onDismiss = { showSpeed = false })
        }
        if (showTransitions) {
            NpTransitionSheet(tone = tone, onDismiss = { showTransitions = false })
        }
        queueMenu?.let { (index, queued) ->
            NpQueueRowSheet(
                song = queued,
                index = index,
                lastIndex = state.upNext.lastIndex,
                tone = tone,
                onRemoved = { removed, at ->
                    undo = NpUndo(queueRemovedMessage) { restoreUpcoming(removed, at) }
                },
                onDismiss = { queueMenu = null }
            )
        }
        NpLyricsSheets(
            tools = tools,
            song = song,
            lyricsState = lyricsState,
            tone = tone,
            onLyricsChanged = { lyricsViewModel.reload(song) },
        )
        undo?.let { pending ->
            key(pending) {
                MusicUndoBar(
                    message = pending.message,
                    actionLabel = undoLabel,
                    onAction = {
                        pending.undo()
                        undo = null
                    },
                    onTimeout = { undo = null }
                )
            }
        }
        if (showMixIt) {
            Box(
                Modifier
                    .fillMaxSize()
                    .musicEnter(EnterEdge.BOTTOM)
                    .npBlockTouches()
            ) {
                MusicMixItEntry(onDismiss = { showMixIt = false })
            }
        }
        if (showStreamInfo) {
            // a card that slides up about halfway over the player; going back closes it before the player itself
            Box(Modifier.fillMaxSize().npBlockTouches()) {
                NpStreamInfoPage(state = state, onClose = { showStreamInfo = false })
            }
        }
        if (showSources) {
            Box(Modifier.fillMaxSize().npBlockTouches()) {
                NpSourceSheet(state = state, onDismiss = { showSources = false })
            }
        }
    }
}

/** The card the quality badge opens: the sources this song can be played from. Choosing one plays it again from the same spot. */
@Composable
private fun NpSourceSheet(state: MusicPlayer.State, onDismiss: () -> Unit) {
    val song = state.song
    val addons by MusicAddonRegistry.configs.collectAsState()
    val monochromeOn = MusicMonochrome.enabled
    val options = remember(song?.videoId, addons, monochromeOn, state.playbackSource) {
        song?.let(MusicStreamResolver::providerOptionsFor).orEmpty()
    }
    // ask each source whether it has this song, and show the answer next to it as it arrives
    androidx.compose.runtime.LaunchedEffect(song?.videoId, options) {
        song?.let { MusicStreamResolver.checkSources(it, options.map { option -> option.id }) }
    }
    val probeTick by MusicSourceProbe.changes.collectAsState()
    val statuses = remember(probeTick, song?.videoId, options) {
        options.mapNotNull { option ->
            MusicSourceProbe.status(song?.videoId, option.id)?.let { option.id to it }
        }.toMap()
    }
    SrcSheet(
        title = stringResource(Res.string.music_source_sheet_title),
        subtitle = stringResource(Res.string.music_stream_info_try_detail),
        onDismiss = onDismiss,
    ) {
        MusicSourceChoices(
            providerIds = options.map { it.id },
            activeProviderId = shownProviderId(MusicStreamResolver.pickedProviderId, state.playbackSource, options),
            providerLabel = { id -> options.firstOrNull { it.id == id }?.label ?: id },
            note = sourceMissNote(song?.videoId),
            statuses = statuses,
            onPick = { id ->
                MusicPlayer.forceStreamProvider(id)
                onDismiss()
            },
        )
    }
}

/**
 * Stream Info filled from the live player: the stream's format, the processing and the output, and the
 * sources the song can be switched to. Choosing one plays the song again from the same spot.
 */
@Composable
private fun NpStreamInfoPage(state: MusicPlayer.State, onClose: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val song = state.song
    val equalizerPreset by MusicSettings.equalizerPreset.collectAsState()
    val equalizerAvailable by MusicEqualizer.available.collectAsState()
    val usbOutput by MusicBitPerfectUsb.state.collectAsState()
    val quality by MusicSettings.audioQuality.collectAsState()
    val addons by MusicAddonRegistry.configs.collectAsState()
    val monochromeOn = MusicMonochrome.enabled
    // bumped by "Check path", so the page reads the output and the volume again
    var checks by remember { mutableIntStateOf(0) }

    val options = remember(song?.videoId, addons, monochromeOn, state.playbackSource) {
        song?.let(MusicStreamResolver::providerOptionsFor).orEmpty()
    }
    // ask each source whether it has this song, and show the answer next to it as it arrives
    androidx.compose.runtime.LaunchedEffect(song?.videoId, options) {
        song?.let { MusicStreamResolver.checkSources(it, options.map { option -> option.id }) }
    }
    val probeTick by MusicSourceProbe.changes.collectAsState()
    val statuses = remember(probeTick, song?.videoId, options) {
        options.mapNotNull { option ->
            MusicSourceProbe.status(song?.videoId, option.id)?.let { option.id to it }
        }.toMap()
    }
    val info = remember(
        song?.videoId, state.playbackSource, state.audioCodec, state.audioSampleRateHz,
        state.audioChannelCount, state.audioBitrate, state.audioBitDepth,
        equalizerPreset, equalizerAvailable, usbOutput, quality, checks
    ) {
        buildMusicStreamInfo(
            context = context,
            playback = state,
            stream = song?.let { MusicStreamResolver.activeStream(it.videoId) },
        )
    }
    MusicStreamInfoScreen(
        info = info,
        onClose = onClose,
        providerIds = options.map { it.id },
        activeProviderId = shownProviderId(MusicStreamResolver.pickedProviderId, state.playbackSource, options),
        providerLabel = { id -> options.firstOrNull { it.id == id }?.label ?: id },
        onForceProvider = MusicPlayer::forceStreamProvider,
        sourceNote = sourceMissNote(song?.videoId),
        sourceStatuses = statuses,
        onCheckPath = {
            MusicPlayer.refreshSignalPath()
            checks++
        },
    )
}

/** Puts a song taken out of the queue back where it was, or at the end if the queue is shorter now. */
private fun restoreUpcoming(song: Song, index: Int) {
    if (MusicPlayer.enqueue(song) != QueueAddResult.ADDED) return
    val current = MusicPlayer.state.value
    val last = current.queue.lastIndex - (current.index + 1)
    val place = restoredQueuePlace(index, last)
    if (place != last) MusicPlayer.moveUpcoming(last, place)
}

/** The lyrics page growing out of the player's lyric card: a rectangle that opens to the whole screen. */
private class NpMorphShape(private val from: Rect, private val t: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val left = from.left * (1f - t)
        val top = from.top * (1f - t)
        val right = from.right + (size.width - from.right) * t
        val bottom = from.bottom + (size.height - from.bottom) * t
        val corner = with(density) { 26.dp.toPx() } * (1f - t)
        return Outline.Rounded(RoundRect(left, top, right, bottom, CornerRadius(corner)))
    }
}

/** The add-to-playlist sheet: a new playlist first, then the ones already made. */
@Composable
private fun PlaylistPickerSheet(
    playlists: List<StoredPlaylist>,
    subtitle: String,
    onDismiss: () -> Unit,
    onPick: (StoredPlaylist) -> Unit,
    onCreate: () -> Unit
) {
    val firstFocus = remember { FocusRequester() }
    NpSheetHost(onDismiss = onDismiss, firstFocus = firstFocus) { close ->
        NpSheetHeader(
            title = stringResource(Res.string.music_ui_add_to_playlist),
            subtitle = subtitle
        )
        Spacer(Modifier.height(10.dp))
        LazyColumn(Modifier.weight(1f, fill = false)) {
            item(key = "new-playlist") {
                NpSheetRow(
                    icon = NpIcons.Plus,
                    title = stringResource(Res.string.music_ui_new_playlist),
                    detail = null,
                    modifier = Modifier.focusRequester(firstFocus),
                    onClick = {
                        onCreate()
                        close()
                    }
                )
            }
            items(items = playlists, key = { it.id }) { playlist ->
                NpSheetRow(
                    icon = Icons.Default.PlaylistPlay,
                    title = playlist.name,
                    detail = null,
                    onClick = {
                        onPick(playlist)
                        close()
                    }
                )
            }
        }
    }
}

/** The song's details (album, artist, duration, source, format, library) in the sheet's frame. */
@Composable
private fun NpInfoSheet(song: Song?, state: MusicPlayer.State, isLiked: Boolean, onDismiss: () -> Unit) {
    NpSheetHost(onDismiss = onDismiss) {
        NpSheetHeader(
            title = stringResource(Res.string.music_more_info),
            subtitle = listOfNotNull(song?.title, song?.artist).joinToString(" · ")
        )
        Spacer(Modifier.height(14.dp))
        NowInfoPanel(
            song = song,
            state = state,
            isLiked = isLiked,
            modifier = Modifier.verticalScroll(rememberScrollState())
        )
    }
}

internal fun formatSignalSampleRate(sampleRateHz: Int): String {
    val khz = sampleRateHz / 1000f
    val text = if (sampleRateHz % 1000 == 0) (sampleRateHz / 1000).toString() else "%.1f".format(khz)
    return "$text kHz"
}

@Composable
private fun NowInfoPanel(song: Song?, state: MusicPlayer.State, isLiked: Boolean, modifier: Modifier = Modifier) {
    val duration = if (state.durationMs > 0L) {
        formatMusicTime(state.durationMs)
    } else {
        song?.durationText.orEmpty()
    }
    val fields = listOf(
        stringResource(Res.string.music_ui_album) to (song?.albumName ?: stringResource(Res.string.music_ui_single)),
        stringResource(Res.string.music_ui_artist) to (song?.artist ?: kotlinx.coroutines.runBlocking { getString(Res.string.music_ui_unknown_artist) }),
        stringResource(Res.string.music_ui_duration) to duration.ifBlank { "—" },
        stringResource(Res.string.stream_info_source) to if (song?.localUri != null) stringResource(Res.string.live_tv_ui_this_device) else stringResource(Res.string.music_ui_streaming),
        stringResource(Res.string.music_ui_format) to if (song?.isVideo == true) stringResource(Res.string.music_ui_video_upload) else stringResource(Res.string.music_ui_catalogue_track),
        stringResource(Res.string.profile_insights_stat_library) to if (isLiked) stringResource(Res.string.youtube_ui_liked) else stringResource(Res.string.music_ui_not_liked)
    )
    Column(
        modifier.fillMaxWidth().padding(top = 2.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        fields.chunked(2).forEach { pair ->
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                pair.forEach { (label, value) ->
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = label.uppercase(),
                            color = Color.White.copy(alpha = 0.52f),
                            fontSize = 10.sp,
                            letterSpacing = 1.1.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = value,
                            color = Color.White.copy(alpha = 0.92f),
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun LyricsPanel(
    state: MusicLyricsViewModel.State,
    positionMs: Long,
    expanded: Boolean,
    modifier: Modifier = Modifier,
    readings: List<String?> = emptyList(),
    translations: List<String?> = emptyList(),
    offsetMs: Int = 0
) {
    Column(modifier.fillMaxHeight()) {
        when (state) {
            MusicLyricsViewModel.State.Idle -> Box(
                Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.TopStart
            ) {
                Text(
                    text = stringResource(Res.string.music_ui_play_a_track_to_see_its_lyrics),
                    color = MusicPalette.textMuted,
                    fontSize = 13.sp
                )
            }
            MusicLyricsViewModel.State.Loading -> Box(
                Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(
                    color = MusicPalette.accent,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(26.dp)
                )
            }
            is MusicLyricsViewModel.State.Unavailable -> Box(
                Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.TopStart
            ) {
                Text(
                    text = state.message,
                    color = MusicPalette.textMuted,
                    fontSize = 13.sp
                )
            }
            is MusicLyricsViewModel.State.Ready -> {
                val lyrics = state.lyrics
                val positionMs = positionMs + offsetMs
                val listState = rememberLazyListState()
                val timed = lyrics.hasTiming
                val current = if (timed) {
                    lyrics.lines.indexOfLast { it.timeMs <= positionMs }.coerceAtLeast(0)
                } else {
                    -1
                }
                LaunchedEffect(current, lyrics.lines.size, expanded) {
                    if (timed && current >= 0) {
                        runCatching {
                            val viewport = listState.layoutInfo.viewportSize.height
                            val centerOffset = if (expanded && viewport > 0) {
                                -(viewport / 2 - 60)
                            } else {
                                0
                            }
                            listState.animateScrollToItem(
                                current.coerceIn(0, lyrics.lines.lastIndex.coerceAtLeast(0)),
                                scrollOffset = centerOffset
                            )
                        }
                    }
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    if (!timed) {
                        item(key = "lyrics-untimed") {
                            Text(
                                text = stringResource(Res.string.music_ui_lyrics_aren_t_time_synced_for_this_track),
                                color = MusicPalette.textMuted,
                                fontSize = 10.5.sp
                            )
                        }
                    }
                    itemsIndexed(
                        items = lyrics.lines,
                        key = { index, line -> "$index:${line.timeMs}" }
                    ) { index, line ->
                        if (line.isGap) {
                            Spacer(Modifier.height(if (expanded) 16.dp else 10.dp))
                        } else {
                            val isCurrent = index == current
                            val nextLineTime = lyrics.lines.getOrNull(index + 1)?.timeMs
                            val baseColor = when {
                                !timed -> Color.White.copy(alpha = 0.62f)
                                line.timeMs < positionMs -> Color.White.copy(alpha = 0.20f)
                                else -> Color.White.copy(alpha = 0.36f)
                            }
                            // A left-to-right wipe instead of a whole-line fill. Word timings
                            // drive it where the provider has them; line-synced lyrics sweep
                            // across their own slot up to the next stamp.
                            val sweepTarget = if (isCurrent) {
                                if (line.isWordSynced) {
                                    line.revealedChars(positionMs) /
                                        line.text.length.coerceAtLeast(1)
                                } else {
                                    val start = line.timeMs
                                    val end = line.sungUntilMs ?: nextLineTime ?: (start + 4_000L)
                                    (positionMs - start).toFloat() /
                                        (end - start).coerceAtLeast(1L)
                                }.coerceIn(0f, 1f)
                            } else {
                                0f
                            }
                            // The player reports position twice a second; tween between
                            // those updates so the wipe travels instead of stepping.
                            val sweep by animateFloatAsState(
                                targetValue = sweepTarget,
                                animationSpec = tween(durationMillis = 200, easing = LinearEasing),
                                label = stringResource(Res.string.music_ui_lyric_sweep)
                            )
                            val fontSize = when {
                                isCurrent && expanded -> 38.sp
                                isCurrent -> 22.sp
                                expanded -> 24.sp
                                else -> 16.sp
                            }
                            val lineHeight = if (expanded) 44.sp else 24.sp
                            val weight = if (isCurrent) FontWeight.Bold else FontWeight.Normal
                            var textLayout by remember(line.text, fontSize, expanded) {
                                mutableStateOf<TextLayoutResult?>(null)
                            }
                            val reading = readings.getOrNull(index)?.takeIf { it.isNotBlank() }
                            val translation = translations.getOrNull(index)?.takeIf { it.isNotBlank() }
                            Column(Modifier.fillMaxWidth()) {
                            Box(Modifier.fillMaxWidth()) {
                                Text(
                                    text = line.text,
                                    color = if (isCurrent) {
                                        Color.White.copy(alpha = 0.38f)
                                    } else {
                                        baseColor
                                    },
                                    fontFamily = if (expanded) MusicDisplay else null,
                                    fontSize = fontSize,
                                    fontWeight = weight,
                                    lineHeight = lineHeight,
                                    onTextLayout = { textLayout = it },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                val layout = textLayout
                                if (isCurrent && layout != null) {
                                    Canvas(Modifier.matchParentSize()) {
                                        val totalChars = line.text.length.coerceAtLeast(1)
                                        val revealed = sweep * totalChars
                                        for (lineIndex in 0 until layout.lineCount) {
                                            val start = layout.getLineStart(lineIndex)
                                            val end = layout.getLineEnd(lineIndex, visibleEnd = true)
                                            if (end <= start) continue
                                            val lineFraction = (
                                                (revealed - start) / (end - start).toFloat()
                                                ).coerceIn(0f, 1f)
                                            if (lineFraction <= 0f) continue
                                            val left = layout.getLineLeft(lineIndex)
                                            val right = layout.getLineRight(lineIndex)
                                            clipRect(
                                                left = left,
                                                top = layout.getLineTop(lineIndex),
                                                right = left + (right - left) * lineFraction,
                                                bottom = layout.getLineBottom(lineIndex)
                                            ) {
                                                drawText(
                                                    layout,
                                                    color = MusicPalette.accentTeal,
                                                    topLeft = Offset.Zero
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            reading?.let {
                                Text(
                                    text = it,
                                    color = Color.White.copy(alpha = if (isCurrent) 0.62f else 0.34f),
                                    fontSize = if (expanded) 15.sp else 12.sp,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            translation?.let {
                                Text(
                                    text = it,
                                    color = Color.White.copy(alpha = if (isCurrent) 0.78f else 0.42f),
                                    fontSize = if (expanded) 17.sp else 13.sp,
                                    modifier = Modifier.fillMaxWidth()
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
