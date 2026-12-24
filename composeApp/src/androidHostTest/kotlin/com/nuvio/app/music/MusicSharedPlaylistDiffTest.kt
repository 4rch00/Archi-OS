// Adapted from Mochy Music (https://github.com/realidkroo/Mochy-Music), GPL-3.0.

package com.nuvio.app.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicSharedPlaylistDiffTest {

    /** Ids come out as new1, new2, ... in the order the diff asks for them. */
    private fun counter(): () -> String {
        var n = 0
        return { "new${++n}" }
    }

    /** Applies ops to a server-side list the way the sync server would, so tests check the end order. */
    private fun applyOps(server: List<String>, ops: List<MusicSharedOp>): List<String> {
        val list = server.toMutableList()
        for (op in ops) {
            when (op.kind) {
                MusicSharedOp.Kind.Remove -> list.remove(op.entryId)
                MusicSharedOp.Kind.Add, MusicSharedOp.Kind.Move -> {
                    if (op.kind == MusicSharedOp.Kind.Move) list.remove(op.entryId)
                    val index = when (val at = op.placement) {
                        MusicSharedPlacement.Start -> 0
                        is MusicSharedPlacement.After -> list.indexOf(at.entryId) + 1
                        null -> error("add or move needs a placement")
                    }
                    list.add(index, op.entryId)
                }
            }
        }
        return list
    }

    @Test
    fun matchingServerNeedsNoOps() {
        val rows = listOf(
            MusicSharedLocalRow(rowId = 0, entryId = "a", remotePos = "1"),
            MusicSharedLocalRow(rowId = 1, entryId = "b", remotePos = "2"),
        )
        val snapshot = MusicSharedSnapshot(entries = setOf("a", "b"))

        assertEquals(emptyList<MusicSharedOp>(), musicSharedDiffOps(rows, snapshot, counter()))
    }

    @Test
    fun newRowBecomesAddAfterThePreviousSong() {
        val rows = listOf(
            MusicSharedLocalRow(rowId = 0, entryId = "a", remotePos = "1"),
            MusicSharedLocalRow(rowId = 1, entryId = null, remotePos = null),
            MusicSharedLocalRow(rowId = 2, entryId = "b", remotePos = "2"),
        )
        val snapshot = MusicSharedSnapshot(entries = setOf("a", "b"))

        val ops = musicSharedDiffOps(rows, snapshot, counter())

        assertEquals(
            listOf(MusicSharedOp(MusicSharedOp.Kind.Add, "new1", 1, MusicSharedPlacement.After("a"))),
            ops,
        )
        assertEquals(listOf("a", "new1", "b"), applyOps(listOf("a", "b"), ops))
    }

    @Test
    fun songGoneFromThisDeviceIsRemoved() {
        val rows = listOf(MusicSharedLocalRow(rowId = 0, entryId = "a", remotePos = "1"))
        val snapshot = MusicSharedSnapshot(entries = setOf("a", "b"))

        val ops = musicSharedDiffOps(rows, snapshot, counter())

        assertEquals(listOf(MusicSharedOp(MusicSharedOp.Kind.Remove, "b", null, null)), ops)
        assertEquals(listOf("a"), applyOps(listOf("a", "b"), ops))
    }

    @Test
    fun songThatCouldNotBeAddedHereIsNotMistakenForADeletion() {
        val rows = listOf(MusicSharedLocalRow(rowId = 0, entryId = "a", remotePos = "1"))
        val snapshot = MusicSharedSnapshot(entries = setOf("a", "b"), missing = setOf("b"))

        assertEquals(emptyList<MusicSharedOp>(), musicSharedDiffOps(rows, snapshot, counter()))
    }

    @Test
    fun songDraggedToTheTopIsSentAsOneMove() {
        // the server order is a, b, c; this device has c first
        val rows = listOf(
            MusicSharedLocalRow(rowId = 0, entryId = "c", remotePos = "3"),
            MusicSharedLocalRow(rowId = 1, entryId = "a", remotePos = "1"),
            MusicSharedLocalRow(rowId = 2, entryId = "b", remotePos = "2"),
        )
        val snapshot = MusicSharedSnapshot(entries = setOf("a", "b", "c"))

        val ops = musicSharedDiffOps(rows, snapshot, counter())

        assertEquals(listOf(MusicSharedOp(MusicSharedOp.Kind.Move, "c", 0, MusicSharedPlacement.Start)), ops)
        assertEquals(listOf("c", "a", "b"), applyOps(listOf("a", "b", "c"), ops))
    }

    @Test
    fun removeAddAndMoveTogetherEndInThisDevicesOrder() {
        // server: a, b, c, d. this device: d, new, a, c (b deleted, d moved to the top, one new song)
        val rows = listOf(
            MusicSharedLocalRow(rowId = 0, entryId = "d", remotePos = "4"),
            MusicSharedLocalRow(rowId = 1, entryId = null, remotePos = null),
            MusicSharedLocalRow(rowId = 2, entryId = "a", remotePos = "1"),
            MusicSharedLocalRow(rowId = 3, entryId = "c", remotePos = "3"),
        )
        val snapshot = MusicSharedSnapshot(entries = setOf("a", "b", "c", "d"))

        val ops = musicSharedDiffOps(rows, snapshot, counter())

        assertEquals(
            listOf(
                MusicSharedOp(MusicSharedOp.Kind.Remove, "b", null, null),
                MusicSharedOp(MusicSharedOp.Kind.Move, "d", 0, MusicSharedPlacement.Start),
                MusicSharedOp(MusicSharedOp.Kind.Add, "new1", 1, MusicSharedPlacement.After("d")),
            ),
            ops,
        )
        assertEquals(listOf("d", "new1", "a", "c"), applyOps(listOf("a", "b", "c", "d"), ops))
    }

    @Test
    fun songWithAnIdButNoServerPositionIsSentAgain() {
        // a push that dropped halfway: the id exists locally but the server never confirmed a position
        val rows = listOf(
            MusicSharedLocalRow(rowId = 0, entryId = "a", remotePos = "1"),
            MusicSharedLocalRow(rowId = 1, entryId = "b", remotePos = null),
        )
        val snapshot = MusicSharedSnapshot(entries = setOf("a", "b"))

        val ops = musicSharedDiffOps(rows, snapshot, counter())

        assertEquals(listOf(MusicSharedOp(MusicSharedOp.Kind.Add, "b", 1, MusicSharedPlacement.After("a"))), ops)
    }

    @Test
    fun longestIncreasingFindsTheLongestRun() {
        assertEquals(listOf(1, 2), musicSharedLongestIncreasing(listOf(3, 1, 2)))
        assertEquals(listOf(0), musicSharedLongestIncreasing(listOf(5)))
        assertEquals(emptyList<Int>(), musicSharedLongestIncreasing(emptyList()))
    }

    @Test
    fun longestIncreasingOfADecreasingListIsOneElement() {
        val run = musicSharedLongestIncreasing(listOf(3, 2, 1))

        assertEquals(1, run.size)
        assertTrue(run.single() in 0..2)
    }
}
