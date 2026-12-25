package com.nuvio.tv.updater

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateDownloadStoreCleanupTest {
    @Test
    fun `stale update files drop everything except the active pending apk`() {
        val dir = Files.createTempDirectory("update-cleanup-test").toFile()
        try {
            val keep = File(dir, "NuvioOne-new.apk").apply { writeText("new") }
            val old = File(dir, "NuvioOne-old.apk").apply { writeText("old") }
            val temp = File(dir, "update.dm").apply { writeText("dm") }

            val stale = UpdateDownloadStore.staleUpdateFiles(dir, keep.absolutePath)

            assertFalse(keep in stale)
            assertTrue(old in stale)
            assertTrue(temp in stale)
            assertEquals(setOf(old, temp), stale.toSet())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `stale update cleanup drops every file when no pending apk is set`() {
        val dir = Files.createTempDirectory("update-cleanup-none-test").toFile()
        try {
            val old = File(dir, "NuvioOne-old.apk").apply { writeText("old") }
            val stale = UpdateDownloadStore.staleUpdateFiles(dir, null)
            assertEquals(listOf(old), stale)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `stale update cleanup skips deletion when active path cannot be resolved`() {
        val dir = Files.createTempDirectory("update-cleanup-unresolved-test").toFile()
        try {
            File(dir, "NuvioOne-old.apk").apply { writeText("old") }
            val stale = UpdateDownloadStore.staleUpdateFiles(dir, "NuvioOne-pending\u0000.apk")
            assertTrue(stale.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `pending cleanup keeps files when either version cannot be parsed`() {
        assertEquals(
            UpdateDownloadStore.PendingCleanupAction.UNRESOLVED,
            UpdateDownloadStore.pendingCleanupAction("not-a-version", "1.2.0-beta.6.1")
        )
        assertEquals(
            UpdateDownloadStore.PendingCleanupAction.UNRESOLVED,
            UpdateDownloadStore.pendingCleanupAction("1.2.0-beta.6.2", "not-a-version")
        )
        assertEquals(
            UpdateDownloadStore.PendingCleanupAction.KEEP,
            UpdateDownloadStore.pendingCleanupAction("1.2.0-beta.6.2", "1.2.0-beta.6.1")
        )
        assertEquals(
            UpdateDownloadStore.PendingCleanupAction.CLEAR,
            UpdateDownloadStore.pendingCleanupAction("1.2.0-beta.6.1", "1.2.0-beta.6.1")
        )
        assertEquals(
            UpdateDownloadStore.PendingCleanupAction.CLEAR,
            UpdateDownloadStore.pendingCleanupAction("1.2.0-beta.6", "1.2.0-beta.6.1")
        )
    }
}
