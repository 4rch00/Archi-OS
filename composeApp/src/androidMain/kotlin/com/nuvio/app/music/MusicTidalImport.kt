package com.nuvio.app.music

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import nuvio.composeapp.generated.resources.*

/**
 * Reads a public Tidal playlist from the embed page Tidal serves for its own "share" widget at
 * `embed.tidal.com`. That page lists the songs in order, with their artists, and needs no Tidal
 * account, API key or token.
 */
internal object TidalPlaylistParser {
    private val linkPattern = Regex(
        """(?:tidal\.com/(?:[a-z]{2}/)?(?:browse/)?playlists?/|tidal://playlist/)""" +
            """([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})""",
        RegexOption.IGNORE_CASE
    )
    private val itemPattern = Regex(
        """<list-item\b([^>]*)>(.*?)</list-item>""",
        setOf(RegexOption.DOT_MATCHES_ALL)
    )
    private val titlePattern = Regex(
        """<span[^>]*\bslot=["']title["'][^>]*>(.*?)</span>""",
        setOf(RegexOption.DOT_MATCHES_ALL)
    )
    private val artistPattern = Regex(
        """<span[^>]*\bslot=["']artist["'][^>]*>(.*?)</span>""",
        setOf(RegexOption.DOT_MATCHES_ALL)
    )
    private val anchorPattern = Regex("""<a\b[^>]*>(.*?)</a>""", setOf(RegexOption.DOT_MATCHES_ALL))
    private val namePattern = Regex(
        """<h1[^>]*\bclass=["'][^"']*media-album[^"']*["'][^>]*>\s*(?:<a[^>]*>)?(.*?)(?:</a>)?\s*</h1>""",
        setOf(RegexOption.DOT_MATCHES_ALL)
    )
    private val tagPattern = Regex("""<[^>]+>""")
    private val numTracksPattern = Regex(""""numTracks"\s*:\s*(\d+)""")

    /** The playlist id inside a pasted Tidal link, or null when it is not a Tidal playlist link. */
    fun playlistId(input: String): String? =
        linkPattern.find(input.trim())?.groupValues?.get(1)?.lowercase()

    fun embedUrl(id: String): String = "https://embed.tidal.com/playlists/$id"

    fun pageUrl(id: String): String = "https://tidal.com/playlist/$id"

    /** Reads the name and the songs, in playlist order, out of the embed page. */
    fun parse(embedHtml: String, declaredTotal: Int? = null): LinkImportPlaylist {
        val name = namePattern.find(embedHtml)?.groupValues?.get(1)
            ?.let { decodeHtmlEntities(tagPattern.replace(it, "")).trim() }
            .orEmpty()
        val tracks = mutableListOf<LinkImportTrack>()
        for (match in itemPattern.findAll(embedHtml)) {
            val attributes = match.groupValues[1]
            if (attributes.contains("product-type") && !attributes.contains("""product-type="track"""")) continue
            val body = match.groupValues[2]
            val title = titlePattern.find(body)?.groupValues?.get(1)
                ?.let { decodeHtmlEntities(tagPattern.replace(it, "")).trim() }
                .orEmpty()
            if (title.isBlank()) continue
            val artistHtml = artistPattern.find(body)?.groupValues?.get(1).orEmpty()
            val anchors = anchorPattern.findAll(artistHtml)
                .map { decodeHtmlEntities(tagPattern.replace(it.groupValues[1], "")).trim() }
                .filter { it.isNotBlank() }
                .toList()
            val artist = if (anchors.isNotEmpty()) {
                anchors.joinToString(", ")
            } else {
                decodeHtmlEntities(tagPattern.replace(artistHtml, "")).trim()
            }
            tracks += LinkImportTrack(title, artist)
        }
        return LinkImportPlaylist(
            name = name,
            tracks = tracks,
            declaredTotal = declaredTotal?.takeIf { it > tracks.size }
        )
    }

    /** How many songs Tidal says the playlist holds, from the structured data on its public page. */
    fun declaredTotal(pageHtml: String): Int? =
        numTracksPattern.find(pageHtml)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
}

private val htmlEntityPattern = Regex("""&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);""")

/** Turns the handful of HTML entities page text uses back into characters. */
internal fun decodeHtmlEntities(text: String): String {
    if (!text.contains('&')) return text
    return htmlEntityPattern.replace(text) { match ->
        val entity = match.groupValues[1]
        when {
            entity.startsWith("#x") || entity.startsWith("#X") ->
                entity.drop(2).toIntOrNull(16)?.let { codePointString(it) } ?: match.value
            entity.startsWith("#") ->
                entity.drop(1).toIntOrNull()?.let { codePointString(it) } ?: match.value
            else -> when (entity.lowercase()) {
                "amp" -> "&"
                "lt" -> "<"
                "gt" -> ">"
                "quot" -> "\""
                "apos" -> "'"
                "nbsp" -> " "
                else -> match.value
            }
        }
    }
}

private fun codePointString(codePoint: Int): String? =
    if (Character.isValidCodePoint(codePoint)) String(Character.toChars(codePoint)) else null

/**
 * Imports a public Tidal playlist by reading the song list from its public share page. No Tidal
 * account, key or token is involved. Each song is matched to a YouTube Music track and written
 * into a normal local playlist, as the Spotify link import does.
 */
object MusicTidalImport {
    private const val SOURCE_LABEL = "Tidal"

    private val runner = LinkImportRunner(
        sourceLabel = SOURCE_LABEL,
        defaultName = "Tidal playlist",
        trackerPrefix = "tidal-link:"
    ) { url ->
        val id = TidalPlaylistParser.playlistId(url)
            ?: throw MusicTextException(MusicText.Localized(Res.string.music_int_tidal_bad_link))
        val embed = LinkImportHttp.get(TidalPlaylistParser.embedUrl(id), SOURCE_LABEL, Res.string.music_int_tidal_not_found)
        // The public page also says how many songs the playlist holds, which shows when the embed
        // lists fewer. It is only a hint, so a failure here is ignored.
        val declared = try {
            TidalPlaylistParser.declaredTotal(
                LinkImportHttp.get(TidalPlaylistParser.pageUrl(id), SOURCE_LABEL, Res.string.music_int_tidal_not_found)
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        TidalPlaylistParser.parse(embed, declared)
    }

    val state: StateFlow<LinkImportState> get() = runner.state

    /** Starts importing [playlistUrl]. Does nothing while another Tidal import is running. */
    fun start(context: Context, playlistUrl: String) = runner.start(context, playlistUrl)

    /** Stops the running import, if there is one. Returns false when nothing was running. */
    fun cancel(): Boolean = runner.cancel()

    /** Clears the last result or error. */
    fun reset() = runner.reset()
}
