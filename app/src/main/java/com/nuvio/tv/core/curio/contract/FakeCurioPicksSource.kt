package com.nuvio.tv.core.curio.contract

import com.nuvio.tv.core.curio.contract.CurioMoodId
import com.nuvio.tv.core.curio.contract.CurioMoodId as M
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * A stand-in for the engine, built from the same titles, reasons and moods as the Curio mockup
 * (`interface-mockups-v2/curio-new/data.js`). It has no artwork, so the page draws its own placeholder.
 *
 * Behavior the interface needs to be tested against:
 * - picks arrive after a short delay ([firstLoadDelayMs]), as a first load would
 * - [rate] with NotForMe removes the title from every shelf, and Cleared brings it back
 * - [requestRebuild] runs a build of [buildMs], which can fail ([failNextBuild])
 * - [coldStart] and [emptyShelves] can be switched on to see those states
 */
class FakeCurioPicksSource(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val firstLoadDelayMs: Long = 700L,
    private val buildMs: Long = 1_200L,
    startWithPicks: Boolean = true,
    coldStart: Boolean = false,
    emptyShelves: Boolean = false,
    private val rollDelayMs: Long = 150L,
    private val random: kotlin.random.Random = kotlin.random.Random.Default,
) : CurioPicksSource {

    private val baseState = MutableStateFlow<Triple<Boolean, Boolean, Long>?>(null)
    private val hidden = MutableStateFlow<Set<String>>(emptySet())
    private val ratings = MutableStateFlow<Map<String, CurioRating>>(emptyMap())
    private val build = MutableStateFlow(CurioBuildState.Idle)
    private var failNext = false
    private var cold = coldStart
    private var empty = emptyShelves

    /** Keys passed to [reportShown] and [reportOpened], for tests. */
    val shownKeys = mutableListOf<String>()
    val openedKeys = mutableListOf<String>()

    init {
        if (startWithPicks) scope.launch {
            delay(firstLoadDelayMs)
            baseState.value = Triple(cold, empty, System.currentTimeMillis())
        }
    }

    fun setColdStart(on: Boolean) { cold = on; republish() }
    fun setEmptyShelves(on: Boolean) { empty = on; republish() }
    fun failNextBuild() { failNext = true }

    private fun republish() {
        if (baseState.value != null) baseState.value = Triple(cold, empty, System.currentTimeMillis())
    }

    override val picks: Flow<CurioPicks?> = combine(baseState, hidden) { base, gone ->
        base?.let { (coldStart, emptyShelves, builtAt) ->
            CurioPicks(
                profileId = 0,
                builtAtMs = builtAt,
                coldStart = coldStart,
                shelves = FakeCurioData.shelves(coldStart, emptyShelves, gone),
            )
        }
    }

    override val buildState: Flow<CurioBuildState> = build.asStateFlow()

    override val taste: Flow<CurioTasteSummary?> = MutableStateFlow(FakeCurioData.taste).asStateFlow()

    override val health: Flow<CurioHealth?> = MutableStateFlow<CurioHealth?>(
        CurioHealth(shown = 420, opened = 96, played = 41, finished = 27, rated = 18, hidden = 6),
    ).asStateFlow()

    override fun ratingOf(key: String): Flow<CurioRating?> = ratings.map { it[key] }.distinctUntilChanged()

    override suspend fun rate(key: String, rating: CurioRating) {
        ratings.value = if (rating == CurioRating.Cleared) ratings.value - key else ratings.value + (key to rating)
        hidden.value = when (rating) {
            CurioRating.NotForMe -> hidden.value + key
            CurioRating.Cleared -> hidden.value - key
            else -> hidden.value
        }
    }

    override fun reportShown(keys: List<String>) { shownKeys += keys }

    override fun reportOpened(key: String) { openedKeys += key }

    override suspend fun roll(filter: CurioDiceFilter, exclude: Set<String>): CurioDiceResult {
        delay(rollDelayMs)
        val all = matching(filter)
        val open = all.filter { it.pick.key !in exclude }.shuffled(random)
        val loosen = if (all.size < 5) {
            listOf(
                "genre" to filter.copy(genre = null), "era" to filter.copy(era = null),
                "length" to filter.copy(length = null), "mood" to filter.copy(mood = null),
                "kind" to filter.copy(kind = null, anime = false),
            ).filter { (name, _) ->
                when (name) {
                    "genre" -> filter.genre != null
                    "era" -> filter.era != null
                    "length" -> filter.length != null
                    "mood" -> filter.mood != null
                    else -> filter.kind != null || filter.anime
                }
            }.map { (name, f) -> name to matching(f).size }.maxByOrNull { it.second }
                ?.takeIf { it.second > all.size }?.let { CurioDiceLoosen(it.first, it.second) }
        } else null
        return CurioDiceResult(
            pick = open.firstOrNull()?.pick,
            backups = open.drop(1).take(4).map { it.pick },
            matchCount = all.size,
            loosen = loosen,
        )
    }

    override fun diceMatches(filter: CurioDiceFilter): Int = matching(filter).size

    override fun diceSample(filter: CurioDiceFilter, limit: Int): List<CurioPick> = matching(filter).take(limit).map { it.pick }

    override fun diceGenres(): List<String> =
        FakeCurioData.diceTitles().flatMap { it.genres }.groupingBy { it }.eachCount()
            .entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).map { it.key }

    private fun matching(filter: CurioDiceFilter): List<FakeCurioData.DiceTitle> {
        val gone = hidden.value
        return FakeCurioData.diceTitles().filter { t ->
            t.pick.key !in gone &&
                (filter.genre == null || filter.genre in t.genres) &&
                (if (filter.anime) "Anime" in t.genres else filter.kind == null || filter.kind == t.pick.kind) &&
                (filter.mood == null || filter.mood == CurioMoodId.ForYou || filter.mood in t.moods) &&
                (filter.era == null || t.year in eraYears(filter.era)) &&
                (filter.length == null || t.minutes?.let { m ->
                    when (filter.length) {
                        CurioDiceLength.Under90 -> m < 90
                        CurioDiceLength.From90To120 -> m in 90..120
                        CurioDiceLength.Over120 -> m > 120
                    }
                } == true)
        }
    }

    private fun eraYears(era: CurioDiceEra): IntRange = when (era) {
        CurioDiceEra.Seventies -> 1970..1979
        CurioDiceEra.Eighties -> 1980..1989
        CurioDiceEra.Nineties -> 1990..1999
        CurioDiceEra.TwoThousands -> 2000..2009
        CurioDiceEra.TwentyTens -> 2010..2019
        CurioDiceEra.Recent -> 2021..2026
    }

    override fun requestRebuild() {
        if (build.value == CurioBuildState.Building) return
        build.value = CurioBuildState.Building
        scope.launch {
            delay(buildMs)
            if (failNext) {
                failNext = false
                build.value = CurioBuildState.Failed
            } else {
                republish()
                build.value = CurioBuildState.Idle
            }
        }
    }
}

/** A saved-settings stand-in. Everything is in memory. */
class FakeCurioSettingsSource(
    trakt: Boolean = true,
) : CurioSettingsSource {
    private val ask = MutableStateFlow(true)
    private val importOn = MutableStateFlow(false)
    private val exportOn = MutableStateFlow(false)
    private val connected = MutableStateFlow(trakt)
    private val mood = MutableStateFlow(CurioMoodId.ForYou)

    override val askAfterWatching: Flow<Boolean> = ask.asStateFlow()
    override val traktImport: Flow<Boolean> = importOn.asStateFlow()
    override val traktExport: Flow<Boolean> = exportOn.asStateFlow()
    override val traktConnected: Flow<Boolean> = connected.asStateFlow()
    override val lastMood: Flow<CurioMoodId> = mood.asStateFlow()
    private val trackersOn = MutableStateFlow(false)
    override val trackersExport: Flow<Boolean> = trackersOn.asStateFlow()
    override val otherTrackers: Flow<List<String>> = MutableStateFlow(listOf("Simkl")).asStateFlow()
    override suspend fun setTrackersExport(on: Boolean) { trackersOn.value = on }

    override suspend fun setAskAfterWatching(on: Boolean) { ask.value = on }
    override suspend fun setTraktImport(on: Boolean) { importOn.value = on }
    override suspend fun setTraktExport(on: Boolean) { exportOn.value = on }
    override suspend fun setLastMood(mood: CurioMoodId) { this.mood.value = mood }
}

/** The titles behind the fake shelves. Mirrors `data.js` in the mockup. */
internal object FakeCurioData {
    private class T(
        val id: String, val title: String, val year: Int, val series: Boolean, val len: Int, val cert: String,
        val genres: List<String>, val overview: String, val rating: Float, val moods: List<CurioMoodId>,
        val from: List<String>,
    )

    private fun m(vararg ids: CurioMoodId) = ids.toList()

    private val general = listOf(
        T("arrival", "Arrival", 2016, false, 116, "PG-13", listOf("Sci-Fi", "Drama"), "A linguist is brought in when twelve ships land, and learning their language changes how she sees time.", 7.9f, m(M.MindBending, M.Moving, M.HiddenGems), listOf("Interstellar", "Ex Machina")),
        T("br2049", "Blade Runner 2049", 2017, false, 164, "R", listOf("Sci-Fi", "Thriller"), "A new blade runner finds a buried secret that could tip what is left of society into chaos.", 8.0f, m(M.Gritty, M.Strange, M.MindBending), listOf("Dune: Part Two", "Ex Machina")),
        T("annihilation", "Annihilation", 2018, false, 115, "R", listOf("Sci-Fi", "Horror"), "A biologist leads a team into a sealed-off zone where nature no longer follows its own rules.", 6.8f, m(M.Strange, M.Scary, M.MindBending), listOf("Ex Machina")),
        T("gravity", "Gravity", 2013, false, 91, "PG-13", listOf("Sci-Fi", "Thriller"), "Two astronauts are left drifting in orbit after debris tears their shuttle apart.", 7.7f, m(M.Thriller, M.Quick), listOf("The Martian")),
        T("contact", "Contact", 1997, false, 150, "PG", listOf("Sci-Fi", "Drama"), "A radio astronomer picks up a signal from deep space that carries plans for a machine.", 7.5f, m(M.Moving, M.HiddenGems), listOf("Interstellar")),
        T("moon", "Moon", 2009, false, 97, "R", listOf("Sci-Fi", "Mystery"), "A lone technician near the end of a three-year shift on the Moon starts to doubt what he remembers.", 7.8f, m(M.Strange, M.MindBending, M.HiddenGems, M.Quick), listOf("Ex Machina")),
        T("sicario", "Sicario", 2015, false, 121, "R", listOf("Crime", "Thriller"), "An FBI agent joins a task force on the border and finds the rules she knows do not apply there.", 7.6f, m(M.Gritty, M.Thriller), listOf("John Wick", "The Batman")),
        T("parasite", "Parasite", 2019, false, 132, "R", listOf("Thriller", "Drama", "Comedy"), "A poor family talks its way into the lives of a rich one, and the plan starts to slip.", 8.5f, m(M.Thriller, M.International, M.Gritty), listOf("Succession")),
        T("amelie", "Amélie", 2001, false, 122, "R", listOf("Romance", "Comedy"), "A shy Paris waitress quietly sets out to improve the lives of the people around her.", 8.3f, m(M.Romantic, M.FeelGood, M.International, M.Strange, M.Cozy), listOf("The Bear")),
        T("sunrise", "Before Sunrise", 1995, false, 101, "R", listOf("Romance", "Drama"), "Two strangers on a train get off in Vienna and spend one night talking.", 8.1f, m(M.Romantic, M.Cozy, M.Moving), listOf("Succession")),
        T("paddington", "Paddington 2", 2017, false, 103, "PG", listOf("Family", "Comedy"), "A polite bear tries to find the perfect gift and ends up in prison for a theft he did not commit.", 7.8f, m(M.Family, M.FeelGood, M.Cozy, M.Funny), listOf("Knives Out")),
        T("coco", "Coco", 2017, false, 105, "PG", listOf("Animation", "Family"), "A boy who dreams of music crosses into the land of the dead to find his family's story.", 8.4f, m(M.Family, M.Moving, M.FeelGood), listOf("Interstellar")),
        T("budapest", "The Grand Budapest Hotel", 2014, false, 99, "R", listOf("Comedy", "Adventure"), "A famous concierge and his lobby boy are pulled into the theft of a painting and a family feud.", 8.1f, m(M.Funny, M.Strange, M.FeelGood, M.Quick), listOf("Knives Out")),
        T("getout", "Get Out", 2017, false, 104, "R", listOf("Horror", "Thriller"), "A visit to his girlfriend's family estate turns strange, then frightening.", 7.7f, m(M.Scary, M.Thriller), listOf("The Last of Us")),
        T("quiet", "A Quiet Place", 2018, false, 90, "PG-13", listOf("Horror", "Sci-Fi"), "A family lives in silence because the things that hunt them hunt by sound.", 7.5f, m(M.Scary, M.Thriller, M.Quick), listOf("Stranger Things")),
        T("whiplash", "Whiplash", 2014, false, 106, "R", listOf("Drama", "Music"), "A young drummer is pushed to the edge by a teacher who accepts nothing less than perfect.", 8.5f, m(M.Gritty, M.Moving, M.Thriller), listOf("Succession")),
        T("her", "Her", 2013, false, 126, "R", listOf("Romance", "Sci-Fi"), "A lonely writer falls for the voice of his new operating system.", 8.0f, m(M.Romantic, M.Moving, M.Strange), listOf("Ex Machina")),
        T("severance", "Severance", 2022, true, 2, "TV-MA", listOf("Sci-Fi", "Thriller"), "Office workers whose work and home memories are surgically split start asking what their company is doing.", 8.7f, m(M.MindBending, M.Strange, M.Thriller, M.HiddenGems), listOf("Fallout", "Ex Machina")),
        T("shogun", "Shōgun", 2024, true, 1, "TV-MA", listOf("Drama", "History"), "In 1600, an English pilot washes ashore in Japan and is drawn into a lord's fight for power.", 8.6f, m(M.Gritty, M.Moving, M.International), listOf("Chernobyl")),
        T("lasso", "Ted Lasso", 2020, true, 3, "TV-MA", listOf("Comedy", "Drama"), "An American football coach is hired to lead an English football club, with no idea how the game works.", 8.8f, m(M.FeelGood, M.Cozy, M.Funny), listOf("The Bear")),
        T("parks", "Parks and Recreation", 2009, true, 7, "TV-14", listOf("Comedy"), "A small-town parks department does its best, which is both better and worse than it sounds.", 8.6f, m(M.Funny, M.Cozy, M.FeelGood), listOf("The Bear")),
        T("dark", "Dark", 2017, true, 3, "TV-MA", listOf("Sci-Fi", "Mystery"), "Four families in a German town are tied together by a disappearance and by time itself.", 8.7f, m(M.MindBending, M.International, M.Strange, M.Thriller), listOf("Stranger Things", "Fallout")),
        T("squid", "Squid Game", 2021, true, 3, "TV-MA", listOf("Thriller", "Drama"), "People deep in debt accept an invitation to play children's games for a huge prize.", 8.0f, m(M.International, M.Thriller, M.Gritty), listOf("Succession")),
        T("fleabag", "Fleabag", 2016, true, 2, "TV-MA", listOf("Comedy", "Drama"), "A sharp, messy woman in London talks to us about her life while she falls apart.", 8.7f, m(M.Funny, M.Romantic, M.HiddenGems), listOf("The Bear")),
        T("hill", "The Haunting of Hill House", 2018, true, 1, "TV-MA", listOf("Horror", "Drama"), "Siblings carry the weight of one summer in a house that never let them go.", 8.6f, m(M.Scary, M.Moving), listOf("The Last of Us")),
        T("bluey", "Bluey", 2018, true, 3, "TV-Y", listOf("Animation", "Family"), "A puppy and her family turn everyday games into small adventures.", 8.7f, m(M.Family, M.Cozy, M.FeelGood, M.Funny), listOf("The Bear")),
        T("station", "Station Eleven", 2021, true, 1, "TV-MA", listOf("Sci-Fi", "Drama"), "Years after a pandemic, a travelling company of actors keeps the old world's art alive.", 7.9f, m(M.Moving, M.HiddenGems, M.Strange), listOf("The Last of Us")),
    )

    private val docs = listOf(
        T("ourplanet", "Our Planet", 2019, true, 1, "TV-PG", listOf("Documentary", "Nature"), "Eight episodes follow life across every habitat on Earth and what is changing it.", 9.0f, emptyList(), listOf("Chernobyl")),
        T("freesolo", "Free Solo", 2018, false, 100, "PG-13", listOf("Documentary", "Sport"), "A climber trains to scale a 3,000-foot wall with no ropes.", 8.1f, emptyList(), listOf("Interstellar")),
        T("cosmos", "Cosmos: A Spacetime Odyssey", 2014, true, 1, "TV-PG", listOf("Documentary", "Science"), "A guided tour of the universe, from atoms to the edge of the observable.", 9.3f, emptyList(), listOf("Interstellar", "The Martian")),
        T("jiro", "Jiro Dreams of Sushi", 2011, false, 81, "PG", listOf("Documentary", "Food"), "An 85-year-old sushi master keeps chasing a better piece of fish.", 7.9f, emptyList(), listOf("The Bear")),
        T("octopus", "My Octopus Teacher", 2020, false, 85, "PG", listOf("Documentary", "Nature"), "A diver spends a year getting to know a wild octopus in a kelp forest.", 8.1f, emptyList(), listOf("Our Planet")),
        T("planet2", "Planet Earth II", 2016, true, 1, "TV-PG", listOf("Documentary", "Nature"), "Islands, mountains, jungles, deserts, grasslands and cities, filmed closer than ever.", 9.5f, emptyList(), listOf("Our Planet")),
    )

    private val anime = listOf(
        T("bebop", "Cowboy Bebop", 1998, true, 1, "TV-MA", listOf("Anime", "Sci-Fi"), "Bounty hunters on a worn-out ship chase work, and their pasts, across the solar system.", 8.9f, emptyList(), listOf("Fallout")),
        T("frieren", "Frieren: Beyond Journey's End", 2023, true, 1, "TV-14", listOf("Anime", "Fantasy"), "After the hero's party saves the world, an elf mage learns what the years meant.", 9.3f, emptyList(), listOf("Interstellar")),
        T("mushishi", "Mushishi", 2005, true, 2, "TV-14", listOf("Anime", "Fantasy"), "A wanderer helps villages troubled by strange, life-like beings called mushi.", 8.7f, emptyList(), listOf("Chernobyl")),
        T("ghost", "Ghost in the Shell", 1995, false, 83, "R", listOf("Anime", "Sci-Fi"), "A cyborg agent hunts a hacker who can rewrite people's memories.", 8.0f, emptyList(), listOf("Ex Machina")),
        T("perfect", "Perfect Blue", 1997, false, 81, "R", listOf("Anime", "Thriller"), "A pop idol turned actress loses track of what is real.", 8.0f, emptyList(), listOf("Ex Machina")),
        T("spirited", "Spirited Away", 2001, false, 125, "PG", listOf("Anime", "Fantasy"), "A girl wanders into a spirit world and has to work to get her parents back.", 8.6f, emptyList(), listOf("Coco")),
    )

    val taste = CurioTasteSummary(
        genres = listOf(CurioTasteBar("Sci-Fi", 0.34f), CurioTasteBar("Drama", 0.26f), CurioTasteBar("Thriller", 0.16f), CurioTasteBar("Comedy", 0.12f), CurioTasteBar("Crime", 0.07f)),
        decades = listOf(CurioTasteBar("2010s", 0.48f), CurioTasteBar("2020s", 0.31f), CurioTasteBar("2000s", 0.13f), CurioTasteBar("1990s", 0.08f)),
        languages = listOf(CurioTasteBar("English", 0.86f), CurioTasteBar("Korean", 0.08f), CurioTasteBar("Japanese", 0.06f)),
        people = listOf("Denis Villeneuve" to null, "Christopher Nolan" to null, "Greta Gerwig" to null),
        lately = "Lately: slow-burn sci-fi",
    )

    private fun pick(t: T, index: Int, reasonIndex: Int): CurioPick {
        val key = (if (t.series) "series:" else "movie:") + "fake_" + t.id
        val discovery = index % 6 == 5
        val reason = when {
            discovery -> "Something different · ${"%.1f".format(t.rating)}"
            reasonIndex % 4 == 3 -> "Hidden gem · ${"%.1f".format(t.rating)}"
            else -> "Because you watched ${t.from.first()}"
        }
        val reasonKey = if (reason.startsWith("Because")) "movie:fake_" + t.from.first().lowercase().replace(" ", "") else null
        return CurioPick(
            key = key,
            metaId = "fake_" + t.id,
            metaType = if (t.series) "series" else "movie",
            kind = if (t.series) CurioTitleKind.Series else CurioTitleKind.Movie,
            title = t.title,
            year = t.year,
            poster = null,
            backdrop = null,
            logo = null,
            overview = t.overview,
            runtimeMinutes = if (t.series) null else t.len,
            genres = t.genres.take(3),
            rating = t.rating,
            certification = t.cert,
            reason = reason,
            reasonTitleKey = reasonKey,
            isDiscovery = discovery,
            scoreParts = listOf(
                CurioScorePart("Matches your taste", 0.82f - (index % 5) * 0.06f),
                CurioScorePart("Liked by people with your history", 0.55f + (index % 3) * 0.1f),
                CurioScorePart("Well rated", (t.rating / 10f)),
                CurioScorePart("Similar to something you rated lower", -0.18f),
            ),
            trailerHint = null,
        )
    }

    private fun interleave(list: List<T>, moodSeed: Int): List<CurioPick> {
        val films = list.filter { !it.series }.sortedBy { (it.id.hashCode() * 7 + moodSeed * 13).mod(101) }
        val series = list.filter { it.series }.sortedBy { (it.id.hashCode() * 7 + moodSeed * 13).mod(101) }
        val out = mutableListOf<T>()
        for (i in 0 until maxOf(films.size, series.size)) { films.getOrNull(i)?.let(out::add); series.getOrNull(i)?.let(out::add) }
        return out.mapIndexed { i, t -> pick(t, i, i + moodSeed) }
    }

    /** A title the dice can land on, with what the filters look at. */
    class DiceTitle(
        val pick: CurioPick,
        val year: Int,
        val minutes: Int?,
        val genres: List<String>,
        val moods: List<CurioMoodId>,
    )

    /** Every general title, films and series, as the dice sees them. */
    fun diceTitles(): List<DiceTitle> = general.mapIndexed { i, t ->
        DiceTitle(pick(t, i, i), t.year, if (t.series) null else t.len, t.genres, t.moods)
    }

    fun shelves(coldStart: Boolean, emptyShelves: Boolean, gone: Set<String>): List<CurioShelf> {
        val subtitle = if (coldStart) "Popular picks while Curio learns your taste" else null
        fun limit(picks: List<CurioPick>) = if (emptyShelves) emptyList() else picks.filter { it.key !in gone }
        val moods = CurioMoodId.entries.map { mood ->
            val pool = when (mood) {
                CurioMoodId.ForYou -> general
                CurioMoodId.Quick -> general.filter { !it.series && it.len <= 100 }
                else -> general.filter { mood in it.moods }
            }
            CurioShelf(CurioView.General, mood, limit(interleave(pool, mood.ordinal)), subtitle)
        }
        return moods + listOf(
            CurioShelf(CurioView.Documentary, null, limit(interleave(docs, 3)), subtitle),
            CurioShelf(CurioView.Anime, null, limit(interleave(anime, 5)), subtitle),
        )
    }
}
