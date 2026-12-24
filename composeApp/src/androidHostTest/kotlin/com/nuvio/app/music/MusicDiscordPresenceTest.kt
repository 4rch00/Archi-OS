package com.nuvio.app.music

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MusicDiscordPresenceTest {
    @Test
    fun aShortCleanThumbnailIsUsedAsIs() {
        assertEquals(
            "https://lh3.googleusercontent.com/abc=w544-h544",
            discordArtwork("dQw4w9WgXcQ", "https://lh3.googleusercontent.com/abc=w544-h544")
        )
    }

    @Test
    fun aThumbnailWithAQueryStringFallsBackToTheVideoImage() {
        assertEquals(
            "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg",
            discordArtwork("dQw4w9WgXcQ", "https://example.com/a.jpg?sig=1")
        )
    }

    @Test
    fun aTooLongThumbnailFallsBackToTheVideoImage() {
        val long = "https://example.com/" + "a".repeat(260)
        assertEquals(
            "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg",
            discordArtwork("dQw4w9WgXcQ", long)
        )
    }

    @Test
    fun noUsableImageGivesNull() {
        assertNull(discordArtwork("local-file-1", null))
        assertNull(discordArtwork("short", "not a url"))
    }
}
