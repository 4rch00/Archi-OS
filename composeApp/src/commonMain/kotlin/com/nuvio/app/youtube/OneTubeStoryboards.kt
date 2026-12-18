package com.nuvio.app.youtube

import com.nuvio.app.music.engine.data.createMusicHttpClientEngine
import com.nuvio.app.music.engine.data.musicIoDispatcher
import com.nuvio.app.youtube.innertube.YouTubeiParser
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * One quality level of a YouTube storyboard sprite sheet. The level index is the `$L` value in
 * the base URL template, [cols] x [rows] is the grid of frames on each sheet, and [intervalMs]
 * is the spacing between consecutive frames on the video timeline.
 */
data class YtStoryboardLevel(
    val index: Int,
    val width: Int,
    val height: Int,
    val cols: Int,
    val rows: Int,
    val intervalMs: Int,
    val imageName: String,
    val sigh: String?,
)

/** A cell of a storyboard sheet: the sheet URL plus the grid position and cell geometry. */
data class YtStoryboardFrame(
    val sheetUrl: String,
    val sheet: Int,
    val col: Int,
    val row: Int,
    val cols: Int,
    val rows: Int,
    val cellWidth: Int,
    val cellHeight: Int,
)

/**
 * Parsed storyboard for one video: a URL template plus the chosen quality level, together with
 * the time -> sheet/cell math used by the seek preview.
 */
data class YtStoryboard(
    val baseUrl: String,
    val levels: List<YtStoryboardLevel>,
    val level: YtStoryboardLevel,
) {
    /** Sheet and cell that cover [positionMs]; null when the storyboard has no usable level. */
    fun frameAt(positionMs: Long): YtStoryboardFrame? {
        val cols = level.cols
        val rows = level.rows
        val width = level.width
        val height = level.height
        if (cols <= 0 || rows <= 0 || width <= 0 || height <= 0) return null
        val cellCount = cols * rows
        val intervalMs = level.intervalMs.takeIf { it > 0 }?.toLong() ?: DEFAULT_INTERVAL_MS
        val frame = (positionMs.coerceAtLeast(0L) / intervalMs).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val sheet = frame / cellCount
        val cell = frame % cellCount
        val col = cell % cols
        val row = cell / cols
        val url = sheetUrl(sheet) ?: return null
        return YtStoryboardFrame(
            sheetUrl = url,
            sheet = sheet,
            col = col,
            row = row,
            cols = cols,
            rows = rows,
            cellWidth = width,
            cellHeight = height,
        )
    }

    /** Expanded sprite-sheet URL for sheet number [sheet] of the chosen [level]. */
    fun sheetUrl(sheet: Int): String? {
        var url = baseUrl.replace("\\/", "/").trim()
        if (url.isEmpty()) return null
        val levelIndex = level.index.toString()
        val sheetNumber = sheet.coerceAtLeast(0).toString()
        val sigh = level.sigh.orEmpty()
        url = url.replace("\$L", levelIndex)
        // $N is the per-level image name template (e.g. "default" or "M$M"); replace it before $M
        // so a template that itself contains $M expands to the sheet number too.
        url = url.replace("\$N", level.imageName)
        url = url.replace("\$M", sheetNumber)
        url = url.replace("\$W", level.width.toString())
        url = url.replace("\$H", level.height.toString())
        url = url.replace("\$s", sigh)
        url = url.replace("\$t", level.intervalMs.coerceAtLeast(0).toString())
        if (sigh.isNotEmpty() && !url.contains("?sigh=") && !url.contains("&sigh=")) {
            url += if (url.contains('?')) "&sigh=$sigh" else "?sigh=$sigh"
        }
        return url
    }

    companion object {
        /** Fallback spacing for the "default" level whose spec interval is 0. */
        private const val DEFAULT_INTERVAL_MS = 1_000L
    }
}

/**
 * Resolves YouTube storyboard specs for the seek preview. Watch (`next`) responses carry no
 * storyboard block, so the spec is fetched from the `player` response and cached per video.
 * Live/upcoming streams have no seekable storyboard preview.
 */
object OneTubeStoryboards {
    private const val ENDPOINT = "https://www.youtube.com/youtubei/v1/player"
    private const val MAX_CACHE = 32

    private data class StoryboardClient(
        val clientName: String,
        val clientVersion: String,
        val apiKey: String,
        val userAgent: String,
        val clientNameHeader: String = clientName,
        val deviceMake: String? = null,
        val deviceModel: String? = null,
        val osName: String? = null,
        val osVersion: String? = null,
        val androidSdkVersion: Int? = null,
    )

    private val clients = listOf(
        StoryboardClient(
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
        StoryboardClient(
            clientName = "IOS",
            clientVersion = "20.10.4",
            apiKey = "AIzaSyB-63vPrdThhKuerbB2N_l7Kwwcxj6yUAc",
            userAgent = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_1 like Mac OS X;)",
            deviceMake = "Apple",
            deviceModel = "iPhone16,2",
            osName = "iPhone",
            osVersion = "18.3.1.22D72",
        ),
        StoryboardClient(
            clientName = "WEB",
            clientVersion = "2.20250101.00.00",
            apiKey = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8",
            userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36",
            clientNameHeader = "1",
        ),
    )

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val lock = Mutex()
    private val cache = LinkedHashMap<String, YtStoryboard?>()

    private val http by lazy {
        HttpClient(createMusicHttpClientEngine()) {
            install(HttpTimeout) {
                requestTimeoutMillis = 20_000
                connectTimeoutMillis = 10_000
                socketTimeoutMillis = 20_000
            }
        }
    }

    /** Parses a storyboard spec string; null when the spec is missing or malformed. */
    fun parse(spec: String?): YtStoryboard? = parseSpec(spec)

    /**
     * Returns the storyboard for [videoId]. When the watch response already carried [spec] it is
     * parsed directly; otherwise the player response is asked for it once. Failures are cached as
     * null so scrolling/scrubbing never repeats a failing lookup for the same video.
     */
    suspend fun load(videoId: String, spec: String? = null): YtStoryboard? {
        val id = videoId.trim()
        if (id.isEmpty()) return null
        val direct = spec?.trim()?.takeIf { it.isNotEmpty() }
        if (direct != null) {
            parse(direct)?.let { parsed ->
                lock.withLock { putLocked(id, parsed) }
                return parsed
            }
        }
        var hit = false
        var cached: YtStoryboard? = null
        lock.withLock {
            if (cache.containsKey(id)) {
                hit = true
                cached = cache[id]
            }
        }
        if (hit) return cached
        val fetched = fetchSpec(id)
        val parsed = parse(fetched)
        lock.withLock { putLocked(id, parsed) }
        return parsed
    }

    private fun putLocked(videoId: String, storyboard: YtStoryboard?) {
        if (cache.size >= MAX_CACHE && !cache.containsKey(videoId)) cache.clear()
        cache[videoId] = storyboard
    }

    private suspend fun fetchSpec(videoId: String): String? = withContext(musicIoDispatcher) {
        for (client in clients) {
            val spec = try {
                fetchSpecWith(client, videoId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
            if (!spec.isNullOrBlank()) return@withContext spec
        }
        null
    }

    private suspend fun fetchSpecWith(client: StoryboardClient, videoId: String): String? {
        val body = buildJsonObject {
            put(
                "context",
                buildJsonObject {
                    put(
                        "client",
                        buildJsonObject {
                            put("clientName", client.clientName)
                            put("clientVersion", client.clientVersion)
                            put("hl", "en")
                            put("gl", "US")
                            client.deviceMake?.let { put("deviceMake", it) }
                            client.deviceModel?.let { put("deviceModel", it) }
                            client.osName?.let { put("osName", it) }
                            client.osVersion?.let { put("osVersion", it) }
                            client.androidSdkVersion?.let { put("androidSdkVersion", it) }
                        },
                    )
                },
            )
            put("videoId", videoId)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
        }
        val response = http.post("$ENDPOINT?prettyPrint=false&key=${client.apiKey}") {
            header("User-Agent", client.userAgent)
            header("X-YouTube-Client-Name", client.clientNameHeader)
            header("X-YouTube-Client-Version", client.clientVersion)
            contentType(ContentType.Application.Json)
            setBody(body.toString())
        }
        if (response.status.value !in 200..299) return null
        val raw = response.bodyAsText()
        val root = json.parseToJsonElement(raw) as? JsonObject ?: return null
        return YouTubeiParser.parseStoryboardSpec(root)
    }

    /** Pure spec parser: `url|w#h#frames#cols#rows#intervalMs#imageName#sigh|...` (live specs are rejected). */
    internal fun parseSpec(spec: String?): YtStoryboard? {
        val raw = spec?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val sections = raw.split('|')
        if (sections.size < 2) return null
        val baseUrl = sections[0].replace("\\/", "/").trim()
        if (baseUrl.isEmpty()) return null
        val levels = ArrayList<YtStoryboardLevel>(sections.size - 1)
        for (sectionIndex in 1 until sections.size) {
            val parts = sections[sectionIndex].split('#')
            if (parts.size < 7) continue
            val width = parts[0].trim().toIntOrNull() ?: continue
            val height = parts[1].trim().toIntOrNull() ?: continue
            val cols = parts[3].trim().toIntOrNull() ?: continue
            val rows = parts[4].trim().toIntOrNull() ?: continue
            val intervalMs = parts[5].trim().toIntOrNull() ?: 0
            val imageName = parts[6].trim()
            val sigh = parts.getOrNull(7)?.trim()?.takeIf { it.isNotEmpty() }
            if (width <= 0 || height <= 0 || cols <= 0 || rows <= 0) continue
            levels += YtStoryboardLevel(
                index = sectionIndex - 1,
                width = width,
                height = height,
                cols = cols,
                rows = rows,
                intervalMs = intervalMs,
                imageName = imageName,
                sigh = sigh,
            )
        }
        if (levels.isEmpty()) return null
        return YtStoryboard(
            baseUrl = baseUrl,
            levels = levels,
            level = chooseLevel(levels),
        )
    }

    /**
     * Prefers the widest level with at least 4 columns (so a sheet has enough frames on one
     * row), ties broken by more columns; ignores levels with no frame interval when timed levels
     * exist. Mirrors the Android storyboard parser's choice.
     */
    internal fun chooseLevel(levels: List<YtStoryboardLevel>): YtStoryboardLevel {
        val timed = levels.filter { it.intervalMs > 0 }
        val pool = timed.ifEmpty { levels }
        val regular = pool.filter { it.cols >= 4 }
        val candidates = regular.ifEmpty { pool }
        return candidates.maxWithOrNull(
            compareBy<YtStoryboardLevel> { it.width }.thenBy { it.cols },
        ) ?: levels.first()
    }
}
