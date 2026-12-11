package com.nuvio.tv.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogCacheTrimTest {
    private fun entry(name: String, modified: Long, size: Long = 10L) = Triple(name, modified, size)

    @Test
    fun `over the file cap only the oldest files go`() {
        val entries = listOf(
            entry("a.json", 100), entry("b.json", 200), entry("c.json", 300), entry("d.json", 400)
        )
        assertEquals(
            listOf("a.json", "b.json"),
            catalogCacheDeletions(entries, justWritten = "d.json", maxFiles = 2, maxBytes = Long.MAX_VALUE)
        )
    }

    @Test
    fun `the file just written is never deleted`() {
        val entries = listOf(
            entry("a.json", 100), entry("b.json", 200), entry("c.json", 300), entry("d.json", 400)
        )
        val deletions = catalogCacheDeletions(entries, justWritten = "a.json", maxFiles = 1, maxBytes = Long.MAX_VALUE)
        assertTrue("a.json" !in deletions)
        assertEquals(listOf("b.json", "c.json", "d.json"), deletions)
    }

    @Test
    fun `the byte cap deletes oldest until the total fits`() {
        val entries = listOf(
            entry("a.json", 100, size = 100), entry("b.json", 200, size = 100), entry("c.json", 300, size = 100)
        )
        assertEquals(
            listOf("a.json", "b.json"),
            catalogCacheDeletions(entries, justWritten = "c.json", maxFiles = 400, maxBytes = 150)
        )
    }

    @Test
    fun `equal timestamps delete in deterministic name order`() {
        val entries = listOf(entry("b.json", 100), entry("a.json", 100), entry("c.json", 100))
        // Sorted newest-first with name tie-break (a, b, c), deleted oldest-first: b, then a
        // (c is just-written and skipped).
        assertEquals(
            listOf("b.json", "a.json"),
            catalogCacheDeletions(entries, justWritten = "c.json", maxFiles = 1, maxBytes = Long.MAX_VALUE)
        )
    }

    @Test
    fun `only the just-written file over the byte cap deletes everything else but keeps it`() {
        val entries = listOf(entry("a.json", 100, size = 100), entry("b.json", 200, size = 100))
        assertEquals(
            listOf("a.json"),
            catalogCacheDeletions(entries, justWritten = "b.json", maxFiles = 400, maxBytes = 50)
        )
    }

    @Test
    fun `under both caps nothing is deleted`() {
        val entries = listOf(entry("a.json", 100), entry("b.json", 200))
        assertTrue(
            catalogCacheDeletions(entries, justWritten = "b.json", maxFiles = 400, maxBytes = 1024).isEmpty()
        )
    }
}
