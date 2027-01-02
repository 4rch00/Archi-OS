package com.nuvio.tv.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import com.nuvio.tv.core.tmdb.TmdbKey
import com.nuvio.tv.domain.model.MetaPreview
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val found = mutableStateMapOf<String, String>()

/** The ordinary poster of a title, for one that came without a picture or whose picture does not load. Null: nobody has one. */
@Composable
internal fun sparePoster(item: MetaPreview): String? {
    if (item.id.startsWith("tt")) return "https://images.metahub.space/poster/medium/${item.id.substringBefore(':')}/img"
    if (!item.poster.isNullOrBlank()) return null
    val kind = when (item.apiType) { "movie" -> "movie"; "series", "tv", "anime" -> "tv"; else -> return null }
    val number = item.id.removePrefix("tmdb:").substringBefore(':').toIntOrNull() ?: return null
    val key = "$kind/$number"
    if (key !in found) LaunchedEffect(key) {
        val own = TmdbKey.value
        if (own.isBlank()) return@LaunchedEffect
        withContext(Dispatchers.IO) { tmdbText("$key?api_key=$own") }?.let { text ->
            found[key] = runCatching { org.json.JSONObject(text).optString("poster_path") }.getOrNull()?.takeIf { it.startsWith("/") }.orEmpty()
        }
    }
    return found[key]?.ifEmpty { null }?.let { "https://image.tmdb.org/t/p/w500$it" }
}
