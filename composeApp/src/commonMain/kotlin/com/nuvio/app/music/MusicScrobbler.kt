package com.nuvio.app.music

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.music.engine.data.createMusicHttpClientEngine
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.music.engine.data.musicIoDispatcher
import com.nuvio.app.music.engine.data.platformMd5Hex
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.parameters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.math.min
import kotlin.time.Clock

/**
 * The signed-in Last.fm account. The app key and shared secret that sign requests come from the
 * build (see [MusicBuildConfig.LASTFM_API_KEY]), so the only thing stored here is the username and the
 * session key Last.fm returned at login.
 */
data class LastFmConfig(
    val username: String = "",
    val sessionKey: String = "",
    val enabled: Boolean = false
) {
    val configured: Boolean get() = sessionKey.isNotBlank()

    /** False when this build was compiled without Last.fm API credentials. */
    val available: Boolean
        get() = MusicBuildConfig.LASTFM_API_KEY.isNotBlank() && MusicBuildConfig.LASTFM_SECRET.isNotBlank()
}

/**
 * Last.fm scrobbling for the Music section.
 *
 * The user signs in with their Last.fm username and password once; [login] exchanges those for a
 * session key through `auth.getMobileSession` and stores only that key. A track is scrobbled once
 * it passes half its duration (or four minutes, whichever comes first) and is at least 30 seconds
 * long.
 */
object MusicScrobbler {
    private const val TAG = "MusicScrobbler"
    /** Pre-encryption file; read once by [MusicPrefs.openSecure] and then removed. */
    private const val LEGACY_PREFS = "nuvio_music_lastfm"
    private const val SECURE_PREFS = "nuvio_music_lastfm_secure"
    private const val PLAIN_PREFS = "nuvio_music_lastfm_plain"
    private const val KEY_USERNAME = "username"
    private const val KEY_SESSION = "session_key"
    private const val KEY_ENABLED = "enabled"
    private const val ENDPOINT = "https://ws.audioscrobbler.com/2.0/"

    private val _config = MutableStateFlow(LastFmConfig())
    val config: StateFlow<LastFmConfig> = _config.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + musicIoDispatcher)
    private val http by lazy {
        HttpClient(createMusicHttpClientEngine()) {
            install(HttpTimeout) {
                requestTimeoutMillis = 20_000
                connectTimeoutMillis = 15_000
                socketTimeoutMillis = 20_000
            }
        }
    }
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private var initialized = false
    private var started = false
    private var announcedId: String? = null
    private var scrobbledId: String? = null
    private var lastSongId: String? = null
    private var lastPositionMs = 0L

    fun init() {
        if (initialized) return
        initialized = true
        MusicPrefs.openSecure(SECURE_PREFS, PLAIN_PREFS, LEGACY_PREFS)
        val username = MusicPrefs.getString(SECURE_PREFS, KEY_USERNAME).orEmpty()
        // Older builds stored a session key without an account name. That key was signed with a
        // different app credential and can no longer be used, so don't pretend it is signed in.
        val storedKey = MusicPrefs.getString(SECURE_PREFS, KEY_SESSION).orEmpty()
        val sessionKey = storedKey.takeIf { username.isNotBlank() }.orEmpty()
        _config.value = LastFmConfig(
            username = username,
            sessionKey = sessionKey,
            enabled = MusicPrefs.getBoolean(SECURE_PREFS, KEY_ENABLED, false)
        )
        if (sessionKey.isBlank() && storedKey.isNotBlank()) {
            MusicPrefs.remove(SECURE_PREFS, KEY_SESSION)
            MusicPrefs.remove(SECURE_PREFS, KEY_ENABLED)
        }
        if (!started) {
            started = true
            observePlayback()
        }
    }

    /**
     * Signs in with Last.fm and enables scrobbling.
     *
     * Returns the account name on success, or a failure carrying the message Last.fm returned.
     */
    suspend fun login(username: String, password: String): Result<String> {
        val apiKey = MusicBuildConfig.LASTFM_API_KEY.trim()
        val secret = MusicBuildConfig.LASTFM_SECRET.trim()
        if (apiKey.isBlank() || secret.isBlank()) {
            return Result.failure(
                IllegalStateException("Last.fm login isn't configured for this build.")
            )
        }
        val name = username.trim()
        if (name.isBlank() || password.isBlank()) {
            return Result.failure(
                IllegalArgumentException("Enter your Last.fm username and password.")
            )
        }
        return runCatching {
            val body = execute(
                params = linkedMapOf(
                    "method" to "auth.getMobileSession",
                    "api_key" to apiKey,
                    "username" to name,
                    "password" to password
                ),
                secret = secret
            )
            val root = json.parseToJsonElement(body) as? JsonObject
            val session = root?.get("session") as? JsonObject
            val account = session.str("name").takeIf { it.isNotBlank() } ?: name
            val key = session.str("key")
            check(key.isNotBlank()) { "Last.fm didn't return a session key." }
            saveSession(account, key, enabled = true)
            account
        }
    }

    fun setEnabled(enabled: Boolean) {
        if (enabled && !_config.value.configured) return
        init()
        val updated = _config.value.copy(enabled = enabled)
        _config.value = updated
        MusicPrefs.putBoolean(SECURE_PREFS, KEY_ENABLED, enabled)
        announcedId = null
        scrobbledId = null
    }

    fun logout() {
        init()
        _config.value = LastFmConfig()
        MusicPrefs.clear(SECURE_PREFS)
        announcedId = null
        scrobbledId = null
    }

    private fun saveSession(username: String, sessionKey: String, enabled: Boolean) {
        init()
        val updated = LastFmConfig(
            username = username,
            sessionKey = sessionKey,
            enabled = enabled
        )
        _config.value = updated
        MusicPrefs.putString(SECURE_PREFS, KEY_USERNAME, updated.username)
        MusicPrefs.putString(SECURE_PREFS, KEY_SESSION, updated.sessionKey)
        MusicPrefs.putBoolean(SECURE_PREFS, KEY_ENABLED, updated.enabled)
        announcedId = null
        scrobbledId = null
    }

    private fun observePlayback() {
        scope.launch {
            MusicPlayer.state.collect { state ->
                val config = _config.value
                if (!config.enabled || !config.configured) return@collect
                val song = state.song ?: return@collect
                if (song.videoId != lastSongId) {
                    lastSongId = song.videoId
                    lastPositionMs = 0L
                    announcedId = null
                    scrobbledId = null
                }
                if (state.positionMs + 5_000L < lastPositionMs) {
                    // A manual seek to the top (or repeat-one) is a fresh listen.
                    announcedId = null
                    scrobbledId = null
                }
                lastPositionMs = state.positionMs
                if (state.isPlaying && announcedId != song.videoId) {
                    announcedId = song.videoId
                    scrobbledId = null
                    updateNowPlaying(config, song)
                }
                if (scrobbledId == song.videoId || !state.isPlaying) return@collect
                val duration = state.durationMs
                if (duration < 30_000L) return@collect
                val threshold = min(duration / 2L, 4 * 60_000L)
                if (state.positionMs >= threshold) {
                    scrobbledId = song.videoId
                    scrobble(config, song, duration)
                }
            }
        }
    }

    private suspend fun updateNowPlaying(config: LastFmConfig, song: Song) {
        val params = linkedMapOf(
            "method" to "track.updateNowPlaying",
            "api_key" to MusicBuildConfig.LASTFM_API_KEY,
            "sk" to config.sessionKey,
            "artist" to song.artist,
            "track" to song.title
        )
        song.albumName?.takeIf { it.isNotBlank() }?.let { params["album"] = it }
        song.trackNumber?.let { params["trackNumber"] = it.toString() }
        post(params)
    }

    private suspend fun scrobble(config: LastFmConfig, song: Song, durationMs: Long) {
        val params = linkedMapOf(
            "method" to "track.scrobble",
            "api_key" to MusicBuildConfig.LASTFM_API_KEY,
            "sk" to config.sessionKey,
            "artist" to song.artist,
            "track" to song.title,
            "timestamp" to (Clock.System.now().toEpochMilliseconds() / 1000L).toString(),
            "duration" to (durationMs / 1000L).coerceAtLeast(1L).toString()
        )
        song.albumName?.takeIf { it.isNotBlank() }?.let { params["album"] = it }
        song.trackNumber?.let { params["trackNumber"] = it.toString() }
        post(params)
    }

    private suspend fun post(params: Map<String, String>) {
        val secret = MusicBuildConfig.LASTFM_SECRET
        if (secret.isBlank()) return
        runCatching { execute(params, secret) }
            .onFailure { InAppLogger.warn(TAG, "${params["method"]} failed: ${it.message}") }
    }

    /**
     * Sends one signed call and returns its body.
     *
     * Last.fm reports failures inside a 200 response as `{"error":..,"message":..}`, so those are
     * turned into exceptions to keep both login errors and scrobble logs readable.
     */
    private suspend fun execute(params: Map<String, String>, secret: String): String {
        val signed = params.toMutableMap()
        signed["api_sig"] = signature(params, secret)
        val response = http.post(ENDPOINT) {
            header("User-Agent", "NuvioOne/1.0")
            contentType(ContentType.Application.FormUrlEncoded)
            setBody(
                FormDataContent(
                    parameters {
                        signed.forEach { (key, value) -> append(key, value) }
                        append("format", "json")
                    }
                )
            )
        }
        val code = response.status.value
        val body = response.bodyAsText()
        // Last.fm reports credential failures as HTTP 403 with an error object in the body;
        // read that first so the TV shows "Authentication Failed" rather than just "HTTP 403".
        if (body.contains("\"error\"")) {
            val error = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()
            val message = error.str("message")
                .ifBlank { "Last.fm rejected the request." }
            throw IOException(message)
        }
        if (code !in 200..299) {
            throw IOException("Last.fm returned HTTP $code.")
        }
        return body
    }

    private fun JsonObject?.str(key: String): String =
        (this?.get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()

    /**
     * Last.fm's signature is MD5 over the alphabetically sorted `key + value` pairs followed by
     * the shared secret. The `format` and `callback` keys are never part of it.
     */
    internal fun signature(params: Map<String, String>, secret: String): String {
        val raw = params.entries.sortedBy { it.key }.joinToString("") { (key, value) -> key + value } +
            secret
        return platformMd5Hex(raw.encodeToByteArray())
    }
}
