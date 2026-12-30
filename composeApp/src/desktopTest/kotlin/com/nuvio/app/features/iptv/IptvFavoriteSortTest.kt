package com.nuvio.app.features.iptv

import kotlin.test.Test
import kotlin.test.assertEquals

class IptvFavoriteSortTest {
    @Test
    fun bestCopiesFirstAndTheOthersAtTheEnd() = assertEquals(
        listOf("DE: ZDF FHD", "DE: RTL 4K", "DE: VOX HD", "DE: Bergblick", "DE: ZDF HD", "DE: RTL HD", "DE: RTL SD"),
        IptvFavoriteSort.sorted(listOf("DE: Bergblick", "DE: RTL SD", "DE: RTL HD", "DE: RTL 4K", "DE: ZDF HD", "DE: ZDF FHD", "DE: VOX HD")) { it },
    )

    @Test
    fun theNameIsFoundInAnyDress() {
        for (name in listOf("DE: SAT.1 HD", "|DE| SAT.1 FHD", "GER - Sat 1 HEVC", "[DE] SAT1 ᴴᴰ", "SAT.1 1080p 50 FPS")) assertEquals("SAT1", IptvFavoriteSort.channel(name), name)
        assertEquals("ORFSPORT+", IptvFavoriteSort.channel("AT: ORF Sport+ HD"))
    }
}
