package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.youtube.OneTubeControl
import org.junit.Assert.assertEquals
import org.junit.Test

class OneTubeActionFocusTest {
    private val row = listOf(
        OneTubeControl.LIKE, OneTubeControl.DISLIKE, OneTubeControl.SUBSCRIBE,
        OneTubeControl.SAVE_PLAYLIST, OneTubeControl.COMMENTS, OneTubeControl.CHANNEL,
        OneTubeControl.HIDE_CHANNEL
    )

    @Test
    fun `Up finds the first rendered action or no action for every visibility and callback combination`() {
        val combinations = (0 until (1 shl row.size)).map { mask ->
            row.filterIndexed { index, _ -> mask and (1 shl index) != 0 }.toSet()
        }
        for (hidden in combinations) for (available in combinations) {
            val actual = firstOneTubeAction(
                hidden = hidden,
                hasLike = OneTubeControl.LIKE in available,
                hasDislike = OneTubeControl.DISLIKE in available,
                hasSubscribe = OneTubeControl.SUBSCRIBE in available,
                hasSavePlaylist = OneTubeControl.SAVE_PLAYLIST in available,
                hasComments = OneTubeControl.COMMENTS in available,
                hasChannel = OneTubeControl.CHANNEL in available,
                hasHideChannel = OneTubeControl.HIDE_CHANNEL in available,
            )
            val expected = row.firstOrNull { it in available && it !in hidden }
            assertEquals("hidden=$hidden available=$available", expected, actual)
        }
    }
}
