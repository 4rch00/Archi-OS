package com.nuvio.app.music

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/**
 * A small status pill at the top of the Music section while an import is running: the service and how far it has got,
 * and a short "finished" when it ends. It takes no taps and no room, so the page under it stays usable. It goes
 * away while [hidden] is true (the header buttons are showing) and comes back after.
 */
@Composable
internal fun MusicImportStatusPill(modifier: Modifier = Modifier, hidden: Boolean = false) {
    val running by MusicImportTracker.running.collectAsState()
    var finished by remember { mutableStateOf<ImportOutcome?>(null) }
    var wasRunning by remember { mutableStateOf(false) }
    val busy = running.isNotEmpty()
    LaunchedEffect(busy) {
        if (busy) {
            wasRunning = true
            finished = null
        } else if (wasRunning) {
            wasRunning = false
            // the import wrote how it ended just before it left the running list
            finished = MusicImportHistory.latest()
                ?.takeIf { System.currentTimeMillis() - it.at < 20_000L }
                ?.outcome ?: ImportOutcome.DONE
            delay(if (finished == ImportOutcome.FAILED) 4_500L else 2_600L)
            finished = null
        }
    }
    val current = running.firstOrNull()
    AnimatedVisibility(
        visible = !hidden && (current != null || finished != null),
        enter = fadeIn() + slideInVertically { -it / 2 },
        exit = fadeOut(),
        modifier = modifier
    ) {
        val text = when {
            current == null -> stringResource(
                when (finished) {
                    ImportOutcome.FAILED -> Res.string.music_import_pill_failed
                    ImportOutcome.STOPPED -> Res.string.music_import_pill_stopped
                    else -> Res.string.music_import_pill_done
                }
            )
            current.total > 0 -> stringResource(Res.string.music_import_pill_progress, current.source, current.done, current.total)
            else -> stringResource(Res.string.music_import_pill_start, current.source)
        }
        Row(
            Modifier
                .clip(RoundedCornerShape(50))
                .background(Color(0xE6232327))
                .padding(horizontal = 12.dp, vertical = 5.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (current == null) {
                Box(
                    Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(importOutcomeColor(finished ?: ImportOutcome.DONE))
                )
            }
            if (current != null) {
                if (current.total > 0) {
                    CircularProgressIndicator(
                        progress = { importFraction(current.done, current.total) },
                        modifier = Modifier.size(12.dp),
                        strokeWidth = 1.6.dp,
                        color = MusicPalette.accent,
                        trackColor = Color(0x33FFFFFF)
                    )
                } else {
                    CircularProgressIndicator(
                        modifier = Modifier.size(12.dp),
                        strokeWidth = 1.6.dp,
                        color = MusicPalette.accent,
                        trackColor = Color(0x33FFFFFF)
                    )
                }
            }
            Text(
                text = text,
                color = Color.White.copy(alpha = 0.92f),
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}
