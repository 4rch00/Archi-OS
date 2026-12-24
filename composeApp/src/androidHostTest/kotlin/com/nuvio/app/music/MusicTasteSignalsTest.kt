package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MusicTasteSignalsTest {
    private val day = 86_400_000L

    @Before
    fun resetSignals() {
        MusicTasteSignals.clear()
    }

    private fun song(
        videoId: String = "v1",
        title: String = "Song",
        artist: String = "Artist"
    ) = Song(
        videoId = videoId,
        title = title,
        artist = artist,
        thumbnailUrl = null,
        durationText = "3:30"
    )

    @Test
    fun shortListensAndJinglesSayNothing() {
        assertEquals(MusicTrackLeave.IGNORED, MusicTasteSignals.classifyTrackLeave(200L, 180_000L))
        assertEquals(MusicTrackLeave.IGNORED, MusicTasteSignals.classifyTrackLeave(5_000L, 30_000L))
    }

    @Test
    fun leavingEarlyIsASkipAndHearingItOutIsNot() {
        assertEquals(MusicTrackLeave.SKIPPED, MusicTasteSignals.classifyTrackLeave(10_000L, 200_000L))
        assertEquals(MusicTrackLeave.PLAYED, MusicTasteSignals.classifyTrackLeave(31_000L, 200_000L))
    }

    @Test
    fun skipThresholdIsHalfTheTrackUnderThirtySeconds() {
        // 25 s of a 60 s track is under half, so it is a skip.
        assertEquals(MusicTrackLeave.SKIPPED, MusicTasteSignals.classifyTrackLeave(25_000L, 60_000L))
        // 25 s of a 40 s track is past half, so it is not.
        assertEquals(MusicTrackLeave.PLAYED, MusicTasteSignals.classifyTrackLeave(25_000L, 40_000L))
    }

    @Test
    fun unknownDurationUsesThirtySecondsAlone() {
        assertEquals(MusicTrackLeave.SKIPPED, MusicTasteSignals.classifyTrackLeave(10_000L, 0L))
        assertEquals(MusicTrackLeave.SKIPPED, MusicTasteSignals.classifyTrackLeave(10_000L, -1L))
        assertEquals(MusicTrackLeave.PLAYED, MusicTasteSignals.classifyTrackLeave(45_000L, 0L))
    }

    @Test
    fun creditedArtistKeysReadEveryNameOnTheByline() {
        assertEquals(
            listOf("a", "b", "c"),
            MusicTasteSignals.creditedArtistKeys(song(artist = "A, B feat. C"))
        )
        assertEquals(emptyList<String>(), MusicTasteSignals.creditedArtistKeys(song(artist = "")))
    }

    @Test
    fun skippedSongLeavesTheBlocklistButArtistNeedsThreeSkips() {
        val skipped = song(videoId = "s1", artist = "Quiet Band")
        MusicTasteSignals.onTrackLeft(skipped, listenedMs = 4_000L, durationMs = 210_000L)

        val blocked = MusicTasteSignals.blocked()
        assertTrue(blocked.blocks(skipped))
        assertFalse(blocked.artistKeys.contains("quiet band"))

        repeat(2) { index ->
            MusicTasteSignals.onTrackLeft(song(videoId = "q$index", artist = "Quiet Band"), 3_000L, 200_000L)
        }
        assertTrue(MusicTasteSignals.blocked().artistKeys.contains("quiet band"))
        assertTrue(MusicTasteSignals.blocked().blocks(song(videoId = "fresh", artist = "Quiet Band")))
    }

    @Test
    fun playedSongsAreNeverRecordedAsSkips() {
        MusicTasteSignals.onTrackLeft(song(videoId = "p1"), listenedMs = 120_000L, durationMs = 200_000L)
        assertFalse(MusicTasteSignals.blocked().blocks(song(videoId = "p1")))
    }

    @Test
    fun skipsExpireAfterFourteenDays() {
        MusicTasteSignals.onTrackLeft(song(videoId = "s1"), 4_000L, 200_000L)
        val now = System.currentTimeMillis()
        assertTrue(MusicTasteSignals.blocked(now).songIds.contains("s1"))
        assertFalse(MusicTasteSignals.blocked(now + 15 * day).songIds.contains("s1"))
    }

    @Test
    fun avoidedArtistKeysNeedTheLimitWithinTheWindow() {
        val events = listOf(
            MusicSkipEvent("a", listOf("x"), 0L),
            MusicSkipEvent("b", listOf("x", "y"), 0L),
            MusicSkipEvent("c", listOf("x"), 0L)
        )
        assertEquals(setOf("x"), MusicTasteSignals.avoidedArtistKeys(events, limit = 3))
        assertEquals(emptySet<String>(), MusicTasteSignals.avoidedArtistKeys(events, limit = 4))
    }

    @Test
    fun dontRecommendSongsAddListAndRemove() {
        val target = song(videoId = "d1", title = "Loop", artist = "Loop Band")
        assertTrue(MusicTasteSignals.addDontRecommendSong(target))
        assertFalse(MusicTasteSignals.addDontRecommendSong(target))
        assertEquals(listOf("d1"), MusicTasteSignals.dontRecommendSongs().map { it.videoId })
        assertTrue(MusicTasteSignals.blocked().blocks(target))

        MusicTasteSignals.removeDontRecommendSong("d1")
        assertTrue(MusicTasteSignals.dontRecommendSongs().isEmpty())
        assertFalse(MusicTasteSignals.blocked().blocks(target))
    }

    @Test
    fun dontRecommendArtistsMatchByNormalizedName() {
        assertTrue(MusicTasteSignals.addDontRecommendArtist("Daft Punk - Topic"))
        assertFalse(MusicTasteSignals.addDontRecommendArtist("daft punk"))
        assertFalse(MusicTasteSignals.addDontRecommendArtist("   "))
        assertEquals(listOf("daft punk"), MusicTasteSignals.dontRecommendArtists().map { it.key })

        val collab = song(videoId = "c1", artist = "Other, Daft Punk")
        assertTrue(MusicTasteSignals.blocked().blocks(collab))

        MusicTasteSignals.removeDontRecommendArtist("Daft Punk")
        assertFalse(MusicTasteSignals.blocked().blocks(collab))
    }

    @Test
    fun blocklistFingerprintChangesWithTheBlocklist() {
        val empty = MusicBlockedTaste.NONE.fingerprint
        val withSong = MusicBlockedTaste(songIds = setOf("s1")).fingerprint
        assertEquals("none", empty)
        assertTrue(withSong != empty)
        assertEquals(withSong, MusicBlockedTaste(songIds = setOf("s1")).fingerprint)
    }
}
