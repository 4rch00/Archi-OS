package com.nuvio.tv.livetv.data

import android.content.Context
import com.nuvio.tv.livetv.model.LiveChannel
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * The favorites as they were last seen, in a small file of their own in the app's private storage. They are
 * there at once and stay there, also while the big lists are loading or a provider answers with half of them.
 */
internal object FavoriteKeeper {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val kept = ConcurrentHashMap<String, LiveChannel>()
    @Volatile private var file: File? = null
    private var saving: Job? = null

    fun init(context: Context) {
        val from = File(context.filesDir, "favorites_kept.json")
        scope.launch {
            runCatching {
                val all = JSONArray(from.readText())
                for (i in 0 until all.length()) runCatching {
                    val o = all.getJSONObject(i)
                    val sent = o.optJSONObject("headers")
                    val channel = LiveChannel(
                        key = o.getString("k"), sourceId = o.optString("sid"), sourceName = o.optString("sname"), name = o.getString("name"),
                        tvgId = o.optString("tvgId").ifBlank { null }, tvgName = o.optString("tvgName").ifBlank { null }, logo = o.optString("logo").ifBlank { null },
                        groupId = o.optString("gid"), group = o.optString("group"), number = o.optInt("num"), url = o.getString("url"),
                        headers = sent?.keys()?.asSequence()?.associateWith { sent.getString(it) }.orEmpty(),
                    )
                    kept.putIfAbsent(channel.key, channel)
                }
            }
            file = from
        }
    }

    fun find(key: String): LiveChannel? = kept[key]

    fun seen(channel: LiveChannel) {
        // These need more than a link and only play from their list.
        if (file == null || channel.drm != null || channel.stalkerRef != null) return
        val before = kept[channel.key]
        if (before != null && before.name == channel.name && before.logo == channel.logo && before.url == channel.url) return
        kept[channel.key] = channel
        synchronized(this) {
            saving?.cancel()
            saving = scope.launch {
                delay(3_000)
                save()
            }
        }
    }

    private fun save() {
        val to = file ?: return
        runCatching {
            val all = JSONArray()
            kept.values.forEach { c ->
                all.put(JSONObject().put("k", c.key).put("sid", c.sourceId).put("sname", c.sourceName).put("name", c.name)
                    .put("tvgId", c.tvgId ?: "").put("tvgName", c.tvgName ?: "").put("logo", c.logo ?: "").put("gid", c.groupId)
                    .put("group", c.group).put("num", c.number).put("url", c.url).put("headers", JSONObject(c.headers)))
            }
            val next = File(to.path + ".new")
            next.writeText(all.toString())
            next.renameTo(to)
        }
    }
}
