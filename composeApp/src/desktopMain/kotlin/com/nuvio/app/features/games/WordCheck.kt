package com.nuvio.app.features.games

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/** One written word and what it is meant to be; [fits] is searched for in what Wikipedia says about it. */
internal data class WordAsk(val word: String, val fits: String)

internal enum class WordState { SURE, FOUND, CLOSE, UNKNOWN }

/** [title]: how it is really written. */
internal data class WordFound(val state: WordState, val title: String = "", val what: String = "")

/**
 * Looks words up in the German Wikipedia: one question for all of a round's words, and one more for each
 * that was not there, to see whether it was only spelled wrong. Nothing but the words is sent.
 */
internal object WordCheck {
    private const val API = "https://de.wikipedia.org/w/api.php?format=xml&"
    private const val AT_ONCE = 50
    private const val MOST_CLOSE = 12
    private const val MOST_BYTES = 1_500_000
    private val kept = java.util.concurrent.ConcurrentHashMap<WordAsk, WordFound>()

    private class Page(val title: String, val what: String, val all: String)

    /** Whatever cannot be answered is simply missing. */
    fun ask(asks: List<WordAsk>, load: (String) -> String = ::load): Map<WordAsk, WordFound> {
        val open = asks.distinct().filter { !kept.containsKey(it) }
        runCatching {
            val spellings = open.associateWith { ask -> listOf(ask.word, titled(ask.word)).distinct() }
            val pages = pages(spellings.values.flatten().distinct(), load)
            val missing = ArrayList<WordAsk>()
            open.forEach { ask ->
                val page = spellings.getValue(ask).firstNotNullOfOrNull { pages[it] }
                if (page == null) missing += ask else kept[ask] = judge(ask, page, WordState.FOUND)
            }
            missing.take(MOST_CLOSE).forEach { ask ->
                val near = close(ask.word, load)
                kept[ask] = if (near == null) WordFound(WordState.UNKNOWN) else WordFound(WordState.CLOSE, near)
            }
        }
        if (kept.size > 2_000) kept.keys.take(1_000).forEach(kept::remove)
        return asks.mapNotNull { ask -> kept[ask]?.let { ask to it } }.toMap()
    }

    private fun titled(word: String) = word.split(' ').joinToString(" ") { part -> part.replaceFirstChar { it.uppercaseChar() } }

    private fun judge(ask: WordAsk, page: Page, other: WordState): WordFound {
        // A page that only lists meanings says nothing, unless one of them is a name.
        val sure = ask.fits.isNotEmpty() && Regex(ask.fits, setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE)).containsMatchIn(page.all)
        return WordFound(if (sure) WordState.SURE else other, page.title, page.what)
    }

    /** By the spelling asked for, across Wikipedia's own corrections and redirects. */
    private fun pages(titles: List<String>, load: (String) -> String): Map<String, Page> {
        val found = HashMap<String, Page>()
        titles.filter { '|' !in it && '#' !in it }.chunked(AT_ONCE).forEach { part ->
            val names = URLEncoder.encode(part.joinToString("|"), "UTF-8")
            val root = parse(load(API + "action=query&redirects=1&prop=description%7Ccategories&cllimit=500&titles=$names"))
            val leads = HashMap<String, String>()
            (root.all("n") + root.all("r")).forEach { leads[it.getAttribute("from")] = it.getAttribute("to") }
            val byTitle = root.all("page").filter { !it.hasAttribute("missing") && !it.hasAttribute("invalid") }.associate { page ->
                val what = page.getAttribute("description")
                page.getAttribute("title") to Page(page.getAttribute("title"), what, (listOf(what) + page.all("cl").map { it.getAttribute("title").substringAfter(':') }).joinToString("\n"))
            }
            part.forEach { asked ->
                var name = asked
                repeat(4) { name = leads[name] ?: name }
                byTitle[name]?.let { found[asked] = it }
            }
        }
        return found
    }

    private fun close(word: String, load: (String) -> String): String? = runCatching {
        parse(load(API + "action=query&list=prefixsearch&psprofile=fuzzy&pslimit=5&pssearch=" + URLEncoder.encode(word, "UTF-8")))
            .all("ps").map { it.getAttribute("title").replace(Regex(" \\(.*\\)$"), "") }.firstOrNull { alike(it, word) }
    }.getOrNull()

    private fun Element.all(tag: String): List<Element> = getElementsByTagName(tag).let { list -> (0 until list.length).map { list.item(it) as Element } }

    private fun parse(text: String): Element {
        check("<!DOCTYPE" !in text)
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(text.byteInputStream(Charsets.UTF_8)).documentElement
    }

    private fun load(address: String): String {
        val connection = URL(address).openConnection() as HttpURLConnection
        connection.connectTimeout = 4_000
        connection.readTimeout = 6_000
        connection.setRequestProperty("User-Agent", "ArchiOS/1.0 (https://github.com/4rch00/Archi-OS)")
        try {
            check(connection.responseCode == 200)
            return connection.inputStream.use { stream ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(16_384)
                while (true) {
                    val n = stream.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    check(out.size() <= MOST_BYTES)
                }
                String(out.toByteArray(), Charsets.UTF_8)
            }
        } finally {
            connection.disconnect()
        }
    }
}
