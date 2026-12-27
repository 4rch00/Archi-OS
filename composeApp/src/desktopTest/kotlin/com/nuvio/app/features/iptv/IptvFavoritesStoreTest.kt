package com.nuvio.app.features.iptv

import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class IptvFavoritesStoreTest {
    private lateinit var dir: java.nio.file.Path

    @BeforeTest
    fun setUp() {
        dir = Files.createTempDirectory("iptv-favorites-test")
        System.setProperty("nuvio.iptv.storageDir", dir.toString())
    }

    @AfterTest
    fun tearDown() {
        System.clearProperty("nuvio.iptv.storageDir")
        dir.toFile().deleteRecursively()
    }

    @Test
    fun savedFavouritesKeepTheOrderTheyWereStarred() {
        val starred = linkedSetOf("pl:z", "pl:a", "pl:m")
        IptvFavoritesStore.save(starred)
        assertEquals(listOf("pl:z", "pl:a", "pl:m"), IptvFavoritesStore.load().toList())
    }

    @Test
    fun everyProfileStartsWithoutFavouritesAndHasItsOwn() {
        IptvFavoritesStore.save(linkedSetOf("pl:a", "pl:b"), 1)
        IptvTvFavorites.save(listOf("pl|a|A", "pl|b|B"), 1)
        assertEquals(emptySet(), IptvFavoritesStore.load(2))
        assertEquals(emptyList(), IptvTvFavorites.load(2))

        IptvFavoritesStore.save(setOf("pl:c"), 2)
        IptvTvFavorites.save(listOf("pl|c|C"), 2)
        assertEquals(setOf("pl:c"), IptvFavoritesStore.load(2))
        assertEquals(setOf("pl:a", "pl:b"), IptvFavoritesStore.load(1))
        assertEquals(emptyList(), IptvTvFavorites.load(3))
        assertEquals(listOf(2), IptvFavoriteLists.savedProfiles())

        IptvFavoriteLists.deleteOtherProfiles()
        assertEquals(emptyList(), IptvTvFavorites.load(2))
        assertEquals(listOf("pl|a|A", "pl|b|B"), IptvTvFavorites.load(1))
    }
}
