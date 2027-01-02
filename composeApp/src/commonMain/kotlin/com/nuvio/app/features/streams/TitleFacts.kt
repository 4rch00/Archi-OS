package com.nuvio.app.features.streams

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaDetailsRepository

/** What the page of sources tells about the title: rating, year, length, age and genres in one [line], and what it is about. */
internal class TitleFacts(val line: String, val about: String?)

internal val LocalTitleFacts = compositionLocalOf<TitleFacts?> { null }

/** [spoilers] off leaves out what happens in an episode. */
internal fun titleFacts(meta: MetaDetails, season: Int?, episode: Int?, spoilers: Boolean): TitleFacts {
    val part = if (season == null || episode == null) null else meta.videos.firstOrNull { it.season == season && it.episode == episode }
    val rating = part?.rating?.takeIf { it > 0 }?.let { ((it * 10).toInt() / 10.0).toString() } ?: meta.imdbRating
    return TitleFacts(
        line = listOfNotNull(
            rating?.takeIf { it.isNotBlank() && it != "0" && it != "0.0" }?.let { "★ $it" },
            meta.releaseInfo?.take(4),
            part?.runtime?.takeIf { it > 0 }?.let { "$it min" } ?: meta.runtime,
            meta.ageRating,
            meta.genres.take(3).joinToString(", "),
        ).filter(String::isNotBlank).joinToString("  ·  "),
        about = (if (part == null) meta.description else part.overview.takeIf { spoilers } ?: meta.description)?.trim()?.takeIf(String::isNotEmpty),
    )
}

@Composable
internal fun rememberTitleFacts(type: String, id: String, season: Int?, episode: Int?, spoilers: Boolean): TitleFacts? {
    var meta by remember(type, id) { mutableStateOf(MetaDetailsRepository.peek(type, id)) }
    LaunchedEffect(type, id) {
        if (meta == null) meta = runCatchingUnlessCancelled { MetaDetailsRepository.fetch(type, id) }.getOrNull()
    }
    return remember(meta, season, episode, spoilers) { meta?.let { titleFacts(it, season, episode, spoilers) } }
}

@Composable
internal fun TitleFactsBlock(modifier: Modifier = Modifier, lines: Int = 2) {
    val facts = LocalTitleFacts.current ?: return
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (facts.line.isNotEmpty()) {
            Text(facts.line, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        facts.about?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = lines, overflow = TextOverflow.Ellipsis)
        }
    }
}
