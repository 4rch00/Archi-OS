package com.nuvio.app.features.servers.mediabrowser

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import com.nuvio.app.core.build.AppVersionConfig
import com.nuvio.app.core.network.readBoundedResponseBody
import com.nuvio.app.core.sync.SyncClientIdentity
import com.nuvio.app.features.servers.ServerException
import com.nuvio.app.features.servers.ServerFailure
import com.nuvio.app.features.servers.ServerRepository
import com.nuvio.app.getPlatform
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpMethod
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.contentLength
import io.ktor.http.encodeURLPathPart
import io.ktor.http.encodedPath
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.json.Json

internal class MediaBrowserClient(
    private val authorizationHeader: String,
    private val http: HttpClient,
) {
    val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
    }

    private val installation: String
        get() = ServerRepository.profileDeviceId(SyncClientIdentity.currentClientId())

    /**
     * How this device calls itself at a server, always the same for signing in and for everything after it. Jellyfin
     * ends all earlier sign-ins of a device that signs in, and it notes a shared one under whoever used it last: so a
     * new sign-in gets a new name, and the others stay signed in.
     */
    fun deviceId(baseUrl: String, token: String? = null): String =
        token?.let(SignInNames::ofToken) ?: SignInNames.of(SignInNames.hostOf(baseUrl))?.let { "$installation-$it" } ?: installation

    fun keepName(baseUrl: String, device: String, token: String) {
        SignInNames.keep(SignInNames.hostOf(baseUrl), device.removePrefix("$installation-"))
        SignInNames.keepForToken(token, device)
    }

    fun newName(): String = "$installation-" + kotlin.random.Random.nextInt(1, Int.MAX_VALUE).toString(36)

    suspend fun <T> get(
        baseUrl: String,
        path: String,
        deserializer: DeserializationStrategy<T>,
        token: String? = null,
        query: Map<String, String?> = emptyMap(),
    ): T = json.decodeFromString(deserializer, execute(HttpMethod.Get, baseUrl, path, token, query).body)

    suspend fun execute(
        method: HttpMethod,
        baseUrl: String,
        path: String,
        token: String?,
        query: Map<String, String?> = emptyMap(),
        body: String? = null,
        allowRedirect: Boolean = false,
        /** Only while signing in: the name this device will have from then on. */
        device: String? = null,
    ): ApiResponse {
        val response = try {
            http.prepareRequest(buildUrl(baseUrl, path, query)) {
                this.method = method
                header("Accept", "application/json")
                header(authorizationHeader, authorizationValue(token, device ?: deviceId(baseUrl, token)))
                if (body != null) {
                    header("Content-Type", "application/json")
                    setBody(body)
                }
            }.execute { response ->
                ApiResponse(
                    status = response.status.value,
                    body = readBoundedResponseBody(response.bodyAsChannel(), response.contentLength()),
                    location = response.headers["Location"],
                )
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: ServerException) {
            throw error
        } catch (_: Exception) {
            throw ServerException(ServerFailure.UNREACHABLE)
        }
        if (allowRedirect && response.status in 300..399) return response
        throwForStatus(response.status)
        // A sign-in from before 0.6.13 works under this name: the other profiles use it under the same one.
        if (token != null && device == null && SignInNames.ofToken(token) == null) SignInNames.keepForToken(token, deviceId(baseUrl))
        return response
    }

    fun authorizationValue(token: String?, device: String): String = buildString {
        append("MediaBrowser Client=\"Nuvio\", Device=\"")
        append(getPlatform().name.headerValue())
        append("\", DeviceId=\"")
        append(device.headerValue())
        append("\", Version=\"")
        append(AppVersionConfig.VERSION_NAME.headerValue())
        append('"')
        if (token != null) {
            append(", Token=\"")
            append(token.headerValue())
            append('"')
        }
    }

    private fun throwForStatus(status: Int) {
        val failure = when {
            status in 200..299 -> return
            status == 401 -> ServerFailure.AUTH_REQUIRED
            status == 403 -> ServerFailure.FORBIDDEN
            status == 404 -> ServerFailure.NOT_FOUND
            status in 500..599 -> ServerFailure.UNREACHABLE
            else -> ServerFailure.FAILED
        }
        throw ServerException(failure, "HTTP $status")
    }
}

internal class ApiResponse(
    val status: Int,
    val body: String,
    val location: String?,
) {
    override fun toString(): String = "ApiResponse(status=$status)"
}

internal fun buildUrl(baseUrl: String, path: String, query: Map<String, String?> = emptyMap()): String {
    require(path.startsWith('/'))
    val base = Url(baseUrl)
    require(base.protocol == URLProtocol.HTTP || base.protocol == URLProtocol.HTTPS)
    return URLBuilder(base).apply {
        encodedPath = base.encodedPath.trimEnd('/') + path
        parameters.clear()
        fragment = ""
        query.forEach { (key, value) -> if (value != null) parameters.append(key, value) }
    }.buildString()
}

internal fun pathSegment(value: String): String = value.encodeURLPathPart()

internal fun normalizeServerAddress(input: String, apiPath: String = ""): String? {
    var value = input.trim().trimEnd('/')
    if (value.isEmpty()) return null
    if (!value.contains("://")) value = "http://$value"
    val url = runCatching { Url(value) }.getOrNull() ?: return null
    if (url.protocol != URLProtocol.HTTP && url.protocol != URLProtocol.HTTPS) return null
    if (url.host.isBlank() || !url.user.isNullOrEmpty() || !url.password.isNullOrEmpty()) return null
    val path = url.encodedPath.trimEnd('/')
        .removeSuffix("/web/index.html")
        .removeSuffix("/web")
        .trimEnd('/')
        .let { if (apiPath.isNotEmpty() && it.endsWith(apiPath, ignoreCase = true)) it.dropLast(apiPath.length) else it }
    return URLBuilder(url).apply {
        encodedPath = path
        parameters.clear()
        fragment = ""
    }.buildString().trimEnd('/')
}

private fun String.headerValue(): String = filter { it != '"' && it != '\r' && it != '\n' }

/** The names this device got when it signed in, one for each server. */
internal object SignInNames {
    fun hostOf(baseUrl: String) = baseUrl.substringAfter("://").substringBefore('/').lowercase()

    /** The whole name a sign-in was made under: every profile of the device has to use the same one with it. */
    fun ofToken(token: String): String? = of(tokenKey(token))
    fun keepForToken(token: String, device: String) = keep(tokenKey(token), device)
    private fun tokenKey(token: String) = "token_" + token.hashCode().toUInt().toString(36)

    private val known = MutableStateFlow<Map<String, String>>(emptyMap())

    fun of(host: String): String? = (known.value[host] ?: read(host).orEmpty().also { name -> known.update { it + (host to name) } }).ifEmpty { null }

    fun keep(host: String, name: String) {
        known.update { it + (host to name) }
        write(host, name)
    }

    private fun read(host: String): String? = com.nuvio.app.features.seerr.SeerrStorage.loadShared("server_name_" + host.map { if (it.isLetterOrDigit()) it else '_' }.joinToString(""))
    private fun write(host: String, name: String) { com.nuvio.app.features.seerr.SeerrStorage.saveShared("server_name_" + host.map { if (it.isLetterOrDigit()) it else '_' }.joinToString(""), name) }
}
