package com.nuvio.tv.music

import android.content.Context
import android.util.Log
import com.music.bitchord.data.model.BrowseType
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

@Serializable
private data class SavedAccountPlaylist(
    val id: String,
    val title: String,
    val thumbnailUrl: String? = null,
    val count: Int? = null
)

@Serializable
private data class SavedAccountArtist(val browseId: String, val name: String, val thumbnailUrl: String? = null)

@Serializable
private data class SavedAccountLibrary(
    val liked: List<StoredSong> = emptyList(),
    val playlists: List<SavedAccountPlaylist> = emptyList(),
    val artists: List<SavedAccountArtist> = emptyList()
)

@Serializable
private data class SavedMusicPage(
    val browseId: String,
    val title: String,
    val subtitle: String = "",
    val thumbnailUrl: String? = null,
    val type: String = BrowseType.OTHER.name,
    val description: String = "",
    val songs: List<StoredSong> = emptyList()
)

/**
 * The last copies that loaded of the account's library and of the playlists and albums opened, kept per account, so
 * they are there at once the next time while the fresh copy is fetched behind them. A failed load never replaces one.
 * Call from an IO dispatcher.
 */
internal object MusicPageCache {
    private const val TAG = "MusicPageCache"
    private const val LIBRARY = "music_account_library"
    private const val PAGES = "music_pages"
    private const val MAX_PAGES = 80
    private const val MAX_SONGS = 5000

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    fun loadLibrary(context: Context, account: String): MusicAccountRepository.Library? {
        val saved = read<SavedAccountLibrary>(file(context, LIBRARY, account)) ?: return null
        if (saved.liked.isEmpty() && saved.playlists.isEmpty() && saved.artists.isEmpty()) return null
        return MusicAccountRepository.Library(
            liked = saved.liked.map { it.toSong() },
            playlists = saved.playlists.filterNot { MusicAccountRepository.isWatchLater(it.id, it.title) }
                .map { MusicAccountPlaylist(it.id, it.title, it.thumbnailUrl, it.count) },
            artists = saved.artists.map { MusicAccountArtist(it.browseId, it.name, it.thumbnailUrl) }
        )
    }

    fun saveLibrary(context: Context, account: String, library: MusicAccountRepository.Library) {
        write(
            file(context, LIBRARY, account),
            SavedAccountLibrary(
                liked = library.liked.take(MAX_SONGS).map(MusicLibrary::toStoredSong),
                playlists = library.playlists.map { SavedAccountPlaylist(it.id, it.title, it.thumbnailUrl, it.count) },
                artists = library.artists.map { SavedAccountArtist(it.browseId, it.name, it.thumbnailUrl) }
            )
        )
    }

    fun loadPage(context: Context, account: String, browseId: String): MusicDetailState? {
        val saved = read<SavedMusicPage>(pageFile(context, account, browseId)) ?: return null
        if (saved.browseId != browseId || saved.songs.isEmpty()) return null
        return MusicDetailState(
            open = true,
            browseId = browseId,
            title = saved.title,
            subtitle = saved.subtitle,
            thumbnailUrl = saved.thumbnailUrl,
            type = runCatching { BrowseType.valueOf(saved.type) }.getOrDefault(BrowseType.OTHER),
            songs = saved.songs.map { it.toSong() },
            description = saved.description
        )
    }

    fun savePage(context: Context, account: String, page: MusicDetailState) {
        if (page.browseId.isBlank() || page.songs.isEmpty()) return
        write(
            pageFile(context, account, page.browseId),
            SavedMusicPage(
                browseId = page.browseId,
                title = page.title,
                subtitle = page.subtitle,
                thumbnailUrl = page.thumbnailUrl,
                type = page.type.name,
                description = page.description,
                songs = page.songs.take(MAX_SONGS).map(MusicLibrary::toStoredSong)
            )
        )
        trim(context)
    }

    /** When the saved copy of a page was written, or 0 when there is none. */
    fun pageSavedAt(context: Context, account: String, browseId: String): Long =
        pageFile(context, account, browseId).lastModified()

    private fun trim(context: Context) {
        val files = File(context.filesDir, PAGES).listFiles().orEmpty()
        if (files.size <= MAX_PAGES) return
        files.sortedBy { it.lastModified() }.take(files.size - MAX_PAGES).forEach { it.delete() }
    }

    private fun pageFile(context: Context, account: String, browseId: String) = file(context, PAGES, "$account|$browseId")

    private fun file(context: Context, folder: String, key: String): File {
        val name = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
            .take(16).joinToString("") { "%02x".format(it) }
        return File(File(context.filesDir, folder), "$name.json")
    }

    private inline fun <reified T> read(file: File): T? = runCatching {
        if (file.exists()) json.decodeFromString<T>(file.readText()) else null
    }.getOrNull()

    @Synchronized
    private inline fun <reified T> write(file: File, value: T) {
        runCatching {
            file.parentFile?.mkdirs()
            val temporary = File(file.parentFile, "${file.name}.tmp")
            temporary.writeText(json.encodeToString(value))
            if (!temporary.renameTo(file)) {
                file.writeText(temporary.readText())
                temporary.delete()
            }
        }.onFailure { Log.w(TAG, "Could not save a music page: ${it.javaClass.simpleName}") }
    }
}
