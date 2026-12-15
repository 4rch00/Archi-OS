package com.nuvio.app.features.iptv

import com.nuvio.app.core.poster.CustomPosterScreen
import com.nuvio.app.core.poster.CustomPosterUrlRepository
import com.nuvio.app.core.poster.CustomPosterUrlResolver
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.tmdb.TmdbService
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** What Nuvio's own metadata knows about an On Demand title, kept on this computer. */
@Serializable
internal data class VodMeta(
    val poster: String? = null,
    val backdrop: String? = null,
    val overview: String? = null,
    val year: Int? = null,
    val rating: Double? = null,
    val tmdbId: String = "",
    val fetchedAtMs: Long = 0L,
    /** The matched title's meta id (its imdb id when known), for the standard details page. */
    val matchedId: String = "",
    val imdbId: String = "",
    val genres: String = "",
    val name: String = "",
)

/**
 * The metadata Nuvio's own rows show, matched to a provider title: its addon meta (by the
 * provider's TMDB/IMDb id when sent, else by a TMDB title search's id), with TMDB's own facts
 * as the fallback. Answers are kept in a small file here (30 days), misses included, so
 * scrolling a catalogue doesn't ask twice. Without addons or a TMDB key this finds nothing
 * beyond what the provider sent.
 */
internal object IptvVodMetadata {
    private const val TTL_MS = 30L * 24 * 60 * 60 * 1000

    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()
    private var memory: MutableMap<String, VodMeta>? = null

    /** The cached TMDB answer for [item], fetched first when not known yet. Null = TMDB has none. */
    suspend fun metaFor(item: VodItem): VodMeta? = withContext(Dispatchers.IO) {
        val key = cacheKey(item)
        cached(key)?.let { return@withContext it }
        val hit = lookup(item) ?: run {
            store(key, VodMeta(fetchedAtMs = System.currentTimeMillis()))
            return@withContext null
        }
        hit.also { store(key, it) }
    }

    /**
     * [item] wearing the matched title's artwork and facts: your custom poster picture first
     * (as on Home), then the matched meta's poster, then the provider's own.
     */
    fun enriched(item: VodItem, meta: VodMeta?): VodItem {
        if (meta == null) return item
        return item.copy(
            logo = customPoster(item, meta) ?: meta.poster ?: item.logo,
            backdrop = item.backdrop ?: meta.backdrop,
            plot = item.plot ?: meta.overview,
            year = item.year ?: meta.year,
            rating = item.rating ?: meta.rating,
            genre = item.genre?.takeIf { it.isNotBlank() } ?: meta.genres.takeIf { it.isNotBlank() },
            tmdbId = item.tmdbId.takeIf { it.isNotBlank() } ?: meta.tmdbId,
            imdbId = item.imdbId.takeIf { it.isNotBlank() } ?: meta.imdbId,
        )
    }

    /** The card Home would show for this title, for opening the standard details page. */
    fun matchedPreview(item: VodItem, meta: VodMeta): MetaPreview? {
        val id = meta.matchedId.takeIf { it.isNotBlank() } ?: return null
        val shown = enriched(item, meta)
        return MetaPreview(
            id = id,
            type = if (item.kind == VodKind.SERIES) "series" else "movie",
            name = meta.name.ifBlank { item.name },
            poster = shown.logo,
            banner = shown.backdrop,
            description = shown.plot,
            releaseInfo = shown.year?.toString(),
            imdbRating = shown.rating?.let { formatVodRating(it) },
            genres = shown.genre?.split(",")?.map { it.trim() }?.filter { it.isNotBlank() }.orEmpty(),
        )
    }

    private fun customPoster(item: VodItem, meta: VodMeta): String? {
        val pattern = CustomPosterUrlRepository.patternForScreen(CustomPosterScreen.HOME)
        if (pattern.isBlank()) return null
        val tmdb = meta.tmdbId.ifBlank { item.tmdbId }.validTmdbId()
        val imdb = meta.imdbId.ifBlank { item.imdbId }.trim()
        val ids = CustomPosterUrlResolver.ContentIds(
            id = meta.matchedId.ifBlank { tmdb.takeIf { it.isNotBlank() }?.let { "tmdb:$it" } ?: imdb },
            imdbId = imdb.ifBlank { null },
            tmdbId = tmdb.ifBlank { null },
        )
        if (ids.id.isBlank()) return null
        val type = if (item.kind == VodKind.SERIES) "series" else "movie"
        return CustomPosterUrlResolver.resolve(pattern, ids, type, "poster")
    }

    private suspend fun lookup(item: VodItem): VodMeta? {
        // Adult titles have no addon/TMDB metadata to match (and panels send junk ids for
        // them): keep the provider's own picture instead of asking around for nothing.
        if (isAdultGroup(item.group)) return null
        val type = if (item.kind == VodKind.SERIES) "series" else "movie"
        val now = System.currentTimeMillis()
        val tmdbId = item.tmdbId.validTmdbId()
        val imdbId = item.imdbId.trim()
        // The provider's own ids first: the very meta Home shows for this title.
        if (tmdbId.isNotBlank()) {
            MetaDetailsRepository.fetch(type, "tmdb:$tmdbId")?.let { return metaFrom(it, "tmdb:$tmdbId", now) }
        }
        if (imdbId.isNotBlank()) {
            MetaDetailsRepository.fetch(type, imdbId)?.let { return metaFrom(it, imdbId, now) }
        }
        // No usable ids (or no meta for them): find the title on TMDB, then take its meta.
        val title = cleanTitle(item.name)
        if (title.isNotBlank()) {
            val hit = TmdbService.searchTitle(title, type, item.year ?: yearInName(item.name))
            if (hit != null) {
                MetaDetailsRepository.fetch(type, "tmdb:${hit.id}")
                    ?.let { return metaFrom(it, "tmdb:${hit.id}", now) }
                return VodMeta(
                    poster = hit.posterUrl,
                    backdrop = hit.backdropUrl,
                    overview = hit.overview,
                    year = hit.year,
                    rating = hit.rating,
                    tmdbId = hit.id.toString(),
                    fetchedAtMs = now,
                    matchedId = "tmdb:${hit.id}",
                )
            }
        }
        // A provider TMDB id with no meta anywhere: TMDB's own facts for it.
        val numericTmdb = tmdbId.toIntOrNull()
        if (numericTmdb != null && numericTmdb > 0) {
            TmdbService.titleDetails(numericTmdb, type)?.let { hit ->
                return VodMeta(
                    poster = hit.posterUrl,
                    backdrop = hit.backdropUrl,
                    overview = hit.overview,
                    year = hit.year,
                    rating = hit.rating,
                    tmdbId = tmdbId,
                    fetchedAtMs = now,
                    matchedId = "tmdb:$tmdbId",
                )
            }
        }
        return null
    }

    private fun metaFrom(meta: MetaDetails, fallbackId: String, now: Long): VodMeta {
        val imdb = meta.imdbId?.trim()?.takeIf { it.isNotBlank() }
            ?: fallbackId.takeIf { it.startsWith("tt") }
            ?: ""
        val tmdbFromFallback = fallbackId.removePrefix("tmdb:")
            .substringBefore(':')
            .takeIf { it.isNotBlank() && it.all(Char::isDigit) }
            ?: ""
        return VodMeta(
            poster = meta.poster,
            backdrop = meta.background,
            overview = meta.description?.trim()?.ifBlank { null },
            year = IptvXtreamVod.yearInText(meta.released) ?: IptvXtreamVod.yearInText(meta.releaseInfo),
            rating = meta.imdbRating?.toDoubleOrNull(),
            tmdbId = tmdbFromFallback,
            fetchedAtMs = now,
            matchedId = imdb.takeIf { it.isNotBlank() }
                ?: meta.id.takeIf { it.isNotBlank() }
                ?: fallbackId,
            imdbId = imdb,
            genres = meta.genres.joinToString(", "),
            name = meta.name,
        )
    }

    internal fun cacheKey(item: VodItem): String {
        val kind = if (item.kind == VodKind.SERIES) "series" else "movie"
        val tmdb = item.tmdbId.validTmdbId()
        return if (tmdb.isNotBlank()) "$kind|tmdb:$tmdb"
        else "$kind|${IptvVodOrder.titleKey(cleanTitle(item.name))}|${item.year ?: yearInName(item.name) ?: ""}"
    }

    /** A provider title as a search box would write it: no year, quality or file tags. */
    internal fun cleanTitle(name: String): String {
        var text = name
        text = yearInNamePattern.replace(text, " ")
        text = qualityTagPattern.replace(text, " ")
        return text.replace(Regex("\\s+"), " ").trim(' ', '-', '|', ':', '.', '_', '(', '[', ')', ']')
    }

    private val yearInNamePattern = Regex("""\b(19\d{2}|20\d{2})\b""")
    private val qualityTagPattern = Regex(
        """\b(4k|uhd|fhd|2160p|1080p|720p|480p|hd|sd|hevc|x264|x265|h\.?264|h\.?265|hdr|dv|web[-_. ]?dl|webrip|bluray|brrip|amzn|nf|hulu|remux|aac|dovi|dolby)\b""",
        RegexOption.IGNORE_CASE,
    )

    private fun cached(key: String): VodMeta? = synchronized(lock) {
        val meta = loadLocked()[key] ?: return null
        if (System.currentTimeMillis() - meta.fetchedAtMs >= TTL_MS) return null
        // A stored miss is a meta with nothing in it.
        meta.takeIf {
            it.poster != null || it.backdrop != null || it.overview != null ||
                it.tmdbId.isNotBlank() || it.matchedId.isNotBlank()
        }
    }

    private fun store(key: String, meta: VodMeta) {
        synchronized(lock) {
            val map = loadLocked()
            map[key] = meta
            // Keep the file bounded: the oldest tenth goes when it grows past a few thousand titles.
            if (map.size > 4_000) {
                map.entries.sortedBy { it.value.fetchedAtMs }.take(map.size / 10).forEach { map.remove(it.key) }
            }
            runCatching {
                val file = cacheFile()
                Files.createDirectories(file.parent)
                val temporary = Files.createTempFile(file.parent, "vod-metadata-", ".json")
                try {
                    Files.writeString(temporary, json.encodeToString(map))
                    Files.move(
                        temporary, file,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    )
                } finally {
                    Files.deleteIfExists(temporary)
                }
            }
        }
    }

    private fun loadLocked(): MutableMap<String, VodMeta> {
        memory?.let { return it }
        val loaded = runCatching {
            val file = cacheFile()
            if (!Files.isRegularFile(file)) null
            else json.decodeFromString<Map<String, VodMeta>>(Files.readString(file))
        }.getOrNull()
        val map = loaded?.toMutableMap() ?: mutableMapOf()
        memory = map
        return map
    }

    private fun cacheFile() = IptvSourceStore.dataDir().resolve("vod-metadata.json")
}
