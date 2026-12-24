package com.nuvio.app.music

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.*
import org.json.JSONObject
import java.io.IOException
import java.security.MessageDigest

/**
 * The signed-in Libre.fm account. Only the account name and the session key Libre.fm returned at
 * login are kept; the password is never stored.
 */
data class LibreFmConfig(
    val username: String = "",
    val sessionKey: String = "",
    val enabled: Boolean = false,
    /** Libre.fm no longer accepts the saved session, so the user has to sign in again. */
    val sessionExpired: Boolean = false
) {
    val configured: Boolean get() = sessionKey.isNotBlank()
}

/**
 * Libre.fm authenticates mobile apps with a token instead of a password:
 * `md5(username + md5(password))`, both as lowercase hex.
 */
internal fun libreFmAuthToken(username: String, password: String): String =
    md5Hex(username + md5Hex(password))

private fun md5Hex(text: String): String =
    MessageDigest.getInstance("MD5")
        .digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

/** Reads the account name and session key out of an `auth.getMobileSession` answer. */
internal fun parseLibreFmSession(body: String, fallbackName: String): Pair<String, String> {
    val session = JSONObject(body).getJSONObject("session")
    val key = session.getString("key")
    require(key.isNotBlank()) { "Libre.fm returned an empty session." }
    val name = session.optString("name").takeIf { it.isNotBlank() } ?: fallbackName
    return name to key
}

/**
 * Libre.fm scrobbling for the Music section.
 *
 * Libre.fm speaks the Last.fm 2.0 API at https://libre.fm/2.0/, so it shares the send, queue and
 * retry code in [ScrobbleService] and the play rules in [ScrobbleRules] with Last.fm (see
 * [MusicScrobbler]). The player's events reach it through [MusicScrobbler.onTrackEvent] and the
 * playback watcher there, so nothing else needs to call it.
 *
 * Sign-in sends the user's username and password once, as a token, and keeps only the session key
 * in encrypted preferences. Listens that cannot be sent wait in an offline queue in the same
 * encrypted store and are retried with growing waits.
 */
object MusicLibreFm {
    private const val SECURE_PREFS = "nuvio_music_librefm_secure"
    private const val PLAIN_PREFS = "nuvio_music_librefm_plain"
    private const val KEY_USERNAME = "username"
    private const val KEY_SESSION = "session_key"
    private const val KEY_ENABLED = "enabled"
    private const val ENDPOINT = "https://libre.fm/2.0/"

    // Libre.fm doesn't issue application keys; any 32-character key is accepted. Requests are
    // still signed the usual way with the matching secret.
    private const val API_KEY = "4e0c7b1e6a2d4f8b9c3a5d7e1f2b6a90"
    private const val API_SECRET = "9b3f5d1a7c2e4086b1d9e3a5c7f20d48"

    private val _config = MutableStateFlow(LibreFmConfig())
    val config: StateFlow<LibreFmConfig> = _config.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var prefs: SharedPreferences? = null

    private val service = ScrobbleService(
        label = "Libre.fm",
        endpoint = ENDPOINT,
        apiKey = { API_KEY },
        secret = { API_SECRET },
        sessionKey = { _config.value.sessionKey },
        isActive = { isActive(_config.value) },
        queue = ScrobbleQueue({ prefs }),
        scope = scope,
        onSessionExpired = { markSessionExpired() }
    )

    /** What [MusicScrobbler] drives with the player's events. */
    internal val target: ScrobbleTarget = object : ScrobbleTarget {
        override val active: Boolean get() = isActive(_config.value)
        override val tracker: ListenTracker get() = service.tracker
        override fun handle(event: TrackEvent) {
            if (active) service.handle(event)
        }
    }

    private fun isActive(config: LibreFmConfig): Boolean =
        config.enabled && config.configured && !config.sessionExpired

    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val store = MusicSecurePreferences.open(context.applicationContext, SECURE_PREFS, PLAIN_PREFS)
        prefs = store
        val username = store.getString(KEY_USERNAME, "").orEmpty()
        val sessionKey = store.getString(KEY_SESSION, "").orEmpty().takeIf { username.isNotBlank() }.orEmpty()
        _config.value = LibreFmConfig(
            username = username,
            sessionKey = sessionKey,
            enabled = sessionKey.isNotBlank() && store.getBoolean(KEY_ENABLED, false)
        )
        // Anything left in the queue from an earlier run goes out now.
        service.flush()
    }

    /**
     * Signs in with Libre.fm and turns scrobbling on.
     *
     * Returns the account name on success. A failure carries a [MusicTextException] the screen can
     * show as it is.
     */
    suspend fun login(context: Context, username: String, password: String): Result<String> =
        withContext(Dispatchers.IO) {
            val name = username.trim()
            if (name.isBlank() || password.isBlank()) {
                return@withContext Result.failure(
                    MusicTextException(MusicText.Localized(Res.string.music_int_librefm_enter_both))
                )
            }
            try {
                // Some accounts only match with the name written in lowercase, so try that second.
                var lastError: Throwable? = null
                for (candidate in listOf(name, name.lowercase()).distinct()) {
                    try {
                        val body = service.call(
                            linkedMapOf(
                                "method" to "auth.getMobileSession",
                                "api_key" to API_KEY,
                                "username" to candidate,
                                "authToken" to libreFmAuthToken(candidate, password)
                            )
                        )
                        val (account, key) = parseLibreFmSession(body, name)
                        saveSession(context, account, key)
                        return@withContext Result.success(account)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: ScrobbleApiException) {
                        lastError = error
                        // Error 4 is "wrong name or password"; anything else will not change with the name.
                        if (error.code != 4) break
                    }
                }
                Result.failure(friendlyLoginError(lastError))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Result.failure(friendlyLoginError(error))
            }
        }

    private fun friendlyLoginError(error: Throwable?): Throwable = when {
        error is ScrobbleApiException && (error.code == 4 || error.code == 6 || error.code == 9) ->
            MusicTextException(MusicText.Localized(Res.string.music_int_librefm_bad_login))
        error is ScrobbleApiException -> error
        error is IOException ->
            MusicTextException(MusicText.Localized(Res.string.music_int_librefm_unreachable))
        error != null -> error
        else -> MusicTextException(MusicText.Localized(Res.string.music_int_librefm_bad_login))
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        init(context)
        if (enabled && !_config.value.configured) return
        _config.value = _config.value.copy(enabled = enabled)
        prefs?.edit()?.putBoolean(KEY_ENABLED, enabled)?.apply()
        service.tracker.reset()
        if (enabled) service.flush()
    }

    fun logout(context: Context) {
        init(context)
        _config.value = LibreFmConfig()
        prefs?.edit()?.clear()?.apply()
        service.clearQueue()
        service.tracker.reset()
    }

    private fun saveSession(context: Context, username: String, sessionKey: String) {
        init(context)
        _config.value = LibreFmConfig(username = username, sessionKey = sessionKey, enabled = true)
        prefs?.edit()
            ?.putString(KEY_USERNAME, username)
            ?.putString(KEY_SESSION, sessionKey)
            ?.putBoolean(KEY_ENABLED, true)
            ?.apply()
        service.tracker.reset()
        service.flush()
    }

    private fun markSessionExpired() {
        _config.value = _config.value.copy(sessionExpired = true)
    }
}
