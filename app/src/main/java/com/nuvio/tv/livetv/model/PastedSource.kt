package com.nuvio.tv.livetv.model

/** What somebody pasted: a link, a login, or a whole message with one of them in it. */
internal sealed interface PastedSource {
    /** An add-on or a plugin repository: only its file tells which. */
    data class Manifest(val url: String) : PastedSource
    data class Playlist(val url: String, val guide: String = "") : PastedSource
    /** [others]: more servers from the same text. Providers often send several for one login, and not each of them answers. */
    data class Login(val server: String, val user: String, val password: String, val guide: String = "", val others: List<String> = emptyList()) : PastedSource
    data class Portal(val url: String, val mac: String, val guide: String = "") : PastedSource
    data class Guide(val url: String) : PastedSource
    /** A link that doesn't say what it is: it has to be opened first. */
    data class Link(val url: String) : PastedSource {
        /** Nothing but a server, so never a playlist: the login for it is still missing. */
        val onlyServer: Boolean get() = bareServer.matches(url)
    }
}

private val links = Regex("(?:https?|stremio)://[^\\s<>\"'|]+", RegexOption.IGNORE_CASE)
private val macAddress = Regex("(?<![0-9a-f:-])[0-9a-f]{2}(?:[:-][0-9a-f]{2}){5}(?![0-9a-f:-])", RegexOption.IGNORE_CASE)
private val bareServer = Regex("https?://[^/@\\s?#]+/*(?:c/*)?", RegexOption.IGNORE_CASE)
/** "tv.example:8080" without anything in front of it. */
private val hostAndPort = Regex("(?<![\\w@/.:-])[\\w-]+(?:\\.[\\w-]+)+:\\d{2,5}(?!\\d)")

/** What stands between a word and its value: "User: anna", "User = anna", "User ➤ anna", also in the next line. */
private const val BETWEEN = "[\\s*_`]*(?:[:=»➤→➜▶>|~]+|[-–—]+(?=\\s))[\\s*_`:=>]*"

private class Label(vararg names: String) {
    private val words = "(?:${names.joinToString("|")})"
    private val marked = Regex("(?<![\\p{L}\\p{N}&?/=.])$words$BETWEEN([^\\s,;|]+)", RegexOption.IGNORE_CASE)
    /** Only a blank or a new line between them: then nothing else may stand in that line. */
    private val plain = Regex("^[^\\p{L}\\p{N}\\n]*$words[ \\t]*\\n?[ \\t]*([^\\s,;|]+)[ \\t]*$", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))

    fun find(text: String): String? = (marked.find(text) ?: plain.find(text))?.groupValues?.get(1)?.trim('*', '`')?.takeIf { it.isNotEmpty() }
    fun all(text: String): List<String> = marked.findAll(text).map { it.groupValues[1] }.toList()
}

private val userLabel = Label("user[ _-]?name", "user[ _-]?id", "user", "usr", "benutzer[ _-]?name", "benutzer", "nutzer[ _-]?name", "nutzer", "kennung", "login")
private val passwordLabel = Label("pass[ _-]?w(?:or[dt])?", "passwort", "password", "pass", "kennwort", "pwd", "psw", "pw")
private val serverLabel = Label("(?:xtream|xc|iptv|dns)?[ _-]?(?:server|host|portal|dns)(?:[ _-]?(?:url|name|adresse|address|link))?")
private val placeLabel = Label("url", "link", "adresse", "address")
private val portLabel = Label("port")
/** "User/Pass: anna / g3heim". */
private val both = Regex("(?:user(?:name)?|benutzer(?:name)?)\\s*(?:/|&|\\+|und|and)\\s*(?:pass(?:word|wort)?|pw|kennwort)$BETWEEN([^\\s,;|/:]+)\\s*[/:|,; ]\\s*([^\\s,;|]+)", RegexOption.IGNORE_CASE)

/** "https://name:password@server": a playlist, the way Kodi takes it. */
private val loginInAddress = Regex("^https?://[^/@\\s]+:[^/\\s]*@", RegexOption.IGNORE_CASE)

/** One channel of a login: ".../live/anna/g3heim/1234.ts"; its address holds the whole login. */
private val loginInPath = listOf(
    Regex("^(https?://[^/]+)/(?:live|movie|series)/([^/?]+)/([^/?]+)/\\d+(?:\\.\\w+)?(?:\\?.*)?$", RegexOption.IGNORE_CASE),
    Regex("^(https?://[^/]+)/playlist/([^/?]+)/([^/?]+)/(?:m3u|ts|hls)\\w*(?:/.*)?(?:\\?.*)?$", RegexOption.IGNORE_CASE),
    Regex("^(https?://[^/]+:\\d+)/([^/?]+)/([^/?]+)/\\d+(?:\\.\\w+)?$", RegexOption.IGNORE_CASE),
)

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
    val found = links.findAll(text).map { it.value.trimEnd('.', ',', ';', ')', ']', '*', '`') }.distinct().toList()
    val guide = found.firstOrNull(::isGuide).orEmpty()
    val rest = found - guide
    // Servers, and not the page or the chat of the provider: where one of them names a port, only those count.
    val servers = (rest.filter(bareServer::matches) + hostAndPort.findAll(links.replace(text, " ")).map { "http://" + it.value }).map { it.trimEnd('/') }.distinct()
        .let { all -> all.filter { Regex(":\\d+(?:/c)?$").containsMatchIn(it) }.ifEmpty { all } }
    val main = rest.firstOrNull()

    // The login in a link counts before everything that is written around it.
    (rest + listOf(guide)).firstNotNullOfOrNull(::loginIn)?.let { (server, user, password) ->
        if (macAddress.find(text) == null) return PastedSource.Login(server, user, password, guide)
    }

    // The place that is called the server, before a link to the provider's page or to his chat.
    val named = (serverLabel.all(text) + listOfNotNull(serverLabel.find(text)) + placeLabel.all(text)).map { it.trimEnd('.', ')', ']') }
        .firstOrNull { value -> !isGuide(value) && ("://" in value || Regex("[\\w-]+(?:\\.[\\w-]+)+(?::\\d+)?(?:/.*)?").matches(value)) }
    val server = (named ?: servers.firstOrNull() ?: main)?.let { if ("://" in it) it else "http://$it" }?.let { address ->
        val port = portLabel.find(text)?.takeIf { p -> p.length in 2..5 && p.all(Char::isDigit) }
        if (port != null && Regex("https?://[^/:]+/*", RegexOption.IGNORE_CASE).matches(address)) address.trimEnd('/') + ":" + port else address
    }

    macAddress.find(text)?.let { mac ->
        if (server != null) return PastedSource.Portal(server, mac.value.uppercase().replace('-', ':'), guide)
    }
    val pair = both.find(text)?.let { it.groupValues[1] to it.groupValues[2] }
        ?: userLabel.find(text)?.let { user -> passwordLabel.find(text)?.let { user to it } }
        ?: if (servers.isEmpty()) null else unlabelled(text)
    if (server != null && pair != null) return serverOf(server).let { first ->
        PastedSource.Login(first, pair.first, pair.second, guide, (servers - first).filter { it != server.trimEnd('/') })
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

/** Two words beside the servers and nothing that says what they are: that is how logins are often sent. */
private fun unlabelled(text: String): Pair<String, String>? {
    fun word(w: String) = w.length in 2..80 && "://" !in w && !w.endsWith(':') && macAddress.find(w) == null
    val left = hostAndPort.replace(links.replace(text, " "), " ").replace(Regex("(?m)^\\s*[/|;,]+|[/|;,]+\\s*$"), " ")
    val words = left.trim().split(Regex("[\\s|;,]+")).filter(String::isNotEmpty)
    if (words.size == 2 && words.all(::word)) return words[0] to words[1]
    // With more text around them: the two lines that hold a single word each.
    val alone = left.lines().map { it.trim() }.filter { it.isNotEmpty() && it.none(Char::isWhitespace) && word(it) }
    val two = alone.takeIf { it.size == 2 } ?: alone.filter { it.any(Char::isDigit) }.takeIf { it.size == 2 } ?: return null
    return two[0] to two[1]
}

/** Of several servers for one login the first that lets it in; without an answer the one that stood first. */
internal suspend fun PastedSource.Login.answering(open: suspend (String) -> String?): PastedSource.Login {
    if (others.isEmpty()) return this
    fun safe(text: String) = text.encodeToByteArray().joinToString("") { b ->
        val c = b.toInt().toChar()
        if (b > 0 && (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in "-._~")) "$c" else "%" + (b.toInt() and 0xFF).toString(16).uppercase().padStart(2, '0')
    }
    for (place in listOf(server) + others) {
        val text = open("$place/player_api.php?username=${safe(user)}&password=${safe(password)}") ?: continue
        if ("user_info" in text && !Regex("\"auth\"\\s*:\\s*\"?0").containsMatchIn(text)) return copy(server = place, others = emptyList())
    }
    return copy(others = emptyList())
}

private fun isGuide(link: String): Boolean {
    val path = link.substringBefore('?').lowercase()
    return path.endsWith(".xml") || path.endsWith(".xml.gz") || path.endsWith(".xmltv") || path.endsWith("xmltv.php")
}

private val doors = setOf("get.php", "player_api.php", "panel_api.php", "xmltv.php", "epg.php")

/** Server, name and password in a link like ".../get.php?username=a&password=b" or ".../live/a/b/12.ts". */
private fun loginIn(link: String): Triple<String, String, String>? {
    loginInPath.firstNotNullOfOrNull { it.find(link) }?.let { m -> return Triple(m.groupValues[1], decoded(m.groupValues[2]), decoded(m.groupValues[3])) }
    val values = link.substringAfter('?', "").substringBefore('#').split('&').associate { it.substringBefore('=').lowercase() to decoded(it.substringAfter('=', ""), query = true) }
    val door = link.substringBefore('?').substringAfterLast('/').lowercase() in doors
    fun first(vararg names: String) = names.firstNotNullOfOrNull { values[it]?.takeIf(String::isNotBlank) }
    val user = (if (door) first("username", "user", "u") else first("username")) ?: return null
    val password = (if (door) first("password", "pass", "pwd", "p") else first("password")) ?: return null
    return Triple(serverOf(link), user, password)
}

/** "a%26b" is "a&b"; a lone "%" stays one. */
private fun decoded(text: String, query: Boolean = false): String {
    if ('%' !in text && !query) return text
    val out = ArrayList<Byte>()
    var i = 0
    while (i < text.length) {
        val code = if (text[i] == '%' && i + 2 < text.length) text.substring(i + 1, i + 3).toIntOrNull(16) else null
        when {
            code != null -> { out.add(code.toByte()); i += 3 }
            query && text[i] == '+' -> { out.add(' '.code.toByte()); i++ }
            else -> { val end = if (text[i].isHighSurrogate() && i + 1 < text.length) i + 2 else i + 1; text.substring(i, end).encodeToByteArray().forEach(out::add); i = end }
        }
    }
    return out.toByteArray().decodeToString()
}

/** Only the server, without the file and the login behind it. */
private fun serverOf(link: String): String =
    link.substringBefore('?').substringBefore('#').trimEnd('/').let { if (it.substringAfterLast('/').lowercase() in doors) it.substringBeforeLast('/') else it }.trimEnd('/')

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
