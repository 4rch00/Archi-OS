package com.nuvio.app.features.iptv

import com.nuvio.app.core.i18n.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.nuvio.app.SafeEffect as LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * Small bottom-right loading pill, shown anywhere in the app while the Live TV
 * playlist or EPG cache is filling. Replaces the old blocking loading card.
 */
@Composable
internal fun IptvLoadingPill(modifier: Modifier = Modifier) {
    // With channels on screen, a check that runs by itself stays quiet; the saved list is there in a moment.
    var waited by remember { mutableStateOf(false) }
    LaunchedEffect(IptvSession.loading) {
        waited = false
        if (IptvSession.loading) { delay(1_500); waited = true }
    }
    if (!IptvSession.loading) { FailedPill(modifier); return }
    // A source that has nothing on screen yet is always worth a word.
    val fresh = remember(IptvSession.loadCount, IptvSession.loadingSources) {
        val there = IptvSession.guide.channels.mapTo(HashSet()) { it.sourceId }
        IptvSession.loadingSources.any { it !in there }
    }
    if (!waited || (!IptvSession.askedFor && !fresh && IptvSession.guide.channels.isNotEmpty())) return
    val progress = IptvSession.progress
    val percent = ((progress?.fraction ?: 0f) * 100f).toInt().coerceIn(0, 100)

    Row(
        modifier.clip(RoundedCornerShape(999.dp))
            .background(Color(0xF21A1A22))
            .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(999.dp))
            .padding(horizontal = 17.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(19.dp),
            color = Color(0xFFFF3B5C),
            strokeWidth = 2.4.dp,
        )
        Column(Modifier.widthIn(max = 360.dp)) {
            Text(
                progress?.title ?: tr("Loading playlist"),
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                progress?.detail ?: tr("Reading your Live TV sources"),
                fontSize = 11.5.sp,
                color = Color(0xFFB6BCCB),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            "$percent%",
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Bold,
            color = Color(0xFFFF6B86),
        )
    }
}

/** Your own sources that could not be read, for a while after the load; the page Sources keeps saying so. */
@Composable
private fun FailedPill(modifier: Modifier) {
    val failed = IptvSession.states.filterValues { it is IptvSourceState.Failed }
    var gone by remember { mutableStateOf(emptySet<String>()) }
    val names = remember(failed.keys, gone) {
        if (failed.isEmpty()) emptyList() else IptvSourceStore.load().filter { it.kind != "addon" && it.enabled && it.id in failed && it.id !in gone }
    }
    val first = names.firstOrNull() ?: return
    LaunchedEffect(names.map { it.id }) { delay(15_000); gone = gone + names.map { it.id } }
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).background(Color(0xF21A1A22)).border(1.dp, Color(0x66FF8A9B), RoundedCornerShape(16.dp))
            .padding(horizontal = 17.dp, vertical = 11.dp).widthIn(max = 380.dp),
    ) {
        Text(tr("{0} could not be read", first.name), fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text((failed[first.id] as IptvSourceState.Failed).reason, fontSize = 11.5.sp, color = Color(0xFFB6BCCB))
    }
}
