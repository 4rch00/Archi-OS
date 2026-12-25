package com.nuvio.tv.livetv.ui

import com.nuvio.tv.livetv.model.EpgAssignment
import com.nuvio.tv.livetv.model.EpgProgram
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.model.LiveUserState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideChannelStateTest {
    private fun channel(key: String, url: String = "https://example.test/$key") =
        LiveChannel(key, "p", "Playlist", key, null, null, null, "g", "Group", 1, url)

    @Test fun `overrides take precedence over automatic and generated assignments`() {
        val ch = channel("a")
        val user = LiveUserState(
            epgOverrides = mapOf(
                "assigned" to EpgAssignment("src", "id"),
                "none" to EpgAssignment.None
            )
        )
        val auto = mapOf("auto" to EpgAssignment("src", "id2"))
        assertTrue(isGuideAssignedByEffective(channel("assigned"), user, auto))
        assertFalse(isGuideAssignedByEffective(channel("none"), user, auto))
        assertTrue(isGuideAssignedByEffective(channel("auto"), user, auto))
        assertFalse(isGuideAssignedByEffective(ch, user, auto))
    }

    @Test fun `generated 24-7 channels count as assigned`() {
        val generated = channel("series", "series-ref:some-series")
        val custom = channel("custom", "custom-ref:123")
        assertTrue(isGuideAssignedByEffective(generated, LiveUserState(), emptyMap()))
        assertTrue(isGuideAssignedByEffective(custom, LiveUserState(), emptyMap()))
        assertFalse(isGuideAssignedByEffective(channel("plain"), LiveUserState(), emptyMap()))
    }

    @Test fun `unmapped mapped unloaded and confirmed empty are distinct`() {
        val ch = channel("a")
        val program = EpgProgram(0L, 1L, "Show")
        assertEquals(GuideChannelState.UNMAPPED, guideChannelState(ch, assigned = false, programs = null, confirmedEmptyKeys = emptySet()))
        assertEquals(GuideChannelState.MAPPED_UNLOADED, guideChannelState(ch, assigned = true, programs = null, confirmedEmptyKeys = emptySet()))
        assertEquals(GuideChannelState.CONFIRMED_EMPTY, guideChannelState(ch, assigned = true, programs = null, confirmedEmptyKeys = setOf("a")))
        assertEquals(GuideChannelState.LOADED, guideChannelState(ch, assigned = false, programs = listOf(program), confirmedEmptyKeys = setOf("a")))
    }
}
