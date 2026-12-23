package com.nuvio.app.livetv.ondemand

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.livetv.data.LiveTvPreferences
import com.nuvio.app.livetv.data.LiveTvRepository
import com.nuvio.app.livetv.data.M3uEntry
import com.nuvio.app.livetv.data.M3uParser
import com.nuvio.app.livetv.model.PlaylistSource
import com.nuvio.app.livetv.platform.LiveTvBackground
import com.nuvio.app.livetv.platform.LiveTvPlatform
import com.nuvio.app.livetv.platform.jsonArray
import com.nuvio.app.livetv.platform.jsonInt
import com.nuvio.app.livetv.platform.jsonObject
import com.nuvio.app.livetv.platform.jsonString
import com.nuvio.app.livetv.platform.liveTvJson
import com.nuvio.app.music.engine.data.createMusicHttpClientEngine
import com.nuvio.app.music.engine.data.musicIoDispatcher
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.encodeURLParameter
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlin.concurrent.Volatile
import kotlin.coroutines.coroutineContext
import kotlin.time.Clock
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.math.abs

/** What the provider reports about the file itself (from its own media scan). */
data class VodTech(
    val width: Int?,
    val height: Int?,
    val videoCodec: String?,
    val fps: Double?,
    val hdr: String?,
    val audioCodec: String?,
    val channels: Int?,
    val language: String?,
    val bitrateKbps: Int?,
    val durationSecs: Int?
) {
    /** "4K", "1080p", "720p" or "SD". */
    val quality: String?
        get() {
            val h = height ?: return null
            val w = width ?: 0
            return when {
                h >= 1600 || w >= 3200 -> "4K"
                h >= 1000 || w >= 1800 -> "1080p"
                h >= 700 || w >= 1200 -> "720p"
                h > 0 -> "SD"
                else -> null
            }
        }

    /** Size worked out from bitrate × length (providers rarely give the file size). */
    val estimatedBytes: Long?
        get() {
            val br = bitrateKbps ?: return null
            val d = durationSecs ?: return null
            if (br <= 0 || d <= 0) return null
            return br.toLong() * 1000L / 8L * d
        }
}

/** One episode of a provider series, ready to play. */
data class VodEpisode(
    val season: Int,
    val episode: Int,
    val id: String,
    val ext: String,
    val title: String,
    val plot: String?,
    val image: String?,
    val url: String,
    val tech: VodTech? = null
)

/** What the provider says about a movie or series (for the fallback detail screen). */
data class VodInfo(
    val plot: String?,
    val cover: String?,
    val backdrop: String?,
    val genre: String?,
    val releaseDate: String?,
    val durationText: String?,
    val episodes: List<VodEpisode> = emptyList(),
    val tech: VodTech? = null
)

data class OnDemandStatus(val loading: Boolean = false, val message: String? = null)

/**
 * Imports movies and series from Xtream logins that have "Import movies & series" on, keeps them
 * in [OnDemandStore], and turns them into playable links, including the "Watch On Demand"
 * streams that appear on Nuvio's own movie and episode screens.
 */
class OnDemandRepository(
    private val db: OnDemandStore,
    private val prefs: LiveTvPreferences,
    private val repository: LiveTvRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + musicIoDispatcher)
    private val mutex = Mutex()
    private val http = HttpClient(createMusicHttpClientEngine()) {
        install(HttpTimeout) {
            connectTimeoutMillis = 20_000
            // Big catalogs (100,000+ titles) on slow panels can take a long time to send.
            socketTimeoutMillis = 120_000
            requestTimeoutMillis = 40 * 60_000L
        }
    }

    private fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()

    private val _hasContent = MutableStateFlow(false)
    /** True when at least one provider's movies or series are imported (shows the menu item). */
    val hasContent: StateFlow<Boolean> = _hasContent.asStateFlow()

    private val _version = MutableStateFlow(0)
    /** Goes up after every import, so screens reload. */
    val version: StateFlow<Int> = _version.asStateFlow()

    private val _genreUpdates = MutableStateFlow(0)
    /** Goes up as background genre lookups add genres (the genre list refreshes, nothing else). */
    val genreUpdates: StateFlow<Int> = _genreUpdates.asStateFlow()

    private val _genreProgress = MutableStateFlow<String?>(null)
    /** "Adding genres… 12,400 to go", shown in settings while it runs. */
    val genreProgress: StateFlow<String?> = _genreProgress.asStateFlow()

    private var genreJob: kotlinx.coroutines.Job? = null

    private val _status = MutableStateFlow(OnDemandStatus())
    val status: StateFlow<OnDemandStatus> = _status.asStateFlow()

    private val infoCache = com.nuvio.app.livetv.data.boundedCache<String, VodInfo>(300)
    /** The last import problem, shown in settings (cleared by a clean import). */
    @Volatile private var lastProblem: String? = null

    /** Each login's own last problem (by playlist id), so one login's success or failure doesn't hide another's. */
    private val problemLock = SynchronizedObject()
    private val problemByPlaylist = LinkedHashMap<String, String>()
    private val startLock = SynchronizedObject()
    private var started = false

    fun start() {
        val alreadyStarted = synchronized(startLock) {
            if (started) true else {
                started = true
                false
            }
        }
        if (alreadyStarted) return
        // Start-up upkeep and the automatic catalog check: low priority, out of the screen's way.
        scope.launch(LiveTvBackground.quiet) {
            // A failed check (database busy) keeps the current answer instead of hiding On Demand.
            _hasContent.value = runCatching { db.hasAny() }.getOrDefault(_hasContent.value)
            // The heavier work below waits a little, so it never competes with Nuvio's own
            // start-up (Continue watching looks up each title's details with a short time limit;
            // a busy box made those lookups miss, leaving the home hero without year, genres
            // and description).
            kotlinx.coroutines.delay(START_DELAY_MS)
            // Release years for titles imported before years were read from their names.
            runCatching { db.fillMissingYears() }
            // Space freed since last time (a playlist removed, smaller catalogs) back to the box.
            LiveTvBackground.awaitIdle()
            runCatching { db.compact() }
            // Learn each provider's title tags (for catalogs imported before this existed).
            runCatching {
                db.loadPrefixes()
                prefs.playlists.first().filter { it.isXtream && it.importVod }.forEach { pl ->
                    if (!db.hasLearnedPrefixes(pl.id)) db.learnPrefixes(pl.id)
                }
                _version.value++
            }
            refresh(force = false)
        }
        // A login with movies and series that arrives or is switched on later (from Google Drive
        // sync or a restore, which used to leave On Demand empty until "Update now" or a restart):
        // import it straight away. One that's gone is dropped the same way.
        scope.launch {
            prefs.playlists
                .map { list -> list.filter { it.enabled && it.isXtream && it.importVod }.map { it.id }.toSet() }
                .distinctUntilChanged()
                .drop(1)
                .collect { refreshSoon() }
        }
    }

    /** Imports new providers and drops ones that were turned off (no re-download of the rest). */
    fun refreshSoon() {
        scope.launch(LiveTvBackground.quiet) { kotlinx.coroutines.delay(1_500); refresh(force = false) }
    }

    fun refreshNow() {
        scope.launch { refresh(force = true) }
    }

    /** "Update now" on one login: re-imports just that provider's movies and series. */
    fun refreshNow(playlistId: String) {
        scope.launch { kotlinx.coroutines.delay(500); refresh(force = true, onlyId = playlistId) }
    }

    /** Waits (up to 10 minutes) until the guide isn't being built, so automatic imports don't compete with it. */
    private suspend fun awaitNoHeavy() {
        if (!LiveTvBackground.guideBuilding.value) return
        withTimeoutOrNull(10 * 60_000L) { LiveTvBackground.guideBuilding.first { !it } }
    }

    /**
     * Imports providers that are due (or all, when [force]); drops ones that were turned off.
     * With [onlyId], only that provider is imported (the others are kept as they are).
     */
    suspend fun refresh(force: Boolean, onlyId: String? = null) = mutex.withLock {
        val playlists = prefs.playlists.first().filter {
            it.enabled && it.importVod && (it.isXtream || !it.isStalker)
        }
        val keep = playlists.map { it.id }.toSet()
        val dropped = runCatching { db.removeExcept(keep) }.getOrDefault(emptySet())
        // A provider switched off forgets when it was last imported, so switching it back on
        // imports it again straight away (it used to wait up to a day, with On Demand gone from
        // the menu in the meantime).
        dropped.forEach { prefs.setOnDemandImportTime(it, 0L) }
        val stamps = prefs.onDemandImportTimes()
        val now = nowMs()
        for (pl in playlists) {
            if (onlyId != null && pl.id != onlyId) continue
            val last = stamps[pl.id] ?: 0L
            if (!force && now - last < REFRESH_MS) continue
            // Automatic imports wait while a movie or episode is playing in Nuvio's player, and
            // while the guide is being built or Sports is finding channels.
            if (!force) LiveTvBackground.awaitIdle()
            if (!force) awaitNoHeavy()
            _status.value = OnDemandStatus(true, "Importing movies and series from ${pl.name}…")
            lastProblem = null
            // Movies and series import separately, so a problem with one keeps the other.
            val movies = runCatching { importKind(pl, VodKind.MOVIE) }
                .onFailure {
                    InAppLogger.warn(TAG, "Movies for ${pl.name} failed: ${it.message}")
                    lastProblem = "Couldn't import movies from ${pl.name}: ${it.message ?: it::class.simpleName ?: "error"}"
                }
            if (!force) LiveTvBackground.awaitIdle()
            if (!force) awaitNoHeavy()
            val series = runCatching { importKind(pl, VodKind.SERIES) }
                .onFailure {
                    InAppLogger.warn(TAG, "Series for ${pl.name} failed: ${it.message}")
                    lastProblem = "Couldn't import series from ${pl.name}: ${it.message ?: it::class.simpleName ?: "error"}"
                }
            val ok = movies.isSuccess && series.isSuccess && lastProblem == null
            synchronized(problemLock) {
                val problem = lastProblem
                if (problem != null) problemByPlaylist[pl.id] = problem else problemByPlaylist.remove(pl.id)
            }
            // Success: next import in a day. Failure: try again in an hour, not on every start.
            prefs.setOnDemandImportTime(
                pl.id,
                if (ok) nowMs() else nowMs() - REFRESH_MS + 60 * 60 * 1000L
            )
            runCatching { db.learnPrefixes(pl.id) }
            _version.value++
        }
        _hasContent.value = runCatching { db.hasAny() }.getOrDefault(_hasContent.value)
        // A problem stays visible in Settings → Live TV → On Demand (no more silent failures).
        // Every login's problem, not only the last one imported.
        synchronized(problemLock) {
            problemByPlaylist.keys.retainAll(keep)
            _status.value = OnDemandStatus(false, problemByPlaylist.values.joinToString("\n").ifBlank { null })
        }
    }

    private suspend fun importKind(pl: PlaylistSource, kind: VodKind) {
        val t0 = nowMs()
        try { importKindInner(pl, kind) } finally {
            com.nuvio.app.livetv.model.LiveTvLoadReport.add(
                "On Demand \"${pl.name}\": ${if (kind == VodKind.MOVIE) "movies" else "series"} imported in ${(nowMs() - t0) / 1000} s"
            )
        }
    }

    private suspend fun importKindInner(pl: PlaylistSource, kind: VodKind) {
        if (!pl.isXtream) {
            importM3u(pl, kind)
            return
        }
        val api = pl.xtreamApiUrl()
        val catAction = if (kind == VodKind.MOVIE) "get_vod_categories" else "get_series_categories"
        val listAction = if (kind == VodKind.MOVIE) "get_vod_streams" else "get_series"
        val what = if (kind == VodKind.MOVIE) "movies" else "series"
        val categories = ArrayList<Pair<String, String>>()
        runCatching {
            val arr = liveTvJson.parseToJsonElement(getText("$api&action=$catAction", pl.effectiveUserAgent)) as? JsonArray
            arr?.forEach { element ->
                val c = element as? JsonObject ?: return@forEach
                categories += c.jsonString("category_id") to c.jsonString("category_name").ifBlank { "Other" }
            }
        }
        _status.value = OnDemandStatus(true, "Importing $what from ${pl.name}…")
        var n = 0
        fun progress() {
            if (++n % 500 == 0) _status.value = OnDemandStatus(true, "Importing $what from ${pl.name}… ${n.withThousands()}")
        }

        // 1. The whole list in one go (fastest).
        var stoppedEarly: Throwable? = null
        val whole = fetchItems(pl, kind, "$api&action=$listAction", onStop = { stoppedEarly = it }, onItem = ::progress)
        val saved = db.replace(pl.id, kind, categories, whole.asSequence())
        com.nuvio.app.livetv.model.LiveTvLoadReport.add(
            "On Demand \"${pl.name}\": ${saved.withThousands()} $what, ${categories.size} categories; " +
                "${db.lastChanges.first.withThousands()} new or changed, ${db.lastChanges.second.withThousands()} removed"
        )
        val firstProblem = stoppedEarly ?: return

        // 2. Some panels cut off huge lists part-way (an "EOFException" partway through).
        //    Ask again one category at a time: many small lists instead of one huge one.
        if (categories.isEmpty()) {
            reportStop(pl, what, saved, firstProblem)
            if (saved == 0) throw firstProblem
            return
        }
        InAppLogger.warn(TAG, "${pl.name}: $what list stopped after $saved; importing by category: ${firstProblem.message}")
        n = 0
        _status.value = OnDemandStatus(true, "Importing $what from ${pl.name} by category…")
        var failedCategories = 0
        val collected = ArrayList<VodItem>()
        for ((catId, _) in categories) {
            var problem: Throwable? = null
            collected += fetchItems(
                pl, kind, "$api&action=$listAction&category_id=${enc(catId)}",
                onStop = { problem = it }, onItem = ::progress
            )
            if (problem != null) failedCategories++
            // "Too many requests": stop here instead of asking for every remaining category
            // (that kept the provider refusing, including when you then pressed play).
            if (problem?.message?.contains("429") == true) break
        }
        val total = db.replace(pl.id, kind, categories, collected.asSequence())
        if (total < saved) {
            // Category by category did worse: go back to what the full list gave.
            val again = fetchItems(pl, kind, "$api&action=$listAction", onStop = {}, onItem = {})
            db.replace(pl.id, kind, categories, again.asSequence())
            reportStop(pl, what, saved, firstProblem)
        } else if (failedCategories > 0) {
            lastProblem = "${pl.name}: imported ${total.withThousands()} $what, but $failedCategories categories " +
                "didn't finish. It will try again in an hour."
        }
    }

    private fun reportStop(pl: PlaylistSource, what: String, saved: Int, e: Throwable) {
        lastProblem = "${pl.name} stopped sending $what after ${saved.withThousands()} " +
            "(${e.message ?: e::class.simpleName ?: "error"}). Those were saved; it will try again in an hour."
    }

    // ------------------------------------------------------------------ M3U movies and series

    /** "S01E02", "S1 E2", "S01.E02". */
    private val episodeTag = Regex("""\bS(\d{1,3})\s*[._-]?\s*E(\d{1,4})\b""", RegexOption.IGNORE_CASE)

    /** "1x02". */
    private val episodeXTag = Regex("""\b(\d{1,2})x(\d{1,3})\b""", RegexOption.IGNORE_CASE)
    private val seriesLink = Regex("""/series/""", RegexOption.IGNORE_CASE)
    private val movieLink = Regex("""/movies?/""", RegexOption.IGNORE_CASE)

    private class EpisodeName(val show: String, val season: Int, val episode: Int?)

    /** An episode entry: its show, season and episode ("Show S01E02", "Show 1x02", or a /series/ link). */
    private fun episodeName(name: String, url: String): EpisodeName? {
        if (movieLink.containsMatchIn(url)) return null
        val onSeriesLink = seriesLink.containsMatchIn(url)
        val match = episodeTag.find(name) ?: if (onSeriesLink) episodeXTag.find(name) else null
        if (match != null) {
            val show = name.substring(0, match.range.first).trim()
                .trimEnd('-', '|', ':', '.', '_', '(', '[').trim()
            return EpisodeName(show.ifEmpty { name }, match.groupValues[1].toIntOrNull() ?: 1, match.groupValues[2].toIntOrNull())
        }
        if (onSeriesLink) return EpisodeName(name, 1, null)
        return null
    }

    private fun extOf(url: String): String? =
        url.substringBefore('?').substringAfterLast('.', "")
            .takeIf { it.length in 2..5 && it.all { c -> c.isLetterOrDigit() } }
            ?.lowercase()

    private fun stableHash(value: String): String {
        var hash = -3750763034362895579L
        value.forEach { ch ->
            hash = hash xor ch.code.toLong()
            hash *= 1099511628211L
        }
        return hash.toULong().toString(16)
    }

    private fun cleanField(value: String): String = value.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')

    private fun importM3u(pl: PlaylistSource, kind: VodKind) {
        val path = repository.m3uFilePath(pl.id)
        if (path == null || !LiveTvPlatform.fileExists(path)) error("the playlist hasn't been downloaded yet")
        // Read the bytes and decode them like the channel list does: a raw gzipped download (or
        // one with non-UTF-8 bytes from an IPTV provider) must not fail the whole import.
        val raw = LiveTvPlatform.readBytesFile(path) ?: error("the playlist hasn't been downloaded yet")
        val isGzip = raw.size >= 2 && (raw[0].toInt() and 0xFF) == 0x1f && (raw[1].toInt() and 0xFF) == 0x8b
        val bytes = if (isGzip) LiveTvPlatform.gunzipBytes(raw) ?: error("Couldn't unzip the playlist") else raw
        val text = bytes.decodeToString()
        // Only movie and episode links are kept, so a huge channel list isn't held in memory.
        val parsed = M3uParser.parse(text.lineSequence()) { url -> LiveTvRepository.isVodEntry(url) }
        val categories = LinkedHashMap<String, String>()
        fun groupOf(entry: M3uEntry): String =
            entry.group?.trim()?.ifBlank { null } ?: "Uncategorized"

        if (kind == VodKind.MOVIE) {
            val items = ArrayList<VodItem>()
            var order = 0L
            for (entry in parsed.entries) {
                if (!LiveTvRepository.isVodEntry(entry.url) || episodeName(entry.name, entry.url) != null) continue
                val group = groupOf(entry)
                val categoryId = stableHash(group)
                if (categoryId !in categories) categories[categoryId] = group
                items += VodItem(
                    playlistId = pl.id,
                    kind = kind,
                    id = M3U_ID + stableHash(entry.url),
                    name = entry.name,
                    icon = entry.logo?.takeIf { it.startsWith("http") },
                    categoryId = categoryId,
                    ext = extOf(entry.url),
                    tmdbId = null,
                    year = VodTitles.releaseYearInName(entry.name),
                    rating = null,
                    addedSec = order++,
                    url = entry.url
                )
            }
            _status.value = OnDemandStatus(true, "Storing ${items.size} movies from ${pl.name}…")
            db.replace(pl.id, kind, categories.entries.map { it.key to it.value }, items.asSequence())
            com.nuvio.app.livetv.model.LiveTvLoadReport.add(
                "On Demand \"${pl.name}\": ${items.size} movies from the playlist, ${categories.size} categories"
            )
            return
        }

        val shows = LinkedHashMap<String, VodItem>()
        val nextEpisode = HashMap<String, Int>()
        val lines = ArrayList<String>()
        var order = 0L
        for (entry in parsed.entries) {
            if (!LiveTvRepository.isVodEntry(entry.url)) continue
            val episode = episodeName(entry.name, entry.url) ?: continue
            val group = groupOf(entry)
            val categoryId = stableHash(group)
            val id = M3U_ID + stableHash(VodTitles.normalize(episode.show).ifEmpty { episode.show.lowercase() } + "|" + group)
            if (id !in shows) {
                if (categoryId !in categories) categories[categoryId] = group
                shows[id] = VodItem(
                    playlistId = pl.id,
                    kind = kind,
                    id = id,
                    name = episode.show,
                    icon = entry.logo?.takeIf { it.startsWith("http") },
                    categoryId = categoryId,
                    ext = null,
                    tmdbId = null,
                    year = VodTitles.releaseYearInName(episode.show),
                    rating = null,
                    addedSec = order++
                )
            }
            val seasonKey = "$id#${episode.season}"
            val number = episode.episode ?: ((nextEpisode[seasonKey] ?: 0) + 1)
            nextEpisode[seasonKey] = maxOf(nextEpisode[seasonKey] ?: 0, number)
            lines += listOf(
                id,
                episode.season.toString(),
                number.toString(),
                cleanField(entry.name),
                cleanField(entry.url),
                cleanField(entry.logo?.takeIf { it.startsWith("http") }.orEmpty())
            ).joinToString("\t")
        }
        repository.m3uEpisodesFilePath(pl.id)?.let { LiveTvPlatform.writeTextFile(it, lines.joinToString("\n")) }
        _status.value = OnDemandStatus(true, "Storing ${shows.size} series from ${pl.name}…")
        db.replace(pl.id, kind, categories.entries.map { it.key to it.value }, shows.values.asSequence())
        com.nuvio.app.livetv.model.LiveTvLoadReport.add(
            "On Demand \"${pl.name}\": ${shows.size} series (${lines.size} episodes) from the playlist, " +
                "${categories.size} categories"
        )
        infoCache.keys.removeAll { it.substringAfter(':').substringBefore(':') == pl.id }
    }

    /** A series read from an M3U playlist's own entries: its episodes come from the saved index. */
    private fun m3uInfo(item: VodItem, pl: PlaylistSource): VodInfo {
        infoCache[item.uid]?.let { return it }
        val rows = ArrayList<VodEpisode>()
        val prefix = item.id + "\t"
        runCatching {
            val path = repository.m3uEpisodesFilePath(pl.id) ?: return@runCatching
            if (!LiveTvPlatform.fileExists(path)) return@runCatching
            val text = LiveTvPlatform.readTextFile(path) ?: return@runCatching
            for (line in text.lineSequence()) {
                if (!line.startsWith(prefix)) continue
                val fields = line.split('\t')
                if (fields.size < 5) continue
                val url = fields[4]
                rows += VodEpisode(
                    season = fields[1].toIntOrNull() ?: 1,
                    episode = fields[2].toIntOrNull() ?: (rows.size + 1),
                    id = stableHash(url),
                    ext = extOf(url) ?: "mp4",
                    title = fields[3],
                    plot = null,
                    image = fields.getOrNull(5)?.takeIf { it.startsWith("http") },
                    url = url
                )
            }
        }
        val info = VodInfo(
            plot = null,
            cover = item.icon,
            backdrop = null,
            genre = null,
            releaseDate = item.year?.toString(),
            durationText = null,
            episodes = rows.sortedWith(compareBy({ it.season }, { it.episode }))
        )
        infoCache[item.uid] = info
        return info
    }

    /**
     * Fetches one provider list and turns it into titles. If the provider stops part-way, [onStop]
     * is told and everything received so far is still returned.
     */
    private suspend fun fetchItems(
        pl: PlaylistSource,
        kind: VodKind,
        url: String,
        onStop: (Throwable) -> Unit,
        onItem: () -> Unit
    ): List<VodItem> {
        val out = ArrayList<VodItem>()
        var reported = false
        fun report(e: Throwable) {
            if (!reported) {
                reported = true
                onStop(e)
            }
        }
        val text: String? = try {
            http.prepareGet(url) {
                header("User-Agent", pl.effectiveUserAgent.ifBlank { LiveTvRepository.DEFAULT_UA })
                header("Accept", "*/*")
            }.execute { response ->
                if (!response.status.isSuccess()) {
                    report(IllegalStateException("HTTP ${response.status.value}"))
                    return@execute null
                }
                val channel = response.bodyAsChannel()
                val chunks = ArrayList<ByteArray>()
                var total = 0
                try {
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = channel.readAvailable(buf, 0, buf.size)
                        if (n == -1) break
                        if (n == 0) {
                            if (!channel.awaitContent()) break
                            continue
                        }
                        chunks += buf.copyOf(n)
                        total += n
                    }
                } catch (e: Throwable) {
                    // Keep whatever arrived before the panel cut the list off.
                    report(e)
                }
                if (total == 0) {
                    if (!reported) report(IllegalStateException("Empty response"))
                    return@execute null
                }
                val all = ByteArray(total)
                var pos = 0
                chunks.forEach { chunk ->
                    chunk.copyInto(all, pos)
                    pos += chunk.size
                }
                all.decodeToString()
            }
        } catch (e: Throwable) {
            report(e)
            null
        }
        if (text == null) return out
        parseFlatArray(text, onStop = { report(it) }) { f ->
            val id = (if (kind == VodKind.MOVIE) f["stream_id"] else f["series_id"]) ?: return@parseFlatArray
            val name = f["name"]?.trim().orEmpty().ifBlank { f["title"].orEmpty() }
            if (name.isBlank()) return@parseFlatArray
            out += VodItem(
                playlistId = pl.id,
                kind = kind,
                id = id,
                name = name,
                icon = (if (kind == VodKind.MOVIE) f["stream_icon"] else f["cover"])?.takeIf { it.startsWith("http") },
                categoryId = f["category_id"].orEmpty(),
                ext = f["container_extension"]?.takeIf { it.isNotBlank() },
                tmdbId = (f["tmdb"] ?: f["tmdb_id"])?.takeIf { it.isNotBlank() && it != "0" },
                // The first of these that has a year: providers often send an empty
                // year field, which used to stop it trying the others (and the name).
                year = listOf(f["year"], f["releaseDate"], f["release_date"]).firstNotNullOfOrNull { yearOf(it) }
                    ?.takeIf { it <= VodTitles.latestYear() }
                    ?: VodTitles.releaseYearInName(name),
                rating = f["rating"]?.takeIf { it.isNotBlank() && it != "0" },
                addedSec = (f["added"] ?: f["last_modified"])?.toLongOrNull() ?: 0L,
                genre = f["genre"]?.trim()?.takeIf { it.isNotBlank() }
            )
            onItem()
        }
        return out
    }

    /** One JSON object's simple fields as strings (nested values are skipped). */
    private fun flatFields(o: JsonObject): Map<String, String> {
        val f = HashMap<String, String>(o.size)
        for ((name, value) in o) {
            if (value is JsonNull) continue
            if (value is JsonPrimitive) f[name] = value.content
        }
        return f
    }

    /**
     * Reads a JSON array of objects one top-level object at a time, forgiving bad or missing
     * closing brackets. If the text stops mid-object, [onStop] is told and the objects before it
     * are kept.
     */
    private fun parseFlatArray(text: String, onStop: (Throwable) -> Unit, onObject: (Map<String, String>) -> Unit) {
        var i = 0
        val n = text.length
        while (i < n && text[i].isWhitespace()) i++
        if (i >= n) {
            onStop(IllegalStateException("Empty response"))
            return
        }
        if (text[i] != '[') return
        i++
        while (i < n) {
            while (i < n && (text[i].isWhitespace() || text[i] == ',')) i++
            if (i >= n) break
            if (text[i] == ']') return
            if (text[i] != '{') {
                onStop(IllegalStateException("Expected a JSON object"))
                return
            }
            val start = i
            var depth = 0
            var inString = false
            var escape = false
            var end = -1
            while (i < n) {
                val c = text[i]
                if (inString) {
                    when {
                        escape -> escape = false
                        c == '\\' -> escape = true
                        c == '"' -> inString = false
                    }
                } else {
                    when (c) {
                        '"' -> inString = true
                        '{' -> depth++
                        '}' -> {
                            depth--
                            if (depth == 0) {
                                i++
                                end = i
                                break
                            }
                        }
                    }
                }
                i++
            }
            if (end < 0) {
                onStop(IllegalStateException("Response ended early"))
                return
            }
            val objText = text.substring(start, end)
            val element = runCatching { liveTvJson.parseToJsonElement(objText) }.getOrElse {
                onStop(it)
                return
            }
            val o = element as? JsonObject
            if (o == null) {
                onStop(IllegalStateException("Expected a JSON object"))
                return
            }
            onObject(flatFields(o))
        }
    }

    // ------------------------------------------------------------------ reading

    suspend fun categories(kind: VodKind): List<VodCategory> = withContext(musicIoDispatcher) {
        runCatching { db.categories(kind) }.getOrDefault(emptyList())
    }

    suspend fun items(kind: VodKind, category: VodCategory?, hidden: Set<String>, newestFirst: Boolean, limit: Int, offset: Int, sort: VodSort = VodSort.DEFAULT, genre: String? = null, merge: Boolean = true, seed: Long = 0) =
        withContext(musicIoDispatcher) {
            runCatching { db.items(kind, category, hidden, newestFirst, limit, offset, sort, genre, merge, seed) }.getOrDefault(emptyList())
        }

    /** One version of a title you can pick: where it's from and what it is. */
    data class Version(val item: VodItem, val label: String, val detail: String)

    /** Every copy of [item] (other qualities, other categories, other providers). */
    suspend fun versions(item: VodItem): List<Version> = withContext(musicIoDispatcher) {
        val all = runCatching { db.versions(item) }.getOrDefault(listOf(item)).ifEmpty { listOf(item) }
        val playlists = prefs.playlists.first().associateBy { it.id }
        val catNames = HashMap<String, Map<String, String>>()
        all.map { v ->
            val cats = catNames.getOrPut(v.playlistId) { runCatching { db.categoryNames(v.playlistId, v.kind) }.getOrDefault(emptyMap()) }
            val quality = qualityOf(v.name)
            val label = listOfNotNull(quality, v.ext?.uppercase()).joinToString(" · ").ifBlank { "Standard" }
            val detail = listOfNotNull(
                playlists[v.playlistId]?.name.takeIf { playlists.size > 1 },
                cats[v.categoryId],
                v.year?.toString()
            ).joinToString(" · ")
            Version(v, label, detail)
        }.sortedByDescending { qualityRank(it.label) }
    }

    private fun qualityOf(name: String): String? {
        val n = name.lowercase()
        return when {
            Regex("""\b(4k|uhd|2160p)\b""").containsMatchIn(n) -> "4K"
            Regex("""\b(fhd|1080p)\b""").containsMatchIn(n) -> "Full HD"
            Regex("""\b(hd|720p)\b""").containsMatchIn(n) -> "HD"
            Regex("""\b(sd|480p)\b""").containsMatchIn(n) -> "SD"
            else -> null
        }?.let { q -> if (Regex("""\b(hevc|x265|h265)\b""").containsMatchIn(n)) "$q HEVC" else q }
    }

    private fun qualityRank(label: String) = when {
        label.startsWith("4K") -> 4
        label.startsWith("Full HD") -> 3
        label.startsWith("HD") -> 2
        label.startsWith("SD") -> 1
        else -> 0
    }

    private fun sourceRank(s: OnDemandSource): Int = when (s.tech?.quality) {
        "4K" -> 4
        "1080p" -> 3
        "720p" -> 2
        "SD" -> 1
        else -> qualityRank(qualityOf(s.title).orEmpty())
    }

    /** Genres from your addons' metadata, saved for titles the provider sent none for. */
    suspend fun fillGenres(item: VodItem, genres: List<String>) = withContext(musicIoDispatcher) {
        val text = genres.map { it.trim() }.filter { it.isNotBlank() }.distinct().joinToString(", ")
        if (text.isNotBlank() && item.genre.isNullOrBlank()) runCatching { db.fillGenre(item, text) }
        Unit
    }

    suspend fun genres(kind: VodKind): List<Pair<String, Int>> = withContext(musicIoDispatcher) {
        runCatching { db.genres(kind) }.getOrDefault(emptyList())
    }

    /** A search that stops as soon as it isn't wanted any more (typing on, leaving the screen). */
    @OptIn(kotlinx.coroutines.InternalCoroutinesApi::class)
    suspend fun search(kind: VodKind, text: String, hidden: Set<String>, sort: VodSort = VodSort.DEFAULT, merge: Boolean = true): List<VodItem> = withContext(musicIoDispatcher) {
        val signal = VodSearchSignal()
        val stop = coroutineContext[kotlinx.coroutines.Job]?.invokeOnCompletion(onCancelling = true, invokeImmediately = true) { if (it != null) signal.cancel() }
        try {
            runCatching { db.search(kind, text, hidden, sort = sort, merge = merge, signal = signal) }.getOrDefault(emptyList())
        } finally {
            stop?.dispose()
        }
    }

    private suspend fun playlist(id: String): PlaylistSource? = prefs.playlists.first().firstOrNull { it.id == id }

    /** A title by its uid ("movie:<playlist>:<id>"). */
    suspend fun itemByUid(uid: String): VodItem? = withContext(musicIoDispatcher) {
        val parts = uid.split(':', limit = 3)
        if (parts.size != 3) return@withContext null
        val kind = if (parts[0] == VodKind.SERIES.key) VodKind.SERIES else VodKind.MOVIE
        runCatching { db.item(parts[1], kind, parts[2]) }.getOrNull()
    }

    /** Movie link: the M3U entry's own link, or Xtream's /movie/user/pass/<id>.<ext>. */
    suspend fun movieUrl(item: VodItem): String? {
        item.url?.takeIf { it.isNotBlank() }?.let { return it }
        val pl = playlist(item.playlistId) ?: return null
        return "${pl.xtreamBase()}/movie/${enc(pl.xtreamUsername)}/${enc(pl.xtreamPassword)}/${item.id}.${item.ext ?: "mp4"}"
    }

    /** Provider details for a movie or series (series include every episode). Cached. */
    suspend fun info(item: VodItem): VodInfo? = withContext(musicIoDispatcher) {
        infoCache[item.uid]?.let { return@withContext it }
        val pl = playlist(item.playlistId) ?: return@withContext null
        if (item.id.startsWith(M3U_ID)) {
            val result = if (item.kind == VodKind.SERIES) {
                m3uInfo(item, pl)
            } else {
                VodInfo(
                    plot = null,
                    cover = item.icon,
                    backdrop = null,
                    genre = null,
                    releaseDate = item.year?.toString(),
                    durationText = null
                )
            }
            infoCache[item.uid] = result
            return@withContext result
        }
        val api = pl.xtreamApiUrl()
        val action = if (item.kind == VodKind.MOVIE) "get_vod_info&vod_id=${item.id}" else "get_series_info&series_id=${item.id}"
        val json = runCatching { liveTvJson.parseToJsonElement(getText("$api&action=$action", pl.effectiveUserAgent)) as? JsonObject }.getOrNull()
            ?: return@withContext null
        val info = json.jsonObject("info") ?: JsonObject(emptyMap())
        val episodes = ArrayList<VodEpisode>()
        json.jsonObject("episodes")?.let { bySeason ->
            for ((seasonKey, seasonElement) in bySeason) {
                val arr = seasonElement as? JsonArray ?: continue
                for (i in arr.indices) {
                    val e = arr[i] as? JsonObject ?: continue
                    val id = e.jsonString("id").ifBlank { continue }
                    val ext = e.jsonString("container_extension").ifBlank { "mp4" }
                    val season = e.jsonString("season").toIntOrNull() ?: seasonKey.toIntOrNull() ?: 1
                    val num = e.jsonString("episode_num").toIntOrNull() ?: (i + 1)
                    val einfo = e.jsonObject("info")
                    episodes += VodEpisode(
                        season = season,
                        episode = num,
                        id = id,
                        ext = ext,
                        title = e.jsonString("title").ifBlank { "Episode $num" },
                        plot = einfo?.jsonString("plot")?.takeIf { it.isNotBlank() },
                        image = einfo?.jsonString("movie_image")?.takeIf { it.startsWith("http") },
                        url = "${pl.xtreamBase()}/series/${enc(pl.xtreamUsername)}/${enc(pl.xtreamPassword)}/$id.$ext",
                        tech = einfo?.let { parseTech(it) }
                    )
                }
            }
        }
        val result = VodInfo(
            plot = info.jsonString("plot").ifBlank { info.jsonString("description") }.takeIf { it.isNotBlank() },
            cover = info.jsonString("movie_image").ifBlank { info.jsonString("cover") }.takeIf { it.startsWith("http") },
            backdrop = (info.jsonArray("backdrop_path")?.firstOrNull() as? JsonPrimitive)?.contentOrNull?.takeIf { it.startsWith("http") },
            genre = info.jsonString("genre").takeIf { it.isNotBlank() },
            releaseDate = info.jsonString("releasedate").ifBlank { info.jsonString("releaseDate") }.takeIf { it.isNotBlank() },
            durationText = info.jsonString("duration").takeIf { it.isNotBlank() },
            episodes = episodes.sortedWith(compareBy({ it.season }, { it.episode })),
            tech = parseTech(info)
        )
        infoCache[item.uid] = result
        result
    }

    // ------------------------------------------------------------------ poster cache

    suspend fun cachedPoster(item: VodItem): Pair<String, Long>? = withContext(musicIoDispatcher) {
        runCatching { db.cachedPoster(item.uid) }.getOrNull()
    }

    suspend fun cachePoster(item: VodItem, poster: String?, title: String? = null) = withContext(musicIoDispatcher) {
        runCatching { db.cachePoster(item.uid, poster, title) }
        Unit
    }

    suspend fun cachedTitle(item: VodItem): String? = withContext(musicIoDispatcher) {
        runCatching { db.cachedTitle(item.uid) }.getOrNull()
    }

    /** Looks the title up by [text] ("Name" or "Name (2015)") and keeps the poster found; blank text goes back to the provider's own. */
    suspend fun fixPoster(item: VodItem, text: String): Boolean {
        if (text.isBlank()) { setPosterFix(item, "", null); cachePoster(item, null, null); return true }
        val (name, year) = VodPosterFix.parse(text)
        val poster = VodPosterFix.find(item.kind, name, year) ?: return false
        setPosterFix(item, name, year)
        cachePoster(item, poster, name)
        return true
    }

    /** The name (and year) typed for this title with "Fix poster", if any. */
    suspend fun posterFix(item: VodItem): Pair<String, Int?>? = withContext(musicIoDispatcher) {
        runCatching { db.posterFix(item.uid) }.getOrNull()
    }

    /** "Fix poster": the name (and year) to look this title up by; a blank name goes back to automatic. */
    suspend fun setPosterFix(item: VodItem, title: String, year: Int?) = withContext(musicIoDispatcher) {
        runCatching { db.setPosterFix(item.uid, title, year) }
        Unit
    }

    // ------------------------------------------------------------------ "Watch On Demand"

    /** A playable On Demand copy of something you opened in Nuvio. */
    data class OnDemandSource(
        val label: String,
        val url: String,
        val headers: Map<String, String>,
        val title: String = "",
        val year: Int? = null,
        val providerName: String = "",
        val ext: String? = null,
        val tech: VodTech? = null,
        val episodeTag: String? = null
    )

    /**
     * Finds [title] in your providers' catalogs: by TMDB id when both sides have one, otherwise
     * by name (and year when known). For series, [season]/[episode] pick the episode.
     */
    suspend fun sourcesFor(
        type: String,
        tmdbId: String?,
        title: String,
        year: Int?,
        season: Int?,
        episode: Int?
    ): List<OnDemandSource> = withContext(musicIoDispatcher) {
        val kind = when (type.lowercase()) {
            "movie" -> VodKind.MOVIE
            "series", "tv" -> VodKind.SERIES
            else -> return@withContext emptyList()
        }
        if (!_hasContent.value) return@withContext emptyList()
        val candidates = LinkedHashMap<String, VodItem>()
        tmdbId?.let { id -> runCatching { db.byTmdb(kind, id) }.getOrDefault(emptyList()).forEach { candidates[it.uid] = it } }
        if (title.isNotBlank()) {
            runCatching { db.byTitle(kind, title) }.getOrDefault(emptyList())
                .filter { year == null || it.year == null || abs(it.year - year) <= 1 }
                .forEach { if (it.uid !in candidates) candidates[it.uid] = it }
        }
        // Titles without an IMDb / TMDB match on either side (like "Big Brother UK 2023"):
        // a looser match on the core title, with the year deciding between versions.
        if (candidates.isEmpty() && title.isNotBlank()) {
            val core = VodTitles.coreKey(title)
            if (core.length >= 3) {
                val loose = runCatching { db.search(kind, VodTitles.displayTitle(title), emptySet(), limit = 80) }
                    .getOrDefault(emptyList())
                    .filter { VodTitles.coreKey(it.name) == core }
                val withYears = loose.map { it to (it.year ?: VodTitles.yearInTitle(it.name)) }
                val picked = when {
                    year == null -> withYears.map { it.first }
                    withYears.any { it.second != null && abs(it.second!! - year) <= 1 } ->
                        withYears.filter { it.second != null && abs(it.second!! - year) <= 1 }.map { it.first }
                    else -> withYears.filter { it.second == null }.map { it.first }
                }
                picked.forEach { if (it.uid !in candidates) candidates[it.uid] = it }
            }
        }
        // Titles in categories you hid (or that are locked) never show up in Nuvio.
        val user = prefs.userState.first()
        val settings = prefs.settings.first()
        val allowed = candidates.values.filter { item ->
            val uid = "${item.kind.key}:${item.playlistId}:${item.categoryId}"
            if (uid in user.vodHiddenCategories) return@filter false
            val name = runCatching { db.categoryName(item.playlistId, item.kind, item.categoryId) }.getOrNull().orEmpty()
            !com.nuvio.app.livetv.parental.ParentalControls.isLocked("vod:$uid", name, settings, user.lockedGroups)
        }
        // Best copies first: by the quality in the name here (so a 4K copy isn't cut by the
        // limit), then by what the provider reports about each file below. Copies are asked
        // about in batches of six until six usable ones are found (a copy can still turn out
        // not to have the episode asked for), trying at most 24. All copies in a batch are
        // resolved at the same time.
        suspend fun sourceFor(item: VodItem): OnDemandSource? {
            val pl = playlist(item.playlistId) ?: return null
            val headers = if (pl.effectiveUserAgent.isNotBlank()) mapOf("User-Agent" to pl.effectiveUserAgent) else emptyMap()
            if (kind == VodKind.MOVIE) {
                val url = movieUrl(item) ?: return null
                val tech = runCatching { info(item)?.tech }.getOrNull()
                return OnDemandSource(
                    "${pl.name} · ${(item.ext ?: "mp4").uppercase()}", url, headers,
                    title = item.name, year = item.year, providerName = pl.name,
                    ext = item.ext ?: "mp4", tech = tech,
                )
            }
            if (season == null || episode == null) return null
            val episodes = info(item)?.episodes.orEmpty()
            // Exact season and episode; if the provider lists the show as a single season
            // (common for daily shows), match the episode number alone.
            val ep = episodes.firstOrNull { it.season == season && it.episode == episode }
                ?: episodes.takeIf { list -> list.map { it.season }.distinct().size == 1 }
                    ?.firstOrNull { it.episode == episode }
                ?: return null
            return OnDemandSource(
                "${pl.name} · S${season}E${episode} · ${ep.ext.uppercase()}", ep.url, headers,
                title = item.name, year = item.year, providerName = pl.name, ext = ep.ext, tech = ep.tech,
                episodeTag = "S${season.toString().padStart(2, '0')}E${episode.toString().padStart(2, '0')}",
            )
        }
        val ranked = allowed.sortedByDescending { qualityRank(qualityOf(it.name).orEmpty()) }
        val out = ArrayList<OnDemandSource>()
        var attempted = 0
        for (batchAll in ranked.chunked(6)) {
            if (out.size >= 6 || attempted >= 24) break
            val batch = batchAll.take(24 - attempted)
            attempted += batch.size
            val batchOut = coroutineScope {
                batch.map { item -> async { sourceFor(item) } }.awaitAll().filterNotNull()
            }
            out += batchOut
        }
        out.sortedByDescending { sourceRank(it) }
    }

    // ------------------------------------------------------------------ helpers

    private suspend fun getText(url: String, userAgent: String): String {
        val response = http.get(url) {
            header("User-Agent", userAgent.ifBlank { LiveTvRepository.DEFAULT_UA })
            header("Accept", "*/*")
        }
        if (!response.status.isSuccess()) error("HTTP ${response.status.value}")
        return response.bodyAsText()
    }

    private fun enc(s: String): String = s.trim().encodeURLParameter(spaceToPlus = true)

    /** Reads the provider's media scan ("video" / "audio" / "bitrate" / "duration_secs"). */
    private fun parseTech(info: JsonObject): VodTech? {
        val v = info.jsonObject("video")
        val a = info.jsonObject("audio")
        val bitrate = info.jsonString("bitrate").toIntOrNull()?.takeIf { it > 0 }
        val duration = info.jsonString("duration_secs").toIntOrNull()?.takeIf { it > 0 }
            ?: info.jsonString("duration").split(':').takeIf { it.size == 3 }?.let { p ->
                (p[0].toIntOrNull() ?: 0) * 3600 + (p[1].toIntOrNull() ?: 0) * 60 + (p[2].toIntOrNull() ?: 0)
            }?.takeIf { it > 0 }
        if (v == null && a == null && bitrate == null && duration == null) return null
        val fps = v?.jsonString("r_frame_rate")?.let { r ->
            val parts = r.split('/')
            val n = parts.getOrNull(0)?.toDoubleOrNull()
            val d = parts.getOrNull(1)?.toDoubleOrNull() ?: 1.0
            if (n != null && d > 0) n / d else null
        }?.takeIf { it in 1.0..240.0 }
        val transfer = v?.jsonString("color_transfer").orEmpty()
        val hdr = when {
            v?.jsonArray("side_data_list")?.toString()?.contains("DOVI", ignoreCase = true) == true -> "Dolby Vision"
            transfer.contains("smpte2084") -> "HDR10"
            transfer.contains("arib-std-b67") -> "HLG"
            else -> null
        }
        val lang = a?.jsonObject("tags")?.jsonString("language")?.takeIf { it.isNotBlank() && it != "und" }?.let { code ->
            runCatching { LANGUAGE_NAMES[code.lowercase()] ?: code }.getOrNull()?.takeIf { it.isNotBlank() && it != code } ?: code.uppercase()
        }
        return VodTech(
            width = v?.jsonInt("width")?.takeIf { it > 0 },
            height = v?.jsonInt("height")?.takeIf { it > 0 },
            videoCodec = v?.jsonString("codec_name")?.takeIf { it.isNotBlank() },
            fps = fps,
            hdr = hdr,
            audioCodec = a?.jsonString("codec_name")?.takeIf { it.isNotBlank() },
            channels = a?.jsonInt("channels")?.takeIf { it > 0 },
            language = lang,
            bitrateKbps = bitrate,
            durationSecs = duration
        )
    }

    private fun yearOf(s: String?): Int? =
        s?.let { Regex("""(19|20)\d{2}""").find(it)?.value?.toIntOrNull() }

    private fun Int.withThousands(): String {
        val digits = kotlin.math.abs(this.toLong()).toString()
        val out = StringBuilder()
        val first = digits.length % 3
        if (first > 0) out.append(digits.substring(0, first))
        var i = first
        while (i < digits.length) {
            if (out.isNotEmpty()) out.append(',')
            out.append(digits.substring(i, i + 3))
            i += 3
        }
        return if (this < 0) "-$out" else out.toString()
    }

    companion object {
        private const val TAG = "OnDemand"
        /** Re-import each provider once a day. */
        private const val REFRESH_MS = 24L * 60 * 60 * 1000
        /** M3U series ids carry this prefix; their episodes live in the playlist's episode index. */
        private const val M3U_ID = "m3u:"

        /** Common language codes for the media scan's language tag (Android used Locale(code).displayLanguage). */
        private val LANGUAGE_NAMES = mapOf(
            "en" to "English", "es" to "Spanish", "fr" to "French", "de" to "German",
            "it" to "Italian", "pt" to "Portuguese", "ru" to "Russian", "ar" to "Arabic",
            "hi" to "Hindi", "ja" to "Japanese", "ko" to "Korean", "zh" to "Chinese",
            "nl" to "Dutch", "pl" to "Polish", "tr" to "Turkish", "uk" to "Ukrainian",
            "sv" to "Swedish", "no" to "Norwegian", "nb" to "Norwegian Bokmål", "da" to "Danish",
            "fi" to "Finnish", "cs" to "Czech", "el" to "Greek", "he" to "Hebrew",
            "ro" to "Romanian", "hu" to "Hungarian", "th" to "Thai", "vi" to "Vietnamese",
            "id" to "Indonesian", "ms" to "Malay", "bg" to "Bulgarian", "hr" to "Croatian",
            "sr" to "Serbian", "sk" to "Slovak", "sl" to "Slovenian", "lt" to "Lithuanian",
            "lv" to "Latvian", "et" to "Estonian", "fa" to "Persian", "ur" to "Urdu",
            "bn" to "Bengali", "ta" to "Tamil", "te" to "Telugu", "ca" to "Catalan"
        )
    }
}

/** How long On Demand waits after the app starts before its heavier checks. */
private const val START_DELAY_MS = 20_000L
