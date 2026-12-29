package com.nuvio.app.livetv.data

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.ManagedAddon
import com.nuvio.app.features.addons.buildAddonResourceUrl
import com.nuvio.app.features.addons.fetchAddonResponseText
import com.nuvio.app.livetv.model.AddonChannelRef
import com.nuvio.app.livetv.model.AddonChannelSource
import com.nuvio.app.livetv.model.CatchupInfo
import com.nuvio.app.livetv.model.DrmInfo
import com.nuvio.app.livetv.model.LiveChannel
import com.nuvio.app.livetv.model.PlaylistSource
import com.nuvio.app.livetv.platform.LiveTvFiles
import com.nuvio.app.livetv.platform.LiveTvPlatform
import com.nuvio.app.livetv.platform.jsonArray
import com.nuvio.app.livetv.platform.jsonDouble
import com.nuvio.app.livetv.platform.jsonInt
import com.nuvio.app.livetv.platform.jsonIsNull
import com.nuvio.app.livetv.platform.jsonLong
import com.nuvio.app.livetv.platform.jsonObject
import com.nuvio.app.livetv.platform.jsonString
import com.nuvio.app.livetv.platform.liveTvJson
import com.nuvio.app.music.engine.data.musicIoDispatcher
import io.ktor.http.Url
import io.ktor.http.encodeURLParameter
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Catalog types whose entries are things to watch live: "tv" channels, and the sports and events
 * catalogs some add-ons (Sports Streams, MediaFusion) list instead. The same set as the TV and desktop.
 */
internal fun isLiveCatalogType(rawType: String?): Boolean =
    rawType?.trim()?.lowercase() in setOf("tv", "sport", "sports", "events")

/** The type to ask an add-on with: the catalog's own, or "tv" when it does not say. */
internal fun liveCatalogType(rawType: String?): String =
    rawType?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: "tv"

private const val MANIFEST_SUFFIX = "/manifest.json"

/**
 * An add-on's address as its list is saved: without "/manifest.json" (in any letter case) and without a
 * trailing slash, keeping any "?…" part. The TV and desktop write it the same way.
 */
internal fun addonBaseOf(manifestUrl: String): String {
    val clean = manifestUrl.trim().trimEnd('/')
    val q = clean.indexOf('?')
    var path = (if (q >= 0) clean.substring(0, q) else clean).trimEnd('/')
    if (path.endsWith(MANIFEST_SUFFIX, ignoreCase = true)) path = path.dropLast(MANIFEST_SUFFIX.length).trimEnd('/')
    return if (q >= 0) path + clean.substring(q) else path
}

/**
 * The id of an add-on's list for one catalog: "addon_" and the first 32 hex characters of the SHA-256 of
 * "<base>|<catalogId>|<type>". The same on the TV, phone and desktop, so two devices that add the same list
 * merge into one, and safe to use as a file name.
 */
internal fun addonListId(addonUrl: String, catalogId: String, type: String?): String {
    val key = "${addonBaseOf(addonUrl)}|$catalogId|${liveCatalogType(type)}"
    val digest = LiveTvPlatform.sha256Hex(key.encodeToByteArray())
    return "addon_" + digest.take(32)
}

/**
 * The catalog's option names, lowercased, as the TV app reads them: its "extra" options and the older
 * "extraSupported" list (so an add-on that declares "limit" or "date" the old way is asked the same way).
 */
internal fun addonExtraNames(catalog: com.nuvio.app.features.addons.AddonCatalog): Set<String> =
    (catalog.extra.map { it.name } + catalog.legacyExtra).mapTo(HashSet()) { it.trim().lowercase() }

/** Whether two add-on addresses point at the same add-on, with or without "/manifest.json". */
internal fun sameAddonAddress(a: String, b: String): Boolean = addonBaseOf(a) == addonBaseOf(b)

/**
 * The add-on list made from one of an add-on's Live TV catalogs, if it has been added. Matched the
 * way the TV app matches its list, so the picker's ticks and the guide agree.
 */
internal fun addonCatalogPlaylist(
    lists: List<PlaylistSource>,
    addon: ManagedAddon,
    catalog: com.nuvio.app.features.addons.AddonCatalog,
): PlaylistSource? {
    val type = liveCatalogType(catalog.type)
    return lists.firstOrNull {
        it.isAddon && sameAddonAddress(it.url, addon.manifestUrl) && liveCatalogType(it.addonType) == type && it.addonCatalog == catalog.id
    }
}

/**
 * The fullest page a list has answered with, shared by its groups. A page the server cut off is about that full, so
 * one with less than half of it is the last, and the empty page after it need not be asked for. That empty page used
 * to double the requests of a list with many small groups. Not thread safe: callers hold their list's lock.
 */
internal class AddonFullPage {
    private var most = 0
    fun isLast(size: Int): Boolean = (size * 2 < most).also { most = maxOf(most, size) }
}

/** Imports selected `tv` catalogs from installed add-ons as Live TV channels. */
internal object AddonChannelRepository {
    data class Loaded(
        val channels: List<LiveChannel>,
        val counts: Map<String, Int>,
        val errors: Map<String, String>,
    )

    private const val TAG = "LiveTvAddons"
    /** Pages read per group, as the TV app: enough for a 30,000 channel list at 200 a page. */
    private const val MAX_PAGES = 150
    /** Channels asked for per page from add-ons whose lists take a "limit". */
    private const val PAGE_LIMIT = 2000
    /** At most this many channels from one list (a runaway add-on can't fill the phone's memory). */
    private const val MAX_CHANNELS = 80_000
    /** Groups of one list read at the same time, as the TV app (paced requests still wait their turn). */
    private const val PARALLEL = 4
    private const val CACHE_MS = 10 * 60_000L
    private var cacheKey: String? = null
    private var cacheAt = 0L
    private var cached = Loaded(emptyList(), emptyMap(), emptyMap())

    /** A saved copy of the channels is used at start-up for this long before the add-ons are read again. */
    private const val SAVED_MAX_AGE_MS = 24 * 60 * 60_000L
    /** Bump when the saved format, or what it is built from, changes. */
    private const val SAVED_VERSION = 2

    private val channelLock = SynchronizedObject()

    private fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()

    /** [fresh]: made from exactly these lists and recent. Otherwise it is only shown until the add-ons were read again. */
    private class Saved(val loaded: Loaded, val fresh: Boolean)

    /**
     * The saved copy, as far as its lists are still switched on. One channel per line, because reading tens of
     * thousands as one document needed more memory than a phone gives, and then every start began from nothing.
     */
    private fun readSaved(savedName: String, key: String, ids: Set<String>, now: Long): Saved? {
        if (!LiveTvFiles.exists(savedName)) return null
        return runCatching {
            val lines = (LiveTvFiles.read(savedName) ?: return@runCatching null).lineSequence().iterator()
            val head = liveTvJson.parseToJsonElement(lines.next()) as? JsonObject ?: return@runCatching null
            val texts = HashMap<String, String>()
            val channels = ArrayList<LiveChannel>()
            while (lines.hasNext()) {
                val line = lines.next()
                if (line.isBlank()) continue
                val c = channelFromJson(liveTvJson.parseToJsonElement(line) as? JsonObject ?: error("Bad channel entry"))
                if (c.sourceId !in ids) continue
                // Texts that repeat on every channel are kept once.
                fun one(t: String) = texts.getOrPut(t) { t }
                channels += c.copy(sourceId = one(c.sourceId), sourceName = one(c.sourceName), group = one(c.group), groupId = one(c.groupId))
            }
            // An empty copy is never trusted: it can be left from a load that didn't finish.
            if (channels.isEmpty()) return@runCatching null
            val fresh = head.jsonString("key") == key && now - head.jsonLong("at") in 0..SAVED_MAX_AGE_MS
            Saved(Loaded(channels, channels.groupingBy { it.sourceId }.eachCount(), emptyMap()), fresh)
        }.onFailure { InAppLogger.warn(TAG, "Saved add-on channel list unreadable: ${it.message}") }.getOrNull()
    }

    /** [now] 0: kept to be shown at the next start, but read again then. */
    private fun writeSaved(savedName: String, key: String, loaded: Loaded, now: Long) {
        runCatching {
            val text = StringBuilder(loaded.channels.size * 300)
            text.append(buildJsonObject { put("key", key); put("at", now) }).append('\n')
            loaded.channels.forEach { text.append(channelToJson(it)).append('\n') }
            // LiveTvFiles writes through a temporary file first, so a stop in the middle leaves the old copy whole.
            if (!LiveTvFiles.write(savedName, text.toString())) error("Could not write $savedName")
        }.onFailure { InAppLogger.warn(TAG, "Could not save the add-on channel list: ${it.message}") }
    }

    private fun channelToJson(c: LiveChannel): JsonObject = buildJsonObject {
        put("key", c.key)
        put("sourceId", c.sourceId)
        put("sourceName", c.sourceName)
        put("name", c.name)
        put("tvgId", c.tvgId?.let { JsonPrimitive(it) } ?: JsonNull)
        put("tvgName", c.tvgName?.let { JsonPrimitive(it) } ?: JsonNull)
        put("logo", c.logo?.let { JsonPrimitive(it) } ?: JsonNull)
        put("groupId", c.groupId)
        put("group", c.group)
        put("number", c.number)
        put("url", c.url)
        put("headers", JsonObject(c.headers.mapValues { JsonPrimitive(it.value) }))
        put("catchup", c.catchup?.let { info ->
            buildJsonObject {
                put("type", info.type)
                put("source", info.source?.let { JsonPrimitive(it) } ?: JsonNull)
                put("days", info.days)
                put("correctionHours", info.correctionHours)
            }
        } ?: JsonNull)
        put("drm", c.drm?.let { info ->
            buildJsonObject {
                put("scheme", info.scheme)
                put("license", info.license)
                put("licenseHeaders", JsonObject(info.licenseHeaders.mapValues { JsonPrimitive(it.value) }))
                put("manifestType", info.manifestType?.let { JsonPrimitive(it) } ?: JsonNull)
            }
        } ?: JsonNull)
        put("addon", c.addon?.let { addon ->
            buildJsonObject {
                put("manifestUrl", addon.manifestUrl)
                put("addonName", addon.addonName)
                put("addonLogo", addon.addonLogo?.let { JsonPrimitive(it) } ?: JsonNull)
                put("channelId", addon.channelId)
                put("channelType", addon.channelType)
            }
        } ?: JsonNull)
    }

    private fun channelFromJson(o: JsonObject): LiveChannel {
        fun str(k: String): String? = if (o.jsonIsNull(k)) null else o.jsonString(k)
        val h = o.jsonObject("headers") ?: error("Missing headers")
        val headers = h.keys.associateWith { h.jsonString(it) }
        val catchup = o.jsonObject("catchup")?.let { c ->
            CatchupInfo(
                type = c.jsonString("type"),
                source = if (c.jsonIsNull("source")) null else c.jsonString("source"),
                days = c.jsonInt("days"),
                correctionHours = c.jsonDouble("correctionHours"),
            )
        }
        val drm = o.jsonObject("drm")?.let { d ->
            val lh = d.jsonObject("licenseHeaders") ?: error("Missing licenseHeaders")
            DrmInfo(
                scheme = d.jsonString("scheme"),
                license = d.jsonString("license"),
                licenseHeaders = lh.keys.associateWith { lh.jsonString(it) },
                manifestType = if (d.jsonIsNull("manifestType")) null else d.jsonString("manifestType"),
            )
        }
        val addon = o.jsonObject("addon")?.let { a ->
            AddonChannelRef(
                manifestUrl = a.jsonString("manifestUrl"),
                addonName = a.jsonString("addonName"),
                addonLogo = if (a.jsonIsNull("addonLogo")) null else a.jsonString("addonLogo"),
                channelId = a.jsonString("channelId"),
                channelType = a.jsonString("channelType"),
            )
        }
        return LiveChannel(
            key = o.jsonString("key"),
            sourceId = o.jsonString("sourceId"),
            sourceName = o.jsonString("sourceName"),
            name = o.jsonString("name"),
            tvgId = str("tvgId"),
            tvgName = str("tvgName"),
            logo = str("logo"),
            groupId = o.jsonString("groupId"),
            group = o.jsonString("group"),
            number = o.jsonInt("number"),
            url = o.jsonString("url"),
            headers = headers,
            catchup = catchup,
            drm = drm,
            addon = addon,
        )
    }

    /**
     * [onProgress] is told each switched-on list as its read starts, and again after each page with the channels read
     * so far, so the Live TV status line can show a list that is still loading (a large add-on list takes minutes).
     * [onChannels] is given a copy of the channels read so far after each page, so they can be shown while the rest load.
     */
    suspend fun load(
        sources: List<AddonChannelSource>,
        force: Boolean = false,
        onChannels: ((List<LiveChannel>) -> Unit)? = null,
        onProgress: ((AddonChannelSource, Int) -> Unit)? = null,
        /** Name of the file (in the app's Live TV data folder) where the channels are kept between starts. Without it they are read from the add-ons each time. */
        savedFileName: String? = null,
    ): Loaded = withContext(musicIoDispatcher) {
        // Add-on manifests are refreshed asynchronously during app startup. Wait until that
        // initial load settles so selected catalogs aren't mistaken for missing add-ons.
        AddonRepository.initialize()
        val enabled = sources.filter { it.enabled && it.id.isNotBlank() }
        if (enabled.isEmpty()) return@withContext Loaded(emptyList(), emptyMap(), emptyMap())
        val key = "v$SAVED_VERSION|" + enabled.joinToString("|") { it.id }
        val now = nowMs()
        // A saved copy is shown at once, without waiting for the add-ons; an older one until they were read again.
        val shown = savedFileName?.let { readSaved(it, key, enabled.mapTo(HashSet()) { s -> s.id }, now) }
        if (shown != null) {
            onChannels?.invoke(shown.loaded.channels)
            if (shown.fresh && !force) {
                cached = shown.loaded
                cacheKey = key
                cacheAt = now
                return@withContext shown.loaded
            }
        }
        // Lists are matched by the add-on's address (the form the TV saves), so this works before the
        // add-on's manifest URL is known. Wait until the add-ons have settled (see awaitAddonsSettled): there
        // are switched-on lists here, so an empty add-on list means it has not arrived yet (a fresh sign-in).
        awaitAddonsSettled(expectAddons = true)

        if (!force && cached.errors.isEmpty() && key == cacheKey && now - cacheAt < CACHE_MS) return@withContext cached

        val installed = AddonRepository.uiState.value.addons
            .filter { it.enabled && it.manifest != null }
        val channels = ArrayList<LiveChannel>()
        val counts = HashMap<String, Int>()
        val errors = HashMap<String, String>()
        val keys = HashSet<String>()

        enabled.forEach { source ->
            onProgress?.invoke(source, channels.size)
            val addon = installed.firstOrNull { sameAddonAddress(it.manifestUrl, source.manifestUrl) }
            val manifest = addon?.manifest
            if (addon == null || manifest == null) {
                errors[source.id] = "This add-on is no longer installed or enabled."
                counts[source.id] = 0
                InAppLogger.warn(TAG, "Selected add-on is missing or disabled: ${source.addonName}")
                return@forEach
            }
            val catalog = manifest.catalogs.firstOrNull { isLiveCatalogType(it.type) && it.id == source.catalogId }
            if (catalog == null) {
                errors[source.id] = "This Live TV catalog is no longer in the add-on."
                counts[source.id] = 0
                InAppLogger.warn(TAG, "Selected catalog is no longer in ${source.addonName}: ${source.catalogName}")
                return@forEach
            }

            val before = channels.size
            runCatching {
                readCatalog(addon, catalog, source, channels, keys) {
                    // Told after each page, under the same lock the pages are added under, so each copy is whole.
                    if (shown == null) onChannels?.let { tell -> synchronized(channelLock) { tell(ArrayList(channels)) } }
                    onProgress?.invoke(source, synchronized(channelLock) { channels.size })
                }
            }
                .onFailure {
                    errors[source.id] = it.message ?: "The add-on catalog couldn't be loaded."
                    InAppLogger.warn(TAG, "Catalog ${source.addonName}/${source.catalogName} failed: ${it.message}")
                }
            counts[source.id] = channels.size - before
            InAppLogger.info(TAG, "Catalog ${source.addonName}/${source.catalogName}: ${counts[source.id]} channels")
        }

        // A list that broke off keeps what is known of it: the longer of the two.
        val kept = shown?.loaded?.channels.orEmpty().groupBy { it.sourceId }
        errors.keys.forEach { id ->
            val before = kept[id].orEmpty()
            if (before.size > (counts[id] ?: 0)) {
                channels.removeAll { it.sourceId == id }
                channels += before
                counts[id] = before.size
            }
        }
        Loaded(channels, counts, errors).also { loaded ->
            cached = loaded
            cacheKey = key.takeIf { errors.isEmpty() }
            cacheAt = if (errors.isEmpty()) now else 0L
            // An incomplete read is kept as well: shown at the next start, and read again then.
            if (savedFileName != null && channels.isNotEmpty()) writeSaved(savedFileName, key, loaded, if (errors.isEmpty()) now else 0L)
        }
    }

    /** Set when a wait for add-ons ran out with none on this phone. Later loads then don't wait again this session. */
    @Volatile private var addonWaitGaveUp = false

    /**
     * Waits until the installed add-ons have settled: none is still refreshing without a manifest, and,
     * when [expectAddons] (this phone has switched-on add-on lists, so it should have add-ons too), the add-on
     * list is not empty. A fresh sign-in can take a moment to bring the add-ons in, so the first wait is up to
     * 10 seconds. If none arrive, later loads in this session don't wait, so a phone without add-ons is not
     * held up on every load. A phone with no add-on lists never calls this with [expectAddons].
     */
    suspend fun awaitAddonsSettled(expectAddons: Boolean) {
        fun settled(state: com.nuvio.app.features.addons.AddonsUiState) =
            (!expectAddons || state.addons.isNotEmpty()) &&
                state.addons.none { it.manifest == null && it.isRefreshing }
        if (settled(AddonRepository.uiState.value)) {
            addonWaitGaveUp = false
            return
        }
        if (addonWaitGaveUp) return
        val arrived = withTimeoutOrNull(10_000) { AddonRepository.uiState.first { settled(it) } }
        if (arrived == null) addonWaitGaveUp = true
    }

    fun invalidate() {
        cacheKey = null
        cacheAt = 0L
        cached = Loaded(emptyList(), emptyMap(), emptyMap())
    }

    private suspend fun readCatalog(
        addon: ManagedAddon,
        catalog: com.nuvio.app.features.addons.AddonCatalog,
        source: AddonChannelSource,
        out: MutableList<LiveChannel>,
        usedKeys: MutableSet<String>,
        onPage: () -> Unit,
    ) {
        val manifestUrl = addon.manifest?.transportUrl ?: return
        val seen = HashSet<String>()
        // As the TV app: one read per genre option, or of the whole list when it has none (with the limit either way).
        val genreReads: List<String?> = genreOptions(catalog).ifEmpty { listOf<String?>(null) }
        val limit = if ("limit" in addonExtraNames(catalog)) PAGE_LIMIT else null

        // Genres are read PARALLEL at a time. A genre that fails is skipped, so one bad group can't take the whole
        // list down with it. Each page is added under the list's lock (see readPages).
        val gate = Semaphore(PARALLEL)
        val fullPage = AddonFullPage()
        coroutineScope {
            genreReads.map { genre ->
                async { gate.withPermit { readPages(manifestUrl, catalog, genre, limit, source, addon, out, usedKeys, seen, onPage, fullPage = fullPage) } }
            }.awaitAll()
        }
        if (out.isNotEmpty()) return

        // As the TV app: when the genre reads brought nothing and the list can be asked for a day, ask for today's list.
        if ("date" in addonExtraNames(catalog)) {
            val today = Clock.System.now().toLocalDateTime(TimeZone.UTC).date.toString()
            readPages(manifestUrl, catalog, null, limit, source, addon, out, usedKeys, seen, onPage, date = today)
            if (out.isNotEmpty()) return
        }

        // Still nothing: read the plain list the way it always was, without the genre, date or limit, which some add-ons refuse.
        readPages(manifestUrl, catalog, null, null, source, addon, out, usedKeys, seen, onPage)
        if (out.isEmpty()) error("The add-on returned no channels for \"${catalog.name}\".")
    }

    /**
     * Reads the pages of one genre (or of the whole list when [genre] is null). Returns false when the first
     * page could not be read, so the caller can move on. A later page that fails keeps what came before it.
     * Channels are added under [channelLock], since genres are read at the same time.
     */
    private suspend fun readPages(
        manifestUrl: String,
        catalog: com.nuvio.app.features.addons.AddonCatalog,
        genre: String?,
        limit: Int?,
        source: AddonChannelSource,
        addon: ManagedAddon,
        out: MutableList<LiveChannel>,
        usedKeys: MutableSet<String>,
        seen: MutableSet<String>,
        onPage: () -> Unit,
        date: String? = null,
        fullPage: AddonFullPage = AddonFullPage(),
    ): Boolean {
        var skip = 0
        // As TV's readAll: "already seen" for paging is per genre, so a genre keeps paging when its channels also appear
        // in other genres. The shared set only caps the total (MAX_CHANNELS); a channel listed under two genres is kept under both.
        val seenGenre = HashSet<String>()
        for (page in 0 until MAX_PAGES) {
            if (synchronized(channelLock) { seen.size } >= MAX_CHANNELS) return true
            val extras = buildList {
                genre?.let { add("genre" to it) }
                date?.let { add("date" to it) }
                if (skip > 0 || limit != null) add("skip" to skip.toString())
                limit?.let { add("limit" to it.toString()) }
            }
            val extraSegment = extras.takeIf { it.isNotEmpty() }
                ?.joinToString("&") { (k, v) -> "$k=${v.encodeURLParameter()}" }
            val url = buildAddonResourceUrl(manifestUrl, "catalog", liveCatalogType(catalog.type), catalog.id, extraSegment)
            val raw = try {
                fetchPaced(url, forceRefresh = page > 0 || genre != null)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                if (page == 0) {
                    InAppLogger.warn(TAG, "Catalog ${catalog.name} (${genre ?: "all"}) page ${page + 1} failed: ${e.message}")
                    return false
                }
                break
            }
            val metas = runCatching {
                val root = liveTvJson.parseToJsonElement(raw) as? JsonObject
                root?.jsonArray("metas")
            }.getOrNull()
            if (metas == null) {
                if (page == 0) return false
                break
            }
            var fresh = 0
            synchronized(channelLock) {
                for (element in metas) {
                    val item = element as? JsonObject ?: continue
                    val id = item.jsonString("id").trim().takeIf(String::isNotBlank) ?: continue
                    val name = item.jsonString("name").trim().takeIf(String::isNotBlank) ?: continue
                    if (!seenGenre.add(id)) continue
                    fresh++
                    if (seen.size >= MAX_CHANNELS) break
                    seen.add(id)
                    // The add-on list's playlist id, as M3U channels carry their playlist's id: the playlist picker filters on it.
                    val sourceId = source.id
                    // Keyed as TV keys a list's channel: the list's id, then the (empty) tvg id, then the name. TV's add-on
                    // channels come from its M3U list, which has no tvg id, so this is the same key on every device.
                    val baseKey = "$sourceId||${name.replace('\n', ' ').replace('\r', ' ')}"
                    var channelKey = baseKey
                    var suffix = 2
                    while (!usedKeys.add(channelKey)) channelKey = "$baseKey#${suffix++}"
                    // The group is named as the other apps name it: the genre, else the list's own name. Its id is the same
                    // title (see LiveTvRepository, which adds the list's id in front only when several IPTV playlists are on).
                    val groupName = genre ?: "${source.addonName} · ${source.catalogName}"
                    out += LiveChannel(
                        key = channelKey,
                        sourceId = sourceId,
                        sourceName = addon.displayTitle,
                        name = name,
                        tvgId = id,
                        tvgName = name,
                        logo = item.jsonString("logo").ifBlank { null } ?: item.jsonString("poster").ifBlank { null },
                        groupId = groupName,
                        group = groupName,
                        number = 0,
                        url = "",
                        addon = AddonChannelRef(
                            manifestUrl = manifestUrl,
                            addonName = addon.displayTitle,
                            addonLogo = addon.manifest?.logoUrl,
                            channelId = id,
                            // The type the add-on lists the catalog under: its streams are asked for under it too.
                            // As the TV: the item's own type, else the catalog's (as the add-on writes it).
                            channelType = item.jsonString("type").trim().ifBlank { catalog.type }.ifBlank { liveCatalogType(catalog.type) },
                        ),
                    )
                }
            }
            onPage()
            if (metas.size == 0 || fresh == 0 || synchronized(channelLock) { fullPage.isLast(metas.size) }) break
            skip += metas.size
        }
        return true
    }

    /**
     * Background list requests to one add-on server are paced, as the TV app does: 12 a minute for PenguPlay, which
     * allows about 15, and more for the others until they say "too many requests" once. That reply waits and tries
     * again a few times.
     */
    private const val SLOW_PER_MINUTE = 12
    private const val FAST_PER_MINUTE = 90
    private const val SLOW_SERVER = "pengu"
    private val slowedHosts = HashSet<String>()
    private val paceMutex = Mutex()
    private val nextAllowedByHost = HashMap<String, Long>()
    /** When an add-on server said "too many requests", the time its requests may start again. */
    private val holdUntilByHost = HashMap<String, Long>()

    internal suspend fun fetchPaced(url: String, forceRefresh: Boolean): String {
        val host = runCatching { Url(url).host }.getOrNull().orEmpty()
        var tries = 0
        while (true) {
            paceFor(host)
            try {
                return fetchAddonResponseText(url, forceRefresh)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                val tooMany = e.message?.contains("429") == true
                if (!tooMany || ++tries > 3) throw e
                InAppLogger.info(TAG, "Add-on at $host asked too often; waiting before trying again")
                // Every request to this server waits, not only this one (genres are read at the same time).
                paceMutex.withLock {
                    holdUntilByHost[host] = nowMs() + 20_000L
                    slowedHosts += host
                }
                delay(20_000L)
            }
        }
    }

    /** An add-on on this phone or the home network: not paced, as the TV app (its answers aren't limited). */
    private fun isLocalHost(host: String): Boolean =
        host == "localhost" || host == "::1" || host == "[::1]" || host.startsWith("127.") || host.startsWith("10.") ||
            host.startsWith("192.168.") || Regex("^172\\.(1[6-9]|2\\d|3[01])\\.").containsMatchIn(host) || host.endsWith(".local")

    /** Waits until this server may be asked again: one request every 60 s / the server's rate. */
    private suspend fun paceFor(host: String) {
        if (isLocalHost(host)) return
        while (true) {
            val hold = paceMutex.withLock { (holdUntilByHost[host] ?: 0L) - nowMs() }
            if (hold <= 0) break
            delay(hold)
        }
        val wait = paceMutex.withLock {
            val slow = host.contains(SLOW_SERVER, ignoreCase = true) || host in slowedHosts
            val gap = 60_000L / if (slow) SLOW_PER_MINUTE else FAST_PER_MINUTE
            val now = nowMs()
            val at = maxOf(now, nextAllowedByHost[host] ?: 0L)
            nextAllowedByHost[host] = at + gap
            at - now
        }
        if (wait > 0) delay(wait)
    }

    /** The values of the catalog's "genre" option, which are the list's own groups (empty when it has none). */
    private fun genreOptions(catalog: com.nuvio.app.features.addons.AddonCatalog): List<String> {
        // As the TV app: the catalog's "genre" option when it has one (even an empty one), else the older "genres" list.
        val option = catalog.extra.firstOrNull { it.name.equals("genre", ignoreCase = true) }
        val names = if (option != null) option.options else catalog.legacyGenres
        return names.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }

    private fun addonSourceId(manifestUrl: String): String =
        "addon_${manifestUrl.trimEnd('/').hashCode()}_${manifestUrl.length}"
}
