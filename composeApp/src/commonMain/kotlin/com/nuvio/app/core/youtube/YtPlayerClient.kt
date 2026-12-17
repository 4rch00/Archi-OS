package com.nuvio.app.core.youtube

import com.nuvio.app.music.engine.data.createMusicHttpClientEngine
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** One media stream offered by the YouTube player response. */
data class YtStreamFormat(
    val itag: Int,
    val url: String?,
    val mimeType: String,        // e.g. audio/mp4; codecs="mp4a.40.2"
    val bitrate: Int,
    val averageBitrate: Int? = null,
    val width: Int? = null,
    val height: Int? = null,
    val fps: Int? = null,
    val qualityLabel: String? = null,
    val audioQuality: String? = null,   // e.g. AUDIO_QUALITY_MEDIUM
    val audioSampleRate: Int? = null,   // Hz
    val audioChannels: Int? = null,
    val contentLength: Long? = null,
    val approxDurationMs: Long? = null,
    val hasCipher: Boolean = false,     // true when the response only gave signatureCipher (url null)
) {
    val isAudioOnly: Boolean get() = mimeType.startsWith("audio/")
    val isVideoOnly: Boolean get() = mimeType.startsWith("video/")
    val isProgressive: Boolean get() = !isAudioOnly && !isVideoOnly
    /** mime type without codecs, e.g. "audio/mp4" */
    val mimeBase: String get() = mimeType.substringBefore(';').trim()
    /** codecs attribute value, e.g. "mp4a.40.2", or null */
    val codecs: String?
        get() = Regex("codecs=\"([^\"]+)\"").find(mimeType)?.groupValues?.get(1)
}

/** Parsed result of an InnerTube `player` call for one video. */
data class YtPlayerResult(
    val videoId: String,
    val status: String,           // playabilityStatus.status, e.g. "OK", "UNPLAYABLE", "LOGIN_REQUIRED", "ERROR"
    val reason: String? = null,   // playabilityStatus.reason
    val title: String? = null,
    val author: String? = null,
    val lengthSeconds: Long? = null,
    val formats: List<YtStreamFormat> = emptyList(),          // progressive (audio+video) formats with direct url
    val adaptiveFormats: List<YtStreamFormat> = emptyList(),  // audio-only + video-only
    val clientName: String,
    val hlsManifestUrl: String? = null,
    val dashManifestUrl: String? = null,
) {
    val isOk: Boolean get() = status == "OK"
    /** Audio-only adaptive formats that have a direct URL, highest bitrate first. */
    val audioFormats: List<YtStreamFormat> get() = adaptiveFormats.filter { it.isAudioOnly && !it.url.isNullOrBlank() }.sortedByDescending { it.bitrate }
    /** Progressive formats with direct URL, highest bitrate first. */
    val muxedFormats: List<YtStreamFormat> get() = formats.filter { !it.url.isNullOrBlank() }.sortedByDescending { it.bitrate }

    /**
     * Video-only adaptive formats with a direct URL. MP4 H.264 (`avc1`) formats come first for
     * hardware/MPV compatibility, then other MP4 codecs (e.g. AV1), then other containers;
     * within each group the tallest and highest-bitrate format leads.
     */
    fun videoFormats(): List<YtStreamFormat> = adaptiveFormats
        .filter { it.isVideoOnly && !it.url.isNullOrBlank() }
        .sortedWith(
            compareBy<YtStreamFormat> { it.videoFormatRank() }
                .thenByDescending { it.height ?: 0 }
                .thenByDescending { it.bitrate },
        )
}

/**
 * Resolved stream URLs for OneTube playback. [audioUrl] is null for HLS and progressive
 * (muxed) streams. [headers] stays empty unless a stream needs extra request headers.
 */
data class YtPlaybackUrls(
    val videoUrl: String,
    val audioUrl: String? = null,
    val hlsUrl: String? = null,
    val headers: Map<String, String> = emptyMap(),
)

/**
 * Small multiplatform InnerTube "player" client that resolves direct googlevideo stream URLs
 * for a video id. It talks to the unofficial endpoint
 * `POST https://www.youtube.com/youtubei/v1/player` and asks for the raw player response.
 *
 * Two client configs are tried in order: ANDROID_VR (Quest 3) is the primary because it has
 * been observed to return playable direct-URL adaptive formats without PO tokens or signature
 * deciphering; IOS is the fallback. If a client answers but the video is not playable, the
 * first parsed result is returned so callers can surface its playability status/reason.
 */
object YtPlayerClient {
    private const val ENDPOINT = "https://www.youtube.com/youtubei/v1/player"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val http by lazy {
        HttpClient(createMusicHttpClientEngine()) {
            install(HttpTimeout) {
                requestTimeoutMillis = 20_000
                connectTimeoutMillis = 15_000
                socketTimeoutMillis = 20_000
            }
        }
    }

    private data class ClientConfig(
        val clientName: String,
        val clientVersion: String,
        val apiKey: String,
        val userAgent: String,
        val deviceMake: String,
        val deviceModel: String,
        val osName: String,
        val osVersion: String,
        val androidSdkVersion: Int? = null,
    )

    private val CLIENTS = listOf(
        ClientConfig(
            clientName = "ANDROID_VR",
            clientVersion = "1.62.27",
            apiKey = "AIzaSyA8eiZmM1FaDVjRy-df2KTyQ_vz_yYM39w",
            userAgent = "com.google.android.apps.youtube.vr.oculus/1.62.27 (Linux; U; Android 12; en_US; Quest 3; Build/SQ3A.220605.009.A1) gzip",
            deviceMake = "Oculus",
            deviceModel = "Quest 3",
            osName = "Android",
            osVersion = "12",
            androidSdkVersion = 32,
        ),
        ClientConfig(
            clientName = "IOS",
            clientVersion = "20.10.4",
            apiKey = "AIzaSyB-63vPrdThhKuerbB2N_l7Kwwcxj6yUAc",
            userAgent = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_1 like Mac OS X;)",
            deviceMake = "Apple",
            deviceModel = "iPhone16,2",
            osName = "iPhone",
            osVersion = "18.3.1.22D72",
        ),
    )

    /** Fetches the player response for [videoId], trying each client config in order until one is OK with at least one playable format. */
    suspend fun player(videoId: String, localeTag: String = "en-US"): Result<YtPlayerResult> {
        val id = videoId.trim()
        if (id.isEmpty()) return Result.failure(IllegalArgumentException("videoId is blank"))
        val (hl, gl) = localeParts(localeTag)

        var firstParsed: YtPlayerResult? = null
        var lastError: Throwable? = null
        for (client in CLIENTS) {
            try {
                val result = fetchPlayer(client, id, hl, gl)
                if (result.isUsable()) return Result.success(result)
                if (firstParsed == null) firstParsed = result
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                lastError = e
            }
        }
        firstParsed?.let { return Result.success(it) }
        return Result.failure(
            lastError ?: IllegalStateException("YouTube player request failed for every client"),
        )
    }

    /** Direct-URL audio-only formats for [videoId] (highest bitrate first). Failure if no playable audio stream. */
    suspend fun audioStreams(videoId: String): Result<List<YtStreamFormat>> {
        val result = player(videoId).getOrElse { return Result.failure(it) }
        val audio = result.audioFormats
        if (audio.isNotEmpty()) return Result.success(audio)
        val detail = listOfNotNull(
            result.status.takeIf { it.isNotBlank() },
            result.reason?.takeIf { it.isNotBlank() },
        ).joinToString(" - ")
        val message = if (detail.isEmpty()) {
            "No audio stream available"
        } else {
            "No audio stream available ($detail)"
        }
        return Result.failure(IllegalStateException(message))
    }

    /**
     * Resolves direct playback URLs for [videoId]. Live/upcoming streams (no adaptive video
     * format) use [YtPlayerResult.hlsManifestUrl] when present. Otherwise the best video-only
     * format at most [maxHeight] (MP4 H.264/AV1 preferred) is paired with the best AAC MP4
     * audio-only format, falling back to the highest-bitrate audio. A progressive (muxed)
     * stream is used as a single-URL last resort.
     */
    suspend fun playbackUrls(videoId: String, maxHeight: Int = 1080): Result<YtPlaybackUrls> {
        val result = player(videoId).getOrElse { return Result.failure(it) }
        return playbackUrlsFrom(result, maxHeight)
    }

    /** Resolves [YtPlaybackUrls] from an already fetched player response. */
    internal fun playbackUrlsFrom(result: YtPlayerResult, maxHeight: Int = 1080): Result<YtPlaybackUrls> {
        val videos = result.videoFormats()
        val video = videos.firstOrNull { format ->
            val height = format.height
            height != null && height <= maxHeight
        } ?: videos.firstOrNull { it.height == null }
            ?: videos.minByOrNull { it.height ?: Int.MAX_VALUE }
        val videoUrl = video?.url?.takeIf { it.isNotBlank() }
        if (videoUrl != null) {
            val audio = selectAudioFormat(result)
            return Result.success(
                YtPlaybackUrls(
                    videoUrl = videoUrl,
                    audioUrl = audio?.url?.takeIf { it.isNotBlank() },
                    hlsUrl = result.hlsManifestUrl?.takeIf { it.isNotBlank() },
                ),
            )
        }
        // Live/upcoming streams (or clients without adaptive video) come as HLS.
        result.hlsManifestUrl?.takeIf { it.isNotBlank() }?.let { hls ->
            return Result.success(YtPlaybackUrls(videoUrl = hls, audioUrl = null, hlsUrl = hls))
        }
        // Only progressive (video+audio) formats were offered.
        result.muxedFormats.firstOrNull()?.url?.takeIf { it.isNotBlank() }?.let { muxed ->
            return Result.success(YtPlaybackUrls(videoUrl = muxed, audioUrl = null))
        }
        result.dashManifestUrl?.takeIf { it.isNotBlank() }?.let { dash ->
            return Result.success(YtPlaybackUrls(videoUrl = dash, audioUrl = null))
        }
        val detail = listOfNotNull(
            result.status.takeIf { it.isNotBlank() },
            result.reason?.takeIf { it.isNotBlank() },
        ).joinToString(" - ")
        val message = if (detail.isEmpty()) {
            "No playable stream available for this video"
        } else {
            "No playable stream available ($detail)"
        }
        return Result.failure(IllegalStateException(message))
    }

    /** Best AAC-in-MP4 audio-only format (highest bitrate), else the highest-bitrate audio format. */
    private fun selectAudioFormat(result: YtPlayerResult): YtStreamFormat? {
        val audio = result.audioFormats
        return audio.firstOrNull {
            it.mimeBase.equals("audio/mp4", ignoreCase = true) &&
                it.codecs?.contains("mp4a", ignoreCase = true) == true
        } ?: audio.firstOrNull { it.mimeBase.equals("audio/mp4", ignoreCase = true) }
            ?: audio.firstOrNull()
    }

    private fun YtPlayerResult.isUsable(): Boolean =
        isOk && (
            !hlsManifestUrl.isNullOrBlank() ||
                formats.any { !it.url.isNullOrBlank() } ||
                adaptiveFormats.any { !it.url.isNullOrBlank() }
            )

    private suspend fun fetchPlayer(client: ClientConfig, videoId: String, hl: String, gl: String): YtPlayerResult {
        val body = playerRequestBody(client, videoId, hl, gl)
        val response = http.post("$ENDPOINT?prettyPrint=false&key=${client.apiKey}") {
            header("User-Agent", client.userAgent)
            header("X-YouTube-Client-Name", client.clientName)
            header("X-YouTube-Client-Version", client.clientVersion)
            contentType(ContentType.Application.Json)
            setBody(body.toString())
        }
        val raw = response.bodyAsText()
        if (response.status.value !in 200..299) {
            throw IllegalStateException(
                "YouTube player request failed for ${client.clientName} (HTTP ${response.status.value})",
            )
        }
        val root = json.parseToJsonElement(raw) as? JsonObject
            ?: throw IllegalStateException("YouTube player response was not a JSON object")
        return parsePlayer(root, videoId, client.clientName)
    }

    private fun playerRequestBody(client: ClientConfig, videoId: String, hl: String, gl: String): JsonObject =
        buildJsonObject {
            put(
                "context",
                buildJsonObject {
                    put(
                        "client",
                        buildJsonObject {
                            put("clientName", client.clientName)
                            put("clientVersion", client.clientVersion)
                            put("deviceMake", client.deviceMake)
                            put("deviceModel", client.deviceModel)
                            client.androidSdkVersion?.let { put("androidSdkVersion", it) }
                            put("osName", client.osName)
                            put("osVersion", client.osVersion)
                            put("hl", hl)
                            put("gl", gl)
                        },
                    )
                },
            )
            put("videoId", videoId)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
        }

    /** "en-US" -> (hl=en, gl=US); missing language falls back to "en", missing region to "US". */
    private fun localeParts(localeTag: String): Pair<String, String> {
        val parts = localeTag.trim().replace('_', '-').split('-').filter { it.isNotBlank() }
        val language = parts.firstOrNull()
            ?.takeIf { it.length in 2..3 && it.all { c -> c.isLetter() } }
            ?.lowercase()
            ?: "en"
        val region = parts.drop(1)
            .lastOrNull { it.length == 2 && it.all { c -> c.isLetter() } }
            ?.uppercase()
            ?: "US"
        return language to region
    }

    private fun parsePlayer(root: JsonObject, videoId: String, clientName: String): YtPlayerResult {
        val playability = root["playabilityStatus"] as? JsonObject
        val details = root["videoDetails"] as? JsonObject
        val streaming = root["streamingData"] as? JsonObject
        return YtPlayerResult(
            videoId = videoId,
            status = playability.str("status"),
            reason = playability.strOrNull("reason"),
            title = details.strOrNull("title"),
            author = details.strOrNull("author"),
            lengthSeconds = details.longValue("lengthSeconds"),
            formats = parseFormats(streaming?.get("formats")),
            adaptiveFormats = parseFormats(streaming?.get("adaptiveFormats")),
            clientName = clientName,
            hlsManifestUrl = streaming.strOrNull("hlsManifestUrl")?.takeIf { it.isNotBlank() },
            dashManifestUrl = streaming.strOrNull("dashManifestUrl")?.takeIf { it.isNotBlank() },
        )
    }

    private fun parseFormats(element: JsonElement?): List<YtStreamFormat> {
        val array = element as? JsonArray ?: return emptyList()
        return array.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            val itag = obj.intValue("itag") ?: return@mapNotNull null
            val mimeType = obj.strOrNull("mimeType") ?: return@mapNotNull null
            val directUrl = obj.strOrNull("url")?.takeIf { it.isNotBlank() }
            val hasCipher = directUrl == null &&
                (obj.strOrNull("signatureCipher") != null || obj.strOrNull("cipher") != null)
            YtStreamFormat(
                itag = itag,
                url = directUrl,
                mimeType = mimeType,
                bitrate = obj.intValue("bitrate") ?: 0,
                averageBitrate = obj.intValue("averageBitrate"),
                width = obj.intValue("width"),
                height = obj.intValue("height"),
                fps = obj.intValue("fps"),
                qualityLabel = obj.strOrNull("qualityLabel")?.takeIf { it.isNotBlank() },
                audioQuality = obj.strOrNull("audioQuality")?.takeIf { it.isNotBlank() },
                audioSampleRate = obj.intValue("audioSampleRate"),
                audioChannels = obj.intValue("audioChannels"),
                contentLength = obj.longValue("contentLength"),
                approxDurationMs = obj.longValue("approxDurationMs"),
                hasCipher = hasCipher,
            )
        }
    }

    private fun JsonObject?.str(key: String): String = this?.strOrNull(key).orEmpty()

    private fun JsonObject?.strOrNull(key: String): String? =
        (this?.get(key) as? JsonPrimitive)?.contentOrNull

    /** Reads an integer whether the JSON value is a number or a numeric string (tolerates "30.0"). */
    private fun JsonObject?.intValue(key: String): Int? {
        val primitive = this?.get(key) as? JsonPrimitive ?: return null
        return primitive.intOrNull ?: primitive.doubleOrNull?.toInt()
    }

    /** Reads a long whether the JSON value is a number or a numeric string. */
    private fun JsonObject?.longValue(key: String): Long? {
        val primitive = this?.get(key) as? JsonPrimitive ?: return null
        return primitive.longOrNull ?: primitive.doubleOrNull?.toLong()
    }
}

/** 0 = MP4 H.264 (`avc1`), 1 = other MP4 codecs (e.g. AV1), 2 = other containers (e.g. WebM VP9). */
private fun YtStreamFormat.videoFormatRank(): Int {
    val isMp4 = mimeBase.equals("video/mp4", ignoreCase = true)
    val codec = codecs.orEmpty().lowercase()
    return when {
        isMp4 && codec.contains("avc1") -> 0
        isMp4 -> 1
        else -> 2
    }
}
