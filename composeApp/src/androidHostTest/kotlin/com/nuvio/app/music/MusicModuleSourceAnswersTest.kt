package com.nuvio.app.music

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reading what a module's service answers, and building the calls it is sent. */
class MusicModuleSourceAnswersTest {

    private val service = MusicSourceService(
        moduleId = "web.m", name = "M", base = "https://m.example.com/api", hosts = setOf("m.example.com", "cdn.example.org"),
        resources = setOf("search", "stream", "lyrics", "metadata"), playsSongs = true, hasLyrics = true, hasInfo = true,
        allowDownloads = true, requiresLossless = false, placement = MusicSourcePlacement.AFTER_ADDONS,
        qualityOptions = emptyList(), defaults = mapOf("region" to "us jp"),
    )

    private fun bytes(text: String) = text.toByteArray(Charsets.UTF_8)

    // ---- search rows ----

    @Test
    fun searchRowsAreReadWithDurationsInSecondsOrMilliseconds() {
        val rows = MusicModuleSourceAnswers.tracks(
            bytes(
                """{"tracks": [
                  {"id": "1", "title": "A", "artist": "X", "album": "Al", "duration": 173, "format": "flac", "quality": "LOSSLESS"},
                  {"id": "2", "title": "B", "artist": "Y", "duration": 173000},
                  {"id": "3", "title": "C", "duration": "3:05"},
                  {"id": 4, "title": "D", "duration": 0}
                ]}"""
            ),
            service,
        )
        assertEquals(listOf("1", "2", "3", "4"), rows.map { it.id })
        assertEquals(listOf(173, 173, 185, null), rows.map { it.durationSeconds })
        assertEquals("Al", rows[0].album)
        assertEquals("flac", rows[0].format)
        assertEquals("LOSSLESS", rows[0].quality)
        assertEquals("", rows[2].artist)
    }

    @Test
    fun rowsWithoutAnIdOrTitleAreDroppedAndDuplicatesCollapse() {
        val rows = MusicModuleSourceAnswers.tracks(
            bytes("""[{"title": "no id"}, {"id": "a"}, {"id": ".", "title": "dot"}, {"id": "..", "title": "dots"}, {"id": "ok", "title": "T"}, {"id": "ok", "title": "again"}]"""),
            service,
        )
        // a bare list is accepted too
        assertEquals(listOf("ok"), rows.map { it.id })
        assertEquals("T", rows.single().title)
    }

    @Test
    fun aRowIsCappedInSizeAndInCount() {
        val many = (1..200).joinToString(",") { """{"id": "$it", "title": "T$it"}""" }
        assertEquals(80, MusicModuleSourceAnswers.tracks(bytes("""{"tracks": [$many]}"""), service).size)
        val long = MusicModuleSourceAnswers.tracks(bytes("""{"tracks": [{"id": "1", "title": "${"t".repeat(900)}"}]}"""), service).single()
        assertEquals(300, long.title.length)
        assertTrue(MusicModuleSourceAnswers.tracks(bytes("""{"tracks": [{"id": "${"i".repeat(600)}", "title": "T"}]}"""), service).isEmpty())
    }

    @Test
    fun linksInARowAreKeptOnlyOnTheModulesOwnSites() {
        val row = MusicModuleSourceAnswers.tracks(
            bytes(
                """{"tracks": [
                  {"id": "1", "title": "A", "streamURL": "https://cdn.example.org/a.flac", "artworkURL": "https://m.example.com/a.jpg"},
                  {"id": "2", "title": "B", "streamURL": "https://evil.example.net/a.flac", "artworkURL": "https://evil.example.net/a.jpg"},
                  {"id": "3", "title": "C", "streamURL": "http://m.example.com/a.flac", "artworkURL": "https://10.0.0.1/a.jpg"},
                  {"id": "4", "title": "D", "streamURL": "/relative/a.flac"}
                ]}"""
            ),
            service,
        )
        assertEquals("https://cdn.example.org/a.flac", row[0].streamUrl)
        assertEquals("https://m.example.com/a.jpg", row[0].artworkUrl)
        for (other in row.drop(1)) {
            assertNull(other.id, other.streamUrl)
            assertNull(other.id, other.artworkUrl)
        }
    }

    @Test
    fun answersThatAreNotJsonGiveNoRows() {
        assertTrue(MusicModuleSourceAnswers.tracks(bytes("<html>"), service).isEmpty())
        assertTrue(MusicModuleSourceAnswers.tracks(bytes("""{"tracks": "nope"}"""), service).isEmpty())
        assertTrue(MusicModuleSourceAnswers.tracks(ByteArray(0), service).isEmpty())
    }

    // ---- streams ----

    @Test
    fun aStreamAnswerCarriesItsFormatAndSourceName() {
        val answer = MusicModuleSourceAnswers.stream(
            bytes("""{"url": "https://cdn.example.org/a.flac", "format": "flac", "quality": "LOSSLESS", "mimeType": "audio/flac"}"""), service,
        )
        assertTrue(answer is MusicStreamAnswer.Got)
        val stream = (answer as MusicStreamAnswer.Got).stream
        assertEquals("https://cdn.example.org/a.flac", stream.url)
        assertEquals("flac", stream.format)
        assertEquals("M", stream.sourceName)
        // it plays through the same mime rules the add-on machinery uses
        assertEquals("audio/flac", stream.resolvedMimeType())
    }

    @Test
    fun aProtectedOrEmptyStreamHasNothingToPlay() {
        assertEquals(MusicStreamAnswer.None, MusicModuleSourceAnswers.stream(bytes("""{"url": "https://m.example.com/a", "encrypted": true}"""), service))
        assertEquals(MusicStreamAnswer.None, MusicModuleSourceAnswers.stream(bytes("""{"url": "https://m.example.com/a", "encrypted": "widevine"}"""), service))
        assertEquals(MusicStreamAnswer.None, MusicModuleSourceAnswers.stream(bytes("""{"error": "not here"}"""), service))
        assertTrue(MusicModuleSourceAnswers.stream(bytes("""{"url": "https://m.example.com/a", "encrypted": false}"""), service) is MusicStreamAnswer.Got)
        assertTrue(MusicModuleSourceAnswers.stream(bytes("""{"url": "https://m.example.com/a", "encrypted": "none"}"""), service) is MusicStreamAnswer.Got)
    }

    @Test
    fun aStreamLinkOutsideTheModulesSitesIsRefused() {
        for (link in listOf("https://evil.example.net/a.mp3", "http://m.example.com/a.mp3", "https://127.0.0.1/a.mp3", "https://m.example.com:8443/a", "file:///sdcard/a.mp3", "/relative.mp3")) {
            val answer = MusicModuleSourceAnswers.stream(bytes("""{"url": "$link"}"""), service)
            assertTrue(link, answer is MusicStreamAnswer.Refused)
            assertEquals(link, MusicSourceFailure.BLOCKED_REQUEST, (answer as MusicStreamAnswer.Refused).failure)
        }
        assertTrue(MusicModuleSourceAnswers.stream(bytes("not json"), service) is MusicStreamAnswer.Refused)
    }

    // ---- lyrics and info ----

    @Test
    fun lyricsAreReadTimedFirstThenPlainThenAPlainBody() {
        val synced = MusicModuleSourceAnswers.lyrics(bytes("""{"syncedLyrics": "[00:01.00] hi", "plainLyrics": "hi"}"""))!!
        assertTrue(synced.synced)
        assertEquals("[00:01.00] hi", synced.text)
        val plain = MusicModuleSourceAnswers.lyrics(bytes("""{"plainLyrics": "line one\nline two"}"""))!!
        assertFalse(plain.synced)
        val lrcKey = MusicModuleSourceAnswers.lyrics(bytes("""{"lrc": "[01:02.50] timed"}"""))!!
        assertTrue(lrcKey.synced)
        val body = MusicModuleSourceAnswers.lyrics(bytes("just words\nand more words"))!!
        assertFalse(body.synced)
        val timedBody = MusicModuleSourceAnswers.lyrics(bytes("[00:03.00] timed body"))!!
        assertTrue(timedBody.synced)
        assertNull(MusicModuleSourceAnswers.lyrics(bytes("{}")))
        assertNull(MusicModuleSourceAnswers.lyrics(bytes("""{"error": "no"}""")))
        assertNull(MusicModuleSourceAnswers.lyrics(bytes("   ")))
    }

    @Test
    fun songInfoIsReadByItsNamesAndAliasesAndCleaned() {
        val info = MusicModuleSourceAnswers.info(
            bytes(
                """{"album": "Short n' Sweet", "released": "2024-04-11", "genre": "Pop", "writers": "A, B ,C", "producers": ["P"],
                    "label": "Island", "description": "A song.", "cover": "https://cdn.example.org/c.jpg", "isrc": "USUM72401994"}"""
            ),
            service,
        )!!
        assertEquals("Short n' Sweet", info.album)
        assertEquals("2024-04-11", info.releaseDate)
        assertEquals(listOf("Pop"), info.genres)
        assertEquals(listOf("A", "B", "C"), info.writers)
        assertEquals(listOf("P"), info.producers)
        assertEquals("A song.", info.about)
        assertEquals("https://cdn.example.org/c.jpg", info.coverUrl)
        assertEquals("USUM72401994", info.isrc)
    }

    @Test
    fun songInfoDropsACoverOnAnUndeclaredSiteAndNothingMeansNotKnowing() {
        val info = MusicModuleSourceAnswers.info(bytes("""{"label": "L", "coverUrl": "https://evil.example.net/c.jpg"}"""), service)!!
        assertNull(info.coverUrl)
        assertEquals("L", info.label)
        assertNull(MusicModuleSourceAnswers.info(bytes("{}"), service))
        assertNull(MusicModuleSourceAnswers.info(bytes("""{"coverUrl": "https://evil.example.net/c.jpg"}"""), service))
        assertNull(MusicModuleSourceAnswers.info(bytes("nope"), service))
    }

    @Test
    fun songInfoFromSeveralModulesTakesEachFactFromTheFirstThatKnewIt() {
        val merged = MusicSongInfo.merge(
            listOf(
                "A" to MusicSongInfo(genres = listOf("Pop")),
                "B" to MusicSongInfo(genres = listOf("Disco"), label = "L", about = "text"),
            )
        )!!
        assertEquals(listOf("Pop"), merged.genres)
        assertEquals("L", merged.label)
        assertEquals("text", merged.about)
        assertEquals(listOf("A", "B"), merged.from)
        assertNull(MusicSongInfo.merge(emptyList()))
        assertNull(MusicSongInfo.merge(listOf("A" to MusicSongInfo())))
    }

    // ---- the calls ----

    private val query = MusicSourceQuery("Eastside & more", "benny blanco, Halsey", "Eastside", 173, "dQw4w9WgXcQ")

    @Test
    fun theSearchCallCarriesTheSongTheModulesSettingsAndTheQuality() {
        val url = MusicModuleSourceRequests.searchUrl(service, query, "Eastside benny blanco", "LOSSLESS").toHttpUrl()
        assertEquals("https", url.scheme)
        assertEquals("m.example.com", url.host)
        assertEquals(listOf("api", "search"), url.pathSegments)
        assertEquals("Eastside benny blanco", url.queryParameter("q"))
        assertEquals("Eastside & more", url.queryParameter("title"))
        assertEquals("benny blanco, Halsey", url.queryParameter("artist"))
        assertEquals("Eastside", url.queryParameter("album"))
        assertEquals("173", url.queryParameter("duration"))
        assertEquals("dQw4w9WgXcQ", url.queryParameter("videoId"))
        assertEquals("us jp", url.queryParameter("region"))
        assertEquals("LOSSLESS", url.queryParameter("quality"))
        assertEquals(setOf("q", "title", "artist", "album", "duration", "videoId", "region", "quality"), url.queryParameterNames)
        // an ampersand in a title cannot start a new parameter
        assertTrue(url.toString().contains("Eastside%20%26%20more"))
    }

    @Test
    fun theStreamCallEncodesTheRowIdAsOnePathSegment() {
        val url = MusicModuleSourceRequests.streamUrl(service, "a/b?c#d", "HIGH").toHttpUrl()
        assertEquals(listOf("api", "stream", "a%2Fb%3Fc%23d"), url.encodedPathSegments)
        assertEquals("m.example.com", url.host)
        assertEquals(setOf("region", "quality"), url.queryParameterNames)
        assertNull(url.fragment)
    }

    @Test
    fun theLyricsAndInfoCallsAreTheSongOnly() {
        val lyrics = MusicModuleSourceRequests.lyricsUrl(service, query).toHttpUrl()
        assertEquals(listOf("api", "lyrics"), lyrics.pathSegments)
        assertEquals(setOf("title", "artist", "album", "duration", "videoId", "region"), lyrics.queryParameterNames)
        val info = MusicModuleSourceRequests.infoUrl(service, MusicSourceQuery("T", "A")).toHttpUrl()
        assertEquals(listOf("api", "metadata"), info.pathSegments)
        assertEquals(setOf("title", "artist", "region"), info.queryParameterNames)
        assertNotNull(info.queryParameter("title"))
    }
}
