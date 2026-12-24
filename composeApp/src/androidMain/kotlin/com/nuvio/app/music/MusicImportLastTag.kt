package com.nuvio.app.music

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** The tone of an import's outcome tag, shared by the tag and the status pill. */
internal fun importOutcomeColor(outcome: ImportOutcome): Color = when (outcome) {
    ImportOutcome.DONE -> MusicPalette.accentTeal
    ImportOutcome.STOPPED -> Color(0xFFE0A93B)
    ImportOutcome.FAILED -> MusicPalette.error
}

/**
 * A small tag on an import's card that says how the last import of [source] ended, and when: finished, stopped or
 * failed. It stays while nothing is importing and is hidden while [source] is running, or before there has been one.
 */
@Composable
internal fun ImportLastTag(source: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { MusicImportHistory.init(context) }
    val all by MusicImportHistory.all.collectAsState()
    val running by MusicImportTracker.running.collectAsState()
    val last = all[source] ?: return
    if (running.any { it.source == source }) return

    val ago = if (System.currentTimeMillis() - last.at < DateUtils.MINUTE_IN_MILLIS) {
        stringResource(Res.string.music_import_tag_just_now)
    } else {
        DateUtils.getRelativeTimeSpanString(last.at, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
    }
    val head = stringResource(
        when (last.outcome) {
            ImportOutcome.DONE -> Res.string.music_import_tag_done
            ImportOutcome.STOPPED -> Res.string.music_import_tag_stopped
            ImportOutcome.FAILED -> Res.string.music_import_tag_failed
        },
        ago
    )
    val counts = if (last.total > 0 && last.outcome != ImportOutcome.FAILED) {
        stringResource(Res.string.music_import_tag_counts, last.matched, last.total)
    } else {
        null
    }
    val tone = importOutcomeColor(last.outcome)
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(tone.copy(alpha = 0.14f))
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(tone))
        Text(
            text = if (counts != null) "$head  ·  $counts" else head,
            color = tone,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
