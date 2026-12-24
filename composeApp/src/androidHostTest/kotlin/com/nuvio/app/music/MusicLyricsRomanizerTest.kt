// Adapted from Mochy Music's lyrics tests (https://github.com/realidkroo/Mochy-Music), GPL-3.0.

package com.nuvio.app.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MusicLyricsRomanizerTest {

    @Test
    fun romajiBecomesHangulSound() {
        assertEquals("콘니치하", HangulReading.fromRomaji("konnichiha"))
    }

    @Test
    fun kanaBecomesRomaji() {
        assertEquals("konnichiha", MusicLyricsRomanizer.kanaToRomaji("こんにちは"))
        assertEquals("konnichiha", MusicLyricsRomanizer.kanaToRomaji("コンニチハ"))
    }

    @Test
    fun smallTsuDoublesTheFollowingConsonant() {
        assertEquals("happii", MusicLyricsRomanizer.kanaToRomaji("ハッピー"))
    }

    @Test
    fun pinyinBecomesHangul() {
        assertEquals("중", HangulReading.fromPinyin("zhong"))
        assertEquals("자", HangulReading.fromPinyin("jia"))
        assertEquals("쉐", HangulReading.fromPinyin("xue"))
    }

    @Test
    fun koreanIsRomanized() {
        assertEquals("annyeong", MusicLyricsRomanizer.romanizeKorean("안녕"))
        assertEquals("seoul", MusicLyricsRomanizer.romanizeKorean("서울"))
    }

    @Test
    fun dominantScriptFollowsTheCommonestScript() {
        assertEquals(ReadingScript.KANA, MusicLyricsRomanizer.dominantScript("こんにちは"))
        assertEquals(ReadingScript.HAN, MusicLyricsRomanizer.dominantScript("你好世界"))
        assertEquals(ReadingScript.HANGUL, MusicLyricsRomanizer.dominantScript("안녕하세요"))
        assertEquals(ReadingScript.LATIN, MusicLyricsRomanizer.dominantScript("hello"))
        assertEquals(ReadingScript.OTHER, MusicLyricsRomanizer.dominantScript("Привет"))
        assertEquals(ReadingScript.UNKNOWN, MusicLyricsRomanizer.dominantScript(""))
    }

    @Test
    fun japaneseReadingsFollowTheStyle() {
        assertEquals("konnichiha", MusicLyricsRomanizer.reading("こんにちは", ReadingStyle.LATIN))
        assertEquals("콘니치하", MusicLyricsRomanizer.reading("こんにちは", ReadingStyle.HANGUL))
    }

    @Test
    fun japaneseLineWithKanjiGetsNoReading() {
        assertNull(MusicLyricsRomanizer.reading("今日はいい天気", ReadingStyle.LATIN) { "jin ri" })
    }

    @Test
    fun chineseReadingUsesThePinyinSource() {
        assertEquals("중", MusicLyricsRomanizer.reading("中", ReadingStyle.HANGUL) { "zhong" })
        assertEquals("ni hao", MusicLyricsRomanizer.reading("你好", ReadingStyle.LATIN) { "ni hao" })
    }

    @Test
    fun blankLinesGetNoReading() {
        val readings = MusicLyricsRomanizer.readings(listOf("안녕", "", "こんにちは"), ReadingStyle.HANGUL)
        assertEquals(listOf("annyeong", null, "콘니치하"), readings)
    }
}
