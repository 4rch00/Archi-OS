package com.nuvio.tv.livetv.ondemand

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnDemandPlaybackTest {
    private fun episode(season: Int, number: Int, title: String = "Episode $number") = VodEpisode(
        season = season,
        episode = number,
        id = "ep-$season-$number",
        ext = "mp4",
        title = title,
        plot = "Plot $season-$number",
        image = "https://img/$season-$number.jpg",
        url = "https://cdn/$season-$number.mp4"
    )

    @Test
    fun providerEpisodesBecomeSortedPlayableVideos() {
        val videos = providerEpisodeVideos(
            contentId = "nuviovod:series:pl:show",
            episodes = listOf(episode(2, 1), episode(1, 3), episode(1, 1))
        )

        assertEquals(listOf(1 to 1, 1 to 3, 2 to 1), videos.map { it.season to it.episode })
        assertEquals("nuviovod:series:pl:show:1:1", videos.first().id)
        assertEquals("https://img/1-1.jpg", videos.first().thumbnail)
        assertEquals("Plot 1-1", videos.first().overview)
        assertEquals(true, videos.first().available)
    }

    @Test
    fun findEpisodeMatchesExactThenSingleSeasonEpisodeNumber() {
        val multi = listOf(episode(1, 1), episode(2, 1))
        assertEquals(2 to 1, findVodEpisode(multi, 2, 1)?.let { it.season to it.episode })
        assertNull(findVodEpisode(multi, 2, 5))
        assertNull(findVodEpisode(multi, 3, 1))

        val single = listOf(episode(1, 1), episode(1, 2))
        assertEquals(1 to 2, findVodEpisode(single, 2, 2)?.let { it.season to it.episode })
        assertEquals(1 to 1, findVodEpisode(single, null, null)?.let { it.season to it.episode })
        assertNull(findVodEpisode(emptyList(), 1, 1))
    }

    @Test
    fun nextEpisodeMovesAcrossSeasonsAndSkipsExcludedSeasons() {
        val episodes = listOf(episode(1, 1), episode(1, 2), episode(2, 1))
        assertEquals(1 to 2, nextProviderEpisode(episodes, 1, 1)?.let { it.season to it.episode })
        assertEquals(2 to 1, nextProviderEpisode(episodes, 1, 2)?.let { it.season to it.episode })
        assertNull(nextProviderEpisode(episodes, 2, 1))
        assertNull(nextProviderEpisode(episodes, 1, 2, excludedSeasons = setOf(2)))
        assertEquals(1 to 1, nextProviderEpisode(episodes, null, null)?.let { it.season to it.episode })
    }

    @Test
    fun remainingEpisodesCountsUnwatchedProviderEpisodes() {
        val episodes = listOf(episode(1, 1), episode(1, 2), episode(2, 1))
        assertEquals(2, remainingProviderEpisodes(episodes, setOf(1 to 1)))
        assertEquals(0, remainingProviderEpisodes(episodes, setOf(1 to 1, 1 to 2, 2 to 1)))
        assertEquals(3, remainingProviderEpisodes(episodes, emptySet()))
    }

    @Test
    fun providerPlaybackStreamIsTaggedForProviderBingeGroup() {
        val stream = onDemandPlaybackStream(
            OnDemandPlay.Resolved(
                url = "https://cdn/ep.mp4",
                title = "Show · S1E2",
                poster = "https://img/poster.jpg",
                episodeTitle = "Episode Two"
            )
        )

        assertEquals("https://cdn/ep.mp4", stream.url)
        assertEquals(OnDemandStreams.GROUP_NAME, stream.addonName)
        assertEquals(OnDemandStreams.GROUP_NAME, stream.name)
        assertEquals(OnDemandStreams.BINGE_GROUP, stream.behaviorHints?.bingeGroup)
        assertTrue(stream.playableHintForTest())
    }

    private fun com.nuvio.tv.domain.model.Stream.playableHintForTest(): Boolean =
        getStreamUrl() == url && !isTorrent() && !isExternal()
}
