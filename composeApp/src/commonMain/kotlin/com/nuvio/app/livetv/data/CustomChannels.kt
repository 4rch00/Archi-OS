package com.nuvio.app.livetv.data

import com.nuvio.app.livetv.platform.LiveTvFiles
import com.nuvio.app.livetv.platform.jsonArray
import com.nuvio.app.livetv.platform.jsonBoolean
import com.nuvio.app.livetv.platform.jsonInt
import com.nuvio.app.livetv.platform.jsonIsNull
import com.nuvio.app.livetv.platform.jsonLong
import com.nuvio.app.livetv.platform.jsonString
import com.nuvio.app.livetv.platform.liveTvJson
import com.nuvio.app.music.musicRandomId
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Build-your-own 24/7 channels: a named pool of films and episodes (whole seasons picked by the
 * user) playing in order or shuffled, from an anchor moment.
 *
 * Definitions live in their own JSON file per profile ([definitionsFileName]), kept completely apart
 * from the playlists payload so neither can clobber the other in sync. Live TV sync carries the
 * file's JSON as its own key ("custom_channels", mirrored by LiveTvPreferences), which older
 * builds simply preserve and ignore. Each device derives its local playlist text and schedule
 * file from the definition; episode durations ride along in the JSON so every device computes
 * the same slots without re-fetching meta.
 */
data class CustomChannelEntry(
    val parentType: String,
    val parentId: String,
    val parentTitle: String,
    val videoId: String,
    val season: Int?,
    val episode: Int?,
    val title: String,
    val durationMs: Long
) {
    /** This entry's playout item, with its parent title attached for picking and the guide. */
    fun toSeriesEpisode(): SeriesEpisode = SeriesEpisode(
        videoId = videoId,
        season = season,
        episode = episode,
        title = title,
        durationMs = durationMs,
        parentType = parentType,
        parentId = parentId,
        parentTitle = parentTitle
    )

    /** Stable identity for dedupe when pools merge (same film/episode added twice counts once). */
    fun key(): String = listOf(parentType, parentId, videoId, season, episode).joinToString("|")
}

data class CustomChannelDef(
    val id: String,
    val name: String,
    val poster: String,
    val anchorMs: Long,
    val shuffle: Boolean,
    val language: String = "",
    val entries: List<CustomChannelEntry>
) {
    /** Distinct titles in the pool, as "series:<id>" / "movie:<id>" keys. */
    val titleKeys: List<String> get() = entries.map { "${it.parentType}:${it.parentId}" }.distinct()
}

object CustomChannels {
    private const val FILE_PREFIX = "custom_channels_p"
    private const val FILE_SUFFIX = ".json"

    fun newId(): String = "custom_" + musicRandomId().take(16)

    /** This profile's definitions file name, inside the app's Live TV data folder. */
    fun definitionsFileName(profileId: Int): String = "$FILE_PREFIX$profileId$FILE_SUFFIX"

    /** The sync key name for [profileId]'s definitions (profile 1 keeps the bare name). */
    fun syncKeyName(profileId: Int): String =
        if (profileId <= 1) "custom_channels" else "custom_channels_p$profileId"

    fun profileIdOfSyncKey(name: String): Int? = when {
        name == "custom_channels" -> 1
        name.startsWith("custom_channels_p") -> name.removePrefix("custom_channels_p").toIntOrNull()
        else -> null
    }

    fun isSyncKey(name: String): Boolean = profileIdOfSyncKey(name) != null

    /** Every profile's definitions on this device (for finding one channel by id at playback). */
    fun loadAll(): List<CustomChannelDef> =
        LiveTvFiles.listNames()
            .filter { it.startsWith(FILE_PREFIX) && it.endsWith(FILE_SUFFIX) }
            .flatMap { name -> decode(runCatching { LiveTvFiles.read(name) }.getOrNull().orEmpty()) }

    /** Profile ids whose definitions file is on this device (used by Live TV sync). */
    fun existingProfileIds(): Set<Int> =
        LiveTvFiles.listNames()
            .filter { it.startsWith(FILE_PREFIX) && it.endsWith(FILE_SUFFIX) }
            .mapNotNull { profileIdOfSyncKey(it.removeSuffix(FILE_SUFFIX)) }
            .toSet()

    /** The definitions saved for [profileId] on this device (empty when none saved yet). */
    fun load(profileId: Int): List<CustomChannelDef> {
        val name = definitionsFileName(profileId)
        if (!LiveTvFiles.exists(name)) return emptyList()
        return decode(runCatching { LiveTvFiles.read(name) }.getOrNull().orEmpty())
    }

    /** Atomically replaces [profileId]'s definitions file with [defs] as JSON. */
    fun save(profileId: Int, defs: List<CustomChannelDef>) {
        saveRaw(profileId, encode(defs))
    }

    /** Writes raw definition JSON (as carried by sync) for [profileId], atomically. */
    fun saveRaw(profileId: Int, json: String) {
        runCatching { LiveTvFiles.write(definitionsFileName(profileId), json) }
    }

    /** [profileId]'s saved definitions JSON as it is on disk (for sync), or null when none is saved. */
    fun readRaw(profileId: Int): String? =
        runCatching { LiveTvFiles.read(definitionsFileName(profileId)) }.getOrNull()

    /** Removes [profileId]'s definitions file (its sync key then reads as empty everywhere). */
    fun delete(profileId: Int) {
        runCatching { LiveTvFiles.delete(definitionsFileName(profileId)) }
    }

    /** The playout schedule for one definition, in the channel's chosen order mode. */
    fun scheduleFor(def: CustomChannelDef): SeriesSchedule = SeriesSchedule(
        anchorMs = def.anchorMs,
        episodes = def.entries.map { it.toSeriesEpisode() },
        language = def.language,
        shuffle = def.shuffle,
        seed = def.id.hashCode().toLong()
    )

    fun encode(defs: List<CustomChannelDef>): String {
        val arr = buildJsonArray {
            defs.forEach { def ->
                add(buildJsonObject {
                    put("id", def.id)
                    put("name", def.name)
                    put("poster", def.poster)
                    put("anchor", def.anchorMs)
                    put("shuffle", def.shuffle)
                    put("lang", def.language)
                    put("items", buildJsonArray {
                        def.entries.forEach { e ->
                            add(buildJsonObject {
                                put("pt", e.parentType)
                                put("pid", e.parentId)
                                put("ptitle", e.parentTitle)
                                put("vid", e.videoId)
                                put("s", e.season?.let { JsonPrimitive(it) } ?: JsonNull)
                                put("e", e.episode?.let { JsonPrimitive(it) } ?: JsonNull)
                                put("dur", e.durationMs)
                                put("title", e.title)
                            })
                        }
                    })
                })
            }
        }
        return arr.toString()
    }

    fun decode(json: String?): List<CustomChannelDef> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = liveTvJson.parseToJsonElement(json) as? JsonArray ?: return@runCatching emptyList()
            arr.mapNotNull { element ->
                val o = element as? JsonObject ?: return@mapNotNull null
                val id = o.jsonString("id").trim().takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val itemsArr = o.jsonArray("items") ?: JsonArray(emptyList())
                val entries = itemsArr.mapNotNull { item ->
                    val e = item as? JsonObject ?: return@mapNotNull null
                    val videoId = e.jsonString("vid").trim().takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    val durationMs = e.jsonLong("dur", 0L)
                    if (durationMs <= 0L) return@mapNotNull null
                    CustomChannelEntry(
                        parentType = e.jsonString("pt").trim().ifBlank { "series" },
                        parentId = e.jsonString("pid").trim(),
                        parentTitle = e.jsonString("ptitle").trim(),
                        videoId = videoId,
                        season = if (e.jsonIsNull("s")) null else e.jsonInt("s"),
                        episode = if (e.jsonIsNull("e")) null else e.jsonInt("e"),
                        title = e.jsonString("title").trim(),
                        durationMs = durationMs
                    )
                }
                if (entries.isEmpty()) return@mapNotNull null
                CustomChannelDef(
                    id = id,
                    name = o.jsonString("name").trim(),
                    poster = o.jsonString("poster").trim(),
                    anchorMs = o.jsonLong("anchor", 0L),
                    shuffle = o.jsonBoolean("shuffle", false),
                    language = o.jsonString("lang").trim(),
                    entries = entries
                )
            }
        }.getOrDefault(emptyList())
    }
}

/** This playout item as a stored definition entry. */
fun SeriesEpisode.toCustomEntry(): CustomChannelEntry = CustomChannelEntry(
    parentType = parentType.ifBlank { if (season == null && episode == null) "movie" else "series" },
    parentId = parentId,
    parentTitle = parentTitle,
    videoId = videoId,
    season = season,
    episode = episode,
    title = title,
    durationMs = durationMs
)
