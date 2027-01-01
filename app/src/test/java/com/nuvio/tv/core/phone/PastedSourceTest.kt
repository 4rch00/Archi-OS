package com.nuvio.tv.core.phone

import com.nuvio.tv.livetv.model.PastedSource
import com.nuvio.tv.livetv.model.knownBy
import com.nuvio.tv.livetv.model.readPastedSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PastedSourceTest {
    private fun read(text: String) = readPastedSource(text)

    @Test
    fun `links say what they are`() {
        assertEquals(PastedSource.Manifest("https://addon.example/x/manifest.json"), read("stremio://addon.example/x/manifest.json"))
        assertEquals(PastedSource.Manifest("https://addon.example/manifest.json"), read("Probier das: https://addon.example/manifest.json."))
        assertEquals(PastedSource.Playlist("https://tv.example/list.m3u"), read("https://tv.example/list.m3u"))
        assertEquals(PastedSource.Guide("https://tv.example/guide.xml.gz"), read("https://tv.example/guide.xml.gz"))
        assertEquals(PastedSource.Link("https://tv.example/abc"), read("https://tv.example/abc"))
        assertNull(read("Hallo, wie geht es dir?"))
    }

    @Test
    fun `a login is found in a link and in a whole message`() {
        val login = PastedSource.Login("http://tv.example:8080", "anna", "g3heim")
        assertEquals(login, read("http://tv.example:8080/get.php?username=anna&password=g3heim&type=m3u_plus"))
        assertEquals(login, read("Hier deine Daten\nHost: http://tv.example:8080\nBenutzername: anna\nPasswort: g3heim\nViel Spaß!"))
        assertEquals(login, read("server: tv.example:8080\nuser: anna\npassword: g3heim"))
    }

    @Test
    fun `a portal needs its address and the MAC`() {
        assertEquals(
            PastedSource.Portal("http://tv.example/c/", "00:1A:79:AB:CD:EF"),
            read("Portal: http://tv.example/c/ MAC 00-1a-79-ab-cd-ef")
        )
        assertNull(read("00:1A:79:AB:CD:EF"))
    }

    @Test
    fun `a guide in the same message goes with the channels`() {
        assertEquals(
            PastedSource.Playlist("https://tv.example/list.m3u", guide = "https://tv.example/epg.xml"),
            read("https://tv.example/list.m3u\nEPG: https://tv.example/epg.xml")
        )
    }

    @Test
    fun `an opened link is known by its first line`() {
        val link = PastedSource.Link("https://tv.example/abc")
        assertTrue(link.knownBy("\uFEFF#EXTM3U\n") is PastedSource.Playlist)
        assertTrue(link.knownBy("<?xml version=\"1.0\"?><tv>") is PastedSource.Guide)
        assertTrue(link.knownBy("{ \"id\": 1 }") is PastedSource.Manifest)
        assertNull(link.knownBy("<html>"))
    }

    @Test
    fun `only the site is shown, never a token`() {
        assertEquals("tv.example.com", site("https://secret@tv.example.com:8080/token/manifest.json"))
        assertEquals("Example", siteName("http://tv.example.com/c/"))
        assertEquals("10.0.0.5", siteName("http://10.0.0.5:8080"))
    }
}
