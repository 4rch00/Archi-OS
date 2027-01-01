package com.nuvio.tv.ui.components

import android.app.ActivityManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.nuvio.tv.core.i18n.tr
import com.nuvio.tv.core.tmdb.TmdbKey
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.ui.screens.settings.SettingsToggleRow
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val Gold = Color(0xFFFFCB45)
private val Plate = Color(0xB3101014)

/** Small TVs keep their posters plain. */
private var carries = false

internal fun startPosterSigns(context: Context) {
    val store = context.applicationContext.getSharedPreferences("poster_signs", Context.MODE_PRIVATE)
    carries = (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.isLowRamDevice == false
    PosterServices.start(Locale.getDefault().country, store.getString("known", null), today()) { store.edit().putString("known", it).apply() }
}

private fun today() = System.currentTimeMillis() / 86_400_000

/** The streaming service at the top left, the rating at the top right, beside the watched mark where there is one. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun BoxScope.PosterSigns(item: MetaPreview, watched: Boolean = false) {
    if (!carries || !PosterServices.on) return
    val kind = when (item.apiType) { "movie" -> "movie"; "series", "tv", "anime" -> "tv"; else -> null }
    val key = "$kind:${item.id}"
    if (kind != null && PosterServices.sign(key) == null) LaunchedEffect(key) {
        val own = TmdbKey.value
        if (own.isNotBlank()) PosterServices.look(key, today()) { withContext(Dispatchers.IO) { ask(kind, item.id, own) } }
    }
    // A poster from the user's own poster service already carries its ratings.
    val rating = item.imdbRating?.takeIf { it > 0 && (item.rawPosterUrl == null || item.rawPosterUrl == item.poster) }
    val service = PosterServices.sign(key)?.ifEmpty { null }
    if (rating == null && service == null) return
    if (service != null) AsyncImage("https://image.tmdb.org/t/p/w92$service", contentDescription = null, modifier = Modifier.align(Alignment.TopStart).padding(7.dp).zIndex(2f).size(21.dp).clip(RoundedCornerShape(6.dp)))
    if (rating != null) Row(
        Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = if (watched) 36.dp else 7.dp).zIndex(2f).clip(RoundedCornerShape(6.dp)).background(Plate).padding(horizontal = 5.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Star, null, tint = Gold, modifier = Modifier.size(11.dp))
        Text(((rating * 10).toInt() / 10.0).toString(), color = Color.White, fontSize = 10.sp, lineHeight = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

private val inId = Regex("tt\\d+|\\d+")

private fun ask(kind: String, id: String, key: String): String? {
    val own = inId.find(id.removePrefix("tmdb:"))?.value ?: return null
    val number = if (!own.startsWith("tt")) own else
        load("find/$own?external_source=imdb_id&api_key=$key")?.let { runCatching { org.json.JSONObject(it).getJSONArray("${kind}_results").getJSONObject(0).getInt("id").toString() }.getOrNull() } ?: return null
    return load("$kind/$number/watch/providers?api_key=$key")
}

internal fun tmdbText(path: String): String? = load(path)

private fun load(path: String): String? = runCatching {
    (URL("https://api.themoviedb.org/3/$path").openConnection() as HttpURLConnection).run {
        connectTimeout = 6_000
        readTimeout = 8_000
        try { if (responseCode == 200) inputStream.bufferedReader().use { it.readText() } else null } finally { disconnect() }
    }
}.getOrNull()

@Composable
internal fun PosterSignsRow() {
    SettingsToggleRow(
        title = tr("Signs on posters"),
        subtitle = tr("The streaming service on the left, the rating on the right. The services come from JustWatch by way of TMDB and need your TMDB key. Weak devices leave them out."),
        checked = PosterServices.on,
        onToggle = { PosterServices.change(!PosterServices.on) },
    )
}
