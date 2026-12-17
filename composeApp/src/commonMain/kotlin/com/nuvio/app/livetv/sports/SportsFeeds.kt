package com.nuvio.app.livetv.sports

import com.nuvio.app.music.engine.data.createMusicHttpClientEngine
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlin.concurrent.Volatile
import kotlin.math.roundToLong
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A goal, touchdown or basket worth listing on the game page. */
data class ScoringPlay(val clock: String, val teamAbbr: String?, val text: String, val awayScore: String?, val homeScore: String?)

/**
 * The free data sources: ESPN's public scoreboard feed (scores, clocks, logos, team colors and
 * US networks; no key) and sporting-events.org (dates of events ESPN doesn't cover).
 */
internal class SportsFeeds {

    private val http: HttpClient by lazy {
        HttpClient(createMusicHttpClientEngine()) {
            install(HttpTimeout) {
                requestTimeoutMillis = 20_000
                connectTimeoutMillis = 10_000
                socketTimeoutMillis = 20_000
            }
        }
    }

    private suspend fun get(url: String): String {
        // No made-up browser name: ESPN's network turns away requests that claim to be Chrome
        // but don't connect like it (as on TV).
        val r = http.get(url) { header("Accept", "application/json") }
        if (!r.status.isSuccess()) throw IOException("HTTP ${r.status.value}")
        if (r.status.value == 204 || r.status.value == 205) throw IOException("empty answer")
        return r.bodyAsText()
    }

    // ------------------------------------------------------------------ ESPN

    /** Raw scoreboard for [league] over the days [fromDay]..[toDay] ("yyyyMMdd", US Eastern days). */
    suspend fun scoreboardRaw(league: League, fromDay: String, toDay: String): String =
        if (OtherFeeds.handles(league.espnPath)) OtherFeeds.scoreboard(league.espnPath!!, fromDay, toDay) { get(it) }
        else get("$ESPN${league.espnPath}/scoreboard?dates=$fromDay-$toDay&limit=1000${league.espnQuery}")

    /** One day only (for leagues whose feed won't take a range of days). */
    suspend fun scoreboardDayRaw(league: League, day: String): String =
        if (OtherFeeds.handles(league.espnPath)) OtherFeeds.scoreboard(league.espnPath!!, day, day) { get(it) }
        else get("$ESPN${league.espnPath}/scoreboard?dates=$day&limit=1000${league.espnQuery}")

    /** The feed's own pick of days (no date asked for): the last resort. */
    suspend fun scoreboardDefaultRaw(league: League): String =
        if (OtherFeeds.handles(league.espnPath)) OtherFeeds.scoreboardNow(league.espnPath!!) { get(it) }
        else get("$ESPN${league.espnPath}/scoreboard?limit=1000${league.espnQuery}")

    suspend fun teamsRaw(league: League): String =
        if (OtherFeeds.handles(league.espnPath)) OtherFeeds.teams(league.espnPath!!) { get(it) }
        else get("$ESPN${league.espnPath}/teams?limit=1000")

    /**
     * A team's season from ESPN: results and games to come (US sports), or, for football with
     * [fixtures], the games still to play (without it, the results so far).
     */
    suspend fun teamScheduleRaw(leaguePath: String, teamId: String, fixtures: Boolean): String =
        if (OtherFeeds.handles(leaguePath)) { if (fixtures) "{}" else OtherFeeds.teamSchedule(leaguePath, teamId) { get(it) } }
        else get("$ESPN$leaguePath/teams/$teamId/schedule" + if (fixtures) "?fixture=true" else "")

    suspend fun summary(league: League, espnId: String): List<ScoringPlay> = parseSummary(summaryJson(league, espnId))

    /** A game's whole summary (scoring, stats, leaders, standings, venue…). */
    suspend fun summaryJson(league: League, espnId: String): JsonObject {
        if (!OtherFeeds.espnExtras(league.espnPath)) throw IOException("no game page for this league")
        if (OtherFeeds.handles(league.espnPath)) return OtherFeeds.summary(league.espnPath!!, espnId) { get(it) }.toJson()
        return jsonObjectOf(get("$ESPN${league.espnPath}/summary?event=$espnId"))
    }

    /** A league table (ESPN's standings address, see [Standings.espnUrl]). */
    suspend fun standingsRaw(url: String): String {
        // HockeyTech and Minor League Baseball: their own tables, in ESPN's shape.
        val path = Regex("""/sports/(.+?)/standings""").find(url)?.groupValues?.get(1)
        if (OtherFeeds.handles(path)) return OtherFeeds.standings(path!!) { get(it) } ?: throw IOException("no table")
        return get(url)
    }

    // ------------------------------------------------------------------ sporting-events.org

    suspend fun fixturesRaw(slug: String): String = get("https://sporting-events.org/data/$slug.json")

    /**
     * The wrestling schedule (WWE, AEW…), built by our own data job from the promotions'
     * public event pages. It feeds the Sports page and the guide matching.
     */
    suspend fun wrestlingRaw(): String {
        if (!WRESTLING_FILES_ENABLED) error("Shared sports data is being rebuilt")
        return get(SportsDataConfig.ESPN_DATA_URL + "wrestling.json")
    }

    /**
     * Every sport from TheSportsDB (the shared data job): the leagues and their teams.
     * Off until our own data job is live.
     */
    suspend fun footballIndexRaw(): String {
        if (!TSDB_FILES_ENABLED) error("Shared sports data is being rebuilt")
        return get(SportsDataConfig.ESPN_DATA_URL + "sportsdb/index.json").also { tsdbFolder = "sportsdb/" }
    }

    /** One league's games or events (a few weeks back to the end of the season). */
    suspend fun footballLeagueRaw(tsdbId: String): String {
        if (!TSDB_FILES_ENABLED) error("Shared sports data is being rebuilt")
        return get(SportsDataConfig.ESPN_DATA_URL + tsdbFolder + "$tsdbId.json")
    }

    @Volatile private var tsdbFolder = "sportsdb/"

    /** A TheSportsDB game's goals, cards, stats and line-ups. Off with the shared files. */
    suspend fun tsdbGameRaw(tsdbEventId: String): String {
        if (!TSDB_FILES_ENABLED) error("Shared sports data is being rebuilt")
        return get(SportsDataConfig.ESPN_DATA_URL + "sportsdb/games/$tsdbEventId.json")
    }

    // ------------------------------------------------------------------ the shared ESPN schedule cache

    /**
     * One league's whole shared-cache file: a daily job asks ESPN so every device doesn't have
     * to. Null when the job hasn't reached this league yet, or the cache can't be reached.
     */
    suspend fun espnSharedRaw(leagueId: String): String? {
        if (!ESPN_SHARED_CACHE_ENABLED) return null
        val file = "espn/" + safeFileId(leagueId) + ".json"
        val primary = SportsDataConfig.ESPN_DATA_URL
        runCatching { get(primary + file) }.getOrNull()?.let { return it }
        val fallback = SportsDataConfig.ESPN_FALLBACK_URL
        if (fallback.isBlank() || fallback == primary) return null
        return runCatching { get(fallback + file) }.getOrNull()
    }

    /**
     * One day's ESPN scoreboard JSON out of a shared-cache file (as [espnSharedRaw] returns), if
     * the shared job has reached that day and it isn't older than [maxAgeMs]. Null otherwise
     * (the day isn't in the file yet, or it's gone stale) — the caller's cue to ask ESPN itself.
     */
    fun espnSharedDay(sharedRaw: String?, day: String, maxAgeMs: Long, now: Long): String? {
        if (sharedRaw == null) return null
        return runCatching {
            val d = JObj(sharedRaw).optJObj("days")?.optJObj(day) ?: return null
            if (now - d.optLong("fetchedAt", 0L) > maxAgeMs) null else d.optString("raw").ifBlank { null }
        }.getOrNull()
    }

    companion object {
        private const val ESPN = "https://site.api.espn.com/apis/site/v2/sports/"
        /** Our own ESPN scoreboard cache is live. */
        const val ESPN_SHARED_CACHE_ENABLED = true
        /** TheSportsDB-compatible index/league files, built from FotMob. */
        const val TSDB_FILES_ENABLED = true
        /** Our own wrestling schedule file is live. */
        const val WRESTLING_FILES_ENABLED = true

        /** A league id as the shared ESPN cache file is named ("football/nfl" -> "football_nfl"). */
        fun safeFileId(id: String): String = id.replace(Regex("[^a-zA-Z0-9]+"), "_")

        /**
         * A league from the shared TheSportsDB files, with its teams (for Pick Your Teams).
         * [tsdbId] is its TheSportsDB id; for one that fills one of the app's own leagues
         * (WWE, MotoGP...) [league] is that league and [alias] is true.
         */
        class TsdbLeague(val league: League, val teams: List<TeamInfo>, val tsdbId: String = league.id.removePrefix("tsdb/"), val alias: Boolean = false)

        /** Club colours aren't in the data: a steady colour per club, from its name. */
        private val CLUB_COLORS = longArrayOf(
            0xFFB71C1C, 0xFF0D47A1, 0xFF1B5E20, 0xFF4A148C, 0xFFE65100, 0xFF006064,
            0xFF880E4F, 0xFF263238, 0xFF33691E, 0xFF1A237E, 0xFFBF360C, 0xFF3E2723
        )
        private fun clubColor(name: String): Long = CLUB_COLORS[name.lowercase().hashCode().mod(CLUB_COLORS.size)]

        private fun clubAbbr(name: String): String {
            val words = name.split(' ', '-').filter { it.isNotBlank() && it.lowercase() !in setOf("fc", "afc", "town", "city", "united", "the", "and", "&") }
            return when {
                words.isEmpty() -> name.take(3).uppercase()
                words.size == 1 -> words[0].take(3).uppercase()
                else -> words.take(3).joinToString("") { it.take(1) }.uppercase().padEnd(3, words[0].getOrElse(1) { 'X' }.uppercaseChar())
            }
        }

        fun parseFootballIndex(raw: String): List<TsdbLeague> {
            val arr = JObj(raw).optJArr("leagues") ?: return emptyList()
            val out = ArrayList<TsdbLeague>()
            for (i in 0 until arr.length()) {
                val o = arr.optJObj(i) ?: continue
                val tid = o.str("id") ?: continue
                val name = o.str("name") ?: continue
                // One that fills one of the app's own leagues ("app": "guide/wwe"): that league,
                // with its schedule, logo and show logos from here.
                val own = o.str("app")?.let { SportsCatalog.leagues.firstOrNull { l -> l.id == it } }
                val brandsFor = own?.id ?: "tsdb/$tid"
                o.optJArr("brands")?.let { b ->
                    for (j in 0 until b.length()) {
                        val br = b.optJObj(j) ?: continue
                        val word = br.str("word")?.let { SportsCatalog.norm(it).trim() }?.takeIf { it.isNotEmpty() } ?: continue
                        val url = br.str("badge")?.takeIf { it.startsWith("https://") } ?: continue
                        synchronized(logoLock) { brandLogos["$brandsFor|$word"] = url }
                    }
                }
                if (own != null) {
                    o.str("badge")?.takeIf { it.startsWith("https://") }?.let { u -> synchronized(logoLock) { leagueLogos[own.id] = u } }
                    out += TsdbLeague(own, emptyList(), tid, alias = true)
                    continue
                }
                // Any sport (rugby league, cricket, racing…): the sport, where it's watched, how
                // guides name it and how long a game runs come with the league.
                val sport = o.str("sport")?.let { s -> Sport.entries.firstOrNull { it.name == s } ?: Sport.OTHER } ?: Sport.FOOTBALL
                val words = o.optJArr("words")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).ifBlank { null } } }.orEmpty()
                val regions = o.optJArr("regions")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).ifBlank { null } }.toSet() }.orEmpty()
                val league = League(
                    id = "tsdb/$tid", sport = sport, name = name, short = o.str("short") ?: name.take(6).uppercase(),
                    kind = if (o.str("kind") == "event") LeagueKind.EVENT else LeagueKind.TEAMS,
                    guideWords = (listOf(name) + words).distinct(), regions = regions,
                    minutes = o.optInt("minutes", 115).takeIf { it > 0 } ?: 115, color = 0xFF2E3B4E
                )
                o.str("badge")?.takeIf { it.startsWith("https://") }?.let { u -> synchronized(logoLock) { leagueLogos[league.id] = u } }
                val teams = o.optJArr("teams")?.let { ta ->
                    (0 until ta.length()).mapNotNull { k ->
                        val t = ta.optJObj(k) ?: return@mapNotNull null
                        val id = t.str("id") ?: return@mapNotNull null
                        val n = t.str("name") ?: return@mapNotNull null
                        clubTeam(league.id, id, n, t.str("badge")?.takeIf { it.startsWith("https://") })
                    }
                }.orEmpty()
                out += TsdbLeague(league, teams)
            }
            return out
        }

        private fun clubTeam(leagueId: String, id: String, name: String, badge: String?) = TeamInfo(
            leagueId = leagueId, id = id, name = name, fullName = name, abbr = clubAbbr(name),
            location = null, color = clubColor(name), altColor = null, logo = badge
        )

        /** A league's games or events (races, fight cards, wrestling shows), as the Sports page shows them. */
        fun parseFootballLeague(league: League, raw: String, teams: Map<String, TeamInfo>, now: Long = Clock.System.now().toEpochMilliseconds()): List<SportsEvent> {
            val arr = JObj(raw).optJArr("events") ?: return emptyList()
            val out = ArrayList<SportsEvent>()
            for (i in 0 until arr.length()) {
                val e = arr.optJObj(i) ?: continue
                val id = e.str("id") ?: continue
                val hasTime = e.optBoolean("hasTime", true)
                val start = if (hasTime) parseIso(e.str("start")) ?: continue else {
                    val p = e.str("start")?.take(10)?.split('-')?.mapNotNull { it.toIntOrNull() }.orEmpty()
                    if (p.size != 3) continue
                    localMidnight(p[0], p[1], p[2]) ?: continue
                }
                // An event with a name instead of two teams (a race, a fight card, a wrestling show).
                if (e.str("home") == null) {
                    val raw0 = e.str("name") ?: continue
                    // "NXT - October 20th 2026" -> "NXT" (the card shows the date).
                    val name = if (league.sport == Sport.WRESTLING) withoutAirDate(raw0) else raw0
                    val end = start + league.minutes * 60_000L
                    out += SportsEvent(
                        id = "tsdb:${league.id}:$id",
                        leagueId = league.id,
                        startMs = start,
                        hasTime = hasTime,
                        state = when {
                            !hasTime -> GameState.PRE
                            now >= end -> GameState.POST
                            now >= start -> GameState.LIVE
                            else -> GameState.PRE
                        },
                        title = name,
                        subtitle = listOfNotNull(e.str("venue"), e.str("city"), e.str("country")).joinToString(", ").ifBlank { null },
                        status = null,
                        away = null, home = null,
                        source = EventSource.FIXTURES,
                        endMs = end,
                        note = if (!hasTime) "Time to be confirmed" else listOfNotNull(e.str("venue"), e.str("city")).joinToString(" · ").ifBlank { null },
                        about = e.str("about"),
                        // A race's finishing order (or a fight card's results), once it's in.
                        standings = e.optJArr("results")?.let { r ->
                            (0 until r.length()).mapNotNull { r.optJObj(it) }.mapNotNull { x ->
                                val n = x.str("name") ?: return@mapNotNull null
                                Standing(x.optInt("pos", 0).takeIf { it > 0 }?.toString() ?: "", n, x.str("detail"))
                            }
                        }.orEmpty()
                    )
                    continue
                }
                val state = when (e.str("state")) {
                    "in" -> GameState.LIVE
                    "post" -> GameState.POST
                    "off" -> GameState.OFF
                    else -> GameState.PRE
                }
                fun side(nameKey: String, idKey: String, scoreKey: String, home: Boolean): Side? {
                    val n = e.str(nameKey) ?: return null
                    val tid = e.str(idKey) ?: n
                    val team = teams[tid] ?: clubTeam(league.id, tid, n, null)
                    val score = if (state == GameState.LIVE || state == GameState.POST) e.opt(scoreKey)?.toString()?.takeIf { it.isNotBlank() && it != "null" } else null
                    return Side(team = team, score = score, record = null, winner = false, home = home)
                }
                val h = side("home", "homeId", "hs", true) ?: continue
                val a = side("away", "awayId", "as", false) ?: continue
                val hs = h.score?.toIntOrNull()
                val aS = a.score?.toIntOrNull()
                val done = state == GameState.POST && hs != null && aS != null
                val round = e.optInt("round", 0).takeIf { it > 0 }
                out += SportsEvent(
                    id = "tsdb:${league.id}:$id",
                    leagueId = league.id,
                    startMs = start,
                    hasTime = hasTime,
                    state = state,
                    title = "${h.team.name} v ${a.team.name}",
                    subtitle = listOfNotNull(round?.let { "Round $it" }, e.str("venue")).joinToString(" · ").ifBlank { null },
                    status = when (state) {
                        GameState.LIVE -> e.str("status") ?: "Live"
                        GameState.POST -> "FT"
                        GameState.OFF -> e.str("status") ?: "Postponed"
                        GameState.PRE -> null
                    },
                    away = if (done) a.copy(winner = aS!! > hs!!) else a,
                    home = if (done) h.copy(winner = hs!! > aS!!) else h,
                    source = EventSource.FIXTURES,
                    endMs = start + league.minutes * 60_000L,
                    note = if (!hasTime) "Time to be confirmed" else null
                )
            }
            return out
        }

        /**
         * A TheSportsDB game file (see [tsdbGameRaw]) in the shape of ESPN's game summary, so the
         * game page shows its goals, team stats and line-ups like any other game's.
         */
        fun tsdbSummary(raw: String, ev: SportsEvent): JsonObject {
            val g = JObj(raw)
            val out = JObj()
            val homeAbbr = ev.home?.team?.abbr ?: "HOME"
            val awayAbbr = ev.away?.team?.abbr ?: "AWAY"
            var hs = 0
            var aS = 0
            val plays = JArr()
            g.optJArr("moments")?.let { a ->
                for (i in 0 until a.length()) {
                    val m = a.optJObj(i) ?: continue
                    val kind = m.str("kind").orEmpty()
                    val detail = m.str("detail").orEmpty()
                    // Goals and tries (not cards, not misses).
                    if (!Regex("(?i)goal|try|conversion|penalty").containsMatchIn(kind + " " + detail)) continue
                    if (Regex("(?i)miss|disallow|saved|card").containsMatchIn(kind + " " + detail)) continue
                    val home = m.optBoolean("home")
                    if (home) hs++ else aS++
                    val who = m.str("player") ?: kind
                    val text = who + (m.str("assist")?.let { " (assist: $it)" } ?: "") +
                        (detail.takeIf { it.isNotBlank() && !it.equals("Normal Goal", true) }?.let { " · $it" } ?: "")
                    plays.put(JObj()
                        .put("clock", JObj().put("displayValue", m.str("min")?.let { "$it'" } ?: ""))
                        .put("team", JObj().put("abbreviation", if (home) homeAbbr else awayAbbr))
                        .put("text", text).put("awayScore", aS).put("homeScore", hs))
                }
            }
            out.put("scoringPlays", plays)
            val homeId = ev.home?.team?.id.orEmpty()
            val awayId = ev.away?.team?.id.orEmpty()
            g.optJArr("stats")?.let { a ->
                fun side(home: Boolean) = JArr((0 until a.length()).mapNotNull { a.optJObj(it) }.mapNotNull { st ->
                    val name = st.str("name") ?: return@mapNotNull null
                    val key = name.lowercase().replace(Regex("[^a-z0-9]+"), "")
                    JObj().put("name", key).put("label", name).put("displayValue", st.optString(if (home) "home" else "away"))
                })
                out.put("boxscore", JObj().put("teams", JArr()
                    .put(JObj().put("homeAway", "away").put("team", JObj().put("id", awayId)).put("statistics", side(false)))
                    .put(JObj().put("homeAway", "home").put("team", JObj().put("id", homeId)).put("statistics", side(true)))))
            }
            g.optJObj("lineups")?.let { l ->
                val rosters = JArr()
                for ((side, id) in listOf("away" to awayId, "home" to homeId)) {
                    val ps = l.optJArr(side) ?: continue
                    rosters.put(JObj().put("team", JObj().put("id", id)).put("roster", JArr((0 until ps.length()).mapNotNull { ps.optJObj(it) }.map { p ->
                        JObj().put("starter", !p.optBoolean("sub")).put("jersey", p.optString("num"))
                            .put("athlete", JObj().put("displayName", p.optString("name")))
                    })))
                }
                out.put("rosters", rosters)
            }
            return out.toJson()
        }

        /** The schedule file's league keys -> our leagues. */
        private fun wrestlingLeague(key: String?): String = when (key) {
            "wwe" -> "guide/wwe"
            "aew" -> "guide/aew"
            "tna" -> "guide/tna"
            "boxing" -> "guide/boxing"
            else -> "guide/wrestling"
        }

        /**
         * The wrestling schedule, by league id. League logos in it (addresses only, on
         * TheSportsDB's image server) go to [leagueLogos]. Shows already over are marked ended;
         * ones on now count as live until about two hours after their start.
         */
        fun parseWrestling(raw: String, now: Long = Clock.System.now().toEpochMilliseconds()): Map<String, List<SportsEvent>> {
            val root = JObj(raw)
            root.optJArr("leagues")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val l = arr.optJObj(i) ?: continue
                    val lid = wrestlingLeague(l.str("key"))
                    l.optJArr("brands")?.let { b ->
                        for (j in 0 until b.length()) {
                            val br = b.optJObj(j) ?: continue
                            val word = br.str("word")?.let { SportsCatalog.norm(it).trim() }?.takeIf { it.isNotEmpty() } ?: continue
                            val url = br.str("badge")?.takeIf { it.startsWith("https://") } ?: continue
                            synchronized(logoLock) { brandLogos["$lid|$word"] = url }
                        }
                    }
                    val badge = l.str("badge")?.takeIf { it.startsWith("https://") } ?: continue
                    synchronized(logoLock) { leagueLogos[lid] = badge }
                }
            }
            val out = HashMap<String, MutableList<SportsEvent>>()
            val arr = root.optJArr("events") ?: return out
            for (i in 0 until arr.length()) {
                val e = arr.optJObj(i) ?: continue
                // "NXT - October 20th 2026" -> "NXT" (the card shows the date).
                val name = e.str("name")?.let { withoutAirDate(it) } ?: continue
                val leagueId = wrestlingLeague(e.str("league"))
                val league = SportsCatalog.league(leagueId)
                val hasTime = e.optBoolean("hasTime", true)
                // A date only: that day on the TV's own calendar (not midnight in London).
                val start = if (hasTime) parseIso(e.str("start")) ?: continue else {
                    val p = e.str("start")?.take(10)?.split('-')?.mapNotNull { it.toIntOrNull() }.orEmpty()
                    if (p.size != 3) continue
                    localMidnight(p[0], p[1], p[2]) ?: continue
                }
                val end = start + (league?.minutes ?: 120) * 60_000L
                out.getOrPut(leagueId) { ArrayList() } += SportsEvent(
                    id = "tsdb:" + (e.str("id") ?: "$leagueId:$name:$start"),
                    leagueId = leagueId,
                    startMs = start,
                    hasTime = hasTime,
                    state = when {
                        !hasTime -> GameState.PRE
                        now >= end -> GameState.POST
                        now >= start -> GameState.LIVE
                        else -> GameState.PRE
                    },
                    title = name,
                    subtitle = listOfNotNull(e.str("venue"), e.str("city"), e.str("country")).joinToString(", ").ifBlank { null },
                    status = null,
                    away = null, home = null,
                    source = EventSource.FIXTURES,
                    endMs = end,
                    note = if (!hasTime) "Time to be confirmed" else listOfNotNull(e.str("venue"), e.str("city")).joinToString(" · ").ifBlank { null },
                    about = e.str("about")
                )
            }
            return out
        }

        private val ISO_DATE_TIME = Regex("""^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})(?::(\d{2})(?:\.(\d{1,3}))?)?Z$""")

        fun parseIso(s: String?): Long? {
            if (s.isNullOrBlank()) return null
            val g = ISO_DATE_TIME.matchEntire(s)?.groupValues ?: return null
            return runCatching {
                val nanos = if (g[7].isEmpty()) 0 else g[7].padEnd(3, '0').toInt() * 1_000_000
                LocalDateTime(
                    g[1].toInt(), g[2].toInt(), g[3].toInt(),
                    g[4].toInt(), g[5].toInt(), g[6].ifEmpty { "0" }.toInt(), nanos
                ).toInstant(TimeZone.UTC).toEpochMilliseconds()
            }.getOrNull()
        }

        private fun localMidnight(year: Int, month: Int, day: Int): Long? = runCatching {
            LocalDate(year, month, day).atStartOfDayIn(TimeZone.currentSystemDefault()).toEpochMilliseconds()
        }.getOrNull()

        private fun JArr?.strings(): List<String> =
            this?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).ifBlank { null } } }.orEmpty()

        fun hexColor(s: String?): Long? {
            val h = s?.trim()?.removePrefix("#") ?: return null
            if (h.length != 6) return null
            return h.toLongOrNull(16)?.let { 0xFF000000L or it }
        }

        private fun JObj.str(name: String): String? = optString(name, "").takeIf { it.isNotBlank() && it != "null" }

        fun team(league: League, t: JsonObject?, athlete: JsonObject? = null): TeamInfo? =
            team(league, t?.let { JObj(it) }, athlete?.let { JObj(it) })

        private fun team(league: League, t: JObj?, athlete: JObj? = null): TeamInfo? {
            if (t != null) {
                val logo = t.str("logo") ?: t.optJArr("logos")?.let { pickLogo(it) }
                return TeamInfo(
                    leagueId = league.id,
                    id = t.str("id") ?: return null,
                    name = t.str("shortDisplayName") ?: t.str("name") ?: t.str("displayName") ?: return null,
                    fullName = t.str("displayName") ?: t.str("name") ?: "",
                    abbr = t.str("abbreviation") ?: "",
                    location = t.str("location"),
                    // No colours in the feed (college hockey, small clubs): a steady one from the name.
                    color = hexColor(t.str("color")) ?: (if (hexColor(t.str("alternateColor")) == null)
                        clubColor(t.str("displayName") ?: t.str("name") ?: t.str("id").orEmpty()) else null),
                    altColor = hexColor(t.str("alternateColor")),
                    logo = logo,
                    record = t.optJObj("record")?.optJArr("items")?.optJObj(0)?.str("summary")
                )
            }
            if (athlete != null) {
                val name = athlete.str("displayName") ?: athlete.str("fullName") ?: return null
                return TeamInfo(
                    leagueId = league.id,
                    id = athlete.str("id") ?: name,
                    name = athlete.str("shortName") ?: name,
                    fullName = name,
                    abbr = name.split(' ').lastOrNull()?.take(3)?.uppercase() ?: "",
                    location = null,
                    color = null,
                    altColor = null,
                    logo = athlete.optJObj("headshot")?.str("href") ?: athlete.optJObj("flag")?.str("href")
                )
            }
            return null
        }

        /** The normal logo (not the one made for dark backgrounds: ours sit on a light disc). */
        private fun pickLogo(logos: JArr): String? {
            var first: String? = null
            for (i in 0 until logos.length()) {
                val l = logos.optJObj(i) ?: continue
                val href = l.str("href") ?: continue
                if (first == null) first = href
                val rel = l.optJArr("rel").strings()
                if ("default" in rel && "dark" !in rel) return href
            }
            return first
        }

        private val CLOCK_FIRST = Regex("""^(\d{1,2}:\d{2}(?:\.\d)?)\s*-\s*(.+)$""")

        fun parseTeams(league: League, raw: String): List<TeamInfo> {
            val teams = JObj(raw).optJArr("sports")?.optJObj(0)
                ?.optJArr("leagues")?.optJObj(0)?.optJArr("teams") ?: return emptyList()
            return (0 until teams.length()).mapNotNull { i -> team(league, teams.optJObj(i)?.optJObj("team")) }
                .filter { it.fullName.isNotBlank() }
        }

        /**
         * League logos from the feed (the version made for dark backgrounds when there is one),
         * by league id: shown on the Sports page's game cards.
         */
        private val logoLock = SynchronizedObject()
        val leagueLogos = HashMap<String, String>()

        /**
         * Logos for shows with their own branding inside a league ("guide/wwe|nxt" -> NXT's logo),
         * from TheSportsDB by address only, like [leagueLogos].
         */
        val brandLogos = HashMap<String, String>()

        /** The logo of the show brand [title] names, if [leagueId] has one ("NXT #860" -> NXT's). */
        fun brandLogo(leagueId: String, title: String): String? {
            val entries = synchronized(logoLock) { brandLogos.map { it.key to it.value } }
            if (entries.isEmpty()) return null
            val t = SportsCatalog.norm(title)
            val prefix = "$leagueId|"
            for ((k, v) in entries) {
                if (k.startsWith(prefix) && SportsCatalog.hasWord(t, k.substring(prefix.length))) return v
            }
            return null
        }

        /**
         * A team's schedule from ESPN. Each game goes under its own competition when the feed
         * says which (a Champions League game in Arsenal's schedule), otherwise under [league].
         */
        fun parseSchedule(league: League, raw: String): List<SportsEvent> {
            val events = JObj(raw).optJArr("events") ?: return emptyList()
            val prefix = league.espnPath?.substringBefore('/') ?: return emptyList()
            val out = ArrayList<SportsEvent>()
            for (i in 0 until events.length()) {
                val ev = events.optJObj(i) ?: continue
                val slug = ev.optJObj("league")?.str("slug")
                    ?: ev.optJArr("competitions")?.optJObj(0)?.optJObj("league")?.str("slug")
                val own = slug?.let { SportsCatalog.league("$prefix/$it") }?.takeIf { it.espnPath != null } ?: league
                runCatching { parseEvent(own, ev) }.getOrNull()?.let { out += it }
            }
            return out
        }

        fun parseScoreboard(league: League, raw: String): List<SportsEvent> {
            val root = JObj(raw)
            val hasLogo = synchronized(logoLock) { leagueLogos.containsKey(league.id) }
            if (!hasLogo) runCatching {
                val logos = root.optJArr("leagues")?.optJObj(0)?.optJArr("logos")
                if (logos != null && logos.length() > 0) {
                    var pick: String? = null
                    for (i in 0 until logos.length()) {
                        val l = logos.optJObj(i) ?: continue
                        val href = l.optString("href").takeIf { it.startsWith("http") } ?: continue
                        val rel = l.optJArr("rel")?.toString().orEmpty()
                        if (pick == null) pick = href
                        if ("dark" in rel) { pick = href; break }
                    }
                    pick?.let { u -> synchronized(logoLock) { leagueLogos[league.id] = u } }
                }
            }
            val events = root.optJArr("events") ?: return emptyList()
            val out = ArrayList<SportsEvent>()
            for (i in 0 until events.length()) {
                val ev = events.optJObj(i) ?: continue
                runCatching { parseEvent(league, ev) }.getOrNull()?.let { out += it }
            }
            return out
        }

        private fun parseEvent(league: League, ev: JObj): SportsEvent? {
            val espnId = ev.str("id") ?: return null
            val start = parseIso(ev.str("date")) ?: return null
            val end = parseIso(ev.str("endDate"))
            val comp = ev.optJArr("competitions")?.optJObj(0)
            // An event with several sessions (practice, qualifying, the race): the event's own status.
            val st = if (league.kind == LeagueKind.EVENT) ev.optJObj("status") ?: comp?.optJObj("status")
            else comp?.optJObj("status") ?: ev.optJObj("status")
            val type = st?.optJObj("type")
            val stateRaw = type?.str("state")
            val name = type?.str("name").orEmpty()
            val state = when {
                Regex("POSTPONED|CANCEL|SUSPENDED|FORFEIT|ABANDON").containsMatchIn(name) -> GameState.OFF
                stateRaw == "in" -> GameState.LIVE
                stateRaw == "post" -> GameState.POST
                else -> GameState.PRE
            }
            // Cricket says where the match stands ("India need 45 runs", "Australia won by 5 wickets").
            val short = (if (league.sport == Sport.CRICKET) st?.str("summary") ?: ev.optJObj("status")?.str("summary") else null)
                ?: type?.str("shortDetail") ?: type?.str("detail")
            val status = when (state) {
                GameState.LIVE -> short?.let { s -> CLOCK_FIRST.matchEntire(s)?.let { "${it.groupValues[2]} · ${it.groupValues[1]}" } ?: s }
                GameState.POST -> short ?: "Final"
                GameState.OFF -> type?.str("description") ?: "Postponed"
                GameState.PRE -> null
            }
            val period = st?.optInt("period", 0) ?: 0
            val clock = st?.optDouble("clock", Double.NaN) ?: Double.NaN
            val progress = if (state == GameState.LIVE) progressOf(league, period, clock, st?.str("displayClock")) else null

            val broadcasts = LinkedHashSet<String>()
            comp?.optJArr("broadcasts")?.let { a ->
                for (b in 0 until a.length()) broadcasts += a.optJObj(b)?.optJArr("names").strings()
            }
            comp?.optJArr("geoBroadcasts")?.let { a ->
                for (b in 0 until a.length()) a.optJObj(b)?.optJObj("media")?.str("shortName")?.let { broadcasts += it }
            }
            val venue = comp?.optJObj("venue")?.str("fullName") ?: ev.optJObj("circuit")?.str("fullName")
            val week = ev.optJObj("week")?.optInt("number", 0)?.takeIf { it > 0 }?.let { "Week $it" }
            val headline = comp?.optJArr("notes")?.optJObj(0)?.str("headline")

            if (league.kind == LeagueKind.EVENT) {
                // A race weekend (practice, qualifying, the race): go by its sessions, each with
                // its own time and state, not by the weekend as a whole.
                if (league.sport == Sport.RACING) {
                    raceWeekend(
                        league, ev, espnId, state, broadcasts.toList(),
                        listOfNotNull(headline, venue).joinToString(" · ").ifBlank { null }
                    )?.let { return it }
                }
                val multiDay = end != null && end - start > 20 * 3_600_000L
                // A tournament that runs for days: the feed says "final" once a day's play is
                // done (tennis does every evening). It isn't over until its last day.
                // Likewise "not started" between a tournament's first day and its last (no match on
                // yet that day): it's under way.
                val nowMs = Clock.System.now().toEpochMilliseconds()
                // (The end date is the start of the last day, so the last day counts too.)
                val underWay = multiDay && end != null && end + 24 * 3_600_000L > nowMs && start <= nowMs
                val evState = if (underWay && (state == GameState.POST || state == GameState.PRE)) GameState.LIVE else state
                return SportsEvent(
                    id = "espn:${league.id}:$espnId",
                    leagueId = league.id,
                    startMs = start,
                    hasTime = !multiDay,
                    state = evState,
                    title = ev.str("name") ?: ev.str("shortName") ?: league.name,
                    subtitle = listOfNotNull(headline, venue).joinToString(" · ").ifBlank { null },
                    status = status,
                    away = null, home = null,
                    broadcasts = broadcasts.toList(),
                    espnId = espnId,
                    endMs = end,
                    note = if (multiDay && end != null) "Until " + formatEeeDMMM(end) else null,
                    standings = runCatching {
                        when {
                            // Tennis matches, a fight card's bouts: two at a time.
                            league.sport == Sport.TENNIS || league.sport == Sport.FIGHTING -> matchesOf(ev, mainFirst = league.sport == Sport.FIGHTING)
                            state == GameState.PRE -> emptyList()
                            else -> standingsOf(ev)
                        }
                    }.getOrDefault(emptyList())
                )
            }

            val competitors = comp?.optJArr("competitors") ?: return null
            var home: Side? = null
            var away: Side? = null
            for (c in 0 until competitors.length()) {
                val co = competitors.optJObj(c) ?: continue
                val team = team(league, co.optJObj("team"), co.optJObj("athlete")) ?: continue
                val scoreAny = co.opt("score")
                val score = when (scoreAny) {
                    is JObj -> scoreAny.str("displayValue")
                    is String -> scoreAny.takeIf { it.isNotBlank() }
                    is Number -> scoreAny.toInt().toString()
                    else -> null
                }?.takeIf { state != GameState.PRE }
                val periods = co.optJArr("linescores")?.let { a ->
                    (0 until a.length()).mapNotNull { k ->
                        val l = a.optJObj(k) ?: return@mapNotNull null
                        l.str("displayValue") ?: l.optDouble("value", Double.NaN).takeIf { !it.isNaN() }?.toInt()?.toString()
                    }
                }.orEmpty()
                val side = Side(
                    team = team,
                    score = score,
                    record = co.optJArr("records")?.optJObj(0)?.str("summary"),
                    winner = co.optBoolean("winner", false),
                    home = co.str("homeAway") == "home",
                    periods = periods
                )
                if (side.home && home == null) home = side else if (away == null) away = side else if (home == null) home = side
            }
            val h: Side = home ?: return null
            val a: Side = away ?: return null

            val situation = comp?.optJObj("situation")?.let { s ->
                val dd = s.str("downDistanceText") ?: s.str("shortDownDistanceText")
                val pos = s.str("possession")
                val who = listOf(h, a).firstOrNull { it.team.id == pos }?.team?.abbr
                when {
                    dd != null && who != null -> "$who ball · $dd"
                    dd != null -> dd
                    else -> null
                }
            }?.takeIf { state == GameState.LIVE }

            val sep = if (league.sport.homeFirst) " v " else " at "
            val title = if (league.sport.homeFirst) "${h.team.name}$sep${a.team.name}" else "${a.team.name}$sep${h.team.name}"
            return SportsEvent(
                id = "espn:${league.id}:$espnId",
                leagueId = league.id,
                startMs = start,
                hasTime = true,
                state = state,
                title = title,
                subtitle = listOfNotNull(headline, week, venue).joinToString(" · ").ifBlank { null },
                status = status,
                away = a,
                home = h,
                broadcasts = broadcasts.toList(),
                situation = situation,
                progress = progress,
                espnId = espnId
            )
        }

        private class RaceSession(val label: String, val start: Long, val state: String, val minutes: Int, val race: Boolean)

        /** A session's name as people say it: "Practice 1", "Qualifying", "Sprint", "Race". */
        private fun sessionOf(c: JObj, raceMinutes: Int): RaceSession? {
            val at = parseIso(c.str("date")) ?: return null
            val t = c.optJObj("type")
            val abbr = t?.str("abbreviation").orEmpty()
            val words = listOfNotNull(abbr, t?.str("text"), t?.str("name")).joinToString(" ").lowercase()
            val practice = Regex("""\bfp\s?(\d)|practice\s?(\d)?""").find(words)
            val (label, minutes) = when {
                Regex("""\b(ss|sq)\b|sprint (shootout|qual)""").containsMatchIn(words) -> "Sprint Qualifying" to 45
                Regex("""\bsprint\b""").containsMatchIn(words) -> "Sprint" to 45
                Regex("""\bqual""").containsMatchIn(words) || words.trim() == "q" -> "Qualifying" to 60
                practice != null -> {
                    val n = practice.groupValues.drop(1).firstOrNull { it.isNotBlank() }
                    (if (n != null) "Practice $n" else "Practice") to 60
                }
                Regex("""\brace\b""").containsMatchIn(words) || words.trim() == "r" -> "Race" to raceMinutes
                else -> (t?.str("text") ?: abbr.ifBlank { "Session" }) to 60
            }
            val state = c.optJObj("status")?.optJObj("type")?.str("state") ?: "pre"
            return RaceSession(label, at, state, minutes, label == "Race")
        }

        /**
         * A race weekend from its sessions: live only while one is on (and named), otherwise the
         * next session's time, and finished once the race is over. Null when the feed doesn't list
         * its sessions with times; the weekend as a whole is used then.
         */
        private fun raceWeekend(
            league: League, ev: JObj, espnId: String, weekendState: GameState,
            broadcasts: List<String>, subtitle: String?
        ): SportsEvent? {
            if (weekendState == GameState.OFF) return null
            val comps = ev.optJArr("competitions") ?: return null
            val sessions = (0 until comps.length()).mapNotNull { comps.optJObj(it)?.let { c -> sessionOf(c, league.minutes) } }
                .sortedBy { it.start }
            if (sessions.isEmpty()) return null
            val race = sessions.lastOrNull { it.race } ?: sessions.last()
            val now = Clock.System.now().toEpochMilliseconds()
            fun endOf(s: RaceSession) = s.start + s.minutes * 60_000L
            // The feed can leave a session "on" for hours after it ended: past twice its length, it's over.
            fun on(s: RaceSession) = s.state == "in" && now < s.start + s.minutes * 2 * 60_000L
            fun over(s: RaceSession) = s.state == "post" || (s.state == "in" && !on(s)) ||
                (s.state != "in" && now > s.start + s.minutes * 3 * 60_000L)
            val live = sessions.lastOrNull { on(it) }
            val raceDone = over(race)
            val next = sessions.firstOrNull { !over(it) && !on(it) && it.start + 30 * 60_000L > now }
            val (state, at, session) = when {
                live != null -> Triple(GameState.LIVE, live.start, live)
                raceDone -> Triple(GameState.POST, race.start, race)
                next != null -> Triple(GameState.PRE, next.start, next)
                else -> Triple(GameState.PRE, race.start, race)
            }
            val note = when (state) {
                GameState.LIVE -> if (session.race) "Race · Live" else "${session.label} · Live"
                GameState.PRE -> when {
                    session.race -> "Race"
                    else -> "Next: ${session.label} · Race ${formatWeekday(race.start)}"
                }
                else -> null
            }
            return SportsEvent(
                id = "espn:${league.id}:$espnId",
                leagueId = league.id,
                startMs = at,
                hasTime = true,
                state = state,
                title = ev.str("name") ?: ev.str("shortName") ?: league.name,
                subtitle = subtitle,
                status = if (state == GameState.POST) "Final" else null,
                away = null, home = null,
                broadcasts = broadcasts,
                espnId = espnId,
                endMs = endOf(session),
                note = note,
                standings = runCatching { if (state == GameState.PRE && sessions.none { it.state != "pre" }) emptyList() else standingsOf(ev) }
                    .getOrDefault(emptyList())
            )
        }

        /**
         * A race's finishing order (or the running order while it's on), a golf leaderboard: from
         * the race itself when the event has practice and qualifying too, otherwise the session
         * with the most drivers or players.
         */
        private fun standingsOf(ev: JObj): List<Standing> {
            val comps = ev.optJArr("competitions") ?: return emptyList()
            val all = (0 until comps.length()).mapNotNull { comps.optJObj(it) }
                .filter { (it.optJArr("competitors")?.length() ?: 0) >= 3 }
            if (all.isEmpty()) return emptyList()
            fun isRace(c: JObj): Boolean {
                val t = c.optJObj("type")
                val words = listOfNotNull(t?.str("abbreviation"), t?.str("text"), t?.str("name")).joinToString(" ").lowercase()
                return Regex("""\brace\b""").containsMatchIn(words) || words.trim() == "r"
            }
            val started = all.filter { c -> c.optJObj("status")?.optJObj("type")?.str("state") in setOf("in", "post") }
            val pick = started.lastOrNull { isRace(it) } ?: all.lastOrNull { isRace(it) && it in started }
                ?: started.maxByOrNull { it.optJArr("competitors")?.length() ?: 0 } ?: return emptyList()
            val list = pick.optJArr("competitors") ?: return emptyList()
            val rows = (0 until list.length()).mapNotNull { i ->
                val co = list.optJObj(i) ?: return@mapNotNull null
                val name = co.optJObj("athlete")?.let { it.str("displayName") ?: it.str("shortName") ?: it.str("fullName") }
                    ?: co.optJObj("team")?.let { it.str("displayName") ?: it.str("name") }
                    ?: return@mapNotNull null
                val order = co.optInt("order", 0).takeIf { it > 0 } ?: (i + 1)
                val score = when (val sc = co.opt("score")) {
                    is JObj -> sc.str("displayValue")
                    is String -> sc.takeIf { it.isNotBlank() }
                    else -> null
                }?.takeIf { it != "0" && it != "-" }
                order to Standing(order.toString(), name, score)
            }
            return rows.sortedBy { it.first }.map { it.second }.take(20)
        }

        /**
         * A tennis tournament's matches (the feed groups them by draw: men's singles, women's…):
         * the ones on now, then today's results, then the next ones. "Sinner def. Rune", "6-4 6-3".
         */
        private fun matchesOf(ev: JObj, mainFirst: Boolean = false): List<Standing> {
            val comps = ArrayList<JObj>()
            ev.optJArr("groupings")?.let { g ->
                for (i in 0 until g.length()) {
                    val cs = g.optJObj(i)?.optJArr("competitions") ?: continue
                    for (j in 0 until cs.length()) cs.optJObj(j)?.let { comps += it }
                }
            }
            ev.optJArr("competitions")?.let { cs -> for (j in 0 until cs.length()) cs.optJObj(j)?.let { comps += it } }
            class M(val state: String, val at: Long, val line: Standing)
            val now = Clock.System.now().toEpochMilliseconds()
            val all = comps.mapNotNull { c ->
                val cos = c.optJArr("competitors") ?: return@mapNotNull null
                if (cos.length() != 2) return@mapNotNull null
                fun name(co: JObj?) = co?.optJObj("athlete")?.let { it.str("shortName") ?: it.str("displayName") }
                    ?: co?.optJObj("team")?.str("displayName")
                val a = cos.optJObj(0)
                val b = cos.optJObj(1)
                val an = name(a) ?: return@mapNotNull null
                val bn = name(b) ?: return@mapNotNull null
                val st = c.optJObj("status")?.optJObj("type")
                val state = st?.str("state") ?: "pre"
                val at = parseIso(c.str("date") ?: c.str("startDate")) ?: 0L
                fun sets(x: JObj?) = x?.optJArr("linescores")?.let { ls ->
                    (0 until ls.length()).mapNotNull { k -> ls.optJObj(k)?.optDouble("value", Double.NaN)?.takeIf { !it.isNaN() }?.toInt() }
                }.orEmpty()
                val aw = a?.optBoolean("winner", false) == true
                val bw = b?.optBoolean("winner", false) == true
                // The winner first: "Sinner def. Rune 6-4 6-3".
                val first = if (bw) bn else an
                val second = if (bw) an else bn
                val fs = if (bw) sets(b) else sets(a)
                val ss = if (bw) sets(a) else sets(b)
                val score = fs.zip(ss).joinToString(" ") { (x, y) -> "$x-$y" }
                val round = (c.optJObj("round")?.str("displayName") ?: c.optJObj("type")?.str("abbreviation"))?.let { r ->
                    // Short, for the narrow column: "Quarterfinal" -> "QF", "Round of 16" -> "R16".
                    when {
                        r.contains("quarter", true) -> "QF"
                        r.contains("semi", true) -> "SF"
                        r.equals("final", true) || r.equals("finals", true) -> "F"
                        Regex("""(\d+)""").find(r) != null && r.length > 4 -> "R" + Regex("""(\d+)""").find(r)!!.value
                        else -> r.take(4)
                    }
                }
                val line = when (state) {
                    "post" -> Standing(round.orEmpty(), if (aw || bw) "$first def. $second" else "$first v $second", score.ifBlank { st?.str("shortDetail") })
                    "in" -> Standing("LIVE", "$an v $bn", score.ifBlank { st?.str("shortDetail") })
                    else -> Standing(round.orEmpty(), "$an v $bn", if (at > 0) formatEeeTime(at) else null)
                }
                M(state, at, line)
            }
            val live = all.filter { it.state == "in" }
            val done = all.filter { it.state == "post" && now - it.at < 30 * 3_600_000L }.sortedByDescending { it.at }
            // A fight card: the main event first (it's the last bout in the feed).
            if (mainFirst) return (live + all.filter { it.state != "in" }.reversed()).map { it.line }.take(14)
            val next = all.filter { it.state == "pre" && it.at >= now - 3_600_000L }.sortedBy { it.at }
            return (live + done + next).map { it.line }.take(12)
        }

        /** How far through the game the clock is (0..1), from the period and the clock. */
        private fun progressOf(league: League, period: Int, clockSec: Double, displayClock: String?): Float? {
            if (period <= 0) return null
            fun countdown(periods: Int, len: Double): Float? {
                if (clockSec.isNaN()) return null
                val done = (period - 1).coerceAtMost(periods) * len + (len - clockSec.coerceIn(0.0, len))
                return (done / (periods * len)).toFloat().coerceIn(0f, 1f)
            }
            return when (league.sport) {
                Sport.AMERICAN_FOOTBALL -> countdown(4, 900.0)
                Sport.BASKETBALL -> when (league.id) {
                    "basketball/nba" -> countdown(4, 720.0)
                    "basketball/mens-college-basketball" -> countdown(2, 1200.0)
                    else -> countdown(4, 600.0)
                }
                Sport.HOCKEY -> countdown(3, 1200.0)
                Sport.BASEBALL -> ((period - 0.5f) / 9f).coerceIn(0f, 1f)
                Sport.FOOTBALL -> displayClock?.let { Regex("""^(\d+)""").find(it)?.groupValues?.get(1)?.toFloatOrNull() }
                    ?.let { (it / 90f).coerceIn(0f, 1f) }
                else -> null
            }
        }

        fun parseSummary(root: JsonObject): List<ScoringPlay> = parseSummary(JObj(root))

        private fun parseSummary(root: JObj): List<ScoringPlay> {
            val out = ArrayList<ScoringPlay>()
            root.optJArr("scoringPlays")?.let { a ->
                for (i in 0 until a.length()) {
                    val p = a.optJObj(i) ?: continue
                    val period = p.optJObj("period")?.optInt("number", 0) ?: 0
                    val clock = p.optJObj("clock")?.str("displayValue")
                    val type = p.optJObj("scoringType")?.str("abbreviation") ?: p.optJObj("type")?.str("abbreviation")
                    out += ScoringPlay(
                        clock = listOfNotNull(if (period > 0) periodLabel(period) else null, clock).joinToString(" "),
                        teamAbbr = p.optJObj("team")?.let { it.str("abbreviation") ?: it.str("displayName") },
                        text = listOfNotNull(type, p.str("text")).joinToString(" · "),
                        awayScore = p.opt("awayScore")?.toString(),
                        homeScore = p.opt("homeScore")?.toString()
                    )
                }
            }
            // Hockey, baseball, basketball: no scoring list, but every play, with scoring ones marked.
            if (out.isEmpty()) root.optJArr("plays")?.let { a ->
                val abbrs = HashMap<String, String>()
                root.optJObj("header")?.optJArr("competitions")?.optJObj(0)?.optJArr("competitors")?.let { cs ->
                    for (i in 0 until cs.length()) {
                        val t = cs.optJObj(i)?.optJObj("team") ?: continue
                        val id = t.str("id") ?: continue
                        abbrs[id] = t.str("abbreviation") ?: t.str("shortDisplayName") ?: continue
                    }
                }
                for (i in 0 until a.length()) {
                    val p = a.optJObj(i) ?: continue
                    if (!p.optBoolean("scoringPlay", false)) continue
                    val per = p.optJObj("period")
                    val periodText = (per?.str("displayValue")?.replace(Regex("""\s*(Period|Quarter|Half)$""", RegexOption.IGNORE_CASE), ""))
                        ?: per?.optInt("number", 0)?.takeIf { it > 0 }?.let { periodLabel(it) }
                    val clock = p.optJObj("clock")?.str("displayValue")
                    val team = p.optJObj("team")?.let { it.str("abbreviation") ?: it.str("id")?.let { id -> abbrs[id] } }
                    out += ScoringPlay(
                        clock = listOfNotNull(periodText, clock?.takeIf { it != "0:00" || periodText == null }).joinToString(" "),
                        teamAbbr = team,
                        text = p.str("text") ?: p.optJObj("type")?.str("text") ?: "Score",
                        awayScore = p.opt("awayScore")?.toString(),
                        homeScore = p.opt("homeScore")?.toString()
                    )
                }
            }
            if (out.isEmpty()) root.optJArr("keyEvents")?.let { a ->
                for (i in 0 until a.length()) {
                    val p = a.optJObj(i) ?: continue
                    // Goals, and rugby's tries, conversions, penalty and drop goals (no "scoring" flag there).
                    val kind = p.optJObj("type")?.str("text").orEmpty()
                    val goal = p.optBoolean("scoringPlay", false) ||
                        (SCORE_WORDS.containsMatchIn(kind) && !NOT_SCORED.containsMatchIn(kind))
                    if (!goal) continue
                    out += ScoringPlay(
                        clock = p.optJObj("clock")?.str("displayValue").orEmpty(),
                        teamAbbr = p.optJObj("team")?.let { it.str("abbreviation") ?: it.str("displayName") },
                        text = p.str("text") ?: p.optJObj("type")?.str("text") ?: "Goal",
                        awayScore = null,
                        homeScore = null
                    )
                }
            }
            // Some summaries (college sports) only list a game's moments under its header.
            if (out.isEmpty()) root.optJObj("header")?.optJArr("competitions")?.optJObj(0)?.optJArr("details")?.let { a ->
                for (i in 0 until a.length()) {
                    val p = a.optJObj(i) ?: continue
                    if (!p.optBoolean("scoringPlay", false)) continue
                    val who = p.optJArr("athletesInvolved")?.optJObj(0)?.let { it.str("displayName") ?: it.str("shortName") }
                    out += ScoringPlay(
                        clock = p.optJObj("clock")?.str("displayValue").orEmpty(),
                        teamAbbr = p.optJObj("team")?.let { it.str("abbreviation") ?: it.str("displayName") },
                        text = listOfNotNull(p.optJObj("type")?.str("text"), who).joinToString(" · ").ifBlank { "Score" },
                        awayScore = null,
                        homeScore = null
                    )
                }
            }
            return out
        }
        private val SCORE_WORDS = Regex("""(?i)\b(goal|try|conversion|scored|touchdown)\b""")
        private val NOT_SCORED = Regex("""(?i)\b(missed|no goal|disallowed|saved|attempt)\b""")

        private fun periodLabel(p: Int): String = when (p) {
            1 -> "1st"; 2 -> "2nd"; 3 -> "3rd"; else -> "${p}th"
        }

        /** sporting-events.org: date-only (or dated and timed) events for a sport ESPN doesn't cover. */
        fun parseFixtures(league: League, raw: String): List<SportsEvent> {
            val arr = JObj(raw).optJArr("events") ?: return emptyList()
            val out = ArrayList<SportsEvent>()
            for (i in 0 until arr.length()) {
                val e = arr.optJObj(i) ?: continue
                val date = e.str("date_utc") ?: continue
                val time = e.str("time_utc")
                val name = e.str("fixture") ?: continue
                val start: Long = if (time != null) {
                    parseIso("${date}T${time.take(5)}Z") ?: continue
                } else {
                    // A date only: that day on the TV's own calendar.
                    val p = date.split('-').mapNotNull { it.toIntOrNull() }
                    if (p.size != 3) continue
                    localMidnight(p[0], p[1], p[2]) ?: continue
                }
                val home = e.str("home_team")
                val awayTeam = e.str("away_team")
                out += SportsEvent(
                    id = "fx:${league.id}:${e.optString("match", i.toString())}:$date",
                    leagueId = league.id,
                    startMs = start,
                    hasTime = time != null,
                    state = if (e.str("status")?.contains("finish", true) == true) GameState.POST else GameState.PRE,
                    title = if (home != null && awayTeam != null) "$home v $awayTeam" else name,
                    subtitle = listOfNotNull(e.str("city"), e.str("country")).joinToString(", ").ifBlank { null },
                    status = null,
                    away = null, home = null,
                    broadcasts = listOfNotNull(e.str("broadcast")),
                    source = EventSource.FIXTURES,
                    note = if (time == null) "Starts today" else null
                )
            }
            return out
        }
    }
}

/**
 * Leagues from feeds other than ESPN's usual scoreboard, given to the rest of the Sports page
 * in ESPN's own shape (so scores, cards, My Teams and Pick Your Teams work the same):
 *  - "cricket/<id>": a franchise league (IPL, Big Bash...). ESPN only gives these a season at
 *    a time ("?season=2026"), not a day.
 *  - "cricket/panel": international cricket (Tests, ODIs, T20s) from ESPN's daily score panel;
 *    each tour has its own short-lived league on ESPN, so they're picked from the day's list.
 *  - "hockeytech/<code>": AHL, ECHL, PWHL, OHL, WHL, QMJHL, USHL, from HockeyTech (the stats
 *    system those leagues' own sites use; the keys are the public ones in those sites).
 *  - "milb/<sportId>": Minor League Baseball, from MLB's own stats service.
 * Whole seasons are kept for a few minutes, so a page of days asks once.
 */
internal object OtherFeeds {
    private const val ESPN = "https://site.api.espn.com/apis/site/v2/sports/"
    private const val CRICKET_PANEL = "https://site.web.api.espn.com/apis/site/v2/sports/cricket/scorepanel?dates="
    private const val HOCKEYTECH = "https://lscluster.hockeytech.com/feed/index.php?feed=modulekit&fmt=json&lang=en"
    private const val MLB = "https://statsapi.mlb.com/api/v1/"
    private val CRICKET_FORMATS = setOf("Test", "ODI", "T20I")
    private val EASTERN: TimeZone = TimeZone.of("America/New_York")

    /** HockeyTech's league codes and the public keys their own sites use. */
    private val HOCKEYTECH_KEYS = mapOf(
        "ahl" to "50c2cd9b5e18e390", "echl" to "2c2b89ea7345cae8", "pwhl" to "446521baf8c38984",
        "ohl" to "f1aa699db3d81487", "whl" to "f1aa699db3d81487", "lhjmq" to "f1aa699db3d81487",
        "ushl" to "e828f89b243dc43f"
    )

    /** These feeds have no team colours: a steady one per team, from its name. */
    private val COLOURS = listOf("B71C1C", "0D47A1", "1B5E20", "4A148C", "E65100", "006064", "880E4F", "263238", "33691E", "1A237E", "BF360C", "3E2723")
    private fun colourOf(name: String) = COLOURS[name.lowercase().hashCode().mod(COLOURS.size)]

    fun handles(path: String?): Boolean = path != null &&
        (path.startsWith("cricket/") || path.startsWith("hockeytech/") || path.startsWith("milb/"))

    /** Whether a game page can be had (international cricket: ESPN has none behind its score panel). */
    fun espnExtras(path: String?): Boolean = path != null && path != "cricket/panel"

    private class Kept(val at: Long, val value: Any)
    private val keptLock = SynchronizedObject()
    private val kept = HashMap<String, Kept>()

    private suspend fun <T : Any> keep(key: String, maxAgeMs: Long, load: suspend () -> T): T {
        val now = Clock.System.now().toEpochMilliseconds()
        val k = synchronized(keptLock) { kept[key] }
        @Suppress("UNCHECKED_CAST")
        if (k != null && now - k.at < maxAgeMs) return k.value as T
        val loaded = load()
        synchronized(keptLock) { kept[key] = Kept(Clock.System.now().toEpochMilliseconds(), loaded) }
        return loaded
    }

    // ------------------------------------------------------------------ days asked for

    /** "20261026" (a day) or "202610" (a month) -> the first and last day, "yyyyMMdd". */
    private fun span(from: String, to: String): Pair<String, String> =
        (if (from.length == 6) from + "01" else from) to (if (to.length == 6) to + "31" else to)

    private fun dayKey(ms: Long): String {
        val dt = Instant.fromEpochMilliseconds(ms).toLocalDateTime(EASTERN)
        return "${year4(dt.year)}${twoDigits(dt.month.ordinal + 1)}${twoDigits(dt.day)}"
    }

    private fun isoMs(s: String?): Long? {
        if (s.isNullOrBlank()) return null
        return runCatching { Instant.parse(s).toEpochMilliseconds() }.getOrNull()
            ?: runCatching { Instant.parse(s.replace(" ", "T") + "Z").toEpochMilliseconds() }.getOrNull()
            ?: runCatching { Instant.parse(if (s.length == 17 && s.endsWith("Z")) s.dropLast(1) + ":00Z" else s).toEpochMilliseconds() }.getOrNull()
    }

    private fun isoOut(ms: Long): String {
        val dt = Instant.fromEpochMilliseconds(ms).toLocalDateTime(TimeZone.UTC)
        return "${year4(dt.year)}-${twoDigits(dt.month.ordinal + 1)}-${twoDigits(dt.day)}T${twoDigits(dt.hour)}:${twoDigits(dt.minute)}:${twoDigits(dt.second)}Z"
    }

    private fun ymdStartMs(s: String): Long? {
        if (s.length != 8) return null
        val y = s.substring(0, 4).toIntOrNull() ?: return null
        val m = s.substring(4, 6).toIntOrNull() ?: return null
        val d = s.substring(6, 8).toIntOrNull() ?: return null
        return runCatching { LocalDate(y, m, d).atStartOfDayIn(EASTERN).toEpochMilliseconds() }.getOrNull()
    }

    private fun inSpan(ms: Long?, span: Pair<String, String>): Boolean {
        val d = dayKey(ms ?: return false)
        return d >= span.first && d <= span.second
    }

    private fun eventsJson(list: List<JObj>): String = JObj().put("events", JArr(list)).toString()

    /** The scoreboard for days [from]..[to] ("yyyyMMdd" or "yyyyMM"), in ESPN's shape. */
    suspend fun scoreboard(path: String, from: String, to: String, get: suspend (String) -> String): String {
        val span = span(from, to)
        return when {
            path == "cricket/panel" -> eventsJson(cricketPanel(span, get))
            path.startsWith("cricket/") -> eventsJson(cricketSeason(path.removePrefix("cricket/"), span, get).filter { inSpan(isoMs(it.optString("date")), span) })
            path.startsWith("hockeytech/") -> eventsJson(hockeyTech(path.removePrefix("hockeytech/"), span, get))
            else -> eventsJson(milb(path.removePrefix("milb/"), span, get))
        }
    }

    /** Today and the days either side (the feed's own pick, for ESPN). */
    suspend fun scoreboardNow(path: String, get: suspend (String) -> String): String {
        val now = Clock.System.now().toEpochMilliseconds()
        return scoreboard(path, dayKey(now - 86_400_000L), dayKey(now + 86_400_000L), get)
    }

    /** A league's teams, in the shape of ESPN's teams list. */
    suspend fun teams(path: String, get: suspend (String) -> String): String {
        val teams: List<JObj> = when {
            // International cricket: the countries playing in the last and next fortnight.
            path == "cricket/panel" -> panelDays(-14, 14, get)
                .flatMap { ev -> competitorsOf(ev).mapNotNull { it.optJObj("team") } }.distinctBy { it.optString("id") }
            path.startsWith("cricket/") -> {
                val now = Clock.System.now().toEpochMilliseconds()
                val y = dayKey(now).take(4).toInt()
                val evs = cricketSeason(path.removePrefix("cricket/"), "${y - 1}0101" to "${y}1231", get)
                evs.flatMap { ev -> competitorsOf(ev).mapNotNull { it.optJObj("team") } }.distinctBy { it.optString("id") }
            }
            path.startsWith("hockeytech/") -> hockeyTechTeams(path.removePrefix("hockeytech/"), get)
            else -> milbTeams(path.removePrefix("milb/"), get)
        }
        val wrapped = JArr(teams.map { JObj().put("team", it) })
        return JObj().put("sports", JArr().put(JObj().put("leagues", JArr().put(JObj().put("teams", wrapped))))).toString()
    }

    /** A team's games from a few weeks back to a couple of months ahead. */
    suspend fun teamSchedule(path: String, teamId: String, get: suspend (String) -> String): String {
        val now = Clock.System.now().toEpochMilliseconds()
        val span = dayKey(now - 21 * 86_400_000L) to dayKey(now + 75 * 86_400_000L)
        val all: List<JObj> = when {
            path == "cricket/panel" -> panelDays(-3, 21, get)
            path.startsWith("cricket/") -> cricketSeason(path.removePrefix("cricket/"), span, get).filter { inSpan(isoMs(it.optString("date")), span) }
            path.startsWith("hockeytech/") -> hockeyTech(path.removePrefix("hockeytech/"), span, get)
            else -> milb(path.removePrefix("milb/"), span, get, teamId)
        }
        return eventsJson(all.filter { ev -> competitorsOf(ev).any { it.optJObj("team")?.optString("id") == teamId } })
    }

    private fun competitorsOf(ev: JObj): List<JObj> {
        val a = ev.optJArr("competitions")?.optJObj(0)?.optJArr("competitors") ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJObj(it) }
    }

    // ------------------------------------------------------------------ cricket (ESPN)

    /** Cricket's short team names are codes ("KKR", "MR"): the cards use the full name instead. */
    private fun withFullNames(ev: JObj): JObj {
        for (c in competitorsOf(ev)) {
            val t = c.optJObj("team") ?: continue
            val full = t.optString("displayName").ifBlank { t.optString("name") }
            val short = t.optString("shortDisplayName")
            if (full.isNotBlank() && (short.isBlank() || short.length <= 4 || short == t.optString("abbreviation"))) t.put("shortDisplayName", full)
        }
        return ev
    }

    /** A franchise league's seasons that touch [span] (ESPN labels them by the year they start or end). */
    private suspend fun cricketSeason(id: String, span: Pair<String, String>, get: suspend (String) -> String): List<JObj> {
        val default = runCatching { keep("cricket:$id", 30 * 60_000L) { JObj(get("${ESPN}cricket/$id/scoreboard")) } }.getOrNull()
        val years = mutableSetOf(span.first.take(4).toInt(), span.second.take(4).toInt())
        default?.optJArr("leagues")?.optJObj(0)?.let { l ->
            l.optJObj("season")?.optInt("year", 0)?.takeIf { it > 2000 }?.let { years += it }
            l.optJArr("links")?.let { links ->
                for (i in 0 until links.length()) {
                    Regex("""/season/(\d{4})(?:/|$)""").find(links.optJObj(i)?.optString("href").orEmpty())?.let { years += it.groupValues[1].toInt() }
                }
            }
        }
        val out = LinkedHashMap<String, JObj>()
        fun add(root: JObj?) {
            val evs = root?.optJArr("events") ?: return
            for (i in 0 until evs.length()) {
                val e = evs.optJObj(i) ?: continue
                val eid = e.optString("id")
                if (eid.isNotBlank()) out[eid] = withFullNames(e)
            }
        }
        add(default)
        for (y in years.sorted()) {
            add(runCatching { keep("cricket:$id:$y", 4 * 60_000L) { JObj(get("${ESPN}cricket/$id/scoreboard?season=$y")) } }.getOrNull())
        }
        return out.values.toList()
    }

    /** International matches from [fromDay] to [toDay] days from today (each day one request, kept a few minutes). */
    private suspend fun panelDays(fromDay: Int, toDay: Int, get: suspend (String) -> String): List<JObj> {
        val now = Clock.System.now().toEpochMilliseconds()
        val out = LinkedHashMap<String, JObj>()
        for (d in fromDay..toDay) {
            val key = dayKey(now + d * 86_400_000L)
            cricketPanel(key to key, get).forEach { out[it.optString("id")] = it }
        }
        return out.values.toList()
    }

    /** International matches on the days of [span] (a week at most: the panel is one day a request). */
    private suspend fun cricketPanel(span: Pair<String, String>, get: suspend (String) -> String): List<JObj> {
        val first = ymdStartMs(span.first) ?: return emptyList()
        val last = ymdStartMs(span.second) ?: return emptyList()
        if (last - first > 7 * 86_400_000L) return emptyList()
        val out = LinkedHashMap<String, JObj>()
        var t = first
        while (t <= last) {
            val day = dayKey(t)
            t += 86_400_000L
            val root = runCatching { keep("panel:$day", 3 * 60_000L) { JObj(get(CRICKET_PANEL + day)) } }.getOrNull() ?: continue
            val blocks = root.optJArr("scores") ?: continue
            for (b in 0 until blocks.length()) {
                val evs = blocks.optJObj(b)?.optJArr("events") ?: continue
                for (i in 0 until evs.length()) {
                    val e = evs.optJObj(i) ?: continue
                    val card = e.optJArr("competitions")?.optJObj(0)?.optJObj("class")?.optString("generalClassCard")?.trim()
                    if (card !in CRICKET_FORMATS) continue
                    val eid = e.optString("id")
                    if (eid.isNotBlank()) out[eid] = withFullNames(e)
                }
            }
        }
        return out.values.toList()
    }

    // ------------------------------------------------------------------ HockeyTech

    private suspend fun ht(code: String, view: String, extra: String, get: suspend (String) -> String): JObj? {
        val key = HOCKEYTECH_KEYS[code] ?: return null
        return JObj(get("$HOCKEYTECH&view=$view&client_code=$code&key=$key$extra")).optJObj("SiteKit")
    }

    private fun JObj.any(vararg names: String): String? {
        for (n in names) optString(n, "").trim().takeIf { it.isNotEmpty() && it != "null" }?.let { return it }
        return null
    }

    /**
     * Each team's logo as the league's own score bar gives it ("ahl:327" -> its address). The
     * usual address (logos/<team>.png) is missing for a few teams (the Springfield Thunderbirds),
     * so the score bar's, which always works, is used for every team it has listed.
     */
    private val htLogoLock = SynchronizedObject()
    private val htLogos = HashMap<String, String>()

    /** The score bar: the games of the last and next week, live scores for today's (kept a minute). */
    private suspend fun htBar(code: String, get: suspend (String) -> String): JArr {
        val bar = runCatching {
            keep("htbar:$code", 60_000L) { ht(code, "scorebar", "&numberofdaysback=7&numberofdaysahead=7", get)?.optJArr("Scorebar") ?: JArr() }
        }.getOrNull() ?: JArr()
        for (i in 0 until bar.length()) {
            val g = bar.optJObj(i) ?: continue
            for (side in listOf("Home", "Visitor")) {
                val tid = g.any("${side}ID") ?: continue
                val logo = g.any("${side}Logo")?.takeIf { it.startsWith("http") } ?: continue
                synchronized(htLogoLock) { htLogos["$code:$tid"] = logo.replace("http://", "https://") }
            }
        }
        return bar
    }

    private fun htLogo(code: String, tid: String) = synchronized(htLogoLock) { htLogos["$code:$tid"] } ?: "https://assets.leaguestat.com/$code/logos/$tid.png"

    private suspend fun hockeyTech(code: String, span: Pair<String, String>, get: suspend (String) -> String): List<JObj> {
        // The score bar first (it says where each team's logo is), then the season (kept half an
        // hour), with the score bar's games on top for their live scores.
        val bar = htBar(code, get)
        val season = runCatching { keep("ht:$code", 30 * 60_000L) { ht(code, "schedule", "", get)?.optJArr("Schedule") ?: JArr() } }.getOrNull() ?: JArr()
        val games = LinkedHashMap<String, JObj>()
        for (i in 0 until season.length()) {
            val g = season.optJObj(i) ?: continue
            val ev = htEvent(code, g) ?: continue
            if (inSpan(isoMs(ev.optString("date")), span)) games[ev.optString("id")] = ev
        }
        for (i in 0 until bar.length()) {
            val ev = htEvent(code, bar.optJObj(i) ?: continue) ?: continue
            if (inSpan(isoMs(ev.optString("date")), span)) games[ev.optString("id")] = ev
        }
        return games.values.toList()
    }

    /** One HockeyTech game (the season list and the score bar name things differently). */
    private fun htEvent(code: String, g: JObj): JObj? {
        val id = g.any("game_id", "ID", "id") ?: return null
        val start = isoMs(g.any("GameDateISO8601")) ?: return null
        val raw = g.any("game_status", "GameStatusStringLong", "GameStatusString").orEmpty()
        val low = raw.lowercase()
        val statusCode = g.any("GameStatus", "status")
        val state = when {
            low.startsWith("final") || statusCode == "4" -> "post"
            low == "ppd" || low.contains("postpon") || low.contains("cancel") -> "pre"
            Regex("""\b(1st|2nd|3rd|ot|so|intermission)\b|\d+:\d{2}\s*(1st|2nd|3rd|ot)""").containsMatchIn(low) && !Regex("""\d{1,2}:\d{2}\s*(am|pm)""").containsMatchIn(low) -> "in"
            statusCode == "2" || statusCode == "3" -> "in"
            else -> "pre"
        }
        val off = low == "ppd" || low.contains("postpon") || low.contains("cancel")
        fun team(side: String, alt: String): JObj? {
            val tid = g.any("${side}_team", "${alt}ID") ?: return null
            val city = g.any("${side}_team_city", "${alt}City").orEmpty()
            val nick = g.any("${side}_team_nickname", "${alt}Nickname").orEmpty()
            val name = listOf(city, nick).filter { it.isNotBlank() }.joinToString(" ").ifBlank { g.any("${side}_team_name", "${alt}LongName") ?: return null }
            return JObj().put("id", tid).put("displayName", name).put("shortDisplayName", nick.ifBlank { name })
                .put("abbreviation", g.any("${side}_team_code", "${alt}Code") ?: name.take(3).uppercase())
                .put("location", city.ifBlank { null })
                .put("logo", htLogo(code, tid)).put("color", colourOf(name))
        }
        val home = team("home", "Home") ?: return null
        val away = team("visiting", "Visitor") ?: return null
        val hs = g.any("home_goal_count", "HomeGoals")
        val vs = g.any("visiting_goal_count", "VisitorGoals")
        val done = state == "post"
        val hN = hs?.toIntOrNull()
        val vN = vs?.toIntOrNull()
        val type = JObj().put("state", state)
            .put("name", if (off) "STATUS_POSTPONED" else "")
            .put("description", if (off) "Postponed" else raw)
            .put("shortDetail", if (state == "pre") "" else raw.ifBlank { if (done) "Final" else "Live" })
        val status = JObj().put("type", type)
        fun comp(t: JObj, home: Boolean, score: String?, win: Boolean) = JObj().put("homeAway", if (home) "home" else "away")
            .put("team", t).put("score", score ?: "").put("winner", win)
        val competition = JObj().put("status", status)
            .put("competitors", JArr().put(comp(home, true, hs, done && hN != null && vN != null && hN > vN)).put(comp(away, false, vs, done && hN != null && vN != null && vN > hN)))
        g.any("venue_name", "venue_location")?.let { competition.put("venue", JObj().put("fullName", it)) }
        return JObj().put("id", "$code-$id").put("date", isoOut(start)).put("status", status)
            .put("name", "${away.optString("displayName")} at ${home.optString("displayName")}")
            .put("competitions", JArr().put(competition))
    }

    private suspend fun hockeyTechTeams(code: String, get: suspend (String) -> String): List<JObj> {
        htBar(code, get)
        val list = runCatching { keep("htteams:$code", 12 * 3_600_000L) { ht(code, "teamsbyseason", "", get)?.optJArr("Teamsbyseason") ?: JArr() } }.getOrNull() ?: return emptyList()
        return (0 until list.length()).mapNotNull { i ->
            val t = list.optJObj(i) ?: return@mapNotNull null
            val tid = t.any("id", "team_id") ?: return@mapNotNull null
            val city = t.any("city").orEmpty()
            val nick = t.any("nickname").orEmpty()
            val name = listOf(city, nick).filter { it.isNotBlank() }.joinToString(" ").ifBlank { t.any("name") ?: return@mapNotNull null }
            JObj().put("id", tid).put("displayName", name).put("shortDisplayName", nick.ifBlank { name })
                .put("abbreviation", t.any("code") ?: name.take(3).uppercase()).put("location", city.ifBlank { null })
                .put("logo", htLogo(code, tid)).put("color", colourOf(name))
        }
    }

    // ------------------------------------------------------------------ Minor League Baseball (MLB Stats API)

    private suspend fun milb(sportId: String, span: Pair<String, String>, get: suspend (String) -> String, teamId: String? = null): List<JObj> {
        fun d(k: String) = "${k.take(4)}-${k.substring(4, 6)}-${k.substring(6, 8)}"
        val today = dayKey(Clock.System.now().toEpochMilliseconds())
        val live = today >= span.first && today <= span.second
        val url = "${MLB}schedule?sportId=$sportId&startDate=${d(span.first)}&endDate=${d(span.second)}&hydrate=team,venue,linescore,broadcasts(all)" +
            (teamId?.let { "&teamId=$it" } ?: "")
        val root = runCatching { keep("milb:$url", if (live) 60_000L else 30 * 60_000L) { JObj(get(url)) } }.getOrNull() ?: return emptyList()
        val out = ArrayList<JObj>()
        val dates = root.optJArr("dates") ?: return out
        for (i in 0 until dates.length()) {
            val games = dates.optJObj(i)?.optJArr("games") ?: continue
            for (j in 0 until games.length()) milbEvent(games.optJObj(j) ?: continue)?.let { out += it }
        }
        return out
    }

    private fun milbTeamJson(t: JObj?): JObj? {
        t ?: return null
        val id = t.optInt("id", 0).takeIf { it > 0 }?.toString() ?: return null
        val name = t.optString("name").ifBlank { return null }
        return JObj().put("id", id).put("displayName", name)
            .put("shortDisplayName", t.optString("teamName").ifBlank { name })
            .put("abbreviation", t.optString("abbreviation").ifBlank { name.take(3).uppercase() })
            .put("location", t.optString("locationName").ifBlank { null })
            .put("logo", "https://www.mlbstatic.com/team-logos/$id.svg").put("color", colourOf(name))
    }

    private fun milbEvent(g: JObj): JObj? {
        val id = g.optLong("gamePk", 0L).takeIf { it > 0 } ?: return null
        val start = isoMs(g.optString("gameDate")) ?: return null
        val st = g.optJObj("status")
        val abstract = st?.optString("abstractGameState").orEmpty()
        val detailed = st?.optString("detailedState").orEmpty()
        val off = Regex("Postponed|Cancelled|Canceled|Suspended", RegexOption.IGNORE_CASE).containsMatchIn(detailed)
        val state = when {
            off -> "pre"
            abstract == "Final" -> "post"
            abstract == "Live" -> "in"
            else -> "pre"
        }
        val line = g.optJObj("linescore")
        val inning = line?.let { l -> listOf(l.optString("inningState").ifBlank { l.optString("inningHalf") }, l.optString("currentInningOrdinal")).filter { it.isNotBlank() }.joinToString(" ") }.orEmpty()
        val type = JObj().put("state", state)
            .put("name", if (off) "STATUS_POSTPONED" else "")
            .put("description", if (off) detailed else "")
            .put("shortDetail", when (state) { "in" -> inning.ifBlank { "Live" }; "post" -> "Final"; else -> "" })
        val status = JObj().put("type", type)
        val teams = g.optJObj("teams") ?: return null
        // Runs inning by inning, for the line score.
        val innings = line?.optJArr("innings")
        fun comp(side: String): JObj? {
            val s = teams.optJObj(side) ?: return null
            val t = milbTeamJson(s.optJObj("team")) ?: return null
            val score = if (s.has("score")) s.optInt("score").toString() else ""
            val c = JObj().put("homeAway", side).put("team", t).put("score", score).put("winner", s.optBoolean("isWinner", false))
            if (innings != null && innings.length() > 0 && state != "pre") {
                c.put("linescores", JArr((0 until innings.length()).map { i ->
                    val r = innings.optJObj(i)?.optJObj(side)?.opt("runs")
                    JObj().put("displayValue", r?.toString() ?: "-")
                }))
            }
            return c
        }
        val home = comp("home") ?: return null
        val away = comp("away") ?: return null
        val competition = JObj().put("status", status).put("competitors", JArr().put(home).put(away))
        // TV (and streaming) it's on.
        val tv = g.objs("broadcasts").filter { it.optString("type").equals("TV", true) || it.optString("type").isBlank() }
            .map { it.optString("name") }.filter { it.isNotBlank() }.distinct()
        if (tv.isNotEmpty()) competition.put("broadcasts", JArr().put(JObj().put("names", JArr(tv))))
        g.optJObj("venue")?.optString("name")?.takeIf { it.isNotBlank() }?.let { competition.put("venue", JObj().put("fullName", it)) }
        return JObj().put("id", "milb-$id").put("date", isoOut(start)).put("status", status)
            .put("name", "${away.optJObj("team")?.optString("displayName")} at ${home.optJObj("team")?.optString("displayName")}")
            .put("competitions", JArr().put(competition))
    }

    private suspend fun milbTeams(sportId: String, get: suspend (String) -> String): List<JObj> {
        val root = runCatching { keep("milbteams:$sportId", 12 * 3_600_000L) { JObj(get("${MLB}teams?sportId=$sportId")) } }.getOrNull() ?: return emptyList()
        val a = root.optJArr("teams") ?: return emptyList()
        return (0 until a.length()).mapNotNull { milbTeamJson(a.optJObj(it)) }
    }

    // ------------------------------------------------------------------ game pages and tables

    /** A game's details in the shape of ESPN's game summary (scoring, team stats, stars, officials). */
    suspend fun summary(path: String, eventId: String, get: suspend (String) -> String): JObj = when {
        path.startsWith("hockeytech/") -> htSummary(path.removePrefix("hockeytech/"), eventId, get)
        path.startsWith("milb/") -> milbSummary(eventId, get)
        else -> JObj(get("${ESPN}$path/summary?event=$eventId"))
    }

    /** A league's table in the shape of ESPN's standings, or null when the league has none. */
    suspend fun standings(path: String, get: suspend (String) -> String): String? = when {
        path.startsWith("hockeytech/") -> htStandings(path.removePrefix("hockeytech/"), get)
        path.startsWith("milb/") -> milbStandings(path.removePrefix("milb/"), get)
        else -> null
    }

    /** "(...)" or "callback(...)" around JSON (some HockeyTech views): just the JSON. */
    private fun unwrap(raw: String): String {
        val t = raw.trim()
        if (t.startsWith("{") || t.startsWith("[")) return t
        val open = t.indexOf('(')
        val close = t.lastIndexOf(')')
        return if (open >= 0 && close > open) t.substring(open + 1, close).trim() else t
    }

    private fun stat(name: String, label: String, value: Any?): JObj? {
        val v = value?.toString()?.takeIf { it.isNotBlank() && it != "null" } ?: return null
        return JObj().put("name", name).put("label", label).put("displayName", label).put("displayValue", v)
    }

    private fun boxTeam(homeAway: String, teamId: String, stats: List<JObj?>) = JObj()
        .put("homeAway", homeAway).put("team", JObj().put("id", teamId))
        .put("statistics", JArr(stats.filterNotNull()))

    private fun leaderGroup(teamId: String, cats: List<Triple<String, String, String>>) = JObj()
        .put("team", JObj().put("id", teamId))
        .put("leaders", JArr(cats.map { (cat, name, line) ->
            JObj().put("displayName", cat).put("leaders", JArr().put(
                JObj().put("displayValue", line).put("athlete", JObj().put("displayName", name))
            ))
        }))

    private fun JObj.objs(name: String): List<JObj> {
        val a = optJArr(name) ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJObj(it) }
    }

    // ---- HockeyTech

    private const val HT_BASE = "https://lscluster.hockeytech.com/feed/index.php?"
    /** HockeyTech's league numbers (its standings want one). */
    private val HT_LEAGUE_IDS = mapOf("ahl" to "4", "pwhl" to "1", "ohl" to "1", "whl" to "7", "lhjmq" to "6")

    /** The current regular season's number (kept half a day). */
    private suspend fun htSeason(code: String, get: suspend (String) -> String): String? = runCatching {
        keep("htseason:$code", 12 * 3_600_000L) {
            val list = ht(code, "seasons", "", get)?.optJArr("Seasons") ?: JArr()
            val today = todayLocalDate().toString()
            val rows = (0 until list.length()).mapNotNull { list.optJObj(it) }
            val regular = rows.filter { it.optString("playoff") != "1" && it.optString("career") != "0" }
            (regular.firstOrNull { it.optString("start_date") <= today } ?: regular.firstOrNull() ?: rows.firstOrNull())
                ?.optString("season_id").orEmpty()
        }.ifBlank { null }
    }.getOrNull()

    private fun htName(o: JObj?): String? {
        o ?: return null
        val n = listOf(o.optString("first_name"), o.optString("last_name")).filter { it.isNotBlank() && it != "null" }.joinToString(" ")
        return n.ifBlank { null }
    }

    private suspend fun htSummary(code: String, eventId: String, get: suspend (String) -> String): JObj {
        val key = HOCKEYTECH_KEYS[code] ?: throw IOException("no key")
        val gameId = eventId.removePrefix("$code-")
        val raw = get("${HT_BASE}feed=gc&tab=gamesummary&game_id=$gameId&key=$key&client_code=$code&lang_code=en&fmt=json")
        val root = JObj(unwrap(raw))
        val gs = root.optJObj("GC")?.optJObj("Gamesummary") ?: root.optJObj("GC") ?: root
        val home = gs.optJObj("home") ?: JObj()
        val vis = gs.optJObj("visitor") ?: JObj()
        val homeId = home.optString("id").ifBlank { home.optString("team_id") }
        val visId = vis.optString("id").ifBlank { vis.optString("team_id") }
        val homeCode = home.optString("code").ifBlank { home.optString("team_code") }
        val visCode = vis.optString("code").ifBlank { vis.optString("team_code") }
        val out = JObj()

        // Goals, in order, with the score after each.
        var hs = 0
        var vs = 0
        val goals = gs.objs("goals").sortedWith(compareBy({ it.optString("period_id").toIntOrNull() ?: 0 }, { g ->
            g.optString("time").split(':').let { (it.getOrNull(0)?.toIntOrNull() ?: 0) * 60 + (it.getOrNull(1)?.toIntOrNull() ?: 0) }
        }))
        val plays = JArr()
        for (g in goals) {
            val isHome = g.optString("home") == "1" || g.optString("team_id") == homeId
            if (isHome) hs++ else vs++
            val scorer = htName(g.optJObj("goal_scorer")) ?: "Goal"
            val assists = listOfNotNull(htName(g.optJObj("assist1_player")), htName(g.optJObj("assist2_player")))
            val tags = listOfNotNull(
                "PP".takeIf { g.optString("power_play") == "1" }, "SH".takeIf { g.optString("short_handed") == "1" },
                "EN".takeIf { g.optString("empty_net") == "1" }, "PS".takeIf { g.optString("penalty_shot") == "1" }
            )
            val text = scorer + (if (assists.isNotEmpty()) " (" + assists.joinToString(", ") + ")" else " (unassisted)") +
                (if (tags.isNotEmpty()) " · " + tags.joinToString(" ") else "")
            plays.put(JObj()
                .put("period", JObj().put("number", g.optString("period_id").toIntOrNull() ?: 0))
                .put("clock", JObj().put("displayValue", g.optString("time")))
                .put("team", JObj().put("abbreviation", g.optJObj("goal_scorer")?.optString("team_code")?.takeIf { it.isNotBlank() && it != "null" } ?: if (isHome) homeCode else visCode))
                .put("text", text).put("awayScore", vs).put("homeScore", hs))
        }
        out.put("scoringPlays", plays)

        // Team stats.
        fun side(o: String, h: Boolean): Any? = gs.optJObj(o)?.opt(if (h) "home" else "visitor")
        fun teamStats(h: Boolean): List<JObj?> {
            val fo = gs.optJObj("totalFaceoffs")?.optJObj(if (h) "home" else "visitor")
            val foPct = fo?.let { f -> val att = f.optInt("att"); if (att > 0) "${(f.optInt("won") * 100.0 / att).roundToLong()}%" else null }
            val ppg = side("powerPlayGoals", h)
            val ppc = side("powerPlayCount", h)
            return listOf(
                stat("shotsTotal", "Shots", side("totalShots", h)),
                stat("powerPlayGoals", "Power Play", if (ppg != null && ppc != null) "$ppg/$ppc" else ppg),
                stat("hits", "Hits", side("totalHits", h)),
                stat("faceoffPercent", "Faceoffs Won", foPct),
                stat("penaltyMinutes", "Penalty Minutes", side("pimTotal", h))
            )
        }
        if (homeId.isNotBlank() && visId.isNotBlank()) {
            out.put("boxscore", JObj().put("teams", JArr().put(boxTeam("away", visId, teamStats(false))).put(boxTeam("home", homeId, teamStats(true)))))
        }

        // The three stars, with their game.
        val lineup = HashMap<String, JObj>()
        for (side in listOf("home_team_lineup", "visitor_team_lineup")) {
            gs.optJObj(side)?.let { l -> (l.objs("players") + l.objs("goalies")).forEach { p -> lineup[p.optString("player_id")] = p } }
        }
        val stars = gs.objs("threeStars").ifEmpty { gs.objs("mvps") }
        if (stars.isNotEmpty()) {
            val labels = listOf("1ST STAR", "2ND STAR", "3RD STAR")
            val byTeam = LinkedHashMap<String, MutableList<Triple<String, String, String>>>()
            stars.take(3).forEachIndexed { i, st ->
                val name = htName(st) ?: return@forEachIndexed
                val p = lineup[st.optString("player_id")]
                val line = when {
                    p == null -> ""
                    p.has("saves") -> "${p.optInt("saves")} saves"
                    else -> listOfNotNull(p.optInt("goals").takeIf { it > 0 }?.let { "$it G" }, p.optInt("assists").takeIf { it > 0 }?.let { "$it A" }).joinToString(", ")
                }
                val team = if (st.optString("home") == "1") homeId else visId
                byTeam.getOrPut(team) { ArrayList() } += Triple(labels[i], name, line)
            }
            out.put("leaders", JArr(byTeam.map { (t, cats) -> leaderGroup(t, cats) }))
        }

        // Line-ups (the starters).
        val rosters = JArr()
        for ((side, teamId) in listOf("visitor_team_lineup" to visId, "home_team_lineup" to homeId)) {
            val l = gs.optJObj(side) ?: continue
            val players = (l.objs("goalies") + l.objs("players")).map { p ->
                JObj().put("starter", p.optString("start") == "1").put("jersey", p.optString("jersey_number"))
                    .put("athlete", JObj().put("displayName", htName(p) ?: ""))
            }
            rosters.put(JObj().put("team", JObj().put("id", teamId)).put("roster", JArr(players)))
        }
        if (rosters.length() > 0) out.put("rosters", rosters)

        // Where, how many, who refereed.
        val venueParts = gs.optString("venue").split('|').map { it.trim() }.filter { it.isNotEmpty() }
        val gi = JObj()
        venueParts.firstOrNull()?.let { v ->
            gi.put("venue", JObj().put("fullName", v).put("address", JObj().put("city", venueParts.getOrNull(1) ?: "")))
        }
        gs.optJObj("meta")?.optString("attendance")?.toIntOrNull()?.takeIf { it > 0 }?.let { gi.put("attendance", it) }
        gs.optString("referee1").takeIf { it.isNotBlank() && it != "null" }?.let { r ->
            gi.put("officials", JArr().put(JObj().put("displayName", r.replace(Regex("""\s*\(\d+\)$"""), ""))
                .put("position", JObj().put("name", "Referee"))))
        }
        if (gi.length() > 0) out.put("gameInfo", gi)
        return out
    }

    private suspend fun htStandings(code: String, get: suspend (String) -> String): String? {
        val key = HOCKEYTECH_KEYS[code] ?: return null
        val season = htSeason(code, get) ?: return null
        val raw = runCatching {
            keep("htstand:$code", 30 * 60_000L) {
                get("${HT_BASE}feed=statviewfeed&view=teams&groupTeamsBy=division&context=overall&site_id=0&season=$season&special=false" +
                    "&key=$key&client_code=$code&league_id=${HT_LEAGUE_IDS[code].orEmpty()}&division=-1&sort=points&lang=en")
            }
        }.getOrNull() ?: return null
        val text = unwrap(raw)
        val top: JArr = if (text.startsWith("[")) JArr(text) else JObj(text).optJArr("sections") ?: return null
        // Sections, sometimes inside an outer one.
        val blocks = ArrayList<JObj>()
        for (i in 0 until top.length()) {
            val sec = top.optJObj(i) ?: continue
            val inner = sec.optJArr("sections")
            if (inner != null && inner.length() > 0) for (j in 0 until inner.length()) inner.optJObj(j)?.let { blocks += it } else blocks += sec
        }
        val children = JArr()
        for (b in blocks) {
            val entries = JArr()
            for (d in b.objs("data")) {
                val row = d.optJObj("row") ?: continue
                val prop = d.optJObj("prop")
                val tid = prop?.optJObj("name")?.optString("teamLink")?.takeIf { it.isNotBlank() }
                    ?: prop?.optJObj("team_code")?.optString("teamLink")?.takeIf { it.isNotBlank() } ?: continue
                var name = row.optString("name").ifBlank { row.optString("team_name") }
                // "x - Montréal Victoire": the letter says they've clinched.
                val clinch = Regex("""^([a-z*]{1,2})\s*-\s+""").find(name)?.groupValues?.get(1)
                if (clinch != null) name = name.substringAfter("- ").trim()
                val abbr = row.optString("team_code").substringAfter("- ").trim().ifBlank { name.take(3).uppercase() }
                fun n(k: String) = row.optString(k).toIntOrNull()
                val wins = n("wins") ?: listOfNotNull(n("regulation_wins"), n("non_reg_wins")).takeIf { it.isNotEmpty() }?.sum()
                val otl = listOfNotNull(n("ot_losses"), n("shootout_losses")).takeIf { it.isNotEmpty() }?.sum() ?: n("non_reg_losses")
                val stats = listOfNotNull(
                    n("games_played")?.let { JObj().put("name", "gamesPlayed").put("displayValue", "$it").put("value", it) },
                    wins?.let { JObj().put("name", "wins").put("displayValue", "$it").put("value", it) },
                    n("losses")?.let { JObj().put("name", "losses").put("displayValue", "$it").put("value", it) },
                    otl?.let { JObj().put("name", "otLosses").put("displayValue", "$it").put("value", it) },
                    n("points")?.let { JObj().put("name", "points").put("displayValue", "$it").put("value", it) },
                    row.optString("streak").takeIf { it.isNotBlank() && it != "null" }?.let { JObj().put("name", "streak").put("displayValue", it) },
                    (row.optString("rank").toIntOrNull() ?: row.optString("overall_rank").toIntOrNull())?.let { JObj().put("name", "rank").put("value", it) },
                    clinch?.let { JObj().put("name", "clincher").put("displayValue", it) }
                )
                entries.put(JObj()
                    .put("team", JObj().put("id", tid).put("displayName", name).put("shortDisplayName", name).put("abbreviation", abbr)
                        .put("logos", JArr().put(JObj().put("href", htLogo(code, tid)))))
                    .put("stats", JArr(stats)))
            }
            if (entries.length() == 0) continue
            children.put(JObj().put("name", b.optString("title").ifBlank { code.uppercase() })
                .put("standings", JObj().put("entries", entries)))
        }
        if (children.length() == 0) return null
        return JObj().put("children", children).toString()
    }

    // ---- Minor League Baseball

    private suspend fun milbSummary(eventId: String, get: suspend (String) -> String): JObj {
        val pk = eventId.removePrefix("milb-")
        val box = JObj(get("${MLB}game/$pk/boxscore"))
        val pbp = runCatching { JObj(get("${MLB}game/$pk/playByPlay")) }.getOrNull()
        val out = JObj()
        val teams = box.optJObj("teams") ?: JObj()
        val home = teams.optJObj("home") ?: JObj()
        val away = teams.optJObj("away") ?: JObj()
        val homeId = home.optJObj("team")?.optInt("id")?.toString().orEmpty()
        val awayId = away.optJObj("team")?.optInt("id")?.toString().orEmpty()
        fun abbr(t: JObj) = t.optJObj("team")?.let { it.optString("abbreviation").ifBlank { it.optString("teamName") } }.orEmpty()

        // Scoring plays: "Top 5th · Smith doubles, Jones scores."
        val plays = JArr()
        if (pbp != null) {
            val all = pbp.optJArr("allPlays") ?: JArr()
            val idx = pbp.optJArr("scoringPlays") ?: JArr()
            for (i in 0 until idx.length()) {
                val p = all.optJObj(idx.optInt(i)) ?: continue
                val about = p.optJObj("about") ?: continue
                val result = p.optJObj("result") ?: continue
                val top = about.optString("halfInning") == "top"
                val inning = about.optInt("inning")
                val ord = when { inning % 100 in 11..13 -> "${inning}th"; inning % 10 == 1 -> "${inning}st"; inning % 10 == 2 -> "${inning}nd"; inning % 10 == 3 -> "${inning}rd"; else -> "${inning}th" }
                plays.put(JObj()
                    .put("clock", JObj().put("displayValue", (if (top) "Top " else "Bot ") + ord))
                    .put("team", JObj().put("abbreviation", if (top) abbr(away) else abbr(home)))
                    .put("text", result.optString("description"))
                    .put("awayScore", result.opt("awayScore")).put("homeScore", result.opt("homeScore")))
            }
        }
        out.put("scoringPlays", plays)

        // Team stats.
        fun teamStats(t: JObj): List<JObj?> {
            val ts = t.optJObj("teamStats") ?: return emptyList()
            val bat = ts.optJObj("batting") ?: JObj()
            val fld = ts.optJObj("fielding") ?: JObj()
            return listOf(
                stat("hits", "Hits", bat.opt("hits")), stat("runs", "Runs", bat.opt("runs")),
                stat("errors", "Errors", fld.opt("errors")), stat("homeRuns", "Home Runs", bat.opt("homeRuns")),
                stat("strikeouts", "Strikeouts", bat.opt("strikeOuts")), stat("walks", "Walks", bat.opt("baseOnBalls")),
                stat("leftOnBase", "Left on Base", bat.opt("leftOnBase"))
            )
        }
        out.put("boxscore", JObj().put("teams", JArr().put(boxTeam("away", awayId, teamStats(away))).put(boxTeam("home", homeId, teamStats(home)))))

        // Each team's best hitter and its pitcher who went longest.
        fun leaders(t: JObj, teamId: String): JObj? {
            val players = t.optJObj("players") ?: return null
            var bestBat: Triple<String, String, Int>? = null
            var bestPitch: Triple<String, String, Double>? = null
            for (k in players.keys()) {
                val pl = players.optJObj(k) ?: continue
                val name = pl.optJObj("person")?.optString("fullName").orEmpty()
                if (name.isBlank()) continue
                val st = pl.optJObj("stats") ?: continue
                st.optJObj("batting")?.let { b ->
                    val ab = b.optInt("atBats"); val h = b.optInt("hits"); val hr = b.optInt("homeRuns"); val rbi = b.optInt("rbi")
                    if (ab > 0 || h > 0) {
                        val score = h * 3 + hr * 4 + rbi * 2
                        val line = listOfNotNull("$h-$ab", hr.takeIf { it > 0 }?.let { if (it == 1) "HR" else "$it HR" }, rbi.takeIf { it > 0 }?.let { "$it RBI" }).joinToString(", ")
                        if (bestBat == null || score > bestBat!!.third) bestBat = Triple(name, line, score)
                    }
                }
                st.optJObj("pitching")?.let { pi ->
                    val ip = pi.optString("inningsPitched").toDoubleOrNull() ?: return@let
                    if (ip <= 0) return@let
                    val line = "${pi.optString("inningsPitched")} IP, ${pi.optInt("strikeOuts")} K, ${pi.optInt("earnedRuns")} ER"
                    if (bestPitch == null || ip > bestPitch!!.third) bestPitch = Triple(name, line, ip)
                }
            }
            val cats = listOfNotNull(bestBat?.let { Triple("BATTING", it.first, it.second) }, bestPitch?.let { Triple("PITCHING", it.first, it.second) })
            return if (cats.isEmpty()) null else leaderGroup(teamId, cats)
        }
        val lead = JArr()
        leaders(away, awayId)?.let { lead.put(it) }
        leaders(home, homeId)?.let { lead.put(it) }
        if (lead.length() > 0) out.put("leaders", lead)

        // Attendance, weather, the plate umpire.
        val gi = JObj()
        for (inf in box.objs("info")) {
            val label = inf.optString("label")
            val value = inf.optString("value").trim().trimEnd('.')
            when {
                label.startsWith("Att") -> value.filter { it.isDigit() }.toIntOrNull()?.let { gi.put("attendance", it) }
                label.startsWith("Weather") -> gi.put("weather", JObj().put("displayValue", value))
                label.startsWith("Venue") -> gi.put("venue", JObj().put("fullName", value))
            }
        }
        box.objs("officials").firstOrNull { it.optString("officialType").contains("Plate", true) }?.let { o ->
            o.optJObj("official")?.optString("fullName")?.takeIf { it.isNotBlank() }?.let { name ->
                gi.put("officials", JArr().put(JObj().put("displayName", name).put("position", JObj().put("name", "Referee"))))
            }
        }
        if (gi.length() > 0) out.put("gameInfo", gi)
        return out
    }

    private suspend fun milbStandings(sportId: String, get: suspend (String) -> String): String? {
        val now = todayLocalDate()
        val season = if (now.month.ordinal + 1 < 3) now.year - 1 else now.year
        val leagues = runCatching { keep("milbleagues:$sportId:$season", 12 * 3_600_000L) { JObj(get("${MLB}leagues?sportId=$sportId&season=$season")) } }.getOrNull()
            ?.objs("leagues").orEmpty()
        if (leagues.isEmpty()) return null
        val leagueNames = leagues.associate { it.optInt("id").toString() to it.optString("name") }
        val divisions = runCatching { keep("milbdivs:$sportId:$season", 12 * 3_600_000L) { JObj(get("${MLB}divisions?sportId=$sportId&season=$season")) } }.getOrNull()
            ?.objs("divisions").orEmpty().associate { it.optInt("id").toString() to it.optString("name") }
        val raw = runCatching {
            keep("milbstand:$sportId:$season", 30 * 60_000L) {
                JObj(get("${MLB}standings?leagueId=${leagueNames.keys.joinToString(",")}&season=$season&standingsTypes=regularSeason&hydrate=team"))
            }
        }.getOrNull() ?: return null
        val children = JArr()
        for (rec in raw.objs("records")) {
            val divId = rec.optJObj("division")?.optInt("id")?.toString()
            val lgId = rec.optJObj("league")?.optInt("id")?.toString()
            val name = divId?.let { divisions[it] }?.takeIf { it.isNotBlank() } ?: lgId?.let { leagueNames[it] } ?: "Standings"
            val entries = JArr()
            for (tr in rec.objs("teamRecords")) {
                val t = milbTeamJson(tr.optJObj("team")) ?: continue
                t.put("logos", JArr().put(JObj().put("href", t.optString("logo"))))
                fun s(n: String, v: Any?) = v?.toString()?.takeIf { it.isNotBlank() && it != "null" }?.let { JObj().put("name", n).put("displayValue", it).put("value", it.toDoubleOrNull() ?: 0.0) }
                val stats = listOfNotNull(
                    s("wins", tr.opt("wins")), s("losses", tr.opt("losses")),
                    s("winPercent", tr.optString("winningPercentage")), s("gamesBehind", tr.optString("gamesBack")),
                    s("streak", tr.optJObj("streak")?.optString("streakCode")),
                    s("rank", tr.optString("divisionRank").ifBlank { tr.optString("leagueRank") })
                )
                entries.put(JObj().put("team", t).put("stats", JArr(stats)))
            }
            if (entries.length() > 0) children.put(JObj().put("name", name).put("standings", JObj().put("entries", entries)))
        }
        if (children.length() == 0) return null
        return JObj().put("children", children).toString()
    }
}


// ------------------------------------------------------------------ helpers

private fun twoDigits(value: Int): String = if (value in 0..9) "0$value" else value.toString()
private fun year4(value: Int): String = value.toString().padStart(4, '0')

private val SHORT_WEEKDAYS = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
private val FULL_WEEKDAYS = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
private val SHORT_MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

private fun todayLocalDate(): LocalDate =
    Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date

private fun formatEeeDMMM(ms: Long): String {
    val dt = Instant.fromEpochMilliseconds(ms).toLocalDateTime(TimeZone.currentSystemDefault())
    return "${SHORT_WEEKDAYS[dt.dayOfWeek.ordinal]} ${dt.day} ${SHORT_MONTHS[dt.month.ordinal]}"
}

private fun formatWeekday(ms: Long): String {
    val dt = Instant.fromEpochMilliseconds(ms).toLocalDateTime(TimeZone.currentSystemDefault())
    return FULL_WEEKDAYS[dt.dayOfWeek.ordinal]
}

private fun formatEeeTime(ms: Long): String {
    val dt = Instant.fromEpochMilliseconds(ms).toLocalDateTime(TimeZone.currentSystemDefault())
    val hour12 = if (dt.hour % 12 == 0) 12 else dt.hour % 12
    val suffix = if (dt.hour < 12) "AM" else "PM"
    return "${SHORT_WEEKDAYS[dt.dayOfWeek.ordinal]} $hour12:${twoDigits(dt.minute)} $suffix"
}

/*
 * Small JSON tree matching the handful of org.json calls the feeds make (the sports feed code
 * was written against org.json). It is backed by kotlinx.serialization JSON elements, so the
 * shared code stays multiplatform. Objects are mutable while feeds build their ESPN-shaped
 * answers; toJson() gives the immutable JsonObject the rest of the shared code reads.
 */

private val feedJson = Json { isLenient = true; ignoreUnknownKeys = true }

private object JNull {
    override fun toString(): String = "null"
}

private fun fromJsonElement(el: JsonElement): Any? = when (el) {
    is JsonNull -> JNull
    is JsonObject -> JObj(el)
    is JsonArray -> JArr(el)
    is JsonPrimitive -> if (el.isString) el.content else when (el.content) {
        "true" -> true
        "false" -> false
        else -> el.content.toLongOrNull() ?: el.content.toDoubleOrNull() ?: el.content
    }
}

private fun toJsonElement(value: Any?): JsonElement = when (value) {
    null, is JNull -> JsonNull
    is JObj -> value.toJson()
    is JArr -> value.toJson()
    is Boolean -> JsonPrimitive(value)
    is Number -> JsonPrimitive(value)
    is String -> JsonPrimitive(value)
    else -> JsonPrimitive(value.toString())
}

private fun normalizeJsonValue(value: Any?): Any? = when (value) {
    null -> JNull
    is JObj, is JArr, is JNull, is String, is Boolean, is Number -> value
    else -> value.toString()
}

private fun jsonStringOf(value: Any?, fallback: String): String = when (value) {
    null, is JNull -> fallback
    is String -> value
    else -> value.toString()
}

private fun jsonIntOf(value: Any?, fallback: Int): Int = when (value) {
    is Number -> value.toInt()
    is String -> value.toIntOrNull() ?: value.toDoubleOrNull()?.toInt() ?: fallback
    is Boolean -> if (value) 1 else 0
    else -> fallback
}

private fun jsonLongOf(value: Any?, fallback: Long): Long = when (value) {
    is Number -> value.toLong()
    is String -> value.toLongOrNull() ?: value.toDoubleOrNull()?.toLong() ?: fallback
    is Boolean -> if (value) 1L else 0L
    else -> fallback
}

private fun jsonDoubleOf(value: Any?, fallback: Double): Double = when (value) {
    is Number -> value.toDouble()
    is String -> value.toDoubleOrNull() ?: fallback
    else -> fallback
}

private fun jsonBoolOf(value: Any?, fallback: Boolean): Boolean = when (value) {
    is Boolean -> value
    is String -> when {
        value.equals("true", ignoreCase = true) -> true
        value.equals("false", ignoreCase = true) -> false
        else -> fallback
    }
    is Number -> value.toInt() != 0
    else -> fallback
}

private fun parseJsonObject(raw: String): LinkedHashMap<String, Any?> {
    val o = runCatching { feedJson.parseToJsonElement(raw) }.getOrNull() as? JsonObject
        ?: error("Expected a JSON object")
    return LinkedHashMap<String, Any?>().apply { for ((k, v) in o) put(k, fromJsonElement(v)) }
}

private fun parseJsonArray(raw: String): ArrayList<Any?> {
    val a = runCatching { feedJson.parseToJsonElement(raw) }.getOrNull() as? JsonArray
        ?: error("Expected a JSON array")
    return a.mapTo(ArrayList<Any?>()) { fromJsonElement(it) }
}

internal class JObj private constructor(private val map: LinkedHashMap<String, Any?>) {
    constructor() : this(LinkedHashMap<String, Any?>())
    constructor(raw: String) : this(parseJsonObject(raw))
    constructor(other: JsonObject) : this(LinkedHashMap<String, Any?>().apply { for ((k, v) in other) put(k, fromJsonElement(v)) })

    fun put(name: String, value: Any?): JObj {
        if (value == null) map.remove(name) else map[name] = normalizeJsonValue(value)
        return this
    }

    fun optJObj(name: String): JObj? = map[name] as? JObj
    fun optJArr(name: String): JArr? = map[name] as? JArr
    fun optString(name: String, fallback: String = ""): String = jsonStringOf(map[name], fallback)
    fun opt(name: String): Any? = map[name]
    fun optInt(name: String, fallback: Int = 0): Int = jsonIntOf(map[name], fallback)
    fun optLong(name: String, fallback: Long = 0L): Long = jsonLongOf(map[name], fallback)
    fun optDouble(name: String, fallback: Double = Double.NaN): Double = jsonDoubleOf(map[name], fallback)
    fun optBoolean(name: String, fallback: Boolean = false): Boolean = jsonBoolOf(map[name], fallback)
    fun has(name: String): Boolean = map.containsKey(name)
    fun keys(): Iterator<String> = map.keys.iterator()
    fun length(): Int = map.size

    fun toJson(): JsonObject = JsonObject(map.mapValues { (_, v) -> toJsonElement(v) })
    override fun toString(): String = toJson().toString()
}

internal class JArr private constructor(
    private val list: MutableList<Any?>,
    @Suppress("UNUSED_PARAMETER") marker: Unit,
) {
    constructor() : this(ArrayList(), Unit)
    constructor(items: Collection<*>) : this(items.mapTo(ArrayList<Any?>()) { normalizeJsonValue(it) }, Unit)
    constructor(raw: String) : this(parseJsonArray(raw), Unit)
    constructor(other: JsonArray) : this(other.mapTo(ArrayList<Any?>()) { fromJsonElement(it) }, Unit)

    fun put(value: Any?): JArr {
        list.add(normalizeJsonValue(value))
        return this
    }

    fun length(): Int = list.size
    fun optJObj(index: Int): JObj? = list.getOrNull(index) as? JObj
    fun optJArr(index: Int): JArr? = list.getOrNull(index) as? JArr
    fun optString(index: Int, fallback: String = ""): String = jsonStringOf(list.getOrNull(index), fallback)
    fun optInt(index: Int, fallback: Int = 0): Int = jsonIntOf(list.getOrNull(index), fallback)
    fun optLong(index: Int, fallback: Long = 0L): Long = jsonLongOf(list.getOrNull(index), fallback)
    fun optDouble(index: Int, fallback: Double = Double.NaN): Double = jsonDoubleOf(list.getOrNull(index), fallback)
    fun optBoolean(index: Int, fallback: Boolean = false): Boolean = jsonBoolOf(list.getOrNull(index), fallback)

    fun toJson(): JsonArray = JsonArray(list.map { toJsonElement(it) })
    override fun toString(): String = toJson().toString()
}
