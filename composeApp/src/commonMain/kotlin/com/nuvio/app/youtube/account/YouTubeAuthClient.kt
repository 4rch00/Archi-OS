package com.nuvio.app.youtube.account

import com.nuvio.app.music.MusicSyncBridge
import com.nuvio.app.music.engine.data.innertubeCurrentLanguage
import com.nuvio.app.music.engine.data.innertubeCurrentRegion
import com.nuvio.app.music.engine.data.createMusicHttpClientEngine
import com.nuvio.app.music.engine.data.musicIoDispatcher
import com.nuvio.app.youtube.innertube.a
import com.nuvio.app.youtube.innertube.boolVal
import com.nuvio.app.youtube.innertube.intVal
import com.nuvio.app.youtube.innertube.o
import com.nuvio.app.youtube.innertube.s
import com.nuvio.app.youtube.innertube.ytText
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** A user-facing auth failure. Messages are safe to show in the UI and contain no secrets. */
internal class YouTubeAuthException(
    message: String,
    val invalidGrant: Boolean = false,
) : Exception(message)

/** A non-2xx answer from an InnerTube endpoint. 401 is handled by refreshing the access token. */
internal class YouTubeHttpException(
    val status: Int,
    message: String,
) : Exception(message)

internal data class YouTubeClientCredentials(
    val clientId: String?,
    val clientSecret: String?,
    val visitorData: String?,
    val clientUrl: String?,
    val fetchedAtMs: Long,
) {
    fun hasClientSecrets(): Boolean =
        !clientId.isNullOrBlank() && !clientSecret.isNullOrBlank()
}

internal data class YouTubeDeviceCode(
    val deviceCode: String,
    val userCode: String,
    val expiresInSeconds: Int,
    val intervalSeconds: Int,
    val verificationUrl: String?,
)

internal data class YouTubeTokenResponse(
    val accessToken: String,
    val refreshToken: String?,
    val expiresInSeconds: Int,
    val tokenType: String,
    val scope: String?,
)

internal sealed interface DeviceTokenPoll {
    data class Success(val token: YouTubeTokenResponse) : DeviceTokenPoll
    data object Pending : DeviceTokenPoll
    data object SlowDown : DeviceTokenPoll
    data class Failure(val message: String, val expired: Boolean = false) : DeviceTokenPoll
}

internal data class RemoteYouTubeAccount(
    val name: String,
    val email: String?,
    val avatar: String?,
    val channelName: String?,
    val pageId: String?,
    val selected: Boolean,
)

/**
 * HTTP side of YouTube's TV device-code OAuth flow and the TV InnerTube client.
 *
 * Mirrors MediaServiceCore (`googlecommon`/`youtubeapi`) that Android uses:
 * - TV client id/secret are scraped from `https://www.youtube.com/tv` + its `m=base` JS bundle
 *   (the same two regexes as `AppInfo`/`ClientData`), cached for 10 hours in [YouTubeAuthStore].
 * - Device code and token endpoints are `https://www.youtube.com/o/oauth2/device/code` and
 *   `/o/oauth2/token` with the TV scope, `model_name=ytlr::` and JSON bodies.
 * - Account listing and account content use `TVHTML5` InnerTube requests with a Bearer token and
 *   `X-Goog-Pageid` for brand channels, and the same `tvAppInfo` context Android sends.
 *
 * Secrets and device codes are never logged.
 */
internal object YouTubeAuthClient {
    private const val YOUTUBE_BASE = "https://www.youtube.com"

    // MediaServiceCore's DefaultHeaders.USER_AGENT_TV (Fire TV Cobalt).
    private const val TV_USER_AGENT =
        "Mozilla/5.0 (Linux armeabi-v7a; Android 7.1.2; Fire OS 6.0) Cobalt/22.lts.3.306369-gold " +
            "(unlike Gecko) v8/8.8.278.8-jit gles Starboard/13, " +
            "Amazon_ATV_mediatek8695_2019/NS6294 (Amazon, AFTMM, Wireless) " +
            "com.amazon.firetv.youtube/22.3.r2.v66.0"
    private const val TV_BROWSER_NAME = "Cobalt"
    private const val TV_BROWSER_VERSION = "22.lts.3.306369-gold"
    private const val TV_CLIENT_NAME = "TVHTML5"
    private const val TV_CLIENT_VERSION = "7.20260901.15.00"
    private const val TV_APP_QUALITY = "TV_APP_QUALITY_FULL_ANIMATION"
    private const val TV_REFERER = "https://www.youtube.com/tv"

    private const val DEVICE_MODEL_NAME = "ytlr::"
    private const val APP_SCOPE =
        "http://gdata.youtube.com https://www.googleapis.com/auth/youtube-paid-content"
    private const val DEVICE_GRANT_TYPE = "http://oauth.net/grant_type/device/1.0"
    private const val REFRESH_GRANT_TYPE = "refresh_token"

    private const val CREDENTIALS_TTL_MS = 10 * 60 * 60 * 1000L
    private const val DEFAULT_DEVICE_EXPIRY_SECONDS = 600
    private const val DEFAULT_POLL_INTERVAL_SECONDS = 5

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val http by lazy {
        HttpClient(createMusicHttpClientEngine()) {
            expectSuccess = false
            install(HttpTimeout) {
                connectTimeoutMillis = 15_000
                requestTimeoutMillis = 30_000
                socketTimeoutMillis = 25_000
            }
        }
    }

    // ---- Credential discovery (MediaServiceCore AppService/ClientData) ----------------

    private val CLIENT_URL_PATTERNS = listOf(
        Regex("id=\"base-js\" src=\"(.*?)\""),
        Regex("\\.src = '(.*?m=base)'"),
        Regex("\\.src = '(.*?)'; \\.id = 'base-js'"),
    )
    private val VISITOR_DATA_REGEX = Regex("\"visitorData\":\"(.*?)\"")
    private val CLIENT_ID_REGEX =
        Regex("clientId:\"([-\\w]+\\.apps\\.googleusercontent\\.com)\",\\n?[^{}\":,]+:\"\\w+\"")
    private val CLIENT_SECRET_REGEX =
        Regex("clientId:\"[\\-\\w]+\\.apps\\.googleusercontent\\.com\",\\n?[^{}\":,]+:\"(\\w+)\"")

    /**
     * The YouTube TV client id/secret and visitor id. Reuses the cached values for ten hours,
     * and falls back to the last working values if YouTube's TV page cannot be read right now.
     */
    suspend fun ensureClientCredentials(force: Boolean = false): YouTubeClientCredentials {
        val cached = YouTubeAuthStore.loadClientCredentials()
        val now = nowMs()
        val fresh = !force && cached.hasClientSecrets() && cached.fetchedAtMs > 0 &&
            now >= cached.fetchedAtMs && now - cached.fetchedAtMs < CREDENTIALS_TTL_MS
        if (fresh) return cached
        return try {
            val html = httpGetText("$YOUTUBE_BASE/tv", TV_USER_AGENT)
            val clientUrl = extractClientUrl(html)?.let(::tidyUrl)
                ?: throw YouTubeAuthException("Couldn't load YouTube TV sign-in details. Try again later.")
            val visitorData = VISITOR_DATA_REGEX.find(html)?.groupValues?.getOrNull(1)
                ?.takeIf { it.isNotBlank() }
            val js = httpGetText(clientUrl, TV_USER_AGENT)
            val clientId = CLIENT_ID_REGEX.find(js)?.groupValues?.getOrNull(1)
                ?.takeIf { it.isNotBlank() }
            val clientSecret = CLIENT_SECRET_REGEX.find(js)?.groupValues?.getOrNull(1)
                ?.takeIf { it.isNotBlank() }
            if (clientId == null || clientSecret == null) {
                throw YouTubeAuthException("YouTube changed its TV sign-in page. Try again later.")
            }
            val credentials = YouTubeClientCredentials(
                clientId = clientId,
                clientSecret = clientSecret,
                visitorData = visitorData ?: cached.visitorData,
                clientUrl = clientUrl,
                fetchedAtMs = now,
            )
            YouTubeAuthStore.saveClientCredentials(credentials)
            credentials
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (cached.hasClientSecrets()) {
                cached
            } else if (e is YouTubeAuthException) {
                throw e
            } else {
                throw YouTubeAuthException(networkMessage(e))
            }
        }
    }

    private fun extractClientUrl(html: String): String? {
        for (pattern in CLIENT_URL_PATTERNS) {
            val value = pattern.find(html)?.groupValues?.getOrNull(1)?.trim()
            if (!value.isNullOrEmpty()) return value
        }
        return null
    }

    private fun tidyUrl(url: String): String {
        var value = url
            .replace("\\/", "/")
            .replace("\\x3d", "=")
            .replace("\\u0026", "&")
            .replace("&amp;", "&")
        value = when {
            value.startsWith("//") -> "https:$value"
            value.startsWith("/") -> "$YOUTUBE_BASE$value"
            else -> value
        }
        return value
    }

    // ---- OAuth device flow -------------------------------------------------------------

    suspend fun requestDeviceCode(credentials: YouTubeClientCredentials): YouTubeDeviceCode {
        val clientId = credentials.clientId
            ?: throw YouTubeAuthException("Couldn't load YouTube TV sign-in details. Try again later.")
        val deviceId = YouTubeAuthStore.loadDeviceId()
        val body = buildJsonObject {
            put("client_id", clientId)
            put("device_id", deviceId)
            put("model_name", DEVICE_MODEL_NAME)
            put("scope", APP_SCOPE)
        }.toString()
        val response = httpPostJson("$YOUTUBE_BASE/o/oauth2/device/code", body)
        val parsed = runCatching { json.parseToJsonElement(response.text) as? JsonObject }.getOrNull()
        if (response.status !in 200..299 || parsed == null) {
            val message = parsed?.let { oauthErrorMessage(it) } ?: networkMessage(response.status)
            throw YouTubeAuthException(message)
        }
        parsed.s("error")?.takeIf { it.isNotBlank() }?.let {
            throw YouTubeAuthException(oauthErrorMessage(parsed))
        }
        val deviceCode = parsed.s("device_code")?.takeIf { it.isNotBlank() }
            ?: throw YouTubeAuthException("YouTube didn't return a sign-in code. Try again.")
        val rawUserCode = parsed.s("user_code")?.takeIf { it.isNotBlank() }
            ?: throw YouTubeAuthException("YouTube didn't return a sign-in code. Try again.")
        val userCode = rawUserCode.replace("-", " ")
        val expiresIn = jsonInt(parsed, "expires_in")
            ?.takeIf { it > 0 } ?: DEFAULT_DEVICE_EXPIRY_SECONDS
        val interval = jsonInt(parsed, "interval")?.takeIf { it > 0 } ?: DEFAULT_POLL_INTERVAL_SECONDS
        return YouTubeDeviceCode(
            deviceCode = deviceCode,
            userCode = userCode,
            expiresInSeconds = expiresIn,
            intervalSeconds = interval,
            verificationUrl = parsed.s("verification_url")?.takeIf { it.isNotBlank() },
        )
    }

    suspend fun pollDeviceToken(
        credentials: YouTubeClientCredentials,
        deviceCode: String,
    ): DeviceTokenPoll {
        val clientId = credentials.clientId
        val clientSecret = credentials.clientSecret
        if (clientId.isNullOrBlank() || clientSecret.isNullOrBlank()) {
            return DeviceTokenPoll.Failure("Couldn't load YouTube TV sign-in details. Try again later.")
        }
        val body = buildJsonObject {
            put("code", deviceCode)
            put("client_id", clientId)
            put("client_secret", clientSecret)
            put("grant_type", DEVICE_GRANT_TYPE)
        }.toString()
        val response = try {
            httpPostJson("$YOUTUBE_BASE/o/oauth2/token", body)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            return DeviceTokenPoll.Pending
        }
        val parsed = runCatching { json.parseToJsonElement(response.text) as? JsonObject }.getOrNull()
        val error = parsed?.s("error")?.takeIf { it.isNotBlank() }
        if (response.status in 200..299 && error == null) {
            val access = parsed?.s("access_token")?.takeIf { it.isNotBlank() }
            val refresh = parsed?.s("refresh_token")?.takeIf { it.isNotBlank() }
            if (access != null && refresh != null) {
                return DeviceTokenPoll.Success(parsed.toToken(access, refresh))
            }
            if (access != null && parsed?.s("refresh_token") == null) {
                // TV flow should hand back a refresh token; keep polling if it only sent a stub.
                return DeviceTokenPoll.Pending
            }
        }
        return when (error?.lowercase()) {
            "slow_down" -> DeviceTokenPoll.SlowDown
            "authorization_pending", "pending" -> DeviceTokenPoll.Pending
            "access_denied" -> DeviceTokenPoll.Failure("Sign-in was declined on YouTube.")
            "expired_token" -> DeviceTokenPoll.Failure("The sign-in code expired. Try again.", expired = true)
            "invalid_client", "unauthorized_client" ->
                DeviceTokenPoll.Failure("YouTube refused this device's sign-in client. Try again later.")
            "invalid_scope" -> DeviceTokenPoll.Failure("YouTube refused the requested sign-in permissions.")
            "invalid_grant" -> {
                // The TV token endpoint answers invalid_grant while the code is still waiting.
                DeviceTokenPoll.Pending
            }
            else -> {
                if (response.status == 428) DeviceTokenPoll.Pending
                else if (error == null && response.status in 400..499) DeviceTokenPoll.Pending
                else if (error != null) DeviceTokenPoll.Failure(oauthErrorMessage(parsed))
                else DeviceTokenPoll.Pending
            }
        }
    }

    suspend fun refreshAccessToken(
        credentials: YouTubeClientCredentials,
        refreshToken: String,
    ): YouTubeTokenResponse {
        val clientId = credentials.clientId
        val clientSecret = credentials.clientSecret
        if (clientId.isNullOrBlank() || clientSecret.isNullOrBlank()) {
            throw YouTubeAuthException("Couldn't load YouTube TV sign-in details. Try again later.")
        }
        val body = buildJsonObject {
            put("refresh_token", refreshToken)
            put("client_id", clientId)
            put("client_secret", clientSecret)
            put("grant_type", REFRESH_GRANT_TYPE)
        }.toString()
        val response = try {
            httpPostJson("$YOUTUBE_BASE/o/oauth2/token", body)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            throw YouTubeAuthException(networkMessage(e))
        }
        val parsed = runCatching { json.parseToJsonElement(response.text) as? JsonObject }.getOrNull()
        val access = parsed?.s("access_token")?.takeIf { it.isNotBlank() }
        if (response.status in 200..299 && access != null) {
            return parsed.toToken(access, refreshToken)
        }
        val error = parsed?.s("error")?.lowercase()
        when (error) {
            "invalid_grant", "unauthorized_client" -> throw YouTubeAuthException(
                "Your YouTube session expired. Sign in again.",
                invalidGrant = true,
            )
            "invalid_client" -> throw YouTubeAuthException(
                "YouTube refused this device's sign-in client. Try again later."
            )
            else -> throw YouTubeAuthException(
                parsed?.let(::oauthErrorMessage) ?: networkMessage(response.status)
            )
        }
    }

    // ---- Account listing ---------------------------------------------------------------

    /**
     * `youtubei/v1/account/accounts_list` with the TV context and `accountReadMask`, exactly the
     * query `AuthApiHelper.getAccountsListQuery` sends. Returns accounts in YouTube's order.
     */
    suspend fun fetchAccounts(
        credentials: YouTubeClientCredentials,
        accessToken: String,
        tokenType: String,
        pageId: String?,
    ): List<RemoteYouTubeAccount> {
        val root = tvPost(
            endpoint = "account/accounts_list",
            credentials = credentials,
            accessToken = accessToken,
            tokenType = tokenType,
            pageId = pageId,
        ) {
            putJsonObject("accountReadMask") {
                put("returnOwner", true)
                put("returnBrandAccounts", true)
                put("returnPersonaAccounts", false)
            }
        }
        val exact = root.a("contents")
            ?.firstOrNull()
            ?.o("accountSectionListRenderer")
            ?.a("contents")
            ?.firstOrNull()
            ?.o("accountItemSectionRenderer")
            ?.a("contents")
            ?.mapNotNull { it.o("accountItem") }
            .orEmpty()
        val rawItems = if (exact.isNotEmpty()) exact else collectAccountItems(root)
        return rawItems.mapNotNull { item -> parseRemoteAccount(item) }
    }

    private fun collectAccountItems(root: JsonElement): List<JsonObject> {
        val out = mutableListOf<JsonObject>()
        fun walk(node: JsonElement) {
            when (node) {
                is JsonObject -> {
                    (node["accountItem"] as? JsonObject)?.let { if (it.isAccountEntry()) out.add(it) }
                    node.values.forEach(::walk)
                }
                is JsonArray -> node.forEach(::walk)
                else -> Unit
            }
        }
        walk(root)
        return out
    }

    private fun JsonObject.isAccountEntry(): Boolean =
        o("accountName") != null || o("accountByline") != null || o("accountPhoto") != null ||
            o("serviceEndpoint") != null

    private fun parseRemoteAccount(item: JsonObject): RemoteYouTubeAccount? {
        val name = (item.o("accountName")).ytText().orEmpty().trim()
        val email = (item.o("accountByline")).ytText()?.trim()?.takeIf { it.isNotEmpty() }
        val channelName = (item.o("channelHandle")).ytText()?.trim()?.takeIf { it.isNotEmpty() }
        if (name.isEmpty() && email == null && channelName == null) return null
        val avatar = optimalThumbnailUrl(item.o("accountPhoto").a("thumbnails"))
        val pageId = item.o("serviceEndpoint")
            .o("selectActiveIdentityEndpoint")
            .a("supportedTokens")
            ?.firstNotNullOfOrNull { token -> token.o("pageIdToken").s("pageId")?.takeIf { it.isNotBlank() } }
        return RemoteYouTubeAccount(
            name = name.ifEmpty { email ?: channelName ?: "Account" },
            email = email,
            avatar = avatar,
            channelName = channelName,
            pageId = pageId,
            selected = item.boolVal("isSelected") == true,
        )
    }

    // ---- TV InnerTube requests ---------------------------------------------------------

    /**
     * POSTs a `TVHTML5` InnerTube request with the context MediaServiceCore's `AppClient.TV`
     * builds (Cobalt user agent, `tvAppInfo`, `webpSupport:false`, visitorData) and the Bearer
     * token / brand-channel `X-Goog-Pageid` headers.
     */
    suspend fun tvPost(
        endpoint: String,
        credentials: YouTubeClientCredentials,
        accessToken: String,
        tokenType: String = "Bearer",
        pageId: String? = null,
        data: JsonObjectBuilder.() -> Unit,
    ): JsonObject {
        val language = innertubeCurrentLanguage()
        val region = innertubeCurrentRegion()
        val payload = buildJsonObject {
            put("context", buildJsonObject {
                put("client", buildJsonObject {
                    put("clientName", TV_CLIENT_NAME)
                    put("clientVersion", TV_CLIENT_VERSION)
                    put("clientScreen", "WATCH")
                    put("userAgent", TV_USER_AGENT)
                    put("browserName", TV_BROWSER_NAME)
                    put("browserVersion", TV_BROWSER_VERSION)
                    put("tvAppInfo", buildJsonObject {
                        put("appQuality", TV_APP_QUALITY)
                        put("zylonLeftNav", true)
                    })
                    put("webpSupport", false)
                    put("animatedWebpSupport", true)
                    put("acceptLanguage", language)
                    put("acceptRegion", region)
                    put("utcOffsetMinutes", "0")
                    credentials.visitorData?.takeIf { it.isNotBlank() }?.let { put("visitorData", it) }
                })
                put("user", buildJsonObject {
                    put("enableSafetyMode", false)
                    put("lockedSafetyMode", false)
                })
            })
            put("racyCheckOk", true)
            put("contentCheckOk", true)
            data()
        }.toString()

        val url = "$YOUTUBE_BASE/youtubei/v1/$endpoint?prettyPrint=false&t=${randomAlphaNumeric(12)}"
        val token = tokenType.ifBlank { "Bearer" }
        val response = httpPostJson(
            url = url,
            body = payload,
            headers = buildMap {
                put("Authorization", "$token $accessToken")
                pageId?.takeIf { it.isNotBlank() }?.let { put("X-Goog-Pageid", it) }
            },
            referer = TV_REFERER,
            userAgent = TV_USER_AGENT,
        )
        val parsed = runCatching { json.parseToJsonElement(response.text) as? JsonObject }.getOrNull()
        if (response.status !in 200..299) {
            val errorMessage = parsed?.o("error")?.s("message")?.take(160)
                ?: "YouTube request failed (HTTP ${response.status})"
            throw YouTubeHttpException(response.status, errorMessage)
        }
        if (parsed == null) {
            throw YouTubeAuthException("YouTube returned an empty answer. Try again.")
        }
        parsed.o("responseContext")?.s("visitorData")?.takeIf { it.isNotBlank() }?.let {
            YouTubeAuthStore.saveVisitorData(it)
        }
        return parsed
    }

    // ---- HTTP plumbing -----------------------------------------------------------------

    private data class HttpResult(val status: Int, val text: String)

    private suspend fun httpGetText(url: String, userAgent: String): String =
        withContext(musicIoDispatcher) {
            val response = http.get(url) {
                header("User-Agent", userAgent)
                header("Accept-Language", "en-US,en;q=0.9")
            }
            val text = response.bodyAsText()
            if (response.status.value !in 200..299) {
                throw YouTubeHttpException(response.status.value, "YouTube request failed (HTTP ${response.status.value})")
            }
            text
        }

    private suspend fun httpPostJson(
        url: String,
        body: String,
        headers: Map<String, String> = emptyMap(),
        userAgent: String = TV_USER_AGENT,
        referer: String? = null,
    ): HttpResult = withContext(musicIoDispatcher) {
        val response = http.post(url) {
            contentType(ContentType.Application.Json)
            header("User-Agent", userAgent)
            referer?.let { header("Referer", it) }
            headers.forEach { (name, value) -> header(name, value) }
            setBody(body)
        }
        HttpResult(response.status.value, response.bodyAsText())
    }

    private fun JsonObject.toToken(accessToken: String, refreshToken: String?): YouTubeTokenResponse =
        YouTubeTokenResponse(
            accessToken = accessToken,
            refreshToken = refreshToken,
            expiresInSeconds = jsonInt(this, "expires_in")?.takeIf { it > 0 } ?: 3500,
            tokenType = s("token_type")?.takeIf { it.isNotBlank() } ?: "Bearer",
            scope = s("scope"),
        )

    private fun oauthErrorMessage(json: JsonObject): String {
        val error = json.s("error").orEmpty()
        val description = json.s("error_description")?.trim()?.takeIf { it.isNotEmpty() }
        return when (error.lowercase()) {
            "invalid_client" -> "YouTube refused this device's sign-in client. Try again later."
            "unauthorized_client" -> "YouTube refused this device's sign-in client. Try again later."
            "invalid_scope" -> "YouTube refused the requested sign-in permissions."
            "invalid_grant" -> "Your YouTube session expired. Sign in again."
            "access_denied" -> "Sign-in was declined on YouTube."
            "expired_token" -> "The sign-in code expired. Try again."
            "rate_limit_exceeded" -> "Too many attempts. Wait a minute and try again."
            "" -> "YouTube sign-in failed. Try again."
            else -> if (description != null) "YouTube sign-in failed: $description" else "YouTube sign-in failed ($error)."
        }
    }

    private fun networkMessage(status: Int): String =
        if (status == 0) "Couldn't reach YouTube. Check your connection and try again."
        else "YouTube request failed (HTTP $status). Try again."

    private fun networkMessage(error: Throwable): String =
        error.message?.takeIf { it.contains("timeout", ignoreCase = true) || it.contains("timed out", ignoreCase = true) }
            ?.let { "YouTube took too long to answer. Check your connection and try again." }
            ?: "Couldn't reach YouTube. Check your connection and try again."

    private fun jsonInt(obj: JsonObject, key: String): Int? {
        val primitive = obj[key] as? JsonPrimitive ?: return null
        return primitive.contentOrNull?.trim()?.toIntOrNull()
            ?: primitive.contentOrNull?.trim()?.toDoubleOrNull()?.toInt()
    }

    private fun optimalThumbnailUrl(thumbnails: JsonArray?): String? {
        val list = thumbnails ?: return null
        val urls = list.mapNotNull { item ->
            val url = (item as? JsonObject)?.s("url")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val fixed = when {
                url.startsWith("//") -> "https:$url"
                else -> url
            }
            fixed.replaceFirst("https://yt3.ggpht.com", "https://yt4.ggpht.com")
        }
        if (urls.isEmpty()) return null
        // YouTubeHelper.OPTIMAL_RES_THUMBNAIL_INDEX = 3 (falls back to the last one).
        return urls.getOrElse(3) { urls.last() }
    }

    private fun randomAlphaNumeric(length: Int): String {
        val alphabet = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
        return buildString(length) {
            repeat(length) { append(alphabet[kotlin.random.Random.nextInt(alphabet.length)]) }
        }
    }

    private fun nowMs(): Long = kotlin.time.Clock.System.now().toEpochMilliseconds()
}
