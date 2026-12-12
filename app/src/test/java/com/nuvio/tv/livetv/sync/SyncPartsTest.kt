package com.nuvio.tv.livetv.sync

import android.content.SharedPreferences
import com.nuvio.tv.livetv.data.SyncManifest
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.Runs
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncPartsTest {

    @Test
    fun `addon playlist sources sync with playlists and logins`() {
        assertEquals(SyncPart.LOGINS, SyncParts.partOf("addon_channels"))
        assertEquals(SyncPart.LOGINS, SyncParts.partOf("addon_channels_p2"))
    }

    @Test
    fun `playlist and guide keys keep their existing part`() {
        listOf("playlists", "playlists_p2", "epg_sources", "epg_sources_p3", "playlist_accounts", "epg_overrides").forEach { key ->
            assertEquals(SyncPart.LOGINS, SyncParts.partOf(key))
        }
    }

    @Test
    fun `strip keeps an always-on manifest filtered to the keys that still travel`() {
        val parts = SyncParts(mockStore(mutableMapOf()))
        parts.set(SyncPart.FAVORITES, false)

        val data = JSONObject()
            .put("playlists", JSONObject().put("t", "str").put("v", "[]"))
            .put("favorites", JSONObject().put("t", "str").put("v", "[]"))
            .put("favorite_stubs", JSONObject().put("t", "str").put("v", "{}"))
            .put(SyncManifest.KEY, SyncManifest.entry(setOf("playlists", "favorites", "favorite_stubs"), emptySet()))

        val stripped = parts.strip(data)

        assertTrue(stripped.has("playlists"))
        assertFalse(stripped.has("favorites"))
        assertFalse(stripped.has("favorite_stubs"))
        val manifest = SyncManifest.parse(stripped)
        assertTrue(manifest != null)
        assertEquals(setOf("playlists"), manifest!!.keys)
    }

    private fun mockStore(values: MutableMap<String, Boolean>): SharedPreferences {
        val editor = mockk<SharedPreferences.Editor>(relaxed = true)
        every { editor.putBoolean(any(), any()) } answers {
            values[firstArg()] = secondArg()
            editor
        }
        every { editor.apply() } just Runs
        val store = mockk<SharedPreferences>()
        every { store.getBoolean(any(), any()) } answers { values[firstArg()] ?: secondArg<Boolean>() }
        every { store.edit() } returns editor
        return store
    }
}
