package com.nuvio.app.music

import com.nuvio.app.music.engine.data.createMusicHttpClientEngine
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.music.engine.data.model.durationMillis
import com.nuvio.app.music.engine.data.musicIoDispatcher
import com.nuvio.app.music.engine.data.platformMd5Hex
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.encodeURLParameter
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlin.math.min

data class NavidromeConfig(
    val url: String = "",
    val username: String = "",
    val token: String = "",
    val salt: String = ""
) {
    val configured: Boolean
        get() = url.isNotBlank() && username.isNotBlank() && token.isNotBlank() && salt.isNotBlank()
}

data class NavidromeAlbum(
    val id: String,
    val name: String,
    val artist: String,
    val coverArt: String?,
    val songCount: Int
)

data class NavidromePlaylist(
    val id: String,
    val name: String,
    val owner: String?,
    val songCount: Int,
    val coverArt: String?
)

data class NavidromeAlbumDetail(
    val album: NavidromeAlbum,
    val songs: List<Song>
)

data class NavidromePlaylistDetail(
    val playlist: NavidromePlaylist,
    val songs: List<Song>
)

/**
 * A small Subsonic API client for Navidrome.
 *
 * Authentication uses Subsonic's token scheme: a random salt is generated once, the token is
 * MD5(password + salt), and only the token + salt are stored. That keeps the password out of
 * preferences and out of the stream URLs.
 */
object MusicNavidrome {
    private const val PREFS = "nuvio_music_navidrome"
    private const val KEY_URL = "url"
    private const val KEY_USER = "user"
    private const val KEY_TOKEN = "token"
    private const val KEY_SALT = "salt"
    private const val API_VERSION = "1.16.1"
    private const val CLIENT = "Nuvio"

    private val http by lazy {
        HttpClient(createMusicHttpClientEngine()) {
            install(HttpTimeout) {
                requestTimeoutMillis = 45_000
                connectTimeoutMillis = 15_000
                socketTimeoutMillis = 45_000
            }
        }
    }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val _config = MutableStateFlow(NavidromeConfig())
    val config: StateFlow<NavidromeConfig> = _config.asStateFlow()

    fun init() {
        _config.value = NavidromeConfig(
            url = MusicPrefs.getString(PREFS, KEY_URL).orEmpty(),
            username = MusicPrefs.getString(PREFS, KEY_USER).orEmpty(),
            token = MusicPrefs.getString(PREFS, KEY_TOKEN).orEmpty(),
            salt = MusicPrefs.getString(PREFS, KEY_SALT).orEmpty()
        )
    }

    /** Tests the server, then stores only the derived token and salt. */
    suspend fun connect(url: String, username: String, password: String): Result<Unit> {
        val base = normalizeUrl(url)
            .getOrElse { return Result.failure(it) }
        val user = username.trim()
        if (user.isBlank()) return Result.failure(IllegalArgumentException("Enter a username."))
        if (password.isBlank()) return Result.failure(IllegalArgumentException("Enter a password."))
        val salt = newSalt()
        val token = md5(password + salt)
        val candidate = NavidromeConfig(base, user, token, salt)
        return request(candidate, "ping", emptyMap()).map {
            _config.value = candidate
            MusicPrefs.putString(PREFS, KEY_URL, candidate.url)
            MusicPrefs.putString(PREFS, KEY_USER, candidate.username)
            MusicPrefs.putString(PREFS, KEY_TOKEN, candidate.token)
            MusicPrefs.putString(PREFS, KEY_SALT, candidate.salt)
        }
    }

    fun disconnect() {
        _config.value = NavidromeConfig()
        MusicPrefs.clear(PREFS)
    }

    suspend fun albums(limit: Int = 60): Result<List<NavidromeAlbum>> {
        val config = _config.value
        if (!config.configured) return Result.failure(IllegalStateException("Navidrome isn't connected."))
        return request(
            config,
            "getAlbumList2",
            mapOf("type" to "newest", "size" to limit.toString(), "offset" to "0")
        ).map { root ->
            val list = root.obj("albumList2")?.arr("album")
            buildList {
                for (i in 0 until (list?.size ?: 0)) {
                    val item = list?.get(i) as? JsonObject ?: continue
                    add(
                        NavidromeAlbum(
                            id = item.str("id"),
                            name = item.str("name").ifBlank { item.str("title") },
                            artist = item.str("artist"),
                            coverArt = item.str("coverArt").takeIf { it.isNotBlank() },
                            songCount = item.int("songCount", 0)
                        )
                    )
                }
            }
        }
    }

    suspend fun playlists(): Result<List<NavidromePlaylist>> {
        val config = _config.value
        if (!config.configured) return Result.failure(IllegalStateException("Navidrome isn't connected."))
        return request(config, "getPlaylists", emptyMap()).map { root ->
            val list = root.obj("playlists")?.arr("playlist")
            buildList {
                for (i in 0 until (list?.size ?: 0)) {
                    val item = list?.get(i) as? JsonObject ?: continue
                    add(
                        NavidromePlaylist(
                            id = item.str("id"),
                            name = item.str("name"),
                            owner = item.str("owner").takeIf { it.isNotBlank() },
                            songCount = item.int("songCount", 0),
                            coverArt = item.str("coverArt").takeIf { it.isNotBlank() }
                        )
                    )
                }
            }
        }
    }

    suspend fun album(id: String): Result<NavidromeAlbumDetail> {
        val config = _config.value
        if (!config.configured) return Result.failure(IllegalStateException("Navidrome isn't connected."))
        return request(config, "getAlbum", mapOf("id" to id)).map { root ->
            val album = root.obj("album")
                ?: return@map NavidromeAlbumDetail(
                    album = NavidromeAlbum(id, "", "", null, 0),
                    songs = emptyList()
                )
            val songs = album.arr("song").toSongs(config)
            NavidromeAlbumDetail(
                album = NavidromeAlbum(
                    id = album.str("id", id),
                    name = album.str("name").ifBlank { album.str("title") },
                    artist = album.str("artist"),
                    coverArt = album.str("coverArt").takeIf { it.isNotBlank() },
                    songCount = songs.size
                ),
                songs = songs
            )
        }
    }

    suspend fun playlist(id: String): Result<NavidromePlaylistDetail> {
        val config = _config.value
        if (!config.configured) return Result.failure(IllegalStateException("Navidrome isn't connected."))
        return request(config, "getPlaylist", mapOf("id" to id)).map { root ->
            val playlist = root.obj("playlist")
                ?: return@map NavidromePlaylistDetail(
                    playlist = NavidromePlaylist(id, "", null, 0, null),
                    songs = emptyList()
                )
            val songs = playlist.arr("entry").toSongs(config)
            NavidromePlaylistDetail(
                playlist = NavidromePlaylist(
                    id = playlist.str("id", id),
                    name = playlist.str("name"),
                    owner = playlist.str("owner").takeIf { it.isNotBlank() },
                    songCount = songs.size,
                    coverArt = playlist.str("coverArt").takeIf { it.isNotBlank() }
                ),
                songs = songs
            )
        }
    }

    suspend fun scrobble(song: Song, submission: Boolean = true): Result<Unit> {
        val config = _config.value
        if (!config.configured) return Result.success(Unit)
        val id = song.videoId.removePrefix("navidrome:")
        return request(
            config,
            "scrobble",
            mapOf("id" to id, "submission" to submission.toString())
        ).map { }
    }

    suspend fun setStarred(song: Song, starred: Boolean): Result<Unit> {
        val config = _config.value
        if (!config.configured) return Result.success(Unit)
        val id = song.videoId.removePrefix("navidrome:")
        return request(
            config,
            if (starred) "star" else "unstar",
            mapOf("id" to id)
        ).map { }
    }

    fun coverUrl(config: NavidromeConfig, coverId: String?, size: Int = 480): String? {
        if (!config.configured || coverId.isNullOrBlank()) return null
        return apiUrl(
            config,
            "getCoverArt",
            mapOf("id" to coverId, "size" to size.toString())
        )
    }

    private suspend fun request(
        config: NavidromeConfig,
        endpoint: String,
        params: Map<String, String>
    ): Result<JsonObject> = runCatching {
        val url = apiUrl(config, endpoint, params)
        val response = http.get(url) {
            header("User-Agent", "NuvioOne/1.0")
        }
        require(response.status.value in 200..299) {
            "Navidrome returned HTTP ${response.status.value}."
        }
        val body = response.bodyAsText()
        val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()
            ?.obj("subsonic-response")
            ?: error("Navidrome returned an unexpected response.")
        if (root.str("status") != "ok") {
            val message = root.obj("error")?.str("message")
            error(message?.takeIf { it.isNotBlank() } ?: "Navidrome rejected the connection.")
        }
        root
    }

    private fun apiUrl(
        config: NavidromeConfig,
        endpoint: String,
        params: Map<String, String>
    ): String {
        val base = config.url.trimEnd('/')
        val query = linkedMapOf(
            "u" to config.username,
            "t" to config.token,
            "s" to config.salt,
            "v" to API_VERSION,
            "c" to CLIENT,
            "f" to "json"
        ) + params
        val queryString = query.entries.joinToString("&") { (key, value) ->
            "${encode(key)}=${encode(value)}"
        }
        return "$base/rest/$endpoint?$queryString"
    }

    private fun JsonArray?.toSongs(config: NavidromeConfig): List<Song> {
        val songs = mutableListOf<Song>()
        for (i in 0 until (this?.size ?: 0)) {
            val item = this?.get(i) as? JsonObject ?: continue
            val id = item.str("id").takeIf { it.isNotBlank() } ?: continue
            val duration = item.int("duration", 0)
            val cover = item.str("coverArt").takeIf { it.isNotBlank() }
            songs += Song(
                videoId = "navidrome:$id",
                title = item.str("title").ifBlank { "Unknown track" },
                artist = item.str("artist").ifBlank { "Navidrome" },
                thumbnailUrl = coverUrl(config, cover),
                durationText = formatDuration(duration),
                albumId = item.str("albumId").takeIf { it.isNotBlank() },
                albumName = item.str("album").takeIf { it.isNotBlank() },
                localUri = apiUrl(config, "stream", mapOf("id" to id, "format" to "raw"))
            )
        }
        return songs
    }

    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

    private fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray

    private fun JsonObject.str(key: String, fallback: String = ""): String {
        val value = this[key] ?: return fallback
        if (value is JsonNull) return fallback
        return when (value) {
            is JsonPrimitive -> value.content
            else -> value.toString()
        }
    }

    private fun JsonObject.int(key: String, fallback: Int): Int {
        val value = this[key] as? JsonPrimitive ?: return fallback
        return value.intOrNull ?: fallback
    }

    private fun normalizeUrl(raw: String): Result<String> {
        val trimmed = raw.trim().trimEnd('/')
        if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
            return Result.failure(
                IllegalArgumentException("The server URL must start with http:// or https://.")
            )
        }
        return Result.success(trimmed)
    }

    private fun newSalt(): String = musicRandomId().take(16)

    private fun md5(value: String): String = platformMd5Hex(value.encodeToByteArray())

    private fun encode(value: String): String = value.encodeURLParameter()

    private fun formatDuration(seconds: Int): String {
        if (seconds <= 0) return ""
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return if (h > 0) {
            "$h:${m.toString().padStart(2, '0')}:${s.toString().padStart(2, '0')}"
        } else {
            "$m:${s.toString().padStart(2, '0')}"
        }
    }
}

/** Sends Subsonic now-playing and scrobble calls for tracks streamed from Navidrome. */
object MusicNavidromeSync {
    private val initLock = SynchronizedObject()
    private val scope = CoroutineScope(SupervisorJob() + musicIoDispatcher)
    private var started = false
    private var announcedId: String? = null
    private var scrobbledId: String? = null
    private var lastSongId: String? = null
    private var lastPositionMs = 0L

    fun init() {
        synchronized(initLock) {
            MusicNavidrome.init()
            if (started) return@synchronized
            started = true
            scope.launch {
                MusicPlayer.state.collect { state ->
                    if (!MusicNavidrome.config.value.configured) return@collect
                    val song = state.song ?: return@collect
                    if (!song.videoId.startsWith("navidrome:")) return@collect
                    if (song.videoId != lastSongId) {
                        lastSongId = song.videoId
                        announcedId = null
                        scrobbledId = null
                        lastPositionMs = 0L
                    }
                    if (state.positionMs + 5_000L < lastPositionMs) {
                        announcedId = null
                        scrobbledId = null
                    }
                    lastPositionMs = state.positionMs
                    if (state.isPlaying && announcedId != song.videoId) {
                        announcedId = song.videoId
                        MusicNavidrome.scrobble(song, submission = false)
                    }
                    if (scrobbledId == song.videoId || !state.isPlaying) return@collect
                    val duration = state.durationMs.takeIf { it > 0L } ?: song.durationMillis()
                    if (duration < 30_000L) return@collect
                    if (state.positionMs >= min(duration / 2L, 4 * 60_000L)) {
                        scrobbledId = song.videoId
                        MusicNavidrome.scrobble(song, submission = true)
                    }
                }
            }
        }
    }
}
