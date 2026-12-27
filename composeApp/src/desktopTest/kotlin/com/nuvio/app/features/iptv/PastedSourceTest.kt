package com.nuvio.app.features.iptv

import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.Test

class PastedSourceTest {
    private fun read(text: String) = readPastedSource(text)

    @Test
    fun linksSayWhatTheyAre() {
        assertEquals(PastedSource.Manifest("https://addon.example/x/manifest.json"), read("stremio://addon.example/x/manifest.json"))
        assertEquals(PastedSource.Manifest("https://addon.example/manifest.json"), read("Probier das: https://addon.example/manifest.json."))
        assertEquals(PastedSource.Playlist("https://tv.example/list.m3u"), read("https://tv.example/list.m3u"))
        assertEquals(PastedSource.Guide("https://tv.example/guide.xml.gz"), read("https://tv.example/guide.xml.gz"))
        assertEquals(PastedSource.Link("https://tv.example/abc"), read("https://tv.example/abc"))
        assertNull(read("Hallo, wie geht es dir?"))
    }

    @Test
    fun aLoginIsFoundInALinkAndInAWholeMessage() {
        val login = PastedSource.Login("http://tv.example:8080", "anna", "g3heim")
        assertEquals(login, read("http://tv.example:8080/get.php?username=anna&password=g3heim&type=m3u_plus"))
        assertEquals(login, read("Hier deine Daten\nHost: http://tv.example:8080\nBenutzername: anna\nPasswort: g3heim\nViel Spaß!"))
        assertEquals(login, read("server: tv.example:8080\nuser: anna\npassword: g3heim"))
    }

    @Test
    fun aPortalNeedsItsAddressAndTheMac() {
        assertEquals(
            PastedSource.Portal("http://tv.example/c/", "00:1A:79:AB:CD:EF"),
            read("Portal: http://tv.example/c/ MAC 00-1a-79-ab-cd-ef")
        )
        assertNull(read("00:1A:79:AB:CD:EF"))
    }

    @Test
    fun aGuideInTheSameMessageGoesWithTheChannels() {
        assertEquals(
            PastedSource.Playlist("https://tv.example/list.m3u", guide = "https://tv.example/epg.xml"),
            read("https://tv.example/list.m3u\nEPG: https://tv.example/epg.xml")
        )
    }

    @Test
    fun odd_signs_in_a_login_do_no_harm() {
        assertEquals(PastedSource.Login("http://tv.example", "anna", "50%"), read("http://tv.example/get.php?username=anna&password=50%"))
        assertEquals(PastedSource.Login("http://tv.example", "anna", "a&b"), read("http://tv.example/get.php?username=anna&password=a%26b"))
    }
}
