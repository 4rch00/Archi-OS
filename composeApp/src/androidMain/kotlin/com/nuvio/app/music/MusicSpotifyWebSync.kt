package com.nuvio.app.music

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.music.spotifyweb.SpotifySource
import com.nuvio.app.music.spotifyweb.SpotifyTrack
import com.nuvio.app.music.spotifyweb.SpotifyWebClient
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.*
import org.json.JSONObject

data class SpotifyWebSyncState(
    val busy: Boolean = false,
    val progress: MusicText? = null,
    val result: MusicText? = null,
    val error: MusicText? = null,
    /** Songs the last sync could not match, which the listener can settle one by one. */
    val unmatched: List<UnmatchedSong> = emptyList(),
)

/**
 * Copies the linked Spotify account's playlists and Liked Songs into the local Music library,
 * using the desktop-style `sp_dc` web-player client. Matching is the same YouTube Music search
 * the public playlist import uses; re-syncing reuses the local playlists made last time.
 */
object MusicSpotifyWebSync {
    private const val PREFS = "nuvio_music_spotify_web_sync"
    private const val KEY_PLAYLIST_MAP = "playlist_map"
    private const val KEY_TRACK_MAP = "track_map"
    private const val KEY_PLAYLIST_COUNTS = "playlist_counts"
    private const val KEY_MISS_CACHE = "miss_cache"
    private const val KEY_LAST_SYNC = "last_sync"
    private const val SOURCE_PREFIX = "web:"
    private const val SOURCE_LABEL = "Spotify"
    /** The id this sync has in [MusicImportTracker]. */
    private const val IMPORT_ID = "spotify-account"
    private const val LIKED_LOCAL_ID = "__spotify_liked__"
    /** The list of missed songs held for the picker stops here; the counts on the imported playlists do not. */
    private const val MAX_MISSES_KEPT = 500
    private const val SPOTIFY_FETCH_CONCURRENCY = 3
    /** Do not hold a whole large library in memory before matching starts. */
    private const val SPOTIFY_PREFETCH_LIMIT = 12
    /** A track that YouTube Music had no result for is not searched again for this long. */
    private const val MISS_TTL_MS = 7L * 24 * 60 * 60 * 1000

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(SpotifyWebSyncState())
    val state: StateFlow<SpotifyWebSyncState> = _state.asStateFlow()

    private class PendingTrack(
        val trackKey: String,
        val wanted: MusicImportMatcher.Wanted,
    )

    /**
     * How matching has gone for the playlist being synced, kept outside the sync body so a cancelled
     * or failed run can still record what it reached.
     */
    private class PlaylistTally {
        var localId: String? = null
        var matched = 0
        var missed = 0

        fun reset(id: String? = null) {
            localId = id
            matched = 0
            missed = 0
        }
    }

    private data class SyncTotals(
        val playlists: Int,
        val added: Int,
        val seen: Int,
        val liked: Int
    )

    fun sync(context: Context) {
        if (_state.value.busy) return
        val app = context.applicationContext
        _state.value = SpotifyWebSyncState(
            busy = true,
            progress = MusicText.Localized(Res.string.music_spotify_reading_library),
        )
        MusicImportTracker.begin(IMPORT_ID, name = "", source = SOURCE_LABEL)
        val tally = PlaylistTally()
        val misses = ArrayList<UnmatchedSong>()
        MusicAccountData.init(app)
        val slot = MusicAccountData.slot.value
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val cookie = MusicSpotifyWebSession.cookie(app)
            if (cookie.isBlank()) {
                _state.value = SpotifyWebSyncState(
                    error = MusicText.Localized(Res.string.music_spotify_link_first),
                )
                return@launch
            }
            val result = runCatching {
                MusicLibrary.init(app)
                // the same search steps and pacing as the other account imports
                val pacer = MusicServiceSync.Pacer()
                // Liked Songs are the shared "already have it" set for the whole run. A track
                // in it is not added again to a Spotify playlist, and a match to a different
                // upload of the same recording is still treated as the same liked song.
                val likedIds = MusicLibrary.liked.value.mapTo(mutableSetOf()) { it.videoId }
                fun identityOf(title: String, artist: String): String? =
                    if (title.isBlank() || artist.isBlank()) null
                    else MusicMatchKeys.song(title, artist)
                val likedKeys = MusicLibrary.liked.value
                    .mapNotNullTo(mutableSetOf()) { identityOf(it.title, it.artist) }
                fun noteLiked(song: Song) {
                    likedIds += song.videoId
                    identityOf(song.title, song.artist)?.let { likedKeys += it }
                }
                fun isAlreadyLiked(song: Song): Boolean {
                    if (song.videoId in likedIds) return true
                    val key = identityOf(song.title, song.artist) ?: return false
                    return key in likedKeys
                }
                val client = SpotifyWebClient.connect(cookie, requireSignedIn = true).getOrThrow()
                val account = client.account().getOrThrow()
                val accountKey = account.name.ifBlank { "spotify" }
                val store = app.getSharedPreferences(MusicAccountData.name(PREFS, slot), Context.MODE_PRIVATE)
                val playlistMap = loadStringMap(store.getString(KEY_PLAYLIST_MAP, null))
                val trackMap = loadTrackMap(store.getString(KEY_TRACK_MAP, null))
                val playlistCounts = loadIntMap(store.getString(KEY_PLAYLIST_COUNTS, null))
                val missCache = loadLongMap(store.getString(KEY_MISS_CACHE, null))
                missCache.entries.removeAll { System.currentTimeMillis() - it.value > MISS_TTL_MS }
                val localIndex = buildLocalIndex()
                val queryHits = ConcurrentHashMap<String, Song>()
                // what earlier imports found, from any service, and what the listener picked by hand
                val importMatches = MusicImportMatches.get(app)
                var playlistsSynced = 0
                var tracksSeen = 0
                var tracksAdded = 0
                var likedAdded = 0

                // The Spotify pages themselves are cheap but sequential. Fetch the changed
                // playlists a few at a time while the library is being prepared, so matching
                // does not wait for one round trip per playlist.
                val prefetched = ConcurrentHashMap<String, com.nuvio.app.music.spotifyweb.SpotifyPlaylist>()
                val fetchTargets = account.library.filter { entry ->
                    val isLiked = entry.source is SpotifySource.Liked
                    if (isLiked) return@filter true
                    val sourceKey = "$SOURCE_PREFIX$accountKey:${entry.source.key}"
                    val mappedLocal = playlistMap[sourceKey]
                    val localExists = mappedLocal != null &&
                        MusicLibrary.playlists.value.any { it.id == mappedLocal }
                    val spotifyCount = entry.count
                    !(localExists && spotifyCount != null && spotifyCount > 0 &&
                        playlistCounts[sourceKey] == spotifyCount)
                }.take(SPOTIFY_PREFETCH_LIMIT)
                for (chunk in fetchTargets.chunked(SPOTIFY_FETCH_CONCURRENCY)) {
                    val fetched = coroutineScope {
                        chunk.map { entry ->
                            async {
                                val sourceKey = "$SOURCE_PREFIX$accountKey:${entry.source.key}"
                                val playlist = if (entry.source is SpotifySource.Liked) {
                                    client.liked()
                                } else {
                                    client.playlist(entry.source.key)
                                }
                                sourceKey to playlist
                            }
                        }.awaitAll()
                    }
                    fetched.forEach { (sourceKey, playlist) ->
                        playlist.getOrNull()?.let { prefetched[sourceKey] = it }
                    }
                }

                account.library.forEachIndexed { index, entry ->
                    val isLiked = entry.source is SpotifySource.Liked
                    val sourceKey = "$SOURCE_PREFIX$accountKey:${entry.source.key}"
                    val name = if (isLiked) {
                        "Spotify Liked Songs"
                    } else {
                        entry.name.ifBlank { "Spotify playlist" }
                    }
                    currentCoroutineContext().ensureActive()
                    tally.reset()
                    MusicImportTracker.progress(IMPORT_ID, 0, 0, name)
                    _state.value = _state.value.copy(
                        progress = MusicText.Localized(
                            Res.string.music_spotify_progress_item,
                            listOf(name, index + 1, account.library.size),
                        )
                    )

                    // Earlier builds put Spotify Liked Songs in a local playlist. Move those
                    // songs into the app's real Liked Songs and remove the old playlist.
                    if (isLiked) {
                        val oldLikedPlaylist = playlistMap[sourceKey]
                        if (oldLikedPlaylist != null) {
                            val old = MusicLibrary.playlists.value
                                .firstOrNull { it.id == oldLikedPlaylist }
                            if (old != null) {
                                withContext(Dispatchers.Main) {
                                    MusicLibrary.addLikedSongs(old.songs.map { it.toSong() })
                                    MusicLibrary.deletePlaylist(old.id)
                                }
                                old.songs.forEach { noteLiked(it.toSong()) }
                                playlistMap.remove(sourceKey)
                                store.edit()
                                    .putString(KEY_PLAYLIST_MAP, JSONObject(playlistMap).toString())
                                    .apply()
                            }
                        }
                    }

                    val mappedLocal = playlistMap[sourceKey]
                    val localExists = !isLiked && mappedLocal != null &&
                        MusicLibrary.playlists.value.any { it.id == mappedLocal }
                    val spotifyCount = entry.count
                    // Unchanged on Spotify and already local: no need to fetch or search it again.
                    if (!isLiked && localExists && spotifyCount != null && spotifyCount > 0 &&
                        playlistCounts[sourceKey] == spotifyCount
                    ) {
                        playlistsSynced++
                        // Made before imports were tracked: it belongs on the Imported page too.
                        // Its stored counts, if any, are kept.
                        mappedLocal?.let { localId ->
                            withContext(Dispatchers.Main) {
                                MusicLibrary.markImported(localId, SOURCE_LABEL, matched = null, notFound = null)
                            }
                        }
                        return@forEachIndexed
                    }

                    val playlist = prefetched.remove(sourceKey) ?: if (isLiked) {
                        client.liked().getOrThrow()
                    } else {
                        client.playlist(entry.source.key).getOrThrow()
                    }
                    if (playlist.tracks.isEmpty()) return@forEachIndexed

                    val localId = if (isLiked) {
                        LIKED_LOCAL_ID
                    } else {
                        ensureLocalPlaylist(name, sourceKey, playlistMap)
                    }
                    if (!isLiked) {
                        tally.reset(localId)
                        store.edit()
                            .putString(KEY_PLAYLIST_MAP, JSONObject(playlistMap).toString())
                            .apply()
                    }
                    MusicImportTracker.progress(IMPORT_ID, 0, playlist.tracks.size, name)

                    val existing = if (isLiked) {
                        likedIds
                    } else {
                        withContext(Dispatchers.Main) {
                            MusicLibrary.playlists.value
                                .firstOrNull { it.id == localId }
                                ?.songs
                                ?.mapTo(mutableSetOf()) { it.videoId }
                                ?: mutableSetOf()
                        }
                    }
                    val known = trackMap.getOrPut(localId) { mutableMapOf() }
                    var addedHere = 0
                    var handled = 0
                    val pending = ArrayList<PendingTrack>()
                    val likedBatch = ArrayList<Song>()

                    // Cheap pass first: tracks already mapped or already in the library do not
                    // need a YouTube search at all.
                    playlist.tracks.forEach { track ->
                        tracksSeen++
                        if (track.local || track.name.isBlank()) {
                            tally.missed++
                            handled++
                            return@forEach
                        }
                        val key = trackKey(track)
                        val knownVideoId = known[key]
                        if (knownVideoId != null && knownVideoId in existing) {
                            tally.matched++
                            handled++
                            return@forEach
                        }
                        val indexKey = localIndexKey(track.name, track.artistLine)
                        val trackSeconds = MusicImportMatches.secondsOf(track.durationMs)
                        val localSong = importMatches.pinned(track.name, track.artistLine)
                            ?: localIndex[indexKey]
                            ?: importMatches.remembered(track.name, track.artistLine, trackSeconds)
                        if (localSong != null) {
                            known[key] = localSong.videoId
                            tally.matched++
                            if (isAlreadyLiked(localSong)) {
                                handled++
                                return@forEach
                            }
                            if (existing.add(localSong.videoId)) {
                                if (isLiked) {
                                    likedBatch += localSong
                                    noteLiked(localSong)
                                } else {
                                    withContext(Dispatchers.Main) {
                                        MusicLibrary.addToPlaylist(localId, localSong)
                                    }
                                }
                                addedHere++
                            }
                            handled++
                            return@forEach
                        }
                        val missedAt = missCache[key]
                        if (missedAt != null && System.currentTimeMillis() - missedAt <= MISS_TTL_MS) {
                            tally.missed++
                            noteMissed(misses, track.name, track.artistLine, if (isLiked) null else name, if (isLiked) null else localId)
                            handled++
                            return@forEach
                        }
                        pending += PendingTrack(
                            key,
                            MusicImportMatcher.Wanted(
                                title = track.name,
                                artist = track.artistLine,
                                album = null,
                                durationSec = track.durationMs.takeIf { it > 0L }?.let { it / 1000.0 },
                                isrc = null,
                            )
                        )
                    }

                    MusicImportTracker.progress(
                        IMPORT_ID,
                        handled.coerceAtMost(playlist.tracks.size),
                        playlist.tracks.size
                    )
                    var cursor = 0
                    try {
                    while (cursor < pending.size) {
                        currentCoroutineContext().ensureActive()
                        val chunk = pending.subList(
                            cursor,
                            (cursor + pacer.concurrency).coerceAtMost(pending.size)
                        )
                        cursor += chunk.size
                        val found = coroutineScope {
                            chunk.map { item ->
                                async {
                                    val cached = queryHits[item.trackKey]
                                    if (cached != null) {
                                        item to MusicServiceSync.Match(cached, definitive = true)
                                    } else {
                                        item to MusicServiceSync.searchSong(item.wanted, pacer)
                                    }
                                }
                            }.awaitAll()
                        }
                        found.forEach { (item, match) ->
                            val song = match.song
                            if (song != null) {
                                tally.matched++
                                missCache.remove(item.trackKey)
                                queryHits[item.trackKey] = song
                                importMatches.remember(item.wanted.title, item.wanted.artist, item.wanted.durationSec, song)
                                known[item.trackKey] = song.videoId
                                if (isAlreadyLiked(song)) return@forEach
                                if (existing.add(song.videoId)) {
                                    if (isLiked) {
                                        likedBatch += song
                                        noteLiked(song)
                                    } else {
                                        withContext(Dispatchers.Main) {
                                            MusicLibrary.addToPlaylist(localId, song)
                                        }
                                    }
                                    addedHere++
                                }
                            } else {
                                tally.missed++
                                noteMissed(misses, item.wanted.title, item.wanted.artist, if (isLiked) null else name, if (isLiked) null else localId)
                                if (match.definitive) {
                                    missCache[item.trackKey] = System.currentTimeMillis()
                                }
                            }
                        }
                        if (isLiked && likedBatch.isNotEmpty()) {
                            likedAdded += withContext(Dispatchers.Main) {
                                MusicLibrary.inSlot(slot) { MusicLibrary.addImportedLikes(likedBatch) } ?: 0
                            }
                            likedBatch.clear()
                        }
                        // a long run of songs that could not be searched at all means YouTube is refusing everything
                        var refused = false
                        found.forEach { (_, match) -> if (pacer.noteSearched(match.searched)) refused = true }
                        if (pacer.exhausted) refused = true
                        if (refused) {
                            throw MusicTextException(
                                MusicText.Localized(
                                    if (pacer.strikes > 0) Res.string.music_spotify_rate_limited else Res.string.music_spotify_failed
                                )
                            )
                        }
                        handled += chunk.size
                        if (handled / 25 != (handled - chunk.size) / 25) {
                            // Keep matches and misses if the app is closed mid-playlist.
                            store.edit()
                                .putString(KEY_TRACK_MAP, JSONObject(trackMap).toString())
                                .putString(KEY_MISS_CACHE, JSONObject(missCache).toString())
                                .apply()
                        }
                        MusicImportTracker.progress(
                            IMPORT_ID,
                            handled.coerceAtMost(playlist.tracks.size),
                            playlist.tracks.size
                        )
                        _state.value = _state.value.copy(
                            progress = MusicText.Localized(
                                Res.string.music_spotify_progress_tracks,
                                listOf(name, handled.coerceAtMost(playlist.tracks.size), playlist.tracks.size),
                            )
                        )
                    }
                    } finally {
                        // a run that stops part way keeps what it matched, so the next run starts where this one stopped
                        withContext(NonCancellable) {
                            importMatches.flush()
                            store.edit()
                                .putString(KEY_TRACK_MAP, JSONObject(trackMap).toString())
                                .putString(KEY_MISS_CACHE, JSONObject(missCache).toString())
                                .apply()
                        }
                    }
                    if (isLiked && likedBatch.isNotEmpty()) {
                        likedAdded += withContext(Dispatchers.Main) {
                            MusicLibrary.inSlot(slot) { MusicLibrary.addImportedLikes(likedBatch) } ?: 0
                        }
                    }

                    if (!isLiked) {
                        tracksAdded += addedHere
                        playlistsSynced++
                        withContext(Dispatchers.Main) {
                            MusicLibrary.markImported(
                                localId,
                                SOURCE_LABEL,
                                matched = tally.matched,
                                notFound = tally.missed
                            )
                        }
                        tally.reset()
                    }
                    if (!isLiked && spotifyCount != null && spotifyCount > 0) {
                        playlistCounts[sourceKey] = spotifyCount
                    }
                    store.edit()
                        .putString(KEY_TRACK_MAP, JSONObject(trackMap).toString())
                        .putString(KEY_PLAYLIST_COUNTS, JSONObject(playlistCounts).toString())
                        .putString(KEY_MISS_CACHE, JSONObject(missCache).toString())
                        .apply()
                }

                store.edit()
                    .putString(KEY_PLAYLIST_MAP, JSONObject(playlistMap).toString())
                    .putString(KEY_TRACK_MAP, JSONObject(trackMap).toString())
                    .putString(KEY_PLAYLIST_COUNTS, JSONObject(playlistCounts).toString())
                    .putString(KEY_MISS_CACHE, JSONObject(missCache).toString())
                    .putLong(KEY_LAST_SYNC, System.currentTimeMillis())
                    .apply()
                SyncTotals(
                    playlists = playlistsSynced,
                    added = tracksAdded,
                    seen = tracksSeen,
                    liked = likedAdded
                )
            }

            // A run that stopped part way (cancelled, or ended by an error) keeps the songs already
            // added in their playlist. Record how far it got, so the Imported page tells the truth.
            if (result.isFailure) {
                tally.localId?.let { localId ->
                    withContext(NonCancellable + Dispatchers.Main) {
                        MusicLibrary.markImported(
                            localId,
                            SOURCE_LABEL,
                            matched = tally.matched,
                            notFound = tally.missed,
                            stopped = true
                        )
                    }
                }
            }
            result.fold(
                onSuccess = { totals ->
                    MusicImportHistory.record(app, SOURCE_LABEL, ImportOutcome.DONE)
                    _state.value = SpotifyWebSyncState(
                        busy = false,
                        result = MusicText.Localized(
                            Res.string.music_spotify_result,
                            listOf(totals.liked, totals.added, totals.playlists),
                        ),
                        unmatched = misses.toList(),
                    )
                },
                onFailure = { error ->
                    MusicImportHistory.record(
                        app,
                        SOURCE_LABEL,
                        if (error is CancellationException) ImportOutcome.STOPPED else ImportOutcome.FAILED
                    )
                    _state.value = if (error is CancellationException) {
                        SpotifyWebSyncState(
                            busy = false,
                            result = MusicText.Localized(Res.string.music_imported_cancelled_kept),
                            unmatched = misses.toList(),
                        )
                    } else {
                        SpotifyWebSyncState(
                            busy = false,
                            error = error.musicText(Res.string.music_spotify_failed),
                            unmatched = misses.toList(),
                        )
                    }
                }
            )
        }
        job.invokeOnCompletion { MusicImportTracker.end(IMPORT_ID) }
        MusicImportTracker.attach(IMPORT_ID, job)
        job.start()
    }

    /**
     * Stops the running account sync. The job is cancelled and ends within one search chunk. Songs
     * already added stay in their playlist, which is marked as stopped early; nothing is removed.
     * Returns false when no sync was running.
     */
    fun cancel(): Boolean = MusicImportTracker.cancel(IMPORT_ID)

    private fun noteMissed(misses: MutableList<UnmatchedSong>, title: String, artist: String, playlist: String?, playlistId: String?) {
        if (misses.size < MAX_MISSES_KEPT) misses += UnmatchedSong(title, artist, playlist, playlistId)
    }

    /** The listener chose [song] for a track the sync could not match: pinned, and added where it was missed from. */
    suspend fun resolveMissed(context: Context, miss: UnmatchedSong, song: Song) {
        MusicServiceSync.applyPick(context, miss, song)
        _state.value = _state.value.copy(unmatched = _state.value.unmatched - miss)
    }

    /** Tracks already in this device's library, so they are added without a search. */
    private fun buildLocalIndex(): Map<String, Song> {
        val index = HashMap<String, Song>()
        fun add(stored: StoredSong) {
            if (stored.title.isBlank() || stored.artist.isBlank() || stored.videoId.isBlank()) return
            index.putIfAbsent(localIndexKey(stored.title, stored.artist), stored.toSong())
        }
        MusicLibrary.liked.value.forEach(::add)
        MusicLibrary.recents.value.forEach(::add)
        MusicLibrary.playlists.value.forEach { playlist ->
            playlist.songs.forEach(::add)
        }
        return index
    }

    private suspend fun ensureLocalPlaylist(
        name: String,
        sourceKey: String,
        playlistMap: MutableMap<String, String>
    ): String {
        val mapped = playlistMap[sourceKey]
        if (mapped != null && MusicLibrary.playlists.value.any { it.id == mapped }) return mapped
        val playlist = withContext(Dispatchers.Main) {
            MusicLibrary.createPlaylist(name)
        }
        playlistMap[sourceKey] = playlist.id
        return playlist.id
    }

    fun reset() {
        _state.value = SpotifyWebSyncState()
    }

    /** The result on the page was for the last account's library. A running sync has been told to stop. */
    internal fun accountChanged() {
        if (!_state.value.busy) reset()
    }

    private fun trackKey(track: SpotifyTrack): String =
        "${track.name.lowercase().trim()}|${track.artistLine.lowercase().trim()}|${track.durationMs}"

    internal fun localIndexKey(title: String, artist: String): String =
        MusicMatchKeys.song(title, artist)

    internal fun normalizeMatchTitle(value: String): String = MusicMatchKeys.titleKey(value)

    internal fun normalizeMatchArtist(value: String): String = MusicMatchKeys.artistKey(value)

    private fun loadStringMap(raw: String?): MutableMap<String, String> {
        val result = mutableMapOf<String, String>()
        if (raw.isNullOrBlank()) return result
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return result
        json.keys().forEach { key ->
            json.optString(key).takeIf { it.isNotBlank() }?.let { result[key] = it }
        }
        return result
    }

    private fun loadIntMap(raw: String?): MutableMap<String, Int> {
        val result = mutableMapOf<String, Int>()
        if (raw.isNullOrBlank()) return result
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return result
        json.keys().forEach { key ->
            val value = json.optInt(key, 0)
            if (value > 0) result[key] = value
        }
        return result
    }

    private fun loadLongMap(raw: String?): MutableMap<String, Long> {
        val result = mutableMapOf<String, Long>()
        if (raw.isNullOrBlank()) return result
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return result
        json.keys().forEach { key ->
            val value = json.optLong(key, 0L)
            if (value > 0) result[key] = value
        }
        return result
    }

    private fun loadTrackMap(raw: String?): MutableMap<String, MutableMap<String, String>> {
        val result = mutableMapOf<String, MutableMap<String, String>>()
        if (raw.isNullOrBlank()) return result
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return result
        json.keys().forEach { localId ->
            val tracks = json.optJSONObject(localId) ?: return@forEach
            val map = mutableMapOf<String, String>()
            tracks.keys().forEach { key ->
                tracks.optString(key).takeIf { it.isNotBlank() }?.let { map[key] = it }
            }
            result[localId] = map
        }
        return result
    }
}
