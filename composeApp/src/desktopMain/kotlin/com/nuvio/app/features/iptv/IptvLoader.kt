package com.nuvio.app.features.iptv

import kotlinx.coroutines.CancellationException
import com.nuvio.app.core.i18n.tr
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.jsonPrimitive
import java.io.BufferedInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.GZIPInputStream

/** What is still good from the last load when only some sources changed: add-on lists, which are slow to read. */
internal class IptvReuse(
    /** Source id -> its channels. */
    val channels: Map<String, List<LiveChannel>> = emptyMap(),
    val programs: Map<String, List<EpgProgram>> = emptyMap(),
    /** Source id -> its films and series. */
    val movies: Map<String, List<VodItem>> = emptyMap(),
    val guideChannelNames: Map<String, List<String>> = emptyMap(),
    /** Sources whose list stays as it is, but whose guide has to be read again. */
    private val guideAgain: Set<String> = emptySet(),
) {
    /** Loaded already: its list is not read again. */
    operator fun contains(source: IptvSource) = source.id in channels || source.id in movies

    /** Its guide is still right as well. */
    fun keepsGuide(source: IptvSource) = source in this && source.id !in guideAgain
}

/** Where a source is right now, to be read beside its name. */
internal sealed interface IptvSourceState {
    data class Reading(val channels: Int, val percent: Int) : IptvSourceState
    data class Read(val channels: Int, val movies: Int, val at: Long) : IptvSourceState
    data class Failed(val reason: String) : IptvSourceState
}

internal object IptvLoader {
    private const val MAX_REDIRECTS = 8
    private const val OWN_AGENT = "NuvioOneDesktop/0.1"
    /** Some servers give their list only to players they know; to all others they send a web page. The TV app does the same. */
    private const val PLAYER_AGENT = "VLC/3.0.20 LibVLC/3.0.20"
    /** Some know only Kodi: at the same address everybody else finds the provider's web page. */
    private const val KODI_AGENT = "Kodi/21.2 (Windows NT 10.0; Win64; x64) App_Bitness/64 Version/21.2-Git:20250112-1f8d6f5e4c"
    private val agents = listOf(OWN_AGENT, PLAYER_AGENT, KODI_AGENT)
    /** Which one worked, by server: that one is asked first from then on. */
    private val worked = java.util.concurrent.ConcurrentHashMap<String, String>()

    private fun serverOf(address: String) = splitLogin(address.trim()).first.substringAfter("://").substringBefore('/').substringBefore('?').lowercase()
    private fun agentsFor(address: String): List<String> = worked[serverOf(address)]?.let { listOf(it) + (agents - it) } ?: agents

    /** The guides named inside a list, so they can be read again without the list. */
    private val foundGuides = java.util.concurrent.ConcurrentHashMap<String, List<String>>()

    fun knowsGuides(source: IptvSource): Boolean = source.kind == "xtream" || foundGuides.containsKey(sameSourceKey(source))

    /**
     * Titles read from one source before the rest are dropped.
     *
     * This used to be 20,000 applied to *all* sources together, which is why a provider with 63,000
     * titles showed "20k" here: everything past the budget was discarded silently, and because
     * sources download concurrently and share one counter, which titles survived was a race.
     * It is a per-source ceiling now, and high enough not to be reached by a real catalogue.
     */
    private const val MAX_VOD_ITEMS = 500_000
    private const val PLAYLIST_WEIGHT = 0.75f
    private const val EMIT_INTERVAL_MS = 120L
    private const val CONNECT_TIMEOUT_MS = 30_000
    private const val READ_TIMEOUT_MS = 180_000

    private val VOD_PATH = Regex("""/(movie|movies|series|vod)/""", RegexOption.IGNORE_CASE)
    private val VOD_EXT = Regex("""\.(mp4|mkv|avi|mov|wmv|m4v|webm|flv)(\?|$)""", RegexOption.IGNORE_CASE)

    /** Movies and episodes in an m3u_plus link aren't TV channels. */
    fun isVodEntry(url: String): Boolean = VOD_PATH.containsMatchIn(url) || VOD_EXT.containsMatchIn(url)

    private const val SOURCE_PARALLELISM = 3
    private const val GUIDE_PARALLELISM = 3

    /** What one source contributed once its full playlist has been read. */
    private class SourceResult(
        val channels: List<LiveChannel>,
        val movies: List<VodItem>,
        val epgUrls: List<String>,
        val errors: List<String>,
    )

    suspend fun load(
        sources: List<IptvSource>,
        onProgress: (IptvLoadProgress) -> Unit = {},
        onPlaylistsReady: (IptvGuide) -> Unit = {},
        onAllPlaylistsRead: suspend (IptvGuide) -> Unit = {},
        /** One source is read completely. */
        onSourceRead: (IptvSource, List<LiveChannel>, List<VodItem>) -> Unit = { _, _, _ -> },
        onState: (IptvSource, IptvSourceState) -> Unit = { _, _ -> },
        reuse: IptvReuse = IptvReuse(),
        guideFromMs: Long = System.currentTimeMillis() - 7L * 86_400_000,
        guideUntilMs: Long = System.currentTimeMillis() + 7L * 86_400_000,
        /** Sources read before the others: those with your favorites. */
        first: Set<String> = emptySet(),
    ): IptvGuide = withContext(Dispatchers.IO) {
        // The same playlist added on two devices arrives twice through sync (different ids).
        // Loading it twice doubles every channel, and providers answer the extra downloads with
        // HTTP 429, so each address + login loads once (the first entry, with any guide link).
        val orderedSources = distinctSources(sources).sortedWith(
            compareBy({ if (it.id in first) 0 else 1 }, { if (it.kind.equals("xtream", true)) 0 else if (it.kind == "addon") 2 else 1 }),
        )
        val sourceCount = orderedSources.size
        val lock = Any()
        // Per-source state, guarded by [lock].
        val results = arrayOfNulls<SourceResult>(sourceCount)
        val previews = arrayOfNulls<List<LiveChannel>>(sourceCount)
        val fractions = FloatArray(sourceCount)

        fun countsLocked(): Pair<Int, Int> {
            var ch = 0
            var mv = 0
            for (i in 0 until sourceCount) {
                val r = results[i]
                if (r != null) {
                    ch += r.channels.size
                    mv += r.movies.size
                } else {
                    ch += previews[i]?.size ?: 0
                }
            }
            return ch to mv
        }

        fun reportPlaylists(detail: String) {
            val (fraction, counts) = synchronized(lock) {
                (fractions.sum() / sourceCount.coerceAtLeast(1)) to countsLocked()
            }
            onProgress(
                IptvLoadProgress(
                    title = tr("Reading playlists"),
                    detail = detail,
                    sourceIndex = results.count { it != null },
                    sourceCount = sourceCount,
                    channels = counts.first,
                    movies = counts.second,
                    fraction = PLAYLIST_WEIGHT * fraction,
                ),
            )
        }

        // Publish everything usable so far: finished sources plus the quick
        // Xtream previews of sources still downloading their full playlist.
        fun channelsSoFar(): IptvGuide =
            synchronized(lock) {
                val ch = ArrayList<LiveChannel>()
                val mv = ArrayList<VodItem>()
                val errs = ArrayList<String>()
                for (i in 0 until sourceCount) {
                    val r = results[i]
                    if (r != null) {
                        ch += r.channels
                        mv += r.movies
                        errs += r.errors
                    } else {
                        previews[i]?.let { ch += it }
                    }
                }
                IptvGuide(
                    channels = ch.sortedWith(compareBy(LiveChannel::sourceName, LiveChannel::group, LiveChannel::number)),
                    programs = emptyMap(),
                    errors = errs,
                    movies = mv.sortedWith(compareBy(VodItem::sourceName, VodItem::group, VodItem::name)),
                )
            }

        fun publish() = onPlaylistsReady(channelsSoFar())

        reportPlaylists(if (orderedSources.isEmpty()) "No sources" else "${orderedSources.first().name} · 1/$sourceCount")

        coroutineScope {
            // Guides: start every URL known up front right away (an Xtream
            // server's xmltv.php, a source's own EPG link) instead of after all
            // playlists; URLs found inside playlists join as they appear.
            val guideGate = Semaphore(GUIDE_PARALLELISM)
            val guideJobs = LinkedHashMap<String, Deferred<Result<XmltvGuide>>>()
            fun startGuide(url: String) = synchronized(guideJobs) {
                guideJobs.getOrPut(url) {
                    async(Dispatchers.IO) {
                        guideGate.withPermit {
                            runCatching {
                                var parsed: XmltvGuide? = null
                                var lastError: IOException? = null
                                for ((turn, agent) in agentsFor(url).withIndex()) {
                                    try {
                                        val guide = open(url, agent).use { input -> XmltvGuideParser.parse(input, guideFromMs, guideUntilMs) }
                                        if (parsed == null || guide.programs.isNotEmpty()) parsed = guide
                                        if (guide.programs.isNotEmpty()) break
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        // A web page instead of a guide breaks off as well.
                                        lastError = e as? IOException ?: IOException(e.message ?: e.javaClass.simpleName)
                                        if (turn == 0) delay(900)
                                    }
                                }
                                parsed ?: throw (lastError ?: IOException("Guide download failed"))
                            }
                        }
                    }
                }
            }
            orderedSources.filterNot(reuse::keepsGuide).forEach { source ->
                if (source in reuse) foundGuides[sameSourceKey(source)]?.forEach { startGuide(it) }
                if (source.epgUrl.isNotBlank()) startGuide(source.epgUrl)
                if (source.kind == "xtream") runCatching { startGuide(xtreamUrl(source, "xmltv.php")) }
            }
            // Guides of their own (from a TV, through Live TV sync).
            if (sources.isNotEmpty()) {
                IptvGuideSourceStore.load().filter { it.enabled && it.url.isNotBlank() }.forEach { startGuide(it.url) }
            }

            // Xtream preview: the JSON live-stream list is a fraction of the
            // m3u_plus download (which also carries every movie and episode),
            // so show those channels while the full playlist is still coming.
            orderedSources.forEachIndexed { index, source ->
                if (source.kind != "xtream" || source in reuse) return@forEachIndexed
                launch(Dispatchers.IO) {
                    val preview = runCatching { xtreamLivePreview(source) }.getOrNull()
                    if (preview.isNullOrEmpty()) return@launch
                    val show = synchronized(lock) {
                        if (results[index] == null) {
                            previews[index] = preview
                            true
                        } else {
                            false
                        }
                    }
                    if (show) {
                        publish()
                        reportPlaylists("${source.name} · " + tr("channels are there, the rest follows"))
                    }
                }
            }

            // What is known already is there at once, also while another source is still being read.
            synchronized(lock) {
                orderedSources.forEachIndexed { index, source ->
                    if (source in reuse) {
                        results[index] = SourceResult(reuse.channels[source.id].orEmpty(), reuse.movies[source.id].orEmpty(), emptyList(), emptyList())
                        fractions[index] = 1f
                    }
                }
            }
            if (orderedSources.any { it in reuse }) publish()

            // Full playlists, a few sources at a time.
            val sourceGate = Semaphore(SOURCE_PARALLELISM)
            val addonGate = Semaphore(SOURCE_PARALLELISM)
            orderedSources.withIndex().filterNot { it.value in reuse }.map { (index, source) ->
                async(Dispatchers.IO) {
                    // Your own lists do not queue behind those of the add-ons.
                    (if (source.kind == "addon") addonGate else sourceGate).withPermit {
                        fun reading() = synchronized(lock) { IptvSourceState.Reading(previews[index]?.size ?: 0, (fractions[index] * 100).toInt().coerceIn(0, 100)) }
                        onState(source, reading())
                        val result = loadSource(
                            source,
                            index,
                            onPartial = { channels ->
                                // An add-on list is read page by page at a slow pace: show what is there.
                                synchronized(lock) { previews[index] = channels }
                                onState(source, reading())
                                publish()
                                reportPlaylists("${source.name} · ${index + 1}/$sourceCount")
                            },
                        ) { within ->
                            synchronized(lock) { fractions[index] = within }
                            onState(source, reading())
                            reportPlaylists("${source.name} · ${index + 1}/$sourceCount")
                        }
                        synchronized(lock) {
                            results[index] = result
                            previews[index] = null
                            fractions[index] = 1f
                        }
                        result.epgUrls.forEach { startGuide(it) }
                        onState(
                            source,
                            if (result.errors.isNotEmpty() && result.channels.isEmpty() && result.movies.isEmpty()) IptvSourceState.Failed(result.errors.first().removePrefix(source.name + ": "))
                            else IptvSourceState.Read(result.channels.size, result.movies.size, System.currentTimeMillis()),
                        )
                        if (result.errors.isEmpty() && (result.channels.isNotEmpty() || result.movies.isNotEmpty())) {
                            foundGuides[sameSourceKey(source)] = result.epgUrls
                            onSourceRead(source, result.channels, result.movies)
                        }
                        reportPlaylists("${source.name} · ${index + 1}/$sourceCount")
                        publish()
                    }
                }
            }.awaitAll()
            onAllPlaylistsRead(channelsSoFar())

            // Assemble the final guide.
            val channels = ArrayList<LiveChannel>()
            val movies = ArrayList<VodItem>()
            val errors = ArrayList<String>()
            results.forEach { r ->
                if (r != null) {
                    channels += r.channels
                    movies += r.movies
                    errors += r.errors
                }
            }
            val jobs = synchronized(guideJobs) { guideJobs.entries.toList() }
            val epgById = LinkedHashMap<String, List<EpgProgram>>()
            val idsByName = LinkedHashMap<String, String>()
            jobs.forEachIndexed { index, (_, job) ->
                onProgress(
                    IptvLoadProgress(
                        title = tr("Loading guide"),
                        detail = tr("TV guide {0} of {1}", index + 1, jobs.size),
                        sourceIndex = index,
                        sourceCount = jobs.size,
                        channels = channels.size,
                        movies = movies.size,
                        fraction = PLAYLIST_WEIGHT +
                            (1f - PLAYLIST_WEIGHT) * (index.toFloat() / jobs.size.coerceAtLeast(1)),
                    ),
                )
                job.await()
                    .onSuccess { guide ->
                        guide.programs.forEach { (id, programs) -> epgById[id] = programs }
                        idsByName.putAll(guide.idsByName)
                    }
                    .onFailure { e -> errors += "Guide ${index + 1}: ${safeError(e as? Exception ?: Exception(e))}" }
            }
            // A guide channel picked by hand beats automatic matching, and NONE means none at all.
            val assignments = IptvGuideAssignmentStore.load()
            // Our country guides fill in for channels the playlist's own guide does not cover.
            // Country guides the user chose to download. A failed download keeps the copy already on disk.
            IptvCountryGuideSync.sync(IptvSettingsStore.load().countryGuideCountries.toSet())?.let { errors += it }
            val countryGuide = IptvCountryGuide.load()
            var ownCount = 0
            var fallbackCount = 0
            var noneCount = 0
            val matchLines = StringBuilder()
            // Add-on channels can carry their own programmes (PenguPlay's guide list, by the day).
            val addonGuide = HashMap<String, List<EpgProgram>>()
            orderedSources.filter { it.kind == "addon" }.forEach { s ->
                val own = channels.filter { it.sourceId == s.id }
                if (!reuse.keepsGuide(s)) addonGuide += IptvAddonChannels.loadGuide(s, own)
            }
            val reused = orderedSources.filter(reuse::keepsGuide).mapTo(HashSet()) { it.id }
            val programs = channels.associate { channel ->
                // An unchanged source keeps the programmes it has.
                if (channel.sourceId in reused) {
                    reuse.programs[channel.key]?.takeIf { it.isNotEmpty() }?.let {
                        ownCount++
                        return@associate channel.key to it
                    }
                }
                val manual = assignments[channel.key]
                val id = when {
                    manual == IptvGuideAssignmentStore.NONE -> null
                    manual != null -> manual.takeIf { it in epgById }
                    else -> channel.tvgId?.takeIf { it in epgById }
                        ?: channel.tvgName?.lowercase(Locale.ROOT)?.let(idsByName::get)
                        ?: idsByName[channel.name.lowercase(Locale.ROOT)]
                }
                val own = id?.let(epgById::get).orEmpty()
                val fallback = if (manual == IptvGuideAssignmentStore.NONE || own.isNotEmpty()) {
                    emptyList()
                } else {
                    countryGuide.lookup(channel.tvgId, channel.tvgName, channel.name)
                }
                // An add-on channel with no guide shows its own name across the guide window, as the TV app does.
                val addonList = addonGuide[channel.key].orEmpty()
                    .ifEmpty { if (channel.addonItemId != null) listOf(EpgProgram(guideFromMs, guideUntilMs, channel.name)) else emptyList() }
                val result = own.ifEmpty { fallback.ifEmpty { addonList } }
                val status = when {
                    own.isNotEmpty() -> { ownCount++; "OWN     " }
                    fallback.isNotEmpty() -> { fallbackCount++; "COUNTRY " }
                    else -> { noneCount++; "NONE    " }
                }
                matchLines.append(status).append(channel.name)
                    .append("  [tvg-id=").append(channel.tvgId.orEmpty())
                    .append(" tvg-name=").append(channel.tvgName.orEmpty()).append("]\n")
                channel.key to result
            }
            // Written each load so you can see which channels got a guide and from where.
            runCatching {
                java.nio.file.Files.createDirectories(IptvSourceStore.dataDir())
                val report = java.nio.file.Files.createTempFile(IptvSourceStore.dataDir(), "guide-matches-", ".tmp")
                val header = "Channels: ${channels.size}  own guide: $ownCount  country data: $fallbackCount  no guide: $noneCount\n\n"
                java.nio.file.Files.writeString(report, header + matchLines.toString())
                java.nio.file.Files.move(
                    report,
                    IptvSourceStore.dataDir().resolve("country-guide-matches.txt"),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                )
            }
            onProgress(
                IptvLoadProgress(
                    title = tr("Ready"),
                    detail = tr("{0} channels", channels.size),
                    sourceIndex = sourceCount,
                    sourceCount = sourceCount,
                    channels = channels.size,
                    movies = movies.size,
                    fraction = 1f,
                ),
            )
            // Names per guide channel, so the guide picker can list real choices.
            val guideChannelNames = LinkedHashMap(reuse.guideChannelNames)
            idsByName.forEach { (name, id) ->
                if (id in epgById) guideChannelNames[id] = (guideChannelNames[id].orEmpty() + name).distinct()
            }
            IptvGuide(
                channels.sortedWith(compareBy(LiveChannel::sourceName, LiveChannel::group, LiveChannel::number)),
                programs,
                errors,
                movies.sortedWith(compareBy(VodItem::sourceName, VodItem::group, VodItem::name)),
                guideChannelNames,
            )
        }
    }

    /** Reads an addon catalog as channels. Streams are looked up when a channel is opened. Never throws. */
    private suspend fun loadAddonSource(
        source: IptvSource,
        onPartial: (List<LiveChannel>) -> Unit,
        onFraction: (Float) -> Unit,
    ): SourceResult {
        onFraction(0f)
        return try {
            val channels = IptvAddonChannels.load(source, onPartial, onFraction)
            onFraction(1f)
            SourceResult(
                channels,
                emptyList(),
                emptyList(),
                if (channels.isEmpty()) listOf("${source.name}: " + tr("The add-on has no channels right now.")) else emptyList(),
            )
        } catch (e: Exception) {
            com.nuvio.app.features.youtube.OneTubeDebugLog.line("iptv-addon [${source.name}] FAILED: ${safeError(e)}")
            SourceResult(emptyList(), emptyList(), emptyList(), listOf("${source.name}: ${safeError(e)}"))
        }
    }

    /** Reads one source's full playlist (with one retry). Never throws. */
    private suspend fun loadSource(
        source: IptvSource,
        sourceIndex: Int,
        onPartial: (List<LiveChannel>) -> Unit,
        onFraction: (Float) -> Unit,
    ): SourceResult {
        if (source.kind == "addon") return loadAddonSource(source, onPartial, onFraction)
        if (source.kind == "stalker") {
            onFraction(0f)
            return try {
                val channels = IptvStalker.load(source)
                onFraction(1f)
                SourceResult(channels, emptyList(), emptyList(), if (channels.isEmpty()) listOf("${source.name}: the portal has no channels for this MAC address.") else emptyList())
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                SourceResult(emptyList(), emptyList(), emptyList(), listOf("${source.name}: ${safeError(e)}"))
            }
        }
        val playlistUrl = try {
            if (source.kind == "xtream") xtreamUrl(source, "get.php", "type=m3u_plus&output=ts") else source.url
        } catch (e: Exception) {
            return SourceResult(emptyList(), emptyList(), emptyList(), listOf("${source.name}: ${safeError(e)}"))
        }
        var lastError: Exception? = null
        // First as ourselves, then once more as the players a server may know.
        val agents = agentsFor(playlistUrl)
        for ((turn, agent) in agents.withIndex()) for (attempt in 0..1) {
            try {
                var totalBytes = 0L
                var lastEmit = 0L
                val sourceMovies = ArrayList<VodItem>()
                // Counted per source. A shared counter made the truncation depend on which
                // playlist happened to finish first.
                var vodBudget = MAX_VOD_ITEMS
                val beginning = java.io.ByteArrayOutputStream()
                val playlist = open(playlistUrl, agent, onLength = { totalBytes = it }).use { all ->
                    val raw = object : FilterInputStream(all) {
                        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = super.read(buffer, offset, length).also { n -> if (n > 0 && beginning.size() < 8_192) beginning.write(buffer, offset, n.coerceAtMost(8_192 - beginning.size())) }
                    }
                    val input = CountingInputStream(raw) { read ->
                        val nowMs = System.currentTimeMillis()
                        val finished = totalBytes > 0 && read >= totalBytes
                        if (!finished && nowMs - lastEmit < EMIT_INTERVAL_MS) return@CountingInputStream
                        lastEmit = nowMs
                        onFraction(if (totalBytes > 0) (read.toFloat() / totalBytes).coerceIn(0f, 0.99f) else 0f)
                    }
                    input.reader(Charsets.UTF_8).buffered(256 * 1024).use { reader ->
                        M3uParser.parse(reader, { url -> isVodEntry(url) }) { entry ->
                            if (vodBudget-- > 0) {
                                val number = sourceMovies.size + 1
                                sourceMovies += VodItem(
                                    key = source.id + ":" + stableId("vod|${entry.url}|$number"),
                                    sourceId = source.id,
                                    sourceName = source.name,
                                    name = entry.name,
                                    logo = entry.logo,
                                    group = entry.group?.ifBlank { null } ?: "On demand",
                                    number = number,
                                    url = entry.url,
                                    headers = if (agent != OWN_AGENT && entry.headers.keys.none { it.equals("User-Agent", true) }) entry.headers + ("User-Agent" to agent) else entry.headers,
                                    drm = entry.drm,
                                    durationSeconds = entry.durationSeconds,
                                    // An M3U has no category ids: the group title is the id, as on the TV.
                                    categoryId = entry.group?.trim().orEmpty(),
                                    year = yearInName(entry.name),
                                )
                            }
                        }
                    }
                }
                val errors = ArrayList<String>()
                val channels = playlist.entries.mapIndexed { index, entry ->
                    LiveChannel(
                        // Same key scheme as before, so favourites/recordings stay attached.
                        key = source.id + ":" + stableId("${entry.tvgId}|${entry.url}|$index"),
                        sourceId = source.id,
                        sourceName = source.name,
                        name = entry.name,
                        tvgId = entry.tvgId,
                        tvgName = entry.tvgName,
                        logo = entry.logo,
                        group = entry.group?.ifBlank { null } ?: "Other",
                        number = entry.chno ?: index + 1,
                        url = entry.url,
                        headers = if (agent != OWN_AGENT && entry.headers.keys.none { it.equals("User-Agent", true) }) entry.headers + ("User-Agent" to agent) else entry.headers,
                        catchup = entry.catchup,
                        drm = entry.drm,
                    )
                }
                val login = if (channels.isEmpty() && sourceMovies.isEmpty()) loginIn(source) else null
                if (login != null && turn == agents.lastIndex) {
                    // The link holds a login: the server's other way to hand out the same channels.
                    val apiChannels = runCatching { xtreamApiChannels(login) }.getOrNull()
                    if (!apiChannels.isNullOrEmpty()) return SourceResult(apiChannels, xtreamVod(login, emptyList()), playlist.epgUrls.toList(), emptyList())
                }
                if (channels.isEmpty() && source.kind.equals("xtream", true)) {
                    val apiChannels = runCatching { xtreamApiChannels(source) }.getOrNull()
                    if (!apiChannels.isNullOrEmpty()) {
                        val apiMovies = xtreamVod(source, sourceMovies)
                        return SourceResult(apiChannels, apiMovies, playlist.epgUrls.toList(), emptyList())
                    }
                }
                if (channels.isEmpty() && sourceMovies.isEmpty()) {
                    if (turn < agents.lastIndex) break
                    errors += "${source.name}: " + tr("The server sends a web page instead of a list. Is the login still valid, and is it the address of the list itself?") +
                        pageTitle(beginning.toString(Charsets.UTF_8))?.let { " " + tr("The page is called {0}.", it) }.orEmpty()
                }
                if (errors.isEmpty()) worked[serverOf(playlistUrl)] = agent
                return SourceResult(channels, xtreamVod(source, sourceMovies), playlist.epgUrls.toList(), errors)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                lastError = e
                if (attempt == 0 && e is IOException) delay(900) else break
            }
        }
        val login = if (source.kind.equals("xtream", true)) source else loginIn(source)
        if (login != null) {
            val apiChannels = runCatching { xtreamApiChannels(login) }.getOrNull()
            if (!apiChannels.isNullOrEmpty()) {
                return SourceResult(apiChannels, xtreamVod(login, emptyList()), emptyList(), emptyList())
            }
        }
        return SourceResult(
            emptyList(),
            emptyList(),
            emptyList(),
            listOf("${source.name}: ${safeError(lastError ?: IOException("Playlist download failed"))}"),
        )
    }

    /** What the page that came instead of a list calls itself: an old blog there says more than any guess. */
    internal fun pageTitle(text: String): String? = Regex("<title[^>]*>([^<]{1,200})", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)?.replace(Regex("\\s+"), " ")?.trim()?.take(70)?.ifBlank { null }

    /** "…/get.php?username=…&password=…" as the login it is; null for any other link. */
    internal fun loginIn(source: IptvSource): IptvSource? {
        if (source.kind != "m3u") return null
        val uri = runCatching { URI.create(source.url.trim()) }.getOrNull()?.takeIf { it.path.orEmpty().endsWith("/get.php") } ?: return null
        val values = uri.rawQuery.orEmpty().split('&').associate { it.substringBefore('=') to runCatching { java.net.URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }.getOrDefault("") }
        val user = values["username"]?.ifBlank { null } ?: return null
        val password = values["password"]?.ifBlank { null } ?: return null
        return source.copy(kind = "xtream", url = source.url.trim().substringBefore("/get.php"), username = user, password = password)
    }

    /**
     * Xtream's own JSON API: live streams + their categories. Much smaller and
     * faster than get.php's m3u_plus. Used only as a preview until the full
     * playlist arrives, so its keys are separate from the real channel keys.
     */
    private fun xtreamLivePreview(source: IptvSource): List<LiveChannel> {
        fun fetch(action: String): kotlinx.serialization.json.JsonArray? = open(xtreamUrl(source, "player_api.php", "action=$action"))
            .use { input -> input.reader(Charsets.UTF_8).readText() }
            .let { text -> runCatching { kotlinx.serialization.json.Json.parseToJsonElement(text) }.getOrNull() }
            as? kotlinx.serialization.json.JsonArray

        fun kotlinx.serialization.json.JsonElement.str(key: String): String? =
            ((this as? kotlinx.serialization.json.JsonObject)?.get(key) as? kotlinx.serialization.json.JsonPrimitive)
                ?.content?.takeIf { it.isNotBlank() && it != "null" }

        val categories = fetch("get_live_categories").orEmpty()
            .mapNotNull { c -> c.str("category_id")?.let { id -> id to (c.str("category_name") ?: "Other") } }
            .toMap()
        val streams = fetch("get_live_streams") ?: return emptyList()
        val base = source.url.trim().trimEnd('/')
        fun encoded(value: String) = URLEncoder.encode(value, StandardCharsets.UTF_8)
        return streams.mapIndexedNotNull { index, s ->
            val id = s.str("stream_id") ?: return@mapIndexedNotNull null
            val url = "$base/live/${encoded(source.username)}/${encoded(source.password)}/$id.ts"
            LiveChannel(
                key = source.id + ":preview:" + stableId("$url|$index"),
                sourceId = source.id,
                sourceName = source.name,
                name = s.str("name") ?: "Channel $id",
                tvgId = s.str("epg_channel_id"),
                tvgName = null,
                logo = s.str("stream_icon"),
                group = s.str("category_id")?.let(categories::get) ?: "Other",
                number = s.str("num")?.toIntOrNull() ?: index + 1,
                url = url,
                headers = emptyMap(),
                catchup = null,
                drm = null,
            )
        }
    }

    /**
     * Loads live channels through Xtream's player_api.php. Some providers block the one-shot
     * get.php playlist (this one answers HTTP 884), while the API stays available; TiviMate and
     * the TV app use the API for the same reason. Keys are stable across loads.
     */
    private fun xtreamApiChannels(source: IptvSource): List<LiveChannel> {
        fun element(text: String) = runCatching {
            kotlinx.serialization.json.Json.parseToJsonElement(text)
        }.getOrNull()

        fun fetchObject(url: String) =
            open(url).use { it.reader(Charsets.UTF_8).readText() }.let(::element)
                as? kotlinx.serialization.json.JsonObject

        fun fetchArray(action: String) = open(xtreamUrl(source, "player_api.php", "action=$action"))
            .use { it.reader(Charsets.UTF_8).readText() }
            .let(::element) as? kotlinx.serialization.json.JsonArray

        fun kotlinx.serialization.json.JsonElement.str(key: String): String? =
            ((this as? kotlinx.serialization.json.JsonObject)?.get(key) as? kotlinx.serialization.json.JsonPrimitive)
                ?.content?.takeIf { it.isNotBlank() && it != "null" }

        val base = source.url.trim().trimEnd('/')
        require(base.startsWith("http://") || base.startsWith("https://")) { "Xtream server must be HTTP(S)" }
        fun encoded(value: String) = URLEncoder.encode(value, StandardCharsets.UTF_8)
        val api = "$base/player_api.php?username=${encoded(source.username)}&password=${encoded(source.password)}"
        val account = fetchObject(api) ?: error("Not an Xtream API response")
        val user = account["user_info"] as? kotlinx.serialization.json.JsonObject
        if (user?.get("auth")?.jsonPrimitive?.content == "0") {
            error("Login failed: check the username and password")
        }
        val status = user?.get("status")?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
        if (status != null && !status.equals("Active", ignoreCase = true)) error("Account $status")
        val allowed = (user?.get("allowed_output_formats") as? kotlinx.serialization.json.JsonArray)
            ?.mapNotNull { it.jsonPrimitive.content?.lowercase() }
            ?.toSet()
            .orEmpty()
        val extension = if (allowed.isNotEmpty() && "ts" !in allowed && "m3u8" in allowed) "m3u8" else "ts"

        val categories = fetchArray("get_live_categories").orEmpty()
            .mapNotNull { c -> c.str("category_id")?.let { id -> id to (c.str("category_name") ?: "Other") } }
            .toMap()
        val streams = fetchArray("get_live_streams") ?: error("The Xtream API returned no live streams")
        // Some servers list a channel once for every group it is in; two rows of one name would end the app.
        val times = HashMap<String, Int>()
        return streams.mapIndexedNotNull { index, s ->
            val id = s.str("stream_id") ?: return@mapIndexedNotNull null
            val time = times.merge(id, 1, Int::plus)!!
            val archiveDays = s.str("tv_archive_duration")?.toIntOrNull()?.takeIf { it > 0 }
            val catchup = if (s.str("tv_archive") == "1" && archiveDays != null) {
                CatchupInfo(type = "xtream", source = null, days = archiveDays)
            } else {
                null
            }
            LiveChannel(
                key = source.id + ":xtream:" + stableId(if (time == 1) "xtream|$id" else "xtream|$id|$time"),
                sourceId = source.id,
                sourceName = source.name,
                name = s.str("name") ?: "Channel $id",
                tvgId = s.str("epg_channel_id"),
                tvgName = null,
                logo = s.str("stream_icon"),
                group = s.str("category_id")?.let(categories::get) ?: "Other",
                number = s.str("num")?.toIntOrNull() ?: index + 1,
                url = "$base/live/${encoded(source.username)}/${encoded(source.password)}/$id.$extension",
                headers = emptyMap(),
                catchup = catchup,
                drm = null,
            )
        }
    }

    /**
     * Combines the Xtream VOD catalogues with whatever the M3U playlist supplied, and files
     * playlist episodes under their show.
     *
     * The API is authoritative: it returns movies and series in full, where the m3u_plus export is
     * partial and usually omits series entirely. Playlist entries are only kept for titles the API
     * did not return, so the same film does not appear twice.
     */
    private fun xtreamVod(source: IptvSource, fromPlaylist: List<VodItem>): List<VodItem> {
        val shown = IptvSettingsStore.load().vodShown
        // Not wanted: nothing is asked for and nothing is kept, so the channels are there sooner.
        if (shown == false || shown == null && source.kind.equals("xtream", true)) return emptyList()
        // Only Xtream logins have a JSON API; a plain M3U link still needs its episodes grouped.
        if (!source.kind.equals("xtream", true)) return IptvVodSplit.split(fromPlaylist)
        val formats = runCatching { xtreamOutputFormats(source) }.getOrDefault(emptyList())
        return xtreamVod(source, fromPlaylist, formats)
    }

    private fun xtreamVod(
        source: IptvSource,
        fromPlaylist: List<VodItem>,
        formats: List<String>,
    ): List<VodItem> {
        val movies = runCatching { IptvXtreamVod.load(source, VodKind.MOVIE, formats, ::open) }.getOrNull()
        val series = runCatching { IptvXtreamVod.load(source, VodKind.SERIES, formats, ::open) }.getOrNull()
        if (movies == null && series == null) return IptvVodSplit.split(fromPlaylist)

        val merged = ArrayList<VodItem>((movies?.size ?: 0) + (series?.size ?: 0) + fromPlaylist.size)
        merged += movies.orEmpty()
        val apiSeries = series.orEmpty()
        merged += apiSeries
        if (fromPlaylist.isNotEmpty()) {
            // A show the API already lists must not be added again from its playlist episodes.
            val knownMovies = movies.orEmpty().mapTo(HashSet()) { vodKey(it.name) }
            val knownShows = apiSeries.mapTo(HashSet()) { vodKey(it.name) }
            val grouped = IptvVodSplit.split(fromPlaylist)
            merged += grouped.filter { item ->
                when (item.kind) {
                    VodKind.MOVIE -> vodKey(item.name) !in knownMovies
                    VodKind.SERIES -> vodKey(item.name) !in knownShows
                }
            }
        }
        return IptvXtreamVod.trimEpisodeCache(merged)
    }

    /** Titles compare without case or punctuation, the way providers vary them between endpoints. */
    private fun vodKey(name: String): String =
        name.lowercase().filter { it.isLetterOrDigit() }

    /** `user_info.allowed_output_formats`, used to pick a container the account can actually play. */
    private fun xtreamOutputFormats(source: IptvSource): List<String> {
        val text = open(xtreamUrl(source, "player_api.php")).use {
            it.reader(Charsets.UTF_8).readText()
        }
        val root = kotlinx.serialization.json.Json
            .parseToJsonElement(text) as? kotlinx.serialization.json.JsonObject ?: return emptyList()
        val user = root["user_info"] as? kotlinx.serialization.json.JsonObject ?: return emptyList()
        val allowed = user["allowed_output_formats"] as? kotlinx.serialization.json.JsonArray
            ?: return emptyList()
        return allowed.mapNotNull { it.jsonPrimitive.content?.lowercase() }
    }

    /**
     * Episodes of one series, through Xtream's `get_series_info`. Blank for anything that is not a
     * series or that has already been fetched.
     */
    fun loadSeriesEpisodes(source: IptvSource, seriesId: String): List<VodEpisode> {
        if (seriesId.isBlank()) return emptyList()
        val formats = runCatching { xtreamOutputFormats(source) }.getOrDefault(emptyList())
        return runCatching { IptvXtreamVod.episodes(source, seriesId, formats, ::open) }
            .getOrDefault(emptyList())
    }

    /** [base] with what `get_series_info` reports about the series, filled in. Never throws. */
    fun loadSeriesDetails(source: IptvSource, seriesId: String, base: VodItem): VodItem {
        if (seriesId.isBlank()) return base
        return runCatching { IptvXtreamVod.seriesDetails(source, seriesId, base, ::open) }
            .getOrDefault(base)
    }

    /** From http to https at the same server: the same one, only safer. */
    internal fun sameServerSecured(from: URI, to: URI): Boolean =
        from.scheme.equals("http", true) && to.scheme.equals("https", true) && from.host.equals(to.host, true) && from.port in setOf(-1, 80) && to.port in setOf(-1, 443)

    private fun open(rawUrl: String, agent: String = OWN_AGENT, onLength: (Long) -> Unit = {}): InputStream {
        val (address, login) = splitLogin(rawUrl.trim())
        val uri = URI.create(address)
        require(uri.scheme?.lowercase() in setOf("http", "https", "file")) { "Use an HTTP(S) or file URL" }
        if (uri.scheme.equals("file", ignoreCase = true)) {
            runCatching { Files.size(Path.of(uri)) }.getOrNull()?.let(onLength)
            val input = BufferedInputStream(uri.toURL().openStream())
            return if (uri.path?.endsWith(".gz", ignoreCase = true) == true) GZIPInputStream(input) else input
        }

        var current = uri
        val visited = LinkedHashSet<String>()
        val cookies = LinkedHashMap<String, String>()
        for (hop in 0..MAX_REDIRECTS) {
            if (!visited.add(current.toString() + cookies)) error("Redirect loop")
            val connection = current.toURL().openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = false
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            // Java asks for a web page first if nothing is said, and some servers then send exactly that.
            connection.setRequestProperty("Accept", "*/*")
            if (agent != KODI_AGENT) connection.setRequestProperty("Accept-Encoding", "gzip")
            connection.setRequestProperty("User-Agent", agent)
            if (cookies.isNotEmpty() && current.host.equals(uri.host, ignoreCase = true)) connection.setRequestProperty("Cookie", cookies.entries.joinToString("; ") { "${it.key}=${it.value}" })
            // The login goes to the server it was written for and to nobody it sends us on to.
            if (login != null && (current.authority == uri.authority && current.scheme == uri.scheme || sameServerSecured(uri, current))) connection.setRequestProperty("Authorization", login)
            val status = connection.responseCode
            if (status in 300..399) {
                val location = connection.getHeaderField("Location")
                connection.headerFields.filterKeys { it.equals("Set-Cookie", ignoreCase = true) }.values.flatten().forEach { line ->
                    line.substringBefore(';').split('=', limit = 2).takeIf { it.size == 2 }?.let { cookies[it[0].trim()] = it[1].trim() }
                }
                connection.disconnect()
                if (location.isNullOrBlank()) error("HTTP $status without a Location header")
                current = runCatching { current.resolve(location.trim()) }
                    .getOrElse { error("HTTP $status with an invalid Location header") }
                require(current.scheme?.lowercase() in setOf("http", "https")) {
                    "Redirected to an unsupported URL"
                }
                continue
            }
            if (status !in 200..299) {
                connection.disconnect()
                error("HTTP $status")
            }
            connection.contentLengthLong.takeIf { it > 0 }?.let(onLength)
            val input = BufferedInputStream(connection.getInputStream())
            val gzip = current.path?.endsWith(".gz", ignoreCase = true) == true ||
                connection.contentEncoding.equals("gzip", true)
            return if (gzip) GZIPInputStream(input) else input
        }
        error("Too many redirects")
    }

    private class CountingInputStream(
        input: InputStream,
        private val onBytes: (Long) -> Unit,
    ) : FilterInputStream(input) {
        private var read = 0L

        override fun read(): Int {
            val value = super.read()
            if (value >= 0) {
                read += 1
                onBytes(read)
            }
            return value
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val count = super.read(buffer, offset, length)
            if (count > 0) {
                read += count
                onBytes(read)
            }
            return count
        }
    }

    private fun xtreamUrl(source: IptvSource, endpoint: String, extra: String = ""): String {
        val base = source.url.trim().trimEnd('/')
        require(base.startsWith("http://") || base.startsWith("https://")) { "Xtream server must be HTTP(S)" }
        fun encoded(value: String) = URLEncoder.encode(value, StandardCharsets.UTF_8)
        val query = "username=${encoded(source.username)}&password=${encoded(source.password)}"
        return "$base/$endpoint?$query${if (extra.isEmpty()) "" else "&$extra"}"
    }

    private val digest = ThreadLocal.withInitial { MessageDigest.getInstance("SHA-256") }
    private val hexDigits = "0123456789abcdef".toCharArray()

    /** First 8 bytes of SHA-256 as hex; same output as before, without a new digest per entry. */
    /** One entry per playlist address + login, keeping the first and any guide link from the others. */
    internal fun distinctSources(sources: List<IptvSource>): List<IptvSource> {
        val groups = LinkedHashMap<String, MutableList<IptvSource>>()
        sources.forEach { groups.getOrPut(sameSourceKey(it)) { ArrayList() } += it }
        return groups.values.map { same ->
            val first = same.first()
            if (first.epgUrl.isNotBlank()) first
            else first.copy(epgUrl = same.firstOrNull { it.epgUrl.isNotBlank() }?.epgUrl.orEmpty())
        }
    }

    /**
     * Sources that would download the same playlist. An add-on list is the same list by its address,
     * catalog id and type (as the TV and phone match it), never by its id: one saved under an older
     * "addon|<url>|<catalog>" id and one under the shared "addon_<hash>" id are the same list.
     */
    internal fun sameSourceKey(s: IptvSource): String =
        if (s.kind == "addon") {
            // Address (without /manifest.json, no trailing slash, "?…" kept), lower-case type, catalog id.
            listOf("addon", IptvAddonChannels.addonBaseUrl(s.url), IptvAddonChannels.liveType(s.catalogType), s.catalogId)
                .joinToString("\u0001")
        } else {
            listOf(
                s.kind.lowercase(),
                s.url.trim().trimEnd('/').lowercase(),
                s.username.trim(),
                s.password,
                s.catalogId,
                "",
            ).joinToString("\u0001")
        }

    internal fun stableId(value: String): String {
        val bytes = digest.get().digest(value.toByteArray(StandardCharsets.UTF_8))
        val out = CharArray(16)
        for (i in 0 until 8) {
            val b = bytes[i].toInt() and 0xff
            out[i * 2] = hexDigits[b ushr 4]
            out[i * 2 + 1] = hexDigits[b and 0x0f]
        }
        return String(out)
    }

    /** What a server means by its number. */
    private fun refusal(code: Int): String = when (code) {
        401, 403 -> tr("The server refuses the login. Expired, blocked or mistyped?")
        404 -> tr("The server no longer knows this list.")
        429, 458 -> tr("Too many connections at once. Try again in a few minutes.")
        in 500..599 -> tr("The server has a problem of its own. Try again later.")
        else -> tr("The server refuses ({0}).", code)
    }

    private fun safeError(error: Exception): String = when {
        error is SocketTimeoutException -> tr("The server did not answer in time.")
        error is UnknownHostException -> tr("This address does not exist. Is it written correctly, and is the internet on?")
        error.message?.matches(Regex("HTTP [0-9]{3}")) == true -> refusal(error.message!!.takeLast(3).toInt())
        error is IllegalArgumentException -> tr("The address is not written correctly.")
        error is IOException -> tr("The connection broke off.")
        else -> error.javaClass.simpleName
    }
}
