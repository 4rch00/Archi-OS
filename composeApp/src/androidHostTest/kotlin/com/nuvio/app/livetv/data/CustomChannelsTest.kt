package com.nuvio.app.livetv.data

import com.nuvio.app.livetv.platform.LiveTvFiles
import com.nuvio.app.music.MusicPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CustomChannelsTest {

    private val anchor = 1_700_000_000_000L

    @Test
    fun `custom channel definitions round-trip through their JSON file`() {
        MusicPrefs.initialize(RuntimeEnvironment.getApplication())
        LiveTvFiles.delete(CustomChannels.definitionsFileName(1))
        val defs = listOf(
            CustomChannelDef(
                id = "custom_abc123",
                name = "My Channel",
                poster = "http://x/p.jpg",
                anchorMs = anchor,
                shuffle = true,
                language = "",
                entries = listOf(
                    CustomChannelEntry("movie", "tt9", "Film", "vid9", null, null, "Film", 7_200_000L),
                    CustomChannelEntry("series", "tt1", "Show", "s1:1", 1, 1, "Episode 1", 3_600_000L)
                )
            )
        )
        try {
            CustomChannels.save(1, defs)
            assertTrue(LiveTvFiles.exists(CustomChannels.definitionsFileName(1)))
            assertEquals(defs, CustomChannels.load(1))
            assertEquals(defs, CustomChannels.loadAll())
            assertEquals("custom_channels", CustomChannels.syncKeyName(1))
            assertEquals("custom_channels_p2", CustomChannels.syncKeyName(2))
            assertEquals(2, CustomChannels.profileIdOfSyncKey("custom_channels_p2"))
            // The derived schedule is the definition's loop, seeded by the channel id.
            val schedule = CustomChannels.scheduleFor(defs[0])
            assertEquals(true, schedule.shuffle)
            assertEquals("custom_abc123".hashCode().toLong(), schedule.seed)
            assertEquals(2, schedule.episodes.size)
            assertEquals("tt9", schedule.episodes[0].parentId)
        } finally {
            LiveTvFiles.delete(CustomChannels.definitionsFileName(1))
        }
    }
}
