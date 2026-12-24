package com.nuvio.app.music

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.music.engine.data.model.durationMillis
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/**
 * What the lyrics page keeps while it is open: whether the Timing and Share sheets are showing, and
 * the Auto sync run. One is made per song. It is the state of the old row under the lyrics, moved here
 * so the sheets can open over the whole screen.
 */
@Stable
internal class NpLyricsTools(
    private val scope: CoroutineScope,
    private val context: Context,
    private val autoSync: MusicLyricsAutoSync,
) {
    var showTiming by mutableStateOf(false)
    var showTapSync by mutableStateOf(false)
    var showShare by mutableStateOf(false)
    var autoRunning by mutableStateOf(false)
    var autoProgress by mutableFloatStateOf(0f)
    var autoOutcome by mutableStateOf<MusicLyricsAutoSync.Outcome?>(null)

    /** Listens to the song and keeps the offset it finds. */
    @OptIn(UnstableApi::class)
    fun runAuto(song: Song, ready: MusicLyricsViewModel.State.Ready) {
        if (autoRunning) return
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
    }
}

/** The tools state for the song with [songId]. A new song starts with nothing open and no Auto sync result. */
@Composable
internal fun rememberNpLyricsTools(songId: String?): NpLyricsTools {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val autoSync = remember { MusicLyricsAutoSync() }
    DisposableEffect(autoSync) { onDispose { autoSync.release() } }
    LaunchedEffect(Unit) {
        MusicLyricsOffsetStore.init(context)
        MusicLyricsTapStore.init(context)
    }
    return remember(songId) { NpLyricsTools(scope, context, autoSync) }
}

/** The Translate, Share and Timing pills (`.pills`). Translate is white while translation is on. */
@Composable
internal fun NpLyricsPills(
    tools: NpLyricsTools,
    lyricsViewModel: MusicLyricsViewModel,
    ready: MusicLyricsViewModel.State.Ready?,
    modifier: Modifier = Modifier,
) {
    val translationOn by lyricsViewModel.translationOn.collectAsState()
    val translationStatus by lyricsViewModel.translationStatus.collectAsState()
    val enabled = ready != null
    val translating = translationStatus is LyricsTranslationStatus.Translating
    Row(
        modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        NpPill(
            label = if (translating) {
                stringResource(Res.string.music_lyrics_tools_translating)
            } else {
                stringResource(Res.string.music_lyrics_tools_translate)
            },
            icon = NpIcons.Translate,
            height = 40.dp,
            horizontalPadding = 16.dp,
            fontWeight = FontWeight.SemiBold,
            background = if (translationOn) Color.White else NpColors.Chip,
            contentColor = if (translationOn) Color.Black else Color.White,
            enabled = enabled,
            onClick = { lyricsViewModel.setTranslationOn(!translationOn) }
        )
        NpPill(
            label = stringResource(Res.string.music_lyrics_tools_share),
            icon = NpIcons.Share,
            height = 40.dp,
            horizontalPadding = 16.dp,
            fontWeight = FontWeight.SemiBold,
            background = NpColors.Chip,
            enabled = enabled,
            onClick = { tools.showShare = true }
        )
        NpPill(
            label = stringResource(Res.string.music_lyrics_tools_timing),
            icon = NpIcons.Clock,
            height = 40.dp,
            horizontalPadding = 16.dp,
            fontWeight = FontWeight.SemiBold,
            background = NpColors.Chip,
            enabled = enabled,
            onClick = { tools.showTiming = true }
        )
        NpPill(
            label = stringResource(Res.string.music_lyrics_tools_tap_sync),
            icon = NpIcons.Wave,
            height = 40.dp,
            horizontalPadding = 16.dp,
            fontWeight = FontWeight.SemiBold,
            background = NpColors.Chip,
            enabled = enabled,
            onClick = { tools.showTapSync = true }
        )
    }
}

/** The "Translation failed" card with its one next step (`.stc`). Shows nothing unless translation failed. */
@Composable
internal fun NpTranslationFailedCard(lyricsViewModel: MusicLyricsViewModel, modifier: Modifier = Modifier) {
    val status by lyricsViewModel.translationStatus.collectAsState()
    val failed = status as? LyricsTranslationStatus.Failed ?: return
    Column(
        modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 10.dp)
            .clip(RoundedCornerShape(musicCorner(24.dp)))
            .background(NpColors.Card)
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 14.dp)
    ) {
        Text(
            text = stringResource(Res.string.music_np_translation_failed_key).uppercase(),
            color = Color.White.copy(alpha = 0.45f),
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.84.sp,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        Text(
            text = stringResource(Res.string.music_np_translation_failed_title),
            color = Color.White,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.4).sp
        )
        Text(
            text = lyricsTranslationErrorMessage(failed.error),
            color = NpColors.Soft,
            fontSize = 14.sp,
            modifier = Modifier.padding(top = 3.dp)
        )
        NpPill(
            label = stringResource(Res.string.music_lyrics_tools_retry),
            modifier = Modifier.padding(top = 12.dp),
            icon = NpIcons.Retry,
            height = 40.dp,
            horizontalPadding = 15.dp,
            fontSize = 13.sp,
            onClick = { lyricsViewModel.retryTranslation() }
        )
    }
}

/** The Timing and Share sheets, drawn over the whole screen while [tools] says they are open. */
@Composable
internal fun NpLyricsSheets(
    tools: NpLyricsTools,
    song: Song?,
    lyricsState: MusicLyricsViewModel.State,
    tone: NowPlayingTone,
    onLyricsChanged: () -> Unit = {},
) {
    if (song == null) return
    val ready = lyricsState as? MusicLyricsViewModel.State.Ready ?: return
    val revision by MusicLyricsOffsetStore.revision.collectAsState()
    val offsets = remember(song.videoId, revision) { MusicLyricsOffsetStore.offsetsFor(song.videoId) }
    if (tools.showTiming) {
        MusicLyricsTimingSheet(
            offsets = offsets,
            autoRunning = tools.autoRunning,
            autoProgress = tools.autoProgress,
            autoOutcome = tools.autoOutcome,
            onNudge = { delta ->
                tools.autoOutcome = null
                MusicLyricsOffsetStore.nudge(song.videoId, delta)
            },
            onReset = {
                tools.autoOutcome = null
                MusicLyricsOffsetStore.reset(song.videoId)
            },
            onAuto = { tools.runAuto(song, ready) },
            onDismiss = { tools.showTiming = false },
            tone = tone
        )
    }
    if (tools.showTapSync) {
        val tapRevision by MusicLyricsTapStore.revision.collectAsState()
        val texts = remember(ready.lyrics.lines) {
            ready.lyrics.lines.filter { !it.isGap && it.text.isNotBlank() }.map { it.text }
        }
        LyricsTapSyncPage(
            song = song,
            texts = texts,
            hasSaved = remember(song.videoId, tapRevision) { MusicLyricsTapStore.has(song.videoId) },
            onSave = { times ->
                MusicLyricsTapStore.save(song.videoId, LyricsTapMath.toLines(texts, times))
                // the times are the song's own, so an offset left from the old timing would only push them off
                MusicLyricsOffsetStore.reset(song.videoId)
                MusicLyricsRepository.forget(song.videoId)
                tools.showTapSync = false
                onLyricsChanged()
            },
            onRemoveSaved = {
                MusicLyricsTapStore.clear(song.videoId)
                MusicLyricsRepository.forget(song.videoId)
                tools.showTapSync = false
                onLyricsChanged()
            },
            onClose = { tools.showTapSync = false },
        )
    }
    if (tools.showShare) {
        LyricsShareSheet(
            song = song,
            lines = ready.lyrics.lines.filter { !it.isGap }.map { it.text },
            onDismiss = { tools.showShare = false },
        )
    }
}
