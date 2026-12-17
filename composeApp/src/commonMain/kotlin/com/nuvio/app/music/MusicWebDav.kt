package com.nuvio.app.music

import com.nuvio.app.features.usenet.resolveLink
import com.nuvio.app.music.engine.data.createMusicHttpClientEngine
import com.nuvio.app.music.engine.data.musicIoDispatcher
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.Url
import io.ktor.http.contentType
import io.ktor.http.decodeURLPart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlin.io.encoding.Base64

/** One folder or audio file on a WebDAV server. */
data class WebDavEntry(
    val name: String,
    val url: String,
    val isDirectory: Boolean,
    val size: Long = 0L
)

data class WebDavConfig(
    val url: String = "",
    val username: String = "",
    val password: String = ""
) {
    val configured: Boolean get() = url.isNotBlank()
}

/**
 * A deliberately small WebDAV client for the Music section.
 *
 * It only needs to list a collection and stream audio files; the files themselves are handed
 * to ExoPlayer as ordinary HTTP URLs, with the server's Basic auth header attached.
 */
object MusicWebDav {
    private const val PREFS = "nuvio_music_webdav"
    private const val KEY_URL = "url"
    private const val KEY_USER = "user"
    private const val KEY_PASSWORD = "password"

    private val audioExtensions = setOf(
        "mp3", "m4a", "aac", "flac", "ogg", "oga", "opus", "wav", "wma", "m4b"
    )

    private val _config = MutableStateFlow(WebDavConfig())
    val config: StateFlow<WebDavConfig> = _config.asStateFlow()

    private val http by lazy {
        HttpClient(createMusicHttpClientEngine()) {
            install(HttpTimeout) {
                requestTimeoutMillis = 45_000
                connectTimeoutMillis = 15_000
                socketTimeoutMillis = 45_000
            }
        }
    }

    private val propfindBody = """
        <?xml version="1.0" encoding="utf-8" ?>
        <d:propfind xmlns:d="DAV:">
          <d:prop>
            <d:displayname />
            <d:resourcetype />
            <d:getcontentlength />
          </d:prop>
        </d:propfind>
    """.trimIndent()

    fun init() {
        _config.value = WebDavConfig(
            url = MusicPrefs.getString(PREFS, KEY_URL).orEmpty(),
            username = MusicPrefs.getString(PREFS, KEY_USER).orEmpty(),
            password = MusicPrefs.getString(PREFS, KEY_PASSWORD).orEmpty()
        )
    }

    fun save(url: String, username: String, password: String) {
        val normalized = url.trim().let { if (it.endsWith("/")) it else "$it/" }
        _config.value = WebDavConfig(normalized, username.trim(), password)
        MusicPrefs.putString(PREFS, KEY_URL, normalized)
        MusicPrefs.putString(PREFS, KEY_USER, username.trim())
        MusicPrefs.putString(PREFS, KEY_PASSWORD, password)
    }

    fun clear() {
        _config.value = WebDavConfig()
        MusicPrefs.clear(PREFS)
    }

    /** Headers for ExoPlayer when it opens a URL from this server. */
    fun headersFor(url: String): Map<String, String> {
        val current = _config.value
        if (!current.configured || current.username.isBlank()) return emptyMap()
        val server = runCatching { Url(current.url) }.getOrNull() ?: return emptyMap()
        val target = runCatching { Url(url) }.getOrNull() ?: return emptyMap()
        if (!target.protocol.name.equals(server.protocol.name, ignoreCase = true) ||
            !target.host.equals(server.host, ignoreCase = true)
        ) {
            return emptyMap()
        }
        return mapOf("Authorization" to basicAuth(current.username, current.password))
    }

    /** Saves and verifies a server before keeping the new configuration. */
    suspend fun connect(
        url: String,
        username: String,
        password: String
    ): Result<Unit> = withContext(musicIoDispatcher) {
        val previous = _config.value
        save(url, username, password)
        val result = list(_config.value.url)
        if (result.isFailure) {
            if (previous.configured) {
                save(previous.url, previous.username, previous.password)
            } else {
                clear()
            }
        }
        result.map { }
    }

    fun isAudio(name: String): Boolean =
        name.substringAfterLast('.', "").lowercase() in audioExtensions

    /**
     * Lists one collection. [url] is the absolute URL of the directory. Relative hrefs are
     * resolved against it, which is what most WebDAV servers return.
     */
    suspend fun list(url: String): Result<List<WebDavEntry>> =
        withContext(musicIoDispatcher) {
            runCatching {
                init()
                val current = _config.value
                require(current.configured) { "Add a WebDAV server first." }
                val response = http.request(url) {
                    method = HttpMethod("PROPFIND")
                    header("Depth", "1")
                    header("Accept", "application/xml, text/xml")
                    if (current.username.isNotBlank()) {
                        header("Authorization", basicAuth(current.username, current.password))
                    }
                    contentType(ContentType.parse("application/xml; charset=utf-8"))
                    setBody(propfindBody)
                }
                require(response.status.value in 200..299) {
                    "WebDAV returned HTTP ${response.status.value}."
                }
                val body = response.bodyAsText()
                parseEntries(body, url)
            }
        }

    private fun parseEntries(xml: String, baseUrl: String): List<WebDavEntry> {
        val entries = mutableListOf<WebDavEntry>()
        var href: String? = null
        var name: String? = null
        var directory = false
        var size = 0L
        val base = baseUrl.trimEnd('/')
        var capture: String? = null
        val text = StringBuilder()

        fun finishResponse() {
            val rawHref = href
            if (!rawHref.isNullOrBlank()) {
                val resolved = runCatching {
                    Url(baseUrl).resolveLink(rawHref)
                }.getOrNull() ?: rawHref
                if (resolved.trimEnd('/') != base && resolved.trimEnd('/') != baseUrl) {
                    val display = name?.takeIf { it.isNotBlank() }
                        ?: decodeName(resolved)
                    if (directory || display.isNotBlank()) {
                        entries += WebDavEntry(
                            name = display.ifBlank { "Folder" },
                            url = resolved,
                            isDirectory = directory,
                            size = size
                        )
                    }
                }
            }
        }

        fun finishCapture() {
            when (capture) {
                "href" -> href = text.toString()
                "displayname" -> name = text.toString()
                "getcontentlength" -> size = text.toString().toLongOrNull() ?: 0L
            }
            capture = null
            text.setLength(0)
        }

        var i = 0
        while (i < xml.length) {
            val lt = xml.indexOf('<', i)
            if (lt < 0) {
                if (capture != null) text.append(decodeXmlText(xml.substring(i)))
                break
            }
            if (lt > i && capture != null) text.append(decodeXmlText(xml.substring(i, lt)))
            when {
                xml.startsWith("<!--", lt) -> {
                    val end = xml.indexOf("-->", lt + 4)
                    i = if (end < 0) xml.length else end + 3
                }
                xml.startsWith("<![CDATA[", lt) -> {
                    val end = xml.indexOf("]]>", lt + 9)
                    if (capture != null) {
                        text.append(if (end < 0) xml.substring(lt + 9) else xml.substring(lt + 9, end))
                    }
                    i = if (end < 0) xml.length else end + 3
                }
                xml.startsWith("<?", lt) -> {
                    val end = xml.indexOf("?>", lt + 2)
                    i = if (end < 0) xml.length else end + 2
                }
                xml.startsWith("<!", lt) -> {
                    val end = findTagEnd(xml, lt + 2)
                    i = end + 1
                }
                else -> {
                    val gt = findTagEnd(xml, lt + 1)
                    if (gt >= xml.length) break
                    val raw = xml.substring(lt + 1, gt).trim()
                    i = gt + 1
                    if (raw.isNotEmpty()) {
                        val closing = raw.startsWith("/")
                        val body = if (closing) raw.substring(1).trim() else raw
                        val selfClosing = body.endsWith("/")
                        val tagText = if (selfClosing) body.dropLast(1).trim() else body
                        val localName = tagText.takeWhile { !it.isWhitespace() }.substringAfterLast(':')
                        if (closing) {
                            if (capture == localName) finishCapture()
                            if (localName == "response") finishResponse()
                        } else {
                            when (localName) {
                                "response" -> {
                                    href = null
                                    name = null
                                    directory = false
                                    size = 0L
                                }
                                "collection" -> directory = true
                                "href", "displayname", "getcontentlength" -> {
                                    capture = localName
                                    text.setLength(0)
                                    if (selfClosing) finishCapture()
                                }
                            }
                            if (selfClosing && localName == "response") finishResponse()
                        }
                    }
                }
            }
        }
        return entries.sortedWith(
            compareBy<WebDavEntry> { !it.isDirectory }
                .thenBy { it.name.lowercase() }
        )
    }

    private fun decodeName(url: String): String {
        val part = url.trimEnd('/').substringAfterLast('/')
        return runCatching { part.decodeURLPart() }.getOrDefault(part)
    }

    private fun basicAuth(username: String, password: String): String =
        "Basic " + Base64.Default.encode("$username:$password".encodeToByteArray())
}

private fun findTagEnd(xml: String, start: Int): Int {
    var quote = '\u0000'
    var i = start
    while (i < xml.length) {
        val c = xml[i]
        if (quote != '\u0000') {
            if (c == quote) quote = '\u0000'
        } else if (c == '"' || c == '\'') {
            quote = c
        } else if (c == '>') {
            return i
        }
        i++
    }
    return xml.length
}

private fun decodeXmlText(raw: String): String {
    if ('&' !in raw) return raw
    val out = StringBuilder(raw.length)
    var i = 0
    while (i < raw.length) {
        val c = raw[i]
        if (c != '&') {
            out.append(c)
            i++
            continue
        }
        val semi = raw.indexOf(';', i + 1)
        if (semi < 0) {
            out.append(c)
            i++
            continue
        }
        val entity = raw.substring(i + 1, semi)
        val decoded: String? = when (entity) {
            "amp" -> "&"
            "lt" -> "<"
            "gt" -> ">"
            "quot" -> "\""
            "apos" -> "'"
            else -> when {
                entity.startsWith("#x") || entity.startsWith("#X") ->
                    entity.substring(2).toIntOrNull(16)?.let(::codePointText)
                entity.startsWith("#") ->
                    entity.substring(1).toIntOrNull()?.let(::codePointText)
                else -> null
            }
        }
        if (decoded != null) {
            out.append(decoded)
            i = semi + 1
        } else {
            out.append(c)
            i++
        }
    }
    return out.toString()
}

private fun codePointText(codePoint: Int): String? {
    if (codePoint < 0 || codePoint > 0x10FFFF) return null
    if (codePoint <= 0xFFFF) return codePoint.toChar().toString()
    val offset = codePoint - 0x10000
    val high = (0xD800 + (offset shr 10)).toChar()
    val low = (0xDC00 + (offset and 0x3FF)).toChar()
    return "$high$low"
}
