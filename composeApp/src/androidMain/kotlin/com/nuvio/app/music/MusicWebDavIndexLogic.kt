package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.net.URLDecoder
import java.text.Normalizer
import java.util.Locale

/**
 * One audio file in the WebDAV search index.
 *
 * [name] is the file name with its extension and [folder] the folders above it, below the server
 * root ("Artist/Album"; empty at the root). Both are decoded from the file's URL, so the entry is the
 * same whether it was just found or read back from disk.
 */
internal data class WebDavIndexEntry(
    val url: String,
    val name: String,
    val folder: String,
    val size: Long = 0L,
)

/** What a walk of the server found. [truncated] is true when a limit cut it short. */
internal data class WebDavWalkResult(
    val entries: List<WebDavIndexEntry>,
    val truncated: Boolean,
    val foldersListed: Int,
    val foldersSkipped: Int,
)

/** The rules of the WebDAV search index, free of Android so they can be tested on their own. */
internal object MusicWebDavIndexLogic {
    /** Folder levels read, counting the server root as level 1. */
    const val MaxDepth = 5

    /** Audio files kept. */
    const val MaxEntries = 20_000

    /** Folders listed in one walk, so a huge tree of empty folders cannot keep the walk going for ever. */
    const val MaxFolders = 3_000

    /** An index older than this is rebuilt on the next search or when the app starts. */
    const val StaleAfterMs = 24L * 60L * 60L * 1000L

    private const val ProgressStep = 250

    private val audioExtensions = setOf(
        "mp3", "m4a", "aac", "flac", "ogg", "oga", "opus", "wav", "wma", "m4b"
    )

    fun isAudioName(name: String): Boolean =
        name.substringAfterLast('.', "").lowercase(Locale.ROOT) in audioExtensions

    /** Whether the index saved at [lastIndexedMs] is too old to trust. A time in the future counts as too old. */
    fun isStale(lastIndexedMs: Long, nowMs: Long): Boolean =
        lastIndexedMs <= 0L || nowMs < lastIndexedMs || nowMs - lastIndexedMs >= StaleAfterMs

    /** What identifies a server for the index: its address and user, never the password. */
    fun indexKey(url: String, username: String): String =
        url.trim().trimEnd('/') + "|" + username.trim()

    private fun withSlash(url: String): String = url.trimEnd('/') + "/"

    private fun decodeSegment(segment: String): String =
        // "+" is a plus sign in a path, not a space.
        runCatching { URLDecoder.decode(segment.replace("+", "%2B"), "UTF-8") }.getOrDefault(segment)

    private fun decodePath(path: String): String =
        path.split('/').joinToString("/") { decodeSegment(it) }

    /**
     * The decoded path of [url] below [rootUrl], without slashes at the ends. When the URL is not under
     * the root (a server that answers with another host name), only its last segment is used.
     */
    fun relativePath(rootUrl: String, url: String): String {
        val root = decodePath(rootUrl.trim().trimEnd('/').substringAfter("://"))
        val target = decodePath(url.trim().trimEnd('/').substringAfter("://"))
        if (target.equals(root, ignoreCase = true)) return ""
        val under = target.length > root.length &&
            target.startsWith(root, ignoreCase = true) &&
            target[root.length] == '/'
        val path = if (under) target.substring(root.length) else target.substringAfterLast('/')
        return path.trim('/')
    }

    /** The part of [url] after the root, as the server wrote it, to save compactly. Other hosts keep the full URL. */
    fun relativeUrl(rootUrl: String, url: String): String {
        val prefix = withSlash(rootUrl)
        return if (url.length > prefix.length && url.startsWith(prefix)) url.substring(prefix.length) else url
    }

    /** The inverse of [relativeUrl]. */
    fun absoluteUrl(rootUrl: String, stored: String): String =
        if (stored.contains("://")) stored else withSlash(rootUrl) + stored

    /**
     * The index entry for a file at [url], or null when it is not an audio file, is hidden (names that
     * start with a dot, such as macOS "._" companions) or has no name. [fallbackName] is the server's
     * display name, used only when the URL ends without a name.
     */
    fun entryFromUrl(rootUrl: String, url: String, size: Long, fallbackName: String = ""): WebDavIndexEntry? {
        val path = relativePath(rootUrl, url)
        val urlName = path.substringAfterLast('/')
        val name = urlName.ifBlank { fallbackName }
        if (name.isBlank() || name.startsWith('.')) return null
        if (!isAudioName(name) && !isAudioName(fallbackName)) return null
        val folder = if (path.contains('/')) path.substringBeforeLast('/') else ""
        return WebDavIndexEntry(url = url, name = name, folder = folder, size = size)
    }

    /** Folders that are system clutter rather than music: ".thumbnails", "@eaDir", "#recycle". */
    fun isHiddenFolder(url: String, displayName: String): Boolean {
        val name = decodeSegment(url.trimEnd('/').substringAfterLast('/')).ifBlank { displayName }
        return name.startsWith('.') || name.startsWith('@') || name.startsWith('#')
    }

    /**
     * Walks the server breadth first, so when a limit stops the walk the shallow folders are the ones
     * kept. Each folder is one PROPFIND at depth 1 through [list]; the root is level 1 and folders
     * below [maxDepth] are not opened. A folder that fails to list is skipped, but a failing root throws,
     * because then there is nothing to index. [onProgress] gets a copy of everything found so far each
     * time another batch of files has been added.
     */
    suspend fun walk(
        rootUrl: String,
        list: suspend (String) -> List<WebDavEntry>,
        maxDepth: Int = MaxDepth,
        maxEntries: Int = MaxEntries,
        maxFolders: Int = MaxFolders,
        onProgress: (List<WebDavIndexEntry>) -> Unit = {},
    ): WebDavWalkResult {
        val found = ArrayList<WebDavIndexEntry>()
        val seen = HashSet<String>()
        val queue = ArrayDeque<Pair<String, Int>>()
        val root = withSlash(rootUrl)
        queue.addLast(root to 1)
        seen.add(root.lowercase(Locale.ROOT))
        var listed = 0
        var skipped = 0
        var truncated = false
        var reported = 0
        walking@ while (queue.isNotEmpty()) {
            if (listed >= maxFolders) {
                truncated = true
                break
            }
            val (url, depth) = queue.removeFirst()
            currentCoroutineContext().ensureActive()
            listed++
            val children = try {
                list(url)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (depth == 1) throw error
                skipped++
                continue@walking
            }
            for (child in children) {
                if (child.isDirectory) {
                    if (isHiddenFolder(child.url, child.name)) continue
                    if (depth >= maxDepth) {
                        truncated = true
                        continue
                    }
                    val childUrl = withSlash(child.url)
                    if (seen.add(childUrl.lowercase(Locale.ROOT))) queue.addLast(childUrl to depth + 1)
                } else {
                    val entry = entryFromUrl(rootUrl, child.url, child.size, child.name) ?: continue
                    if (found.size >= maxEntries) {
                        truncated = true
                        break@walking
                    }
                    found.add(entry)
                }
            }
            if (found.size - reported >= ProgressStep) {
                reported = found.size
                onProgress(found.toList())
            }
        }
        return WebDavWalkResult(found, truncated, listed, skipped)
    }

    private fun fold(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .lowercase(Locale.ROOT)
            .replace(Regex("[\\s_]+"), " ")
            .trim()

    private fun titleOf(name: String): String = name.substringBeforeLast('.').ifBlank { name }

    /**
     * The files whose name or folder match every word of [query] (accents, case and underscores
     * ignored), best first: the file name is the query, starts with it, has every word, then the words
     * spread over the name and its folders. Files that rank the same keep the order they were indexed in.
     */
    fun search(entries: List<WebDavIndexEntry>, query: String, limit: Int): List<WebDavIndexEntry> {
        val whole = fold(query)
        val words = whole.split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty() || limit <= 0) return emptyList()
        return entries.mapNotNull { entry ->
            val title = fold(titleOf(entry.name))
            val folder = fold(entry.folder)
            val all = "$title $folder"
            if (!words.all { all.contains(it) }) return@mapNotNull null
            val rank = when {
                title == whole -> 0
                title.startsWith(whole) -> 1
                words.all { title.contains(it) } -> 2
                words.all { folder.contains(it) } -> 3
                else -> 4
            }
            rank to entry
        }.sortedBy { it.first }.take(limit).map { it.second }
    }

    /** The line under a result's title: the last two folders, or "WebDAV" for a file at the root. */
    fun subtitleOf(entry: WebDavIndexEntry): String =
        entry.folder.split('/').filter { it.isNotBlank() }.takeLast(2).joinToString(" · ").ifBlank { "WebDAV" }

    /** The song a search result plays: the same id and address a file from the WebDAV browser has. */
    fun songOf(entry: WebDavIndexEntry): Song = Song(
        videoId = "webdav:${entry.url}",
        title = titleOf(entry.name),
        artist = subtitleOf(entry),
        thumbnailUrl = null,
        localUri = entry.url,
    )
}
