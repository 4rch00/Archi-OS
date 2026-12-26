package com.nuvio.app.features.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.PlatformBackHandler
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.compose_player_audio_tracks
import nuvio.composeapp.generated.resources.compose_player_none
import nuvio.composeapp.generated.resources.compose_player_subtitles
import nuvio.composeapp.generated.resources.subtitle_language_unknown
import org.jetbrains.compose.resources.stringResource

internal enum class TrackKind { AUDIO, SUBTITLES }

private class TrackPill(val label: String, val selected: Boolean, val choose: () -> Unit)

/**
 * The small bar for sound and subtitles: both side by side at the bottom, the picture stays free.
 * Everything else (size, colour, delay, several files of one language) is behind the last button.
 */
@Composable
internal fun TrackBar(
    visible: Boolean,
    audioTracks: List<AudioTrack>,
    selectedAudioIndex: Int,
    onAudioSelected: (Int) -> Unit,
    subtitleTracks: List<SubtitleTrack>,
    selectedSubtitleIndex: Int,
    addonSubtitles: List<AddonSubtitle>,
    selectedAddonSubtitle: AddonSubtitle?,
    preferredSubtitleLanguage: String,
    secondaryPreferredSubtitleLanguage: String?,
    onSubtitleTrackSelected: (Int) -> Unit,
    onAddonSubtitleSelected: (AddonSubtitle) -> Unit,
    onDetails: (TrackKind) -> Unit,
    onDismiss: () -> Unit,
) {
    PlatformBackHandler(enabled = visible, onBack = onDismiss)
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(160)) + slideInVertically(tween(160)) { it / 12 },
        exit = fadeOut(tween(120)),
    ) {
        val unknown = stringResource(Res.string.subtitle_language_unknown)
        val languages = audioTracks.map { track ->
            track.language?.takeIf { it.isNotBlank() && it != "und" }?.let { languageLabelForCode(it) }?.takeIf { it != unknown }
        }
        val names = shortTrackNames(languages.zip(audioTracks.map { it.label })) { language, label ->
            label.equals(language, ignoreCase = true) || audioTracks.any { track ->
                val code = SubtitleLanguageMatching.normalizeLanguageCode(track.language.orEmpty())
                track.label == label && SubtitleLanguageMatching.languageCodeToName(code).equals(label, ignoreCase = true)
            }
        }
        val audio = audioTracks.mapIndexed { index, track ->
            TrackPill(names[index], track.index == selectedAudioIndex) { onAudioSelected(track.index) }
        }
        val current = selectedSubtitleLanguageKey(subtitleTracks, selectedSubtitleIndex, selectedAddonSubtitle)
        val keys = remember(subtitleTracks, addonSubtitles, preferredSubtitleLanguage, secondaryPreferredSubtitleLanguage, current) {
            buildSubtitleLanguageItems(
                subtitleTracks = subtitleTracks,
                addonSubtitles = addonSubtitles,
                preferredLanguage = preferredSubtitleLanguage,
                secondaryPreferredLanguage = secondaryPreferredSubtitleLanguage,
                showOnlyPreferredLanguages = false,
                selectedLanguageKey = current,
            ).map { it.key }
        }
        val subtitles = keys.map { key ->
            val label = when (key) {
                SubtitleOffLanguageKey -> stringResource(Res.string.compose_player_none)
                SubtitleUnknownLanguageKey -> unknown
                else -> languageLabelForCode(key)
            }
            TrackPill(label, key == current) {
                if (key == SubtitleOffLanguageKey) {
                    onSubtitleTrackSelected(-1)
                } else {
                    when (val first = buildSubtitleSelectionOptions(key, subtitleTracks, addonSubtitles).firstOrNull()) {
                        is SubtitleSelectionOption.BuiltIn -> onSubtitleTrackSelected(first.track.index)
                        is SubtitleSelectionOption.Addon -> onAddonSubtitleSelected(first.subtitle)
                        null -> Unit
                    }
                }
            }
        }
        Box(
            Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
                .safeDrawingPadding(),
        ) {
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 12.dp, vertical = 16.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color(0xF0141517))
                    // A tap between two words does not close the bar.
                    .clickable(remember { MutableInteractionSource() }, indication = null) {}
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                PillRow(stringResource(Res.string.compose_player_audio_tracks), audio) { onDetails(TrackKind.AUDIO) }
                PillRow(stringResource(Res.string.compose_player_subtitles), subtitles) { onDetails(TrackKind.SUBTITLES) }
            }
        }
    }
}

@Composable
private fun PillRow(title: String, pills: List<TrackPill>, onDetails: () -> Unit) {
    val list = rememberLazyListState(initialFirstVisibleItemIndex = pills.indexOfFirst { it.selected }.coerceAtLeast(0))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.width(92.dp).padding(start = 10.dp), color = Color(0x99FFFFFF), fontSize = 13.sp, maxLines = 1)
        LazyRow(Modifier.weight(1f, fill = false), state = list, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            items(pills) { pill ->
                Box(
                    Modifier.height(44.dp).clip(RoundedCornerShape(22.dp))
                        .background(if (pill.selected) Color(0xFFF2F2F2) else Color.Transparent)
                        .clickable(onClick = pill.choose).padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(pill.label, color = if (pill.selected) Color(0xFF141517) else Color(0xE6FFFFFF), fontSize = 15.sp, maxLines = 1)
                }
            }
        }
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(22.dp)).clickable(onClick = onDetails), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Settings, title, Modifier.size(20.dp), tint = Color(0xE6FFFFFF))
        }
    }
}

/** One word per track: the language, and only where two share it something that tells them apart. */
internal fun shortTrackNames(tracks: List<Pair<String?, String>>, sameWord: (language: String, label: String) -> Boolean): List<String> =
    tracks.mapIndexed { index, (language, label) ->
        val twins = tracks.take(index + 1).count { it.first == language }
        when {
            language == null -> label.ifBlank { "${index + 1}" }
            tracks.count { it.first == language } == 1 -> language
            label.isNotBlank() && !sameWord(language, label) -> "$language ($label)"
            twins > 1 -> "$language $twins"
            else -> language
        }
    }
