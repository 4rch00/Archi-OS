package com.nuvio.tv.livetv.record

import java.io.IOException
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A network folder refresh must not let one unreadable recording hide all the others, and must
 * only fail the whole refresh when none of the recordings can be read.
 */
class RecordingRemoteScanTest {

    private fun info(id: String, title: String = "Show", status: String = "DONE"): String =
        JSONObject().apply {
            put("id", id)
            put("channelKey", "ch")
            put("channelName", "Channel")
            put("title", title)
            put("startedAtMs", 1_000L)
            put("stopAtMs", 2_000L)
            put("endedAtMs", 2_000L)
            put("status", status)
            put("durationSec", 1.0)
            put("sizeBytes", 10L)
        }.toString()

    private fun source(
        folders: Map<String, List<String>>,
        info: (String) -> String?,
        optional: (String) -> String? = { null },
        write: (String, String) -> Boolean = { _, _ -> true },
    ) = RecordingRemoteScan.Source(
        listFolders = { root -> folders[root].orEmpty() },
        readInfo = info,
        readOptional = optional,
        writeText = write,
        localDirFor = { id -> "/local/$id" },
        isRecordingHere = { false },
    )

    private fun expectThrows(block: () -> Unit): Throwable {
        try {
            block()
        } catch (e: Throwable) {
            return e
        }
        throw AssertionError("Expected an exception")
    }

    @Test
    fun `one unreadable recording is skipped and the readable recordings still load`() {
        val folder = mapOf(
            "" to listOf("/share/Show A/", "/share/Broken/", "/share/Show B/"),
            "recordings" to emptyList(),
        )
        val details = mapOf(
            "Show A/info.json" to info("recA", "Show A"),
            "Show B/info.json" to info("recB", "Show B"),
        )
        val result = RecordingRemoteScan.read(source(folder, info = { path ->
            details[path] ?: throw IOException("This file can't be read")
        }))

        assertEquals(listOf("recA", "recB"), result.map { it.id })
        assertEquals(listOf("Show A", "Show B"), result.map { it.title })
        assertTrue(result.all { it.smb })
        assertEquals("Show A", result.first { it.id == "recA" }.smbDir)
        assertEquals("/local/Show A", result.first { it.id == "recA" }.dir)
    }

    @Test
    fun `malformed details are skipped rather than failing the refresh`() {
        val folder = mapOf("" to listOf("/share/Bad/", "/share/Good/"))
        val result = RecordingRemoteScan.read(source(folder, info = { path ->
            when (path) {
                "Bad/info.json" -> "{not json"
                "Good/info.json" -> info("recGood", "Good Show")
                else -> null
            }
        }))

        assertEquals(listOf("recGood"), result.map { it.id })
    }

    @Test
    fun `folders with no recording details are skipped without failing an empty share`() {
        val folder = mapOf("" to listOf("/share/Not a recording/"))
        val result = RecordingRemoteScan.read(source(folder, info = { null }))

        assertTrue(result.isEmpty())
    }

    @Test
    fun `when no recording can be read the last read error is thrown`() {
        val folder = mapOf("" to listOf("/share/One/", "/share/Two/"))
        val error = expectThrows {
            RecordingRemoteScan.read(source(folder, info = { path ->
                when (path) {
                    "One/info.json" -> throw IOException("first unreadable")
                    "Two/info.json" -> throw IOException("second unreadable")
                    else -> null
                }
            }))
        }

        assertTrue(error is IOException)
        assertEquals("second unreadable", error.message)
    }

    @Test
    fun `cancellation is rethrown even after another recording was readable`() {
        val folder = mapOf("" to listOf("/share/Good/", "/share/Cancelled/"))
        val details = mapOf("Good/info.json" to info("recGood", "Good Show"))
        val error = expectThrows {
            RecordingRemoteScan.read(source(folder, info = { path ->
                if (path == "Cancelled/info.json") throw CancellationException("refresh cancelled")
                details[path]
            }))
        }

        assertTrue(error is CancellationException)
        assertEquals("refresh cancelled", error.message)
    }

    @Test
    fun `an unreadable optional join index keeps the recording`() {
        val folder = mapOf("" to listOf("/share/Show/"))
        val result = RecordingRemoteScan.read(
            source(
                folder,
                info = { path -> if (path == "Show/info.json") info("recShow", "Show") else null },
                optional = { throw IOException("join index can't be read") },
            )
        )

        assertEquals(listOf("recShow"), result.map { it.id })
        assertNull(result.single().joinedFile)
    }
}
