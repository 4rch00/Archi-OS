package com.nuvio.app.livetv.data

import com.nuvio.app.features.addons.AddonCatalog
import com.nuvio.app.features.addons.buildAddonResourceUrl
import com.nuvio.app.livetv.model.LiveTvLoadReport
import com.nuvio.app.livetv.platform.jsonArray
import com.nuvio.app.livetv.platform.jsonString
import com.nuvio.app.livetv.platform.liveTvJson
import com.nuvio.app.livetv.platform.xmltvUtcTimestamp
import io.ktor.http.encodeURLParameter
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * An add-on list's own guide, as the TV app writes it (AddonChannels.writeGuide): each day in the guide window is
 * asked for with "date", paged with skip and limit, and written as XMLTV under the channel's own add-on id, so it goes
 * through the same storage and matching as any other guide. Days are UTC days; the start is no earlier than yesterday.
 */
internal object AddonGuide {
    /** The guide's address scheme in the guide list: "addon-epg://" then the list's id. Like the Stalker portal's. */
    const val SCHEME = "addon-epg://"

    /** Days asked for at most (an add-on usually has a day or two, a few have a week). */
    private const val MAX_GUIDE_DAYS = 9
    /** Pages read per day, for guides that come in pages. */
    private const val MAX_GUIDE_PAGES = 150
    /** Channels asked for per guide page, when the list takes a "limit" (as the TV app). */
    private const val GUIDE_PAGE_LIMIT = 1000
    private const val DAY_MS = 24L * 60 * 60_000L

    /**
     * Whether the list brings its own guide: it can be asked for a day ("date"). TV also needs the add-on to say it
     * is an EPG provider; the mobile catalog model does not keep that flag, so the day option decides here.
     */
    fun hasGuide(catalog: AddonCatalog): Boolean = "date" in addonExtraNames(catalog)

    private class Show(val start: Long, val stop: Long, val title: String, val desc: String?, val category: String?, val image: String?)

    /**
     * Writes the list's guide through [out] as XMLTV (the text chunks are handed to [out] as they are made).
     * Returns how many shows were written. Throws when no day could be read.
     */
    suspend fun write(
        manifestUrl: String,
        catalog: AddonCatalog,
        listName: String,
        fromMs: Long,
        toMs: Long,
        out: (String) -> Unit,
    ): Int = coroutineScope {
        val limit = if ("limit" in addonExtraNames(catalog)) GUIDE_PAGE_LIMIT else null
        val startMs = maxOf(fromMs, Clock.System.now().toEpochMilliseconds() - DAY_MS)
        var day = startMs - ((startMs % DAY_MS) + DAY_MS) % DAY_MS
        val channels = LinkedHashMap<String, Pair<String, String?>>()
        val shows = HashMap<String, MutableMap<Long, Show>>()
        var answered = 0
        var lastError: Throwable? = null
        val fullPage = AddonFullPage()
        var emptyAhead = 0
        var days = 0
        while (day < toMs && days < MAX_GUIDE_DAYS) {
            val date = Instant.fromEpochMilliseconds(day).toLocalDateTime(TimeZone.UTC).date.toString()
            val before = shows.values.sumOf { it.size }
            var skip = 0
            var gotDay = false
            val dayIds = HashSet<String>()
            for (page in 0 until MAX_GUIDE_PAGES) {
                val extras = buildList {
                    add("date" to date)
                    if (skip > 0 || limit != null) add("skip" to skip.toString())
                    limit?.let { add("limit" to it.toString()) }
                }
                val segment = extras.joinToString("&") { (k, v) -> "$k=${v.encodeURLParameter()}" }
                val url = buildAddonResourceUrl(manifestUrl, "catalog", liveCatalogType(catalog.type), catalog.id, segment)
                val json = try {
                    liveTvJson.parseToJsonElement(AddonChannelRepository.fetchPaced(url, forceRefresh = page > 0)) as? JsonObject
                        ?: error("The add-on didn't answer with a catalog object")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastError = e
                    if (page > 0) LiveTvLoadReport.add("Add-on guide \"$listName\" $date: page ${page + 1} couldn't be read; kept the pages before it")
                    break
                }
                gotDay = true
                val metas = json.jsonArray("metasDetailed") ?: json.jsonArray("metas") ?: JsonArray(emptyList())
                if (metas.isEmpty()) break
                var newIds = 0
                for (element in metas) {
                    val m = element as? JsonObject ?: continue
                    val id = m.jsonString("id").trim().ifBlank { null } ?: continue
                    if (dayIds.add(id)) newIds++
                    val name = m.jsonString("name").trim()
                    if (id !in channels) {
                        channels[id] = name to m.jsonString("logo").ifBlank { m.jsonString("poster") }.trim().ifBlank { null }
                    }
                    val videos = m.jsonArray("videos") ?: continue
                    val list = shows.getOrPut(id) { HashMap() }
                    for (video in videos) {
                        val v = video as? JsonObject ?: continue
                        val start = guideTime(v["startTime"]) ?: continue
                        val stop = guideTime(v["endTime"]) ?: continue
                        if (stop <= start) continue
                        val title = v.jsonString("title").trim().ifBlank { v.jsonString("name").trim() }.ifBlank { null } ?: continue
                        val category = (v.jsonArray("genres")?.firstOrNull() as? JsonPrimitive)?.contentOrNull?.trim()?.ifBlank { null }
                        list[start] = Show(
                            start,
                            stop,
                            title,
                            v.jsonString("overview").trim().ifBlank { v.jsonString("description").trim() }.ifBlank { null },
                            category,
                            v.jsonString("thumbnail").trim().takeIf { it.startsWith("http://") || it.startsWith("https://") },
                        )
                    }
                }
                if (newIds == 0 || fullPage.isLast(metas.size)) break
                skip += metas.size
            }
            if (gotDay) answered++
            // Past today, two days in a row with nothing: the add-on's guide ends there.
            val added = shows.values.sumOf { it.size } - before
            if (day > Clock.System.now().toEpochMilliseconds() && added == 0) {
                if (++emptyAhead >= 2) break
            } else {
                emptyAhead = 0
            }
            day += DAY_MS
            days++
        }
        if (answered == 0) {
            throw IllegalStateException("the add-on gave no guide for any day (${lastError?.message ?: "no answer"})")
        }
        fun ts(ms: Long): String = xmltvUtcTimestamp(ms)
        out("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<tv>\n")
        for ((id, info) in channels) {
            out("<channel id=\"${xmlEscape(id)}\">")
            out("<display-name>${xmlEscape(info.first.ifBlank { id })}</display-name>")
            info.second?.takeIf { it.startsWith("http://") || it.startsWith("https://") }?.let {
                out("<icon src=\"${xmlEscape(it)}\"/>")
            }
            out("</channel>\n")
        }
        var count = 0
        for ((id, list) in shows) for (s in list.values.sortedBy { it.start }) {
            out("<programme channel=\"${xmlEscape(id)}\" start=\"${ts(s.start)}\" stop=\"${ts(s.stop)}\">")
            out("<title>${xmlEscape(s.title)}</title>")
            s.desc?.let { out("<desc>${xmlEscape(it)}</desc>") }
            s.category?.let { out("<category>${xmlEscape(it)}</category>") }
            s.image?.let { out("<icon src=\"${xmlEscape(it)}\"/>") }
            out("</programme>\n")
            count++
        }
        out("</tv>\n")
        count
    }

    /** An ISO 8601 time ("2026-09-12T18:00:00.000Z", "...+01:00") or epoch time (seconds or milliseconds). */
    private fun guideTime(value: JsonElement?): Long? {
        if (value == null || value is JsonNull) return null
        if (value is JsonPrimitive && !value.isString) {
            val number = value.content.toDoubleOrNull() ?: return null
            val ms = number.toLong()
            return if (ms < 100_000_000_000L) ms * 1000 else ms
        }
        val text = (value as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (text.isBlank()) return null
        text.toLongOrNull()?.let { return if (it < 100_000_000_000L) it * 1000 else it }
        return runCatching { Instant.parse(text).toEpochMilliseconds() }.getOrNull()
            ?: runCatching { Instant.parse("${text}Z").toEpochMilliseconds() }.getOrNull()
    }

    private fun xmlEscape(value: String): String = buildString {
        for (c in value) when (c) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&apos;")
            else -> append(c)
        }
    }
}
