package com.nuvio.app.features.sports

import com.nuvio.app.features.youtube.YouTubeEngine
import com.nuvio.app.features.youtube.YouTubeItemKind
import com.nuvio.app.features.youtube.YouTubeVideoItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap

/**
 * Builds a finished game's official videos (condensed/recap/highlights/plays) for the event page.
 * ESPN videos come from the game summary the page already reads; NHL and MLB use their public
 * APIs; YouTube uses the app's own engine (the same one the YouTube section uses). Ported from
 * the TV app's SportsHighlights so desktop reaches the same parity.
 */
internal object SportsHighlights {
    const val SOURCE_ID = "sports:video"

    private const val TTL_MS = 6L * 60 * 60 * 1000
    private const val NHL_LEAGUE = "hockey/nhl"
    private const val MLB_LEAGUE = "baseball/mlb"
    private const val NHL_ACCOUNT = "6415718365001"
    private const val NHL_PLAYER = "D3UCGynRWU"
    private const val NHL_POLICY_KEY = "BCpkADawqM3l37Vq8trLJ95vVwxubXYZXYglAopEZXQTHTWX3YdalyF9xmkuknxjBgiMYwt8VZ_OZ1jAjYxz_yzuNh_cjC3uOaMspVTD-hZfNUHtNnBnhVD0Gmsih8TBF8QlQFXiCQM3W_u4ydJ1qK2Rx8ZutCUg3PHb7Q" +
            "trLJ95vVwxubXYZXYglAopEZXQTHTWX3YdalyF9xmkuknxjBgiMYwt8VZ_OZ1jAjYxz_yzuNh_cjC3uOaMspEZXQTHTWX3YdalyF9xmkuknxjBgiMYwt8VZ_OZ1jAjYxz_yzuNh_cjC3uOaMspEZXQTHTWX3YdalyF9xmkuknxjBgiMYwt8VZ_OZ1jAjYxz_yzuNh_cjC3uOaMspEZXQTHTWX3YdalyF9xmkuknxjBgiMYwt8VZ_OZ1jAjYxz_yzuNh_cjC3uOaMspEZXQTHTWX3YdalyF9xmkuknxjBgiMYwt8VZ_OZ1jAjYxz_yzuNh_cjC3uOaMspEZXQTHTWX3YdalyF9xmkuknxjBgiMYwt8VZ_OZ1jAjYxz_yzuNh_cjC3uOaMspEZXQTHTWX3YdalyF9xmkuknxjBgiMYwt8VZ_OZ1jAjYxz_yzuNh_cjC3uOaMspEZXQTHTWX3YdalyF9xmkuknxjBgiMYwt8VZ_OZ1jAjYxz_yzuNh_cjC3uOaMspwxubXYZXYglAopEZXQTHTWX3YdalyF9xmkuknxjBgiMYwt8VZ_OZ1jAjYxz_yzuNh_cjC3uOaMspEZXQTHTWX3YdalyF9xmkuknxjBgiMYwt8VZ_OZ1jAjYxz_yzuNh_cjC3uOaMspEZXQTHTWX3YdalyF9xmkuknxjBgiMYwt8VZ_OZ1jAjYxz_yzuNh_cjC3uOaMspwxubXYZXYglAopEZXQTHTWX3YdalyF9xmkuknxjBgiMYwt8VZ_OZ1jAjYxz_yzuNh_cjC3uOaMspEZXQTHTWX3YdalyF9xmkuknxjBgiMYwt8VZ_OZ1jAjYxz_yzuNh_cjC3uOaMspEZXQTHTWX3YdalyF9xmkuknxjBgiMYwt8VZ_OZ1jAjYxz_yzuNh_cjC3uOaMspEZXQTHTWX3YdalyF9xmkuknxjBgiMYwt8VZ_OZ1jAjYxz_yzuNh_cjC3uOaMspwxubXYZXYglAopEZXQTHTWX3YdalyF9xmkuknxjBgiMYwt8VZ_OZ1jAjYxz_yzuNh_cjC3uOaMspEZXQTHTWX3YdalyF9xmkuknxjBgiMYwt8VZ_OZ1jAjYxz_yzuNh_cjC3uOaMspEZXQTHTWX3YdalyF9xmkuknxjBgiMYwt8VZ_OZ1jAjYxz_yzuNh_cjC3uOaMspwxubXYZXYglAopEZXQTHTWX3YdalyF9xmkuknxjBgiMYwt8VZ_OZ1jAjYxz_yzuNh_cjC3uOaMspEZXQTHTWX3YdalyF9xmkuknxjBgiMYwt8VZ_OZ1jAjYxz_yzuNh_cjC3uOaMspEZXQTHTWX3YdalyF9xmkuknxjBgiMYwt8VZ_OZ1jAjYxz_yzuNh_cjC3uOaMspwxubXYZXYglAopEZXQTHTWX3YdalyF9xmkuknxjBgiMYwt8VZ_OZ1jAjYxz_yzuNh_cjC3uOaMspEZXQTHTWX3YdalyF9xmkuknxjBgiMYwt8VZ_OZ1jAjYxz_yzuNh_cjC3uOaMspEZXQTHTWX3YdalyF9xmkuknxjBgiMYwt8VZ_OZ1jAjYxz_yzuNh_cjC3uOaMspwxubXYZXYglAopEZXQTHTWX3YdalyF9xmkuknxjBgiMYwt8VZ_OZ1jAjYxz_yzuNh_cjC3uOaMspEZXQTHTWX3YdalyF9xmkuknxjBgiMYwt8VZ_OZ1jAjYxz_yzuNh_cjC3uOaMspEZXQTHTWX3YdalyF9xmkuknxjBgiMYwt8VZ_OZ1jAjYxz_yzuNh_cjC3uOaMspwxubXYZXYglAopEZXQTHTWX3YdalyF9xmkuknxjBgiMYwt8VZ_OZ1jAjYxz_yzuNh_cjC3uOaMspEZXQTHTWX3YdalyF9xmkuknxjBgiMYwt8VZ_OZ1jAjYxz_yzuNh_cjC3uOaMspEZXQTHTWX3YdalyF9xmkuknxjBgiMYwt8VZ_OZ1jAjYxz_yzuNh_cjC3uOaMspwxubXYZXYglAopEZXQTHTWX3YdalyF9xmkuknxjBgiMYwt8VZ_OZ1jAjYxz_yzuNh_cjC3uOaMspEZXQTHTWX3YdalyF9xmkuknxjBgiMYwt8VZ_OZ1jAjYxz_yzuNh_cjC3uOaMspEZXQTHTWX3YdalyF9xmkuknxjBgiMYwt8VZ_OZ1jAjYxz_yzuNh_cjC3uOaMspwxubXYZXYglAopEZXQTHTWX3YdalyF9xmkuknxjBgiMYwt8VZ_OZ1jAjYxz_yzuNh_cjC3uOaMspEZXQTHTWX3YdalyF9xmkuknxjBgiMYwt8VZ_OZ1jAjYxz_yzuNh_cjC3uOaMspwxubXYZXYglAopEZXQTHTWX3YdalyF9xmkuknxjBgiMYwt8VZ_OZ1jAjYxz_yzuNh_cjC3uOaMsp"
    private val POLICY_KEY = Regex("policyKey:\"([^\"]+)\"")
    private val NHL_CLIP_ID = Regex("""(\d{10,})""")
    private const val SAME_GAME_MS = 5 * 60 * 60 * 1000L
    private val SOURCE_ORDER = listOf("NHL", "MLB", "ESPN", "OneTube")
    private val KIND_ORDER = listOf("CONDENSED", "RECAP", "HIGHLIGHTS", "PLAY")

    private val cache = ConcurrentHashMap<String, Pair<Long, List<SportsHighlightVideo>>>()

    @Volatile private var nhlPolicyKey: String = NHL_POLICY_KEY

    suspend fun load(
        ev: SportsEvent,
        espnVideos: List<SportsHighlightVideo>,
    ): List<SportsHighlightVideo> = withContext(Dispatchers.IO) {
        cache[ev.id]?.let { (savedAt, videos) ->
            if (System.currentTimeMillis() - savedAt < TTL_MS) return@withContext videos
        }
        val videos = ArrayList<SportsHighlightVideo>(espnVideos)
        coroutineScope {
            val nhl = async {
                if (ev.leagueId == NHL_LEAGUE) runCatching { fromNhl(ev) }.getOrDefault(emptyList())
                else emptyList()
            }
            val mlb = async {
                if (ev.leagueId == MLB_LEAGUE) runCatching { fromMlb(ev) }.getOrDefault(emptyList())
                else emptyList()
            }
            val youtube = async {
                runCatching { fromYouTube(ev) }.getOrDefault(emptyList())
            }
            videos += nhl.await() + mlb.await() + youtube.await()
        }
        val seen = HashSet<String>()
        val cleaned = videos
            .filter { it.url.isNotBlank() && seen.add(it.url) }
            .sortedWith(compareBy({ KIND_ORDER.indexOf(it.kind).let { i -> if (i < 0) 99 else i } }, { sourceRank(it.source) }))
        val result = cleaned.filter { it.kind != "PLAY" }.take(30) +
            cleaned.filter { it.kind == "PLAY" }.take(12)
        if (result.isNotEmpty()) {
            if (cache.size > 200) cache.clear()
            cache[ev.id] = System.currentTimeMillis() to result
        }
        result
    }

    /** A resolved, playable highlight source with the headers its CDN expects. */
    data class PlayableSource(
        val videoUrl: String,
        val audioUrl: String? = null,
        val headers: Map<String, String> = emptyMap(),
    )

    private const val BROWSER_UA =
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36"

    /**
     * The playable source for a picked highlight. NHL links resolve via Brightcove; YouTube
     * highlights go through the OneTube engine's own playback resolution (the same path the
     * OneTube section plays with), bounded so a slow extraction falls back to that section
     * instead of leaving Play looking dead.
     */
    suspend fun playablePlayback(video: SportsHighlightVideo): PlayableSource? = withContext(Dispatchers.IO) {
        val ytId = video.youtubeId
        when {
            video.needsNhlResolve -> {
                val id = video.url.removePrefix(SportsHighlightVideo.NHL_SCHEME)
                runCatching { brightcove(id) }.getOrNull()?.let {
                    PlayableSource(videoUrl = it, headers = mapOf("User-Agent" to BROWSER_UA))
                }
            }
            ytId != null -> {
                val item = YouTubeVideoItem(
                    videoId = ytId,
                    title = video.title,
                    author = null,
                    thumbnailUrl = "https://i.ytimg.com/vi/$ytId/hqdefault.jpg",
                    durationMs = (video.seconds ?: 0).toLong() * 1000L,
                    isLive = false,
                )
                val playback = runCatching {
                    kotlinx.coroutines.withTimeoutOrNull(20_000L) {
                        YouTubeEngine.resolvePlayback(item, music = false)
                    }
                }.getOrNull()
                if (playback == null) {
                    com.nuvio.app.features.youtube.OneTubeDebugLog.line(
                        "highlight resolve failed video=${video.id} yt=${video.youtubeId}",
                    )
                    null
                } else {
                    PlayableSource(
                        videoUrl = playback.videoUrl,
                        audioUrl = playback.audioUrl,
                        headers = playback.headers,
                    )
                }
            }
            video.source == "ESPN" -> PlayableSource(
                videoUrl = video.url,
                headers = mapOf(
                    "User-Agent" to BROWSER_UA,
                    "Referer" to "https://www.espn.com/",
                    "Origin" to "https://www.espn.com",
                ),
            )
            video.source == "MLB" -> PlayableSource(
                videoUrl = video.url,
                headers = mapOf("User-Agent" to BROWSER_UA),
            )
            else -> PlayableSource(videoUrl = video.url)
        }
    }

    fun detail(video: SportsHighlightVideo): String = listOfNotNull(
        video.source.takeIf { it.isNotBlank() },
        video.kindLabel,
        video.seconds?.let { seconds -> "%d:%02d".format(seconds / 60, seconds % 60) },
    ).joinToString(" · ")

    // ------------------------------------------------------------------ NHL

    private fun fromNhl(ev: SportsEvent): List<SportsHighlightVideo> {
        val game = findNhlGame(ev) ?: return emptyList()
        val title = gameTitle(ev)
        val out = ArrayList<SportsHighlightVideo>()
        fun add(path: String?, kind: String, name: String) {
            val id = path?.let { NHL_CLIP_ID.find(it)?.groupValues?.get(1) ?: it.takeIf { v -> v.all { c -> c.isDigit() } } }
                ?: return
            out += SportsHighlightVideo("nhl:$id", name, kind, "NHL", null, SportsHighlightVideo.NHL_SCHEME + id)
        }
        add(game.s("condensedGame"), "CONDENSED", "$title · Condensed game")
        add(game.s("threeMinRecap"), "RECAP", "$title · Recap")
        val goals = game.a("goals") ?: JsonArray(emptyList())
        goals.objs().forEach { goal ->
            val clip = goal.number("highlightClip")?.toLong()?.takeIf { it > 0 } ?: return@forEach
            val who = goal.o("name")?.s("default").orEmpty()
            val team = goal.s("teamAbbrev")?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
            val period = goal.o("periodDescriptor")?.let { p ->
                when (p.s("periodType")) {
                    "OT" -> "OT"
                    "SO" -> "Shootout"
                    else -> "P" + (p.int("number") ?: 0)
                }
            }.orEmpty()
            val name = listOf(
                "Goal",
                who.takeIf { it.isNotBlank() }?.let { it + team }.orEmpty(),
                "$period ${goal.s("timeInPeriod").orEmpty()}".trim(),
            ).filter { it.isNotBlank() }.joinToString(" · ")
            out += SportsHighlightVideo("nhl:$clip", name, "PLAY", "NHL", null, SportsHighlightVideo.NHL_SCHEME + clip)
        }
        return out
    }

    private fun findNhlGame(ev: SportsEvent): JsonObject? {
        val startMs = ev.startEpochMs ?: return null
        val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("America/New_York")
        }
        for (shift in listOf(0L, -1L, 1L)) {
            val raw = fetchText("https://api-web.nhle.com/v1/score/" + date.format(Date(startMs + shift * 86_400_000L)))
                ?: continue
            val root = runCatching { sportsJson.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: continue
            val games = root.a("games") ?: continue
            for (game in games.objs()) {
                val start = parseIso(game.s("startTimeUTC"))
                if (start != null && kotlin.math.abs(start - startMs) > SAME_GAME_MS) continue
                if (sameNhlTeam(ev.awayTeam, game.o("awayTeam")) && sameNhlTeam(ev.homeTeam, game.o("homeTeam"))) return game
            }
        }
        return null
    }

    private fun sameNhlTeam(name: String?, team: JsonObject?): Boolean {
        if (name.isNullOrBlank() || team == null) return false
        val abbr = team.s("abbrev")
        if (!abbr.isNullOrBlank() && abbr.equals(sportsTeamAbbr(name), true)) return true
        val theirs = normalize(team.o("name")?.s("default").orEmpty())
        val ours = normalize(name)
        return theirs.isNotEmpty() && ours.isNotEmpty() && (ours == theirs || ours.contains(theirs) || theirs.contains(ours))
    }

    private fun brightcove(id: String): String? {
        fun ask(): String? {
            val raw = fetchText(
                "https://edge.api.brightcove.com/playback/v1/accounts/$NHL_ACCOUNT/videos/$id",
                pk = nhlPolicyKey,
            ) ?: return null
            val root = runCatching { sportsJson.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
            val sources = root.a("sources")?.objs().orEmpty()
                .filter { s -> s.s("src")?.startsWith("https://") == true && s.o("key_systems") == null }
            return sources.firstOrNull { s -> s.s("type")?.contains("mpegurl", true) == true }?.s("src")
                ?: sources.filter { s -> s.s("container")?.equals("MP4", true) == true }
                    .maxByOrNull { s -> s.number("height") ?: 0.0 }?.s("src")
        }
        ask()?.let { return it }
        val js = fetchText("https://players.brightcove.net/$NHL_ACCOUNT/${NHL_PLAYER}_default/index.min.js") ?: return null
        val key = POLICY_KEY.find(js)?.groupValues?.get(1) ?: return null
        nhlPolicyKey = key
        return ask()
    }

    // ------------------------------------------------------------------ MLB

    private fun fromMlb(ev: SportsEvent): List<SportsHighlightVideo> {
        val pk = findMlbGame(ev) ?: return emptyList()
        val raw = fetchText("https://statsapi.mlb.com/api/v1/game/$pk/content") ?: return emptyList()
        val items = runCatching {
            sportsJson.parseToJsonElement(raw) as? JsonObject
        }.getOrNull()?.o("highlights")?.o("highlights")?.a("items") ?: return emptyList()
        val out = ArrayList<SportsHighlightVideo>()
        items.objs().forEach { item ->
            val title = (item.s("title") ?: item.s("headline"))?.trim().orEmpty()
            if (title.isBlank()) return@forEach
            val keywords = item.a("keywordsAll")?.objs()
                ?.mapNotNull { it.s("value")?.lowercase(Locale.US) }.orEmpty()
            val kind = when {
                keywords.any { "condensed" in it } || title.startsWith("Condensed Game", true) -> "CONDENSED"
                keywords.any { it == "game-recap" || it == "mlbcom_game_recap" } -> "RECAP"
                else -> "PLAY"
            }
            val url = mlbPlayback(item.a("playbacks")) ?: return@forEach
            out += SportsHighlightVideo(
                id = "mlb:" + (item.s("id") ?: url),
                title = title,
                kind = kind,
                source = "MLB",
                seconds = parseClock(item.s("duration")),
                url = url,
            )
        }
        return out
    }

    private fun findMlbGame(ev: SportsEvent): Long? {
        val startMs = ev.startEpochMs ?: return null
        val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("America/New_York")
        }
        for (shift in listOf(0L, -1L, 1L)) {
            val raw = fetchText(
                "https://statsapi.mlb.com/api/v1/schedule?sportId=1&date=" +
                    date.format(Date(startMs + shift * 86_400_000L)),
            ) ?: continue
            val dates = runCatching { sportsJson.parseToJsonElement(raw) as? JsonObject }.getOrNull()
                ?.a("dates") ?: continue
            for (dateNode in dates.objs()) {
                for (game in dateNode.a("games")?.objs().orEmpty()) {
                    val start = parseIso(game.s("gameDate"))
                    if (start != null && kotlin.math.abs(start - startMs) > SAME_GAME_MS) continue
                    val teams = game.o("teams")
                    val away = teams?.o("away")?.o("team")?.s("name").orEmpty()
                    val home = teams?.o("home")?.o("team")?.s("name").orEmpty()
                    if (teamMatches(ev.awayTeam, away) && teamMatches(ev.homeTeam, home)) {
                        return game.number("gamePk")?.toLong()?.takeIf { it > 0 }
                    }
                }
            }
        }
        return null
    }

    private fun teamMatches(name: String?, theirName: String): Boolean {
        if (name.isNullOrBlank() || theirName.isBlank()) return false
        val ours = normalize(name)
        val theirs = normalize(theirName)
        return ours.isNotEmpty() && theirs.isNotEmpty() && (ours == theirs || ours.contains(theirs) || theirs.contains(ours))
    }

    private fun mlbPlayback(array: JsonArray?): String? {
        val urls = array?.objs().orEmpty()
            .mapNotNull { o -> o.s("name")?.lowercase(Locale.US)?.let { it to o.s("url") } }
            .filter { (_, url) -> url?.startsWith("https://") == true }
            .mapNotNull { (name, url) -> url?.let { name to it } }
        return urls.firstOrNull { it.second.contains(".m3u8") }?.second
            ?: urls.firstOrNull { it.first.equals("mp4avc", true) }?.second
            ?: urls.firstOrNull { it.second.contains(".mp4") }?.second
    }

    // ------------------------------------------------------------------ YouTube

    private suspend fun fromYouTube(ev: SportsEvent): List<SportsHighlightVideo> {
        val away = ev.awayTeam
        val home = ev.homeTeam
        val query = if (!away.isNullOrBlank() && !home.isNullOrBlank()) {
            "$away vs $home highlights"
        } else {
            "${ev.title} highlights"
        }
        val items = YouTubeEngine.search(query)
        return items
            .filter { it.kind == YouTubeItemKind.VIDEO && !it.isLive }
            .filter { item -> (item.durationMs <= 0 || item.durationMs in 90_000L..1_800_000L) && titleFits(ev, item.title) }
            .take(3)
            .map { item ->
                SportsHighlightVideo(
                    id = "yt:${item.videoId}",
                    title = item.title,
                    kind = "HIGHLIGHTS",
                    source = "OneTube",
                    seconds = (item.durationMs / 1000L).toInt().takeIf { it > 0 },
                    url = "https://www.youtube.com/watch?v=${item.videoId}",
                )
            }
    }

    private fun titleFits(ev: SportsEvent, raw: String): Boolean {
        val title = normalize(raw)
        if (title.isEmpty()) return false
        val away = ev.awayTeam
        val home = ev.homeTeam
        if (!away.isNullOrBlank() && !home.isNullOrBlank()) {
            fun inTitle(name: String) = listOf(name, sportsTeamAbbr(name))
                .map(::normalize)
                .filter { it.length >= 3 }
                .any { it in title }
            return inTitle(away) && inTitle(home)
        }
        val words = ev.title.lowercase(Locale.US).split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 3 && it !in setOf("the", "and", "vs", "final", "race", "fight", "night", "card") }
        if (words.isEmpty()) return false
        return words.count { normalize(it) in title } * 10 >= words.size * 7
    }

    // ------------------------------------------------------------------ helpers

    private fun fetchText(url: String, pk: String? = null): String? = runCatching {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 6_000
            readTimeout = 8_000
            requestMethod = "GET"
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "NuvioOneDesktop/0.1")
            if (pk != null) setRequestProperty("Accept", "application/json;pk=$pk")
        }
        try {
            if (connection.responseCode !in 200..299) return@runCatching null
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }.getOrNull()

    private fun JsonObject.o(key: String): JsonObject? = this[key] as? JsonObject

    private fun JsonObject.a(key: String): JsonArray? = this[key] as? JsonArray

    private fun JsonObject.s(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() && it != "null" }

    private fun JsonObject.i(key: String): Int? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()

    private fun JsonObject.number(key: String): Double? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()

    private fun JsonArray.objs(): List<JsonObject> = mapNotNull { it as? JsonObject }

    private fun sourceRank(source: String): Int = SOURCE_ORDER.indexOf(source).let { if (it < 0) 99 else it }

    private fun gameTitle(ev: SportsEvent): String {
        val away = ev.awayTeam?.let(::sportsTeamAbbr)?.takeIf { it.isNotBlank() }
        val home = ev.homeTeam?.let(::sportsTeamAbbr)?.takeIf { it.isNotBlank() }
        return if (away != null && home != null) "$away at $home" else ev.title
    }

    private fun parseIso(raw: String?): Long? =
        raw?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() }

    private fun parseClock(raw: String?): Int? {
        val parts = raw?.split(':')?.mapNotNull { it.trim().toIntOrNull() } ?: return null
        return parts.fold(0) { acc, n -> acc * 60 + n }.takeIf { it > 0 }
    }

    private fun normalize(value: String): String = value.lowercase(Locale.US).filter { it.isLetterOrDigit() }
}
