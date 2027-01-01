package com.nuvio.app.features.seerr

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SeerrTest {
    private val json = Json { ignoreUnknownKeys = true }
    private fun standing(text: String, series: Boolean) = standingOf(json.decodeFromString(SeerrDetails.serializer(), text), series)

    @Test
    fun aTitleIsFoundWithoutAKeyForTmdb() {
        val answer = json.decodeFromString(SeerrSearch.serializer(), """{"page":1,"results":[{"id":7,"mediaType":"movie"},{"id":64,"mediaType":"tv","mediaInfo":null}]}""")
        assertEquals(64, numberIn(answer, series = true))
        assertEquals(null, numberIn(SeerrSearch(), series = false))
    }

    @Test
    fun aFilmCanBeRequestedOnlyWhileNobodyHasIt() {
        assertEquals(SeerrStanding.Missing(emptyList(), false), standing("""{"id": 1}""", false))
        assertEquals(SeerrStanding.Missing(emptyList(), false), standing("""{"mediaInfo": {"status": 1}}""", false))
        assertEquals(SeerrStanding.Missing(emptyList(), false), standing("""{"mediaInfo": {"status": 1, "requests": [{"status": 3}]}}""", false))
        assertEquals(SeerrStanding.Requested(SeerrProgress(SeerrStage.WAITING)), standing("""{"mediaInfo": {"status": 2, "requests": [{"status": 1}]}}""", false))
        assertEquals(SeerrStanding.Available, standing("""{"mediaInfo": {"status": 5}}""", false))
    }

    @Test
    fun aSeriesOffersOnlyTheSeasonsThatAreLeft() {
        val seasons = """"seasons": [{"seasonNumber": 0}, {"seasonNumber": 1}, {"seasonNumber": 2}, {"seasonNumber": 3}]"""
        assertEquals(SeerrStanding.Missing(listOf(1, 2, 3), false), standing("{$seasons}", true))
        val partly = """{$seasons, "mediaInfo": {"status": 4, "seasons": [{"seasonNumber": 1, "status": 5}], "requests": [{"status": 2, "seasons": [{"seasonNumber": 2, "status": 2}]}]}}"""
        assertEquals(SeerrStanding.Missing(listOf(3), true), standing(partly, true))
        assertEquals(SeerrStanding.Available, standing("""{$seasons, "mediaInfo": {"status": 5}}""", true))
    }

    @Test
    fun addressAndSessionAreReadAsPeopleTypeThem() {
        assertEquals(listOf("https://seerr.example.com", "http://seerr.example.com"), seerrAddresses(" seerr.example.com/ "))
        assertEquals(listOf("http://10.0.0.5:5055"), seerrAddresses("http://10.0.0.5:5055/login"))
        assertEquals("s%3Aabc.def", sessionIn("connect.sid=s%3Aabc.def; Path=/; HttpOnly"))
        assertNull(sessionIn("other=1"))
    }

    @Test
    fun aRequestSaysHowFarItIs() {
        val loading = SeerrMedia(status = 3, downloadStatus = listOf(SeerrLoad(1000.0, 250.0, "01:12:30")))
        assertEquals(SeerrProgress(SeerrStage.LOADING, 75, 73), progressOf(loading, 2))
        assertEquals(SeerrProgress(SeerrStage.LOOKING), progressOf(SeerrMedia(status = 3), 2))
        assertEquals(SeerrProgress(SeerrStage.READY), progressOf(SeerrMedia(status = 5), 2))
        assertEquals(SeerrProgress(SeerrStage.GONE), progressOf(SeerrMedia(status = 6), 2))
        assertEquals(SeerrProgress(SeerrStage.GONE), progressOf(SeerrMedia(status = 1), 5))
        assertEquals(1563, minutesIn("1.02:02:04"))
    }
}
