package com.nuvio.tv.music

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.widthIn
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R

// The mockup's depth on text over the full-screen art: a soft dark shadow behind the title
// (0 4px 34px at .65) and behind the artist line (0 2px 20px at .7), at half scale.
private val MusicTextShadowTitle = androidx.compose.ui.text.TextStyle(
    shadow = androidx.compose.ui.graphics.Shadow(
        color = Color.Black.copy(alpha = 0.65f),
        offset = Offset(0f, 5f),
        blurRadius = 34f
    )
)
private val MusicTextShadowSoft = androidx.compose.ui.text.TextStyle(
    shadow = androidx.compose.ui.graphics.Shadow(
        color = Color.Black.copy(alpha = 0.7f),
        offset = Offset(0f, 3f),
        blurRadius = 20f
    )
)

private enum class NowPlayingTab(@androidx.annotation.StringRes val labelRes: Int) {
    LYRICS(R.string.music_p2_lyrics),
    QUEUE(R.string.music_np_queue),
    INFO(R.string.music_p2_info)
}

@Composable
internal fun MusicNowPlayingScreen(
    onClose: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenMusicVideo: (Song, Long) -> Unit,
    onOpenArtist: (Song) -> Unit,
    onOpenAlbum: (Song) -> Unit,
    modifier: Modifier = Modifier
) {
    val state by MusicPlayer.state.collectAsState()
    val liked by MusicLibrary.liked.collectAsState()
    val playlists by MusicLibrary.playlists.collectAsState()
    val downloads by MusicDownloads.state.collectAsState()
    val scope = rememberCoroutineScope()
    val lyricsViewModel: MusicLyricsViewModel = hiltViewModel()
    val lyricsState by lyricsViewModel.state.collectAsState()
    val song = state.song
    val isLiked = song?.videoId?.let { id -> liked.any { it.videoId == id } } == true
    val downloadEntry = song?.videoId?.let { downloads.entry(it) }
    val downloadStarting = song?.videoId?.let { downloads.starting.containsKey(it) } == true
    val downloadActive = downloadStarting ||
        downloadEntry?.status == MusicDownloadStatus.DOWNLOADING ||
        downloadEntry?.status == MusicDownloadStatus.QUEUED ||
        downloadEntry?.status == MusicDownloadStatus.PAUSED
    val downloaded = downloadEntry?.status == MusicDownloadStatus.COMPLETE
    val downloadProgress: Float? = when {
        downloaded -> 1f
        downloadStarting -> 0f
        downloadEntry?.status == MusicDownloadStatus.DOWNLOADING ||
            downloadEntry?.status == MusicDownloadStatus.QUEUED ||
            downloadEntry?.status == MusicDownloadStatus.PAUSED ->
            downloadEntry.progress
        else -> null
    }
    val playFocus = remember { FocusRequester() }
    val firstPickerFocus = remember { FocusRequester() }
    val artistFocus = remember { FocusRequester() }
    val likeFocus = remember { FocusRequester() }
    val canOpenArtist = song?.artist?.isNotBlank() == true
    var artistFocused by remember { mutableStateOf(false) }
    // Account/home rows don't always carry the album; the watch queue entry does.
    var albumInfo by remember(song?.videoId) { mutableStateOf<Pair<String?, String?>?>(null) }
    LaunchedEffect(song?.videoId, song?.albumId, song?.albumName) {
        val current = song ?: return@LaunchedEffect
        if ((!current.albumId.isNullOrBlank() && !current.albumName.isNullOrBlank()) ||
            current.localUri != null
        ) {
            return@LaunchedEffect
        }
        albumInfo = withContext(Dispatchers.IO) {
            YtMusicRepository.trackLinks(current.videoId).getOrNull()
                ?.let { it.albumId to it.albumName }
        }
    }
    val albumId = song?.albumId?.takeIf { it.isNotBlank() } ?: albumInfo?.first
    val albumName = song?.albumName?.takeIf { it.isNotBlank() } ?: albumInfo?.second
    val canOpenAlbum = albumId != null && song?.localUri == null
    // Call stringResource unconditionally: albumInfo arrives asynchronously, and skipping this
    // composable call when it does shifts every later slot (which crashed BackHandler).
    val albumFallback = stringResource(R.string.music_p2_album)
    val albumLabel = albumName?.takeIf { it.isNotBlank() }
        ?: albumFallback.takeIf { canOpenAlbum }
    val albumFocus = remember { FocusRequester() }
    var albumFocused by remember { mutableStateOf(false) }
    val windowInfo = LocalWindowInfo.current
    val colors = musicAuroraColors(song?.thumbnailUrl ?: song?.title)
    val playInteraction = remember { MutableInteractionSource() }
    val playFocused by playInteraction.collectIsFocusedAsState()
    var showPlaylistPicker by remember { mutableStateOf(false) }
    var lyricsExpanded by remember { mutableStateOf(false) }
    var nowTab by remember { mutableStateOf(NowPlayingTab.LYRICS) }
    val fullScreenArt by MusicSettings.fullScreenArt.collectAsState()
    val audioQuality by MusicSettings.audioQuality.collectAsState()
    val autoplay by MusicSettings.autoplay.collectAsState()
    val showPlayingFrom by MusicSettings.npPlayingFrom.collectAsState()
    val showSourcePill by MusicSettings.npSourcePill.collectAsState()
    val showUpNextLine by MusicSettings.npUpNextLine.collectAsState()
    val tabsOnFocus by MusicSettings.npTabsOnFocus.collectAsState()
    val showVisualizer by MusicSettings.npVisualizer.collectAsState()
    val lyricsSize by MusicSettings.npLyricsSize.collectAsState()
    val lyricsAlign by MusicSettings.npLyricsAlign.collectAsState()
    val lyricsWidth by MusicSettings.npLyricsWidth.collectAsState()
    val buttonOrder by MusicSettings.nowButtonOrder.collectAsState()
    val buttonsHidden by MusicSettings.nowButtonsHidden.collectAsState()
    val dislikedKeys by MusicSettings.disliked.collectAsState()
    val isDisliked = song?.let { MusicSettings.songKey(it) in dislikedKeys } == true
    var showSleepMenu by remember { mutableStateOf(false) }
    var queueExpanded by remember { mutableStateOf(false) }
    // The buttons that are on, in the saved order, for each side of the transport controls.
    val leftButtons = buttonOrder.filter {
        it.group == NowButtonGroup.LEFT && it !in buttonsHidden &&
            (it != NowButton.RADIO || song?.localUri == null)
    }
    val rightButtons = buttonOrder.filter {
        it.group == NowButtonGroup.RIGHT && it !in buttonsHidden &&
            when (it) {
                NowButton.VIDEO -> state.videoAvailable && state.videoSong != null && song?.localUri == null
                NowButton.DOWNLOAD -> song != null && song.localUri.isNullOrBlank()
                else -> true
            }
    }
    // Down from the artist line lands on the first button on the left, or on Play without any.
    val belowTitleFocus = if (leftButtons.isNotEmpty()) likeFocus else playFocus
    // The held queue row: its place in the up-next list, and the song.
    var queueMenuFor by remember { mutableStateOf<Pair<Int, Song>?>(null) }

    DisposableEffect(Unit) {
        MusicPlayer.setFastProgress(true)
        onDispose { MusicPlayer.setFastProgress(false) }
    }

    LaunchedEffect(song?.videoId) {
        lyricsExpanded = false
        nowTab = NowPlayingTab.LYRICS
        lyricsViewModel.load(song)
        MusicPlayer.prepareVideoForCurrentTrack()
    }

    LaunchedEffect(showPlaylistPicker) {
        if (showPlaylistPicker) {
            withFrameNanos { }
            runCatching { firstPickerFocus.requestFocus() }
        }
    }

    // One handler instead of three enabled/disabled ones: fewer composition slots to keep in
    // step, and Back always does the same thing in this order.
    BackHandler {
        when {
            showSleepMenu -> showSleepMenu = false
            queueMenuFor != null -> queueMenuFor = null
            showPlaylistPicker -> showPlaylistPicker = false
            lyricsExpanded -> lyricsExpanded = false
            queueExpanded -> queueExpanded = false
            else -> onClose()
        }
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

    Box(modifier.fillMaxSize().background(MusicPalette.background)) {
        if (fullScreenArt && song?.thumbnailUrl != null) {
            MusicFullArtBackground(
                url = song.thumbnailUrl,
                animate = state.isPlaying,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            MusicAuroraBackground(
                seed = song?.thumbnailUrl ?: song?.title,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color(0x5508070B),
                                Color(0xCC08070B),
                                MusicPalette.background
                            )
                        )
                    )
            )
        }

        Column(Modifier.fillMaxSize().padding(horizontal = 40.dp, vertical = 14.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PlayerCircle(
                    icon = Icons.Default.KeyboardArrowDown,
                    label = stringResource(R.string.music_p2_close),
                    size = 36.dp,
                    iconSize = 18.dp,
                    modifier = Modifier
                        .shadow(10.dp, CircleShape, clip = false, ambientColor = Color.Black, spotColor = Color.Black)
                        .focusProperties { down = playFocus },
                    onClick = onClose
                )
                Spacer(Modifier.width(14.dp))
                Text(
                    text = stringResource(R.string.music_p2_now_playing),
                    color = Color.White.copy(alpha = 0.62f),
                    fontSize = 11.sp,
                    letterSpacing = 2.4.sp,
                    fontWeight = FontWeight.Bold,
                    style = MusicTextShadowSoft
                )
                state.sleepTimerRemainingMs?.let { left ->
                    Spacer(Modifier.width(12.dp))
                    Icon(
                        Icons.Default.Bedtime,
                        contentDescription = null,
                        tint = MusicPalette.accent,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.music_np_sleep_left, ((left + 59_999L) / 60_000L).toInt()),
                        color = MusicPalette.accent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Spacer(Modifier.weight(1f))
            }

            Spacer(Modifier.height(10.dp))

            if (lyricsExpanded) {
                LyricsPanel(
                    state = lyricsState,
                    positionMs = state.positionMs,
                    expanded = true,
                    sizeLevel = lyricsSize,
                    alignLevel = lyricsAlign,
                    widthLevel = lyricsWidth,
                    modifier = Modifier.weight(1f).fillMaxWidth()
                )
            } else {
                Row(
                    Modifier.weight(1f).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(36.dp)
                ) {
                    if (queueExpanded) {
                        // Up next across the whole page: the same list, with room for far more rows.
                        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                            Box(Modifier.widthIn(max = 880.dp).fillMaxHeight()) {
                                QueuePanel(
                                    state = state,
                                    song = song,
                                    playFocus = playFocus,
                                    autoplay = autoplay,
                                    onRowHold = { index, item -> queueMenuFor = index to item }
                                )
                            }
                        }
                    } else {
                    // Left: the cover above the title, as in the mockup.
                    Column(
                        Modifier.weight(0.9f).fillMaxHeight(),
                        verticalArrangement = Arrangement.Bottom
                    ) {
                        if (fullScreenArt) {
                            MusicTiltedCover(
                                url = song?.thumbnailUrl,
                                size = 210.dp
                            )
                        } else Box(
                            Modifier.size(230.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            MusicVinyl(
                                colors = colors,
                                modifier = Modifier
                                    .size(190.dp)
                                    .offset(x = 34.dp, y = 6.dp),
                                spinning = state.isPlaying
                            )
                            MusicArtwork(
                                url = song?.thumbnailUrl,
                                modifier = Modifier.size(230.dp),
                                cornerRadius = 20.dp,
                                iconSize = 72.dp,
                                artworkPx = 1200
                            )
                        }
                        Spacer(Modifier.height(20.dp))
                        Text(
                            text = song?.title ?: stringResource(R.string.music_p2_nothing_playing),
                            color = MusicPalette.text,
                            fontFamily = MusicDisplay,
                            fontSize = 32.sp,
                            lineHeight = 34.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            style = MusicTextShadowTitle
                        )
                        Spacer(Modifier.height(4.dp))
                        val artistName = song?.artist.orEmpty()
                        // A self-titled album would read as the artist twice, so it is left out.
                        val showAlbum = albumLabel != null &&
                            !albumLabel.trim().equals(artistName.trim(), ignoreCase = true)
                        // One line like the mockup: artist · album. Each name still opens its own page.
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val artistModifier = if (canOpenArtist) {
                                Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(
                                        if (artistFocused) Color.White.copy(alpha = 0.10f)
                                        else Color.Transparent
                                    )
                                    .focusRequester(artistFocus)
                                    .onFocusChanged { artistFocused = it.isFocused }
                                    .onPreviewKeyEvent { event ->
                                        if (event.type == KeyEventType.KeyDown &&
                                            event.key == Key.DirectionDown
                                        ) {
                                            runCatching { belowTitleFocus.requestFocus() }
                                            true
                                        } else {
                                            false
                                        }
                                    }
                                    .clickable { song?.let(onOpenArtist) }
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            } else {
                                Modifier
                            }
                            Box(artistModifier.weight(1f, fill = false)) {
                                Text(
                                    text = artistName,
                                    color = if (artistFocused) MusicPalette.accent
                                    else Color.White.copy(alpha = 0.86f),
                                    fontSize = 15.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MusicTextShadowSoft
                                )
                            }
                            if (showAlbum) {
                                Text(
                                    text = "·",
                                    color = Color.White.copy(alpha = 0.55f),
                                    fontSize = 15.sp,
                                    style = MusicTextShadowSoft,
                                    modifier = Modifier.padding(horizontal = 2.dp)
                                )
                                val albumModifier = if (canOpenAlbum) {
                                    Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(
                                            if (albumFocused) Color.White.copy(alpha = 0.10f)
                                            else Color.Transparent
                                        )
                                        .focusRequester(albumFocus)
                                        .onFocusChanged { albumFocused = it.isFocused }
                                        .onPreviewKeyEvent { event ->
                                            if (event.type == KeyEventType.KeyDown &&
                                                event.key == Key.DirectionDown
                                            ) {
                                                runCatching { belowTitleFocus.requestFocus() }
                                                true
                                            } else {
                                                false
                                            }
                                        }
                                        .clickable {
                                            song?.let {
                                                onOpenAlbum(it.copy(albumId = albumId, albumName = albumLabel))
                                            }
                                        }
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                } else {
                                    Modifier
                                }
                                Box(albumModifier.weight(1f, fill = false)) {
                                    Text(
                                        text = albumLabel.orEmpty(),
                                        color = if (albumFocused) MusicPalette.accent
                                        else Color.White.copy(alpha = 0.72f),
                                        fontSize = 15.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MusicTextShadowSoft
                                    )
                                }
                            }
                        }
                        val source = song?.let {
                            state.playbackSource?.takeIf { name -> name.isNotBlank() }
                                ?: when {
                                    it.videoId.startsWith("webdav:") -> "WebDAV"
                                    it.videoId.startsWith("navidrome:") -> "Navidrome"
                                    it.localUri != null || it.videoId.startsWith("local:") -> stringResource(R.string.music_p2_this_device)
                                    else -> "YouTube"
                                }
                        }
                        if (showPlayingFrom) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = source?.let { stringResource(R.string.music_p2_playing_from_source, it.uppercase()) }
                                    ?: stringResource(R.string.music_p2_playing_from_nuvio_music),
                                color = MusicPalette.accentTeal,
                                fontSize = 10.sp,
                                letterSpacing = 1.8.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }
                        if (song != null && showSourcePill) {
                            Spacer(Modifier.height(8.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                InfoPill(
                                    icon = Icons.Default.Check,
                                    text = "${source ?: "YouTube"} · ${audioQuality.label} · ${audioQuality.detail}"
                                )
                                state.sleepTimerRemainingMs?.let { left ->
                                    InfoPill(
                                        icon = Icons.Default.Bedtime,
                                        text = stringResource(
                                            R.string.music_np_sleep_left,
                                            ((left + 59_999L) / 60_000L).toInt()
                                        )
                                    )
                                }
                            }
                        }
                        state.upNext.firstOrNull()?.takeIf { showUpNextLine }?.let { next ->
                            Spacer(Modifier.height(6.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = stringResource(R.string.music_p2_up_next).uppercase(),
                                    color = Color.White,
                                    fontSize = 10.sp,
                                    letterSpacing = 1.2.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "${next.title} · ${next.artist}",
                                    color = Color.White.copy(alpha = 0.70f),
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (showVisualizer) {
                            Spacer(Modifier.height(12.dp))
                            NowVisualizer(playing = state.isPlaying)
                        }
                    }

                    // Right: the tabs and a big pane. Lyrics use the large canvas type here.
                    Column(Modifier.weight(1.1f).fillMaxHeight()) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            NowPlayingTab.entries.forEach { tab ->
                                NowPlayingTabButton(
                                    label = stringResource(tab.labelRes),
                                    selected = nowTab == tab,
                                    onFocus = if (tabsOnFocus) ({ nowTab = tab }) else null,
                                    onClick = { nowTab = tab }
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .weight(1f)
                        ) {
                            when (nowTab) {
                                NowPlayingTab.LYRICS -> LyricsPanel(
                                    state = lyricsState,
                                    positionMs = state.positionMs,
                                    expanded = true,
                                    sizeLevel = lyricsSize,
                                    alignLevel = lyricsAlign,
                                    widthLevel = lyricsWidth,
                                    modifier = Modifier.fillMaxSize()
                                )
                                NowPlayingTab.QUEUE -> QueuePanel(
                                    state = state,
                                    song = song,
                                    playFocus = playFocus,
                                    autoplay = autoplay,
                                    onRowHold = { index, item -> queueMenuFor = index to item }
                                )
                                NowPlayingTab.INFO -> NowInfoPanel(
                                    song = song,
                                    state = state,
                                    isLiked = isLiked
                                )
                            }
                        }
                    }
                    }
                }

                // Bottom: the seek bar across the screen, then the controls in three groups.
                Spacer(Modifier.height(8.dp))
                val duration = state.durationMs.coerceAtLeast(1L)
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = formatMusicTime(state.positionMs),
                        color = Color.White.copy(alpha = 0.55f),
                        fontSize = 11.sp
                    )
                    Spacer(Modifier.width(12.dp))
                    NowSeekBar(
                        progress = (state.positionMs.toFloat() / duration).coerceIn(0f, 1f),
                        onSeekFraction = { fraction ->
                            MusicPlayer.seekTo((fraction * duration).toLong())
                        },
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = formatMusicTime(state.durationMs),
                        color = Color.White.copy(alpha = 0.55f),
                        fontSize = 11.sp
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        leftButtons.forEachIndexed { position, button ->
                            val firstFocus = if (position == 0) Modifier.focusRequester(likeFocus) else Modifier
                            when (button) {
                                NowButton.LIKE -> MusicActionChip(
                                    icon = if (isLiked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                    label = if (isLiked) stringResource(R.string.music_p2_liked) else stringResource(R.string.music_p2_like),
                                    modifier = firstFocus,
                                    active = isLiked,
                                    showLabel = false,
                                    onHold = { if (song != null) showPlaylistPicker = true },
                                    onClick = {
                                        song?.let {
                                            val likedNow = MusicLibrary.toggleLike(it)
                                            when {
                                                it.videoId.startsWith("navidrome:") ->
                                                    scope.launch(Dispatchers.IO) {
                                                        MusicNavidrome.setStarred(it, likedNow)
                                                    }
                                                it.localUri.isNullOrBlank() ->
                                                    MusicAccountRepository.syncLike(it, likedNow)
                                            }
                                        }
                                    }
                                )
                                NowButton.DISLIKE -> MusicActionChip(
                                    icon = Icons.Default.ThumbDown,
                                    label = if (isDisliked) stringResource(R.string.music_np_disliked) else stringResource(R.string.music_np_dislike),
                                    modifier = firstFocus,
                                    showLabel = false,
                                    active = isDisliked,
                                    onClick = {
                                        song?.let {
                                            // toggleDislike also clears upcoming copies and moves
                                            // off the song now if it is playing.
                                            val now = MusicPlayer.toggleDislike(it)
                                            if (now) {
                                                // A song you dislike is not one you like.
                                                if (isLiked) {
                                                    MusicLibrary.toggleLike(it)
                                                    when {
                                                        it.videoId.startsWith("navidrome:") ->
                                                            scope.launch(Dispatchers.IO) {
                                                                MusicNavidrome.setStarred(it, false)
                                                            }
                                                        it.localUri.isNullOrBlank() ->
                                                            MusicAccountRepository.syncLike(it, false)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                )
                                NowButton.PLAYLIST -> MusicActionChip(
                                    icon = Icons.Default.PlaylistAdd,
                                    label = stringResource(R.string.music_screen_playlist),
                                    modifier = firstFocus,
                                    showLabel = false,
                                    onClick = { if (song != null) showPlaylistPicker = true }
                                )
                                NowButton.RADIO -> MusicActionChip(
                                    icon = Icons.Default.Radio,
                                    label = stringResource(R.string.music_p2_radio),
                                    modifier = firstFocus,
                                    showLabel = false,
                                    onClick = { song?.let { MusicPlayer.startRadio(it) } }
                                )
                                else -> Unit
                            }
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (NowButton.SHUFFLE !in buttonsHidden) {
                            MusicActionChip(
                                icon = Icons.Default.Shuffle,
                                label = if (state.shuffle) stringResource(R.string.music_p2_shuffle_on) else stringResource(R.string.music_p2_shuffle),
                                active = state.shuffle,
                                showLabel = false,
                                onClick = { MusicPlayer.setShuffle(!state.shuffle) }
                            )
                        }
                        TransportButton(
                            icon = Icons.Default.SkipPrevious,
                            label = stringResource(R.string.music_p2_previous),
                            onHold = {
                                MusicPlayer.seekTo((state.positionMs - 30_000L).coerceAtLeast(0L))
                            }
                        ) {
                            MusicPlayer.previous()
                        }
                        PlayerCircle(
                            icon = if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            label = if (state.isPlaying) stringResource(R.string.music_p2_pause) else stringResource(R.string.music_action_play),
                            size = 52.dp,
                            iconSize = 26.dp,
                            modifier = Modifier.focusRequester(playFocus),
                            interactionSource = playInteraction,
                            onHold = { showSleepMenu = true },
                            onClick = { MusicPlayer.toggle() }
                        )
                        TransportButton(
                            icon = Icons.Default.SkipNext,
                            label = stringResource(R.string.music_p2_next),
                            onHold = {
                                val limit = (state.durationMs - 1_000L).coerceAtLeast(0L)
                                MusicPlayer.seekTo((state.positionMs + 30_000L).coerceAtMost(limit))
                            }
                        ) {
                            MusicPlayer.next()
                        }
                        if (NowButton.REPEAT !in buttonsHidden) {
                            MusicActionChip(
                                icon = if (state.repeatMode == RepeatMode.ONE) {
                                    Icons.Default.RepeatOne
                                } else {
                                    Icons.Default.Repeat
                                },
                                label = when (state.repeatMode) {
                                    RepeatMode.OFF -> stringResource(R.string.music_p2_repeat)
                                    RepeatMode.ALL -> stringResource(R.string.music_p2_repeat_all)
                                    RepeatMode.ONE -> stringResource(R.string.music_p2_repeat_one)
                                },
                                active = state.repeatMode != RepeatMode.OFF,
                                showLabel = false,
                                onClick = { MusicPlayer.cycleRepeat() }
                            )
                        }
                    }
                    Row(
                        Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        rightButtons.forEach { button ->
                            when (button) {
                                NowButton.VIDEO -> MusicActionChip(
                                    icon = Icons.Default.Videocam,
                                    label = stringResource(R.string.music_p2_music_video),
                                    showLabel = false,
                                    active = false,
                                    onClick = {
                                        state.videoSong?.let { video ->
                                            MusicPlayer.pause()
                                            onOpenMusicVideo(video, MusicPlayer.videoStartPositionMs())
                                        }
                                    }
                                )
                                NowButton.DOWNLOAD -> song?.let { current -> PlayerCircle(
                                    icon = when {
                                        downloaded -> Icons.Default.DownloadDone
                                        downloadActive || downloadStarting -> Icons.Default.Close
                                        downloadEntry?.status == MusicDownloadStatus.FAILED ->
                                            Icons.Default.Refresh
                                        else -> Icons.Default.Download
                                    },
                                    label = when {
                                        downloaded -> stringResource(R.string.music_p2_downloaded)
                                        downloadActive || downloadStarting -> stringResource(R.string.music_p2_cancel_download)
                                        downloadEntry?.status == MusicDownloadStatus.FAILED ->
                                            stringResource(R.string.music_p2_retry_download)
                                        else -> stringResource(R.string.music_p2_download_this_track)
                                    },
                                    size = 36.dp,
                                    iconSize = 18.dp,
                                    active = downloaded,
                                    progress = downloadProgress,
                                    onClick = {
                                        when {
                                            downloaded -> Unit
                                            downloadActive || downloadStarting ->
                                                MusicDownloads.cancel(current.videoId)
                                            downloadEntry?.status == MusicDownloadStatus.FAILED ->
                                                MusicDownloads.retry(downloadEntry)
                                            else -> MusicDownloads.download(current)
                                        }
                                    }
                                ) }
                                NowButton.CANVAS -> PlayerCircle(
                                    icon = if (lyricsExpanded || queueExpanded) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                                    label = when {
                                        lyricsExpanded || queueExpanded -> stringResource(R.string.music_p2_exit_canvas)
                                        nowTab == NowPlayingTab.QUEUE -> stringResource(R.string.music_np_expand_queue)
                                        else -> stringResource(R.string.music_p2_canvas_lyrics)
                                    },
                                    size = 36.dp,
                                    iconSize = 18.dp,
                                    active = lyricsExpanded || queueExpanded,
                                    onClick = {
                                        when {
                                            lyricsExpanded || queueExpanded -> {
                                                lyricsExpanded = false
                                                queueExpanded = false
                                            }
                                            nowTab == NowPlayingTab.QUEUE -> queueExpanded = true
                                            else -> {
                                                lyricsExpanded = true
                                                nowTab = NowPlayingTab.LYRICS
                                            }
                                        }
                                    }
                                )
                                else -> Unit
                            }
                        }
                    }
                }
                state.error?.let { error ->
                    Text(
                        text = error,
                        color = MusicPalette.error,
                        fontSize = 12.sp,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        if (showSleepMenu) {
            val sleepOptions = listOf<Int?>(null, 15, 30, 45, 60, 90)
            MusicChoiceOverlay(
                title = stringResource(R.string.music_np_sleep_timer),
                subtitle = state.sleepTimerRemainingMs?.let {
                    stringResource(R.string.music_np_sleep_left, ((it + 59_999L) / 60_000L).toInt())
                },
                choices = sleepOptions.map { minutes ->
                    MusicChoice(
                        label = if (minutes == null) {
                            stringResource(R.string.music_np_sleep_timer_off)
                        } else {
                            stringResource(R.string.music_np_sleep_minutes, minutes)
                        },
                        icon = Icons.Default.Bedtime,
                        selected = state.sleepTimerMinutes == minutes
                    ) {
                        MusicPlayer.setSleepTimer(minutes)
                        showSleepMenu = false
                        runCatching { playFocus.requestFocus() }
                    }
                },
                onDismiss = { showSleepMenu = false }
            )
        }

        queueMenuFor?.let { (place, held) ->
            val close = {
                queueMenuFor = null
                runCatching { playFocus.requestFocus() }
                Unit
            }
            val playNow = stringResource(R.string.music_np_play_now)
            val playNext = stringResource(R.string.music_np_play_next)
            val moveUp = stringResource(R.string.music_np_move_up)
            val moveDown = stringResource(R.string.music_np_move_down)
            val remove = stringResource(R.string.music_np_remove_from_queue)
            val heldLiked = liked.any { it.videoId == held.videoId }
            val heldDisliked = MusicSettings.songKey(held) in dislikedKeys
            val like = stringResource(if (heldLiked) R.string.music_p2_liked else R.string.music_p2_like)
            val dislike = stringResource(if (heldDisliked) R.string.music_np_disliked else R.string.music_np_dislike)
            val lastPlace = state.upNext.lastIndex
            MusicChoiceOverlay(
                title = held.title,
                subtitle = held.artist,
                choices = buildList {
                    add(MusicChoice(playNow, Icons.Default.PlayArrow) {
                        MusicPlayer.jumpTo(state.index + 1 + place)
                        close()
                    })
                    if (place > 0) add(MusicChoice(playNext, Icons.Default.SkipNext) {
                        MusicPlayer.playUpcomingNext(held.videoId)
                        close()
                    })
                    if (place > 0) add(MusicChoice(moveUp, Icons.Default.ArrowUpward) {
                        MusicPlayer.moveUpcoming(held.videoId, -1)
                        close()
                    })
                    if (place < lastPlace) add(MusicChoice(moveDown, Icons.Default.ArrowDownward) {
                        MusicPlayer.moveUpcoming(held.videoId, 1)
                        close()
                    })
                    add(MusicChoice(
                        like,
                        if (heldLiked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        selected = heldLiked
                    ) {
                        val likedNow = MusicLibrary.toggleLike(held)
                        when {
                            held.videoId.startsWith("navidrome:") ->
                                scope.launch(Dispatchers.IO) { MusicNavidrome.setStarred(held, likedNow) }
                            held.localUri.isNullOrBlank() ->
                                MusicAccountRepository.syncLike(held, likedNow)
                        }
                        close()
                    })
                    add(MusicChoice(dislike, Icons.Default.ThumbDown, selected = heldDisliked) {
                        val now = MusicPlayer.toggleDislike(held)
                        if (now && heldLiked) {
                            // A song you dislike is not one you like.
                            MusicLibrary.toggleLike(held)
                            when {
                                held.videoId.startsWith("navidrome:") ->
                                    scope.launch(Dispatchers.IO) { MusicNavidrome.setStarred(held, false) }
                                held.localUri.isNullOrBlank() ->
                                    MusicAccountRepository.syncLike(held, false)
                            }
                        }
                        close()
                    })
                    add(MusicChoice(remove, Icons.Default.Delete, danger = true) {
                        MusicPlayer.removeUpcoming(held.videoId)
                        close()
                    })
                },
                onDismiss = { queueMenuFor = null }
            )
        }

        if (showPlaylistPicker) {
            PlaylistPickerOverlay(
                playlists = playlists,
                firstFocus = firstPickerFocus,
                onDismiss = { showPlaylistPicker = false },
                onPick = { playlist ->
                    song?.let { MusicLibrary.addToPlaylist(playlist.id, it) }
                    showPlaylistPicker = false
                },
                onCreate = {
                    val created = MusicLibrary.createPlaylist()
                    song?.let { MusicLibrary.addToPlaylist(created.id, it) }
                    showPlaylistPicker = false
                }
            )
        }
    }
}

/**
 * A row of bars that follow the song while it plays (the ambient animation covers the moments with
 * no reading yet).
 */
@Composable
private fun NowVisualizer(playing: Boolean, modifier: Modifier = Modifier) {
    // Analysis only runs while this is on screen; the processor passes audio through untouched otherwise.
    DisposableEffect(Unit) {
        MusicVisualizerTap.analysisEnabled = true
        onDispose { MusicVisualizerTap.analysisEnabled = false }
    }
    // The levels come from the player's own audio (MusicSpectrumProcessor); until the first reading
    // arrives the ambient animation plays.
    val liveState = MusicVisualizerTap.levels.collectAsState()
    val transition = androidx.compose.animation.core.rememberInfiniteTransition(label = "nowVisualizer")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            animation = tween(durationMillis = 2400, easing = LinearEasing)
        ),
        label = "nowVisualizerPhase"
    )
    val level by animateFloatAsState(if (playing) 1f else 0.1f, tween(500), label = "nowVisualizerLevel")
    val accent = MusicPalette.accent
    Canvas(modifier.fillMaxWidth().height(34.dp)) {
        val bars = 30
        val gap = 4.dp.toPx()
        val barWidth = (size.width - gap * (bars - 1)) / bars
        // Read here, in the draw step, so a new reading redraws only the bars; the looping phase is
        // read only while there is no reading, so a live visualizer is not redrawn every frame.
        val measured = liveState.value
        val turn = if (measured == null) phase * 2f * Math.PI.toFloat() else 0f
        for (i in 0 until bars) {
            // Whole-number speeds, so the loop closes without a jump.
            val wave = if (measured != null && i < measured.size) {
                measured[i]
            } else {
                kotlin.math.sin(turn * (1 + i % 4) + i * 0.9f) * 0.5f + 0.5f
            }
            val barHeight = size.height * (0.16f + 0.84f * wave * level)
            drawRoundRect(
                color = accent.copy(alpha = 0.85f),
                topLeft = Offset(i * (barWidth + gap), size.height - barHeight),
                size = Size(barWidth, barHeight),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(barWidth / 2f)
            )
        }
    }
}

@Composable
private fun NowHeaderButton(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    progress: Float? = null,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier
            .size(34.dp)
            .stageRaised(focused, CircleShape, tint = if (active) MusicPalette.accent else null)
            .drawBehind {
                if (progress != null) {
                    val stroke = 2.4.dp.toPx()
                    val inset = stroke / 2f
                    val arcSize = Size(size.width - stroke, size.height - stroke)
                    drawArc(
                        color = Color.White.copy(alpha = 0.22f),
                        startAngle = -90f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = stroke)
                    )
                    drawArc(
                        color = MusicPalette.accentTeal,
                        startAngle = -90f,
                        sweepAngle = 360f * progress.coerceIn(0f, 1f),
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = stroke, cap = StrokeCap.Round)
                    )
                }
            }
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = when {
                focused -> MusicPalette.background
                active -> MusicPalette.background
                else -> Color.White.copy(alpha = 0.82f)
            },
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun NowPlayingTabButton(
    label: String,
    selected: Boolean,
    onFocus: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    // The mockup's pane tab: a soft pill, a lighter one for the open tab, solid white on focus.
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .graphicsLayer {
                val scale = if (focused) 1.05f else 1f
                scaleX = scale
                scaleY = scale
            }
            .height(32.dp)
            .clip(CircleShape)
            .background(
                when {
                    focused -> Color.White
                    selected -> Color.White.copy(alpha = 0.16f)
                    else -> Color.White.copy(alpha = 0.10f)
                }
            )
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocus?.invoke()
            }
            .clickable(onClick = onClick)
            .padding(horizontal = 15.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = when {
                focused -> Color(0xFF0D0D0D)
                selected -> Color(0xFFF5F5F5)
                else -> Color(0xFFF5F5F5).copy(alpha = 0.72f)
            },
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
private fun QueuePanel(
    state: MusicPlayer.State,
    song: Song?,
    playFocus: FocusRequester,
    autoplay: Boolean,
    onRowHold: (Int, Song) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        item(key = "autoplay") {
            AutoplayRow(
                enabled = autoplay,
                onToggle = { MusicPlayer.setAutoplay(!autoplay) }
            )
        }
        if (song != null) {
            item(key = "now") { NowQueueRow(song) }
        }
        if (state.upNext.isEmpty()) {
            item(key = "empty") {
                Text(
                    text = if (state.repeatMode == RepeatMode.ALL) {
                        stringResource(R.string.music_p2_the_queue_starts_over_when)
                    } else {
                        stringResource(R.string.music_p2_this_is_the_last_track)
                    },
                    color = MusicPalette.textMuted,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 8.dp, start = 4.dp)
                )
            }
        }
        itemsIndexed(
            items = state.upNext,
            key = { index, item -> "${item.videoId}#$index" }
        ) { index, item ->
            UpNextRow(
                song = item,
                index = index,
                onDown = if (index == state.upNext.lastIndex) {
                    { runCatching { playFocus.requestFocus() }.isSuccess }
                } else {
                    null
                },
                onHold = { onRowHold(index, item) },
                onClick = { MusicPlayer.jumpTo(state.index + 1 + index) }
            )
        }
    }
}

/** A small rounded tag: the audio source and quality, or the sleep timer. */
@Composable
private fun InfoPill(icon: ImageVector, text: String) {
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(Color.White.copy(alpha = 0.10f))
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Icon(icon, contentDescription = null, tint = MusicPalette.accent, modifier = Modifier.size(12.dp))
        Text(
            text = text,
            color = Color.White.copy(alpha = 0.86f),
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** The queue's first row: keep a radio of similar songs going when the queue ends. */
@Composable
private fun AutoplayRow(enabled: Boolean, onToggle: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(if (focused) Color.White else Color.White.copy(alpha = 0.08f))
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onToggle)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.music_np_autoplay),
                color = if (focused) MusicPalette.background else MusicPalette.text,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = stringResource(R.string.music_np_autoplay_detail),
                color = if (focused) MusicPalette.background.copy(alpha = 0.7f) else MusicPalette.textSecondary,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Box(
            Modifier
                .width(34.dp)
                .height(18.dp)
                .clip(RoundedCornerShape(50))
                .background(if (enabled) MusicPalette.accent else Color.White.copy(alpha = 0.22f)),
            contentAlignment = if (enabled) Alignment.CenterEnd else Alignment.CenterStart
        ) {
            Box(
                Modifier
                    .padding(2.dp)
                    .size(14.dp)
                    .clip(CircleShape)
                    .background(Color.White)
            )
        }
    }
}

@Composable
private fun NowSeekBar(
    progress: Float,
    onSeekFraction: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    var focused by remember { mutableStateOf(false) }
    Canvas(
        modifier
            .fillMaxWidth()
            .height(24.dp)
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionLeft -> {
                        onSeekFraction((progress - 0.015f).coerceIn(0f, 1f))
                        true
                    }
                    Key.DirectionRight -> {
                        onSeekFraction((progress + 0.015f).coerceIn(0f, 1f))
                        true
                    }
                    else -> false
                }
            }
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    if (size.width > 0) {
                        onSeekFraction((offset.x / size.width).coerceIn(0f, 1f))
                    }
                }
            }
            .focusable()
    ) {
        val centerY = size.height / 2f
        val clamped = progress.coerceIn(0f, 1f)
        val knobX = (size.width * clamped).coerceIn(7.dp.toPx(), size.width - 7.dp.toPx())
        drawLine(
            color = Color.White.copy(alpha = 0.16f),
            start = Offset(0f, centerY),
            end = Offset(size.width, centerY),
            strokeWidth = 4.dp.toPx(),
            cap = StrokeCap.Round
        )
        drawLine(
            color = Color.White.copy(alpha = if (focused) 1f else 0.92f),
            start = Offset(0f, centerY),
            end = Offset(knobX, centerY),
            strokeWidth = 4.dp.toPx(),
            cap = StrokeCap.Round
        )
        if (focused) {
            drawCircle(
                color = MusicPalette.accent.copy(alpha = 0.28f),
                radius = 12.dp.toPx(),
                center = Offset(knobX, centerY)
            )
        }
        drawCircle(
            color = Color.White,
            radius = 6.dp.toPx(),
            center = Offset(knobX, centerY)
        )
    }
}

@Composable
private fun NowInfoPanel(song: Song?, state: MusicPlayer.State, isLiked: Boolean) {
    val duration = if (state.durationMs > 0L) {
        formatMusicTime(state.durationMs)
    } else {
        song?.durationText.orEmpty()
    }
    val fields = listOf(
        stringResource(R.string.music_np_song) to (song?.title ?: "—"),
        stringResource(R.string.music_p2_artist) to (song?.artist ?: stringResource(R.string.music_p2_unknown_artist)),
        stringResource(R.string.music_p2_album) to (song?.albumName ?: stringResource(R.string.music_p2_single)),
        stringResource(R.string.music_p2_source) to if (song?.localUri != null) stringResource(R.string.music_p2_this_device) else stringResource(R.string.music_p2_streaming),
        stringResource(R.string.music_np_audio) to "${MusicSettings.audioQuality.value.label} · ${MusicSettings.audioQuality.value.detail}",
        stringResource(R.string.music_p2_duration) to duration.ifBlank { "—" },
        stringResource(R.string.music_p2_format) to if (song?.isVideo == true) stringResource(R.string.music_p2_video_upload) else stringResource(R.string.music_p2_catalogue_track),
        stringResource(R.string.music_tab_library) to if (isLiked) stringResource(R.string.music_p2_liked) else stringResource(R.string.music_p2_not_liked)
    )
    // The mockup's info grid: a muted label column, then the value in semibold.
    Column(
        Modifier.fillMaxSize().padding(start = 3.dp, top = 5.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        fields.forEach { (label, value) ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = label,
                    color = Color(0xFFF5F5F5).copy(alpha = 0.72f),
                    fontSize = 13.5.sp,
                    maxLines = 1,
                    modifier = Modifier.width(120.dp)
                )
                Text(
                    text = value,
                    color = Color(0xFFF5F5F5),
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

/** The mockup's lyric fade: the top and bottom of the pane dissolve into the background. */
private fun Modifier.lyricsFadeMask(): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        drawRect(
            brush = Brush.verticalGradient(
                0f to Color.Transparent,
                0.14f to Color.Black,
                0.80f to Color.Black,
                1f to Color.Transparent
            ),
            blendMode = BlendMode.DstIn
        )
    }

@Composable
private fun LyricsPanel(
    state: MusicLyricsViewModel.State,
    positionMs: Long,
    expanded: Boolean,
    sizeLevel: Int = 1,
    alignLevel: Int = 0,
    widthLevel: Int = 2,
    modifier: Modifier = Modifier
) {
    // Settings: size (small, medium, large), alignment (left, centre) and the widest the lines get.
    val scale = when (sizeLevel) { 0 -> 0.85f; 2 -> 1.2f; else -> 1f }
    val centered = alignLevel == 1
    val maxWidth: androidx.compose.ui.unit.Dp? = when (widthLevel) { 0 -> 380.dp; 1 -> 520.dp; else -> null }
    Column(
        modifier.fillMaxHeight().fillMaxWidth(),
        horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start
    ) {
        when (state) {
            MusicLyricsViewModel.State.Idle -> Box(
                Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.TopStart
            ) {
                Text(
                    text = stringResource(R.string.music_p2_play_a_track_to_see),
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
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = if (expanded) 24.dp else 16.dp),
                    contentAlignment = if (centered) Alignment.TopCenter else Alignment.TopStart
                ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxHeight()
                        .then(if (maxWidth != null) Modifier.widthIn(max = maxWidth) else Modifier)
                        .fillMaxWidth()
                        .then(if (expanded) Modifier.lyricsFadeMask() else Modifier),
                    contentPadding = if (expanded) {
                        PaddingValues(vertical = 100.dp)
                    } else {
                        PaddingValues(bottom = 16.dp)
                    },
                    verticalArrangement = Arrangement.spacedBy(if (expanded) 13.dp else 9.dp)
                ) {
                    if (!timed) {
                        item(key = "lyrics-untimed") {
                            Text(
                                text = stringResource(R.string.music_p2_lyrics_aren_t_time_synced),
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
                                line.timeMs < positionMs -> Color.White.copy(alpha = if (expanded) 0.42f else 0.20f)
                                else -> Color.White.copy(alpha = if (expanded) 0.30f else 0.36f)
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
                                label = "lyric-sweep"
                            )
                            val fontSize = when {
                                expanded -> 25f
                                isCurrent -> 22f
                                else -> 16f
                            }.times(scale).sp
                            val lineHeight = (if (expanded) 30f else 24f).times(scale).sp
                            val weight = when {
                                expanded -> FontWeight.ExtraBold
                                isCurrent -> FontWeight.Bold
                                else -> FontWeight.Normal
                            }
                            var textLayout by remember(line.text, fontSize, expanded) {
                                mutableStateOf<TextLayoutResult?>(null)
                            }
                            Box(Modifier.fillMaxWidth()) {
                                Text(
                                    text = line.text,
                                    color = if (isCurrent) {
                                        Color.White.copy(alpha = if (expanded) 0.30f else 0.38f)
                                    } else {
                                        baseColor
                                    },
                                    fontFamily = if (expanded) MusicDisplay else null,
                                    fontSize = fontSize,
                                    fontWeight = weight,
                                    lineHeight = lineHeight,
                                    textAlign = if (centered) TextAlign.Center else TextAlign.Start,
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
                                                    color = if (expanded) Color.White else MusicPalette.accentTeal,
                                                    topLeft = Offset.Zero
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
            }
        }
    }
}

@Composable
private fun MusicActionChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    showLabel: Boolean = true,
    onHold: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    if (!showLabel) {
        PlayerCircle(
            icon = icon,
            label = label,
            size = 36.dp,
            iconSize = 18.dp,
            modifier = modifier,
            active = active,
            onHold = onHold,
            onClick = onClick
        )
        return
    }
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier
            .stageRaised(focused, RoundedCornerShape(50), tint = if (active) MusicPalette.accent else null)
            .onFocusChanged { focused = it.isFocused }
            .musicHoldOk(onHold, onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = when {
                focused -> MusicPalette.background
                active -> MusicPalette.accent
                else -> MusicPalette.textSecondary
            },
            modifier = Modifier.size(15.dp)
        )
        if (showLabel) {
            Text(
                text = label,
                color = when {
                    focused -> MusicPalette.background
                    active -> MusicPalette.accent
                    else -> MusicPalette.textSecondary
                },
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun PlaylistPickerOverlay(
    playlists: List<StoredPlaylist>,
    firstFocus: FocusRequester,
    onDismiss: () -> Unit,
    onPick: (StoredPlaylist) -> Unit,
    onCreate: () -> Unit
) {
    Box(
        Modifier.fillMaxSize().background(Color(0xD9000000)).musicIgnoreHeldOk(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier
                .width(560.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(MusicPalette.surface)
                .padding(24.dp)
        ) {
            Text(
                text = stringResource(R.string.music_p2_add_to_playlist),
                color = MusicPalette.text,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(14.dp))
            LazyColumn(
                modifier = Modifier.heightIn(max = 380.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                item(key = "new-playlist") {
                    PickerRow(
                        icon = Icons.Default.Add,
                        label = stringResource(R.string.music_action_new_playlist),
                        modifier = Modifier.focusRequester(firstFocus),
                        onClick = onCreate
                    )
                }
                itemsIndexed(
                    items = playlists,
                    key = { _, playlist -> playlist.id }
                ) { _, playlist ->
                    PickerRow(
                        icon = Icons.Default.PlaylistPlay,
                        label = playlist.name,
                        onClick = { onPick(playlist) }
                    )
                }
                item(key = "cancel") {
                    PickerRow(
                        icon = Icons.Default.Close,
                        label = stringResource(R.string.music_p2_cancel),
                        onClick = onDismiss
                    )
                }
            }
        }
    }
}

@Composable
private fun PickerRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (focused) MusicPalette.surfaceFocused else Color.Transparent)
            .border(
                2.dp,
                if (focused) Color.White else Color.Transparent,
                RoundedCornerShape(10.dp)
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (focused) Color.White else MusicPalette.textSecondary,
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = label,
            color = MusicPalette.text,
            fontSize = 15.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** The queue's first row: the song that is playing now. Not focusable, like the mockup. */
@Composable
private fun NowQueueRow(song: com.music.bitchord.data.model.Song) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(42.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color.White.copy(alpha = 0.16f))
            .padding(start = 6.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        MusicArtwork(
            url = song.thumbnailUrl,
            modifier = Modifier.size(32.dp),
            cornerRadius = 5.dp,
            iconSize = 14.dp
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = song.title,
                color = Color(0xFFF5F5F5),
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = song.artist,
                color = Color(0xFFF5F5F5).copy(alpha = 0.72f),
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = stringResource(R.string.music_np_playing),
            color = Color(0xFFF5F5F5).copy(alpha = 0.72f),
            fontSize = 12.sp
        )
    }
}

@Composable
private fun UpNextRow(
    song: com.music.bitchord.data.model.Song,
    index: Int,
    modifier: Modifier = Modifier,
    onDown: (() -> Boolean)? = null,
    onHold: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val ink = if (focused) Color(0xFF0D0D0D) else Color(0xFFF5F5F5)
    val ink2 = if (focused) Color(0xFF0D0D0D).copy(alpha = 0.64f) else Color(0xFFF5F5F5).copy(alpha = 0.72f)
    Row(
        modifier
            .fillMaxWidth()
            .height(42.dp)
            .onFocusChanged { focused = it.isFocused }
            .clip(RoundedCornerShape(8.dp))
            .background(if (focused) Color.White else Color.Transparent)
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown &&
                    event.key == Key.DirectionDown &&
                    onDown != null
                ) {
                    if (onDown.invoke()) true else false
                } else false
            }
            .musicHoldOk(onHold, onClick = onClick)
            .padding(start = 6.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        MusicArtwork(
            url = song.thumbnailUrl,
            modifier = Modifier.size(32.dp),
            cornerRadius = 5.dp,
            iconSize = 14.dp
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = song.title,
                color = ink,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = song.artist,
                color = ink2,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        song.durationText?.let {
            Text(text = it, color = ink2, fontSize = 12.sp)
        }
    }
}

@Composable
private fun TransportButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onHold: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    PlayerCircle(
        icon = icon,
        label = label,
        size = 36.dp,
        iconSize = 18.dp,
        onHold = onHold,
        onClick = onClick
    )
}

/**
 * The mockup's player button: a soft translucent circle, no border. Focus fills it solid white
 * with a dark icon and nudges it up 5%. A toggled-on button gets an accent icon and a small
 * accent dot under it. The big play button is the same circle at 52dp.
 */
@Composable
private fun PlayerCircle(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    size: androidx.compose.ui.unit.Dp,
    iconSize: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    progress: Float? = null,
    interactionSource: MutableInteractionSource? = null,
    onHold: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val accent = MusicPalette.accent
    val ring = MusicPalette.accentTeal
    val scale = if (focused) 1.05f else 1f
    Box(
        modifier
            .size(size)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .stageRaised(focused, CircleShape)
            .drawBehind {
                if (progress != null) {
                    val stroke = 2.4.dp.toPx()
                    val inset = stroke / 2f
                    val arcSize = Size(this.size.width - stroke, this.size.height - stroke)
                    drawArc(
                        color = Color.White.copy(alpha = 0.22f),
                        startAngle = -90f, sweepAngle = 360f, useCenter = false,
                        topLeft = Offset(inset, inset), size = arcSize,
                        style = Stroke(width = stroke)
                    )
                    drawArc(
                        color = ring,
                        startAngle = -90f, sweepAngle = 360f * progress.coerceIn(0f, 1f),
                        useCenter = false,
                        topLeft = Offset(inset, inset), size = arcSize,
                        style = Stroke(width = stroke, cap = StrokeCap.Round)
                    )
                }
                if (active && !focused) {
                    drawCircle(
                        color = accent,
                        radius = 2.dp.toPx(),
                        center = Offset(this.size.width / 2f, this.size.height - 3.5.dp.toPx())
                    )
                }
            }
            .onFocusChanged { focused = it.isFocused }
            .musicHoldOk(onHold, interactionSource = interactionSource, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = when {
                focused -> Color(0xFF0D0D0D)
                active -> accent
                else -> Color.White
            },
            modifier = Modifier.size(iconSize)
        )
    }
}


