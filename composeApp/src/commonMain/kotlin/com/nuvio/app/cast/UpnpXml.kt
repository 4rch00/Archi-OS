package com.nuvio.app.cast

/**
 * Minimal, namespace-tolerant XML reader for UPnP device descriptions and SOAP replies.
 *
 * UPnP documents are small and plain, so this reads only elements, attributes, text and entities:
 * enough to walk a description tree and pull out the values the DLNA controller needs. Tag names
 * are compared by local name (`friendlyName` matches both `friendlyName` and `upnp:friendlyName`),
 * and nothing external is ever resolved.
 */
internal sealed interface UpnpXmlNode

internal class UpnpXmlText(val text: String) : UpnpXmlNode

internal class UpnpXmlElement(
    val name: String,
    val attributes: Map<String, String>,
    val children: MutableList<UpnpXmlNode> = mutableListOf(),
) : UpnpXmlNode {
    /** The tag name without any namespace prefix. */
    val localName: String get() = name.substringAfter(':')

    /** All text inside this element, trimmed. */
    val trimmedText: String get() = buildString { appendText(this) }.trim()

    private fun appendText(out: StringBuilder) {
        children.forEach { child ->
            when (child) {
                is UpnpXmlText -> out.append(child.text)
                is UpnpXmlElement -> child.appendText(out)
            }
        }
    }

    fun childElements(): List<UpnpXmlElement> = children.filterIsInstance<UpnpXmlElement>()

    fun childrenNamed(local: String): List<UpnpXmlElement> =
        childElements().filter { it.localName == local }

    fun firstChildNamed(local: String): UpnpXmlElement? =
        childElements().firstOrNull { it.localName == local }

    fun descendantsNamed(local: String): List<UpnpXmlElement> {
        val out = mutableListOf<UpnpXmlElement>()
        fun walk(element: UpnpXmlElement) {
            element.children.forEach { child ->
                if (child is UpnpXmlElement) {
                    if (child.localName == local) out += child
                    walk(child)
                }
            }
        }
        walk(this)
        return out
    }
}

/** Reads [source] into a pseudo-document whose element children are the document's top-level nodes. */
internal fun parseUpnpXml(source: String): UpnpXmlElement {
    val document = UpnpXmlElement("#document", emptyMap())
    var pos = 0
    val stack = ArrayList<UpnpXmlElement>()
    stack.add(document)

    fun addText(raw: String) {
        val text = decodeUpnpEntities(raw)
        if (text.isNotEmpty()) stack.last().children += UpnpXmlText(text)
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
                if (text.isNotEmpty()) stack.last().children += UpnpXmlText(text)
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
                val closing = source.substring(pos + 2, end).trim().substringAfter(':')
                // Pop to the matching open element (tolerates mismatched nesting).
                val idx = stack.indexOfLast { it !== document && it.localName == closing }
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
                val attributes = parseUpnpAttributes(tag.substring(nameEnd))
                val element = UpnpXmlElement(name, attributes)
                stack.last().children += element
                if (!selfClosing) stack.add(element)
            }
        }
    }
    return document
}

private fun parseUpnpAttributes(raw: String): Map<String, String> {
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
                if (name.isNotEmpty()) attrs[name] = decodeUpnpEntities(raw.substring(valueStart, i))
                if (i < raw.length) i++
            } else {
                val valueStart = i
                while (i < raw.length && !raw[i].isWhitespace()) i++
                if (name.isNotEmpty()) attrs[name] = decodeUpnpEntities(raw.substring(valueStart, i))
            }
        } else if (name.isNotEmpty()) {
            attrs[name] = ""
        }
    }
    return attrs
}

private fun decodeUpnpEntities(text: String): String {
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
                    entity.substring(2).toIntOrNull(16)?.let(::upnpCodePointString)
                entity.startsWith("#") -> entity.substring(1).toIntOrNull()?.let(::upnpCodePointString)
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

private fun upnpCodePointString(codePoint: Int): String {
    if (codePoint in 0..0xFFFF) return codePoint.toChar().toString()
    val v = codePoint - 0x10000
    return charArrayOf(
        (0xD800 + (v shr 10)).toChar(),
        (0xDC00 + (v and 0x3FF)).toChar(),
    ).concatToString()
}

/** Text of the first element named [tag] in [xml] (namespaces ignored), trimmed; null when absent. */
internal fun xmlValue(xml: String, tag: String): String? {
    val document = runCatching { parseUpnpXml(xml) }.getOrNull() ?: return null
    return document.descendantsNamed(tag).firstOrNull()?.trimmedText
}

/** Escapes [value] for use as XML text or an attribute value. */
internal fun xmlEscape(value: String): String = value
    .replace("&", "&amp;")
    .replace("<", "&lt;")
    .replace(">", "&gt;")
    .replace("\"", "&quot;")
    .replace("'", "&apos;")
