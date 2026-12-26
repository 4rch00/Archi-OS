package com.nuvio.app.features.iptv

import kotlinx.serialization.Serializable

/** Progress for a playlist refresh, surfaced while sources and guides load. */
internal data class IptvLoadProgress(
    val title: String,
    val detail: String,
    val sourceIndex: Int,
    val sourceCount: Int,
    val channels: Int,
    val movies: Int,
    val fraction: Float,
)

/** Mac adaptation of the Nuvio + IPTV Live TV data model (GPL-3.0). */
@Serializable
data class CatchupInfo(
    val type: String,
    val source: String?,
    val days: Int,
    val correctionHours: Double = 0.0,
)

@Serializable
data class DrmInfo(
    val scheme: String,
    val license: String,
    val licenseHeaders: Map<String, String> = emptyMap(),
    val manifestType: String? = null,
)

/** Pseudo header that carries a ClearKey key to the Windows player. Never sent as an HTTP header. */
internal const val CencKeyHeader = "X-Nuvio-Cenc-Key"

/**
 * The headers to give the player for a channel or movie. Only on Windows, and only for ClearKey,
 * the first key is added as [CencKeyHeader]; the Windows player turns it into an ffmpeg option.
 * Every other platform and DRM type gets the headers unchanged.
 */
internal fun playbackHeaders(headers: Map<String, String>, drm: DrmInfo?): Map<String, String> {
    if (drm?.scheme != "clearkey") return headers
    if (!System.getProperty("os.name").orEmpty().startsWith("Windows")) return headers
    val key = drm.license.substringBefore(',').substringAfter(':', "").trim()
    if (key.isBlank()) return headers
    return headers + (CencKeyHeader to key)
}

@Serializable
data class IptvSource(
    val id: String,
    val name: String,
    val url: String,
    val epgUrl: String = "",
    val kind: String = "m3u",
    val username: String = "",
    val password: String = "",
    /** For kind "addon": the addon catalog this source reads (url is the addon's manifest URL). */
    val catalogId: String = "",
    val catalogType: String = "",
    /**
     * Off = kept but not loaded, as the TV app keeps a switched-off add-on list (its playlist stays with
     * the enabled flag off). Only add-on lists are switched off this way; every other source is on.
     */
    val enabled: Boolean = true,
    /**
     * When [enabled] last changed (epoch ms; 0 = never, or saved before this existed). Synced as the
     * playlist's "enabledAt"; the most recent on/off change wins across devices.
     */
    val enabledAt: Long = 0L,
)

@Serializable
data class LiveChannel(
    val key: String,
    val sourceId: String,
    val sourceName: String,
    val name: String,
    val tvgId: String?,
    val tvgName: String?,
    val logo: String?,
    val group: String,
    val number: Int,
    val url: String,
    val headers: Map<String, String>,
    val catchup: CatchupInfo?,
    val drm: DrmInfo?,
    /**
     * 4K, FHD, HD or SD read from the raw name before "Words to take off" strips it. Kept here so a
     * cleaned name can't hide the badge. Null on older cached guides, which fall back to the name.
     */
    val quality: String? = null,
    /** Set for channels from an installed addon catalog: their stream is looked up when opened. */
    val addonManifestUrl: String? = null,
    val addonType: String? = null,
    val addonItemId: String? = null,
    /** Separate audio stream for adaptive sources (for example resolved YouTube highlights). */
    val audioUrl: String? = null,
    /** Set for channels from a Stalker portal: what it is asked for when the channel is opened. */
    val stalkerCommand: String? = null,
)

/** A movie or series episode listed in an M3U playlist, or a title from the Xtream VOD API. */
@Serializable
data class VodItem(
    val key: String,
    val sourceId: String,
    val sourceName: String,
    val name: String,
    val logo: String?,
    val group: String,
    val number: Int,
    val url: String,
    val headers: Map<String, String>,
    val drm: DrmInfo?,
    val durationSeconds: Int? = null,
    /**
     * Movies and series are separate catalogues on both the M3U and Xtream paths. Playlists
     * written before this field existed carry movies only, which is what [VodKind.MOVIE] means.
     */
    val kind: VodKind = VodKind.MOVIE,
    /** Xtream's `series_id`; blank for M3U entries and movies. */
    val seriesId: String = "",
    /** Episodes already fetched for a series, or empty when they still have to be asked for. */
    val episodes: List<VodEpisode> = emptyList(),
    /** The provider's category id (Xtream `category_id`); for M3U entries the group title. */
    val categoryId: String = "",
    /** Release year as the provider reports it, or read from the name. */
    val year: Int? = null,
    /** Provider rating (0–10 scale, as Xtream sends it). */
    val rating: Double? = null,
    /** Provider genres as sent ("Action, Comedy"). */
    val genre: String? = null,
    /** TMDB id when the provider sends one. */
    val tmdbId: String = "",
    /** IMDb id when the provider sends one. */
    val imdbId: String = "",
    /** When the provider added the title (epoch seconds; 0 = unknown). */
    val addedEpochSec: Long = 0L,
    /** Wide artwork when the provider sends it (series `backdrop_path`). */
    val backdrop: String? = null,
    /** Provider synopsis when it sends one. */
    val plot: String? = null,
    /** How many copies merge into this title (set while merging duplicates). */
    val copies: Int = 1,
) {
    /**
     * The group this title belongs to, in the TV app's category id form
     * ("movie:<playlist>:<category>") — the key its hidden/order/names/sorts settings use.
     */
    fun categoryUid(): String =
        "${if (kind == VodKind.SERIES) "series" else "movie"}:$sourceId:${categoryId.ifBlank { group }}"
}

/**
 * A provider TMDB id worth using. Panels often send "0" (or junk) for every title — treating
 * that as a real id merges a whole catalogue category into one "title" and shares one metadata
 * cache entry across all of it, so only a positive number counts.
 */
internal fun String?.validTmdbId(): String {
    val value = this?.trim().orEmpty()
    return if (value.toIntOrNull()?.let { it > 0 } == true) value else ""
}

/** Which on-demand catalogue a [VodItem] belongs to. */
@Serializable
enum class VodKind { MOVIE, SERIES }

/** One episode of a series, as returned by Xtream's `get_series_info`. */
@Serializable
data class VodEpisode(
    val season: Int,
    val number: Int,
    val title: String,
    val url: String,
    val durationSeconds: Int? = null,
    /** Provider synopsis for the episode, when sent. */
    val plot: String? = null,
    /** Provider still image for the episode, when sent. */
    val image: String? = null,
)

@Serializable
data class EpgProgram(
    val startMs: Long,
    val stopMs: Long,
    val title: String,
    val description: String? = null,
) {
    fun isLive(nowMs: Long): Boolean = nowMs in startMs until stopMs
}

@Serializable
data class IptvGuide(
    val channels: List<LiveChannel> = emptyList(),
    val programs: Map<String, List<EpgProgram>> = emptyMap(),
    val errors: List<String> = emptyList(),
    val movies: List<VodItem> = emptyList(),
    /**
     * Guide channel id -> its display names, kept so a channel can be pointed at one of them by
     * hand. Only ids that carry programmes are listed.
     */
    val guideChannelNames: Map<String, List<String>> = emptyMap(),
)
