package com.nuvio.app.livetv.data

import android.content.Context
import com.nuvio.app.livetv.model.EpgAssignment
import com.nuvio.app.livetv.model.EpgProgram
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EpgDatabaseAdoptTest {
    private lateinit var context: Context
    private lateinit var db: EpgDatabase

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.deleteDatabase("livetv_guide.db")
        db = EpgDatabase(context)
    }

    @After
    fun tearDown() {
        db.close()
        context.deleteDatabase("livetv_guide.db")
    }

    @Test
    fun `adoptFingerprint drops series listings and auto matches and restamps`() {
        val provider = "provider|tvg1|News"
        val series = "series_x|tvg2|Show"
        val aggregate = "nuvio_one_247|tvg3|Other"
        val providerProgram = EpgProgram(1_000L, 2_000L, "News at 1")
        val seriesProgram = EpgProgram(1_000L, 2_000L, "Series Episode")
        val aggregateProgram = EpgProgram(1_000L, 2_000L, "Aggregate Episode")
        db.replaceAll(
            fingerprint = "legacy",
            programs = mapOf(
                provider to listOf(providerProgram),
                series to listOf(seriesProgram),
                aggregate to listOf(aggregateProgram)
            ),
            auto = mapOf(
                provider to EpgAssignment("src", "xml1"),
                series to EpgAssignment("src", "xml2"),
                aggregate to EpgAssignment("src", "xml3")
            ),
            parts = "legacy-parts"
        )

        db.adoptFingerprint(
            fingerprint = "new",
            parts = "new-parts",
            dropChannels = listOf(series),
            dropChannelPrefix = "nuvio_one_247|"
        )

        assertEquals("new", db.fingerprint())
        assertEquals("new-parts", db.parts())
        val window = db.range(0L, 3_000L)
        assertEquals(setOf(provider), window.keys)
        assertEquals(listOf(providerProgram), window[provider])
        assertEquals(mapOf(provider to EpgAssignment("src", "xml1")), db.autoMatches())
    }

    @Test
    fun `adoptFingerprint ignores a blank prefix and clears parts when null`() {
        val channel = "provider|tvg1|News"
        db.replaceAll(
            fingerprint = "legacy",
            programs = mapOf(channel to listOf(EpgProgram(1_000L, 2_000L, "News at 1"))),
            auto = mapOf(channel to EpgAssignment("src", "xml1")),
            parts = "legacy-parts"
        )

        db.adoptFingerprint(
            fingerprint = "new",
            parts = null,
            dropChannels = emptyList(),
            dropChannelPrefix = "  "
        )

        assertEquals("new", db.fingerprint())
        assertNull(db.parts())
        assertEquals(setOf(channel), db.range(0L, 3_000L).keys)
        assertEquals(mapOf(channel to EpgAssignment("src", "xml1")), db.autoMatches())
    }
}
