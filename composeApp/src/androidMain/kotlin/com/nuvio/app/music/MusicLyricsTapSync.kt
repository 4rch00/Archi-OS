package com.nuvio.app.music

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.music.engine.data.model.Song
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/**
 * Tap to sync: the song plays from the top, the lyrics are listed, and the listener taps each line as it starts being
 * sung. The times are kept for the song and become its lyrics. Every line is shown with its time once tapped, the next
 * one is large, and Undo steps back a line and rewinds a few seconds so it can be tapped again.
 *
 * [texts] are the lines to time, blank ones already left out. [onSave] gets one time per line, in song time.
 */
@Composable
internal fun LyricsTapSyncPage(
    song: Song,
    texts: List<String>,
    hasSaved: Boolean,
    onSave: (List<Long>) -> Unit,
    onRemoveSaved: () -> Unit,
    onClose: () -> Unit,
) {
    val taps = remember(song.videoId) { mutableStateListOf<Long>() }
    val playback by MusicPlayer.state.collectAsState()
    val listState = rememberLazyListState()

    // the song starts over from the top, since the first line is tapped at its first word
    LaunchedEffect(song.videoId) {
        MusicPlayer.seekTo(0L)
        if (!MusicPlayer.state.value.isPlaying) MusicPlayer.toggle()
    }
    LaunchedEffect(taps.size) {
        listState.animateScrollToItem((taps.size - 1).coerceAtLeast(0))
    }

    val done = taps.size >= texts.size
    val tapNow: () -> Unit = {
        if (taps.size < texts.size) {
            taps.add(LyricsTapMath.stamp(MusicPlayer.livePositionMs(), taps.lastOrNull()))
        }
    }

    SrcPage(
        title = stringResource(Res.string.music_tapsync_title),
        subtitle = stringResource(Res.string.music_tapsync_subtitle),
        onBack = onClose,
        scrollable = false,
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            itemsIndexed(texts) { index, text ->
                TapLine(text = text, stampMs = taps.getOrNull(index), isNext = index == taps.size)
            }
        }
        Text(
            text = if (done) {
                stringResource(Res.string.music_tapsync_all_done, texts.size)
            } else {
                stringResource(Res.string.music_tapsync_line_of, taps.size + 1, texts.size)
            },
            color = MusicPalette.textSecondary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            NpPill(
                label = stringResource(Res.string.music_tapsync_undo),
                modifier = Modifier.weight(1f),
                height = 46.dp,
                horizontalPadding = 10.dp,
                enabled = taps.isNotEmpty(),
                onClick = {
                    val removed = taps.removeAt(taps.lastIndex)
                    // back a few seconds before that line, so it can be heard and tapped again
                    MusicPlayer.seekTo((removed - 3_000L).coerceAtLeast(0L))
                }
            )
            NpPill(
                label = stringResource(Res.string.music_tapsync_restart),
                modifier = Modifier.weight(1f),
                height = 46.dp,
                horizontalPadding = 10.dp,
                enabled = taps.isNotEmpty() || playback.positionMs > 1_000L,
                onClick = {
                    taps.clear()
                    MusicPlayer.seekTo(0L)
                    if (!MusicPlayer.state.value.isPlaying) MusicPlayer.toggle()
                }
            )
            NpPill(
                label = if (playback.isPlaying) {
                    stringResource(Res.string.music_tapsync_pause)
                } else {
                    stringResource(Res.string.music_tapsync_play)
                },
                modifier = Modifier.weight(1f),
                icon = if (playback.isPlaying) NpIcons.Pause else NpIcons.Play,
                height = 46.dp,
                horizontalPadding = 10.dp,
                onClick = { MusicPlayer.toggle() }
            )
        }
        if (done) {
            NpPill(
                label = stringResource(Res.string.music_tapsync_save),
                modifier = Modifier.fillMaxWidth(),
                height = 72.dp,
                fontSize = 20.sp,
                background = MusicPalette.accent,
                contentColor = NpColors.OnAccent,
                onClick = { onSave(taps.toList()) }
            )
        } else {
            // the press lands the moment the finger goes down, not when it lifts, so the stamp is as close to the voice as it can be
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(96.dp)
                    .clip(RoundedCornerShape(musicCorner(28.dp)))
                    .background(MusicPalette.accent)
                    .pointerInput(texts.size) {
                        detectTapGestures(onPress = { tapNow() })
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(Res.string.music_tapsync_tap),
                    color = NpColors.OnAccent,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = MusicDisplay,
                )
            }
        }
        if (hasSaved) {
            NpPill(
                label = stringResource(Res.string.music_tapsync_remove),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 4.dp),
                height = 44.dp,
                onClick = onRemoveSaved
            )
        }
    }
}

/** One lyric line: dim once tapped, with its time beside it; large when it is the next to tap. */
@Composable
private fun TapLine(text: String, stampMs: Long?, isNext: Boolean) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = text,
            modifier = Modifier.weight(1f),
            color = when {
                isNext -> MusicPalette.text
                stampMs != null -> MusicPalette.textMuted
                else -> MusicPalette.textSecondary
            },
            fontSize = if (isNext) 24.sp else 18.sp,
            lineHeight = if (isNext) 29.sp else 23.sp,
            fontWeight = if (isNext) FontWeight.ExtraBold else FontWeight.SemiBold,
        )
        if (stampMs != null) {
            Text(
                text = LyricsTapMath.clock(stampMs),
                color = MusicPalette.accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
            )
        }
    }
}
