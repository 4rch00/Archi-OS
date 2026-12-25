package com.nuvio.tv.music

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.music.bitchord.data.model.Song
import com.nuvio.tv.R
import com.nuvio.tv.core.util.withAppLocale
import java.io.IOException
import java.security.MessageDigest
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** The signed-in Libre.fm account: its name and the session key Libre.fm gave. The password is never kept. */
data class LibreFmConfig(
    val username: String = "",
    val sessionKey: String = "",
    val enabled: Boolean = false,
    /** Libre.fm no longer accepts the session, so the listener has to sign in again. */
    val expired: Boolean = false
) {
    val configured: Boolean get() = sessionKey.isNotBlank() && !expired
}

private fun md5(text: String): String = MessageDigest.getInstance("MD5")
    .digest(text.toByteArray(Charsets.UTF_8))
    .joinToString("") { "%02x".format(it) }

/** What Libre.fm takes instead of a password: `md5(username + md5(password))`. */
internal fun libreFmAuthToken(username: String, password: String): String = md5(username + md5(password))

/** When a song counts as listened to: past half of it or four minutes, whichever comes first, if it is 30 seconds or more. */
internal class ListenWatch {
    enum class Step { STARTED, LISTENED }

    private var songId: String? = null
    private var positionMs = 0L
    private var announced = false
    private var counted = false

    fun update(id: String, atMs: Long, durationMs: Long, playing: Boolean): Step? {
        // another song, or the same one from the top again, is a new listen
        if (id != songId || atMs + 5_000L < positionMs) {
            songId = id
            announced = false
            counted = false
        }
        positionMs = atMs
        if (!playing) return null
        if (!announced) {
            announced = true
            return Step.STARTED
        }
        if (counted || durationMs < 30_000L || atMs < min(durationMs / 2L, 240_000L)) return null
        counted = true
        return Step.LISTENED
    }
}

/** Libre.fm scrobbling. Libre.fm speaks Last.fm's language at its own address, so [MusicScrobbler] sends the calls. */
object MusicLibreFm {
    private const val TAG = "MusicLibreFm"
    private const val SECURE_PREFS = "nuvio_music_librefm_secure"
    private const val PLAIN_PREFS = "nuvio_music_librefm_plain"
    private const val KEY_USERNAME = "username"
    private const val KEY_SESSION = "session_key"
    private const val KEY_ENABLED = "enabled"
    private const val ENDPOINT = "https://libre.fm/2.0/"

    // Libre.fm gives out no application keys: any 32 characters do. Calls are signed with the matching secret all the same.
    private const val API_KEY = "4e0c7b1e6a2d4f8b9c3a5d7e1f2b6a90"
    private const val API_SECRET = "9b3f5d1a7c2e4086b1d9e3a5c7f20d48"

    private val _config = MutableStateFlow(LibreFmConfig())
    val config: StateFlow<LibreFmConfig> = _config.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var prefs: SharedPreferences? = null

    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val store = MusicSecurePreferences.open(context.applicationContext, SECURE_PREFS, PLAIN_PREFS)
        prefs = store
        _config.value = LibreFmConfig(
            username = store.getString(KEY_USERNAME, "").orEmpty(),
            sessionKey = store.getString(KEY_SESSION, "").orEmpty(),
            enabled = store.getBoolean(KEY_ENABLED, false)
        )
        observePlayback()
    }

    /** Signs in and turns it on. A failure carries a sentence the screen can show. */
    suspend fun login(context: Context, username: String, password: String): Result<String> = withContext(Dispatchers.IO) {
        val text = context.withAppLocale()
        val name = username.trim()
        if (name.isBlank() || password.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException(text.getString(R.string.music_librefm_both)))
        }
        // Some accounts only match with the name in lowercase, so that is tried second.
        var refused: ScrobbleRefused? = null
        for (candidate in listOf(name, name.lowercase()).distinct()) {
            try {
                val session = JSONObject(
                    send(
                        "auth.getMobileSession",
                        mapOf("username" to candidate, "authToken" to libreFmAuthToken(candidate, password))
                    )
                ).getJSONObject("session")
                val account = session.optString("name").ifBlank { name }
                save(context, LibreFmConfig(account, session.getString("key"), enabled = true))
                return@withContext Result.success(account)
            } catch (error: ScrobbleRefused) {
                refused = error
                // 4 is a wrong name or password; nothing else changes with the name's spelling
                if (error.code != 4) break
            } catch (_: IOException) {
                return@withContext Result.failure(IOException(text.getString(R.string.music_librefm_unreachable)))
            } catch (_: Exception) {
                break
            }
        }
        val said = refused?.takeIf { it.code !in setOf(4, 6, 9) }?.message
        Result.failure(IOException(said ?: text.getString(R.string.music_librefm_bad_login)))
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        init(context)
        if (enabled && !_config.value.configured) return
        save(context, _config.value.copy(enabled = enabled))
    }

    fun logout(context: Context) {
        init(context)
        _config.value = LibreFmConfig()
        prefs?.edit()?.clear()?.apply()
    }

    private fun save(context: Context, next: LibreFmConfig) {
        init(context)
        _config.value = next
        prefs?.edit()
            ?.putString(KEY_USERNAME, next.username)
            ?.putString(KEY_SESSION, next.sessionKey)
            ?.putBoolean(KEY_ENABLED, next.enabled)
            ?.apply()
    }

    private fun observePlayback() {
        scope.launch {
            val watch = ListenWatch()
            MusicPlayer.state.collect { state ->
                val config = _config.value
                if (!config.enabled || !config.configured) return@collect
                val song = state.song ?: return@collect
                when (watch.update(song.videoId, state.positionMs, state.durationMs, state.isPlaying)) {
                    ListenWatch.Step.STARTED -> report("track.updateNowPlaying", song, emptyMap())
                    ListenWatch.Step.LISTENED -> report(
                        "track.scrobble",
                        song,
                        mapOf(
                            "timestamp" to ((System.currentTimeMillis() - state.positionMs) / 1000L).toString(),
                            "duration" to (state.durationMs / 1000L).toString()
                        )
                    )
                    null -> Unit
                }
            }
        }
    }

    private fun report(method: String, song: Song, extra: Map<String, String>) {
        try {
            send(
                method,
                buildMap {
                    put("sk", _config.value.sessionKey)
                    put("artist", song.artist.withoutChannelHandles())
                    put("track", song.title)
                    song.albumName?.takeIf { it.isNotBlank() }?.let { put("album", it) }
                    putAll(extra)
                }
            )
        } catch (error: Exception) {
            // 9 is a session that no longer counts
            if (error is ScrobbleRefused && error.code == 9) _config.value = _config.value.copy(expired = true)
            Log.w(TAG, "$method failed: ${error.javaClass.simpleName}")
        }
    }

    private fun send(method: String, params: Map<String, String>): String =
        MusicScrobbler.execute(params + mapOf("method" to method, "api_key" to API_KEY), API_SECRET, ENDPOINT, "Libre.fm")
}
