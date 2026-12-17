package com.nuvio.app.cast

import com.nuvio.app.core.logging.InAppLogger

private const val MANIFEST_TAG = "NuvioCast"

/** A parsed HTTP(S)-style URL/reference, kept as raw strings (no percent decoding). */
internal data class RelayUrlParts(
    val scheme: String?,
    val authority: String?,
    val path: String,
    val query: String?,
    val fragment: String?,
) {
    fun host(): String {
        val auth = authority ?: return ""
        val hostPort = auth.substringAfterLast('@')
        return if (hostPort.startsWith("[")) {
            hostPort.substringAfter('[').substringBefore(']')
        } else {
            hostPort.substringBefore(':')
        }
    }
}

internal fun parseRelayUrl(raw: String): RelayUrlParts {
    var rest = raw
    var fragment: String? = null
    val hash = rest.indexOf('#')
    if (hash >= 0) {
        fragment = rest.substring(hash + 1)
        rest = rest.substring(0, hash)
    }
    var query: String? = null
    val question = rest.indexOf('?')
    if (question >= 0) {
        query = rest.substring(question + 1)
        rest = rest.substring(0, question)
    }
    var scheme: String? = null
    val colon = rest.indexOf(':')
    if (colon > 0) {
        val candidate = rest.substring(0, colon)
        val slash = rest.indexOf('/')
        if ((slash < 0 || colon < slash) && isRelayScheme(candidate)) {
            scheme = candidate
            rest = rest.substring(colon + 1)
        }
    }
    var authority: String? = null
    var path: String
    if (rest.startsWith("//")) {
        val after = rest.substring(2)
        val slash = after.indexOf('/')
        if (slash >= 0) {
            authority = after.substring(0, slash)
            path = after.substring(slash)
        } else {
            authority = after
            path = ""
        }
    } else {
        path = rest
    }
    return RelayUrlParts(scheme, authority, path, query, fragment)
}

private fun isRelayScheme(text: String): Boolean {
    if (text.isEmpty()) return false
    val first = text[0]
    if (!(first in 'a'..'z' || first in 'A'..'Z')) return false
    return text.all { ch ->
        ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch == '+' || ch == '-' || ch == '.'
    }
}

private fun buildRelayUrl(parts: RelayUrlParts): String = buildString {
    parts.scheme?.let { append(it); append(':') }
    parts.authority?.let { append("//"); append(it) }
    append(parts.path)
    parts.query?.let { append('?'); append(it) }
    parts.fragment?.let { append('#'); append(it) }
}

/**
 * Resolves [reference] against [baseUrl] like Android's `CastRelay.resolveReference`
 * (`java.net.URI.resolve` plus the extra query inheritance rule): when the resolved reference has
 * no query of its own, the base's query is appended. HLS/DASH segment URLs often carry their auth
 * token only on the manifest URL, and the TV must keep sending it to every relayed segment.
 */
internal fun resolveRelayReference(baseUrl: String, reference: String): String {
    val base = parseRelayUrl(baseUrl)
    val ref = parseRelayUrl(reference)
    val target: RelayUrlParts = when {
        ref.scheme != null -> RelayUrlParts(
            scheme = ref.scheme,
            authority = ref.authority,
            path = removeRelayDotSegments(ref.path),
            query = ref.query,
            fragment = ref.fragment,
        )
        ref.authority != null -> RelayUrlParts(
            scheme = base.scheme,
            authority = ref.authority,
            path = removeRelayDotSegments(ref.path),
            query = ref.query,
            fragment = ref.fragment,
        )
        ref.path.isEmpty() -> RelayUrlParts(
            scheme = base.scheme,
            authority = base.authority,
            path = base.path,
            query = ref.query ?: base.query,
            fragment = ref.fragment,
        )
        ref.path.startsWith("/") -> RelayUrlParts(
            scheme = base.scheme,
            authority = base.authority,
            path = removeRelayDotSegments(ref.path),
            query = ref.query,
            fragment = ref.fragment,
        )
        else -> RelayUrlParts(
            scheme = base.scheme,
            authority = base.authority,
            path = removeRelayDotSegments(mergeRelayPaths(base, ref.path)),
            query = ref.query,
            fragment = ref.fragment,
        )
    }
    val out = buildRelayUrl(target)
    return if (target.query == null && base.query != null && !reference.contains('?')) {
        "$out?${base.query}"
    } else {
        out
    }
}

private fun mergeRelayPaths(base: RelayUrlParts, refPath: String): String {
    if (base.authority != null && base.path.isEmpty()) return "/$refPath"
    val slash = base.path.lastIndexOf('/')
    return if (slash >= 0) base.path.substring(0, slash + 1) + refPath else refPath
}

/** RFC 3986 section 5.2.4 `remove_dot_segments`. */
private fun removeRelayDotSegments(input: String): String {
    var remaining = input
    val out = StringBuilder()
    while (remaining.isNotEmpty()) {
        when {
            remaining.startsWith("../") -> remaining = remaining.substring(3)
            remaining.startsWith("./") -> remaining = remaining.substring(2)
            remaining.startsWith("/./") -> remaining = "/" + remaining.substring(3)
            remaining == "/." -> remaining = "/"
            remaining.startsWith("/../") -> {
                remaining = "/" + remaining.substring(4)
                removeLastRelaySegment(out)
            }
            remaining == "/.." -> {
                remaining = "/"
                removeLastRelaySegment(out)
            }
            remaining == "." || remaining == ".." -> remaining = ""
            else -> {
                val start = if (remaining.startsWith("/")) 1 else 0
                val next = remaining.indexOf('/', start)
                val segmentEnd = if (next < 0) remaining.length else next
                out.append(remaining, 0, segmentEnd)
                remaining = remaining.substring(segmentEnd)
            }
        }
    }
    return out.toString()
}

private fun removeLastRelaySegment(out: StringBuilder) {
    val index = out.lastIndexOf("/")
    if (index >= 0) out.setLength(index) else out.setLength(0)
}

/** The directory URL `URI(url).resolve(".")` yields for the Android DASH rewriter. */
internal fun relayDirectoryUrl(url: String): String {
    val parsed = parseRelayUrl(url)
    val path = parsed.path
    val directory = if (path.isEmpty()) {
        "/"
    } else {
        val slash = path.lastIndexOf('/')
        if (slash >= 0) path.substring(0, slash + 1) else "/"
    }
    return buildRelayUrl(parsed.copy(path = directory, query = null, fragment = null))
}

/**
 * The `parent.relativize(uri)` result for a [resolvedUrl] whose directory is [parentUrl]: the last
 * path segment plus any query/fragment of the original URL.
 */
internal fun relayRelativePrefix(parentUrl: String, resolvedUrl: String): String {
    val parent = parseRelayUrl(parentUrl)
    val target = parseRelayUrl(resolvedUrl)
    val relativePath = if (target.path.startsWith(parent.path)) {
        target.path.substring(parent.path.length)
    } else {
        target.path.substringAfterLast('/')
    }
    return buildString {
        append(relativePath)
        target.query?.let { append('?'); append(it) }
        target.fragment?.let { append('#'); append(it) }
    }
}

private fun decodeRelayXmlEntities(text: String): String {
    if ('&' !in text) return text
    return relayXmlEntityRegex.replace(text) { match ->
        val body = match.groupValues[1]
        when {
            body.startsWith("#x") || body.startsWith("#X") ->
                body.substring(2).toIntOrNull(16)?.let(::relayCodePointString) ?: match.value
            body.startsWith("#") ->
                body.substring(1).toIntOrNull()?.let(::relayCodePointString) ?: match.value
            body == "amp" -> "&"
            body == "lt" -> "<"
            body == "gt" -> ">"
            body == "quot" -> "\""
            body == "apos" -> "'"
            else -> match.value
        }
    }
}

private fun relayCodePointString(codePoint: Int): String? {
    if (codePoint in 0..0xFFFF) return codePoint.toChar().toString()
    if (codePoint in 0x10000..0x10FFFF) {
        val value = codePoint - 0x10000
        return charArrayOf(
            (0xD800 + (value shr 10)).toChar(),
            (0xDC00 + (value and 0x3FF)).toChar(),
        ).concatToString()
    }
    return null
}

private fun escapeRelayXml(value: String): String = value
    .replace("&", "&amp;")
    .replace("<", "&lt;")
    .replace(">", "&gt;")
    .replace("\"", "&quot;")
    .replace("'", "&apos;")

private val relayXmlEntityRegex = Regex("""&(#x[0-9A-Fa-f]+|#[0-9]+|[A-Za-z]+);""")
private val relayUriAttributeRegex = Regex("URI=\"([^\"]+)\"")
// Opening tag is either `<BaseURL>` or has attributes not ending in `/` (so self-closing
// `<BaseURL/>` / `<BaseURL />` elements are left alone, like Android's blank-textContent skip).
private val relayDashBaseUrlRegex =
    Regex("""(<BaseURL(?:\s+(?:[^>]*[^/>\s])?)?\s*>)(.*?)</BaseURL>""", RegexOption.DOT_MATCHES_ALL)
private val relayDashUrlAttributeRegex =
    Regex("""(\b(?:media|initialization|sourceURL)\s*=\s*)(?:"([^"]*)"|'([^']*)')""")
private val relayFallbackBaseUrlRegex = Regex("<BaseURL>(.*?)</BaseURL>")

/**
 * Rewrites an HLS playlist the same way Android `CastRelay.rewriteHls` does: every URI
 * (variant/segment lines and `URI="..."` attributes on tags such as `#EXT-X-KEY` / `#EXT-X-MAP` /
 * `#EXT-X-MEDIA`) is resolved against the final response URL and replaced by a relay URL under
 * `/c/<key>/s/<index>`; the resolved upstream URL is registered once per unique value.
 */
internal fun rewriteRelayHls(manifest: String, responseUrl: String, session: RelaySession): ByteArray {
    fun relay(uri: String): String {
        val resolved = resolveRelayReference(responseUrl, uri)
        val index = registerRelayUpstream(session, resolved)
        return "${session.proxyBaseUrl}/s/$index"
    }
    val rewritten = manifest.lineSequence().joinToString("\n") { line ->
        val trimmed = line.trim()
        when {
            trimmed.isEmpty() -> line
            trimmed.startsWith("#") -> relayUriAttributeRegex.replace(line) { match ->
                "URI=\"${relay(match.groupValues[1])}\""
            }
            else -> relay(trimmed)
        }
    }
    return rewritten.encodeToByteArray()
}

/**
 * Rewrites a DASH manifest like Android `CastRelay.rewriteDash`, without a DOM:
 *
 *  - every non-empty `<BaseURL>value</BaseURL>` becomes a relay `/s/<index>/` directory URL
 *    (resolved against the final response URL, keeping a trailing slash);
 *  - every `media`, `initialization` and `sourceURL` attribute becomes
 *    `/s/<index>/<relative-path-and-query>`, where the registered upstream entry is the file's
 *    directory URL (so the proxy resolves the suffix against it).
 *
 * Attribute values are XML-escaped on the way out, and any unexpected failure returns the
 * original manifest unchanged, matching the Android fallback.
 */
internal fun rewriteRelayDash(manifest: String, responseUrl: String, session: RelaySession): ByteArray = runCatching {
    var output = relayDashBaseUrlRegex.replace(manifest) { match ->
        val openTag = match.groupValues[1]
        var value = decodeRelayXmlEntities(match.groupValues[2]).trim()
        if (value.startsWith("<![CDATA[") && value.endsWith("]]>")) {
            value = value.substring(9, value.length - 3).trim()
        }
        if (value.isBlank()) return@replace match.value
        val resolved = resolveRelayReference(responseUrl, value)
        val base = if (resolved.endsWith('/')) resolved else "$resolved/"
        val index = registerRelayUpstream(session, base)
        "$openTag${session.proxyBaseUrl}/s/$index/</BaseURL>"
    }
    output = relayDashUrlAttributeRegex.replace(output) { match ->
        val attributePrefix = match.groupValues[1]
        val isDoubleQuoted = match.groups[2] != null
        val rawValue = if (isDoubleQuoted) match.groupValues[2] else match.groupValues[3]
        val value = decodeRelayXmlEntities(rawValue).trim()
        if (value.isBlank()) return@replace match.value
        val resolved = resolveRelayReference(responseUrl, value)
        val parent = relayDirectoryUrl(resolved)
        val prefix = relayRelativePrefix(parent, resolved)
        val index = registerRelayUpstream(session, parent)
        val quote = if (isDoubleQuoted) "\"" else "'"
        val relayUrl = escapeRelayXml("${session.proxyBaseUrl}/s/$index/$prefix")
        "$attributePrefix$quote$relayUrl$quote"
    }
    output.encodeToByteArray()
}.getOrElse {
    InAppLogger.warn(MANIFEST_TAG, "Couldn't rewrite DASH manifest: ${it.message}")
    manifest.encodeToByteArray()
}

/**
 * Android `CastRelay.castFriendly`: the YouTube/OneTube local DASH manifest lists every picture and
 * sound format the device can decode, far more than a TV can play. This keeps H.264 picture up to
 * 1080p and AAC sound of the main language (leaving other formats in when a video has no H.264 or
 * no AAC), drops captions and other non-audio/video sets, and feeds every `<BaseURL>` starting
 * with `http` through [rewrite] so the TV fetches those streams from the relay.
 *
 * Uses the shared [parseUpnpXml] tree instead of a DOM parser; on any failure it falls back to a
 * regex `<BaseURL>` rewrite of the original text.
 */
internal fun castFriendlyRelayManifest(manifest: ByteArray, rewrite: (String) -> String): String {
    val source = manifest.decodeToString()
    return runCatching {
        val document = parseUpnpXml(source)
        val period = document.descendantsNamed("Period").firstOrNull() ?: return@runCatching source
        fun attr(node: UpnpXmlNode?, name: String): String =
            (node as? UpnpXmlElement)?.attributes?.get(name).orEmpty()
        fun kids(node: UpnpXmlElement, name: String): List<UpnpXmlElement> =
            node.childElements().filter { it.localName == name }
        fun mime(set: UpnpXmlElement, representation: UpnpXmlNode): String =
            attr(representation, "mimeType").ifBlank { attr(set, "mimeType") }
        fun codecs(set: UpnpXmlElement, representation: UpnpXmlNode): String =
            attr(representation, "codecs").ifBlank { attr(set, "codecs") }
        fun keep(keepList: List<UpnpXmlNode>, node: UpnpXmlNode): Boolean =
            keepList.any { it === node }

        val sets = kids(period, "AdaptationSet")
        val videoSets = sets.filter { set -> kids(set, "Representation").any { mime(set, it).startsWith("video") } }
        val audioSets = sets.filter { set -> kids(set, "Representation").any { mime(set, it).startsWith("audio") } }
        // Anything that isn't picture or sound (captions) goes.
        sets.filter { set ->
            videoSets.none { it === set } && audioSets.none { it === set }
        }.forEach { removeRelayXmlChild(period, it) }
        // Picture: H.264 up to 1080p.
        val avc = videoSets.flatMap { set -> kids(set, "Representation").map { set to it } }
            .filter { (set, representation) ->
                codecs(set, representation).startsWith("avc1") &&
                    (attr(representation, "height").toIntOrNull() ?: 0) in 1..1080
            }
        if (avc.isNotEmpty()) {
            val keepList = avc.map { it.second }
            videoSets.forEach { set ->
                kids(set, "Representation").filter { !keep(keepList, it) }.forEach { removeRelayXmlChild(set, it) }
            }
        }
        videoSets.filter { kids(it, "Representation").isEmpty() }.forEach { removeRelayXmlChild(period, it) }
        // Sound: AAC, and one language (the first set, which YouTube lists as the original).
        val aac = audioSets.flatMap { set -> kids(set, "Representation").map { set to it } }
            .filter { (set, representation) -> codecs(set, representation).startsWith("mp4a") }
        val aacCandidates = ArrayList<UpnpXmlElement>()
        for ((set, _) in aac) if (aacCandidates.none { it === set }) aacCandidates.add(set)
        val candidates = if (aacCandidates.isEmpty()) audioSets else aacCandidates
        fun isMain(set: UpnpXmlElement): Boolean = kids(set, "Role").any { attr(it, "value") == "main" }
        InAppLogger.info(
            MANIFEST_TAG,
            "Sound tracks in the manifest: " + audioSets.joinToString {
                "'${attr(it, "lang")}'${if (isMain(it)) "*" else ""}"
            },
        )
        val chosenSet = candidates.firstOrNull { isMain(it) } ?: candidates.firstOrNull()
        InAppLogger.info(MANIFEST_TAG, "Sound track chosen: '${chosenSet?.let { attr(it, "lang") }}'")
        audioSets.filter { it !== chosenSet }.forEach { removeRelayXmlChild(period, it) }
        if (chosenSet != null && aac.isNotEmpty()) {
            val keepList = aac.filter { it.first === chosenSet }.map { it.second }
            kids(chosenSet, "Representation").filter { !keep(keepList, it) }.forEach { removeRelayXmlChild(chosenSet, it) }
        }
        // Every stream's address now points at this phone (read from the tree, so nothing depends on how it's written out).
        for (base in document.descendantsNamed("BaseURL")) {
            val address = base.trimmedText
            if (address.startsWith("http")) {
                base.children.clear()
                base.children.add(UpnpXmlText(rewrite(address)))
            }
        }
        val result = buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"no\"?>")
            document.children.forEach { appendRelayXml(it, this) }
        }
        val finalSets = kids(period, "AdaptationSet")
        InAppLogger.info(
            MANIFEST_TAG,
            "Cast manifest: video=${finalSets.sumOf { set -> kids(set, "Representation").count { mime(set, it).startsWith("video") } }} " +
                "audio=${finalSets.sumOf { set -> kids(set, "Representation").count { mime(set, it).startsWith("audio") } }} " +
                "(from ${sets.sumOf { kids(it, "Representation").size }})",
        )
        result
    }.getOrElse {
        InAppLogger.warn(MANIFEST_TAG, "Couldn't simplify the manifest: ${it.message}")
        relayFallbackBaseUrlRegex.replace(source) { match ->
            "<BaseURL>" + rewrite(match.groupValues[1].replace("&amp;", "&")) + "</BaseURL>"
        }
    }
}

private fun removeRelayXmlChild(parent: UpnpXmlElement, child: UpnpXmlNode) {
    val index = parent.children.indexOfFirst { it === child }
    if (index >= 0) parent.children.removeAt(index)
}

private fun appendRelayXml(node: UpnpXmlNode, out: StringBuilder) {
    when (node) {
        is UpnpXmlText -> out.append(escapeRelayXml(node.text))
        is UpnpXmlElement -> {
            out.append('<').append(node.name)
            for ((name, value) in node.attributes) {
                out.append(' ').append(name).append("=\"").append(escapeRelayXml(value)).append('"')
            }
            if (node.children.isEmpty()) {
                out.append("/>")
            } else {
                out.append('>')
                for (child in node.children) appendRelayXml(child, out)
                out.append("</").append(node.name).append('>')
            }
        }
    }
}
