package com.nuvio.app.features.servers

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking

class TitlePassesLiveTest {
    @Test
    fun everyNameLeadsToTheSameTitle() = runBlocking {
        val log = StringBuilder()
        val titles = TitlePasses({ url ->
            java.net.URL(url).openConnection().apply { setRequestProperty("User-Agent", "Archi-OS (https://github.com/4rch00/Archi-OS)") }.getInputStream().bufferedReader().use { it.readText() }
        }, { null }, {}, System::currentTimeMillis)
        suspend fun one(what: String, right: String, ask: suspend () -> TitlePass?) {
            val began = System.currentTimeMillis()
            val pass = runCatching { ask() }.getOrElse { log.append("$what threw $it; "); null }
            log.append("$what=${pass?.imdb}/${pass?.tmdb}/${pass?.year}/${pass?.names?.take(3)} ${if (pass?.imdb == right) "ok" else "WRONG"} ${System.currentTimeMillis() - began}ms\n")
        }
        one("Haus des Geldes", "tt6468322") { titles.find(true, name = "Haus des Geldes", year = 2017) }
        one("Money Heist tmdb", "tt6468322") { titles.find(true, tmdb = 71446) }
        one("Winning Time tt", "tt14376564") { titles.find(true, imdb = "tt14376564") }
        one("Die Verurteilten", "tt0111161") { titles.find(false, name = "Die Verurteilten", year = 1994) }
        one("Ziemlich beste Freunde", "tt1675434") { titles.find(false, name = "Ziemlich beste Freunde", year = 2011) }
        one("Breaking Bad", "tt0903747") { titles.find(true, name = "Breaking Bad", year = 2008) }
        one("Oppenheimer tmdb", "tt15398776") { titles.find(false, tmdb = 872585) }
        java.io.File("build/previews").mkdirs()
        java.io.File("build/previews/titles.txt").writeText("TITLES\n$log\n")
        assertEquals("", if ("WRONG" in log) log.toString() else "")
        println("TITLES\n$log")
    }
}
