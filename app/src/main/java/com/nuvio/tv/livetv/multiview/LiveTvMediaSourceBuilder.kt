package com.nuvio.tv.livetv.multiview

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsExtractorFactory
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import com.nuvio.tv.core.player.DolbyVisionConversionConfig
import com.nuvio.tv.core.player.DolbyVisionExtractorsFactory
import com.nuvio.tv.livetv.data.LiveTvRepository
import com.nuvio.tv.livetv.model.DrmInfo
import com.nuvio.tv.livetv.player.LiveCaptions
import com.nuvio.tv.livetv.player.ContinuousTsDataSourceFactory
import com.nuvio.tv.livetv.player.LenientHlsPlaylistParserFactory
import com.nuvio.tv.livetv.player.FallbackUserAgentHttpDataSourceFactory
import com.nuvio.tv.livetv.player.LiveDns
import com.nuvio.tv.livetv.player.LiveTvUserAgentFallback
import com.nuvio.tv.livetv.sports.probe.SportsProbeHlsPlaylistParserFactory
import com.nuvio.tv.livetv.stalker.StalkerMediaPolicy

private const val PROBE_PROGRESSIVE_CHECK_INTERVAL_BYTES = 64 * 1024

@OptIn(UnstableApi::class)
private object ProbeLoadErrorHandlingPolicy : DefaultLoadErrorHandlingPolicy(0) {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long = C.TIME_UNSET

    override fun getFallbackSelectionFor(
        fallbackOptions: LoadErrorHandlingPolicy.FallbackOptions,
        loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo
    ): LoadErrorHandlingPolicy.FallbackSelection? = null
}

@OptIn(UnstableApi::class)
internal fun liveTsExtractors(observeCaptions: Boolean = true, customDts: Boolean = false): ExtractorsFactory {
    val extractors = DefaultExtractorsFactory()
        .setTsExtractorFlags(DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or
            DefaultTsPayloadReaderFactory.FLAG_OVERRIDE_CAPTION_DESCRIPTORS or
            (if (customDts) DefaultTsPayloadReaderFactory.FLAG_ENABLE_HDMV_DTS_AUDIO_STREAMS else 0))
        .setTsSubtitleFormats(LiveCaptions.formats)
    val base = if (observeCaptions) LiveCaptions.Extractors(extractors) else extractors
    // Reuse VOD's Matroska DTS-HD detection without enabling video conversion.
    return if (customDts) DolbyVisionExtractorsFactory(base, DolbyVisionConversionConfig(active = false)) else base
}

/**
 * Immutable source configuration shared with single-channel Live TV. Each request explicitly
 * supplies its own DRM/format configuration; no singleton channel or caption detector is read.
 */
@OptIn(UnstableApi::class)
internal class LiveTvMediaSourceBuilder(
    private val drm: DrmInfo? = null,
    private val forcedMime: String? = null,
    private val bufferSize: String = "normal",
    private val observeCaptions: Boolean = true,
    private val strictDrm: Boolean = false,
    private val requireHttpSources: Boolean = false,
    private val stalkerPolicy: StalkerMediaPolicy? = null,
    /** Explicit channel intent: the shared Live TV player also opens finite Sports replays. */
    private val continuousTs: Boolean = false,
    /** Optional request-local accounting; ordinary playback keeps its existing transport. */
    private val httpDecorator: ((androidx.media3.datasource.HttpDataSource.Factory) -> androidx.media3.datasource.HttpDataSource.Factory)? = null,
    /** A check must read media, rather than accepting tracks advertised by an HLS manifest. */
    private val requireMediaPreparation: Boolean = false,
    /** A request-scoped transport for checks, including any configured Stalker policy. */
    private val httpFactoryOverride: androidx.media3.datasource.HttpDataSource.Factory? = null,
    private val mediaId: String? = null,
    private val trackProgressiveHttp: ((HttpDataSource.Factory) -> HttpDataSource.Factory)? = null,
    /** "Now playing" (channel name, logo) for the player's MediaSession: Android's media controls, Google Home. */
    private val mediaMetadata: androidx.media3.common.MediaMetadata? = null,
    private val customDts: Boolean = false,
) {
    private fun captionExtractor(factory: DefaultHlsExtractorFactory): HlsExtractorFactory =
        if (observeCaptions) LiveCaptions.Hls(factory) else factory

    fun build(
        url: String,
        headers: Map<String, String>,
        isLive: Boolean,
        subtitles: List<MediaItem.SubtitleConfiguration> = emptyList()
    ): androidx.media3.exoplayer.source.MediaSource {
        // RTSP sources open their own sockets and would bypass the protected HTTP factory.
        require(!requireHttpSources || MultiviewSourcePolicy.allows(url)) {
            "This stream format is unavailable in Multiview"
        }
        // Protected (DRM) streams, e.g. MPEG-DASH with a ClearKey or Widevine license.
        drm?.let { protection ->
            require(!strictDrm || MultiviewSourcePolicy.supportsDrmScheme(protection.scheme)) {
                "This DRM scheme is unavailable in Multiview"
            }
            buildDrmMediaSource(url, headers, isLive, protection, subtitles)?.let { return it }
            check(!strictDrm) { "Protected stream could not be prepared" }
        }
        val item = buildMediaItem(url, isLive, subtitles)
        // A stream read in one go (not HLS or DASH pieces): its connection is closed once done
        // with, never kept for the next request. Some providers send more than they say, and the
        // leftover was read as the next request's answer ("Unexpected status line"), so the first
        // catch-up link asked right after another stream failed.
        val progressive = item.localConfiguration?.mimeType.let { it != MimeTypes.APPLICATION_M3U8 && it != MimeTypes.APPLICATION_MPD }
        val userAgent = userAgentOf(headers)
        val plainHeaders = withoutUserAgent(headers)
        val requestHeaders = if (progressive) {
            LinkedHashMap<String, String>().apply {
                plainHeaders.forEach { (key, value) -> if (!key.equals("Connection", ignoreCase = true)) put(key, value) }
                put("Connection", "close")
            }
        } else plainHeaders
        val baseHttp = httpFactoryOverride ?: stalkerPolicy?.httpFactory()
            ?: httpFactoryWithFallback(userAgent, requestHeaders, plainHeaders)
        val http = httpDecorator?.invoke(baseHttp) ?: baseHttp
        val configuration = checkNotNull(item.localConfiguration)
        // Closed captions: TV channels usually carry them inside the video (CEA-608/708) without
        // announcing them, so the player never offered them and Subtitles only showed "Off".
        // Look for them anyway, the way TV apps do.
        if (configuration.mimeType == MimeTypes.APPLICATION_M3U8) {
            return androidx.media3.exoplayer.hls.HlsMediaSource.Factory(http)
                .apply {
                    if (requireMediaPreparation) {
                        setAllowChunklessPreparation(false)
                        setPlaylistParserFactory(SportsProbeHlsPlaylistParserFactory())
                        setLoadErrorHandlingPolicy(ProbeLoadErrorHandlingPolicy)
                    } else {
                        setPlaylistParserFactory(LenientHlsPlaylistParserFactory())
                    }
                }
                .setExtractorFactory(
                    captionExtractor(
                        androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory(
                            DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or
                                (if (customDts) DefaultTsPayloadReaderFactory.FLAG_ENABLE_HDMV_DTS_AUDIO_STREAMS else 0),
                            /* exposeCea608WhenMissingDeclarations = */ true
                        )
                    )
                )
                .createMediaSource(item)
        }
        // A short live check does not need file-duration seeks even before an extensionless
        // stream's format is known. Ordinary playback retains its narrower TS-only boundary.
        val continuousTransport = continuousTs && isLive &&
            (configuration.mimeType == MimeTypes.VIDEO_MP2T ||
                (requireMediaPreparation && configuration.mimeType == null)) &&
            configuration.uri.scheme?.lowercase() in setOf("http", "https")
        val progressiveHttp = if (continuousTransport) ContinuousTsDataSourceFactory(http) else http
        val transport = trackProgressiveHttp?.invoke(progressiveHttp) ?: progressiveHttp
        val extractors = liveTsExtractors(observeCaptions, customDts)
        if (requireMediaPreparation &&
            Util.inferContentTypeForUriAndMimeType(configuration.uri, configuration.mimeType) == C.CONTENT_TYPE_OTHER
        ) {
            // Let a progressive check read available samples before the loader races ahead.
            return ProgressiveMediaSource.Factory(transport, extractors)
                .setContinueLoadingCheckIntervalBytes(PROBE_PROGRESSIVE_CHECK_INTERVAL_BYTES)
                .setLoadErrorHandlingPolicy(ProbeLoadErrorHandlingPolicy)
                .createMediaSource(item)
        }
        return DefaultMediaSourceFactory(transport, extractors)
            .apply { if (requireMediaPreparation) setLoadErrorHandlingPolicy(ProbeLoadErrorHandlingPolicy) }
            .createMediaSource(item)
    }

    private fun userAgentOf(headers: Map<String, String>): String =
        headers.entries.firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }
            ?.value?.trim()?.takeIf { it.isNotBlank() } ?: LiveTvRepository.DEFAULT_UA

    private fun withoutUserAgent(headers: Map<String, String>): Map<String, String> =
        headers.filterKeys { !it.equals("User-Agent", ignoreCase = true) }

    private fun httpFactoryWithFallback(
        userAgent: String,
        normalHeaders: Map<String, String>,
        sideHeaders: Map<String, String>,
    ): HttpDataSource.Factory {
        val primary = buildHttpFactory(userAgent, normalHeaders, sideHeaders)
        if (userAgent.trim() == LiveTvUserAgentFallback.FALLBACK_USER_AGENT) return primary
        return FallbackUserAgentHttpDataSourceFactory(
            primary,
            buildHttpFactory(LiveTvUserAgentFallback.FALLBACK_USER_AGENT, normalHeaders, sideHeaders),
            userAgent,
        )
    }

    private fun buildHttpFactory(
        userAgent: String,
        normalHeaders: Map<String, String>,
        sideHeaders: Map<String, String> = normalHeaders,
    ): HttpDataSource.Factory = com.nuvio.tv.core.vpn.protectHttpFactory(
        LiveDns.httpFactory(
            DefaultHttpDataSource.Factory()
                .setUserAgent(userAgent)
                .setDefaultRequestProperties(normalHeaders)
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(15_000)
                .setReadTimeoutMs(20_000),
            sideHeaders,
            userAgent,
        ),
        sideHeaders,
        userAgent,
    )

    /**
     * DRM playback, as TiviMate and Kodi do it from "#KODIPROP" playlist lines:
     *  - Widevine / PlayReady: the license server URL (with any headers the playlist gives).
     *  - ClearKey: keys given in the playlist ("kid:key" pairs or a JSON key set), or a ClearKey
     *    license URL. Widevine needs a device that supports it (most Android TV devices do).
     */
    private fun buildDrmMediaSource(
        url: String,
        headers: Map<String, String>,
        isLive: Boolean,
        drm: com.nuvio.tv.livetv.model.DrmInfo,
        subtitles: List<MediaItem.SubtitleConfiguration> = emptyList()
    ): androidx.media3.exoplayer.source.MediaSource? = runCatching {
        val drmUserAgent = userAgentOf(headers)
        val drmRequestHeaders = withoutUserAgent(headers)
        val http = httpFactoryWithFallback(drmUserAgent, drmRequestHeaders, drmRequestHeaders)
        val itemBuilder = buildMediaItem(url, isLive, subtitles).buildUpon()
        if (drm.manifestType == "mpd" || url.lowercase().contains(".mpd")) itemBuilder.setMimeType(MimeTypes.APPLICATION_MPD)
        if (drm.manifestType == "hls") itemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
        // Single-channel defaults remain unchanged; strict multiview accepts supported aliases only.
        val scheme = if (strictDrm) drm.scheme.trim().lowercase() else drm.scheme
        val uuid = when (scheme) {
            "widevine" -> androidx.media3.common.C.WIDEVINE_UUID
            "playready" -> androidx.media3.common.C.PLAYREADY_UUID
            else -> androidx.media3.common.C.CLEARKEY_UUID
        }
        val factory = DefaultMediaSourceFactory(http)
        val license = drm.license.trim()
        if (scheme == "clearkey" && !license.startsWith("http", ignoreCase = true)) {
            // Keys in the playlist: answer license requests locally with them.
            val keySet = clearKeyJson(license) ?: return@runCatching null
            factory.setDrmSessionManagerProvider {
                androidx.media3.exoplayer.drm.DefaultDrmSessionManager.Builder()
                    .setUuidAndExoMediaDrmProvider(androidx.media3.common.C.CLEARKEY_UUID, androidx.media3.exoplayer.drm.FrameworkMediaDrm.DEFAULT_PROVIDER)
                    .setMultiSession(false)
                    .build(androidx.media3.exoplayer.drm.LocalMediaDrmCallback(keySet.toByteArray(Charsets.UTF_8)))
            }
            itemBuilder.setDrmConfiguration(MediaItem.DrmConfiguration.Builder(androidx.media3.common.C.CLEARKEY_UUID).build())
        } else {
            require(!requireHttpSources || MultiviewSourcePolicy.allows(license)) {
                "This DRM license format is unavailable in Multiview"
            }
            // License requests go out with the same User-Agent / Referer as the stream (like
            // TiviMate and Kodi), plus any license headers from the playlist. Without them many
            // license servers refuse the request.
            val licenseHeaders = MultiviewSourcePolicy.licenseHeaders(
                headers, drm.licenseHeaders, caseInsensitiveOverrides = strictDrm,
            )
            val licenseHeadersNoUa = licenseHeaders.filterKeys { !it.equals("User-Agent", true) }
            val licenseUserAgent = licenseHeaders.entries.firstOrNull { it.key.equals("User-Agent", true) }
                ?.value?.trim()?.takeIf { it.isNotEmpty() } ?: LiveTvRepository.DEFAULT_UA
            val explicitLicenseUa = drm.licenseHeaders.keys.any { it.equals("User-Agent", true) }
            // The User-Agent belongs on the data source factory (so the fallback agent can
            // replace it when a host rejects the browser one), not in the request headers,
            // where it would override the fallback. An explicit license User-Agent is kept.
            val licenseRequestHeaders = if (strictDrm || !explicitLicenseUa) licenseHeadersNoUa else licenseHeaders
            // Factory defaults are merged into license requests by Media3. A separate strict
            // factory prevents the stream's Authorization/Cookie from leaking to a license host.
            val rawLicenseHttp = if (strictDrm) {
                httpFactoryWithFallback(licenseUserAgent, licenseHeadersNoUa, licenseHeadersNoUa)
            } else http
            // License servers that answer 307 to a signed URL (as c.mjh.nz does for the NZ
            // channels) break DefaultHttpDataSource, which won't follow a POST redirect; the
            // wrapper replays the license POST to the redirect target (307/308 only).
            val licenseHttp = RedirectFollowingHttpDataSourceFactory(rawLicenseHttp)
            factory.setDrmSessionManagerProvider(
                androidx.media3.exoplayer.drm.DefaultDrmSessionManagerProvider().apply { setDrmHttpDataSourceFactory(licenseHttp) }
            )
            itemBuilder.setDrmConfiguration(
                MediaItem.DrmConfiguration.Builder(uuid)
                    .setLicenseUri(license)
                    .setLicenseRequestHeaders(licenseRequestHeaders)
                    .setMultiSession(true)
                    .build()
            )
        }
        factory.createMediaSource(itemBuilder.build())
    }.getOrNull()

    /**
     * A ClearKey key set (JSON) from what playlists give: "kid:key" pairs (hex or base64,
     * comma-separated), or a JSON key set as is.
     */
    private fun clearKeyJson(raw: String): String? {
        val t = raw.trim()
        if (t.startsWith("{")) return t
        fun b64url(v: String): String {
            val s = v.trim()
            val bytes = if (Regex("^[0-9a-fA-F]+$").matches(s) && s.length % 2 == 0) {
                ByteArray(s.length / 2) { i -> s.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
            } else {
                runCatching { android.util.Base64.decode(s.replace('-', '+').replace('_', '/'), android.util.Base64.DEFAULT) }
                    .getOrElse { return "" }
            }
            return android.util.Base64.encodeToString(bytes, android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP)
        }
        val keys = t.split(',').mapNotNull { pair ->
            val kid = pair.substringBefore(':').trim()
            val key = pair.substringAfter(':', "").trim()
            if (kid.isEmpty() || key.isEmpty()) null
            else org.json.JSONObject().put("kty", "oct").put("kid", b64url(kid)).put("k", b64url(key))
        }
        if (keys.isEmpty()) return null
        return org.json.JSONObject().put("keys", org.json.JSONArray(keys)).put("type", "temporary").toString()
    }

    private fun buildMediaItem(
        url: String,
        isLive: Boolean,
        subtitles: List<MediaItem.SubtitleConfiguration> = emptyList()
    ): MediaItem {
        val builder = MediaItem.Builder().setUri(Uri.parse(url))
        if (subtitles.isNotEmpty()) builder.setSubtitleConfigurations(subtitles)
        mediaId?.let(builder::setMediaId)
        mediaMetadata?.let(builder::setMediaMetadata)
        val lower = url.lowercase().substringBefore('?')
        when {
            forcedMime != null -> builder.setMimeType(forcedMime)
            com.nuvio.tv.livetv.player.LiveStreamFormats.isHls(url) -> builder.setMimeType(MimeTypes.APPLICATION_M3U8)
            lower.endsWith(".mpd") -> builder.setMimeType(MimeTypes.APPLICATION_MPD)
            lower.endsWith(".ts") -> builder.setMimeType(MimeTypes.VIDEO_MP2T)
        }
        if (isLive) {
            // How far behind "live" to play. Playing very close to live (it was 8 seconds) left
            // almost no room for a slow segment, so some providers kept buffering; now it
            // follows the stream's own recommendation, with more room for bigger buffers.
            val offset = when (bufferSize) {
                "none" -> 3_000L
                "small" -> 10_000L
                "large" -> 30_000L
                "xlarge" -> 45_000L
                else -> null
            }
            builder.setLiveConfiguration(
                MediaItem.LiveConfiguration.Builder()
                    .apply { if (offset != null) setTargetOffsetMs(offset) }
                    // No speeding up / slowing down to chase the live edge (can cause stutter).
                    .setMinPlaybackSpeed(1f)
                    .setMaxPlaybackSpeed(1f)
                    .build()
            )
        }
        return builder.build()
    }

}

/**
 * Follows 307/308 redirects for a single request, replaying the method and body. License
 * servers that redirect to a signed URL (c.mjh.nz → switch.tv) break the default HTTP stack,
 * which won't follow a POST redirect and surfaces the 307 as a license failure instead.
 * Only 307/308 are followed: they are the codes that preserve method and body by definition.
 */
internal class RedirectFollowingHttpDataSourceFactory(
    private val upstream: HttpDataSource.Factory
) : HttpDataSource.Factory {
    override fun createDataSource(): HttpDataSource = RedirectFollowingHttpDataSource(upstream)

    override fun setDefaultRequestProperties(defaultRequestProperties: Map<String, String>): HttpDataSource.Factory {
        upstream.setDefaultRequestProperties(defaultRequestProperties)
        return this
    }
}

internal class RedirectFollowingHttpDataSource(
    private val factory: HttpDataSource.Factory
) : HttpDataSource {
    private var active: HttpDataSource? = null
    private val listeners = mutableListOf<TransferListener>()
    private val requestProperties = mutableMapOf<String, String>()

    override fun addTransferListener(transferListener: TransferListener) {
        listeners += transferListener
    }

    override fun setRequestProperty(name: String, value: String) {
        requestProperties[name] = value
        active?.setRequestProperty(name, value)
    }

    override fun clearRequestProperty(name: String) {
        requestProperties.remove(name)
        active?.clearRequestProperty(name)
    }

    override fun clearAllRequestProperties() {
        requestProperties.clear()
        active?.clearAllRequestProperties()
    }

    override fun open(dataSpec: DataSpec): Long {
        var spec = dataSpec
        var redirects = 0
        while (true) {
            val source = factory.createDataSource()
            listeners.forEach(source::addTransferListener)
            requestProperties.forEach { (name, value) -> source.setRequestProperty(name, value) }
            try {
                active = source
                return source.open(spec)
            } catch (failure: HttpDataSource.HttpDataSourceException) {
                // Transport wrappers (VPN routing, DNS fallback) may re-wrap an HTTP status as
                // a plain HttpDataSourceException; find the response code inside the chain.
                val response = invalidResponse(failure) ?: throw failure
                val target = redirectTarget(response, spec, redirects) ?: throw failure
                runCatching { source.close() }
                com.nuvio.tv.livetv.model.LiveTvLoadReport.add(
                    "License request HTTP ${response.responseCode} from ${spec.uri.host ?: "unknown host"}, " +
                        "redirect to ${target.uri.host ?: "unknown host"} (following)"
                )
                spec = target
                redirects++
            }
        }
    }

    private fun invalidResponse(failure: Throwable): HttpDataSource.InvalidResponseCodeException? {
        var cause: Throwable? = failure
        var depth = 0
        while (cause != null && depth++ < 8) {
            if (cause is HttpDataSource.InvalidResponseCodeException) return cause
            cause = cause.cause
        }
        return null
    }

    private fun redirectTarget(
        failure: HttpDataSource.InvalidResponseCodeException,
        spec: DataSpec,
        redirects: Int
    ): DataSpec? {
        if (redirects >= MAX_REDIRECTS) return null
        if (failure.responseCode != 307 && failure.responseCode != 308) return null
        val location = failure.headerFields.entries
            .firstOrNull { it.key.equals("Location", true) }?.value?.firstOrNull()
            ?.takeIf { it.isNotBlank() } ?: return null
        val resolved = runCatching { java.net.URI(spec.uri.toString()).resolve(location) }.getOrNull()
            ?: return null
        if (resolved.host.isNullOrBlank()) return null
        return spec.buildUpon().setUri(Uri.parse(resolved.toString())).build()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        checkNotNull(active) { "read before open" }.read(buffer, offset, length)

    override fun close() {
        active?.close()
    }

    override fun getUri(): Uri? = active?.uri

    override fun getResponseCode(): Int = active?.responseCode ?: 0

    override fun getResponseHeaders(): Map<String, List<String>> = active?.responseHeaders ?: emptyMap()

    private companion object {
        const val MAX_REDIRECTS = 5
    }
}
