package com.nuvio.app.livetv.platform

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.livetv.data.SeriesEpisode
import com.nuvio.app.livetv.data.SeriesSchedule
import com.nuvio.app.livetv.model.LiveChannel
import com.nuvio.app.livetv.model.PlaylistSource
import io.ktor.http.decodeURLQueryComponent
import io.ktor.http.encodeURLParameter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Shared pieces of the 24/7 series / custom channels used by [com.nuvio.app.livetv.data.LiveTvRepository].
 *
 * The shared `SeriesChannels` object keeps the playback/stream picking and the UI entry points;
 * this reproduces the file and JSON formats it uses (`playlists/<id>.series` and the
 * `seriesEntries` JSON `{i,t,a,n,p}`) so schedules written by either side stay compatible.
 */
internal object LiveTvSeries {
    private const val PREFIX = "series-ref:"
    private const val CUSTOM_PREFIX = "custom-ref:"
    private const val META_WAIT_MS = 30_000L
    private const val TAG = "SeriesChannels"

    const val AGGREGATE_ID = "nuvio_one_247"
    const val AGGREGATE_NAME = "Nuvio One 24/7"

    fun isRef(url: String?): Boolean = url?.startsWith(PREFIX) == true

    /** Any placeholder 24/7 link (a series channel's or a custom channel's). */
    fun is24Ref(url: String?): Boolean = isRef(url) || isCustomRef(url)

    /** The series' own id when it has an IMDb one, else the id it was asked by. */
    fun canonicalId(id: String, imdbId: String?): String =
        imdbId?.takeIf { it.startsWith("tt") } ?: id

    fun ref(anchorMs: Long, type: String, seriesId: String): String =
        PREFIX + anchorMs + "/" + enc(type) + "/" + enc(seriesId)

    private fun decode(url: String): Ref? {
        val body = url.removePrefix(PREFIX)
        val parts = body.split("/", limit = 3)
        if (parts.size == 3) {
            val anchor = parts[0].toLongOrNull() ?: return null
            val type = dec(parts[1]).takeIf { it.isNotBlank() } ?: return null
            val id = dec(parts[2]).takeIf { it.isNotBlank() } ?: return null
            return Ref(anchor, type, id)
        }
        val legacy = body.split("|", limit = 3)
        if (legacy.size == 3) {
            val anchor = legacy[0].toLongOrNull() ?: return null
            val type = dec(legacy[1]).takeIf { it.isNotBlank() } ?: return null
            val id = dec(legacy[2]).takeIf { it.isNotBlank() } ?: return null
            return Ref(anchor, type, id)
        }
        val anchorOnly = body.toLongOrNull() ?: return null
        return Ref(anchorOnly, "series", "")
    }

    fun decodeRef(url: String?): Ref? {
        if (url == null || !isRef(url)) return null
        return decode(url)
    }

    fun isCustomRef(url: String?): Boolean = url?.startsWith(CUSTOM_PREFIX) == true

    fun customRef(anchorMs: Long, channelId: String): String =
        CUSTOM_PREFIX + anchorMs + "/" + enc(channelId)

    fun decodeCustomRef(url: String?): CustomRef? {
        if (url == null || !isCustomRef(url)) return null
        val parts = url.removePrefix(CUSTOM_PREFIX).split("/", limit = 2)
        if (parts.size != 2) return null
        val anchor = parts[0].toLongOrNull() ?: return null
        val id = dec(parts[1]).takeIf { it.isNotBlank() } ?: return null
        return CustomRef(anchor, id)
    }

    private fun enc(s: String): String =
        s.encodeURLParameter(spaceToPlus = true).replace("+", "%20")

    private fun dec(s: String): String =
        runCatching { s.decodeURLQueryComponent(plusIsSpace = true) }.getOrDefault(s)

    /** The deterministic playlist id a series' schedule file is keyed by. */
    fun playlistIdFor(seriesId: String): String =
        "series_" + LiveTvPlatform.sha256Hex(seriesId.encodeToByteArray()).take(32)

    fun entryIds(pl: PlaylistSource): Set<String> =
        parseEntries(pl.seriesEntries).mapTo(HashSet()) { it.seriesId }

    fun parseEntries(json: String): List<Entry> {
        if (json.isBlank()) return emptyList()
        return runCatching {
            val arr = liveTvJson.parseToJsonElement(json) as? JsonArray ?: return@runCatching emptyList()
            arr.mapNotNull { element ->
                val o = element as? JsonObject ?: return@mapNotNull null
                val id = o.jsonString("i").trim().takeIf { it.isNotBlank() } ?: return@mapNotNull null
                Entry(
                    seriesId = id,
                    type = o.jsonString("t").trim().ifBlank { "series" },
                    anchorMs = o.jsonLong("a", 0L),
                    name = o.jsonString("n").trim(),
                    poster = o.jsonString("p").trim()
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun serializeEntries(entries: List<Entry>): String {
        val arr = buildJsonArray {
            entries.forEach { e ->
                add(buildJsonObject {
                    put("i", e.seriesId)
                    put("t", e.type)
                    put("a", e.anchorMs)
                    put("n", e.name)
                    put("p", e.poster)
                })
            }
        }
        return arr.toString()
    }

    fun withEntry(entriesJson: String, entry: Entry): String =
        serializeEntries(parseEntries(entriesJson).filterNot { it.seriesId == entry.seriesId } + entry)

    fun withoutEntries(entriesJson: String, ids: Set<String>): String =
        serializeEntries(parseEntries(entriesJson).filterNot { it.seriesId in ids })

    fun scheduleKeyFor(channel: LiveChannel): String {
        decodeCustomRef(channel.url)?.let { return playlistIdFor(it.channelId) }
        val seriesId = decodeRef(channel.url)?.seriesId?.takeIf { it.isNotBlank() }
        return if (seriesId != null) playlistIdFor(seriesId) else channel.sourceId
    }

    fun writeSchedule(name: String, schedule: SeriesSchedule) {
        if (!LiveTvFiles.write(name, writeScheduleText(schedule))) error("Couldn't save the series schedule")
    }

    fun writeScheduleText(schedule: SeriesSchedule): String {
        val sb = StringBuilder()
        // The language field is always written (even blank): the shuffle flag behind it
        // must stay in its own field, or the reader below mistakes it for the language.
        sb.append(schedule.anchorMs).append('|').append(schedule.language)
        if (schedule.shuffle) sb.append("|shuffle|").append(schedule.seed)
        sb.append('\n')
        for (ep in schedule.episodes) {
            val cols = mutableListOf(
                cleanField(ep.videoId),
                ep.season?.toString() ?: "",
                ep.episode?.toString() ?: "",
                ep.durationMs.toString(),
                cleanField(ep.title)
            )
            if (ep.parentId.isNotBlank()) {
                cols += cleanField(ep.parentType)
                cols += cleanField(ep.parentId)
                cols += cleanField(ep.parentTitle)
            }
            sb.append(cols.joinToString("\t")).append('\n')
        }
        return sb.toString()
    }

    fun readSchedule(name: String): SeriesSchedule? =
        LiveTvFiles.read(name)?.let { readScheduleText(it, name) }

    fun readScheduleText(text: String, name: String = ""): SeriesSchedule? {
        return runCatching {
            val lines = text.lines()
            val head = lines.firstOrNull()?.trim() ?: return null
            val headParts = head.split("|", limit = 4)
            val anchor = headParts[0].toLongOrNull() ?: return null
            // Headers written before the language field was always emitted put the shuffle flag in
            // the language slot when the language was blank: recognize that shape too.
            val brokenShuffleHeader = headParts.getOrNull(1)?.trim() == "shuffle"
            val language = if (brokenShuffleHeader) "" else headParts.getOrNull(1)?.trim().orEmpty()
            val shuffle = brokenShuffleHeader || headParts.getOrNull(2)?.trim() == "shuffle"
            val seed = (if (brokenShuffleHeader) headParts.getOrNull(2) else headParts.getOrNull(3))
                ?.trim()?.toLongOrNull() ?: 0L
            val episodes = lines.drop(1).mapNotNull { line ->
                val p = line.split("\t", limit = 8)
                if (p.size < 4) return@mapNotNull null
                val duration = p[3].toLongOrNull() ?: return@mapNotNull null
                if (p[0].isBlank() || duration <= 0L) return@mapNotNull null
                SeriesEpisode(
                    videoId = p[0],
                    season = p.getOrNull(1)?.toIntOrNull(),
                    episode = p.getOrNull(2)?.toIntOrNull(),
                    title = p.getOrNull(4).orEmpty(),
                    durationMs = duration,
                    parentType = p.getOrNull(5).orEmpty(),
                    parentId = p.getOrNull(6).orEmpty(),
                    parentTitle = p.getOrNull(7).orEmpty()
                )
            }
            if (episodes.isEmpty()) {
                val label = name.substringAfterLast('/').ifBlank { "schedule" }
                InAppLogger.warn(TAG, "Schedule $label: ${lines.size} lines, no episodes parsed (head=${head.take(40)})")
                null
            } else SeriesSchedule(anchor, episodes, language, shuffle, seed)
        }.getOrNull()
    }

    /** A language name or code ("English", "en-US", "español") as a short ISO code, or null. */
    fun normalizeLanguage(raw: String?): String? {
        val s = raw?.trim()?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
        val named = mapOf(
            "english" to "en", "spanish" to "es", "español" to "es", "espanol" to "es",
            "french" to "fr", "français" to "fr", "german" to "de", "deutsch" to "de",
            "italian" to "it", "italiano" to "it", "portuguese" to "pt", "português" to "pt",
            "japanese" to "ja", "korean" to "ko", "chinese" to "zh", "hindi" to "hi",
            "russian" to "ru", "arabic" to "ar", "turkish" to "tr", "polish" to "pl",
            "dutch" to "nl", "swedish" to "sv", "norwegian" to "no", "danish" to "da",
            "finnish" to "fi", "czech" to "cs", "greek" to "el", "hebrew" to "he",
            "thai" to "th", "vietnamese" to "vi", "indonesian" to "id"
        )
        named[s]?.let { return it }
        val code = s.substringBefore('-').substringBefore('_').substringBefore(' ').trim()
        return code.takeIf { it.length in 2..3 && it.all(Char::isLetter) }
    }

    private fun cleanField(s: String): String =
        s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')

    /** The episode order from a series' meta, in season/episode order on a loop from [anchorMs]. */
    fun scheduleFromMeta(meta: MetaDetails, anchorMs: Long): SeriesSchedule {
        val episodes = meta.videos
            .filter { it.available && it.id.isNotBlank() }
            .sortedWith(compareBy<com.nuvio.app.features.details.MetaVideo> { it.season ?: Int.MAX_VALUE }
                .thenBy { it.episode ?: Int.MAX_VALUE })
            .map { video ->
                SeriesEpisode(
                    videoId = video.id,
                    season = video.season,
                    episode = video.episode,
                    title = video.title,
                    durationMs = SeriesSchedule.durationMsOrDefault(video.runtime, meta.runtime)
                )
            }
        return SeriesSchedule(anchorMs, episodes, normalizeLanguage(meta.language).orEmpty())
    }

    /** A series' episode order from its addons' meta, or null when none answers in time. */
    suspend fun fetchSchedule(
        type: String,
        seriesId: String,
        anchorMs: Long
    ): SeriesSchedule? {
        val meta = try {
            withTimeoutOrNull(META_WAIT_MS) {
                MetaDetailsRepository.fetch(type = type, id = seriesId)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            null
        } ?: run {
            InAppLogger.info(TAG, "fetchSchedule $seriesId: no meta answered in time")
            return null
        }
        val schedule = scheduleFromMeta(meta, anchorMs)
        InAppLogger.info(
            TAG,
            "fetchSchedule $seriesId: ${schedule.episodes.size} episodes, language=${schedule.language.ifBlank { "unknown" }}"
        )
        return schedule.takeIf { it.episodes.isNotEmpty() }
    }

    fun playlistText(name: String, poster: String?, link: String): String =
        "#EXTM3U\n" + entryText(name, poster, link)

    fun entryText(name: String, poster: String?, link: String): String {
        val logo = poster?.trim()?.replace('"', '\'') ?: ""
        val cleanName = cleanField(name)
        val group = cleanName.replace('"', '\'')
        return "#EXTINF:-1 tvg-logo=\"$logo\" group-title=\"$group\",$cleanName\n$link\n"
    }

    data class Ref(val anchorMs: Long, val type: String, val seriesId: String)

    /** A build-your-own channel's link parts: loop anchor and the channel definition's id. */
    data class CustomRef(val anchorMs: Long, val channelId: String)

    data class Entry(
        val seriesId: String,
        val type: String,
        val anchorMs: Long,
        val name: String,
        val poster: String
    )
}
