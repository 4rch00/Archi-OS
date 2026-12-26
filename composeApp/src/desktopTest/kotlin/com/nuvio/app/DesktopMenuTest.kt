package com.nuvio.app

import kotlin.test.Test
import kotlin.test.assertEquals

class DesktopMenuTest {
    @Test
    fun theOrderAndWhatIsHiddenAreKept() {
        val all = DesktopMenu.read(null)
        assertEquals(DesktopShippedSections.toList(), all.map { it.section })
        val changed = DesktopMenu.moved(all, 3, -1).map { if (it.section == DesktopSection.SPORTS) it.copy(shown = false) else it }
        assertEquals(changed, DesktopMenu.read(DesktopMenu.write(changed)))
        assertEquals(all, DesktopMenu.moved(all, 0, -1))
    }

    @Test
    fun aNewSectionIsAddedAtTheEnd() {
        val read = DesktopMenu.read("MUSIC,-LIVE_TV,SOMETHING_OLD")
        assertEquals(DesktopSection.MUSIC, read.first().section)
        assertEquals(false, read[1].shown)
        assertEquals(DesktopShippedSections, read.map { it.section }.toSet())
    }
}
