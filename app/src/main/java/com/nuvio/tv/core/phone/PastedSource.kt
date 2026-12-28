package com.nuvio.tv.core.phone

import com.nuvio.tv.livetv.model.PlaylistSource

/** What somebody pasted: a link, a login, or a whole message with one of them in it. */
internal sealed interface PastedSource {
    /** An add-on or a plugin repository: only its file tells which. */
    data class Manifest(val url: String) : PastedSource
    data class Playlist(val url: String, val guide: String = "") : PastedSource
    data class Login(val server: String, val user: String, val password: String, val guide: String = "") : PastedSource
    data class Portal(val url: String, val mac: String, val guide: String = "") : PastedSource
    data class Guide(val url: String) : PastedSource
    /** A link that doesn't say what it is: it has to be opened first. */
    data class Link(val url: String) : PastedSource
}

private val links = Regex("(?:https?|stremio)://[^\\s<>\"'|]+", RegexOption.IGNORE_CASE)
private val macAddress = Regex("(?<![0-9a-f:-])[0-9a-f]{2}(?:[:-][0-9a-f]{2}){5}(?![0-9a-f:-])", RegexOption.IGNORE_CASE)

private fun labelled(vararg names: String) =
    Regex("(?:^|[\\s,;|])(?:${names.joinToString("|")})\\s*[:=]+\\s*([^\\s,;|]+)", RegexOption.IGNORE_CASE)

private val userLabel = labelled("user ?name", "user", "benutzer ?name", "benutzer", "nutzer ?name", "login")
private val passwordLabel = labelled("pass ?word", "passwort", "pass", "kennwort", "pw")
private val serverLabel = labelled("server(?: ?url)?", "host", "portal(?: ?url)?", "url", "adresse", "dns")

/** "https://name:password@server": a playlist, the way Kodi takes it. */
private val loginInAddress = Regex("^https?://[^/@\\s]+:[^/\\s]*@", RegexOption.IGNORE_CASE)

/** Several accesses in one text (a file the person keeps, one per line or in blocks): each becomes its own source. */
internal fun readPastedSources(text: String): List<PastedSource> {
    val seen = LinkedHashSet<String>()
    val out = ArrayList<PastedSource>()
    fun add(source: PastedSource?) {
        val id = when (source) {
            is PastedSource.Playlist -> "m3u:" + source.url
            is PastedSource.Login -> "xt:" + source.server + "|" + source.user + "|" + source.password
            is PastedSource.Portal -> "st:" + source.url + "|" + source.mac
            is PastedSource.Link -> "ln:" + source.url
            is PastedSource.Manifest -> "mf:" + source.url
            else -> null
        } ?: return
        if (seen.add(id)) out.add(source!!)
    }
    // Each block (split by a blank line) is one source, unless it is just many links under each other.
    text.split(Regex("""\n\s*\n""")).map { it.trim() }.filter { it.isNotBlank() }.forEach { block ->
        val linkLines = block.lineSequence().map { it.trim() }.filter { Regex("https?://", RegexOption.IGNORE_CASE).containsMatchIn(it) }.toList()
        val labelled = Regex("""(?i)(user|pass|server|host|portal|mac)\s*[:=]""").containsMatchIn(block)
        if (linkLines.size > 1 && !labelled) linkLines.forEach { add(readPastedSource(it)) }
        else add(readPastedSource(block))
    }
    return out
}

internal fun readPastedSource(text: String): PastedSource? {
    val found = links.findAll(text).map { it.value.trimEnd('.', ',', ';', ')', ']') }.distinct().toList()
    val guide = found.firstOrNull(::isGuide).orEmpty()
    val main = found.firstOrNull { it != guide }
    val server = main ?: serverLabel.find(text)?.groupValues?.get(1)
        ?.takeIf { '.' in it }?.let { if ("://" in it) it else "http://$it" }

    macAddress.find(text)?.let { mac ->
        if (server != null) return PastedSource.Portal(server, mac.value.uppercase().replace('-', ':'), guide)
    }
    val inLink = (found - guide).firstNotNullOfOrNull { link -> PlaylistSource.credentialsFromLink(link)?.let { link to it } }
    if (inLink != null) {
        val (link, login) = inLink
        return PastedSource.Login(PlaylistSource.cleanXtreamServer(link), login.first, login.second, guide)
    }
    val user = userLabel.find(text)?.groupValues?.get(1)
    val password = passwordLabel.find(text)?.groupValues?.get(1)
    if (server != null && user != null && password != null) {
        return PastedSource.Login(PlaylistSource.cleanXtreamServer(server), user, password, guide)
    }
    if (main == null) return if (guide.isNotEmpty()) PastedSource.Guide(guide) else server?.let(PastedSource::Link)

    val path = main.substringBefore('?').substringBefore('#').lowercase()
    return when {
        main.startsWith("stremio://", ignoreCase = true) ->
            PastedSource.Manifest("https://" + main.substringAfter("://"))
        path.endsWith("manifest.json") -> PastedSource.Manifest(main)
        loginInAddress.containsMatchIn(main) || path.endsWith(".m3u") || path.endsWith(".m3u8") || "type=m3u" in main.lowercase() ->
            PastedSource.Playlist(main, guide)
        else -> PastedSource.Link(main)
    }
}

private fun isGuide(link: String): Boolean {
    val path = link.substringBefore('?').lowercase()
    return path.endsWith(".xml") || path.endsWith(".xml.gz") || path.endsWith(".xmltv") || path.endsWith("xmltv.php")
}

/** The first lines of an opened link say what it is. */
internal fun PastedSource.Link.knownBy(start: String): PastedSource? {
    val head = start.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
    return when {
        head.startsWith("#EXTM3U", ignoreCase = true) || head.startsWith("#EXTINF", ignoreCase = true) -> PastedSource.Playlist(url)
        head.startsWith("<tv", ignoreCase = true) || head.startsWith("<?xml") && "<tv" in head -> PastedSource.Guide(url)
        head.startsWith("{") -> PastedSource.Manifest(url)
        else -> null
    }
}
