package com.nuvio.tv.livetv.sync

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject

/**
 * One device decides for the whole account: sources, their order, catalogs, collections, plugins and Live TV.
 * All others take that over and never write over it. Who decides is known to every device; the newest word counts.
 */
internal object SetupLeader {
    const val KEY = "archi_leader"

    /** [platform]: sizes and player settings only ever concern devices of the same kind. */
    data class Device(val id: String, val name: String, val platform: String, val since: Long = 0)

    private var me: Device? = null
    var decides by mutableStateOf<Device?>(null)
        private set

    val isMe: Boolean get() = decides != null && decides?.id == me?.id

    /** Another device decides: nothing of the setup goes out from here. */
    fun blocks(): Boolean = me != null && decides != null && !isMe
    fun blocksSettings(): Boolean = blocks() && decides?.platform == me?.platform

    private var store: android.content.SharedPreferences? = null

    fun start(context: Context) {
        val store = context.applicationContext.getSharedPreferences("setup_leader", Context.MODE_PRIVATE).also { this.store = it }
        val id = store.getString(OWN_ID, null) ?: java.util.UUID.randomUUID().toString().also { store.edit().putString(OWN_ID, it).apply() }
        val name = runCatching { android.provider.Settings.Global.getString(context.contentResolver, "device_name") }.getOrNull()?.takeIf { it.isNotBlank() } ?: android.os.Build.MODEL
        me = Device(id, name.replace('|', ' ').trim().ifEmpty { "TV" }, "tv")
        decides = read(raw())
    }

    /** Another account on this device: who decided before says nothing here. */
    fun forget() {
        decides = null
        store?.edit()?.remove(KEY)?.apply()
    }

    fun raw(): String? = store?.getString(KEY, null)

    fun take(raw: String) {
        if (raw == raw()) return
        store?.edit()?.putString(KEY, raw)?.apply()
        decides = read(raw)
    }

    /** On: this device decides from now on. Off: everybody again. */
    fun choose(on: Boolean) {
        val own = me ?: return
        val now = System.currentTimeMillis()
        take(if (on) "${own.id}|${own.name}|${own.platform}|$now" else "|||$now")
        SharedAccounts.changes.value++
    }

    internal fun read(raw: String?): Device? = raw?.split('|')?.takeIf { it.size == 4 && it[0].isNotEmpty() }?.let { Device(it[0], it[1], it[2], it[3].toLongOrNull() ?: 0) }

    private fun since(raw: String?) = raw?.substringAfterLast('|')?.toLongOrNull() ?: -1L

    /** What everybody keeps for himself, whoever decides: what was watched, liked and signed in to. */
    private val OWN = setOf(
        "favorites", "favorite_stubs", "favorites_asked", "recent", "recent_groups", "last_channel", "last_group", "previous_channel",
        "recording_watched", "reminders", "calendar_plans", "calendar_follows", "music_liked", "music_playlists", "archi_seerr", "archi_leader",
    )
    private val PROFILE = Regex("_p\\d+$")

    internal fun isSetup(key: String): Boolean = key.replace(PROFILE, "") !in OWN && !key.startsWith("_")

    /**
     * After two setups were combined: the newest word about who decides, and then that device's setup as a whole.
     * [known]: this device has been in step before. A new one never decides with its empty setup.
     */
    fun settle(out: JSONObject, here: JSONObject, there: JSONObject, known: Boolean, own: String? = me?.id) {
        val word = listOf(here, there).mapNotNull { it.optJSONObject(KEY) }.maxByOrNull { since(it.optString("v")) } ?: return
        out.put(KEY, word)
        val leader = read(word.optString("v")) ?: return
        val side = if (leader.id != own) there else if (known) here else return
        side.keys().asSequence().filter(::isSetup).toList().forEach { key -> out.put(key, side.get(key)) }
    }

    private const val OWN_ID = "archi_this_device"
}
