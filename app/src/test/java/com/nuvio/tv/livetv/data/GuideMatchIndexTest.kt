package com.nuvio.tv.livetv.data

import com.nuvio.tv.livetv.model.LiveChannel
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideMatchIndexTest {
    @Test fun `finds the same channels in the same order as a map of lists`() {
        val random = Random(7)
        val channels = List(20_000) { channel(it) }
        val expected = HashMap<String, MutableList<Int>>()
        // Starts too small on purpose, so it has to grow.
        val index = GuideMatchIndex(channels, expected = 100)
        channels.indices.forEach { place ->
            repeat(random.nextInt(4)) {
                val text = "name${random.nextInt(9_000)}"
                val list = expected.getOrPut(text) { ArrayList() }
                if (place !in list) {
                    list += place
                    index.add(text, place)
                }
            }
        }
        index.seal()
        for (n in 0 until 9_500) {
            val text = "name$n"
            assertEquals(text, expected[text], index[text]?.let(::places))
            assertEquals(text, text in expected, text in index)
        }
    }

    @Test fun `an empty index finds nothing`() {
        val index = GuideMatchIndex(emptyList(), 0).apply { seal() }
        assertNull(index["a"])
        assertFalse("a" in index)
    }

    @Test fun `matches found by two names are merged once each and leave the index alone`() {
        val index = index("one" to 0, "one" to 2, "two" to 1, "two" to 2)
        val one = index["one"]!!
        assertEquals(listOf(0, 1, 2), places(one.plus(index["two"]!!)))
        assertSame(one, one.plus(index["one"]!!))
        assertEquals(listOf(0, 2), places(index["one"]!!))
        assertEquals(listOf(1, 2), places(index["two"]!!))
    }

    @Test fun `filtering keeps the shared list when every channel stays`() {
        val hits = index("a" to 0, "a" to 1, "a" to 2)["a"]!!
        assertSame(hits, hits.filter { true })
        assertNull(hits.filter { false })
        assertEquals(listOf(0, 2), places(hits.filter { it.key != "c1" }!!))
        assertEquals(listOf(1), places(hits.filter { it.key == "c1" }!!))
    }

    @Test fun `channels tagged for another country are left out`() {
        val channels = listOf(channel(0, "AT| TV1"), channel(1, "BG| TV1"), channel(2, "TV1"))
        val hits = GuideMatchIndex(channels).apply { channels.indices.forEach { add("tv1", it) }; seal() }["tv1"]!!
        val bulgaria = LiveTvRepository.guideCountry("TV1.bg")
        assertEquals(listOf(1, 2), places(LiveTvRepository.sameCountry(hits, bulgaria)!!))
        assertSame(hits, LiveTvRepository.sameCountry(hits, null))
    }

    @Test fun `similar texts have different fingerprints`() {
        val texts = (0 until 200_000).flatMap { listOf("fixture$it", "${it}fixture") }
        assertTrue(texts.mapTo(HashSet()) { GuideMatchIndex.fingerprint(it) }.size == texts.size)
    }

    private fun places(hits: GuideMatchIndex.Hits): List<Int> = buildList { hits.forEachPlace { add(it) } }

    private fun index(vararg entries: Pair<String, Int>) =
        GuideMatchIndex(List(3) { channel(it) }).apply { entries.forEach { (text, place) -> add(text, place) }; seal() }

    private fun channel(n: Int, name: String = "Channel $n") = LiveChannel(
        "c$n", "fixture", "Fixture", name, null, null, null, "group", "Group", n, "https://example.invalid/$n"
    )
}
