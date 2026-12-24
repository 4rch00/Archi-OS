package com.nuvio.app.music

/** What a pasted music link points at. */
internal sealed interface MusicLinkTarget {
    data class SongLink(val videoId: String) : MusicLinkTarget
    data class PlaylistLink(val browseId: String) : MusicLinkTarget
    data class AlbumLink(val browseId: String) : MusicLinkTarget
    data class ArtistLink(val browseId: String) : MusicLinkTarget
}

private val LinkRegex = Regex("""https?://[^\s]+""", RegexOption.IGNORE_CASE)
private val VideoIdRegex = Regex("""^[A-Za-z0-9_-]{11}$""")

/**
 * Reads a pasted YouTube or YouTube Music link: a song (watch or youtu.be), a playlist, an album
 * (a `browse/MPRE...` page) or an artist channel. Returns null for anything else.
 */
internal fun parseMusicLink(text: String): MusicLinkTarget? {
    val url = LinkRegex.find(text.trim())?.value?.trimEnd('.', ',', ')') ?: return null
    val withoutScheme = url.substringAfter("://")
    val host = withoutScheme.substringBefore('/').substringBefore('?').lowercase().removePrefix("www.")
    val isYoutube = host == "youtu.be" || host == "youtube.com" || host.endsWith(".youtube.com")
    if (!isYoutube) return null
    val path = withoutScheme.substringAfter('/', "").substringBefore('?').substringBefore('#')
    val query = withoutScheme.substringAfter('?', "").substringBefore('#')
        .split('&')
        .mapNotNull { part ->
            val key = part.substringBefore('=', "")
            if (key.isEmpty()) null else key to part.substringAfter('=', "")
        }
        .toMap()

    if (host == "youtu.be") {
        val id = path.substringBefore('/')
        return if (VideoIdRegex.matches(id)) MusicLinkTarget.SongLink(id) else null
    }
    val segments = path.split('/').filter { it.isNotEmpty() }
    return when (segments.firstOrNull()) {
        "watch" -> {
            val id = query["v"]
            when {
                id != null && VideoIdRegex.matches(id) -> MusicLinkTarget.SongLink(id)
                !query["list"].isNullOrBlank() -> playlist(query.getValue("list"))
                else -> null
            }
        }
        "shorts", "embed", "live" -> segments.getOrNull(1)?.takeIf { VideoIdRegex.matches(it) }
            ?.let { MusicLinkTarget.SongLink(it) }
        "playlist" -> query["list"]?.takeIf { it.isNotBlank() }?.let(::playlist)
        "browse" -> segments.getOrNull(1)?.let { id ->
            when {
                id.startsWith("MPRE") -> MusicLinkTarget.AlbumLink(id)
                id.startsWith("UC") -> MusicLinkTarget.ArtistLink(id)
                id.startsWith("VL") -> MusicLinkTarget.PlaylistLink(id)
                else -> null
            }
        }
        "channel" -> segments.getOrNull(1)?.takeIf { it.startsWith("UC") }
            ?.let { MusicLinkTarget.ArtistLink(it) }
        else -> null
    }
}

private fun playlist(listId: String): MusicLinkTarget =
    MusicLinkTarget.PlaylistLink(if (listId.startsWith("VL")) listId else "VL$listId")
