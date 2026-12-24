// Adapted from Mochy Music (https://github.com/realidkroo/Mochy-Music), GPL-3.0.

package com.nuvio.app.music

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.music.audio.MusicBitPerfectUsb
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.music.engine.data.model.durationMillis
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * Editor for one Mix It transition between [fromSong] and [toSong]. The caller owns persistence:
 * [onSave] receives the finished transition, [onCancel] closes the editor without changes.
 *
 * The page reads top to bottom: the two songs, a drawing of how the mix will go, presets and
 * effects, then the length, beat matching, bass swap and where the mix starts. Each setting sits in
 * a flat charcoal group; the three buttons at the end are 50 dp pills.
 */
@Composable
internal fun MusicMixItEditor(
    fromSong: Song,
    toSong: Song,
    initial: MusicMixItTransition,
    outDurationMs: Long,
    host: MusicMixItHost,
    onSave: (MusicMixItTransition) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    /** Cards shown under the intro line, inside the scrolling page (a saved-mix note, a warning). */
    header: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val outTiming = rememberMixItTiming(host, fromSong)
    val inTiming = rememberMixItTiming(host, toSong)
    var draft by remember(initial) { mutableStateOf(initial) }

    val beatMs = outTiming?.beatMs ?: 500.0
    val beatCount = (draft.durationMs / beatMs).roundToInt().coerceAtLeast(1)
    val summary = MusicMixItPlanner.describeTempoMatch(
        outTiming = outTiming,
        inTiming = inTiming,
        mode = draft.beatMatchMode,
        customSpeedRatio = draft.customSpeedRatio,
    )
    val isCurrentSong = host.currentSong()?.videoId == fromSong.videoId
    val lengthText = MusicMixItPlanner.formatDuration(draft.durationMs)
    val fromLabel = stringResource(Res.string.music_pg_mix_from)
    val intoLabel = stringResource(Res.string.music_pg_mix_into)

    Column(
        modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp),
    ) {
        PgTitle(stringResource(Res.string.music_mixit_title))
        Spacer(Modifier.height(2.dp))
        Text(
            text = stringResource(Res.string.music_mixit_detail),
            color = MusicPalette.textSecondary,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        )

        if (header != null) {
            Spacer(Modifier.height(12.dp))
            header()
        }

        Spacer(Modifier.height(16.dp))
        PgGroup {
            MixItSongRow(song = fromSong, tag = fromLabel, divider = false)
            MixItSongRow(song = toSong, tag = intoLabel, divider = true)
        }

        Spacer(Modifier.height(12.dp))
        PgStateCard(
            title = stringResource(Res.string.music_pg_mix_preview_title),
            body = stringResource(Res.string.music_pg_mix_preview_body, lengthText),
        ) {
            MixItPreview(
                swapFrac = if (draft.bassSwap) draft.swapFrac else null,
                description = stringResource(Res.string.music_pg_mix_preview_description, lengthText),
            )
        }

        PgSectionLabel(stringResource(Res.string.music_mixit_presets))
        MixItChipRow {
            MusicMixItPreset.entries.forEach { preset ->
                PgChip(
                    label = stringResource(presetTitleRes(preset)),
                    selected = draft.presetName == preset.title,
                    onClick = { draft = preset.applyTo(draft, beatMs) },
                )
            }
        }

        PgSectionLabel(stringResource(Res.string.music_mixit_out_effect))
        MixItChipRow {
            MusicMixItEffect.outgoingOptions.forEach { effect ->
                PgChip(
                    label = stringResource(effectLabelRes(effect)),
                    selected = draft.outEffect == effect,
                    onClick = { draft = draft.copy(outEffect = effect, presetName = null) },
                )
            }
        }

        PgSectionLabel(stringResource(Res.string.music_mixit_in_effect))
        MixItChipRow {
            MusicMixItEffect.incomingOptions.forEach { effect ->
                PgChip(
                    label = stringResource(effectLabelRes(effect)),
                    selected = draft.inEffect == effect,
                    onClick = { draft = draft.copy(inEffect = effect, presetName = null) },
                )
            }
        }

        PgSectionLabel(stringResource(Res.string.music_mixit_length))
        PgGroup {
            PgRow(
                title = stringResource(Res.string.music_mixit_length_value, beatCount, lengthText),
                icon = Icons.Default.Timer,
                trailing = {
                    PgCircleButton(
                        icon = Icons.Default.Remove,
                        label = stringResource(Res.string.music_mixit_shorter),
                        onClick = {
                            val beats = (beatCount - 1).coerceAtLeast(1)
                            draft = draft.copy(durationMs = mixItDurationFor(beats, beatMs), presetName = null)
                        },
                    )
                    PgCircleButton(
                        icon = Icons.Default.Add,
                        label = stringResource(Res.string.music_mixit_longer),
                        onClick = {
                            val beats = beatCount + 1
                            draft = draft.copy(durationMs = mixItDurationFor(beats, beatMs), presetName = null)
                        },
                    )
                },
            )
        }

        PgSectionLabel(stringResource(Res.string.music_mixit_beat_matching))
        MixItChipRow {
            MusicMixItBeatMatchMode.entries.forEach { mode ->
                PgChip(
                    label = stringResource(beatMatchLabelRes(mode)),
                    selected = draft.beatMatchMode == mode,
                    onClick = { draft = draft.copy(beatMatchMode = mode, presetName = null) },
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = tempoLine(summary, draft),
            color = MusicPalette.textSecondary,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            modifier = Modifier.padding(horizontal = 2.dp),
        )

        PgSectionLabel(stringResource(Res.string.music_mixit_bass_swap))
        PgGroup {
            PgRow(
                title = stringResource(Res.string.music_mixit_bass_swap),
                subtitle = stringResource(Res.string.music_mixit_bass_swap_detail),
                icon = Icons.Default.Tune,
                modifier = Modifier.toggleable(
                    value = draft.bassSwap,
                    role = Role.Switch,
                    onValueChange = { draft = draft.copy(bassSwap = it, presetName = null) },
                ),
                trailing = {
                    // The whole row is the switch for a screen reader, so the inner switch is not read twice.
                    Switch(
                        checked = draft.bassSwap,
                        onCheckedChange = null,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = MusicPalette.background,
                            checkedTrackColor = MusicPalette.accent,
                            uncheckedThumbColor = MusicPalette.textSecondary,
                            uncheckedTrackColor = MusicPalette.surfaceFocused,
                            uncheckedBorderColor = Color.Transparent,
                        ),
                        modifier = Modifier.clearAndSetSemantics { },
                    )
                },
            )
            if (draft.bassSwap) {
                val swapLabel = stringResource(Res.string.music_mixit_swap_point)
                Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = swapLabel,
                            color = MusicPalette.textSecondary,
                            fontSize = 14.sp,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "${(draft.swapFrac * 100f).roundToInt()}%",
                            color = MusicPalette.text,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Slider(
                        value = draft.swapFrac,
                        onValueChange = { draft = draft.copy(swapFrac = it, presetName = null) },
                        valueRange = 0.1f..0.95f,
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = MusicPalette.accent,
                            inactiveTrackColor = Color.White.copy(alpha = 0.18f),
                        ),
                        modifier = Modifier
                            .heightIn(min = 44.dp)
                            .semantics { contentDescription = swapLabel },
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        PgGroup {
            PgRow(
                title = stringResource(Res.string.music_mixit_out_start, formatMusicTime(draft.outStartMs)),
                icon = Icons.Default.GraphicEq,
                extra = {
                    if (isCurrentSong) {
                        Spacer(Modifier.height(8.dp))
                        PgPill(
                            label = stringResource(Res.string.music_mixit_start_here),
                            onClick = {
                                draft = draft.copy(outStartMs = host.positionMs().coerceAtLeast(0L), presetName = null)
                            },
                        )
                    }
                },
            )
        }

        Spacer(Modifier.height(20.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PgPill(
                label = stringResource(Res.string.music_mixit_reset),
                onClick = { draft = initial },
                modifier = Modifier.weight(1f).heightIn(min = 50.dp),
            )
            PgPill(
                label = stringResource(Res.string.music_mixit_cancel),
                onClick = onCancel,
                modifier = Modifier.weight(1f).heightIn(min = 50.dp),
            )
            PgPill(
                label = stringResource(Res.string.music_mixit_save),
                main = true,
                onClick = { onSave(draft) },
                modifier = Modifier.weight(1f).heightIn(min = 50.dp),
            )
        }
    }
}

// Clamps a beat count to the window limits, so stepping never produces an out-of-range length.
private fun mixItDurationFor(beats: Int, beatMs: Double): Long =
    (beats * beatMs).toLong().coerceIn(MusicMixItLimits.MinDurationMs, MusicMixItLimits.MaxDurationMs)

/** One of the two songs in the pair, with a small From or Into tag at the end. */
@Composable
private fun MixItSongRow(song: Song, tag: String, divider: Boolean) {
    PgRow(
        title = song.title,
        subtitle = song.artist.withoutMusicServiceBrand().withoutChannelHandles(),
        subtitleLines = 1,
        leading = {
            MusicArtwork(
                url = song.thumbnailUrl,
                modifier = Modifier.size(46.dp),
                cornerRadius = 12.dp,
                iconSize = 20.dp,
            )
        },
        divider = divider,
        dividerStart = 76.dp,
        trailing = {
            Text(
                text = tag,
                color = MusicPalette.textMuted,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            )
        },
    )
}

/** A row of chips that scrolls sideways when there are too many to fit. */
@Composable
private fun MixItChipRow(content: @Composable () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        content()
    }
}

/**
 * A drawing of the transition: the first song's level falls while the next one's rises, with a
 * dashed line where the bass changes hands. It shows the shape only; it makes no sound.
 */
@Composable
private fun MixItPreview(swapFrac: Float?, description: String) {
    val accent = MusicPalette.accent
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(76.dp)
            .clip(RoundedCornerShape(musicCorner(16.dp)))
            .background(PgTileFill)
            .semantics { contentDescription = description }
    ) {
        val pad = 14.dp.toPx()
        val width = size.width - pad * 2f
        val top = pad
        val bottom = size.height - pad
        val stroke = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
        val outgoing = Path().apply {
            moveTo(pad, top)
            cubicTo(pad + width * 0.5f, top, pad + width * 0.5f, bottom, pad + width, bottom)
        }
        val incoming = Path().apply {
            moveTo(pad, bottom)
            cubicTo(pad + width * 0.5f, bottom, pad + width * 0.5f, top, pad + width, top)
        }
        drawPath(outgoing, Color.White.copy(alpha = 0.75f), style = stroke)
        drawPath(incoming, accent, style = stroke)
        if (swapFrac != null) {
            val x = pad + width * swapFrac.coerceIn(0f, 1f)
            drawLine(
                color = Color.White.copy(alpha = 0.4f),
                start = Offset(x, top),
                end = Offset(x, bottom),
                strokeWidth = 1.5.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)),
            )
        }
    }
}

@Composable
private fun tempoLine(summary: MusicMixItTempoSummary, draft: MusicMixItTransition): String {
    val hasCustomSpeed = draft.customSpeedRatio in 0.75f..1.30f && kotlin.math.abs(draft.customSpeedRatio - 1f) > 0.002f
    return when (summary.direction) {
        MusicMixItTempoDirection.NATURAL_LOCK ->
            stringResource(Res.string.music_mixit_tempo_natural, (summary.outBpm ?: 120f).roundToInt())
        MusicMixItTempoDirection.SONG2_TO_SONG1 ->
            if (hasCustomSpeed) {
                stringResource(Res.string.music_mixit_tempo_custom, (draft.customSpeedRatio * 100f).roundToInt())
            } else {
                stringResource(Res.string.music_mixit_tempo_matched_out, (summary.syncedBpm ?: 0f).roundToInt())
            }
        MusicMixItTempoDirection.SONG1_TO_SONG2 ->
            stringResource(Res.string.music_mixit_tempo_matched_in, (summary.syncedBpm ?: 0f).roundToInt())
        MusicMixItTempoDirection.GAP -> stringResource(Res.string.music_mixit_tempo_gap)
        MusicMixItTempoDirection.NONE ->
            if (draft.beatMatchMode == MusicMixItBeatMatchMode.OFF) {
                stringResource(Res.string.music_mixit_tempo_off)
            } else {
                stringResource(Res.string.music_mixit_tempo_unknown)
            }
    }
}

private fun presetTitleRes(preset: MusicMixItPreset): StringResource = when (preset) {
    MusicMixItPreset.SMOOTH_BLEND -> Res.string.music_mixit_preset_smooth_blend
    MusicMixItPreset.CLUB_BASS_SWAP -> Res.string.music_mixit_preset_club_bass_swap
    MusicMixItPreset.ECHO_DROP -> Res.string.music_mixit_preset_echo_drop
    MusicMixItPreset.FILTER_RIDE -> Res.string.music_mixit_preset_filter_ride
    MusicMixItPreset.DREAMY_REVERB -> Res.string.music_mixit_preset_dreamy_reverb
    MusicMixItPreset.VINYL_BACKSPIN -> Res.string.music_mixit_preset_vinyl_backspin
    MusicMixItPreset.TAPE_STOP_DROP -> Res.string.music_mixit_preset_tape_stop
    MusicMixItPreset.HYPE_LOOP_ROLL -> Res.string.music_mixit_preset_hype_loop_roll
    MusicMixItPreset.LOFI_MELT -> Res.string.music_mixit_preset_lofi_melt
    MusicMixItPreset.SPATIAL_ORBIT -> Res.string.music_mixit_preset_spatial_orbit
}

private fun effectLabelRes(effect: MusicMixItEffect): StringResource = when (effect) {
    MusicMixItEffect.NONE -> Res.string.music_mixit_effect_none
    MusicMixItEffect.CROSSFADE -> Res.string.music_mixit_effect_crossfade
    MusicMixItEffect.ECHO -> Res.string.music_mixit_effect_echo
    MusicMixItEffect.DUB_ECHO -> Res.string.music_mixit_effect_dub_echo
    MusicMixItEffect.REVERB -> Res.string.music_mixit_effect_reverb
    MusicMixItEffect.LOW_PASS -> Res.string.music_mixit_effect_low_pass
    MusicMixItEffect.HIGH_PASS -> Res.string.music_mixit_effect_high_pass
    MusicMixItEffect.BACKSPIN -> Res.string.music_mixit_effect_backspin
    MusicMixItEffect.TAPE_STOP -> Res.string.music_mixit_effect_tape_stop
    MusicMixItEffect.LOOP_ROLL -> Res.string.music_mixit_effect_loop_roll
    MusicMixItEffect.STUTTER_GATE -> Res.string.music_mixit_effect_stutter_gate
    MusicMixItEffect.RISER -> Res.string.music_mixit_effect_riser
    MusicMixItEffect.PHASER -> Res.string.music_mixit_effect_phaser
    MusicMixItEffect.LOFI_MELT -> Res.string.music_mixit_effect_lofi_melt
    MusicMixItEffect.ORBIT -> Res.string.music_mixit_effect_orbit
    MusicMixItEffect.DAMPEN -> Res.string.music_mixit_effect_dampen
}

private fun beatMatchLabelRes(mode: MusicMixItBeatMatchMode): StringResource = when (mode) {
    MusicMixItBeatMatchMode.AUTO -> Res.string.music_mixit_beatmatch_auto
    MusicMixItBeatMatchMode.MATCH_OUT -> Res.string.music_mixit_beatmatch_match_out
    MusicMixItBeatMatchMode.MATCH_IN -> Res.string.music_mixit_beatmatch_match_in
    MusicMixItBeatMatchMode.OFF -> Res.string.music_mixit_beatmatch_off
}

/**
 * Polls the host for a song's tempo data until it arrives. Crossmix reads a song in the background, so
 * the first answer is often null; the editor shows the tempo line as soon as the data is there.
 */
@Composable
private fun rememberMixItTiming(host: MusicMixItHost, song: Song): MusicMixItTrackTiming? {
    val first = remember(song.videoId) { host.timingFor(song) }
    val timing by produceState(first, song.videoId) {
        var tries = 0
        while (value == null && tries < 90) {
            delay(2_000L)
            tries++
            value = host.timingFor(song)
        }
    }
    return timing
}

/** The two songs a Mix It page was opened for, and how long the first one runs. */
private data class MixItPair(val from: Song, val to: Song, val outDurationMs: Long)

/** The playing song and the one after it, the way the player will move on; null when there is no pair. */
private fun openMixItPair(): MixItPair? {
    val state = MusicPlayer.state.value
    val from = state.queue.getOrNull(state.index) ?: return null
    val to = mixItNextSong(state.queue, state.index, state.repeatMode) ?: return null
    if (to.videoId == from.videoId) return null
    val duration = state.durationMs.takeIf { it > 0L && state.song?.videoId == from.videoId }
        ?: from.durationMillis()
    return MixItPair(from, to, duration)
}

private fun mixItBlockedRes(availability: MusicMixItAvailability): StringResource? = when (availability) {
    MusicMixItAvailability.AVAILABLE -> null
    MusicMixItAvailability.USB_DIRECT -> Res.string.music_mixit_entry_blocked_usb
    MusicMixItAvailability.TRANSITIONS_OFF -> Res.string.music_mixit_entry_blocked_off
    MusicMixItAvailability.NEEDS_PRELOAD -> Res.string.music_mixit_entry_blocked_preload
}

/**
 * The full-screen Mix it page: the editor for the song that is playing and the one queued after it.
 * A mix already saved for the pair opens as the starting point; Save keeps the new one, and Remove saved
 * mix deletes it. Both close the page through [onDismiss], as does Back and Cancel. The pair is fixed when
 * the page opens, so a song ending while the page is open does not swap what is being edited.
 */
@Composable
internal fun MusicMixItEntry(onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    remember { MusicMixItStore.init(context) }
    val host = remember { MusicMixItHostImpl() }
    val pair = remember { openMixItPair() }
    val hasCurrent = remember { host.currentSong() != null }
    BackHandler(onBack = onDismiss)

    Box(
        modifier
            .fillMaxSize()
            .background(MusicPalette.background)
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PgCircleButton(
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    label = stringResource(Res.string.action_back),
                    onClick = onDismiss,
                )
            }
            if (pair == null) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                ) {
                    PgTitle(stringResource(Res.string.music_mixit_title))
                    Spacer(Modifier.height(16.dp))
                    PgStateCard(
                        title = stringResource(
                            if (hasCurrent) Res.string.music_mixit_entry_no_next_title
                            else Res.string.music_mixit_entry_idle_title
                        ),
                        body = stringResource(
                            if (hasCurrent) Res.string.music_mixit_entry_no_next_body
                            else Res.string.music_mixit_entry_idle_body
                        ),
                    )
                }
            } else {
                MixItEntryEditor(pair = pair, host = host, onDismiss = onDismiss, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun MixItEntryEditor(
    pair: MixItPair,
    host: MusicMixItHost,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val fromId = pair.from.videoId
    val toId = pair.to.videoId
    val revision by MusicMixItStore.revision.collectAsState()
    val saved = remember(revision, fromId, toId) { MusicMixItStore.hasMix(fromId, toId) }
    val initial = remember(pair) {
        MusicMixItStore.get(fromId, toId)
            ?: MusicMixItPlanner.defaultDraft(fromId, toId, pair.outDurationMs, host.timingFor(pair.to))
    }
    val mode by MusicSettings.transitionMode.collectAsState()
    val preloadNext by MusicSettings.preloadNext.collectAsState()
    val usbPreferred by MusicSettings.bitPerfectUsb.collectAsState()
    val usbState by MusicBitPerfectUsb.state.collectAsState()
    val availability = mixItAvailability(
        mode = mode,
        preloadNext = preloadNext,
        usbDirect = usbPreferred || usbState.active || usbState.bitPerfect,
    )

    MusicMixItEditor(
        fromSong = pair.from,
        toSong = pair.to,
        initial = initial,
        outDurationMs = pair.outDurationMs,
        host = host,
        onSave = { transition ->
            MusicMixItStore.save(transition.copy(fromSongId = fromId, toSongId = toId))
            onDismiss()
        },
        onCancel = onDismiss,
        modifier = modifier,
        header = {
            mixItBlockedRes(availability)?.let { blocked ->
                PgStateCard(title = stringResource(blocked), tone = PgTone.Warn, live = true)
                Spacer(Modifier.height(12.dp))
            }
            if (saved) {
                PgStateCard(
                    title = stringResource(Res.string.music_mixit_entry_saved_title),
                    body = stringResource(Res.string.music_mixit_entry_saved_body),
                ) {
                    PgPill(
                        label = stringResource(Res.string.music_mixit_entry_remove),
                        destructive = true,
                        onClick = {
                            MusicMixItStore.remove(fromId, toId)
                            onDismiss()
                        },
                        modifier = Modifier.heightIn(min = 50.dp),
                    )
                }
            }
        },
    )
}
