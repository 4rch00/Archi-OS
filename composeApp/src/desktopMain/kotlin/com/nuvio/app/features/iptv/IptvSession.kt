package com.nuvio.app.features.iptv

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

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
    var lastLoadedAt by mutableStateOf(0L)
        private set
    var loadCount by mutableStateOf(0)
        private set

    private var guideWindowKey: String? = null
    /** Bumped when the sources change; a load that started before that reloads when it ends. */
    @Volatile private var sourcesVersion = 0
    /** What the shown guide was loaded from, once it is complete: source id -> what that source reads. */
    private var loadedFrom: Map<String, String> = emptyMap()
    /** The last complete load, kept over a change of sources so unchanged add-on lists are not read again. */
    private var carried: Carried? = null

    /** The sources being read right now, for the sign beside them. */
    var loadingSources by mutableStateOf<Set<String>>(emptySet())
        private set

    private class Carried(
        val guide: IptvGuide,
        val from: Map<String, String>,
        val loadedAt: Long,
        val windowKey: String?,
        /** The guides changed: only add-on lists, which bring their own, stay as they are. */
        val addonsOnly: Boolean,
    )

    private fun keysOf(sources: List<IptvSource>) = sources.associate { it.id to sourceKey(it) }

    private fun sourceKey(source: IptvSource) = IptvLoader.sameSourceKey(source) + "\u0001" + source.epgUrl.trim()

    private fun reusable(sources: List<IptvSource>, window: GuideWindow): IptvReuse {
        val old = carried ?: return IptvReuse()
        if (old.windowKey != window.key) return IptvReuse()
        val maxAge = settingsMaxAgeMs()
        if (System.currentTimeMillis() - old.loadedAt > maxAge) return IptvReuse()
        val same = sources.filter { (it.kind == "addon" || !old.addonsOnly) && old.from[it.id] == sourceKey(it) }
        val names = same.associate { it.id to it.name }
        val channels = old.guide.channels.filter { it.sourceId in names }
            .map { if (it.sourceName == names[it.sourceId]) it else it.copy(sourceName = names.getValue(it.sourceId)) }
            .groupBy { it.sourceId }
        val movies = old.guide.movies.filter { it.sourceId in names }
            .map { if (it.sourceName == names[it.sourceId]) it else it.copy(sourceName = names.getValue(it.sourceId)) }
            .groupBy { it.sourceId }
        return IptvReuse(channels, old.guide.programs, movies, if (old.addonsOnly) emptyMap() else old.guide.guideChannelNames)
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
            if (guideWindowKey != window.key || isStale(maxAgeMs)) refresh(sources)
            return
        }
        loading = true
        loadJob = scope.launch {
            val cached = IptvGuideCache.load(sources, window.key)
            if (cached != null) {
                guide = cached.guide
                lastLoadedAt = cached.savedAtMs
                guideWindowKey = window.key
                loadedFrom = if (cached.complete) keysOf(sources) else emptyMap()
                loadCount += 1
            }
            if (cached == null || !cached.complete || isStale(maxAgeMs)) {
                loadNetwork(sources, window)
            } else {
                loading = false
                progress = null
            }
        }
    }

    fun refresh(allSources: List<IptvSource>) {
        // Turned-off add-on lists are kept but never loaded, on any screen.
        val sources = allSources.filter { it.enabled }
        if (sources.isEmpty()) {
            clear()
            return
        }
        if (loading) return
        val window = guideWindow()
        loading = true
        loadJob = scope.launch {
            loadNetwork(sources, window)
        }
    }

    /** Reads one source again; the others stay as they are. */
    fun refreshSource(allSources: List<IptvSource>, sourceId: String) {
        val sources = allSources.filter { it.enabled }
        if (loading || sources.none { it.id == sourceId }) return
        val window = guideWindow()
        loading = true
        loadJob = scope.launch {
            val others = sources.filter { it.id != sourceId }
            carried = Carried(guide, keysOf(others), lastLoadedAt, window.key, addonsOnly = false)
            loadNetwork(sources, window)
        }
    }

    private suspend fun loadNetwork(sources: List<IptvSource>, window: GuideWindow) {
        val startedAt = sourcesVersion
        try {
            progress = null
            val previous = guide
            val reuse = reusable(sources, window)
            val partly = sources.any { it in reuse }
            val oldest = if (partly) carried?.loadedAt else null
            loadingSources = sources.filterNot { it in reuse }.mapTo(HashSet()) { it.id }
            val loaded = IptvLoader.load(
                sources,
                onProgress = { if (sourcesVersion == startedAt) progress = it },
                onPlaylistsReady = { partial ->
                    // A load that started before the sources changed (an account switch) must not show its list.
                    // While a list is already on screen it stays there, with its programmes, until the new one is done.
                    // With only some sources to read, theirs join the list as soon as they are there.
                    if (sourcesVersion == startedAt &&
                        (previous.channels.isEmpty() || (partly && partial.channels.size >= previous.channels.size))
                    ) {
                        guide = if (partly) {
                            partial.copy(programs = reuse.programs, guideChannelNames = reuse.guideChannelNames)
                        } else {
                            partial
                        }
                        loadCount += 1
                    }
                },
                onAllPlaylistsRead = { channelsOnly ->
                    // The guide can take minutes more. Keep the channels now, so closing the app
                    // meanwhile does not mean reading every source again before anything shows.
                    if (sourcesVersion == startedAt && (previous.channels.isEmpty() || partly) && channelsOnly.channels.isNotEmpty()) {
                        IptvGuideCache.save(sources, window.key, channelsOnly, complete = false)
                        // The sources changed during the save: this list belongs to the old ones.
                        if (sourcesVersion != startedAt) IptvGuideCache.clear()
                    }
                },
                reuse = reuse,
                guideFromMs = window.fromMs,
                guideUntilMs = window.untilMs,
                first = IptvFavoriteLists.sourceIds(),
            )
            // The sources changed while this was loading: these channels belong to the old sources.
            if (sourcesVersion != startedAt) return
            // The data is as old as its oldest part, so "update every x hours" still holds.
            val loadedAt = oldest?.takeIf { it > 0L } ?: System.currentTimeMillis()
            val keepPrevious = previous.channels.isNotEmpty() &&
                loaded.errors.isNotEmpty() &&
                loaded.channels.size < previous.channels.size
            if (keepPrevious) {
                // A source failed or returned fewer channels: keep the usable
                // cached list and surface the error instead of replacing it.
                guide = previous.copy(errors = loaded.errors)
                carried = null
                if (loadedFrom.isNotEmpty() && lastLoadedAt == 0L) lastLoadedAt = loadedAt
            } else {
                guide = loaded
                if (loaded.channels.isNotEmpty()) {
                    lastLoadedAt = loadedAt
                    guideWindowKey = window.key
                    loadedFrom = keysOf(sources)
                    carried = null
                    loadCount += 1
                    IptvGuideCache.save(sources, window.key, loaded, loadedAt)
                } else {
                    lastLoadedAt = 0L
                }
            }
            loading = false
            progress = null
        } finally {
            if (sourcesVersion == startedAt) {
                loadingSources = emptySet()
                loading = false
                progress = null
            } else {
                // The sources changed while this was loading: a newer load owns the state now.
                refresh(IptvSourceStore.load())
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
     * Sources changed: drop the in-memory and on-disk cache. With [keep] (the sources there are now)
     * the ones that did not change stay on screen and are not read again.
     */
    fun invalidate(keep: List<IptvSource>? = null) {
        sourcesVersion++
        // A change during a load keeps what was carried before it.
        if (loadedFrom.isNotEmpty() && hasData) carried = Carried(guide, loadedFrom, lastLoadedAt, guideWindowKey, addonsOnly = keep == null)
        else if (keep == null) carried = carried?.let { Carried(it.guide, it.from, it.loadedAt, it.windowKey, addonsOnly = true) }
        val stays = carried?.takeIf { keep != null && !it.addonsOnly }?.let { old ->
            keep.orEmpty().filter { it.enabled && old.from[it.id] == sourceKey(it) }.mapTo(HashSet()) { it.id }
        }.orEmpty()
        val shown = carried?.guide
        loadedFrom = emptyMap()
        // The load in progress is for the old sources: stop it, so the new sources load at once.
        loadJob?.cancel()
        loadJob = null
        loading = false
        progress = null
        // The shown list belongs to the old sources: clear it now, so a switch never leaves it on screen.
        // Unchanged sources are not concerned: their channels stay.
        guide = if (stays.isEmpty() || shown == null) IptvGuide() else shown.copy(
            channels = shown.channels.filter { it.sourceId in stays },
            movies = shown.movies.filter { it.sourceId in stays },
            errors = emptyList(),
        )
        loadCount += 1
        lastLoadedAt = 0L
        guideWindowKey = null
        IptvGuideCache.clear()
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
