package com.nuvio.tv.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeRowAlignmentTest {
    @Test
    fun rowSavedAtStartRestoresToZeroEvenWhenOldFirstItemMoved() {
        assertEquals(0, resolveHomeRowRestoredIndex(savedScrollIndex = 0, savedAnchorIndex = 1))
    }

    @Test
    fun scrolledRowKeepsMovedAnchorIndex() {
        assertEquals(4, resolveHomeRowRestoredIndex(savedScrollIndex = 3, savedAnchorIndex = 4))
    }

    @Test
    fun scrolledRowFallsBackToSavedIndexWhenAnchorMissing() {
        assertEquals(3, resolveHomeRowRestoredIndex(savedScrollIndex = 3, savedAnchorIndex = null))
    }

    @Test
    fun negativeSavedIndexRestoresToStart() {
        assertEquals(0, resolveHomeRowRestoredIndex(savedScrollIndex = -1, savedAnchorIndex = 5))
    }

    @Test
    fun freshRowStartsWithStartIntent() {
        assertEquals(
            HomeRowScrollIntent.Start,
            initialHomeRowScrollIntent(
                savedScrollIndex = 0,
                savedScrollOffset = 0,
                restoredFirstVisibleIndex = 0,
                restoredFirstVisibleOffset = 0
            )
        )
    }

    @Test
    fun savedIndexOrOffsetPreservesIntent() {
        assertEquals(
            HomeRowScrollIntent.Preserve,
            initialHomeRowScrollIntent(
                savedScrollIndex = 2,
                savedScrollOffset = 0,
                restoredFirstVisibleIndex = 0,
                restoredFirstVisibleOffset = 0
            )
        )
        assertEquals(
            HomeRowScrollIntent.Preserve,
            initialHomeRowScrollIntent(
                savedScrollIndex = 0,
                savedScrollOffset = 12,
                restoredFirstVisibleIndex = 0,
                restoredFirstVisibleOffset = 0
            )
        )
    }

    @Test
    fun restoredPositionWithoutSavedIndexPreservesIntent() {
        assertEquals(
            HomeRowScrollIntent.Preserve,
            initialHomeRowScrollIntent(
                savedScrollIndex = 0,
                savedScrollOffset = 0,
                restoredFirstVisibleIndex = 3,
                restoredFirstVisibleOffset = 0
            )
        )
        assertEquals(
            HomeRowScrollIntent.Preserve,
            initialHomeRowScrollIntent(
                savedScrollIndex = 0,
                savedScrollOffset = 0,
                restoredFirstVisibleIndex = 0,
                restoredFirstVisibleOffset = 8
            )
        )
    }

    @Test
    fun userFocusRecordsIntentBeforeAnyRefresh() {
        val states = mutableMapOf<String, HomeRowAlignmentState>()

        recordHomeRowUserFocus(states, "row", 0)
        assertEquals(HomeRowScrollIntent.Start, states.getValue("row").intent)

        recordHomeRowUserFocus(states, "row", 3)
        assertEquals(HomeRowScrollIntent.Preserve, states.getValue("row").intent)

        recordHomeRowUserFocus(states, "row", 0)
        assertEquals(HomeRowScrollIntent.Start, states.getValue("row").intent)
    }

    @Test
    fun userFocusClearsPendingCorrectionButKeepsAlignedKey() {
        val states = mutableMapOf(
            "row" to HomeRowAlignmentState(
                intent = HomeRowScrollIntent.Start,
                alignedFirstKey = "A",
                correctionPending = true
            )
        )

        recordHomeRowUserFocus(states, "row", 2)

        val state = states.getValue("row")
        assertEquals(HomeRowScrollIntent.Preserve, state.intent)
        assertEquals("A", state.alignedFirstKey)
        assertFalse(state.correctionPending)
    }

    @Test
    fun emptyOrUnmeasuredRowsAreNotReady() {
        assertEquals(
            HomeRowAlignmentDecision.NotReady,
            decideHomeRowAlignment(
                intent = HomeRowScrollIntent.Start,
                currentFirstKey = "A",
                itemCount = 0,
                hasMeasuredContent = true,
                firstVisibleItemIndex = 0,
                firstVisibleItemScrollOffset = 0,
                hasFocus = false,
                focusRestorePending = false,
                hasPendingFocusTarget = false,
                scrollInProgress = false
            )
        )
        assertEquals(
            HomeRowAlignmentDecision.NotReady,
            decideHomeRowAlignment(
                intent = HomeRowScrollIntent.Start,
                currentFirstKey = "A",
                itemCount = 3,
                hasMeasuredContent = false,
                firstVisibleItemIndex = 0,
                firstVisibleItemScrollOffset = 0,
                hasFocus = false,
                focusRestorePending = false,
                hasPendingFocusTarget = false,
                scrollInProgress = false
            )
        )
        assertEquals(
            HomeRowAlignmentDecision.NotReady,
            decideHomeRowAlignment(
                intent = HomeRowScrollIntent.Start,
                currentFirstKey = null,
                itemCount = 3,
                hasMeasuredContent = true,
                firstVisibleItemIndex = 0,
                firstVisibleItemScrollOffset = 0,
                hasFocus = false,
                focusRestorePending = false,
                hasPendingFocusTarget = false,
                scrollInProgress = false
            )
        )
    }

    @Test
    fun preserveIntentNeverResetsEvenWhenDisplaced() {
        assertEquals(
            HomeRowAlignmentDecision.Preserve,
            decideHomeRowAlignment(
                intent = HomeRowScrollIntent.Preserve,
                currentFirstKey = "B",
                itemCount = 5,
                hasMeasuredContent = true,
                firstVisibleItemIndex = 4,
                firstVisibleItemScrollOffset = 20,
                hasFocus = false,
                focusRestorePending = false,
                hasPendingFocusTarget = false,
                scrollInProgress = false
            )
        )
    }

    @Test
    fun focusedRestoringOrScrollingStartRowDefers() {
        val base = StartDecisionInputs()
        assertDeferred(base.copy(hasFocus = true))
        assertDeferred(base.copy(focusRestorePending = true))
        assertDeferred(base.copy(hasPendingFocusTarget = true))
        assertDeferred(base.copy(scrollInProgress = true))
    }

    @Test
    fun intendedStartRowAtStartRecordsAlignment() {
        assertEquals(
            HomeRowAlignmentDecision.RecordAtStart,
            decideHomeRowAlignment(
                intent = HomeRowScrollIntent.Start,
                currentFirstKey = "A",
                itemCount = 5,
                hasMeasuredContent = true,
                firstVisibleItemIndex = 0,
                firstVisibleItemScrollOffset = 0,
                hasFocus = false,
                focusRestorePending = false,
                hasPendingFocusTarget = false,
                scrollInProgress = false
            )
        )
    }

    @Test
    fun intendedStartRowDisplacedByRefreshIsCorrected() {
        assertEquals(
            HomeRowAlignmentDecision.CorrectToStart,
            decideHomeRowAlignment(
                intent = HomeRowScrollIntent.Start,
                currentFirstKey = "New",
                itemCount = 5,
                hasMeasuredContent = true,
                firstVisibleItemIndex = 1,
                firstVisibleItemScrollOffset = 0,
                hasFocus = false,
                focusRestorePending = false,
                hasPendingFocusTarget = false,
                scrollInProgress = false
            )
        )
    }

    @Test
    fun unchangedFirstKeyStillCorrectsDisplacedStartRow() {
        assertEquals(
            HomeRowAlignmentDecision.CorrectToStart,
            decideHomeRowAlignment(
                intent = HomeRowScrollIntent.Start,
                currentFirstKey = "A",
                itemCount = 5,
                hasMeasuredContent = true,
                firstVisibleItemIndex = 2,
                firstVisibleItemScrollOffset = 0,
                hasFocus = false,
                focusRestorePending = false,
                hasPendingFocusTarget = false,
                scrollInProgress = false
            )
        )
        assertEquals(
            HomeRowAlignmentDecision.CorrectToStart,
            decideHomeRowAlignment(
                intent = HomeRowScrollIntent.Start,
                currentFirstKey = "A",
                itemCount = 5,
                hasMeasuredContent = true,
                firstVisibleItemIndex = 0,
                firstVisibleItemScrollOffset = 16,
                hasFocus = false,
                focusRestorePending = false,
                hasPendingFocusTarget = false,
                scrollInProgress = false
            )
        )
    }

    @Test
    fun confirmationRequiresExpectedRowAndPosition() {
        assertTrue(
            isHomeRowAtStartConfirmed(
                expectedFirstKey = "A",
                currentFirstKey = "A",
                itemCount = 3,
                firstVisibleItemIndex = 0,
                firstVisibleItemScrollOffset = 0,
                firstVisibleLayoutIndex = 0,
                scrollInProgress = false
            )
        )
        assertFalse(
            isHomeRowAtStartConfirmed(
                expectedFirstKey = "A",
                currentFirstKey = "B",
                itemCount = 3,
                firstVisibleItemIndex = 0,
                firstVisibleItemScrollOffset = 0,
                firstVisibleLayoutIndex = 0,
                scrollInProgress = false
            )
        )
        assertFalse(
            isHomeRowAtStartConfirmed(
                expectedFirstKey = "A",
                currentFirstKey = "A",
                itemCount = 3,
                firstVisibleItemIndex = 1,
                firstVisibleItemScrollOffset = 0,
                firstVisibleLayoutIndex = 0,
                scrollInProgress = false
            )
        )
        assertFalse(
            isHomeRowAtStartConfirmed(
                expectedFirstKey = "A",
                currentFirstKey = "A",
                itemCount = 3,
                firstVisibleItemIndex = 0,
                firstVisibleItemScrollOffset = 4,
                firstVisibleLayoutIndex = 0,
                scrollInProgress = false
            )
        )
        assertFalse(
            isHomeRowAtStartConfirmed(
                expectedFirstKey = "A",
                currentFirstKey = "A",
                itemCount = 3,
                firstVisibleItemIndex = 0,
                firstVisibleItemScrollOffset = 0,
                firstVisibleLayoutIndex = null,
                scrollInProgress = false
            )
        )
        assertFalse(
            isHomeRowAtStartConfirmed(
                expectedFirstKey = "A",
                currentFirstKey = "A",
                itemCount = 3,
                firstVisibleItemIndex = 0,
                firstVisibleItemScrollOffset = 0,
                firstVisibleLayoutIndex = 0,
                scrollInProgress = true
            )
        )
        assertFalse(
            isHomeRowAtStartConfirmed(
                expectedFirstKey = "A",
                currentFirstKey = "A",
                itemCount = 0,
                firstVisibleItemIndex = 0,
                firstVisibleItemScrollOffset = 0,
                firstVisibleLayoutIndex = 0,
                scrollInProgress = false
            )
        )
        assertFalse(
            isHomeRowAtStartConfirmed(
                expectedFirstKey = null,
                currentFirstKey = null,
                itemCount = 3,
                firstVisibleItemIndex = 0,
                firstVisibleItemScrollOffset = 0,
                firstVisibleLayoutIndex = 0,
                scrollInProgress = false
            )
        )
    }

    @Test
    fun untouchedRowDisplacedAfterSavedStartReturnsToStart() {
        assertEquals(
            HomeRowScrollIntent.Start,
            initialHomeRowScrollIntent(
                savedScrollIndex = 0,
                savedScrollOffset = 0,
                restoredFirstVisibleIndex = 1,
                restoredFirstVisibleOffset = 0,
                hasSavedScrollState = true,
                savedAnchorKey = "A",
                currentFirstKey = "A",
                savedFocusedItemKey = "A",
                savedFocusedItemIndex = 0
            )
        )
    }

    @Test
    fun untouchedDisplacedRowWithFocusStillOnContinueCardReturnsToStart() {
        // Refresh moved the old first card "A" to index 1; paint/focus is still on current
        // first card "New". The saved window is anchored elsewhere, so this is inherited shift.
        assertEquals(
            HomeRowScrollIntent.Start,
            initialHomeRowScrollIntent(
                savedScrollIndex = 1,
                savedScrollOffset = 0,
                restoredFirstVisibleIndex = 1,
                restoredFirstVisibleOffset = 0,
                hasSavedScrollState = true,
                savedAnchorKey = "A",
                currentFirstKey = "New",
                savedFocusedItemKey = "New",
                savedFocusedItemIndex = 0
            )
        )
    }

    @Test
    fun prependedRowSavedAtStartReturnsToStartEvenWhenOldFirstKeyMoved() {
        assertEquals(
            HomeRowScrollIntent.Start,
            initialHomeRowScrollIntent(
                savedScrollIndex = 0,
                savedScrollOffset = 0,
                restoredFirstVisibleIndex = 1,
                restoredFirstVisibleOffset = 0,
                hasSavedScrollState = true,
                savedAnchorKey = "A",
                currentFirstKey = "New",
                savedFocusedItemKey = "A",
                savedFocusedItemIndex = 0
            )
        )
        // Returning from a detail screen restores the old first card's key to its new index 1.
        // The row was still saved at start, so this inherited key relocation must not lock it.
        assertEquals(
            HomeRowScrollIntent.Start,
            initialHomeRowScrollIntent(
                savedScrollIndex = 0,
                savedScrollOffset = 0,
                restoredFirstVisibleIndex = 1,
                restoredFirstVisibleOffset = 0,
                hasSavedScrollState = true,
                savedAnchorKey = "A",
                currentFirstKey = "New",
                savedFocusedItemKey = "A",
                savedFocusedItemIndex = 1
            )
        )
    }

    @Test
    fun unchangedFirstKeyRestoredDisplacementAfterSavedStartReturnsToStart() {
        assertEquals(
            HomeRowScrollIntent.Start,
            initialHomeRowScrollIntent(
                savedScrollIndex = 0,
                savedScrollOffset = 0,
                restoredFirstVisibleIndex = 2,
                restoredFirstVisibleOffset = 0,
                hasSavedScrollState = true,
                savedAnchorKey = "A",
                currentFirstKey = "A"
            )
        )
    }

    @Test
    fun deliberateRemoteScrollToNonStartCardIsPreserved() {
        assertEquals(
            HomeRowScrollIntent.Preserve,
            initialHomeRowScrollIntent(
                savedScrollIndex = 2,
                savedScrollOffset = 0,
                restoredFirstVisibleIndex = 2,
                restoredFirstVisibleOffset = 0,
                hasSavedScrollState = true,
                savedAnchorKey = "C",
                currentFirstKey = "A",
                savedFocusedItemKey = "C",
                savedFocusedItemIndex = 2
            )
        )
        assertEquals(
            HomeRowScrollIntent.Preserve,
            initialHomeRowScrollIntent(
                savedScrollIndex = 2,
                savedScrollOffset = 0,
                restoredFirstVisibleIndex = 2,
                restoredFirstVisibleOffset = 0,
                hasSavedScrollState = true,
                savedAnchorKey = "C",
                currentFirstKey = "A",
                savedFocusedItemKey = "C"
            )
        )
    }

    @Test
    fun deliberateNonzeroPixelOffsetAtIndexZeroIsPreserved() {
        assertEquals(
            HomeRowScrollIntent.Preserve,
            initialHomeRowScrollIntent(
                savedScrollIndex = 0,
                savedScrollOffset = 24,
                restoredFirstVisibleIndex = 0,
                restoredFirstVisibleOffset = 24
            )
        )
        assertEquals(
            HomeRowScrollIntent.Preserve,
            initialHomeRowScrollIntent(
                savedScrollIndex = 0,
                savedScrollOffset = 0,
                restoredFirstVisibleIndex = 0,
                restoredFirstVisibleOffset = 16
            )
        )
    }

    @Test
    fun ambiguousDisplacementWithoutNavigationOrAnchorEvidenceIsPreserved() {
        assertEquals(
            HomeRowScrollIntent.Preserve,
            initialHomeRowScrollIntent(
                savedScrollIndex = 3,
                savedScrollOffset = 0,
                restoredFirstVisibleIndex = 3,
                restoredFirstVisibleOffset = 0
            )
        )
        assertEquals(
            HomeRowScrollIntent.Preserve,
            initialHomeRowScrollIntent(
                savedScrollIndex = 3,
                savedScrollOffset = 0,
                restoredFirstVisibleIndex = 3,
                restoredFirstVisibleOffset = 0,
                hasSavedScrollState = true,
                savedAnchorKey = "C",
                currentFirstKey = "A"
            )
        )
        assertEquals(
            HomeRowScrollIntent.Preserve,
            initialHomeRowScrollIntent(
                savedScrollIndex = 0,
                savedScrollOffset = 0,
                restoredFirstVisibleIndex = 2,
                restoredFirstVisibleOffset = 0
            )
        )
    }

    @Test
    fun pendingFocusRestoreToNonStartCardPreservesIntentAndDefers() {
        assertEquals(
            HomeRowScrollIntent.Preserve,
            initialHomeRowScrollIntent(
                savedScrollIndex = 0,
                savedScrollOffset = 0,
                restoredFirstVisibleIndex = 0,
                restoredFirstVisibleOffset = 0,
                pendingFocusRestoreIndex = 2
            )
        )
        assertEquals(
            HomeRowScrollIntent.Preserve,
            initialHomeRowScrollIntent(
                savedScrollIndex = 1,
                savedScrollOffset = 0,
                restoredFirstVisibleIndex = 1,
                restoredFirstVisibleOffset = 0,
                hasSavedScrollState = true,
                savedAnchorKey = "A",
                currentFirstKey = "New",
                savedFocusedItemIndex = 0,
                pendingFocusRestoreIndex = 2
            )
        )
    }

    @Test
    fun pendingFocusRestoreToStartDefersCorrectionUntilFocusSettles() {
        val intent = initialHomeRowScrollIntent(
            savedScrollIndex = 0,
            savedScrollOffset = 0,
            restoredFirstVisibleIndex = 2,
            restoredFirstVisibleOffset = 0,
            hasSavedScrollState = true,
            savedAnchorKey = "A",
            currentFirstKey = "A",
            pendingFocusRestoreIndex = 0
        )
        assertEquals(HomeRowScrollIntent.Start, intent)
        assertEquals(
            HomeRowAlignmentDecision.Defer,
            decideHomeRowAlignment(
                intent = intent,
                currentFirstKey = "A",
                itemCount = 5,
                hasMeasuredContent = true,
                firstVisibleItemIndex = 2,
                firstVisibleItemScrollOffset = 0,
                hasFocus = false,
                focusRestorePending = true,
                hasPendingFocusTarget = true,
                scrollInProgress = false
            )
        )
    }

    @Test
    fun interruptedCorrectionStaysPendingAndResumesLater() {
        val startRecord = HomeRowAlignmentState(
            intent = HomeRowScrollIntent.Start,
            alignedFirstKey = "A"
        )
        val displacedDecision = decideHomeRowAlignment(
            intent = HomeRowScrollIntent.Start,
            currentFirstKey = "B",
            itemCount = 5,
            hasMeasuredContent = true,
            firstVisibleItemIndex = 2,
            firstVisibleItemScrollOffset = 0,
            hasFocus = false,
            focusRestorePending = false,
            hasPendingFocusTarget = false,
            scrollInProgress = false
        )
        assertEquals(HomeRowAlignmentDecision.CorrectToStart, displacedDecision)
        val inFlight = applyHomeRowAlignmentDecision(
            current = startRecord,
            decision = displacedDecision,
            currentFirstKey = "B",
            isDisplaced = true
        )
        assertTrue(inFlight.correctionPending)

        // Cancellation/lifecycle pause interrupts the scroll before a result is applied.
        // The pending flag is still set, so the resumed collector may correct later.
        val resumedDecision = decideHomeRowAlignment(
            intent = inFlight.intent,
            currentFirstKey = "B",
            itemCount = 5,
            hasMeasuredContent = true,
            firstVisibleItemIndex = 2,
            firstVisibleItemScrollOffset = 0,
            hasFocus = false,
            focusRestorePending = false,
            hasPendingFocusTarget = false,
            scrollInProgress = false
        )
        assertEquals(HomeRowAlignmentDecision.CorrectToStart, resumedDecision)
        val stillPending = applyHomeRowAlignmentDecision(
            current = inFlight,
            decision = resumedDecision,
            currentFirstKey = "B",
            isDisplaced = true
        )
        assertTrue(stillPending.correctionPending)

        val confirmed = applyHomeRowCorrectionResult(
            current = stillPending,
            expectedFirstKey = "B",
            confirmed = true
        )
        assertEquals("B", confirmed.alignedFirstKey)
        assertFalse(confirmed.correctionPending)
    }

    @Test
    fun unconfirmedCorrectionKeepsPending() {
        val pending = HomeRowAlignmentState(
            intent = HomeRowScrollIntent.Start,
            correctionPending = true
        )
        val failed = applyHomeRowCorrectionResult(
            current = pending,
            expectedFirstKey = "B",
            confirmed = false
        )
        assertTrue(failed.correctionPending)
        assertEquals(null, failed.alignedFirstKey)
    }

    @Test
    fun confirmedStartDoesNotRequestRecurringCorrection() {
        val confirmed = HomeRowAlignmentState(
            intent = HomeRowScrollIntent.Start,
            alignedFirstKey = "B"
        )
        val decision = decideHomeRowAlignment(
            intent = confirmed.intent,
            currentFirstKey = "B",
            itemCount = 5,
            hasMeasuredContent = true,
            firstVisibleItemIndex = 0,
            firstVisibleItemScrollOffset = 0,
            hasFocus = false,
            focusRestorePending = false,
            hasPendingFocusTarget = false,
            scrollInProgress = false
        )
        assertEquals(HomeRowAlignmentDecision.RecordAtStart, decision)
        val steady = applyHomeRowAlignmentDecision(
            current = confirmed,
            decision = decision,
            currentFirstKey = "B",
            isDisplaced = false
        )
        assertEquals(confirmed, steady)
        assertFalse(steady.correctionPending)
    }

    @Test
    fun placeholderReplacementUpdatesAlignedKeyWithoutRecurringCorrection() {
        val placeholder = applyHomeRowAlignmentDecision(
            current = HomeRowAlignmentState(intent = HomeRowScrollIntent.Start),
            decision = HomeRowAlignmentDecision.RecordAtStart,
            currentFirstKey = "__placeholder_0",
            isDisplaced = false
        )
        assertEquals("__placeholder_0", placeholder.alignedFirstKey)
        val replaced = applyHomeRowAlignmentDecision(
            current = placeholder,
            decision = HomeRowAlignmentDecision.RecordAtStart,
            currentFirstKey = "real_0",
            isDisplaced = false
        )
        assertEquals("real_0", replaced.alignedFirstKey)
        assertFalse(replaced.correctionPending)
    }

    @Test
    fun deferralKeepsCorrectionPendingWhileUserNavigationClearsIt() {
        val startRecord = HomeRowAlignmentState(
            intent = HomeRowScrollIntent.Start,
            alignedFirstKey = "A"
        )
        val deferred = applyHomeRowAlignmentDecision(
            current = startRecord,
            decision = HomeRowAlignmentDecision.Defer,
            currentFirstKey = "B",
            isDisplaced = true
        )
        assertTrue(deferred.correctionPending)
        assertEquals("A", deferred.alignedFirstKey)

        val states = mutableMapOf("row" to deferred)
        recordHomeRowUserFocus(states, "row", 3)
        val navigated = states.getValue("row")
        assertEquals(HomeRowScrollIntent.Preserve, navigated.intent)
        assertFalse(navigated.correctionPending)
        assertEquals("A", navigated.alignedFirstKey)
    }

    private data class StartDecisionInputs(
        val hasFocus: Boolean = false,
        val focusRestorePending: Boolean = false,
        val hasPendingFocusTarget: Boolean = false,
        val scrollInProgress: Boolean = false
    )

    private fun assertDeferred(inputs: StartDecisionInputs) {
        assertEquals(
            HomeRowAlignmentDecision.Defer,
            decideHomeRowAlignment(
                intent = HomeRowScrollIntent.Start,
                currentFirstKey = "A",
                itemCount = 5,
                hasMeasuredContent = true,
                firstVisibleItemIndex = 1,
                firstVisibleItemScrollOffset = 0,
                hasFocus = inputs.hasFocus,
                focusRestorePending = inputs.focusRestorePending,
                hasPendingFocusTarget = inputs.hasPendingFocusTarget,
                scrollInProgress = inputs.scrollInProgress
            )
        )
    }
}
