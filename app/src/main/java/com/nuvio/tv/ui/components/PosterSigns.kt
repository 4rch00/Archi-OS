package com.nuvio.tv.ui.components

import android.app.ActivityManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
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

/** Small TVs keep their posters plain. */
private var carries = false

internal fun startPosterSigns(context: Context) {
    val store = context.applicationContext.getSharedPreferences("poster_signs", Context.MODE_PRIVATE)
    carries = (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.isLowRamDevice == false
    PosterServices.start(Locale.getDefault().country, store.getString("known", null), today()) { store.edit().putString("known", it).apply() }
}

private fun today() = System.currentTimeMillis() / 86_400_000

/** Under the poster: the streaming service and the rating. The line is always as high, so a row does not jump when the service is known. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun PosterSigns(item: MetaPreview, modifier: Modifier = Modifier) {
    if (!carries || !PosterServices.on) return
    val kind = when (item.apiType) { "movie" -> "movie"; "series", "tv", "anime" -> "tv"; else -> null }
    if (kind == null) return
    val key = "$kind:${item.id}"
    if (PosterServices.sign(key) == null) LaunchedEffect(key) {
        val own = TmdbKey.value
        if (own.isNotBlank()) PosterServices.look(key, today()) { withContext(Dispatchers.IO) { ask(kind, item.id, own) } }
    }
    // A poster from the user's own poster service already carries its ratings.
    val rating = item.imdbRating?.takeIf { it > 0 && (item.rawPosterUrl == null || item.rawPosterUrl == item.poster) }
    val service = PosterServices.sign(key)?.ifEmpty { null }
    Row(modifier.fillMaxWidth().height(22.dp).padding(horizontal = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
        if (service != null) AsyncImage("https://image.tmdb.org/t/p/w154$service", contentDescription = null, modifier = Modifier.size(19.dp).clip(RoundedCornerShape(5.dp)))
        if (rating != null) {
            Icon(Icons.Rounded.Star, null, tint = Gold, modifier = Modifier.size(14.dp))
            Text(((rating * 10).toInt() / 10.0).toString(), color = Color(0xFFF0F0F0), fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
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
        subtitle = tr("The streaming service and the rating under each poster. The services come from JustWatch by way of TMDB and need your TMDB key. Weak devices leave them out."),
        checked = PosterServices.on,
        onToggle = { PosterServices.change(!PosterServices.on) },
    )
}
