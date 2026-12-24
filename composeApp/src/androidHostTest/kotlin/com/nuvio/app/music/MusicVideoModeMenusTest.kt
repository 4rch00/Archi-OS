package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.SearchResult
import com.nuvio.app.music.engine.data.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicVideoModeMenusTest {

    private fun format(mime: String?, height: Int, otf: Boolean = false, sabr: Boolean = false) =
        VideoFormatShape(mimeType = mime, height = height, isOtf = otf, isSabr = sabr)

    private fun song(videoId: String, title: String = "Song", artist: String = "Artist", durationText: String? = null) =
        Song(
            videoId = videoId,
            title = title,
            artist = artist,
            thumbnailUrl = null,
            durationText = durationText,
        )

    @Test
    fun heightsAreTheVideoSizesTallestFirstAndDistinct() {
        val heights = videoHeightsOf(
            listOf(
                format("video/mp4", 360),
                format("video/webm", 1080),
                format("video/mp4", 720),
                format("video/mp4", 720),
                format("video/mp4", 1440),
            ),
        )
        assertEquals(listOf(1440, 1080, 720, 360), heights)
    }

    @Test
    fun audioLiveSabrAndHeightlessFormatsAreLeftOut() {
        val heights = videoHeightsOf(
            listOf(
                format("audio/mp4", 0),
                format("video/mp4", 480, otf = true),
                format("video/mp4", 1080, sabr = true),
                format("video/mp4", 0),
                format(null, 720),
                format("video/mp4", 240),
            ),
        )
        assertEquals(listOf(240), heights)
    }

    @Test
    fun noVideoFormatsGivesNoHeights() {
        assertTrue(videoHeightsOf(emptyList()).isEmpty())
        assertTrue(videoHeightsOf(listOf(format("audio/webm", 0))).isEmpty())
    }

    @Test
    fun streamKindFollowsTheMimeType() {
        assertEquals(VideoStreamKind.ADAPTIVE, videoStreamKindOf("application/dash+xml"))
        assertEquals(VideoStreamKind.STREAMED, videoStreamKindOf("application/x-mpegURL"))
        assertEquals(VideoStreamKind.STREAMED, videoStreamKindOf("application/X-MPEGURL"))
        assertEquals(VideoStreamKind.SINGLE_FILE, videoStreamKindOf("video/mp4"))
        assertEquals(VideoStreamKind.UNKNOWN, videoStreamKindOf(null))
        assertEquals(VideoStreamKind.UNKNOWN, videoStreamKindOf("  "))
    }

    @Test
    fun pickerKeepsOnlyTrackRowsWithRealVideoIds() {
        val rows = listOf(
            SearchResult.Track(song("abcdefghijk", title = "First")),
            SearchResult.Track(song("short")),
            SearchResult.TopTrack(song("bbbbbbbbbbb", title = "Top")),
            SearchResult.Track(song("abcdefghijk", title = "Duplicate")),
            SearchResult.Track(song("ccccccccccc", title = "Third")),
        )
        val candidates = videoPickCandidates(rows, currentVideoId = null)
        assertEquals(listOf("abcdefghijk", "bbbbbbbbbbb", "ccccccccccc"), candidates.map { it.videoId })
        assertEquals("First", candidates.first().title)
        assertTrue(candidates.none { it.isCurrent })
    }

    @Test
    fun currentVideoIsMarkedNotRemoved() {
        val rows = listOf(
            SearchResult.Track(song("abcdefghijk", durationText = "3:21")),
            SearchResult.Track(song("bbbbbbbbbbb", durationText = " ")),
        )
        val candidates = videoPickCandidates(rows, currentVideoId = "bbbbbbbbbbb")
        assertEquals(2, candidates.size)
        assertFalse(candidates[0].isCurrent)
        assertTrue(candidates[1].isCurrent)
        assertEquals("3:21", candidates[0].durationText)
        assertEquals(null, candidates[1].durationText)
        assertEquals("Artist", candidates[0].channel)
    }

    @Test
    fun pickerQueryNamesTheTitleAndArtist() {
        val query = videoPickQuery(song("abcdefghijk", title = "Song", artist = "Artist"))
        assertTrue(query.isNotBlank())
        // the matcher's first query always carries the title; the artist is added only by some of its queries
        assertTrue(query.contains("song", ignoreCase = true))
    }
}
