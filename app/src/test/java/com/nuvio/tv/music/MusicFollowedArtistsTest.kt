package com.nuvio.tv.music

import com.liskovsoft.mediaserviceinterfaces.data.MediaItem
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicFollowedArtistsTest {
    private fun channel(name: String?, id: String? = null, reload: String? = null) =
        mockk<MediaItem>(relaxed = true).also {
            every { it.title } returns name
            every { it.channelId } returns id
            every { it.reloadPageKey } returns reload
        }

    private fun idOf(item: MediaItem, known: Map<String, String> = emptyMap()) =
        MusicAccountRepository.followedArtist(item, known)?.browseId

    @Test
    fun `a channel id is used when the list has one`() {
        assertEquals("UC1", idOf(channel("Daft Punk", id = "UC1", reload = "key")))
    }

    @Test
    fun `an entry with only a reload key is kept`() {
        assertEquals("account:group:key", idOf(channel("Daft Punk", reload = "key")))
        assertEquals("UC1", idOf(channel("Daft Punk", reload = "key"), mapOf("daft punk" to "UC1")))
    }

    @Test
    fun `entries that can't be opened or named are dropped`() {
        assertNull(idOf(channel("Daft Punk")))
        assertNull(idOf(channel(null, id = "UC1")))
    }

    @Test
    fun `an artist page knows it is followed by id, or by name when the list has no id`() {
        val artists = listOf(
            MusicAccountArtist("UC1", "Daft Punk", null),
            MusicAccountArtist("account:group:key", "Air", null)
        )
        assertTrue(MusicAccountRepository.isFollowed(artists, "UC1", "UCother", "x"))
        assertTrue(MusicAccountRepository.isFollowed(artists, "UC9", "UC9", "air"))
        assertFalse(MusicAccountRepository.isFollowed(artists, "UC9", "UC9", "Daft Punk"))
    }
}
