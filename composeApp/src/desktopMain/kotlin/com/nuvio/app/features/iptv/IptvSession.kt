package com.nuvio.app.features.iptv

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Process-wide Live TV data, so leaving the section and coming back does not
 * reload the playlist and guide. Refreshes only when stale, on demand, or after
 * the sources change.
 *
 * The load runs in a session-owned scope, not the screen's: leaving Live TV
 * while a playlist is loading no longer cancels it (which used to leave
 * [loading] stuck and force a reload next time).
 */
internal object IptvSession {
    private const val DAY_MS = 86_400_000L
    private const val HOUR_MS = 3_600_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    var guide by mutableStateOf(IptvGuide())
        private set
    var loading by mutableStateOf(false)
        private set
    var progress by mutableStateOf<IptvLoadProgress?>(null)
        private set
    /** The load in progress was asked for, so its progress is shown. One that runs by itself stays quiet. */
    var askedFor by mutableStateOf(false)
        private set
    var lastLoadedAt by mutableStateOf(0L)
        private set
    var loadCount by mutableStateOf(0)
        private set

    private var guideWindowKey: String? = null
    /** Bumped when the sources change; a load that started before that reloads when it ends. */
    @Volatile private var sourcesVersion = 0
    /** Bumped when the guides change: what was saved before that is no longer right for any source. */
    @Volatile private var guidesVersion = 0
    /** What the shown guide was loaded from, once it is complete: source id -> what that source reads. */
    private var loadedFrom: Map<String, String> = emptyMap()
    /** The last complete load, kept over a change of sources so unchanged add-on lists are not read again. */
    private var carried: Carried? = null

    /** What the load in progress reads, and what is left of it when sources are removed meanwhile (null: all). */
    @Volatile private var readingFrom: Map<String, String> = emptyMap()
    @Volatile private var leftOver: Map<String, String>? = null
    private val saving = Mutex()
    /** What the load in progress has read to the end: source id to its channels and its films. */
    private val finished = java.util.concurrent.ConcurrentHashMap<String, Pair<List<LiveChannel>, List<VodItem>>>()
    private var readingWindow: String? = null

    /** What is going on with each source: being read, done or failed. */
    val states = androidx.compose.runtime.mutableStateMapOf<String, IptvSourceState>()

    /** The sources being read right now, for the sign beside them. */
    var loadingSources by mutableStateOf<Set<String>>(emptySet())
        private set

    private class Carried(
        val guide: IptvGuide,
        val from: Map<String, String>,
        val loadedAt: Long,
        val windowKey: String?,
        /** Sources whose list is right but whose guide is not: the guides changed, or they were not read yet. */
        val guideAgain: Set<String> = emptySet(),
        /** Somebody asked for other sources only: these stay as they are, however old or empty they are. */
        val stays: Boolean = false,
    )

    /** The same list added twice is read once, so only the entry that is read counts. */
    private fun keysOf(sources: List<IptvSource>) = IptvLoader.distinctSources(sources).associate { it.id to sourceKey(it) }

    internal fun sourceKey(source: IptvSource) = IptvLoader.sameSourceKey(source) + "\u0001" + source.epgUrl.trim()

    private fun reusable(sources: List<IptvSource>, window: GuideWindow): IptvReuse {
        val old = carried ?: return IptvReuse()
        if (old.windowKey != window.key) return IptvReuse()
        val maxAge = settingsMaxAgeMs()
        if (!old.stays && System.currentTimeMillis() - old.loadedAt > maxAge) return IptvReuse()
        val same = IptvLoader.distinctSources(sources)
            .filter { old.from[it.id] == sourceKey(it) && (it.id !in old.guideAgain || it.kind == "addon" || IptvLoader.knowsGuides(it)) }
        val names = same.associate { it.id to it.name }
        val channels = old.guide.channels.filter { it.sourceId in names }
            .map { if (it.sourceName == names[it.sourceId]) it else it.copy(sourceName = names.getValue(it.sourceId)) }
            .groupBy { it.sourceId }
        val movies = old.guide.movies.filter { it.sourceId in names }
            .map { if (it.sourceName == names[it.sourceId]) it else it.copy(sourceName = names.getValue(it.sourceId)) }
            .groupBy { it.sourceId }
        return IptvReuse(if (old.stays) names.keys.associateWith { emptyList<LiveChannel>() } + channels else channels, old.guide.programs, movies, old.guide.guideChannelNames, old.guideAgain)
    }

    /** The load in progress, so a change of sources can stop it. */
    private var loadJob: Job? = null

    val hasData: Boolean get() = lastLoadedAt > 0L

    /**
     * Settings → Update channels and guide, for every screen that loads Live TV data (Home and
     * Sports too, not only Live TV). "Only when I ask" (0) never refreshes by age.
     */
    private fun settingsMaxAgeMs(): Long {
        val hours = IptvSettingsStore.load().playlistRefreshHours
        return if (hours <= 0) Long.MAX_VALUE else hours * HOUR_MS
    }

    fun isStale(maxAgeMs: Long = settingsMaxAgeMs()): Boolean =
        !hasData || System.currentTimeMillis() - lastLoadedAt > maxAgeMs

    private var quietUntil = 0L

    /** Loads only when there is no data yet or it is older than [maxAgeMs]. */
    fun ensureLoaded(
        allSources: List<IptvSource>,
        maxAgeMs: Long = settingsMaxAgeMs(),
    ) {
        // Turned-off add-on lists are kept but never loaded, on any screen.
        val sources = allSources.filter { it.enabled }
        if (sources.isEmpty()) {
            clear()
            return
        }
        if (loading) return
        val window = guideWindow()
        if (hasData) {
            if (System.currentTimeMillis() < quietUntil) return
            if (guideWindowKey != window.key || isStale(maxAgeMs)) refresh(sources, byUser = false)
            return
        }
        loading = true
        askedFor = false
        loadJob = scope.launch {
            // After a change of sources the unchanged ones are still here, there is nothing to look up.
            val cached = if (carried != null) null else IptvGuideCache.load(sources, window.key)
            val keys = keysOf(sources)
            val whole = cached != null && cached.valid.containsAll(keys.keys)
            if (cached != null) {
                val same = keys.filterKeys { it in cached.valid }
                guide = if (whole) cached.guide else cached.guide.only(sources.filter { it.id in same }.associate { it.id to it.name })
                lastLoadedAt = cached.savedAtMs
                guideWindowKey = window.key
                loadedFrom = if (cached.complete) same else emptyMap()
                // Only what is new has to be read.
                if (!whole && cached.complete) carried = Carried(guide, same, cached.savedAtMs, window.key, guideAgain = emptySet())
                loadCount += 1
            }
            if (cached == null || !whole || !cached.complete || isStale(maxAgeMs)) {
                loadNetwork(sources, window)
            } else {
                loading = false
                progress = null
            }
        }
    }

    fun refresh(allSources: List<IptvSource>, byUser: Boolean = true) {
        // Turned-off add-on lists are kept but never loaded, on any screen.
        val sources = allSources.filter { it.enabled }
        if (sources.isEmpty()) {
            clear()
            return
        }
        if (loading) {
            if (byUser) askedFor = true
            return
        }
        val window = guideWindow()
        loading = true
        askedFor = byUser
        loadJob = scope.launch {
            loadNetwork(sources, window)
        }
    }

    /** Reads these sources again; the others stay as they are. */
    fun refreshSources(allSources: List<IptvSource>, ids: Set<String>) {
        val sources = allSources.filter { it.enabled }
        if (loading || sources.none { it.id in ids }) return
        val window = guideWindow()
        loading = true
        askedFor = true
        loadJob = scope.launch {
            val others = sources.filter { it.id !in ids }
            carried = Carried(guide, keysOf(others), lastLoadedAt, window.key, stays = true)
            loadNetwork(sources, window)
        }
    }

    private suspend fun loadNetwork(sources: List<IptvSource>, window: GuideWindow) {
        val startedAt = sourcesVersion
        val guidesAt = guidesVersion
        leftOver = null
        readingFrom = keysOf(sources)
        readingWindow = window.key
        finished.clear()
        fun left() = leftOver?.let { kept -> sources.filter { it.id in kept } } ?: sources
        try {
            progress = null
            val previous = guide
            val reuse = reusable(sources, window)
            val partly = sources.any { it in reuse }
            val oldest = if (partly) carried?.loadedAt else null
            loadingSources = sources.filterNot { it in reuse }.mapTo(HashSet()) { it.id }
            states.keys.removeAll(loadingSources)
            val everything = IptvLoader.load(
                sources,
                onState = { source, state -> if (sourcesVersion == startedAt && states[source.id] != state) states[source.id] = state },
                onProgress = { if (sourcesVersion == startedAt) progress = it },
                onPlaylistsReady = { partial ->
                    // A load that started before the sources changed (an account switch) must not show its list.
                    // While a list is already on screen it stays there, with its programmes, until the new one is done.
                    // With only some sources to read, theirs join the list as soon as they are there.
                    if (sourcesVersion == startedAt &&
                        (previous.channels.isEmpty() || (partly && partial.channels.size >= previous.channels.size))
                    ) {
                        val shown = if (partly) {
                            partial.copy(programs = reuse.programs, guideChannelNames = reuse.guideChannelNames)
                        } else {
                            partial
                        }
                        guide = leftOver?.let { shown.only(it) } ?: shown
                        loadCount += 1
                    }
                },
                onAllPlaylistsRead = { channelsOnly ->
                    // The guide can take minutes more. Keep the channels now, so closing the app
                    // meanwhile does not mean reading every source again before anything shows.
                    if (sourcesVersion == startedAt && (previous.channels.isEmpty() || partly) && channelsOnly.channels.isNotEmpty()) {
                        val kept = leftOver?.let { channelsOnly.only(it) } ?: channelsOnly
                        saving.withLock { IptvGuideCache.save(left(), window.key, kept, complete = false) }
                        // The guides changed during the save: this list belongs to the old ones.
                        if (guidesVersion != guidesAt) IptvGuideCache.clear()
                    }
                },
                onSourceRead = { source, channels, movies -> if (sourcesVersion == startedAt) finished[source.id] = channels to movies },
                reuse = reuse,
                guideFromMs = window.fromMs,
                guideUntilMs = window.untilMs,
                first = IptvFavoriteLists.sourceIds(),
            )
            // The sources changed while this was loading: these channels belong to the old sources.
            if (sourcesVersion != startedAt) return
            // Removed while this was loading: theirs go, the others did not have to be read again.
            val kept = left()
            // Only sources with the same address as before: a changed one must not bring its old channels back.
            val same = keysOf(kept).filter { (id, key) -> loadedFrom[id] == key }.keys
            val loaded = (leftOver?.let { everything.only(it) } ?: everything).withSilentSourcesFrom(previous, same)
            // The data is as old as its oldest part, so "update every x hours" still holds.
            val loadedAt = oldest?.takeIf { it > 0L } ?: System.currentTimeMillis()
            val keepPrevious = previous.channels.isNotEmpty() &&
                loaded.errors.isNotEmpty() &&
                loaded.channels.size < guide.channels.size
            if (keepPrevious) {
                // A source failed or returned fewer channels: keep the usable
                // cached list and surface the error instead of replacing it.
                guide = guide.copy(errors = loaded.errors)
                carried = null
                // One source that never answers must not have all the others read again every time the page is opened.
                quietUntil = System.currentTimeMillis() + 30 * 60_000L
                if (loadedFrom.isNotEmpty() && lastLoadedAt == 0L) lastLoadedAt = loadedAt
            } else {
                guide = loaded
                if (loaded.channels.isNotEmpty()) {
                    lastLoadedAt = loadedAt
                    guideWindowKey = window.key
                    loadedFrom = keysOf(kept)
                    carried = null
                    loadCount += 1
                    save(kept, window.key, loaded, loadedAt)
                } else {
                    lastLoadedAt = 0L
                }
            }
            loading = false
            progress = null
        } finally {
            if (sourcesVersion == startedAt) {
                finished.clear()
                readingFrom = emptyMap()
                leftOver = null
                loadingSources = emptySet()
                loading = false
                progress = null
            } else {
                // The sources changed while this was loading: a newer load owns the state now.
                refresh(IptvSourceStore.load(), byUser = false)
            }
        }
    }

    /**
     * Keeps a series' episodes in the guide, so opening it again does not re-download them.
     * Held in memory only: episodes are refetched on the next refresh.
     */
    fun addEpisodes(seriesKey: String, episodes: List<VodEpisode>) {
        if (episodes.isEmpty()) return
        val movies = guide.movies
        val index = movies.indexOfFirst { it.key == seriesKey }
        if (index < 0) return
        val updated = movies.toMutableList()
        updated[index] = updated[index].copy(episodes = episodes)
        guide = guide.copy(movies = IptvXtreamVod.trimEpisodeCache(updated))
        loadCount += 1
    }

    /** Keeps a series' provider details (poster, synopsis, ids…) next to its episodes. */
    fun addSeriesDetails(series: VodItem) {
        val movies = guide.movies
        val index = movies.indexOfFirst { it.key == series.key }
        if (index < 0) return
        val updated = movies.toMutableList()
        updated[index] = series.copy(episodes = updated[index].episodes)
        guide = guide.copy(movies = updated)
        loadCount += 1
    }

    /**
     * No sources left (all removed): nothing to show. Without this the last list stayed on
     * screen, because loading returns straight away when there is nothing to load.
     */
    private fun clear() {
        if (!hasData && guide.channels.isEmpty() && guide.movies.isEmpty()) return
        guide = IptvGuide()
        lastLoadedAt = 0L
        guideWindowKey = null
        progress = null
        loadCount += 1
        IptvGuideCache.clear()
    }

    /**
     * The guides changed: drop the in-memory and on-disk cache. With [keep] (the sources there are now)
     * only sources changed: those that did not stay on screen and on disk, and are not read again.
     */
    fun invalidate(keep: List<IptvSource>? = null) {
        if (keep != null && onlyRemoved(keep.filter { it.enabled })) return
        // Still reading the saved list (a sync right after the start): it starts over with the new sources.
        val fromDisk = keep != null && loading && !hasData && readingFrom.isEmpty()
        sourcesVersion++
        if (keep == null) guidesVersion++
        // A change during a load keeps what was carried before it, and what it has read to the end.
        if (loadedFrom.isNotEmpty() && hasData) carried = Carried(guide, loadedFrom, lastLoadedAt, guideWindowKey)
        if (loading && finished.isNotEmpty()) carried = withFinished(carried)
        if (keep == null) carried = carried?.let { Carried(it.guide, it.from, it.loadedAt, it.windowKey, guideAgain = it.from.keys - addonIds(it.guide)) }
        readingFrom = emptyMap()
        leftOver = null
        val stays = carried?.takeIf { keep != null }?.let { old ->
            keysOf(keep.orEmpty().filter { it.enabled }).filter { (id, key) -> old.from[id] == key }.keys
        }.orEmpty()
        val shown = carried?.guide
        loadedFrom = emptyMap()
        // The load in progress is for the old sources: stop it, so the new sources load at once.
        loadJob?.cancel()
        loadJob = null
        loading = false
        progress = null
        // The shown list belongs to the old sources: clear it now, so a switch never leaves it on screen.
        // Unchanged sources are not concerned: their channels stay. With only the guides changed that is all of them.
        guide = if (keep == null && shown != null) shown.copy(errors = emptyList()) else if (stays.isEmpty() || shown == null) IptvGuide() else shown.copy(
            channels = shown.channels.filter { it.sourceId in stays },
            movies = shown.movies.filter { it.sourceId in stays },
            errors = emptyList(),
        )
        loadCount += 1
        lastLoadedAt = 0L
        guideWindowKey = null
        // On disk every source stands for itself, so what did not change is good for the next start.
        if (keep == null) IptvGuideCache.clear()
        if (fromDisk) ensureLoaded(keep.orEmpty())
    }

    private fun addonIds(guide: IptvGuide) = guide.channels.filter { it.addonItemId != null }.mapTo(HashSet()) { it.sourceId }

    /** [before] and the sources the stopped load had read already; their guides were still on the way. */
    private fun withFinished(before: Carried?): Carried {
        val done = HashMap(finished)
        finished.clear()
        val old = before?.takeIf { it.windowKey == readingWindow }
        val guide = old?.guide ?: IptvGuide()
        return Carried(
            guide.copy(
                channels = guide.channels.filter { it.sourceId !in done } + done.values.flatMap { it.first },
                movies = guide.movies.filter { it.sourceId !in done } + done.values.flatMap { it.second },
            ),
            old?.from.orEmpty() + readingFrom.filterKeys { it in done },
            old?.loadedAt?.takeIf { it > 0L } ?: System.currentTimeMillis(),
            readingWindow,
            guideAgain = old?.guideAgain.orEmpty() + done.keys,
        )
    }

    /**
     * True when [now] holds nothing that is not here already: sources were only removed, turned off
     * or renamed. Their channels leave the screen at once and nothing is read again.
     */
    private fun onlyRemoved(now: List<IptvSource>): Boolean {
        val keys = keysOf(now)
        if (keys.isEmpty()) return false
        val names = now.associate { it.id to it.name }
        if (loading) {
            val still = leftOver
            if (keys.any { (id, key) -> readingFrom[id] != key || (still != null && id !in still) }) return false
            leftOver = names.filterKeys { it in keys }
            loadedFrom = loadedFrom.filterKeys { it in keys }
            loadingSources = loadingSources.filterTo(HashSet()) { it in keys }
            guide = guide.only(names)
            loadCount += 1
            return true
        }
        val window = guideWindowKey ?: return false
        if (!hasData || loadedFrom.isEmpty() || keys.any { (id, key) -> loadedFrom[id] != key }) return false
        sourcesVersion++
        loadedFrom = keys
        guide = guide.only(names).copy(errors = emptyList())
        loadCount += 1
        val shown = guide
        val age = lastLoadedAt
        scope.launch { save(now, window, shown, age) }
        return true
    }

    /** Writes the list for the next start, unless the sources changed again meanwhile. */
    private suspend fun save(sources: List<IptvSource>, windowKey: String, shown: IptvGuide, loadedAt: Long) {
        val version = sourcesVersion
        val guides = guidesVersion
        saving.withLock {
            if (version != sourcesVersion) return
            IptvGuideCache.save(sources, windowKey, shown, loadedAt)
            if (guides != guidesVersion) IptvGuideCache.clear()
        }
    }

    /** What belongs to these sources (id to name), under their names of today. */
    private fun IptvGuide.only(names: Map<String, String>): IptvGuide {
        val channels = channels.filter { it.sourceId in names }
            .map { if (it.sourceName == names[it.sourceId]) it else it.copy(sourceName = names.getValue(it.sourceId)) }
        val keys = channels.mapTo(HashSet(channels.size)) { it.key }
        return copy(
            channels = channels,
            movies = movies.filter { it.sourceId in names }
                .map { if (it.sourceName == names[it.sourceId]) it else it.copy(sourceName = names.getValue(it.sourceId)) },
            programs = programs.filterKeys { it in keys },
        )
    }

    private fun guideWindow(): GuideWindow {
        val settings = IptvSettingsStore.load()
        val pastHours = loadedPastHours(settings)
        val futureDays = settings.epgFutureDays.coerceIn(1, 14)
        val now = System.currentTimeMillis()
        return GuideWindow(
            fromMs = now - pastHours * HOUR_MS - 6 * HOUR_MS,
            untilMs = now + futureDays * DAY_MS + 12 * HOUR_MS,
            key = "$pastHours:$futureDays",
        )
    }

    private data class GuideWindow(
        val fromMs: Long,
        val untilMs: Long,
        val key: String,
    )
}

/** A source that did not answer keeps the channels it had, and all others still get their new ones. */
internal fun IptvGuide.withSilentSourcesFrom(previous: IptvGuide, sources: Set<String>): IptvGuide {
    if (errors.isEmpty()) return this
    val here = channels.mapTo(HashSet()) { it.sourceId }
    val old = previous.channels.filter { it.sourceId in sources && it.sourceId !in here }
    if (old.isEmpty()) return this
    val silent = old.mapTo(HashSet()) { it.sourceId }
    val keys = old.mapTo(HashSet()) { it.key }
    return copy(
        channels = (channels + old).sortedWith(compareBy(LiveChannel::sourceName, LiveChannel::group, LiveChannel::number)),
        programs = previous.programs.filterKeys { it in keys } + programs,
        movies = (movies.filterNot { it.sourceId in silent } + previous.movies.filter { it.sourceId in silent })
            .sortedWith(compareBy(VodItem::sourceName, VodItem::group, VodItem::name)),
        guideChannelNames = previous.guideChannelNames + guideChannelNames,
    )
}
