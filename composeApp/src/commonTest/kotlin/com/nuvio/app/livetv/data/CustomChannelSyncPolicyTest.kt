package com.nuvio.app.livetv.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CustomChannelSyncPolicyTest {
    private val validDef = CustomChannels.encode(
        listOf(
            CustomChannelDef(
                id = "custom_a",
                name = "Show 24/7",
                poster = "",
                anchorMs = 1_000L,
                shuffle = false,
                entries = listOf(
                    CustomChannelEntry(
                        parentType = "series",
                        parentId = "tt1",
                        parentTitle = "Show",
                        videoId = "tt1:1:1",
                        season = 1,
                        episode = 1,
                        title = "Pilot",
                        durationMs = 60_000L
                    )
                )
            )
        )
    )

    @Test
    fun `manifest claims exact custom channel keys only for carried or known profiles`() {
        val base = setOf("favorites", "custom_channels", "show_in_sidebar")

        val noCarried = exactSyncManifestKeys(base, profileIds = setOf(1), carriedCustomProfileIds = emptySet())
        assertFalse("custom_channels" in noCarried)
        assertTrue("favorites" in noCarried)

        val profileOne = exactSyncManifestKeys(base, profileIds = setOf(1), carriedCustomProfileIds = setOf(1))
        assertTrue("custom_channels" in profileOne)
        assertFalse("custom_channels_p2" in profileOne)

        val profileTwo = exactSyncManifestKeys(
            base,
            profileIds = setOf(1, 2),
            carriedCustomProfileIds = setOf(2)
        )
        assertTrue("custom_channels_p2" in profileTwo)
        assertFalse("custom_channels" in profileTwo)
        assertTrue("favorites_p2" in profileTwo)
    }

    @Test
    fun `custom channel manifest claims are exact and never a generic base claim`() {
        val keys = setOf("custom_channels", "show_in_sidebar")
        val manifest = SyncManifest.entry(keys, emptySet())

        assertTrue(customChannelManifestClaims(manifest?.let { SyncManifest.parse(buildManifest(it)) }, "custom_channels"))
        assertFalse(customChannelManifestClaims(manifest?.let { SyncManifest.parse(buildManifest(it)) }, "custom_channels_p2"))
    }

    @Test
    fun `import saves only non-empty definitions and deletes only on an entry or exact claim`() {
        assertEquals(validDef, customChannelTextToSave(validDef))
        assertNull(customChannelTextToSave("[]"))
        assertNull(customChannelTextToSave(""))
        assertNull(customChannelTextToSave("not json"))

        assertTrue(shouldDeleteCustomChannelFile(entryPresent = true, exactManifestClaim = false))
        assertTrue(shouldDeleteCustomChannelFile(entryPresent = false, exactManifestClaim = true))
        assertFalse(shouldDeleteCustomChannelFile(entryPresent = false, exactManifestClaim = false))
    }

    @Test
    fun `profile deletion tombstones are scoped and skip blank ids`() {
        assertEquals(setOf("2|custom_a", "2|custom_b"), profileScopedTombstones(2, listOf("custom_a", " ", "custom_b")))
        assertTrue(profileScopedTombstones(2, listOf("")).isEmpty())
    }

    private fun buildManifest(entry: kotlinx.serialization.json.JsonObject) = kotlinx.serialization.json.buildJsonObject {
        put(SyncManifest.KEY, entry)
    }
}
