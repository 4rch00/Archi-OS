package com.nuvio.app.core.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import kotlin.time.Clock
import kotlinx.coroutines.delay

private const val MINUTE_MS = 60_000L

/** The local time, written after a pattern such as "HH:mm". */
internal expect fun formatNow(pattern: String): String

/**
 * The time under the icons, always in the same place; the opened menu adds the day in words beside it.
 * [narrow] is the width of the closed menu. Wakes up once a minute, exactly when the time changes.
 */
@Composable
internal fun SidebarClock(expanded: Boolean, narrow: Dp, modifier: Modifier = Modifier) {
    val pattern = if (Locale.current.language == "de") "HH:mm|EEEE|d. MMMM" else "HH:mm|EEEE|d MMMM"
    val now by produceState(formatNow(pattern), pattern) {
        while (true) {
            value = formatNow(pattern)
            delay(MINUTE_MS - Clock.System.now().toEpochMilliseconds() % MINUTE_MS)
        }
    }
    val (time, weekday, date) = now.split('|')
    val tokens = MaterialTheme.nuvio
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(narrow), contentAlignment = Alignment.Center) {
            Text(
                text = time,
                // Digits of one width, so the time does not twitch when it changes.
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                color = tokens.colors.textPrimary,
                maxLines = 1,
                softWrap = false,
            )
        }
        AnimatedVisibility(expanded, enter = fadeIn(tween(160, delayMillis = 80)), exit = fadeOut(tween(80))) {
            Column {
                Text(weekday, style = MaterialTheme.typography.labelLarge, color = tokens.colors.textPrimary, maxLines = 1, softWrap = false)
                Text(date, style = MaterialTheme.typography.labelMedium, color = tokens.colors.textMuted, maxLines = 1, softWrap = false)
            }
        }
    }
}
