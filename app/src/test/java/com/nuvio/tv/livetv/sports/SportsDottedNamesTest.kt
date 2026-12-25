package com.nuvio.tv.livetv.sports

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Team names written with dots match their plain spelling; the native scan does the same. */
class SportsDottedNamesTest {
    @Test fun `dotted initials normalize like the plain spelling`() {
        assertEquals(" nec ", SportsCatalog.norm("NEC"))
        assertEquals(" nec ", SportsCatalog.norm("N.E.C."))
        assertEquals(" nec ", SportsCatalog.norm("N.E.C"))
        assertEquals(" usa ", SportsCatalog.norm("U.S.A."))
        assertEquals(" usa ", SportsCatalog.norm("USA"))
        assertEquals(" ac milan ", SportsCatalog.norm("A.C. Milan"))
        assertEquals(" ac milan ", SportsCatalog.norm("AC Milan"))
        assertEquals(SportsCatalog.norm("NEC vs Ajax"), SportsCatalog.norm("N.E.C. vs Ajax"))
        assertEquals(" nec football club ", SportsCatalog.norm("N.E.C. Football Club"))
        assertEquals(" usa women ", SportsCatalog.norm("U.S.A. Women"))
        assertEquals(" nec ", SportsCatalog.norm("n.e.c."))
    }

    @Test fun `dotted team name matches the same word as its plain spelling`() {
        val dotted = SportsCatalog.norm("N.E.C. vs Ajax")
        val plain = SportsCatalog.norm("NEC vs Ajax")
        assertTrue(SportsCatalog.hasWord(dotted, "nec"))
        assertTrue(SportsCatalog.hasWord(plain, "nec"))
        assertFalse(SportsCatalog.hasWord(dotted, "n e c"))
    }

    @Test fun `dots that are not single-letter initials are left alone`() {
        assertEquals("St. Louis", SportsCatalog.joinInitials("St. Louis"))
        assertEquals("A. Smith", SportsCatalog.joinInitials("A. Smith"))
        // The letters join; any trailing full stop is removed later by norm.
        assertEquals("NEC.", SportsCatalog.joinInitials("N.E.C."))
        assertEquals("NEC", SportsCatalog.joinInitials("N.E.C"))
        assertEquals("AC. Milan", SportsCatalog.joinInitials("A.C. Milan"))
        assertEquals("USA. Women", SportsCatalog.joinInitials("U.S.A. Women"))
        assertEquals("no dots", SportsCatalog.joinInitials("no dots"))
        // Existing normalization still handles the remaining punctuation.
        assertEquals(" st louis ", SportsCatalog.norm("St. Louis"))
        assertEquals(" a smith ", SportsCatalog.norm("A. Smith"))
    }
}
