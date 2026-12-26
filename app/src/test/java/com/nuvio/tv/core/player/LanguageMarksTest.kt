package com.nuvio.tv.core.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LanguageMarksTest {
    private fun of(vararg texts: String) = LanguageMarks.of(texts.toList())

    @Test
    fun title_words_are_no_language() {
        assertEquals(emptySet<String>(), of("It.2017.1080p.BluRay.x264-GRP.mkv"))
        assertEquals(emptySet<String>(), of("La.Casa.de.Papel.S01E02.1080p.WEB-DL.mkv"))
        assertEquals(emptySet<String>(), of("Es war einmal in Amerika 1984 1080p"))
        assertEquals(emptySet<String>(), of("IT 2017 2160p DTS-ES HDR"))
        assertEquals(emptySet<String>(), of("Movie 2020 1080p [HI]"))
    }

    @Test
    fun marks_after_the_title_and_in_lists_count() {
        assertEquals(setOf("de"), of("Movie.2023.German.DL.1080p.BluRay.x264-GRP.mkv"))
        assertEquals(setOf("de"), of("Show S01E02 DE 1080p"))
        assertEquals(setOf("en", "de"), of("Show [de/en] 720p"))
        assertEquals(setOf("en", "it"), of("Movie.2023.1080p.WEB-DL.ITA.ENG.x264"))
        assertEquals(setOf("de"), of("1080p \uD83C\uDDE9\uD83C\uDDEA 4.2 GB"))
    }

    @Test
    fun only_a_clear_other_language_contradicts() {
        assertTrue(LanguageMarks.contradicts(setOf("en"), "de"))
        assertFalse(LanguageMarks.contradicts(setOf("en", "de"), "de-AT"))
        assertFalse(LanguageMarks.contradicts(setOf("multi", "en"), "de"))
        assertFalse(LanguageMarks.contradicts(emptySet<String>(), "de"))
        assertFalse(LanguageMarks.contradicts(setOf("en"), null))
    }
}
