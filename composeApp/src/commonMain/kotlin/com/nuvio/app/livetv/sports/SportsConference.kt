package com.nuvio.app.livetv.sports

/**
 * The match day conference: one channel that goes to whichever of the day's games something is
 * happening in. It is an event of its own, so nobody has to know which channel has it. Found in the
 * TV guide only, by the word German guides use for it.
 */
internal object SportsConference {
    const val WORD = "Konferenz"
    /** Fewer games at the same time are no conference, only a repeat or a talk about one. */
    const val LEAST_GAMES = 2
    private const val EARLY_MS = 45 * 60_000L
    private const val USUAL_MS = 150 * 60_000L

    private class Kind(val league: League, vararg val words: String)

    private fun kind(id: String, name: String, color: Long, of: Set<String>, vararg words: String) = Kind(
        League(
            "guide/konferenz-$id", Sport.FOOTBALL, name, "KONF", kind = LeagueKind.EVENT, guideWords = listOf(WORD),
            minutes = 135, guideOnly = true, color = color, conferenceOf = of,
        ),
        *words,
    )

    /** In this order: "2. Bundesliga" also has the word Bundesliga in it. */
    private val kinds = listOf(
        kind("cl", "Champions-League-Konferenz", 0xFF0B1E5B, setOf("soccer/uefa.champions"), "champions league"),
        kind("el", "Europa-League-Konferenz", 0xFFF26522, setOf("soccer/uefa.europa", "soccer/uefa.europa.conf"), "europa league", "conference league"),
        kind("dfb", "DFB-Pokal-Konferenz", 0xFF1B5E20, setOf("soccer/ger.dfb_pokal"), "dfb pokal"),
        kind("bl2", "2.-Bundesliga-Konferenz", 0xFF8C1D18, setOf("soccer/ger.2"), "2 bundesliga", "zweite bundesliga", "zweitliga"),
        kind("bl1", "Bundesliga-Konferenz", 0xFFD20515, setOf("soccer/ger.1"), "bundesliga"),
        kind("pl", "Premier-League-Konferenz", 0xFF3D195B, setOf("soccer/eng.1"), "premier league"),
    )

    val leagues: List<League> = kinds.map { it.league }

    /** Which conference a show is, from its title and description cleaned up for matching; null when it is none. */
    fun of(title: String, description: String): League? {
        fun has(text: String, word: String) = " $word " in " $text "
        if (!has(title.trim(), WORD.lowercase()) && !has(title.trim(), "konferenzschaltung")) return null
        return kinds.firstOrNull { k -> k.words.any { has(title.trim(), it) } }?.league
            ?: kinds.firstOrNull { k -> k.words.any { has(description.trim(), it) } }?.league
    }

    fun isOne(ev: SportsEvent): Boolean = SportsCatalog.league(ev.leagueId)?.conferenceOf?.isNotEmpty() == true

    /** [ev] is a game of one of [leagueIds], or a conference that shows their games. */
    fun belongs(ev: SportsEvent, leagueIds: Collection<String>): Boolean =
        ev.leagueId in leagueIds || SportsCatalog.league(ev.leagueId)?.conferenceOf?.any { it in leagueIds } == true

    /** Conferences under their own name with the number of games in them; those without games are left out. */
    fun prepare(listings: List<SportsEvent>): List<SportsEvent> {
        if (listings.none(::isOne)) return listings
        return listings.mapNotNull { ev ->
            val league = SportsCatalog.league(ev.leagueId)?.takeIf { it.conferenceOf.isNotEmpty() } ?: return@mapNotNull ev
            val from = ev.startMs - EARLY_MS
            val to = ev.endMs ?: (ev.startMs + USUAL_MS)
            val games = listings.count { it.leagueId in league.conferenceOf && it.hasTime && it.startMs in from until to }
            if (games < LEAST_GAMES) null else ev.copy(title = league.name, subtitle = "$games × LIVE")
        }
    }
}
