package com.nuvio.tv.cast

import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpnpTextTest {
    private fun parse(text: String) = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(text.byteInputStream())

    @Test
    fun `everything sent is proper xml`() {
        val all = listOf("AVTransport", "RenderingControl", "ConnectionManager")
        all.forEach { name ->
            val doc = parse(UpnpText.abilities(name)!!)
            val states = doc.getElementsByTagName("stateVariable").let { list -> (0 until list.length).map { list.item(it).firstChild.textContent } }
            val used = doc.getElementsByTagName("relatedStateVariable").let { list -> (0 until list.length).map { list.item(it).textContent } }
            assertTrue((used - states.toSet()).toString(), states.containsAll(used))
            parse(UpnpText.change(name, "PLAYING", 40))
        }
        assertEquals("Küche & \"Bad\"", parse(UpnpText.device("Küche & \"Bad\"", "1")).getElementsByTagName("friendlyName").item(0).textContent)
        parse(UpnpText.answer(UpnpText.TRANSPORT, "Play", emptyList()))
        parse(UpnpText.fault(401, "Invalid Action"))
        assertNull(UpnpText.abilities("../secret"))
    }

    @Test
    fun `address and title are read from a request`() {
        val didl = "<DIDL-Lite xmlns:dc=\"x\"><item><dc:title>${UpnpText.xml("Tom & Jerry")}</dc:title></item></DIDL-Lite>"
        val body = "<u:SetAVTransportURI xmlns:u=\"a\"><InstanceID>0</InstanceID><CurrentURI>http://10.0.0.2/a?b=1&amp;c=2</CurrentURI><CurrentURIMetaData>${UpnpText.xml(didl)}</CurrentURIMetaData></u:SetAVTransportURI>"
        assertEquals("http://10.0.0.2/a?b=1&c=2", UpnpText.plain(UpnpText.tag(body, "CurrentURI")!!))
        assertEquals("Tom & Jerry", UpnpText.title(UpnpText.tag(body, "CurrentURIMetaData")))
        assertNull(UpnpText.title(""))
        assertEquals("&#;", UpnpText.plain("&#;"))
    }

    @Test
    fun `only the web can be sent`() {
        assertTrue(UpnpText.playable("HTTP://10.0.0.2/film.mkv"))
        listOf(null, "", "file:///data/data/x", "content://x", "javascript:1").forEach { assertFalse(UpnpText.playable(it)) }
    }

    @Test
    fun `times go both ways`() {
        assertEquals("1:02:03", UpnpText.time(3_723_000))
        assertEquals(3_723_500L, UpnpText.millis("01:02:03.5"))
        assertNull(UpnpText.millis("NOT_IMPLEMENTED"))
        assertNull(UpnpText.millis("-1:00:00"))
    }
}
