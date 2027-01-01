package com.nuvio.tv.livetv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nuvio.tv.keyboard.KeyboardDialog as Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.nuvio.tv.R
import com.nuvio.tv.livetv.player.LiveCaptions
import com.nuvio.tv.livetv.player.LiveTrackOption
import com.nuvio.tv.livetv.player.LiveTvPlaybackController
import com.nuvio.tv.ui.screens.player.PillRow
import com.nuvio.tv.ui.screens.player.TrackKind
import com.nuvio.tv.ui.screens.player.TrackPill
import com.nuvio.tv.ui.screens.player.languageName
import com.nuvio.tv.ui.screens.player.sameLanguageWord
import com.nuvio.tv.ui.screens.player.shortTrackNames
import kotlinx.coroutines.delay

/** Live TV's sound and subtitles in the same small bar as movies and series. Back closes it. */
@Composable
internal fun LiveTrackBar(
    start: TrackKind,
    playback: LiveTvPlaybackController,
    onSubtitle: (LiveTrackOption?) -> Unit,
    onDetails: (TrackKind) -> Unit,
    onDismiss: () -> Unit
) {
    fun tracks() = playback.audioTracks() to (playback.subtitleTracks() + playback.moreCaptionTracks())
    var tracks by remember { mutableStateOf(tracks()) }
    // The player needs a moment to switch, and a channel may only show its tracks after a while.
    LaunchedEffect(Unit) {
        while (true) {
            delay(300)
            tracks = tracks()
        }
    }
    val (audio, subtitles) = tracks
    val original = stringResource(R.string.live_tv_track_original)
    val off = stringResource(R.string.subtitle_off)
    val sound = remember(audio) {
        val names = liveTrackNames(audio, original)
        audio.mapIndexed { i, o -> TrackPill(names[i], o.selected) { playback.pickAudio(o) } }
    }
    val text = remember(subtitles) {
        val names = liveTrackNames(subtitles, original)
        listOf(TrackPill(off, subtitles.none { it.selected }) { onSubtitle(null) }) +
            subtitles.mapIndexed { i, o -> TrackPill(names[i], o.selected) { onSubtitle(o) } }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        // The picture stays as bright as it is.
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect { window?.setDimAmount(0f) }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            Column(
                Modifier.padding(horizontal = 40.dp, vertical = 32.dp)
                    .background(Color(0xF0141517), RoundedCornerShape(22.dp))
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                PillRow(stringResource(R.string.audio_dialog_title), sound, start == TrackKind.AUDIO) { onDetails(TrackKind.AUDIO) }
                PillRow(stringResource(R.string.subtitle_dialog_title), text, start == TrackKind.SUBTITLES) { onDetails(TrackKind.SUBTITLES) }
            }
        }
    }
}

/** "Deutsch", "Originalton", "Deutsch (5.1)", "CC": short, and no two the same. */
internal fun liveTrackNames(tracks: List<LiveTrackOption>, original: String): List<String> {
    val names = shortTrackNames(tracks.map { track ->
        when {
            track.kind == LiveCaptions.DIGITAL -> null to "CC digital"
            track.kind == LiveCaptions.CC1 -> null to "CC"
            track.kind != null -> null to track.kind.uppercase()
            else -> {
                // How German broadcasters mark the film's own sound.
                val language = if (track.language?.lowercase() in ORIGINAL_SOUND) original else languageName(track.language)
                val channels = when {
                    track.channels >= 8 -> "7.1"
                    track.channels >= 6 -> "5.1"
                    else -> null
                }
                language to listOfNotNull(track.name?.takeIf { it.isNotBlank() && (language == null || !sameLanguageWord(language, it)) }, channels).joinToString(" ")
            }
        }
    }, ::sameLanguageWord)
    return names.mapIndexed { i, name ->
        val before = names.take(i).count { it == name }
        if (before == 0) name else "$name ${before + 1}"
    }
}

private val ORIGINAL_SOUND = setOf("qaa", "mul", "mis")
