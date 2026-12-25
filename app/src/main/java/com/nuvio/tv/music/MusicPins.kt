package com.nuvio.tv.music

import android.content.Context
import android.content.SharedPreferences
import com.music.bitchord.data.model.ShelfItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Albums, playlists, artists and songs pinned to Home from the hold-OK menu on a card. They show
 * as the first row of Home, newest first.
 */
object MusicPins {
    private const val PREFS_NAME = "nuvio_music_pins"
    private const val KEY_ITEMS = "items"
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(ShelfItem.serializer())

    private var prefs: SharedPreferences? = null
    /** Whose these are, see [MusicAccountData]. */
    private var slot = MusicAccountData.PRIMARY_SLOT
    private val _items = MutableStateFlow<List<ShelfItem>>(emptyList())
    val items: StateFlow<List<ShelfItem>> = _items.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val store = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = store
        MusicAccountData.init(context)
        slot = MusicAccountData.slot.value
        read(store)
    }

    private fun read(store: SharedPreferences) {
        _items.value = runCatching {
            json.decodeFromString(serializer, store.getString(MusicAccountData.name(KEY_ITEMS, slot), null).orEmpty())
        }.getOrDefault(emptyList())
    }

    /** Shows [next]'s pins; the ones here stay saved. */
    @Synchronized
    internal fun useSlot(next: String) {
        val store = prefs ?: return
        if (next == slot) return
        slot = next
        read(store)
    }

    fun keyOf(item: ShelfItem): String = item.browseId ?: item.videoId ?: item.title

    fun isPinned(item: ShelfItem): Boolean = _items.value.any { keyOf(it) == keyOf(item) }

    /** Pins the item, or unpins it when it is already pinned. Returns true when it is pinned now. */
    @Synchronized
    fun toggle(item: ShelfItem): Boolean {
        val key = keyOf(item)
        val current = _items.value
        val pinned = current.none { keyOf(it) == key }
        val next = if (pinned) listOf(item) + current else current.filterNot { keyOf(it) == key }
        _items.value = next
        prefs?.edit()?.putString(MusicAccountData.name(KEY_ITEMS, slot), json.encodeToString(serializer, next))?.apply()
        return pinned
    }
}
