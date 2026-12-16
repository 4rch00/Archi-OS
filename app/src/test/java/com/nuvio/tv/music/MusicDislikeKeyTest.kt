package com.nuvio.tv.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class MusicDislikeKeyTest {

    @Test
    fun `versions of the same song by the same artist share a key`() {
        val plain = MusicSettings.songKey("Midnight City", "M83")
        assertEquals(plain, MusicSettings.songKey("Midnight City (Official Video)", "M83"))
        assertEquals(plain, MusicSettings.songKey("Midnight City - Remastered 2023", "M83"))
        assertEquals(plain, MusicSettings.songKey("Midnight City [Lyrics]", "m83"))
        assertEquals(plain, MusicSettings.songKey("Midnight City", "M83 feat. Someone"))
    }

    @Test
    fun `accents fold so accented and plain spellings share a key`() {
        assertEquals(
            MusicSettings.songKey("Halo", "Beyonce"),
            MusicSettings.songKey("Halo", "Beyoncé")
        )
        assertEquals(
            MusicSettings.songKey("Señorita", "Shawn Mendes"),
            MusicSettings.songKey("Senorita", "Shawn Mendes")
        )
    }

    @Test
    fun `a different song or artist is a different key`() {
        val base = MusicSettings.songKey("Midnight City", "M83")
        assertNotEquals(base, MusicSettings.songKey("Midnight City", "Someone Else"))
        assertNotEquals(base, MusicSettings.songKey("Other Song", "M83"))
    }
}
