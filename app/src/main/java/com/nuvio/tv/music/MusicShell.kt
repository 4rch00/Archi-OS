package com.nuvio.tv.music

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Power
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.nuvio.tv.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/*
 * The Stage shell: the tab row on top and the player bar at the bottom, as in the mockup.
 * Sizes are in mockup pixels (see [mpx]).
 */

private val StageAvatarPurple = Color(0xFF7E57C2)

/** The buttons on the right of the top bar. Focus returns to the one that was used last. */
internal enum class StageTopTarget { PARTY, INTEGRATIONS, SETTINGS, ACCOUNT }

/** The six tabs on the left, then Party, Integrations, Settings and the account on the right. */
@Composable
internal fun StageTopBar(
    tabs: List<MusicTab>,
    selectedTab: MusicTab,
    onTabSelected: (MusicTab) -> Unit,
    partyRunning: Boolean,
    accountName: String?,
    accountAvatar: String?,
    onOpenParty: () -> Unit,
    onOpenIntegrations: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAccount: () -> Unit,
    onOpenNuvioMenu: () -> Unit,
    initialFocus: FocusRequester,
    targetFocus: Map<StageTopTarget, FocusRequester>,
    showIntegrations: Boolean = true,
    modifier: Modifier = Modifier
) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(start = StageFrameX, end = StageFrameX, top = StageFrameY, bottom = 10.mpx)
            .height(76.mpx),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.mpx)
    ) {
        tabs.forEachIndexed { index, tab ->
            StageTab(
                label = stringResource(tab.titleRes),
                selected = tab == selectedTab,
                modifier = if (tab == selectedTab) Modifier.focusRequester(initialFocus) else Modifier,
                onLeftEdge = if (index == 0) onOpenNuvioMenu else null,
                onClick = { onTabSelected(tab) }
            )
        }
        Spacer(Modifier.weight(1f))
        StageUtil(
            icon = Icons.Default.Groups,
            label = stringResource(R.string.music_sidebar_party),
            live = partyRunning,
            modifier = targetFocus[StageTopTarget.PARTY]?.let { Modifier.focusRequester(it) } ?: Modifier,
            onClick = onOpenParty
        )
        if (showIntegrations) {
            StageUtil(
                icon = Icons.Default.Power,
                label = stringResource(R.string.music_sidebar_integrations),
                modifier = targetFocus[StageTopTarget.INTEGRATIONS]?.let { Modifier.focusRequester(it) } ?: Modifier,
                onClick = onOpenIntegrations
            )
        }
        StageUtil(
            icon = Icons.Default.Settings,
            label = stringResource(R.string.music_settings_content_description),
            modifier = targetFocus[StageTopTarget.SETTINGS]?.let { Modifier.focusRequester(it) } ?: Modifier,
            onClick = onOpenSettings
        )
        StageAccount(
            name = accountName,
            avatar = accountAvatar,
            modifier = targetFocus[StageTopTarget.ACCOUNT]?.let { Modifier.focusRequester(it) } ?: Modifier,
            onClick = onOpenAccount
        )
    }
}

@Composable
private fun StageTab(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLeftEdge: (() -> Unit)? = null
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.05f else 1f, tween(140), label = "stageTabScale")
    Row(
        modifier
            .height(64.mpx)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .then(
                if (onLeftEdge == null) Modifier else Modifier.onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionLeft) {
                        onLeftEdge()
                        true
                    } else {
                        false
                    }
                }
            )
            .stageRaised(focused, RoundedCornerShape(50), strong = selected)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 22.mpx),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.mpx)
    ) {
        if (selected) {
            Box(
                Modifier
                    .size(11.mpx)
                    .clip(CircleShape)
                    .background(MusicPalette.accent)
            )
        }
        Text(
            text = label,
            color = when {
                focused -> StageFocusInk
                selected -> StageInk
                else -> StageInk2
            },
            fontSize = 28.msp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

/** An icon pill. The label only shows while it has focus, as in the mockup. */
@Composable
private fun StageUtil(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    live: Boolean = false
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.05f else 1f, tween(140), label = "stageUtilScale")
    Row(
        modifier
            .height(64.mpx)
            .widthIn(min = 64.mpx)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .stageRaised(focused, RoundedCornerShape(50))
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 19.mpx),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.mpx, Alignment.CenterHorizontally)
    ) {
        Box(contentAlignment = Alignment.TopEnd) {
            Icon(
                icon,
                contentDescription = label,
                tint = if (focused) StageFocusInk else StageInk2,
                modifier = Modifier.size(28.mpx)
            )
            if (live) {
                Box(
                    Modifier
                        .size(10.mpx)
                        .clip(CircleShape)
                        .background(MusicPalette.accentTeal)
                )
            }
        }
        if (focused) {
            Text(
                text = label,
                color = StageFocusInk,
                fontSize = 26.msp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun StageAccount(name: String?, avatar: String?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.05f else 1f, tween(140), label = "stageAccountScale")
    Box(
        modifier
            .height(64.mpx)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .stageRaised(focused, RoundedCornerShape(50))
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 8.mpx),
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier
                .size(48.mpx)
                .clip(CircleShape)
                .background(StageAvatarPurple),
            contentAlignment = Alignment.Center
        ) {
            val initial = name?.trim()?.firstOrNull()?.uppercaseChar()?.toString()
            when {
                avatar != null -> AsyncImage(
                    model = avatar,
                    contentDescription = name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxHeight().fillMaxWidth()
                )
                initial != null -> Text(
                    text = initial,
                    color = Color.White,
                    fontSize = 24.msp,
                    fontWeight = FontWeight.Bold
                )
                else -> Icon(
                    Icons.Default.AccountCircle,
                    contentDescription = stringResource(R.string.music_p2_sign_in_to_youtube_music),
                    tint = Color.White,
                    modifier = Modifier.size(34.mpx)
                )
            }
        }
    }
}

/**
 * The player bar that sits under every page: cover and title (OK opens Now Playing, hold stops
 * and clears), Now Playing, dislike, like, previous, play or pause, next, and a seek bar.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun StageDock(
    playback: MusicPlayer.State,
    onOpenNowPlaying: () -> Unit,
    onStopAndClear: () -> Unit,
    playFocus: FocusRequester,
    modifier: Modifier = Modifier
) {
    val song = playback.song ?: return
    val scope = rememberCoroutineScope()
    val likedList by MusicLibrary.liked.collectAsState()
    val dislikedKeys by MusicSettings.disliked.collectAsState()
    val isLiked = MusicLibrary.isLiked(song.videoId, likedList)
    val isDisliked = MusicSettings.songKey(song) in dislikedKeys

    Row(
        modifier
            .fillMaxWidth()
            .padding(start = StageFrameX, end = StageFrameX, top = 10.mpx, bottom = StageFrameY)
            .height(94.mpx)
            .stagePanel(26.mpx)
            .padding(start = 14.mpx, end = 20.mpx),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(22.mpx)
    ) {
        StageDockInfo(
            title = song.title,
            artist = song.artist.withoutChannelHandles(),
            art = song.thumbnailUrl,
            onClick = onOpenNowPlaying,
            onHold = onStopAndClear
        )
        // Beside the song, not after the seek bar: reaching it never means crossing the bar,
        // where Left and Right seek.
        StageDockNowPlaying(onClick = onOpenNowPlaying)
        Row(horizontalArrangement = Arrangement.spacedBy(8.mpx), verticalAlignment = Alignment.CenterVertically) {
            StageDockButton(
                icon = Icons.Default.ThumbDown,
                label = stringResource(R.string.music_np_dislike),
                active = isDisliked
            ) {
                // toggleDislike also clears upcoming copies and moves off the playing song.
                val now = MusicPlayer.toggleDislike(song)
                if (now && isLiked) {
                    // A song you dislike is not one you like.
                    toggleLike(scope, song, false)
                }
            }
            StageDockButton(
                icon = if (isLiked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                label = stringResource(R.string.music_p2_like),
                active = isLiked
            ) { toggleLike(scope, song, null) }
            StageDockButton(
                icon = Icons.Default.SkipPrevious,
                label = stringResource(R.string.music_p2_previous)
            ) { MusicPlayer.previous() }
            StageDockButton(
                icon = if (playback.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                label = if (playback.isPlaying) stringResource(R.string.music_p2_pause) else stringResource(R.string.music_action_play),
                modifier = Modifier.focusRequester(playFocus)
            ) { MusicPlayer.toggle() }
            StageDockButton(
                icon = Icons.Default.SkipNext,
                label = stringResource(R.string.music_p2_next)
            ) { MusicPlayer.next() }
        }
        // The clock is read in its own small composable, so only the progress bar redraws as it ticks.
        StageDockClock(Modifier.weight(1f))
    }
}

/** Like or unlike a song, or set it to [target], and tell whichever service holds the like. */
private fun toggleLike(
    scope: kotlinx.coroutines.CoroutineScope,
    song: com.music.bitchord.data.model.Song,
    target: Boolean?
) {
    val likedNow = MusicLibrary.toggleLike(song)
    if (target != null && likedNow != target) return
    when {
        song.videoId.startsWith("navidrome:") ->
            scope.launch(Dispatchers.IO) { MusicNavidrome.setStarred(song, likedNow) }
        song.localUri.isNullOrBlank() -> MusicAccountRepository.syncLike(song, likedNow)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StageDockClock(modifier: Modifier = Modifier) {
    val clock by MusicPlayer.state.collectAsState()
    StageDockProgress(
        positionMs = clock.positionMs,
        durationMs = clock.durationMs,
        modifier = modifier
    )
}

@Composable
private fun StageDockInfo(
    title: String,
    artist: String,
    art: String?,
    onClick: () -> Unit,
    onHold: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier
            .width(330.mpx)
            .height(78.mpx)
            .clip(RoundedCornerShape(22.mpx))
            .background(if (focused) Color.White else Color.Transparent)
            .onFocusChanged { focused = it.isFocused }
            .musicHoldOk(onHold = onHold, onClick = onClick)
            .padding(start = 10.mpx, end = 22.mpx),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(18.mpx)
    ) {
        MusicArtwork(
            url = art,
            modifier = Modifier.size(68.mpx),
            cornerRadius = 12.mpx,
            iconSize = 30.mpx,
            artworkPx = 160
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = if (focused) StageFocusInk else StageInk,
                fontSize = 27.msp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = artist,
                color = if (focused) StageFocusInk.copy(alpha = 0.64f) else StageInk2,
                fontSize = 23.msp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun StageDockButton(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.05f else 1f, tween(140), label = "stageDockScale")
    Box(
        modifier
            .size(62.mpx)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .stageRaised(focused, CircleShape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = when {
                focused -> StageFocusInk
                active -> MusicPalette.accent
                else -> StageInk
            },
            modifier = Modifier.size(34.mpx)
        )
    }
}

/** Elapsed, the bar, and time left. Left and Right on the bar seek by 10 seconds. */
@Composable
private fun StageDockProgress(
    positionMs: Long,
    durationMs: Long,
    modifier: Modifier = Modifier
) {
    var focused by remember { mutableStateOf(false) }
    val fraction = if (durationMs > 0L) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.mpx)
    ) {
        Text(
            text = formatMusicTime(positionMs),
            color = StageInk2,
            fontSize = 23.msp,
            maxLines = 1
        )
        Box(
            Modifier
                .weight(1f)
                .height(14.mpx)
                .clip(RoundedCornerShape(7.mpx))
                .background(if (focused) Color(0x66FFFFFF) else Color(0xFF333333))
                .onFocusChanged { focused = it.isFocused }
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.DirectionLeft -> {
                            MusicPlayer.seekTo((positionMs - 10_000L).coerceAtLeast(0L))
                            true
                        }
                        Key.DirectionRight -> {
                            val limit = (durationMs - 1_000L).coerceAtLeast(0L)
                            MusicPlayer.seekTo((positionMs + 10_000L).coerceAtMost(limit))
                            true
                        }
                        else -> false
                    }
                }
                .focusable()
        ) {
            Box(
                Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(fraction)
                    .background(MusicPalette.accent)
            )
        }
        Text(
            text = "-" + formatMusicTime((durationMs - positionMs).coerceAtLeast(0L)),
            color = StageInk2,
            fontSize = 23.msp,
            maxLines = 1
        )
    }
}

@Composable
private fun StageDockNowPlaying(onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.05f else 1f, tween(140), label = "stageDockNpScale")
    Row(
        Modifier
            .height(64.mpx)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .stageRaised(focused, RoundedCornerShape(50))
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 30.mpx),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.mpx)
    ) {
        Icon(
            Icons.Default.Fullscreen,
            contentDescription = null,
            tint = if (focused) StageFocusInk else StageInk,
            modifier = Modifier.size(34.mpx)
        )
        Text(
            text = stringResource(R.string.music_stage_now_playing),
            color = if (focused) StageFocusInk else StageInk,
            fontSize = 26.msp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}
