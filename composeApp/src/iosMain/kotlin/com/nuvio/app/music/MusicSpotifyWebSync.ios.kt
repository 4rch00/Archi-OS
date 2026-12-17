package com.nuvio.app.music

import com.nuvio.app.music.engine.data.YtMusicRepository
import com.nuvio.app.music.engine.data.model.SearchFilter
import com.nuvio.app.music.engine.data.model.SearchResult
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.music.engine.data.musicIoDispatcher
import com.nuvio.app.music.engine.data.sources.TrackMatcher
import com.nuvio.app.music.spotifyweb.SpotifyPlaylist
import com.nuvio.app.music.spotifyweb.SpotifySource
import com.nuvio.app.music.spotifyweb.SpotifyTrack
import com.nuvio.app.music.spotifyweb.SpotifyWebClient
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import nuvio.composeapp.generated.resources.*

/**
 * iOS implementation of the Spotify library sync.
 *
 * Mirrors Android's `MusicSpotifyWebSync`: reads the liked songs and playlists from the signed-in
 * account, matches each track against the shared YouTube Music engine, and writes into
 * [MusicLibrary] on the main dispatcher. Pending work, playlist/track mappings and the miss cache
 * are kept in [MusicPrefs] (NSUserDefaults on iOS) under the same preference name and keys as
 * Android's SharedPreferences store.
 */
actual object MusicSpotifyWebSync {
    private const val PREFS = "nuvio_music_spotify_web_sync"
    private const val KEY_PLAYLIST_MAP = "playlist_map"
    private const val KEY_TRACK_MAP = "track_map"
    private const val KEY_PLAYLIST_COUNTS = "playlist_counts"
    private const val KEY_MISS_CACHE = "miss_cache"
    private const val KEY_LAST_SYNC = "last_sync"
    private const val SOURCE_PREFIX = "web:"
    private const val LIKED_LOCAL_ID = "__spotify_liked__"
    // Searches are anonymous, so start with two in flight and a short gap; a rate-limit answer
    // drops the rest of the run back to one search at a time.
    private const val MATCH_CONCURRENCY = 2
    private const val MATCH_PAUSE_MS = 300L
    private const val SPOTIFY_FETCH_CONCURRENCY = 3
    /** Do not hold a whole large library in memory before matching starts. */
    private const val SPOTIFY_PREFETCH_LIMIT = 12
    private const val MAX_PACE_MS = 2_000L
    private const val SEARCH_TIMEOUT_MS = 8_000L
    private const val RATE_LIMIT_WAIT_MS = 20_000L
    /** A track that YouTube Music had no result for is not searched again for this long. */
    private const val MISS_TTL_MS = 7L * 24 * 60 * 60 * 1000

    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + musicIoDispatcher)
    private val _state = MutableStateFlow(SpotifyWebSyncState())
    actual val state: StateFlow<SpotifyWebSyncState> = _state.asStateFlow()

    /** Adaptive gap between search chunks; raised when YouTube pushes back. */
    @Volatile
    private var paceMs = MATCH_PAUSE_MS

    /** Searches in flight for the next chunk. Drops back to one on a rate limit. */
    @Volatile
    private var matchConcurrency = MATCH_CONCURRENCY

    @Volatile
    private var minPaceMs = MATCH_PAUSE_MS

    private data class PendingTrack(
        val trackKey: String,
        val query: String,
        val target: TrackMatcher.Target,
    )

    /** A search either found a song, definitively had none, or failed in a way worth retrying. */
    private data class SongMatch(
        val song: Song?,
        val definitive: Boolean,
    )

    private data class SyncTotals(
        val playlists: Int,
        val added: Int,
        val seen: Int,
        val liked: Int
    )

    actual fun sync() {
        if (_state.value.busy) return
        _state.value = SpotifyWebSyncState(
            busy = true,
            progress = MusicText.Localized(Res.string.music_spotify_reading_library),
        )
        scope.launch {
            val cookie = MusicSpotifyWebSession.cookie()
            if (cookie.isBlank()) {
                _state.value = SpotifyWebSyncState(
                    error = MusicText.Localized(Res.string.music_spotify_link_first),
                )
                return@launch
            }
            var activeClient: SpotifyWebClient? = null
            val result = runCatching {
                MusicLibrary.init()
                matchConcurrency = MATCH_CONCURRENCY
                minPaceMs = MATCH_PAUSE_MS
                paceMs = minPaceMs
                // Liked Songs are the shared "already have it" set for the whole run. A track
                // in it is not added again to a Spotify playlist, and a match to a different
                // upload of the same recording is still treated as the same liked song.
                val likedIds = MusicLibrary.liked.value.mapTo(mutableSetOf<String>()) { it.videoId }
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
                    .also { activeClient = it }
                val account = client.account().getOrThrow()
                val accountKey = account.name.ifBlank { "spotify" }
                val playlistMap = loadStringMap(MusicPrefs.getString(PREFS, KEY_PLAYLIST_MAP))
                val trackMap = loadTrackMap(MusicPrefs.getString(PREFS, KEY_TRACK_MAP))
                val playlistCounts = loadIntMap(MusicPrefs.getString(PREFS, KEY_PLAYLIST_COUNTS))
                val missCache = loadLongMap(MusicPrefs.getString(PREFS, KEY_MISS_CACHE))
                missCache.entries.removeAll { nowMs() - it.value > MISS_TTL_MS }
                val localIndex = buildLocalIndex()
                val queryHits = HashMap<String, Song>()
                var playlistsSynced = 0
                var tracksSeen = 0
                var tracksAdded = 0
                var likedAdded = 0

                // The Spotify pages themselves are cheap but sequential. Fetch the changed
                // playlists a few at a time while the library is being prepared, so matching
                // does not wait for one round trip per playlist.
                val prefetched = HashMap<String, SpotifyPlaylist>()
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
                                savePlaylistMap(playlistMap)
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
                        savePlaylistMap(playlistMap)
                    }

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
                            handled++
                            return@forEach
                        }
                        val key = trackKey(track)
                        val knownVideoId = known[key]
                        if (knownVideoId != null && knownVideoId in existing) {
                            handled++
                            return@forEach
                        }
                        val indexKey = localIndexKey(track.name, track.artistLine)
                        val localSong = localIndex[indexKey]
                        if (localSong != null) {
                            known[key] = localSong.videoId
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
                        val query = listOf(track.name, track.artistLine)
                            .filter { it.isNotBlank() }
                            .joinToString(" ")
                        val missedAt = missCache[key]
                        if (missedAt != null && nowMs() - missedAt <= MISS_TTL_MS) {
                            handled++
                            return@forEach
                        }
                        val target = Song(
                            videoId = "",
                            title = track.name,
                            artist = track.artistLine,
                            thumbnailUrl = null,
                            durationText = durationTextOf(track.durationMs),
                            albumName = null,
                        ).let(TrackMatcher::targetOf)
                        val searchQuery = TrackMatcher.queries(target).firstOrNull()
                            ?.takeIf { it.isNotBlank() }
                            ?: query
                        pending += PendingTrack(key, searchQuery, target)
                    }

                    var cursor = 0
                    while (cursor < pending.size) {
                        val chunk = pending.subList(
                            cursor,
                            (cursor + matchConcurrency).coerceAtMost(pending.size)
                        )
                        cursor += chunk.size
                        val found = coroutineScope {
                            chunk.map { item ->
                                val cached = queryHits[item.trackKey]
                                async {
                                    if (cached != null) {
                                        item to SongMatch(cached, definitive = true)
                                    } else {
                                        item to searchSong(item.query, item.target)
                                    }
                                }
                            }.awaitAll()
                        }
                        found.forEach { (item, match) ->
                            val song = match.song
                            if (song != null) {
                                missCache.remove(item.trackKey)
                                queryHits[item.trackKey] = song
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
                            } else if (match.definitive) {
                                missCache[item.trackKey] = nowMs()
                            }
                        }
                        if (isLiked && likedBatch.isNotEmpty()) {
                            likedAdded += withContext(Dispatchers.Main) {
                                MusicLibrary.addLikedSongs(likedBatch)
                            }
                            likedBatch.clear()
                        }
                        handled += chunk.size
                        if (handled / 25 != (handled - chunk.size) / 25) {
                            // Keep matches and misses if the app is closed mid-playlist.
                            saveTrackMap(trackMap)
                            saveMissCache(missCache)
                        }
                        _state.value = _state.value.copy(
                            progress = MusicText.Localized(
                                Res.string.music_spotify_progress_tracks,
                                listOf(name, handled.coerceAtMost(playlist.tracks.size), playlist.tracks.size),
                            )
                        )
                        // Back off smoothly when YouTube pushes back, and recover slowly
                        // once it is answering normally again.
                        paceMs = (paceMs * 0.9).toLong().coerceAtLeast(minPaceMs)
                        delay(paceMs)
                    }
                    if (isLiked && likedBatch.isNotEmpty()) {
                        likedAdded += withContext(Dispatchers.Main) {
                            MusicLibrary.addLikedSongs(likedBatch)
                        }
                    }

                    if (!isLiked) {
                        tracksAdded += addedHere
                        playlistsSynced++
                    }
                    if (!isLiked && spotifyCount != null && spotifyCount > 0) {
                        playlistCounts[sourceKey] = spotifyCount
                    }
                    saveTrackMap(trackMap)
                    savePlaylistCounts(playlistCounts)
                    saveMissCache(missCache)
                }

                savePlaylistMap(playlistMap)
                saveTrackMap(trackMap)
                savePlaylistCounts(playlistCounts)
                saveMissCache(missCache)
                MusicPrefs.putLong(PREFS, KEY_LAST_SYNC, nowMs())
                SyncTotals(
                    playlists = playlistsSynced,
                    added = tracksAdded,
                    seen = tracksSeen,
                    liked = likedAdded
                )
            }
            runCatching { activeClient?.close() }

            result.fold(
                onSuccess = { totals ->
                    _state.value = SpotifyWebSyncState(
                        busy = false,
                        result = MusicText.Localized(
                            Res.string.music_spotify_result,
                            listOf(totals.liked, totals.added, totals.playlists),
                        ),
                    )
                },
                onFailure = { error ->
                    _state.value = SpotifyWebSyncState(
                        busy = false,
                        error = error.musicText(Res.string.music_spotify_failed),
                    )
                }
            )
        }
    }

    private suspend fun searchSong(
        query: String,
        target: TrackMatcher.Target,
    ): SongMatch {
        repeat(2) { attempt ->
            val result = runCatching {
                withTimeoutOrNull(SEARCH_TIMEOUT_MS) {
                    YtMusicRepository.search(query, SearchFilter.SONGS)
                }
            }.getOrNull() ?: return SongMatch(song = null, definitive = false)
            val rows = result.getOrNull()
            if (rows != null) {
                val candidates = rows.asSequence()
                    .mapNotNull { item ->
                        when (item) {
                            is SearchResult.TopTrack -> item.song
                            is SearchResult.Track -> item.song
                            else -> null
                        }
                    }
                    .filter { it.videoId.isNotBlank() }
                    .toList()
                // Prefer the recording the matcher is confident about; fall back to the
                // first catalogue track rather than leaving a playable track out.
                val song = TrackMatcher.best(candidates, target)
                    ?: candidates.firstOrNull { !it.isVideo }
                    ?: candidates.firstOrNull()
                return SongMatch(song = song, definitive = true)
            }
            val error = result.exceptionOrNull()
            if (isRateLimit(error)) {
                // Slow the whole run down rather than hammering the same endpoint.
                matchConcurrency = 1
                paceMs = (paceMs * 2).coerceAtMost(MAX_PACE_MS)
                if (attempt == 0) {
                    _state.value = _state.value.copy(
                        progress = MusicText.Localized(
                            Res.string.music_spotify_busy_waiting,
                            listOf((RATE_LIMIT_WAIT_MS / 1000).toInt()),
                        )
                    )
                    delay(RATE_LIMIT_WAIT_MS)
                    return@repeat
                }
                throw MusicTextException(MusicText.Localized(Res.string.music_spotify_rate_limited))
            }
            // A timeout or a transient network error is not a definitive "not on YouTube
            // Music", so do not put it in the miss cache.
            return SongMatch(song = null, definitive = false)
        }
        return SongMatch(song = null, definitive = false)
    }

    private fun isRateLimit(error: Throwable?): Boolean {
        val message = error?.message.orEmpty()
        val lower = message.lowercase()
        return message.contains("403") || message.contains("429") ||
            lower.contains("automated queries") || lower.contains("unusual traffic") ||
            lower.contains("too many requests") || lower.contains("rate limit") ||
            message.contains("<html", ignoreCase = true)
    }

    /** Tracks already in this device's library, so they are added without a search. */
    private fun buildLocalIndex(): Map<String, Song> {
        val index = HashMap<String, Song>()
        fun add(stored: StoredSong) {
            if (stored.title.isBlank() || stored.artist.isBlank() || stored.videoId.isBlank()) return
            val key = localIndexKey(stored.title, stored.artist)
            if (key !in index) index[key] = stored.toSong()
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

    actual fun reset() {
        _state.value = SpotifyWebSyncState()
    }

    private fun trackKey(track: SpotifyTrack): String =
        "${track.name.lowercase().trim()}|${track.artistLine.lowercase().trim()}|${track.durationMs}"

    private fun durationTextOf(durationMs: Long): String? {
        if (durationMs <= 0L) return null
        val seconds = (durationMs / 1000L).toInt()
        return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
    }

    internal fun localIndexKey(title: String, artist: String): String =
        MusicMatchKeys.song(title, artist)

    internal fun normalizeMatchTitle(value: String): String = MusicMatchKeys.titleKey(value)

    internal fun normalizeMatchArtist(value: String): String = MusicMatchKeys.artistKey(value)

    private fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()

    private fun savePlaylistMap(map: Map<String, String>) {
        MusicPrefs.putString(PREFS, KEY_PLAYLIST_MAP, encodeStringMap(map))
    }

    private fun saveTrackMap(map: Map<String, Map<String, String>>) {
        MusicPrefs.putString(PREFS, KEY_TRACK_MAP, encodeTrackMap(map))
    }

    private fun savePlaylistCounts(map: Map<String, Int>) {
        MusicPrefs.putString(PREFS, KEY_PLAYLIST_COUNTS, encodeIntMap(map))
    }

    private fun saveMissCache(map: Map<String, Long>) {
        MusicPrefs.putString(PREFS, KEY_MISS_CACHE, encodeLongMap(map))
    }

    private fun encodeStringMap(map: Map<String, String>): String =
        JsonObject(map.mapValues { (_, value) -> JsonPrimitive(value) }).toString()

    private fun encodeTrackMap(map: Map<String, Map<String, String>>): String =
        JsonObject(
            map.mapValues { (_, tracks) ->
                JsonObject(tracks.mapValues { (_, videoId) -> JsonPrimitive(videoId) })
            }
        ).toString()

    private fun encodeIntMap(map: Map<String, Int>): String =
        JsonObject(map.mapValues { (_, value) -> JsonPrimitive(value) }).toString()

    private fun encodeLongMap(map: Map<String, Long>): String =
        JsonObject(map.mapValues { (_, value) -> JsonPrimitive(value) }).toString()

    private fun parseJsonObject(raw: String?): JsonObject? {
        if (raw.isNullOrBlank()) return null
        return runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
    }

    private fun loadStringMap(raw: String?): MutableMap<String, String> {
        val result = mutableMapOf<String, String>()
        val obj = parseJsonObject(raw) ?: return result
        obj.forEach { (key, value) ->
            val text = (value as? JsonPrimitive)?.contentOrNull
            if (!text.isNullOrBlank()) result[key] = text
        }
        return result
    }

    private fun loadIntMap(raw: String?): MutableMap<String, Int> {
        val result = mutableMapOf<String, Int>()
        val obj = parseJsonObject(raw) ?: return result
        obj.forEach { (key, value) ->
            val primitive = value as? JsonPrimitive
            val number = primitive?.intOrNull ?: primitive?.contentOrNull?.toIntOrNull() ?: 0
            if (number > 0) result[key] = number
        }
        return result
    }

    private fun loadLongMap(raw: String?): MutableMap<String, Long> {
        val result = mutableMapOf<String, Long>()
        val obj = parseJsonObject(raw) ?: return result
        obj.forEach { (key, value) ->
            val primitive = value as? JsonPrimitive
            val number = primitive?.longOrNull ?: primitive?.contentOrNull?.toLongOrNull() ?: 0L
            if (number > 0L) result[key] = number
        }
        return result
    }

    private fun loadTrackMap(raw: String?): MutableMap<String, MutableMap<String, String>> {
        val result = mutableMapOf<String, MutableMap<String, String>>()
        val obj = parseJsonObject(raw) ?: return result
        obj.forEach { (localId, value) ->
            val tracks = value as? JsonObject ?: return@forEach
            val map = mutableMapOf<String, String>()
            tracks.forEach { (key, inner) ->
                val text = (inner as? JsonPrimitive)?.contentOrNull
                if (!text.isNullOrBlank()) map[key] = text
            }
            result[localId] = map
        }
        return result
    }
}
