package com.nuvio.app.livetv.data

import com.nuvio.app.livetv.model.EpgProgram

data class XmltvChannel(
    val id: String,
    val displayNames: List<String>,
    val icon: String?
)

data class XmltvResult(
    val channels: Map<String, XmltvChannel>,
    /** Programs keyed by XMLTV channel id, sorted by start time. */
    val programs: Map<String, List<EpgProgram>>,
    /** Reading stopped early here (a broken file): what was read before it is kept. */
    val error: String? = null,
    /**
     * Every channel id the guide's shows mention, kept or not (just the ids). For guides with no
     * channel list, so Change EPG can still offer all of them.
     */
    val programChannelIds: Set<String> = emptySet()
)

/**
 * Streaming XMLTV parser. Large provider guides are often 50–200 MB, so only
 * programs inside [windowStartMs, windowEndMs] and (once the channel list has
 * been read) only channels that match the playlist are kept in memory.
 *
 * The XML itself is read by a small forgiving tokenizer over a [CharSequence] (platform callers
 * supply the guide text; see the Android stream entry point).
 */
object XmltvParser {

    fun parse(
        xml: CharSequence,
        windowStartMs: Long,
        windowEndMs: Long,
        /**
         * For a guide with no channel list before its shows (so [selectChannels] can't pick
         * any and returns null): whether to keep a channel's shows, asked once per channel id.
         * Null keeps them all. Without it, every show in a big guide was held in memory, which
         * on a low-memory box could slow the app down or close it.
         * (Before [selectChannels], so `parse(…) { channels -> … }` still means selectChannels.)
         */
        keepUnlisted: ((String) -> Boolean)? = null,
        /**
         * Hands over each channel's shows as soon as that channel's run of shows ends (guides list
         * a channel's shows together), instead of keeping the whole guide in memory. A channel whose
         * shows are split up arrives in more than one part. With it, the result has no programs.
         */
        onPrograms: ((String, List<EpgProgram>) -> Unit)? = null,
        selectChannels: (Map<String, XmltvChannel>) -> Set<String>?
    ): XmltvResult {
        val parser = XmlScanner(xml)

        val channels = LinkedHashMap<String, XmltvChannel>()
        val programs = HashMap<String, MutableList<EpgProgram>>()
        var wanted: Set<String>? = null
        var wantedResolved = false
        val seenIds = HashSet<String>()
        val unlistedAnswers = HashMap<String, Boolean>()
        var bufId: String? = null
        var buf = ArrayList<EpgProgram>()
        fun flush() {
            val id = bufId ?: return
            if (buf.isNotEmpty()) onPrograms?.invoke(id, buf.sortedBy { it.startMs })
            buf = ArrayList()
            bufId = null
        }

        // Canonical copies of repeated words (titles, categories, icon links) so big guides keep
        // one copy of each instead of one per show (the old platform String.intern()).
        val pool = HashMap<String, String>()
        fun canon(s: String): String {
            pool[s]?.let { return it }
            if (pool.size < 16384) pool[s] = s
            return s
        }

        var error: String? = null
        try {
            var event = parser.eventType
            while (event != XmlEvent.END_DOCUMENT) {
                if (event == XmlEvent.START_TAG) {
                    when (parser.name) {
                        "channel" -> readChannel(parser)?.let { channels[it.id] = it }
                        "programme" -> { // XMLTV's element name: keep this spelling
                            if (!wantedResolved) {
                                wanted = selectChannels(channels)
                                wantedResolved = true
                            }
                            val channelId = parser.attribute("channel")
                            if (channelId != null) seenIds += channelId
                            val keep = channelId != null && when {
                                wanted != null -> channelId in wanted!!
                                keepUnlisted != null -> unlistedAnswers.getOrPut(channelId) { keepUnlisted(channelId) }
                                else -> true
                            }
                            if (keep) {
                                val program = readProgramme(parser, windowStartMs, windowEndMs) { s -> canon(s) }
                                if (program != null) {
                                    if (onPrograms != null) {
                                        if (bufId != channelId) { flush(); bufId = channelId }
                                        buf.add(program)
                                    } else {
                                        programs.getOrPut(channelId!!) { ArrayList() }.add(program)
                                    }
                                }
                            } else {
                                skipProgramme(parser)
                            }
                            // It ended at the next <programme> (it was never closed): read that one
                            // now rather than stepping past it.
                            if (parser.eventType == XmlEvent.START_TAG && parser.name == "programme") {
                                event = parser.eventType
                                continue
                            }
                        }
                    }
                }
                event = parser.next()
            }
        } catch (e: Exception) {
            // A guide broken partway (bad characters, cut off): keep everything read up to there
            // instead of throwing the whole guide away.
            error = "line ${runCatching { parser.lineNumber }.getOrDefault(-1)}: " +
                (e.message?.take(140) ?: e::class.simpleName ?: "error")
            if (!wantedResolved) wanted = null
        }
        // The last channel's shows (also when the guide broke partway: what was read is kept).
        runCatching { flush() }
        val sorted = programs.mapValues { (_, list) -> list.sortedBy { it.startMs } }
        return XmltvResult(channels, sorted, error, seenIds)
    }

    private fun readChannel(parser: XmlScanner): XmltvChannel? {
        val id = parser.attribute("id") ?: run { skip(parser); return null }
        val names = mutableListOf<String>()
        var icon: String? = null
        val depth = parser.depth
        var event = parser.next()
        while (!(event == XmlEvent.END_TAG && parser.depth == depth)) {
            if (event == XmlEvent.START_TAG) {
                when (parser.name) {
                    "display-name" -> readText(parser).takeIf { it.isNotBlank() }?.let { names.add(it.trim()) }
                    "icon" -> {
                        icon = parser.attribute("src")
                        skip(parser)
                    }
                    else -> skip(parser)
                }
            }
            if (event == XmlEvent.END_DOCUMENT) break
            event = parser.next()
        }
        return XmltvChannel(id, names, icon)
    }

    private fun readProgramme(
        parser: XmlScanner,
        windowStart: Long,
        windowEnd: Long,
        canon: (String) -> String
    ): EpgProgram? {
        val start = parseTime(parser.attribute("start"))
        val stop = parseTime(parser.attribute("stop"))
        // One that ends before it begins is a mistake in the guide, and no time line can show it.
        if (start == null || stop == null || stop <= start || stop <= windowStart || start >= windowEnd) {
            skipProgramme(parser)
            return null
        }
        var title: String? = null
        var desc: String? = null
        var category: String? = null
        var episode: String? = null
        var subTitle: String? = null
        var icon: String? = null
        var date: String? = null
        val people = ArrayList<String>()
        val depth = parser.depth
        var event = parser.next()
        while (!(event == XmlEvent.END_TAG && parser.depth == depth)) {
            // Another show starting inside this one: this one was never closed (some guides
            // have hundreds of these). It ends here; the parser stays on the new one. Before,
            // every show after it was taken as part of it and lost.
            if (event == XmlEvent.START_TAG && parser.name == "programme") break
            if (event == XmlEvent.START_TAG) {
                when (parser.name) {
                    "title" -> { val t = readText(parser); if (title == null) title = t }
                    "sub-title" -> { val t = readText(parser); if (subTitle == null) subTitle = t }
                    "desc" -> { val t = readText(parser); if (desc == null) desc = t }
                    "category" -> { val t = readText(parser); if (category == null) category = t }
                    "episode-num" -> {
                        val system = parser.attribute("system")
                        val t = readText(parser)
                        if (system == "onscreen" || episode == null) episode = formatEpisode(system, t)
                    }
                    "icon" -> { icon = parser.attribute("src"); skip(parser) }
                    "date" -> { val t = readText(parser); if (date == null) date = t }
                    "credits" -> readCredits(parser, people)
                    else -> skip(parser)
                }
            }
            if (event == XmlEvent.END_DOCUMENT) break
            event = parser.next()
        }
        // Only a bare year ("1990") is a release year. Many guides put the broadcast or episode
        // air date here instead ("20260929"), which would make every poster look "wrong year".
        val year = date?.trim()?.takeIf { it.length == 4 }?.toIntOrNull()?.takeIf { it in 1900..2100 }
            ?: yearIn(title) ?: yearIn(desc)
        val cleanSubTitle = subTitle?.trim()?.takeIf { it.isNotBlank() }
        val fullDesc = desc?.takeIf { it.isNotBlank() } ?: cleanSubTitle
        return EpgProgram(
            startMs = start,
            stopMs = stop,
            // Repeated words (titles, categories, icon links) are stored once instead of once per
            // show, and very long descriptions are cut: a big guide held several hundred thousand
            // listings in memory, which is what made huge playlists freeze.
            title = title?.trim().orEmpty().ifBlank { "No information" }.let { if (it.length <= 80) canon(it) else it },
            description = fullDesc?.let { if (it.length > 800) it.take(800).trimEnd() + "…" else it },
            category = category?.trim()?.let { canon(it) },
            episode = episode?.let { canon(it) },
            icon = icon?.let { canon(it) },
            year = year,
            people = people.take(12),
            subTitle = cleanSubTitle?.let { if (it.length > 120) it.take(120).trimEnd() else it }
        )
    }

    private val yearInParens = Regex("""\((19\d{2}|20\d{2})\)""")

    /** "(1990)" in a title or description. Bare numbers are ignored: too easy to misread. */
    private fun yearIn(text: String?): Int? =
        text?.let { yearInParens.find(it)?.groupValues?.get(1)?.toIntOrNull() }

    private fun readCredits(parser: XmlScanner, out: MutableList<String>) {
        val depth = parser.depth
        var event = parser.next()
        while (!(event == XmlEvent.END_TAG && parser.depth == depth)) {
            if (event == XmlEvent.START_TAG) {
                when (parser.name) {
                    "actor", "director" -> readText(parser).trim().takeIf { it.isNotEmpty() }?.let { out += it }
                    else -> skip(parser)
                }
            }
            if (event == XmlEvent.END_DOCUMENT) break
            event = parser.next()
        }
    }

    private fun formatEpisode(system: String?, raw: String): String? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        if (system == "xmltv_ns") {
            val parts = text.split('.')
            val season = parts.getOrNull(0)?.substringBefore('/')?.trim()?.toIntOrNull()
            val ep = parts.getOrNull(1)?.substringBefore('/')?.trim()?.toIntOrNull()
            return when {
                // A year used as the season (news: "S2026 E609") isn't a real episode number.
                season != null && season >= 100 -> null
                season != null && ep != null -> "S${season + 1} E${ep + 1}"
                ep != null -> "E${ep + 1}"
                else -> null
            }
        }
        // Other numbering systems (dd_progid, thetvdb, imdb, crid…) are database ids, not
        // something to show: only the on-screen form (or one without a system) is used.
        if (system != null && system != "onscreen") return null
        return cleanEpisode(text)
    }

    /**
     * An episode label worth showing ("S2 E5", "Ep. 12", "1x05"), or null for the ids some
     * guides put there instead: long strings of digits ("609178259") and year-based numbers
     * ("S2026E609"), which filled the end of every listing with numbers.
     */
    fun cleanEpisode(raw: String?): String? {
        val t = raw?.trim().orEmpty()
        if (t.isEmpty() || t.length > 24) return null
        val letters = t.count { it.isLetter() }
        val digits = t.count { it.isDigit() }
        if (digits == 0) return t // "Part One", "Finale"
        if (letters == 0 && digits > 4) return null // a plain id
        if (Regex("""\d{5,}""").containsMatchIn(t)) return null // ids with a prefix ("EP012345678")
        // Season numbers that are years.
        Regex("""(?i)\bS(?:eason)?\s*(\d+)""").find(t)?.groupValues?.get(1)?.toIntOrNull()?.let { if (it >= 100) return null }
        return t
    }

    private fun readText(parser: XmlScanner): String {
        val sb = StringBuilder()
        val depth = parser.depth
        var event = parser.next()
        while (!(event == XmlEvent.END_TAG && parser.depth == depth)) {
            if (event == XmlEvent.TEXT) sb.append(parser.text)
            if (event == XmlEvent.END_DOCUMENT) break
            event = parser.next()
        }
        return sb.toString()
    }

    /** Skips a show, stopping at the next <programme> if this one was never closed. */
    private fun skipProgramme(parser: XmlScanner) {
        if (parser.eventType != XmlEvent.START_TAG) return
        var depth = 1
        while (depth != 0) {
            when (parser.next()) {
                XmlEvent.START_TAG -> if (parser.name == "programme") return else depth++
                XmlEvent.END_TAG -> depth--
                XmlEvent.END_DOCUMENT -> return
                else -> Unit
            }
        }
    }

    private fun skip(parser: XmlScanner) {
        if (parser.eventType != XmlEvent.START_TAG) return
        var depth = 1
        while (depth != 0) {
            when (parser.next()) {
                XmlEvent.START_TAG -> depth++
                XmlEvent.END_TAG -> depth--
                XmlEvent.END_DOCUMENT -> return
                else -> Unit
            }
        }
    }

    /** Days since 1970-01-01 for a calendar date (UTC), without creating a calendar. */
    private fun daysFromCivil(year: Int, month: Int, day: Int): Long {
        val y = (if (month <= 2) year - 1 else year).toLong()
        val era = (if (y >= 0) y else y - 399) / 400
        val yoe = y - era * 400
        val mp = (month + 9) % 12
        val doy = (153 * mp + 2) / 5 + day - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146_097 + doe - 719_468
    }

    /** Parses "YYYYMMDDhhmmss +zzzz" (seconds and offset optional). */
    internal fun parseTime(value: String?): Long? {
        if (value.isNullOrBlank()) return null
        val v = value.trim()
        val digits = v.takeWhile { it.isDigit() }
        if (digits.length < 12) return null
        val year = digits.substring(0, 4).toInt()
        val month = digits.substring(4, 6).toInt()
        val day = digits.substring(6, 8).toInt()
        val hour = digits.substring(8, 10).toInt()
        val minute = digits.substring(10, 12).toInt()
        val second = if (digits.length >= 14) digits.substring(12, 14).toInt() else 0
        if (month !in 1..12 || day !in 1..31) return null
        var ms = (daysFromCivil(year, month, day) * 86_400L + hour * 3_600L + minute * 60L + second) * 1_000L
        val offset = v.substring(digits.length).trim()
        if (offset.length >= 5 && (offset[0] == '+' || offset[0] == '-')) {
            val sign = if (offset[0] == '-') -1 else 1
            val oh = offset.substring(1, 3).toIntOrNull() ?: 0
            val om = offset.substring(3, 5).toIntOrNull() ?: 0
            ms -= sign * (oh * 3_600_000L + om * 60_000L)
        }
        return ms
    }
}

private enum class XmlEvent { START_DOCUMENT, START_TAG, END_TAG, TEXT, END_DOCUMENT }

private class XmlSyntaxException(message: String) : Exception(message)

private fun isXmlNameStart(c: Char): Boolean = c.isLetter() || c == '_' || c == ':'

private fun isXmlNameChar(c: Char): Boolean = isXmlNameStart(c) || c.isDigit() || c == '-' || c == '.'

/**
 * Small forgiving XML tokenizer for XMLTV guides. Emits the same event kinds the platform pull
 * parser did (start/end tags, text, document end) and knows comments, CDATA, processing
 * instructions, DOCTYPE declarations, XML entities and character references. Self-closing tags
 * emit a start tag followed by an end tag. Unknown entities and a stray "&" are kept as text so a
 * sloppy guide still reads (like the old relaxed parser).
 */
private class XmlScanner(private val xml: CharSequence) {
    private val length = xml.length
    private var pos = 0
    private var pendingEndTag: String? = null
    private var decrementAfterEvent = false
    private var started = false

    var eventType: XmlEvent = XmlEvent.START_DOCUMENT
        private set
    var name: String = ""
        private set
    var text: String = ""
        private set
    var depth: Int = 0
        private set

    private val attributes = HashMap<String, String>()

    val lineNumber: Int
        get() {
            var line = 1
            val end = pos.coerceAtMost(length)
            for (i in 0 until end) if (xml[i] == '\n') line++
            return line
        }

    fun attribute(name: String): String? = attributes[name]

    fun next(): XmlEvent {
        if (decrementAfterEvent) {
            depth--
            decrementAfterEvent = false
        }
        if (pendingEndTag != null) {
            val pending = pendingEndTag!!
            pendingEndTag = null
            name = pending
            eventType = XmlEvent.END_TAG
            decrementAfterEvent = true
            return eventType
        }
        if (!started) {
            started = true
            if (pos < length && xml[pos] == '\uFEFF') pos++
        }
        while (true) {
            // Text up to the next '<' (whitespace-only runs are skipped, as they carry no content).
            val textStart = pos
            while (pos < length && xml[pos] != '<') pos++
            if (pos > textStart) {
                var hasContent = false
                for (i in textStart until pos) {
                    if (!xml[i].isWhitespace()) { hasContent = true; break }
                }
                if (hasContent) {
                    text = decodeEntities(xml.subSequence(textStart, pos).toString())
                    eventType = XmlEvent.TEXT
                    return eventType
                }
            }
            if (pos >= length) {
                depth = 0
                name = ""
                eventType = XmlEvent.END_DOCUMENT
                return eventType
            }
            // xml[pos] == '<'
            when {
                xml.startsWith("<!--", pos) -> {
                    val end = indexOfMarker("-->", pos + 4)
                    if (end < 0) throw XmlSyntaxException("Unterminated comment")
                    pos = end + 3
                }
                xml.startsWith("<![CDATA[", pos) -> {
                    val end = indexOfMarker("]]>", pos + 9)
                    if (end < 0) throw XmlSyntaxException("Unterminated CDATA")
                    val start = pos + 9
                    var hasContent = false
                    for (i in start until end) {
                        if (!xml[i].isWhitespace()) { hasContent = true; break }
                    }
                    if (hasContent) {
                        text = xml.subSequence(start, end).toString()
                        pos = end + 3
                        eventType = XmlEvent.TEXT
                        return eventType
                    }
                    pos = end + 3
                }
                xml.startsWith("<?", pos) -> {
                    val end = indexOfMarker("?>", pos + 2)
                    if (end < 0) throw XmlSyntaxException("Unterminated processing instruction")
                    pos = end + 2
                }
                xml.startsWith("<!", pos) -> skipDeclaration()
                xml.startsWith("</", pos) -> {
                    pos += 2
                    val nameStart = pos
                    while (pos < length && !xml[pos].isWhitespace() && xml[pos] != '>') pos++
                    val tagName = xml.subSequence(nameStart, pos).toString()
                    if (tagName.isEmpty()) throw XmlSyntaxException("Missing end tag name")
                    while (pos < length && xml[pos] != '>') pos++
                    if (pos >= length) throw XmlSyntaxException("Unterminated end tag")
                    pos++
                    name = tagName
                    attributes.clear()
                    eventType = XmlEvent.END_TAG
                    decrementAfterEvent = true
                    return eventType
                }
                pos + 1 < length && isXmlNameStart(xml[pos + 1]) -> {
                    pos++ // '<'
                    val nameStart = pos
                    while (pos < length && isXmlNameChar(xml[pos])) pos++
                    val tagName = xml.subSequence(nameStart, pos).toString()
                    if (tagName.isEmpty()) throw XmlSyntaxException("Missing tag name")
                    attributes.clear()
                    var selfClosing = false
                    while (true) {
                        while (pos < length && xml[pos].isWhitespace()) pos++
                        if (pos >= length) throw XmlSyntaxException("Unterminated tag <$tagName>")
                        val c = xml[pos]
                        if (c == '>') { pos++; break }
                        if (c == '/') {
                            pos++
                            if (pos < length && xml[pos] == '>') { pos++; selfClosing = true; break }
                            continue
                        }
                        val attrStart = pos
                        while (pos < length && !xml[pos].isWhitespace() && xml[pos] != '=' &&
                            xml[pos] != '>' && xml[pos] != '/'
                        ) pos++
                        val attrName = xml.subSequence(attrStart, pos).toString()
                        if (attrName.isEmpty()) {
                            pos++ // unexpected character: skip it, staying forgiving
                            continue
                        }
                        while (pos < length && xml[pos].isWhitespace()) pos++
                        if (pos < length && xml[pos] == '=') {
                            pos++
                            while (pos < length && xml[pos].isWhitespace()) pos++
                            val value: String
                            if (pos < length && (xml[pos] == '"' || xml[pos] == '\'')) {
                                val quote = xml[pos]
                                pos++
                                val valueStart = pos
                                while (pos < length && xml[pos] != quote) pos++
                                if (pos >= length) throw XmlSyntaxException("Unterminated attribute value")
                                value = decodeEntities(xml.subSequence(valueStart, pos).toString())
                                pos++
                            } else {
                                val valueStart = pos
                                while (pos < length && !xml[pos].isWhitespace() &&
                                    xml[pos] != '>' && xml[pos] != '/'
                                ) pos++
                                value = decodeEntities(xml.subSequence(valueStart, pos).toString())
                            }
                            attributes[attrName] = value
                        }
                    }
                    name = tagName
                    text = ""
                    depth++
                    eventType = XmlEvent.START_TAG
                    if (selfClosing) pendingEndTag = tagName
                    return eventType
                }
                else -> {
                    // A stray '<' that doesn't start markup: keep it as text and carry on.
                    val chunkStart = pos
                    pos++
                    while (pos < length && xml[pos] != '<') pos++
                    text = decodeEntities(xml.subSequence(chunkStart, pos).toString())
                    eventType = XmlEvent.TEXT
                    return eventType
                }
            }
        }
    }

    private fun indexOfMarker(marker: String, from: Int): Int {
        val last = length - marker.length
        if (from > last) return -1
        outer@ for (i in from..last) {
            for (j in marker.indices) {
                if (xml[i + j] != marker[j]) continue@outer
            }
            return i
        }
        return -1
    }

    /** Skips a `<!DOCTYPE ...>` / declaration, including a `[ ... ]` internal subset and quotes. */
    private fun skipDeclaration() {
        pos += 2 // '<!'
        var brackets = 0
        var quote: Char? = null
        while (pos < length) {
            val c = xml[pos]
            when {
                quote != null -> {
                    if (c == quote) quote = null
                    pos++
                }
                c == '"' || c == '\'' -> { quote = c; pos++ }
                c == '[' -> { brackets++; pos++ }
                c == ']' -> { if (brackets > 0) brackets--; pos++ }
                c == '>' -> {
                    pos++
                    if (brackets == 0) return
                }
                else -> pos++
            }
        }
        throw XmlSyntaxException("Unterminated declaration")
    }

    private fun decodeEntities(s: String): String {
        val amp = s.indexOf('&')
        if (amp < 0) return s
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c != '&') {
                out.append(c)
                i++
                continue
            }
            val semi = s.indexOf(';', i + 1)
            if (semi < 0 || semi - i > 16) {
                out.append('&') // stray '&'
                i++
                continue
            }
            val decoded = decodeEntity(s.substring(i + 1, semi))
            if (decoded != null) {
                out.append(decoded)
                i = semi + 1
            } else {
                // Unknown (HTML) entity: keep the text as-is rather than stopping the guide.
                out.append('&')
                i++
            }
        }
        return out.toString()
    }

    private fun decodeEntity(entity: String): String? {
        if (entity.isEmpty()) return null
        if (entity[0] == '#') {
            val code = if (entity.length > 1 && (entity[1] == 'x' || entity[1] == 'X')) {
                entity.substring(2).toIntOrNull(16)
            } else {
                entity.substring(1).toIntOrNull(10)
            }
            if (code == null || code < 0 || code > 0x10FFFF) return null
            if (code == 0) return "\uFFFD"
            if (code <= 0xFFFF) return code.toChar().toString()
            val v = code - 0x10000
            val hi = (0xD800 + (v shr 10)).toChar()
            val lo = (0xDC00 + (v and 0x3FF)).toChar()
            return "$hi$lo"
        }
        return when (entity) {
            "amp" -> "&"
            "lt" -> "<"
            "gt" -> ">"
            "quot" -> "\""
            "apos" -> "'"
            else -> null
        }
    }
}
