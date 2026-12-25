package com.nuvio.app.music

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * The Music add-ons inside the Live TV setup sync, so an add-on added on one device is there on the others. One
 * setting, "music_addons": a list of objects with an "id", combined item by item like playlists and guides
 * (LiveTvDriveSync.SOURCE_LISTS). The phone and the TV write exactly the same form.
 *
 * The id comes from the add-on's address, so the same add-on added by hand on two devices is one entry. "cid" is the
 * id its tracks carry ("addon:<cid>:..."), so a liked add-on track also plays on the other device. The stream quality
 * picked for an add-on stays on its own device: a TV and a phone rarely want the same one.
 *
 * An add-on's address can hold a personal key. It travels the way playlist logins do.
 */
object MusicAddonsSync {
    const val KEY = "music_addons"

    fun export(context: Context): JSONObject {
        MusicAddonRegistry.init(context)
        return encode(MusicAddonRegistry.configs.value)
    }

    /** Writes the synced add-ons here. True if anything changed; without the setting in [data] nothing does. */
    fun import(context: Context, data: JSONObject): Boolean {
        val raw = data.optJSONObject(KEY)?.optString("v")?.takeIf { it.isNotBlank() } ?: return false
        MusicAddonRegistry.init(context)
        val synced = decode(raw, MusicAddonRegistry.configs.value) ?: return false
        return MusicAddonRegistry.replaceSynced(synced)
    }

    fun removedIds(context: Context): Set<String> {
        MusicAddonRegistry.init(context)
        return MusicAddonRegistry.removedUrls().mapTo(HashSet()) { syncId(it) }
    }

    fun forgetRemoved(context: Context, ids: Set<String>) {
        MusicAddonRegistry.init(context)
        val done = MusicAddonRegistry.removedUrls().filterTo(HashSet()) { syncId(it) in ids }
        if (done.isNotEmpty()) MusicAddonRegistry.forgetRemovedUrls(done)
    }

    internal fun syncId(baseUrl: String): String =
        "addon-" + MessageDigest.getInstance("SHA-256").digest(baseUrl.toByteArray(Charsets.UTF_8))
            .take(12).joinToString("") { "%02x".format(it) }

    /** Every field is always written, in one order, so a list that did not change reads as unchanged on every device. */
    internal fun encode(configs: List<MusicAddonConfig>): JSONObject {
        val list = JSONArray()
        configs.distinctBy { it.baseUrl }.forEach { config ->
            val qualities = JSONArray()
            config.qualities.forEach { qualities.put(JSONObject().put("value", it.value).put("label", it.label)) }
            list.put(
                JSONObject()
                    .put("id", syncId(config.baseUrl))
                    .put("cid", config.sharedId ?: config.id)
                    .put("name", config.name)
                    .put("url", config.baseUrl)
                    .put("on", config.enabled)
                    .put("lossless", config.requiresLossless)
                    .put("auth", config.requiresBitChordAuth)
                    .put("qualities", qualities)
            )
        }
        return JSONObject().put("t", "str").put("v", list.toString())
    }

    /** The add-ons in [raw]; one that is already in [here] keeps its own id and picked quality. Null when unreadable. */
    internal fun decode(raw: String, here: List<MusicAddonConfig>): List<MusicAddonConfig>? = runCatching {
        val list = JSONArray(raw)
        val local = here.associateBy { it.baseUrl }
        val usedIds = here.mapTo(HashSet()) { it.id }
        (0 until list.length()).mapNotNull { index ->
            val item = list.optJSONObject(index) ?: return@mapNotNull null
            val url = item.optString("url")
            if (!url.startsWith("http://") && !url.startsWith("https://")) return@mapNotNull null
            val shared = item.optString("cid").ifBlank { syncId(url) }
            val known = local[url]
            val id = known?.id ?: shared.takeIf { ':' !in it && usedIds.add(it) } ?: syncId(url)
            val options = item.optJSONArray("qualities") ?: JSONArray()
            val qualities = (0 until options.length()).mapNotNull { at ->
                val option = options.optJSONObject(at) ?: return@mapNotNull null
                val value = option.optString("value").ifBlank { return@mapNotNull null }
                MusicAddonOption(value, option.optString("label").ifBlank { value })
            }
            MusicAddonConfig(
                id = id,
                name = item.optString("name").ifBlank { url },
                baseUrl = url,
                enabled = item.optBoolean("on", true),
                qualities = qualities,
                quality = known?.quality?.takeIf { picked -> qualities.any { it.value == picked } },
                requiresLossless = item.optBoolean("lossless", false),
                requiresBitChordAuth = item.optBoolean("auth", false),
                sharedId = shared.takeIf { it != id }
            )
        }.distinctBy { it.baseUrl }
    }.getOrNull()
}
