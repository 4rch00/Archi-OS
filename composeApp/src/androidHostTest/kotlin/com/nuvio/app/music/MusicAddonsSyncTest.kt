package com.nuvio.app.music

import android.app.Application
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MusicAddonsSyncTest {
    private val hd = listOf(MusicAddonOption("hd", "HD"), MusicAddonOption("cd", "CD"))

    private fun addon(id: String, url: String, quality: String? = null, enabled: Boolean = true) =
        MusicAddonConfig(id = id, name = "One", baseUrl = url, enabled = enabled, qualities = hd, quality = quality)

    private fun payload(vararg configs: MusicAddonConfig): String =
        MusicAddonsSync.encode(configs.toList()).getString("v")

    @Test
    fun aNewDeviceTakesTheAddonWithItsTrackId() {
        val got = MusicAddonsSync.decode(payload(addon("a", "https://one.example")), emptyList())!!.single()
        assertEquals("a", got.id)
        assertNull(got.sharedId)
        assertEquals(hd, got.qualities)
    }

    @Test
    fun theSameAddonAddedOnBothKeepsItsOwnIdAndQuality() {
        val here = addon("b", "https://one.example", quality = "cd")
        val got = MusicAddonsSync.decode(payload(addon("a", "https://one.example", "hd", enabled = false)), listOf(here))!!.single()
        assertEquals("b", got.id)
        assertEquals("a", got.sharedId)
        assertEquals("cd", got.quality)
        assertEquals(false, got.enabled)
    }

    @Test
    fun aListThatWentToAnotherDeviceAndBackReadsAsUnchanged() {
        val sent = payload(addon("a", "https://one.example", "hd"))
        val there = MusicAddonsSync.decode(sent, listOf(addon("b", "https://one.example", "cd")))!!
        assertEquals(sent, payload(*there.toTypedArray()))
    }

    @Test
    fun thePickedQualityIsNotSent() {
        assertEquals(payload(addon("a", "https://one.example", "hd")), payload(addon("a", "https://one.example", "cd")))
    }

    @Test
    fun theSyncIdFollowsTheAddress() {
        val ids = JSONArray(payload(addon("a", "https://one.example"), addon("b", "https://two.example")))
        assertNotEquals(ids.getJSONObject(0).getString("id"), ids.getJSONObject(1).getString("id"))
        assertEquals(MusicAddonsSync.syncId("https://one.example"), ids.getJSONObject(0).getString("id"))
    }

    @Test
    fun unreadableDataChangesNothingAndOddAddressesAreSkipped() {
        assertNull(MusicAddonsSync.decode("not a list", emptyList()))
        assertEquals(0, MusicAddonsSync.decode("""[{"id":"x","url":"file:///x"}]""", emptyList())!!.size)
    }
}
