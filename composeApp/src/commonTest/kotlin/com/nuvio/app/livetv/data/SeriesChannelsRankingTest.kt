package com.nuvio.app.livetv.data

import com.nuvio.app.features.streams.StreamItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SeriesChannelsRankingTest {
    private val episode = SeriesEpisode(
        videoId = "video",
        season = 1,
        episode = 1,
        title = "Episode",
        durationMs = 60 * 60 * 1000L,
    )

    private fun stream(id: String, name: String, debrid: Boolean = false) = StreamItem(
        name = name,
        url = "https://stream.test/$id",
        addonName = "Test",
        addonId = "test",
        debridResolved = debrid,
    )

    @Test
    fun directHttpLinksPrefer1080pThenHdThenSdAndUnknown() {
        val links = SeriesChannels.playableLinks(
            streams = listOf(
                stream("sd", "SD 480p"),
                stream("unknown", "Stream"),
                stream("720", "HD 720p"),
                stream("1080", "Full HD 1080p"),
            ),
            episode = episode,
            attempt = 0,
            preferSubtitled = true,
        )

        assertEquals(
            listOf("https://stream.test/1080", "https://stream.test/720", "https://stream.test/unknown", "https://stream.test/sd"),
            links.map { it.url },
        )
        assertTrue(links.all { it.hdPreferred })
        assertTrue(links.first().qualityScore > links[1].qualityScore)
    }

    @Test
    fun debridLinksKeepTheirOwnOrderAndAreNotMarkedHdPreferred() {
        val links = SeriesChannels.playableLinks(
            streams = listOf(
                stream("debrid-720", "720p", debrid = true),
                stream("debrid-1080", "1080p", debrid = true),
                stream("direct-720", "720p"),
            ),
            episode = episode,
            attempt = 0,
            preferSubtitled = true,
        )

        // Direct HD wins over debrid links; among debrid copies 1080p stays ahead of 720p.
        assertEquals(
            listOf("https://stream.test/direct-720", "https://stream.test/debrid-1080", "https://stream.test/debrid-720"),
            links.map { it.url },
        )
        assertTrue(links.first().hdPreferred)
        assertFalse(links[1].hdPreferred)
        assertFalse(links[2].hdPreferred)
        assertTrue(links[1].qualityScore > links[2].qualityScore)
    }
}
