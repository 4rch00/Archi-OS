package com.nuvio.tv.livetv.sync

import android.content.Context
import com.nuvio.tv.livetv.data.SyncManifest
import com.nuvio.tv.livetv.data.addonListId
import io.mockk.every
import io.mockk.mockk
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class LiveTvDriveSyncProfileListsTest {
    private val prefs = mockk<com.nuvio.tv.livetv.data.LiveTvPreferences>(relaxed = true)
    private val sync by lazy {
        val context = mockk<Context>(relaxed = true)
        every { context.applicationContext } returns context
        LiveTvDriveSync(context, prefs, mockk(relaxed = true))
    }

    @Test
    fun `profile-specific playlist and guide lists are unioned independently`() {
        val local = payload("playlists_p2" to listOf(source("two")))
        val remote = payload(
            "playlists_p2" to listOf(source("two"), source("remote-two")),
            "epg_sources_p3" to listOf(source("three-guide"))
        )

        val merged = sync.merge(null, local, remote, localWinsWithoutBase = true, removedHere = emptySet())

        assertEquals(setOf("two", "remote-two"), ids(merged, "playlists_p2"))
        assertEquals(setOf("three-guide"), ids(merged, "epg_sources_p3"))
    }

    @Test
    fun `removing a shared source on one profile does not remove it from another`() {
        val base = payload(
            "playlists" to listOf(source("shared-id")),
            "playlists_p2" to listOf(source("shared-id"))
        )
        val local = payload("playlists" to listOf(source("shared-id")))
        val remote = payload(
            "playlists" to listOf(source("shared-id")),
            "playlists_p2" to listOf(source("shared-id"))
        )

        val merged = sync.merge(base, local, remote, localWinsWithoutBase = false, removedHere = setOf("2|shared-id"))

        assertEquals(setOf("shared-id"), ids(merged, "playlists"))
        assertEquals(emptySet<String>(), ids(merged, "playlists_p2"))
    }

    @Test
    fun `profile deletion tombstones prune cloud sources without a merge base`() {
        val local = payload("playlists" to listOf(source("shared-id")))
        val remote = payload(
            "playlists" to listOf(source("shared-id")),
            "playlists_p2" to listOf(source("profile-two-source"))
        )

        val merged = sync.merge(
            null,
            local,
            remote,
            localWinsWithoutBase = true,
            removedHere = setOf("2|profile-two-source")
        )

        assertEquals(setOf("shared-id"), ids(merged, "playlists"))
        assertEquals(emptySet<String>(), ids(merged, "playlists_p2"))
    }

    @Test
    fun `a profile with its own drive keeps the copy the main sync does not carry`() {
        every { prefs.profilesWithOwnDriveSync } returns setOf(2)
        val base = payload(
            "playlists" to listOf(source("one")),
            "playlists_p2" to listOf(source("two"))
        )
        val local = payload("playlists" to listOf(source("one")))
        val remote = payload(
            "playlists" to listOf(source("one")),
            "playlists_p2" to listOf(source("two"))
        )

        val merged = sync.merge(base, local, remote, localWinsWithoutBase = false, removedHere = emptySet())

        assertEquals(setOf("two"), ids(merged, "playlists_p2"))
    }

    @Test
    fun `the main merge does not claim another profile's key as deleted`() {
        every { prefs.profilesWithOwnDriveSync } returns setOf(2)
        val base = payload(
            "playlists" to listOf(source("one")),
            "playlists_p2" to listOf(source("two"))
        )
        val local = withManifest(payload("playlists" to listOf(source("one"))), keys = setOf("playlists"), fields = emptySet())
        val remote = withManifest(payload("playlists" to listOf(source("one"))), keys = setOf("playlists"), fields = emptySet())

        val merged = sync.merge(base, local, remote, localWinsWithoutBase = false, removedHere = emptySet())

        org.junit.Assert.assertFalse(merged.has("playlists_p2"))
        val manifest = SyncManifest.parse(merged)
        org.junit.Assert.assertTrue(manifest != null)
        org.junit.Assert.assertFalse("playlists_p2" in manifest!!.keys)
        org.junit.Assert.assertTrue("playlists" in manifest.keys)
    }

    @Test
    fun `a sender that cannot write series fields does not clear them in a base merge`() {
        val base = payload("playlists" to listOf(seriesSource("one", "base", series = true)))
        val local = payload("playlists" to listOf(seriesSource("one", "base", series = true)))
        val remote = withManifest(
            payload("playlists" to listOf(seriesSource("one", "remote", series = false))),
            keys = setOf("playlists"), fields = emptySet()
        )

        val merged = sync.merge(base, local, remote, localWinsWithoutBase = false, removedHere = emptySet())

        val row = mergedRow(merged, "one")
        org.junit.Assert.assertEquals("remote", row.getString("name"))
        org.junit.Assert.assertEquals("guide-a", row.getString("seriesEntries"))
        org.junit.Assert.assertEquals("show-a", row.getString("seriesId"))
    }

    @Test
    fun `a sender that can write series fields still clears them when they are gone`() {
        val base = payload("playlists" to listOf(seriesSource("one", "base", series = true)))
        val local = payload("playlists" to listOf(seriesSource("one", "local", series = true)))
        val remote = withManifest(
            payload("playlists" to listOf(seriesSource("one", "remote", series = false))),
            keys = setOf("playlists"), fields = SyncManifest.PLAYLIST_FIELDS
        )

        val merged = sync.merge(base, local, remote, localWinsWithoutBase = false, removedHere = emptySet())

        val row = mergedRow(merged, "one")
        org.junit.Assert.assertFalse(row.has("seriesEntries"))
    }

    @Test
    fun `a merged copy claims only keys it actually carries`() {
        val local = withManifest(payload("playlists" to listOf(source("one"))), keys = setOf("playlists", "favorites"), fields = emptySet())
        val remote = withManifest(payload("playlists" to listOf(source("one"))), keys = setOf("playlists", "favorite_stubs"), fields = setOf("seriesEntries"))

        val merged = sync.merge(null, local, remote, localWinsWithoutBase = true, removedHere = emptySet())

        val manifest = SyncManifest.parse(merged)
        org.junit.Assert.assertTrue(manifest != null)
        // Neither favorites nor favorite_stubs is in the copy: claiming them would make every
        // other device delete its own values.
        org.junit.Assert.assertTrue("playlists" in manifest!!.keys)
        org.junit.Assert.assertFalse("favorites" in manifest.keys)
        org.junit.Assert.assertFalse("favorite_stubs" in manifest.keys)
        org.junit.Assert.assertEquals(setOf("seriesEntries"), manifest.playlistFields)
    }

    @Test
    fun `a blind remote does not drop a key only this device has`() {
        val base = payload("playlists" to listOf(source("one")), "favorite_stubs" to listOf(source("KAYU")))
        val local = withManifest(
            payload("playlists" to listOf(source("one")), "favorite_stubs" to listOf(source("KAYU"))),
            keys = setOf("playlists", "favorite_stubs"), fields = emptySet()
        )
        // An older build or a phone: no manifest, and its copy never carried favorite_stubs.
        val remote = payload("playlists" to listOf(source("one")))

        val merged = sync.merge(base, local, remote, localWinsWithoutBase = false, removedHere = emptySet())

        org.junit.Assert.assertTrue(merged.has("favorite_stubs"))
        org.junit.Assert.assertTrue("favorite_stubs" in SyncManifest.parse(merged)!!.keys)
    }

    @Test
    fun `a blind remote does not drop the playlists list`() {
        val base = payload("playlists" to listOf(source("one")), "epg_sources" to listOf(source("guide")))
        val local = withManifest(
            payload("playlists" to listOf(source("one")), "epg_sources" to listOf(source("guide"))),
            keys = setOf("playlists", "epg_sources"), fields = emptySet()
        )
        val remote = payload("epg_sources" to listOf(source("guide")))

        val merged = sync.merge(base, local, remote, localWinsWithoutBase = false, removedHere = emptySet())

        org.junit.Assert.assertEquals(setOf("one"), ids(merged, "playlists"))
    }

    @Test
    fun `a key the sender knowingly deleted is not resurrected`() {
        val entry = JSONObject().put("t", "b").put("v", true)
        val base = payload("playlists" to listOf(source("one"))).put("show_import_progress", entry)
        val local = payload("playlists" to listOf(source("one"))).put("show_import_progress", entry)
        val remote = withManifest(
            payload("playlists" to listOf(source("one"))),
            keys = setOf("playlists", "show_import_progress"), fields = emptySet()
        )

        val merged = sync.merge(base, local, remote, localWinsWithoutBase = false, removedHere = emptySet())

        org.junit.Assert.assertFalse(merged.has("show_import_progress"))
        org.junit.Assert.assertTrue("show_import_progress" in SyncManifest.parse(merged)!!.keys)
    }

    @Test
    fun `recording watched spots merge per recording, newest change wins`() {
        fun watchedOf(vararg entries: Pair<String, String>): Pair<String, JSONObject> {
            val o = JSONObject()
            entries.forEach { o.put(it.first, it.second) }
            return "recording_watched" to JSONObject().put("t", "str").put("v", o.toString())
        }
        val base = JSONObject().put(watchedOf("a" to "100,1000,10", "b" to "W,10").first, watchedOf("a" to "100,1000,10", "b" to "W,10").second)
        val local = JSONObject().put(watchedOf("a" to "200,1000,20", "b" to "W,10").first, watchedOf("a" to "200,1000,20", "b" to "W,10").second)
        val remote = JSONObject().put(watchedOf("a" to "150,1000,15", "b" to "W,30").first, watchedOf("a" to "150,1000,15", "b" to "W,30").second)

        val merged = sync.merge(base, local, remote, localWinsWithoutBase = false, removedHere = emptySet())

        val spots = JSONObject(merged.getJSONObject("recording_watched").getString("v"))
        org.junit.Assert.assertEquals("200,1000,20", spots.getString("a"))
        org.junit.Assert.assertEquals("W,30", spots.getString("b"))
    }

    @Test
    fun `favorites are kept when the other TV never set them`() {
        fun favorites(vararg keys: String) = JSONObject()
            .put("favorites", JSONObject().put("t", "str").put("v", JSONArray(keys.toList()).toString()))
        val base = payload("playlists" to listOf(source("one"))).put("favorites", favorites("a", "b").getJSONObject("favorites"))
        val local = payload("playlists" to listOf(source("one"))).put("favorites", favorites("a", "b").getJSONObject("favorites"))
        val remote = withManifest(
            payload("playlists" to listOf(source("one"))),
            keys = setOf("playlists", "favorites", "favorite_stubs"),
            fields = emptySet()
        )

        val merged = sync.merge(base, local, remote, localWinsWithoutBase = false, removedHere = emptySet())

        val kept = JSONArray(merged.getJSONObject("favorites").getString("v"))
        assertEquals(listOf("a", "b"), (0 until kept.length()).map { kept.getString(it) })
        val manifest = SyncManifest.parse(merged)!!
        org.junit.Assert.assertFalse("favorite_stubs" in manifest.keys)
        org.junit.Assert.assertTrue(merged.has("favorites"))
    }

    @Test
    fun `first sync combines favorites from both TVs even when the winner has none`() {
        fun favorites(vararg keys: String) = JSONObject()
            .put("favorites", JSONObject().put("t", "str").put("v", JSONArray(keys.toList()).toString()))
        val local = payload("playlists" to listOf(source("one")))
            .put("favorites", favorites("mine").getJSONObject("favorites"))
        val remote = payload("playlists" to listOf(source("one")))
            .put("favorites", favorites("theirs").getJSONObject("favorites"))

        val merged = sync.merge(null, local, remote, localWinsWithoutBase = false, removedHere = emptySet())

        val kept = JSONArray(merged.getJSONObject("favorites").getString("v"))
        assertEquals(listOf("theirs", "mine"), (0 until kept.length()).map { kept.getString(it) })
    }

    @Test
    fun `a sender claiming group order but carrying none does not reset it`() {
        fun orderOf(vararg ids: String): Pair<String, JSONObject> =
            "group_order" to JSONObject().put("t", "str").put("v", JSONArray(ids.toList()).toString())
        fun orderIn(data: JSONObject): List<String> =
            JSONArray(data.getJSONObject("group_order").getString("v")).let { a ->
                (0 until a.length()).map { a.getString(it) }
            }
        val base = JSONObject().put(orderOf("a", "b", "c").first, orderOf("a", "b", "c").second)
        val local = JSONObject().put(orderOf("a", "b", "c").first, orderOf("a", "b", "c").second)
        // The other TV never set an order of its own, but its build claims the key.
        val remote = withManifest(
            JSONObject().put("playlists", JSONObject().put("t", "str").put("v", "[]")),
            keys = setOf("playlists", "group_order"), fields = emptySet()
        )

        val merged = sync.merge(base, local, remote, localWinsWithoutBase = false, removedHere = emptySet())

        assertEquals(listOf("a", "b", "c"), orderIn(merged))
    }

    @Test
    fun `a local group reorder wins and keeps the other side's additions after it`() {
        fun orderOf(vararg ids: String): Pair<String, JSONObject> =
            "group_order" to JSONObject().put("t", "str").put("v", JSONArray(ids.toList()).toString())
        fun orderIn(data: JSONObject): List<String> =
            JSONArray(data.getJSONObject("group_order").getString("v")).let { a ->
                (0 until a.length()).map { a.getString(it) }
            }
        val base = JSONObject().put(orderOf("a", "b", "c").first, orderOf("a", "b", "c").second)
        val local = JSONObject().put(orderOf("c", "a", "b").first, orderOf("c", "a", "b").second)
        val remote = withManifest(
            JSONObject()
                .put(orderOf("a", "b", "c", "d").first, orderOf("a", "b", "c", "d").second),
            keys = setOf("group_order"), fields = emptySet()
        )

        val merged = sync.merge(base, local, remote, localWinsWithoutBase = false, removedHere = emptySet())

        assertEquals(listOf("c", "a", "b", "d"), orderIn(merged))
    }

    @Test
    fun `a first sync keeps the losing side's group order when the winner has none`() {
        fun orderOf(vararg ids: String): Pair<String, JSONObject> =
            "group_order_p2" to JSONObject().put("t", "str").put("v", JSONArray(ids.toList()).toString())
        val local = JSONObject().put(orderOf("a", "b").first, orderOf("a", "b").second)
        val remote = payload("playlists" to listOf(source("one")))

        val merged = sync.merge(null, local, remote, localWinsWithoutBase = false, removedHere = emptySet())

        val order = JSONArray(merged.getJSONObject("group_order_p2").getString("v"))
        assertEquals(listOf("a", "b"), (0 until order.length()).map { order.getString(it) })
    }

    @Test
    fun `custom 24-7 channel definitions added on both TVs are combined`() {
        val local = JSONObject().put("custom_channels", customEntry(listOf(customDef("a"))))
        val remote = JSONObject().put("custom_channels", customEntry(listOf(customDef("b"))))

        val merged = sync.merge(null, local, remote, localWinsWithoutBase = true, removedHere = emptySet())

        assertEquals(setOf("a", "b"), customIds(merged, "custom_channels"))
    }

    @Test
    fun `custom 24-7 channel edits on this TV win over the other TV's copy`() {
        val base = JSONObject().put("custom_channels", customEntry(listOf(customDef("a", name = "Old"))))
        val local = JSONObject().put("custom_channels", customEntry(listOf(customDef("a", name = "New"))))
        val remote = JSONObject().put("custom_channels", customEntry(listOf(customDef("a", name = "Old"))))

        val merged = sync.merge(base, local, remote, localWinsWithoutBase = false, removedHere = emptySet())

        val row = customRows(merged, "custom_channels").single()
        assertEquals("a", row.getString("id"))
        assertEquals("New", row.getString("name"))
    }

    @Test
    fun `custom 24-7 channel removed on this TV stays removed`() {
        val base = JSONObject().put("custom_channels", customEntry(listOf(customDef("a"), customDef("b"))))
        val local = JSONObject().put("custom_channels", customEntry(listOf(customDef("b"))))
        val remote = JSONObject().put("custom_channels", customEntry(listOf(customDef("a"), customDef("b"))))

        val merged = sync.merge(base, local, remote, localWinsWithoutBase = false, removedHere = setOf("1|a"))

        assertEquals(setOf("b"), customIds(merged, "custom_channels"))
    }

    @Test
    fun `custom 24-7 channels of different profiles stay separate`() {
        val local = JSONObject().put("custom_channels_p2", customEntry(listOf(customDef("two"))))
        val remote = JSONObject()
            .put("custom_channels", customEntry(listOf(customDef("one"))))
            .put("custom_channels_p2", customEntry(listOf(customDef("two"), customDef("three"))))

        val merged = sync.merge(null, local, remote, localWinsWithoutBase = true, removedHere = emptySet())

        assertEquals(setOf("one"), customIds(merged, "custom_channels"))
        assertEquals(setOf("two", "three"), customIds(merged, "custom_channels_p2"))
    }

    @Test
    fun `a removed 24-7 channel is not resurrected without a merge base`() {
        val local = JSONObject()
        val remote = JSONObject().put("custom_channels", customEntry(listOf(customDef("a"))))

        val merged = sync.merge(null, local, remote, localWinsWithoutBase = true, removedHere = setOf("1|a"))

        assertEquals(emptySet<String>(), customIds(merged, "custom_channels"))
    }

    private fun source(id: String) = JSONObject().put("id", id).put("name", id)

    private fun addonSource(id: String, enabled: Boolean, at: Long, catalog: String = "cat-a") =
        JSONObject()
            .put("id", id)
            .put("name", "Addon")
            .put("url", "https://addon.example")
            .put("enabled", enabled)
            .put("enabledAt", at)
            .put("sourceType", "addon")
            .put("addonType", "movie")
            .put("addonCatalog", catalog)
            .put("importVod", false)
            .put("vodSwitchSet", true)

    private fun addonMark(id: String, enabled: Boolean, at: Long) =
        JSONObject().put("enabled", enabled).put("at", at)

    private fun addonMapEntry(vararg marks: Pair<String, JSONObject>) =
        JSONObject().put("t", "str").put("v", JSONObject().apply {
            marks.forEach { (id, mark) -> put(id, mark) }
        }.toString())

    @Test
    fun `fresh enabled addon row and map survive an older remote disable`() {
        val id = "addon_shared"
        val local = payload("playlists" to listOf(addonSource(id, true, 1_000L)))
            .put("addon_enabled_by_tv", addonMapEntry(id to addonMark(id, true, 1_000L)))
        val remote = payload("playlists" to listOf(addonSource(id, false, 500L)))
            .put("addon_enabled_by_tv", addonMapEntry(id to addonMark(id, false, 500L)))

        val merged = sync.merge(null, local, remote, localWinsWithoutBase = true, removedHere = emptySet())

        val row = mergedRow(merged, id)
        assertEquals(true, row.getBoolean("enabled"))
        assertEquals(1_000L, row.getLong("enabledAt"))
        val map = JSONObject(merged.getJSONObject("addon_enabled_by_tv").getString("v"))
        assertEquals(true, map.getJSONObject(id).getBoolean("enabled"))
        assertEquals(1_000L, map.getJSONObject(id).getLong("at"))
    }

    @Test
    fun `newer intentional disable still beats an older enable`() {
        val id = "addon_shared"
        val local = payload("playlists" to listOf(addonSource(id, true, 1_000L)))
        val remote = payload("playlists" to listOf(addonSource(id, false, 2_000L)))

        val merged = sync.merge(null, local, remote, localWinsWithoutBase = true, removedHere = emptySet())

        val row = mergedRow(merged, id)
        assertEquals(false, row.getBoolean("enabled"))
        assertEquals(2_000L, row.getLong("enabledAt"))
    }

    @Test
    fun `equal time disable wins deterministically in both merge directions`() {
        val id = "addon_shared"
        val on = payload("playlists" to listOf(addonSource(id, true, 1_500L)))
        val off = payload("playlists" to listOf(addonSource(id, false, 1_500L)))

        val forward = sync.merge(null, on, off, localWinsWithoutBase = true, removedHere = emptySet())
        val reverse = sync.merge(null, off, on, localWinsWithoutBase = false, removedHere = emptySet())

        assertEquals(false, mergedRow(forward, id).getBoolean("enabled"))
        assertEquals(false, mergedRow(reverse, id).getBoolean("enabled"))
    }

    @Test
    fun `missing timestamps resolve to disabled deterministically in both merge directions`() {
        val id = "addon_same"
        val localOn = payload("playlists" to listOf(addonSource(id, true, 0L)))
        val remoteOff = payload("playlists" to listOf(addonSource(id, false, 0L)))

        val forward = sync.merge(null, localOn, remoteOff, localWinsWithoutBase = true, removedHere = emptySet())
        val reverse = sync.merge(null, localOn, remoteOff, localWinsWithoutBase = false, removedHere = emptySet())
        val swapped = sync.merge(null, remoteOff, localOn, localWinsWithoutBase = true, removedHere = emptySet())

        assertEquals(false, mergedRow(forward, id).getBoolean("enabled"))
        assertEquals(false, mergedRow(reverse, id).getBoolean("enabled"))
        assertEquals(false, mergedRow(swapped, id).getBoolean("enabled"))
    }

    @Test
    fun `duplicate collapse preserves a newer disabled duplicate`() {
        val url = "https://addon.example"
        val sharedId = addonListId(url, "cat-a", "movie")
        val oldEnabled = com.nuvio.tv.livetv.model.PlaylistSource(
            id = sharedId, name = "Addon", url = url, enabled = true, enabledAt = 500L,
            sourceType = "addon", addonType = "movie", addonCatalog = "cat-a", importVod = false
        )
        val newDisabled = com.nuvio.tv.livetv.model.PlaylistSource(
            id = "legacy-random", name = "Addon", url = url, enabled = false, enabledAt = 2_000L,
            sourceType = "addon", addonType = "movie", addonCatalog = "cat-a", importVod = false
        )

        val collapsed = com.nuvio.tv.livetv.data.AddonListDuplicates.collapse(listOf(oldEnabled, newDisabled))

        assertEquals(1, collapsed.size)
        assertEquals(sharedId, collapsed.single().id)
        assertEquals(false, collapsed.single().enabled)
        assertEquals(2_000L, collapsed.single().enabledAt)
    }

    private fun customDef(id: String, name: String = id) = JSONObject()
        .put("id", id).put("name", name).put("poster", "").put("anchor", 1_000L)
        .put("shuffle", false).put("lang", "").put("items", JSONArray())

    private fun customEntry(defs: List<JSONObject>) =
        JSONObject().put("t", "str").put("v", JSONArray(defs).toString())

    private fun customIds(data: JSONObject, key: String): Set<String> =
        customRows(data, key).mapTo(LinkedHashSet()) { it.getString("id") }

    private fun customRows(data: JSONObject, key: String): List<JSONObject> {
        val raw = data.optJSONObject(key)?.optString("v") ?: return emptyList()
        val arr = JSONArray(raw)
        return (0 until arr.length()).map { arr.getJSONObject(it) }
    }

    private fun seriesSource(id: String, name: String, series: Boolean): JSONObject =
        JSONObject().put("id", id).put("name", name).apply {
            if (series) {
                put("seriesId", "show-a")
                put("seriesType", "channel")
                put("seriesPoster", "https://example.invalid/poster.png")
                put("seriesAnchorMs", 123L)
                put("seriesEntries", "guide-a")
            }
        }

    private fun withManifest(data: JSONObject, keys: Set<String>, fields: Set<String>): JSONObject =
        data.put(SyncManifest.KEY, SyncManifest.entry(keys, fields))

    private fun mergedRow(data: JSONObject, id: String): JSONObject {
        val arr = JSONArray(data.getJSONObject("playlists").getString("v"))
        return (0 until arr.length()).map { arr.getJSONObject(it) }.first { it.getString("id") == id }
    }

    private fun payload(vararg lists: Pair<String, List<JSONObject>>): JSONObject = JSONObject().apply {
        lists.forEach { (key, sources) ->
            put(key, JSONObject().put("t", "str").put("v", JSONArray(sources).toString()))
        }
    }

    private fun ids(data: JSONObject, key: String): Set<String> =
        data.optJSONObject(key)?.optString("v")?.let(::JSONArray)?.let { array ->
            (0 until array.length()).mapTo(LinkedHashSet()) { array.getJSONObject(it).getString("id") }
        }.orEmpty()
}
