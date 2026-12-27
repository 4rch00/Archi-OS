package com.nuvio.tv.ui.screens.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.data.local.SubtitleStyleSettings
import com.nuvio.tv.domain.model.Subtitle
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import java.util.Locale

internal enum class TrackKind { AUDIO, SUBTITLES }

internal class TrackPill(val label: String, val selected: Boolean, val choose: () -> Unit)

/**
 * The small bar for sound and subtitles: both side by side at the bottom, the picture stays free.
 * Everything else (size, colour, delay, several files of one language) is behind the last button.
 */
@Composable
internal fun TrackBar(
    start: TrackKind?,
    audioTracks: List<TrackInfo>,
    selectedAudioIndex: Int,
    onAudioSelected: (Int) -> Unit,
    subtitleTracks: List<TrackInfo>,
    selectedSubtitleIndex: Int,
    addonSubtitles: List<Subtitle>,
    selectedAddonSubtitle: Subtitle?,
    addonOrder: List<String>,
    subtitleStyle: SubtitleStyleSettings,
    onSubtitleTrackSelected: (Int) -> Unit,
    onAddonSubtitleSelected: (Subtitle) -> Unit,
    onSubtitlesOff: () -> Unit,
    onDetails: (TrackKind) -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = start != null,
        enter = fadeIn(tween(160)) + slideInVertically(tween(160)) { it / 12 },
        exit = fadeOut(tween(120)),
        modifier = modifier
    ) {
        // The bar fades out with the row it was opened on.
        val opened = remember { start ?: TrackKind.AUDIO }
        val off = stringResource(R.string.subtitle_off)
        val unknown = stringResource(R.string.subtitle_language_unknown)
        val audio = remember(audioTracks, selectedAudioIndex) {
            val names = shortTrackNames(audioTracks.map { languageName(it.language) to it.name }, ::sameLanguageWord)
            audioTracks.mapIndexed { index, track ->
                TrackPill(names[index], track.index == selectedAudioIndex) { onAudioSelected(track.index) }
            }
        }
        val subtitles = remember(subtitleTracks, selectedSubtitleIndex, addonSubtitles, selectedAddonSubtitle, subtitleStyle) {
            val current = selectedSubtitleLanguageKey(subtitleTracks, selectedSubtitleIndex, selectedAddonSubtitle)
            buildSubtitleLanguageRailItems(
                internalTracks = subtitleTracks,
                addonSubtitles = addonSubtitles,
                preferredLanguage = subtitleStyle.preferredLanguage,
                secondaryPreferredLanguage = subtitleStyle.secondaryPreferredLanguage,
                showOnlyPreferredLanguages = false,
                currentLanguageKey = current,
                noneLabel = off,
                unknownLabel = unknown
            ).mapNotNull { language ->
                if (language.key == SubtitleOffLanguageKey) {
                    return@mapNotNull TrackPill(off, current == SubtitleOffLanguageKey, onSubtitlesOff)
                }
                val options = buildSubtitleOptionRailItems(
                    selectedLanguageKey = language.key,
                    internalTracks = subtitleTracks,
                    addonSubtitles = addonSubtitles,
                    installedAddonOrder = addonOrder,
                    selectedOptionId = null,
                    builtInLabel = "",
                    forcedLabel = ""
                )
                // The full subtitles before those that only translate signs.
                val first = options.firstOrNull { option -> subtitleTracks.none { it.index == option.internalTrackIndex && it.isForced } }
                    ?: options.firstOrNull() ?: return@mapNotNull null
                TrackPill(languageName(language.key) ?: language.label, language.key == current) {
                    first.internalTrackIndex?.let(onSubtitleTrackSelected) ?: first.addonSubtitle?.let(onAddonSubtitleSelected)
                }
            }
        }
        Box(Modifier.fillMaxSize()) {
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 40.dp, vertical = 32.dp)
                    .background(Color(0xF0141517), RoundedCornerShape(22.dp))
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                PillRow(stringResource(R.string.audio_dialog_title), audio, opened == TrackKind.AUDIO) { onDetails(TrackKind.AUDIO) }
                PillRow(stringResource(R.string.subtitle_dialog_title), subtitles, opened == TrackKind.SUBTITLES) { onDetails(TrackKind.SUBTITLES) }
            }
        }
    }
}

@Composable
internal fun PillRow(title: String, pills: List<TrackPill>, startHere: Boolean, onDetails: () -> Unit) {
    val selected = pills.indexOfFirst { it.selected }.coerceAtLeast(0)
    val list = rememberLazyListState(initialFirstVisibleItemIndex = selected)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (startHere) focus.requestFocusAfterFrames() }
    Row(Modifier.focusGroup(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.width(96.dp).padding(start = 10.dp), color = Color(0x99FFFFFF), fontSize = 13.sp, maxLines = 1)
        LazyRow(
            Modifier.weight(1f, fill = false),
            state = list,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            itemsIndexed(pills) { index, pill ->
                Pill(pill.choose, if (index == selected) Modifier.focusRequester(focus) else Modifier, pill.selected) { color ->
                    if (pill.selected) Icon(Icons.Filled.Check, null, Modifier.padding(end = 6.dp).size(14.dp), tint = color)
                    Text(pill.label, color = color, fontSize = 14.sp, maxLines = 1)
                }
            }
        }
        Pill(onDetails, if (pills.isEmpty()) Modifier.focusRequester(focus) else Modifier) { color ->
            Icon(Icons.Filled.Settings, title, Modifier.size(16.dp), tint = color)
        }
    }
}

@Composable
private fun Pill(onClick: () -> Unit, modifier: Modifier = Modifier, selected: Boolean = false, content: @Composable (Color) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier
            .height(34.dp)
            .clip(RoundedCornerShape(17.dp))
            .background(if (focused) Color(0xFFF2F2F2) else if (selected) Color(0x24FFFFFF) else Color.Transparent)
            .onFocusChanged { focused = it.isFocused }
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) { content(if (focused) Color(0xFF141517) else Color(0xE6FFFFFF)) }
}

/** "Deutsch" for "de" or "ger", in the app's language; null when the file does not say. */
internal fun languageName(code: String?): String? {
    val normalized = code?.let(PlayerSubtitleUtils::normalizeLanguageCode)?.takeIf { it.isNotBlank() && it != "und" && !it.startsWith("__") }
        ?: return null
    val locale = Locale.forLanguageTag(normalized.replace('_', '-'))
    return locale.getDisplayName(Locale.getDefault()).takeIf { it.isNotBlank() && !it.equals(normalized, ignoreCase = true) }
        ?.replaceFirstChar { it.titlecase(Locale.getDefault()) }
}

/** "German", "Deutsch" or "ger" next to "Deutsch" says nothing new. */
internal fun sameLanguageWord(language: String, label: String): Boolean =
    label.equals(language, ignoreCase = true) || languageName(label.lowercase()) == language ||
        Locale.getAvailableLocales().any { it.getDisplayLanguage(Locale.ENGLISH).equals(label, ignoreCase = true) && it.getDisplayLanguage(Locale.getDefault()).equals(language, ignoreCase = true) }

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
