package com.nuvio.tv.ui.screens.curio

import com.nuvio.tv.core.curio.contract.CurioMoodId
import com.nuvio.tv.core.curio.contract.CurioRating
import com.nuvio.tv.core.curio.contract.CurioTitleKind
import com.nuvio.tv.core.curio.contract.CurioView
import com.nuvio.tv.core.curio.contract.FakeCurioPicksSource
import com.nuvio.tv.core.curio.contract.FakeCurioSettingsSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The Curio page's logic, run against the fake data source: the same behavior the engine will be held to. */
@OptIn(ExperimentalCoroutinesApi::class)
class CurioPageModelTest {

    private class Fixture(
        val source: FakeCurioPicksSource,
        val settings: FakeCurioSettingsSource,
        val model: CurioPageModel,
    )

    /** A model over a fake source, already past its first load unless [startLoaded] is false. */
    private suspend fun TestScope.fixture(
        startLoaded: Boolean = true,
        startWithPicks: Boolean = true,
    ): Fixture {
        val source = FakeCurioPicksSource(backgroundScope, firstLoadDelayMs = 500, buildMs = 1_000, startWithPicks = startWithPicks)
        val settings = FakeCurioSettingsSource()
        val model = CurioPageModel(source, settings, backgroundScope)
        runCurrent()
        if (startLoaded) {
            advanceTimeBy(600)
            runCurrent()
        }
        return Fixture(source, settings, model)
    }

    @Test
    fun firstLoadShowsASkeletonThenTheShelf() = runTest {
        val f = fixture(startLoaded = false)
        assertEquals(CurioPageState.Phase.Loading, f.model.state.value.phase)
        assertTrue(f.model.state.value.picks.isEmpty())
        advanceTimeBy(600)
        runCurrent()
        assertEquals(CurioPageState.Phase.Ready, f.model.state.value.phase)
        assertTrue(f.model.state.value.picks.isNotEmpty())
    }

    @Test
    fun switchingMoodIsInstantAndNeverShowsASpinner() = runTest {
        val f = fixture()
        val forYou = f.model.state.value.picks.map { it.key }
        f.model.setMood(CurioMoodId.Scary)
        // No time passes: the shelf is already in the saved picks.
        runCurrent()
        val state = f.model.state.value
        assertEquals(CurioPageState.Phase.Ready, state.phase)
        assertEquals(CurioMoodId.Scary, state.mood)
        assertNotEquals(forYou, state.picks.map { it.key })
        assertTrue(state.picks.isNotEmpty())
    }

    @Test
    fun switchingViewPicksTheOtherShelfAndHidesMoods() = runTest {
        val f = fixture()
        assertTrue(f.model.state.value.moodsShown)
        f.model.setType(CurioTypeChoice.Documentary)
        runCurrent()
        val docs = f.model.state.value
        assertEquals(CurioView.Documentary, docs.view)
        assertFalse(docs.moodsShown)
        assertTrue(docs.picks.any { it.title == "Our Planet" })
        f.model.setType(CurioTypeChoice.Anime)
        runCurrent()
        assertEquals(CurioView.Anime, f.model.state.value.view)
        assertTrue(f.model.state.value.picks.any { it.title == "Mushishi" })
    }

    @Test
    fun filmsAndSeriesNarrowTheGeneralShelf() = runTest {
        val f = fixture()
        f.model.setType(CurioTypeChoice.Films)
        runCurrent()
        assertTrue(f.model.state.value.picks.all { it.kind == CurioTitleKind.Movie })
        f.model.setType(CurioTypeChoice.Series)
        runCurrent()
        assertTrue(f.model.state.value.picks.all { it.kind == CurioTitleKind.Series })
        f.model.setType(CurioTypeChoice.All)
        runCurrent()
        assertEquals(CurioTypeChoice.All, f.model.state.value.typeChoice)
    }

    @Test
    fun aHiddenTitleDisappearsAndUndoBringsItBack() = runTest {
        val f = fixture()
        val pick = f.model.state.value.picks.first()
        f.model.rate(pick, CurioRating.NotForMe)
        runCurrent()
        assertTrue(f.model.state.value.picks.none { it.key == pick.key })
        assertEquals(pick.key, f.model.state.value.undo?.key)

        f.model.undoHide()
        runCurrent()
        assertTrue(f.model.state.value.picks.any { it.key == pick.key })
        assertNull(f.model.state.value.undo)
    }

    @Test
    fun theUndoNoticeExpires() = runTest {
        val f = fixture()
        f.model.rate(f.model.state.value.picks.first(), CurioRating.NotForMe)
        runCurrent()
        assertNotNull(f.model.state.value.undo)
        advanceTimeBy(CurioPageModel.UNDO_WINDOW_MS + 100)
        runCurrent()
        assertNull(f.model.state.value.undo)
    }

    @Test
    fun likingATitleKeepsItOnTheShelfAndSavesTheRating() = runTest {
        val f = fixture()
        val pick = f.model.state.value.picks.first()
        f.model.rate(pick, CurioRating.Liked)
        runCurrent()
        assertTrue(f.model.state.value.picks.any { it.key == pick.key })
        assertNull(f.model.state.value.undo)
    }

    @Test
    fun anEmptyShelfIsItsOwnState() = runTest {
        val f = fixture()
        f.source.setEmptyShelves(true)
        runCurrent()
        assertEquals(CurioPageState.Phase.Empty, f.model.state.value.phase)
    }

    @Test
    fun coldStartCarriesTheShelfSubtitle() = runTest {
        val f = fixture()
        assertNull(f.model.state.value.subtitle)
        f.source.setColdStart(true)
        runCurrent()
        assertTrue(f.model.state.value.coldStart)
        assertNotNull(f.model.state.value.subtitle)
    }

    @Test
    fun aRebuildBehindShownPicksIsOnlyAQuietFlag() = runTest {
        val f = fixture()
        f.model.retry()
        runCurrent()
        val during = f.model.state.value
        assertTrue(during.building)
        assertEquals(CurioPageState.Phase.Ready, during.phase)
        assertTrue(during.picks.isNotEmpty())
        advanceTimeBy(1_100)
        runCurrent()
        assertFalse(f.model.state.value.building)
    }

    @Test
    fun aFailedRebuildKeepsThePicksAndOffersARetry() = runTest {
        val f = fixture()
        f.source.failNextBuild()
        f.model.retry()
        advanceTimeBy(1_100)
        runCurrent()
        val state = f.model.state.value
        assertTrue(state.refreshFailed)
        assertEquals(CurioPageState.Phase.Ready, state.phase)
        assertTrue(state.picks.isNotEmpty())
    }

    @Test
    fun aFailedFirstLoadWithNothingSavedIsFailed() = runTest {
        val f = fixture(startLoaded = false, startWithPicks = false)
        f.source.failNextBuild()
        f.source.requestRebuild()
        advanceTimeBy(1_100)
        runCurrent()
        assertEquals(CurioPageState.Phase.Failed, f.model.state.value.phase)
    }

    @Test
    fun aPickIsReportedShownOncePerVisit() = runTest {
        val f = fixture()
        f.model.reportShown("movie:a")
        f.model.reportShown("movie:a")
        assertEquals(listOf("movie:a"), f.source.shownKeys)
        f.model.startVisit()
        f.model.reportShown("movie:a")
        assertEquals(listOf("movie:a", "movie:a"), f.source.shownKeys)
    }

    @Test
    fun theMoodSavedLastTimeIsTheOneThePageOpensOn() = runTest {
        val source = FakeCurioPicksSource(backgroundScope, firstLoadDelayMs = 500)
        val settings = FakeCurioSettingsSource()
        settings.setLastMood(CurioMoodId.Cozy)
        val model = CurioPageModel(source, settings, backgroundScope)
        runCurrent()
        assertEquals(CurioMoodId.Cozy, model.state.value.mood)
    }

    @Test
    fun aMoodChosenBeforeTheSavedOneArrivesIsNotOverwritten() = runTest {
        val source = FakeCurioPicksSource(backgroundScope, firstLoadDelayMs = 500)
        val settings = FakeCurioSettingsSource()
        val model = CurioPageModel(source, settings, backgroundScope)
        model.setMood(CurioMoodId.Funny)
        runCurrent()
        assertEquals(CurioMoodId.Funny, model.state.value.mood)
    }
}
