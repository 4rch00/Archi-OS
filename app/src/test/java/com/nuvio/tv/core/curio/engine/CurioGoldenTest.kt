package com.nuvio.tv.core.curio.engine

import com.nuvio.tv.core.curio.contract.CurioMoodId
import com.nuvio.tv.core.curio.contract.CurioPick
import com.nuvio.tv.core.curio.contract.CurioPicks
import com.nuvio.tv.core.curio.contract.CurioView
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.math.ceil
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * M4 and M7: the six test profiles, built end to end against the made-up catalogue, held to the quality bar.
 *
 * - 0 watched or rated titles suggested
 * - 0 titles on two mood shelves
 * - 0 titles outside a mood's tone, by the mood rules
 * - every pick has a reason line
 * - at least 70 % of each profile's top 15 judged plausible
 * - a "Something different" slot on every shelf
 *
 * The top ten of each mood are also written to `src/test/resources/curio/golden/<profile>.txt`. The first run
 * writes the file; later runs compare to it, so a change to `CurioWeights` or `curio_moods.json` shows up as a
 * readable diff to approve by deleting the file and running again.
 */
class CurioGoldenTest {
    private val profiles = CurioTestData.profiles()
    private val rig = CurioRig()
    private val results: Map<String, BuildResult> by lazy { profiles.associate { it.name to runBlocking { CurioRig().build(it) } } }

    private fun general(p: CurioPicks) = p.shelves.filter { it.view == CurioView.General }
    private fun keysOf(p: CurioPicks) = p.shelves.flatMap { s -> s.picks.map { it.key } }

    @Test
    fun nothingWatchedOrRatedIsEverSuggested() {
        for (profile in profiles) {
            val known = (profile.watched.map { TitleKeys.imdbKey(it.kind, it.id) } + profile.ratings.map { it.key }).toSet()
            val bad = keysOf(results.getValue(profile.name).picks).filter { it in known }
            assertTrue(bad.isEmpty(), "${profile.name}: suggested ${bad.size} known titles")
        }
    }

    @Test
    fun noTitleIsOnTwoMoodShelves() {
        for (profile in profiles) {
            val keys = general(results.getValue(profile.name).picks).flatMap { s -> s.picks.map { it.key } }
            assertEquals(keys.size, keys.toSet().size, "${profile.name}: ${keys.size - keys.toSet().size} repeats")
        }
    }

    @Test
    fun everyPickBelongsToItsMoodByTheMoodRules() {
        for (profile in profiles) {
            val r = results.getValue(profile.name)
            val byKey = r.pool.associateBy { it.key }
            for (shelf in general(r.picks)) {
                val mood = shelf.mood ?: continue
                if (mood == CurioMoodId.ForYou) continue
                for (pick in shelf.picks) {
                    val moods = byKey.getValue(pick.key).moods.map { it.first }
                    assertTrue(mood in moods, "${profile.name}: ${pick.title} is on $mood but is tagged $moods")
                }
            }
        }
    }

    @Test
    fun everyPickHasAReasonAndASaneShape() {
        for (profile in profiles) {
            for (shelf in results.getValue(profile.name).picks.shelves) for (pick in shelf.picks) {
                assertTrue(pick.reason.isNotBlank(), "${profile.name}: ${pick.title} has no reason")
                assertTrue(pick.genres.size <= 3)
                assertTrue(pick.poster != null)
                assertTrue(pick.metaId.isNotBlank())
            }
        }
    }

    @Test
    fun atLeastSeventyPercentOfTheTopFifteenIsPlausible() {
        for (profile in profiles.filter { it.name != "new user" }) {
            val r = results.getValue(profile.name)
            val byKey = r.pool.associateBy { it.key }
            val topGenres = r.taste.topGenres.take(5).toSet()
            val topKeywords = r.taste.topKeywords.take(5).map { it.first }.toSet()
            val forYou = general(r.picks).first { it.mood == CurioMoodId.ForYou }.picks.take(15)
            assertTrue(forYou.size >= 10, "${profile.name}: only ${forYou.size} picks")
            val plausible = forYou.count { pick ->
                val sc = byKey.getValue(pick.key)
                sc.facts.genres.any { it in topGenres } || sc.facts.keywordIds.any { it in topKeywords } ||
                    sc.candidate.sources.any { it.type == "rec" && (it.seedRating == "Loved" || it.seedRating == "Liked") }
            }
            val share = plausible.toDouble() / forYou.size
            assertTrue(share >= 0.7, "${profile.name}: only ${(share * 100).toInt()} % plausible ($plausible of ${forYou.size})")
        }
    }

    @Test
    fun everyShelfHasItsSomethingDifferentSlot() {
        for (profile in profiles.filter { it.name != "new user" }) {
            val r = results.getValue(profile.name)
            for (shelf in general(r.picks).filter { it.picks.size >= 12 }) {
                val want = ceil(CurioWeights.DISCOVERY_SHARE * (if (shelf.mood == CurioMoodId.ForYou) CurioWeights.FOR_YOU_SIZE else CurioWeights.MOOD_SHELF_SIZE)).toInt()
                val have = shelf.picks.count { it.isDiscovery }
                // A mood made only of the profile's own genres (feel-good for a rom-com fan) has nothing to differ with.
                val available = r.pool.count { sc ->
                    (shelf.mood == CurioMoodId.ForYou || sc.moods.any { it.first == shelf.mood }) && !r.taste.isInTopGenres(sc.facts)
                }
                if (available == 0) continue
                assertTrue(have >= 1, "${profile.name} ${shelf.mood}: no discovery picks")
                assertTrue(have >= minOf(want, 2, available), "${profile.name} ${shelf.mood}: $have discovery picks, wanted $want ($available available)")
            }
        }
    }

    @Test
    fun shelvesKeepTheirCapsForCollectionsDirectorsAndGenreRuns() {
        for (profile in profiles) {
            val r = results.getValue(profile.name)
            val byKey = r.pool.associateBy { it.key }
            for (shelf in r.picks.shelves) {
                val facts = shelf.picks.map { byKey.getValue(it.key).facts }
                facts.mapNotNull { it.collectionId }.groupingBy { it }.eachCount().forEach { (c, n) ->
                    assertTrue(n <= CurioWeights.MAX_SAME_COLLECTION, "${profile.name} ${shelf.mood}: collection $c x$n")
                }
                facts.flatMap { it.directors }.groupingBy { it.id }.eachCount().forEach { (d, n) ->
                    assertTrue(n <= CurioWeights.MAX_SAME_DIRECTOR, "${profile.name} ${shelf.mood}: director $d x$n")
                }
                facts.map { Genres.normalize(it.genres).take(2).sorted() }.windowed(CurioWeights.DIVERSITY_RUN, 1, partialWindows = true).forEach { run ->
                    val worst = run.groupingBy { it }.eachCount().values.maxOrNull() ?: 0
                    assertTrue(worst <= CurioWeights.MAX_SAME_GENRES_IN_RUN, "${profile.name} ${shelf.mood}: $worst alike in a run of eight")
                }
            }
        }
    }

    @Test
    fun aNewUserGetsPopularPicksAndTheShelfSaysSo() {
        val r = results.getValue("new user")
        assertTrue(r.picks.coldStart)
        val forYou = general(r.picks).first { it.mood == CurioMoodId.ForYou }
        assertEquals(ShelfAssembler.COLD_START_SUBTITLE, forYou.subtitle)
        assertTrue(forYou.picks.size >= 20, "shelves stay full: ${forYou.picks.size}")
        assertFalse(forYou.picks.any { it.isDiscovery }, "a cold profile has no taste to differ from")
    }

    @Test
    fun documentaryAndAnimeShelvesExistAndStayOutOfTheGeneralView() {
        val r = results.getValue("sci-fi fan")
        val docs = r.picks.shelves.first { it.view == CurioView.Documentary }.picks
        val anime = r.picks.shelves.first { it.view == CurioView.Anime }.picks
        val byKey = r.pool.associateBy { it.key }
        assertTrue(docs.isNotEmpty() && anime.isNotEmpty())
        assertTrue(docs.all { byKey.getValue(it.key).facts.isDocumentary })
        assertTrue(anime.all { byKey.getValue(it.key).facts.isAnime })
        val general = general(r.picks).flatMap { it.picks }.map { byKey.getValue(it.key).facts }
        assertTrue(general.none { it.isDocumentary || it.isAnime })
    }

    @Test
    fun aWarmBuildAsksTMDBForAlmostNothing() = runBlocking {
        val profile = profiles.first { it.name == "sci-fi fan" }
        rig.build(profile)
        val cold = rig.tmdb.calls
        rig.build(profile)
        val warm = rig.tmdb.calls - cold
        assertTrue(warm < 150, "a warm build made $warm requests (the cold one made $cold)")
    }

    @Test
    fun hidingATitleTakesItOffEveryShelfWithoutANewBuild() {
        val r = results.getValue("sci-fi fan")
        val hidden = general(r.picks).first { it.mood == CurioMoodId.ForYou }.picks.first().key
        val after = ShelfAssembler(r.taste, setOf(hidden)).assemble(r.pool, 1, TEST_NOW)
        assertFalse(keysOf(after).contains(hidden))
        assertTrue(general(after).first { it.mood == CurioMoodId.ForYou }.picks.size >= 25)
    }

    @Test
    fun goldenTopTenPerMood() {
        for (profile in profiles) {
            val text = render(profile.name, results.getValue(profile.name).picks)
            val file = File("src/test/resources/curio/golden/${profile.name.replace(' ', '-')}.txt")
            if (!file.exists()) {
                file.parentFile.mkdirs()
                file.writeText(text)
            } else {
                assertEquals(file.readText().replace("\r\n", "\n"), text, "${profile.name}: top ten changed. Delete ${file.path} to approve.")
            }
        }
    }

    private fun render(name: String, picks: CurioPicks): String = buildString {
        appendLine("# $name${if (picks.coldStart) " (cold start)" else ""}")
        for (shelf in picks.shelves) {
            appendLine()
            appendLine("## ${shelf.view}${shelf.mood?.let { " / $it" } ?: ""}  (${shelf.picks.size})")
            shelf.picks.take(10).forEach { p: CurioPick -> appendLine("${p.title} | ${p.reason}${if (p.isDiscovery) " | different" else ""}") }
        }
    }
}
