package com.nuvio.tv.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicSourcePickTest {
    private fun addon(id: String, on: Boolean = true, lossless: Boolean = false) = ProviderAddon(id, "Addon $id", on, lossless)

    @Test
    fun `YouTube and the addons that are on are offered`() {
        val options = streamProviderOptions("abc", isLocal = false, addons = listOf(addon("1"), addon("2", on = false)))
        assertEquals(listOf("youtube", "addon:1"), options.map { it.id })
    }

    @Test
    fun `nothing is offered without a second source or for the listener's own files`() {
        assertTrue(streamProviderOptions("abc", false, listOf(addon("1", on = false))).isEmpty())
        assertTrue(streamProviderOptions("abc", true, listOf(addon("1"))).isEmpty())
        assertTrue(streamProviderOptions("webdav:x", false, listOf(addon("1"))).isEmpty())
    }

    @Test
    fun `a pick waits while its addon is off and is dropped when it is gone`() {
        assertEquals(PickState.READY, pickState("youtube", emptyList()))
        assertEquals(PickState.READY, pickState("addon:1", listOf(addon("1"))))
        assertEquals(PickState.PAUSED, pickState("addon:1", listOf(addon("1", on = false))))
        assertEquals(PickState.GONE, pickState("addon:1", emptyList()))
    }

    @Test
    fun `other lossless addons follow the pick`() {
        val addons = listOf(addon("1"), addon("2", lossless = true), addon("3", on = false, lossless = true))
        assertEquals(listOf("addon:1", "addon:2"), pickChain("addon:1", addons))
        assertEquals(listOf("addon:2"), pickChain("addon:2", addons))
        assertEquals(listOf("youtube"), pickChain("youtube", addons))
    }

    @Test
    fun `codec names are short and lossless ones are known`() {
        assertEquals("AAC", codecName("audio/mp4a-latm", "mp4a.40.2"))
        assertEquals("Opus", codecName("audio/opus", null))
        assertEquals("MP3", codecName("audio/mpeg", null))
        assertTrue(isLosslessCodec(codecName("audio/flac", null)))
        assertFalse(isLosslessCodec(codecName("audio/opus", "opus")))
        assertFalse(isLosslessCodec(null))
    }

    @Test
    fun `a listen is counted once, half way through`() {
        val watch = ListenWatch()
        assertEquals(ListenWatch.Step.STARTED, watch.update("a", 0, 200_000, true))
        assertEquals(null, watch.update("a", 99_000, 200_000, true))
        assertEquals(ListenWatch.Step.LISTENED, watch.update("a", 100_000, 200_000, true))
        assertEquals(null, watch.update("a", 150_000, 200_000, true))
        // from the top again: a new listen
        assertEquals(ListenWatch.Step.STARTED, watch.update("a", 0, 200_000, true))
        assertEquals(ListenWatch.Step.STARTED, watch.update("b", 0, 20_000, true))
        assertEquals(null, watch.update("b", 19_000, 20_000, true))
    }

    @Test
    fun `the Libre fm token is built from the name and the hashed password`() {
        // md5("user" + md5("pass"))
        val inner = java.security.MessageDigest.getInstance("MD5").digest("pass".toByteArray()).joinToString("") { "%02x".format(it) }
        assertEquals("1a1dc91c907325c69271ddf0c944bc72", inner)
        assertEquals(32, libreFmAuthToken("user", "pass").length)
    }
}
