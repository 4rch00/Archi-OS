package com.nuvio.app.livetv.sports

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.livetv.platform.LiveTvFiles
import com.nuvio.app.livetv.platform.LiveTvPlatform
import com.nuvio.app.music.engine.data.createMusicHttpClientEngine
import com.nuvio.app.music.engine.data.musicIoDispatcher
import com.nuvio.app.youtube.innertube.YouTubei
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A replay, condensed game, recap or highlight for a finished game. */
data class SportsVideo(
    val id: String,
    val title: String,
    val kind: Kind,
    val source: String,
    val seconds: Int?,
    val url: String,
) {
    enum class Kind { CONDENSED, RECAP, HIGHLIGHTS, PLAY }

    val youtubeId: String? get() = YouTubeId.find(url)?.groupValues?.get(1)
    val needsNhlResolve: Boolean get() = url.startsWith(NHL_SCHEME)

    companion object {
        private val YouTubeId = Regex("""(?:youtube\.com/(?:watch\?(?:.*&)?v=|embed/|shorts/)|youtu\.be/)([A-Za-z0-9_-]{11})""")
        internal const val NHL_SCHEME = "nhlvideo:"
    }
}

/**
 * Builds a finished game's official videos and YouTube highlights, then keeps them in a small
 * on-device JSON file so opening the game again doesn't search for them again.
 *
 * ESPN comes from the game summary the page already reads. NHL and MLB use their public APIs.
 * YouTube uses the app's own engine (the same one OneTube and Music use), so no API key or
 * extra data service is needed.
 */
internal object SportsHighlights {
    private const val TAG = "SportsHighlights"
    private const val TTL_MS = 6L * 60 * 60 * 1000
    private const val MAX_CACHE_FILES = 200
    private const val NHL_LEAGUE = "hockey/nhl"
    private const val MLB_LEAGUE = "baseball/mlb"
    private const val NHL_ACCOUNT = "6415718365001"
    private const val NHL_PLAYER = "D3UCGynRWU"
    private const val NHL_POLICY_KEY = "BCpkADawqM3l37Vq8trLJ95vVwxubXYZXYglAopEZXQTHTWX3YdalyF9xmkuknxjBgiMYwt8VZ_OZ1jAjYxz_yzuNh_cjC3uOaMspVTD-hZfNUHtNnBnhVD0Gmsih8TBF8QlQFXiCQM3W_u4ydJ1qK2Rx8ZutCUg3PHb7Q"
    private val POLICY_KEY = Regex("policyKey:\"([^\"]+)\"")
    private val NHL_CLIP_ID = Regex("""(\d{10,})""")
    private const val SAME_GAME_MS = 5 * 60 * 60 * 1000L
    private val SOURCE_ORDER = listOf("NHL", "MLB", "ESPN", "YouTube")
    private const val CACHE_DIR = "sports/highlights"

    private val http: HttpClient by lazy {
        HttpClient(createMusicHttpClientEngine()) {
            install(HttpTimeout) {
                requestTimeoutMillis = 20_000
                connectTimeoutMillis = 10_000
                socketTimeoutMillis = 20_000
            }
        }
    }

    @Volatile private var nhlPolicyKey = NHL_POLICY_KEY

    suspend fun load(
        ev: SportsEvent,
        espnSummary: JsonObject?,
    ): List<SportsVideo> = withContext(musicIoDispatcher) {
        val name = cacheName(ev)
        val now = Clock.System.now().toEpochMilliseconds()
        readCache(name)?.takeIf { now - it.first < TTL_MS }?.let { return@withContext it.second }

        val videos = ArrayList<SportsVideo>()
        if (espnSummary != null) videos += fromEspn(espnSummary)
        when (ev.leagueId) {
            NHL_LEAGUE -> videos += fromNhl(ev)
            MLB_LEAGUE -> videos += fromMlb(ev)
        }
        videos += fromYouTube(ev)

        val seen = HashSet<String>()
        val cleaned = videos
            .filter { it.url.isNotBlank() && seen.add(it.url) }
            .sortedWith(compareBy({ it.kind.ordinal }, { sourceRank(it.source) }))
        // A game can list dozens of single plays; a dozen is plenty at the end.
        val result = cleaned.filter { it.kind != SportsVideo.Kind.PLAY }.take(30) +
            cleaned.filter { it.kind == SportsVideo.Kind.PLAY }.take(12)
        if (result.isNotEmpty()) writeCache(name, result)
        result
    }

    /** NHL's Brightcove links are worked out when one is picked; the other links play as they are. */
    suspend fun playableUrl(video: SportsVideo): String? = withContext(musicIoDispatcher) {
        if (!video.needsNhlResolve) return@withContext video.url
        val id = video.url.removePrefix(SportsVideo.NHL_SCHEME)
        runCatching { brightcove(id) }.getOrNull()
    }

    // ------------------------------------------------------------------ ESPN

    private fun fromEspn(root: JsonObject): List<SportsVideo> {
        val array = root.arr("videos") ?: return emptyList()
        val out = ArrayList<SportsVideo>()
        for (i in 0 until array.size) {
            val v = array.objAt(i) ?: continue
            val title = v.str("headline").trim()
            if (title.isBlank()) continue
            val links = v.obj("links")?.obj("source")
            val url = links?.obj("HLS")?.str("href")?.takeIf { it.startsWith("https://") }
                ?: links?.obj("HD")?.str("href")?.takeIf { it.startsWith("https://") }
                ?: links?.str("href")?.takeIf { it.startsWith("https://") }
                ?: continue
            val coverage = v.obj("tracking")?.str("coverageType").orEmpty()
            val kind = when {
                title.contains("condensed", true) -> SportsVideo.Kind.CONDENSED
                title.contains("recap", true) -> SportsVideo.Kind.RECAP
                coverage.contains("Game Highlight", true) || title.contains("Game Highlights", true) ->
                    SportsVideo.Kind.HIGHLIGHTS
                else -> SportsVideo.Kind.PLAY
            }
            out += SportsVideo(
                id = "espn:" + v.str("id", url),
                title = title,
                kind = kind,
                source = "ESPN",
                seconds = v.int("duration").takeIf { it > 0 },
                url = url
            )
        }
        return out
    }

    // ------------------------------------------------------------------ NHL

    private suspend fun fromNhl(ev: SportsEvent): List<SportsVideo> {
        val game = findNhlGame(ev) ?: return emptyList()
        val title = gameTitle(ev)
        val out = ArrayList<SportsVideo>()
        fun add(path: String?, kind: SportsVideo.Kind, name: String) {
            val id = path?.let { NHL_CLIP_ID.find(it)?.groupValues?.get(1) ?: it.takeIf { s -> s.all { ch -> ch.isDigit() } } } ?: return
            out += SportsVideo("nhl:$id", name, kind, "NHL", null, SportsVideo.NHL_SCHEME + id)
        }
        add(game.str("condensedGame"), SportsVideo.Kind.CONDENSED, "$title · Condensed game")
        add(game.str("threeMinRecap"), SportsVideo.Kind.RECAP, "$title · Recap")
        val goals = game.arr("goals") ?: JsonArray(emptyList())
        for (i in 0 until goals.size) {
            val goal = goals.objAt(i) ?: continue
            val clip = goal.long("highlightClip").takeIf { it > 0 } ?: continue
            val who = goal.obj("name")?.str("default").orEmpty()
            val period = goal.obj("periodDescriptor")?.let { p ->
                when (p.str("periodType")) {
                    "OT" -> "OT"
                    "SO" -> "Shootout"
                    else -> "P" + p.int("number")
                }
            }.orEmpty()
            val name = listOf("Goal", who.takeIf { it.isNotBlank() }.orEmpty(), "$period ${goal.str("timeInPeriod")}".trim())
                .filter { it.isNotBlank() }
                .joinToString(" · ")
            out += SportsVideo("nhl:$clip", name, SportsVideo.Kind.PLAY, "NHL", null, SportsVideo.NHL_SCHEME + clip)
        }
        return out
    }

    private suspend fun findNhlGame(ev: SportsEvent): JsonObject? {
        for (shift in listOf(0L, -1L, 1L)) {
            val raw = get("https://api-web.nhle.com/v1/score/" + newYorkDate(ev.startMs + shift * 86_400_000L))
                ?: continue
            val root = runCatching { jsonObjectOf(raw) }.getOrNull() ?: continue
            val games = root.arr("games") ?: continue
            for (i in 0 until games.size) {
                val game = games.objAt(i) ?: continue
                val start = parseIso(game.str("startTimeUTC"))
                if (start != null && kotlin.math.abs(start - ev.startMs) > SAME_GAME_MS) continue
                val away = game.obj("awayTeam")
                val home = game.obj("homeTeam")
                if (sameTeam(ev.away, away) && sameTeam(ev.home, home)) return game
            }
        }
        return null
    }

    private fun sameTeam(side: Side?, team: JsonObject?): Boolean {
        team ?: return false
        val our = side?.team ?: return false
        val abbr = team.str("abbrev")
        if (abbr.isNotBlank() && abbr.equals(our.abbr, true)) return true
        val name = team.obj("name")?.str("default").orEmpty()
        if (name.isBlank()) return false
        val a = normalize(name)
        return listOf(our.name, our.fullName).map(::normalize).any { it.isNotEmpty() && (it == a || it.contains(a) || a.contains(it)) }
    }

    private suspend fun brightcove(id: String): String? {
        suspend fun ask(): String? {
            val response = http.get("https://edge.api.brightcove.com/playback/v1/accounts/$NHL_ACCOUNT/videos/$id") {
                header("Accept", "application/json;pk=$nhlPolicyKey")
            }
            if (!response.status.isSuccess()) return null
            val root = jsonObjectOf(response.bodyAsText())
            val sources = root.arr("sources") ?: return null
            val list = sources.objs().filter { s -> s.str("src").startsWith("https://") && s.obj("key_systems") == null }
            return list.firstOrNull { s -> s.str("type").contains("mpegurl", true) }?.str("src")
                ?: list.filter { s -> s.str("container").equals("MP4", true) }
                    .maxByOrNull { s -> s.int("height") }
                    ?.str("src")
        }
        ask()?.let { return it }
        // The key NHL's own player uses can change; read the current one and try once more.
        val js = get("https://players.brightcove.net/$NHL_ACCOUNT/${NHL_PLAYER}_default/index.min.js") ?: return null
        val key = POLICY_KEY.find(js)?.groupValues?.get(1) ?: return null
        nhlPolicyKey = key
        return ask()
    }

    // ------------------------------------------------------------------ MLB

    private suspend fun fromMlb(ev: SportsEvent): List<SportsVideo> {
        val pk = findMlbGame(ev) ?: return emptyList()
        val raw = get("https://statsapi.mlb.com/api/v1/game/$pk/content") ?: return emptyList()
        val items = runCatching {
            jsonObjectOf(raw).obj("highlights")
                ?.obj("highlights")
                ?.arr("items")
        }.getOrNull() ?: return emptyList()
        val out = ArrayList<SportsVideo>()
        for (i in 0 until items.size) {
            val item = items.objAt(i) ?: continue
            val title = item.str("title").ifBlank { item.str("headline") }.trim()
            if (title.isBlank()) continue
            val keywords = item.arr("keywordsAll")?.let { k ->
                (0 until k.size).map { n -> k.objAt(n)?.str("value").orEmpty().lowercase() }
            }.orEmpty()
            val kind = when {
                keywords.any { "condensed" in it } || title.startsWith("Condensed Game", true) -> SportsVideo.Kind.CONDENSED
                keywords.any { it == "game-recap" || it == "mlbcom_game_recap" } -> SportsVideo.Kind.RECAP
                else -> SportsVideo.Kind.PLAY
            }
            val url = mlbPlayback(item.arr("playbacks")) ?: continue
            out += SportsVideo(
                id = "mlb:" + item.str("id", url),
                title = title,
                kind = kind,
                source = "MLB",
                seconds = parseClock(item.str("duration")),
                url = url
            )
        }
        return out
    }

    private suspend fun findMlbGame(ev: SportsEvent): Long? {
        for (shift in listOf(0L, -1L, 1L)) {
            val raw = get("https://statsapi.mlb.com/api/v1/schedule?sportId=1&date=" + newYorkDate(ev.startMs + shift * 86_400_000L))
                ?: continue
            val dates = runCatching { jsonObjectOf(raw).arr("dates") }.getOrNull() ?: continue
            for (d in 0 until dates.size) {
                val games = dates.objAt(d)?.arr("games") ?: continue
                for (i in 0 until games.size) {
                    val game = games.objAt(i) ?: continue
                    val start = parseIso(game.str("gameDate"))
                    if (start != null && kotlin.math.abs(start - ev.startMs) > SAME_GAME_MS) continue
                    val teams = game.obj("teams")
                    val away = teams?.obj("away")?.obj("team")?.str("name").orEmpty()
                    val home = teams?.obj("home")?.obj("team")?.str("name").orEmpty()
                    if (teamMatches(ev.away, away) && teamMatches(ev.home, home)) {
                        return game.long("gamePk").takeIf { it > 0 }
                    }
                }
            }
        }
        return null
    }

    private fun teamMatches(side: Side?, name: String): Boolean {
        if (name.isBlank()) return false
        val team = side?.team ?: return false
        val n = normalize(name)
        return listOf(team.name, team.fullName).map(::normalize)
            .any { it.isNotEmpty() && (it == n || it.contains(n) || n.contains(it)) }
    }

    private fun mlbPlayback(array: JsonArray?): String? {
        array ?: return null
        val urls = (0 until array.size).mapNotNull { array.objAt(it) }
            .map { it.str("name") to it.str("url") }
            .filter { it.second.startsWith("https://") }
        return urls.firstOrNull { it.second.contains(".m3u8") }?.second
            ?: urls.firstOrNull { it.first.equals("mp4Avc", true) }?.second
            ?: urls.firstOrNull { it.second.contains(".mp4") }?.second
    }

    // ------------------------------------------------------------------ YouTube

    private suspend fun fromYouTube(ev: SportsEvent): List<SportsVideo> {
        val away = ev.away?.team
        val home = ev.home?.team
        val query = if (away != null && home != null) {
            "${away.name} vs ${home.name} highlights"
        } else {
            "${ev.title} highlights"
        }
        return runCatching {
            val videos = YouTubei.search(query).getOrThrow().videos
            videos
                .filter { item -> !item.isLive && !item.isUpcoming && item.videoId.isNotBlank() }
                .filter { item ->
                    val seconds = parseDurationSeconds(item.durationText)
                    (seconds == null || seconds in 90..1800) && titleFits(ev, item.title)
                }
                .take(3)
                .map { item ->
                    val id = item.videoId
                    SportsVideo(
                        id = "yt:$id",
                        title = item.title,
                        kind = SportsVideo.Kind.HIGHLIGHTS,
                        source = "YouTube",
                        seconds = parseDurationSeconds(item.durationText)?.takeIf { it > 0 },
                        url = "https://www.youtube.com/watch?v=$id"
                    )
                }
        }.onFailure { InAppLogger.warn(TAG, "YouTube highlights failed for ${ev.id}: ${it.message ?: "error"}") }.getOrDefault(emptyList())
    }

    private fun parseDurationSeconds(raw: String?): Int? {
        if (raw.isNullOrBlank()) return null
        val parts = raw.split(':').mapNotNull { it.trim().toIntOrNull() }
        if (parts.isEmpty()) return null
        return parts.fold(0) { acc, n -> acc * 60 + n }.takeIf { it > 0 }
    }

    private fun titleFits(ev: SportsEvent, raw: String): Boolean {
        val title = normalize(raw)
        if (title.isEmpty()) return false
        val away = ev.away?.team
        val home = ev.home?.team
        if (away != null && home != null) {
            fun inTitle(t: TeamInfo) = listOf(t.name, t.abbr)
                .map(::normalize)
                .filter { it.length >= 3 }
                .any { it in title }
            return inTitle(away) && inTitle(home)
        }
        val words = ev.title.lowercase().split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 3 && it !in setOf("the", "and", "vs", "final", "race", "fight", "night", "card") }
        if (words.isEmpty()) return false
        return words.count { normalize(it) in title } * 10 >= words.size * 7
    }

    // ------------------------------------------------------------------ cache

    private fun cacheName(ev: SportsEvent): String =
        "$CACHE_DIR/" + ev.id.hashCode().toUInt().toString(16) + ".json"

    private fun readCache(name: String): Pair<Long, List<SportsVideo>>? = runCatching {
        val text = LiveTvFiles.read(name) ?: return null
        val root = jsonObjectOf(text)
        val saved = root.long("savedAt")
        val array = root.arr("videos") ?: JsonArray(emptyList())
        val videos = ArrayList<SportsVideo>()
        for (i in 0 until array.size) {
            val o = array.objAt(i) ?: continue
            val kind = runCatching { SportsVideo.Kind.valueOf(o.str("kind")) }.getOrDefault(SportsVideo.Kind.HIGHLIGHTS)
            videos += SportsVideo(
                id = o.str("id"),
                title = o.str("title"),
                kind = kind,
                source = o.str("source"),
                seconds = o.int("seconds").takeIf { it > 0 },
                url = o.str("url")
            )
        }
        saved to videos
    }.getOrNull()

    private fun writeCache(name: String, videos: List<SportsVideo>) = runCatching {
        val array = buildJsonArray {
            videos.forEach { v ->
                add(buildJsonObject {
                    put("id", v.id)
                    put("title", v.title)
                    put("kind", v.kind.name)
                    put("source", v.source)
                    put("seconds", v.seconds ?: 0)
                    put("url", v.url)
                })
            }
        }
        val root = buildJsonObject {
            put("savedAt", Clock.System.now().toEpochMilliseconds())
            put("videos", array)
        }
        LiveTvFiles.write(name, root.toString())
        pruneCache()
    }

    /** A game's list is a few KB; keep the folder bounded so browsing old games can't grow it forever. */
    private fun pruneCache() {
        val dir = LiveTvFiles.dirPath()?.let { "$it/$CACHE_DIR" } ?: return
        val names = LiveTvPlatform.listFileNames(dir).filter { it.endsWith(".json") }
        if (names.size <= MAX_CACHE_FILES) return
        val savedAt = names.map { name ->
            val text = LiveTvFiles.read("$CACHE_DIR/$name")
            val at = text?.let { runCatching { jsonObjectOf(it).long("savedAt") }.getOrNull() } ?: 0L
            name to at
        }
        savedAt.sortedBy { it.second }
            .take(names.size - MAX_CACHE_FILES)
            .forEach { (name, _) -> runCatching { LiveTvFiles.delete("$CACHE_DIR/$name") } }
    }

    // ------------------------------------------------------------------ helpers

    private suspend fun get(url: String): String? = runCatching {
        val response = http.get(url)
        if (response.status.isSuccess()) response.bodyAsText() else null
    }.getOrNull()

    private fun sourceRank(source: String): Int = SOURCE_ORDER.indexOf(source).let { if (it < 0) 99 else it }

    private fun gameTitle(ev: SportsEvent): String {
        val away = ev.away?.team?.abbr
        val home = ev.home?.team?.abbr
        return if (!away.isNullOrBlank() && !home.isNullOrBlank()) "$away at $home" else ev.title
    }

    private fun parseIso(raw: String): Long? = runCatching {
        Instant.parse(raw).toEpochMilliseconds()
    }.getOrNull()

    private fun newYorkDate(ms: Long): String =
        Instant.fromEpochMilliseconds(ms).toLocalDateTime(TimeZone.of("America/New_York")).date.toString()

    private fun parseClock(raw: String): Int? {
        val parts = raw.split(':').mapNotNull { it.trim().toIntOrNull() }
        if (parts.isEmpty()) return null
        return parts.fold(0) { acc, n -> acc * 60 + n }.takeIf { it > 0 }
    }

    private fun normalize(value: String): String =
        value.lowercase().filter { it.isLetterOrDigit() }
}
