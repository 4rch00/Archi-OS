package com.nuvio.app.core.drive

import com.nuvio.app.music.engine.data.createMusicHttpClientEngine
import com.nuvio.app.music.engine.data.musicIoDispatcher
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.content.TextContent
import io.ktor.http.contentType
import io.ktor.http.parameters
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

internal val driveJson: Json = Json { isLenient = true; ignoreUnknownKeys = true }

internal fun parseDriveJsonObject(text: String): JsonObject? =
    runCatching { driveJson.parseToJsonElement(text) as? JsonObject }.getOrNull()

internal fun JsonObject.driveString(key: String): String =
    (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

internal fun JsonObject.driveLong(key: String, default: Long = 0L): Long =
    (this[key] as? JsonPrimitive)?.longOrNull ?: default

internal fun JsonObject.driveInt(key: String, default: Int = 0): Int =
    (this[key] as? JsonPrimitive)?.intOrNull ?: default

internal fun JsonObject.driveBoolean(key: String, default: Boolean = false): Boolean {
    val value = (this[key] as? JsonPrimitive)?.contentOrNull ?: return default
    return when {
        value.equals("true", ignoreCase = true) -> true
        value.equals("false", ignoreCase = true) -> false
        else -> default
    }
}

internal fun randomDriveUuid(): String {
    val bytes = kotlin.random.Random.nextBytes(16)
    bytes[6] = ((bytes[6].toInt() and 0x0F) or 0x40).toByte()
    bytes[8] = ((bytes[8].toInt() and 0x3F) or 0x80).toByte()
    val hex = "0123456789abcdef"
    val out = StringBuilder(36)
    for (i in bytes.indices) {
        if (i == 4 || i == 6 || i == 8 || i == 10) out.append('-')
        val v = bytes[i].toInt() and 0xFF
        out.append(hex[v ushr 4]).append(hex[v and 0x0F])
    }
    return out.toString()
}

internal fun urlEncodeComponent(value: String): String {
    val hex = "0123456789ABCDEF"
    val out = StringBuilder(value.length)
    for (byte in value.encodeToByteArray()) {
        val v = byte.toInt() and 0xFF
        val c = v.toChar()
        if (c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '-' || c == '_' || c == '.' || c == '~') {
            out.append(c)
        } else {
            out.append('%').append(hex[v ushr 4]).append(hex[v and 0x0F])
        }
    }
    return out.toString()
}

internal fun decodeBase64UrlToString(text: String): String? {
    val cleaned = text.trim().trimEnd('=').replace('-', '+').replace('_', '/')
    if (cleaned.isEmpty()) return null
    val out = ArrayList<Byte>(cleaned.length * 3 / 4 + 3)
    var buffer = 0
    var bits = 0
    for (c in cleaned) {
        val v = when (c) {
            in 'A'..'Z' -> c - 'A'
            in 'a'..'z' -> c - 'a' + 26
            in '0'..'9' -> c - '0' + 52
            '+' -> 62
            '/' -> 63
            else -> return null
        }
        buffer = (buffer shl 6) or v
        bits += 6
        if (bits >= 8) {
            bits -= 8
            out.add(((buffer shr bits) and 0xFF).toByte())
        }
    }
    return runCatching { out.toByteArray().decodeToString() }.getOrNull()
}

/** One raw HTTP response from Google's OAuth or Drive endpoints. */
class DriveHttpResponse internal constructor(
    val status: Int,
    val body: String,
    val location: String? = null,
) {
    val isSuccessful: Boolean get() = status in 200..299
}

/**
 * Shared Google OAuth (TVs and limited input devices flow) and Google Drive HTTP calls.
 *
 * The credentials come from the build's generated runtime config (DriveConfig for Live TV sync,
 * MusicBuildConfig for Music upload); this class never hardcodes them. Tokens are stored by the
 * calling feature in its own [DriveKeyValueStore], so every feature keeps its existing keys.
 */
class GoogleDriveClient(
    private val clientId: String,
    private val clientSecret: String,
) {
    private val http = HttpClient(createMusicHttpClientEngine()) {
        expectSuccess = false
        install(HttpTimeout) {
            connectTimeoutMillis = 20_000
            socketTimeoutMillis = 60_000
            // Large resumable music uploads can take a while; individual socket reads still time out.
            requestTimeoutMillis = 60 * 60_000L
        }
    }

    /** POSTs an application/x-www-form-urlencoded form and parses the JSON reply. */
    suspend fun postForm(url: String, fields: Map<String, String>): JsonObject =
        withContext(musicIoDispatcher) {
            val response = http.request(url) {
                method = HttpMethod.Post
                contentType(ContentType.Application.FormUrlEncoded)
                setBody(FormDataContent(parameters {
                    fields.forEach { (key, value) -> append(key, value) }
                }))
            }
            val text = response.bodyAsText()
            parseDriveJsonObject(text)
                ?: buildJsonObject { put("error", "http_${response.status.value}") }
        }

    /** Starts a device-code sign-in for [scope]. */
    suspend fun requestDeviceCode(scope: String): JsonObject =
        postForm(
            "https://oauth2.googleapis.com/device/code",
            mapOf("client_id" to clientId, "scope" to scope)
        )

    /** Polls the token endpoint once for a pending device-code sign-in. */
    suspend fun pollDeviceToken(deviceCode: String): JsonObject =
        postForm(
            "https://oauth2.googleapis.com/token",
            mapOf(
                "client_id" to clientId,
                "client_secret" to clientSecret,
                "device_code" to deviceCode,
                "grant_type" to "urn:ietf:params:oauth:grant-type:device_code",
            )
        )

    /** Exchanges a stored refresh token for a new access token. */
    suspend fun refreshToken(refreshToken: String): JsonObject =
        postForm(
            "https://oauth2.googleapis.com/token",
            mapOf(
                "client_id" to clientId,
                "client_secret" to clientSecret,
                "refresh_token" to refreshToken,
                "grant_type" to "refresh_token",
            )
        )

    /** Revokes a refresh token at Google (best effort; failures are ignored). */
    suspend fun revokeToken(refreshToken: String) {
        runCatching {
            postForm("https://oauth2.googleapis.com/revoke", mapOf("token" to refreshToken))
        }
    }

    /** The account email carried in an OpenID id_token, or null when absent/unreadable. */
    fun emailFromIdToken(idToken: String): String? {
        if (idToken.isBlank()) return null
        val payload = idToken.split('.').getOrNull(1) ?: return null
        return runCatching {
            val decoded = decodeBase64UrlToString(payload) ?: return@runCatching null
            val json = parseDriveJsonObject(decoded) ?: return@runCatching null
            json.driveString("email").takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    /** Plain-English reason for an OAuth error reply, keeping Google's own wording. */
    fun googleError(json: JsonObject): String {
        val e = json.driveString("error").ifBlank { json.driveString("error_code") }
        val detail = json.driveString("error_description").takeIf { it.isNotBlank() }
            ?.let { " Google says: $it" }.orEmpty()
        return when (e) {
            "invalid_client" ->
                "Google doesn't recognize this build's sign-in client. Check that the client ID and secret are right, " +
                    "and that its type is \"TVs and Limited Input devices\".$detail"
            "unauthorized_client" ->
                "This sign-in client isn't allowed to use TV sign-in. Create one of type \"TVs and Limited Input devices\".$detail"
            "invalid_scope" -> "Google refused the Drive permission for this app.$detail"
            "org_internal" -> "This app is limited to one organization. Set the audience to External in Google Cloud.$detail"
            "rate_limit_exceeded" -> "Too many attempts. Wait a minute and try again."
            else -> "Google sign-in failed ($e).$detail"
        }
    }

    suspend fun send(
        httpMethod: HttpMethod,
        url: String,
        accessToken: String? = null,
        requestBody: String? = null,
        requestContentType: ContentType? = null,
        extraHeaders: Map<String, String> = emptyMap(),
    ): DriveHttpResponse = withContext(musicIoDispatcher) {
        val response = http.request(url) {
            this.method = httpMethod
            accessToken?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            extraHeaders.forEach { (name, value) -> header(name, value) }
            if (requestBody != null) {
                if (requestContentType != null) {
                    setBody(TextContent(requestBody, requestContentType))
                } else {
                    setBody(requestBody)
                }
            }
        }
        DriveHttpResponse(
            status = response.status.value,
            body = response.bodyAsText(),
            location = response.headers[HttpHeaders.Location],
        )
    }

    suspend fun get(url: String, accessToken: String): DriveHttpResponse =
        send(HttpMethod.Get, url, accessToken)

    suspend fun postJson(url: String, accessToken: String, json: String): DriveHttpResponse =
        send(HttpMethod.Post, url, accessToken, json, ContentType.Application.Json)

    suspend fun postJsonWithHeaders(
        url: String,
        accessToken: String,
        json: String,
        headers: Map<String, String>,
    ): DriveHttpResponse =
        send(HttpMethod.Post, url, accessToken, json, ContentType.Application.Json, headers)

    suspend fun patchJson(url: String, accessToken: String, json: String): DriveHttpResponse =
        send(HttpMethod.Patch, url, accessToken, json, ContentType.Application.Json)

    /**
     * Uploads a file with Drive's `uploadType=multipart` (`multipart/related`: one JSON metadata
     * part, then one JSON content part).
     */
    suspend fun uploadMultipartRelated(
        url: String,
        accessToken: String,
        metadataJson: String,
        bodyJson: String,
        boundary: String = "nuvio-${randomDriveUuid()}",
    ): DriveHttpResponse = withContext(musicIoDispatcher) {
        val payload = buildString {
            append("--").append(boundary).append("\r\n")
            append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
            append(metadataJson)
            append("\r\n--").append(boundary).append("\r\n")
            append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
            append(bodyJson)
            append("\r\n--").append(boundary).append("--\r\n")
        }
        val multipartType = ContentType.parse("multipart/related; boundary=$boundary")
        val response = http.request(url) {
            method = HttpMethod.Post
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            setBody(TextContent(payload, multipartType))
        }
        DriveHttpResponse(response.status.value, response.bodyAsText(), response.headers[HttpHeaders.Location])
    }

    /** PUTs raw bytes to a resumable upload session URL returned by Drive. */
    suspend fun putBytes(url: String, bytes: ByteArray, mimeType: String): DriveHttpResponse =
        withContext(musicIoDispatcher) {
            val mediaType = runCatching { ContentType.parse(mimeType) }
                .getOrDefault(ContentType.Application.OctetStream)
            val response = http.request(url) {
                method = HttpMethod.Put
                contentType(mediaType)
                setBody(bytes)
            }
            DriveHttpResponse(response.status.value, response.bodyAsText(), response.headers[HttpHeaders.Location])
        }
}