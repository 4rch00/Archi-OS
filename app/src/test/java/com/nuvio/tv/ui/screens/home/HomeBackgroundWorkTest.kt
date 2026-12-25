package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.data.local.EpisodeShuffleProfile
import com.nuvio.tv.domain.model.EpisodeShuffleSettings
import com.nuvio.tv.ui.screens.ambient.ambientPreloadDelay
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeBackgroundWorkTest {
    @Test fun ambientPreloadFollowsTheIdleDeadline() {
        assertEquals(280_000L, ambientPreloadDelay(300_000L))
        assertEquals(40_000L, ambientPreloadDelay(60_000L))
        assertEquals(0L, ambientPreloadDelay(9_000L))
        assertEquals(0L, ambientPreloadDelay(-1L))
    }

    @Test fun shuffleIndexOnlyIncludesEnabledShowsForAvailableProfiles() {
        val profile = EpisodeShuffleProfile(1, available = true, shows = mapOf(
            "a" to EpisodeShuffleSettings(enabled = true),
            "b" to EpisodeShuffleSettings(enabled = false)
        ))
        assertEquals(setOf("a"), profile.enabledShuffleIds())
        assertEquals(emptySet<String>(), profile.copy(available = false).enabledShuffleIds())
        assertEquals(emptySet<String>(), profile.copy(shows = emptyMap()).enabledShuffleIds())
    }
}
