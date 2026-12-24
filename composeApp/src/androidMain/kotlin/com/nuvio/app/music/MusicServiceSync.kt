package com.nuvio.app.music

import android.content.Context
import com.nuvio.app.music.engine.data.YtMusicRepository
import com.nuvio.app.music.engine.data.model.SearchFilter
import com.nuvio.app.music.engine.data.model.SearchResult
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import android.util.Log
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import nuvio.composeapp.generated.resources.*
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReferenceArray

/** A song of the service that no YouTube Music track was found for. */
data class UnmatchedSong(val title: String, val artist: String, val playlist: String?, val playlistId: String? = null,
    /** Whose library it was missed from, see [MusicAccountData]. */
    internal val slot: String = MusicAccountData.slot.value,
)

data class ServiceSyncState(
    val busy: Boolean = false,
    /** True while the library is still being read, before the number of songs is known. */
    val reading: Boolean = false,
    val done: Int = 0,
    val total: Int = 0,
    val matched: Int = 0,
    val missed: Int = 0,
    /** What is being worked on, as "Playlist - Song". */
    val label: String = "",
    /** Above zero while the run is holding back for YouTube to ease off: the seconds left. */
    val waitSeconds: Int = 0,
    val unmatched: List<UnmatchedSong> = emptyList(),
    val likedAdded: Int = 0,
    val playlistsMade: Int = 0,
    val result: MusicText? = null,
    val error: MusicText? = null,
    val cancelled: Boolean = false,
    /** True once a run has ended, however it ended. */
    val finished: Boolean = false,
)

/**
 * Brings the chosen playlists and favourites of a signed-in Apple Music or Tidal account into the local Music library.
 * Each song is matched to a YouTube Music track by the same search the Spotify import uses; songs already in the library
 * are added without a search, several searches run at once, a playlist that has not changed since the last sync is
 * skipped, and a re-sync reuses the local playlist it made last time.
 */
internal object MusicServiceSync {
    private const val START_CONCURRENCY = 4
    private const val SEARCH_TIMEOUT_MS = 8_000L
    private const val RATE_LIMIT_WAIT_MS = 20_000L
    private const val RATE_LIMIT_MAX_WAIT_MS = 150_000L
    private const val SEARCH_ATTEMPTS = 5
    /** A search that failed for any reason but a rate limit is tried this many times in all, a moment apart. */
    private const val TRANSIENT_ATTEMPTS = 3
    private const val TRANSIENT_RETRY_MS = 600L
    /** This many songs in a row that could not be searched at all end the run; what was found is kept. */
    private const val STOP_AFTER_UNSEARCHED = 6
    /** Gap between the starts of two searches, however many run at once; it widens when YouTube pushes back. */
    private const val START_INTERVAL_MS = 600L
    private const val MAX_INTERVAL_MS = 3_000L
    /** A run that has spent this long waiting for YouTube to ease off ends; what was matched is kept for the next run. */
    private const val MAX_TOTAL_PAUSE_MS = 8L * 60 * 1000
    private const val LOG_TAG = "MusicSync"
    private const val SAVE_EVERY = 40
    private const val MISS_TTL_MS = 7L * 24 * 60 * 60 * 1000
    private const val PUBLISH_EVERY_MS = 200L
    private const val ADD_EVERY = 20
    private const val ADD_EVERY_MS = 1_500L
    private const val LIKED_LOCAL = "__service_liked__"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _states = MutableStateFlow<Map<String, ServiceSyncState>>(emptyMap())
    val states: StateFlow<Map<String, ServiceSyncState>> = _states.asStateFlow()

    private fun setState(service: MusicService, state: ServiceSyncState) {
        _states.update { it + (service.id to state) }
    }

    private fun importId(service: MusicService) = "${service.id}-account"
    internal fun prefsName(service: MusicService) = MusicAccountData.name("nuvio_music_${service.id}_sync")

    /** The results on the page were for the last account's library. A running import has been told to stop. */
    internal fun accountChanged() {
        _states.value.filterValues { !it.busy }.keys.forEach { id -> _states.update { it + (id to ServiceSyncState()) } }
    }

    private class Pending(val trackKey: String, val wanted: MusicImportMatcher.Wanted, val track: ServiceTrack)
    /** [searched] is false when no search for the song got an answer, so nothing is known about it either way. */
    internal data class Match(val song: Song?, val definitive: Boolean, val searched: Boolean = true)

    /** How fast searching may go; lowered when YouTube pushes back. */
    internal class Pacer {
        @Volatile var concurrency = START_CONCURRENCY
        @Volatile var pausedUntil = 0L
        @Volatile var intervalMs = START_INTERVAL_MS
        @Volatile var strikes = 0
        /** All the time spent held back by YouTube so far in this run. */
        @Volatile var totalPausedMs = 0L

        /** True once the run has waited on YouTube for as long as it will. */
        val exhausted: Boolean get() = totalPausedMs > MAX_TOTAL_PAUSE_MS
        private var streak = 0
        private var unsearched = 0
        private var nextSlot = 0L
        private val slotLock = Mutex()

        suspend fun waitIfPaused() {
            val wait = pausedUntil - System.currentTimeMillis()
            if (wait > 0) delay(wait)
        }

        /** Every search waits for its turn, so a burst of workers never goes out all at once. */
        suspend fun waitTurn() {
            waitIfPaused()
            val wait = slotLock.withLock {
                val now = System.currentTimeMillis()
                val at = maxOf(now, nextSlot)
                nextSlot = at + intervalMs
                at - now
            }
            if (wait > 0) delay(wait)
        }

        /** YouTube pushed back: fewer at a time, wider gaps, and a pause that grows each time it happens in a row. */
        @Synchronized
        fun limited() {
            // every worker that meets the same pushback reports it; only the first one starts a new pause
            if (System.currentTimeMillis() < pausedUntil) return
            strikes++
            streak = 0
            concurrency = (concurrency / 2).coerceAtLeast(2)
            intervalMs = (intervalMs * 2).coerceAtMost(MAX_INTERVAL_MS)
            val pause = (RATE_LIMIT_WAIT_MS shl (strikes - 1).coerceAtMost(4)).coerceAtMost(RATE_LIMIT_MAX_WAIT_MS)
            totalPausedMs += pause
            val until = System.currentTimeMillis() + pause
            if (until > pausedUntil) pausedUntil = until
            Log.i(LOG_TAG, "YouTube pushed back (strike $strikes): pausing ${pause / 1000}s, $concurrency at a time, ${intervalMs}ms apart")
            MusicTrace.note("sync", "YouTube pushed back (strike $strikes): pausing ${pause / 1000}s, $concurrency at a time, ${intervalMs}ms apart")
        }

        /** Seconds left of a pause for YouTube to ease off, or zero. */
        fun waitLeftSeconds(): Int =
            ((pausedUntil - System.currentTimeMillis() + 999L) / 1000L).coerceAtLeast(0L).toInt()

        /**
         * Notes whether a song could be searched at all. True once a long run of songs in a row could not be, which
         * means YouTube is refusing everything (or there is no connection) and going on would only wait.
         */
        @Synchronized
        fun noteSearched(searched: Boolean): Boolean {
            unsearched = if (searched) 0 else unsearched + 1
            return unsearched >= STOP_AFTER_UNSEARCHED
        }

        /** A good answer; a long run of them eases the gap and the strikes back down. */
        @Synchronized
        fun ok() {
            if (++streak >= 30) {
                streak = 0
                if (strikes > 0) strikes--
                intervalMs = (intervalMs * 4 / 5).coerceAtLeast(START_INTERVAL_MS)
            }
        }
    }

    /** What matching reached in the playlist being synced, kept outside the run so a stopped one can still record it. */
    private class Tally {
        var localId: String? = null
        var matched = 0
        var missed = 0
        fun reset(id: String? = null) { localId = id; matched = 0; missed = 0 }
    }

    /**
     * The listener chose [song] for a track the import could not match. It is pinned, so every later import and re-sync
     * uses it without searching, and it is added where the track was missed from (the playlist, or Liked Songs).
     */
    suspend fun resolveMissed(context: Context, service: MusicService, miss: UnmatchedSong, song: Song) {
        applyPick(context, miss, song)
        _states.update { all ->
            val state = all[service.id] ?: return@update all
            all + (service.id to state.copy(
                unmatched = state.unmatched - miss,
                matched = state.matched + 1,
                missed = (state.missed - 1).coerceAtLeast(0)
            ))
        }
    }

    /** Pins [song] for the missed track and puts it where the track was missed from; shared with the Spotify sync. */
    internal suspend fun applyPick(context: Context, miss: UnmatchedSong, song: Song) {
        val app = context.applicationContext
        MusicImportMatches.get(app).pin(miss.title, miss.artist, null, song)
        withContext(Dispatchers.Main) {
            MusicLibrary.init(app)
            if (miss.slot != MusicAccountData.slot.value) return@withContext
            val playlistId = miss.playlistId
            if (playlistId == null) {
                MusicLibrary.addLikedSongs(listOf(song))
            } else {
                MusicLibrary.addSongsToPlaylist(playlistId, listOf(song))
                MusicLibrary.playlists.value.firstOrNull { it.id == playlistId }?.let { playlist ->
                    MusicLibrary.markImported(
                        playlistId, null,
                        matched = playlist.matchedCount?.plus(1),
                        notFound = playlist.notFoundCount?.minus(1)?.coerceAtLeast(0)
                    )
                }
            }
        }
    }

    fun reset(service: MusicService) {
        setState(service, ServiceSyncState())
    }

    fun cancel(service: MusicService): Boolean = MusicImportTracker.cancel(importId(service))

    /** The playlists the signed-in account has, for choosing what to import. */
    suspend fun loadPlaylists(context: Context, service: MusicService): Result<List<ServicePlaylist>> {
        val app = context.applicationContext
        MusicServiceSession.init(app)
        return runCatching {
            val library = MusicServiceConnector.connect(
                service, MusicServiceSession.bearer(app, service), MusicServiceSession.userToken(app, service)
            ).getOrThrow()
            library.playlists()
        }.onFailure { error ->
            if (error is ServiceException && error.signedOut) MusicServiceSession.clear(app, service)
        }
    }

    /** Imports the playlists whose ids are in [selected]. */
    fun sync(context: Context, service: MusicService, selected: Set<String>) {
        if (_states.value[service.id]?.busy == true) return
        val app = context.applicationContext
        setState(service, ServiceSyncState(busy = true, reading = true))
        val id = importId(service)
        MusicImportTracker.begin(id, name = "", source = service.label)
        val tally = Tally()
        MusicAccountData.init(app)
        val slot = MusicAccountData.slot.value
        val job = scope.launch(start = CoroutineStart.LAZY) {
            MusicServiceSession.init(app)
            val bearer = MusicServiceSession.bearer(app, service)
            val userToken = MusicServiceSession.userToken(app, service)
            if (bearer.isBlank() && userToken.isBlank()) {
                setState(service, ServiceSyncState(finished = true, error = MusicText.Localized(Res.string.music_svc_link_first, listOf(service.label))))
                return@launch
            }
            // the numbers the page shows, kept here and published a few times a second
            var done = 0
            var total = 0
            var matched = 0
            var missed = 0
            var likedAdded = 0
            var playlistsMade = 0
            var added = 0
            var playlistsSynced = 0
            var label = ""
            val unmatched = ArrayList<UnmatchedSong>()
            var lastPublish = 0L
            val pacer = Pacer()
            fun publish(force: Boolean = false) {
                val now = System.currentTimeMillis()
                if (!force && now - lastPublish < PUBLISH_EVERY_MS) return
                lastPublish = now
                setState(service, ServiceSyncState(
                    busy = true, reading = total == 0, done = done, total = total, matched = matched, missed = missed,
                    label = label, waitSeconds = pacer.waitLeftSeconds(), unmatched = unmatched.toList(),
                    likedAdded = likedAdded, playlistsMade = playlistsMade
                ))
            }
            // while every search is held back nothing finishes, so the page would look frozen; this keeps the countdown moving
            val ticker = launch {
                while (isActive) {
                    delay(1_000L)
                    if (pacer.waitLeftSeconds() > 0) synchronized(this@MusicServiceSync) { publish(force = true) }
                }
            }
            val result = runCatching {
                MusicLibrary.init(app)
                val library = MusicServiceConnector.connect(service, bearer, userToken).getOrThrow()
                val accountKey = library.accountName?.takeIf { it.isNotBlank() } ?: service.id
                val store = app.getSharedPreferences(prefsName(service), Context.MODE_PRIVATE)
                val playlistMap = loadStringMap(store.getString("playlist_map", null))
                val trackMap = loadTrackMap(store.getString("track_map", null))
                val counts = loadIntMap(store.getString("playlist_counts", null))
                val missCache = loadLongMap(store.getString("miss_cache", null))
                missCache.entries.removeAll { System.currentTimeMillis() - it.value > MISS_TTL_MS }
                val localIndex = buildLocalIndex()
                val queryHits = ConcurrentHashMap<String, Song>()
                // what earlier imports found, from any service, and what the listener picked by hand
                val importMatches = MusicImportMatches.get(app)

                // Liked Songs are the shared "already have it" set for the run
                val likedIds = MusicLibrary.liked.value.mapTo(mutableSetOf()) { it.videoId }
                val likedKeys = MusicLibrary.liked.value.mapNotNullTo(mutableSetOf()) { identityOf(it.title, it.artist) }
                fun noteLiked(song: Song) {
                    likedIds += song.videoId
                    identityOf(song.title, song.artist)?.let { likedKeys += it }
                }
                fun isAlreadyLiked(song: Song): Boolean =
                    song.videoId in likedIds || identityOf(song.title, song.artist)?.let { it in likedKeys } == true

                // 1. read what was chosen, so the whole run has a size
                class Chosen(val entry: ServicePlaylist, val tracks: List<ServiceTrack>)
                val chosen = ArrayList<Chosen>()
                val wanted = library.playlists().filter { it.id in selected }
                wanted.forEachIndexed { index, entry ->
                    currentCoroutineContext().ensureActive()
                    label = entry.name
                    publish(force = true)
                    val tracks = library.tracks(entry)
                    if (tracks.isNotEmpty()) chosen += Chosen(entry, tracks)
                    MusicImportTracker.progress(id, index + 1, wanted.size, entry.name)
                }
                total = chosen.sumOf { it.tracks.size }
                publish(force = true)

                // 2. match them, playlist by playlist
                for (item in chosen) {
                    currentCoroutineContext().ensureActive()
                    val entry = item.entry
                    val tracks = item.tracks
                    val sourceKey = "$accountKey:${entry.id}"
                    val name = if (entry.library) "${service.label} library" else if (entry.liked) "${service.label} favorites" else entry.name.ifBlank { "${service.label} playlist" }
                    label = entry.name
                    tally.reset()
                    MusicImportTracker.progress(id, 0, tracks.size, name)

                    val mappedLocal = playlistMap[sourceKey]
                    val localExists = !entry.liked && mappedLocal != null && MusicLibrary.playlists.value.any { it.id == mappedLocal }
                    // unchanged since last time and already here: nothing to search
                    if (localExists && counts[sourceKey] == tracks.size) {
                        done += tracks.size
                        matched += tracks.size
                        playlistsSynced++
                        publish()
                        continue
                    }

                    val localId: String
                    if (entry.liked) {
                        localId = LIKED_LOCAL
                    } else {
                        val (madeId, created) = ensureLocalPlaylist(name, sourceKey, playlistMap)
                        localId = madeId
                        if (created) playlistsMade++
                        tally.reset(localId)
                        store.edit().putString("playlist_map", JSONObject(playlistMap as Map<*, *>).toString()).apply()
                    }
                    MusicImportTracker.progress(id, 0, tracks.size, name)

                    val existing: MutableSet<String> = if (entry.liked) {
                        likedIds
                    } else {
                        withContext(Dispatchers.Main) {
                            MusicLibrary.playlists.value.firstOrNull { it.id == localId }?.songs?.mapTo(mutableSetOf()) { it.videoId }
                                ?: mutableSetOf()
                        }
                    }
                    val known = trackMap.getOrPut(localId) { mutableMapOf() }
                    val pending = ArrayList<Pending>()
                    val readyNow = ArrayList<Song>()

                    // the cheap pass: songs already mapped or already in the library need no search
                    for (track in tracks) {
                        val key = trackKey(track)
                        val knownId = known[key]
                        if (knownId != null && knownId in existing) {
                            tally.matched++; matched++; done++; continue
                        }
                        val localSong = importMatches.pinned(track.title, track.artist)
                            ?: localIndex[MusicMatchKeys.song(track.title, track.artist)]
                            ?: importMatches.remembered(track.title, track.artist, MusicImportMatches.secondsOf(track.durationMs))
                        if (localSong != null) {
                            known[key] = localSong.videoId
                            tally.matched++; matched++; done++
                            if (!isAlreadyLiked(localSong) && existing.add(localSong.videoId)) {
                                readyNow += localSong
                                if (entry.liked) noteLiked(localSong)
                            }
                            continue
                        }
                        val missedAt = missCache[key]
                        if (missedAt != null && System.currentTimeMillis() - missedAt <= MISS_TTL_MS) {
                            tally.missed++; missed++; done++
                            unmatched += UnmatchedSong(track.title, track.artist, if (entry.liked) null else entry.name, if (entry.liked) null else localId)
                            continue
                        }
                        pending += Pending(key, MusicImportMatcher.wantedOf(track), track)
                    }
                    if (readyNow.isNotEmpty()) {
                        val n = addSongs(slot, entry.liked, localId, readyNow) ?: 0
                        if (entry.liked) likedAdded += n else added += n
                        readyNow.clear()
                    }
                    publish(force = true)

                    // several searches at once; songs are added in the order of the source as they come in
                    val results = AtomicReferenceArray<Match?>(pending.size)
                    val nextIndex = AtomicInteger(0)
                    val addLock = Mutex()
                    var addPointer = 0
                    var lastAdd = System.currentTimeMillis()
                    suspend fun flush(final: Boolean) = addLock.withLock {
                        var p = addPointer
                        while (p < pending.size && results.get(p) != null) p++
                        val ready = p - addPointer
                        if (ready == 0) return@withLock
                        val now = System.currentTimeMillis()
                        if (!(final || ready >= ADD_EVERY || now - lastAdd > ADD_EVERY_MS)) return@withLock
                        val batch = ArrayList<Song>()
                        for (q in addPointer until p) {
                            val song = results.get(q)?.song
                            if (song != null && !isAlreadyLiked(song) && existing.add(song.videoId)) {
                                batch += song
                                if (entry.liked) noteLiked(song)
                            }
                        }
                        addPointer = p
                        lastAdd = now
                        if (batch.isNotEmpty()) {
                            val n = addSongs(slot, entry.liked, localId, batch) ?: 0
                            if (entry.liked) likedAdded += n else added += n
                        }
                    }
                    var sinceSave = 0
                    fun saveMatches() {
                        importMatches.flush()
                        store.edit()
                            .putString("track_map", JSONObject(trackMap as Map<*, *>).toString())
                            .putString("miss_cache", JSONObject(missCache as Map<*, *>).toString())
                            .apply()
                    }
                    if (pending.isNotEmpty()) {
                      try {
                        coroutineScope {
                            repeat(START_CONCURRENCY) { workerId ->
                                launch {
                                    while (true) {
                                        ensureActive()
                                        if (workerId >= pacer.concurrency) break
                                        val i = nextIndex.getAndIncrement()
                                        if (i >= pending.size) break
                                        val work = pending[i]
                                        val match = queryHits[work.trackKey]?.let { Match(it, true) }
                                            ?: searchSong(work.wanted, pacer)
                                        val song = match.song
                                        synchronized(this@MusicServiceSync) {
                                            done++
                                            if (song != null) {
                                                matched++; tally.matched++
                                                queryHits[work.trackKey] = song
                                                importMatches.remember(
                                                    work.track.title, work.track.artist,
                                                    MusicImportMatches.secondsOf(work.track.durationMs), song
                                                )
                                                known[work.trackKey] = song.videoId
                                                missCache.remove(work.trackKey)
                                            } else {
                                                missed++; tally.missed++
                                                if (match.definitive) missCache[work.trackKey] = System.currentTimeMillis()
                                                unmatched += UnmatchedSong(work.track.title, work.track.artist, if (entry.liked) null else entry.name, if (entry.liked) null else localId)
                                            }
                                            label = "${entry.name} - ${work.track.title}"
                                            results.set(i, match)
                                            publish()
                                            if (++sinceSave >= SAVE_EVERY) {
                                                sinceSave = 0
                                                saveMatches()
                                            }
                                        }
                                        flush(final = false)
                                        MusicImportTracker.progress(id, done, total, name)
                                        if (pacer.noteSearched(match.searched) || pacer.exhausted) {
                                            MusicTrace.note("sync", "stopping: strikes=${pacer.strikes} waited=${pacer.totalPausedMs / 1000}s")
                                            throw MusicTextException(
                                                MusicText.Localized(
                                                    if (pacer.strikes > 0) Res.string.music_spotify_rate_limited else Res.string.music_svc_failed
                                                )
                                            )
                                        }
                                    }
                                }
                            }
                        }
                      } finally {
                        // a run that stops part way (limited by YouTube, or cancelled) still adds what it found and
                        // remembers it, so the next run starts where this one stopped
                        withContext(NonCancellable) {
                            flush(final = true)
                            saveMatches()
                        }
                      }
                    }

                    if (!entry.liked) {
                        playlistsSynced++
                        withContext(Dispatchers.Main) {
                            MusicLibrary.markImported(localId, service.label, matched = tally.matched, notFound = tally.missed)
                        }
                        tally.reset()
                        counts[sourceKey] = tracks.size
                    }
                    publish(force = true)
                    store.edit()
                        .putString("track_map", JSONObject(trackMap as Map<*, *>).toString())
                        .putString("playlist_counts", JSONObject(counts as Map<*, *>).toString())
                        .putString("miss_cache", JSONObject(missCache as Map<*, *>).toString())
                        .apply()
                }

                store.edit()
                    .putString("playlist_map", JSONObject(playlistMap as Map<*, *>).toString())
                    .putString("track_map", JSONObject(trackMap as Map<*, *>).toString())
                    .putString("playlist_counts", JSONObject(counts as Map<*, *>).toString())
                    .putString("miss_cache", JSONObject(missCache as Map<*, *>).toString())
                    .apply()
            }

            ticker.cancel()
            // a run that stopped part way keeps the songs it added; the playlist says how far it got
            if (result.isFailure) {
                tally.localId?.let { localId ->
                    withContext(NonCancellable + Dispatchers.Main) {
                        MusicLibrary.markImported(localId, service.label, matched = tally.matched, notFound = tally.missed, stopped = true)
                    }
                }
            }
            val closing = ServiceSyncState(
                done = done, total = total, matched = matched, missed = missed, unmatched = unmatched.toList(),
                likedAdded = likedAdded, playlistsMade = playlistsMade, finished = true
            )
            result.fold(
                onSuccess = {
                    MusicImportHistory.record(app, service.label, ImportOutcome.DONE, matched, total)
                    setState(service, closing.copy(result = MusicText.Localized(
                        Res.string.music_svc_result, listOf(likedAdded, added, playlistsSynced, service.label)
                    )))
                },
                onFailure = { error ->
                    if (error is ServiceException && error.signedOut) MusicServiceSession.clear(app, service)
                    MusicImportHistory.record(
                        app,
                        service.label,
                        if (error is CancellationException) ImportOutcome.STOPPED else ImportOutcome.FAILED,
                        matched,
                        total
                    )
                    setState(service,
                        if (error is CancellationException) {
                            closing.copy(cancelled = true, result = MusicText.Localized(Res.string.music_imported_cancelled_kept))
                        } else {
                            closing.copy(error = error.musicText(Res.string.music_svc_failed))
                        }
                    )
                }
            )
        }
        job.invokeOnCompletion { MusicImportTracker.end(id) }
        MusicImportTracker.attach(id, job)
        job.start()
    }

    /** Puts [songs] in Liked Songs or in a local playlist, in one write. Returns how many were new. */
    private suspend fun addSongs(slot: String, liked: Boolean, localId: String, songs: List<Song>): Int? =
        withContext(Dispatchers.Main) {
            // stopping for an account change still hands over the last songs found: not to the new account
            MusicLibrary.inSlot(slot) {
                if (liked) MusicLibrary.addImportedLikes(songs) else MusicLibrary.addSongsToPlaylist(localId, songs)
            }
        }

    private fun identityOf(title: String, artist: String): String? =
        if (title.isBlank() || artist.isBlank()) null else MusicMatchKeys.song(title, artist)

    private fun trackKey(track: ServiceTrack): String =
        "${track.title.lowercase().trim()}|${track.artist.lowercase().trim()}|${track.durationMs}"

    /**
     * The search steps for one song. A step whose search fails is skipped and the next one goes on, so one bad answer
     * never ends the run; the song is then left out and not remembered as missing, so a later run tries it again.
     */
    internal suspend fun searchSong(wanted: MusicImportMatcher.Wanted, pacer: Pacer): Match {
        var failed = 0
        var answered = 0
        val song = MusicImportMatcher.find(wanted) { query, filter ->
            val rows = pacedSearch(query, filter, pacer)
            if (rows == null) failed++ else answered++
            rows.orEmpty()
        }
        if (song != null) return Match(song, definitive = true)
        return Match(null, definitive = failed == 0, searched = answered > 0)
    }

    /** One search with its retries. Null when it could not be made. */
    private suspend fun pacedSearch(query: String, filter: SearchFilter, pacer: Pacer): List<Song>? {
        var limited = 0
        var other = 0
        while (limited < SEARCH_ATTEMPTS) {
            pacer.waitTurn()
            val result = try {
                withTimeoutOrNull(SEARCH_TIMEOUT_MS) { YtMusicRepository.search(query, filter) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            val rows = result?.getOrNull()
            if (rows != null) {
                pacer.ok()
                return rows.mapNotNull { item ->
                    when (item) {
                        is SearchResult.TopTrack -> item.song
                        is SearchResult.Track -> item.song
                        else -> null
                    }
                }
            }
            if (isRateLimit(result?.exceptionOrNull())) {
                // every search backs off together: fewer at a time, wider gaps and a pause that grows
                pacer.limited()
                limited++
                continue
            }
            // a timeout or a dropped connection: a moment, then again
            if (++other >= TRANSIENT_ATTEMPTS) {
                Log.i(LOG_TAG, "a search gave up: ${result?.exceptionOrNull()?.javaClass?.simpleName ?: "timed out"}")
                return null
            }
            delay(TRANSIENT_RETRY_MS * other)
        }
        return null
    }

    private fun isRateLimit(error: Throwable?): Boolean {
        val message = error?.message.orEmpty()
        val lower = message.lowercase()
        return message.contains("403") || message.contains("429") ||
            lower.contains("automated queries") || lower.contains("unusual traffic") ||
            lower.contains("too many requests") || lower.contains("rate limit") ||
            message.contains("<html", ignoreCase = true)
    }

    private fun buildLocalIndex(): Map<String, Song> {
        val index = HashMap<String, Song>()
        fun add(stored: StoredSong) {
            if (stored.title.isBlank() || stored.artist.isBlank() || stored.videoId.isBlank()) return
            index.putIfAbsent(MusicMatchKeys.song(stored.title, stored.artist), stored.toSong())
        }
        MusicLibrary.liked.value.forEach(::add)
        MusicLibrary.recents.value.forEach(::add)
        MusicLibrary.playlists.value.forEach { p -> p.songs.forEach(::add) }
        return index
    }

    /** The local playlist for this one, made now if there is none yet. The second value is true when it was made. */
    private suspend fun ensureLocalPlaylist(name: String, sourceKey: String, playlistMap: MutableMap<String, String>): Pair<String, Boolean> {
        val mapped = playlistMap[sourceKey]
        if (mapped != null && MusicLibrary.playlists.value.any { it.id == mapped }) return mapped to false
        val playlist = withContext(Dispatchers.Main) { MusicLibrary.createPlaylist(name) }
        playlistMap[sourceKey] = playlist.id
        return playlist.id to true
    }

    internal fun loadStringMap(raw: String?): MutableMap<String, String> {
        val out = mutableMapOf<String, String>()
        val json = raw?.takeIf { it.isNotBlank() }?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return out
        json.keys().forEach { key -> json.optString(key).takeIf { it.isNotBlank() }?.let { out[key] = it } }
        return out
    }

    private fun loadIntMap(raw: String?): MutableMap<String, Int> {
        val out = mutableMapOf<String, Int>()
        val json = raw?.takeIf { it.isNotBlank() }?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return out
        json.keys().forEach { key -> json.optInt(key, 0).takeIf { it > 0 }?.let { out[key] = it } }
        return out
    }

    private fun loadLongMap(raw: String?): MutableMap<String, Long> {
        val out = mutableMapOf<String, Long>()
        val json = raw?.takeIf { it.isNotBlank() }?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return out
        json.keys().forEach { key -> json.optLong(key, 0L).takeIf { it > 0 }?.let { out[key] = it } }
        return out
    }

    private fun loadTrackMap(raw: String?): MutableMap<String, MutableMap<String, String>> {
        val out = mutableMapOf<String, MutableMap<String, String>>()
        val json = raw?.takeIf { it.isNotBlank() }?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return out
        json.keys().forEach { localId ->
            val tracks = json.optJSONObject(localId) ?: return@forEach
            val map = mutableMapOf<String, String>()
            tracks.keys().forEach { key -> tracks.optString(key).takeIf { it.isNotBlank() }?.let { map[key] = it } }
            out[localId] = map
        }
        return out
    }
}
