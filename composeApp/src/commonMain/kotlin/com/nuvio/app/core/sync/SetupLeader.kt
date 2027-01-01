package com.nuvio.app.core.sync

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.nuvio.app.features.seerr.SeerrStorage
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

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

    @OptIn(ExperimentalUuidApi::class)
    fun start(name: String, platform: String) {
        val id = SeerrStorage.loadShared(OWN_ID) ?: Uuid.random().toString().also { SeerrStorage.saveShared(OWN_ID, it) }
        me = Device(id, name.replace('|', ' ').trim().ifEmpty { platform }, platform)
        decides = read(raw())
    }

    /** Another account on this device: who decided before says nothing here. */
    fun forget() {
        decides = null
        me?.let { SeerrStorage.saveShared(OWN_ID, it.id) }
    }

    fun raw(): String? = SeerrStorage.loadShared(KEY)

    fun take(raw: String) {
        if (raw == raw()) return
        SeerrStorage.saveShared(KEY, raw)
        decides = read(raw)
        // The same computer after its data was cleared: it still is the one that decides.
        val own = me
        decides?.let { if (own != null && it.platform == "desktop" && own.platform == "desktop" && it.name == own.name && it.id != own.id) { me = own.copy(id = it.id); SeerrStorage.saveShared(OWN_ID, it.id) } }
    }

    /** On: this device decides from now on. Off: everybody again. */
    fun choose(on: Boolean) {
        val own = me ?: return
        val now = kotlin.time.Clock.System.now().toEpochMilliseconds()
        take(if (on) "${own.id}|${own.name}|${own.platform}|$now" else "|||$now")
        SharedAccounts.changes.value++
    }

    internal fun read(raw: String?): Device? = raw?.split('|')?.takeIf { it.size == 4 && it[0].isNotEmpty() }?.let { Device(it[0], it[1], it[2], it[3].toLongOrNull() ?: 0) }

    private fun since(raw: String?) = raw?.substringAfterLast('|')?.toLongOrNull() ?: -1L
    private fun text(entry: JsonElement?) = ((entry as? JsonObject)?.get("v") as? JsonPrimitive)?.contentOrNull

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
    fun settle(out: MutableMap<String, JsonElement>, here: JsonObject, there: JsonObject, known: Boolean, own: String? = me?.id) {
        val word = listOf(here[KEY], there[KEY]).maxByOrNull { since(text(it)) } ?: return
        out[KEY] = word
        val leader = read(text(word)) ?: return
        val side = if (leader.id != own) there else if (known) here else return
        (out.keys + here.keys + there.keys).filter(::isSetup).forEach { key -> side[key]?.let { out[key] = it } }
    }

    private const val OWN_ID = "archi_this_device"
}
