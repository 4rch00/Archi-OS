package com.nuvio.tv.ui.screens.player

import androidx.media3.common.MimeTypes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Add-ons may declare a stream's kind without putting it in the URL ("dash" for an extensionless
 * manifest): the player has to recognise it from that hint, or an adaptive stream is opened as a
 * progressive one. A real path extension still wins.
 */
class PlayerMediaSourceFactoryDeclaredTypeTest {
    @Test
    fun `declared dash and hls map to adaptive mime types`() {
        assertEquals(MimeTypes.APPLICATION_MPD, PlayerMediaSourceFactory.mimeTypeFromDeclaredType("dash"))
        assertEquals(MimeTypes.APPLICATION_MPD, PlayerMediaSourceFactory.mimeTypeFromDeclaredType(" MPD "))
        assertEquals(MimeTypes.APPLICATION_M3U8, PlayerMediaSourceFactory.mimeTypeFromDeclaredType("hls"))
        assertEquals(MimeTypes.APPLICATION_M3U8, PlayerMediaSourceFactory.mimeTypeFromDeclaredType("m3u8"))
        assertNull(PlayerMediaSourceFactory.mimeTypeFromDeclaredType("movie"))
        assertNull(PlayerMediaSourceFactory.mimeTypeFromDeclaredType(null))
    }

    @Test
    fun `an extensionless url takes its mime type from the declared type`() {
        assertEquals(
            MimeTypes.APPLICATION_MPD,
            PlayerMediaSourceFactory.inferMimeType(
                url = "https://fixture.invalid/manifest",
                filename = null,
                declaredType = "dash",
            )
        )
        assertEquals(
            MimeTypes.APPLICATION_M3U8,
            PlayerMediaSourceFactory.inferMimeType(
                url = "https://fixture.invalid/play",
                filename = null,
                declaredType = "hls",
            )
        )
    }

    @Test
    fun `a path extension still wins over the declared type`() {
        assertEquals(
            MimeTypes.APPLICATION_M3U8,
            PlayerMediaSourceFactory.inferMimeType(
                url = "https://fixture.invalid/live.m3u8",
                filename = null,
                declaredType = "dash",
            )
        )
    }
}
