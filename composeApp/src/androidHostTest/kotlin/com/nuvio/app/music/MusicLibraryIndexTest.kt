package com.nuvio.app.music

import org.junit.Assert.assertEquals
import org.junit.Test

class MusicLibraryIndexTest {
    @Test
    fun aTitleIsFiledUnderItsFirstLetterWithoutAccents() {
        assertEquals('A', libIndexLetter("A Place Like This"))
        assertEquals('U', libIndexLetter("\u00DCnal"))
        assertEquals('E', libIndexLetter("\u00EBric"))
        assertEquals('C', libIndexLetter("cortex"))
    }

    @Test
    fun numbersSymbolsAndOtherScriptsGoUnderTheHash() {
        assertEquals('#', libIndexLetter("1000 AURA"))
        assertEquals('#', libIndexLetter(""))
        assertEquals('#', libIndexLetter("   "))
        assertEquals('#', libIndexLetter("\u30AB\u30BF\u30AB\u30CA"))
    }

    @Test
    fun theFirstPositionOfEachLetterIsKept() {
        val first = libIndexFirstPositions(listOf("Adore", "Admit It", "Back In Bed", "Come Thru", "Cole"))
        assertEquals(mapOf('A' to 0, 'B' to 2, 'C' to 3), first)
    }

    @Test
    fun aLetterWithNoRowsJumpsToTheNextOneThatHasRows() {
        val rail = ('A'..'Z').toList() + '#'
        val first = mapOf('A' to 0, 'C' to 5, 'M' to 9)
        assertEquals(0, libIndexTarget('A', rail, first, 11))
        assertEquals(5, libIndexTarget('B', rail, first, 11))
        assertEquals(9, libIndexTarget('D', rail, first, 11))
        assertEquals(11, libIndexTarget('Z', rail, first, 11))
    }
}
