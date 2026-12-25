package com.nuvio.tv.music

import android.content.Context
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.MoodGenreSection
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class CachedMusicFeed(
    val home: List<HomeShelf> = emptyList(),
    val explore: List<MoodGenreSection> = emptyList(),
    val releases: List<HomeShelf> = emptyList(),
    val charts: List<HomeShelf> = emptyList(),
    val account: Boolean = false,
    val savedAt: Long = 0L
)

/**
 * The last Music home/Explore feed, kept on disk so opening the Music section shows playlists
 * and shelves immediately while the network refresh runs behind them.
 */
internal object MusicFeedCache {
    private const val FILE_NAME = "music_feed_cache.json"
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private fun file(context: Context, slot: String) = File(context.filesDir, MusicAccountData.fileName(FILE_NAME, slot))

    fun load(context: Context, slot: String): CachedMusicFeed? = runCatching {
        val file = file(context, slot)
        if (!file.exists()) return null
        json.decodeFromString<CachedMusicFeed>(file.readText())
    }.getOrNull()

    fun save(
        context: Context,
        home: List<HomeShelf>,
        explore: List<MoodGenreSection>,
        account: Boolean,
        releases: List<HomeShelf> = emptyList(),
        charts: List<HomeShelf> = emptyList(),
        slot: String
    ) {
        runCatching {
            val file = file(context, slot)
            val data = CachedMusicFeed(
                home = home,
                explore = explore,
                releases = releases,
                charts = charts,
                account = account,
                savedAt = System.currentTimeMillis()
            )
            file.writeText(json.encodeToString(data))
        }
    }

    fun clear(context: Context) {
        runCatching { file(context, MusicAccountData.slot.value).delete() }
    }
}
