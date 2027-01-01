package com.nuvio.app.features.home.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.app.core.device.DevicePower
import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.PosterServices
import com.nuvio.app.features.tmdb.TmdbService
import com.nuvio.app.features.tmdb.TmdbSettingsRepository
import com.nuvio.app.features.tmdb.buildTmdbUrl
import kotlin.time.Clock

private val Gold = Color(0xFFFFCB45)
private val Plate = Color(0xB3101014)

/** The streaming service and the rating, at the top left: the watched mark has the right, a logo the bottom. */
@Composable
internal fun BoxScope.PosterSigns(item: MetaPreview) {
    if (!PosterServices.on || DevicePower.level == DevicePower.Level.WEAK) return
    val kind = when (item.type) { "movie" -> "movie"; "series", "tv", "anime" -> "tv"; else -> null }
    val key = "$kind:${item.id}"
    if (kind != null && PosterServices.sign(key) == null) LaunchedEffect(key) {
        val own = TmdbSettingsRepository.effectiveApiKey()
        if (own.isBlank()) return@LaunchedEffect
        PosterServices.look(key, Clock.System.now().epochSeconds / 86_400) {
            TmdbService.ensureTmdbId(item.id, item.type)?.let { id -> runCatching { httpGetText(buildTmdbUrl("$kind/$id/watch/providers", own)) }.getOrNull() }
        }
    }
    // A poster from the user's own poster service already carries its ratings.
    val rating = item.imdbRating?.toDoubleOrNull()?.takeIf { it > 0 && (item.rawPosterUrl == null || item.rawPosterUrl == item.poster) }
    val service = PosterServices.sign(key)?.ifEmpty { null }
    if (rating == null && service == null) return
    Row(Modifier.align(Alignment.TopStart).padding(7.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (service != null) AsyncImage("https://image.tmdb.org/t/p/w92$service", contentDescription = null, modifier = Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)))
        if (rating != null) Row(
            Modifier.clip(RoundedCornerShape(6.dp)).background(Plate).padding(horizontal = 5.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Star, null, tint = Gold, modifier = Modifier.size(12.dp))
            Text(((rating * 10).toInt() / 10.0).toString(), color = Color.White, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}
