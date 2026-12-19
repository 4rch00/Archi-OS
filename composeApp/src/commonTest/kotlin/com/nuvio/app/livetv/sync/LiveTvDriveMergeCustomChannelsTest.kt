package com.nuvio.app.livetv.sync

import com.nuvio.app.livetv.data.SyncManifest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

class LiveTvDriveMergeCustomChannelsTest {
    private fun entry(raw: String): JsonObject = buildJsonObject {
        put("t", "str")
        put("v", raw)
    }

    private fun payload(vararg entries: Pair<String, String>): JsonObject = buildJsonObject {
        entries.forEach { (key, raw) -> put(key, entry(raw)) }
    }

    private fun customDefsJson(vararg defs: Pair<String, String>): String = buildJsonArray {
        defs.forEach { (id, name) ->
            add(buildJsonObject {
                put("id", id)
                put("name", name)
                put("poster", "")
                put("anchor", 1_000L)
                put("shuffle", false)
                put("lang", "")
                put("items", JsonArray(emptyList()))
            })
        }
    }.toString()

    private fun customRows(data: JsonObject, key: String): List<JsonObject> {
        val raw = ((data[key] as? JsonObject)?.get("v") as? JsonPrimitive)?.contentOrNull ?: return emptyList()
        val arr = kotlinx.serialization.json.Json.parseToJsonElement(raw) as? JsonArray
        return arr?.mapNotNull { it as? JsonObject } ?: emptyList()
    }

    private fun customIds(data: JsonObject, key: String): Set<String> =
        customRows(data, key).mapNotNull { (it["id"] as? JsonPrimitive)?.contentOrNull }.toSet()

    private fun customNames(data: JsonObject, key: String): Map<String, String> =
        customRows(data, key).associate { row ->
            val id = (row["id"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val name = (row["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            id to name
        }

    @Test
    fun `custom channels added on both devices are unioned without a base`() {
        val local = payload("custom_channels" to customDefsJson("a" to "Local A", "local-only" to "Local Only"))
        val remote = payload("custom_channels" to customDefsJson("a" to "Remote A", "remote-only" to "Remote Only"))

        val merged = mergeLiveTvSetups(
            base = null,
            local = local,
            remote = remote,
            localWinsWithoutBase = true,
            removedHere = emptySet(),
        )

        assertEquals(setOf("a", "local-only", "remote-only"), customIds(merged, "custom_channels"))
        assertEquals("Local A", customNames(merged, "custom_channels")["a"])
    }

    @Test
    fun `custom channel edits on this device win against the base while remote-only edits survive`() {
        val base = payload("custom_channels" to customDefsJson("a" to "Old A", "b" to "Old B"))
        val local = payload("custom_channels" to customDefsJson("a" to "New A", "b" to "Old B"))
        val remote = payload("custom_channels" to customDefsJson("a" to "Old A", "b" to "Remote B"))

        val merged = mergeLiveTvSetups(
            base = base,
            local = local,
            remote = remote,
            localWinsWithoutBase = false,
            removedHere = emptySet(),
        )

        assertEquals(mapOf("a" to "New A", "b" to "Remote B"), customNames(merged, "custom_channels"))
    }

    @Test
    fun `removed custom channel tombstone is profile scoped`() {
        val base = payload(
            "custom_channels" to customDefsJson("a" to "A", "b" to "B"),
            "custom_channels_p2" to customDefsJson("a" to "P2 A", "b" to "P2 B"),
        )
        val local = payload(
            "custom_channels" to customDefsJson("b" to "B"),
            "custom_channels_p2" to customDefsJson("a" to "P2 A"),
        )
        val remote = payload(
            "custom_channels" to customDefsJson("a" to "A", "b" to "B"),
            "custom_channels_p2" to customDefsJson("a" to "P2 A", "b" to "P2 B"),
        )

        val merged = mergeLiveTvSetups(
            base = base,
            local = local,
            remote = remote,
            localWinsWithoutBase = false,
            removedHere = setOf("1|a", "2|b"),
        )

        assertEquals(setOf("b"), customIds(merged, "custom_channels"))
        assertEquals(setOf("a"), customIds(merged, "custom_channels_p2"))
    }

    @Test
    fun `custom channel removed without a base stays removed with a scoped tombstone`() {
        val local = payload("custom_channels" to customDefsJson("keep" to "Keep"))
        val remote = payload("custom_channels" to customDefsJson("keep" to "Keep", "gone" to "Gone"))

        val merged = mergeLiveTvSetups(
            base = null,
            local = local,
            remote = remote,
            localWinsWithoutBase = false,
            removedHere = setOf("1|gone"),
        )

        assertEquals(setOf("keep"), customIds(merged, "custom_channels"))
    }

    @Test
    fun `missing remote custom channel list does not wipe local definitions`() {
        val base = payload("custom_channels" to customDefsJson("a" to "Old A"))
        val local = payload("custom_channels" to customDefsJson("a" to "New A"))
        val remote = buildJsonObject {
            put(SyncManifest.KEY, SyncManifest.entry(setOf("custom_channels"), emptySet())!!)
        }

        val merged = mergeLiveTvSetups(
            base = base,
            local = local,
            remote = remote,
            localWinsWithoutBase = false,
            removedHere = emptySet(),
        )

        assertEquals(mapOf("a" to "New A"), customNames(merged, "custom_channels"))
    }

    @Test
    fun `different profiles custom channels stay separate without a base`() {
        val local = payload("custom_channels_p2" to customDefsJson("two" to "Two"))
        val remote = payload(
            "custom_channels" to customDefsJson("one" to "One"),
            "custom_channels_p2" to customDefsJson("two" to "Two", "three" to "Three"),
        )

        val merged = mergeLiveTvSetups(
            base = null,
            local = local,
            remote = remote,
            localWinsWithoutBase = true,
            removedHere = emptySet(),
        )

        assertEquals(setOf("one"), customIds(merged, "custom_channels"))
        assertEquals(setOf("two", "three"), customIds(merged, "custom_channels_p2"))
    }

    @Test
    fun `explicit empty remote custom channel list deletes definitions`() {
        val base = payload("custom_channels" to customDefsJson("a" to "A", "b" to "B"))
        val local = payload("custom_channels" to customDefsJson("a" to "A", "b" to "B"))
        val remote = payload("custom_channels" to "[]")

        val merged = mergeLiveTvSetups(
            base = base,
            local = local,
            remote = remote,
            localWinsWithoutBase = false,
            removedHere = emptySet(),
        )

        assertEquals(emptySet(), customIds(merged, "custom_channels"))
    }

    @Test
    fun `merged manifest uses exact carried keys instead of stripping profile suffixes`() {
        val local = buildJsonObject {
            put("custom_channels", entry(customDefsJson("one" to "One")))
            put(SyncManifest.KEY, SyncManifest.entry(setOf("custom_channels"), emptySet())!!)
        }
        val remote = payload("custom_channels_p2" to customDefsJson("two" to "Two"))

        val merged = mergeLiveTvSetups(
            base = null,
            local = local,
            remote = remote,
            localWinsWithoutBase = true,
            removedHere = emptySet(),
        )

        val manifest = SyncManifest.parse(merged)
        assertTrue(manifest != null)
        assertTrue("custom_channels" in manifest!!.keys)
        assertTrue("custom_channels_p2" in manifest.keys)
    }
}
