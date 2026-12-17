package com.nuvio.app.music.engine.data.lyrics

/**
 * Apple Music's word-timed lyric format.
 *
 * A document is `<p>` per sung line, each holding one `<span>` per syllable
 * with its own `begin`/`end`:
 *
 * ```xml
 * <p begin="27.395" end="28.960" ttm:agent="v1">
 *   <span begin="27.395" end="27.549">I</span>
 *   <span begin="27.549" end="27.740">been</span>
 * </p>
 * ```
 *
 * Syllables of one word are written as adjacent spans with no whitespace
 * between them ("e" + "nough"), so whitespace — not the span boundary — is
 * what separates words. That is the whole trick to reading this format.
 *
 * Read with the small XML reader at the bottom of this file (elements,
 * attributes, text and entities only) so the same code runs on Android and
 * iOS; no external entities are ever resolved.
 */
object TtmlLyrics {

    /**
     * Roles that are not this line at all: translations and romanisations are
     * alternate renderings of the same words and would double the line up.
     */
    private val SKIPPED_ROLES = setOf("x-translation", "x-roman")

    /**
     * The answering vocal. It is this line, sung by a second voice over the
     * lead and often past the *next* line's stamp, so it is collected apart
     * and carried as [LyricLine.background] — run into the lead's own words it
     * dragged the sweep along and the tail of the line was skipped.
     */
    private const val BACKGROUND_ROLE = "x-bg"

    fun parse(ttml: String): List<LyricLine> = runCatching {
        val document = XElement("#document", emptyMap(), mutableListOf()).also { root ->
            parseXml(ttml, root)
        }
        val paragraphs = document.descendants("p")

        // The line and the voice that sang it, kept together: which side of the
        // panel a line belongs on can only be worked out once they all are.
        val sung = ArrayList<Pair<LyricLine, String?>>(paragraphs.size)
        for (paragraph in paragraphs) {
            val line = lineFrom(paragraph) ?: continue
            sung += line to paragraph.qualified("ttm:agent").takeIf { it.isNotEmpty() }
        }
        sung.sortBy { it.first.timeMs }

        val sides = lineAlignments(sung.map { it.second }, agentTypes(document))
        sung.mapIndexed { index, (line, _) -> line.copy(alignment = sides[index]) }
            .withInstrumentalGaps()
    }.getOrDefault(emptyList())

    /**
     * The `<ttm:agent>` declarations in the head, as id to type — `person`,
     * `group`, `other`. A document that names its voices without describing
     * them is common enough that [lineAlignments] guesses rather than gives up.
     */
    private fun agentTypes(document: XElement): Map<String, String> {
        val agents = document.descendants("ttm:agent").ifEmpty { document.descendants("agent") }
        val types = HashMap<String, String>(agents.size)
        for (agent in agents) {
            val id = agent.qualified("xml:id")
            val type = agent.attr("type")
            if (id.isNotEmpty() && type.isNotEmpty()) types[id] = type
        }
        return types
    }

    /**
     * An attribute named with a prefix, read the same way regardless of how
     * the document wrote it: the whole name (`ttm:agent`), or its local part.
     */
    private fun XElement.qualified(name: String): String {
        attr(name).takeIf { it.isNotEmpty() }?.let { return it }
        val local = name.substringAfter(':')
        for ((key, value) in attributes) {
            if (key == name || key == local || key.substringAfter(':') == local) {
                return value
            }
        }
        return ""
    }

    private fun XElement.attr(name: String): String = attributes[name].orEmpty()

    private fun lineFrom(paragraph: XElement): LyricLine? {
        val pieces = mutableListOf<Piece>()
        val backingPieces = mutableListOf<Piece>()
        collect(paragraph, pieces, backingPieces)
        val words = mergeIntoWords(pieces)
        val backing = mergeIntoWords(backingPieces).takeIf { it.isNotEmpty() }?.let {
            LyricLine(
                timeMs = it.first().startMs,
                text = it.joinToString(" ") { word -> word.text },
                words = it,
            )
        }

        if (words.isEmpty()) {
            // Line-synced TTML: a <p> with a stamp and bare text, no spans.
            // textContent is the whole paragraph, backing vocal included, so
            // there is nothing here to hang underneath — the bracket in the
            // text is all the separation the document gave.
            val text = paragraph.textContent.trim()
            val begin = time(paragraph.attr("begin")) ?: return null
            if (text.isEmpty()) return null
            // The paragraph's own end is the only thing that says when the
            // singing stops, so carry it — a break can't be found without it.
            val end = time(paragraph.attr("end"))?.takeIf { it > begin }
            return LyricLine(timeMs = begin, text = text, sungUntilMs = end)
        }

        // Prefer the paragraph's own stamp: Apple sets it a hair before the
        // first syllable on lines that open with a soft consonant, and that
        // lead-in is when the line should appear.
        val begin = time(paragraph.attr("begin")) ?: words.first().startMs
        return LyricLine(
            timeMs = minOf(begin, words.first().startMs),
            text = words.joinToString(" ") { it.text },
            words = words,
            background = backing,
        )
    }

    /**
     * Flattens a paragraph into timed spans and the whitespace between them.
     * Nested spans (Apple wraps background vocals, and occasionally whole
     * phrases, in an outer timed span) recurse to their leaves, so only the
     * innermost timings — the ones actually per-syllable — survive.
     *
     * Spans marked [BACKGROUND_ROLE] and everything under them go to
     * [backing] instead of [out], which is what keeps the two voices apart.
     */
    private fun collect(node: XElement, out: MutableList<Piece>, backing: MutableList<Piece>) {
        node.children.forEach { child ->
            when (child) {
                is XElement -> {
                    val role = child.qualified("ttm:role")
                    if (role in SKIPPED_ROLES) return@forEach
                    // Inside a backing span every leaf is backing, so the sink
                    // switches for the whole of that subtree — whether the
                    // span holds its own syllables or is a single timed leaf.
                    val sink = if (role == BACKGROUND_ROLE) backing else out
                    val begin = time(child.attr("begin"))
                    val end = time(child.attr("end"))
                    if (begin != null && end != null && !hasTimedChild(child)) {
                        sink += Piece.Timed(child.textContent, begin, end)
                    } else {
                        collect(child, sink, backing)
                    }
                }
                is XText -> if (child.text.isNotEmpty()) out += Piece.Text(child.text)
            }
        }
    }

    private fun hasTimedChild(element: XElement): Boolean = element.children.any { child ->
        child is XElement && (child.attr("begin").isNotEmpty() || hasTimedChild(child))
    }

    /**
     * Glues syllables back into words. A word ends at the first whitespace
     * after it — whether that whitespace is a text node between two spans or
     * part of a span's own text — and its span runs from the first syllable's
     * start to the last one's end. Each span's own timing is kept on the word
     * as a [LyricSyllable], which is what the sweep follows.
     */
    private fun mergeIntoWords(pieces: List<Piece>): List<LyricWord> {
        val words = mutableListOf<LyricWord>()
        val current = StringBuilder()
        val syllables = mutableListOf<LyricSyllable>()
        var start = 0L
        var end = 0L
        // Untimed text is punctuation hanging off a span, or a line that was
        // never word-timed at all. Either way it can't carry a word of its
        // own — a word needs a span to get its timing from.
        var timed = false

        fun flush() {
            val text = current.toString().trim()
            current.setLength(0)
            if (text.isNotEmpty() && timed) {
                words += LyricWord(start, end, text, LyricSyllable.normalized(syllables, text.length))
            }
            syllables.clear()
            timed = false
        }

        pieces.forEach { piece ->
            when (piece) {
                is Piece.Text -> when {
                    piece.text.isBlank() -> flush()
                    // Trailing punctuation belongs to the word it follows;
                    // anything before the first span has no timing to join.
                    timed -> current.append(piece.text)
                    else -> Unit
                }
                is Piece.Timed -> {
                    if (piece.text.isBlank()) return@forEach
                    // Leading whitespace closes off whatever came before it.
                    if (piece.text.first().isWhitespace()) flush()
                    if (current.isEmpty()) start = piece.start
                    val from = current.length
                    current.append(piece.text.trim())
                    syllables += LyricSyllable(piece.start, piece.end, from, current.length)
                    end = piece.end
                    timed = true
                    if (piece.text.last().isWhitespace()) flush()
                }
            }
        }
        flush()
        return words
    }

    /**
     * TTML clock values: `27.395`, `1:05.20`, `1:02:03.4`, or a plain number
     * with a `s`/`ms` unit. Returned in milliseconds.
     */
    fun time(value: String?): Long? {
        val raw = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (raw.endsWith("ms")) return raw.dropLast(2).toDoubleOrNull()?.toLong()
        val stripped = raw.removeSuffix("s")
        val parts = stripped.split(':')
        val seconds = when (parts.size) {
            1 -> parts[0].toDoubleOrNull()
            2 -> parts[0].toDoubleOrNull()?.let { m -> parts[1].toDoubleOrNull()?.let { m * 60 + it } }
            3 -> parts[0].toDoubleOrNull()?.let { h ->
                parts[1].toDoubleOrNull()?.let { m ->
                    parts[2].toDoubleOrNull()?.let { h * 3600 + m * 60 + it }
                }
            }
            else -> null
        } ?: return null
        return (seconds * 1000).toLong()
    }

    private sealed interface Piece {
        data class Text(val text: String) : Piece
        data class Timed(val text: String, val start: Long, val end: Long) : Piece
    }

    // ---- small XML reader (elements, attributes, text, entities) ----

    private sealed interface XNode

    private class XText(val text: String) : XNode

    private class XElement(
        val name: String,
        val attributes: Map<String, String>,
        val children: MutableList<XNode>,
    ) : XNode {
        val textContent: String
            get() = buildString { appendText(this) }

        private fun appendText(sb: StringBuilder) {
            children.forEach { child ->
                when (child) {
                    is XText -> sb.append(child.text)
                    is XElement -> child.appendText(sb)
                }
            }
        }
    }

    private fun XElement.descendants(tagName: String): List<XElement> {
        val out = mutableListOf<XElement>()
        fun walk(node: XElement) {
            node.children.forEach { child ->
                if (child is XElement) {
                    if (child.name == tagName) out += child
                    walk(child)
                }
            }
        }
        walk(this)
        return out
    }

    private fun parseXml(source: String, root: XElement) {
        var pos = 0
        val stack = ArrayList<XElement>()
        stack.add(root)

        fun addText(raw: String) {
            val text = decodeEntities(raw)
            if (text.isNotEmpty()) stack.last().children += XText(text)
        }

        while (pos < source.length) {
            val next = source.indexOf('<', pos)
            if (next < 0) {
                addText(source.substring(pos))
                break
            }
            if (next > pos) addText(source.substring(pos, next))
            pos = next
            when {
                source.startsWith("<!--", pos) -> {
                    val end = source.indexOf("-->", pos + 4)
                    pos = if (end < 0) source.length else end + 3
                }
                source.startsWith("<![CDATA[", pos) -> {
                    val end = source.indexOf("]]>", pos + 9)
                    val text = if (end < 0) source.substring(pos + 9) else source.substring(pos + 9, end)
                    if (text.isNotEmpty()) stack.last().children += XText(text)
                    pos = if (end < 0) source.length else end + 3
                }
                source.startsWith("<?", pos) -> {
                    val end = source.indexOf("?>", pos + 2)
                    pos = if (end < 0) source.length else end + 2
                }
                source.startsWith("<!", pos) -> {
                    // DOCTYPE / declarations: skipped (nothing external is ever resolved).
                    var i = pos + 2
                    var depth = 0
                    while (i < source.length) {
                        val ch = source[i]
                        if (ch == '[') depth++
                        else if (ch == ']') depth = (depth - 1).coerceAtLeast(0)
                        else if (ch == '>' && depth == 0) {
                            i++
                            break
                        }
                        i++
                    }
                    pos = i
                }
                source.startsWith("</", pos) -> {
                    val end = source.indexOf('>', pos + 2)
                    if (end < 0) {
                        pos = source.length
                        break
                    }
                    val name = source.substring(pos + 2, end).trim()
                    // Pop to the matching open element (tolerates mismatched nesting).
                    val idx = stack.indexOfLast { it !== root && it.name == name }
                    if (idx >= 0) while (stack.lastIndex >= idx) stack.removeAt(stack.lastIndex)
                    pos = end + 1
                }
                else -> {
                    // Start tag: read up to the closing '>' outside quotes.
                    var i = pos + 1
                    var quote = '\u0000'
                    while (i < source.length) {
                        val ch = source[i]
                        if (quote != '\u0000') {
                            if (ch == quote) quote = '\u0000'
                        } else if (ch == '"' || ch == '\'') {
                            quote = ch
                        } else if (ch == '>') {
                            break
                        }
                        i++
                    }
                    if (i >= source.length) {
                        pos = source.length
                        break
                    }
                    var tag = source.substring(pos + 1, i).trim()
                    pos = i + 1
                    val selfClosing = tag.endsWith("/")
                    if (selfClosing) tag = tag.dropLast(1).trimEnd()
                    val nameEnd = tag.indexOfFirst { it.isWhitespace() }.let { if (it < 0) tag.length else it }
                    val name = tag.substring(0, nameEnd)
                    if (name.isEmpty()) continue
                    val attributes = parseAttributes(tag.substring(nameEnd))
                    val element = XElement(name, attributes, mutableListOf())
                    stack.last().children += element
                    if (!selfClosing) stack.add(element)
                }
            }
        }
    }

    private fun parseAttributes(raw: String): Map<String, String> {
        if (raw.isBlank()) return emptyMap()
        val attrs = LinkedHashMap<String, String>()
        var i = 0
        while (i < raw.length) {
            while (i < raw.length && raw[i].isWhitespace()) i++
            if (i >= raw.length) break
            val nameStart = i
            while (i < raw.length && !raw[i].isWhitespace() && raw[i] != '=') i++
            val name = raw.substring(nameStart, i)
            while (i < raw.length && raw[i].isWhitespace()) i++
            if (i < raw.length && raw[i] == '=') {
                i++
                while (i < raw.length && raw[i].isWhitespace()) i++
                if (i < raw.length && (raw[i] == '"' || raw[i] == '\'')) {
                    val quote = raw[i]
                    i++
                    val valueStart = i
                    while (i < raw.length && raw[i] != quote) i++
                    if (name.isNotEmpty()) attrs[name] = decodeEntities(raw.substring(valueStart, i))
                    if (i < raw.length) i++
                } else {
                    val valueStart = i
                    while (i < raw.length && !raw[i].isWhitespace()) i++
                    if (name.isNotEmpty()) attrs[name] = decodeEntities(raw.substring(valueStart, i))
                }
            } else if (name.isNotEmpty()) {
                attrs[name] = ""
            }
        }
        return attrs
    }

    private fun decodeEntities(text: String): String {
        if ('&' !in text) return text
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c != '&') {
                sb.append(c)
                i++
                continue
            }
            val semi = text.indexOf(';', i + 1)
            if (semi < 0 || semi - i > 10) {
                sb.append(c)
                i++
                continue
            }
            val entity = text.substring(i + 1, semi)
            val replacement: String? = when (entity) {
                "amp" -> "&"
                "lt" -> "<"
                "gt" -> ">"
                "quot" -> "\""
                "apos" -> "'"
                else -> when {
                    entity.startsWith("#x") || entity.startsWith("#X") ->
                        entity.substring(2).toIntOrNull(16)?.let(::codePointString)
                    entity.startsWith("#") -> entity.substring(1).toIntOrNull()?.let(::codePointString)
                    else -> null
                }
            }
            if (replacement == null) {
                sb.append(c)
                i++
                continue
            }
            sb.append(replacement)
            i = semi + 1
        }
        return sb.toString()
    }

    private fun codePointString(codePoint: Int): String {
        // TTML text is mostly BMP; handle supplementary code points too.
        if (codePoint in 0..0xFFFF) return codePoint.toChar().toString()
        val v = codePoint - 0x10000
        return charArrayOf(
            (0xD800 + (v shr 10)).toChar(),
            (0xDC00 + (v and 0x3FF)).toChar(),
        ).concatToString()
    }
}
