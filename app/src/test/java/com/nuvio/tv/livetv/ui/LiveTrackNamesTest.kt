package com.nuvio.tv.livetv.ui

import com.nuvio.tv.livetv.player.LiveCaptions
import com.nuvio.tv.livetv.player.LiveTrackOption
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class LiveTrackNamesTest {
    private val before = Locale.getDefault()

    @Before fun german() = Locale.setDefault(Locale.GERMANY)
    @After fun back() = Locale.setDefault(before)

    private fun track(language: String?, channels: Int = 2, name: String? = null, kind: String? = null) =
        LiveTrackOption(0, 0, "", false, kind, language, channels, name)

    @Test fun oneWordPerTrack() =
        assertEquals(listOf("Deutsch", "Originalton"), liveTrackNames(listOf(track("de"), track("qaa")), "Originalton"))

    @Test fun twinsAreToldApart() =
        assertEquals(listOf("Deutsch", "Deutsch (5.1)"), liveTrackNames(listOf(track("de"), track("de", 6)), "Originalton"))

    @Test fun neverTwoTheSame() {
        val names = liveTrackNames(listOf(track("de", 6), track("de", 6), track(null), track(null)), "Originalton")
        assertEquals(names.size, names.toSet().size)
    }

    @Test fun captions() =
        assertEquals(listOf("CC", "CC digital"), liveTrackNames(listOf(track("en", kind = LiveCaptions.CC1), track("en", kind = LiveCaptions.DIGITAL)), "Originalton"))
}
