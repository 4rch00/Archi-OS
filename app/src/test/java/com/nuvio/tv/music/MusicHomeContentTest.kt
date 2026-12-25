package com.nuvio.tv.music

import com.music.bitchord.data.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicHomeContentTest {
    private fun song(
        id: String,
        title: String = "Song $id",
        artist: String = "Artist",
        thumb: String? = "https://img/$id",
        video: Boolean = false,
    ) = Song(videoId = id, title = title, artist = artist, thumbnailUrl = thumb, isVideo = video)

    private fun songs(count: Int, prefix: String = "s", artist: String = "Artist") =
        (1..count).map { song("$prefix$it", artist = artist) }

    private fun listen(id: String, plays: Int, last: Long = 0L, title: String = "Track $id") =
        MusicTrackListen(videoId = id, title = title, artist = "Artist", plays = plays, lastPlayedMs = last)

    private fun release(browseId: String, video: String? = null) = MusicRelease(
        title = "Album $browseId",
        artist = "Artist",
        year = 2026,
        thumbnailUrl = "https://img/$browseId",
        browseId = browseId,
        videoId = video
    )

    @Test
    fun mostPlayedRanksByPlaysThenByWhatWasHeardLast() {
        val listens = listOf(
            listen("aaaaaaaaaaa", plays = 5, last = 10),
            listen("bbbbbbbbbbb", plays = 9, last = 5),
            listen("ccccccccccc", plays = 5, last = 20),
            listen("ddddddddddd", plays = 1, last = 99),
        )
        val result = mostPlayedSongs(listens, emptyMap())
        assertEquals(listOf("bbbbbbbbbbb", "ccccccccccc", "aaaaaaaaaaa"), result.map { it.videoId })
    }

    @Test
    fun mostPlayedNeedsThreeSongsHeardTwiceOrMore() {
        val two = listOf(listen("a", 4), listen("b", 3), listen("c", 1))
        assertTrue(mostPlayedSongs(two, emptyMap()).isEmpty())
        assertTrue(mostPlayedSongs(emptyList(), emptyMap()).isEmpty())
    }

    @Test
    fun listenedSongsTakeTheLibraryCoverOrAYoutubeThumbnail() {
        val known = knownHomeSongs(listOf(song("lib", thumb = "https://library/cover")))
        val listens = listOf(
            listen("lib", 4),
            listen("abcdefghijk", 3),
            listen("/storage/music/file.mp3", 2),
        )
        val result = mostPlayedSongs(listens, known)
        assertEquals("https://library/cover", result[0].thumbnailUrl)
        assertEquals("https://i.ytimg.com/vi/abcdefghijk/hqdefault.jpg", result[1].thumbnailUrl)
        assertNull(result[2].thumbnailUrl)
    }

    @Test
    fun knownSongsKeepTheFirstOneSeen() {
        val known = knownHomeSongs(
            listOf(song("x", thumb = "first")),
            listOf(song("x", thumb = "second"), song(" ", thumb = "blank"))
        )
        assertEquals(1, known.size)
        assertEquals("first", known.getValue("x").thumbnailUrl)
    }

    @Test
    fun historyIsNewestFirstAndSkipsSongsWithNoTime() {
        val listens = listOf(
            listen("a", 1, last = 100),
            listen("b", 1, last = 300),
            listen("c", 1, last = 200),
            listen("d", 1, last = 0),
        )
        assertEquals(listOf("b", "c", "a"), historySongs(listens, emptyMap()).map { it.videoId })
    }

    @Test
    fun historyNeedsThreeSongs() {
        assertTrue(historySongs(listOf(listen("a", 1, 5), listen("b", 1, 6)), emptyMap()).isEmpty())
    }

    @Test
    fun liveShowsKeepOnlyLivePerformanceVideos() {
        val videos = listOf(
            song("v1", title = "Artist - Song (Live at Wembley)", video = true),
            song("v2", title = "Artist - Song (Official Video)", video = true),
            song("v3", title = "Tiny Desk Concert", video = true),
            song("v4", title = "Unplugged session", video = true),
            song("v5", title = "Live Forever", video = false),
        )
        assertEquals(listOf("v1", "v3", "v4"), liveShowSongs(videos).map { it.videoId })
    }

    @Test
    fun liveShowsNeedThree() {
        val videos = listOf(
            song("v1", title = "Song (Live)", video = true),
            song("v2", title = "Other (Live)", video = true),
        )
        assertTrue(liveShowSongs(videos).isEmpty())
    }

    @Test
    fun newReleasesDropBlankAndRepeatedOnes() {
        val list = listOf(release("a"), release("a"), release("b").copy(title = " "), release("c"))
        assertEquals(listOf("a", "c"), newReleases(list).map { it.browseId })
    }
}
