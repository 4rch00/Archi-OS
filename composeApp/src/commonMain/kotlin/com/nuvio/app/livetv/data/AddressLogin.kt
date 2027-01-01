package com.nuvio.app.livetv.data

/** A login written into an address ("https://name:password@server/…"), as Kodi takes it: the plain address, and the header for it. */
@OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
internal fun splitLogin(address: String): Pair<String, String?> {
    val start = address.indexOf("://") + 3
    if (start < 3 || !address.startsWith("http", ignoreCase = true)) return address to null
    val end = address.indexOfAny(charArrayOf('/', '?', '#'), start).let { if (it < 0) address.length else it }
    val at = address.lastIndexOf('@', end - 1)
    if (at <= start) return address to null
    val login = address.substring(start, at)
    if (':' !in login) return address to null
    return address.substring(0, start) + address.substring(at + 1) to "Basic " + kotlin.io.encoding.Base64.encode(plain(login).encodeToByteArray())
}

private val percent = Regex("(?:%[0-9a-fA-F]{2})+")

private fun plain(text: String): String =
    percent.replace(text) { match -> match.value.split('%').drop(1).map { it.toInt(16).toByte() }.toByteArray().decodeToString() }

/** [to] with the login of [from] where a server sent us from http to https at the same place: the same one, only safer. */
internal fun keepLogin(from: String, to: String): String {
    if (!from.startsWith("http://", true) || !to.startsWith("https://", true) || splitLogin(to).second != null) return to
    val (plainFrom, login) = splitLogin(from)
    if (login == null) return to
    fun server(address: String) = address.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#').lowercase()
    if (server(plainFrom).removeSuffix(":80") != server(to).removeSuffix(":443")) return to
    val words = from.substring(7, 7 + (from.length - 7 - (plainFrom.length - 7)))
    return to.substring(0, 8) + words + to.substring(8)
}
