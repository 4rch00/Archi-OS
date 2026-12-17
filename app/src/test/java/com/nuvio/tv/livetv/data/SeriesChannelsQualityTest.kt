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
