package com.nuvio.app.music

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

private const val AutoEqSearchDelayMs = 350L
private const val AutoEqMaxVisibleResults = 10

/**
 * Headphone correction for the equalizer: search the AutoEq database, apply a headphone's curve,
 * or remove it. Meant to sit inside the Music settings list, under the equalizer preset.
 */
@Composable
internal fun AutoEqSection(modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val active by MusicAutoEq.active.collectAsState()
    val equalizerAvailable by MusicEqualizer.available.collectAsState()
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<MusicAutoEqEntry>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf<MusicAutoEqError?>(null) }
    var applyingKey by remember { mutableStateOf<String?>(null) }
    var applyError by remember { mutableStateOf<MusicAutoEqError?>(null) }

    LaunchedEffect(query) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            results = emptyList()
            searchError = null
            searching = false
            return@LaunchedEffect
        }
        delay(AutoEqSearchDelayMs)
        searching = true
        val outcome = MusicAutoEq.search(trimmed)
        searching = false
        outcome
            .onSuccess { found ->
                results = found
                searchError = null
            }
            .onFailure { error ->
                results = emptyList()
                searchError = (error as? MusicAutoEqException)?.error ?: MusicAutoEqError.UNAVAILABLE
            }
    }

    fun applyEntry(entry: MusicAutoEqEntry) {
        applyingKey = entry.key
        applyError = null
        scope.launch {
            val outcome = MusicAutoEq.applyProfile(entry)
            applyingKey = null
            outcome.onFailure { error ->
                applyError = (error as? MusicAutoEqException)?.error ?: MusicAutoEqError.UNAVAILABLE
            }
        }
    }

    Column(
        modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = stringResource(Res.string.music_autoeq_title).uppercase(),
            color = MusicPalette.textMuted,
            fontSize = 13.sp,
            letterSpacing = 0.9.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 4.dp, top = 14.dp, bottom = 2.dp)
        )
        Text(
            text = stringResource(Res.string.music_autoeq_detail),
            color = MusicPalette.textSecondary,
            fontSize = 13.sp,
            modifier = Modifier.padding(start = 4.dp)
        )

        // The applied headphone, with a remove action while one is set.
        Row(
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 66.dp)
                .clip(RoundedCornerShape(musicCorner(18.dp)))
                .background(MusicPalette.surface)
                .border(1.dp, MusicPalette.border.copy(alpha = 0.55f), RoundedCornerShape(musicCorner(18.dp)))
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                val current = active
                Text(
                    text = if (current != null) {
                        stringResource(Res.string.music_autoeq_applied, current.name)
                    } else {
                        stringResource(Res.string.music_autoeq_none)
                    },
                    color = MusicPalette.text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (current != null && current.sourceLabel.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = stringResource(Res.string.music_autoeq_source, current.sourceLabel),
                        color = MusicPalette.textMuted,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (active != null) {
                Spacer(Modifier.width(12.dp))
                AutoEqActionButton(
                    label = stringResource(Res.string.music_autoeq_remove),
                    onClick = { MusicAutoEq.removeProfile() }
                )
            }
        }

        if (!equalizerAvailable) {
            Text(
                text = stringResource(Res.string.music_autoeq_unsupported),
                color = MusicPalette.textMuted,
                fontSize = 11.5.sp,
                modifier = Modifier.padding(start = 4.dp)
            )
        }

        AutoEqSearchField(
            query = query,
            onQueryChange = { query = it },
        )

        val typed = query.trim()
        when {
            typed.isEmpty() -> Unit
            searching -> StatusText(stringResource(Res.string.music_autoeq_searching))
            searchError != null -> StatusText(autoEqErrorText(searchError!!))
            results.isEmpty() -> StatusText(stringResource(Res.string.music_autoeq_no_matches, typed))
        }
        applyError?.let { StatusText(autoEqErrorText(it)) }
        if (applyingKey != null) {
            StatusText(stringResource(Res.string.music_autoeq_applying))
        }

        results.take(AutoEqMaxVisibleResults).forEach { entry ->
            AutoEqResultRow(
                entry = entry,
                busy = applyingKey == entry.key,
                enabled = applyingKey == null,
                onClick = { applyEntry(entry) }
            )
        }
        if (results.size > AutoEqMaxVisibleResults) {
            StatusText(stringResource(Res.string.music_autoeq_more_results))
        }

        Text(
            text = stringResource(Res.string.music_autoeq_credit),
            color = MusicPalette.textMuted,
            fontSize = 10.5.sp,
            modifier = Modifier.padding(start = 4.dp, top = 4.dp)
        )
    }
}

@Composable
private fun AutoEqSearchField(query: String, onQueryChange: (String) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 52.dp)
            .clip(RoundedCornerShape(musicCorner(18.dp)))
            .background(if (focused) MusicPalette.surfaceFocused else MusicPalette.surface)
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) MusicPalette.text else MusicPalette.border.copy(alpha = 0.55f),
                shape = RoundedCornerShape(musicCorner(18.dp))
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            textStyle = TextStyle(
                color = MusicPalette.text,
                fontSize = 15.sp,
                fontFamily = MusicSans,
            ),
            cursorBrush = SolidColor(MusicPalette.accent),
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { focused = it.isFocused },
            decorationBox = { inner ->
                if (query.isEmpty()) {
                    Text(
                        text = stringResource(Res.string.music_autoeq_search_hint),
                        color = MusicPalette.textMuted,
                        fontSize = 15.sp,
                    )
                }
                inner()
            }
        )
    }
}

@Composable
private fun AutoEqResultRow(
    entry: MusicAutoEqEntry,
    busy: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .clip(RoundedCornerShape(musicCorner(18.dp)))
            .background(if (focused) MusicPalette.surfaceFocused else MusicPalette.surface)
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) MusicPalette.text else MusicPalette.border.copy(alpha = 0.55f),
                shape = RoundedCornerShape(musicCorner(18.dp))
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = entry.name,
                color = MusicPalette.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = entry.sourceLabel,
                color = MusicPalette.textMuted,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (busy) {
            Spacer(Modifier.width(12.dp))
            Text(
                text = stringResource(Res.string.music_autoeq_applying),
                color = MusicPalette.accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun AutoEqActionButton(label: String, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (focused) MusicPalette.text else MusicPalette.surface)
            .border(1.dp, if (focused) MusicPalette.text else MusicPalette.border, RoundedCornerShape(50))
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (focused) MusicPalette.background else MusicPalette.text,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun StatusText(text: String) {
    Text(
        text = text,
        color = MusicPalette.textMuted,
        fontSize = 11.5.sp,
        modifier = Modifier.padding(start = 4.dp)
    )
}

@Composable
private fun autoEqErrorText(error: MusicAutoEqError): String = stringResource(
    when (error) {
        MusicAutoEqError.OFFLINE -> Res.string.music_autoeq_error_offline
        MusicAutoEqError.NOT_FOUND -> Res.string.music_autoeq_error_not_found
        MusicAutoEqError.UNAVAILABLE -> Res.string.music_autoeq_error_unavailable
    }
)
