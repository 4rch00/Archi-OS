package com.nuvio.app.core.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import kotlin.time.Clock
import kotlinx.coroutines.delay

private const val MINUTE_MS = 60_000L
private const val CLOCK_PATTERN = "HH:mm dd.MM."

/** The local time, written after a pattern such as "HH:mm". */
internal expect fun formatNow(pattern: String): String

/** The time, and with [showDate] the day below it. Wakes up once a minute, exactly when it changes. */
@Composable
internal fun SidebarClock(showDate: Boolean, modifier: Modifier = Modifier) {
    val now by produceState(formatNow(CLOCK_PATTERN)) {
        while (true) {
            delay(MINUTE_MS - Clock.System.now().toEpochMilliseconds() % MINUTE_MS)
            value = formatNow(CLOCK_PATTERN)
        }
    }
    val tokens = MaterialTheme.nuvio
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = now.substringBefore(' '),
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
            color = tokens.colors.textPrimary,
            maxLines = 1,
        )
        if (showDate) {
            Text(
                text = now.substringAfter(' '),
                style = MaterialTheme.typography.labelSmall,
                color = tokens.colors.textMuted,
                maxLines = 1,
            )
        }
    }
}
