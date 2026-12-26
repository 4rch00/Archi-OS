package com.nuvio.app.features.iptv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

class IptvStalkerTest {
    @Test
    fun aMacAddressIsReadInEveryUsualForm() {
        assertEquals("00:1A:79:0B:CD:EF", IptvStalker.cleanMac("00:1a:79:0b:cd:ef"))
        assertEquals("00:1A:79:0B:CD:EF", IptvStalker.cleanMac(" 00-1A-79-0B-CD-EF "))
        assertEquals("00:1A:79:0B:CD:EF", IptvStalker.cleanMac("001a790bcdef"))
        assertNull(IptvStalker.cleanMac("00:1A:79"))
    }

    @Test
    fun thePortalIsFoundWithOrWithoutItsPagePath() {
        assertEquals("http://p.example:8080/portal.php", IptvStalker.endpoints("http://p.example:8080/c/").first())
        assertTrue("http://p.example/stalker_portal/server/load.php" in IptvStalker.endpoints("http://p.example/stalker_portal/c/"))
        assertEquals(listOf("http://p.example/portal.php"), IptvStalker.endpoints("http://p.example/portal.php"))
    }

    @Test
    fun channelsGetTheirGroupAndNoLinkYet() {
        val answer = IptvStalker.parse(
            """{"js":{"data":[{"id":"7","name":"One","number":"3","cmd":"ffrt http://localhost/ch/7_","tv_genre_id":"2","logo":"one.png"},{"id":"8","name":"","cmd":"x"}]}}""",
        ) as JsonObject
        val source = IptvSource("s1", "Portal", "http://p.example/c/", kind = "stalker", username = "00:1A:79:00:00:01")
        val channel = IptvStalker.channels(source, mapOf("2" to "News"), answer["data"] as JsonArray).single()
        assertEquals("One" to "News", channel.name to channel.group)
        assertEquals(3, channel.number)
        assertTrue(IptvStreamLinks.needsLink(channel))
        assertEquals("http://p.example/stalker_portal/misc/logos/320/one.png", channel.logo)
        assertEquals("http://a.example/live.ts?t=1", IptvStalker.link("ffmpeg http://a.example/live.ts?t=1"))
    }
}
