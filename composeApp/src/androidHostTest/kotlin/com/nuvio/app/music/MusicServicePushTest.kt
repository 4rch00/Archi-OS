package com.nuvio.app.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MusicServicePushTest {
    @Test
    fun theServicesPlaylistIdIsWhatFollowsTheLastColon() {
        val map = mapOf("Apple Music (US):p.abc123" to "local-1", "someone@x.com:uuid-9" to "local-2")
        assertEquals("p.abc123", MusicServicePush.remotePlaylistId(map, "local-1"))
        assertEquals("uuid-9", MusicServicePush.remotePlaylistId(map, "local-2"))
    }

    @Test
    fun aPlaylistThatCameFromNowhereHasNoRemoteId() {
        assertNull(MusicServicePush.remotePlaylistId(mapOf("a:b" to "local-1"), "local-9"))
    }

    @Test
    fun appleSearchAnswersBecomeSongsWithTheCatalogueId() {
        val body = """{"results":{"songs":{"data":[
            {"id":"1440833","attributes":{"name":"Halo","artistName":"Beyonce","albumName":"I Am... Sasha Fierce","durationInMillis":261000}},
            {"id":"","attributes":{"name":"No id"}},
            {"id":"77","attributes":{"artistName":"No title"}}
        ]}}}"""
        val songs = parseAppleSongs(body)
        assertEquals(1, songs.size)
        assertEquals("1440833", songs[0].videoId)
        assertEquals("Halo", songs[0].title)
        assertEquals("4:21", songs[0].durationText)
        assertEquals("I Am... Sasha Fierce", songs[0].albumName)
    }

    @Test
    fun tidalSearchAnswersBecomeSongsWithTheTrackId() {
        val body = """{"items":[
            {"id":59727856,"title":"Halo","version":"Live","duration":261,"artists":[{"name":"Beyonce"},{"name":"Guest"}],"album":{"title":"Live At Roseland"}},
            {"id":5,"title":"Plain","duration":200,"artist":{"name":"Solo"}}
        ]}"""
        val songs = parseTidalTracks(body)
        assertEquals(2, songs.size)
        assertEquals("59727856", songs[0].videoId)
        assertEquals("Halo (Live)", songs[0].title)
        assertEquals("Beyonce, Guest", songs[0].artist)
        assertEquals("Solo", songs[1].artist)
        assertEquals("3:20", songs[1].durationText)
    }

    @Test
    fun anAnswerThatIsNotJsonGivesNoSongs() {
        assertEquals(0, parseAppleSongs("<html>").size)
        assertEquals(0, parseTidalTracks("").size)
    }
}
