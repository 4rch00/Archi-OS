package com.nuvio.tv.music

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.SimpleCache
import com.nuvio.tv.youtube.YouTubeMpdServer
import java.io.File

/**
 * Songs played before, kept in the stream cache under names that do not change. YouTube signs a stream's address anew
 * on every lookup, so by address alone a song played yesterday would be downloaded again today. Here its sound is named
 * by the song and the format instead: played again it comes from the cache, and with no connection a song that is whole
 * in the cache still plays, from the manifest saved the last time.
 */
@UnstableApi
internal object MusicCachedSongs {
    private const val FILE = "music:file:"
    private const val MAX_MANIFESTS = 300
    private val Representation = Regex("<Representation\\b.*?</Representation>", RegexOption.DOT_MATCHES_ALL)
    private val AdaptationSet = Regex("<AdaptationSet\\b.*?</AdaptationSet>", RegexOption.DOT_MATCHES_ALL)
    private val BaseUrl = Regex("<BaseURL[^>]*>\\s*(.*?)\\s*</BaseURL>", RegexOption.DOT_MATCHES_ALL)

    private var folder: File? = null

    fun init(context: Context) {
        folder = File(context.applicationContext.cacheDir, "music_manifests")
    }

    /** The lasting name of a YouTube stream: the song, and what tells one of its formats from another. */
    fun youTubeKey(uri: Uri): String? = MusicSongCache.youTubeKey(uri)

    /** The name an addon's single-file stream is stored under; null for a manifest, whose parts are not one file. */
    fun fileKey(videoId: String, sourceName: String?, mimeType: String?): String? {
        val mime = mimeType?.substringBefore(';')?.trim()?.lowercase()?.takeIf { it.startsWith("audio/") } ?: return null
        if ("mpegurl" in mime) return null
        return "$FILE$videoId|${sourceName ?: return null}"
    }

    /** Remembers which song the addresses in [mpd] belong to, and keeps it for playing without a connection. */
    fun note(videoId: String, mpd: ByteArray, headers: Map<String, String> = emptyMap()) {
        val text = mpd.toString(Charsets.UTF_8)
        MusicSongCache.note(videoId, addresses(text).toList(), headers)
        val dir = folder ?: return
        runCatching {
            dir.mkdirs()
            val part = File(dir, "$videoId.part")
            part.writeBytes(mpd)
            val file = File(dir, "$videoId.mpd")
            file.delete()
            part.renameTo(file)
            val all = dir.listFiles().orEmpty()
            if (all.size > MAX_MANIFESTS) all.sortedBy { it.lastModified() }.take(all.size - MAX_MANIFESTS).forEach { it.delete() }
        }
    }

    private fun addresses(xml: String) = BaseUrl.findAll(xml).map { Uri.parse(it.groupValues[1].replace("&amp;", "&")) }

    /**
     * [mpd] with only the formats [isWhole] says are complete, or null when there is none. The player then has nothing
     * to choose that would need the network.
     */
    fun onlyWhole(mpd: String, isWhole: (Uri) -> Boolean): String? {
        var kept = 0
        val trimmed = AdaptationSet.replace(mpd) { set ->
            var here = 0
            val inside = Representation.replace(set.value) { format ->
                val whole = addresses(format.value).firstOrNull()?.let(isWhole) == true
                if (whole) here++
                if (whole) format.value else ""
            }
            kept += here
            if (here > 0) inside else ""
        }
        return trimmed.takeIf { kept > 0 }
    }

    /** [videoId]'s sound from the cache, or null when it is not all there. Blocking. */
    fun offlineStream(videoId: String): ResolvedMusicStream? = runCatching {
        val cache = MusicSongCache.store ?: return null
        wholeFile(cache, videoId)?.let { return it }
        if (':' in videoId) return null
        val mpd = File(folder ?: return null, "$videoId.mpd").takeIf { it.isFile }?.readText() ?: return null
        MusicSongCache.note(videoId, addresses(mpd).toList())
        val whole = onlyWhole(mpd) { uri ->
            val key = youTubeKey(uri)
            val length = uri.getQueryParameter("clen")?.toLongOrNull() ?: 0L
            key != null && length > 0L && cache.isCached(key, 0L, length)
        } ?: return null
        val url = YouTubeMpdServer.publish(videoId, whole.toByteArray())
        ResolvedMusicStream(videoId, "$url?offline=${System.currentTimeMillis()}", mimeType = "application/dash+xml")
    }.getOrNull()

    private fun wholeFile(cache: SimpleCache, videoId: String): ResolvedMusicStream? {
        val key = cache.keys.firstOrNull { it.startsWith("$FILE$videoId|") && isWhole(cache, it) } ?: return null
        return ResolvedMusicStream(videoId, "nuvio-cache://music/${Uri.encode(videoId)}", sourceName = key.substringAfterLast('|'), cacheKey = key)
    }

    private fun isWhole(cache: SimpleCache, key: String): Boolean {
        val length = ContentMetadata.getContentLength(cache.getContentMetadata(key))
        return length > 0L && length != C.LENGTH_UNSET.toLong() && cache.isCached(key, 0L, length)
    }
}
