package com.nuvio.tv.livetv.ui

import com.nuvio.tv.livetv.data.AddonChannels
import com.nuvio.tv.livetv.data.favoriteAliasKey
import com.nuvio.tv.livetv.model.AddonChannelRef
import com.nuvio.tv.livetv.model.ChannelGroup
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.model.LiveTvSettings
import com.nuvio.tv.livetv.model.LiveUserState
import org.junit.Assert.*
import org.junit.Test
import android.app.Application
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], manifest = Config.NONE)
class FavoriteStubsTest {
    private fun channel(key: String, name: String = key, number: Int = 1) =
        LiveChannel(key, "p", "Playlist", name, null, null, null, "group", "group", number, "https://example.test/$key")

    /** A search-only add-on channel, as catalog search builds it (never pulled into a playlist). */
    private fun stub() = LiveChannel(
        key = "addonlist|addonsearch|kayu1",
        sourceId = "addonlist",
        sourceName = "Clown IPTV · Live TV",
        name = "KAYU FOX 28",
        tvgId = "kayu1",
        tvgName = "KAYU FOX 28",
        logo = "https://logo.test/kayu.png",
        groupId = "addonlist::Live TV",
        group = "Live TV",
        number = 0,
        url = AddonChannels.ref("https://addon.test", "tv", "kayu1")
    )

    @Test
    fun `favorited search-only channel shows in Favorites from its stub`() {
        val stub = stub()
        val user = LiveUserState(
            favorites = listOf(stub.key, "a"),
            favoriteStubs = mapOf(stub.key to stub)
        )
        val ui = buildUi(listOf(channel("a", "Alpha")), user, LiveTvSettings(), ChannelGroup.FAVORITES, "", true)
        assertEquals(listOf(stub.key, "a"), ui.channels.map { it.key })
    }

    @Test
    fun `a favorite stays when its group is hidden`() {
        val user = LiveUserState(favorites = listOf("b", "a"), hiddenGroups = setOf("group"))
        val channels = listOf(channel("a", "Alpha"), channel("b", "Bravo"))
        assertEquals(listOf("b", "a"), buildUi(channels, user, LiveTvSettings(), ChannelGroup.FAVORITES, "", true).channels.map { it.key })
    }

    @Test
    fun `pulled-in copy of the same channel wins over the stub`() {
        val stub = stub()
        val imported = LiveChannel(
            key = "addonbase|kayu1|KAYU FOX 28",
            sourceId = "addonbase",
            sourceName = "Clown IPTV",
            name = "KAYU FOX 28",
            tvgId = "kayu1",
            tvgName = "KAYU FOX 28",
            logo = null,
            groupId = "addonbase::tv",
            group = "Clown IPTV · Live TV",
            number = 0,
            url = "",
            addon = AddonChannelRef(
                addonBaseUrl = "https://addon.test",
                addonName = "Clown IPTV",
                catalogId = "tv",
                channelId = "kayu1",
                channelType = "tv"
            )
        )
        val user = LiveUserState(
            favorites = listOf(stub.key),
            favoriteStubs = mapOf(stub.key to stub)
        )
        val ui = buildUi(listOf(imported), user, LiveTvSettings(), ChannelGroup.FAVORITES, "", true)
        assertEquals(listOf(imported.key), ui.channels.map { it.key })
        assertTrue(channelInGroup(imported, ChannelGroup.FAVORITES, user))
    }

    @Test
    fun `favorite key without a stub still hides (old saved favorites)`() {
        val stub = stub()
        val user = LiveUserState(favorites = listOf(stub.key))
        val ui = buildUi(listOf(channel("a", "Alpha")), user, LiveTvSettings(), ChannelGroup.FAVORITES, "", true)
        assertTrue(ui.channels.isEmpty())
    }

    private fun imported() = LiveChannel(
        key = "addonbase|kayu1|KAYU FOX 28",
        sourceId = "addonbase",
        sourceName = "Clown IPTV",
        name = "KAYU FOX 28",
        tvgId = "kayu1",
        tvgName = "KAYU FOX 28",
        logo = null,
        groupId = "addonbase::tv",
        group = "Clown IPTV · Live TV",
        number = 0,
        url = "",
        addon = AddonChannelRef(
            addonBaseUrl = "https://addon.test",
            addonName = "Clown IPTV",
            catalogId = "tv",
            channelId = "kayu1",
            channelType = "tv"
        )
    )

    @Test
    fun `pulled-in copy aliases to the stub favorite key for toggling`() {
        val stub = stub()
        val imported = imported()
        assertEquals(
            stub.key,
            favoriteAliasKey(listOf(stub.key), mapOf(stub.key to stub), imported)
        )
        // No alias when the stub favorite isn't saved, or for the stub channel itself.
        assertEquals(null, favoriteAliasKey(emptyList(), mapOf(stub.key to stub), imported))
        assertEquals(null, favoriteAliasKey(listOf(stub.key), mapOf(stub.key to stub), stub))
    }

    @Test
    fun `orphan stub does not make its pulled-in copy a favorite`() {
        val stub = stub()
        val user = LiveUserState(favorites = emptyList(), favoriteStubs = mapOf(stub.key to stub))
        assertFalse(channelInGroup(imported(), ChannelGroup.FAVORITES, user))
    }
}
