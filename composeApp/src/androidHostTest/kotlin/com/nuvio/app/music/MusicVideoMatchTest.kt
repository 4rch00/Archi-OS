package com.nuvio.app.music

import com.nuvio.app.music.engine.data.innertube.InnertubeParser
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.music.engine.data.sources.TrackMatcher
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json

class MusicVideoMatchTest {
    private fun song(id: String, title: String, artist: String, duration: String?, video: Boolean = true) =
        Song(videoId = id, title = title, artist = artist, thumbnailUrl = null, durationText = duration, isVideo = video)

    private val target = TrackMatcher.targetOf(
        song("audio1", "KAWASAKI (with Big Sean)", "ONE OR EIGHT, Big Sean", "2:07", video = false)
    )

    @Test
    fun aVideoOnTheActsOwnChannelIsFoundEvenWhenItsLongerThanTheSong() {
        val found = TrackMatcher.bestVideoFor(
            listOf(
                song("v0", "KAWASAKI (Karaoke)", "Some Channel", "2:10"),
                song("v1", "ONE OR EIGHT - KAWASAKI (with Big Sean) [Official Music Video]", "ONE OR EIGHT Official", "3:05"),
            ),
            target,
        )
        assertEquals("v1", found?.videoId)
    }

    @Test
    fun theChannelNameNeedNotMatchTheCreditWordForWord() {
        val found = TrackMatcher.bestVideoFor(
            listOf(song("v1", "KAWASAKI (Official Video)", "ONEOREIGHT", "2:50")),
            target,
        )
        assertEquals("v1", found?.videoId)
    }

    @Test
    fun aCoverOrAnotherSongWithTheSameActIsNotTaken() {
        assertNull(
            TrackMatcher.bestVideoFor(
                listOf(
                    song("v1", "KAWASAKI (Live)", "ONE OR EIGHT", "2:20"),
                    song("v2", "Another Song", "ONE OR EIGHT", "2:07"),
                    song("v3", "KAWASAKI", "Random Cover Guy", "2:07"),
                ),
                target,
            )
        )
    }

    @Test
    fun aLongerTitleThatContainsTheSongsIsADifferentSong() {
        val getBack = TrackMatcher.targetOf(song("a1", "Get Back", "Mario, Chris Brown", "3:42", video = false))
        val videos = listOf(
            song("tiVideo", "Get Back Up", "T.I., Chris Brown", "3:42"),
            song("marioVideo", "Get Back", "Mario", "3:46"),
        )
        // the ordinary matcher lets "Get Back Up" through because the titles contain one another
        assertEquals("marioVideo", TrackMatcher.bestVideo(videos, getBack)?.videoId)
        assertNull(TrackMatcher.bestVideo(videos.take(1), getBack))
        assertNull(TrackMatcher.bestVideoFor(videos.take(1), getBack))
    }

    @Test
    fun anotherSingersSongOfTheSameTitleAndLengthIsNotTaken() {
        val getBack = TrackMatcher.targetOf(song("a1", "Get Back", "Mario, Chris Brown", "3:43", video = false))
        val other = listOf(song("akUBE_UaVj4", "Get Back (ASAP)", "Alexandra Stan", "3:42"))
        assertNull(TrackMatcher.bestVideo(other, getBack))
        assertNull(TrackMatcher.bestVideoFor(other, getBack))
    }

    @Test
    fun aFanUploadThatNamesTheActInItsTitleIsNotTaken() {
        val getBack = TrackMatcher.targetOf(song("a1", "Get Back", "Mario, Chris Brown", "3:43", video = false))
        val fan = listOf(song("2y1s03Tk-ys", "Get Back - Mario ft. Chris Brown", "YourFavoriteMusicLounge", "3:43"))
        assertNull(TrackMatcher.bestVideo(fan, getBack))
        assertNull(TrackMatcher.bestVideoFor(fan, getBack))
    }

    @Test
    fun theOfficialKawasakiVideosAreMatchedClosestLengthFirst() {
        val rows = listOf(
            song("D6cIP13i1Rg", "KAWASAKI (with Big Sean)", "Big Sean & ONE OR EIGHT", "2:29"),
            song("so6KnAoFzeQ", "ONE OR EIGHT - KAWASAKI (Slowed+Reverb)", "TUOSlowedMusic", "3:03"),
            song("SP1Ds-p31ng", "KAWASAKI (with Big Sean)", "Big Sean & ONE OR EIGHT", "2:14"),
        )
        val solo = TrackMatcher.targetOf(song("FFDPyDqle1Y", "KAWASAKI (with Big Sean)", "ONE OR EIGHT", "2:07", video = false))
        assertEquals(listOf("SP1Ds-p31ng", "D6cIP13i1Rg"), TrackMatcher.looserVideos(rows, solo).map { it.videoId })
        assertEquals(setOf("SP1Ds-p31ng", "D6cIP13i1Rg"), TrackMatcher.videos(rows, solo).map { it.videoId }.toSet())
    }

    @Test
    fun onlyAnUploadYouTubeCallsOfficialOrTheActsOwnChannelCounts() {
        val asked = song("a1", "Song", "Act", "3:00", video = false).copy(artistId = "UCact")
        val elsewhere = song("v1", "Song", "Act", "3:00").copy(artistId = "UCother")
        val own = elsewhere.copy(artistId = "UCact")
        assertTrue(TrackMatcher.isOfficialVideo("MUSIC_VIDEO_TYPE_OMV", elsewhere, asked))
        assertFalse(TrackMatcher.isOfficialVideo("MUSIC_VIDEO_TYPE_UGC", elsewhere, asked))
        assertTrue(TrackMatcher.isOfficialVideo("MUSIC_VIDEO_TYPE_UGC", own, asked))
        assertFalse(TrackMatcher.isOfficialVideo("MUSIC_VIDEO_TYPE_ATV", own, asked))
        assertFalse(TrackMatcher.isOfficialVideo(null, elsewhere, asked.copy(artistId = null)))
    }

    @Test
    fun theUploadsLabelIsReadOffItsOwnRow() {
        fun row(id: String, type: String) =
            """{"playlistPanelVideoRenderer":{"videoId":"$id","navigationEndpoint":{"watchEndpoint":{"watchEndpointMusicSupportedConfigs":{"watchEndpointMusicConfig":{"musicVideoType":"$type"}}}}}}"""
        val root = Json.parseToJsonElement(
            """{"contents":[${row("other", "MUSIC_VIDEO_TYPE_OMV")},${row("FFDPyDqle1Y", "MUSIC_VIDEO_TYPE_ATV")}]}"""
        )
        assertEquals("MUSIC_VIDEO_TYPE_ATV", InnertubeParser.parseUploadType(root, "FFDPyDqle1Y"))
        assertNull(InnertubeParser.parseUploadType(root, "missing"))
    }

    @Test
    fun aShortFilmIsFoundForItsSongWhenItsLabeledOfficial() {
        val asked = song("addon:x:1", "Thriller", "Michael Jackson", "5:59", video = false)
        val thriller = TrackMatcher.targetOf(asked)
        // what YouTube Music's video search answers
        val rows = listOf(
            song("sOnqjkJTMaA", "Thriller", "Michael Jackson", "13:42"),
            song("4V90AmXnguw", "Thriller", "Michael Jackson", "3:22"),
            song("xgMb_WDypEg", "Michael Jackson - Thriller (Lyrics)", "LyricLandia", "5:58"),
            song("oRdxUFDoQe0", "Beat It", "Michael Jackson", "4:59"),
            song("live", "Thriller (Live)", "Michael Jackson", "9:00"),
            song("album", "Thriller", "Michael Jackson", "42:19"),
        )
        // the short cut does not take the film's place
        assertTrue(TrackMatcher.videos(rows, thriller).isEmpty())
        assertTrue(TrackMatcher.looserVideos(rows, thriller).isEmpty())
        val found = TrackMatcher.anyLengthVideos(rows, thriller)
        assertEquals(listOf("sOnqjkJTMaA", "4V90AmXnguw"), found.map { it.videoId })
        assertTrue(TrackMatcher.isLabeledOfficial("MUSIC_VIDEO_TYPE_OMV", found.first(), asked))
        assertFalse(TrackMatcher.isLabeledOfficial("MUSIC_VIDEO_TYPE_UGC", found.first(), asked))
        // watched, but never played as the song's sound
        assertFalse(TrackMatcher.closeInLength(asked, found.first()))
    }

    @Test
    fun onlyTheSameEditTakesAnotherCopysTiming() {
        val addon = song("addon:x:1", "Thriller", "Michael Jackson", "5:59", video = false)
        assertTrue(TrackMatcher.sameLength(addon, addon.copy(videoId = "a", durationText = "5:58")))
        assertFalse(TrackMatcher.sameLength(addon, addon.copy(videoId = "b", durationText = "5:13")))
        assertFalse(TrackMatcher.sameLength(addon, addon.copy(videoId = "c", durationText = null)))
    }

    @Test
    fun anOfficialAudioUploadIsNotAVideo() {
        val asked = song("a1", "Baby Be Mine", "Michael Jackson", "4:20", video = false)
        val still = song("O3tnOVideSo", "Baby Be Mine (Audio)", "Michael Jackson", "4:23")
        assertFalse(TrackMatcher.isOfficialVideo("MUSIC_VIDEO_TYPE_OMV", still, asked))
        assertFalse(TrackMatcher.isOfficialVideo("MUSIC_VIDEO_TYPE_OMV", still.copy(title = "P.Y.T. (Official Audio)"), asked))
        assertTrue(TrackMatcher.isOfficialVideo("MUSIC_VIDEO_TYPE_OMV", still.copy(title = "Bad (Official Video)"), asked))
    }

    @Test
    fun aVideoFarLongerThanTheSongIsRuledOut() {
        assertNull(
            TrackMatcher.bestVideoFor(
                listOf(song("v1", "KAWASAKI", "ONE OR EIGHT", "9:59")),
                target,
            )
        )
    }
}
