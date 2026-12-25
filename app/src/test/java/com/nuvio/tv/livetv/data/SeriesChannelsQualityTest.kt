package com.nuvio.tv.livetv.data

import android.app.Application
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.Subtitle
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, manifest = Config.NONE, sdk = [34])
class SeriesChannelsQualityTest {
    private val episode = SeriesEpisode(
        videoId = "tt1:1:1", season = 1, episode = 1, title = "Pilot", durationMs = 3_600_000L
    )

    private fun stream(
        label: String,
        path: String,
        subs: Boolean = false,
        debrid: Boolean = false,
        qualityValue: Int = -1,
        addonName: String = "PenguPlay"
    ): Stream = Stream(
        name = label,
        title = label,
        description = label,
        url = "https://streams.test$path",
        ytId = null,
        infoHash = if (debrid) "hash$path" else null,
        fileIdx = null,
        externalUrl = null,
        behaviorHints = null,
        addonName = addonName,
        addonLogo = null,
        qualityValue = qualityValue,
        subtitles = if (subs) {
            listOf(Subtitle("1", "https://streams.test/subs.vtt", "en", "Test", null))
        } else emptyList()
    )

    @Test
    fun conflictingShowAndEpisodeAreRemovedBeforeRanking() = runBlocking {
        val expected = episode.copy(parentTitle = "Sister, Sister", season = 6, episode = 12, videoId = "tt0108927:6:12")
        val sources = listOf(
            stream("Sister.Wives.S06E12.1080p", "/wrongShow"),
            stream("Sister Wives", "/wrongTitle"),
            stream("1080p", "/Sister.Wives.S06E12.mkv?token=example"),
            stream("Sister Sister S06E11 1080p", "/previous"),
            stream("Sister Sister S05E12 1080p", "/wrongSeason"),
            stream("Sister.Sister.1994.S06E12.720p", "/correct"),
            stream("SD", "/unknown")
        )
        val links = SeriesChannels.playableLinks(listOf(AddonStreams("Test", null, sources)), expected, 0, null)
        assertEquals(listOf("correct", "unknown"), links.map { it.url.substringAfterLast('/') })
    }

    @Test
    fun matchingEpisodeOutranksAmbiguousLinksAndUnrelatedShowIsRejected() = runBlocking {
        val expected = episode.copy(parentTitle = "Sister, Sister", parentId = "tt0108927", season = 6,
            episode = 1, videoId = "tt0108927:6:1")
        val sources = listOf(
            stream("1000-lb Sisters S06E01 1080p", "/wrong"),
            stream("1000-lb Sisters", "/wrong-plain-title"),
            stream("1080p", "/1000-lb%20Sisters.S06E01.mkv?token=example"),
            stream("1080p", "/ambiguous", subs = true),
            stream("Sister.Sister.S06E01.720p", "/correct")
        )
        val links = SeriesChannels.playableLinks(listOf(AddonStreams("Test", null, sources)), expected, 0, null)
        assertEquals(listOf("correct", "ambiguous"), links.map { it.url.substringAfterLast('/') })
    }

    @Test
    fun showingsAreScopedToChannelParentEpisodeAndClock() {
        val slot = SeriesShowing("channel", 100L, episode.copy(parentId = "tt1"))
        assertEquals(4, setOf(slot, slot.copy(startMs = 200L), slot.copy(channelKey = "other"),
            slot.copy(episode = slot.episode.copy(parentId = "tt2"))).size)
        assertEquals(200L, SeriesPlaybackPolicy.target(now = 190L, requested = 200L))
        assertEquals(410L, SeriesPlaybackPolicy.target(now = 410L, requested = 200L))
    }

    @Test
    fun filenameConflictsOverrideGenericLabelsButPacksAndMoviesRemainEligible() {
        val hints = com.nuvio.tv.domain.model.StreamBehaviorHints(null, null, null, null,
            filename = "Sister.Wives.S01E01.mkv")
        val expected = episode.copy(parentTitle = "Sister, Sister")
        val source = stream("HD", "/stream").copy(behaviorHints = hints)
        assertEquals(false, SeriesPlaybackPolicy.accepts(expected, source))
        assertEquals(true, SeriesPlaybackPolicy.accepts(expected.copy(season = null, episode = null), source))
        assertEquals(true, SeriesPlaybackPolicy.accepts(expected, stream("Sister Sister S01E02-E04", "/pack")))
        assertEquals(true, SeriesPlaybackPolicy.accepts(expected, stream("Sister Sister S01E01", "/ok?name=S02E02")))
    }

    private fun paths(streams: List<Stream>): List<String> = runBlocking {
        SeriesChannels.playableLinks(
            listOf(AddonStreams("Test", null, streams)),
            episode,
            attempt = 0,
            debridResolver = null,
            preferSubtitled = true
        ).map { it.url.substringAfter("/streams.test") }
    }

    @Test
    fun `direct http sources prefer 1080p, then 720p and above, over unknown and SD`() {
        val ordered = paths(
            listOf(
                stream("SD 480p", "/sd", subs = true),
                stream("Unknown release", "/unknown", subs = true),
                stream("Release 720p", "/720"),
                stream("Release HD", "/hd"),
                stream("Release 2160p", "/4k", qualityValue = 2160),
                stream("Release 1080p", "/1080")
            )
        )
        assertEquals(listOf("/1080", "/720", "/hd", "/4k", "/unknown", "/sd"), ordered)
    }

    @Test
    fun `direct http declared height wins over a misleading label`() {
        val ordered = paths(
            listOf(
                stream("Release 1080p", "/label1080", qualityValue = 480),
                stream("Release", "/declared720", qualityValue = 720)
            )
        )
        assertEquals(listOf("/declared720", "/label1080"), ordered)
    }

    @Test
    fun `debrid links keep the previous ranking`() {
        val ordered = paths(
            listOf(
                stream("Release 1080p", "/debrid1080", debrid = true),
                stream("Release Unknown", "/debridunknown", debrid = true),
                stream("Release 720p", "/debrid720", subs = true, debrid = true)
            )
        )
        // Previous behavior: a subtitled link wins first, then plain quality order.
        assertEquals(listOf("/debrid720", "/debrid1080", "/debridunknown"), ordered)
    }
}
