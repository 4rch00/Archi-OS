package com.nuvio.app.music

import com.nuvio.app.music.engine.data.sources.MusicBrainzVideos
import com.nuvio.app.music.engine.data.sources.TrackMatcher
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MusicBrainzVideosTest {
    private val target = TrackMatcher.Target(title = "KAWASAKI (with Big Sean)", artist = "ONE OR EIGHT, Big Sean", durationSec = 127)

    private val search = """
        {"created":"2026-12-24T00:00:00.000Z","count":3,"offset":0,"recordings":[
          {"id":"aaa","score":100,"title":"KAWASAKI","length":152000,"video":true,
           "artist-credit":[{"name":"ONE OR EIGHT","joinphrase":" feat. ","artist":{"id":"x","name":"ONE OR EIGHT"}},
                            {"name":"Big Sean","joinphrase":"","artist":{"id":"y","name":"Big Sean"}}]},
          {"id":"bbb","score":100,"title":"KAWASAKI","length":127000,"video":null,
           "artist-credit":[{"name":"ONE OR EIGHT","joinphrase":"","artist":{"id":"x","name":"ONE OR EIGHT"}}]},
          {"id":"ccc","score":95,"title":"KAWASAKI (live)","video":true,
           "artist-credit":[{"name":"ONE OR EIGHT","joinphrase":"","artist":{"id":"x","name":"ONE OR EIGHT"}}]}
        ]}
    """.trimIndent()

    @Test
    fun recordingsAreReadWithTheirVideoFlagAndCredit() {
        val rows = MusicBrainzVideos.parseRecordings(search)
        assertEquals(listOf("aaa", "bbb", "ccc"), rows.map { it.id })
        assertTrue(rows[0].video)
        assertEquals(false, rows[1].video)
        assertEquals("ONE OR EIGHT feat. Big Sean", rows[0].artist)
        assertEquals(152, rows[0].lengthSec)
        assertNull(rows[2].lengthSec)
    }

    @Test
    fun onlyTheSongsOwnVideoRecordingIsPicked() {
        // bbb is not flagged as a video and ccc is a live take
        val picked = MusicBrainzVideos.pick(MusicBrainzVideos.parseRecordings(search), target)
        assertEquals(listOf("aaa"), picked.map { it.id })
    }

    @Test
    fun aBrokenAnswerIsNothing() {
        assertTrue(MusicBrainzVideos.parseRecordings("not json").isEmpty())
        assertTrue(MusicBrainzVideos.parseRecordings("{}").isEmpty())
        assertTrue(MusicBrainzVideos.youtubeVideoIds("nope").isEmpty())
    }

    @Test
    fun theQueryAsksForVideosOfThisTitleAndArtist() {
        val query = MusicBrainzVideos.searchQuery(target)
        assertEquals("recording:\"kawasaki\" AND artist:\"one or eight\" AND video:true", query)
        assertNull(MusicBrainzVideos.searchQuery(TrackMatcher.Target(title = "")))
    }

    @Test
    fun youtubeLinksGiveTheirVideoId() {
        assertEquals("dQw4w9WgXcQ", MusicBrainzVideos.youtubeIdOf("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", MusicBrainzVideos.youtubeIdOf("https://youtube.com/watch?feature=share&v=dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", MusicBrainzVideos.youtubeIdOf("https://youtu.be/dQw4w9WgXcQ?t=4"))
        assertEquals("dQw4w9WgXcQ", MusicBrainzVideos.youtubeIdOf("https://www.youtube.com/embed/dQw4w9WgXcQ"))
        // YouTube Music's own pages and other sites are not music-video links
        assertNull(MusicBrainzVideos.youtubeIdOf("https://music.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertNull(MusicBrainzVideos.youtubeIdOf("https://vimeo.com/123456789"))
        assertNull(MusicBrainzVideos.youtubeIdOf("https://www.youtube.com/channel/UCwwBJHxlinPZ6cHS6UzQ7Ig"))
    }

    @Test
    fun aLookupGivesTheVideoIdsItsLinksPointTo() {
        val body = """
            {"id":"aaa","relations":[
              {"type":"streaming","target-type":"url","url":{"id":"1","resource":"https://music.youtube.com/watch?v=AAAAAAAAAAA"}},
              {"type":"free streaming","target-type":"url","url":{"id":"2","resource":"https://www.youtube.com/watch?v=FFDPyDqle1Y"}},
              {"type":"free streaming","target-type":"url","url":{"id":"3","resource":"https://www.youtube.com/watch?v=FFDPyDqle1Y"}},
              {"type":"official homepage","target-type":"url","url":{"id":"4","resource":"https://example.com/"}}
            ]}
        """.trimIndent()
        assertEquals(listOf("FFDPyDqle1Y"), MusicBrainzVideos.youtubeVideoIds(body))
    }
}
