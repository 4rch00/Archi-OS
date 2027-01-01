package com.nuvio.tv.livetv.data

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

/**
 * Asks with a login that stays when the server sends us from http to https at the same place. The library drops it
 * there, and the provider then answers with its web page.
 */
internal fun okhttp3.Call.Factory.ask(request: okhttp3.Request): okhttp3.Response {
    val first = newCall(request).execute()
    val login = request.header("Authorization") ?: return first
    val from = request.url
    val to = first.request.url
    val secured = !from.isHttps && to.isHttps && from.host == to.host && from.port == 80 && to.port == 443
    if (!secured || first.request.header("Authorization") != null) return first
    first.close()
    return newCall(request.newBuilder().url(to).header("Authorization", login).build()).execute()
}
