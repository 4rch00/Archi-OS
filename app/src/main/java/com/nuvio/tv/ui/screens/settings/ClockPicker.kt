@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.ClockFace
import com.nuvio.tv.ui.components.ClockStyle
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.theme.NuvioTheme

@Composable
internal fun ClockStyle.localizedName(): String = label?.let { stringResource(it) } ?: com.nuvio.tv.core.i18n.tr(word)

/** All clocks side by side, showing the real time. */
@Composable
internal fun ClockPickerDialog(chosen: ClockStyle, onChosen: (ClockStyle) -> Unit, onDismiss: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocusAfterFrames() }
    NuvioDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.clock_title),
        width = 860.dp,
        suppressFirstKeyUp = false,
        usePlatformDefaultWidth = false,
    ) {
        Column(
            Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()).padding(4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Alucard goes first, where everybody sees him.
            ClockStyle.entries.sortedBy { it != ClockStyle.ALUCARD && it != ClockStyle.HANGING }.chunked(5).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { style ->
                        ClockCard(style, style == chosen, Modifier.weight(1f).then(if (style == chosen) Modifier.focusRequester(focus) else Modifier)) { onChosen(style) }
                    }
                    // The last row is as wide as the others.
                    repeat(5 - row.size) { Box(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun ClockCard(style: ClockStyle, chosen: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Card(
        onClick = onClick,
        modifier = modifier.semantics { selected = chosen },
        colors = CardDefaults.colors(containerColor = NuvioTheme.colors.Background, focusedContainerColor = NuvioTheme.colors.Background),
        border = CardDefaults.border(
            border = if (chosen) Border(NuvioTheme.focusRing.border(1.dp), shape = shape) else Border.None,
            focusedBorder = Border(NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs), shape = shape),
        ),
        shape = CardDefaults.shape(shape),
        scale = CardDefaults.scale(focusedScale = 1f, pressedScale = 1f),
    ) {
        Column(Modifier.fillMaxWidth().padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.height(60.dp), contentAlignment = Alignment.Center) { ClockFace(style) }
            Text(
                style.localizedName(), style = MaterialTheme.typography.labelLarge, maxLines = 1,
                color = if (chosen) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextSecondary,
            )
        }
    }
}
