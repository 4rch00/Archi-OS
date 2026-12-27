package com.nuvio.app.features.iptv

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChannelMemoryTest {
    private val hour = 3_600_000L
    private val start = 1_800_000_000_000L
    private fun file() = File(Files.createTempDirectory("memory").toFile(), "channel-memory.txt")

    @Test
    fun theOneThatRanWellComesFirstAndTheBrokenOneLast() {
        val memory = ChannelMemory(file())
        memory.failed("a", start)
        memory.worked("c", start)
        assertEquals(listOf("c", "b", "a"), memory.order(listOf("a", "b", "c"), now = start + 1) { it })
        // An own order stays; only the broken one steps back.
        assertEquals(listOf("b", "c", "a"), memory.order(listOf("a", "b", "c"), ownOrder = true, now = start + 1) { it })
        // Nobody is punished for ever.
        assertEquals(1, memory.rank("a", start + 7 * hour))
        memory.worked("a", start + hour)
        assertEquals(0, memory.rank("a", start + 2 * hour))
    }

    @Test
    fun itIsStillKnownAfterARestartAndStaysSmall() {
        val file = file()
        ChannelMemory(file).apply { repeat(450) { worked("k$it", start) }; failed("last", start) }
        val again = ChannelMemory(file)
        assertEquals(2, again.rank("last", start + 1))
        assertEquals(0, again.rank("k449", start + 1))
        assertEquals(1, again.rank("k0", start + 1))
        assertEquals(400, file.readLines().size)
        file.writeText("nonsense\n\t\t\n")
        assertEquals(1, ChannelMemory(file).rank("last", start))
    }

    private fun channel(name: String, source: String, url: String = "http://$source/$name") = LiveChannel(
        key = "$source:$name", sourceId = source, sourceName = source, name = name, tvgId = null, tvgName = null, logo = null,
        group = "", number = 0, url = url, headers = emptyMap(), catchup = null, drm = null,
    )

    @Test
    fun onlyTheSameStationOfTheSameCountryTakesOver() {
        val on = channel("DE| Eurosport 1 FHD", "one")
        val all = listOf(
            on, channel("PL| Eurosport 1", "two"), channel("Eurosport 1 HD", "three"), channel("DE| Eurosport 1 HD", "one"),
            channel("DE: Eurosport 1", "four"), channel("DE| Eurosport 2", "two"), channel("DE| Eurosport 1 +1", "two"),
        )
        assertEquals(listOf("four:DE: Eurosport 1", "one:DE| Eurosport 1 HD", "three:Eurosport 1 HD"), SosPlan.copies(on, all).map { it.key })
        assertTrue(LiveRetry.TRIES_BEFORE_COPY < LiveRetry.QUICK_TRIES)
    }
}
