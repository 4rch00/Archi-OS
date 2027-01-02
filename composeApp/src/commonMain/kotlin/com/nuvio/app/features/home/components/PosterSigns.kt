package com.nuvio.app.features.home.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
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
import com.nuvio.app.core.ui.NuvioAsyncImage as AsyncImage
import com.nuvio.app.core.device.DevicePower
import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.PosterServices
import com.nuvio.app.features.tmdb.TmdbService
import com.nuvio.app.features.tmdb.TmdbSettingsRepository
import com.nuvio.app.features.tmdb.buildTmdbUrl
import kotlin.time.Clock

private val Gold = Color(0xFFFFCB45)

/** Under the poster: the streaming service and the rating. The line is always as high, so a row does not jump when the service is known. */
@Composable
internal fun PosterSigns(item: MetaPreview, modifier: Modifier = Modifier) {
    if (!PosterServices.on || DevicePower.level == DevicePower.Level.WEAK) return
    val kind = when (item.type) { "movie" -> "movie"; "series", "tv", "anime" -> "tv"; else -> null }
    if (kind == null) return
    val key = "$kind:${item.id}"
    if (PosterServices.sign(key) == null) LaunchedEffect(key) {
        val own = TmdbSettingsRepository.effectiveApiKey()
        if (own.isBlank()) return@LaunchedEffect
        PosterServices.look(key, Clock.System.now().epochSeconds / 86_400) {
            TmdbService.ensureTmdbId(item.id, item.type)?.let { id -> runCatching { httpGetText(buildTmdbUrl("$kind/$id/watch/providers", own)) }.getOrNull() }
        }
    }
    // A poster from the user's own poster service already carries its ratings.
    val rating = item.imdbRating?.toDoubleOrNull()?.takeIf { it > 0 && (item.rawPosterUrl == null || item.rawPosterUrl == item.poster) }
    val service = PosterServices.sign(key)?.ifEmpty { null }
    Row(modifier.fillMaxWidth().height(22.dp), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
        if (service != null) AsyncImage("https://image.tmdb.org/t/p/w154$service", contentDescription = null, modifier = Modifier.size(20.dp).clip(RoundedCornerShape(5.dp)))
        if (rating != null) {
            Icon(Icons.Rounded.Star, null, tint = Gold, modifier = Modifier.size(15.dp))
            Text(((rating * 10).toInt() / 10.0).toString(), color = Color(0xFFF0F0F0), fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}
