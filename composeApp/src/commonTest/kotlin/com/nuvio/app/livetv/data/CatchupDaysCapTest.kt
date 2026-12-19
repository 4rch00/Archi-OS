package com.nuvio.app.livetv.data

import com.nuvio.app.livetv.model.CatchupInfo
import com.nuvio.app.livetv.model.LiveTvSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CatchupDaysCapTest {
    private val catchup = CatchupInfo(type = "default", source = "https://provider/replay", days = 5, correctionHours = 0.0)

    @Test
    fun `catchup cap clamps only when set and above cap`() {
        assertEquals(0, LiveTvSettings().catchupDaysCap)
        assertNull(applyCatchupDaysCap(null, 3))
        assertEquals(catchup, applyCatchupDaysCap(catchup, 0))
        assertEquals(catchup, applyCatchupDaysCap(catchup, 5))
        assertEquals(catchup, applyCatchupDaysCap(catchup, 7))

        val capped = applyCatchupDaysCap(catchup, 3)
        assertEquals(3, capped?.days)
        assertEquals(catchup.type, capped?.type)
        assertEquals(catchup.source, capped?.source)
        assertEquals(catchup.correctionHours, capped?.correctionHours)
    }

    @Test
    fun `m3u catchup days feed through the cap helper`() {
        val playlist = M3uParser.parse(
            """
            #EXTM3U
            #EXTINF:-1 catchup="default" catchup-days="7" catchup-source="http://provider/replay/{utc}",Catchup Channel
            http://provider/live/1.ts
            #EXTINF:-1 catchup="default" catchup-days="2" catchup-source="http://provider/replay2/{utc}",Short Archive
            http://provider/live/2.ts
            """.trimIndent().lineSequence()
        )

        val first = applyCatchupDaysCap(playlist.entries[0].catchup, 3)
        val second = applyCatchupDaysCap(playlist.entries[1].catchup, 3)

        assertEquals(7, playlist.entries[0].catchup?.days)
        assertEquals(3, first?.days)
        assertEquals(2, second?.days)
        assertEquals("http://provider/replay/{utc}", first?.source)
    }

    @Test
    fun `channels fingerprint segment includes catchup cap only when set`() {
        fun segment(cap: Int) = playlistFingerprintSegment(
            playlistId = "playlist-1",
            nameHash = 123,
            userAgentHash = 456,
            fileLength = 789L,
            contentStamp = "stamp",
            catchupDaysCap = cap
        )

        assertEquals("playlist-1:123:456:789:stamp", segment(0))
        assertEquals("playlist-1:123:456:789:stamp:cucap=3", segment(3))
        assertEquals("playlist-1:123:456:789:stamp:cucap=7", segment(7))
    }
}
