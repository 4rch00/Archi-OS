package com.nuvio.app.features.updater

import kotlin.test.Test
import kotlin.test.assertEquals

class OwnNotesTest {
    private val body = "**Quiz**\r\n- Duels\r\n\r\n<!-- page -->\n\n---\nDownloads\n\n<!-- de\n**Quiz**\n- Duelle\n-->\n"

    @Test
    fun everybodyReadsTheOwnLanguage() {
        assertEquals("**Quiz**\n- Duelle", ownNotes(body, "de"))
        assertEquals("**Quiz**\n- Duels", ownNotes(body, "en"))
        assertEquals("**Quiz**\n- Duels", ownNotes(body, "fr"))
        // Older releases have only the one text.
        assertEquals("- Old", ownNotes("- Old", "de"))
    }
}
