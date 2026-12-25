package com.nuvio.tv.livetv.data

import com.nuvio.tv.livetv.model.EpgProgram
import org.junit.Assert.*
import org.junit.Test

class GuideNowNextTest {
    private fun show(start: Long, stop: Long) = EpgProgram(start, stop, "Show $start")

    @Test fun `moving window drops old keys including empty reads and protects the active channel`() {
        val base = GuideNowNext(windowed = true)
        val keys = (0..999).map { it.toString() }
        base.record(keys, keys.filter { it != "1" }.associateWith { listOf(show(0, 100)) }, 5)
        assertTrue(base.trim(64, setOf("0")))
        assertEquals(64, base.programs().size)
        assertNotNull(base.programs()["0"])
        assertNull(base.programs()["2"])
        assertEquals(listOf("1"), base.due(listOf("1", "999"), 6))
        assertFalse(base.trim(64, emptyList()))
    }

    @Test fun `cancelling a scrolled away request preserves a newer overlapping request`() {
        val base = GuideNowNext(windowed = true)
        val old = base.request(listOf("x", "y"), 5)
        val new = base.request(listOf("y"), 6)
        base.cancel(old)
        base.record(old, mapOf("x" to listOf(show(0, 10))))
        base.record(new, mapOf("y" to listOf(show(2, 20))))
        assertEquals(setOf("y"), base.programs().keys)
    }

    @Test fun `clock transition refills now and next without rereading unaffected channels`() {
        val base = GuideNowNext()
        val short = listOf(show(0, 10), show(10, 20))
        val long = listOf(show(0, 100), show(100, 200))
        base.record(listOf("short", "alias", "long"), mapOf("short" to short, "alias" to short, "long" to long), 5)
        assertTrue(base.due(listOf("short", "alias", "long"), 9).isEmpty())
        assertEquals(listOf("short", "alias"), base.due(listOf("short", "alias", "long"), 10))
        val next = listOf(show(10, 20), show(20, 30))
        base.record(listOf("short", "alias"), mapOf("short" to next, "alias" to next), 10)
        assertEquals(listOf(10L, 20L), base.programs().getValue("short").map { it.startMs })
        assertSame(base.programs()["short"], base.programs()["alias"])
        assertSame(long, base.programs()["long"])
    }

    @Test fun `missing listings retry on a bounded clock cadence and a backward offset refills`() {
        val base = GuideNowNext()
        base.record(listOf("missing"), emptyMap(), 1_000)
        assertTrue(base.due(listOf("missing"), 300_999).isEmpty())
        assertEquals(listOf("missing"), base.due(listOf("missing"), 301_000))
        assertEquals(listOf("missing"), base.due(listOf("missing"), 999))
        assertEquals(listOf("new"), base.due(listOf("new"), 1_000))
    }

    @Test fun `a gap keeps the first future programme and its successor through the transition`() {
        val base = GuideNowNext()
        base.record(listOf("gap"), mapOf("gap" to listOf(show(100, 200), show(200, 300))), 50)
        assertTrue(base.due(listOf("gap"), 150).isEmpty())
        assertEquals(listOf("gap"), base.due(listOf("gap"), 200))
    }

    @Test fun `removed channels and guide replacement release their baseline models`() {
        val base = GuideNowNext()
        base.record(listOf("kept", "removed"), mapOf("kept" to listOf(show(0, 10)), "removed" to listOf(show(0, 10))), 0)
        base.retainKeys(setOf("kept"))
        assertEquals(setOf("kept"), base.programs().keys)
        base.removeAll(listOf("kept"))
        assertTrue(base.programs().isEmpty())
        base.record(listOf("new"), mapOf("new" to listOf(show(20, 30))), 20)
        base.clear()
        assertTrue(base.programs().isEmpty())
        assertEquals(listOf("new"), base.due(listOf("new"), 20))
    }

    @Test fun `inverted completions cannot overwrite newer pairs while a backward clock remains valid`() {
        val base = GuideNowNext()
        val earlier = base.request(listOf("channel"), 5)
        val newer = base.request(listOf("channel"), 15)
        base.record(newer, mapOf("channel" to listOf(show(10, 20), show(20, 30))))
        base.record(earlier, mapOf("channel" to listOf(show(0, 10), show(10, 20))))
        assertEquals(listOf(10L, 20L), base.programs().getValue("channel").map { it.startMs })
        val backward = base.request(listOf("channel"), -5)
        base.record(backward, mapOf("channel" to listOf(show(-10, 0), show(0, 10))))
        assertEquals(listOf(-10L, 0L), base.programs().getValue("channel").map { it.startMs })
    }

    @Test fun `pending keys are skipped by due and failure releases only its own ownership`() {
        val base = GuideNowNext()
        val first = base.request(listOf("a", "b"), 10)
        assertEquals(listOf("a", "b"), first.keys)
        assertEquals("pending keys are not due again", listOf("c"), base.due(listOf("a", "b", "c"), 10))
        val second = base.request(listOf("c"), 10)
        assertEquals(listOf("c"), second.keys)
        // Failing the first request cannot drop the newer request's ownership of c.
        base.fail(first)
        assertEquals("a/b released, c still pending", listOf("a", "b"), base.due(listOf("a", "b", "c"), 10))
        val third = base.request(listOf("b"), 11)
        assertEquals(listOf("b"), third.keys)
        base.record(first, mapOf("a" to listOf(show(0, 10)), "b" to listOf(show(0, 10))))
        assertTrue("a late old result must not record after failure", base.programs().isEmpty())
        base.record(second, mapOf("c" to listOf(show(0, 10))))
        assertEquals(setOf("c"), base.programs().keys)
        base.record(third, mapOf("b" to listOf(show(0, 10))))
        assertEquals(setOf("c", "b"), base.programs().keys)
    }

    @Test fun `retain and empty keys distinguish pruned records from confirmed empties`() {
        val base = GuideNowNext()
        base.record(listOf("kept", "dropped", "empty"), mapOf("kept" to listOf(show(0, 10)), "dropped" to listOf(show(0, 10))), 0)
        assertEquals(setOf("empty"), base.emptyKeys())
        assertTrue(base.retainKeys(setOf("kept", "empty")))
        assertEquals(setOf("kept"), base.programs().keys)
        assertEquals(setOf("empty"), base.emptyKeys())
        assertFalse(base.retainKeys(setOf("kept", "empty")))
    }

    @Test fun `a failed read releases pending ownership for a later retry`() {
        val base = GuideNowNext()
        val request = base.request(listOf("missing"), 100)
        base.fail(request)
        assertEquals(listOf("missing"), base.due(listOf("missing"), 100))
        val retry = base.request(listOf("missing"), 100)
        assertEquals(listOf("missing"), retry.keys)
    }
}
