package com.nuvio.app.livetv.data

import com.nuvio.app.livetv.model.EpgAssignment
import com.nuvio.app.livetv.model.LiveChannel
import com.nuvio.app.livetv.model.PlaylistSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideChannelsTest {
    private fun channel(key: String, url: String, sourceId: String = "provider", name: String = key) = LiveChannel(
        key = key,
        sourceId = sourceId,
        sourceName = "Source",
        name = name,
        tvgId = null,
        tvgName = null,
        logo = null,
        groupId = "group",
        group = "Group",
        number = 1,
        url = url
    )

    @Test
    fun `channel stamp leaves out nuvio 24-7 links but keeps provider channels`() {
        val provider = channel("provider|1", "https://provider.example/live/1.ts")
        val provider247 = channel("provider|2", "https://provider.example/247/1.ts", name = "Provider 24/7")
        val series = channel("series_abc|1", SeriesChannels.ref(1_000L, "series", "tt1"))
        val custom = channel("series_def|1", SeriesChannels.customRef(1_000L, "custom_1"))
        val all = listOf(provider, provider247, series, custom)

        assertEquals(listOf(provider, provider247), LiveTvRepository.channelsForGuide(all))
        // Legacy mode reproduces the stamp that included every channel.
        assertEquals(all, LiveTvRepository.channelsForGuide(all, include247Channels = true))
    }

    @Test
    fun `series playlists are not guide target consumers`() {
        val provider = PlaylistSource(id = "p", name = "Provider", url = "https://provider.example/list.m3u")
        val series = PlaylistSource(
            id = SeriesChannels.AGGREGATE_ID,
            name = SeriesChannels.AGGREGATE_NAME,
            url = "",
            sourceType = PlaylistSource.SERIES_TYPE
        )
        val disabled = PlaylistSource(id = "off", name = "Off", url = "https://off.example/list.m3u", enabled = false)
        val noEmbedded = PlaylistSource(
            id = "no-epg", name = "No EPG", url = "https://x.example/list.m3u", useEmbeddedEpg = false
        )

        assertEquals(listOf(provider), LiveTvRepository.guidePlaylists(listOf(provider, series, disabled, noEmbedded)))
    }

    @Test
    fun `automatch stamp drops series keys and aggregate prefix`() {
        val provider = channel("provider|1", "https://provider.example/live/1.ts")
        val series = channel("series_abc|1", SeriesChannels.ref(1_000L, "series", "tt1"))
        val aggregate = channel("nuvio_one_247|tvg|Show", SeriesChannels.ref(1_000L, "series", "tt2"), sourceId = SeriesChannels.AGGREGATE_ID)
        val providerMatch = EpgAssignment("src", "xml1")
        val auto = mapOf(
            provider.key to providerMatch,
            series.key to EpgAssignment("src", "xml2"),
            aggregate.key to EpgAssignment("src", "xml3")
        )

        assertEquals(mapOf(provider.key to providerMatch), LiveTvRepository.filterSeriesAutoMatches(auto, listOf(provider, series, aggregate)))
    }

    @Test
    fun `series source type is local before series fields are present`() {
        val aggregate = PlaylistSource(
            id = SeriesChannels.AGGREGATE_ID,
            name = SeriesChannels.AGGREGATE_NAME,
            url = "",
            sourceType = PlaylistSource.SERIES_TYPE
        )
        val provider = PlaylistSource(id = "p", name = "Provider", url = "https://provider.example/list.m3u")
        val stalker = PlaylistSource(
            id = "s",
            name = "Portal",
            url = "",
            sourceType = PlaylistSource.SERIES_TYPE,
            stalkerPortal = "http://portal.example"
        )

        assertTrue(aggregate.isSeries)
        assertFalse(provider.isSeries)
        assertFalse(stalker.isSeries)
    }
}
