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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
     * Background requests (lists and guides) to add-on servers per minute, shared by every list and guide
     * loading at once. PenguPlay answers at most 15 a minute; the TV app keeps to 12 (AddonChannels).
     * Tuning a channel never waits here.
     */
    private const val BACKGROUND_PER_MINUTE = 12
    private val paceLock = Mutex()
    private val paceTimes = ArrayDeque<Long>()

    /** Waits until one more background request fits in the minute's budget, then counts it. */
    private suspend fun paceAddonRequest() {
        while (true) {
            val waitMs = paceLock.withLock {
                val now = System.currentTimeMillis()
                while (paceTimes.isNotEmpty() && now - paceTimes.first() >= 60_000L) paceTimes.removeFirst()
                if (paceTimes.size < BACKGROUND_PER_MINUTE) {
                    paceTimes.addLast(now)
                    0L
                } else {
                    60_000L - (now - paceTimes.first()) + 50L
                }
            }
            if (waitMs <= 0L) return
            delay(waitMs)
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
        val metas = readCatalogPages(addon.manifestUrl, type, catalog, onFraction) { soFar ->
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
     * Every channel of one list, read the way the TV app reads it (AddonChannels.readAll): once per genre the
     * catalog offers (once without a genre when it offers none), page by page with "skip", and with a "limit"
     * when the catalog takes one. Without this an add-on answers with its first page only (PenguPlay: 200).
     * Each channel comes with the genre it was read under ("" when none). A later page that fails keeps the
     * channels read before it.
     */
    private suspend fun readCatalogPages(
        manifestUrl: String,
        type: String,
        catalog: AddonCatalog,
        onFraction: (Float) -> Unit,
        onPartial: (List<Pair<String, CatalogMeta>>) -> Unit,
    ): List<Pair<String, CatalogMeta>> {
        val limit = if (catalog.extra.any { it.name.equals("limit", true) }) LIST_PAGE_LIMIT else null
        val genres = catalog.extra.firstOrNull { it.name.equals("genre", true) }?.options
            ?.map { it.trim() }?.filter { it.isNotEmpty() }?.distinct().orEmpty()
        OneTubeDebugLog.line("iptv-addon list [${catalog.id}] genres=${genres.size} limit=${limit ?: "none"}")
        val out = ArrayList<Pair<String, CatalogMeta>>()
        val wanted = genres.ifEmpty { listOf("") }
        var shownAtMs = 0L
        for ((index, genre) in wanted.withIndex()) {
            if (out.size >= MAX_LIST_CHANNELS) break
            onFraction(index.toFloat() / wanted.size)
            val seen = HashSet<String>()
            var skip = 0
            for (page in 0 until MAX_LIST_PAGES) {
                val parts = buildList {
                    if (genre.isNotEmpty()) add("genre=" + URLEncoder.encode(genre, "UTF-8").replace("+", "%20"))
                    if (skip > 0 || limit != null) add("skip=$skip")
                    limit?.let { add("limit=$it") }
                }
                val extra = parts.joinToString("&").takeIf { it.isNotEmpty() }
                val url = buildAddonResourceUrl(manifestUrl, "catalog", type, catalog.id, extra)
                paceAddonRequest()
                val metas = try {
                    parseCatalogMetas(fetchAddonResponseText(url))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (page == 0) throw e
                    OneTubeDebugLog.line("iptv-addon list [${catalog.id}] genre='$genre' page ${page + 1} failed: ${e.javaClass.simpleName} ${e.message.orEmpty().take(160)}; kept the channels before it")
                    break
                }
                var added = 0
                for (meta in metas) {
                    if (!seen.add(meta.id)) continue
                    out += genre to meta
                    added++
                }
                val nowMs = System.currentTimeMillis()
                if (added > 0 && nowMs - shownAtMs >= PARTIAL_INTERVAL_MS) {
                    shownAtMs = nowMs
                    onPartial(out)
                }
                if (metas.isEmpty() || added == 0 || out.size >= MAX_LIST_CHANNELS) break
                skip += metas.size
            }
        }
        return out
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
        val byId = HashMap<String, MutableList<EpgProgram>>()
        val byName = HashMap<String, MutableList<EpgProgram>>()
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
                paceAddonRequest()
                val extra = buildString {
                    append("date=").append(day)
                    if (skip > 0 || limit != null) append("&skip=").append(skip)
                    limit?.let { append("&limit=").append(it) }
                }
                val text = try {
                    fetchAddonResponseText(
                        buildAddonResourceUrl(addon.manifestUrl, "catalog", liveType(guideCatalog.type), guideCatalog.id, extra),
                    )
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
        val result = channels.mapNotNull { channel ->
            val found = channel.addonItemId?.let(byId::get) ?: byName[nameKey(channel.name)] ?: return@mapNotNull null
            channel.key to found.sortedBy { it.startMs }
        }.toMap()
        OneTubeDebugLog.line("iptv-addon guide [${source.name}] days=$days pages=$pages programmes for ${result.size} of ${channels.size} channels")
        return result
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
