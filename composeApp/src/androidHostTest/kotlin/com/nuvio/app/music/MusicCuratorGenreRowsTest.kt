package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicCuratorGenreRowsTest {
    private fun song(
        id: String,
        artist: String = "Ann",
        video: Boolean = false,
    ) = Song(
        videoId = id,
        title = "Melody $id",
        artist = artist,
        thumbnailUrl = "https://img/$id",
        isVideo = video,
    )

    @Test
    fun blockedSongsAndArtistsNeverReachAGenreRow() {
        val pool = listOf(
            song("alpha", artist = "Ann"),
            song("bravo", artist = "Blocked Band"),
            song("charlie", artist = "Cara", video = true),
            song("delta", artist = "Ann"),
            song("echo", artist = "Ann"),
            song("foxtrot", artist = "Ann"),
            song("golf", artist = "Ben"),
            song("hotel", artist = "Cara"),
        )
        val blocked = MusicBlockedTaste(songIds = setOf("alpha"), artistKeys = setOf("blocked band"))

        val row = MusicCurator.genreShelfSongs(pool, blocked)

        assertTrue(row.none { it.videoId in setOf("alpha", "bravo", "charlie") })
        assertTrue(row.none { it.isVideo })
        assertTrue(row.map { it.videoId }.containsAll(listOf("golf", "hotel")))
    }

    @Test
    fun aGenreRowHasAtMostTwoSongsPerArtist() {
        val pool = listOf("delta", "echo", "foxtrot", "golf").map { song(it, artist = "Ann") } +
            song("hotel", artist = "Ben")

        val row = MusicCurator.genreShelfSongs(pool, MusicBlockedTaste.NONE)

        assertEquals(2, row.count { it.artist == "Ann" })
        assertEquals(1, row.count { it.artist == "Ben" })
    }

    @Test
    fun aGenreRowStopsAtItsLimit() {
        val pool = listOf("delta", "golf", "hotel", "india").mapIndexed { index, id ->
            song(id, artist = "Artist ${index + 1}")
        }

        assertEquals(3, MusicCurator.genreShelfSongs(pool, MusicBlockedTaste.NONE, limit = 3).size)
    }

    @Test
    fun aGenreRowRoundTripsThroughTheCache() {
        val curation = MusicCuration(
            builtAtMs = 42L,
            fingerprint = "fp",
            genreRows = listOf(
                MusicCuratedGenre("R&B & soul", isNew = true, tracks = listOf(song("alpha"), song("bravo"))),
                MusicCuratedGenre("Pop", isNew = false, tracks = listOf(song("golf", artist = "Ben"))),
            ),
        )

        val decoded = MusicCurator.decodeCache(MusicCurator.encodeCache(curation))!!

        assertEquals(2, decoded.genreRows.size)
        assertEquals("R&B & soul", decoded.genreRows[0].name)
        assertTrue(decoded.genreRows[0].isNew)
        assertEquals(listOf("alpha", "bravo"), decoded.genreRows[0].tracks.map { it.videoId })
        assertFalse(decoded.genreRows[1].isNew)
        assertEquals(42L, decoded.builtAtMs)
        assertEquals("fp", decoded.fingerprint)
    }

    @Test
    fun anOldCacheWithoutTheGenreFieldStillLoads() {
        val old = """{"version":${MusicCurator.CURATION_VERSION},"quickPicks":[],"dailyMixes":[],"builtAtMs":42,"fingerprint":"fp"}"""

        val decoded = MusicCurator.decodeCache(old)!!

        assertTrue(decoded.genreRows.isEmpty())
        assertTrue(decoded.isEmpty)
        assertEquals(42L, decoded.builtAtMs)
        assertEquals("fp", decoded.fingerprint)
    }

    @Test
    fun aCacheFromAnotherCurationVersionOrGarbageIsIgnored() {
        assertNull(MusicCurator.decodeCache("""{"version":2,"quickPicks":[],"builtAtMs":42}"""))
        assertNull(MusicCurator.decodeCache("not json"))
    }

    @Test
    fun aCurationWithOnlyGenreRowsIsNotEmpty() {
        val curation = MusicCuration(
            genreRows = listOf(MusicCuratedGenre("Pop", isNew = false, tracks = listOf(song("alpha"))))
        )

        assertFalse(curation.isEmpty)
    }
}
