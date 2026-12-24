package com.nuvio.app.music

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

/**
 * The content of the Lyrics timing sheet: the offset in use with -100 and +100, where it came from, a
 * progress bar while Auto sync listens, and Reset and Auto sync buttons. The nudge and reset buttons are
 * disabled while it listens.
 *
 * Stateless: the caller keeps the offsets in [MusicLyricsOffsetStore] and runs [MusicLyricsAutoSync].
 * [tone] colours the status dot, the progress bar and the Auto sync button with the song's colour.
 */
@Composable
internal fun LyricsOffsetControl(
    offsets: MusicLyricsOffsetStore.Offsets,
    autoRunning: Boolean,
    autoProgress: Float,
    autoOutcome: MusicLyricsAutoSync.Outcome?,
    onNudge: (deltaMs: Int) -> Unit,
    onReset: () -> Unit,
    onAuto: () -> Unit,
    modifier: Modifier = Modifier,
    tone: NowPlayingTone? = null,
) {
    val signed = signedOffsetText(offsets.effectiveMs)
    val step = MusicLyricsOffsetStore.StepMs
    val dot = tone?.dot ?: MusicPalette.accent
    val fill = tone?.accent ?: MusicPalette.accent
    val litPill = tone?.pill ?: MusicPalette.accent

    Column(modifier.fillMaxWidth()) {
        NpSheetHeader(
            title = stringResource(Res.string.music_lyrics_offset_label),
            subtitle = stringResource(Res.string.music_np_timing_subtitle)
        )
        // the value at the left, the two nudge buttons at the right
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 18.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = buildAnnotatedString {
                    withStyle(
                        SpanStyle(
                            fontSize = 40.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFeatureSettings = "tnum",
                            letterSpacing = (-1.6).sp
                        )
                    ) { append(signed) }
                    withStyle(
                        SpanStyle(
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White.copy(alpha = 0.55f)
                        )
                    ) { append(" ms") }
                },
                color = Color.White,
                fontFamily = MusicDisplay
            )
            Row(
                Modifier.alpha(if (autoRunning) 0.4f else 1f),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                NudgeButton(label = "-$step", enabled = !autoRunning) { onNudge(-step) }
                NudgeButton(label = "+$step", enabled = !autoRunning) { onNudge(step) }
            }
        }
        // where the offset came from, or how far listening has got
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dot)
            )
            Text(
                text = status(offsets, autoRunning, autoProgress, autoOutcome),
                color = Color.White.copy(alpha = 0.75f),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        if (autoRunning) {
            Box(
                Modifier
                    .padding(top = 14.dp, bottom = 8.dp)
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Color.White.copy(alpha = 0.18f))
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(autoProgress.coerceIn(0f, 1f))
                        .height(6.dp)
                        .background(fill)
                )
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            NpPill(
                label = stringResource(Res.string.music_lyrics_offset_reset),
                modifier = Modifier.weight(1f),
                height = 50.dp,
                enabled = !autoRunning && offsets.hasAny(),
                onClick = onReset
            )
            NpPill(
                label = stringResource(Res.string.music_np_timing_auto),
                modifier = Modifier.weight(1f),
                icon = NpIcons.Wave,
                height = 50.dp,
                background = litPill,
                contentColor = NpColors.OnAccent,
                enabled = !autoRunning,
                onClick = onAuto
            )
        }
        Text(
            text = stringResource(Res.string.music_np_timing_note),
            color = Color.White.copy(alpha = 0.58f),
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp)
        )
    }
}

/**
 * The Lyrics timing sheet: [LyricsOffsetControl] in the shared sheet frame. Opens from the lyrics page's
 * Timing pill.
 */
@Composable
internal fun MusicLyricsTimingSheet(
    offsets: MusicLyricsOffsetStore.Offsets,
    autoRunning: Boolean,
    autoProgress: Float,
    autoOutcome: MusicLyricsAutoSync.Outcome?,
    onNudge: (deltaMs: Int) -> Unit,
    onReset: () -> Unit,
    onAuto: () -> Unit,
    onDismiss: () -> Unit,
    tone: NowPlayingTone? = null,
) {
    NpSheetHost(onDismiss = onDismiss) {
        LyricsOffsetControl(
            offsets = offsets,
            autoRunning = autoRunning,
            autoProgress = autoProgress,
            autoOutcome = autoOutcome,
            onNudge = onNudge,
            onReset = onReset,
            onAuto = onAuto,
            tone = tone
        )
    }
}

/** One of the two 62 by 48 dp nudge buttons. */
@Composable
private fun NudgeButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(musicCorner(16.dp))
    Box(
        Modifier
            .size(width = 62.dp, height = 48.dp)
            .npPress(shape, onClick, enabled = enabled)
            .clip(shape)
            .background(NpColors.Pill),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = Color.White,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

private fun MusicLyricsOffsetStore.Offsets.hasAny(): Boolean = automaticMs != null || manualMs != null

@Composable
private fun status(
    offsets: MusicLyricsOffsetStore.Offsets,
    autoRunning: Boolean,
    autoProgress: Float,
    autoOutcome: MusicLyricsAutoSync.Outcome?,
): String = when {
    autoRunning -> stringResource(
        Res.string.music_lyrics_offset_auto_listening,
        (autoProgress.coerceIn(0f, 1f) * 100).roundToInt(),
    )
    autoOutcome != null -> outcomeMessage(autoOutcome)
    offsets.isManual -> stringResource(Res.string.music_lyrics_offset_source_manual)
    offsets.automaticMs != null -> stringResource(Res.string.music_lyrics_offset_source_automatic)
    else -> stringResource(Res.string.music_lyrics_offset_source_none)
}

@Composable
private fun outcomeMessage(outcome: MusicLyricsAutoSync.Outcome): String = when (outcome) {
    is MusicLyricsAutoSync.Outcome.Estimated ->
        if (outcome.sure) {
            stringResource(Res.string.music_lyrics_offset_auto_synced)
        } else {
            stringResource(Res.string.music_lyrics_offset_auto_unsure)
        }
    MusicLyricsAutoSync.Outcome.NoAudio -> stringResource(Res.string.music_lyrics_offset_auto_no_audio)
    MusicLyricsAutoSync.Outcome.TooLittleAudio -> stringResource(Res.string.music_lyrics_offset_auto_too_little)
    MusicLyricsAutoSync.Outcome.NoMatch -> stringResource(Res.string.music_lyrics_offset_auto_no_match)
    MusicLyricsAutoSync.Outcome.Failed -> stringResource(Res.string.music_lyrics_offset_auto_failed)
}
