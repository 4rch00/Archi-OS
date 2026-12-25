package com.nuvio.tv.music

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.tv.material3.Text
import com.music.bitchord.data.model.Song
import com.nuvio.tv.R
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** A short name for what is being decoded, such as "AAC". Null when the player has not said. */
internal fun codecName(mimeType: String?, codecs: String?): String? {
    val raw = (codecs ?: mimeType?.substringAfter('/'))?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
    return when {
        raw.startsWith("mp4a.6b") || raw.startsWith("mp4a.69") || raw == "mpeg" || raw == "mp3" -> "MP3"
        raw.startsWith("mp4a") || raw == "aac" -> "AAC"
        raw.startsWith("opus") -> "Opus"
        raw.startsWith("vorbis") -> "Vorbis"
        raw.startsWith("flac") -> "FLAC"
        raw.startsWith("alac") -> "ALAC"
        raw.startsWith("ac-3") || raw == "ac3" -> "Dolby Digital"
        raw.startsWith("ec-3") || raw.startsWith("eac3") -> "Dolby Digital Plus"
        raw.startsWith("pcm") || raw == "raw" -> "PCM"
        else -> raw
    }
}

internal fun isLosslessCodec(name: String?): Boolean = name in setOf("FLAC", "ALAC", "PCM")

/**
 * Where the song comes from and how it is played: the sources to choose between, another music video, and what the
 * player reports about the stream, the sound settings and the output.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun MusicStreamInfoSheet(song: Song, onDismiss: () -> Unit) {
    var choosingVideo by remember { mutableStateOf(false) }
    val videoPossible = song.localUri == null && listOf("local:", "webdav:", "navidrome:").none(song.videoId::startsWith)
    if (choosingVideo) {
        VideoChoiceSheet(song, onDone = { choosingVideo = false })
        return
    }
    val context = LocalContext.current
    val state by MusicPlayer.stableState.collectAsState()
    val configs by MusicAddonRegistry.configs.collectAsState()
    val options = remember(song.videoId, configs) { MusicSourcePick.optionsFor(song) }
    LaunchedEffect(song.videoId, options) { MusicSourcePick.check(song) }
    val firstFocus = remember { FocusRequester() }
    // The format is only known once the player has started on the stream.
    val format by produceState<Format?>(MusicPlayer.audioFormat, song.videoId) {
        while (true) {
            value = MusicPlayer.audioFormat
            delay(1_000L)
        }
    }
    val quality by MusicSettings.audioQuality.collectAsState()
    val speed by MusicSettings.playbackSpeed.collectAsState()
    val fade by MusicSettings.fadeSeconds.collectAsState()
    val equalizer by MusicSettings.equalizerProfile.collectAsState()
    val unknown = stringResource(R.string.music_info_unknown)

    MusicOverlayDialog(onDismiss = onDismiss) {
        StageSheet(
            title = stringResource(R.string.music_source_title),
            subtitle = "${song.title} · ${song.artist.withoutChannelHandles()}",
            onClose = onDismiss,
            initialFocus = firstFocus
        ) {
            if (options.isNotEmpty()) {
                InfoHeading(stringResource(R.string.music_source_choose))
                SourceRows(song, options, firstFocus)
            }
            if (videoPossible) {
                StageSheetRow(
                    title = stringResource(R.string.music_video_choose),
                    detail = state.videoSong?.title ?: stringResource(R.string.music_video_choose_detail),
                    icon = Icons.Default.Videocam,
                    chevron = true,
                    modifier = if (options.isEmpty()) Modifier.focusRequester(firstFocus) else Modifier,
                    onClick = { choosingVideo = true }
                )
            }
            val codec = codecName(format?.sampleMimeType, format?.codecs)
            InfoHeading(stringResource(R.string.music_info_stream))
            InfoLine(stringResource(R.string.music_info_source), state.playbackSource ?: unknown)
            InfoLine(
                stringResource(R.string.music_info_format),
                codec?.let { if (isLosslessCodec(it)) stringResource(R.string.music_info_lossless, it) else it } ?: unknown
            )
            InfoLine(
                stringResource(R.string.music_info_bitrate),
                format?.bitrate?.takeIf { it > 0 }?.let { stringResource(R.string.music_info_kbps, it / 1000) } ?: unknown
            )
            InfoLine(
                stringResource(R.string.music_info_sample_rate),
                format?.sampleRate?.takeIf { it > 0 }?.let { stringResource(R.string.music_info_hz, kiloHertz(it)) } ?: unknown
            )
            InfoLine(
                stringResource(R.string.music_info_channels),
                format?.channelCount?.takeIf { it > 0 }?.toString() ?: unknown
            )
            InfoHeading(stringResource(R.string.music_info_sound))
            if (state.playbackSource == MusicProviderIds.YOUTUBE_LABEL) {
                InfoLine(stringResource(R.string.music_info_quality), "${quality.label} · ${quality.detail}")
            }
            InfoLine(stringResource(R.string.music_info_equalizer), equalizer.preset.label)
            InfoLine(stringResource(R.string.music_info_speed), String.format(Locale.US, "%.2f×", speed))
            InfoLine(
                stringResource(R.string.music_info_fade),
                if (fade > 0) stringResource(R.string.music_info_seconds, fade) else stringResource(R.string.music_info_off)
            )
            InfoHeading(stringResource(R.string.music_info_output))
            val output = remember(song.videoId) { outputOf(context) }
            InfoLine(stringResource(R.string.music_info_device), output?.first ?: unknown)
            InfoLine(
                stringResource(R.string.music_info_sample_rate),
                output?.second?.let { stringResource(R.string.music_info_hz, kiloHertz(it)) } ?: unknown
            )
            if (options.isEmpty() && !videoPossible) {
                StageSheetRow(
                    title = stringResource(R.string.music_done),
                    detail = null,
                    icon = Icons.Default.Check,
                    modifier = Modifier.focusRequester(firstFocus),
                    onClick = onDismiss
                )
            }
        }
    }
}

/** The sources of [song] with whether each one has it. Choosing one plays the song again from the same spot. */
@Composable
private fun SourceRows(song: Song, options: List<MusicStreamProvider>, firstFocus: FocusRequester, onChosen: () -> Unit = {}) {
    val state by MusicPlayer.stableState.collectAsState()
    val picked by MusicSourcePick.picked.collectAsState()
    val probed by MusicSourceProbe.changes.collectAsState()
    fun choose(id: String?) {
        MusicPlayer.playFrom(id)
        onChosen()
    }
    Text(stringResource(R.string.music_source_choose_help), color = StageInk3, fontSize = 23.msp)
    options.forEachIndexed { index, option ->
        val status = remember(probed, song.videoId, option.id) { MusicSourceProbe.status(song.videoId, option.id) }
        val playing = option.label.equals(state.playbackSource, ignoreCase = true)
        StageSheetRow(
            title = option.label,
            detail = when {
                playing -> stringResource(R.string.music_source_playing)
                status == SourceStatus.CHECKING -> stringResource(R.string.music_source_checking)
                status == SourceStatus.AVAILABLE -> stringResource(R.string.music_source_available)
                status == SourceStatus.MISSING -> stringResource(R.string.music_source_missing)
                else -> null
            },
            icon = if (picked == option.id || (picked == null && playing)) Icons.Default.Check else Icons.Default.MusicNote,
            modifier = if (index == 0) Modifier.focusRequester(firstFocus) else Modifier,
            onClick = { choose(option.id) }
        )
    }
    if (picked != null) {
        StageSheetRow(
            title = stringResource(R.string.music_source_reset),
            detail = null,
            icon = Icons.Default.Refresh,
            onClick = { choose(null) }
        )
    }
}

/** What the source badge on Now Playing opens: only the sources, and the way to the rest of the details. */
@Composable
internal fun MusicSourceSheet(song: Song, onDetails: () -> Unit, onDismiss: () -> Unit) {
    val configs by MusicAddonRegistry.configs.collectAsState()
    val options = remember(song.videoId, configs) { MusicSourcePick.optionsFor(song) }
    LaunchedEffect(song.videoId, options) { MusicSourcePick.check(song) }
    val firstFocus = remember { FocusRequester() }
    MusicOverlayDialog(onDismiss = onDismiss) {
        StageSheet(
            title = stringResource(R.string.music_source_choose),
            subtitle = "${song.title} · ${song.artist.withoutChannelHandles()}",
            onClose = onDismiss,
            initialFocus = firstFocus
        ) {
            if (options.isNotEmpty()) SourceRows(song, options, firstFocus, onChosen = onDismiss)
            StageSheetRow(
                title = stringResource(R.string.music_source_title),
                detail = null,
                icon = Icons.Default.MusicNote,
                chevron = true,
                modifier = if (options.isEmpty()) Modifier.focusRequester(firstFocus) else Modifier,
                onClick = onDetails
            )
        }
    }
}

/** The stream in a few words, such as "FLAC 44.1 kHz" or "Opus 141 kbps". Null while the player has not said. */
@OptIn(UnstableApi::class)
internal fun streamQualityText(format: Format?): String? {
    val codec = codecName(format?.sampleMimeType, format?.codecs) ?: return null
    val detail = when {
        isLosslessCodec(codec) -> format?.sampleRate?.takeIf { it > 0 }?.let { "${kiloHertz(it)} kHz" }
        else -> format?.bitrate?.takeIf { it > 0 }?.let { "${it / 1000} kbps" }
    }
    return listOfNotNull(codec, detail).joinToString(" ")
}

private fun kiloHertz(hertz: Int): String =
    if (hertz % 1000 == 0) (hertz / 1000).toString() else String.format(Locale.US, "%.1f", hertz / 1000f)

/** The output Android most likely plays through, HDMI first, and the rate it runs at. */
private fun outputOf(context: Context): Pair<String, Int?>? {
    val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return null
    val order = listOf(
        listOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) to "Bluetooth",
        listOf(AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET) to "USB",
        listOf(AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_ARC, 29) to "HDMI",
        listOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_LINE_DIGITAL) to "Wired",
        listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) to "Speaker"
    )
    val devices = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
    val (device, kind) = order.firstNotNullOfOrNull { (types, kind) ->
        devices.firstOrNull { it.type in types }?.let { it to kind }
    } ?: return null
    val name = device.productName?.toString()?.takeIf { it.isNotBlank() }
    val rate = audio.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull()
    return listOfNotNull(kind, name).joinToString(" · ") to rate
}

@Composable
private fun InfoHeading(text: String) {
    Text(
        text = text,
        color = StageInk,
        fontFamily = MusicDisplay,
        fontSize = 30.msp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 18.mpx, bottom = 2.mpx)
    )
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.mpx)) {
        Text(label, color = StageInk3, fontSize = 25.msp, modifier = Modifier.width(300.mpx))
        Text(value, color = StageInk, fontSize = 25.msp, modifier = Modifier.weight(1f))
    }
}

/** Other videos of the song, from a search. The one picked is kept for this song. */
@Composable
private fun VideoChoiceSheet(song: Song, onDone: () -> Unit) {
    var attempt by remember { mutableIntStateOf(0) }
    val state by MusicPlayer.stableState.collectAsState()
    val found by produceState<Result<List<Song>>?>(null, song.videoId, attempt) {
        value = null
        value = withContext(Dispatchers.IO) { MusicVideoChoice.candidates(song) }
    }
    val hasChoice = remember(song.videoId) { MusicVideoChoice.chosen(song.videoId) != null }
    val firstFocus = remember { FocusRequester() }
    fun choose(video: Song?) {
        MusicVideoChoice.choose(song.videoId, video)
        MusicPlayer.refreshVideo()
        onDone()
    }
    LaunchedEffect(found) {
        delay(60L)
        runCatching { firstFocus.requestFocus() }
    }
    MusicOverlayDialog(onDismiss = onDone) {
        StageSheet(
            title = stringResource(R.string.music_video_choose),
            subtitle = "${song.title} · ${song.artist.withoutChannelHandles()}",
            onClose = onDone,
            initialFocus = firstFocus
        ) {
            val rows = found?.getOrNull()
            when {
                found == null -> StageSheetRow(
                    title = stringResource(R.string.music_source_checking),
                    detail = null,
                    modifier = Modifier.focusRequester(firstFocus),
                    onClick = {}
                )
                rows == null -> StageSheetRow(
                    title = stringResource(R.string.action_retry),
                    detail = stringResource(R.string.music_video_choose_failed),
                    icon = Icons.Default.Refresh,
                    modifier = Modifier.focusRequester(firstFocus),
                    onClick = { attempt++ }
                )
                rows.isEmpty() -> StageSheetRow(
                    title = stringResource(R.string.music_done),
                    detail = stringResource(R.string.music_video_choose_none),
                    modifier = Modifier.focusRequester(firstFocus),
                    onClick = onDone
                )
                else -> rows.forEachIndexed { index, video ->
                    val inUse = video.videoId == state.videoSong?.videoId
                    StageSheetRow(
                        title = video.title,
                        detail = listOfNotNull(
                            stringResource(R.string.music_video_choose_in_use).takeIf { inUse },
                            video.artist.withoutChannelHandles().takeIf { it.isNotBlank() },
                            video.durationText?.takeIf { it.isNotBlank() }
                        ).joinToString(" · "),
                        icon = if (inUse) Icons.Default.Check else Icons.Default.Videocam,
                        modifier = if (index == 0) Modifier.focusRequester(firstFocus) else Modifier,
                        onClick = { if (inUse) onDone() else choose(video) }
                    )
                }
            }
            if (hasChoice) {
                StageSheetRow(
                    title = stringResource(R.string.music_video_choose_reset),
                    detail = null,
                    icon = Icons.Default.Refresh,
                    onClick = { choose(null) }
                )
            }
        }
    }
}
