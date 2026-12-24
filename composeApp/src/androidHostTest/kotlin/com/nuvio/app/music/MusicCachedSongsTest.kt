package com.nuvio.app.music

import androidx.media3.common.util.UnstableApi
import com.nuvio.app.music.engine.data.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@androidx.annotation.OptIn(UnstableApi::class)
class MusicCachedSongsTest {

    private fun song(id: String) = Song(videoId = id, title = "Song $id", artist = "Artist", thumbnailUrl = null)

    // ---- cache key ----

    @Test
    fun progressiveStreamGetsAStableKeyPerVideo() {
        assertEquals(
            "music:abc123:youtube",
            MusicCachedSongs.cacheKeyFor("abc123", sourceName = null, mimeType = "audio/mp4"),
        )
    }

    @Test
    fun addonSourceNameIsPartOfTheKey() {
        assertEquals(
            "music:abc123:Monochrome",
            MusicCachedSongs.cacheKeyFor("abc123", sourceName = "Monochrome", mimeType = "audio/flac"),
        )
    }

    @Test
    fun mimeParametersAreIgnoredForTheKey() {
        assertEquals(
            "music:abc123:youtube",
            MusicCachedSongs.cacheKeyFor("abc123", null, "audio/webm; codecs=opus"),
        )
    }

    @Test
    fun dashManifestsGetNoKey() {
        assertNull(MusicCachedSongs.cacheKeyFor("abc123", null, "application/dash+xml"))
    }

    @Test
    fun hlsManifestsGetNoKey() {
        assertNull(MusicCachedSongs.cacheKeyFor("abc123", null, "application/x-mpegURL"))
    }

    @Test
    fun unknownTypeGetsNoKey() {
        assertNull(MusicCachedSongs.cacheKeyFor("abc123", null, null))
    }

    // ---- whole file ----

    @Test
    fun wholeWhenCachedBytesReachTheContentLength() {
        assertTrue(MusicCachedSongs.isWhole(cachedBytes = 5_000L, contentLength = 5_000L))
        assertTrue(MusicCachedSongs.isWhole(cachedBytes = 6_000L, contentLength = 5_000L))
    }

    @Test
    fun partialFileIsNotWhole() {
        assertFalse(MusicCachedSongs.isWhole(cachedBytes = 4_999L, contentLength = 5_000L))
    }

    @Test
    fun unknownLengthIsNotWhole() {
        assertFalse(MusicCachedSongs.isWhole(cachedBytes = 5_000L, contentLength = -1L))
        assertFalse(MusicCachedSongs.isWhole(cachedBytes = 0L, contentLength = 0L))
    }

    // ---- picking the list ----

    @Test
    fun pickKeepsRecentOrderAndDropsUncachedAndDownloadedSongs() {
        val recents = listOf(song("a"), song("b"), song("c"), song("d"))
        val picked = MusicCachedSongs.pick(
            recents = recents,
            wholeVideoIds = setOf("a", "c", "d"),
            downloadedIds = setOf("d"),
        )
        assertEquals(listOf("a", "c"), picked.map { it.videoId })
    }

    @Test
    fun pickListsEachVideoOnce() {
        val recents = listOf(song("a"), song("a"), song("b"))
        val picked = MusicCachedSongs.pick(recents, setOf("a", "b"), emptySet())
        assertEquals(listOf("a", "b"), picked.map { it.videoId })
    }

    @Test
    fun pickIsEmptyWhenNothingIsWhole() {
        assertTrue(MusicCachedSongs.pick(listOf(song("a")), emptySet(), emptySet()).isEmpty())
    }
}
