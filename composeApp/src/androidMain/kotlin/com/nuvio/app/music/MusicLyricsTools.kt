package com.nuvio.app.music

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.music.engine.data.model.durationMillis
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** The lyric timing offset for [songId], read again whenever any offset changes. */
@Composable
internal fun rememberLyricsOffsetMs(songId: String?): Int {
    val revision by MusicLyricsOffsetStore.revision.collectAsState()
    return remember(songId, revision) {
        songId?.let { MusicLyricsOffsetStore.offsetsFor(it).effectiveMs } ?: 0
    }
}

/**
 * The row under the lyrics: translate, share, and the timing control. It owns the automatic
 * timing run, and keeps the sheet that shares lyrics.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun LyricsTools(
    song: Song?,
    lyricsViewModel: MusicLyricsViewModel,
    lyricsState: MusicLyricsViewModel.State,
    modifier: Modifier = Modifier,
) {
    if (song == null) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ready = lyricsState as? MusicLyricsViewModel.State.Ready

    val translationOn by lyricsViewModel.translationOn.collectAsState()
    val translationStatus by lyricsViewModel.translationStatus.collectAsState()
    val revision by MusicLyricsOffsetStore.revision.collectAsState()
    val offsets = remember(song.videoId, revision) { MusicLyricsOffsetStore.offsetsFor(song.videoId) }

    var showTiming by remember(song.videoId) { mutableStateOf(false) }
    var showShare by remember(song.videoId) { mutableStateOf(false) }
    var autoRunning by remember(song.videoId) { mutableStateOf(false) }
    var autoProgress by remember(song.videoId) { mutableFloatStateOf(0f) }
    var autoOutcome by remember(song.videoId) { mutableStateOf<MusicLyricsAutoSync.Outcome?>(null) }

    val autoSync = remember { MusicLyricsAutoSync() }
    DisposableEffect(autoSync) { onDispose { autoSync.release() } }
    LaunchedEffect(Unit) { MusicLyricsOffsetStore.init(context) }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(
                onClick = { if (translationOn) lyricsViewModel.setTranslationOn(false) else lyricsViewModel.setTranslationOn(true) },
                enabled = ready != null,
            ) {
                Text(
                    text = if (translationStatus is LyricsTranslationStatus.Translating) {
                        stringResource(Res.string.music_lyrics_tools_translating)
                    } else {
                        stringResource(Res.string.music_lyrics_tools_translate) + if (translationOn) "  ✓" else ""
                    },
                    fontSize = 13.sp,
                )
            }
            TextButton(onClick = { showShare = true }, enabled = ready != null) {
                Text(stringResource(Res.string.music_lyrics_tools_share), fontSize = 13.sp)
            }
            TextButton(onClick = { showTiming = !showTiming }, enabled = ready != null) {
                Text(stringResource(Res.string.music_lyrics_tools_timing), fontSize = 13.sp)
            }
        }
        (translationStatus as? LyricsTranslationStatus.Failed)?.let { failed ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = lyricsTranslationErrorMessage(failed.error),
                    fontSize = 12.sp,
                    color = MusicPalette.textMuted,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { lyricsViewModel.retryTranslation() }) {
                    Text(stringResource(Res.string.music_lyrics_tools_retry), fontSize = 12.sp)
                }
            }
        }
        if (showTiming && ready != null) {
            LyricsOffsetControl(
                offsets = offsets,
                autoRunning = autoRunning,
                autoProgress = autoProgress,
                autoOutcome = autoOutcome,
                onNudge = { delta ->
                    autoOutcome = null
                    MusicLyricsOffsetStore.nudge(song.videoId, delta)
                },
                onReset = {
                    autoOutcome = null
                    MusicLyricsOffsetStore.reset(song.videoId)
                },
                onAuto = {
                    autoRunning = true
                    autoProgress = 0f
                    autoOutcome = null
                    scope.launch {
                        val request = MusicDownloads.completedRequest(song.videoId)
                        val local = song.localUri?.let { Uri.parse(it) }
                        val outcome = try {
                            autoSync.estimate(
                                songId = song.videoId,
                                audioUri = request?.uri ?: local,
                                durationMs = song.durationMillis(),
                                lines = ready.lyrics.lines,
                                openAudio = {
                                    if (request != null) {
                                        MusicDownloads.cacheBackedDataSource()
                                    } else {
                                        DefaultDataSource.Factory(context.applicationContext).createDataSource()
                                    }
                                },
                                onProgress = { autoProgress = it },
                            )
                        } finally {
                            autoRunning = false
                        }
                        if (outcome is MusicLyricsAutoSync.Outcome.Estimated) {
                            MusicLyricsOffsetStore.applyAutomatic(song.videoId, outcome.estimate.offsetMs)
                        }
                        autoOutcome = outcome
                    }
                },
            )
        }
    }

    if (showShare && ready != null) {
        LyricsShareSheet(
            song = song,
            lines = ready.lyrics.lines.filter { !it.isGap }.map { it.text },
            onDismiss = { showShare = false },
        )
    }
}
