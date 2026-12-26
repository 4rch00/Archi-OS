package com.nuvio.app.features.player

import com.nuvio.app.features.streams.StreamItem
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NextEpisodeCheckTest {
    private val english = StreamItem(name = "Show S01E02 1080p English", url = "https://a/1", addonName = "A", addonId = "a")
    private val german = StreamItem(name = "Show S01E02 1080p German", url = "https://a/2", addonName = "A", addonId = "a")
    private val unknown = StreamItem(name = "Show S01E02 1080p", url = "https://a/3", addonName = "A", addonId = "a")
    private val all = listOf(english, german, unknown)

    private fun pick(onlyGood: Boolean = false, streams: List<StreamItem> = all) =
        NextEpisodeCheck.pick(streams, language = "de", title = "Show", onlyGood = onlyGood) { it.firstOrNull() }

    @AfterTest
    fun clean() = NextEpisodeCheck.forget()

    @Test
    fun the_language_you_hear_goes_first_and_dead_sources_last() {
        assertEquals(german, pick())
        NextEpisodeCheck.markDead(german)
        assertEquals(unknown, pick())
        NextEpisodeCheck.markDead(unknown)
        assertNull(pick(onlyGood = true))
        assertEquals(english, pick())
        NextEpisodeCheck.markDead(english)
        assertEquals(english, pick(), "with nothing left, trying is better than nothing")
    }

    @Test
    fun only_a_clear_no_makes_a_source_dead() {
        assertTrue(NextEpisodeCheck.works(206, "video/mp4"))
        assertTrue(NextEpisodeCheck.works(429, null))
        assertTrue(NextEpisodeCheck.works(416, null))
        assertFalse(NextEpisodeCheck.works(404, null))
        assertFalse(NextEpisodeCheck.works(403, "text/plain"))
        assertFalse(NextEpisodeCheck.works(200, "text/html; charset=utf-8"))
    }
}
