package com.nuvio.app.features.iptv

import kotlin.test.Test
import kotlin.test.assertEquals

class BrowserPlaceTest {
    @Test
    fun aPlaceSurvivesBeingSaved() {
        listOf(BrowserPlace.Start, BrowserPlace.Groups("pl:1"), BrowserPlace.Channels("pl1"), BrowserPlace.Folder("ab12"), BrowserPlace.Channels(null))
            .forEach { assertEquals(it, BrowserPlace.restore(it.save())) }
        assertEquals<BrowserPlace>(BrowserPlace.Start, BrowserPlace.restore(""))
    }

    @Test
    fun theSizeGoesAround() {
        assertEquals(ChannelListSize.MEDIUM, ChannelListSize.of("?"))
        assertEquals(ChannelListSize.SMALL, ChannelListSize.LARGE.next())
    }

    private fun addon(id: String, name: String, url: String) = IptvSource(id, name, url, kind = "addon")

    @Test
    fun anAddonIsShownOnceWithItsLists() {
        val folders = IptvSourceFolders.of(
            listOf(
                addon("1", "Sports Streams · Live Now", "https://s.example/token/manifest.json"),
                addon("2", "Sports Streams · La Liga", "https://s.example/token"),
                addon("3", "Other · Part · TV", "https://o.example/x/manifest.json"),
                IptvSource("4", "My list", "https://m.example/list.m3u"),
            ),
        )
        assertEquals(listOf("Sports Streams", "Other · Part"), folders.map { it.name })
        assertEquals(listOf("Live Now", "La Liga"), folders[0].lists.map { it.label })
        assertEquals(listOf("TV"), folders[1].lists.map { it.label })
        val items = listOf("1", "2", "3").map { PlaylistRailItem.Playlist(it, it, 1, false) }
        assertEquals<BrowserPlace>(BrowserPlace.Folder(folders[0].key), BrowserPlace.above("2", items, folders))
        assertEquals<BrowserPlace>(BrowserPlace.Start, BrowserPlace.above("3", items, folders))
    }

    @Test
    fun onlyTheSiteOfAnAddressIsShown() {
        assertEquals("p.example", IptvSourceFolders.site("https://user:secret@p.example/%7B%22auth_token%22/manifest.json"))
        assertEquals("p.example", IptvSourceFolders.site("http://p.example:8080/get.php?username=u&password=p"))
    }
}
