package com.nuvio.app.features.sports

import com.nuvio.app.features.iptv.EpgProgram
import com.nuvio.app.features.iptv.LiveChannel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * What most people come to the Sports page for, each with its own button. These leagues show by
 * themselves; every other one only for whoever switches it on.
 */
internal enum class SportsTab(val key: String, val icon: String, val sport: String, val ids: List<String>) {
    FOOTBALL("tab_football", "⚽", "Soccer", listOf("4331", "4328", "4335", "4332", "4334")),
    EUROPE("tab_europe", "🏆", "Soccer", listOf("4480", "4481", "soccer/uefa.europa.conf")),
    NFL("tab_nfl", "🏈", "American Football", listOf("4391")),
    NBA("tab_nba", "🏀", "Basketball", listOf("4387"));

    /** Its leagues in your own order; one you never moved keeps its place at the end. */
    fun order(top: List<String>): List<String> = top.filter { it in ids }.distinct().let { own -> own + (ids - own.toSet()) }

    companion object {
        /** The tab a pick stands for, when it is one. */
        fun of(pick: String?): SportsTab? = entries.firstOrNull { it.key == pick }
    }
}

/** Which leagues show, and in which order. [changes] holds a well known one taken off by its id, and another one switched on as "+id". */
internal object SportsLeagueChoice {
    private val core: Set<String> = SportsTab.entries.flatMap { it.ids }.toSet()

    fun shown(id: String, changes: Set<String>): Boolean = if (id in core) id !in changes else "+$id" in changes

    fun set(id: String, on: Boolean, changes: Set<String>): Set<String> = when {
        id in core -> if (on) changes - id else changes + id
        on -> changes + "+$id"
        else -> changes - "+$id"
    }

    fun leagues(changes: Set<String>): List<CuratedLeague> = SportsCatalog.leagues.filter { shown(it.id, changes) }

    /** The well known leagues first, in your own order, then the catalogue's. */
    fun ordered(top: List<String>): List<CuratedLeague> {
        val first = SportsTab.entries.flatMap { it.order(top) }
        return first.mapNotNull(SportsCatalog::league) + SportsCatalog.leagues.filter { it.id !in core }
    }

    /** Where a league stands; a conference comes right before the games it shows. */
    fun places(top: List<String>): (String?) -> Int {
        val rank = ordered(top).withIndex().associate { (i, league) -> league.id to i * 2 + 1 }
        return { id -> SportsConference.leaguesOf(id)?.minOf { (rank[it] ?: 9_999) - 1 } ?: rank[id] ?: 9_999 }
    }
}

/**
 * The match day conference: one channel that goes to whichever of the day's games something is
 * happening in. An event of its own, so nobody has to know which channel has it. Found in the TV
 * guide, by the word German guides use for it.
 */
internal object SportsConference {
    /** Fewer games at the same time are no conference, only a repeat or a talk about one. */
    private const val LEAST_GAMES = 2
    private const val EARLY_MS = 45 * 60_000L
    private const val PREFIX = "guide/konferenz-"

    private class Kind(val id: String, val name: String, val leagues: Set<String>, vararg val words: String)

    /** In this order: "2. Bundesliga" also has the word Bundesliga in it. */
    private val kinds = listOf(
        Kind("cl", "Champions-League-Konferenz", setOf("4480"), "champions league"),
        Kind("el", "Europa-League-Konferenz", setOf("4481", "soccer/uefa.europa.conf"), "europa league", "conference league"),
        Kind("other", "", emptySet(), "2 bundesliga", "zweite bundesliga", "zweitliga", "dfb pokal", "handball"),
        Kind("bl1", "Bundesliga-Konferenz", setOf("4331"), "bundesliga"),
        Kind("pl", "Premier-League-Konferenz", setOf("4328"), "premier league"),
    )

    fun leaguesOf(leagueId: String?): Set<String>? =
        leagueId?.takeIf { it.startsWith(PREFIX) }?.let { id -> kinds.firstOrNull { PREFIX + it.id == id }?.leagues }?.ifEmpty { null }

    private val notPlain = Regex("[^\\p{L}\\p{N}]+")

    private fun kindOf(program: EpgProgram): Kind? {
        if (!program.title.contains("konferenz", ignoreCase = true)) return null
        fun plain(text: String) = " " + text.lowercase().replace(notPlain, " ").trim() + " "
        val title = plain(program.title)
        if (" konferenz " !in title && " konferenzschaltung " !in title) return null
        val about = plain(program.description.orEmpty())
        val kind = kinds.firstOrNull { k -> k.words.any { " $it " in title } } ?: kinds.firstOrNull { k -> k.words.any { " $it " in about } }
        return kind?.takeIf { it.leagues.isNotEmpty() }
    }

    /** The conferences that go with [games], each once however many channels have it. */
    fun events(games: List<SportsEvent>, programs: Map<String, List<EpgProgram>>, now: Long = System.currentTimeMillis()): List<SportsEvent> {
        val starts = games.mapNotNull { game -> game.startEpochMs?.let { game.leagueId to it } }
        if (starts.size < LEAST_GAMES) return emptyList()
        val from = starts.minOf { it.second } - 6 * 3_600_000L
        val to = starts.maxOf { it.second } + EARLY_MS
        val found = LinkedHashMap<String, SportsEvent>()
        for (list in programs.values) for (program in list) {
            if (program.startMs !in from..to) continue
            val kind = kindOf(program) ?: continue
            val inIt = starts.count { (league, start) -> league in kind.leagues && start in program.startMs - EARLY_MS until program.stopMs }
            if (inIt < LEAST_GAMES) continue
            val id = PREFIX + kind.id
            // The same one on another channel can start a little earlier or later.
            if (found.values.any { it.leagueId == id && kotlin.math.abs((it.startEpochMs ?: 0L) - program.startMs) < 90 * 60_000L }) continue
            val key = "$id-${program.startMs}"
            found[key] = SportsEvent(
                id = key, leagueId = id, leagueName = kind.name, sport = "Soccer", title = "${kind.name} · $inIt × LIVE",
                timestamp = Instant.ofEpochMilli(program.startMs).toString(),
                state = if (now < program.startMs) "pre" else if (now < program.stopMs) "in" else "post",
            )
        }
        return found.values.toList()
    }

    /** The channels that have [event] in their guide; null when it is no conference. */
    fun channels(event: SportsEvent, channels: List<LiveChannel>, programs: Map<String, List<EpgProgram>>): List<LiveChannel>? {
        val leagues = leaguesOf(event.leagueId) ?: return null
        val start = event.startEpochMs ?: return emptyList()
        return channels.filter { channel ->
            programs[channel.key].orEmpty().any { kotlin.math.abs(it.startMs - start) < 90 * 60_000L && kindOf(it)?.leagues == leagues }
        }
    }
}

/** Your clubs' own buttons. Which ones is up to each profile. */
internal object SportsClubs {
    /** As many as fit into the row. */
    const val SHOWN = 4
    private const val PREFIX = "club_"

    fun pick(club: PinnedTeam): String = PREFIX + club.id

    fun of(pick: String?, clubs: List<PinnedTeam>): PinnedTeam? = clubs.firstOrNull { pick(it) == pick }
}

/** The games behind one button on one day. */
internal class SportsPick(
    val games: List<SportsEvent>,
    val leagues: List<CuratedLeague> = emptyList(),
    /** How many games each league has this day. */
    val counts: Map<String, Int> = emptyMap(),
) {
    companion object {
        fun of(events: List<SportsEvent>, pick: String?, league: String?, changes: Set<String>, top: List<String>): SportsPick {
            val tab = SportsTab.of(pick) ?: return SportsPick(events.filter { pick == null || it.sport == pick })
            val known = SportsTab.entries.flatMap { it.ids }
            val leagues = SportsLeagueChoice.ordered(top).filter {
                SportsLeagueChoice.shown(it.id, changes) && (it.id in tab.ids || (tab != SportsTab.EUROPE && it.sport == tab.sport && it.id !in known))
            }
            val wanted = league?.takeIf { id -> leagues.any { it.id == id } }?.let(::setOf) ?: leagues.mapTo(HashSet()) { it.id }
            val games = events.filter { it.leagueId in wanted || SportsConference.leaguesOf(it.leagueId)?.any(wanted::contains) == true }
            return SportsPick(games, leagues, events.mapNotNull { it.leagueId }.groupingBy { it }.eachCount())
        }
    }
}

internal fun SportsEvent.day(zone: ZoneId = ZoneId.systemDefault()): LocalDate? = startEpochMs?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
