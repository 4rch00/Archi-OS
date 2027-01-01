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

    @Test
    fun loginsAreFoundTheWayPeopleSendThem() {
        val login = PastedSource.Login("http://tv.example:8080", "anna", "g3heim")
        listOf(
            "http://tv.example:8080\nanna\ng3heim",
            "http://tv.example:8080/ anna g3heim",
            "tv.example:8080|anna|g3heim",
            "URL http://tv.example:8080\nUsername anna\nPassword g3heim",
            "🌐 Host ➤ http://tv.example:8080\n👤 User ➤ anna\n🔑 Pass ➤ g3heim",
            "*Server:* http://tv.example:8080\n*Username:* anna\n*Password:* g3heim",
            "Server:\nhttp://tv.example:8080\nBenutzername:\nanna\nPasswort:\ng3heim",
            "Host: tv.example\nPort: 8080\nUser: anna\nPass: g3heim",
            "Hilfe: https://t.me/anbieter\nServer URL = http://tv.example:8080\nuser = anna\npwd = g3heim",
            "http://tv.example:8080\nUser/Pass: anna / g3heim",
            "Unser Server tv.example:8080 ist da. User: anna Passwort: g3heim",
            "http://tv.example:8080/live/anna/g3heim/1234.ts",
            "http://tv.example:8080/anna/g3heim/1234",
            "http://tv.example:8080/playlist/anna/g3heim/m3u_plus",
            "http://tv.example:8080/player_api.php?user=anna&pass=g3heim",
        ).forEach { assertEquals(login, read(it), it) }
        assertEquals(login.copy(guide = "http://tv.example:8080/xmltv.php?username=anna&password=g3heim"), read("http://tv.example:8080/xmltv.php?username=anna&password=g3heim"))
    }

    @Test
    fun aServerAloneStillNeedsItsLogin() {
        assertEquals(true, (read("http://tv.example:8080") as PastedSource.Link).onlyServer)
        assertEquals(true, (read("http://tv.example:8080/") as PastedSource.Link).onlyServer)
        assertEquals(false, (read("https://tv.example/abc") as PastedSource.Link).onlyServer)
        assertEquals(PastedSource.Playlist("https://anna:g3heim@tv.example/list.m3u"), read("https://anna:g3heim@tv.example/list.m3u"))
        assertEquals(PastedSource.Playlist("https://cdn.example/live/news/720p/index.m3u8"), read("https://cdn.example/live/news/720p/index.m3u8"))
    }

    @Test
    fun twoWordsAndSeveralServersAreALogin() {
        val login = PastedSource.Login("http://a.example:8080", "anna", "g3heim", others = listOf("http://b.example:80", "https://c.example:443"))
        val servers = "http://a.example:8080\nhttp://b.example:80/\nhttps://c.example:443"
        listOf("anna\ng3heim\n$servers", "$servers\nanna\ng3heim", "$servers\n\nanna g3heim", "Hallo, hier dein Zugang\n\nanna\ng3heim\n\n$servers\n\nViel Spaß damit", "https://anbieter.example\nanna\ng3heim\n$servers")
            .forEach { assertEquals(login, read(it)) }
    }
}
