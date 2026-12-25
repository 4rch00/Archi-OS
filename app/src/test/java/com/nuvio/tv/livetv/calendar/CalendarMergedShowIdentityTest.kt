package com.nuvio.tv.livetv.calendar

import android.content.Context
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CalendarMergedShowIdentityTest {
    @Test
    fun `raw ids and blank names are recognised as not displayable`() {
        assertTrue(CalendarRepository.idLike(null))
        assertTrue(CalendarRepository.idLike(""))
        assertTrue(CalendarRepository.idLike("   "))
        assertTrue(CalendarRepository.idLike("tmdb:259909"))
        assertTrue(CalendarRepository.idLike("tvmaze:12345"))
        assertTrue(CalendarRepository.idLike("tt1234567"))
        assertTrue(CalendarRepository.idLike("tt1234567", "tt1234567"))
        assertTrue(CalendarRepository.idLike("tmdb:259909", "tmdb:259909"))

        assertFalse(CalendarRepository.idLike("The Matrix"))
        assertFalse(CalendarRepository.idLike("The 100"))
        assertFalse(CalendarRepository.idLike("tt show"))
    }

    @Test
    fun `tmdb imdb cache answers known ids and due lookups`() {
        val context: Context = RuntimeEnvironment.getApplication()
        val dir = File(context.filesDir, "calendar").apply { mkdirs() }
        val now = System.currentTimeMillis()
        File(dir, "tmdb_imdb.json").writeText(
            JSONObject()
                .put("100", JSONObject().put("imdb", "tt1111111").put("at", now))
                .put("200", JSONObject().put("imdb", "").put("at", now - 8L * 24 * 60 * 60 * 1000))
                .put("300", JSONObject().put("imdb", "").put("at", now))
                .toString()
        )

        val sources = CalendarSources(context)

        assertEquals("tt1111111", sources.knownImdbForTmdb(100))
        assertNull(sources.knownImdbForTmdb(200))
        assertNull(sources.knownImdbForTmdb(999))

        // Found recently: not due again.
        assertFalse(sources.imdbForTmdbDue(100))
        // Never found and asked over a week ago: due again.
        assertTrue(sources.imdbForTmdbDue(200))
        // Never found but asked recently: wait before asking again.
        assertFalse(sources.imdbForTmdbDue(300))
        // Never asked: due.
        assertTrue(sources.imdbForTmdbDue(999))
    }
}
