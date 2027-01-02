package com.nuvio.app.features.player.desktop

import com.nuvio.app.features.player.PlayerControlEpisodeItem
import com.nuvio.app.features.player.PlayerControlsState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** One missing comma leaves the whole bar of the player without its buttons. */
class PlayerControlsJsonTest {
    @Test
    fun theBarCanReadWhatItIsSent() {
        val state = PlayerControlsState(title = "A \"quoted\" title", showSources = true, showEpisodes = true, episodeItems = listOf(PlayerControlEpisodeItem(title = "One")))
        val read = Json.parseToJsonElement(state.toControlsJson(isFullscreen = false, storyboardJson = null, onImageReady = {})).jsonObject
        assertEquals("A \"quoted\" title", read.getValue("title").jsonPrimitive.content)
        assertEquals("true", read.getValue("showSources").jsonPrimitive.content)
        assertEquals("true", read.getValue("showEpisodes").jsonPrimitive.content)
        assertEquals(1, read.getValue("episodeItems").jsonArray.size)
    }
}
