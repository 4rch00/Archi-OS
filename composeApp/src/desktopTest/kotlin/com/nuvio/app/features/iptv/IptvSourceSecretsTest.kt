package com.nuvio.app.features.iptv

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IptvSourceSecretsTest {
    private fun inOwnFolder(block: (java.nio.file.Path) -> Unit) {
        val before = System.getProperty("nuvio.iptv.storageDir")
        val folder = Files.createTempDirectory("iptv-secrets")
        System.setProperty("nuvio.iptv.storageDir", folder.toString())
        try {
            block(folder.resolve("sources.json"))
        } finally {
            if (before == null) System.clearProperty("nuvio.iptv.storageDir") else System.setProperty("nuvio.iptv.storageDir", before)
        }
    }

    private val own = IptvSource("a", "Mine", "http://portal.example/get.php?username=me&password=geheim", kind = "xtream", username = "me", password = "geheim")

    @Test
    fun whatIsSavedComesBackAndIsNotReadableOnWindows() = inOwnFolder { file ->
        IptvSourceStore.save(listOf(own))
        assertEquals(listOf(own), IptvSourceStore.load())
        if (System.getProperty("os.name").startsWith("Windows")) assertFalse("geheim" in Files.readString(file))
    }

    @Test
    fun filesFromBeforeAreStillRead() = inOwnFolder { file ->
        Files.writeString(file, """[{"id":"old","name":"Old","url":"http://x.example/a.m3u","password":"p"}]""")
        assertEquals("http://x.example/a.m3u", IptvSourceStore.load().single().url)
        assertEquals("p", IptvSourceStore.load().single().password)
    }

    @Test
    fun anEntryFromAnotherAccountIsKeptAndNotCountedAsRemoved() = inOwnFolder { file ->
        Files.writeString(file, """[{"id":"locked","name":"Other","url":"dpapi:bm90IHlvdXJz"}]""")
        assertTrue(IptvSourceStore.load().isEmpty())
        IptvSourceStore.save(listOf(own))
        assertTrue("dpapi:bm90IHlvdXJz" in Files.readString(file))
        assertEquals(listOf("a"), IptvSourceStore.load().map { it.id })
        assertFalse("locked" in com.nuvio.app.features.iptv.sync.LiveTvSyncLocal.removedSourceIds())
    }

    @Test
    fun theWaitBeforeTheNextTryGrows() {
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 15_000L, 15_000L), (1..6).map { LiveRetry.delayMs(it, 0.5) })
        assertEquals(60_000L, LiveRetry.delayMs(LiveRetry.QUICK_TRIES + 1, 0.5))
    }
}
