package com.nuvio.app.livetv.record

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RecordingResumeCodecTest {
    private val now = 1_700_000_000_000L
    private val day = 24L * 60 * 60 * 1000

    private fun blob(vararg entries: Pair<String, String>): String =
        RecordingResumeCodec.encodeBlob(linkedMapOf(*entries))

    @Test
    fun oldAndTimedValuesReadCorrectly() {
        assertEquals(12_000L to 60_000L, RecordingResumeCodec.decodeResume("12000,60000"))
        assertEquals(12_000L to 60_000L, RecordingResumeCodec.decodeResume("12000,60000,$now"))
        assertNull(RecordingResumeCodec.decodeResume("W"))
        assertNull(RecordingResumeCodec.decodeResume("W,$now"))
        assertNull(RecordingResumeCodec.decodeResume("X,$now"))
        assertNull(RecordingResumeCodec.decodeResume(""))
        assertNull(RecordingResumeCodec.decodeResume("not-a-number,60000,$now"))

        assertTrue(RecordingResumeCodec.isWatched("W"))
        assertTrue(RecordingResumeCodec.isWatched("W,$now"))
        assertFalse(RecordingResumeCodec.isWatched("X,$now"))
        assertFalse(RecordingResumeCodec.isWatched("12000,60000,$now"))
        assertFalse(RecordingResumeCodec.isWatched(null))
    }

    @Test
    fun savesWatchedAndClearedValuesWithTimes() {
        assertEquals(
            "12000,600000,$now",
            RecordingResumeCodec.encodeSave(12_000L, 600_000L, now),
        )
        // Near the end counts as watched: start from the beginning next time.
        assertEquals(
            "W,$now",
            RecordingResumeCodec.encodeSave(599_000L, 600_000L, now),
        )
        assertEquals("W,$now", RecordingResumeCodec.encodeWatched(now))
        assertEquals("X,$now", RecordingResumeCodec.encodeCleared(now))
        assertFalse(RecordingResumeCodec.isDone(1_000L, 0L))
        assertEquals(
            "1000,0,$now",
            RecordingResumeCodec.encodeSave(1_000L, 0L, now),
        )
    }

    @Test
    fun stampsAndFutureClocksAreHandled() {
        assertEquals(0L, RecordingResumeCodec.stamp("W"))
        assertEquals(123L, RecordingResumeCodec.stamp("W,123"))
        assertEquals(456L, RecordingResumeCodec.stamp("X,456"))
        assertEquals(0L, RecordingResumeCodec.stamp("100,200"))
        assertEquals(789L, RecordingResumeCodec.stamp("100,200,789"))
        assertEquals(0L, RecordingResumeCodec.stamp(null))

        val future = now + RecordingResumeCodec.CLOCK_AHEAD_TOLERANCE_MS + 1_000L
        assertEquals("100,200,$now", RecordingResumeCodec.canonical("100,200,$future", now))
        assertEquals("W,$now", RecordingResumeCodec.canonical("W,$future", now))
        assertEquals("X,$now", RecordingResumeCodec.canonical("X,$future", now))
        assertEquals("W", RecordingResumeCodec.canonical("W", now))
        assertEquals("100,200,$now", RecordingResumeCodec.canonical("100,200,$now", now))
    }

    @Test
    fun driveMergePicksNewestPerRecordingIncludingTombstones() {
        val local = blob(
            "olderLocal" to "1000,60000,${now - 1_000}",
            "newerRemote" to "2000,60000,${now - 100}",
            "newerRemotePositionBeatsOldWatched" to "W,${now - 200}",
            "tombstoneBeatsOlderWatched" to "X,${now - 50}",
            "futureLocal" to "111,222,${now + 10 * 60_000}",
            "onlyLocal" to "5500,60000,${now - 5}",
        )
        val remote = blob(
            "olderLocal" to "9000,60000,${now - 2_000}",
            "newerRemote" to "3000,60000,${now - 10}",
            "newerRemotePositionBeatsOldWatched" to "3000,60000,${now - 100}",
            "tombstoneBeatsOlderWatched" to "W,${now - 500}",
            "futureLocal" to "333,444,${now - 1}",
            "onlyRemote" to "4000,60000,${now - 5}",
        )

        val merged = RecordingResumeCodec.decodeBlob(
            RecordingResumeCodec.mergeSyncedBlob(local, remote, now)
        )
        assertEquals("1000,60000,${now - 1_000}", merged["olderLocal"])
        assertEquals("3000,60000,${now - 10}", merged["newerRemote"])
        assertEquals("3000,60000,${now - 100}", merged["newerRemotePositionBeatsOldWatched"])
        assertEquals("X,${now - 50}", merged["tombstoneBeatsOlderWatched"])
        assertEquals("111,222,$now", merged["futureLocal"])
        assertEquals("5500,60000,${now - 5}", merged["onlyLocal"])
        assertEquals("4000,60000,${now - 5}", merged["onlyRemote"])
    }

    @Test
    fun applySyncedKeepsNewerLocalAndClampsFutureStamps() {
        val local = mapOf(
            "keepNewer" to "1000,60000,${now - 100}",
            "takeRemote" to "2000,60000,${now - 1_000}",
            "localFuture" to "5000,60000,${now + 10 * 60_000}",
            "watched" to "W,${now - 100}",
            "cleared" to "X,${now - 100}",
        )
        val remote = blob(
            "keepNewer" to "9000,60000,${now - 500}",
            "takeRemote" to "3000,60000,${now - 500}",
            "localFuture" to "6000,60000,${now - 600}",
            "watched" to "X,${now - 50}",
            "cleared" to "W,${now - 200}",
        )

        val result = RecordingResumeCodec.applySyncedBlob(local, remote, now)
        assertTrue(result.changed)
        assertEquals(
            mapOf(
                "takeRemote" to "3000,60000,${now - 500}",
                "localFuture" to "5000,60000,$now",
                "watched" to "X,${now - 50}",
            ),
            result.localUpdates,
        )
        assertFalse(RecordingResumeCodec.applySyncedBlob(local, "", now).changed)
        assertFalse(RecordingResumeCodec.applySyncedBlob(local, "{not json", now).changed)
    }

    @Test
    fun mergeIntoAccountMigratesLegacySafelyAndForgetsStaleEntries() {
        val legacyNoAccount = "W"
        val legacyPositionNoAccount = "1000,60000"
        val legacyWithAccount = "2000,60000"
        val accountNewer = "3000,60000,${now - 100}"
        val localNewer = "5000,60000,${now - 100}"
        val accountNewerPosition = "4000,60000,${now - 100}"
        val localOlder = "1000,60000,${now - 1_000}"
        val stalePosition = "1000,60000,${now - 181 * day}"
        val staleCleared = "X,${now - 91 * day}"

        val local = mapOf(
            "legacyNoAccount" to legacyNoAccount,
            "legacyPositionNoAccount" to legacyPositionNoAccount,
            "legacyWithAccount" to legacyWithAccount,
            "localNewer" to localNewer,
            "localOlder" to localOlder,
            "stalePosition" to stalePosition,
            "staleCleared" to staleCleared,
        )
        val current = blob(
            "legacyWithAccount" to accountNewer,
            "localNewer" to "4000,60000,${now - 1_000}",
            "localOlder" to accountNewerPosition,
        )

        val result = RecordingResumeCodec.mergeLocalIntoAccount(local, current, now)
        val merged = RecordingResumeCodec.decodeBlob(result.blob)

        assertEquals("W,1", merged["legacyNoAccount"])
        assertEquals("W,1", result.localUpdates["legacyNoAccount"])
        assertEquals("1000,60000,1", merged["legacyPositionNoAccount"])
        assertEquals("1000,60000,1", result.localUpdates["legacyPositionNoAccount"])
        assertEquals(accountNewer, merged["legacyWithAccount"])
        assertEquals(accountNewer, result.localUpdates["legacyWithAccount"])
        assertEquals(localNewer, merged["localNewer"])
        assertFalse(result.localUpdates.containsKey("localNewer"))
        assertEquals(accountNewerPosition, merged["localOlder"])
        assertFalse(merged.containsKey("stalePosition"))
        assertEquals(null, result.localUpdates["stalePosition"])
        assertFalse(merged.containsKey("staleCleared"))
        assertEquals(null, result.localUpdates["staleCleared"])

        val empty = RecordingResumeCodec.mergeLocalIntoAccount(emptyMap(), "", now)
        assertEquals("", empty.blob)
        assertTrue(empty.localUpdates.isEmpty())
    }

    @Test
    fun mirrorOnlyOverwritesOlderAccountEntry() {
        val current = blob("recording" to "1000,60000,${now - 100}")
        val newer = RecordingResumeCodec.mergeMirrorEntry(
            currentRaw = current,
            recordingId = "recording",
            value = "2000,60000,$now",
            now = now,
        )
        assertEquals("2000,60000,$now", RecordingResumeCodec.decodeBlob(newer)["recording"])

        val older = RecordingResumeCodec.mergeMirrorEntry(
            currentRaw = newer,
            recordingId = "recording",
            value = "3000,60000,${now - 100}",
            now = now,
        )
        assertEquals("2000,60000,$now", RecordingResumeCodec.decodeBlob(older)["recording"])
    }
}
