package com.nuvio.tv.ui.screens.curio

import com.nuvio.tv.core.curio.contract.CurioDiceEra
import com.nuvio.tv.core.curio.contract.CurioDiceFilter
import com.nuvio.tv.core.curio.contract.CurioDiceResult
import com.nuvio.tv.core.curio.contract.CurioPicksSource
import com.nuvio.tv.core.curio.contract.CurioRating
import com.nuvio.tv.core.curio.contract.CurioTitleKind
import com.nuvio.tv.core.curio.contract.FakeCurioPicksSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The dice sheet's logic, run against the fake source: filters, spin, backups before a new roll, and no repeats. */
@OptIn(ExperimentalCoroutinesApi::class)
class CurioDiceModelTest {

    /** The fake source, counting how many times the engine is asked for a roll. */
    private class CountingSource(val inner: FakeCurioPicksSource) : CurioPicksSource by inner {
        var rolls = 0
        override suspend fun roll(filter: CurioDiceFilter, exclude: Set<String>): CurioDiceResult {
            rolls++
            return inner.roll(filter, exclude)
        }
    }

    private class Fixture(val source: CountingSource, val model: CurioDiceModel)

    private fun TestScope.fixture(): Fixture {
        val fake = FakeCurioPicksSource(backgroundScope, firstLoadDelayMs = 0, rollDelayMs = 0, random = Random(3))
        val source = CountingSource(fake)
        val model = CurioDiceModel(source, backgroundScope, spinMs = 1_500)
        return Fixture(source, model)
    }

    private fun TestScope.rollAndLand(f: Fixture) {
        f.model.roll()
        runCurrent()
        advanceTimeBy(1_600)
        runCurrent()
    }

    @Test
    fun openingShowsTheFiltersWithFilmsAndTheMatchCount() = runTest {
        val f = fixture()
        f.model.open()
        runCurrent()
        val s = f.model.state.value
        assertTrue(s.open)
        assertEquals(DicePhase.Filters, s.phase)
        assertEquals(CurioTitleKind.Movie, s.filter.kind)
        assertTrue(s.genres.isNotEmpty())
        assertTrue(s.matches > 0)
        assertEquals(f.source.diceMatches(s.filter), s.matches)
    }

    @Test
    fun aFirstVisitAsksTheQuestionsOneAtATimeThenShowsTheSummary() = runTest {
        val f = fixture()
        f.model.open()
        runCurrent()
        assertEquals(DiceStep.Type, f.model.state.value.step)
        f.model.answer(f.model.state.value.filter.copy(kind = CurioTitleKind.Series))
        assertEquals(DiceStep.Mood, f.model.state.value.step)
        f.model.answer(f.model.state.value.filter.copy(mood = com.nuvio.tv.core.curio.contract.CurioMoodId.Cozy))
        assertEquals(DiceStep.Length, f.model.state.value.step)
        f.model.answer(f.model.state.value.filter.copy(length = null))
        assertEquals(DiceStep.Ready, f.model.state.value.step)
        assertEquals(CurioTitleKind.Series, f.model.state.value.filter.kind)
        assertEquals(com.nuvio.tv.core.curio.contract.CurioMoodId.Cozy, f.model.state.value.filter.mood)
    }

    @Test
    fun backStepsToTheQuestionBeforeAndTheFirstQuestionClosesTheSheet() = runTest {
        val f = fixture()
        f.model.open()
        f.model.answer(f.model.state.value.filter)
        assertEquals(DiceStep.Mood, f.model.state.value.step)
        assertTrue(f.model.back())
        assertEquals(DiceStep.Type, f.model.state.value.step)
        assertTrue(f.model.state.value.open)
        assertTrue(f.model.back())
        assertFalse(f.model.state.value.open)
    }

    @Test
    fun changingOneAnswerFromTheSummaryGoesStraightBackToIt() = runTest {
        val f = fixture()
        f.model.open()
        repeat(3) { f.model.answer(f.model.state.value.filter) }
        assertEquals(DiceStep.Ready, f.model.state.value.step)
        f.model.goToStep(DiceStep.Mood)
        assertEquals(DiceStep.Mood, f.model.state.value.step)
        f.model.answer(f.model.state.value.filter.copy(mood = com.nuvio.tv.core.curio.contract.CurioMoodId.Funny))
        assertEquals(DiceStep.Ready, f.model.state.value.step)
        assertEquals(com.nuvio.tv.core.curio.contract.CurioMoodId.Funny, f.model.state.value.filter.mood)
    }

    @Test
    fun moreFiltersAsksGenreThenEraBeforeTheSummary() = runTest {
        val f = fixture()
        f.model.open()
        repeat(3) { f.model.answer(f.model.state.value.filter) }
        f.model.moreFilters()
        assertEquals(DiceStep.Genre, f.model.state.value.step)
        f.model.answer(f.model.state.value.filter)
        assertEquals(DiceStep.Era, f.model.state.value.step)
        f.model.answer(f.model.state.value.filter)
        assertEquals(DiceStep.Ready, f.model.state.value.step)
        assertEquals(5, f.model.state.value.questions.size)
    }

    @Test
    fun theSheetReopensOnTheSummaryOfTheLastAnswers() = runTest {
        val f = fixture()
        f.model.open()
        repeat(3) { f.model.answer(f.model.state.value.filter) }
        f.model.close()
        f.model.open()
        runCurrent()
        assertEquals(DiceStep.Ready, f.model.state.value.step)
    }

    @Test
    fun rollingSpinsThenRevealsAPick() = runTest {
        val f = fixture()
        f.model.open()
        f.model.roll()
        runCurrent()
        assertEquals(DicePhase.Spinning, f.model.state.value.phase)
        assertNotNull(f.model.state.value.landing, "the reel knows where it will land")
        advanceTimeBy(1_600)
        runCurrent()
        val s = f.model.state.value
        assertEquals(DicePhase.Reveal, s.phase)
        assertNotNull(s.current)
        assertEquals(s.landing, null)
    }

    @Test
    fun rerollsUseTheBackupsBeforeAskingTheSourceAgain() = runTest {
        val f = fixture()
        f.model.open()
        rollAndLand(f)
        assertEquals(1, f.source.rolls)
        // The first roll came with four backups, so the next four rerolls need no new roll.
        repeat(4) { rollAndLand(f) }
        assertEquals(1, f.source.rolls, "the backups were used first")
        rollAndLand(f)
        assertEquals(2, f.source.rolls, "then the source is asked again")
    }

    @Test
    fun nothingComesUpTwiceInASession() = runTest {
        val f = fixture()
        f.model.open()
        val seen = HashSet<String>()
        repeat(12) {
            rollAndLand(f)
            val pick = f.model.state.value.current ?: return@repeat
            assertTrue(seen.add(pick.key), "repeated ${pick.title}")
        }
        assertEquals(12, seen.size)
    }

    @Test
    fun theRolledBeforeStripAppearsAfterThreeRerolls() = runTest {
        val f = fixture()
        f.model.open()
        rollAndLand(f)
        repeat(2) { rollAndLand(f) }
        assertFalse(f.model.state.value.showHistory, "two rerolls")
        rollAndLand(f)
        assertTrue(f.model.state.value.showHistory, "three rerolls")
        val earlier = f.model.state.value.history.first()
        val current = f.model.state.value.current!!
        f.model.goTo(earlier)
        assertEquals(earlier.key, f.model.state.value.current!!.key)
        assertTrue(f.model.state.value.history.any { it.key == current.key }, "the one just left is now in the strip")
    }

    @Test
    fun notForMeHidesTheTitleAndRollsAgain() = runTest {
        val f = fixture()
        f.model.open()
        rollAndLand(f)
        val first = f.model.state.value.current!!
        f.model.notForMe()
        runCurrent()
        advanceTimeBy(1_600)
        runCurrent()
        val second = f.model.state.value.current
        assertNotNull(second)
        assertNotEquals(first.key, second.key)
        assertEquals(CurioRating.NotForMe, f.source.ratingOf(first.key).first())
    }

    @Test
    fun noMatchesDisablesRollAndOffersAFilterToDrop() = runTest {
        val f = fixture()
        f.model.open()
        // Nothing in the fake catalogue is from the 1970s, so the era is the one filter to drop.
        // A genre with films in it, so dropping the era is a real way out.
        val genre = f.model.state.value.genres.first { f.source.diceMatches(CurioDiceFilter(genre = it)) > 0 }
        f.model.setFilter(CurioDiceFilter(genre = genre, era = CurioDiceEra.Seventies))
        runCurrent()
        val s = f.model.state.value
        assertEquals(0, s.matches)
        assertFalse(s.canRoll)
        val loosen = s.loosen
        assertNotNull(loosen, "a filter to drop is suggested")
        assertTrue(loosen.matchesIfLoosened > 0)
        f.model.loosen()
        runCurrent()
        assertTrue(f.model.state.value.matches > 0)
    }

    @Test
    fun backClosesTheRevealThenTheSheetAndTheFiltersAreKept() = runTest {
        val f = fixture()
        f.model.open()
        f.model.setFilter(CurioDiceFilter(kind = null))
        rollAndLand(f)
        assertEquals(DicePhase.Reveal, f.model.state.value.phase)

        assertTrue(f.model.back())
        assertEquals(DicePhase.Filters, f.model.state.value.phase)
        assertTrue(f.model.state.value.open)

        assertTrue(f.model.back())
        assertFalse(f.model.state.value.open)
        assertNull(f.model.state.value.filter.kind, "the filters are remembered")

        f.model.open()
        assertEquals(DicePhase.Reveal, f.model.state.value.phase, "reopening shows the last pick")
    }

    @Test
    fun changingTheFiltersDropsTheBackupsDrawnForTheOldOnes() = runTest {
        val f = fixture()
        f.model.open()
        rollAndLand(f)
        f.model.back()
        f.model.setFilter(CurioDiceFilter(kind = CurioTitleKind.Series))
        advanceUntilIdle()
        rollAndLand(f)
        assertEquals(2, f.source.rolls)
        assertEquals(CurioTitleKind.Series, f.model.state.value.current!!.kind)
    }
}
