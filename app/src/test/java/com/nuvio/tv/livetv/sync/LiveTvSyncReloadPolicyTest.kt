package com.nuvio.tv.livetv.sync

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTvSyncReloadPolicyTest {

    @Test
    fun `music-only sync changes do not reload Live TV`() {
        assertFalse(shouldReloadLiveTvAfterSync(setOf("music_liked"), emptySet()))
        assertFalse(shouldReloadLiveTvAfterSync(setOf("music_liked", "music_playlists"), emptySet()))
        assertFalse(shouldReloadLiveTvAfterSync(setOf("music_unknown_future_key"), emptySet()))
    }

    @Test
    fun `playlist guide and Live TV setup changes still reload`() {
        listOf(
            "playlists",
            "playlists_p2",
            "epg_sources",
            "custom_channels",
            "addon_channels",
            "hidden_channels",
            "guide_size",
            "sports_mine"
        ).forEach { key ->
            assertTrue("key $key should trigger Live TV reload", shouldReloadLiveTvAfterSync(setOf(key), emptySet()))
        }
        assertTrue(shouldReloadLiveTvAfterSync(setOf("music_liked", "playlists"), emptySet()))
        assertTrue(shouldReloadLiveTvAfterSync(setOf("music_liked"), setOf("playlist-id")))
    }

    @Test
    fun `empty diff does not request reload`() {
        assertFalse(shouldReloadLiveTvAfterSync(emptySet(), emptySet()))
    }
}
