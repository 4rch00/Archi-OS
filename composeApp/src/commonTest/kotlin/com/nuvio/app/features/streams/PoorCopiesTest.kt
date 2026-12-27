package com.nuvio.app.features.streams

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PoorCopiesTest {
    @Test
    fun copies_filmed_in_the_cinema_are_recognised() {
        listOf("Film 2026 HDCAM 1080p", "Film.2026.TS.x264", "Film CAMRip", "Film 2026 HD-TS", "Film DVDScr", "[CAM] Film", "Film 2026 TELESYNC")
            .forEach { assertTrue(isPoorCopy(it), it) }
    }

    @Test
    fun ordinary_copies_are_left_alone() {
        listOf("CAM 2018 1080p BluRay", "Film 2026 1080p WEB-DL", "sender/film.ts", "Film Atmos DTS", "Camp Rock 720p", "Film 2160p TS WEB-DL", "Cam 2018 1080p")
            .forEach { assertFalse(isPoorCopy(it), it) }
    }

    @Test
    fun poor_copies_stay_when_there_is_nothing_else() {
        val poor = item("Film HDCAM")
        val good = item("Film 1080p WEB-DL")
        assertEquals(0, withoutPoorCopies(listOf(group(poor))).second)
        val (groups, hidden) = withoutPoorCopies(listOf(group(poor, good)))
        assertEquals(1, hidden)
        assertEquals(listOf(good), groups.single().streams)
    }

    private fun item(name: String) = StreamItem(name = name, url = "https://example.org/$name", addonName = "A", addonId = "a")
    private fun group(vararg streams: StreamItem) =
        AddonStreamGroup(addonName = "A", addonId = "a", streams = streams.toList(), isLoading = false)
}
