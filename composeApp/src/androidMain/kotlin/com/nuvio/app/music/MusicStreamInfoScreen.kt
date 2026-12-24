package com.nuvio.app.music

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.StateFlow
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/**
 * Stream Info for the song playing now: the signal path from provider to speaker, with
 * "Try another source" at the end.
 *
 * The screen takes a ready [MusicStreamInfo] (build it with [buildMusicStreamInfo]) and callbacks,
 * so it does not depend on how the resolver is wired. [providerIds] are the sources the caller
 * can switch to; [onForceProvider] receives the one the user picks.
 *
 * [peakLevels] is optional. When it is null the Levels section is not shown. A player hook
 * that emits per-channel peaks can pass its flow here; the player does not produce peaks today, so
 * the Now Playing page leaves it null. [onCheckPath] adds a "Check path" button to the header, which
 * asks the player to read the stream's format again.
 */
@Composable
internal fun MusicStreamInfoScreen(
    info: MusicStreamInfo,
    onClose: () -> Unit,
    providerIds: List<String> = emptyList(),
    activeProviderId: String? = null,
    providerLabel: (String) -> String = { it },
    onForceProvider: (providerId: String) -> Unit = {},
    peakLevels: StateFlow<MusicPeakLevels?>? = null,
    onCheckPath: (() -> Unit)? = null,
    sourceNote: String? = null,
    sourceStatuses: Map<String, SourceStatus> = emptyMap(),
) {
    SrcSheet(
        title = stringResource(Res.string.music_stream_info_title),
        subtitle = stringResource(Res.string.music_stream_info_subtitle),
        onDismiss = onClose,
        maxHeightFraction = 0.6f,
    ) {
        if (!info.playing) {
            MusicStateCard(
                icon = Icons.Filled.MusicNote,
                title = stringResource(Res.string.music_stream_info_nothing_playing),
                body = stringResource(Res.string.music_states_nothing_playing_body),
            )
        } else Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (providerIds.isNotEmpty()) {
                StreamInfoSection(stringResource(Res.string.music_source_sheet_title)) {
                    Text(
                        text = stringResource(Res.string.music_stream_info_try_detail),
                        color = MusicPalette.textMuted,
                        fontSize = 11.5.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                    MusicSourceChoices(
                        providerIds = providerIds,
                        activeProviderId = activeProviderId,
                        providerLabel = providerLabel,
                        onPick = onForceProvider,
                        note = sourceNote,
                        statuses = sourceStatuses,
                    )
                }
            }

            StreamInfoSection(stringResource(Res.string.music_stream_info_section_source)) {
                StreamInfoRow(
                    stringResource(Res.string.music_stream_info_provider),
                    info.providerName ?: stringResource(Res.string.music_stream_info_this_device),
                )
                if (info.providerName != null) {
                    StreamInfoRow(
                        stringResource(Res.string.music_stream_info_host),
                        when {
                            info.servedLocally -> stringResource(Res.string.music_stream_info_host_local)
                            info.streamHost != null -> info.streamHost
                            else -> stringResource(Res.string.music_stream_info_not_reported)
                        },
                    )
                }
            }

            StreamInfoSection(stringResource(Res.string.music_stream_info_section_stream)) {
                StreamInfoRow(
                    stringResource(Res.string.music_stream_info_container),
                    info.container?.let { containerLabel(it) } ?: notReported(),
                )
                StreamInfoRow(
                    stringResource(Res.string.music_stream_info_codec),
                    info.codec ?: notReported(),
                )
                StreamInfoRow(
                    stringResource(Res.string.music_stream_info_lossless),
                    info.lossless?.let { yesNo(it) } ?: notReported(),
                    highlight = info.lossless == true,
                )
                StreamInfoRow(
                    stringResource(Res.string.music_stream_info_bitrate),
                    info.bitrateKbps?.let { stringResource(Res.string.music_stream_info_bitrate_value, it) }
                        ?: notReported(),
                )
                StreamInfoRow(
                    stringResource(Res.string.music_stream_info_sample_rate),
                    info.sampleRateHz?.let { stringResource(Res.string.music_stream_info_sample_rate_value, formatKhz(it)) }
                        ?: notReported(),
                )
                StreamInfoRow(
                    stringResource(Res.string.music_stream_info_bit_depth),
                    info.bitDepth?.let { stringResource(Res.string.music_stream_info_bit_depth_value, it) }
                        ?: notReported(),
                )
                StreamInfoRow(
                    stringResource(Res.string.music_stream_info_channels),
                    info.channelCount?.let { channelLabel(it) } ?: notReported(),
                )
            }

            StreamInfoSection(stringResource(Res.string.music_stream_info_section_processing)) {
                StreamInfoRow(
                    stringResource(Res.string.music_stream_info_quality_cap),
                    info.qualityCapKbps?.let { stringResource(Res.string.music_stream_info_quality_cap_value, it) }
                        ?: stringResource(Res.string.music_stream_info_quality_cap_none),
                )
                StreamInfoRow(
                    stringResource(Res.string.music_stream_info_replay_gain),
                    stringResource(Res.string.music_stream_info_replay_gain_none),
                )
                StreamInfoRow(
                    stringResource(Res.string.music_stream_info_equalizer),
                    equalizerLabel(info),
                )
                StreamInfoRow(
                    stringResource(Res.string.music_stream_info_crossfade),
                    if (info.crossfadeSeconds <= 0) stringResource(Res.string.music_stream_info_off)
                    else stringResource(Res.string.music_stream_info_crossfade_value, info.crossfadeSeconds),
                )
                StreamInfoRow(
                    stringResource(Res.string.music_stream_info_skip_silence),
                    onOff(info.skipSilence),
                )
                StreamInfoRow(
                    stringResource(Res.string.music_stream_info_speed),
                    stringResource(Res.string.music_stream_info_speed_value, speedText(info.playbackSpeed)),
                )
                StreamInfoRow(
                    stringResource(Res.string.music_stream_info_system_volume),
                    info.systemVolumePercent?.let { stringResource(Res.string.music_stream_info_system_volume_value, it) }
                        ?: notReported(),
                )
            }

            StreamInfoSection(stringResource(Res.string.music_stream_info_section_output)) {
                StreamInfoRow(
                    stringResource(Res.string.music_stream_info_bit_perfect),
                    yesNo(info.bitPerfect),
                    highlight = info.bitPerfect,
                )
                StreamInfoRow(
                    stringResource(Res.string.music_stream_info_usb_exclusive),
                    yesNo(info.usbExclusive),
                    highlight = info.usbExclusive,
                )
                info.usbDeviceName?.let {
                    StreamInfoRow(stringResource(Res.string.music_stream_info_usb_dac), it)
                }
                StreamInfoRow(
                    stringResource(Res.string.music_stream_info_device),
                    info.outputName ?: stringResource(Res.string.music_stream_info_no_output),
                )
                StreamInfoRow(
                    stringResource(Res.string.music_stream_info_output_type),
                    info.outputType?.let { outputTypeLabel(it) } ?: notReported(),
                )
                StreamInfoRow(
                    stringResource(Res.string.music_stream_info_device_rate),
                    info.deviceSampleRateHz?.let { stringResource(Res.string.music_stream_info_sample_rate_value, formatKhz(it)) }
                        ?: notReported(),
                )
                StreamInfoRow(
                    stringResource(Res.string.music_stream_info_buffer),
                    info.outputBufferMs?.let { stringResource(Res.string.music_stream_info_buffer_value, it) }
                        ?: notReported(),
                )
                StreamInfoRow(
                    stringResource(Res.string.music_stream_info_lossless_capable),
                    yesNo(info.losslessOutputCapable),
                )
            }

            if (peakLevels != null) {
                StreamInfoSection(stringResource(Res.string.music_stream_info_section_levels)) {
                    LevelMeters(peakLevels)
                }
            }

            if (onCheckPath != null) {
                Box(Modifier.fillMaxWidth().padding(top = 14.dp), contentAlignment = Alignment.Center) {
                    Box(
                        Modifier
                            .heightIn(min = 44.dp)
                            .clip(RoundedCornerShape(musicCorner(22.dp)))
                            .background(MusicPalette.surfaceRaised)
                            .clickable(role = Role.Button, onClick = onCheckPath)
                            .padding(horizontal = 18.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(Res.string.music_signal_path_refresh),
                            color = MusicPalette.accent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
    }
}

/** The sources a song can be played from, one row each, the one playing now marked. Used by Stream Info and by the quality badge's card. */
@Composable
internal fun MusicSourceChoices(
    providerIds: List<String>,
    activeProviderId: String?,
    providerLabel: (String) -> String,
    onPick: (String) -> Unit,
    note: String? = null,
    statuses: Map<String, SourceStatus> = emptyMap(),
) {
    Column(Modifier.fillMaxWidth()) {
        providerIds.forEach { id ->
            val isActive = id == activeProviderId
            ProviderRow(
                label = providerLabel(id),
                isActive = isActive,
                onClick = { if (!isActive) onPick(id) },
                status = statuses[id],
            )
        }
        if (note != null) {
            Text(
                text = note,
                color = MusicPalette.textMuted,
                fontSize = 11.5.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
        }
    }
}

/**
 * What to tell the listener when the source they picked had nothing for the song [videoId]; null when it did, or
 * when nothing is wrong.
 */
@Composable
internal fun sourceMissNote(videoId: String?): String? {
    val miss by MusicStreamResolver.missed.collectAsState()
    val found = miss?.takeIf { it.videoId == videoId } ?: return null
    val switchedTo = found.fallbackLabel
    val line = when {
        switchedTo != null -> stringResource(Res.string.music_source_switched, found.label, switchedTo)
        found.lossless -> stringResource(Res.string.music_source_missed_lossless, found.label)
        else -> stringResource(Res.string.music_source_missed, found.label)
    }
    val note = stringResource(
        if (switchedTo != null) Res.string.music_source_stays_note else Res.string.music_source_missed_note,
        found.label,
    )
    return "$line. $note"
}

@Composable
private fun StreamInfoSection(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Text(
            text = title.uppercase(),
            color = MusicPalette.textMuted,
            fontSize = 12.sp,
            letterSpacing = 1.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 6.dp, top = 16.dp, bottom = 8.dp)
        )
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(musicCorner(24.dp)))
                .background(MusicPalette.surface)
                .padding(vertical = 6.dp)
        ) {
            content()
        }
    }
}

@Composable
private fun StreamInfoRow(label: String, value: String, highlight: Boolean = false) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = label,
            color = MusicPalette.textSecondary,
            fontSize = 14.sp,
            modifier = Modifier.weight(0.42f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = value,
            color = if (highlight) MusicPalette.accentTeal else MusicPalette.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(0.58f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ProviderRow(
    label: String,
    isActive: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    status: SourceStatus? = null,
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .padding(horizontal = 10.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(musicCorner(16.dp)))
            .background(
                when {
                    focused -> MusicPalette.surfaceFocused
                    else -> Color.Transparent
                }
            )
            .border(
                width = if (focused) 2.dp else 0.dp,
                color = if (focused) MusicPalette.text else Color.Transparent,
                shape = RoundedCornerShape(musicCorner(16.dp))
            )
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && (event.key == Key.DirectionCenter || event.key == Key.Enter)) {
                    if (!isActive) onClick()
                    true
                } else {
                    false
                }
            }
            .clickable(enabled = !isActive, onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = label,
                color = if (isActive) MusicPalette.textMuted else MusicPalette.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (status != null) {
                Text(
                    text = stringResource(
                        when (status) {
                            SourceStatus.CHECKING -> Res.string.music_source_status_checking
                            SourceStatus.AVAILABLE -> Res.string.music_source_status_available
                            SourceStatus.MISSING -> Res.string.music_source_status_missing
                        }
                    ),
                    color = if (status == SourceStatus.AVAILABLE) MusicPalette.accent else MusicPalette.textMuted,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (isActive) {
            Text(
                text = stringResource(Res.string.music_stream_info_try_current),
                color = MusicPalette.textMuted,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
        } else {
            Box(
                Modifier
                    .heightIn(min = 36.dp)
                    .clip(RoundedCornerShape(50))
                    .background(MusicPalette.surfaceRaised)
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(Res.string.music_stream_info_try_action),
                    color = MusicPalette.accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
private fun LevelMeters(peakLevels: StateFlow<MusicPeakLevels?>) {
    val levels by peakLevels.collectAsState()
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        LevelBar(
            label = stringResource(Res.string.music_stream_info_level_left),
            peak = levels?.left ?: 0f,
        )
        Spacer(Modifier.height(8.dp))
        LevelBar(
            label = stringResource(Res.string.music_stream_info_level_right),
            peak = levels?.right ?: 0f,
        )
    }
}

@Composable
private fun LevelBar(label: String, peak: Float) {
    val fraction = peak.coerceIn(0f, 1f)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(label, color = MusicPalette.textSecondary, fontSize = 12.sp, modifier = Modifier.size(width = 44.dp, height = 16.dp))
        Box(
            Modifier
                .weight(1f)
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(MusicPalette.surfaceRaised)
        ) {
            Box(
                Modifier
                    .fillMaxWidth(fraction)
                    .fillMaxHeight()
                    .background(if (fraction > 0.92f) MusicPalette.accentCoral else MusicPalette.accentTeal)
            )
        }
        Text(
            text = "${(fraction * 100).toInt()}%",
            color = MusicPalette.textSecondary,
            fontSize = 11.sp,
            modifier = Modifier.size(width = 40.dp, height = 16.dp),
            textAlign = TextAlign.End,
        )
    }
}

@Composable
private fun notReported(): String = stringResource(Res.string.music_stream_info_not_reported)

@Composable
private fun yesNo(value: Boolean): String =
    stringResource(if (value) Res.string.music_stream_info_yes else Res.string.music_stream_info_no)

@Composable
private fun onOff(value: Boolean): String =
    stringResource(if (value) Res.string.music_stream_info_on else Res.string.music_stream_info_off)

@Composable
private fun containerLabel(container: MusicStreamContainer): String = stringResource(
    when (container) {
        MusicStreamContainer.MP4 -> Res.string.music_stream_info_container_mp4
        MusicStreamContainer.WEBM -> Res.string.music_stream_info_container_webm
        MusicStreamContainer.FLAC -> Res.string.music_stream_info_container_flac
        MusicStreamContainer.WAV -> Res.string.music_stream_info_container_wav
        MusicStreamContainer.MP3 -> Res.string.music_stream_info_container_mp3
        MusicStreamContainer.OGG -> Res.string.music_stream_info_container_ogg
        MusicStreamContainer.DASH -> Res.string.music_stream_info_container_dash
        MusicStreamContainer.HLS -> Res.string.music_stream_info_container_hls
    }
)

@Composable
private fun outputTypeLabel(type: MusicOutputType): String = stringResource(
    when (type) {
        MusicOutputType.HDMI -> Res.string.music_stream_info_type_hdmi
        MusicOutputType.USB -> Res.string.music_stream_info_type_usb
        MusicOutputType.WIRED -> Res.string.music_stream_info_type_wired
        MusicOutputType.DOCK -> Res.string.music_stream_info_type_dock
        MusicOutputType.BLUETOOTH -> Res.string.music_stream_info_type_bluetooth
        MusicOutputType.BUILT_IN -> Res.string.music_stream_info_type_built_in
        MusicOutputType.OTHER -> Res.string.music_stream_info_type_other
    }
)

@Composable
private fun channelLabel(channels: Int): String = when (channels) {
    1 -> stringResource(Res.string.music_stream_info_channels_mono)
    2 -> stringResource(Res.string.music_stream_info_channels_stereo)
    else -> stringResource(Res.string.music_stream_info_channels_count, channels)
}

@Composable
private fun equalizerLabel(info: MusicStreamInfo): String = when (info.equalizerState) {
    MusicEqualizerState.OFF -> stringResource(Res.string.music_stream_info_off)
    MusicEqualizerState.ON -> stringResource(
        Res.string.music_stream_info_equalizer_on,
        stringResource(info.equalizerPreset.labelRes),
    )
    MusicEqualizerState.UNAVAILABLE -> stringResource(
        Res.string.music_stream_info_equalizer_unavailable,
        stringResource(info.equalizerPreset.labelRes),
    )
    MusicEqualizerState.BYPASSED_USB -> stringResource(Res.string.music_stream_info_equalizer_bypassed)
}

/** 44100 becomes "44.1", 48000 becomes "48". */
private fun formatKhz(sampleRateHz: Int): String =
    if (sampleRateHz % 1000 == 0) (sampleRateHz / 1000).toString()
    else "%.1f".format(sampleRateHz / 1000f)

private fun speedText(speed: Float): String =
    if (speed % 1f == 0f) speed.toInt().toString() else speed.toString()
