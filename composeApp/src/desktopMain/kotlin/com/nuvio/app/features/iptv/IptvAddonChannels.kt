package com.nuvio.app.features.iptv

import com.nuvio.app.features.addons.AddonCatalog
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.buildAddonResourceUrl
import com.nuvio.app.features.addons.fetchAddonResponseText
import com.nuvio.app.features.youtube.OneTubeDebugLog
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Live TV channels from installed Stremio-style addons: the `tv`, `sport` and `events` catalogs.
 *
 * The same rules as the TV app (AddonChannelRepository): a catalog entry gives the channel, and its
 * stream is asked for only when the channel is opened, because live links expire.
 */
internal object IptvAddonChannels {
    private val liveTypes = setOf("tv", "sport", "sports", "events")
    private val json = Json { ignoreUnknownKeys = true }
    /** Same as the TV app (AddonChannels): guide pages of 1,000 channels, up to 150 pages a day. */
    private const val MAX_GUIDE_PAGES = 150
    private const val GUIDE_PAGE_LIMIT = 1_000
    /** Days a guide is read for at most (the TV app: 9). */
    private const val MAX_GUIDE_DAYS = 9
    /** Same limits as the TV app (AddonChannels): channels asked for per page, pages per genre, channels per list. */
    private const val LIST_PAGE_LIMIT = 2_000
    private const val MAX_LIST_PAGES = 150
    private const val MAX_LIST_CHANNELS = 30_000
    /** Channels read so far are shown at most this often while a long list is still loading. */
    private const val PARTIAL_INTERVAL_MS = 3_000L
    /**
     * Background requests (lists and guides) per minute to one add-on server. PenguPlay answers at most 15
     * a minute; the TV app keeps to 12 (AddonChannels). Servers without a known limit get more, until one
     * says "too many" (HTTP 429): from then on it gets the low rate too. Tuning a channel never waits here.
     */
    private const val SLOW_PER_MINUTE = 12
    private const val FAST_PER_MINUTE = 90
    private const val SLOW_SERVER = "pengu"
    /** Genres of one list read at the same time. */
    private const val LIST_PARALLELISM = 4
    /** How long a guide read for one list serves the other lists of the same add-on. */
    private const val GUIDE_REUSE_MS = 10 * 60_000L

    private class ServerPace(@Volatile var perMinute: Int) {
        val lock = Mutex()
        val times = ArrayDeque<Long>()
    }

    private val paces = ConcurrentHashMap<String, ServerPace>()
    /** Live TV lists being read now; scans that can wait (Sports) let them go first. */
    private val listsLoading = AtomicInteger()

    private fun paceFor(url: String): ServerPace {
        val host = url.substringAfter("://").substringBefore('/').lowercase()
        return paces.getOrPut(host) { ServerPace(if (SLOW_SERVER in host) SLOW_PER_MINUTE else FAST_PER_MINUTE) }
    }

    /** Waits until one more background request fits in that server's minute, then counts it. */
    private suspend fun paceAddonRequest(url: String, canWait: Boolean) {
        while (canWait && listsLoading.get() > 0) delay(1_000)
        val pace = paceFor(url)
        while (true) {
            val waitMs = pace.lock.withLock {
                val now = System.currentTimeMillis()
                while (pace.times.isNotEmpty() && now - pace.times.first() >= 60_000L) pace.times.removeFirst()
                if (pace.times.size < pace.perMinute) {
                    pace.times.addLast(now)
                    0L
                } else {
                    60_000L - (now - pace.times.first()) + 50L
                }
            }
            if (waitMs <= 0L) return
            delay(waitMs)
        }
    }

    /** One paced background request. A server that says "too many" is asked again, slower. */
    private suspend fun fetchPaced(url: String, canWait: Boolean = false): String {
        var attempt = 0
        while (true) {
            paceAddonRequest(url, canWait)
            try {
                return fetchAddonResponseText(url)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (++attempt > 2 || "429" !in e.message.orEmpty()) throw e
                paceFor(url).perMinute = SLOW_PER_MINUTE
                delay(15_000L * attempt)
            }
        }
    }

    private const val MANIFEST_SUFFIX = "/manifest.json"

    /**
     * The stable id of one addon catalog as a Live TV source: "addon_" and the first 32 hex characters of
     * the SHA-256 of "<base>|<catalogId>|<type>" (base: [addonBaseUrl]; type: [liveType], "tv" when not
     * given). The same on the TV and phone, so two devices that add the same list merge into one. Sources
     * saved earlier under "addon|<url>|<catalog>" keep that id; they still match by address ([isSourceFor]).
     */
    fun sourceId(manifestUrl: String, catalogId: String, catalogType: String? = null): String {
        val key = "${addonBaseUrl(manifestUrl)}|$catalogId|${liveType(catalogType)}"
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        return "addon_" + digest.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }.take(32)
    }

    /**
     * An add-on's address as its list is saved (the TV's and phone's form): without "/manifest.json" (in
     * any letter case) and without a trailing slash, keeping any "?…" part.
     */
    fun addonBaseUrl(url: String): String {
        val clean = url.trim().trimEnd('/')
        val q = clean.indexOf('?')
        var path = (if (q >= 0) clean.substring(0, q) else clean).trimEnd('/')
        if (path.endsWith(MANIFEST_SUFFIX, ignoreCase = true)) path = path.dropLast(MANIFEST_SUFFIX.length).trimEnd('/')
        return if (q >= 0) path + clean.substring(q) else path
    }

    /** Whether two add-on addresses point at the same add-on, with or without "/manifest.json". */
    fun sameAddon(a: String, b: String): Boolean = addonBaseUrl(a) == addonBaseUrl(b)

    /** A catalog's type as the TV writes it: lower case, "tv" when the add-on gives none. */
    fun liveType(raw: String?): String = raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: "tv"

    /**
     * Whether a Live TV source is this add-on catalog: the same add-on, catalog id and type the TV matches
     * its add-on playlist by. A list the TV made has its own id, so the match is by these, not by [sourceId].
     */
    fun isSourceFor(source: IptvSource, catalog: LiveCatalog): Boolean =
        source.kind == "addon" && source.catalogId == catalog.catalogId &&
            sameAddon(source.url, catalog.manifestUrl) && liveType(source.catalogType) == liveType(catalog.catalogType)

    /** A catalog of an installed addon that can be added as Live TV source. */
    data class LiveCatalog(
        val manifestUrl: String,
        val addonName: String,
        val catalogId: String,
        val catalogType: String,
        val catalogName: String,
    )

    /** Every live catalog of every installed, enabled addon. */
    fun availableCatalogs(): List<LiveCatalog> =
        AddonRepository.uiState.value.addons
            .filter { it.isActive }
            .flatMap { addon ->
                val manifest = addon.manifest ?: return@flatMap emptyList()
                manifest.catalogs
                    .filter { isLiveCatalog(it) }
                    .map { catalog ->
                        LiveCatalog(
                            manifestUrl = addon.manifestUrl,
                            addonName = manifest.name,
                            catalogId = catalog.id,
                            catalogType = catalog.type,
                            catalogName = catalog.name,
                        )
                    }
            }

    /**
     * Reads the catalog of an addon source as channels. Throws when the addon is not installed.
     * [onPartial] gets the channels read so far while more pages follow, [onFraction] how far it is.
     */
    suspend fun load(
        source: IptvSource,
        onPartial: (List<LiveChannel>) -> Unit = {},
        onFraction: (Float) -> Unit = {},
        canWait: Boolean = false,
    ): List<LiveChannel> {
        if (!canWait) listsLoading.incrementAndGet()
        try {
            return readList(source, onPartial, onFraction, canWait)
        } finally {
            if (!canWait) listsLoading.decrementAndGet()
        }
    }

    private suspend fun readList(
        source: IptvSource,
        onPartial: (List<LiveChannel>) -> Unit,
        onFraction: (Float) -> Unit,
        canWait: Boolean,
    ): List<LiveChannel> {
        // The installed addons load in the background, and nothing else loads them on the Live TV page
        // at start-up. Start them here and wait until this addon has settled: its manifest is in, it
        // failed, or it is turned off. An addon that is not in the list yet (its account is still
        // pulling the addon list) is not settled, so the wait does not give up early. Give up after 45 seconds.
        AddonRepository.initialize()
        withTimeoutOrNull(45_000) {
            AddonRepository.uiState.first { state ->
                val addon = state.addons.firstOrNull { sameAddon(it.manifestUrl, source.url) }
                addon != null && (
                    addon.manifest != null ||
                        !addon.enabled ||
                        (!addon.isRefreshing && addon.errorMessage != null)
                    )
            }
        }
        // The add-on's manifest can fail to load once (the log showed "HTTP 502"). Try it again once, and
        // wait for that try, so a list that loaded a moment late still reads.
        val matchedNow = AddonRepository.uiState.value.addons.firstOrNull { sameAddon(it.manifestUrl, source.url) }
        if (matchedNow != null && matchedNow.manifest == null && matchedNow.enabled) {
            AddonRepository.refreshAddon(matchedNow.manifestUrl, forceRefresh = true)
            withTimeoutOrNull(45_000) {
                AddonRepository.uiState.first { state ->
                    val addon = state.addons.firstOrNull { sameAddon(it.manifestUrl, source.url) }
                    addon == null || addon.manifest != null || (!addon.isRefreshing && addon.errorMessage != null)
                }
            }
        }
        val installed = AddonRepository.uiState.value.addons
        val found = installed.firstOrNull { sameAddon(it.manifestUrl, source.url) && it.isActive }
        OneTubeDebugLog.line(
            "iptv-addon [${source.name}] installed=${installed.size} " +
                "sameAddon=${installed.count { sameAddon(it.manifestUrl, source.url) }} " +
                "active=${found != null} hasManifest=${found?.manifest != null} catalogId='${source.catalogId}' " +
                "host=${source.url.substringBefore('%').substringBefore('{')}",
        )
        installed.forEach { OneTubeDebugLog.line("iptv-addon installed: ${it.manifest?.name ?: "?"} enabled=${it.enabled} active=${it.isActive} error=${it.errorMessage ?: "-"}") }
        val addon = found ?: run {
            val failed = installed.firstOrNull { sameAddon(it.manifestUrl, source.url) }
            error(
                failed?.errorMessage?.takeIf { it.isNotBlank() }?.let { "The add-on did not load: $it" }
                    ?: "This addon is no longer installed or is turned off.",
            )
        }
        val manifest = addon.manifest ?: error("The addon has not loaded yet.")
        val catalog = catalogFor(manifest.catalogs, source)
            ?: error("This Live TV catalog is no longer in the addon.")
        OneTubeDebugLog.line("iptv-addon [${source.name}] catalog=${catalog.id} (${catalog.name}) type=${catalog.type}")
        val type = liveType(catalog.type)
        val metas = readCatalogPages(addon.manifestUrl, type, catalog, canWait, onFraction) { soFar ->
            onPartial(channelsOf(source, catalog, type, soFar))
        }
        OneTubeDebugLog.line("iptv-addon [${source.name}] metas=${metas.size}")
        return channelsOf(source, catalog, type, metas)
    }

    /** The channels of the catalog entries read; the same entries always give the same keys. */
    private fun channelsOf(
        source: IptvSource,
        catalog: AddonCatalog,
        type: String,
        metas: List<Pair<String, CatalogMeta>>,
    ): List<LiveChannel> {
        val fallbackGroup = source.name.substringAfter(" · ", source.name)
        val seen = HashSet<String>()
        var number = 0
        return metas.mapNotNull { (genre, meta) ->
            val itemId = meta.id.trim().takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val name = meta.name.trim().takeIf { it.isNotBlank() } ?: itemId
            val key = "${source.id}|$itemId"
            if (!seen.add(key)) return@mapNotNull null
            number++
            LiveChannel(
                key = key,
                sourceId = source.id,
                sourceName = source.name,
                name = name,
                tvgId = itemId,
                tvgName = name,
                logo = meta.logo ?: meta.poster,
                // The group is the genre the channel was read under, else its own genre, else the catalog part of the
                // name ("Today"). The same groups the TV app makes for the same list.
                group = genre.ifBlank { meta.firstGenre() ?: fallbackGroup },
                number = number,
                url = "",
                headers = emptyMap(),
                catchup = null,
                drm = null,
                quality = qualityOf(name),
                addonManifestUrl = source.url,
                // The type the add-on lists this item under, else the catalog's as the add-on writes it; the
                // stream is asked for under it (as the TV does). "tv" only when neither says.
                addonType = meta.type.trim().ifBlank { catalog.type }.ifBlank { type },
                addonItemId = itemId,
            )
        }
    }

    /**
     * Every channel of one list: once per genre the catalog offers (once without a genre when it offers
     * none), page by page with "skip", and with a "limit" when the catalog takes one. Without this an add-on
     * answers with its first page only (PenguPlay: 200). Each channel comes with the genre it was read under
     * ("" when none). A later page that fails keeps the channels read before it.
     *
     * Every request counts against the server's limit, so two kinds are saved: the empty page after a page
     * that was clearly the last ([CatalogPager]), and, where the add-on can, the reading per genre
     * ([readWithoutGenres]).
     */
    private suspend fun readCatalogPages(
        manifestUrl: String,
        type: String,
        catalog: AddonCatalog,
        canWait: Boolean,
        onFraction: (Float) -> Unit,
        onPartial: (List<Pair<String, CatalogMeta>>) -> Unit,
    ): List<Pair<String, CatalogMeta>> {
        val limit = if (catalog.extra.any { it.name.equals("limit", true) }) LIST_PAGE_LIMIT else null
        val genreExtra = catalog.extra.firstOrNull { it.name.equals("genre", true) }
        val genres = genreExtra?.options?.map { it.trim() }?.filter { it.isNotEmpty() }?.distinct().orEmpty()
        val startedAt = System.currentTimeMillis()
        val requests = AtomicInteger()
        val pager = CatalogPager { genre, skip ->
            val parts = buildList {
                if (genre.isNotEmpty()) add("genre=" + URLEncoder.encode(genre, "UTF-8").replace("+", "%20"))
                if (skip > 0 || limit != null) add("skip=$skip")
                limit?.let { add("limit=$it") }
            }
            val extra = parts.joinToString("&").takeIf { it.isNotEmpty() }
            requests.incrementAndGet()
            parseCatalogMetas(fetchPaced(buildAddonResourceUrl(manifestUrl, "catalog", type, catalog.id, extra), canWait))
        }
        fun done(how: String, count: Int) = OneTubeDebugLog.line(
            "iptv-addon list [${catalog.id}] $how: $count channels, genres=${genres.size} limit=${limit ?: "none"} " +
                "requests=${requests.get()} in ${(System.currentTimeMillis() - startedAt) / 1000}s",
        )

        if (genres.size > 3 && genreExtra?.isRequired != true) {
            pager.readWithoutGenres(genres)?.let {
                done("read at once", it.size)
                return it
            }
        }

        val wanted = genres.ifEmpty { listOf("") }
        val read = arrayOfNulls<List<CatalogMeta>>(wanted.size)
        val lock = Any()
        var shownAtMs = 0L
        fun soFar(): List<Pair<String, CatalogMeta>> = synchronized(lock) {
            read.flatMapIndexed { index, metas -> metas.orEmpty().map { wanted[index] to it } }.take(MAX_LIST_CHANNELS)
        }
        val gate = Semaphore(LIST_PARALLELISM)
        coroutineScope {
            wanted.forEachIndexed { index, genre ->
                launch {
                    gate.withPermit {
                        if (synchronized(lock) { read.sumOf { it?.size ?: 0 } } >= MAX_LIST_CHANNELS) return@withPermit
                        pager.read(genre) { metas ->
                            val show = synchronized(lock) {
                                read[index] = metas
                                val now = System.currentTimeMillis()
                                (now - shownAtMs >= PARTIAL_INTERVAL_MS).also { if (it) shownAtMs = now }
                            }
                            if (show) onPartial(soFar())
                        }
                        onFraction(synchronized(lock) { read.count { it != null } }.toFloat() / wanted.size)
                    }
                }
            }
        }
        return soFar().also { done("read by genre", it.size) }
    }

    /** Reads the pages of one catalog. [fetch] gets a genre ("" for none) and how many entries to skip. */
    internal class CatalogPager(private val fetch: suspend (genre: String, skip: Int) -> List<CatalogMeta>) {
        /**
         * The fullest page seen. A page the server cut off is about that full, so one with less than half
         * of it is the last. Not "any less": some add-ons drop a few entries of a page after cutting it.
         */
        private val fullPage = AtomicInteger()

        /** Every entry of one genre. [onPage] gets all entries so far, also for a genre without any. */
        suspend fun read(
            genre: String,
            maxPages: Int = MAX_LIST_PAGES,
            onPage: (List<CatalogMeta>) -> Unit = {},
        ): List<CatalogMeta> {
            val out = LinkedHashMap<String, CatalogMeta>()
            var skip = 0
            for (page in 0 until maxPages) {
                val metas = try {
                    fetch(genre, skip)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (page == 0) throw e
                    OneTubeDebugLog.line("iptv-addon genre='$genre' page ${page + 1} failed: ${e.javaClass.simpleName} ${e.message.orEmpty().take(160)}; kept the channels before it")
                    break
                }
                val before = out.size
                metas.forEach { out.putIfAbsent(it.id, it) }
                onPage(out.values.toList())
                val full = fullPage.getAndUpdate { maxOf(it, metas.size) }
                if (metas.size * 2 < full || out.size == before || out.size >= MAX_LIST_CHANNELS) break
                skip += metas.size
            }
            return out.values.toList()
        }

        /**
         * The whole list in one go, for add-ons whose entries name their own genres. Null when the answer
         * is not provably the whole list, so it is read by genre instead: every genre on offer must
         * appear, and two genres read on their own must hold nothing that is missing here.
         */
        suspend fun readWithoutGenres(genres: List<String>): List<Pair<String, CatalogMeta>>? {
            // Not worth more requests than half of what reading by genre costs at least.
            val maxPages = (genres.size / 2).coerceAtLeast(2)
            val byName = genres.associateBy { it.lowercase() }
            val order = genres.withIndex().associate { it.value to it.index }
            try {
                val first = fetch("", 0)
                if (first.isEmpty() || first.none { it.genreNames().any { g -> g.lowercase() in byName } }) return null
                var pages = 1
                val all = LinkedHashMap<String, CatalogMeta>()
                first.forEach { all.putIfAbsent(it.id, it) }
                var full = first.size
                var last = first
                while (true) {
                    if (last.size * 2 < full) break
                    if (pages >= maxPages) return null
                    last = fetch("", all.size)
                    pages++
                    full = maxOf(full, last.size)
                    val before = all.size
                    last.forEach { all.putIfAbsent(it.id, it) }
                    if (all.size == before) break
                }
                val grouped = all.values.map { meta ->
                    // The genre it would have been read under first.
                    val genre = meta.genreNames().mapNotNull { byName[it.lowercase()] }.minByOrNull { order.getValue(it) }
                    (genre ?: return null) to meta
                }
                if (grouped.mapTo(HashSet()) { it.first }.size < genres.size) return null
                for (genre in listOf(genres.first(), genres.last())) {
                    if (fetch(genre, 0).any { it.id !in all }) return null
                }
                return grouped.sortedBy { order.getValue(it.first) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return null
            }
        }

        private fun CatalogMeta.genreNames(): List<String> =
            genres.orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }
    }

    /** The first genre an item lists itself under (the TV app's "genres" of a meta), if any. */
    private fun CatalogMeta.firstGenre(): String? =
        runCatching { genres?.firstOrNull()?.jsonPrimitive?.contentOrNull }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }

    /** The playable link for an addon channel, or null when the addon offers none right now. */
    suspend fun resolveStreamUrl(channel: LiveChannel): String? {
        val manifestUrl = channel.addonManifestUrl ?: return null
        val type = channel.addonType ?: "tv"
        val itemId = channel.addonItemId ?: return null
        val url = buildAddonResourceUrl(manifestUrl, "stream", type, itemId)
        return parseStreamUrl(fetchAddonResponseText(url))
    }

    /**
     * The catalog a saved add-on source reads. A source with its catalog id reads that catalog. One
     * synced from the TV without a catalog id (a playlist from the TV's own list) takes the live catalog
     * whose name is the source's catalog part ("Addon · Catalog"), else the add-on's only live catalog.
     */
    internal fun catalogFor(catalogs: List<AddonCatalog>, source: IptvSource): AddonCatalog? {
        catalogs.firstOrNull { it.id == source.catalogId && isLiveCatalog(it) }?.let { return it }
        if (source.catalogId.isNotBlank()) return null
        val live = catalogs.filter(::isLiveCatalog)
        val wanted = source.name.substringAfter(" · ", "").trim()
        return live.firstOrNull { it.name.trim().equals(wanted, ignoreCase = true) } ?: live.singleOrNull()
    }

    /**
     * The day's programmes for an add-on's channels, from the add-on's guide list: a live catalog with a
     * "date" extra (PenguPlay's "Channels - TV"), whose channels carry their programmes as "videos".
     * Keyed by channel key; empty when the add-on has no such list or the day can't be read.
     * Paced: PenguPlay answers at most 15 requests a minute, so pages wait between requests.
     */
    suspend fun loadGuide(source: IptvSource, channels: List<LiveChannel>): Map<String, List<EpgProgram>> {
        if (channels.isEmpty()) return emptyMap()
        val addon = AddonRepository.uiState.value.addons
            .firstOrNull { sameAddon(it.manifestUrl, source.url) && it.isActive } ?: return emptyMap()
        val manifest = addon.manifest ?: return emptyMap()
        val guideCatalog = manifest.catalogs.firstOrNull { c ->
            isLiveCatalog(c) && c.extra.any { it.name == "date" }
        } ?: return emptyMap()
        val settings = IptvSettingsStore.load()
        val dayFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val dayMs = 24L * 60 * 60_000L
        val now = System.currentTimeMillis()
        // The TV's window: from yesterday (or the past-hours setting, when shorter) up to the future-days setting.
        val fromMs = maxOf(now - settings.epgPastHours * 3_600_000L, now - dayMs)
        val toMs = now + settings.epgFutureDays * dayMs
        // Every list of one add-on has the same guide: read it once, not once per list.
        val guideKey = "${addonBaseUrl(addon.manifestUrl)}|${guideCatalog.id}|${settings.epgPastHours}|${settings.epgFutureDays}"
        lastGuide?.takeIf { it.key == guideKey && now - it.readAtMs < GUIDE_REUSE_MS }?.let { return it.programsFor(channels) }
        val byId = HashMap<String, MutableList<EpgProgram>>()
        val byName = HashMap<String, MutableList<EpgProgram>>()
        var fullPage = 0
        val limit = if (guideCatalog.extra.any { it.name.equals("limit", true) }) GUIDE_PAGE_LIMIT else null
        var pages = 0
        var days = 0
        var emptyAhead = 0
        var d = fromMs - Math.floorMod(fromMs, dayMs)
        while (d < toMs && days < MAX_GUIDE_DAYS) {
            val day = dayFormat.format(Date(d))
            val before = byId.values.sumOf { it.size }
            val guideIds = HashSet<String>()
            var skip = 0
            for (page in 0 until MAX_GUIDE_PAGES) {
                val extra = buildString {
                    append("date=").append(day)
                    if (skip > 0 || limit != null) append("&skip=").append(skip)
                    limit?.let { append("&limit=").append(it) }
                }
                val text = try {
                    fetchPaced(
                        buildAddonResourceUrl(addon.manifestUrl, "catalog", liveType(guideCatalog.type), guideCatalog.id, extra),
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    OneTubeDebugLog.line("iptv-addon guide [${source.name}] $day page ${page + 1} failed: ${e.javaClass.simpleName} ${e.message.orEmpty().take(160)}")
                    break
                }
                val guideChannels = parseGuideChannels(text)
                // A page with no channel not seen before ends the day (the TV app does the same).
                val newIds = guideChannels.count { guideIds.add(it.id) }
                OneTubeDebugLog.line("iptv-addon guide [${source.name}] $day page ${page + 1}: ${guideChannels.size} channels, $newIds new")
                if (guideChannels.isEmpty() || newIds == 0) break
                pages++
                for (gc in guideChannels) {
                    byId.getOrPut(gc.id) { ArrayList() } += gc.programs
                    byName.getOrPut(nameKey(gc.name)) { ArrayList() } += gc.programs
                }
                // Far from a full page: that was the day's last one (see CatalogPager).
                if (guideChannels.size * 2 < fullPage) break
                fullPage = maxOf(fullPage, guideChannels.size)
                skip += guideChannels.size
            }
            val added = byId.values.sumOf { it.size } - before
            // Days ahead: two empty days in a row end the guide, as on the TV.
            if (d > now && added == 0) {
                if (++emptyAhead >= 2) break
            } else {
                emptyAhead = 0
            }
            d += dayMs
            days++
        }
        val guide = AddonGuide(guideKey, now, byId, byName)
        if (byId.isNotEmpty()) lastGuide = guide
        val result = guide.programsFor(channels)
        OneTubeDebugLog.line("iptv-addon guide [${source.name}] days=$days pages=$pages in ${(System.currentTimeMillis() - now) / 1000}s, programmes for ${result.size} of ${channels.size} channels")
        return result
    }

    @Volatile private var lastGuide: AddonGuide? = null

    private class AddonGuide(
        val key: String,
        val readAtMs: Long,
        private val byId: Map<String, List<EpgProgram>>,
        private val byName: Map<String, List<EpgProgram>>,
    ) {
        fun programsFor(channels: List<LiveChannel>): Map<String, List<EpgProgram>> = channels.mapNotNull { channel ->
            val found = channel.addonItemId?.let(byId::get) ?: byName[nameKey(channel.name)] ?: return@mapNotNull null
            channel.key to found.sortedBy { it.startMs }
        }.toMap()
    }

    /** One channel of a guide list page, with its programmes. */
    internal data class GuideChannel(val id: String, val name: String, val programs: List<EpgProgram>)

    /** A guide list page: `{"metasDetailed":[{"id","name","videos":[{"startTime","endTime","title",…}]}]}`. */
    internal fun parseGuideChannels(body: String): List<GuideChannel> = runCatching {
        val root = json.parseToJsonElement(body).jsonObject
        val metas = (root["metasDetailed"] ?: root["metas"]) as? JsonArray ?: return@runCatching emptyList()
        metas.mapNotNull { element ->
            val meta = element as? JsonObject ?: return@mapNotNull null
            val id = meta.text("id") ?: return@mapNotNull null
            val programs = (meta["videos"] as? JsonArray).orEmpty().mapNotNull { v ->
                val video = v as? JsonObject ?: return@mapNotNull null
                val start = isoMillis(video.text("startTime")) ?: return@mapNotNull null
                val stop = isoMillis(video.text("endTime")) ?: return@mapNotNull null
                if (stop <= start) return@mapNotNull null
                val title = (video.text("title") ?: video.text("name")) ?: return@mapNotNull null
                EpgProgram(start, stop, title, video.text("overview") ?: video.text("description"))
            }
            GuideChannel(id, meta.text("name").orEmpty(), programs)
        }
    }.getOrDefault(emptyList())

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    private fun isoMillis(value: String?): Long? =
        value?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }

    /** A channel name as the guide list matches it: letters and digits only ("📺 24/7: DAVE" is "247dave"). */
    private fun nameKey(name: String): String = name.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    /** Only the live catalogs count, and only when the addon lists them under a live type. */
    internal fun isLiveCatalog(catalog: AddonCatalog): Boolean =
        catalog.type.trim().lowercase() in liveTypes

    /** The channels of one catalog response: `{"metas":[...]}`. */
    internal fun parseCatalogMetas(body: String): List<CatalogMeta> =
        runCatching { json.decodeFromString<CatalogResponse>(body).metas }.getOrDefault(emptyList())

    /** The first playable link of a stream response: `{"streams":[{"url":...}]}`. */
    internal fun parseStreamUrl(body: String): String? =
        runCatching {
            json.decodeFromString<StreamResponse>(body).streams
                .firstNotNullOfOrNull { it.url?.trim()?.takeIf(String::isNotEmpty) }
        }.getOrNull()

    @Serializable
    internal data class CatalogResponse(val metas: List<CatalogMeta> = emptyList())

    @Serializable
    internal data class CatalogMeta(
        val id: String = "",
        val name: String = "",
        val logo: String? = null,
        val poster: String? = null,
        /** The type the add-on lists this item under (a sport item can be typed "tv"). */
        val type: String = "",
        /** The item's own genres, when the add-on gives them (the first one becomes the group). */
        val genres: JsonArray? = null,
    )

    @Serializable
    internal data class StreamResponse(val streams: List<StreamEntry> = emptyList())

    @Serializable
    internal data class StreamEntry(val url: String? = null)
}
