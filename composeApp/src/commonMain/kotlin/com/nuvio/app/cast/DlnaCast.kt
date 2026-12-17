package com.nuvio.app.cast

import com.nuvio.app.music.engine.data.createMusicHttpClientEngine
import com.nuvio.app.music.engine.data.musicIoDispatcher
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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/** A DLNA MediaRenderer discovered on the local network. */
data class DlnaRenderer(
    val name: String,
    /** The SSDP LOCATION URL the device description was fetched from. */
    val location: String,
    val avTransportUrl: String,
    val renderingControlUrl: String? = null,
    /** The AVTransport service type the device advertised, sent back in SOAPACTION. */
    val avTransportType: String = DlnaCast.AV_TRANSPORT_SERVICE_TYPE,
)

/** A snapshot of a renderer's transport state and playback position. */
data class DlnaPosition(
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playing: Boolean = false,
    /** Volume 0..1, or null when the renderer has no RenderingControl service or didn't answer. */
    val volume: Float? = null,
    /** Whether the renderer is muted, or null when it isn't known. */
    val muted: Boolean? = null,
)

/**
 * Platform-independent UPnP AVTransport / RenderingControl client for DLNA MediaRenderers.
 *
 * Discovery starts with SSDP M-SEARCH ([ssdpDiscoverDlna], platform-specific because it needs
 * multicast UDP sockets); everything after that — reading the device description, resolving the
 * control URLs and sending SOAP actions — is plain HTTP and shared by Android and iOS.
 */
object DlnaCast {
    const val AV_TRANSPORT_SERVICE_TYPE = "urn:schemas-upnp-org:service:AVTransport:1"
    const val RENDERING_CONTROL_SERVICE_TYPE = "urn:schemas-upnp-org:service:RenderingControl:1"
    const val DEFAULT_SSDP_TIMEOUT_MS = 3_200L

    private val http by lazy {
        HttpClient(createMusicHttpClientEngine()) {
            install(HttpTimeout) {
                requestTimeoutMillis = 8_000
                connectTimeoutMillis = 5_000
                socketTimeoutMillis = 8_000
            }
        }
    }

    /**
     * Finds DLNA renderers on the local network: sends SSDP probes for [timeoutMs], then reads
     * each answering device's description. Devices whose description can't be read or that
     * expose no AVTransport service are skipped.
     */
    suspend fun discoverRenderers(timeoutMs: Long = DEFAULT_SSDP_TIMEOUT_MS): List<DlnaRenderer> =
        withContext(musicIoDispatcher) {
            val locations = ssdpDiscoverDlna(timeoutMs).distinct()
            coroutineScope {
                locations.map { location -> async { deviceDescription(location) } }.awaitAll()
            }.filterNotNull()
        }

    /** Reads and parses the UPnP description at [location]; null on any HTTP or parsing failure. */
    suspend fun deviceDescription(location: String): DlnaRenderer? = withContext(musicIoDispatcher) {
        try {
            val response = http.get(location)
            if (response.status.value !in 200..299) return@withContext null
            parseRendererDescription(response.bodyAsText(), location)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Pulls the friendly name and the AVTransport / RenderingControl control URLs out of a UPnP
     * device description. Mirrors the original XmlPullParser walk: URLBase is only used when it
     * precedes the first device, only the first device is inspected, and services are found under
     * that device's serviceList.
     */
    internal fun parseRendererDescription(xml: String, location: String): DlnaRenderer? {
        val document = runCatching { parseUpnpXml(xml) }.getOrNull() ?: return null
        val root = document.firstChildNamed("root") ?: document

        var urlBase: String? = null
        for (child in root.childElements()) {
            if (child.localName == "URLBase") {
                urlBase = child.trimmedText.takeIf { it.isNotEmpty() }
            } else if (child.localName == "device") {
                break
            }
        }

        val device = root.descendantsNamed("device").firstOrNull() ?: return null
        val name = device.childrenNamed("friendlyName").lastOrNull()?.trimmedText?.takeIf { it.isNotEmpty() }

        var avTransportType: String? = null
        var avTransportUrl: String? = null
        var renderingControlUrl: String? = null
        val services = device.childrenNamed("serviceList").flatMap { it.childrenNamed("service") }
        for (service in services) {
            val serviceType = service.childrenNamed("serviceType").lastOrNull()?.trimmedText.orEmpty()
            val controlUrl = service.childrenNamed("controlURL").lastOrNull()?.trimmedText?.takeIf { it.isNotEmpty() }
            if (serviceType.contains("AVTransport") && avTransportType == null) {
                avTransportType = serviceType
                avTransportUrl = controlUrl
            }
            if (serviceType.contains("RenderingControl") && renderingControlUrl == null) {
                renderingControlUrl = controlUrl
            }
        }

        val transportType = avTransportType ?: return null
        val transportUrl = avTransportUrl ?: return null
        val base = urlBase ?: location
        return DlnaRenderer(
            name = name ?: "DLNA TV",
            location = location,
            avTransportUrl = resolveDlnaUrl(base, transportUrl),
            renderingControlUrl = renderingControlUrl?.let { resolveDlnaUrl(base, it) },
            avTransportType = transportType.ifBlank { AV_TRANSPORT_SERVICE_TYPE },
        )
    }

    /** Sends [name] to [controlUrl] inside a SOAP 1.1 envelope; returns the response body. */
    internal suspend fun action(
        renderer: DlnaRenderer,
        name: String,
        arguments: Map<String, String>,
        controlUrl: String = renderer.avTransportUrl,
        serviceType: String = renderer.avTransportType,
    ): Result<String> = withContext(musicIoDispatcher) {
        try {
            val envelope = soapEnvelope(name, arguments, serviceType)
            val response = http.post(controlUrl) {
                header("SOAPACTION", "\"$serviceType#$name\"")
                contentType(ContentType.parse("text/xml; charset=utf-8"))
                setBody(envelope)
            }
            val body = response.bodyAsText()
            if (response.status.value !in 200..299) {
                val detail = xmlValue(body, "errorDescription") ?: body.take(160)
                throw IllegalStateException("HTTP ${response.status.value}: $detail")
            }
            Result.success(body)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            Result.failure(error)
        }
    }

    /** Builds the DIDL-Lite metadata UPnP renderers expect alongside the media URL. */
    fun didlMetadata(title: String, mediaUrl: String, mimeType: String): String {
        val escapedTitle = xmlEscape(title)
        val url = xmlEscape(mediaUrl)
        val protocolInfo = "http-get:*:$mimeType:*"
        return """<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/"><item id="0" parentID="0" restricted="1"><dc:title>$escapedTitle</dc:title><upnp:class>object.item.videoItem</upnp:class><res protocolInfo="$protocolInfo">$url</res></item></DIDL-Lite>"""
    }

    /** Points the renderer at [mediaUrl] and tells it the title and MIME type of the stream. */
    suspend fun setAvTransportUri(
        renderer: DlnaRenderer,
        mediaUrl: String,
        title: String,
        mimeType: String,
    ): Result<Unit> = action(
        renderer,
        "SetAVTransportURI",
        mapOf(
            "InstanceID" to "0",
            "CurrentURI" to mediaUrl,
            "CurrentURIMetaData" to didlMetadata(title, mediaUrl, mimeType),
        ),
    ).map { }

    suspend fun play(renderer: DlnaRenderer): Result<Unit> =
        action(renderer, "Play", mapOf("InstanceID" to "0", "Speed" to "1")).map { }

    suspend fun pause(renderer: DlnaRenderer): Result<Unit> =
        action(renderer, "Pause", mapOf("InstanceID" to "0")).map { }

    suspend fun stop(renderer: DlnaRenderer): Result<Unit> =
        action(renderer, "Stop", mapOf("InstanceID" to "0")).map { }

    suspend fun seek(renderer: DlnaRenderer, positionMs: Long): Result<Unit> =
        action(
            renderer,
            "Seek",
            mapOf(
                "InstanceID" to "0",
                "Unit" to "REL_TIME",
                "Target" to formatDlnaTime(positionMs.coerceAtLeast(0L)),
            ),
        ).map { }

    /**
     * Reads the transport state, position and (when RenderingControl is available) volume/mute.
     * Returns null when the renderer didn't answer GetPositionInfo.
     */
    suspend fun position(renderer: DlnaRenderer): DlnaPosition? {
        val info = action(renderer, "GetPositionInfo", mapOf("InstanceID" to "0")).getOrNull() ?: return null
        val positionMs = xmlValue(info, "RelTime")?.let(::parseDlnaTime) ?: 0L
        val durationMs = xmlValue(info, "TrackDuration")?.let(::parseDlnaTime) ?: 0L
        val transport = action(renderer, "GetTransportInfo", mapOf("InstanceID" to "0"))
            .getOrNull()?.let { xmlValue(it, "CurrentTransportState") }
        val controlUrl = renderer.renderingControlUrl
        val volume = controlUrl?.let { url ->
            action(renderer, "GetVolume", mapOf("InstanceID" to "0", "Channel" to "Master"), url, RENDERING_CONTROL_SERVICE_TYPE)
                .getOrNull()?.let { body -> xmlValue(body, "CurrentVolume")?.toFloatOrNull()?.div(100f) }
        }
        val muted = controlUrl?.let { url ->
            action(renderer, "GetMute", mapOf("InstanceID" to "0", "Channel" to "Master"), url, RENDERING_CONTROL_SERVICE_TYPE)
                .getOrNull()?.let { body ->
                    val value = xmlValue(body, "CurrentMute")
                    value == "1" || value == "true"
                }
        }
        return DlnaPosition(
            positionMs = positionMs,
            durationMs = durationMs,
            playing = transport.equals("PLAYING", ignoreCase = true),
            volume = volume,
            muted = muted,
        )
    }

    /** Sets the renderer's master volume; [value] is clamped to 0..1 and sent as 0..100. */
    suspend fun setVolume(renderer: DlnaRenderer, value: Float): Result<Unit> {
        val url = renderer.renderingControlUrl
            ?: return Result.failure(IllegalStateException("The renderer has no RenderingControl service."))
        val volume = value.coerceIn(0f, 1f)
        return action(
            renderer,
            "SetVolume",
            mapOf(
                "InstanceID" to "0",
                "Channel" to "Master",
                "DesiredVolume" to (volume * 100).toInt().toString(),
            ),
            url,
            RENDERING_CONTROL_SERVICE_TYPE,
        ).map { }
    }

    suspend fun setMuted(renderer: DlnaRenderer, muted: Boolean): Result<Unit> {
        val url = renderer.renderingControlUrl
            ?: return Result.failure(IllegalStateException("The renderer has no RenderingControl service."))
        return action(
            renderer,
            "SetMute",
            mapOf(
                "InstanceID" to "0",
                "Channel" to "Master",
                "DesiredMute" to if (muted) "1" else "0",
            ),
            url,
            RENDERING_CONTROL_SERVICE_TYPE,
        ).map { }
    }

    /** DLNA seek target / position format: HH:MM:SS. */
    fun formatDlnaTime(ms: Long): String {
        val seconds = ms.coerceAtLeast(0L) / 1000
        val hours = seconds / 3600
        val minutes = seconds / 60 % 60
        val secs = seconds % 60
        return "${pad2(hours)}:${pad2(minutes)}:${pad2(secs)}"
    }

    /** Parses a UPnP time such as `00:01:23` or `0:01:23.500` to milliseconds; 0 when unreadable. */
    fun parseDlnaTime(value: String): Long = try {
        val parts = value.trim().split(':').map { it.substringBefore('.').toLong() }
        (parts.getOrElse(0) { 0L } * 3600 + parts.getOrElse(1) { 0L } * 60 + parts.getOrElse(2) { 0L }) * 1000
    } catch (_: NumberFormatException) {
        0L
    }

    private fun pad2(value: Long): String = if (value < 10) "0$value" else value.toString()

    private fun soapEnvelope(action: String, arguments: Map<String, String>, serviceType: String): String {
        val inner = arguments.entries.joinToString("") { (key, value) -> "<$key>${xmlEscape(value)}</$key>" }
        return """<?xml version="1.0" encoding="utf-8"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body><u:$action xmlns:u="$serviceType">$inner</u:$action></s:Body></s:Envelope>"""
    }
}

/**
 * Sends SSDP M-SEARCH probes for DLNA MediaRenderers on the local network and returns the
 * unique LOCATION URLs from the responses, in arrival order.
 *
 * Platform-specific because SSDP needs raw multicast UDP sockets (and, on Android, a
 * WifiManager MulticastLock). The iOS actual is currently a stub; see DlnaCast.ios.kt.
 */
internal expect suspend fun ssdpDiscoverDlna(timeoutMs: Long): List<String>

private val ssdpLocationHeader = Regex("(?im)^LOCATION\\s*:\\s*(\\S+)")

/** Extracts the LOCATION header from an SSDP M-SEARCH response, or null when it has none. */
internal fun parseSsdpLocation(response: String): String? =
    ssdpLocationHeader.find(response)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }

/**
 * Resolves a device-relative URL against [base] (the description's URLBase or its location):
 * absolute URLs stand alone, `/path` replaces the base path, and a relative path replaces the
 * base's last segment. A small common-safe stand-in for `java.net.URI.resolve`.
 */
internal fun resolveDlnaUrl(base: String, reference: String): String {
    val ref = reference.trim()
    if (ref.isEmpty()) return base
    if (ref.startsWith("http://", ignoreCase = true) || ref.startsWith("https://", ignoreCase = true)) return ref
    val schemeEnd = base.indexOf("://")
    if (schemeEnd < 0) return ref
    val scheme = base.substring(0, schemeEnd)
    if (ref.startsWith("//")) return "$scheme:$ref"

    val baseNoFragment = base.substringBefore('#')
    val baseNoQuery = baseNoFragment.substringBefore('?')
    val authorityStart = schemeEnd + 3
    val pathStart = baseNoQuery.indexOf('/', authorityStart).let { if (it < 0) baseNoQuery.length else it }
    val authority = baseNoQuery.substring(authorityStart, pathStart)
    val basePath = if (pathStart < baseNoQuery.length) baseNoQuery.substring(pathStart) else "/"
    if (ref.startsWith("#")) return baseNoFragment + ref
    if (ref.startsWith("?")) return "$scheme://$authority$basePath$ref"

    val suffixStart = ref.indexOfFirst { it == '?' || it == '#' }
    val refPath = if (suffixStart >= 0) ref.substring(0, suffixStart) else ref
    val refSuffix = if (suffixStart >= 0) ref.substring(suffixStart) else ""
    val merged = if (refPath.startsWith("/")) {
        refPath
    } else {
        val directory = if (basePath.endsWith("/")) basePath else basePath.substringBeforeLast('/', "") + "/"
        directory + refPath
    }
    return "$scheme://$authority${normalizeDlnaPath(merged)}$refSuffix"
}

private fun normalizeDlnaPath(path: String): String {
    val segments = path.split('/')
    val out = ArrayList<String>()
    for (segment in segments) {
        when (segment) {
            "", "." -> Unit
            ".." -> if (out.isNotEmpty()) out.removeAt(out.lastIndex)
            else -> out += segment
        }
    }
    val joined = out.joinToString("/")
    val trailing = if (path.endsWith("/") && joined.isNotEmpty()) "/" else ""
    return "/$joined$trailing"
}
