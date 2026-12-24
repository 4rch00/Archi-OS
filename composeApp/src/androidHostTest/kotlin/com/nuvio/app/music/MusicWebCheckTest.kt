package com.nuvio.app.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MusicWebCheckTest {

    @Test
    fun onlyHttpsPagesAreChecked() {
        assertTrue(MusicWebCheck.isAllowedPage("https://monochrome.st/challenge"))
        assertFalse(MusicWebCheck.isAllowedPage("http://monochrome.st/challenge"))
        assertFalse(MusicWebCheck.isAllowedPage("https://"))
        assertFalse(MusicWebCheck.isAllowedPage(""))
    }

    @Test
    fun jsStringQuotesPlainField() {
        assertEquals("'cf-turnstile-response'", MusicWebCheck.jsString("cf-turnstile-response"))
    }

    @Test
    fun jsStringEscapesCharactersThatEndALiteral() {
        assertEquals("'a\\'b\\\\c'", MusicWebCheck.jsString("a'b\\c"))
        assertEquals("'x\\ny\\r'", MusicWebCheck.jsString("x\ny\r"))
        assertEquals("'\\u0001'", MusicWebCheck.jsString("\u0001"))
        assertEquals("'\\u2028'", MusicWebCheck.jsString(" "))
    }

    @Test
    fun readScriptQuotesTheFieldName() {
        val script = MusicWebCheck.readScript("it's")
        assertTrue(script.contains("getElementsByName('it\\'s')"))
    }

    @Test
    fun screenCountNeverGoesBelowZero() {
        assertEquals(1, MusicWebCheck.screenCount(0, showing = true))
        assertEquals(2, MusicWebCheck.screenCount(1, showing = true))
        assertEquals(0, MusicWebCheck.screenCount(1, showing = false))
        assertEquals(0, MusicWebCheck.screenCount(0, showing = false))
    }

    @Test
    fun tallPageMeansTheCheckWantsATap() {
        assertFalse(MusicWebCheck.isShownHeight(0))
        assertFalse(MusicWebCheck.isShownHeight(8))
        assertTrue(MusicWebCheck.isShownHeight(9))
    }

    @Test
    fun givesUpOnlyWhenNoScreenShowsTheCard() {
        // a screen is up, so the check is left alone even when it needs a tap or has waited long
        assertFalse(MusicWebCheck.shouldGiveUp(1, needsTap = true, waitedMs = 999_999L, quietTimeoutMs = 20_000L))
        // no screen and a tap is needed: nobody can tap, so give up
        assertTrue(MusicWebCheck.shouldGiveUp(0, needsTap = true, waitedMs = 0L, quietTimeoutMs = 20_000L))
        // no screen and it has waited past the quiet timeout
        assertTrue(MusicWebCheck.shouldGiveUp(0, needsTap = false, waitedMs = 20_001L, quietTimeoutMs = 20_000L))
        // no screen, still inside the quiet timeout, no tap needed: keep waiting
        assertFalse(MusicWebCheck.shouldGiveUp(0, needsTap = false, waitedMs = 20_000L, quietTimeoutMs = 20_000L))
    }

    @Test
    fun parsesTokenAndHeight() {
        val reading = MusicWebCheck.parseReading("[\"token-value\",40]")
        assertEquals(Pair("token-value", 40), reading)
    }

    @Test
    fun emptyTokenParsesAsEmpty() {
        assertEquals(Pair("", 0), MusicWebCheck.parseReading("[\"\",0]"))
    }

    @Test
    fun badReadingParsesAsNull() {
        assertNull(MusicWebCheck.parseReading("null"))
        assertNull(MusicWebCheck.parseReading(null))
        assertNull(MusicWebCheck.parseReading("not json"))
    }
}
