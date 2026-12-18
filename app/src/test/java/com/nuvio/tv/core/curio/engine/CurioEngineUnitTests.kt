package com.nuvio.tv.core.curio.engine

import com.nuvio.tv.core.curio.contract.CurioDiceEra
import com.nuvio.tv.core.curio.contract.CurioDiceFilter
import com.nuvio.tv.core.curio.contract.CurioDiceLength
import com.nuvio.tv.core.curio.contract.CurioMoodId
import com.nuvio.tv.core.curio.contract.CurioRating
import com.nuvio.tv.core.curio.contract.CurioTitleKind
import kotlinx.coroutines.runBlocking
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** M1: one identity per title, and facts that survive a round trip. */
class TitleIdAndFactsTest {
    private val catalog = CurioTestData.catalog
    private val film = catalog.first { it.kind == TitleKind.Movie }

    @Test
    fun imdbTmdbAndAddonIdsOfOneFilmResolveToOneKey() = runBlocking {
        val resolver = TitleIdResolver(TestIdLookup(catalog))
        val a = resolver.resolve(TitleKind.Movie, film.imdbId!!)
        val b = resolver.resolve(TitleKind.Movie, "tmdb:${film.tmdbId}")
        val c = resolver.resolve(TitleKind.Movie, "  ${film.imdbId!!.uppercase()}  ")
        assertEquals(a?.key, b?.key)
        assertEquals(a?.key, c?.key)
        assertEquals(TitleKeys.imdbKey(TitleKind.Movie, film.imdbId!!), a?.key)
    }

    @Test
    fun anEpisodeIdIsTheShow() {
        assertEquals("tt1234567", TitleKeys.normalizeId("tt1234567:2:5"))
        assertEquals("tmdb:603", TitleKeys.normalizeId("tmdb:603:1:1"))
    }

    @Test
    fun aTitleWithNoImdbFallsBackToTmdbAndKeepsBothAliases() = runBlocking {
        val resolver = TitleIdResolver(object : IdLookup {
            override suspend fun imdbToTmdb(imdb: String, kind: TitleKind): Int? = null
            override suspend fun tmdbToImdb(tmdb: Int, kind: TitleKind): String? = null
        })
        val ref = resolver.resolve(TitleKind.Series, "tmdb:77")!!
        assertEquals("series:tmdb:77", ref.key)
        assertTrue("series:tmdb:77" in ref.aliases)
    }

    @Test
    fun aKitsuAnimeBecomesItsImdbTitleAndKeepsTheKitsuAlias() = runBlocking {
        var asked = 0
        val lookup = object : IdLookup {
            override suspend fun imdbToTmdb(imdb: String, kind: TitleKind): Int? = null
            override suspend fun tmdbToImdb(tmdb: Int, kind: TitleKind): String? = if (tmdb == 85937) "tt9335498" else null
            override suspend fun kitsuToIds(kitsuId: String, kind: TitleKind): KitsuIds? {
                asked++
                return if (kitsuId == "41370") KitsuIds(tmdb = 85937, imdb = null) else null
            }
        }
        val resolver = TitleIdResolver(lookup)
        val ref = resolver.resolve(TitleKind.Series, "kitsu:41370:1:3")!!
        assertEquals("series:tt9335498", ref.key)
        assertEquals(85937, ref.tmdb)
        assertTrue("series:kitsu:41370" in ref.aliases)
        assertEquals(ref.key, resolver.resolve(TitleKind.Series, "tt9335498")!!.key)
        resolver.resolve(TitleKind.Series, "kitsu:41370")
        assertEquals(1, asked)

        // A Kitsu title nobody can map stays Kitsu-only, and is not asked about again.
        val lost = resolver.resolve(TitleKind.Series, "kitsu:999")!!
        assertEquals("series:kitsu:999", lost.key)
        resolver.resolve(TitleKind.Series, "kitsu:999")
        assertEquals(2, asked)
    }

    @Test
    fun aTranslatedKitsuIdIsRememberedOnDisk() = runBlocking {
        val file = java.io.File.createTempFile("curio-alias", ".txt")
        try {
            val lookup = object : IdLookup {
                override suspend fun imdbToTmdb(imdb: String, kind: TitleKind): Int? = null
                override suspend fun tmdbToImdb(tmdb: Int, kind: TitleKind): String? = null
                override suspend fun kitsuToIds(kitsuId: String, kind: TitleKind) = KitsuIds(tmdb = 12, imdb = "tt0000012")
            }
            TitleIdResolver(lookup, file).also { it.resolve(TitleKind.Series, "kitsu:7"); it.flush() }
            val again = TitleIdResolver(object : IdLookup {
                override suspend fun imdbToTmdb(imdb: String, kind: TitleKind): Int? = null
                override suspend fun tmdbToImdb(tmdb: Int, kind: TitleKind): String? = null
            }, file)
            assertEquals("series:tt0000012", again.resolve(TitleKind.Series, "kitsu:7")!!.key)
        } finally {
            file.delete()
        }
    }

    @Test
    fun aFullRecordIsNeverReplacedByAPartialOne() {
        val store = TitleFactsStore(null) { TEST_NOW }
        store.put(film)
        store.put(film.copy(partial = true, voteCount = 1))
        assertEquals(film.voteCount, store.get(film.ref)!!.voteCount)
        assertFalse(store.get(film.ref)!!.partial)
    }

    @Test
    fun staleAndFailedEntriesRefreshOnSchedule() {
        var now = TEST_NOW
        val store = TitleFactsStore(null) { now }
        store.put(film.copy(fetchedAtMs = now))
        assertFalse(store.needsFull(film.ref))
        now += 91 * TEST_DAY
        assertTrue(store.needsFull(film.ref), "after 90 days")

        val other = catalog.first { it.tmdbId != film.tmdbId }
        assertTrue(store.needsFull(other.ref))
        store.markFailed(other.ref.key)
        assertFalse(store.needsFull(other.ref), "a failure is not retried at once")
        now += 13 * 3600 * 1000L
        assertTrue(store.needsFull(other.ref), "retried after 12 hours")
    }

    @Test
    fun factsRoundTripThroughDisk() {
        val dir = java.nio.file.Files.createTempDirectory("curio-facts").toFile()
        try {
            val a = TitleFactsStore(dir) { TEST_NOW }
            a.put(film)
            a.flush()
            val b = TitleFactsStore(dir) { TEST_NOW }
            val back = b.get(film.ref)
            assertNotNull(back)
            assertEquals(film.name, back.name)
            assertEquals(film.keywordIds, back.keywordIds)
            assertEquals(film.directors, back.directors)
        } finally {
            dir.deleteRecursively()
        }
    }
}

/** M2: what a profile likes. */
class TasteProfileTest {
    private val scifi = CurioTestData.of("scifi")
    private val romcom = CurioTestData.of("romcom")
    private val horror = CurioTestData.of("horror")
    private val store = TitleFactsStore(null) { TEST_NOW }.also { s -> CurioTestData.catalog.forEach(s::put) }

    private fun watched(f: TitleFacts, daysAgo: Int, progress: Float = 1f) =
        WatchedEntry(f.ref, progress, if (f.kind == TitleKind.Series) 8 else 0, TEST_NOW - daysAgo * TEST_DAY)

    private fun build(
        watched: List<WatchedEntry>,
        rated: List<RatedEntry> = emptyList(),
        abandoned: List<TitleRef> = emptyList(),
    ) = TasteProfile.build(TasteInputs(watched, rated, abandoned, nowMs = TEST_NOW)) { store.get(it) }

    @Test
    fun fiftySciFiWatchesAndTwoRomComLikesLeanSciFiButKeepRomance() {
        val p = build(
            scifi.take(50).mapIndexed { i, f -> watched(f, 30 + i) },
            romcom.take(2).map { RatedEntry(it.ref, CurioRating.Liked, TEST_NOW - 10 * TEST_DAY) },
        )
        assertEquals(Genres.SCIFI, p.topGenres.first())
        assertTrue(Genres.ROMANCE in p.topGenres.take(8), "romance is kept: ${p.topGenres}")
        assertFalse(p.coldStart)
    }

    @Test
    fun recentWatchingCountsMoreThanOldWatching() {
        val recent = build(listOf(watched(scifi[0], 3), watched(romcom[0], 700)))
        val sciFi = recent.longTerm.genres[Genres.SCIFI.toString()] ?: 0.0
        val rom = recent.longTerm.genres[Genres.ROMANCE.toString()] ?: 0.0
        assertTrue(sciFi > rom)
        // But age never erases a title: the decay has a floor.
        assertTrue(TasteProfile.decay(TEST_NOW, TEST_NOW - 5000 * TEST_DAY) >= CurioWeights.DECAY_FLOOR)
    }

    @Test
    fun abandonedTitlesPushTheirFeaturesDown() {
        val plain = build(scifi.take(6).mapIndexed { i, f -> watched(f, 30 + i) })
        val pushed = build(
            scifi.take(6).mapIndexed { i, f -> watched(f, 30 + i) },
            abandoned = horror.take(5).map { it.ref },
        )
        assertTrue(plain.negative.isEmpty)
        assertFalse(pushed.negative.isEmpty)
        assertTrue(pushed.negative.genres.containsKey(Genres.HORROR.toString()))
    }

    @Test
    fun aTraktOnlyWatchedFilmStillCounts() {
        // Trakt reports it watched with no time on this box: counted as watched some time ago, in full.
        val entry = WatchedEntry(scifi[0].ref, 1f, 0, TEST_NOW - CurioWeights.UNKNOWN_WATCH_AGE_DAYS * TEST_DAY)
        val p = build(listOf(entry))
        assertTrue(p.longTerm.genres.isNotEmpty())
        assertTrue(scifi[0].ref.key in p.excluded)
    }

    @Test
    fun aLovedTitleCountsMoreThanALikedOne() {
        val loved = build(emptyList(), listOf(RatedEntry(scifi[0].ref, CurioRating.Loved, TEST_NOW)))
        val liked = build(emptyList(), listOf(RatedEntry(scifi[0].ref, CurioRating.Liked, TEST_NOW)))
        assertTrue(loved.seeds.first().weight > liked.seeds.first().weight)
    }

    @Test
    fun fewerThanFiveTitlesIsAColdStart() {
        assertTrue(build(listOf(watched(scifi[0], 5), watched(romcom[0], 6))).coldStart)
        assertFalse(build(scifi.take(6).map { watched(it, 5) }).coldStart)
    }

    @Test
    fun notForMeNeverCountsAsLikedAndIsNeverSuggested() {
        val p = build(emptyList(), listOf(RatedEntry(horror[0].ref, CurioRating.NotForMe, TEST_NOW)))
        assertTrue(horror[0].ref.key in p.hidden)
        assertTrue(horror[0].ref.key in p.excluded)
        assertTrue(p.seeds.isEmpty())
    }
}

/** M4: moods. */
class MoodTaggerTest {
    private val tagger = MoodTagger.parse(CurioTestData.moodRules())

    @Test
    fun noTitleIsInMoreThanTwoMoods() {
        CurioTestData.catalog.forEach { f -> assertTrue(tagger.tag(f).size <= CurioWeights.MOODS_PER_TITLE, f.name) }
    }

    @Test
    fun feelGoodNeverHoldsAVetoedTitle() {
        val vetoGenres = setOf(Genres.HORROR, Genres.THRILLER, Genres.CRIME, Genres.WAR, Genres.MYSTERY)
        val vetoWords = listOf("dark comedy", "death", "revenge", "war", "murder", "suicide", "serial killer", "grief")
        CurioTestData.catalog.filter { tagger.score(CurioMoodId.FeelGood, it) >= CurioWeights.MOOD_ELIGIBLE }.forEach { f ->
            assertTrue(f.genres.none { it in vetoGenres }, "${f.name} has a vetoed genre")
            assertTrue(f.keywordNames.none { k -> vetoWords.any { k.contains(it) } }, "${f.name} has a vetoed keyword")
        }
    }

    @Test
    fun aShortVetoWordOnlyMatchesWholeWords() {
        val blocked = setOf(Genres.HORROR, Genres.THRILLER, Genres.CRIME, Genres.WAR, Genres.MYSTERY, Genres.ACTION, Genres.FAMILY, Genres.ANIMATION)
        val base = CurioTestData.catalog
            .first { it.kind == TitleKind.Movie && Genres.COMEDY in it.genres && it.genres.none { g -> g in blocked } }
            .copy(voteAverage = 7.6f, voteCount = 5_000)
        // "war" is a veto word for feel-good, but "star wars", "award", "warrior" and "dwarf" are not about war.
        val harmless = base.copy(keywordNames = listOf("star wars", "award", "warrior", "dwarf"))
        val about = base.copy(keywordNames = listOf("war"))
        assertTrue(tagger.score(CurioMoodId.FeelGood, harmless) >= CurioWeights.MOOD_ELIGIBLE)
        assertEquals(0f, tagger.score(CurioMoodId.FeelGood, about))
    }

    @Test
    fun aGenreAloneDoesNotMakeATitleCozyOrFeelGood() {
        // Adventure and action titles used to qualify for feel-good on the genre alone.
        val action = CurioTestData.catalog.first { it.kind == TitleKind.Movie }
            .copy(genres = listOf(Genres.ADVENTURE), keywordNames = emptyList(), voteAverage = 7.8f, voteCount = 5_000)
        assertEquals(0f, tagger.score(CurioMoodId.FeelGood, action))
        assertEquals(0f, tagger.score(CurioMoodId.Cozy, action))
    }

    @Test
    fun quickIsFilmsUnderOneHundredMinutesAndNothingElse() {
        CurioTestData.catalog.filter { tagger.score(CurioMoodId.Quick, it) >= CurioWeights.MOOD_ELIGIBLE }.forEach { f ->
            assertEquals(TitleKind.Movie, f.kind)
            assertTrue((f.runtimeMinutes ?: 999) <= 100)
        }
    }

    @Test
    fun documentariesAndAnimeAreViewsNotMoods() {
        CurioTestData.of("doc").plus(CurioTestData.of("anime")).forEach { f ->
            assertTrue(tagger.tag(f).isEmpty(), "${f.name} should have no mood")
        }
    }

    @Test
    fun hiddenGemsAreWellRatedAndWellBelowTheProfilesUsualPopularity() {
        val ctx = MoodContext(popularityLog = 4.5)
        CurioTestData.catalog.filter { tagger.score(CurioMoodId.HiddenGems, it, ctx) >= CurioWeights.MOOD_ELIGIBLE }.forEach { f ->
            assertTrue(f.voteAverage >= CurioWeights.HIDDEN_GEM_RATING)
            assertTrue(f.voteCount in CurioWeights.HIDDEN_GEM_MIN_VOTES..CurioWeights.HIDDEN_GEM_MAX_VOTES)
        }
    }
}

/** M4b: roll the dice. */
class CurioDiceTest {
    private val rig = CurioRig()
    private val result: BuildResult by lazy {
        runBlocking { rig.build(CurioTestData.profiles().first { it.name == "sci-fi fan" }) }
    }
    private fun dice(seed: Int = 1) = CurioDice(result.taste, result.pool, emptySet(), TEST_NOW, Random(seed))
    private val watched get() = CurioTestData.profiles().first { it.name == "sci-fi fan" }.watched.map { it.id }.toSet()

    private fun filters(): List<CurioDiceFilter> = buildList {
        val d = dice()
        val genres = listOf<String?>(null) + d.genres().take(3)
        for (g in genres) for (e in listOf<CurioDiceEra?>(null, CurioDiceEra.TwentyTens)) for (l in listOf<CurioDiceLength?>(null, CurioDiceLength.From90To120))
            for (k in listOf<CurioTitleKind?>(CurioTitleKind.Movie, CurioTitleKind.Series, null))
                add(CurioDiceFilter(genre = g, era = e, length = l, kind = k))
    }

    @Test
    fun everyFilterCombinationRespectsTheNeverABadRollRules() {
        val d = dice()
        for (f in filters()) {
            val r = d.roll(f, emptySet())
            (listOfNotNull(r.pick) + r.backups).forEach { pick ->
                val facts = result.pool.first { it.key == pick.key }.facts
                assertFalse(pick.metaId in watched, "watched: ${pick.title}")
                assertTrue(pick.poster != null)
                val bayes = (facts.voteCount * facts.voteAverage + 300 * 6.5) / (facts.voteCount + 300)
                assertTrue(bayes >= 6.5, "rated too low: ${pick.title}")
                if (f.genre != "Documentary" && f.genre != "Anime") assertFalse(facts.isDocumentary || facts.isAnime)
            }
        }
    }

    @Test
    fun nothingComesUpTwiceInASession() {
        val d = dice()
        val seen = HashSet<String>()
        val filter = CurioDiceFilter(kind = null)
        repeat(30) {
            val r = d.roll(filter, seen.toSet())
            val pick = r.pick ?: return@repeat
            assertTrue(seen.add(pick.key), "repeated ${pick.title}")
        }
        assertTrue(seen.size >= 20)
    }

    @Test
    fun theWeightedPickFavorsHighScoresButIsNotAlwaysTheTop() {
        val d = dice(seed = 5)
        val filter = CurioDiceFilter(kind = null)
        val ranked = d.matches(filter).sortedByDescending { it.score }
        val top = ranked.first().key
        val topHalf = ranked.take(ranked.size / 2).map { it.key }.toSet()
        var topPicked = 0
        var inTopHalf = 0
        repeat(1000) {
            val k = d.roll(filter, emptySet()).pick!!.key
            if (k == top) topPicked++
            if (k in topHalf) inTopHalf++
        }
        assertTrue(topPicked in 1..600, "the top title was picked $topPicked times in 1000")
        assertTrue(inTopHalf > 600, "only $inTopHalf of 1000 came from the better half")
    }

    @Test
    fun aRollReturnsBackupsAndAMatchCount() {
        val r = dice().roll(CurioDiceFilter(kind = null), emptySet())
        assertNotNull(r.pick)
        assertEquals(CurioWeights.DICE_BACKUPS, r.backups.size)
        assertTrue(r.matchCount >= 5)
        assertNull(r.loosen)
    }

    @Test
    fun noMatchesGivesNoPickAndTheFilterToLoosen() {
        val d = dice()
        val impossible = CurioDiceFilter(genre = d.genres().first(), era = CurioDiceEra.Seventies, length = CurioDiceLength.Over120, kind = CurioTitleKind.Series)
        val r = d.roll(impossible, emptySet())
        assertNull(r.pick)
        assertEquals(0, r.matchCount)
        val loosen = r.loosen
        assertNotNull(loosen)
        assertTrue(loosen.matchesIfLoosened > 0)
    }

    @Test
    fun documentariesAndAnimeComeOnlyWhenChosenAsTheGenre() {
        val d = dice()
        val any = d.matches(CurioDiceFilter(kind = null))
        assertTrue(any.none { it.facts.isDocumentary || it.facts.isAnime })
        if ("Documentary" in d.genres()) {
            assertTrue(d.matches(CurioDiceFilter(genre = "Documentary", kind = null)).all { it.facts.isDocumentary })
        }
    }

    @Test
    fun theAnimeTypeGivesOnlyAnimeOfEitherKindAndOtherTypesGiveNone() {
        val d = dice()
        val anime = d.matches(CurioDiceFilter(kind = null, anime = true))
        assertTrue(anime.all { it.facts.isAnime })
        // The type ignores Movie/Series: asking for anime as Movie gives the same set.
        assertEquals(anime.size, d.matches(CurioDiceFilter(kind = CurioTitleKind.Movie, anime = true)).size)
        assertTrue(d.matches(CurioDiceFilter(kind = null, anime = false)).none { it.facts.isAnime })
    }

    @Test
    fun aRollTakesUnderTwentyMilliseconds() {
        val d = dice()
        val filter = CurioDiceFilter(kind = null)
        d.roll(filter, emptySet()) // warm up
        val start = System.nanoTime()
        repeat(20) { d.roll(filter, emptySet()) }
        val perRollMs = (System.nanoTime() - start) / 20 / 1_000_000.0
        assertTrue(perRollMs < 20.0, "a roll took $perRollMs ms")
    }
}

/** M5: Trakt ratings both ways. */
class TraktRatingMapTest {
    @Test
    fun ratingsMapToStarsAndBack() {
        assertEquals(9, TraktRatingMap.toTrakt(CurioRating.Loved))
        assertEquals(7, TraktRatingMap.toTrakt(CurioRating.Liked))
        assertEquals(3, TraktRatingMap.toTrakt(CurioRating.NotForMe))
        assertNull(TraktRatingMap.toTrakt(CurioRating.Cleared))
        assertEquals(CurioRating.Loved, TraktRatingMap.fromTrakt(8))
        assertEquals(CurioRating.Loved, TraktRatingMap.fromTrakt(10))
        assertEquals(CurioRating.Liked, TraktRatingMap.fromTrakt(6))
        assertEquals(CurioRating.Liked, TraktRatingMap.fromTrakt(7))
        assertEquals(CurioRating.NotForMe, TraktRatingMap.fromTrakt(1))
        assertEquals(CurioRating.NotForMe, TraktRatingMap.fromTrakt(4))
        assertNull(TraktRatingMap.fromTrakt(5))
    }

    @Test
    fun theNewerRatingWins() {
        assertTrue(TraktRatingMap.remoteWins(localAt = null, remoteAt = 10))
        assertTrue(TraktRatingMap.remoteWins(localAt = 5, remoteAt = 10))
        assertFalse(TraktRatingMap.remoteWins(localAt = 10, remoteAt = 5))
    }

    @Test
    fun aPermanentRefusalIsNotRetried() {
        assertTrue(TraktRatingMap.isPermanentRefusal(404))
        assertTrue(TraktRatingMap.isPermanentRefusal(422))
        assertFalse(TraktRatingMap.isPermanentRefusal(429))
        assertFalse(TraktRatingMap.isPermanentRefusal(500))
        assertFalse(TraktRatingMap.isPermanentRefusal(503))
    }
}

/** M6: the impressions log. */
class CurioEventsTest {
    @Test
    fun aShownTitleThatWasNeverOpenedGetsTiredAndThenCountsAsIgnored() {
        val log = CurioEvents(null) { TEST_NOW }
        repeat(CurioWeights.IGNORED_AFTER_SHOWS) { log.add(CurioEvents.SHOWN, "movie:tt1") }
        log.add(CurioEvents.SHOWN, "movie:tt2")
        log.add(CurioEvents.OPENED, "movie:tt2")
        assertEquals(CurioWeights.IGNORED_AFTER_SHOWS, log.impressions().shownNotOpened["movie:tt1"])
        assertNull(log.impressions().shownNotOpened["movie:tt2"], "an opened title is not tired")
        assertEquals(setOf("movie:tt1"), log.ignored())
    }

    @Test
    fun healthCountsTheLastThirtyDays() {
        var now = TEST_NOW
        val log = CurioEvents(null) { now }
        log.add(CurioEvents.SHOWN, "movie:tt1")
        now += 40 * TEST_DAY
        log.addAll(CurioEvents.SHOWN, listOf("movie:tt2", "movie:tt3"))
        log.add(CurioEvents.OPENED, "movie:tt2")
        log.add(CurioEvents.RATED, "movie:tt2")
        log.add(CurioEvents.HIDDEN, "movie:tt3")
        val h = log.health(playedKeys = setOf("movie:tt2"), finishedKeys = emptySet())
        assertEquals(2, h.shown)
        assertEquals(1, h.opened)
        assertEquals(1, h.played)
        assertEquals(0, h.finished)
        assertEquals(1, h.rated)
        assertEquals(1, h.hidden)
    }
}
