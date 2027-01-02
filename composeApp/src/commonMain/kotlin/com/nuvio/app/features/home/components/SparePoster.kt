package com.nuvio.app.features.home.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.tmdb.TmdbService
import com.nuvio.app.features.tmdb.TmdbSettingsRepository
import com.nuvio.app.features.tmdb.buildTmdbUrl

private val found = mutableStateMapOf<String, String>()
private val inAnswer = Regex("\"poster_path\"\\s*:\\s*\"(/[^\"]+)\"")

/** The ordinary poster of a title, for one that came without a picture or whose picture does not load. Null: nobody has one. */
@Composable
internal fun sparePoster(item: MetaPreview): String? {
    if (item.id.startsWith("tt")) return "https://images.metahub.space/poster/medium/${item.id.substringBefore(':')}/img"
    if (!item.poster.isNullOrBlank()) return null
    val kind = when (item.type) { "movie" -> "movie"; "series", "tv", "anime" -> "tv"; else -> return null }
    val key = "$kind:${item.id}"
    if (key !in found) LaunchedEffect(key) {
        val own = TmdbSettingsRepository.effectiveApiKey()
        if (own.isBlank()) return@LaunchedEffect
        val id = TmdbService.ensureTmdbId(item.id, item.type) ?: return@LaunchedEffect
        runCatching { httpGetText(buildTmdbUrl("$kind/$id", own)) }.getOrNull()?.let { found[key] = inAnswer.find(it)?.groupValues?.get(1).orEmpty() }
    }
    return found[key]?.ifEmpty { null }?.let { "https://image.tmdb.org/t/p/w500$it" }
}
