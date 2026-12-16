package com.music.bitchord

import com.music.bitchord.data.lyrics.LrcLib
import org.junit.Assert.assertEquals
import org.junit.Test

class LrcLibEntityTest {

    @Test
    fun `line lyrics decode punctuation once`() {
        val line = LrcLib.parseLrc("[00:01.00]don&apos;t &amp; &quot;can&#39;t&quot; &amp;apos;").single()
        assertEquals("don't & \"can't\" &apos;", line.text)
    }

    @Test
    fun `word lyrics decode the line and timed words after reading stamps`() {
        val line = LrcLib.parseLrc("[00:01.00]<00:01.00>don&apos;t <00:02.00>&lt;00:03.00&gt;").single()
        assertEquals("don't <00:03.00>", line.text)
        assertEquals(listOf("don't", "<00:03.00>"), line.words.map { it.text })
        assertEquals(listOf(1000L, 2000L), line.words.map { it.startMs })
    }
}
