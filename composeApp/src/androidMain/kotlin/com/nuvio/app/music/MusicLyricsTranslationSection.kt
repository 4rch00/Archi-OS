package com.nuvio.app.music

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/**
 * The Lyrics settings page: readings, then translation, in the same flat cards as the other pages.
 * Readings and translation are both off until the listener turns them on. The service key is typed once,
 * saved encrypted, and never shown again.
 */
@Composable
internal fun LyricsTranslationSection() {
    val context = LocalContext.current
    LaunchedEffect(Unit) { MusicLyricsTranslationSettings.init(context) }

    val settings by MusicLyricsTranslationSettings.state.collectAsState()

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Head(stringResource(Res.string.music_setp_head_readings))
        ReadingsCards(settings)
        Head(stringResource(Res.string.music_setp_head_translation))
        TranslationCards(settings)
    }
}

@Composable
private fun ReadingsCards(settings: LyricsTranslationSettings) {
    SettingsCard {
        ToggleRow(
            icon = Icons.Default.Subtitles,
            title = stringResource(Res.string.music_setp_readings_title),
            detail = stringResource(Res.string.music_setp_readings_detail),
            checked = settings.readingsEnabled,
            onChange = { on -> MusicLyricsTranslationSettings.update { it.copy(readingsEnabled = on) } },
            flat = true
        )
    }
    if (!settings.readingsEnabled) return

    val styleOptions = listOf(
        stringResource(Res.string.music_lyrics_style_latin),
        stringResource(Res.string.music_lyrics_style_hangul),
    )
    SettingsPanel(
        title = stringResource(Res.string.music_lyrics_style_label),
        detail = stringResource(Res.string.music_setp_readings_style_detail),
    ) {
        SegmentedChoice(
            options = styleOptions,
            selectedIndex = ReadingStyle.entries.indexOf(settings.readingStyle).coerceAtLeast(0),
            onSelect = { index ->
                MusicLyricsTranslationSettings.update { it.copy(readingStyle = ReadingStyle.entries[index]) }
            },
            groupLabel = stringResource(Res.string.music_lyrics_style_label),
        )
    }
    ReadingExample(settings.readingStyle)
}

/** A sample line with the chosen reading under it, so the choice is seen before it is made. */
@Composable
private fun ReadingExample(style: ReadingStyle) {
    val original = stringResource(Res.string.music_setp_reading_sample)
    val reading = stringResource(
        if (style == ReadingStyle.HANGUL) Res.string.music_setp_reading_sample_hangul
        else Res.string.music_setp_reading_sample_latin
    )
    val label = stringResource(Res.string.music_setp_reading_example)
    val spoken = "$label. $original. $reading"
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(musicCorner(28.dp)))
            .background(MusicPalette.surface)
            .padding(18.dp)
            .semantics(mergeDescendants = true) { contentDescription = spoken }
    ) {
        Text(
            text = label.uppercase(),
            color = MusicPalette.textMuted,
            fontSize = 12.sp,
            letterSpacing = 0.8.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = original,
            color = MusicPalette.text,
            fontSize = 22.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-0.6).sp,
            modifier = Modifier.padding(top = 10.dp)
        )
        Text(
            text = reading,
            color = MusicPalette.accent,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = 2.dp)
        )
        Text(
            text = stringResource(Res.string.music_setp_readings_korean_note),
            color = MusicPalette.textSecondary,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            modifier = Modifier.padding(top = 10.dp)
        )
    }
}

@Composable
private fun TranslationCards(settings: LyricsTranslationSettings) {
    val provider = settings.provider
    var keyDraft by remember(provider) { mutableStateOf("") }
    var keySaved by remember(provider) { mutableStateOf(MusicLyricsTranslationSettings.hasKey(provider)) }

    SettingsNote(stringResource(Res.string.music_setp_translation_privacy))

    // The service: a grid of choices, not a menu.
    val providers = LyricsTranslationProvider.entries
    SettingsPanel(
        title = stringResource(Res.string.music_lyrics_provider_label),
        detail = stringResource(Res.string.music_setp_provider_detail),
    ) {
        SegmentedChoice(
            options = providers.map { it.label },
            selectedIndex = providers.indexOf(provider),
            onSelect = { index ->
                MusicLyricsTranslationSettings.update { it.copy(provider = providers[index]) }
            },
            groupLabel = stringResource(Res.string.music_lyrics_provider_label),
            columns = 2,
        )
    }

    if (provider.needsKey) {
        val saveKey = {
            if (keyDraft.isNotBlank()) {
                MusicLyricsTranslationSettings.saveKey(provider, keyDraft)
                keyDraft = ""
                keySaved = true
            }
        }
        SettingsPanel(
            title = stringResource(Res.string.music_lyrics_key_label),
            detail = stringResource(Res.string.music_lyrics_key_hint),
        ) {
            MusicTextField(
                label = stringResource(Res.string.music_lyrics_key_label),
                value = keyDraft,
                placeholder = if (keySaved) stringResource(Res.string.music_lyrics_key_saved)
                else stringResource(Res.string.music_lyrics_key_placeholder),
                onValueChange = { keyDraft = it },
                password = true,
                onDone = { saveKey() },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MusicStatePill(
                    label = stringResource(Res.string.music_lyrics_key_save),
                    onClick = { saveKey() },
                    primary = true,
                )
                if (keySaved) {
                    MusicStatePill(
                        label = stringResource(Res.string.music_lyrics_key_remove),
                        onClick = {
                            MusicLyricsTranslationSettings.saveKey(provider, null)
                            keySaved = false
                        },
                    )
                }
            }
            KeyStatus(saved = keySaved)
        }
    } else if (!provider.editableEndpoint) {
        SettingsCard {
            InfoRow(
                icon = Icons.Default.Key,
                title = stringResource(Res.string.music_lyrics_key_label),
                detail = stringResource(Res.string.music_setp_no_key_needed),
            )
        }
    }

    if (provider.editableEndpoint) {
        SettingsPanel(
            title = stringResource(Res.string.music_lyrics_endpoint_label),
            detail = stringResource(Res.string.music_lyrics_endpoint_hint),
        ) {
            MusicTextField(
                label = stringResource(Res.string.music_lyrics_endpoint_label),
                value = settings.endpointFor(provider),
                placeholder = stringResource(Res.string.music_lyrics_endpoint_hint),
                onValueChange = { typed ->
                    MusicLyricsTranslationSettings.update { current ->
                        current.copy(endpoints = current.endpoints + (provider to typed))
                    }
                },
            )
        }
    }

    if (provider.isAi) {
        SettingsPanel(title = stringResource(Res.string.music_lyrics_model_label)) {
            MusicTextField(
                label = stringResource(Res.string.music_lyrics_model_label),
                value = settings.models[provider].orEmpty(),
                placeholder = stringResource(Res.string.music_lyrics_model_default, provider.defaultModel),
                onValueChange = { typed ->
                    MusicLyricsTranslationSettings.update { current ->
                        current.copy(models = current.models + (provider to typed))
                    }
                },
            )
        }
    }

    val languages = LyricsTranslationLanguages.all
    SettingsPanel(
        title = stringResource(Res.string.music_lyrics_target_label),
        detail = LyricsTranslationLanguages.nameOf(settings.targetLanguage),
    ) {
        ScrollChoice(
            options = languages.map { it.name },
            selectedIndex = languages.indexOfFirst { it.code == settings.targetLanguage },
            onSelect = { index ->
                MusicLyricsTranslationSettings.update { it.copy(targetLanguage = languages[index].code) }
            },
            groupLabel = stringResource(Res.string.music_lyrics_target_label),
        )
    }

    if (provider.isAi) {
        val modes = LyricsTranslationMode.entries
        val modeLabels = modes.map { mode ->
            when (mode) {
                LyricsTranslationMode.TRANSLATE -> stringResource(Res.string.music_lyrics_mode_translate)
                LyricsTranslationMode.ROMANIZE -> stringResource(Res.string.music_lyrics_mode_romanize)
                LyricsTranslationMode.TRANSCRIBE -> stringResource(Res.string.music_lyrics_mode_transcribe)
            }
        }
        val modeDetail = when (settings.mode) {
            LyricsTranslationMode.TRANSLATE -> stringResource(Res.string.music_setp_mode_translate_detail)
            LyricsTranslationMode.ROMANIZE -> stringResource(Res.string.music_setp_mode_romanize_detail)
            LyricsTranslationMode.TRANSCRIBE -> stringResource(Res.string.music_setp_mode_transcribe_detail)
        }
        SettingsPanel(title = stringResource(Res.string.music_lyrics_mode_label), detail = modeDetail) {
            SegmentedChoice(
                options = modeLabels,
                selectedIndex = modes.indexOf(settings.mode),
                onSelect = { index -> MusicLyricsTranslationSettings.update { it.copy(mode = modes[index]) } },
                groupLabel = stringResource(Res.string.music_lyrics_mode_label),
            )
            MusicTextField(
                label = stringResource(Res.string.music_lyrics_prompt_label),
                value = settings.customPrompt,
                placeholder = stringResource(Res.string.music_lyrics_prompt_placeholder),
                onValueChange = { typed ->
                    MusicLyricsTranslationSettings.update { it.copy(customPrompt = typed) }
                },
            )
        }
    } else {
        SettingsCard {
            InfoRow(
                icon = Icons.Default.Translate,
                title = stringResource(Res.string.music_lyrics_mode_label),
                detail = stringResource(Res.string.music_lyrics_mode_non_ai),
            )
        }
    }
}

@Composable
private fun KeyStatus(saved: Boolean) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            if (saved) Icons.Default.CheckCircle else Icons.Default.Info,
            contentDescription = null,
            tint = if (saved) MusicPalette.accent else MusicPalette.textMuted,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = stringResource(
                if (saved) Res.string.music_setp_key_saved_status else Res.string.music_setp_key_missing_status
            ),
            color = MusicPalette.textSecondary,
            fontSize = 13.sp
        )
    }
}

/** Where timing and sharing are, since both work on the song playing and so live in the lyrics view. */
@Composable
internal fun LyricsToolsNote() {
    SettingsCard {
        InfoRow(
            icon = Icons.Default.Language,
            title = stringResource(Res.string.music_setp_lyrics_tools_title),
            detail = stringResource(Res.string.music_setp_lyrics_tools_detail),
        )
    }
}

/** A short line for the lyrics view while translation works or after it fails; null when there is nothing to say. */
@Composable
internal fun lyricsTranslationStatusText(status: LyricsTranslationStatus): String? = when (status) {
    LyricsTranslationStatus.Idle, LyricsTranslationStatus.Done -> null
    LyricsTranslationStatus.Translating -> stringResource(Res.string.music_lyrics_status_translating)
    is LyricsTranslationStatus.Failed -> lyricsTranslationErrorMessage(status.error)
}

/** The plain-words message for a translation failure, with the service's own message after it when it gave one. */
@Composable
internal fun lyricsTranslationErrorMessage(error: LyricsTranslationError): String {
    val message = when (error.failure) {
        LyricsTranslationFailure.NO_LYRICS -> stringResource(Res.string.music_lyrics_error_no_lyrics)
        LyricsTranslationFailure.MISSING_TARGET -> stringResource(Res.string.music_lyrics_error_missing_target)
        LyricsTranslationFailure.MISSING_KEY -> stringResource(Res.string.music_lyrics_error_missing_key)
        LyricsTranslationFailure.INVALID_ENDPOINT -> stringResource(Res.string.music_lyrics_error_endpoint)
        LyricsTranslationFailure.NETWORK -> stringResource(Res.string.music_lyrics_error_network)
        LyricsTranslationFailure.SERVICE_ERROR -> stringResource(Res.string.music_lyrics_error_service)
        LyricsTranslationFailure.BAD_RESPONSE -> stringResource(Res.string.music_lyrics_error_bad_response)
        LyricsTranslationFailure.LINE_COUNT_MISMATCH -> stringResource(Res.string.music_lyrics_error_line_count)
    }
    val detail = error.detail?.takeIf { it.isNotBlank() }
    return if (detail == null) message else "$message ${stringResource(Res.string.music_lyrics_error_detail, detail)}"
}
