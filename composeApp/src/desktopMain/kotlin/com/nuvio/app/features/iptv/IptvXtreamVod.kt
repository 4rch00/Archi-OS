package com.nuvio.app.features.iptv

import java.io.InputStream
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * On-demand catalogues through the Xtream Codes JSON API.
 *
 * The desktop app used to read movies and series only out of the `get.php?type=m3u_plus` text
 * playlist. That export is a partial catalogue: providers commonly leave series out of it and
 * truncate huge lists, which is why a phone showing 63k titles and every series showed ~20k movies
 * and no series here. The API returns both catalogues in full, and is what the TV and mobile apps
 * read.
 */
internal object IptvXtreamVod {
    /**
     * Series episodes are fetched one series at a time when it is opened, so this is how many
     * series keep their episodes in the guide cache. Unbounded would mean re-downloading every
     * series on every refresh, which providers answer with HTTP 429.
     */
    private const val EPISODE_CACHE_LIMIT = 40

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    /**
     * Reads [kind]'s whole catalogue for [source].
     *
     * Returns null when the response is not a usable JSON array (an HTML login page, or a provider
     * that refuses the API), so the caller can fall back to the M3U playlist.
     */
    fun load(
        source: IptvSource,
        kind: VodKind,
        formats: List<String>,
        open: (String) -> InputStream,
    ): List<VodItem>? {
        val base = baseUrl(source) ?: return null
        val categoryAction = if (kind == VodKind.MOVIE) "get_vod_categories" else "get_series_categories"
        val listAction = if (kind == VodKind.MOVIE) "get_vod_streams" else "get_series"

        val categories = fetchArray(open, "$base&action=$categoryAction")
            ?.mapNotNull { c -> c.str("category_id")?.let { id -> id to (c.str("category_name") ?: "Other") } }
            ?.toMap()
            .orEmpty()

        val rows = fetchArray(open, "$base&action=$listAction") ?: return null
        val extension = containerExtension(formats)
        val items = ArrayList<VodItem>(rows.size)
        rows.forEachIndexed { index, row ->
            val name = row.str("name")?.trim()?.ifBlank { null }
                ?: row.str("title")?.trim()?.ifBlank { null }
                ?: return@forEachIndexed
            val id = if (kind == VodKind.MOVIE) row.str("stream_id") else row.str("series_id")
            val idValue = id ?: return@forEachIndexed
            val categoryId = row.str("category_id") ?: ""
            items += VodItem(
                key = source.id + ":xtream:" + IptvLoader.stableId("vod|$kind|$idValue"),
                sourceId = source.id,
                sourceName = source.name,
                name = name,
                logo = row.str("stream_icon") ?: row.str("cover"),
                group = categoryId.let(categories::get) ?: "Other",
                number = index + 1,
                // A series has no single URL; its episodes carry the links. Keeping the extension
                // here would make the series play as if it were a movie.
                url = if (kind == VodKind.MOVIE) streamUrl(source, idValue, extension, series = false) else "",
                headers = emptyMap(),
                drm = null,
                // Movies carry their length in the row; a series' episodes carry theirs.
                durationSeconds = if (kind == VodKind.MOVIE) {
                    row.str("duration_secs")?.toIntOrNull()
                        ?: row.str("duration")?.toEpisodeSeconds()
                } else {
                    null
                },
                kind = kind,
                seriesId = if (kind == VodKind.SERIES) idValue else "",
                categoryId = categoryId,
                year = yearInText(row.str("releasedate") ?: row.str("releaseDate") ?: row.str("released"))
                    ?: yearInName(name),
                rating = row.str("rating")?.toDoubleOrNull(),
                genre = row.str("genre"),
                tmdbId = (row.str("tmdb_id") ?: row.str("tmdbId") ?: "").validTmdbId(),
                imdbId = row.str("imdb_id") ?: row.str("imdbId") ?: "",
                addedEpochSec = row.str("added")?.toLongOrNull() ?: 0L,
                backdrop = backdropOf(row),
                plot = row.str("plot")?.trim()?.ifBlank { null },
            )
        }
        return items.distinctBy { it.key }
    }

    /**
     * Episodes of one series, flattened from `get_series_info`'s nested
     * `episodes: { season: [ ... ] }` object.
     *
     * The season is taken from the entry's own `season` field, then the map key, then 1; the
     * episode number from `episode_num`, then the position in the season.
     */
    fun episodes(
        source: IptvSource,
        seriesId: String,
        formats: List<String>,
        open: (String) -> InputStream,
    ): List<VodEpisode> {
        val base = baseUrl(source) ?: return emptyList()
        val encodedId = URLEncoder.encode(seriesId, StandardCharsets.UTF_8)
        val root = fetch(open, "$base&action=get_series_info&series_id=$encodedId") as? JsonObject
            ?: return emptyList()
        val seasons = root["episodes"] as? JsonObject ?: return emptyList()
        val extension = containerExtension(formats)
        val episodes = ArrayList<VodEpisode>()
        for ((seasonKey, value) in seasons) {
            val entries = value as? JsonArray ?: continue
            val seasonFallback = seasonKey.toIntOrNull() ?: 1
            entries.forEachIndexed { index, entry ->
                val id = entry.str("id") ?: entry.str("episode_id") ?: return@forEachIndexed
                val season = entry.str("season")?.toIntOrNull() ?: seasonFallback
                val number = entry.str("episode_num")?.toIntOrNull() ?: (index + 1)
                val title = entry.str("title")?.trim()?.ifBlank { null } ?: "Episode $number"
                val ext = entry.str("container_extension") ?: extension
                val info = (entry as? JsonObject)?.get("info") as? JsonObject
                episodes += VodEpisode(
                    season = season,
                    number = number,
                    title = title,
                    url = streamUrl(source, id, ext, series = true),
                    durationSeconds = info?.str("duration")?.toEpisodeSeconds()
                        ?: entry.str("duration")?.toEpisodeSeconds(),
                    plot = info?.str("plot")?.trim()?.ifBlank { null }
                        ?: entry.str("plot")?.trim()?.ifBlank { null },
                    image = info?.str("movie_image") ?: entry.str("image"),
                )
            }
        }
        return episodes.sortedWith(compareBy(VodEpisode::season, VodEpisode::number))
    }

    /** Keeps the most recent [EPISODE_CACHE_LIMIT] series' episodes, dropping the rest. */
    fun trimEpisodeCache(items: List<VodItem>): List<VodItem> {
        val withEpisodes = items.withIndex().filter { it.value.episodes.isNotEmpty() }
        if (withEpisodes.size <= EPISODE_CACHE_LIMIT) return items
        val keep = withEpisodes.takeLast(EPISODE_CACHE_LIMIT).map { it.index }.toSet()
        return items.mapIndexed { index, item ->
            if (item.episodes.isEmpty() || index in keep) item else item.copy(episodes = emptyList())
        }
    }

    private fun baseUrl(source: IptvSource): String? {
        val base = source.url.trim().trimEnd('/')
        if (!base.startsWith("http://") && !base.startsWith("https://")) return null
        fun encoded(value: String) = URLEncoder.encode(value, StandardCharsets.UTF_8)
        return "$base/player_api.php?username=${encoded(source.username)}&password=${encoded(source.password)}"
    }

    private fun streamUrl(source: IptvSource, id: String, extension: String, series: Boolean): String {
        val base = source.url.trim().trimEnd('/')
        fun encoded(value: String) = URLEncoder.encode(value, StandardCharsets.UTF_8)
        // Episodes are served under /series/ and movies under /movie/. Using /movie/ for an
        // episode id returns an error, which is why episodes would not play.
        val path = if (series) "series" else "movie"
        return "$base/$path/${encoded(source.username)}/" +
            "${encoded(source.password)}/$id.$extension"
    }

    /**
     * Xtream serves VOD as `movie/<user>/<pass>/<id>.<ext>`. Using one of the account's allowed
     * formats keeps playback working on panels that serve only mp4 or only m3u8.
     */
    private fun containerExtension(allowed: List<String>): String = when {
        allowed.isEmpty() -> "mp4"
        "mp4" in allowed -> "mp4"
        "mkv" in allowed -> "mkv"
        "m3u8" in allowed -> "m3u8"
        else -> allowed.first()
    }

    private fun fetchArray(open: (String) -> InputStream, url: String): JsonArray? =
        fetch(open, url) as? JsonArray

    private fun fetch(open: (String) -> InputStream, url: String): JsonElement? = runCatching {
        open(url).use { input ->
            json.parseToJsonElement(input.reader(Charsets.UTF_8).readText())
        }
    }.getOrNull()

    private fun JsonElement.str(key: String): String? =
        ((this as? JsonObject)?.get(key) as? JsonPrimitive)
            ?.content?.takeIf { it.isNotBlank() && it != "null" }

    /**
     * [base] with what `get_series_info`'s own "info" object reports about the series, filled in
     * where the catalogue row had nothing (poster, backdrop, synopsis, ids…). Returns [base]
     * unchanged when the provider answers nothing usable.
     */
    fun seriesDetails(
        source: IptvSource,
        seriesId: String,
        base: VodItem,
        open: (String) -> InputStream,
    ): VodItem {
        val baseUrl = baseUrl(source) ?: return base
        val encodedId = URLEncoder.encode(seriesId, StandardCharsets.UTF_8)
        val root = fetch(open, "$baseUrl&action=get_series_info&series_id=$encodedId") as? JsonObject
            ?: return base
        val info = root["info"] as? JsonObject ?: return base
        return base.copy(
            name = info.str("name") ?: info.str("title") ?: base.name,
            logo = info.str("cover") ?: base.logo,
            year = yearInText(info.str("releasedate") ?: info.str("releaseDate") ?: info.str("released"))
                ?: base.year,
            rating = info.str("rating")?.toDoubleOrNull() ?: base.rating,
            genre = info.str("genre") ?: base.genre,
            tmdbId = info.str("tmdb_id").validTmdbId().takeIf { it.isNotBlank() } ?: base.tmdbId.validTmdbId(),
            imdbId = info.str("imdb_id")?.takeIf { it.isNotBlank() } ?: base.imdbId,
            backdrop = backdropOf(info) ?: base.backdrop,
            plot = info.str("plot")?.trim()?.ifBlank { null } ?: base.plot,
        )
    }

    /** A release year at the start of a date ("2024-03-01"), or null when there is none. */
    internal fun yearInText(text: String?): Int? {
        val year = text?.trim()?.take(4)?.takeIf { it.all(Char::isDigit) }?.toIntOrNull() ?: return null
        return year.takeIf { it in 1900..2100 }
    }

    /** Wide artwork: a series row's `backdrop_path` is a string on some panels, an array on others. */
    private fun backdropOf(row: JsonElement): String? = when (val value = (row as? JsonObject)?.get("backdrop_path")) {
        is JsonPrimitive -> value.content.takeIf { it.isNotBlank() && it != "null" }
        is JsonArray -> value.firstNotNullOfOrNull {
            (it as? JsonPrimitive)?.content?.takeIf { url -> url.isNotBlank() && url != "null" }
        }
        else -> null
    }
}

private val yearInNamePattern = Regex("""\b(19\d{2}|20\d{2})\b""")

/** The release year in a provider title ("Movie (2024) 4K" → 2024), or null when there is none. */
internal fun yearInName(name: String): Int? =
    yearInNamePattern.findAll(name).lastOrNull()?.groupValues?.get(1)?.toIntOrNull()

/** Xtream reports durations as seconds, as "HH:MM:SS", or as "00:45:00". */
private fun String.toEpisodeSeconds(): Int? {
    val text = trim()
    if (text.isEmpty()) return null
    if (':' !in text) return text.toIntOrNull()
    val parts = text.split(':').mapNotNull { it.toIntOrNull() }
    if (parts.size < 2) return null
    return parts.fold(0) { total, part -> total * 60 + part }
}
