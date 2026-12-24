package com.nuvio.app.music

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** The streaming services whose libraries can be brought in by signing in on the service's own web player. */
internal enum class MusicService(
    val id: String,
    val label: String,
    /** Where the sign-in window starts. */
    val loginUrl: String,
    /** The sign-in window is only trusted on these hosts (and their subdomains) when it hands over a token. */
    val tokenHosts: List<String>,
) {
    APPLE("apple", "Apple Music", "https://music.apple.com/", listOf("apple.com")),
    TIDAL("tidal", "Tidal", "https://listen.tidal.com/login", listOf("tidal.com")),
}

/** A playlist (or liked collection) on one of those services. */
internal data class ServicePlaylist(
    val id: String,
    val name: String,
    val count: Int?,
    /** The service's favourites: they become Liked Songs here, not a playlist. */
    val liked: Boolean = false,
    /** Everything saved in the service's library; it also goes into Liked Songs, and is not picked unless asked for. */
    val library: Boolean = false,
)

internal data class ServiceTrack(
    val title: String,
    val artist: String,
    val album: String?,
    val durationMs: Long,
    /** The recording's ISRC code when the service gives one; it finds a song whose title is in another script. */
    val isrc: String? = null,
)

/** What reading a service's library can fail with; [signedOut] means the saved session no longer works. */
internal class ServiceException(message: String, val signedOut: Boolean = false) : IOException(message)

internal interface ServiceLibrary {
    val accountName: String?
    suspend fun playlists(): List<ServicePlaylist>
    suspend fun tracks(playlist: ServicePlaylist): List<ServiceTrack>

    /** Sends changes back to the account; null for a library that cannot. */
    val writer: ServiceWriter? get() = null
}

internal data class ServiceSessionState(
    val connected: Boolean = false,
    val accountName: String? = null,
)

/**
 * The tokens the web players of Apple Music and Tidal use, captured from a real sign-in so no password is typed into
 * Nuvio. They live in the same Keystore-backed store as the other Music secrets and are never logged.
 */
internal object MusicServiceSession {
    private const val PREFS_ENCRYPTED = "music_service_accounts_secure"
    private const val PREFS_PLAIN = "music_service_accounts"

    private var prefs: SharedPreferences? = null
    private val _state = MutableStateFlow<Map<String, ServiceSessionState>>(emptyMap())
    val state: StateFlow<Map<String, ServiceSessionState>> = _state.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val store = MusicSecurePreferences.open(context.applicationContext, PREFS_ENCRYPTED, PREFS_PLAIN)
        prefs = store
        _state.value = MusicService.entries.associate { service ->
            service.id to ServiceSessionState(
                connected = store.getString("${service.id}_bearer", null).orEmpty().isNotBlank() ||
                    store.getString("${service.id}_user", null).orEmpty().isNotBlank(),
                accountName = store.getString("${service.id}_name", null)?.takeIf { it.isNotBlank() }
            )
        }
    }

    fun bearer(context: Context, service: MusicService): String {
        init(context)
        return prefs?.getString("${service.id}_bearer", null).orEmpty()
    }

    fun userToken(context: Context, service: MusicService): String {
        init(context)
        return prefs?.getString("${service.id}_user", null).orEmpty()
    }

    fun save(context: Context, service: MusicService, bearer: String, userToken: String, accountName: String?) {
        init(context)
        prefs?.edit()
            ?.putString("${service.id}_bearer", bearer.trim())
            ?.putString("${service.id}_user", userToken.trim())
            ?.putString("${service.id}_name", accountName?.trim().orEmpty())
            ?.apply()
        _state.value = _state.value + (service.id to ServiceSessionState(true, accountName?.trim()?.takeIf { it.isNotBlank() }))
    }

    fun clear(context: Context, service: MusicService) {
        init(context)
        prefs?.edit()
            ?.remove("${service.id}_bearer")
            ?.remove("${service.id}_user")
            ?.remove("${service.id}_name")
            ?.apply()
        _state.value = _state.value + (service.id to ServiceSessionState())
    }
}

/** A small HTTP reader for the services' own web APIs: it waits out rate limits and turns failures into plain messages. */
private object ServiceHttp {
    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followSslRedirects(false)
            .build()
    }

    class Reply(val status: Int, val body: String, val retryAfterSeconds: Long?)

    suspend fun get(url: String, headers: Map<String, String>, service: String): Reply = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.build()
            client.newCall(request).execute().use { response ->
                Reply(response.code, response.body?.string().orEmpty(), response.header("Retry-After")?.trim()?.toLongOrNull())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw ServiceException("Couldn't reach $service. Check your connection and try again.")
        }
    }

    fun parse(body: String): JSONObject? = runCatching { JSONObject(body) }.getOrNull()

    suspend fun getJson(url: String, headers: Map<String, String>, service: String, notFoundAsNull: Boolean = false): JSONObject? {
        repeat(5) { attempt ->
            val reply = get(url, headers, service)
            when {
                reply.status in 200..299 -> return parse(reply.body)
                    ?: throw ServiceException("$service sent something Nuvio couldn't read.")
                reply.status == 429 || reply.status == 502 || reply.status == 503 ->
                    delay((reply.retryAfterSeconds ?: (2L shl attempt)).coerceIn(1, 30) * 1000)
                reply.status == 401 -> throw ServiceException("$service signed you out. Sign in again.", signedOut = true)
                reply.status == 404 && notFoundAsNull -> return null
                reply.status == 403 -> throw ServiceException("$service refused the request.")
                else -> throw ServiceException("$service answered with an error (${reply.status}).")
            }
        }
        throw ServiceException("$service is busy. Try again in a few minutes.")
    }
}

private fun JSONObject.str(key: String): String? = optString(key, "").takeIf { it.isNotBlank() }

private fun JSONObject.objOrNull(key: String): JSONObject? = optJSONObject(key)

private fun JSONObject.list(key: String): List<JSONObject> {
    val array = optJSONArray(key) ?: return emptyList()
    return (0 until array.length()).mapNotNull { array.optJSONObject(it) }
}

private fun jwtClaims(token: String): JSONObject? = runCatching {
    val payload = token.split('.').getOrNull(1) ?: return null
    JSONObject(String(Base64.decode(payload, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)))
}.getOrNull()

/** Checks the tokens a sign-in captured against the service, and opens its library when they work. */
internal object MusicServiceConnector {
    const val DESKTOP_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"

    private const val APPLE_HOST = "https://amp-api.music.apple.com"
    private const val TIDAL_API = "https://api.tidal.com/v1"
    private val tidalCountries = listOf("US", "GB", "DE", "NO")

    @Volatile
    private var webDeveloperToken: String? = null

    suspend fun connect(service: MusicService, bearer: String, userToken: String): Result<ServiceLibrary> = runCatching {
        when (service) {
            MusicService.APPLE -> connectApple(bearer, userToken)
            MusicService.TIDAL -> connectTidal(bearer)
        }
    }

    // ---------- Apple Music ----------

    fun appleHeaders(developerToken: String, userToken: String) = mapOf(
        "Authorization" to "Bearer $developerToken",
        "Media-User-Token" to userToken,
        "Origin" to "https://music.apple.com",
        "Referer" to "https://music.apple.com/",
        "Accept" to "application/json",
    )

    private suspend fun connectApple(bearer: String, userToken: String): ServiceLibrary {
        if (userToken.isBlank()) throw ServiceException("Apple Music hasn't finished signing in yet.")
        val candidates = listOfNotNull(bearer.takeIf { it.isNotBlank() }, webDeveloperToken(userToken))
        for (developerToken in candidates.distinct()) {
            val headers = appleHeaders(developerToken, userToken)
            val reply = ServiceHttp.get("$APPLE_HOST/v1/me/storefront", headers, "Apple Music")
            when (reply.status) {
                200 -> {
                    val front = ServiceHttp.parse(reply.body)?.list("data")?.firstOrNull()
                    val name = front?.objOrNull("attributes")?.str("name") ?: front?.str("id")?.uppercase()
                    return AppleLibrary(headers, name?.let { "Apple Music ($it)" }, front?.str("id") ?: "us")
                }
                408, 429, in 500..599 -> throw ServiceException("Apple Music is busy. Try again in a moment.")
            }
        }
        throw ServiceException("Apple Music didn't accept the sign-in. Try again.")
    }

    /** Apple's public web player carries a developer token in its script; used when the sign-in gave only the user token. */
    private suspend fun webDeveloperToken(userToken: String): String? {
        webDeveloperToken?.takeIf { jwtExpiryMs(it) > System.currentTimeMillis() + 60_000L }?.let { return it }
        val webHeaders = mapOf("User-Agent" to DESKTOP_USER_AGENT, "Accept-Language" to "en-US,en;q=0.9")
        val page = runCatching { ServiceHttp.get("https://music.apple.com/us/new", webHeaders, "Apple Music") }.getOrNull()
            ?.takeIf { it.status in 200..299 } ?: return null
        val scripts = Regex("""/assets/index(?:-legacy)?[~-][a-zA-Z0-9_-]+\.js""").findAll(page.body).map { it.value }.distinct()
        for (path in scripts) {
            val script = runCatching { ServiceHttp.get("https://music.apple.com$path", webHeaders, "Apple Music") }.getOrNull()
                ?.takeIf { it.status in 200..299 } ?: continue
            val token = Regex("""eyJ[a-zA-Z0-9_-]+\.eyJ[a-zA-Z0-9_-]+\.[a-zA-Z0-9_-]+""").findAll(script.body)
                .map { it.value }
                .filter { jwtExpiryMs(it) > System.currentTimeMillis() + 60_000L }
                .sortedByDescending { jwtClaims(it)?.toString()?.contains("AMPWebPlay") == true }
                .firstOrNull()
            if (token != null) {
                webDeveloperToken = token
                return token
            }
        }
        return null
    }

    private fun jwtExpiryMs(jwt: String): Long = (jwtClaims(jwt)?.optLong("exp", 0L) ?: 0L) * 1000L

    // ---------- Tidal ----------

    private suspend fun connectTidal(bearer: String): ServiceLibrary {
        if (bearer.isBlank()) throw ServiceException("Tidal hasn't finished signing in yet.")
        val auth = mapOf("Authorization" to "Bearer $bearer")
        val session = ServiceHttp.get("$TIDAL_API/sessions", auth, "Tidal")
        if (session.status == 429) throw ServiceException("Tidal is busy. Try again in a moment.")
        val parsed = if (session.status == 200) ServiceHttp.parse(session.body) else null
        val claims = jwtClaims(bearer)
        val userId = parsed?.opt("userId")?.toString()?.takeIf { it.isNotBlank() && it != "null" }
            ?: claims?.opt("uid")?.toString()?.takeIf { it.isNotBlank() && it != "null" }
            ?: claims?.optString("sub")?.takeIf { it.isNotBlank() }
            ?: tidalUserFromMe(auth)
            ?: throw ServiceException("Tidal didn't accept the sign-in. Try again.")
        val country = parsed?.str("countryCode")
            ?: claims?.str("cc")?.takeIf { tidalCountryWorks(auth, userId, it) }
            ?: tidalCountries.firstOrNull { tidalCountryWorks(auth, userId, it) }
            ?: throw ServiceException("Tidal didn't accept the sign-in. Try again.")
        return TidalLibrary(auth, userId, country, tidalName(auth, userId, country))
    }

    private suspend fun tidalUserFromMe(auth: Map<String, String>): String? {
        val me = runCatching { ServiceHttp.get("$TIDAL_API/users/me", auth, "Tidal") }.getOrNull() ?: return null
        if (me.status != 200) return null
        val obj = ServiceHttp.parse(me.body) ?: return null
        return obj.opt("id")?.toString()?.takeIf { it.isNotBlank() && it != "null" }
            ?: obj.opt("userId")?.toString()?.takeIf { it.isNotBlank() && it != "null" }
    }

    private suspend fun tidalCountryWorks(auth: Map<String, String>, userId: String, country: String): Boolean =
        runCatching { ServiceHttp.get("$TIDAL_API/users/$userId/playlists?limit=1&countryCode=$country", auth, "Tidal") }
            .getOrNull()?.status == 200

    private suspend fun tidalName(auth: Map<String, String>, userId: String, country: String): String? {
        val reply = runCatching { ServiceHttp.get("$TIDAL_API/users/$userId?countryCode=$country", auth, "Tidal") }.getOrNull()
        if (reply == null || reply.status != 200) return null
        val obj = ServiceHttp.parse(reply.body) ?: return null
        val full = listOfNotNull(obj.str("firstName"), obj.str("lastName")).joinToString(" ")
        return full.ifBlank { obj.str("username") ?: obj.str("nickname") }
    }
}

private const val LIBRARY_SONGS_ID = "apple:library-songs"

private class AppleLibrary(
    private val headers: Map<String, String>,
    override val accountName: String?,
    private val storefront: String,
) : ServiceLibrary {
    private val host = "https://amp-api.music.apple.com"

    override val writer: ServiceWriter = AppleWriter(headers, storefront)

    override suspend fun playlists(): List<ServicePlaylist> {
        val out = mutableListOf<ServicePlaylist>()
        forEachPage("$host/v1/me/library/playlists?limit=100") { item ->
            val id = item.str("id") ?: return@forEachPage
            val attributes = item.objOrNull("attributes")
            val name = attributes?.str("name") ?: "Untitled playlist"
            val favorites = attributes != null && (
                attributes.optBoolean("isFavoriteSongs", false) ||
                    name.trim().equals("Favorite Songs", ignoreCase = true) ||
                    name.trim().equals("Favourite Songs", ignoreCase = true)
                )
            out += ServicePlaylist(id = id, name = name, count = null, liked = favorites)
        }
        // favourites first, as the other services list their liked songs first, then the whole saved library
        val sorted = out.sortedBy { if (it.liked) 0 else 1 }.toMutableList()
        sorted.add(
            sorted.indexOfLast { it.liked } + 1,
            ServicePlaylist(id = LIBRARY_SONGS_ID, name = "Library songs", count = null, liked = true, library = true)
        )
        return sorted
    }

    override suspend fun tracks(playlist: ServicePlaylist): List<ServiceTrack> {
        val tracks = mutableListOf<ServiceTrack>()
        val url = if (playlist.library) {
            "$host/v1/me/library/songs?limit=100&include=catalog"
        } else {
            "$host/v1/me/library/playlists/${playlist.id}/tracks?limit=100&include=catalog"
        }
        forEachPage(url) { item ->
            val attributes = item.objOrNull("attributes") ?: return@forEachPage
            val title = attributes.str("name") ?: return@forEachPage
            tracks += ServiceTrack(
                title = title,
                artist = attributes.str("artistName").orEmpty(),
                album = attributes.str("albumName"),
                durationMs = attributes.optLong("durationInMillis", 0L),
                isrc = attributes.str("isrc")
                    ?: item.objOrNull("relationships")?.objOrNull("catalog")?.list("data")?.firstOrNull()
                        ?.objOrNull("attributes")?.str("isrc"),
            )
        }
        return tracks
    }

    /** Apple pages with a relative "next"; an empty playlist answers 404 instead of an empty list. */
    private suspend fun forEachPage(firstUrl: String, onItem: (JSONObject) -> Unit) {
        var next: String? = firstUrl
        var pages = 0
        while (next != null && pages++ < 400) {
            val page = ServiceHttp.getJson(next, headers, "Apple Music", notFoundAsNull = true) ?: return
            page.list("data").forEach(onItem)
            next = page.str("next")?.takeIf { it.startsWith("/v1/") }?.let { path ->
                host + path + if ("limit=" in path) "" else (if ('?' in path) "&" else "?") + "limit=100"
            }
        }
    }
}

private class TidalLibrary(
    private val headers: Map<String, String>,
    private val userId: String,
    private val country: String,
    override val accountName: String?,
) : ServiceLibrary {
    private val api = "https://api.tidal.com/v1"
    private val likedId = "tidal:favorites"

    override val writer: ServiceWriter = TidalWriter(headers, userId, country)

    override suspend fun playlists(): List<ServicePlaylist> {
        val likedTotal = ServiceHttp.getJson(
            "$api/users/$userId/favorites/tracks?limit=1&countryCode=$country", headers, "Tidal"
        )?.optInt("totalNumberOfItems", 0)
        val out = mutableListOf(ServicePlaylist(likedId, "Tidal favorites", likedTotal, liked = true))
        val seen = HashSet<String>()
        forEachPage("$api/users/$userId/playlists?countryCode=$country", 50) { item ->
            item.toPlaylist()?.takeIf { seen.add(it.id) }?.let { out += it }
        }
        forEachPage("$api/users/$userId/favorites/playlists?countryCode=$country", 50) { entry ->
            entry.objOrNull("item")?.toPlaylist()?.takeIf { seen.add(it.id) }?.let { out += it }
        }
        return out
    }

    override suspend fun tracks(playlist: ServicePlaylist): List<ServiceTrack> {
        val url = if (playlist.liked) {
            "$api/users/$userId/favorites/tracks?countryCode=$country&order=DATE&orderDirection=DESC"
        } else {
            "$api/playlists/${playlist.id}/items?countryCode=$country"
        }
        val tracks = mutableListOf<ServiceTrack>()
        forEachPage(url, 100) { entry ->
            // playlists can hold music videos too; only tracks have an album
            val type = entry.str("type")
            if (type != null && type != "track") return@forEachPage
            val track = entry.objOrNull("item") ?: return@forEachPage
            val title = track.str("title") ?: return@forEachPage
            val version = track.str("version")
            val artists = track.list("artists").mapNotNull { it.str("name") }.joinToString(", ")
                .ifEmpty { track.objOrNull("artist")?.str("name").orEmpty() }
            tracks += ServiceTrack(
                title = if (version != null && !title.contains(version, ignoreCase = true)) "$title ($version)" else title,
                artist = artists,
                album = track.objOrNull("album")?.str("title"),
                durationMs = track.optLong("duration", 0L) * 1000L,
                isrc = track.str("isrc"),
            )
        }
        return tracks
    }

    private fun JSONObject.toPlaylist(): ServicePlaylist? {
        val id = str("uuid") ?: return null
        return ServicePlaylist(id = id, name = str("title") ?: "Untitled playlist", count = optInt("numberOfTracks", -1).takeIf { it >= 0 })
    }

    /** Offset paging until the reported total, or an empty page. */
    private suspend fun forEachPage(baseUrl: String, pageSize: Int, onItem: (JSONObject) -> Unit) {
        var offset = 0
        var pages = 0
        while (pages++ < 400) {
            val page = ServiceHttp.getJson("$baseUrl&limit=$pageSize&offset=$offset", headers, "Tidal", notFoundAsNull = true) ?: return
            val items = page.list("items")
            items.forEach(onItem)
            offset += items.size
            val total = if (page.has("totalNumberOfItems")) page.optInt("totalNumberOfItems", -1) else -1
            if (items.isEmpty() || (total >= 0 && offset >= total)) return
        }
    }
}
