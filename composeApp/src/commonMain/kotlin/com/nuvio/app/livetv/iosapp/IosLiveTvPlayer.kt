package com.nuvio.app.livetv.iosapp

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.features.cast.CastHost
import com.nuvio.app.features.cast.CastLoad
import com.nuvio.app.features.cast.CastUi
import com.nuvio.app.livetv.data.StalkerLinks
import com.nuvio.app.livetv.model.LiveChannel
import com.nuvio.app.livetv.ondemand.VodResume
import com.nuvio.app.livetv.record.RecordingResume
import com.nuvio.app.youtube.iosapp.OneTubePlayerController
import com.nuvio.app.youtube.iosapp.OneTubePlayerState
import com.nuvio.app.youtube.iosapp.OneTubeVideoSurface
import kotlinx.coroutines.CancellationException
import kotlin.time.Clock

/**
 * In-screen Live TV player: a 16:9 player box (MPV through [OneTubeVideoSurface]) with a back
 * button and the channel title, channel info and a quick list of the other channels in the same
 * group. Leaving sets `playingChannel = null` on the screen, which disposes the surface (and its
 * native player) again.
 *
 * Stalker portal channels save `stalker://` links; those are exchanged for a real stream link
 * through [IosLiveTvSession.resolveStreamUrl] before playback starts.
 *
 * [favoriteKeys] holds the channel keys that are favorites and [onToggleFavorite] toggles one by
 * key; when given, the top bar gets a star for [channel] and the channel switcher rows get stars
 * too.
 *
 * Recording: when [onRecordNow] (or [onStopRecording] while [isRecording]) is given the top bar
 * gets a record button (outlined ring → filled red dot while recording). The screen starts a
 * 60-minute recording through the session recorder and passes [isRecording] from the recordings
 * list, so the button follows the real recording state.
 */
@Composable
internal fun IosLiveTvPlayerView(
    channel: LiveChannel,
    switchCandidates: List<LiveChannel>,
    showLogos: Boolean,
    showNumbers: Boolean,
    onSwitchChannel: (LiveChannel) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    favoriteKeys: Set<String> = emptySet(),
    onToggleFavorite: ((String) -> Unit)? = null,
    isRecording: Boolean = false,
    onRecordNow: (() -> Unit)? = null,
    onStopRecording: (() -> Unit)? = null,
    preferredAudio: String? = null,
    captionsPreference: String? = null,
) {
    PlatformBackHandler(enabled = true) { onClose() }

    val session = remember { IosLiveTvSession }
    val toggleFavorite = onToggleFavorite
    val isFavorite = channel.key in favoriteKeys
    var streamUrl by remember(channel.key) { mutableStateOf<String?>(null) }
    var resolveError by remember(channel.key) { mutableStateOf<String?>(null) }
    var resolving by remember(channel.key) { mutableStateOf(StalkerLinks.isStalker(channel.url)) }
    var attempt by remember(channel.key) { mutableStateOf(0) }

    // Casting (DLNA TVs on iOS, through the shared CastHost): sends the resolved stream to the TV
    // while connected; the phone's own picture is replaced by the cast panel until stopped.
    val castChooser = CastHost.chooser
    val castUi by CastHost.ui.collectAsState()
    val casting = castUi != null

    LaunchedEffect(channel.key, attempt) {
        val raw = channel.url
        if (!StalkerLinks.isStalker(raw)) {
            streamUrl = raw
            resolveError = null
            resolving = false
            return@LaunchedEffect
        }
        resolving = true
        resolveError = null
        streamUrl = null
        try {
            streamUrl = session.resolveStreamUrl(raw)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            resolveError = e.message?.takeIf { it.isNotBlank() }
                ?: "The portal didn't return a stream link for this channel."
        } finally {
            resolving = false
        }
    }

    // A device is connected: hand it the stream (once it's resolved for Stalker links).
    LaunchedEffect(casting, streamUrl) {
        val url = streamUrl
        if (casting && url != null) {
            val sent = CastHost.load?.invoke(
                CastLoad(
                    url = url,
                    headers = channel.headers,
                    title = channel.name.ifBlank { "Live TV" },
                    subtitle = null,
                    poster = channel.logo,
                    positionMs = 0L,
                    live = true,
                ),
            ) == true
            if (!sent) CastHost.stop?.invoke()
        }
    }

    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .background(LiveTvIosColors.background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        // Cap the player so landscape phones and tablets still have room for the info below it.
        val playerWidth = minOf(maxWidth - 24.dp, 720.dp, maxHeight * 0.5f * (16f / 9f)).coerceAtLeast(0.dp)
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(onClick = onClose)
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = LiveTvIosColors.text,
                        modifier = Modifier.size(22.dp),
                    )
                    Text(
                        text = "Back",
                        color = LiveTvIosColors.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
                Spacer(Modifier.width(4.dp))
                Text(
                    text = channel.name.ifBlank { "Live TV" },
                    color = LiveTvIosColors.text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 4.dp),
                )
                if (castChooser != null) {
                    val castReady = streamUrl != null && resolveError == null
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .clickable(enabled = castReady) { castChooser() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Cast,
                            contentDescription = if (casting) "Casting" else "Cast",
                            tint = when {
                                !castReady -> LiveTvIosColors.textMuted
                                casting -> LiveTvIosColors.accent
                                else -> LiveTvIosColors.textSecondary
                            },
                            modifier = Modifier.size(21.dp),
                        )
                    }
                    Spacer(Modifier.width(2.dp))
                }
                if (toggleFavorite != null) {
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .clickable { toggleFavorite(channel.key) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (isFavorite) Icons.Default.Star else Icons.Default.StarBorder,
                            contentDescription = if (isFavorite) "Remove from favorites" else "Add to favorites",
                            tint = if (isFavorite) LiveTvIosColors.favorite else LiveTvIosColors.textSecondary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Spacer(Modifier.width(2.dp))
                }
                val recordClick: (() -> Unit)? = if (isRecording) onStopRecording else onRecordNow
                if (recordClick != null) {
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(
                                if (isRecording) LiveTvIosColors.accent.copy(alpha = 0.18f)
                                else Color.Transparent
                            )
                            .clickable(onClick = recordClick),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (isRecording) {
                                Icons.Default.FiberManualRecord
                            } else {
                                Icons.Default.RadioButtonUnchecked
                            },
                            contentDescription = if (isRecording) {
                                "Stop recording"
                            } else {
                                "Record now (60 min)"
                            },
                            tint = if (isRecording) LiveTvIosColors.accent else LiveTvIosColors.textSecondary,
                            modifier = Modifier.size(if (isRecording) 17.dp else 20.dp),
                        )
                    }
                    Spacer(Modifier.width(2.dp))
                }
                LtvLiveBadge(Modifier.padding(end = 6.dp))
            }

            Box(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                val shape = RoundedCornerShape(14.dp)
                Box(
                    Modifier
                        .width(playerWidth)
                        .aspectRatio(16f / 9f)
                        .clip(shape)
                        .background(Color.Black)
                        .border(1.dp, LiveTvIosColors.border, shape),
                    contentAlignment = Alignment.Center,
                ) {
                    val castState = castUi
                    val url = streamUrl
                    val error = resolveError
                    when {
                        castState != null -> LtvCastingPanel(ui = castState, modifier = Modifier.fillMaxSize())
                        resolving -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(28.dp),
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = "Connecting to portal…",
                                color = Color.White.copy(alpha = 0.86f),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        error != null -> Column(
                            Modifier.padding(horizontal = 20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = "Couldn't open this channel",
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = error,
                                color = Color.White.copy(alpha = 0.78f),
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                textAlign = TextAlign.Center,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(10.dp))
                            LtvPillButton(
                                text = "Retry",
                                onClick = { attempt += 1 },
                                icon = Icons.Default.Refresh,
                            )
                        }
                        url != null -> key(url) {
                            LtvChannelSurface(
                                streamUrl = url,
                                headers = channel.headers,
                                preferredAudio = preferredAudio,
                                captionsPreference = captionsPreference,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                Text(
                    text = channel.name.ifBlank { "Unnamed channel" },
                    color = LiveTvIosColors.text,
                    fontSize = 18.sp,
                    lineHeight = 24.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitle = listOfNotNull(
                    if (showNumbers && channel.number > 0) "#${channel.number}" else null,
                    channel.group.takeIf { it.isNotBlank() },
                    channel.sourceName.takeIf { it.isNotBlank() }?.let { "from $it" },
                ).joinToString(" · ")
                if (subtitle.isNotBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = subtitle,
                        color = LiveTvIosColors.textSecondary,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (switchCandidates.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "More in ${channel.group.ifBlank { "your list" }}",
                    color = LiveTvIosColors.text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 4.dp),
                )
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    items(switchCandidates, key = { it.key }) { candidate ->
                        val onCandidateFavorite: (() -> Unit)? = if (toggleFavorite != null) {
                            { toggleFavorite(candidate.key) }
                        } else {
                            null
                        }
                        LtvChannelRow(
                            channel = candidate,
                            showLogo = showLogos,
                            showNumber = showNumbers,
                            onClick = { onSwitchChannel(candidate) },
                            isFavorite = candidate.key in favoriteKeys,
                            onToggleFavorite = onCandidateFavorite,
                        )
                    }
                }
            }
        }
    }
}

/**
 * The MPV surface for one stream URL, with loading spinner, error + retry overlay and a small
 * play/pause control. Plays from the start with the channel's HTTP headers.
 */
@Composable
private fun LtvChannelSurface(
    streamUrl: String,
    headers: Map<String, String>,
    preferredAudio: String? = null,
    captionsPreference: String? = null,
    modifier: Modifier = Modifier,
) {
    val preferredAudioLanguages = remember(preferredAudio) {
        preferredAudio
            ?.split(',', ';')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()
    }
    val controller = remember(streamUrl) { OneTubePlayerController() }
    var state by remember(streamUrl) { mutableStateOf(OneTubePlayerState(isLoading = true)) }
    var playWhenReady by remember(streamUrl) { mutableStateOf(true) }

    val togglePlayback: () -> Unit = {
        if (state.isPlaying) {
            playWhenReady = false
            controller.togglePlay()
        } else {
            playWhenReady = true
            controller.togglePlay()
        }
    }

    Box(modifier) {
        OneTubeVideoSurface(
            videoUrl = streamUrl,
            audioUrl = null,
            headers = headers,
            startPositionMs = 0L,
            playWhenReady = playWhenReady,
            controller = controller,
            onState = { updated -> state = updated },
            onEnded = {},
            preferredAudioLanguages = preferredAudioLanguages,
            captionsPreference = captionsPreference,
            modifier = Modifier.fillMaxSize(),
        )

        val error = state.error
        when {
            error != null -> {
                Column(
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.78f))
                        .padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "Playback error",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = error,
                        color = Color.White.copy(alpha = 0.78f),
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        textAlign = TextAlign.Center,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(10.dp))
                    LtvPillButton(
                        text = "Retry",
                        onClick = { controller.retry() },
                        icon = Icons.Default.Refresh,
                    )
                }
            }
            state.isEnded -> {
                Box(
                    Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)),
                    contentAlignment = Alignment.Center,
                ) {
                    LtvPillButton(
                        text = "Reconnect",
                        onClick = { controller.retry() },
                        icon = Icons.Default.Refresh,
                    )
                }
            }
            state.isLoading && !state.isPlaying -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(32.dp),
                    )
                }
            }
        }

        if (error == null && !state.isEnded) {
            Row(
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(10.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.55f))
                    .clickable(onClick = togglePlayback)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(
                    imageVector = if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (state.isPlaying) "Pause" else "Play",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = if (state.isPlaying) "Pause" else "Play",
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}

// ---- On Demand (movies and episodes) -------------------------------------------

/** A resolved On Demand movie, episode or catch-up replay ready to play in the in-screen Live TV player. */
internal data class IosVodPlayback(
    val url: String,
    val title: String,
    val headers: Map<String, String> = emptyMap(),
    val startPositionMs: Long = 0L,
    val subtitle: String? = null,
    val plot: String? = null,
    /** Small badge in the player header: "ON DEMAND" for provider titles, "CATCH UP" for archive replays. */
    val tag: String = "ON DEMAND",
    /**
     * Set when this is a saved Live TV recording: progress goes to [RecordingResume] for this
     * recording id instead of On Demand's [VodResume], and casting is left out (the URL is a
     * local `file://` path only this device can open).
     */
    val recordingId: String? = null,
)

/**
 * In-screen player for On Demand movies and episodes: the same MPV surface
 * ([OneTubeVideoSurface]) as the channel player, with resume support. Playback starts at
 * [IosVodPlayback.startPositionMs] (read from [VodResume] before opening), the position is saved
 * to [VodResume] while playing and when leaving, and a finished title offers "Play again".
 * For recordings ([IosVodPlayback.recordingId] set) the saved position lives in
 * [RecordingResume] instead.
 */
@Composable
internal fun IosLiveTvVodPlayerView(
    playback: IosVodPlayback,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    PlatformBackHandler(enabled = true) { onClose() }

    // Same content id shape the shared player reports on Android: "livetv:vod:<key>" for On
    // Demand; recordings use RecordingResume's own "rec:<recordingId>" id.
    val recordingId = playback.recordingId
    val contentId = remember(playback.url, recordingId) {
        if (recordingId != null) RecordingResume.contentIdFor(recordingId)
        else "livetv:" + VodResume.keyFor(playback.url)
    }
    val saveProgress: (positionMs: Long, durationMs: Long) -> Unit = remember(contentId, recordingId) {
        if (recordingId != null) {
            { positionMs, durationMs -> RecordingResume.save(contentId, positionMs, durationMs) }
        } else {
            { positionMs, durationMs -> VodResume.save(contentId, positionMs, durationMs) }
        }
    }
    var session by remember(playback.url) { mutableStateOf(0) }
    // Latest player state, kept in a state holder that this composable never reads while composing
    // (so the 250 ms player ticks don't recompose the screen); reading it on dispose saves where
    // you paused too, not only the periodic saves while playing.
    val latestState = remember(playback.url) { mutableStateOf(OneTubePlayerState(isLoading = true)) }
    var lastSavedAtMs by remember(playback.url) { mutableStateOf(0L) }
    var savedEnd by remember(playback.url) { mutableStateOf(false) }
    var resumeFromMs by remember(playback.url) { mutableStateOf(playback.startPositionMs.coerceAtLeast(0L)) }

    // Casting (DLNA TVs on iOS, through the shared CastHost): the title goes to the TV while the
    // phone shows the cast panel; stopping casts picks the title up again where the TV got to.
    val castChooser = CastHost.chooser
    val castUi by CastHost.ui.collectAsState()
    // Recordings play from a local file only this device can open: casting is left out for them.
    val casting = castUi != null && recordingId == null
    var wasCasting by remember(playback.url) { mutableStateOf(false) }

    LaunchedEffect(casting) {
        if (casting) {
            val at = latestState.value.positionMs.takeIf { it >= 1_000L } ?: playback.startPositionMs.coerceAtLeast(0L)
            val sent = CastHost.load?.invoke(
                CastLoad(
                    url = playback.url,
                    headers = playback.headers,
                    title = playback.title,
                    subtitle = playback.subtitle,
                    poster = null,
                    positionMs = at,
                    live = false,
                ),
            ) == true
            if (!sent) CastHost.stop?.invoke()
        } else if (wasCasting) {
            val back = CastHost.lastPositionMs
            if (back > 0L) resumeFromMs = back
            latestState.value = OneTubePlayerState(isLoading = true)
            session += 1
        }
        wasCasting = casting
    }

    // Keeps the saved position in step with the TV while casting, so leaving saves where it is.
    LaunchedEffect(casting, castUi?.positionMs, castUi?.durationMs) {
        val ui = castUi
        if (casting && ui != null) {
            val prev = latestState.value
            latestState.value = prev.copy(
                positionMs = ui.positionMs.takeIf { it > 0L } ?: prev.positionMs,
                durationMs = ui.durationMs.takeIf { it > 0L } ?: prev.durationMs,
            )
        }
    }

    DisposableEffect(playback.url, recordingId) {
        onDispose {
            val s = latestState.value
            if (s.positionMs >= 1_000L) saveProgress(s.positionMs, s.durationMs)
        }
    }

    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .background(LiveTvIosColors.background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        // Swallow taps on empty areas so they never reach the On Demand tab underneath.
        Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { } })

        // Cap the player like the channel player so the title and plot still fit below it.
        val playerWidth = minOf(maxWidth - 24.dp, 720.dp, maxHeight * 0.5f * (16f / 9f)).coerceAtLeast(0.dp)
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(onClick = onClose)
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = LiveTvIosColors.text,
                        modifier = Modifier.size(22.dp),
                    )
                    Text(
                        text = "Back",
                        color = LiveTvIosColors.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
                Spacer(Modifier.width(4.dp))
                Text(
                    text = playback.title,
                    color = LiveTvIosColors.text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 4.dp),
                )
                if (castChooser != null && recordingId == null) {
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .clickable { castChooser() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Cast,
                            contentDescription = if (casting) "Casting" else "Cast",
                            tint = if (casting) LiveTvIosColors.accent else LiveTvIosColors.textSecondary,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                    Spacer(Modifier.width(2.dp))
                }
                LtvTag(text = playback.tag, modifier = Modifier.padding(end = 6.dp))
            }

            Box(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                val shape = RoundedCornerShape(14.dp)
                Box(
                    Modifier
                        .width(playerWidth)
                        .aspectRatio(16f / 9f)
                        .clip(shape)
                        .background(Color.Black)
                        .border(1.dp, LiveTvIosColors.border, shape),
                ) {
                    val castState = if (recordingId == null) castUi else null
                    if (castState != null) {
                        LtvCastingPanel(ui = castState, modifier = Modifier.fillMaxSize())
                    } else {
                        key(session) {
                            LtvVodSurface(
                                streamUrl = playback.url,
                                headers = playback.headers,
                                startPositionMs = if (session == 0) playback.startPositionMs else resumeFromMs,
                                onState = { updated ->
                                    latestState.value = updated
                                    if (!updated.isEnded) savedEnd = false
                                    val hasProgress = updated.positionMs >= 1_000L && updated.durationMs > 0L
                                    val now = Clock.System.now().toEpochMilliseconds()
                                    val periodic = updated.isPlaying && hasProgress && now - lastSavedAtMs >= 1_000L
                                    val finished = updated.isEnded && hasProgress && !savedEnd
                                    if (periodic || finished) {
                                        lastSavedAtMs = now
                                        if (finished) savedEnd = true
                                        saveProgress(updated.positionMs, updated.durationMs)
                                    }
                                },
                                onReplay = {
                                    savedEnd = false
                                    lastSavedAtMs = 0L
                                    resumeFromMs = 0L
                                    latestState.value = OneTubePlayerState(isLoading = true)
                                    session += 1
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
            ) {
                Text(
                    text = playback.title,
                    color = LiveTvIosColors.text,
                    fontSize = 18.sp,
                    lineHeight = 24.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitle = playback.subtitle
                if (!subtitle.isNullOrBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = subtitle,
                        color = LiveTvIosColors.textSecondary,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                    )
                }
                val plot = playback.plot
                if (!plot.isNullOrBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = plot,
                        color = LiveTvIosColors.textSecondary,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                    )
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

/**
 * Compact cast status shown inside the player frame while a TV is connected: where it's playing,
 * any message from the cast layer, play/pause on the TV and "Stop casting".
 */
@Composable
private fun LtvCastingPanel(
    ui: CastUi,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.86f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 18.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Cast,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(30.dp),
            )
            Text(
                text = "Casting to ${ui.deviceName}",
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            val message = ui.message?.takeIf { it.isNotBlank() } ?: ui.note?.takeIf { it.isNotBlank() }
            if (message != null) {
                Text(
                    text = message,
                    color = Color(0xFFFFB74D),
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color(0x33FFFFFF))
                        .clickable { CastHost.togglePlayback?.invoke() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (ui.playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (ui.playing) "Pause on TV" else "Play on TV",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp),
                    )
                }
                LtvPillButton(text = "Stop casting", onClick = { CastHost.stop?.invoke() })
            }
        }
    }
}

/** MPV surface for a movie or episode: loading spinner, error + retry, ended + replay, play/pause pill. */
@Composable
private fun LtvVodSurface(
    streamUrl: String,
    headers: Map<String, String>,
    startPositionMs: Long,
    onState: (OneTubePlayerState) -> Unit,
    onReplay: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val controller = remember(streamUrl) { OneTubePlayerController() }
    var state by remember(streamUrl) { mutableStateOf(OneTubePlayerState(isLoading = true)) }
    var playWhenReady by remember(streamUrl) { mutableStateOf(true) }

    val togglePlayback: () -> Unit = {
        if (state.isPlaying) {
            playWhenReady = false
            controller.togglePlay()
        } else {
            playWhenReady = true
            controller.togglePlay()
        }
    }

    Box(modifier) {
        OneTubeVideoSurface(
            videoUrl = streamUrl,
            audioUrl = null,
            headers = headers,
            startPositionMs = startPositionMs,
            playWhenReady = playWhenReady,
            controller = controller,
            onState = { updated ->
                state = updated
                onState(updated)
            },
            onEnded = {},
            modifier = Modifier.fillMaxSize(),
        )

        val error = state.error
        when {
            error != null -> {
                Column(
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.78f))
                        .padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "Playback error",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = error,
                        color = Color.White.copy(alpha = 0.78f),
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        textAlign = TextAlign.Center,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(10.dp))
                    LtvPillButton(
                        text = "Retry",
                        onClick = { controller.retry() },
                        icon = Icons.Default.Refresh,
                    )
                }
            }
            state.isEnded -> {
                Box(
                    Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)),
                    contentAlignment = Alignment.Center,
                ) {
                    LtvPillButton(
                        text = "Play again",
                        onClick = onReplay,
                        icon = Icons.Default.PlayArrow,
                    )
                }
            }
            state.isLoading && !state.isPlaying -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(32.dp),
                    )
                }
            }
        }

        if (error == null && !state.isEnded) {
            Row(
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(10.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.55f))
                    .clickable(onClick = togglePlayback)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(
                    imageVector = if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (state.isPlaying) "Pause" else "Play",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = if (state.isPlaying) "Pause" else "Play",
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}
