package com.nuvio.app.features.iptv

import kotlin.test.Test
import kotlin.test.assertEquals

class PastedSourcesTest {
    @Test
    fun manyAccessesInOneTextEachBecomeOne() {
        val text = """
            http://a.tv:8080/get.php?username=u1&password=p1&type=m3u_plus
            https://name:pw@b.tv:63444
            http://c.tv/list.m3u

            server: http://d.tv
            user: u4
            password: p4
        """.trimIndent()
        val list = readPastedSources(text)
        assertEquals(4, list.size)
        assertEquals(2, list.count { it is PastedSource.Login })
        assertEquals(2, list.count { it is PastedSource.Playlist })
        // The same link twice is one.
        assertEquals(1, readPastedSources("http://x.tv/a.m3u\nhttp://x.tv/a.m3u").size)
    }
}
