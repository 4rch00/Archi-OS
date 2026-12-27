package com.nuvio.app.features.iptv

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.library.LibraryRepository
import com.nuvio.app.features.sports.SportsRepository
import com.nuvio.app.features.sports.SportsSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap

/** The Calendar's release-date rows, resolved from the shows in the Library. */
internal object IptvCalendarRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private const val LookupConcurrency = 4

    /** Resolved shows, kept for the session so tab switches do not re-fetch everything. */
    private val cached = ConcurrentHashMap<String, List<CalendarItem>>()

    var items by mutableStateOf<List<CalendarItem>>(emptyList())
        private set

    var isLoading by mutableStateOf(false)
        private set

    var lastError by mutableStateOf<String?>(null)
        private set

    var lastLoadedAtMs by mutableStateOf(0L)
        private set

    fun load(force: Boolean = false) {
        if (isLoading) return
        isLoading = true
        lastError = null
        scope.launch {
            try {
                val today = LocalDate.now()
                val library = runCatching { LibraryRepository.uiState.value }.getOrNull()
                val sources = calendarSourcesFromLibrary(library?.items.orEmpty())
                if (sources.isEmpty()) {
                    items = emptyList()
                    lastLoadedAtMs = System.currentTimeMillis()
                    return@launch
                }
                val semaphore = Semaphore(LookupConcurrency)
                val resolved = sources.map { source ->
                    async {
                        semaphore.withPermit { resolveSource(source, today, force) }
                    }
                }.awaitAll().flatten()
                items = (resolved + loadGames(today)).distinctBy { it.key }
                lastLoadedAtMs = System.currentTimeMillis()
            } catch (error: Throwable) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                lastError = error.message ?: error.javaClass.simpleName
            } finally {
                isLoading = false
            }
        }
    }

    fun clearCache() {
        cached.clear()
        items = emptyList()
        lastLoadedAtMs = 0L
    }

    private suspend fun resolveSource(
        source: CalendarSourceShow,
        today: LocalDate,
        force: Boolean,
    ): List<CalendarItem> {
        if (!force) {
            cached[source.contentId]?.let { return it }
        }
        val isMovie = source.contentType.equals("movie", ignoreCase = true)

        // Films have one date: the metadata's own release date is the only place it can come from.
        if (isMovie) {
            val meta = runCatching {
                MetaDetailsRepository.fetch(type = source.contentType, id = source.contentId, cacheResult = !force)
            }.getOrNull()
            val resolved = listOfNotNull(
                calendarItemForMovie(source, meta?.released ?: releaseDateOf(source), today),
            )
            if (resolved.isNotEmpty()) cached[source.contentId] = resolved
            return resolved
        }

        // Series: TVmaze knows every episode, so it fills a calendar that add-on metadata leaves
        // mostly empty. Add-on metadata is still used when TVmaze does not know the show.
        val fromTvmaze = runCatching { resolveFromTvmaze(source, today) }.getOrNull()
        if (!fromTvmaze.isNullOrEmpty()) {
            cached[source.contentId] = fromTvmaze
            return fromTvmaze
        }

        val meta = runCatching {
            MetaDetailsRepository.fetch(type = source.contentType, id = source.contentId, cacheResult = !force)
        }.getOrNull()
        val resolved = calendarItemsForShow(source, meta?.videos.orEmpty(), today)
        if (resolved.isNotEmpty()) cached[source.contentId] = resolved
        return resolved
    }

    /**
     * Games for the teams pinned in Sports, over the calendar's window.
     *
     * A failure here must not stop the release dates from showing.
     */
    private suspend fun loadGames(today: LocalDate): List<CalendarItem> {
        val pinned = runCatching { SportsSettings.pinnedTeams() }.getOrNull().orEmpty()
        if (pinned.isEmpty()) return emptyList()
        return pinned.flatMap { club -> runCatching { SportsRepository.clubGames(club, today, daysBack = 0, daysAhead = 14) }.getOrDefault(emptyList()) }
            .distinctBy { it.id }
            .mapNotNull { event -> sportsEventToCalendarItem(event, today) }
    }

    private suspend fun resolveFromTvmaze(
        source: CalendarSourceShow,
        today: LocalDate,
    ): List<CalendarItem> {
        val imdb = source.contentId.takeIf { it.startsWith("tt") } ?: return emptyList()
        val tvmazeId = TvmazeClient.tvmazeId(imdb) ?: return emptyList()
        val show = TvmazeClient.show(tvmazeId) ?: return emptyList()
        return tvmazeEpisodesToCalendarItems(source, show.episodes, today, network = show.network)
    }

    /**
     * The Library carries only a year for most titles. A full date is used when the provider
     * happened to send one; a bare year is ignored, since it cannot pick a day.
     */
    private fun releaseDateOf(source: CalendarSourceShow): String? =
        source.releaseInfo?.takeIf { it.length >= 10 }
}
