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
    fun firstCompositionOnlyRecordsAlignedKey() {
        assertFalse(
            shouldResetHomeRowToStart(
                previousAlignedFirstKey = null,
                currentFirstKey = "B",
                hasFocus = false,
                focusRestorePending = false,
                hasItems = true
            )
        )
    }

    @Test
    fun changedFirstItemResetsWhenRowIsIdle() {
        assertTrue(
            shouldResetHomeRowToStart(
                previousAlignedFirstKey = "A",
                currentFirstKey = "B",
                hasFocus = false,
                focusRestorePending = false,
                hasItems = true
            )
        )
    }

    @Test
    fun sameFirstItemDoesNotReset() {
        assertFalse(
            shouldResetHomeRowToStart(
                previousAlignedFirstKey = "A",
                currentFirstKey = "A",
                hasFocus = false,
                focusRestorePending = false,
                hasItems = true
            )
        )
    }

    @Test
    fun focusedOrPendingRowDefersReset() {
        assertFalse(
            shouldResetHomeRowToStart(
                previousAlignedFirstKey = "A",
                currentFirstKey = "B",
                hasFocus = true,
                focusRestorePending = false,
                hasItems = true
            )
        )
        assertFalse(
            shouldResetHomeRowToStart(
                previousAlignedFirstKey = "A",
                currentFirstKey = "B",
                hasFocus = false,
                focusRestorePending = true,
                hasItems = true
            )
        )
    }

    @Test
    fun emptyOrMissingKeysDoNotReset() {
        assertFalse(
            shouldResetHomeRowToStart(
                previousAlignedFirstKey = "A",
                currentFirstKey = "B",
                hasFocus = false,
                focusRestorePending = false,
                hasItems = false
            )
        )
        assertFalse(
            shouldResetHomeRowToStart(
                previousAlignedFirstKey = "A",
                currentFirstKey = null,
                hasFocus = false,
                focusRestorePending = false,
                hasItems = true
            )
        )
    }
}
