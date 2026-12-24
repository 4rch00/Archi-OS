package com.nuvio.app.music

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.music.engine.data.model.Song
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** What the right pane of the wide layout shows. */
internal enum class NpWideTab { LYRICS, QUEUE }

/**
 * The tablet and landscape layout, built from the phone player's parts. On the left the square artwork
 * (swipe it to skip, tap it to open the art), with the title and like button, the quality chips and the
 * Radio, Add and More pills under it. On the right the Lyrics and Queue pills, the lyrics or the queue,
 * and at the bottom the same progress bar, times and big transport buttons as the phone player. On a short
 * window the chips and pills are left out and the actions move into the More sheet.
 */
@Composable
internal fun NowPlayingWideLayout(
    song: Song?,
    state: MusicPlayer.State,
    artworkUrl: String?,
    tone: NowPlayingTone,
    liked: Boolean,
    lyricsState: MusicLyricsViewModel.State,
    lyricsPositionMs: Long,
    lyricsViewModel: MusicLyricsViewModel,
    tools: NpLyricsTools,
    readings: List<String?>,
    translations: List<String?>,
    tab: NpWideTab,
    onTab: (NpWideTab) -> Unit,
    showRadio: Boolean,
    short: Boolean,
    onClose: () -> Unit,
    onMore: () -> Unit,
    onToggleLike: () -> Unit,
    onOpenArtist: (() -> Unit)?,
    onOpenArt: (() -> Unit)?,
    onRadio: () -> Unit,
    onAdd: () -> Unit,
    onSignalPath: () -> Unit,
    onPickSource: () -> Unit,
    onRowMenu: (index: Int, song: Song) -> Unit,
    playFocus: FocusRequester,
    modifier: Modifier = Modifier,
) {
    val likeLabel = if (liked) {
        stringResource(Res.string.youtube_ui_liked)
    } else {
        stringResource(Res.string.music_ui_like)
    }
    val translationStatus by lyricsViewModel.translationStatus.collectAsState()
    val playerStyle by MusicLook.playerStyle.collectAsState()
    val ready = lyricsState as? MusicLyricsViewModel.State.Ready
    val duration = state.durationMs.coerceAtLeast(1L)
    Box(
        modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        Row(Modifier.fillMaxSize()) {
            // left pane: the artwork runs off the top, bottom and left edges and melts into the page on its right
            val swipeToSkip = Modifier.npSwipeToSkip(
                enabled = song != null,
                onPrevious = { MusicPlayer.previous() },
                onNext = { MusicPlayer.next() },
            )
            Box(
                Modifier
                    .weight(0.46f)
                    .fillMaxHeight()
            ) {
                if (playerStyle == MusicPlayerStyle.TURNTABLE) {
                    NpTurntable(
                        artworkUrl = artworkUrl,
                        playing = state.isPlaying,
                        tone = tone,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp)
                            .then(swipeToSkip),
                        cornerRadius = 20.dp,
                        onOpenArt = onOpenArt
                    )
                } else {
                    Box(Modifier.fillMaxSize().then(swipeToSkip)) {
                        MusicArtwork(
                            url = artworkUrl,
                            modifier = Modifier
                                .fillMaxSize()
                                .then(
                                    if (onOpenArt != null) {
                                        Modifier.clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null,
                                            onClick = onOpenArt
                                        )
                                    } else {
                                        Modifier
                                    }
                                ),
                            cornerRadius = 0.dp,
                            iconSize = 56.dp,
                            artworkPx = 1600
                        )
                        // the picture dissolves into the page on its right side, so no edge shows
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.horizontalGradient(
                                        0f to Color.Transparent,
                                        0.55f to Color.Transparent,
                                        0.8f to Color.Black.copy(alpha = 0.6f),
                                        1f to Color.Black
                                    )
                                )
                        )
                    }
                }
            }

            // right pane: the Lyrics and Queue pills, the lyrics or the queue, then the bar and the transport
            Column(
                Modifier
                    .weight(0.54f)
                    .fillMaxHeight()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(start = 12.dp, end = 24.dp, top = 12.dp, bottom = 16.dp)
            ) {
                // the song: title and artist with the like button, then the quality chips and the pills
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    NpTitleBlock(
                        song = song,
                        onOpenArtist = onOpenArtist,
                        modifier = Modifier.weight(1f)
                    )
                    NpLikeButton(liked = liked, label = likeLabel, onClick = onToggleLike)
                }
                if (!short) {
                    NpQualityRow(
                        state = state,
                        tone = tone,
                        onSignalPath = onSignalPath,
                        onPickSource = onPickSource,
                        modifier = Modifier.padding(top = npGap(8.dp))
                    )
                    NpToolsRow(
                        showRadio = showRadio,
                        onRadio = onRadio,
                        onAdd = onAdd,
                        onQueue = null,
                        onMore = onMore,
                        modifier = Modifier.padding(top = npGap(6.dp))
                    )
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = npGap(10.dp)),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        NpWideTabPill(
                            label = stringResource(Res.string.music_ui_lyrics),
                            selected = tab == NpWideTab.LYRICS,
                            onClick = { onTab(NpWideTab.LYRICS) }
                        )
                        NpWideTabPill(
                            label = stringResource(Res.string.music_np_queue),
                            selected = tab == NpWideTab.QUEUE,
                            onClick = { onTab(NpWideTab.QUEUE) }
                        )
                    }
                    NpCircleButton(NpIcons.More, stringResource(Res.string.music_shell_more), onClick = onMore)
                }
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(top = 6.dp)
                ) {
                    when (tab) {
                        NpWideTab.LYRICS -> Column(Modifier.fillMaxSize()) {
                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                NpLyricsLines(
                                    state = lyricsState,
                                    positionMs = lyricsPositionMs,
                                    readings = readings,
                                    translations = translations,
                                    translationPending = translationStatus is LyricsTranslationStatus.Translating,
                                    tone = tone
                                )
                            }
                            NpTranslationFailedCard(lyricsViewModel)
                            NpLyricsPills(
                                tools = tools,
                                lyricsViewModel = lyricsViewModel,
                                ready = ready,
                                modifier = Modifier.padding(top = 8.dp, bottom = 8.dp)
                            )
                        }
                        NpWideTab.QUEUE -> NpQueueList(
                            state = state,
                            tone = tone,
                            onRowMenu = onRowMenu,
                            playFocus = playFocus,
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 8.dp)
                        )
                    }
                }
                NpSeekBar(
                    progress = (state.positionMs.toFloat() / duration).coerceIn(0f, 1f),
                    onSeekFraction = { fraction -> MusicPlayer.seekTo((fraction * duration).toLong()) },
                    modifier = Modifier.padding(top = npGap(4.dp))
                )
                NpTimeRow(
                    positionMs = state.positionMs,
                    durationMs = state.durationMs,
                    modifier = Modifier.npNegativeTop(5.dp)
                )
                NpTransport(
                    playing = state.isPlaying,
                    onPrevious = { MusicPlayer.previous() },
                    onPlayPause = { MusicPlayer.toggle() },
                    onNext = { MusicPlayer.next() },
                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = npGap(2.dp)),
                    playFocus = playFocus
                )
                state.error?.let { error ->
                    Text(
                        text = error,
                        color = MusicPalette.error,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(top = npGap(4.dp))
                    )
                }
            }
        }
        NpSwipeBar(
            onClose = onClose,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(WindowInsets.statusBars)
        )
    }
}

/** One of the two switches above the right pane: a flat charcoal pill, white with black text when selected. */
@Composable
private fun NpWideTabPill(label: String, selected: Boolean, onClick: () -> Unit) {
    NpPill(
        label = label,
        height = 40.dp,
        horizontalPadding = 16.dp,
        fontWeight = FontWeight.SemiBold,
        background = if (selected) Color.White else NpColors.Pill,
        contentColor = if (selected) Color.Black else Color.White,
        onClick = onClick
    )
}
