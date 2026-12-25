package com.nuvio.tv.livetv.sports

import java.util.BitSet
import org.junit.Assert.assertEquals
import org.junit.Test

class ChannelPostingsTest {
    @Test fun indexedHitsMatchDistinctWordsInOriginalOrder() {
        val names = List(4097) { i ->
            when (i % 4) {
                0 -> "  news sky news  "
                1 -> "sport plus  sport"
                2 -> " "
                else -> "sky sport"
            }
        } + "unique"
        val index = HashMap<String, ChannelPostings>()
        names.forEachIndexed { i, name -> indexChannelWords(index, name, i) }
        val expected = HashMap<String, BitSet>()
        names.forEachIndexed { i, name ->
            name.split(' ').filter { it.isNotEmpty() }.distinct().forEach {
                expected.getOrPut(it) { BitSet() }.set(i)
            }
        }
        assertEquals(expected, index.mapValues { (_, postings) -> BitSet().also(postings::mark) })
    }
}
