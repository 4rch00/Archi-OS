package com.nuvio.app.music

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** PROPFIND answers as servers send them, read the way the index walk reads them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MusicWebDavParseTest {
    private val base = "https://dav.example.com/music/"

    private val sample = """
        <?xml version="1.0" encoding="utf-8"?>
        <d:multistatus xmlns:d="DAV:">
          <d:response>
            <d:href>/music/</d:href>
            <d:propstat><d:prop><d:displayname>music</d:displayname>
              <d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat>
          </d:response>
          <d:response>
            <d:href>/music/Daft%20Punk/</d:href>
            <d:propstat><d:prop><d:displayname>Daft Punk</d:displayname>
              <d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat>
          </d:response>
          <d:response>
            <d:href>/music/zz%20last.mp3</d:href>
            <d:propstat><d:prop><d:displayname>zz last.mp3</d:displayname>
              <d:resourcetype/><d:getcontentlength>12345</d:getcontentlength></d:prop></d:propstat>
          </d:response>
          <d:response>
            <d:href>/music/aa%20first.flac</d:href>
            <d:propstat><d:prop>
              <d:resourcetype/><d:getcontentlength>987</d:getcontentlength></d:prop></d:propstat>
          </d:response>
        </d:multistatus>
    """.trimIndent()

    @Test
    fun listingKeepsFoldersFirstAndDropsTheFolderItself() {
        val entries = MusicWebDav.parseEntries(sample, base)
        assertEquals(listOf("Daft Punk", "aa first.flac", "zz last.mp3"), entries.map { it.name })
        assertTrue(entries[0].isDirectory)
        assertFalse(entries[1].isDirectory)
    }

    @Test
    fun hrefsResolveAgainstTheFolderAndSizesAreRead() {
        val entries = MusicWebDav.parseEntries(sample, base).associateBy { it.name }
        assertEquals("https://dav.example.com/music/Daft%20Punk/", entries.getValue("Daft Punk").url)
        assertEquals("https://dav.example.com/music/zz%20last.mp3", entries.getValue("zz last.mp3").url)
        assertEquals(12345L, entries.getValue("zz last.mp3").size)
        // With no display name the name comes from the address.
        assertEquals(987L, entries.getValue("aa first.flac").size)
    }

    @Test
    fun parsedFilesFeedTheIndexWalk() {
        val entries = MusicWebDav.parseEntries(sample, base)
        val indexed = entries.filter { !it.isDirectory }
            .mapNotNull { MusicWebDavIndexLogic.entryFromUrl(base, it.url, it.size, it.name) }
        assertEquals(listOf("aa first.flac", "zz last.mp3"), indexed.map { it.name })
        assertTrue(indexed.all { it.folder.isEmpty() })
    }
}
