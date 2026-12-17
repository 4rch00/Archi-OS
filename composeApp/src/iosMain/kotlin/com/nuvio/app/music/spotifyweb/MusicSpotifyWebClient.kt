package com.nuvio.app.music.spotifyweb

import com.nuvio.app.music.engine.data.createMusicHttpClientEngine
import com.nuvio.app.music.engine.data.musicIoDispatcher
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlin.io.encoding.Base64
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * iOS port of the desktop-style Spotify web-player client (Android: `MusicSpotifyWebClient.kt`).
 *
 * Replaces OkHttp with the shared Ktor client ([createMusicHttpClientEngine]) and Android's
 * `javax.crypto`/`android.util.Base64` with pure-Kotlin HMAC-SHA1 and the stdlib Base64 decoder.
 * Cookies are handled explicitly: the shell request reads the `sp_t` cookie from `Set-Cookie`,
 * and the token request sends only the `sp_t` and `sp_dc` cookies in its `Cookie` header. Ktor's
 * Darwin engine clears the session cookie storage, so no implicit shell cookies leak into the
 * token request. The request/response shapes, query hashes, payloads and error messages mirror
 * Android.
 */
@Serializable
internal data class SpotifyTrack(
    val name: String,
    val artists: List<String> = emptyList(),
    val local: Boolean = false,
    val art: String? = null,
    val durationMs: Long = 0L,
) {
    val artistLine: String get() = artists.joinToString(", ")
}

internal data class SpotifyPlaylist(
    val name: String,
    val tracks: List<SpotifyTrack>,
    val skipped: Int,
)

internal sealed interface SpotifySource {
    data class Playlist(val id: String) : SpotifySource
    data object Liked : SpotifySource

    val key: String
        get() = when (this) {
            is Playlist -> id
            Liked -> "liked"
        }

    companion object {
        fun parse(link: String): SpotifySource? {
            val value = link.trim()
            if (value.isBlank()) return null
            if (value.endsWith("/collection/tracks") || value.equals("liked", true) || value.equals("liked songs", true)) {
                return Liked
            }
            if (value.startsWith("spotify:playlist:")) {
                return value.removePrefix("spotify:playlist:").takeIf(::validId)?.let { Playlist(it) }
            }
            val id = runCatching { playlistIdFromUrl(value) }.getOrNull()
            if (id != null) return id.takeIf(::validId)?.let { Playlist(it) }
            return value.takeIf(::validId)?.let { Playlist(it) }
        }

        private fun playlistIdFromUrl(value: String): String? {
            val schemeEnd = value.indexOf("://")
            if (schemeEnd <= 0) return null
            val scheme = value.substring(0, schemeEnd).lowercase()
            if (scheme != "http" && scheme != "https") return null
            val afterScheme = value.substring(schemeEnd + 3)
            val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
            val host = authority.substringAfterLast('@').substringBefore(':').lowercase()
            if (host != "open.spotify.com" && host != "www.open.spotify.com") return null
            val path = afterScheme.substringAfter('/', "").substringBefore('?').substringBefore('#')
            val parts = path.split('/').filter { it.isNotBlank() && !it.startsWith("intl-") }
            return if (parts.size == 2 && parts[0] == "playlist") parts[1] else null
        }

        private fun validId(value: String): Boolean =
            value.length == 22 && value.all { it.isLetterOrDigit() }
    }
}

internal data class SpotifyEntry(
    val source: SpotifySource,
    val name: String,
    val owner: String,
    val count: Int?,
    val art: String?,
)

internal data class SpotifyAccount(
    val name: String,
    val library: List<SpotifyEntry>,
)

internal class SpotifyWebClient private constructor(
    private val accessToken: String,
    private val clientToken: String,
    private val clientVersion: String,
    private val hashes: Map<String, String>,
    private val signedIn: Boolean,
    private val http: HttpClient,
) {
    private val json = Json { ignoreUnknownKeys = true }

    val isSignedIn: Boolean get() = signedIn

    suspend fun account(): Result<SpotifyAccount> = withContext(musicIoDispatcher) {
        runCatching {
            val profile = attemptOrNull { query("profileAttributes", JsonObject(emptyMap())) }
            val name = profile?.obj("data")?.obj("me")?.obj("profile")?.string("name").orEmpty()
            val libraryResults = attemptOrNull { library() }.orEmpty()
            val library = if (libraryResults.isNotEmpty()) libraryResults else webApiPlaylists()
            val entries = library.toMutableList()
            if (entries.none { it.source == SpotifySource.Liked }) {
                val count = attemptOrNull {
                    query("fetchLibraryTracks", buildJsonObjectMap("offset" to 0, "limit" to 1))
                        .obj("data")?.obj("me")?.obj("library")?.obj("tracks")?.int("totalCount")
                }
                entries.add(0, SpotifyEntry(SpotifySource.Liked, "Liked Songs", "", count, null))
            }
            SpotifyAccount(name, entries)
        }
    }

    suspend fun playlist(linkOrId: String, onProgress: suspend (Int, Int) -> Unit = { _, _ -> }): Result<SpotifyPlaylist> =
        withContext(musicIoDispatcher) {
            runCatching {
                val source = SpotifySource.parse(linkOrId) ?: error("That isn't a Spotify playlist link.")
                if (source is SpotifySource.Liked) error("Use Liked Songs for the collection/tracks link.")
                val id = (source as SpotifySource.Playlist).id
                val first = page(id, 0, PageSize)
                val name = first.string("name")?.trim()?.takeIf { it.isNotBlank() }
                    ?: error("Spotify returned no playlist name.")
                val total = first.obj("content")?.int("totalCount") ?: 0
                val items = first.obj("content")?.array("items")?.toMutableList() ?: mutableListOf()
                onProgress(items.size, maxOf(total, items.size))
                val offsets = (PageSize..maxOf(total, items.size) step PageSize).toList()
                val pages: List<Pair<Int, List<JsonObject>>> = coroutineScope {
                    offsets.map { offset ->
                        async<Pair<Int, List<JsonObject>>> {
                            try {
                                offset to (page(id, offset, PageSize).obj("content")?.array("items") ?: emptyList())
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                offset to emptyList()
                            }
                        }
                    }.awaitAll()
                }
                var done = items.size
                pages.sortedBy { it.first }.forEach { (_, more) ->
                    items.addAll(more)
                    done += more.size
                    onProgress(done, maxOf(total, done))
                }
                toPlaylist(name, items)
            }
        }

    suspend fun liked(onProgress: suspend (Int, Int) -> Unit = { _, _ -> }): Result<SpotifyPlaylist> =
        withContext(musicIoDispatcher) {
            runCatching {
                if (!signedIn) error("Sign in to Spotify to copy your Liked Songs.")
                val first = libraryTracksPage(0)
                val items = first.array("items")?.toMutableList() ?: mutableListOf()
                val total = maxOf(first.int("totalCount") ?: 0, items.size)
                onProgress(items.size, total)
                val offsets = (LibraryPage..total step LibraryPage).toList()
                val pages: List<Pair<Int, List<JsonObject>>> = coroutineScope {
                    offsets.map { offset ->
                        async<Pair<Int, List<JsonObject>>> {
                            try {
                                offset to (libraryTracksPage(offset).array("items") ?: emptyList())
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                offset to emptyList()
                            }
                        }
                    }.awaitAll()
                }
                var done = items.size
                pages.sortedBy { it.first }.forEach { (_, more) ->
                    items.addAll(more)
                    done += more.size
                    onProgress(done, total)
                }
                toPlaylist("Liked Songs", items)
            }
        }

    fun close() {
        http.close()
    }

    private suspend fun page(id: String, offset: Int, limit: Int): JsonObject {
        val variables = buildJsonObjectMap(
            "uri" to "spotify:playlist:$id",
            "offset" to offset,
            "limit" to limit,
            "enableWatchFeedEntrypoint" to false,
        )
        val body = query("fetchPlaylist", variables)
        val playlist = body.obj("data")?.obj("playlistV2")
        if (playlist == null || playlist.string("__typename") == "NotFound") {
            error("Spotify couldn't find that playlist. If it's private, sign in to Spotify first.")
        }
        return playlist
    }

    private suspend fun libraryTracksPage(offset: Int): JsonObject {
        val body = query("fetchLibraryTracks", buildJsonObjectMap("offset" to offset, "limit" to LibraryPage))
        return body.obj("data")?.obj("me")?.obj("library")?.obj("tracks")
            ?: error("Spotify didn't return Liked Songs; sign in again.")
    }

    private suspend fun library(): List<SpotifyEntry> {
        val first = libraryPage(0)
        val total = first.int("totalCount") ?: 0
        val items = first.array("items")?.toMutableList() ?: mutableListOf()
        if (total > LibraryPage) {
            val offsets = (LibraryPage..total step LibraryPage).toList()
            val pages: List<List<JsonObject>> = coroutineScope {
                offsets.map { offset ->
                    async<List<JsonObject>> {
                        try {
                            libraryPage(offset).array("items") ?: emptyList()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            emptyList()
                        }
                    }
                }.awaitAll()
            }
            pages.forEach { items.addAll(it) }
        }
        return items.mapNotNull(::libraryEntry)
    }

    private suspend fun libraryPage(offset: Int): JsonObject {
        val variables = buildJsonObjectMap(
            "filters" to listOf("Playlists"),
            "order" to null,
            "textFilter" to null,
            "features" to listOf("LIKED_SONGS"),
            "limit" to LibraryPage,
            "offset" to offset,
            "flatten" to true,
            "folderUri" to null,
            "includeFoldersWhenFlattening" to true,
        )
        val body = query("libraryV3", variables)
        return body.obj("data")?.obj("me")?.obj("libraryV3")
            ?: error("Spotify didn't return your library; sign in again.")
    }

    private suspend fun webApiPlaylists(): List<SpotifyEntry> {
        val entries = mutableListOf<SpotifyEntry>()
        var url: String? = "https://api.spotify.com/v1/me/playlists?limit=50"
        var pages = 0
        while (url != null && pages < 20) {
            val pageUrl = url ?: break
            pages++
            val body = attemptOrNull { getJson(pageUrl, auth = true) } ?: break
            body.array("items").orEmpty().forEach { item ->
                val id = item.string("id") ?: return@forEach
                entries += SpotifyEntry(
                    source = SpotifySource.Playlist(id),
                    name = item.string("name").orEmpty().trim(),
                    owner = item.obj("owner")?.string("display_name").orEmpty(),
                    count = item.obj("tracks")?.int("total") ?: item.obj("items")?.int("total"),
                    art = item.array("images")?.lastOrNull()?.string("url"),
                )
            }
            url = body.string("next")
        }
        return entries
    }

    private fun toPlaylist(name: String, items: List<JsonObject>): SpotifyPlaylist {
        val tracks = mutableListOf<SpotifyTrack>()
        var skipped = 0
        items.forEach { item ->
            val track = parseTrack(item)
            if (track != null) tracks += track else skipped++
        }
        if (tracks.isEmpty()) error("That Spotify playlist has no songs.")
        return SpotifyPlaylist(name, tracks, skipped)
    }

    private fun parseTrack(item: JsonObject): SpotifyTrack? {
        var track = listOf("itemV2", "item", "track")
            .mapNotNull { item.obj(it) }
            .firstOrNull() ?: item
        track.obj("data")?.let { track = it }
        val name = track.string("name")?.trim().orEmpty()
        if (name.isBlank()) return null
        if (track.string("__typename") == "LocalTrack") {
            return SpotifyTrack(
                name = name,
                artists = splitArtists(track.string("artistName").orEmpty()),
                local = true,
            )
        }
        val artists = track.obj("artists")?.array("items")?.mapNotNull {
            it.obj("profile")?.string("name") ?: it.string("name") ?: it.obj("data")?.obj("profile")?.string("name")
        }.orEmpty()
        if (artists.isEmpty()) return null
        val art = art(track.obj("albumOfTrack")?.obj("coverArt")?.array("sources"))
        val durationMs = listOf(
            track.obj("trackDuration")?.long("totalMilliseconds"),
            track.obj("duration")?.long("totalMilliseconds"),
            track.long("duration_ms"),
        ).firstOrNull { it != null && it > 0 } ?: 0L
        return SpotifyTrack(name, artists, art = art, durationMs = durationMs)
    }

    private fun libraryEntry(item: JsonObject): SpotifyEntry? {
        val data = item.obj("data") ?: item
        return when (data.string("__typename")) {
            "PseudoPlaylist" -> if (
                data.string("uri")?.endsWith(":collection") == true || data.string("name") == "Liked Songs"
            ) {
                SpotifyEntry(SpotifySource.Liked, "Liked Songs", "", data.int("count"), null)
            } else null
            "Playlist" -> {
                val id = data.string("uri")?.removePrefix("spotify:playlist:")?.takeIf { it.isNotBlank() } ?: return null
                SpotifyEntry(
                    source = SpotifySource.Playlist(id),
                    name = data.string("name").orEmpty().trim(),
                    owner = data.obj("ownerV2")?.obj("data")?.string("name").orEmpty(),
                    count = null,
                    art = art(data.obj("images")?.array("items")?.firstOrNull()?.array("sources")),
                )
            }
            else -> null
        }
    }

    private fun art(sources: List<JsonObject>?): String? {
        val list = sources.orEmpty()
        val withWidth = list.mapNotNull { source ->
            val width = source.int("width") ?: 0
            val url = source.string("url") ?: return@mapNotNull null
            width to url
        }
        return withWidth.filter { it.first >= 60 }.minByOrNull { it.first }?.second
            ?: withWidth.firstOrNull()?.second
    }

    private fun splitArtists(value: String): List<String> =
        value.split(',', ';').map { it.trim() }.filter { it.isNotBlank() }

    private suspend fun query(operation: String, variables: JsonObject): JsonObject {
        val hash = hashes[operation] ?: error("Spotify's $operation query is unavailable.")
        val extensions = buildJsonObject {
            put("persistedQuery", buildJsonObject {
                put("version", 1)
                put("sha256Hash", hash)
            })
        }
        var lastError: Exception? = null
        repeat(3) { attempt ->
            try {
                val response = http.get("https://api-partner.spotify.com/pathfinder/v1/query") {
                    parameter("operationName", operation)
                    parameter("variables", variables.toString())
                    parameter("extensions", extensions.toString())
                    header("User-Agent", UserAgent)
                    header("Accept", "application/json")
                    header("Authorization", "Bearer $accessToken")
                    header("Client-Token", clientToken)
                    header("Spotify-App-Version", clientVersion)
                    header("Accept-Language", "en")
                    header("Origin", "https://open.spotify.com")
                    header("Referer", "https://open.spotify.com/")
                }
                val body = response.bodyAsText().orEmpty()
                if (response.status.isSuccess()) {
                    return json.parseToJsonElement(body).jsonObject
                }
                val code = response.status.value
                if (code == 429 || code in 500..599) {
                    lastError = IllegalStateException("Spotify returned HTTP $code.")
                    delay(500L * (attempt + 1))
                } else {
                    error("Spotify's $operation query failed: HTTP $code ${body.take(200)} hash=${hash.take(8)}")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                lastError = error
            }
        }
        throw lastError ?: IllegalStateException("Spotify's $operation query failed.")
    }

    private suspend fun getJson(url: String, auth: Boolean): JsonObject {
        val response = http.get(url) {
            header("User-Agent", UserAgent)
            if (auth) header("Authorization", "Bearer $accessToken")
        }
        val body = response.bodyAsText().orEmpty()
        require(response.status.isSuccess()) { "Spotify returned HTTP ${response.status.value}." }
        return json.parseToJsonElement(body).jsonObject
    }

    private suspend fun <T> attemptOrNull(block: suspend () -> T): T? =
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }

    companion object {
        private const val UserAgent =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"
        private const val SecretsUrl =
            "https://code.thetadev.de/ThetaDev/spotify-secrets/raw/branch/main/secrets/secretDict.json"
        private val FallbackSecret = 61 to listOf(
            44, 55, 47, 42, 70, 40, 34, 114, 76, 74, 50, 111, 120, 97, 75, 76,
            94, 102, 43, 69, 49, 120, 118, 80, 64, 78,
        )
        private const val PageSize = 343
        private const val LibraryPage = 50
        private val Operations = listOf("fetchPlaylist", "fetchLibraryTracks", "libraryV3", "profileAttributes")

        private fun createConnectHttpClient(): HttpClient =
            HttpClient(createMusicHttpClientEngine()) {
                followRedirects = true
                expectSuccess = false
                install(HttpTimeout) {
                    connectTimeoutMillis = 15_000L
                    socketTimeoutMillis = 30_000L
                    requestTimeoutMillis = 60_000L
                }
            }

        private fun createApiHttpClient(): HttpClient =
            HttpClient(createMusicHttpClientEngine()) {
                followRedirects = true
                expectSuccess = false
                install(HttpTimeout) {
                    connectTimeoutMillis = 15_000L
                    socketTimeoutMillis = 40_000L
                    requestTimeoutMillis = 60_000L
                }
            }

        suspend fun connect(
            spDc: String?,
            requireSignedIn: Boolean = true,
        ): Result<SpotifyWebClient> = withContext(musicIoDispatcher) {
            runCatching {
                val shellHttp = createConnectHttpClient()
                try {
                    val htmlResponse = shellHttp.get("https://open.spotify.com") {
                        header("User-Agent", UserAgent)
                    }
                    val html = htmlResponse.bodyAsText().orEmpty()
                    require(htmlResponse.status.isSuccess()) {
                        "Spotify returned HTTP ${htmlResponse.status.value}."
                    }
                    val deviceId = cookieValue(htmlResponse, "sp_t").orEmpty()
                    val configMatch = Regex(
                        """<script id="appServerConfig" type="text/plain">(.*?)</script>""",
                        RegexOption.DOT_MATCHES_ALL
                    ).find(html) ?: error("open.spotify.com is missing appServerConfig.")
                    val configText = configMatch.groupValues[1].trim().filterNot { it.isWhitespace() }
                    val config = Json.parseToJsonElement(
                        Base64.Default.decode(configText).decodeToString(),
                    ).jsonObject
                    val clientVersion = config.string("clientVersion")
                        ?: error("Spotify's app config has no client version.")
                    val bundle = Regex("""<script[^>]*src="([^"]+)"""")
                        .findAll(html)
                        .map { it.groupValues[1] }
                        .firstOrNull { "web-player/web-player" in it && it.endsWith(".js") }
                        ?: error("open.spotify.com has no web-player bundle.")
                    val bundleUrl = when {
                        bundle.startsWith("http://", ignoreCase = true) ||
                            bundle.startsWith("https://", ignoreCase = true) -> bundle
                        bundle.startsWith("//") -> "https:$bundle"
                        else -> "https://open.spotify.com/${bundle.trimStart('/')}"
                    }

                    val secret = fetchSecret(shellHttp)
                    val totp = totp(secret.second, Clock.System.now().toEpochMilliseconds() / 1000L)
                    val cookie = buildString {
                        append("sp_t=").append(deviceId.ifBlank { "device" })
                        if (!spDc.isNullOrBlank()) append("; sp_dc=").append(spDc)
                    }
                    // The token call sends only these explicit session cookies in the Cookie header;
                    // the Darwin engine has no shared cookie jar, so the shell request's other
                    // cookies (sp_landing/sp_new) are not attached.
                    val tokenResponse = shellHttp.get("https://open.spotify.com/api/token") {
                        parameter("reason", "init")
                        parameter("productType", "web-player")
                        parameter("totp", totp)
                        parameter("totpServer", totp)
                        parameter("totpVer", secret.first.toString())
                        header("User-Agent", UserAgent)
                        header("Cookie", cookie)
                    }
                    val tokenBody = tokenResponse.bodyAsText().orEmpty()
                    require(tokenResponse.status.isSuccess()) {
                        "Spotify refused the access token (HTTP ${tokenResponse.status.value})."
                    }
                    val tokenResponseJson = Json.parseToJsonElement(tokenBody).jsonObject
                    val anonymous = tokenResponseJson.string("isAnonymous")
                    if (requireSignedIn && !spDc.isNullOrBlank() && anonymous == "true") {
                        error("Your Spotify sign-in has expired. Sign in again.")
                    }
                    val accessToken = tokenResponseJson.string("accessToken")
                        ?: error("Spotify returned no access token.")
                    val clientId = tokenResponseJson.string("clientId")
                        ?: error("Spotify returned no client id.")

                    val clientTokenPayload = buildJsonObject {
                        put("client_data", buildJsonObject {
                            put("client_version", clientVersion)
                            put("client_id", clientId)
                            put("js_sdk_data", buildJsonObject {
                                put("device_brand", "unknown")
                                put("device_model", "unknown")
                                put("os", "windows")
                                put("os_version", "NT 10.0")
                                put("device_id", deviceId.ifBlank { "nuvio" })
                                put("device_type", "computer")
                            })
                        })
                    }
                    val clientTokenResponse = shellHttp.post("https://clienttoken.spotify.com/v1/clienttoken") {
                        header("User-Agent", UserAgent)
                        header("Accept", "application/json")
                        header("Accept-Language", "en")
                        header("Origin", "https://open.spotify.com")
                        header("Referer", "https://open.spotify.com/")
                        contentType(ContentType.Application.Json)
                        setBody(clientTokenPayload.toString())
                    }
                    val bodyText = clientTokenResponse.bodyAsText().orEmpty()
                    if (!clientTokenResponse.status.isSuccess()) {
                        error(
                            "Spotify refused the client token (HTTP ${clientTokenResponse.status.value}): ${bodyText.take(120)} " +
                                "version=$clientVersion client=${clientId.length} device=${deviceId.length}",
                        )
                    }
                    val clientTokenResponseJson = Json.parseToJsonElement(bodyText).jsonObject
                    val clientToken = clientTokenResponseJson.obj("granted_token")?.string("token")
                        ?: error("Spotify returned no client token.")

                    val hashes = queryHashes(shellHttp, bundleUrl)
                    SpotifyWebClient(
                        accessToken = accessToken,
                        clientToken = clientToken,
                        clientVersion = clientVersion,
                        hashes = hashes,
                        signedIn = !spDc.isNullOrBlank(),
                        http = createApiHttpClient(),
                    )
                } finally {
                    shellHttp.close()
                }
            }
        }

        private fun cookieValue(response: HttpResponse, name: String): String? {
            val pattern = Regex("""(?:^|[,;]\s*)${Regex.escape(name)}=([^;,\s]+)""")
            response.headers.getAll("Set-Cookie").orEmpty().forEach { header ->
                val value = pattern.find(header)?.groupValues?.getOrNull(1)
                if (!value.isNullOrBlank()) return value
            }
            return null
        }

        private suspend fun fetchSecret(http: HttpClient): Pair<Int, List<Int>> = runCatching {
            val response = http.get(SecretsUrl) {
                header("User-Agent", UserAgent)
            }
            val body = response.bodyAsText().orEmpty()
            require(response.status.isSuccess())
            val root = Json.parseToJsonElement(body).jsonObject
            val entries = root.entries.mapNotNull { (key, value) ->
                val version = key.toIntOrNull() ?: return@mapNotNull null
                val bytes = (value as? JsonArray)?.mapNotNull {
                    (it as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
                } ?: return@mapNotNull null
                version to bytes
            }
            entries.maxByOrNull { it.first } ?: error("empty secrets")
        }.getOrDefault(FallbackSecret.first to FallbackSecret.second)

        private fun totp(secret: List<Int>, unixSeconds: Long): String {
            val key = secret.mapIndexed { index, byte ->
                (byte xor ((index % 33) + 9)).toString()
            }.joinToString("")
            val counter = unixSeconds / 30
            val message = ByteArray(8) { index ->
                ((counter shr (8 * (7 - index))) and 0xFFL).toByte()
            }
            val hash = hmacSha1(key.encodeToByteArray(), message)
            val offset = hash[19].toInt() and 0xf
            val code = (((hash[offset].toInt() and 0x7f) shl 24) or
                ((hash[offset + 1].toInt() and 0xff) shl 16) or
                ((hash[offset + 2].toInt() and 0xff) shl 8) or
                (hash[offset + 3].toInt() and 0xff))
            return (code % 1_000_000).toString().padStart(6, '0')
        }

        private suspend fun queryHashes(http: HttpClient, bundle: String): Map<String, String> {
            val response = http.get(bundle) {
                header("User-Agent", UserAgent)
            }
            val js = response.bodyAsText().orEmpty()
            require(response.status.isSuccess()) { "Could not read Spotify's web-player bundle." }
            val hashes = mutableMapOf<String, String>()
            Operations.forEach { operation ->
                Regex("\"$operation\",\"query\",\"([0-9a-f]{64})\"").find(js)?.let {
                    hashes[operation] = it.groupValues[1]
                }
            }
            if (!hashes.containsKey("fetchPlaylist")) {
                error("Spotify changed its web player; the transfer needs an update.")
            }
            return hashes
        }
    }
}

private fun buildJsonObjectMap(vararg values: Pair<String, Any?>): JsonObject {
    val map = mutableMapOf<String, JsonElement>()
    values.forEach { (key, value) ->
        map[key] = when (value) {
            null -> JsonNull
            is Int -> JsonPrimitive(value)
            is Long -> JsonPrimitive(value)
            is Boolean -> JsonPrimitive(value)
            is String -> JsonPrimitive(value)
            is List<*> -> JsonArray(value.map { JsonPrimitive(it.toString()) })
            else -> JsonPrimitive(value.toString())
        }
    }
    return JsonObject(map)
}

private fun JsonObject?.obj(key: String): JsonObject? = this?.get(key) as? JsonObject

private fun JsonObject?.array(key: String): List<JsonObject>? =
    (this?.get(key) as? JsonArray)?.mapNotNull { it as? JsonObject }

private fun JsonObject?.string(key: String): String? =
    (this?.get(key) as? JsonPrimitive)?.contentOrNull

private fun JsonObject?.int(key: String): Int? =
    (this?.get(key) as? JsonPrimitive)?.intOrNull

private fun JsonObject?.long(key: String): Long? =
    (this?.get(key) as? JsonPrimitive)?.longOrNull

/** Pure-Kotlin HMAC-SHA1 so the token TOTP works without javax.crypto or a crypto cinterop. */
private fun hmacSha1(key: ByteArray, data: ByteArray): ByteArray {
    val blockSize = 64
    val normalizedKey = if (key.size > blockSize) Sha1.hash(key) else key
    val keyBlock = ByteArray(blockSize)
    normalizedKey.copyInto(keyBlock)
    val innerPad = ByteArray(blockSize)
    val outerPad = ByteArray(blockSize)
    for (i in 0 until blockSize) {
        val byte = keyBlock[i].toInt() and 0xFF
        innerPad[i] = (byte xor 0x36).toByte()
        outerPad[i] = (byte xor 0x5c).toByte()
    }
    val innerHash = Sha1.hash(innerPad + data)
    return Sha1.hash(outerPad + innerHash)
}

private object Sha1 {
    fun hash(message: ByteArray): ByteArray {
        var h0 = 0x67452301
        var h1 = 0xEFCDAB89.toInt()
        var h2 = 0x98BADCFE.toInt()
        var h3 = 0x10325476
        var h4 = 0xC3D2E1F0.toInt()

        val bitLength = message.size.toLong() * 8L
        val paddedLength = ((message.size + 9 + 63) / 64) * 64
        val padded = ByteArray(paddedLength)
        message.copyInto(padded)
        padded[message.size] = 0x80.toByte()
        for (i in 0 until 8) {
            padded[paddedLength - 1 - i] = ((bitLength ushr (8 * i)) and 0xFFL).toByte()
        }

        val w = IntArray(80)
        var offset = 0
        while (offset < paddedLength) {
            for (i in 0 until 16) {
                val j = offset + i * 4
                w[i] = ((padded[j].toInt() and 0xFF) shl 24) or
                    ((padded[j + 1].toInt() and 0xFF) shl 16) or
                    ((padded[j + 2].toInt() and 0xFF) shl 8) or
                    (padded[j + 3].toInt() and 0xFF)
            }
            for (i in 16 until 80) {
                w[i] = (w[i - 3] xor w[i - 8] xor w[i - 14] xor w[i - 16]).rotateLeft(1)
            }
            var a = h0
            var b = h1
            var c = h2
            var d = h3
            var e = h4
            for (i in 0 until 80) {
                val f: Int
                val k: Int
                when {
                    i < 20 -> {
                        f = (b and c) or (b.inv() and d)
                        k = 0x5A827999
                    }
                    i < 40 -> {
                        f = b xor c xor d
                        k = 0x6ED9EBA1
                    }
                    i < 60 -> {
                        f = (b and c) or (b and d) or (c and d)
                        k = 0x8F1BBCDC.toInt()
                    }
                    else -> {
                        f = b xor c xor d
                        k = 0xCA62C1D6.toInt()
                    }
                }
                val temp = a.rotateLeft(5) + f + e + k + w[i]
                e = d
                d = c
                c = b.rotateLeft(30)
                b = a
                a = temp
            }
            h0 += a
            h1 += b
            h2 += c
            h3 += d
            h4 += e
            offset += 64
        }
        val out = ByteArray(20)
        val words = intArrayOf(h0, h1, h2, h3, h4)
        for (i in 0 until 5) {
            val value = words[i]
            out[i * 4] = (value ushr 24).toByte()
            out[i * 4 + 1] = (value ushr 16).toByte()
            out[i * 4 + 2] = (value ushr 8).toByte()
            out[i * 4 + 3] = value.toByte()
        }
        return out
    }

    private fun Int.rotateLeft(bits: Int): Int = (this shl bits) or (this ushr (32 - bits))
}
