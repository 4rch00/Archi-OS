package com.nuvio.tv.core.curio.engine

import com.nuvio.tv.core.curio.contract.CurioRating
import java.io.File
import kotlin.math.exp
import kotlin.random.Random

/** The fixed "now" every test runs at, so decay and freshness never depend on the day the test runs. */
const val TEST_NOW = 1_800_000_000_000L // 2027-01-15
const val TEST_DAY = 86_400_000L

/**
 * A made-up catalogue of 700 titles in ten kinds, with TMDB-shaped facts, so the engine can be run end to end
 * with no network. It is deterministic: the same titles every run. The kinds are what the six test profiles
 * are built from, so what "plausible" means is known in advance.
 */
object CurioTestData {
    class Archetype(
        val name: String,
        val genres: List<List<Int>>,
        val keywords: List<String>,
        val language: String = "en",
        val series: Double = 0.3,
        val cert: String = "R",
        val tvCert: String = "TV-MA",
        val votesLog: ClosedFloatingPointRange<Double> = 4.5..11.0,
    )

    private val generic = listOf("based on novel or book", "independent film", "sequel", "woman director")

    val archetypes = listOf(
        Archetype("scifi", listOf(listOf(878, 12), listOf(878, 53), listOf(878, 18)), listOf("time travel", "dystopia", "artificial intelligence", "space", "alien", "simulation", "parallel universe", "post-apocalyptic", "twist ending", "consciousness"), cert = "PG-13"),
        Archetype("romcom", listOf(listOf(35, 10749)), listOf("wedding", "friendship", "love triangle", "romantic comedy", "small town", "first love"), cert = "PG-13", tvCert = "TV-14"),
        Archetype("horror", listOf(listOf(27, 53), listOf(27, 9648), listOf(27)), listOf("haunted house", "ghost", "slasher", "demon", "found footage", "monster", "gore", "supernatural")),
        Archetype("family", listOf(listOf(16, 10751, 35), listOf(16, 10751, 12), listOf(10751, 12)), listOf("friendship", "talking animal", "family", "kids", "adventure", "christmas"), cert = "PG", tvCert = "TV-Y7"),
        Archetype("drama", listOf(listOf(18, 36), listOf(18, 80), listOf(18, 10752), listOf(18, 10749)), listOf("grief", "redemption", "based on true story", "family relationships", "corruption", "forgiveness", "father son relationship"), cert = "R"),
        Archetype("crime", listOf(listOf(80, 53), listOf(80, 9648), listOf(80, 18)), listOf("heist", "serial killer", "conspiracy", "investigation", "murder", "twist ending", "gangster", "cartel", "organized crime")),
        Archetype("comedy", listOf(listOf(35), listOf(35, 18), listOf(35, 12)), listOf("satire", "parody", "buddy comedy", "workplace comedy", "slapstick", "sitcom"), cert = "PG-13", tvCert = "TV-14"),
        Archetype("intl", listOf(listOf(18), listOf(53), listOf(35, 18)), listOf("family relationships", "corruption", "friendship", "dream", "satire"), language = "fr", votesLog = 4.0..9.0),
        Archetype("doc", listOf(listOf(99)), listOf("nature", "history", "true crime"), cert = "PG", tvCert = "TV-PG", series = 0.4),
        Archetype("anime", listOf(listOf(16, 14), listOf(16, 878), listOf(16, 18)), listOf("friendship", "coming of age", "magic", "dream"), language = "ja", series = 0.8, cert = "PG-13", tvCert = "TV-14"),
    )

    const val PER_ARCHETYPE = 70

    val catalog: List<TitleFacts> by lazy { build() }

    fun of(name: String): List<TitleFacts> = catalog.filter { byName[it.key] == name }

    private val byName = HashMap<String, String>()
    val keywordIds = HashMap<String, Int>()

    private fun keywordId(name: String) = keywordIds.getOrPut(name) { 100 + keywordIds.size }

    private fun build(): List<TitleFacts> {
        val rnd = Random(7)
        val out = ArrayList<TitleFacts>()
        var n = 0
        archetypes.forEachIndexed { ai, a ->
            val directors = (0 until 10).map { FactPerson(1000 + ai * 10 + it, "Director ${ai}_$it") }
            val cast = (0 until 40).map { FactPerson(2000 + ai * 40 + it, "Actor ${ai}_$it") }
            repeat(PER_ARCHETYPE) { i ->
                n++
                val tmdb = 5000 + n
                val series = rnd.nextDouble() < a.series
                val kind = if (series) TitleKind.Series else TitleKind.Movie
                val genres = a.genres[rnd.nextInt(a.genres.size)]
                val kws = (a.keywords.shuffled(rnd).take(3 + rnd.nextInt(3)) + generic[rnd.nextInt(generic.size)])
                val rating = (6.9 + rnd.nextDouble(-1.6, 1.8)).coerceIn(4.5, 9.2).toFloat()
                val votes = exp(rnd.nextDouble(a.votesLog.start, a.votesLog.endInclusive)).toInt()
                val year = 1975 + rnd.nextInt(51)
                val imdb = "tt%07d".format(1_000_000 + n)
                val ref = TitleRef(kind, imdb, tmdb)
                val facts = TitleFacts(
                    key = ref.key, kind = kind, tmdbId = tmdb, imdbId = imdb,
                    name = "${a.name.replaceFirstChar { it.uppercase() }} $i",
                    year = year,
                    genres = Genres.normalize(genres),
                    keywordIds = kws.map(::keywordId), keywordNames = kws,
                    directors = listOf(directors[rnd.nextInt(directors.size)]),
                    writers = emptyList(),
                    cast = cast.shuffled(rnd).take(5),
                    originalLanguage = if (a.language == "fr") listOf("fr", "ko", "es", "fr").random(rnd) else a.language,
                    countries = emptyList(),
                    runtimeMinutes = if (series) 25 + rnd.nextInt(36) else 80 + rnd.nextInt(91),
                    voteAverage = rating, voteCount = votes, popularity = (votes / 100f),
                    certification = if (series) a.tvCert else a.cert,
                    collectionId = if (!series && rnd.nextInt(10) == 0) ai * 100 + (n % 6) else null,
                    poster = "/p$tmdb.jpg", backdrop = "/b$tmdb.jpg",
                    overview = "A ${a.name} title.",
                    partial = false, fetchedAtMs = TEST_NOW,
                )
                byName[facts.key] = a.name
                out += facts
            }
        }
        return out
    }

    // ── Profiles ─────────────────────────────────────────────────────────────────────────────────────

    class Profile(val name: String, val watched: List<RawWatched>, val ratings: List<RawRating>)

    private fun watchedOf(titles: List<TitleFacts>, startDaysAgo: Int = 40, stepDays: Int = 5) =
        titles.mapIndexed { i, f ->
            RawWatched(
                kind = f.kind, id = f.imdbId!!, progress = 1f,
                episodes = if (f.kind == TitleKind.Series) 8 else 0,
                lastWatchedMs = TEST_NOW - (startDaysAgo + i * stepDays) * TEST_DAY,
            )
        }

    private fun rated(titles: List<TitleFacts>, rating: CurioRating, daysAgo: Int = 20) =
        titles.map { RawRating(it.key, rating, TEST_NOW - daysAgo * TEST_DAY) }

    fun profiles(): List<Profile> {
        val scifi = of("scifi"); val romcom = of("romcom"); val horror = of("horror"); val family = of("family")
        val drama = of("drama"); val crime = of("crime"); val comedy = of("comedy"); val intl = of("intl")
        return listOf(
            Profile("sci-fi fan", watchedOf(scifi.take(50)), rated(romcom.take(2), CurioRating.Liked) + rated(scifi.take(3), CurioRating.Loved)),
            Profile("rom-com and comedy", watchedOf(romcom.take(25) + comedy.take(25)), rated(romcom.take(3), CurioRating.Loved)),
            Profile("horror", watchedOf(horror.take(40)), rated(horror.take(2), CurioRating.Loved)),
            Profile("family", watchedOf(family.take(30) + comedy.take(5)), rated(family.take(4), CurioRating.Loved)),
            Profile("prestige and international", watchedOf(drama.take(25) + intl.take(20) + crime.take(10)), rated(drama.take(3), CurioRating.Loved)),
            Profile("new user", watchedOf(listOf(scifi[0], comedy[0])), emptyList()),
        )
    }

    fun moodRules(): String = File("src/main/assets/curio_moods.json").readText()
}

/** TMDB from the made-up catalogue, with a count of the calls made. */
class FakeTmdb(private val catalog: List<TitleFacts>) : TmdbGateway {
    var calls = 0
        private set

    private fun partial(f: TitleFacts) = PartialTitle(
        f.tmdbId, f.kind, f.name, f.year, f.genres, f.voteAverage, f.voteCount, f.popularity,
        f.originalLanguage, f.poster, f.backdrop, f.overview, f.adult,
    )

    override suspend fun full(kind: TitleKind, tmdbId: Int): TitleFacts? {
        calls++
        return catalog.firstOrNull { it.tmdbId == tmdbId && it.kind == kind }
    }

    override suspend fun recommendations(kind: TitleKind, tmdbId: Int): List<PartialTitle> {
        calls++
        val seed = catalog.firstOrNull { it.tmdbId == tmdbId && it.kind == kind } ?: return emptyList()
        return catalog.filter { it.tmdbId != seed.tmdbId }
            .map { it to it.keywordIds.count { id -> id in seed.keywordIds } + it.genres.count { g -> g in seed.genres } * 2 }
            .filter { it.second >= 4 }.sortedByDescending { it.second }.take(20).map { partial(it.first) }
    }

    override suspend fun discover(kind: TitleKind, query: DiscoverQuery): List<PartialTitle> {
        calls++
        val rows = catalog.filter { f ->
            f.kind == kind &&
                (query.genres.isEmpty() || (if (query.allGenres) query.genres.all { it in f.genres } else query.genres.any { it in f.genres })) &&
                (query.keywords.isEmpty() || query.keywords.any { it in f.keywordIds }) &&
                (query.people.isEmpty() || f.directors.any { it.id in query.people } || f.cast.any { it.id in query.people }) &&
                (query.language == null || f.originalLanguage == query.language) &&
                (query.fromDate == null || (f.year ?: 0) >= query.fromDate.take(4).toInt()) &&
                (query.toDate == null || (f.year ?: 9999) <= query.toDate.take(4).toInt()) &&
                (query.minVotes == null || f.voteCount >= query.minVotes) &&
                (query.minRating == null || f.voteAverage >= query.minRating) &&
                query.withoutGenres.none { it in f.genres }
        }
        val sorted = if (query.sortBy.startsWith("popularity")) rows.sortedByDescending { it.popularity } else rows.sortedByDescending { it.voteAverage }
        return sorted.drop((query.page - 1) * 20).take(20).map(::partial)
    }

    override suspend fun trending(kind: TitleKind): List<PartialTitle> {
        calls++
        return catalog.filter { it.kind == kind && (it.year ?: 0) >= 2020 }.sortedByDescending { it.popularity }.take(20).map(::partial)
    }

    override suspend fun keywordId(name: String): Int? {
        calls++
        return CurioTestData.keywordIds[name]
    }
}

class TestIdLookup(catalog: List<TitleFacts>) : IdLookup {
    private val toTmdb = catalog.associate { (it.kind to it.imdbId!!) to it.tmdbId }
    private val toImdb = catalog.associate { (it.kind to it.tmdbId) to it.imdbId!! }
    override suspend fun imdbToTmdb(imdb: String, kind: TitleKind): Int? = toTmdb[kind to imdb]
    override suspend fun tmdbToImdb(tmdb: Int, kind: TitleKind): String? = toImdb[kind to tmdb]
}

/** Everything a build needs, wired to the made-up catalogue. */
class CurioRig(val catalog: List<TitleFacts> = CurioTestData.catalog) {
    val tmdb = FakeTmdb(catalog)
    val facts = TitleFactsStore(null) { TEST_NOW }
    val resolver = TitleIdResolver(TestIdLookup(catalog), null)
    val cache = SearchCache(null) { TEST_NOW }
    val tagger = MoodTagger.parse(CurioTestData.moodRules())
    val search = CandidateSearch(tmdb, cache, null, tagger.rules) { TEST_NOW }
    val builder = CurioBuilder(tmdb, facts, resolver, search, tagger, { TEST_NOW })

    suspend fun build(profile: CurioTestData.Profile, impressions: ImpressionCounts = ImpressionCounts()): BuildResult =
        builder.build(1, BuildInputs(profile.watched, profile.ratings, impressions))
}
