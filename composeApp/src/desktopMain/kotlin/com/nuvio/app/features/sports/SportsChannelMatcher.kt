package com.nuvio.app.features.sports

import com.nuvio.app.features.iptv.EpgProgram
import com.nuvio.app.features.iptv.LiveChannel
import java.text.Normalizer
import java.util.Locale

/**
 * Finds the channels in the user's Live TV playlist that are likely to carry a
 * game, by team name, by league/network name and by the EPG programme that is
 * on now. Used by the Sports side panel so "Watching on" reflects the same
 * playlist Live TV uses.
 */
internal fun matchSportsChannels(
    event: SportsEvent,
    channels: List<LiveChannel>,
    programs: Map<String, List<EpgProgram>> = emptyMap(),
    now: Long = System.currentTimeMillis(),
    limit: Int = 4,
): List<LiveChannel> = findSportsChannels(event, channels, programs, now, limit).map { it.channel }

/** [sure]: it names both teams, or was chosen for this game by hand, so it may take over when another one hangs. */
internal class SportsFind(val channel: LiveChannel, val sure: Boolean)

/**
 * What may take over from [hanging] without asking: the same station from elsewhere, or a channel that
 * certainly shows this game. Anything else is left to whoever is watching.
 */
internal fun standInsFor(hanging: LiveChannel, finds: List<SportsFind>): List<LiveChannel> {
    val station = stationName(hanging.name)
    val language = SportsLanguage.of(hanging)
    val others = finds.filter { it.channel.key != hanging.key }
    val same = others.filter { stationName(it.channel.name) == station && SportsLanguage.of(it.channel) == language }
    val sure = others.filter { it.sure && it !in same }.sortedBy { if (SportsLanguage.of(it.channel) == language) 0 else 1 }
    return (same + sure).map { it.channel }
}

private val StationExtras = setOf("hd", "fhd", "uhd", "sd", "4k", "8k", "hevc", "h265", "h264", "raw", "backup", "vip", "low", "50fps", "60fps", "1080p", "720p", "2160p")

/** "DE: Sky Sport 1 FHD" and "Sky Sport 1 HD" are one station. */
private fun stationName(name: String): String = normalise(name.replace(Regex("""^\W*[A-Za-z]{2,5}\s*[|:\])▎┃•]"""), "")).split(' ').filter { it !in StationExtras }.joinToString(" ")

/** Words that belong to one sport alone; "football" is American only beside an American game. */
private val sportWords: Map<String, List<String>> = mapOf(
    "soccer" to listOf("soccer", "fussball", "futbol", "bundesliga", "premier league", "laliga", "la liga", "serie a", "ligue 1", "champions league", "europa league", "conference league", "dfb", "mls", "epl"),
    "basketball" to listOf("basketball", "nba", "wnba", "euroleague", "bbl", "ncaab", "ncaam", "ncaaw", "cbb", "hoops"),
    "american football" to listOf("nfl", "american football", "college football", "ncaaf", "cfb", "redzone", "super bowl"),
    "baseball" to listOf("baseball", "mlb", "softball"),
    "ice hockey" to listOf("nhl", "ice hockey", "hockey", "eishockey", "penny del", "khl"),
    "tennis" to listOf("tennis", "atp", "wta"),
    "golf" to listOf("golf", "pga"),
    "cricket" to listOf("cricket", "ipl"),
    "motorsport" to listOf("formula 1", "f1", "motogp", "nascar", "indycar"),
    "fighting" to listOf("ufc", "boxing", "mma", "boxen"),
    "wrestling" to listOf("wwe", "aew", "tna", "wrestling"),
    "rugby" to listOf("rugby"), "volleyball" to listOf("volleyball"), "handball" to listOf("handball"), "lacrosse" to listOf("lacrosse"), "darts" to listOf("darts"), "snooker" to listOf("snooker"),
)

/** The text names a sport, and it is another one than [sport]. */
internal fun isOtherSport(sport: String?, text: String): Boolean {
    val own = sport?.let(::normalise).orEmpty()
    if (own !in sportWords) return false
    val plain = normalise(text)
    fun names(which: String) = sportWords.getValue(which).any { " $plain ".contains(" $it ") }
    return !names(own) && !(own == "american football" && " $plain ".contains(" football ") && !names("soccer")) && sportWords.keys.any { it != own && names(it) }
}

internal fun findSportsChannels(
    event: SportsEvent,
    channels: List<LiveChannel>,
    programs: Map<String, List<EpgProgram>> = emptyMap(),
    now: Long = System.currentTimeMillis(),
    limit: Int = 4,
): List<SportsFind> {
    if (channels.isEmpty()) return emptyList()
    val blocked = channels.filter { SportsSettings.isBlocked(event.id, it.key) }.mapTo(HashSet()) { it.key }
    val pickedKey = SportsSettings.pickedChannel(event.id)
        ?: SportsSettings.teamChannel(event.homeTeamId)
        ?: SportsSettings.teamChannel(event.awayTeamId)
        ?: SportsSettings.leagueChannel(event.leagueId)
    val picked = pickedKey?.let { key -> channels.firstOrNull { it.key == key } }
    SportsConference.channels(event, channels, programs)?.let { found ->
        val open = found.filter { it.key !in blocked && it.key != picked?.key }.sortedBy { it.number }
        return (listOfNotNull(picked) + open).take(limit).map { SportsFind(it, sure = true) }
    }
    val teamTerms = listOfNotNull(event.homeTeam, event.awayTeam)
        .flatMap { teamTerms(it) }
        .distinct()
    val leagueTerms = leagueTerms(event.leagueName, event.sport)
    val homeTerms = event.homeTeam?.let(::teamTerms).orEmpty()
    val awayTerms = event.awayTeam?.let(::teamTerms).orEmpty()
    val leagueKey = event.leagueName?.let(::normalise).orEmpty()
    fun named(text: String, terms: List<String>) = terms.any { " $text ".contains(" $it ") }
    val preferredGroups = SportsSettings.preferredGroups().map { it.lowercase() }
    val regionTags = SportsChannelRegions.firstOrNull { it.first == SportsSettings.channelRegion() }?.second.orEmpty()
    val otherTags = SportsChannelRegions.flatMap { it.second }.toSet() - regionTags.toSet()

    val automatic = channels.asSequence().filterNot { it.key in blocked || it.key == picked?.key }.mapNotNull { channel ->
        val nameOnly = normalise(channel.name)
        // Michigan plays basketball as well: a channel for another sport is never the right one.
        if (isOtherSport(event.sport, channel.name)) return@mapNotNull null
        // The EPG only describes what is on now: only trust it for a live game.
        val onNow = if (event.isLive) programs[channel.key].orEmpty().filter { it.isLive(now) } else emptyList()
        if (onNow.isNotEmpty() && onNow.all { isOtherSport(event.sport, it.title) }) return@mapNotNull null
        val title = if (onNow.isEmpty()) "" else normalise(onNow.joinToString(" ") { it.title })
        val listing = if (onNow.isEmpty()) "" else normalise(onNow.joinToString(" ") { "${it.title} ${it.description.orEmpty()}" })
        // "Man City vs Everton" is a channel for one certain game: another one than Everton's today.
        val bothInName = named(nameOnly, homeTerms) && named(nameOnly, awayTerms)
        if (isOneGame(channel.name) && homeTerms.isNotEmpty() && awayTerms.isNotEmpty() && !bothInName) return@mapNotNull null
        val sports = showsSports(channel)
        val leagueOnNow = leagueTerms.any { title.hasTerm(it) }
        val teamInName = teamTerms.count { nameOnly.isWord(it) }
        val teamInTitle = teamTerms.count { title.isWord(it) }
        // "From Berlin to Paris" in a description is no game of Union Berlin.
        val bothInListing = named(listing, homeTerms) && named(listing, awayTerms) && (sports || leagueOnNow || teamInTitle > 0)
        // The guide says which game is on, and it is another one.
        if (!bothInListing && teamInTitle == 0 && !bothInName && onNow.any { isOtherGame(it.title) }) return@mapNotNull null
        var score = 0
        // Both teams together say more than any other sign.
        if (bothInName) score += 40
        if (bothInListing) score += 30
        // One name alone is often only a city: "TV Berlin", a film in Paris. It needs a sports channel or the competition.
        if (bothInName || sports) score += 3 * teamInName
        if (bothInListing || sports || leagueOnNow) score += 5 * teamInTitle
        leagueTerms.forEach { term ->
            // The league itself says more than a network that also shows other things.
            val league = if (term in leagueKey) 2 else 1
            // A group "Football" holds every kind of it, so the bare name of a sport only counts in the channel's own name.
            if (sports && (if (term in bareSports) nameOnly else normalise("${channel.name} ${channel.group}")).hasTerm(term)) score += league
            if (title.hasTerm(term)) score += league + 1
        }
        if (score == 0) return@mapNotNull null
        // Of two channels that both name a team, the German one is started.
        if ((named(nameOnly, homeTerms + awayTerms) || named(title, homeTerms + awayTerms)) &&
            SportsLanguage.of(channel) == SportsLanguage.GERMAN
        ) score += 25
        // Settings: preferred channel groups go to the top; the chosen region's
        // channels come before other regions'.
        if (preferredGroups.isNotEmpty() && preferredGroups.any { channel.group.lowercase().contains(it) }) score += 20
        if (regionTags.isNotEmpty()) {
            val tokens = normalise("${channel.name} ${channel.group}").split(' ').toSet()
            if (regionTags.any { it in tokens }) score += 6 else if (otherTags.any { it in tokens }) score -= 3
        }
        SportsFind(channel, sure = bothInName || bothInListing) to score
    }
        .sortedWith(compareByDescending<Pair<SportsFind, Int>> { it.second }.thenBy { it.first.channel.number })
        .map { it.first }
        .take(limit)
        .toList()
    return listOfNotNull(picked?.let { SportsFind(it, sure = true) }).plus(automatic).take(limit)
}

private val bareSports = setOf("basketball", "football", "baseball", "hockey", "fight", "wrestling", "cricket", "tennis", "golf", "formula")

/** Whole words only for short terms: "epl" is not in "replay". Longer ones may go on ("sky sport" in "sky sports"). */
internal fun String.hasTerm(term: String): Boolean =
    if (term.length <= 4) " $this ".contains(" $term ") else " $this".contains(" $term")

private val OneGame = Regex("""\S\s+(vs?\.?|@)\s+\S""", RegexOption.IGNORE_CASE)

/** Whether a channel's name is a pairing ("A vs B", "A v B", "A @ B"). */
internal fun isOneGame(name: String): Boolean = OneGame.containsMatchIn(name)

/** "Bayern gegen Dortmund", "Arsenal vs Chelsea", "Bundesliga: Köln - Mainz". */
private val Pairing = Regex("""\S\s+(vs?\.?|@|gegen)\s+\S|:\s*\S.*\S\s+[-–]\s+\S""", RegexOption.IGNORE_CASE)
private val AllGames = Regex("konferenz|alle spiele|alle tore|goal ?rush|red ?zone|multi", RegexOption.IGNORE_CASE)

private fun isOtherGame(title: String): Boolean = Pairing.containsMatchIn(title) && !AllGames.containsMatchIn(title)

private fun String.isWord(term: String): Boolean = " $this ".contains(" $term ")

private val sportsMarks = listOf(
    "sport", "deportes", "espn", "dazn", "bein", "golf", "nba", "nfl", "mlb", "nhl", "tsn", "ufc", "wwe", "aew", "fight", "boxing", "soccer", "football", "fussball",
    "bundesliga", "premier league", "laliga", "la liga", "serie a", "ligue 1", "champions league", "formula", "motogp", "racing", "tennis", "cricket", "rugby", "hockey", "arena", "live event", "ppv",
)

/** Its name or group says that it shows sports. */
internal fun showsSports(channel: LiveChannel): Boolean = normalise("${channel.name} ${channel.group}").let { text -> sportsMarks.any { it in text } }

/** In a competition's name these say nothing: "German Cup" is not on every channel of the group "Germany". */
private val leagueStopWords = setOf(
    "german", "germany", "english", "england", "spanish", "spain", "french", "france", "italian", "italy", "austrian", "austria", "swiss", "switzerland", "turkish", "turkey",
    "dutch", "netherlands", "portuguese", "portugal", "polish", "poland", "belgian", "belgium", "scottish", "scotland", "american", "united", "states", "mexican", "mexico",
    "brazilian", "brazil", "argentine", "argentina", "swedish", "sweden", "norwegian", "norway", "danish", "denmark", "greek", "greece", "saudi", "arabian", "japanese", "japan",
    "european", "europe", "world", "international", "national", "women", "womens", "league", "liga", "cup", "copa", "coupe", "division", "first", "second", "super", "premier",
    "championship", "championships", "tournament", "series", "association", "federation", "season", "regular", "friendly", "friendlies", "club", "clubs", "group", "stage", "major",
)

private val teamStopWords = setOf(
    "the", "fc", "afc", "cf", "ac", "sc", "bk", "if", "ik", "sk", "club",
    "women", "basketball", "football", "soccer", "team",
    "united", "city", "real", "sporting", "athletic", "athletico", "atletico",
    "state", "states", "national", "county", "town", "rovers", "wanderers",
    "albion", "forest", "hotspur", "park", "new",
)

/** What "Watch" should search for: a matching Live TV channel, else the team/league. */
internal fun bestSportsWatchQuery(
    event: SportsEvent,
    channels: List<LiveChannel>,
    programs: Map<String, List<EpgProgram>> = emptyMap(),
): String {
    val matched = matchSportsChannels(event, channels, programs, System.currentTimeMillis(), 1)
    return matched.firstOrNull()?.name
        ?: event.homeTeam
        ?: event.awayTeam
        ?: event.leagueName
        ?: event.title
}

private val ClubLetters = Regex("^(fc|afc|cf|sc|ac|ss|ssc|as|rc|cd|ca|sv|vfb|vfl|tsg|1 fc) | (fc|afc|cf|sc)$")

private fun teamTerms(name: String): List<String> {
    val norm = normalise(name)
    if (norm.isBlank()) return emptyList()
    val words = norm.split(' ').filter { it.length >= 3 && it !in teamStopWords }
    return buildList {
        if (norm.length >= 4) add(norm)
        words.forEach { add(it) }
        when (norm) {
            "united states" -> add("usa")
            "south korea" -> add("korea")
            "north korea" -> add("korea dpr")
            "ivory coast" -> add("cote d ivoire")
        }
        // "FC Cologne" is "Köln" in a German guide, "Austria" is "Österreich".
        germanTeamNames(norm, norm.replace(ClubLetters, "").trim()).forEach { add(normalise(it)) }
    }
}

private val leagueNetworkTerms: Map<String, List<String>> = mapOf(
    "english premier league" to listOf("premier league", "epl", "sky sports", "tnt sport"),
    "spanish la liga" to listOf("la liga", "laliga"),
    "italian serie a" to listOf("serie a"),
    "german bundesliga" to listOf("bundesliga"),
    "french ligue 1" to listOf("ligue 1"),
    "uefa champions league" to listOf("champions league"),
    "uefa europa league" to listOf("europa league"),
    "uefa conference league" to listOf("conference league"),
    "uefa nations league" to listOf("nations league"),
    "major league soccer" to listOf("mls", "major league soccer"),
    "national basketball association" to listOf("nba"),
    "nba" to listOf("nba"),
    "national football league" to listOf("nfl", "sunday ticket"),
    "nfl" to listOf("nfl", "sunday ticket"),
    "major league baseball" to listOf("mlb"),
    "mlb" to listOf("mlb"),
    "national hockey league" to listOf("nhl"),
    "nhl" to listOf("nhl"),
    "wwe" to listOf("wwe"),
    "aew" to listOf("aew"),
    "tna wrestling" to listOf("tna", "impact"),
    "boxing" to listOf("boxing", "dazn"),
    "ufc" to listOf("ufc"),
)

private fun leagueTerms(leagueName: String?, sport: String?): List<String> {
    val key = leagueName?.let(::normalise).orEmpty()
    val mapped = leagueNetworkTerms[key].orEmpty()
    if (mapped.isNotEmpty()) return mapped
    val words = key.split(' ').filter { it.length >= 4 && it !in leagueStopWords } + listOf(key).filter { ' ' in it }
    val sportKey = sport?.let(::normalise).orEmpty()
    val generic = when (sportKey) {
        "basketball" -> listOf("nba", "basketball")
        "american football" -> listOf("nfl", "football")
        "baseball" -> listOf("mlb", "baseball")
        "ice hockey" -> listOf("nhl", "hockey")
        "fighting" -> listOf("ufc", "fight")
        "wrestling" -> listOf("wrestling", "wwe", "aew", "tna")
        "cricket" -> listOf("cricket")
        "tennis" -> listOf("tennis")
        "golf" -> listOf("golf")
        "motorsport" -> listOf("f1", "formula")
        else -> emptyList()
    }
    return (mapped + words + generic).distinct()
}

private val Marks = Regex("\\p{M}+")
private val NotPlain = Regex("[^a-z0-9]+")

/** The same channel names and programmes are compared with every game, so each text is prepared once. */
private val prepared = java.util.concurrent.ConcurrentHashMap<String, String>()

private fun normalise(value: String): String {
    if (value.isEmpty()) return ""
    prepared[value]?.let { return it }
    val lower = value.lowercase(Locale.US)
    // Taking accents off is the slow part, and most names have none.
    val plain = if (lower.all { it.code < 128 }) lower else Normalizer.normalize(lower, Normalizer.Form.NFD).replace(Marks, "")
    val out = plain.replace(NotPlain, " ").trim()
    if (prepared.size > 150_000) prepared.clear()
    prepared[value] = out
    return out
}
