package com.nuvio.tv.livetv.data

import android.util.Base64
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.CatalogDescriptor
import com.nuvio.tv.domain.model.supportsExtra
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.model.LiveTvLoadReport
import com.nuvio.tv.livetv.model.PlaylistSource
import com.nuvio.vpn.android.VpnHttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Call
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/**
 * Channel lists from installed add-ons (CNCVerse Bridge's "Clown IPTV", "EasyPlay Live TV"…),
 * used as playlists in Live TV.
 *
 * An add-on doesn't hand out channel links up front: it gives a list of channels, and the links
 * for one channel only when asked. So the saved playlist holds an [isRef] placeholder for each
 * channel ("addon-ref:…", what to ask the add-on for), and the player, Multiview, recordings and
 * Sports' channel check ask for the real link right before they open it ([pick]).
 */
object AddonChannels {
    private const val PREFIX = "addon-ref:"

    /** At most this many channels from one list (a runaway add-on can't fill the TV's memory). */
    private const val MAX_CHANNELS = 30_000
    /** Pages read per group (or per list, when it has no groups): enough for a 30,000 list at 200 a page. */
    private const val MAX_PAGES = 150
    /** Channels asked for per page from add-ons whose lists take a "limit" (PenguPlay's 200 otherwise). */
    private const val PAGE_LIMIT = 2000
    /**
     * Channels asked for per page of a list's own guide: guide pages carry each channel's shows
     * too (several times bigger than list pages), so fewer at once keeps each page small enough
     * for low-memory TVs (PenguPlay: ~11,700 channels with a guide).
     */
    private const val GUIDE_PAGE_LIMIT = 1000
    /** Pages of a catalog's own search read for one Live TV search. */
    private const val SEARCH_PAGES = 3
    /** Pages read through a catalog with no search of its own when looking for one channel. */
    private const val SEARCH_BROWSE_PAGES = 30
    /** Pages per group, and in total, when a catalog needs a group (genre) before it answers. */
    private const val SEARCH_GENRE_PAGES = 8
    private const val SEARCH_GENRE_TOTAL_PAGES = 60
    /** Matches kept from one catalog for one search (copies in other lists still show). */
    private const val SEARCH_MAX_PER_CATALOG = 5
    /**
     * Background requests (lists, guides) to one add-on server per minute. PenguPlay allows 15 a
     * minute; the slow rate stays under that and leaves room for tuning channels, which never wait.
     * Other servers get the fast rate until they say "too many requests" once. Add-ons on this TV or
     * the home network aren't paced.
     */
    private const val SLOW_PER_MINUTE = 12
    private const val FAST_PER_MINUTE = 90
    private const val SLOW_SERVER = "pengu"
    /** Groups read at the same time: quick, without swamping an add-on running on this TV. */
    private const val PARALLEL = 4
    /** How long a channel's links are reused (switching back, reconnecting) before asking again. */
    private const val LINKS_TTL_MS = 3 * 60_000L

    private val TYPES = setOf("tv", "channel", "channels", "live")
    private val NOT_CHANNELS = listOf("highlight", "replay", "recap", "catchup", "catch-up", "vod", "movie", "series")
    // "Support us" / donation entries in a stream list aren't the channel.
    private val NOT_A_STREAM = Regex("(?i)support us|donat|buy me a coffee|patreon|ko-fi")

    private val http: OkHttpClient by lazy {
        ForkHttp.builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .callTimeout(2, TimeUnit.MINUTES)
            .followRedirects(true)
            .followSslRedirects(true)
            .dns(ForkDns.provider)
            .build()
    }
    private val refreshHttp by lazy { VpnHttpClient.wrapForRefresh(http) }

    /** One channel list an add-on offers, as shown when adding one. */
    data class ListChoice(val addon: Addon, val catalog: CatalogDescriptor) {
        val listName: String get() = cleanName(catalog.name).ifBlank { catalog.id }
        val addonName: String get() = addon.displayName.ifBlank { addon.name }
    }

    /** A channel's link, as the add-on gave it. */
    data class Link(val url: String, val headers: Map<String, String>)

    /** The add-on couldn't be reached, or had no link for the channel. Its message is shown as is. */
    class AddonLinkException(message: String) : IOException(message)

    // ------------------------------------------------------------------ which lists

    /**
     * The channel lists the installed add-ons offer: lists of live TV channels ("tv" or "channel"
     * type) that can be read without filling anything in (a country to pick from is fine, it
     * becomes the groups). Replay and highlight lists are left out: those are videos, not channels.
     */
    fun channelLists(addons: List<Addon>): List<ListChoice> = addons.flatMap { a ->
        a.catalogs.filter { isChannelList(it) }.map { ListChoice(a, it) }
    }

    fun isChannelList(c: CatalogDescriptor): Boolean {
        if (c.apiType.lowercase(Locale.ROOT) !in TYPES) return false
        if (c.extra.any { it.isRequired && !it.name.equals("genre", true) && !it.name.equals("skip", true) }) return false
        val t = (c.id + " " + c.name).lowercase(Locale.ROOT)
        return NOT_CHANNELS.none { t.contains(it) }
    }

    /** "Clown IPTV (tv)" → "Clown IPTV"; emoji and symbols at the start dropped ("⚡SportzX…"). */
    fun cleanName(name: String): String = name
        .replace(Regex("\\s*\\((tv|channel|channels|live)\\)\\s*$", RegexOption.IGNORE_CASE), "")
        .replace(Regex("^[^\\p{L}\\p{N}]+"), "")
        .trim()

    // ------------------------------------------------------------------ reading a list

    /** What [download] found: the groups in the add-on's order, and whether the list brings its own guide. */
    class Downloaded(val order: List<String>, val guide: Boolean)

    /**
     * The list's channels written as an M3U playlist into [out] (the same file every playlist is
     * saved in). Groups come from the list's own choices (countries, "24/7"…), in the add-on's
     * order, which is also returned; a list without them is one group, named after the channels'
     * own genre when they say one. Throws when nothing could be read at all. Also says whether the
     * list brings its own guide.
     */
    suspend fun download(
        pl: PlaylistSource,
        out: Appendable,
        onProgress: (Int) -> Unit = {}
    ): Downloaded = withContext(Dispatchers.IO) {
        val manifest = runCatching { fetch(manifestUrl(pl.url)) }.getOrElse {
            LiveTvLoadReport.add("Add-on list \"${pl.name}\": the add-on's details couldn't be read (${reason(it)})")
            throw unreachable(pl.name, it)
        }
        val catalog = manifestCatalog(manifest, pl)
            ?: throw AddonLinkException("The add-on no longer offers \"${pl.name}\". It may have been changed or removed.")
        // Read with the type the add-on itself gives this catalog (a saved type can be out of date).
        val pl = pl.copy(addonType = catalog.optString("type").ifBlank { pl.addonType })
        val genres = genreOptions(catalog)
        val limit = pageLimit(catalog)
        val listName = pl.name
        var seenTotal = ConcurrentHashMap.newKeySet<String>()
        val failed = java.util.concurrent.atomic.AtomicInteger()
        val firstError = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)
        val gate = Semaphore(PARALLEL)
        val fullPage = FullPage()
        // Pages are written to [out] as they arrive (under [writeLock], genres in parallel), and
        // [onProgress] hears the running total: the caller snapshots the file and rebuilds the
        // channel list from it, so a long list appears in the guide instead of all at once at the end.
        val writeLock = Any()
        val order = ArrayList<String>()
        val written = java.util.concurrent.atomic.AtomicInteger()
        out.append("#EXTM3U\n")
        fun emit(genre: String?, metas: List<Meta>) {
            synchronized(writeLock) {
                for (m in metas) {
                    val group = genre?.ifBlank { m.genre ?: listName } ?: (m.genre ?: listName)
                    if (group !in order) order += group
                    out.append("#EXTINF:-1 tvg-name=\"").append(attr(m.name)).append('"')
                    m.logo?.let { out.append(" tvg-logo=\"").append(attr(it)).append('"') }
                    out.append(" group-title=\"").append(attr(group)).append('"')
                    out.append(',').append(m.name.replace('\n', ' ').replace('\r', ' ')).append('\n')
                    out.append(ref(pl.url, m.type.ifBlank { pl.addonType }, m.id)).append('\n')
                    written.incrementAndGet()
                }
                onProgress(written.get())
            }
        }
        coroutineScope {
            (genres.ifEmpty { listOf<String?>(null) }).map { genre ->
                async {
                    gate.withPermit {
                        val result = runCatching {
                            readAll(pl, genre, seenTotal, limit = limit, fullPage = fullPage) { page -> emit(genre, page) }
                        }
                        result.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it; failed.incrementAndGet(); firstError.compareAndSet(null, it) }
                    }
                }
            }.awaitAll()
        }
        var failures = failed.get()
        firstError.get()?.let {
            LiveTvLoadReport.add("Add-on list \"${pl.name}\": $failures of ${genres.size.coerceAtLeast(1)} request(s) failed (${reason(it)})")
        }
        // Nothing came back the usual way, but the list can also be asked for one day (lists with
        // their own guide, like PenguPlay's "Channels - TV"): that answer lists the same channels.
        if (written.get() == 0 && "date" in extraNames(catalog)) {
            val today = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US)
                .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date())
            seenTotal = ConcurrentHashMap.newKeySet()
            val byDay = runCatching {
                readAll(pl, null, seenTotal, date = today, limit = limit) { page -> emit(null, page) }
            }
            byDay.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it }
            LiveTvLoadReport.add("Add-on list \"${pl.name}\": asked for today's list instead: " +
                (byDay.exceptionOrNull()?.let { "failed too (${reason(it)})" } ?: "${written.get()} channels"))
            if (written.get() > 0) {
                failures = 0
            } else if (byDay.isFailure) failures++
        }
        if (written.get() == 0 && failures > 0) throw unreachable(pl.name, firstError.get())
        val count = written.get()
        LiveTvLoadReport.add("Add-on list \"${pl.name}\": $count channels in ${order.size} group(s)" +
            (if (failures > 0) ", $failures group(s) couldn't be read" else ""))
        android.util.Log.i(
            "AddonChannels",
            "Add-on list \"${pl.name}\": $count channels in ${order.size} group(s), failures=$failures, genres=${genres.size}, limit=$limit"
        )
        val guide = hasGuide(manifest, catalog)
        if (guide) LiveTvLoadReport.add("Add-on list \"${pl.name}\": brings its own guide")
        Downloaded(order, guide)
    }

    // ------------------------------------------------------------------ searching catalogs

    /**
     * Channels matching [query] in the installed add-ons' channel lists, whether or not the list
     * was pulled into Live TV as a playlist: a list that was never imported, or whose download
     * missed a group, still answers here. A catalog with a "search" of its own is asked with it
     * (the same way Nuvio's search finds its posters); otherwise its pages are read and channel
     * names matched. The channels carry the same [ref] links as imported ones, so they play the
     * same way; [knownIdentities] (see [refIdentity]) drops copies already in the guide.
     * [onPart] gets what has been found so far after each list answers.
     */
    suspend fun searchCatalogChannels(
        addons: List<Addon>,
        query: String,
        knownIdentities: Set<String> = emptySet(),
        onPart: (List<LiveChannel>) -> Unit = {}
    ): List<LiveChannel> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.length < 2) return@withContext emptyList()
        val choices = addons.filter { it.enabled }.flatMap { a ->
            a.catalogs.filter { isSearchableChannelList(it) }.map { ListChoice(a, it) }
        }
        if (choices.isEmpty()) return@withContext emptyList()
        val found = ConcurrentHashMap<String, LiveChannel>()
        val gate = Semaphore(PARALLEL)
        coroutineScope {
            choices.map { choice ->
                async {
                    gate.withPermit {
                        try {
                            searchOneCatalog(choice, q, found, knownIdentities)
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            android.util.Log.w(
                                "AddonSearch",
                                "\"$q\" in ${choice.addon.displayName}/${choice.catalog.name} failed (${reason(e)})"
                            )
                        }
                        onPart(found.values.toList())
                    }
                }
            }.awaitAll()
        }
        found.values.toList()
    }

    /** A channel list that can be asked for a search term (only search/genre/skip may be required). */
    private fun isSearchableChannelList(c: CatalogDescriptor): Boolean {
        if (c.apiType.lowercase(Locale.ROOT) !in TYPES) return false
        if (c.extra.any {
                it.isRequired && !it.name.equals("genre", true) && !it.name.equals("skip", true) &&
                    !it.name.equals("search", true)
            }) return false
        val t = (c.id + " " + c.name).lowercase(Locale.ROOT)
        return NOT_CHANNELS.none { t.contains(it) }
    }

    private suspend fun searchOneCatalog(
        choice: ListChoice,
        q: String,
        found: ConcurrentHashMap<String, LiveChannel>,
        known: Set<String>
    ): Int {
        val addon = choice.addon
        val catalog = choice.catalog
        val base = addon.baseUrl
        val sourceId = addonListId(base, catalog.id, catalog.apiType)
        val listName = cleanName(catalog.name).ifBlank { catalog.id }
        val tokens = q.lowercase(Locale.ROOT)
            .split(Regex("[^\\p{L}\\p{Nd}]+")).filter { it.length >= 3 }.distinct()
        var added = 0
        var pages = 0

        fun offer(m: Meta, genreHint: String?, loose: Boolean = false) {
            if (added >= SEARCH_MAX_PER_CATALOG) return
            val nameHit = m.name.contains(q, ignoreCase = true) ||
                (loose && tokens.isNotEmpty() && tokens.all { m.name.contains(it, ignoreCase = true) })
            if (!nameHit) return
            val identity = refIdentity(base, m.type.ifBlank { catalog.apiType }, m.id)
            if (identity in known || found.containsKey(identity)) return
            val groupTitle = genreHint?.ifBlank { null } ?: m.genre?.ifBlank { null } ?: listName
            found[identity] = LiveChannel(
                key = "$sourceId|addonsearch|${m.id}",
                sourceId = sourceId,
                sourceName = "${addon.displayName} · ${catalog.name}",
                name = m.name,
                tvgId = m.id,
                tvgName = m.name,
                logo = m.logo,
                groupId = "$sourceId::$groupTitle",
                group = groupTitle,
                number = 0,
                url = ref(base, m.type.ifBlank { catalog.apiType }, m.id)
            )
            added++
        }

        suspend fun page(extra: List<Pair<String, String>>): List<Meta>? {
            pages++
            return try {
                metasOf(fetch(catalogUrl(base, catalog.apiType, catalog.id, extra), background = false))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("AddonSearch", "${addon.displayName}/${catalog.name}: page failed (${reason(e)})")
                null
            }
        }

        fun pageExtra(term: String?, genre: String?, skip: Int, useLimit: Boolean): List<Pair<String, String>> =
            buildList {
                genre?.let { add("genre" to it) }
                term?.let { add("search" to it) }
                if (skip > 0 || useLimit) add("skip" to skip.toString())
                if (useLimit) add("limit" to PAGE_LIMIT.toString())
            }

        /** Pages of one asking (a search term and/or a group) until it runs out or repeats. */
        suspend fun browse(genre: String?, term: String?, maxPages: Int, loose: Boolean = false) {
            var skip = 0
            // Per asking: a later asking (the loose-token retry, another group) may match a
            // channel this one passed over; [offer] itself never adds the same channel twice.
            val seenHere = HashSet<String>()
            for (p in 0 until maxPages) {
                if (added >= SEARCH_MAX_PER_CATALOG) return
                val metas = page(pageExtra(term, genre, skip, catalog.supportsExtra("limit"))) ?: return
                if (metas.isEmpty()) return
                var fresh = 0
                for (m in metas) {
                    if (seenHere.add(m.id)) {
                        fresh++
                        offer(m, genre, loose)
                    }
                }
                if (fresh == 0 || !catalog.supportsExtra("skip")) return
                skip += metas.size
            }
        }

        val mode: String
        if (catalog.supportsExtra("search")) {
            mode = "search"
            browse(null, q, SEARCH_PAGES)
            if (added == 0 && tokens.size > 1) {
                // The add-on's search didn't take the full words: ask with the longest one and
                // keep only channels whose name holds every word of the search.
                browse(null, tokens.maxByOrNull { it.length } ?: q, 1, loose = true)
            }
        } else {
            val genreExtra = catalog.extra.firstOrNull { it.name.equals("genre", true) }
            val genreRequired = genreExtra?.isRequired == true ||
                catalog.extraRequired.any { it.equals("genre", true) }
            val options = genreExtra?.options.orEmpty()
                .map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            if (!genreRequired || options.isEmpty()) {
                mode = "browse"
                browse(null, null, SEARCH_BROWSE_PAGES)
            } else {
                mode = "genre"
                var budget = SEARCH_GENRE_TOTAL_PAGES
                for (genre in options) {
                    if (budget <= 0 || added >= SEARCH_MAX_PER_CATALOG) break
                    val before = pages
                    browse(genre, null, SEARCH_GENRE_PAGES)
                    budget -= pages - before
                }
            }
        }
        android.util.Log.i(
            "AddonSearch",
            "\"$q\" in ${addon.displayName}/${catalog.name}: $added matched in $pages page(s) ($mode)"
        )
        return added
    }

    private fun metaOf(m: JSONObject): Meta? {
        val id = m.optString("id").trim().ifBlank { return null }
        val name = m.optString("name").trim().ifBlank { return null }
        val logo = m.optString("logo").ifBlank { m.optString("poster") }.trim()
            .takeIf { it.startsWith("http://") || it.startsWith("https://") }
        val ownGenre = m.optJSONArray("genres")?.optString(0)?.trim()?.ifBlank { null }
        return Meta(id, m.optString("type").trim(), name, logo, ownGenre)
    }

    private fun metasOf(json: JSONObject): List<Meta> {
        val arr = json.optJSONArray("metas") ?: json.optJSONArray("metasDetailed") ?: JSONArray()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(::metaOf) }
    }

    private data class Meta(val id: String, val type: String, val name: String, val logo: String?, val genre: String?)

    private fun genreOptions(catalog: JSONObject): List<String> {
        val extra = catalog.optJSONArray("extra") ?: return legacyGenres(catalog)
        for (i in 0 until extra.length()) {
            val e = extra.optJSONObject(i) ?: continue
            if (!e.optString("name").equals("genre", true)) continue
            val opts = e.optJSONArray("options") ?: return emptyList()
            return (0 until opts.length()).mapNotNull { opts.optString(it).trim().ifBlank { null } }.distinct()
        }
        return legacyGenres(catalog)
    }

    /** Older add-ons list their genres as "genres" next to "extraSupported". */
    private fun legacyGenres(catalog: JSONObject): List<String> {
        val supported = catalog.optJSONArray("extraSupported") ?: return emptyList()
        val hasGenre = (0 until supported.length()).any { supported.optString(it).equals("genre", true) }
        if (!hasGenre) return emptyList()
        val g = catalog.optJSONArray("genres") ?: return emptyList()
        return (0 until g.length()).mapNotNull { g.optString(it).trim().ifBlank { null } }.distinct()
    }

    /**
     * The fullest page a list has answered with, shared by its groups. A page the server cut off is about
     * that full, so one with less than half of it is the last, and the empty page after it need not be asked
     * for. That empty page used to double the requests of a list with many small groups.
     */
    internal class FullPage {
        private val most = java.util.concurrent.atomic.AtomicInteger()
        fun isLast(size: Int): Boolean = size * 2 < most.getAndUpdate { maxOf(it, size) }
    }

    /** Every page of one group (or of the whole list): until a page is the last, is empty or brings nothing new. */
    private suspend fun readAll(
        pl: PlaylistSource, genre: String?, seenTotal: MutableSet<String>, date: String? = null,
        limit: Int? = null, fullPage: FullPage = FullPage(), onPage: (List<Meta>) -> Unit = {}
    ): List<Meta> {
        val list = ArrayList<Meta>()
        val seen = HashSet<String>()
        var skip = 0
        for (page in 0 until MAX_PAGES) {
            coroutineContext.ensureActive()
            val extra = buildList {
                genre?.let { add("genre" to it) }
                date?.let { add("date" to it) }
                if (skip > 0 || limit != null) add("skip" to skip.toString())
                limit?.let { add("limit" to it.toString()) }
            }
            val json = try { fetch(catalogUrl(pl.url, pl.addonType, pl.addonCatalog, extra)) } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException || page == 0) throw e
                // A later page that fails (some add-ons don't do pages and hang or error on
                // "skip"): keep the channels already read instead of losing the whole list.
                LiveTvLoadReport.add("Add-on list \"${pl.name}\"${genre?.let { " ($it)" } ?: ""}: page ${page + 1} couldn't be read (${reason(e)}); kept the ${list.size} channels read before it")
                android.util.Log.w(
                    "AddonChannels",
                    "Add-on list \"${pl.name}\"${genre?.let { " ($it)" } ?: ""}: page ${page + 1} failed (${reason(e)}), kept ${list.size}"
                )
                break
            }
            val metas = json.optJSONArray("metas") ?: json.optJSONArray("metasDetailed") ?: JSONArray()
            var added = 0
            val pageMetas = ArrayList<Meta>()
            for (i in 0 until metas.length()) {
                val m = metas.optJSONObject(i) ?: continue
                val id = m.optString("id").trim().ifBlank { null } ?: continue
                val name = m.optString("name").trim().ifBlank { null } ?: continue
                if (!seen.add(id)) continue
                added++
                if (seenTotal.size >= MAX_CHANNELS) break
                seenTotal += id
                val logo = m.optString("logo").ifBlank { m.optString("poster") }.trim()
                    .takeIf { it.startsWith("http://") || it.startsWith("https://") }
                val ownGenre = m.optJSONArray("genres")?.optString(0)?.trim()?.ifBlank { null }
                val meta = Meta(id, m.optString("type").trim(), name, logo, ownGenre)
                list += meta
                pageMetas += meta
            }
            if (pageMetas.isNotEmpty()) onPage(pageMetas)
            if (metas.length() == 0 || added == 0 || seenTotal.size >= MAX_CHANNELS || fullPage.isLast(metas.length())) break
            skip += metas.length()
        }
        return list
    }

    // ------------------------------------------------------------------ the add-on's own guide

    /** Days asked for at most (an add-on usually has a day or two, a few have a week). */
    private const val MAX_GUIDE_DAYS = 9
    /** Pages read per day, for guides that come in pages (30,000 channels at 200 a page). */
    private const val MAX_GUIDE_PAGES = 150

    /**
     * Whether a list brings its own guide (Stremio's native EPG): the add-on says it provides one
     * and the list can be asked for a day ("date"). Its channels then get their listings from the
     * add-on itself, matched by the channel's own id rather than by name.
     */
    private fun hasGuide(manifest: JSONObject, catalog: JSONObject): Boolean {
        if (manifest.optJSONObject("behaviorHints")?.optBoolean("epgProvider") != true) return false
        return extraNames(catalog).contains("date")
    }

    /**
     * The manifest's catalog for a saved list: the same id and type first, else the same id alone.
     * The saved type can be out of date while the add-on still offers the catalog under its id.
     */
    private fun manifestCatalog(manifest: JSONObject, pl: PlaylistSource): JSONObject? {
        val all = manifest.optJSONArray("catalogs")
            ?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }
            .orEmpty()
        return all.firstOrNull { it.optString("id") == pl.addonCatalog && it.optString("type").equals(pl.addonType, true) }
            ?: all.firstOrNull { it.optString("id") == pl.addonCatalog }
    }

    /** Channels to ask for per page: lots at once when the list takes a "limit", else the add-on's own page size. */
    private fun pageLimit(catalog: JSONObject): Int? = if ("limit" in extraNames(catalog)) PAGE_LIMIT else null

    private fun extraNames(catalog: JSONObject): Set<String> {
        val names = HashSet<String>()
        catalog.optJSONArray("extra")?.let { e ->
            for (i in 0 until e.length()) e.optJSONObject(i)?.optString("name")?.lowercase(Locale.ROOT)?.let { names += it }
        }
        catalog.optJSONArray("extraSupported")?.let { e ->
            for (i in 0 until e.length()) names += e.optString(i).lowercase(Locale.ROOT)
        }
        return names
    }

    /** The add-on's id for an add-on channel (what its guide lists the channel under), or null. */
    fun channelId(url: String?): String? = if (isRef(url)) decode(url!!)?.id else null

    /**
     * The list's own guide, written into [out] as an XMLTV guide (zipped), so it goes through the
     * same storage and matching as any guide. Each day between [fromMs] and [toMs] is asked for
     * (Stremio's days are UTC days); shows are listed under the channel's own add-on id. Returns
     * how many shows were written. Throws when the add-on couldn't be reached at all.
     */
    suspend fun writeGuide(pl: PlaylistSource, fromMs: Long, toMs: Long, out: java.io.OutputStream): Int = withContext(Dispatchers.IO) {
        val manifest = runCatching { fetch(manifestUrl(pl.url)) }.getOrElse { throw unreachable(pl.name, it) }
        val catalog = manifestCatalog(manifest, pl)
            ?: throw AddonLinkException("The add-on no longer offers \"${pl.name}\". It may have been changed or removed.")
        val pl = pl.copy(addonType = catalog.optString("type").ifBlank { pl.addonType })
        val limit = pageLimit(catalog)?.let { GUIDE_PAGE_LIMIT }
        val utc = java.util.TimeZone.getTimeZone("UTC")
        val day = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = utc }
        val dayMs = 24 * 60 * 60_000L
        // Add-on guides hold today and the days ahead, not weeks back: start no earlier than yesterday,
        // so a long "past hours" setting doesn't use up the days asked for on days that are empty.
        val startMs = maxOf(fromMs, System.currentTimeMillis() - dayMs)
        var d = startMs - Math.floorMod(startMs, dayMs)
        val channels = LinkedHashMap<String, Pair<String, String?>>()
        // Channel id -> its shows by start time (the same show from two days is kept once).
        val shows = HashMap<String, java.util.TreeMap<Long, Show>>()
        var answered = 0
        var lastError: Throwable? = null
        val fullPage = FullPage()
        var emptyAhead = 0
        var days = 0
        while (d < toMs && days < MAX_GUIDE_DAYS) {
            coroutineContext.ensureActive()
            val date = day.format(java.util.Date(d))
            val before = shows.values.sumOf { it.size }
            var skip = 0
            var gotDay = false
            // A day's guide can come in pages like the list (PenguPlay: 200 channels a page), even
            // when the add-on doesn't say so: asked until a page is empty, repeats or fails.
            val dayIds = HashSet<String>()
            for (page in 0 until MAX_GUIDE_PAGES) {
                coroutineContext.ensureActive()
                val extra = buildList {
                    add("date" to date)
                    if (skip > 0 || limit != null) add("skip" to skip.toString())
                    limit?.let { add("limit" to it.toString()) }
                }
                val json = try { fetch(catalogUrl(pl.url, pl.addonType, pl.addonCatalog, extra)) } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastError = e
                    if (page > 0) LiveTvLoadReport.add("Add-on guide \"${pl.name}\" $date: page ${page + 1} couldn't be read (${reason(e)}); kept the pages before it")
                    break
                }
                gotDay = true
                val metas = json.optJSONArray("metasDetailed") ?: json.optJSONArray("metas") ?: JSONArray()
                if (metas.length() == 0) break
                var newIds = 0
                for (i in 0 until metas.length()) {
                    val m = metas.optJSONObject(i) ?: continue
                    val id = m.optString("id").trim().ifBlank { null } ?: continue
                    if (dayIds.add(id)) newIds++
                    val name = m.optString("name").trim()
                    if (id !in channels) channels[id] = name to m.optString("logo").ifBlank { m.optString("poster") }.trim().ifBlank { null }
                    val videos = m.optJSONArray("videos") ?: continue
                    val list = shows.getOrPut(id) { java.util.TreeMap() }
                    for (j in 0 until videos.length()) {
                        val v = videos.optJSONObject(j) ?: continue
                        val start = time(v.opt("startTime")) ?: continue
                        val stop = time(v.opt("endTime")) ?: continue
                        if (stop <= start) continue
                        val title = v.optString("title").trim().ifBlank { v.optString("name").trim() }.ifBlank { null } ?: continue
                        list[start] = Show(
                            start, stop, title,
                            v.optString("overview").trim().ifBlank { v.optString("description").trim() }.ifBlank { null },
                            v.optJSONArray("genres")?.optString(0)?.trim()?.ifBlank { null },
                            v.optString("thumbnail").trim().takeIf { it.startsWith("http://") || it.startsWith("https://") }
                        )
                    }
                }
                if (newIds == 0 || fullPage.isLast(metas.length())) break
                skip += metas.length()
            }
            if (gotDay) answered++
            // Past today, two days in a row with nothing: the add-on's guide ends there.
            val added = shows.values.sumOf { it.size } - before
            if (d > System.currentTimeMillis() && added == 0) { if (++emptyAhead >= 2) break } else emptyAhead = 0
            d += dayMs
            days++
        }
        if (answered == 0) {
            LiveTvLoadReport.add("Add-on guide \"${pl.name}\": no day could be read (${lastError?.let { reason(it) } ?: "no answer"})")
            throw unreachable(pl.name, lastError)
        }
        val stamp = java.text.SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US).apply { timeZone = utc }
        val at = java.util.Date(0L)
        fun ts(ms: Long): String { at.time = ms; return stamp.format(at) }
        var count = 0
        java.util.zip.GZIPOutputStream(out).use { gz ->
            val xml = android.util.Xml.newSerializer().apply { setOutput(gz, "UTF-8") }
            fun text(tag: String, value: String?) { if (!value.isNullOrBlank()) { xml.startTag(null, tag); xml.text(value); xml.endTag(null, tag) } }
            xml.startDocument("UTF-8", true); xml.startTag(null, "tv")
            for ((id, info) in channels) {
                xml.startTag(null, "channel"); xml.attribute(null, "id", id)
                text("display-name", info.first.ifBlank { id })
                info.second?.takeIf { it.startsWith("http://") || it.startsWith("https://") }?.let {
                    xml.startTag(null, "icon"); xml.attribute(null, "src", it); xml.endTag(null, "icon")
                }
                xml.endTag(null, "channel")
            }
            for ((id, list) in shows) for (s in list.values) {
                xml.startTag(null, "programme"); xml.attribute(null, "channel", id)
                xml.attribute(null, "start", ts(s.start)); xml.attribute(null, "stop", ts(s.stop))
                text("title", s.title); text("desc", s.desc); text("category", s.category)
                s.image?.let { xml.startTag(null, "icon"); xml.attribute(null, "src", it); xml.endTag(null, "icon") }
                xml.endTag(null, "programme")
                count++
            }
            xml.endTag(null, "tv"); xml.endDocument(); xml.flush()
        }
        LiveTvLoadReport.add("Add-on guide \"${pl.name}\": $count shows for ${shows.count { it.value.isNotEmpty() }} of ${channels.size} channels over $answered day(s)")
        count
    }

    private class Show(val start: Long, val stop: Long, val title: String, val desc: String?, val category: String?, val image: String?)

    /** An ISO 8601 time ("2026-09-12T18:00:00.000Z", "…+01:00") or epoch time (seconds or ms). */
    private fun time(v: Any?): Long? {
        when (v) {
            null, JSONObject.NULL -> return null
            is Number -> return v.toLong().let { if (it < 100_000_000_000L) it * 1000 else it }
        }
        val s = v.toString().trim().ifBlank { return null }
        s.toLongOrNull()?.let { return if (it < 100_000_000_000L) it * 1000 else it }
        return runCatching { java.time.OffsetDateTime.parse(s).toInstant().toEpochMilli() }.getOrNull()
            ?: runCatching { java.time.Instant.parse(s).toEpochMilli() }.getOrNull()
            ?: runCatching { java.time.LocalDateTime.parse(s).toInstant(java.time.ZoneOffset.UTC).toEpochMilli() }.getOrNull()
    }

    // ------------------------------------------------------------------ links

    fun isRef(url: String?): Boolean = url?.startsWith(PREFIX) == true

    private data class Ref(val base: String, val type: String, val id: String)

    fun ref(base: String, type: String, id: String): String {
        val json = JSONObject().put("b", base).put("t", type).put("i", id).toString()
        return PREFIX + Base64.encodeToString(json.toByteArray(Charsets.UTF_8), Base64.NO_WRAP or Base64.URL_SAFE)
    }

    private fun decode(url: String): Ref? = runCatching {
        val o = JSONObject(String(Base64.decode(url.removePrefix(PREFIX), Base64.NO_WRAP or Base64.URL_SAFE), Charsets.UTF_8))
        Ref(o.getString("b"), o.getString("t"), o.getString("i"))
    }.getOrNull()

    /** The add-on channel a [ref] link names, without the link itself: base, type and channel id. */
    fun refIdentity(url: String?): String? = decode(url ?: return null)?.let { refIdentity(it.base, it.type, it.id) }

    fun refIdentity(base: String, type: String, id: String): String {
        val (path, query) = split(base)
        return "$path$query|${type.trim().lowercase(Locale.ROOT)}|$id"
    }

    private class Cached(val at: Long, val links: List<Link>)
    private val cache = ConcurrentHashMap<String, Cached>()

    /**
     * The link to open for an add-on channel: its first one, or on a later try ([attempt]) the
     * next one, so a dead link doesn't stop the channel. Asked again once every link was tried or
     * the answer is a few minutes old. Throws [AddonLinkException] with a message to show.
     */
    suspend fun pick(channel: LiveChannel, attempt: Int = 0): Link {
        val r = decode(channel.url) ?: throw AddonLinkException("This channel's add-on details are damaged. Update the playlist.")
        val now = System.currentTimeMillis()
        val cached = cache[channel.url]?.takeIf { now - it.at < LINKS_TTL_MS && attempt < it.links.size }
        val links = cached?.links ?: fetchLinks(r, channel.sourceName.ifBlank { "this add-on" }).also {
            if (cache.size > 300) cache.clear()
            cache[channel.url] = Cached(now, it)
        }
        if (links.isEmpty()) throw AddonLinkException("${channel.name} has no link at the moment. Try again later or pick another channel.")
        return links[attempt.coerceAtLeast(0) % links.size]
    }

    /** Forget a channel's links (they all failed): the next try asks the add-on again. */
    fun forget(channel: LiveChannel) { cache.remove(channel.url) }

    private suspend fun fetchLinks(r: Ref, listName: String): List<Link> = withContext(Dispatchers.IO) {
        val (path, query) = split(r.base)
        val url = "$path/stream/${enc(r.type)}/${enc(r.id)}.json$query"
        val json = try { fetch(url, background = false) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { throw unreachable(listName, e) }
        val streams = json.optJSONArray("streams") ?: JSONArray()
        (0 until streams.length()).mapNotNull { i ->
            val s = streams.optJSONObject(i) ?: return@mapNotNull null
            val link = s.optString("url").trim().takeIf { it.startsWith("http://") || it.startsWith("https://") }
                ?: return@mapNotNull null
            val info = listOf("name", "title", "description").joinToString(" ") { s.optString(it) }
            if (NOT_A_STREAM.containsMatchIn(info)) return@mapNotNull null
            val headers = HashMap<String, String>()
            s.optJSONObject("behaviorHints")?.optJSONObject("proxyHeaders")?.optJSONObject("request")?.let { h ->
                h.keys().forEach { k -> h.optString(k).takeIf { it.isNotBlank() }?.let { headers[k] = it } }
            }
            Link(link, headers)
        }.distinctBy { it.url }
    }

    /** The message for a link that couldn't be got (the player and Multiview show it). */
    fun failureMessage(e: Throwable, channel: LiveChannel): String =
        (e as? AddonLinkException)?.message ?: unreachable(channel.sourceName.ifBlank { "this add-on" }, e).message.orEmpty()

    /** Why a request to an add-on failed, in a few words for the report. */
    private fun reason(e: Throwable): String = when (e) {
        is TooManyRequests -> "asked too often"
        is java.net.SocketTimeoutException, is java.io.InterruptedIOException -> "no answer in time"
        is java.net.ConnectException -> "couldn't connect"
        is java.net.UnknownHostException -> "address not found"
        is org.json.JSONException -> "answer wasn't readable"
        else -> e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
    }

    private fun unreachable(listName: String, cause: Throwable?): AddonLinkException {
        if (cause is AddonLinkException) return cause
        val local = cause is java.net.ConnectException
        return AddonLinkException(
            if (local) "Couldn't reach the add-on for $listName. If it's an app on this TV (like CNCVerse Bridge), open it and try again."
            else "The add-on for $listName didn't answer. If it's an app on this TV (like CNCVerse Bridge), make sure it's running, then try again."
        )
    }

    // ------------------------------------------------------------------ addresses

    /** The add-on's address without "/manifest.json", and its "?…" part (some add-ons keep settings there). */
    private fun split(baseUrl: String): Pair<String, String> {
        val clean = baseUrl.trim().trimEnd('/')
        val q = clean.indexOf('?')
        var path = if (q >= 0) clean.substring(0, q).trimEnd('/') else clean
        if (path.endsWith("/manifest.json", true)) path = path.dropLast("/manifest.json".length)
        return path to (if (q >= 0) clean.substring(q) else "")
    }

    private fun manifestUrl(base: String): String = split(base).let { (p, q) -> "$p/manifest.json$q" }

    private fun catalogUrl(base: String, type: String, id: String, extra: List<Pair<String, String>>): String {
        val (path, query) = split(base)
        val args = if (extra.isEmpty()) "" else "/" + extra.joinToString("&") { enc(it.first) + "=" + enc(it.second) }
        return "$path/catalog/${enc(type)}/${enc(id)}$args.json$query"
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun attr(s: String): String = s.replace('"', '\'').replace('\n', ' ').replace('\r', ' ')

    // ------------------------------------------------------------------ pacing

    /** Request times per add-on server (last minute), and when a server that said "too many" may be asked again. */
    private val recent = ConcurrentHashMap<String, ArrayDeque<Long>>()
    private val holdUntil = ConcurrentHashMap<String, Long>()
    /** Servers that said "too many requests": they get the slow rate from then on. */
    private val slowed: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val gates = ConcurrentHashMap<String, kotlinx.coroutines.sync.Mutex>()

    private fun hostOf(url: String): String =
        runCatching { java.net.URI(url).host?.lowercase(Locale.ROOT) }.getOrNull() ?: url

    /** An add-on on this TV or the home network (CNCVerse Bridge…): asked as fast as it answers. */
    private fun isLocal(host: String): Boolean =
        host == "localhost" || host == "::1" || host.startsWith("127.") || host.startsWith("10.") ||
            host.startsWith("192.168.") || Regex("^172\\.(1[6-9]|2\\d|3[01])\\.").containsMatchIn(host) || host.endsWith(".local")

    private fun note(host: String, now: Long) {
        val q = recent.getOrPut(host) { ArrayDeque() }
        synchronized(q) { q.addLast(now); while (q.isNotEmpty() && now - q.first() >= 60_000L) q.removeFirst() }
    }

    /** Waits until a background request to [host] keeps it under its limit, then counts it. */
    private suspend fun pace(host: String) {
        if (isLocal(host)) return
        gates.getOrPut(host) { kotlinx.coroutines.sync.Mutex() }.withLock {
            while (true) {
                coroutineContext.ensureActive()
                val now = System.currentTimeMillis()
                val hold = (holdUntil[host] ?: 0L) - now
                if (hold > 0) { kotlinx.coroutines.delay(hold); continue }
                val q = recent.getOrPut(host) { ArrayDeque() }
                val wait = synchronized(q) {
                    while (q.isNotEmpty() && now - q.first() >= 60_000L) q.removeFirst()
                    if (q.size < (if (SLOW_SERVER in host || host in slowed) SLOW_PER_MINUTE else FAST_PER_MINUTE)) { q.addLast(now); 0L } else q.first() + 60_000L - now + 50
                }
                if (wait <= 0) return
                kotlinx.coroutines.delay(wait)
            }
        }
    }

    /**
     * One request to an add-on. Background ones (lists, guides) are paced per server, wait and
     * try again when the add-on says "too many requests", and try once more after any other
     * failure (some add-ons miss the odd request). Tuning a channel ([background] false) never waits.
     */
    private suspend fun fetch(url: String, background: Boolean = true): JSONObject {
        val host = hostOf(url)
        val client = if (background) refreshHttp else http
        var busyTries = 0
        var retried = false
        while (true) {
            if (background) pace(host) else note(host, System.currentTimeMillis())
            try {
                return getJson(url, client)
            } catch (e: TooManyRequests) {
                val wait = ((e.retryAfterSec ?: 20L).coerceIn(5L, 60L)) * 1000L
                holdUntil[host] = System.currentTimeMillis() + wait
                slowed += host
                if (!background || ++busyTries > 3) throw e
                LiveTvLoadReport.add("Add-on at $host: asked too often, waiting ${wait / 1000} s")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!background || retried) throw e
                retried = true
                kotlinx.coroutines.delay(3_000L)
            }
        }
    }

    /** The add-on said it's being asked too often ("too many requests"). */
    private class TooManyRequests(val retryAfterSec: Long?) : IOException("HTTP 429")

    private fun getJson(url: String, client: Call.Factory): JSONObject {
        val host = hostOf(url)
        val defaultAgent = if (com.nuvio.tv.livetv.player.LiveTvUserAgentFallback.isFallbackHost(host)) {
            com.nuvio.tv.livetv.player.LiveTvUserAgentFallback.FALLBACK_USER_AGENT
        } else LiveTvRepository.DEFAULT_UA
        fun attempt(agent: String): Triple<Int, String?, String> {
            val request = Request.Builder().url(url).header("User-Agent", agent).build()
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                return Triple(response.code, response.header("Retry-After"), body)
            }
        }
        var (code, retryAfter, body) = attempt(defaultAgent)
        val fallbackAgent = com.nuvio.tv.livetv.player.LiveTvUserAgentFallback.FALLBACK_USER_AGENT
        if (defaultAgent != fallbackAgent &&
            com.nuvio.tv.livetv.player.LiveTvUserAgentFallback.shouldRetry(code, defaultAgent)
        ) {
            val retry = attempt(fallbackAgent)
            code = retry.first; retryAfter = retry.second; body = retry.third
            if (code in 200..299) com.nuvio.tv.livetv.player.LiveTvUserAgentFallback.rememberHost(host)
            else if (code in com.nuvio.tv.livetv.player.LiveTvUserAgentFallback.rejectionCodes) {
                com.nuvio.tv.livetv.player.LiveTvUserAgentFallback.forgetHost(host)
            }
        } else if (defaultAgent == fallbackAgent && code in com.nuvio.tv.livetv.player.LiveTvUserAgentFallback.rejectionCodes &&
            LiveTvRepository.DEFAULT_UA != fallbackAgent
        ) {
            // A remembered host that now refuses the fallback agent: forget it and try the
            // normal agent once so it can recover.
            com.nuvio.tv.livetv.player.LiveTvUserAgentFallback.forgetHost(host)
            val retry = attempt(LiveTvRepository.DEFAULT_UA)
            code = retry.first; retryAfter = retry.second; body = retry.third
        }
        if (code == 429) throw TooManyRequests(retryAfter?.trim()?.toLongOrNull())
        if (code !in 200..299) throw IOException("HTTP $code")
        if (body.isEmpty()) throw IOException("Empty response")
        return JSONObject(body)
    }
}
