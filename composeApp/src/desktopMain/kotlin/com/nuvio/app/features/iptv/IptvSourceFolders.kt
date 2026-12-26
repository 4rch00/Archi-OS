package com.nuvio.app.features.iptv

import java.net.URI

/** An add-on with its Live TV lists: shown once, its lists one step further. */
internal data class SourceFolder(val key: String, val name: String, val lists: List<SourceFolderList>)

internal data class SourceFolderList(val sourceId: String, val label: String)

internal object IptvSourceFolders {
    private const val Separator = " · "

    /** The add-on sources by add-on, in the order they were added. */
    fun of(sources: List<IptvSource>): List<SourceFolder> =
        sources.filter { it.kind == "addon" }.groupBy { IptvAddonChannels.addonBaseUrl(it.url) }.map { (address, own) ->
            val parts = own.map { it.name.split(Separator) }
            // "Sports Streams · Live Now", "Sports Streams · La Liga" -> "Sports Streams"
            val shared = parts.first().indices.takeWhile { i -> parts.all { it.size > i + 1 && it[i] == parts.first()[i] } }.size
            SourceFolder(
                // The address can hold a personal token, so it is not used as it is.
                key = Integer.toHexString(address.hashCode()),
                name = parts.first().take(shared).joinToString(Separator).trim().ifBlank { own.first().name.trim() },
                lists = own.zip(parts) { source, part ->
                    SourceFolderList(source.id, part.drop(shared).joinToString(Separator).trim().ifBlank { "Channels" })
                },
            )
        }

    /** The site a source comes from, without the rest of its address (it can hold a login). */
    fun site(url: String): String = when {
        url.startsWith("file:", ignoreCase = true) -> "File on this computer"
        else -> runCatching { URI(url.trim().substringBefore('?').replace(" ", "%20")).host }.getOrNull()
            ?: url.substringAfter("://").substringBefore('/').substringAfter('@')
    }
}
